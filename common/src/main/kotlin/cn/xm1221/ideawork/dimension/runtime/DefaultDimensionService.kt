package cn.xm1221.ideawork.dimension.runtime

import cn.xm1221.ideawork.IdeaWork
import cn.xm1221.ideawork.api.dimension.AccessMode
import cn.xm1221.ideawork.api.dimension.CustomStemResolverRegistry
import cn.xm1221.ideawork.api.dimension.DimensionHandle
import cn.xm1221.ideawork.api.dimension.DimensionLifetime
import cn.xm1221.ideawork.api.dimension.DimensionOperationResult
import cn.xm1221.ideawork.api.dimension.DimensionOperationStatus
import cn.xm1221.ideawork.api.dimension.DimensionPreset
import cn.xm1221.ideawork.api.dimension.DimensionService
import cn.xm1221.ideawork.api.dimension.DimensionSpec
import cn.xm1221.ideawork.api.dimension.EvacuationMode
import cn.xm1221.ideawork.api.dimension.EvacuationPolicy
import cn.xm1221.ideawork.dimension.acl.AclResult
import cn.xm1221.ideawork.dimension.acl.DimensionAclService
import cn.xm1221.ideawork.dimension.model.DimensionDiskCleaner
import cn.xm1221.ideawork.dimension.model.DimensionManifestRepository
import cn.xm1221.ideawork.dimension.model.DimensionRecord
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.RelativeMovement
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.dimension.LevelStem
import net.minecraft.world.level.levelgen.Heightmap
import org.apache.logging.log4j.LogManager
import java.util.UUID

/**
 * Default [DimensionService] implementation coordinating the manifest repository, ACL service,
 * runtime dimension registry, disk cleaner, and startup/shutdown reconciliation.
 */
internal class DefaultDimensionService(
    private val onDimensionUnloaded: (ResourceLocation) -> Unit = {},
) : DimensionService {
    private val logger = LogManager.getLogger("${IdeaWork.MOD_ID}/dimension-service")

    @Volatile
    private var manifestRepository: DimensionManifestRepository? = null

    @Volatile
    private var boundServer: MinecraftServer? = null

    fun attach(server: MinecraftServer, repository: DimensionManifestRepository) {
        boundServer = server
        manifestRepository = repository
    }

    fun detach(server: MinecraftServer) {
        if (boundServer === server) {
            boundServer = null
            manifestRepository = null
        }
    }

    fun isRecorded(id: ResourceLocation): Boolean =
        manifestRepository?.contains(id.toString()) ?: true

    fun findOwner(dimensionId: String): UUID? =
        manifestRepository?.find(dimensionId)?.owner

    override fun create(spec: DimensionSpec): DimensionOperationResult<DimensionHandle> {
        val manifest = manifestRepository ?: return notReady("IdeaWork dimension storage is not ready")
        val canonical = spec.id.toString()

        val createdRecord = synchronized(manifest) {
            if (manifest.contains(canonical)) {
                return DimensionOperationResult.failure(
                    DimensionOperationStatus.ALREADY_EXISTS,
                    "Dimension '$canonical' already exists.",
                )
            }
            val record = DimensionRecord(
                id = canonical,
                owner = spec.owner,
                lifetime = spec.lifetime,
                access = spec.access,
                trusted = linkedSetOf(),
                preset = spec.preset.name,
                mounted = false,
                createdAtEpochMs = System.currentTimeMillis(),
            )
            manifest.put(record)
            try {
                manifest.saveAll()
            } catch (e: RuntimeException) {
                manifest.remove(canonical)
                return DimensionOperationResult.failure(
                    DimensionOperationStatus.FAILED,
                    "Failed to persist new dimension '$canonical': ${failureMessage(e)}",
                )
            }
            record
        }

        if (!spec.mountImmediately) {
            return DimensionOperationResult.success(
                "Created dimension '$canonical' (${spec.lifetime.name.lowercase()}, ${spec.access.name.lowercase()}, unmounted).",
                toHandle(createdRecord, boundServer),
            )
        }

        val server = activeServerOrNull() ?: return DimensionOperationResult.success(
            "Created dimension '$canonical' (server not active yet; skipping immediate mount).",
            toHandle(createdRecord, null),
        )
        if (!server.isSameThread) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.WRONG_THREAD,
                "Created record '$canonical' but mountImmediately must run on the server thread.",
            )
        }

        val customStem = spec.customStemFactory?.let { factory ->
            try {
                factory(server)
            } catch (t: Throwable) {
                return DimensionOperationResult.failure(
                    DimensionOperationStatus.FAILED,
                    "Created record '$canonical' but customStemFactory failed: ${failureMessage(t)}",
                )
            }
        }

        val mounted = mount(spec.id, customStem)
        if (!mounted.isSuccess) {
            return DimensionOperationResult.failure(
                mounted.status,
                "Created record '$canonical', but immediate mount failed: ${mounted.message}",
            )
        }
        return DimensionOperationResult.success(
            "Created and mounted dimension '$canonical' (${spec.preset.name}, ${spec.lifetime.name.lowercase()}).",
            mounted.value,
        )
    }

    override fun mount(
        id: ResourceLocation,
        customStem: LevelStem?,
    ): DimensionOperationResult<DimensionHandle> {
        val canonical = canonicalOrNull(id) ?: return invalidId(id)
        val manifest = manifestRepository ?: return notReady("IdeaWork dimension storage is not ready")
        val record = synchronized(manifest) { manifest.find(canonical) }
            ?: return notFound(canonical)
        val server = activeServerOrNull() ?: return notReady("IdeaWork server runtime is not active")
        if (!server.isSameThread) {
            return wrongThread("mount")
        }

        val stem = customStem
            ?: CustomStemResolverRegistry.resolve(server, id)
            ?: try {
                DimensionStemFactory.createStem(server, record.preset)
            } catch (t: Throwable) {
                return DimensionOperationResult.failure(
                    DimensionOperationStatus.FAILED,
                    "Cannot build stem for '$canonical' using preset '${record.preset}': ${failureMessage(t)}",
                )
            }

        val runtimeResult = try {
            IdeaWorkDimensionRuntime.mountDimension(server, id, stem)
        } catch (t: Throwable) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.FAILED,
                "Failed to mount '$canonical': ${failureMessage(t)}",
            )
        }

        return when (runtimeResult.status) {
            DimensionRuntimeStatus.SUCCESS -> {
                markMounted(manifest, record, true)
                DimensionOperationResult.success(
                    "Mounted '$canonical'.",
                    toHandle(record, server),
                )
            }
            DimensionRuntimeStatus.ALREADY_LOADED -> {
                markMounted(manifest, record, true)
                DimensionOperationResult.unchanged(
                    "Dimension '$canonical' is already mounted.",
                    toHandle(record, server),
                )
            }
            else -> DimensionOperationResult.failure(
                mapRuntimeStatus(runtimeResult.status),
                runtimeResult.message,
            )
        }
    }

    override fun unmount(
        id: ResourceLocation,
        save: Boolean,
        evacuationPolicy: EvacuationPolicy,
    ): DimensionOperationResult<DimensionHandle> {
        val canonical = canonicalOrNull(id) ?: return invalidId(id)
        val manifest = manifestRepository ?: return notReady("IdeaWork dimension storage is not ready")
        val record = synchronized(manifest) { manifest.find(canonical) }
            ?: return notFound(canonical)
        val server = activeServerOrNull() ?: return notReady("IdeaWork server runtime is not active")
        if (!server.isSameThread) {
            return wrongThread("unmount")
        }

        val level = server.getLevel(levelKeyOf(id))
        if (level == null) {
            markMounted(manifest, record, false)
            return DimensionOperationResult.failure(
                DimensionOperationStatus.NOT_MOUNTED,
                "Dimension '$canonical' is not mounted.",
            )
        }

        if (level.players().isNotEmpty()) {
            when (evacuationPolicy.mode) {
                EvacuationMode.REFUSE_IF_OCCUPIED -> {
                    return DimensionOperationResult.failure(
                        DimensionOperationStatus.HAS_PLAYERS,
                        "Cannot unmount '$canonical' while ${level.players().size} player(s) are inside it.",
                    )
                }
                EvacuationMode.EVACUATE_TO_FALLBACK -> {
                    val evacuated = evacuatePlayers(server, level, evacuationPolicy.fallbackDimension)
                    if (!evacuated.isSuccess) {
                        return DimensionOperationResult.failure(evacuated.status, evacuated.message)
                    }
                }
            }
        }

        val runtimeResult = try {
            IdeaWorkDimensionRuntime.unmountDimension(server, id, save)
        } catch (t: Throwable) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.FAILED,
                "Failed to unmount '$canonical': ${failureMessage(t)}",
            )
        }

        if (!runtimeResult.isSuccess) {
            return DimensionOperationResult.failure(
                mapRuntimeStatus(runtimeResult.status),
                runtimeResult.message,
            )
        }

        markMounted(manifest, record, false)
        onDimensionUnloaded(id)
        return DimensionOperationResult.success(
            "Unmounted '$canonical' (manifest record kept).",
            toHandle(record, server),
        )
    }

    override fun destroy(
        id: ResourceLocation,
        evacuationPolicy: EvacuationPolicy,
    ): DimensionOperationResult<Unit> {
        val canonical = canonicalOrNull(id) ?: return invalidId(id)
        val manifest = manifestRepository ?: return notReady("IdeaWork dimension storage is not ready")
        if (!synchronized(manifest) { manifest.contains(canonical) }) {
            return notFound(canonical)
        }
        val server = activeServerOrNull() ?: return notReady("IdeaWork server runtime is not active")
        if (!server.isSameThread) {
            return wrongThread("destroy")
        }

        if (server.getLevel(levelKeyOf(id)) != null) {
            val unmountResult = unmount(id, save = false, evacuationPolicy = evacuationPolicy)
            if (!unmountResult.isSuccess && unmountResult.status != DimensionOperationStatus.NOT_MOUNTED) {
                return DimensionOperationResult.failure(
                    unmountResult.status,
                    "Cannot destroy '$canonical' while unmount failed: ${unmountResult.message}",
                )
            }
        }

        synchronized(manifest) {
            val removed = manifest.remove(canonical)
            if (removed != null) {
                try {
                    manifest.saveAll()
                } catch (e: RuntimeException) {
                    manifest.put(removed)
                    return DimensionOperationResult.failure(
                        DimensionOperationStatus.FAILED,
                        "Failed to remove '$canonical' from manifest: ${failureMessage(e)}",
                    )
                }
            }
        }

        val worldRoot = IdeaWorkDimensionRuntime.worldRootOrNull(server)
        val deletedDisk = if (worldRoot != null) {
            try {
                DimensionDiskCleaner.deleteManagedDimensionDirectory(worldRoot, canonical)
            } catch (t: Throwable) {
                return DimensionOperationResult.failure(
                    DimensionOperationStatus.FAILED,
                    "Removed '$canonical' from manifest, but disk cleanup failed: ${failureMessage(t)}",
                )
            }
        } else {
            false
        }

        return DimensionOperationResult.success(
            if (deletedDisk) {
                "Destroyed dimension '$canonical' and deleted its world directory."
            } else {
                "Destroyed dimension '$canonical' (no on-disk chunk directory existed)."
            },
            Unit,
        )
    }

    override fun teleportPlayer(
        id: ResourceLocation,
        player: ServerPlayer,
        checkAcl: Boolean,
    ): DimensionOperationResult<BlockPos> {
        val canonical = canonicalOrNull(id) ?: return invalidId(id)
        val manifest = manifestRepository ?: return notReady("IdeaWork dimension storage is not ready")
        val record = synchronized(manifest) { manifest.find(canonical) }
            ?: return notFound(canonical)
        val server = activeServerOrNull() ?: return notReady("IdeaWork server runtime is not active")
        if (server !== player.server) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.FAILED,
                "Player is not connected to the active IdeaWork server.",
            )
        }
        if (!server.isSameThread) {
            return wrongThread("teleportPlayer")
        }

        if (checkAcl) {
            val allowed = DimensionAclService.canEnter(
                record,
                player.uuid,
                player.hasPermissions(OPERATOR_PERMISSION_LEVEL),
            )
            if (!allowed) {
                return DimensionOperationResult.failure(
                    DimensionOperationStatus.PERMISSION_DENIED,
                    "Player '${player.gameProfile.name}' is not allowed to enter '$canonical'.",
                )
            }
        }

        val level = server.getLevel(levelKeyOf(id))
            ?: return DimensionOperationResult.failure(
                DimensionOperationStatus.NOT_MOUNTED,
                "Dimension '$canonical' is not mounted.",
            )

        val landing = findOrPrepareLanding(level, record.preset)
            ?: return DimensionOperationResult.failure(
                DimensionOperationStatus.FAILED,
                "Could not find a safe landing position in '$canonical'.",
            )

        val teleported = try {
            player.teleportTo(
                level,
                landing.x + 0.5,
                landing.y.toDouble(),
                landing.z + 0.5,
                emptySet<RelativeMovement>(),
                player.yRot,
                player.xRot,
            )
        } catch (t: Throwable) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.FAILED,
                "Teleporting into '$canonical' failed: ${failureMessage(t)}",
            )
        }

        if (!teleported || player.level().dimension() != level.dimension()) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.FAILED,
                "Server did not complete teleport into '$canonical'.",
            )
        }

        return DimensionOperationResult.success(
            "Teleported '${player.gameProfile.name}' to '$canonical' at ${landing.x}, ${landing.y}, ${landing.z}.",
            landing,
        )
    }

    override fun returnPlayerToOverworld(player: ServerPlayer): DimensionOperationResult<BlockPos> {
        val server = player.server
        if (!server.isSameThread) {
            return wrongThread("returnPlayerToOverworld")
        }
        if (player.level().dimension() == Level.OVERWORLD) {
            return DimensionOperationResult.unchanged(
                "Already in the overworld.",
                player.blockPosition(),
            )
        }

        val overworld = server.overworld()
        val landing = findLanding(overworld) ?: overworld.sharedSpawnPos
        val teleported = try {
            player.teleportTo(
                overworld,
                landing.x + 0.5,
                landing.y.toDouble(),
                landing.z + 0.5,
                emptySet<RelativeMovement>(),
                player.yRot,
                player.xRot,
            )
        } catch (t: Throwable) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.FAILED,
                "Teleporting back to the overworld failed: ${failureMessage(t)}",
            )
        }

        if (!teleported || player.level().dimension() != Level.OVERWORLD) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.FAILED,
                "Server did not complete teleport back to the overworld.",
            )
        }

        return DimensionOperationResult.success(
            "Returned '${player.gameProfile.name}' to the overworld at ${landing.x}, ${landing.y}, ${landing.z}.",
            landing,
        )
    }

    override fun setAccess(id: ResourceLocation, access: AccessMode): DimensionOperationResult<DimensionHandle> {
        val canonical = canonicalOrNull(id) ?: return invalidId(id)
        val manifest = manifestRepository ?: return notReady("IdeaWork dimension storage is not ready")

        return synchronized(manifest) {
            val record = manifest.find(canonical) ?: return notFound(canonical)
            val previous = record.access
            when (DimensionAclService.setAccess(record, access)) {
                AclResult.REJECTED_PRIVATE_REQUIRES_OWNER -> DimensionOperationResult.failure(
                    DimensionOperationStatus.PRIVATE_REQUIRES_OWNER,
                    "Dimension '$canonical' has no owner and cannot be made PRIVATE.",
                )
                AclResult.UNCHANGED -> DimensionOperationResult.unchanged(
                    "Dimension '$canonical' already has ${access.name.lowercase()} access.",
                    toHandle(record, boundServer),
                )
                AclResult.APPLIED -> {
                    try {
                        manifest.saveAll()
                    } catch (e: RuntimeException) {
                        record.access = previous
                        return DimensionOperationResult.failure(
                            DimensionOperationStatus.FAILED,
                            "Failed to save access change for '$canonical': ${failureMessage(e)}",
                        )
                    }
                    DimensionOperationResult.success(
                        "Dimension '$canonical' access is now ${access.name.lowercase()}.",
                        toHandle(record, boundServer),
                    )
                }
            }
        }
    }

    override fun allowPlayer(id: ResourceLocation, playerId: UUID): DimensionOperationResult<DimensionHandle> =
        setTrusted(id, playerId, trusted = true)

    override fun denyPlayer(id: ResourceLocation, playerId: UUID): DimensionOperationResult<DimensionHandle> =
        setTrusted(id, playerId, trusted = false)

    override fun canEnter(id: ResourceLocation, playerId: UUID, isOp: Boolean): Boolean {
        val canonical = canonicalOrNull(id) ?: return false
        val manifest = manifestRepository ?: return false
        val record = synchronized(manifest) { manifest.find(canonical) } ?: return false
        return DimensionAclService.canEnter(record, playerId, isOp)
    }

    override fun find(id: ResourceLocation): DimensionHandle? {
        val canonical = canonicalOrNull(id) ?: return null
        val manifest = manifestRepository ?: return null
        val record = synchronized(manifest) { manifest.find(canonical)?.copy(trusted = LinkedHashSet(manifest.find(canonical)!!.trusted)) }
            ?: return null
        return toHandle(record, boundServer)
    }

    override fun list(): List<DimensionHandle> {
        val manifest = manifestRepository ?: return emptyList()
        val server = boundServer
        return synchronized(manifest) {
            manifest.all()
                .sortedBy { it.id }
                .map { toHandle(it, server) }
        }
    }

    override fun isMounted(id: ResourceLocation): Boolean {
        val server = activeServerOrNull() ?: return false
        return server.getLevel(levelKeyOf(id)) != null
    }

    fun restorePersistentDimensions(server: MinecraftServer) {
        if (boundServer !== server) {
            return
        }
        val manifest = manifestRepository ?: return
        val toRestore = synchronized(manifest) {
            manifest.all()
                .filter { it.lifetime == DimensionLifetime.PERSISTENT && it.mounted }
                .sortedBy { it.id }
        }
        if (toRestore.isEmpty()) {
            return
        }

        var restored = 0
        for (record in toRestore) {
            val id = ResourceLocation.tryParse(record.id) ?: continue
            val result = mount(id, null)
            if (result.isSuccess) {
                restored++
            } else {
                logger.warn("Failed to restore persistent dimension '{}': {}", record.id, result.message)
            }
        }
        logger.info("Restored {}/{} persistent IdeaWork dimension(s)", restored, toRestore.size)
    }

    fun cleanupEphemeralDimensions(server: MinecraftServer) {
        if (boundServer !== server) {
            return
        }
        val manifest = manifestRepository ?: return
        val ephemerals = synchronized(manifest) {
            manifest.all()
                .filter { it.lifetime == DimensionLifetime.EPHEMERAL }
                .sortedBy { it.id }
        }
        if (ephemerals.isEmpty()) {
            return
        }

        var cleaned = 0
        for (record in ephemerals) {
            val id = ResourceLocation.tryParse(record.id) ?: continue
            val result = destroy(id, EvacuationPolicy.EVACUATE_TO_OVERWORLD)
            if (result.isSuccess) {
                cleaned++
            } else {
                logger.warn("Failed to clean up ephemeral dimension '{}': {}", record.id, result.message)
            }
        }
        logger.info("Cleaned up {}/{} ephemeral IdeaWork dimension(s) on shutdown", cleaned, ephemerals.size)
    }

    fun handleDimensionChange(
        player: ServerPlayer,
        oldDimension: ResourceKey<Level>,
        newDimension: ResourceKey<Level>,
    ) {
        val id = newDimension.location()
        if (id.namespace != DimensionRecord.MANAGED_NAMESPACE) {
            return
        }
        val manifest = manifestRepository ?: return
        val record = synchronized(manifest) { manifest.find(id.toString()) } ?: return
        val allowed = DimensionAclService.canEnter(
            record,
            player.uuid,
            player.hasPermissions(OPERATOR_PERMISSION_LEVEL),
        )
        if (allowed) {
            return
        }

        val server = player.server
        server.execute {
            if (player.isRemoved || player.level().dimension() != newDimension) {
                return@execute
            }
            val fallback = if (oldDimension != newDimension && server.getLevel(oldDimension) != null) {
                oldDimension
            } else {
                Level.OVERWORLD
            }
            val targetLevel = server.getLevel(fallback) ?: server.overworld()
            val landing = findLanding(targetLevel) ?: targetLevel.sharedSpawnPos
            player.teleportTo(
                targetLevel,
                landing.x + 0.5,
                landing.y.toDouble(),
                landing.z + 0.5,
                emptySet<RelativeMovement>(),
                player.yRot,
                player.xRot,
            )
            player.sendSystemMessage(
                Component.translatable("ideawork.acl.denied_entry", id.toString()),
            )
        }
    }

    private fun setTrusted(
        id: ResourceLocation,
        playerId: UUID,
        trusted: Boolean,
    ): DimensionOperationResult<DimensionHandle> {
        val canonical = canonicalOrNull(id) ?: return invalidId(id)
        val manifest = manifestRepository ?: return notReady("IdeaWork dimension storage is not ready")

        return synchronized(manifest) {
            val record = manifest.find(canonical) ?: return notFound(canonical)
            val wasTrusted = record.trusted.contains(playerId)
            val applied = DimensionAclService.setTrusted(record, playerId, trusted)
            if (applied == AclResult.UNCHANGED) {
                val msg = if (trusted) {
                    "Player $playerId is already allowed in '$canonical'."
                } else {
                    "Player $playerId is already denied in '$canonical'."
                }
                return DimensionOperationResult.unchanged(msg, toHandle(record, boundServer))
            }

            try {
                manifest.saveAll()
            } catch (e: RuntimeException) {
                DimensionAclService.setTrusted(record, playerId, wasTrusted)
                return DimensionOperationResult.failure(
                    DimensionOperationStatus.FAILED,
                    "Failed to save trusted list for '$canonical': ${failureMessage(e)}",
                )
            }

            val msg = if (trusted) {
                "Allowed player $playerId to enter '$canonical'."
            } else {
                "Denied player $playerId access to '$canonical'."
            }
            DimensionOperationResult.success(msg, toHandle(record, boundServer))
        }
    }

    private fun evacuatePlayers(
        server: MinecraftServer,
        sourceLevel: ServerLevel,
        requestedFallback: ResourceKey<Level>,
    ): DimensionOperationResult<Unit> {
        val targetKey = if (requestedFallback == sourceLevel.dimension() || server.getLevel(requestedFallback) == null) {
            Level.OVERWORLD
        } else {
            requestedFallback
        }
        val targetLevel = server.getLevel(targetKey) ?: server.overworld()
        val landing = findLanding(targetLevel) ?: targetLevel.sharedSpawnPos

        for (player in sourceLevel.players().toList()) {
            val moved = try {
                player.teleportTo(
                    targetLevel,
                    landing.x + 0.5,
                    landing.y.toDouble(),
                    landing.z + 0.5,
                    emptySet<RelativeMovement>(),
                    player.yRot,
                    player.xRot,
                )
            } catch (t: Throwable) {
                return DimensionOperationResult.failure(
                    DimensionOperationStatus.FAILED,
                    "Failed to evacuate '${player.gameProfile.name}': ${failureMessage(t)}",
                )
            }
            if (!moved || player.level().dimension() == sourceLevel.dimension()) {
                return DimensionOperationResult.failure(
                    DimensionOperationStatus.FAILED,
                    "Player '${player.gameProfile.name}' remained in '${sourceLevel.dimension().location()}' after evacuation.",
                )
            }
        }
        return DimensionOperationResult.success("Evacuated all players.", Unit)
    }

    private fun markMounted(
        manifest: DimensionManifestRepository,
        record: DimensionRecord,
        mounted: Boolean,
    ) {
        synchronized(manifest) {
            if (record.mounted == mounted) {
                return
            }
            val previous = record.mounted
            record.mounted = mounted
            try {
                manifest.saveAll()
            } catch (e: RuntimeException) {
                record.mounted = previous
                logger.warn("Failed to persist mounted=$mounted for '{}': {}", record.id, e.message)
            }
        }
    }

    private fun findOrPrepareLanding(level: ServerLevel, presetName: String): BlockPos? {
        findLanding(level)?.let { return it }
        if (DimensionPreset.parseOrNull(presetName) == DimensionPreset.VOID) {
            val baseY = 63
            for (dx in -1..1) {
                for (dz in -1..1) {
                    val floorPos = BlockPos(dx, baseY, dz)
                    if (level.getBlockState(floorPos).isAir) {
                        level.setBlockAndUpdate(floorPos, Blocks.STONE.defaultBlockState())
                    }
                }
            }
            return BlockPos(0, baseY + 1, 0)
        }
        return null
    }

    private fun findLanding(level: ServerLevel): BlockPos? {
        val spawn = level.sharedSpawnPos
        val candidates = listOf(
            spawn.x to spawn.z,
            spawn.x + 8 to spawn.z,
            spawn.x - 8 to spawn.z,
            spawn.x to spawn.z + 8,
            spawn.x to spawn.z - 8,
            spawn.x + 16 to spawn.z + 16,
            spawn.x - 16 to spawn.z + 16,
            spawn.x + 16 to spawn.z - 16,
            spawn.x - 16 to spawn.z - 16,
        )
        for ((x, z) in candidates) {
            surfaceAt(level, x, z)?.let { return it }
        }
        if (spawn.x != 0 || spawn.z != 0) {
            surfaceAt(level, 0, 0)?.let { return it }
        }
        return null
    }

    private fun surfaceAt(level: ServerLevel, x: Int, z: Int): BlockPos? {
        if (x < -30_000_000 || x >= 30_000_000 || z < -30_000_000 || z >= 30_000_000) {
            return null
        }
        try {
            level.getChunk(x shr 4, z shr 4)
        } catch (_: Throwable) {
            return null
        }

        var y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z)
        if (y < level.minBuildHeight + 1) {
            y = level.minBuildHeight + 1
        }
        val limit = level.maxBuildHeight - 2
        while (y <= limit) {
            val pos = BlockPos(x, y, z)
            if (!level.isInWorldBounds(pos)) {
                return null
            }
            val below = level.getBlockState(pos.below())
            val feet = level.getBlockState(pos)
            val head = level.getBlockState(pos.above())
            if (!below.isAir && feet.isAir && head.isAir) {
                return pos
            }
            y++
        }
        return null
    }

    private fun toHandle(record: DimensionRecord, server: MinecraftServer?): DimensionHandle {
        val id = ResourceLocation(record.id)
        val level = server?.getLevel(ResourceKey.create(Registries.DIMENSION, id))
        return DimensionHandle(
            id = id,
            owner = record.owner,
            lifetime = record.lifetime,
            access = record.access,
            trusted = record.trusted.toSet(),
            preset = record.preset,
            mounted = level != null,
            playerCount = level?.players()?.size ?: 0,
            createdAtEpochMs = record.createdAtEpochMs,
        )
    }

    private fun activeServerOrNull(): MinecraftServer? {
        val runtimeServer = IdeaWorkDimensionRuntime.currentServerOrNull()
        val bound = boundServer
        return if (runtimeServer != null && runtimeServer === bound) runtimeServer else null
    }

    private fun mapRuntimeStatus(status: DimensionRuntimeStatus): DimensionOperationStatus =
        when (status) {
            DimensionRuntimeStatus.SUCCESS -> DimensionOperationStatus.SUCCESS
            DimensionRuntimeStatus.ALREADY_LOADED -> DimensionOperationStatus.ALREADY_MOUNTED
            DimensionRuntimeStatus.NOT_LOADED -> DimensionOperationStatus.NOT_MOUNTED
            DimensionRuntimeStatus.NOT_STARTED,
            DimensionRuntimeStatus.WRONG_SERVER -> DimensionOperationStatus.NOT_READY
            DimensionRuntimeStatus.WRONG_THREAD -> DimensionOperationStatus.WRONG_THREAD
            DimensionRuntimeStatus.INVALID_ID -> DimensionOperationStatus.INVALID_ARGUMENT
            DimensionRuntimeStatus.HAS_PLAYERS -> DimensionOperationStatus.HAS_PLAYERS
            DimensionRuntimeStatus.REGISTRY_CONFLICT,
            DimensionRuntimeStatus.FAILED -> DimensionOperationStatus.FAILED
        }

    private fun canonicalOrNull(id: ResourceLocation): String? {
        val text = id.toString()
        return text.takeIf { DimensionRecord.isValidId(it) }
    }

    private fun <T> invalidId(id: ResourceLocation): DimensionOperationResult<T> =
        DimensionOperationResult.failure(
            DimensionOperationStatus.INVALID_ARGUMENT,
            "Invalid dimension id '$id'; expected canonical '${DimensionRecord.MANAGED_NAMESPACE}:<path>'.",
        )

    private fun <T> notReady(message: String): DimensionOperationResult<T> =
        DimensionOperationResult.failure(DimensionOperationStatus.NOT_READY, message)

    private fun <T> notFound(canonical: String): DimensionOperationResult<T> =
        DimensionOperationResult.failure(
            DimensionOperationStatus.NOT_FOUND,
            "Dimension '$canonical' is not recorded in the IdeaWork manifest.",
        )

    private fun <T> wrongThread(action: String): DimensionOperationResult<T> =
        DimensionOperationResult.failure(
            DimensionOperationStatus.WRONG_THREAD,
            "DimensionService.$action must run on the server thread.",
        )

    private fun failureMessage(t: Throwable): String =
        t.message ?: t.javaClass.simpleName

    private companion object {
        const val OPERATOR_PERMISSION_LEVEL: Int = 2
    }
}
