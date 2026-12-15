package cn.xm1221.ideawork.worldgen

import cn.xm1221.ideawork.api.worldgen.WorldGenBudgetConfig
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Computed per-tick slice for a staged worldgen job.
 */
internal data class TickSlice(
    val timeBudgetNanos: Long,
    val maxBlocks: Int,
)

/**
 * Pure adaptive tick-budget calculator.
 *
 * When server MSPT is at or below [WorldGenBudgetConfig.targetMsptMs], the full budget is used.
 * Between `targetMsptMs` and `50.0ms`, the budget smoothly contracts toward the configured minima.
 */
internal object AdaptiveTickBudget {
    const val CRITICAL_MSPT_MS: Double = 50.0

    @JvmStatic
    fun compute(config: WorldGenBudgetConfig, recentMsptMs: Double): TickSlice {
        if (!recentMsptMs.isFinite() || recentMsptMs <= config.targetMsptMs) {
            return TickSlice(config.baseTimeBudgetNanos, config.maxBlocksPerTick)
        }
        if (recentMsptMs >= CRITICAL_MSPT_MS) {
            return TickSlice(config.minTimeBudgetNanos, config.minBlocksPerTick)
        }

        val overloadSpan = (CRITICAL_MSPT_MS - config.targetMsptMs).coerceAtLeast(1.0)
        val loadFactor = ((recentMsptMs - config.targetMsptMs) / overloadSpan).coerceIn(0.0, 1.0)
        val scale = 1.0 - loadFactor

        val timeSpan = config.baseTimeBudgetNanos - config.minTimeBudgetNanos
        val timeBudget = (config.minTimeBudgetNanos + (timeSpan * scale).roundToLong())
            .coerceIn(config.minTimeBudgetNanos, config.baseTimeBudgetNanos)

        val blockSpan = config.maxBlocksPerTick - config.minBlocksPerTick
        val maxBlocks = (config.minBlocksPerTick + (blockSpan * scale).roundToInt())
            .coerceIn(config.minBlocksPerTick, config.maxBlocksPerTick)

        return TickSlice(timeBudgetNanos = timeBudget, maxBlocks = maxBlocks)
    }
}
