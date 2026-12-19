package cn.xm1221.ideawork.config

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.architectury.platform.Platform
import org.apache.logging.log4j.LogManager
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Runtime configuration for IdeaWork, persisted as `<configDir>/ideawork.json`.
 *
 * Built-in test cases and `/ideawork test ...` commands are gated by [enableBuiltinTests],
 * which defaults to `true` in development environments and `false` in production, and can always
 * be overridden via `-Dideawork.builtinTests=true|false`.
 */
data class IdeaWorkConfig @JvmOverloads constructor(
    val enableBuiltinTests: Boolean = false,
    val autoRestorePersistentDimensions: Boolean = true,
    val cleanupEphemeralDimensionsOnShutdown: Boolean = true,
    val enforceAclOnDimensionChange: Boolean = true,
    val maxDynamicBiomes: Int = DEFAULT_MAX_DYNAMIC_BIOMES,
) {
    companion object {
        const val FILE_NAME: String = "ideawork.json"
        const val PROP_BUILTIN_TESTS: String = "ideawork.builtinTests"
        const val DEFAULT_MAX_DYNAMIC_BIOMES: Int = 256
        const val MIN_DYNAMIC_BIOMES: Int = 1
        const val MAX_DYNAMIC_BIOMES: Int = 4096

        private val logger = LogManager.getLogger("ideawork/config")
        private val gson = GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create()

        /**
         * Loads configuration from the platform config directory, using [Platform.isDevelopmentEnvironment]
         * as the default for [enableBuiltinTests].
         */
        @JvmStatic
        fun loadFromPlatform(): IdeaWorkConfig {
            val configFile = Platform.getConfigFolder().resolve(FILE_NAME)
            return loadOrCreate(
                configFile = configFile,
                defaultEnableBuiltinTests = Platform.isDevelopmentEnvironment(),
            )
        }

        /**
         * Loads [configFile] if present, or creates it with defaults when absent.
         *
         * Malformed JSON or I/O failures log a warning and fall back to defaults rather than
         * crashing mod initialization. [systemPropertyOverride] (`"true"` / `"false"`,
         * case-insensitive) always takes precedence over the file value.
         */
        @JvmStatic
        @JvmOverloads
        fun loadOrCreate(
            configFile: Path,
            defaultEnableBuiltinTests: Boolean,
            systemPropertyOverride: String? = System.getProperty(PROP_BUILTIN_TESTS),
        ): IdeaWorkConfig {
            val defaults = IdeaWorkConfig(enableBuiltinTests = defaultEnableBuiltinTests)
            val normalized = configFile.toAbsolutePath().normalize()

            val base = if (!Files.exists(normalized)) {
                writeQuietly(normalized, defaults)
                defaults
            } else {
                readQuietly(normalized, defaults)
            }

            return applySystemPropertyOverride(base, systemPropertyOverride)
        }

        private fun applySystemPropertyOverride(
            config: IdeaWorkConfig,
            systemPropertyOverride: String?,
        ): IdeaWorkConfig {
            val trimmed = systemPropertyOverride?.trim()?.lowercase() ?: return config
            return when (trimmed) {
                "true" -> config.copy(enableBuiltinTests = true)
                "false" -> config.copy(enableBuiltinTests = false)
                else -> config
            }
        }

        private fun readQuietly(configFile: Path, defaults: IdeaWorkConfig): IdeaWorkConfig {
            val raw = try {
                Files.readString(configFile, StandardCharsets.UTF_8)
            } catch (e: IOException) {
                logger.warn("Failed to read IdeaWork config '{}': {}; using defaults", configFile, e.message)
                return defaults
            } catch (e: SecurityException) {
                logger.warn("Cannot access IdeaWork config '{}': {}; using defaults", configFile, e.message)
                return defaults
            }

            return try {
                val parsed = JsonParser.parseString(raw)
                if (!parsed.isJsonObject) {
                    logger.warn("IdeaWork config '{}' must be a JSON object; using defaults", configFile)
                    return defaults
                }
                decode(parsed.asJsonObject, defaults)
            } catch (e: RuntimeException) {
                logger.warn("Malformed IdeaWork config '{}': {}; using defaults", configFile, e.message)
                defaults
            }
        }

        private fun decode(obj: JsonObject, defaults: IdeaWorkConfig): IdeaWorkConfig =
            IdeaWorkConfig(
                enableBuiltinTests = booleanOrDefault(obj.get("enableBuiltinTests"), defaults.enableBuiltinTests),
                autoRestorePersistentDimensions = booleanOrDefault(
                    obj.get("autoRestorePersistentDimensions"),
                    defaults.autoRestorePersistentDimensions,
                ),
                cleanupEphemeralDimensionsOnShutdown = booleanOrDefault(
                    obj.get("cleanupEphemeralDimensionsOnShutdown"),
                    defaults.cleanupEphemeralDimensionsOnShutdown,
                ),
                enforceAclOnDimensionChange = booleanOrDefault(
                    obj.get("enforceAclOnDimensionChange"),
                    defaults.enforceAclOnDimensionChange,
                ),
                maxDynamicBiomes = intOrDefault(
                    obj.get("maxDynamicBiomes"),
                    defaults.maxDynamicBiomes,
                ).coerceIn(MIN_DYNAMIC_BIOMES, MAX_DYNAMIC_BIOMES),
            )

        private fun intOrDefault(element: JsonElement?, fallback: Int): Int {
            if (element == null || !element.isJsonPrimitive) {
                return fallback
            }
            val primitive = element.asJsonPrimitive
            return if (primitive.isNumber) {
                runCatching { primitive.asInt }.getOrDefault(fallback)
            } else {
                fallback
            }
        }

        private fun booleanOrDefault(element: JsonElement?, fallback: Boolean): Boolean {
            if (element == null || !element.isJsonPrimitive) {
                return fallback
            }
            val primitive = element.asJsonPrimitive
            return if (primitive.isBoolean) primitive.asBoolean else fallback
        }

        private fun writeQuietly(configFile: Path, config: IdeaWorkConfig) {
            val root = JsonObject().apply {
                addProperty("enableBuiltinTests", config.enableBuiltinTests)
                addProperty("autoRestorePersistentDimensions", config.autoRestorePersistentDimensions)
                addProperty("cleanupEphemeralDimensionsOnShutdown", config.cleanupEphemeralDimensionsOnShutdown)
                addProperty("enforceAclOnDimensionChange", config.enforceAclOnDimensionChange)
                addProperty("maxDynamicBiomes", config.maxDynamicBiomes)
            }
            val json = gson.toJson(root) + "\n"
            val parent = configFile.parent ?: return
            try {
                Files.createDirectories(parent)
                val temp = Files.createTempFile(parent, "${configFile.fileName}.", ".tmp")
                try {
                    Files.writeString(temp, json, StandardCharsets.UTF_8)
                    try {
                        Files.move(
                            temp,
                            configFile,
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(temp, configFile, StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally {
                    Files.deleteIfExists(temp)
                }
            } catch (e: IOException) {
                logger.warn("Failed to write default IdeaWork config '{}': {}", configFile, e.message)
            } catch (e: SecurityException) {
                logger.warn("Cannot write default IdeaWork config '{}': {}", configFile, e.message)
            }
        }
    }
}
