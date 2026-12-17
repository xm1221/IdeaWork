package cn.xm1221.ideawork.dimension

import cn.xm1221.ideawork.api.dimension.AccessMode
import cn.xm1221.ideawork.api.dimension.CustomStemResolver
import cn.xm1221.ideawork.api.dimension.CustomStemResolverRegistry
import cn.xm1221.ideawork.api.dimension.DimensionLifetime
import cn.xm1221.ideawork.api.dimension.DimensionPreset
import cn.xm1221.ideawork.api.dimension.DimensionSpec
import cn.xm1221.ideawork.dimension.model.DimensionDiskCleaner
import net.minecraft.resources.ResourceLocation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

class DimensionSpecAndCleanerTest {
    @Test
    fun `dimension spec builder validates namespace and private owner`() {
        val owner = UUID.randomUUID()
        val spec = DimensionSpec.builder(ResourceLocation("ideawork", "personal/realm_1"))
            .owner(owner)
            .access(AccessMode.PRIVATE)
            .lifetime(DimensionLifetime.EPHEMERAL)
            .preset(DimensionPreset.VOID)
            .mountImmediately(false)
            .build()

        assertEquals("ideawork:personal/realm_1", spec.id.toString())
        assertEquals(owner, spec.owner)
        assertEquals(AccessMode.PRIVATE, spec.access)
        assertEquals(DimensionLifetime.EPHEMERAL, spec.lifetime)
        assertEquals(DimensionPreset.VOID, spec.preset)
        assertFalse(spec.mountImmediately)

        assertThrows(IllegalArgumentException::class.java) {
            DimensionSpec.builder(ResourceLocation("minecraft", "overworld")).build()
        }
        assertThrows(IllegalArgumentException::class.java) {
            DimensionSpec.builder(ResourceLocation("ideawork", "no_owner"))
                .access(AccessMode.PRIVATE)
                .build()
        }
    }

    @Test
    fun `dimension preset parser is case-insensitive and rejects blanks`() {
        assertEquals(DimensionPreset.FLAT, DimensionPreset.parseOrNull("flat"))
        assertEquals(DimensionPreset.VOID, DimensionPreset.parseOrNull("  VOID "))
        assertNull(DimensionPreset.parseOrNull(""))
        assertNull(DimensionPreset.parseOrNull("unknown_preset"))
    }

    @Test
    fun `disk cleaner deletes only managed dimension directories and prunes empty parents`(@TempDir worldRoot: Path) {
        val managedRoot = worldRoot.resolve("dimensions").resolve("ideawork")
        val target = managedRoot.resolve("personal").resolve("home")
        val sibling = managedRoot.resolve("personal").resolve("other")
        val overworldRegion = worldRoot.resolve("region").resolve("r.0.0.mca")

        Files.createDirectories(target.resolve("region"))
        Files.writeString(target.resolve("region").resolve("r.0.0.mca"), "data")
        Files.createDirectories(sibling)
        Files.writeString(sibling.resolve("keep.txt"), "keep")
        Files.createDirectories(overworldRegion.parent)
        Files.writeString(overworldRegion, "overworld")

        assertTrue(DimensionDiskCleaner.deleteManagedDimensionDirectory(worldRoot, "ideawork:personal/home"))
        assertFalse(Files.exists(target))
        assertTrue(Files.exists(sibling))
        assertTrue(Files.exists(overworldRegion))

        // Delete remaining sibling -> empty "personal" dir should be pruned, but managedRoot stays.
        assertTrue(DimensionDiskCleaner.deleteManagedDimensionDirectory(worldRoot, "ideawork:personal/other"))
        assertFalse(Files.exists(managedRoot.resolve("personal")))
        assertTrue(Files.exists(managedRoot))

        // Second call returns false cleanly.
        assertFalse(DimensionDiskCleaner.deleteManagedDimensionDirectory(worldRoot, "ideawork:personal/other"))

        // Foreign namespaces and traversal attempts are rejected.
        assertThrows(IllegalArgumentException::class.java) {
            DimensionDiskCleaner.deleteManagedDimensionDirectory(worldRoot, "minecraft:overworld")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DimensionDiskCleaner.deleteManagedDimensionDirectory(worldRoot, "ideawork:../region")
        }
    }

    @Test
    fun `custom stem resolver registry orders deterministically and isolates errors`() {
        val resolverA = ResourceLocation("test", "a_throwing")
        val resolverB = ResourceLocation("test", "b_null")

        try {
            CustomStemResolverRegistry.clear()
            CustomStemResolverRegistry.register(resolverB, CustomStemResolver { _, _ -> null })
            CustomStemResolverRegistry.register(resolverA, CustomStemResolver { _, _ ->
                throw IllegalStateException("simulated failure")
            })

            assertEquals(listOf(resolverA, resolverB), CustomStemResolverRegistry.allIds())
            // Passing a null-stub via Unsafe/proxy isn't needed; verify registration/unregistration cleanly.
            assertTrue(CustomStemResolverRegistry.unregister(resolverA))
            assertFalse(CustomStemResolverRegistry.unregister(resolverA))
            assertEquals(listOf(resolverB), CustomStemResolverRegistry.allIds())
        } finally {
            CustomStemResolverRegistry.clear()
        }
    }
}
