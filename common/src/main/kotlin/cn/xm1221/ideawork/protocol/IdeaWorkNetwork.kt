package cn.xm1221.ideawork.protocol

import cn.xm1221.ideawork.IdeaWork
import dev.architectury.event.events.common.PlayerEvent
import dev.architectury.networking.NetworkChannel
import dev.architectury.networking.NetworkManager
import dev.architectury.utils.Env
import net.minecraft.resources.ResourceLocation
import org.apache.logging.log4j.LogManager
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * M0 protocol foundation: a versioned server-to-client greeting and a client acknowledgement.
 *
 * The handshake is intentionally independent from game features. A failed negotiation disables
 * capabilities for that session; it never kicks a player or crashes a connection by itself.
 */
internal object IdeaWorkNetwork {
    private val logger = LogManager.getLogger("${IdeaWork.MOD_ID}/network")
    private val channel: NetworkChannel = NetworkChannel.create(ResourceLocation(IdeaWork.MOD_ID, "protocol"))
    private val sessions = ConcurrentHashMap<UUID, NegotiationResult>()

    @Volatile
    private var registered = false

    fun initialize() {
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
            val player = context.player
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
}
