package cn.xm1221.ideawork.biome.runtime

import cn.xm1221.ideawork.api.biome.DynamicBiomeSpec
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import net.minecraft.resources.ResourceLocation
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

class BiomeManifestException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

data class PersistedBiomeRecord(
    val id: String,
    val contentHash: String,
    val spec: DynamicBiomeSpec,
    val createdAtEpochMs: Long,
) {
    fun validate() {
        require(ResourceLocation.tryParse(id) != null) { "Invalid biome id '$id'" }
        require(contentHash.isNotBlank()) { "contentHash must not be blank" }
    }
}

/**
 * Append-only manifest of dynamic biomes stored under `<world>/ideawork/ideawork-biomes.json`.
 */
class BiomeManifestRepository(manifestFile: Path) {
    val manifestFile: Path = manifestFile.toAbsolutePath().normalize()

    private val gson: Gson = GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .serializeNulls()
        .create()
    private val records: LinkedHashMap<String, PersistedBiomeRecord> = LinkedHashMap()

    init {
        load()
    }

    @Synchronized
    fun load(): Int {
        if (!Files.exists(manifestFile)) {
            records.clear()
            return 0
        }

        val json = try {
            Files.readString(manifestFile, StandardCharsets.UTF_8)
        } catch (e: IOException) {
            throw BiomeManifestException(
                "Failed to read biome manifest '$manifestFile': ${e.message ?: e.javaClass.simpleName}",
                e,
            )
        } catch (e: SecurityException) {
            throw BiomeManifestException(
                "Failed to read biome manifest '$manifestFile': ${e.message ?: e.javaClass.simpleName}",
                e,
            )
        }

        val loaded = try {
            decode(json)
        } catch (e: BiomeManifestException) {
            throw BiomeManifestException(
                "Invalid biome manifest '$manifestFile': ${e.message}",
                e,
            )
        }

        records.clear()
        records.putAll(loaded)
        return records.size
    }

    @Synchronized
    fun all(): List<PersistedBiomeRecord> = records.values.toList()

    @Synchronized
    fun contains(id: String): Boolean = records.containsKey(id)

    @Synchronized
    fun find(id: String): PersistedBiomeRecord? = records[id]

    @Synchronized
    fun put(record: PersistedBiomeRecord): PersistedBiomeRecord? {
        record.validate()
        return records.put(record.id, record)
    }

    @Synchronized
    fun remove(id: String): PersistedBiomeRecord? = records.remove(id)

    @Synchronized
    fun saveAll(): Int {
        val snapshot = records.values.sortedBy { it.createdAtEpochMs }
        val json = try {
            encode(snapshot)
        } catch (e: IllegalArgumentException) {
            throw BiomeManifestException(
                "Refusing to save invalid biome manifest '$manifestFile': ${e.message}",
                e,
            )
        }
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        val parent = manifestFile.parent
            ?: throw BiomeManifestException("Manifest path '$manifestFile' has no parent directory")

        try {
            Files.createDirectories(parent)
            val temporary = Files.createTempFile(parent, "${manifestFile.fileName}.", ".tmp")
            try {
                FileChannel.open(
                    temporary,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                ).use { channel ->
                    val buffer = ByteBuffer.wrap(bytes)
                    while (buffer.hasRemaining()) {
                        channel.write(buffer)
                    }
                    channel.force(true)
                }
                try {
                    Files.move(
                        temporary,
                        manifestFile,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temporary, manifestFile, StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                try {
                    Files.deleteIfExists(temporary)
                } catch (_: IOException) {
                }
            }
        } catch (e: IOException) {
            throw BiomeManifestException(
                "Failed to save biome manifest '$manifestFile': ${e.message ?: e.javaClass.simpleName}",
                e,
            )
        } catch (e: SecurityException) {
            throw BiomeManifestException(
                "Failed to save biome manifest '$manifestFile': ${e.message ?: e.javaClass.simpleName}",
                e,
            )
        }
        return snapshot.size
    }

    private fun encode(snapshot: Collection<PersistedBiomeRecord>): String {
        val root = JsonObject()
        root.addProperty("formatVersion", FORMAT_VERSION)
        val biomes = JsonArray()
        for (record in snapshot) {
            record.validate()
            val entry = JsonObject()
            entry.addProperty("id", record.id)
            entry.addProperty("contentHash", record.contentHash)
            entry.addProperty("createdAtEpochMs", record.createdAtEpochMs)
            entry.add("spec", record.spec.toJson())
            biomes.add(entry)
        }
        root.add("biomes", biomes)
        return gson.toJson(root)
    }

    private fun decode(json: String): LinkedHashMap<String, PersistedBiomeRecord> {
        val root: JsonElement = try {
            JsonParser.parseString(json)
        } catch (e: RuntimeException) {
            throw BiomeManifestException("malformed JSON: ${e.message ?: e.javaClass.simpleName}", e)
        }
        if (!root.isJsonObject) {
            throw BiomeManifestException("top-level JSON value must be an object")
        }
        val rootObj = root.asJsonObject
        val formatVersion = longField(rootObj, "formatVersion", "manifest")
        if (formatVersion != FORMAT_VERSION.toLong()) {
            throw BiomeManifestException("unsupported formatVersion $formatVersion (expected $FORMAT_VERSION)")
        }
        val biomesElem = rootObj.get("biomes")
            ?: throw BiomeManifestException("manifest.biomes is missing")
        if (!biomesElem.isJsonArray) {
            throw BiomeManifestException("manifest.biomes must be an array")
        }

        val loaded = LinkedHashMap<String, PersistedBiomeRecord>()
        biomesElem.asJsonArray.forEachIndexed { idx, element ->
            val ctx = "biomes[$idx]"
            if (!element.isJsonObject) {
                throw BiomeManifestException("$ctx must be an object")
            }
            val entry = element.asJsonObject
            val id = stringField(entry, "id", ctx)
            val contentHash = stringField(entry, "contentHash", ctx)
            val createdAt = longField(entry, "createdAtEpochMs", ctx)
            val specElem = entry.get("spec")
                ?: throw BiomeManifestException("$ctx.spec is missing")
            if (!specElem.isJsonObject) {
                throw BiomeManifestException("$ctx.spec must be an object")
            }
            val spec = try {
                DynamicBiomeSpec.fromJson(specElem.asJsonObject)
            } catch (e: RuntimeException) {
                throw BiomeManifestException("$ctx.spec is invalid: ${e.message}", e)
            }
            val record = try {
                PersistedBiomeRecord(id, contentHash, spec, createdAt).also { it.validate() }
            } catch (e: IllegalArgumentException) {
                throw BiomeManifestException("$ctx is invalid: ${e.message}", e)
            }
            if (loaded.put(id, record) != null) {
                throw BiomeManifestException("$ctx duplicates biome id '$id'")
            }
        }
        return loaded
    }

    private fun stringField(entry: JsonObject, name: String, context: String): String {
        val element = entry.get(name) ?: throw BiomeManifestException("$context.$name is missing")
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) {
            throw BiomeManifestException("$context.$name must be a string")
        }
        return element.asString
    }

    private fun longField(entry: JsonObject, name: String, context: String): Long {
        val element = entry.get(name) ?: throw BiomeManifestException("$context.$name is missing")
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) {
            throw BiomeManifestException("$context.$name must be an integer")
        }
        val primitive: JsonPrimitive = element.asJsonPrimitive
        return primitive.asString.toLongOrNull()
            ?: throw BiomeManifestException("$context.$name must be a 64-bit integer, got '${primitive.asString}'")
    }

    companion object {
        const val DEFAULT_FILE_NAME: String = "ideawork-biomes.json"
        const val FORMAT_VERSION: Int = 1

        @JvmStatic
        @JvmOverloads
        fun inDirectory(
            dataDirectory: Path,
            fileName: String = DEFAULT_FILE_NAME,
        ): BiomeManifestRepository = BiomeManifestRepository(dataDirectory.resolve(fileName))
    }
}
