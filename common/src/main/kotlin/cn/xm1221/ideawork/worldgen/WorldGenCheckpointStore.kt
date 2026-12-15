package cn.xm1221.ideawork.worldgen

import cn.xm1221.ideawork.api.worldgen.WorldGenCheckpoint
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import org.apache.logging.log4j.LogManager
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Atomic JSON persistence for [WorldGenCheckpoint] entries.
 */
internal class WorldGenCheckpointStore(file: Path) {
    val file: Path = file.toAbsolutePath().normalize()

    private val logger = LogManager.getLogger("ideawork/worldgen-checkpoints")
    private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
    private val checkpoints = LinkedHashMap<UUID, WorldGenCheckpoint>()

    init {
        load()
    }

    @Synchronized
    fun load(): Int {
        checkpoints.clear()
        if (!Files.exists(file)) {
            return 0
        }
        val raw = try {
            Files.readString(file, StandardCharsets.UTF_8)
        } catch (e: IOException) {
            logger.warn("Failed to read worldgen checkpoints '{}': {}", file, e.message)
            return 0
        }

        try {
            val root = JsonParser.parseString(raw)
            if (!root.isJsonObject) {
                return 0
            }
            val array = root.asJsonObject.getAsJsonArray("checkpoints") ?: return 0
            for (element in array) {
                if (!element.isJsonObject) continue
                val obj = element.asJsonObject
                val jobId = UUID.fromString(obj.get("jobId").asString)
                val blueprintId = ResourceLocation(obj.get("blueprintId").asString)
                val dimensionId = ResourceLocation(obj.get("dimensionId").asString)
                val origin = BlockPos(
                    obj.get("originX").asInt,
                    obj.get("originY").asInt,
                    obj.get("originZ").asInt,
                )
                val seed = obj.get("seed").asLong
                val radius = obj.get("radius").asInt
                val completed = LinkedHashSet<String>()
                obj.getAsJsonArray("completedStageIds")?.forEach { stage ->
                    completed.add(stage.asString)
                }
                checkpoints[jobId] = WorldGenCheckpoint(
                    jobId = jobId,
                    blueprintId = blueprintId,
                    dimensionId = dimensionId,
                    origin = origin,
                    seed = seed,
                    radius = radius,
                    completedStageIds = completed,
                )
            }
        } catch (e: RuntimeException) {
            logger.warn("Ignoring malformed worldgen checkpoints '{}': {}", file, e.message)
            checkpoints.clear()
        }
        return checkpoints.size
    }

    @Synchronized
    fun put(checkpoint: WorldGenCheckpoint) {
        checkpoints[checkpoint.jobId] = checkpoint
        save()
    }

    @Synchronized
    fun remove(jobId: UUID) {
        if (checkpoints.remove(jobId) != null) {
            save()
        }
    }

    @Synchronized
    fun find(jobId: UUID): WorldGenCheckpoint? = checkpoints[jobId]

    @Synchronized
    fun all(): List<WorldGenCheckpoint> = checkpoints.values.toList()

    @Synchronized
    fun save() {
        val root = JsonObject()
        root.addProperty("formatVersion", FORMAT_VERSION)
        val array = JsonArray()
        for (cp in checkpoints.values) {
            val obj = JsonObject().apply {
                addProperty("jobId", cp.jobId.toString())
                addProperty("blueprintId", cp.blueprintId.toString())
                addProperty("dimensionId", cp.dimensionId.toString())
                addProperty("originX", cp.origin.x)
                addProperty("originY", cp.origin.y)
                addProperty("originZ", cp.origin.z)
                addProperty("seed", cp.seed)
                addProperty("radius", cp.radius)
                val stages = JsonArray()
                cp.completedStageIds.sorted().forEach { stages.add(it) }
                add("completedStageIds", stages)
            }
            array.add(obj)
        }
        root.add("checkpoints", array)

        val json = gson.toJson(root) + "\n"
        val parent = file.parent ?: return
        try {
            Files.createDirectories(parent)
            val temp = Files.createTempFile(parent, "${file.fileName}.", ".tmp")
            try {
                Files.writeString(temp, json, StandardCharsets.UTF_8)
                try {
                    Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                Files.deleteIfExists(temp)
            }
        } catch (e: IOException) {
            logger.warn("Failed to save worldgen checkpoints '{}': {}", file, e.message)
        }
    }

    companion object {
        const val FILE_NAME: String = "worldgen-checkpoints.json"
        const val FORMAT_VERSION: Int = 1
    }
}
