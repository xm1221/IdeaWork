package cn.xm1221.ideawork.api.worldgen

import cn.xm1221.ideawork.api.dimension.DimensionOperationResult
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import java.util.UUID

/**
 * Public service for submitting, resuming, inspecting, and cancelling staged [WorldBlueprint] jobs.
 */
interface WorldGenService {
    fun submit(
        dimensionId: ResourceLocation,
        origin: BlockPos,
        seed: Long,
        radius: Int,
        blueprint: WorldBlueprint,
        budget: WorldGenBudgetConfig,
    ): DimensionOperationResult<WorldGenProgress>

    fun submit(
        dimensionId: ResourceLocation,
        origin: BlockPos,
        seed: Long,
        radius: Int,
        blueprint: WorldBlueprint,
    ): DimensionOperationResult<WorldGenProgress> =
        submit(dimensionId, origin, seed, radius, blueprint, WorldGenBudgetConfig())

    fun resume(
        checkpoint: WorldGenCheckpoint,
        blueprint: WorldBlueprint,
        budget: WorldGenBudgetConfig,
    ): DimensionOperationResult<WorldGenProgress>

    fun resume(
        checkpoint: WorldGenCheckpoint,
        blueprint: WorldBlueprint,
    ): DimensionOperationResult<WorldGenProgress> =
        resume(checkpoint, blueprint, WorldGenBudgetConfig())

    fun cancel(jobId: UUID): Boolean

    fun status(jobId: UUID): WorldGenProgress?

    fun checkpoint(jobId: UUID): WorldGenCheckpoint?

    fun activeJobs(): List<WorldGenProgress>
}
