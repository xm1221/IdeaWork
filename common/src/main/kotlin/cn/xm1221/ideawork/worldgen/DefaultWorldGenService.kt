package cn.xm1221.ideawork.worldgen

import cn.xm1221.ideawork.IdeaWork
import cn.xm1221.ideawork.api.dimension.DimensionOperationResult
import cn.xm1221.ideawork.api.dimension.DimensionOperationStatus
import cn.xm1221.ideawork.api.vfx.VfxCue
import cn.xm1221.ideawork.api.vfx.VfxService
import cn.xm1221.ideawork.api.worldgen.BlockPlacement
import cn.xm1221.ideawork.api.worldgen.GenerationStage
import cn.xm1221.ideawork.api.worldgen.StageCompileContext
import cn.xm1221.ideawork.api.worldgen.WorldBlueprint
import cn.xm1221.ideawork.api.worldgen.WorldGenBudgetConfig
import cn.xm1221.ideawork.api.worldgen.WorldGenCheckpoint
import cn.xm1221.ideawork.api.worldgen.WorldGenJobState
import cn.xm1221.ideawork.api.worldgen.WorldGenProgress
import cn.xm1221.ideawork.api.worldgen.WorldGenService
import cn.xm1221.ideawork.dimension.runtime.IdeaWorkDimensionRuntime
import cn.xm1221.ideawork.dimension.runtime.levelKeyOf
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.block.Block
import net.minecraft.world.phys.Vec3
import org.apache.logging.log4j.LogManager
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Staged, tick-budgeted, checkpointed [WorldGenService] implementation.
 */
internal class DefaultWorldGenService(
    private val serverProvider: () -> MinecraftServer? = { IdeaWorkDimensionRuntime.currentServerOrNull() },
    private val vfxServiceProvider: () -> VfxService? = { null },
) : WorldGenService {
    private val logger = LogManager.getLogger("${IdeaWork.MOD_ID}/worldgen")
    private val activeJobsMap = ConcurrentHashMap<UUID, ActiveJob>()
    private val terminalSnapshots = ConcurrentHashMap<UUID, WorldGenProgress>()

    @Volatile
    private var checkpointStore: WorldGenCheckpointStore? = null

    fun attach(dataDirectory: Path) {
        checkpointStore = WorldGenCheckpointStore(dataDirectory.resolve(WorldGenCheckpointStore.FILE_NAME))
    }

    fun detach() {
        activeJobsMap.clear()
        terminalSnapshots.clear()
        checkpointStore = null
    }

    override fun submit(
        dimensionId: ResourceLocation,
        origin: BlockPos,
        seed: Long,
        radius: Int,
        blueprint: WorldBlueprint,
        budget: WorldGenBudgetConfig,
    ): DimensionOperationResult<WorldGenProgress> {
        val checkpoint = WorldGenCheckpoint(
            jobId = UUID.randomUUID(),
            blueprintId = blueprint.id,
            dimensionId = dimensionId,
            origin = origin.immutable(),
            seed = seed,
            radius = radius,
            completedStageIds = emptySet(),
        )
        return enqueueFromCheckpoint(checkpoint, blueprint, budget)
    }

    override fun resume(
        checkpoint: WorldGenCheckpoint,
        blueprint: WorldBlueprint,
        budget: WorldGenBudgetConfig,
    ): DimensionOperationResult<WorldGenProgress> =
        enqueueFromCheckpoint(checkpoint, blueprint, budget)

    override fun cancel(jobId: UUID): Boolean {
        val job = activeJobsMap.remove(jobId) ?: return false
        job.state = WorldGenJobState.CANCELLED
        terminalSnapshots[jobId] = job.toProgress()
        checkpointStore?.remove(jobId)
        return true
    }

    override fun status(jobId: UUID): WorldGenProgress? =
        activeJobsMap[jobId]?.toProgress() ?: terminalSnapshots[jobId]

    override fun checkpoint(jobId: UUID): WorldGenCheckpoint? =
        activeJobsMap[jobId]?.toCheckpoint() ?: checkpointStore?.find(jobId)

    override fun activeJobs(): List<WorldGenProgress> =
        activeJobsMap.values.map { it.toProgress() }

    fun tick(server: MinecraftServer) {
        if (activeJobsMap.isEmpty() || !server.isSameThread) {
            return
        }
        val recentMspt = server.averageTickTime.toDouble()
        for (job in activeJobsMap.values.toList()) {
            stepJob(server, job, recentMspt)
        }
    }

    /**
     * Advances active jobs synchronously on the server thread up to [maxTicks] iterations.
     * Used by the built-in self-test suite.
     */
    internal fun tickNow(server: MinecraftServer, maxTicks: Int): Int {
        var ticks = 0
        while (ticks < maxTicks && activeJobsMap.isNotEmpty()) {
            tick(server)
            ticks++
        }
        return ticks
    }

    private fun enqueueFromCheckpoint(
        checkpoint: WorldGenCheckpoint,
        blueprint: WorldBlueprint,
        budget: WorldGenBudgetConfig,
    ): DimensionOperationResult<WorldGenProgress> {
        val server = serverProvider()
            ?: return DimensionOperationResult.failure(
                DimensionOperationStatus.NOT_READY,
                "IdeaWork server runtime is not active.",
            )
        if (!server.isSameThread) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.WRONG_THREAD,
                "WorldGenService must be called on the server thread.",
            )
        }
        if (checkpoint.blueprintId != blueprint.id) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.INVALID_ARGUMENT,
                "Checkpoint blueprint '${checkpoint.blueprintId}' does not match '${blueprint.id}'.",
            )
        }
        if (checkpoint.radius !in 1..blueprint.maxRadius) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.INVALID_ARGUMENT,
                "Radius ${checkpoint.radius} exceeds blueprint '${blueprint.id}' limit (1..${blueprint.maxRadius}).",
            )
        }
        if (server.getLevel(levelKeyOf(checkpoint.dimensionId)) == null) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.NOT_MOUNTED,
                "Dimension '${checkpoint.dimensionId}' is not mounted.",
            )
        }
        if (activeJobsMap.containsKey(checkpoint.jobId)) {
            return DimensionOperationResult.failure(
                DimensionOperationStatus.ALREADY_EXISTS,
                "Worldgen job ${checkpoint.jobId} is already active.",
            )
        }

        val compileContext = StageCompileContext(checkpoint.origin, checkpoint.seed, checkpoint.radius)
        val compiledStages = ArrayList<CompiledStage>()
        var totalBlocks = 0

        for (stage in blueprint.stages) {
            if (checkpoint.completedStageIds.contains(stage.id)) {
                continue
            }
            val rawPlacements = try {
                stage.compile(compileContext)
            } catch (t: Throwable) {
                return DimensionOperationResult.failure(
                    DimensionOperationStatus.FAILED,
                    "Stage '${stage.id}' failed to compile: ${t.message ?: t.javaClass.simpleName}",
                )
            }
            totalBlocks += rawPlacements.size
            if (totalBlocks > blueprint.maxTotalBlocks) {
                return DimensionOperationResult.failure(
                    DimensionOperationStatus.INVALID_ARGUMENT,
                    "Compiled blueprint exceeds maxTotalBlocks (${blueprint.maxTotalBlocks}).",
                )
            }
            val sorted = rawPlacements.sortedWith(
                compareBy<BlockPlacement>(
                    { it.pos.x shr 4 },
                    { it.pos.z shr 4 },
                    { it.pos.y },
                    { it.pos.x },
                    { it.pos.z },
                ),
            )
            compiledStages.add(CompiledStage(stage = stage, placements = sorted))
        }

        if (compiledStages.isEmpty()) {
            val completed = WorldGenProgress(
                jobId = checkpoint.jobId,
                blueprintId = blueprint.id,
                dimensionId = checkpoint.dimensionId,
                state = WorldGenJobState.COMPLETED,
                currentStageIndex = blueprint.stages.size,
                totalStages = blueprint.stages.size,
                currentStageId = null,
                placedBlocks = 0,
                totalBlocks = 0,
                ticksElapsed = 0,
                lastTickNanos = 0L,
            )
            terminalSnapshots[checkpoint.jobId] = completed
            checkpointStore?.remove(checkpoint.jobId)
            return DimensionOperationResult.unchanged(
                "All stages in '${blueprint.id}' were already completed.",
                completed,
            )
        }

        val job = ActiveJob(
            jobId = checkpoint.jobId,
            blueprint = blueprint,
            dimensionId = checkpoint.dimensionId,
            origin = checkpoint.origin,
            seed = checkpoint.seed,
            radius = checkpoint.radius,
            budget = budget,
            stages = compiledStages,
            completedStageIds = LinkedHashSet(checkpoint.completedStageIds),
            totalBlocks = totalBlocks,
        )
        activeJobsMap[job.jobId] = job
        checkpointStore?.put(job.toCheckpoint())
        return DimensionOperationResult.success(
            "Submitted worldgen job ${job.jobId} (${compiledStages.size} stage(s), $totalBlocks block(s)).",
            job.toProgress(),
        )
    }

    private fun stepJob(server: MinecraftServer, job: ActiveJob, recentMsptMs: Double) {
        val level = server.getLevel(levelKeyOf(job.dimensionId))
        if (level == null) {
            job.state = WorldGenJobState.FAILED
            activeJobsMap.remove(job.jobId)
            terminalSnapshots[job.jobId] = job.toProgress()
            logger.warn("Worldgen job {} failed because dimension '{}' was unmounted", job.jobId, job.dimensionId)
            return
        }

        job.state = WorldGenJobState.RUNNING
        job.ticksElapsed++

        val slice = AdaptiveTickBudget.compute(job.budget, recentMsptMs)
        val tickStartNs = System.nanoTime()
        var placedThisTick = 0
        val writeFlags = Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE

        while (job.stageIndex < job.stages.size) {
            val current = job.stages[job.stageIndex]
            if (!current.vfxTriggered) {
                current.vfxTriggered = true
                triggerStageVfx(job, current.stage)
            }

            while (job.placementCursor < current.placements.size) {
                if (placedThisTick >= slice.maxBlocks) {
                    job.lastTickNanos = System.nanoTime() - tickStartNs
                    return
                }
                if (placedThisTick > 0 && System.nanoTime() - tickStartNs >= slice.timeBudgetNanos) {
                    job.lastTickNanos = System.nanoTime() - tickStartNs
                    return
                }
                val placement = current.placements[job.placementCursor]
                if (level.isInWorldBounds(placement.pos)) {
                    level.setBlock(placement.pos, placement.state, writeFlags)
                    placement.onPlaced?.let { hook ->
                        runCatching { hook(level, placement.pos) }
                            .onFailure { logger.warn("BlockPlacement onPlaced hook failed at {}: {}", placement.pos, it.message) }
                    }
                }
                job.placementCursor++
                job.placedBlocks++
                placedThisTick++
            }

            job.completedStageIds.add(current.stage.id)
            job.stageIndex++
            job.placementCursor = 0
            checkpointStore?.put(job.toCheckpoint())
        }

        job.lastTickNanos = System.nanoTime() - tickStartNs
        job.state = WorldGenJobState.COMPLETED
        activeJobsMap.remove(job.jobId)
        terminalSnapshots[job.jobId] = job.toProgress()
        checkpointStore?.remove(job.jobId)
        logger.info(
            "Completed worldgen job {} ({}) in {} tick(s), {} block(s)",
            job.jobId,
            job.blueprint.id,
            job.ticksElapsed,
            job.placedBlocks,
        )
    }

    private fun triggerStageVfx(job: ActiveJob, stage: GenerationStage) {
        val presetId = stage.vfxPresetId ?: return
        val vfx = vfxServiceProvider() ?: return
        val cue = VfxCue.builder(presetId, job.dimensionId, Vec3.atCenterOf(job.origin))
            .radius(job.radius.toFloat().coerceAtLeast(3.0f))
            .durationTicks(stage.vfxDurationTicks)
            .seed(job.seed xor stage.order.toLong())
            .colorRgb(stage.vfxColorRgb)
            .build()
        runCatching { vfx.play(cue) }
    }

    private class CompiledStage(
        val stage: GenerationStage,
        val placements: List<BlockPlacement>,
        var vfxTriggered: Boolean = false,
    )

    private class ActiveJob(
        val jobId: UUID,
        val blueprint: WorldBlueprint,
        val dimensionId: ResourceLocation,
        val origin: BlockPos,
        val seed: Long,
        val radius: Int,
        val budget: WorldGenBudgetConfig,
        val stages: List<CompiledStage>,
        val completedStageIds: MutableSet<String>,
        val totalBlocks: Int,
    ) {
        var state: WorldGenJobState = WorldGenJobState.PENDING
        var stageIndex: Int = 0
        var placementCursor: Int = 0
        var placedBlocks: Int = 0
        var ticksElapsed: Int = 0
        var lastTickNanos: Long = 0L

        fun toCheckpoint(): WorldGenCheckpoint = WorldGenCheckpoint(
            jobId = jobId,
            blueprintId = blueprint.id,
            dimensionId = dimensionId,
            origin = origin,
            seed = seed,
            radius = radius,
            completedStageIds = completedStageIds.toSet(),
        )

        fun toProgress(): WorldGenProgress = WorldGenProgress(
            jobId = jobId,
            blueprintId = blueprint.id,
            dimensionId = dimensionId,
            state = state,
            currentStageIndex = stageIndex.coerceAtMost(stages.size),
            totalStages = stages.size,
            currentStageId = stages.getOrNull(stageIndex)?.stage?.id,
            placedBlocks = placedBlocks,
            totalBlocks = totalBlocks,
            ticksElapsed = ticksElapsed,
            lastTickNanos = lastTickNanos,
        )
    }
}
