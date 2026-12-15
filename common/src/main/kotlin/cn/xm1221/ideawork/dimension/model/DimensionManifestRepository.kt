package cn.xm1221.ideawork.dimension.model

import cn.xm1221.ideawork.api.dimension.AccessMode
import cn.xm1221.ideawork.api.dimension.DimensionLifetime
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID

/** Thrown when a dimension manifest cannot be read, parsed, validated or written. */
class DimensionManifestException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

/**
 * In-memory index backed by a versioned JSON manifest file.
 *
 * The constructor performs the startup load. A missing file is an empty manifest; malformed or
 * invalid content throws [DimensionManifestException] with the file path and entry context. A
 * failed [load] or [reload] leaves the previous in-memory state untouched.
 *
 * Supports reading both legacy formatVersion 1 (integer `lifetime`) and formatVersion 2
 * (`lifetime` enum name, `mounted`, `createdAtEpochMs`). Always writes formatVersion 2.
 */
class DimensionManifestRepository(manifestFile: Path) {
    /** Absolute, normalized location of the manifest file. */
    val manifestFile: Path = manifestFile.toAbsolutePath().normalize()

    private val gson: Gson = GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .serializeNulls()
        .create()
    private val records: LinkedHashMap<String, DimensionRecord> = LinkedHashMap()

    init {
        load()
    }

    /**
     * Loads (or reloads) the manifest from disk and returns the number of loaded records.
     *
     * A missing file clears the in-memory index. Invalid input throws without replacing the
     * existing records.
     */
    @Synchronized
    fun load(): Int {
        if (!Files.exists(manifestFile)) {
            records.clear()
            return 0
        }

        val json = try {
            Files.readString(manifestFile, StandardCharsets.UTF_8)
        } catch (e: IOException) {
            throw DimensionManifestException(
                "Failed to read dimension manifest '$manifestFile': ${e.message ?: e.javaClass.simpleName}",
                e,
            )
        } catch (e: SecurityException) {
            throw DimensionManifestException(
                "Failed to read dimension manifest '$manifestFile': ${e.message ?: e.javaClass.simpleName}",
                e,
            )
        }

        val loaded = try {
            decode(json)
        } catch (e: DimensionManifestException) {
            throw DimensionManifestException(
                "Invalid dimension manifest '$manifestFile': ${e.message}",
                e,
            )
        }

        records.clear()
        records.putAll(loaded)
        return records.size
    }

    /** Alias for [load], useful after another process or command rewrote the manifest. */
    @Synchronized
    fun reload(): Int = load()

    /** Returns the live record for [id], or null when it is not in the manifest. */
    @Synchronized
    fun find(id: String): DimensionRecord? = records[id]

    /** Returns a snapshot of all live records in manifest iteration order. */
    @Synchronized
    fun all(): List<DimensionRecord> = records.values.toList()

    /** Returns a snapshot of all managed dimension ids. */
    @Synchronized
    fun ids(): Set<String> = records.keys.toSet()

    @Synchronized
    fun contains(id: String): Boolean = records.containsKey(id)

    /**
     * Adds or replaces a record in memory and returns the previous record with the same id.
     *
     * This does not write to disk; call [saveAll] afterwards. An invalid record is rejected before
     * the in-memory index changes.
     */
    @Synchronized
    fun put(record: DimensionRecord): DimensionRecord? {
        record.validate()
        return records.put(record.id, record)
    }

    /** Removes a record from memory and returns it, or null when absent. Does not write to disk. */
    @Synchronized
    fun remove(id: String): DimensionRecord? = records.remove(id)

    /**
     * Writes a snapshot of all in-memory records as pretty-printed UTF-8 JSON (formatVersion 2).
     *
     * Data is written to a temporary file in the manifest directory, forced to the storage device
     * and then moved over the manifest, preferring an atomic replace.
     */
    @Synchronized
    fun saveAll(): Int {
        val snapshot = records.values.sortedBy { it.id }
        val json = try {
            encode(snapshot)
        } catch (e: IllegalArgumentException) {
            throw DimensionManifestException(
                "Refusing to save invalid dimension manifest '$manifestFile': ${e.message}",
                e,
            )
        }
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        val parent = manifestFile.parent
            ?: throw DimensionManifestException("Manifest path '$manifestFile' has no parent directory")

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
                    // Cleanup already succeeded or will be handled by the OS.
                }
            }
        } catch (e: IOException) {
            throw DimensionManifestException(
                "Failed to save dimension manifest '$manifestFile': ${e.message ?: e.javaClass.simpleName}",
                e,
            )
        } catch (e: SecurityException) {
            throw DimensionManifestException(
                "Failed to save dimension manifest '$manifestFile': ${e.message ?: e.javaClass.simpleName}",
                e,
            )
        }
        return snapshot.size
    }

    private fun encode(records: Collection<DimensionRecord>): String {
        val root = JsonObject()
        root.addProperty("formatVersion", FORMAT_VERSION)
        val dimensions = JsonArray()
        for (record in records) {
            record.validate()
            val entry = JsonObject()
            entry.addProperty("id", record.id)
            if (record.owner == null) {
                entry.add("owner", JsonNull.INSTANCE)
            } else {
                entry.addProperty("owner", record.owner.toString())
            }
            entry.addProperty("lifetime", record.lifetime.name)
            entry.addProperty("access", record.access.name)
            val trusted = JsonArray()
            record.trusted.map { it.toString() }.sorted().forEach { trusted.add(it) }
            entry.add("trusted", trusted)
            entry.addProperty("preset", record.preset)
            entry.addProperty("mounted", record.mounted)
            entry.addProperty("createdAtEpochMs", record.createdAtEpochMs)
            dimensions.add(entry)
        }
        root.add("dimensions", dimensions)
        return gson.toJson(root)
    }

    private fun decode(json: String): LinkedHashMap<String, DimensionRecord> {
        val root: JsonElement = try {
            JsonParser.parseString(json)
        } catch (e: RuntimeException) {
            throw DimensionManifestException("malformed JSON: ${e.message ?: e.javaClass.simpleName}", e)
        }
        if (!root.isJsonObject) {
            throw DimensionManifestException("top-level JSON value must be an object")
        }
        val rootObject = root.asJsonObject
        val formatVersion = longField(rootObject, "formatVersion", "manifest")
        if (formatVersion != LEGACY_FORMAT_VERSION.toLong() && formatVersion != FORMAT_VERSION.toLong()) {
            throw DimensionManifestException(
                "unsupported formatVersion $formatVersion (expected $LEGACY_FORMAT_VERSION or $FORMAT_VERSION)",
            )
        }
        val dimensionsElement = rootObject.get("dimensions")
            ?: throw DimensionManifestException("manifest.dimensions is missing")
        if (!dimensionsElement.isJsonArray) {
            throw DimensionManifestException("manifest.dimensions must be an array")
        }

        val loaded = LinkedHashMap<String, DimensionRecord>()
        dimensionsElement.asJsonArray.forEachIndexed { index, element ->
            val context = "dimensions[$index]"
            if (!element.isJsonObject) {
                throw DimensionManifestException("$context must be an object")
            }
            val entry = element.asJsonObject

            val id = stringField(entry, "id", context)
            val ownerElement = entry.get("owner")
                ?: throw DimensionManifestException("$context.owner is missing")
            val owner = when {
                ownerElement.isJsonNull -> null
                isString(ownerElement) -> parseUuid(ownerElement.asString, "$context.owner")
                else -> throw DimensionManifestException("$context.owner must be a UUID string or null")
            }

            val lifetime = if (formatVersion == LEGACY_FORMAT_VERSION.toLong()) {
                // Validate legacy integer field, migrating to PERSISTENT.
                longField(entry, "lifetime", context)
                DimensionLifetime.PERSISTENT
            } else {
                val lifetimeText = stringField(entry, "lifetime", context)
                DimensionLifetime.entries.firstOrNull { it.name == lifetimeText }
                    ?: throw DimensionManifestException(
                        "$context.lifetime has unknown value '$lifetimeText' " +
                            "(expected ${DimensionLifetime.entries.joinToString(" or ")})",
                    )
            }

            val accessText = stringField(entry, "access", context)
            val access = AccessMode.entries.firstOrNull { it.name == accessText }
                ?: throw DimensionManifestException(
                    "$context.access has unknown value '$accessText' " +
                        "(expected ${AccessMode.entries.joinToString(" or ")})",
                )

            val trustedElement = entry.get("trusted")
                ?: throw DimensionManifestException("$context.trusted is missing")
            if (!trustedElement.isJsonArray) {
                throw DimensionManifestException("$context.trusted must be an array of UUID strings")
            }
            val trusted = linkedSetOf<UUID>()
            trustedElement.asJsonArray.forEachIndexed { trustedIndex, trustedEntry ->
                val trustedContext = "$context.trusted[$trustedIndex]"
                if (!isString(trustedEntry)) {
                    throw DimensionManifestException("$trustedContext must be a UUID string")
                }
                val uuid = parseUuid(trustedEntry.asString, trustedContext)
                if (!trusted.add(uuid)) {
                    throw DimensionManifestException("$trustedContext duplicates UUID '$uuid'")
                }
            }
            val preset = stringField(entry, "preset", context)

            val mounted = if (formatVersion == LEGACY_FORMAT_VERSION.toLong()) {
                false
            } else {
                optionalBooleanField(entry, "mounted", context, defaultValue = false)
            }
            val createdAtEpochMs = if (formatVersion == LEGACY_FORMAT_VERSION.toLong()) {
                0L
            } else {
                optionalLongField(entry, "createdAtEpochMs", context, defaultValue = 0L)
            }

            val record = try {
                DimensionRecord(
                    id = id,
                    owner = owner,
                    lifetime = lifetime,
                    access = access,
                    trusted = trusted,
                    preset = preset,
                    mounted = mounted,
                    createdAtEpochMs = createdAtEpochMs,
                )
            } catch (e: IllegalArgumentException) {
                throw DimensionManifestException("$context is invalid: ${e.message}", e)
            }
            if (loaded.put(id, record) != null) {
                throw DimensionManifestException("$context duplicates dimension id '$id'")
            }
        }
        return loaded
    }

    private fun isString(element: JsonElement): Boolean =
        element.isJsonPrimitive && element.asJsonPrimitive.isString

    private fun stringField(entry: JsonObject, name: String, context: String): String {
        val element = entry.get(name)
            ?: throw DimensionManifestException("$context.$name is missing")
        if (!isString(element)) {
            throw DimensionManifestException("$context.$name must be a string")
        }
        return element.asString
    }

    private fun longField(entry: JsonObject, name: String, context: String): Long {
        val element = entry.get(name)
            ?: throw DimensionManifestException("$context.$name is missing")
        return parseLongElement(element, "$context.$name")
    }

    private fun optionalLongField(
        entry: JsonObject,
        name: String,
        context: String,
        defaultValue: Long,
    ): Long {
        val element = entry.get(name) ?: return defaultValue
        return parseLongElement(element, "$context.$name")
    }

    private fun parseLongElement(element: JsonElement, fieldContext: String): Long {
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) {
            throw DimensionManifestException("$fieldContext must be an integer")
        }
        val primitive: JsonPrimitive = element.asJsonPrimitive
        return primitive.asString.toLongOrNull()
            ?: throw DimensionManifestException(
                "$fieldContext must be a 64-bit integer, got '${primitive.asString}'",
            )
    }

    private fun optionalBooleanField(
        entry: JsonObject,
        name: String,
        context: String,
        defaultValue: Boolean,
    ): Boolean {
        val element = entry.get(name) ?: return defaultValue
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isBoolean) {
            throw DimensionManifestException("$context.$name must be a boolean")
        }
        return element.asBoolean
    }

    private fun parseUuid(text: String, context: String): UUID = try {
        UUID.fromString(text)
    } catch (e: IllegalArgumentException) {
        throw DimensionManifestException("$context is not a valid UUID: '$text'", e)
    }

    companion object {
        const val DEFAULT_FILE_NAME: String = "ideawork-dimensions.json"
        const val LEGACY_FORMAT_VERSION: Int = 1
        const val FORMAT_VERSION: Int = 2

        /**
         * Creates a repository whose manifest is [fileName] inside [dataDirectory]. The directory
         * and file are created lazily by [saveAll]; construction does not create them.
         */
        @JvmStatic
        @JvmOverloads
        fun inDirectory(
            dataDirectory: Path,
            fileName: String = DEFAULT_FILE_NAME,
        ): DimensionManifestRepository = DimensionManifestRepository(dataDirectory.resolve(fileName))
    }
}
