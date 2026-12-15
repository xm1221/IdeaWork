package cn.xm1221.ideawork.api.worldgen

import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import java.util.UUID

/**
 * Execution state of a staged worldgen job.
 */
enum class WorldGenJobState {
    PENDING,
    RUNNING,
    COMPLETED,
    CANCELLED,
    FAILED,
}

/**
 * Per-tick adaptive budget configuration for staged worldgen.
 *
 * Starts with [baseTimeBudgetNanos] (`3.5ms` default) and [maxBlocksPerTick], and automatically
 * contracts toward [minTimeBudgetNanos] / [minBlocksPerTick] when server MSPT exceeds [targetMsptMs].
 */
data class WorldGenBudgetConfig @JvmOverloads constructor(
    val baseTimeBudgetNanos: Long = 3_500_000L,
    val minTimeBudgetNanos: Long = 500_000L,
    val targetMsptMs: Double = 35.0,
    val maxBlocksPerTick: Int = 512,
    val minBlocksPerTick: Int = 32,
) {
    init {
        require(minTimeBudgetNanos > 0L) { "minTimeBudgetNanos must be positive" }
        require(baseTimeBudgetNanos >= minTimeBudgetNanos) {
            "baseTimeBudgetNanos ($baseTimeBudgetNanos) must be >= minTimeBudgetNanos ($minTimeBudgetNanos)"
        }
        require(targetMsptMs > 0.0) { "targetMsptMs must be positive" }
        require(minBlocksPerTick > 0) { "minBlocksPerTick must be positive" }
        require(maxBlocksPerTick >= minBlocksPerTick) {
            "maxBlocksPerTick ($maxBlocksPerTick) must be >= minBlocksPerTick ($minBlocksPerTick)"
        }
    }
}

/**
 * Persisted checkpoint capturing completed stage IDs so interrupted generation resumes cleanly
 * without replaying completed stages.
 */
data class WorldGenCheckpoint(
    val jobId: UUID,
    val blueprintId: ResourceLocation,
    val dimensionId: ResourceLocation,
    val origin: BlockPos,
    val seed: Long,
    val radius: Int,
    val completedStageIds: Set<String>,
)

/**
 * Live snapshot of a staged worldgen job's progress.
 */
data class WorldGenProgress(
    val jobId: UUID,
    val blueprintId: ResourceLocation,
    val dimensionId: ResourceLocation,
    val state: WorldGenJobState,
    val currentStageIndex: Int,
    val totalStages: Int,
    val currentStageId: String?,
    val placedBlocks: Int,
    val totalBlocks: Int,
    val ticksElapsed: Int,
    val lastTickNanos: Long,
)
