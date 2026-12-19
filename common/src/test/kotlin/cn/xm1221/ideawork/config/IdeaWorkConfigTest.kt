package cn.xm1221.ideawork.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class IdeaWorkConfigTest {
    @Test
    fun `missing config file is created with dev or prod default`(@TempDir tempDir: Path) {
        val devFile = tempDir.resolve("dev").resolve("ideawork.json")
        val devCfg = IdeaWorkConfig.loadOrCreate(devFile, defaultEnableBuiltinTests = true, systemPropertyOverride = null)
        assertTrue(devCfg.enableBuiltinTests)
        assertTrue(Files.exists(devFile))

        val prodFile = tempDir.resolve("prod").resolve("ideawork.json")
        val prodCfg = IdeaWorkConfig.loadOrCreate(prodFile, defaultEnableBuiltinTests = false, systemPropertyOverride = null)
        assertFalse(prodCfg.enableBuiltinTests)
        assertTrue(Files.exists(prodFile))
    }

    @Test
    fun `explicit file values are respected and system property overrides them`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("ideawork.json")
        Files.writeString(
            file,
            """
            {
              "enableBuiltinTests": false,
              "autoRestorePersistentDimensions": false,
              "cleanupEphemeralDimensionsOnShutdown": true,
              "enforceAclOnDimensionChange": false
            }
            """.trimIndent(),
            StandardCharsets.UTF_8,
        )

        val loaded = IdeaWorkConfig.loadOrCreate(file, defaultEnableBuiltinTests = true, systemPropertyOverride = null)
        assertFalse(loaded.enableBuiltinTests)
        assertFalse(loaded.autoRestorePersistentDimensions)
        assertTrue(loaded.cleanupEphemeralDimensionsOnShutdown)
        assertFalse(loaded.enforceAclOnDimensionChange)

        val forcedTrue = IdeaWorkConfig.loadOrCreate(file, defaultEnableBuiltinTests = true, systemPropertyOverride = "true")
        assertTrue(forcedTrue.enableBuiltinTests)

        val forcedFalse = IdeaWorkConfig.loadOrCreate(file, defaultEnableBuiltinTests = true, systemPropertyOverride = "FALSE")
        assertFalse(forcedFalse.enableBuiltinTests)
    }

    @Test
    fun `malformed config falls back safely without throwing`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("broken.json")
        Files.writeString(file, "{ broken json", StandardCharsets.UTF_8)

        val loaded = IdeaWorkConfig.loadOrCreate(file, defaultEnableBuiltinTests = false, systemPropertyOverride = null)
        assertEquals(IdeaWorkConfig(enableBuiltinTests = false), loaded)
    }

    @Test
    fun `maxDynamicBiomes decodes, clamps, and defaults properly`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("quota.json")
        Files.writeString(
            file,
            """
            {
              "enableBuiltinTests": false,
              "maxDynamicBiomes": 99999
            }
            """.trimIndent(),
            StandardCharsets.UTF_8,
        )
        val clampedHigh = IdeaWorkConfig.loadOrCreate(file, defaultEnableBuiltinTests = false, systemPropertyOverride = null)
        assertEquals(IdeaWorkConfig.MAX_DYNAMIC_BIOMES, clampedHigh.maxDynamicBiomes)

        Files.writeString(
            file,
            """
            {
              "enableBuiltinTests": false,
              "maxDynamicBiomes": -5
            }
            """.trimIndent(),
            StandardCharsets.UTF_8,
        )
        val clampedLow = IdeaWorkConfig.loadOrCreate(file, defaultEnableBuiltinTests = false, systemPropertyOverride = null)
        assertEquals(IdeaWorkConfig.MIN_DYNAMIC_BIOMES, clampedLow.maxDynamicBiomes)
    }
}
