package cn.xm1221.ideawork.vfx

import cn.xm1221.ideawork.IdeaWork
import cn.xm1221.ideawork.api.vfx.GenesisTimeline
import cn.xm1221.ideawork.api.vfx.GenesisTimelineService
import cn.xm1221.ideawork.api.vfx.VfxCue
import cn.xm1221.ideawork.api.vfx.VfxService
import cn.xm1221.ideawork.api.worldgen.WorldGenService
import cn.xm1221.ideawork.dimension.runtime.IdeaWorkDimensionRuntime
import net.minecraft.server.MinecraftServer
import net.minecraft.world.phys.Vec3
import org.apache.logging.log4j.LogManager
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Server-tick scheduler for [GenesisTimeline] runs.
 */
internal class DefaultGenesisTimelineService(
    private val serverProvider: () -> MinecraftServer? = { IdeaWorkDimensionRuntime.currentServerOrNull() },
    private val vfxServiceProvider: () -> VfxService,
    private val worldGenServiceProvider: () -> WorldGenService,
) : GenesisTimelineService {
    private val logger = LogManager.getLogger("${IdeaWork.MOD_ID}/timeline")
    private val runs = ConcurrentHashMap<UUID, ActiveRun>()

    override fun launch(timeline: GenesisTimeline): UUID {
        val runId = UUID.randomUUID()
        val active = ActiveRun(runId = runId, timeline = timeline)
        runs[runId] = active
        serverProvider()?.let { server ->
            if (server.isSameThread) {
                stepRun(server, active)
            }
        }
        return runId
    }

    override fun cancel(runId: UUID): Boolean {
        val active = runs.remove(runId) ?: return false
        val vfx = vfxServiceProvider()
        for (vfxId in active.spawnedVfxIds) {
            runCatching { vfx.cancel(vfxId) }
        }
        val worldGen = worldGenServiceProvider()
        for (jobId in active.spawnedWorldGenJobIds) {
            runCatching { worldGen.cancel(jobId) }
        }
        return true
    }

    override fun isRunning(runId: UUID): Boolean = runs.containsKey(runId)

    override fun activeRuns(): Int = runs.size

    fun clearAll() {
        for (id in runs.keys.toList()) {
            cancel(id)
        }
    }

    fun tick(server: MinecraftServer) {
        if (!server.isSameThread || runs.isEmpty()) {
            return
        }
        for (run in runs.values.toList()) {
            stepRun(server, run)
        }
    }

    private fun stepRun(server: MinecraftServer, run: ActiveRun) {
        val entries = run.timeline.entries
        while (run.cursor < entries.size && entries[run.cursor].startTick <= run.elapsedTicks) {
            val entry = entries[run.cursor]
            run.cursor++
            executeEntry(server, run, entry)
        }
        if (run.cursor >= entries.size) {
            runs.remove(run.runId)
        } else {
            run.elapsedTicks++
        }
    }

    private fun executeEntry(
        server: MinecraftServer,
        run: ActiveRun,
        entry: GenesisTimeline.TimelineEntry,
    ) {
        when (entry) {
            is GenesisTimeline.TimelineEntry.Vfx -> {
                val cue = VfxCue.builder(
                    presetId = entry.presetId,
                    dimensionId = run.timeline.dimensionId,
                    anchor = Vec3.atCenterOf(run.timeline.origin),
                )
                    .radius(entry.radius)
                    .durationTicks(entry.durationTicks)
                    .seed(run.timeline.seed xor entry.startTick.toLong())
                    .curveId(entry.curveId)
                    .intensity(entry.intensity)
                    .colorRgb(entry.colorRgb)
                    .build()
                val vfxId = vfxServiceProvider().play(cue)
                run.spawnedVfxIds.add(vfxId)
            }
            is GenesisTimeline.TimelineEntry.Blueprint -> {
                val result = worldGenServiceProvider().submit(
                    dimensionId = run.timeline.dimensionId,
                    origin = run.timeline.origin,
                    seed = run.timeline.seed,
                    radius = entry.radius,
                    blueprint = entry.blueprint,
                    budget = entry.budget,
                )
                result.value?.let { run.spawnedWorldGenJobIds.add(it.jobId) }
            }
            is GenesisTimeline.TimelineEntry.Callback -> {
                try {
                    entry.action(server)
                } catch (t: Throwable) {
                    logger.warn("Timeline {} callback threw at tick {}: {}", run.runId, entry.startTick, t.message)
                }
            }
        }
    }

    private class ActiveRun(
        val runId: UUID,
        val timeline: GenesisTimeline,
    ) {
        var elapsedTicks: Int = 0
        var cursor: Int = 0
        val spawnedVfxIds = ArrayList<UUID>()
        val spawnedWorldGenJobIds = ArrayList<UUID>()
    }
}
