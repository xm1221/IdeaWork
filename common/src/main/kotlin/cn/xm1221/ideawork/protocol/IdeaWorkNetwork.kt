package cn.xm1221.ideawork.protocol

import cn.xm1221.ideawork.IdeaWork
import cn.xm1221.ideawork.api.biome.BiomeRecord
import cn.xm1221.ideawork.vfx.client.ClientVfxManager
import dev.architectury.event.events.common.PlayerEvent
import dev.architectury.networking.NetworkChannel
import dev.architectury.networking.NetworkManager
import dev.architectury.utils.Env
import dev.architectury.utils.EnvExecutor
import net.minecraft.network.protocol.game.ClientboundUpdateTagsPacket
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.TagNetworkSerialization
import org.apache.logging.log4j.LogManager
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Protocol channel (`ideawork:protocol`) handling version negotiation, runtime dimension sync,
 * and compact timeline VFX directives.
 */
internal object IdeaWorkNetwork {
    private val logger = LogManager.getLogger("${IdeaWork.MOD_ID}/network")
    private val channel: NetworkChannel = NetworkChannel.create(ResourceLocation(IdeaWork.MOD_ID, "protocol"))
    private val sessions = ConcurrentHashMap<UUID, NegotiationResult>()
    private val initLock = Any()

    @Volatile
    private var registered = false

    @Volatile
    private var syncIdsProvider: () -> List<ResourceLocation> = { emptyList() }

    @Volatile
    private var dynamicBiomesProvider: () -> List<BiomeRecord> = { emptyList() }

    @JvmOverloads
    fun initialize(
        loadedDimensionIds: () -> List<ResourceLocation> = { emptyList() },
        dynamicBiomes: () -> List<BiomeRecord> = { emptyList() },
    ) {
        syncIdsProvider = loadedDimensionIds
        dynamicBiomesProvider = dynamicBiomes
        if (registered) {
            return
        }
        synchronized(initLock) {
            if (registered) {
                return
            }

            channel.register(
                ServerHello::class.java,
                { message, buffer -> message.write(buffer) },
                { buffer -> ServerHello.read(buffer) },
                { message, contextSupplier -> receiveHello(message, contextSupplier.get()) },
            )
            channel.register(
                ClientAck::class.java,
                { message, buffer -> message.write(buffer) },
                { buffer -> ClientAck.read(buffer) },
                { message, contextSupplier -> receiveAck(message, contextSupplier.get()) },
            )
            channel.register(
                DimensionSyncPacket::class.java,
                { message, buffer -> message.write(buffer) },
                { buffer -> DimensionSyncPacket.read(buffer) },
                { message, contextSupplier -> receiveDimensionSync(message, contextSupplier.get()) },
            )
            channel.register(
                VfxEventPacket::class.java,
                { message, buffer -> message.write(buffer) },
                { buffer -> VfxEventPacket.read(buffer) },
                { message, contextSupplier -> receiveVfxEvent(message, contextSupplier.get()) },
            )
            channel.register(
                BiomeSyncPacket::class.java,
                { message, buffer -> message.write(buffer) },
                { buffer -> BiomeSyncPacket.read(buffer) },
                { message, contextSupplier -> receiveBiomeSync(message, contextSupplier.get()) },
            )

            PlayerEvent.PLAYER_JOIN.register { player ->
                channel.sendToPlayer(
                    player,
                    ServerHello(
                        protocolVersion = ProtocolNegotiation.CURRENT_PROTOCOL,
                        modVersion = IdeaWork.version(),
                        capabilities = ProtocolNegotiation.localInfo(IdeaWork.version()).capabilities,
                    ),
                )
            }
            PlayerEvent.PLAYER_QUIT.register { player ->
                sessions.remove(player.uuid)
            }

            registered = true
        }
    }

    fun broadcastDimensionAdded(server: MinecraftServer, id: ResourceLocation) {
        if (!registered || id.namespace != IdeaWork.MOD_ID) {
            return
        }
        sendToDimensionSyncPlayers(server, DimensionSyncPacket(added = listOf(id), removed = emptyList()))
    }

    fun broadcastDimensionRemoved(server: MinecraftServer, id: ResourceLocation) {
        if (!registered || id.namespace != IdeaWork.MOD_ID) {
            return
        }
        sendToDimensionSyncPlayers(server, DimensionSyncPacket(added = emptyList(), removed = listOf(id)))
    }

    fun sendVfxPacket(player: ServerPlayer, packet: VfxEventPacket) {
        if (!registered || !hasNegotiatedCapability(player.uuid, Capability.VFX_SYNC)) {
            return
        }
        channel.sendToPlayer(player, packet)
    }

    fun broadcastBiomesAdded(server: MinecraftServer, records: List<BiomeRecord>) {
        if (!registered || records.isEmpty()) {
            return
        }
        val packet = BiomeSyncPacket(records.map { BiomeSyncEntry(it.id, it.rawId, it.spec) })
        val needsTagUpdate = records.any { it.spec.biomeTags.isNotEmpty() }
        val tagPacket = if (needsTagUpdate) {
            ClientboundUpdateTagsPacket(TagNetworkSerialization.serializeTagsToNetwork(server.registries()))
        } else {
            null
        }
        for (player in server.playerList.players) {
            if (hasNegotiatedCapability(player.uuid, Capability.BIOME_SYNC)) {
                channel.sendToPlayer(player, packet)
                if (tagPacket != null) {
                    player.connection.send(tagPacket)
                }
            }
        }
    }

    fun sessionCount(): Int = sessions.size

    fun hasNegotiatedCapability(playerId: UUID, capability: Capability): Boolean =
        sessions[playerId]?.hasCapability(capability) ?: false

    fun clearSessions() {
        sessions.clear()
    }

    private fun sendToDimensionSyncPlayers(server: MinecraftServer, packet: DimensionSyncPacket) {
        for (player in server.playerList.players) {
            if (hasNegotiatedCapability(player.uuid, Capability.DIMENSION_SYNC)) {
                channel.sendToPlayer(player, packet)
            }
        }
    }

    private fun receiveHello(message: ServerHello, context: NetworkManager.PacketContext) {
        if (context.environment != Env.CLIENT) {
            logger.warn("Ignoring a server greeting received in the wrong environment")
            return
        }

        context.queue {
            val local = ProtocolNegotiation.localInfo(IdeaWork.version())
            val result = ProtocolNegotiation.negotiate(
                local,
                ProtocolInfo(message.protocolVersion, message.capabilities),
            )

            logger.info(
                "Received IdeaWork greeting from server (mod {}, protocol {}, capabilities {}); " +
                    "negotiation {} with capabilities {}",
                message.modVersion,
                message.protocolVersion,
                ProtocolNegotiation.describeCapabilities(message.capabilities),
                if (result.compatible) "succeeded" else "failed",
                ProtocolNegotiation.describeCapabilities(result.sharedCapabilities),
            )

            channel.sendToServer(
                ClientAck(
                    protocolVersion = local.protocolVersion,
                    modVersion = IdeaWork.version(),
                    capabilities = local.capabilities,
                ),
            )
        }
    }

    private fun receiveAck(message: ClientAck, context: NetworkManager.PacketContext) {
        if (context.environment != Env.SERVER) {
            logger.warn("Ignoring a client acknowledgement received in the wrong environment")
            return
        }

        context.queue {
            val player = context.player as? ServerPlayer ?: return@queue
            val result = ProtocolNegotiation.negotiate(
                ProtocolNegotiation.localInfo(IdeaWork.version()),
                ProtocolInfo(message.protocolVersion, message.capabilities),
            )
            sessions[player.uuid] = result

            if (result.compatible) {
                logger.info(
                    "IdeaWork protocol handshake with {} succeeded (client mod {}, protocol {}, capabilities {})",
                    player.name.string,
                    message.modVersion,
                    result.protocolVersion,
                    ProtocolNegotiation.describeCapabilities(result.sharedCapabilities),
                )
                if (result.hasCapability(Capability.DIMENSION_SYNC)) {
                    val loaded = syncIdsProvider().filter { it.namespace == IdeaWork.MOD_ID }
                    if (loaded.isNotEmpty()) {
                        channel.sendToPlayer(
                            player,
                            DimensionSyncPacket(added = loaded, removed = emptyList()),
                        )
                    }
                }
                if (result.hasCapability(Capability.BIOME_SYNC)) {
                    val biomes = dynamicBiomesProvider()
                    if (biomes.isNotEmpty()) {
                        channel.sendToPlayer(
                            player,
                            BiomeSyncPacket(biomes.map { BiomeSyncEntry(it.id, it.rawId, it.spec) }),
                        )
                    }
                }
            } else {
                logger.warn(
                    "IdeaWork protocol handshake with {} failed: client protocol {} is incompatible with " +
                        "server protocol {}; feature capabilities are disabled for this session",
                    player.name.string,
                    message.protocolVersion,
                    ProtocolNegotiation.CURRENT_PROTOCOL,
                )
            }
        }
    }

    private fun receiveDimensionSync(message: DimensionSyncPacket, context: NetworkManager.PacketContext) {
        if (context.environment != Env.CLIENT) {
            logger.warn("Ignoring a dimension sync packet received in the wrong environment")
            return
        }

        context.queue {
            EnvExecutor.runInEnv(Env.CLIENT) {
                Runnable {
                    ClientDimensionSyncHandler.applySync(message.added, message.removed)
                }
            }
        }
    }

    private fun receiveVfxEvent(message: VfxEventPacket, context: NetworkManager.PacketContext) {
        if (context.environment != Env.CLIENT) {
            logger.warn("Ignoring a VFX event packet received in the wrong environment")
            return
        }

        context.queue {
            EnvExecutor.runInEnv(Env.CLIENT) {
                Runnable {
                    ClientVfxManager.handlePacket(message)
                }
            }
        }
    }

    private fun receiveBiomeSync(message: BiomeSyncPacket, context: NetworkManager.PacketContext) {
        if (context.environment != Env.CLIENT) {
            logger.warn("Ignoring a biome sync packet received in the wrong environment")
            return
        }

        context.queue {
            EnvExecutor.runInEnv(Env.CLIENT) {
                Runnable {
                    ClientBiomeSyncHandler.applySync(message.entries)
                }
            }
        }
    }
}
