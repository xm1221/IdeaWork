package cn.xm1221.ideawork.api.vfx

import cn.xm1221.ideawork.api.worldgen.WorldBlueprint
import cn.xm1221.ideawork.api.worldgen.WorldGenBudgetConfig
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import java.util.UUID
import java.util.function.Consumer

/**
 * Unified server tick timeline combining worldgen blueprint submissions, VFX cues, and callbacks.
 */
class GenesisTimeline private constructor(
    val dimensionId: ResourceLocation,
    val origin: BlockPos,
    val seed: Long,
    val entries: List<TimelineEntry>,
) {
    sealed class TimelineEntry(val startTick: Int) {
        class Vfx(
            startTick: Int,
            val presetId: ResourceLocation,
            val radius: Float,
            val durationTicks: Int,
            val curveId: ResourceLocation,
            val intensity: Float,
            val colorRgb: Int = VfxCue.DEFAULT_COLOR_RGB,
        ) : TimelineEntry(startTick)

        class Blueprint(
            startTick: Int,
            val blueprint: WorldBlueprint,
            val radius: Int,
            val budget: WorldGenBudgetConfig,
        ) : TimelineEntry(startTick)

        class Callback(
            startTick: Int,
            val action: (MinecraftServer) -> Unit,
        ) : TimelineEntry(startTick)
    }

    class Builder(
        private val dimensionId: ResourceLocation,
        private val origin: BlockPos,
        private val seed: Long,
    ) {
        private val entries = ArrayList<TimelineEntry>()

        @JvmOverloads
        fun addVfxAt(
            startTick: Int,
            presetId: ResourceLocation,
            radius: Float = 6.0f,
            durationTicks: Int = 60,
            curveId: ResourceLocation = VfxCurve.EASE_OUT,
            intensity: Float = 1.0f,
            colorRgb: Int = VfxCue.DEFAULT_COLOR_RGB,
        ): Builder = apply {
            require(startTick >= 0) { "startTick must not be negative" }
            val normalizedColor = if (colorRgb == VfxCue.DEFAULT_COLOR_RGB) VfxCue.DEFAULT_COLOR_RGB else (colorRgb and 0xFFFFFF)
            entries.add(TimelineEntry.Vfx(startTick, presetId, radius, durationTicks, curveId, intensity, normalizedColor))
        }

        @JvmOverloads
        fun addBlueprintAt(
            startTick: Int,
            blueprint: WorldBlueprint,
            radius: Int,
            budget: WorldGenBudgetConfig = WorldGenBudgetConfig(),
        ): Builder = apply {
            require(startTick >= 0) { "startTick must not be negative" }
            entries.add(TimelineEntry.Blueprint(startTick, blueprint, radius, budget))
        }

        fun addCallbackAt(startTick: Int, action: Consumer<MinecraftServer>): Builder = apply {
            require(startTick >= 0) { "startTick must not be negative" }
            entries.add(TimelineEntry.Callback(startTick) { server -> action.accept(server) })
        }

        fun addCallbackAt(startTick: Int, action: (MinecraftServer) -> Unit): Builder = apply {
            require(startTick >= 0) { "startTick must not be negative" }
            entries.add(TimelineEntry.Callback(startTick, action))
        }

        fun build(): GenesisTimeline {
            val ordered = entries.sortedBy { it.startTick }
            return GenesisTimeline(
                dimensionId = dimensionId,
                origin = origin,
                seed = seed,
                entries = ordered,
            )
        }
    }

    companion object {
        @JvmStatic
        fun builder(
            dimensionId: ResourceLocation,
            origin: BlockPos,
            seed: Long,
        ): Builder = Builder(dimensionId, origin, seed)
    }
}

/**
 * Launches and manages active [GenesisTimeline] runs on the server thread.
 */
interface GenesisTimelineService {
    fun launch(timeline: GenesisTimeline): UUID

    fun cancel(runId: UUID): Boolean

    fun isRunning(runId: UUID): Boolean

    fun activeRuns(): Int
}
