package cn.xm1221.ideawork.dimension.runtime

import cn.xm1221.ideawork.protocol.IdeaWorkNetwork
import net.minecraft.Util
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.progress.ChunkProgressListener
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.CustomSpawner
import net.minecraft.world.level.Level
import net.minecraft.world.level.biome.BiomeManager
import net.minecraft.world.level.border.BorderChangeListener
import net.minecraft.world.level.chunk.ChunkStatus
import net.minecraft.world.level.dimension.LevelStem
import net.minecraft.world.level.storage.DerivedLevelData
import net.minecraft.world.level.storage.LevelResource
import net.minecraft.world.level.storage.LevelStorageSource
import org.apache.logging.log4j.LogManager
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * Server-thread coordinator for runtime dimension registrations in the `ideawork` namespace.
 *
 * All mutating methods are synchronized and must be entered on the live server thread. [start] and
 * [stop] are idempotent for the same server; [stop] leaves mounted levels in the server's map so
 * vanilla shutdown saves and closes them normally, while cleaning up registered world-border
 * delegate listeners.
 */
object IdeaWorkDimensionRuntime {
    const val MANAGED_NAMESPACE: String = "ideawork"

    private val logger = LogManager.getLogger("$MANAGED_NAMESPACE/dimension-runtime")
    private val borderListeners = ConcurrentHashMap<ResourceKey<Level>, BorderChangeListener>()

    @Volatile
    private var bridge: PlatformDimensionBridge? = null

    @Volatile
    private var recordedPredicate: RecordedDimensionPredicate? = null

    @Volatile
    private var unrecordedHandler: UnrecordedDimensionHandler? = null

    @Volatile
    private var activeServer: MinecraftServer? = null

    @Volatile
    private var cachedStorageField: Field? = null

    /**
     * Installs the loader bridge. Repeated installation of the same bridge is a no-op. Replacing a
     * different bridge is refused while a server is active.
     */
    @JvmStatic
    @Synchronized
    fun installBridge(bridge: PlatformDimensionBridge) {
        val existing = this.bridge
        if (existing === bridge) {
            return
        }
        if (existing != null && activeServer != null) {
            throw IllegalStateException("Cannot replace the PlatformDimensionBridge while a server is active")
        }
        this.bridge = bridge
    }

    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun configure(
        isRecorded: RecordedDimensionPredicate,
        onUnrecorded: UnrecordedDimensionHandler? = null,
    ) {
        recordedPredicate = isRecorded
        unrecordedHandler = onUnrecorded
    }

    @JvmStatic
    @Synchronized
    fun setRecordedDimensionPredicate(predicate: RecordedDimensionPredicate?) {
        recordedPredicate = predicate
    }

    @JvmStatic
    @Synchronized
    fun setUnrecordedDimensionHandler(handler: UnrecordedDimensionHandler?) {
        unrecordedHandler = handler
    }

    @JvmStatic
    @Synchronized
    fun start(server: MinecraftServer) {
        val existing = activeServer
        if (existing === server) {
            return
        }
        if (existing != null) {
            throw IllegalStateException("IdeaWorkDimensionRuntime is already started for another server")
        }
        if (bridge == null) {
            throw IllegalStateException("No PlatformDimensionBridge is installed; install the loader bridge before start")
        }
        if (!server.isSameThread) {
            throw IllegalStateException("IdeaWorkDimensionRuntime.start must be called on the server thread")
        }

        activeServer = server
        try {
            scanUnrecorded(server)
        } catch (t: Throwable) {
            activeServer = null
            throw t
        }
    }

    @JvmStatic
    @Synchronized
    fun stop(server: MinecraftServer) {
        if (activeServer === server) {
            runCatching {
                val overworldBorder = server.overworld().worldBorder
                for (listener in borderListeners.values) {
                    overworldBorder.removeListener(listener)
                }
            }
            borderListeners.clear()
            activeServer = null
        }
    }

    @JvmStatic
    @Synchronized
    fun rescanUnrecordedDimensions(server: MinecraftServer): Boolean {
        if (activeServer !== server) {
            throw IllegalStateException("Cannot rescan: the runtime is not started for this server")
        }
        if (!server.isSameThread) {
            throw IllegalStateException("IdeaWorkDimensionRuntime.rescanUnrecordedDimensions must be called on the server thread")
        }
        if (recordedPredicate == null) {
            return false
        }
        scanUnrecorded(server)
        return true
    }

    @JvmStatic
    @Synchronized
    fun currentServerOrNull(): MinecraftServer? = activeServer

    @JvmStatic
    @Synchronized
    fun loadedDimensionIdsForSync(): List<ResourceLocation> {
        val server = activeServer ?: return emptyList()
        return server.allLevels.asSequence()
            .map { it.dimension().location() }
            .filter { it.namespace == MANAGED_NAMESPACE }
            .distinct()
            .sortedBy { it.toString() }
            .toList()
    }

    @JvmStatic
    @Synchronized
    fun isActiveOnServerThread(server: MinecraftServer): Boolean =
        activeServer === server && server.isSameThread

    internal fun worldRootOrNull(server: MinecraftServer): Path? =
        runCatching { server.getWorldPath(LevelResource.ROOT) }.getOrNull()

    /**
     * Registers a fresh [LevelStem] copy as `ideawork:<id>` and creates/publishes the matching
     * [ServerLevel].
     */
    @JvmStatic
    @Synchronized
    fun mountDimension(
        server: MinecraftServer,
        id: ResourceLocation,
        stem: LevelStem,
    ): DimensionRuntimeResult {
        lifecycleFailure(server)?.let { return it.withId(id) }
        if (id.namespace != MANAGED_NAMESPACE) {
            return failure(DimensionRuntimeStatus.INVALID_ID, "Only the $MANAGED_NAMESPACE namespace may be mounted: $id", id)
        }
        val platform = bridge ?: return failure(DimensionRuntimeStatus.FAILED, "No PlatformDimensionBridge is installed", id)

        // Always create a distinct LevelStem object so MappedRegistry's identity maps never collide
        // with builtin stems (e.g., minecraft:overworld).
        val uniqueStem = LevelStem(stem.type(), stem.generator())
        val stemKey = levelStemKeyOf(id)
        val levelKey = levelKeyOf(id)
        val registry = try {
            server.registryAccess().registryOrThrow(Registries.LEVEL_STEM)
        } catch (t: Throwable) {
            return failure(DimensionRuntimeStatus.FAILED, "Cannot access the LEVEL_STEM registry: ${t.message}", id)
        }

        val existingLevel = server.getLevel(levelKey)
        if (existingLevel != null) {
            return DimensionRuntimeResult(
                DimensionRuntimeStatus.ALREADY_LOADED,
                "Dimension $id is already loaded",
                id,
                registry.get(stemKey) ?: uniqueStem,
            )
        }

        val existingStem = registry.get(stemKey)
        if (existingStem != null && existingStem != uniqueStem) {
            return failure(
                DimensionRuntimeStatus.REGISTRY_CONFLICT,
                "LevelStem $stemKey is already registered with a different definition",
                id,
            )
        }

        var registeredHere = false
        if (existingStem == null) {
            val added = try {
                platform.registerLevelStem(server, stemKey, uniqueStem)
            } catch (t: Throwable) {
                return failure(DimensionRuntimeStatus.FAILED, "Failed to register LevelStem $stemKey: ${t.message}", id)
            }
            if (!added) {
                return failure(DimensionRuntimeStatus.REGISTRY_CONFLICT, "Platform refused to register LevelStem $stemKey", id)
            }
            registeredHere = true

            val registered = try {
                registry.get(stemKey)
            } catch (t: Throwable) {
                val rollback = rollbackRegistration(platform, server, stemKey, registeredHere)
                return failure(DimensionRuntimeStatus.FAILED, "Cannot verify LevelStem $stemKey after registration: ${t.message}$rollback", id)
            }
            if (registered == null) {
                val rollback = rollbackRegistration(platform, server, stemKey, registeredHere)
                return failure(DimensionRuntimeStatus.FAILED, "LevelStem $stemKey is absent after registration$rollback", id)
            }
        }

        val registeredStem = registry.get(stemKey) ?: uniqueStem
        val level = try {
            createLevel(server, levelKey, registeredStem)
        } catch (t: Throwable) {
            val rollback = rollbackRegistration(platform, server, stemKey, registeredHere)
            return failure(DimensionRuntimeStatus.FAILED, "Failed to create ServerLevel for $id: ${t.message}$rollback", id)
        }

        val borderListener = BorderChangeListener.DelegateBorderChangeListener(level.worldBorder)
        server.overworld().worldBorder.addListener(borderListener)
        borderListeners[levelKey] = borderListener

        val attached = try {
            platform.attachLevel(server, level)
        } catch (t: Throwable) {
            detachBorderListener(server, levelKey)
            closeQuietly(level)
            val rollback = rollbackRegistration(platform, server, stemKey, registeredHere)
            return failure(DimensionRuntimeStatus.FAILED, "Failed to attach ServerLevel for $id: ${t.message}$rollback", id)
        }
        if (!attached) {
            detachBorderListener(server, levelKey)
            closeQuietly(level)
            val rollback = rollbackRegistration(platform, server, stemKey, registeredHere)
            return failure(DimensionRuntimeStatus.FAILED, "Platform refused to attach ServerLevel for $id$rollback", id)
        }

        try {
            platform.notifyLevelLoaded(server, level)
        } catch (t: Throwable) {
            val detachFailure = runCatching { platform.detachLevel(server, level) }.exceptionOrNull()
            detachBorderListener(server, levelKey)
            runCatching { level.close() }
            val rollback = rollbackRegistration(platform, server, stemKey, registeredHere)
            val detachNote = detachFailure?.let { "; detach rollback failed: ${it.message}" } ?: ""
            return failure(
                DimensionRuntimeStatus.FAILED,
                "World-load notification failed for $id after attaching: ${t.message}$detachNote$rollback",
                id,
            )
        }

        IdeaWorkNetwork.broadcastDimensionAdded(server, id)
        logger.info("Mounted runtime dimension $id")
        return DimensionRuntimeResult(DimensionRuntimeStatus.SUCCESS, "Mounted runtime dimension $id", id, registeredStem)
    }

    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun unmountDimension(
        server: MinecraftServer,
        id: ResourceLocation,
        save: Boolean = true,
    ): DimensionRuntimeResult {
        lifecycleFailure(server)?.let { return it.withId(id) }
        if (id.namespace != MANAGED_NAMESPACE) {
            return failure(DimensionRuntimeStatus.INVALID_ID, "Only the $MANAGED_NAMESPACE namespace may be unmounted: $id", id)
        }
        val platform = bridge ?: return failure(DimensionRuntimeStatus.FAILED, "No PlatformDimensionBridge is installed", id)

        val levelKey = levelKeyOf(id)
        val stemKey = levelStemKeyOf(id)
        val level = server.getLevel(levelKey)
            ?: return failure(DimensionRuntimeStatus.NOT_LOADED, "Dimension $id is not loaded", id)

        if (level.players().isNotEmpty()) {
            return failure(
                DimensionRuntimeStatus.HAS_PLAYERS,
                "Cannot unmount $id while ${level.players().size} player(s) are still in it",
                id,
            )
        }

        if (save) {
            try {
                level.save(null, true, false)
            } catch (t: Throwable) {
                return failure(DimensionRuntimeStatus.FAILED, "Failed to save $id; nothing was detached: ${t.message}", id)
            }
        }

        val detached = try {
            platform.detachLevel(server, level)
        } catch (t: Throwable) {
            return failure(DimensionRuntimeStatus.FAILED, "Failed to detach $id: ${t.message}", id)
        }
        if (!detached) {
            return failure(DimensionRuntimeStatus.FAILED, "The server level map did not contain the expected level for $id", id)
        }

        detachBorderListener(server, levelKey)

        var closeFailure: Throwable? = null
        try {
            level.close()
        } catch (t: Throwable) {
            closeFailure = t
        }
        try {
            platform.notifyLevelUnloaded(server, level)
        } catch (t: Throwable) {
            val current = closeFailure
            if (current == null) {
                closeFailure = t
            } else {
                current.addSuppressed(t)
            }
        }

        if (closeFailure != null) {
            return failure(
                DimensionRuntimeStatus.FAILED,
                "Detached $id but closing/notifying it failed; LevelStem retained: ${closeFailure.message}",
                id,
            )
        }

        val registry = try {
            server.registryAccess().registryOrThrow(Registries.LEVEL_STEM)
        } catch (t: Throwable) {
            return failure(DimensionRuntimeStatus.FAILED, "Level $id was unloaded but registry access failed: ${t.message}", id)
        }
        val previousStem = registry.get(stemKey)
        val removed = try {
            platform.unregisterLevelStem(server, stemKey)
        } catch (t: Throwable) {
            return failure(
                DimensionRuntimeStatus.FAILED,
                "Level $id was unloaded but LevelStem removal failed: ${t.message}",
                id,
                previousStem,
            )
        }
        val stillRegistered = try {
            registry.containsKey(stemKey)
        } catch (_: Throwable) {
            true
        }
        if (stillRegistered) {
            return failure(
                DimensionRuntimeStatus.FAILED,
                "Level $id was unloaded but LevelStem $stemKey is still registered (bridge removed=$removed)",
                id,
                previousStem,
            )
        }

        IdeaWorkNetwork.broadcastDimensionRemoved(server, id)
        logger.info("Unmounted runtime dimension $id")
        return DimensionRuntimeResult(
            DimensionRuntimeStatus.SUCCESS,
            "Unmounted runtime dimension $id",
            id,
            previousStem,
        )
    }

    private fun scanUnrecorded(server: MinecraftServer) {
        val predicate = recordedPredicate
        if (predicate == null) {
            logger.debug("No recorded-dimension predicate is bound; skipping the ideawork LevelStem scan")
            return
        }
        val registry = server.registryAccess().registryOrThrow(Registries.LEVEL_STEM)
        val keys = registry.registryKeySet()
            .filter { it.location().namespace == MANAGED_NAMESPACE }
            .sortedBy { it.location().toString() }
        if (keys.isEmpty()) {
            return
        }

        val failures = ArrayList<Throwable>()
        for (key in keys) {
            val id = key.location()
            val recorded = try {
                predicate.isRecorded(id)
            } catch (t: Throwable) {
                throw IllegalStateException("RecordedDimensionPredicate failed for $id: ${t.message}", t)
            }
            if (recorded) {
                continue
            }
            val stem = registry.get(key) ?: continue
            try {
                val handler = unrecordedHandler
                if (handler != null) {
                    handler.handle(server, key, stem)
                } else {
                    cleanupUnrecordedByDefault(server, key)
                }
            } catch (t: Throwable) {
                failures.add(t)
                logger.error("Failed to handle unrecorded IdeaWork dimension $id: ${t.message}", t)
            }
        }

        if (failures.isNotEmpty()) {
            val first = failures[0]
            throw IllegalStateException(
                "Failed to handle ${failures.size} unrecorded IdeaWork dimension(s); first: ${first.message}",
                first,
            )
        }
    }

    private fun cleanupUnrecordedByDefault(server: MinecraftServer, key: ResourceKey<LevelStem>) {
        val id = key.location()
        val level = server.getLevel(levelKeyOf(id))
        if (level == null) {
            val platform = bridge ?: throw IllegalStateException("No PlatformDimensionBridge is installed")
            platform.unregisterLevelStem(server, key)
            if (server.registryAccess().registryOrThrow(Registries.LEVEL_STEM).containsKey(key)) {
                throw IllegalStateException("Could not remove unrecorded LevelStem $key")
            }
            logger.warn("Removed unrecorded LevelStem $id (no live ServerLevel)")
            return
        }

        val result = unmountDimension(server, id, true)
        if (!result.isSuccess) {
            throw IllegalStateException(
                "Could not unmount unrecorded dimension $id (${result.status}): ${result.message}",
            )
        }
        logger.warn("Unloaded and removed unrecorded IdeaWork dimension $id")
    }

    private fun lifecycleFailure(server: MinecraftServer): DimensionRuntimeResult? {
        val active = activeServer
        return when {
            active == null -> failure(DimensionRuntimeStatus.NOT_STARTED, "IdeaWorkDimensionRuntime is not started")
            active !== server -> failure(DimensionRuntimeStatus.WRONG_SERVER, "IdeaWorkDimensionRuntime is active for a different server")
            !server.isSameThread -> failure(DimensionRuntimeStatus.WRONG_THREAD, "Runtime dimension changes must run on the server thread")
            bridge == null -> failure(DimensionRuntimeStatus.FAILED, "No PlatformDimensionBridge is installed")
            else -> null
        }
    }

    private fun rollbackRegistration(
        platform: PlatformDimensionBridge,
        server: MinecraftServer,
        stemKey: ResourceKey<LevelStem>,
        registeredHere: Boolean,
    ): String {
        if (!registeredHere) {
            return ""
        }
        return try {
            platform.unregisterLevelStem(server, stemKey)
            val stillRegistered = server.registryAccess().registryOrThrow(Registries.LEVEL_STEM).containsKey(stemKey)
            if (stillRegistered) "; rollback left LevelStem $stemKey registered" else "; rolled back LevelStem registration"
        } catch (t: Throwable) {
            "; rollback of LevelStem registration failed: ${t.message}"
        }
    }

    private fun detachBorderListener(server: MinecraftServer, levelKey: ResourceKey<Level>) {
        val listener = borderListeners.remove(levelKey) ?: return
        runCatching {
            server.overworld().worldBorder.removeListener(listener)
        }
    }

    private fun createLevel(
        server: MinecraftServer,
        levelKey: ResourceKey<Level>,
        stem: LevelStem,
    ): ServerLevel {
        val worldData = server.worldData
        val overworld = server.overworld()
        val seed = BiomeManager.obfuscateSeed(worldData.worldGenOptions().seed())
        val levelData = DerivedLevelData(worldData, worldData.overworldData())
        val storageAccess = resolveStorageAccess(server)
        return ServerLevel(
            server,
            Util.backgroundExecutor(),
            storageAccess,
            levelData,
            levelKey,
            stem,
            NoOpChunkProgressListener,
            false,
            seed,
            emptyList<CustomSpawner>(),
            false,
            overworld.randomSequences,
        )
    }

    private fun resolveStorageAccess(server: MinecraftServer): LevelStorageSource.LevelStorageAccess {
        val cached = cachedStorageField
        if (cached != null && cached.declaringClass.isInstance(server)) {
            return cached.get(server) as LevelStorageSource.LevelStorageAccess
        }

        var type: Class<*>? = server.javaClass
        while (type != null) {
            for (field in type.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) {
                    continue
                }
                if (LevelStorageSource.LevelStorageAccess::class.java.isAssignableFrom(field.type)) {
                    field.isAccessible = true
                    cachedStorageField = field
                    return field.get(server) as LevelStorageSource.LevelStorageAccess
                }
            }
            type = type.superclass
        }
        throw IllegalStateException("Cannot locate MinecraftServer storageSource for runtime dimension creation")
    }

    private fun closeQuietly(level: ServerLevel) {
        try {
            level.close()
        } catch (t: Throwable) {
            logger.warn("Failed to close a rolled-back runtime ServerLevel: ${t.message}")
        }
    }

    private fun failure(
        status: DimensionRuntimeStatus,
        message: String,
        id: ResourceLocation? = null,
        stem: LevelStem? = null,
    ): DimensionRuntimeResult = DimensionRuntimeResult(status, message, id, stem)

    private fun DimensionRuntimeResult.withId(id: ResourceLocation): DimensionRuntimeResult =
        DimensionRuntimeResult(status, message, id, stem)

    private object NoOpChunkProgressListener : ChunkProgressListener {
        override fun updateSpawnPos(center: ChunkPos) {}
        override fun onStatusChange(chunkPosition: ChunkPos, newStatus: ChunkStatus?) {}
        override fun start() {}
        override fun stop() {}
    }
}
