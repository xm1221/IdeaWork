package cn.xm1221.ideawork.biome.runtime

import cn.xm1221.ideawork.IdeaWork
import cn.xm1221.ideawork.api.biome.BiomeOperationResult
import cn.xm1221.ideawork.api.biome.BiomeOperationStatus
import cn.xm1221.ideawork.api.biome.BiomeRecord
import cn.xm1221.ideawork.api.biome.BiomeService
import cn.xm1221.ideawork.api.biome.DynamicBiomeSpec
import cn.xm1221.ideawork.config.IdeaWorkConfig
import cn.xm1221.ideawork.protocol.IdeaWorkNetwork
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import org.apache.logging.log4j.LogManager
import java.util.concurrent.ConcurrentHashMap

internal class DefaultBiomeService(
    private val configProvider: () -> IdeaWorkConfig,
) : BiomeService {
    private val logger = LogManager.getLogger("${IdeaWork.MOD_ID}/biome-service")

    @Volatile
    private var boundServer: MinecraftServer? = null

    @Volatile
    private var manifestRepository: BiomeManifestRepository? = null

    private val recordsById = ConcurrentHashMap<ResourceLocation, BiomeRecord>()
    private val recordsByHash = ConcurrentHashMap<String, BiomeRecord>()

    fun attach(server: MinecraftServer, repository: BiomeManifestRepository) {
        boundServer = server
        manifestRepository = repository
        recordsById.clear()
        recordsByHash.clear()
    }

    fun restoreAll(server: MinecraftServer) {
        if (boundServer !== server) return
        val repo = manifestRepository ?: return
        val persisted = synchronized(repo) { repo.all().sortedBy { it.createdAtEpochMs } }
        if (persisted.isEmpty()) return

        var restored = 0
        for (entry in persisted) {
            val id = ResourceLocation.tryParse(entry.id) ?: continue
            val key = ResourceKey.create(Registries.BIOME, id)
            try {
                val biome = BiomeBuilderFactory.buildServerBiome(server.registryAccess(), entry.spec)
                val rawId = IdeaWorkBiomeRuntime.registerServerBiome(
                    server = server,
                    key = key,
                    biome = biome,
                    tags = entry.spec.biomeTags,
                )
                val live = BiomeRecord(
                    id = id,
                    contentHash = entry.contentHash,
                    spec = entry.spec,
                    rawId = rawId,
                    createdAtEpochMs = entry.createdAtEpochMs,
                )
                recordsById[id] = live
                recordsByHash[entry.contentHash] = live
                restored++
            } catch (t: Throwable) {
                logger.error("Failed to restore dynamic biome '{}': {}", entry.id, t.message, t)
            }
        }
        logger.info("Restored {}/{} dynamic IdeaWork biome(s)", restored, persisted.size)
    }

    fun detach(server: MinecraftServer) {
        if (boundServer === server) {
            boundServer = null
            manifestRepository = null
            recordsById.clear()
            recordsByHash.clear()
        }
    }

    @Synchronized
    override fun registerOrGet(spec: DynamicBiomeSpec): BiomeOperationResult<BiomeRecord> {
        val server = boundServer
            ?: return BiomeOperationResult.failure(BiomeOperationStatus.NOT_READY, "IdeaWork biome service is not attached to a server")
        val repo = manifestRepository
            ?: return BiomeOperationResult.failure(BiomeOperationStatus.NOT_READY, "IdeaWork biome manifest is not ready")
        if (!server.isSameThread) {
            return BiomeOperationResult.failure(
                BiomeOperationStatus.WRONG_THREAD,
                "Dynamic biome registration must run on the server thread",
            )
        }

        val hash = spec.canonicalHash()
        recordsByHash[hash]?.let { existing ->
            return BiomeOperationResult.alreadyExists(
                "Dynamic biome '${existing.id}' already matches spec hash $hash.",
                existing,
            )
        }

        val targetId = spec.derivedId()
        recordsById[targetId]?.let { existing ->
            return if (existing.contentHash == hash) {
                BiomeOperationResult.alreadyExists("Dynamic biome '$targetId' already exists.", existing)
            } else {
                BiomeOperationResult.failure(
                    BiomeOperationStatus.INVALID_ARGUMENT,
                    "Biome id '$targetId' is already registered with a different specification.",
                )
            }
        }

        val quota = maxQuota()
        if (recordsById.size >= quota) {
            return BiomeOperationResult.failure(
                BiomeOperationStatus.QUOTA_EXCEEDED,
                "Dynamic biome quota exceeded ($quota).",
            )
        }

        val biomeRegistry = server.registryAccess().registryOrThrow(Registries.BIOME)
        val key = ResourceKey.create(Registries.BIOME, targetId)
        if (biomeRegistry.containsKey(key)) {
            return BiomeOperationResult.failure(
                BiomeOperationStatus.INVALID_ARGUMENT,
                "Biome '$targetId' already exists in the static biome registry.",
            )
        }

        val now = System.currentTimeMillis()
        val persistedRecord = PersistedBiomeRecord(
            id = targetId.toString(),
            contentHash = hash,
            spec = spec,
            createdAtEpochMs = now,
        )

        val rawId = try {
            val biome = BiomeBuilderFactory.buildServerBiome(server.registryAccess(), spec)
            IdeaWorkBiomeRuntime.registerServerBiome(server, key, biome, spec.biomeTags)
        } catch (t: Throwable) {
            return BiomeOperationResult.failure(
                BiomeOperationStatus.FAILED,
                "Failed to register dynamic biome '$targetId': ${t.message ?: t.javaClass.simpleName}",
            )
        }

        try {
            synchronized(repo) {
                repo.put(persistedRecord)
                repo.saveAll()
            }
        } catch (e: RuntimeException) {
            logger.error("Registered dynamic biome '{}' (rawId={}), but failed to persist manifest: {}", targetId, rawId, e.message)
            return BiomeOperationResult.failure(
                BiomeOperationStatus.FAILED,
                "Registered biome '$targetId', but failed to persist biome manifest: ${e.message}",
            )
        }

        val liveRecord = BiomeRecord(
            id = targetId,
            contentHash = hash,
            spec = spec,
            rawId = rawId,
            createdAtEpochMs = now,
        )
        recordsById[targetId] = liveRecord
        recordsByHash[hash] = liveRecord

        IdeaWorkNetwork.broadcastBiomesAdded(server, listOf(liveRecord))
        logger.info("Registered dynamic biome '{}' (rawId={}, hash={})", targetId, rawId, hash)
        return BiomeOperationResult.success(
            "Registered dynamic biome '$targetId'.",
            liveRecord,
        )
    }

    override fun get(id: ResourceLocation): BiomeRecord? = recordsById[id]

    override fun findByHash(contentHash: String): BiomeRecord? = recordsByHash[contentHash]

    override fun listDynamicBiomes(): Collection<BiomeRecord> =
        recordsById.values.sortedBy { it.createdAtEpochMs }

    override fun count(): Int = recordsById.size

    override fun maxQuota(): Int = configProvider().maxDynamicBiomes
}
