package cn.xm1221.ideawork

import cn.xm1221.ideawork.api.biome.BiomeService
import cn.xm1221.ideawork.api.dimension.DimensionService
import cn.xm1221.ideawork.api.vfx.GenesisTimelineService
import cn.xm1221.ideawork.api.vfx.VfxService
import cn.xm1221.ideawork.api.worldgen.WorldGenService
import cn.xm1221.ideawork.biome.runtime.BiomeManifestRepository
import cn.xm1221.ideawork.biome.runtime.DefaultBiomeService
import cn.xm1221.ideawork.command.DimensionControlAuthorizer
import cn.xm1221.ideawork.command.IdeaWorkCommands
import cn.xm1221.ideawork.config.IdeaWorkConfig
import cn.xm1221.ideawork.dimension.model.DimensionManifestRepository
import cn.xm1221.ideawork.dimension.runtime.DefaultDimensionService
import cn.xm1221.ideawork.dimension.runtime.IdeaWorkDimensionRuntime
import cn.xm1221.ideawork.dimension.runtime.RecordedDimensionPredicate
import cn.xm1221.ideawork.dimension.testing.BuiltinTestSuite
import cn.xm1221.ideawork.dimension.testing.IdeaWorkTestCommands
import cn.xm1221.ideawork.platform.IdeaWorkExpectPlatform
import cn.xm1221.ideawork.protocol.IdeaWorkNetwork
import cn.xm1221.ideawork.vfx.DefaultGenesisTimelineService
import cn.xm1221.ideawork.vfx.DefaultVfxService
import cn.xm1221.ideawork.vfx.client.ClientVfxManager
import cn.xm1221.ideawork.worldgen.DefaultWorldGenService
import dev.architectury.event.events.common.LifecycleEvent
import dev.architectury.event.events.common.PlayerEvent
import dev.architectury.event.events.common.TickEvent
import dev.architectury.utils.Env
import dev.architectury.utils.EnvExecutor
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.storage.LevelResource
import org.apache.logging.log4j.LogManager

/**
 * Loader-independent entry point and composition root for IdeaWork.
 */
object IdeaWork {
    const val MOD_ID: String = "ideawork"

    private val logger = LogManager.getLogger(MOD_ID)
    private val initializationLock = Any()

    @Volatile
    private var initialized = false

    @Volatile
    private var currentConfig: IdeaWorkConfig = IdeaWorkConfig()

    private lateinit var vfxServiceImpl: DefaultVfxService
    private lateinit var biomeServiceImpl: DefaultBiomeService
    private lateinit var dimensionServiceImpl: DefaultDimensionService
    private lateinit var worldGenServiceImpl: DefaultWorldGenService
    private lateinit var timelineServiceImpl: DefaultGenesisTimelineService
    private val builtinTestSuite = BuiltinTestSuite { currentConfig.enableBuiltinTests }

    private val controlAuthorizer = DimensionControlAuthorizer { source, dimensionId ->
        if (source.hasPermission(DimensionControlAuthorizer.OPERATOR_PERMISSION_LEVEL)) {
            true
        } else {
            val player = source.player
            player != null && dimensionServiceImpl.findOwner(dimensionId) == player.uuid
        }
    }

    @JvmStatic
    fun initialize() {
        synchronized(initializationLock) {
            if (initialized) {
                return
            }

            val loader = IdeaWorkExpectPlatform.platformName()
            val version = IdeaWorkExpectPlatform.modVersion()
            currentConfig = IdeaWorkConfig.loadFromPlatform()
            logger.info(
                "IdeaWork {} initializing on {} (builtinTests={})",
                version,
                loader,
                currentConfig.enableBuiltinTests,
            )

            vfxServiceImpl = DefaultVfxService(
                dimensionServiceProvider = { dimensionServiceImpl },
            )
            biomeServiceImpl = DefaultBiomeService(
                configProvider = { currentConfig },
            )
            dimensionServiceImpl = DefaultDimensionService(
                onDimensionUnloaded = { id -> vfxServiceImpl.cancelAllInDimension(id) },
            )
            worldGenServiceImpl = DefaultWorldGenService(
                vfxServiceProvider = { vfxServiceImpl },
            )
            timelineServiceImpl = DefaultGenesisTimelineService(
                vfxServiceProvider = { vfxServiceImpl },
                worldGenServiceProvider = { worldGenServiceImpl },
            )

            IdeaWorkNetwork.initialize(
                loadedDimensionIds = { IdeaWorkDimensionRuntime.loadedDimensionIdsForSync() },
                dynamicBiomes = { biomeServiceImpl.listDynamicBiomes().toList() },
            )
            EnvExecutor.runInEnv(Env.CLIENT) {
                Runnable { ClientVfxManager.initializeClient() }
            }

            IdeaWorkCommands.initialize(
                dimensionService = dimensionServiceImpl,
                worldGenService = worldGenServiceImpl,
                vfxService = vfxServiceImpl,
                timelineService = timelineServiceImpl,
                authorizer = controlAuthorizer,
                configProvider = { currentConfig },
            )

            if (currentConfig.enableBuiltinTests) {
                IdeaWorkTestCommands.initialize(
                    suite = builtinTestSuite,
                    dimensionService = dimensionServiceImpl,
                    worldGenService = worldGenServiceImpl,
                    vfxService = vfxServiceImpl,
                    timelineService = timelineServiceImpl,
                    authorizer = controlAuthorizer,
                    configProvider = { currentConfig },
                    enabledProvider = { currentConfig.enableBuiltinTests },
                )
            }

            IdeaWorkDimensionRuntime.configure(
                RecordedDimensionPredicate { id -> dimensionServiceImpl.isRecorded(id) },
            )

            LifecycleEvent.SERVER_STARTED.register { server -> onServerStarted(server) }
            LifecycleEvent.SERVER_STOPPING.register { server -> onServerStopping(server) }
            TickEvent.SERVER_POST.register { server -> onServerTick(server) }
            PlayerEvent.CHANGE_DIMENSION.register { player, oldLevel, newLevel ->
                if (currentConfig.enforceAclOnDimensionChange) {
                    dimensionServiceImpl.handleDimensionChange(player, oldLevel, newLevel)
                }
            }
            PlayerEvent.PLAYER_QUIT.register { player ->
                vfxServiceImpl.onPlayerQuit(player.uuid)
            }

            initialized = true
            logger.info("IdeaWork {} initialized on {}", version, loader)
        }
    }

    private fun onServerStarted(server: MinecraftServer) {
        val dataDirectory = server.getWorldPath(LevelResource.ROOT).resolve(MOD_ID)
        val biomeRepository = try {
            BiomeManifestRepository.inDirectory(dataDirectory)
        } catch (e: RuntimeException) {
            logger.error("Failed to load IdeaWork biome manifest under {}", dataDirectory, e)
            throw e
        }
        val repository = try {
            DimensionManifestRepository.inDirectory(dataDirectory)
        } catch (e: RuntimeException) {
            logger.error("Failed to load IdeaWork dimension manifest under {}", dataDirectory, e)
            throw e
        }

        // Dynamic biomes must be restored before dimensions / CustomStemResolvers run.
        biomeServiceImpl.attach(server, biomeRepository)
        biomeServiceImpl.restoreAll(server)

        dimensionServiceImpl.attach(server, repository)
        worldGenServiceImpl.attach(dataDirectory)
        IdeaWorkDimensionRuntime.start(server)
        if (currentConfig.autoRestorePersistentDimensions) {
            dimensionServiceImpl.restorePersistentDimensions(server)
        }
    }

    private fun onServerStopping(server: MinecraftServer) {
        if (currentConfig.cleanupEphemeralDimensionsOnShutdown) {
            runCatching { dimensionServiceImpl.cleanupEphemeralDimensions(server) }
                .onFailure { logger.warn("Ephemeral dimension cleanup encountered an error: {}", it.message) }
        }
        timelineServiceImpl.clearAll()
        vfxServiceImpl.clearAll()
        worldGenServiceImpl.detach()
        IdeaWorkDimensionRuntime.stop(server)
        IdeaWorkNetwork.clearSessions()
        dimensionServiceImpl.detach(server)
        biomeServiceImpl.detach(server)
    }

    private fun onServerTick(server: MinecraftServer) {
        timelineServiceImpl.tick(server)
        worldGenServiceImpl.tick(server)
        vfxServiceImpl.tick(server)
    }

    @JvmStatic
    fun isInitialized(): Boolean = initialized

    @JvmStatic
    fun loaderName(): String = IdeaWorkExpectPlatform.platformName()

    @JvmStatic
    fun version(): String = IdeaWorkExpectPlatform.modVersion()

    @JvmStatic
    fun config(): IdeaWorkConfig = currentConfig

    @JvmStatic
    fun isBuiltinTestsEnabled(): Boolean = currentConfig.enableBuiltinTests

    @JvmStatic
    fun dimensionService(): DimensionService {
        check(initialized) { "IdeaWork has not been initialized yet" }
        return dimensionServiceImpl
    }

    @JvmStatic
    fun worldGenService(): WorldGenService {
        check(initialized) { "IdeaWork has not been initialized yet" }
        return worldGenServiceImpl
    }

    @JvmStatic
    fun vfxService(): VfxService {
        check(initialized) { "IdeaWork has not been initialized yet" }
        return vfxServiceImpl
    }

    @JvmStatic
    fun timelineService(): GenesisTimelineService {
        check(initialized) { "IdeaWork has not been initialized yet" }
        return timelineServiceImpl
    }

    @JvmStatic
    fun biomeService(): BiomeService {
        check(initialized) { "IdeaWork has not been initialized yet" }
        return biomeServiceImpl
    }
}
