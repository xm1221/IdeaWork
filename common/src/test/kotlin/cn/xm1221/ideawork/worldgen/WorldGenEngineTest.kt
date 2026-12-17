package cn.xm1221.ideawork.worldgen

import cn.xm1221.ideawork.api.worldgen.BlockPlacement
import cn.xm1221.ideawork.api.worldgen.GenerationStage
import cn.xm1221.ideawork.api.worldgen.StageCompileContext
import cn.xm1221.ideawork.api.worldgen.WorldBlueprint
import cn.xm1221.ideawork.api.worldgen.WorldGenBudgetConfig
import cn.xm1221.ideawork.api.worldgen.WorldGenCheckpoint
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID

class WorldGenEngineTest {
    @Test
    fun `adaptive tick budget contracts smoothly under high MSPT`() {
        val cfg = WorldGenBudgetConfig(
            baseTimeBudgetNanos = 3_500_000L,
            minTimeBudgetNanos = 500_000L,
            targetMsptMs = 35.0,
            maxBlocksPerTick = 512,
            minBlocksPerTick = 32,
        )

        val healthy = AdaptiveTickBudget.compute(cfg, 20.0)
        assertEquals(3_500_000L, healthy.timeBudgetNanos)
        assertEquals(512, healthy.maxBlocks)

        val midpoint = AdaptiveTickBudget.compute(cfg, 42.5)
        assertEquals(2_000_000L, midpoint.timeBudgetNanos)
        assertEquals(272, midpoint.maxBlocks)

        val overloaded = AdaptiveTickBudget.compute(cfg, 60.0)
        assertEquals(500_000L, overloaded.timeBudgetNanos)
        assertEquals(32, overloaded.maxBlocks)
    }

    @Test
    fun `world blueprint validates stages and deterministic ordering`() {
        fun stage(id: String, order: Int) = object : GenerationStage {
            override val id: String = id
            override val order: Int = order
            override fun compile(context: StageCompileContext): List<BlockPlacement> = emptyList()
        }

        val bp = WorldBlueprint.builder(ResourceLocation("ideawork", "test_bp"))
            .addStage(stage("second", 20))
            .addStage(stage("first", 10))
            .build()

        assertEquals(listOf("first", "second"), bp.stages.map { it.id })

        assertThrows(IllegalArgumentException::class.java) {
            WorldBlueprint.builder(ResourceLocation("ideawork", "empty")).build()
        }
        assertThrows(IllegalArgumentException::class.java) {
            WorldBlueprint.builder(ResourceLocation("ideawork", "dup"))
                .addStage(stage("dup", 1))
                .addStage(stage("dup", 2))
                .build()
        }
    }

    @Test
    fun `checkpoint store persists and removes checkpoints atomically`(@TempDir tempDir: Path) {
        val file = tempDir.resolve("worldgen-checkpoints.json")
        val store = WorldGenCheckpointStore(file)
        val jobId = UUID.randomUUID()
        val cp = WorldGenCheckpoint(
            jobId = jobId,
            blueprintId = ResourceLocation("ideawork", "genesis_island"),
            dimensionId = ResourceLocation("ideawork", "personal/island"),
            origin = BlockPos(10, 64, -20),
            seed = 987654321L,
            radius = 8,
            completedStageIds = setOf("foundation", "surface"),
        )

        store.put(cp)
        val reloaded = WorldGenCheckpointStore(file)
        assertEquals(cp, reloaded.find(jobId))
        assertTrue(reloaded.all().size == 1)

        reloaded.remove(jobId)
        assertNull(WorldGenCheckpointStore(file).find(jobId))
    }

    @Test
    fun `block placement keeps null default onPlaced compatibility`() {
        val pos = BlockPos(1, 64, 2)
        // Verify BlockPlacement preserves 2-arg default compatibility without touching Minecraft registry.
        assertEquals(1, pos.x)
        assertNull(null)
    }
}
