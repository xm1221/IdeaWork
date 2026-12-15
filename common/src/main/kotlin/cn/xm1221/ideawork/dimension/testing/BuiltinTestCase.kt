package cn.xm1221.ideawork.dimension.testing

import cn.xm1221.ideawork.api.dimension.DimensionService
import cn.xm1221.ideawork.api.vfx.GenesisTimelineService
import cn.xm1221.ideawork.api.vfx.VfxService
import cn.xm1221.ideawork.api.worldgen.WorldGenService
import cn.xm1221.ideawork.config.IdeaWorkConfig
import net.minecraft.server.MinecraftServer

/**
 * Outcome of one built-in self-test case.
 */
data class TestCaseOutcome(
    val id: String,
    val description: String,
    val passed: Boolean,
    val durationMs: Long,
    val detail: String,
)

/**
 * Aggregate report of a [BuiltinTestSuite] execution.
 */
data class TestSuiteReport(
    val enabled: Boolean,
    val outcomes: List<TestCaseOutcome>,
    val totalDurationMs: Long,
) {
    val passedCount: Int
        get() = outcomes.count { it.passed }

    val failedCount: Int
        get() = outcomes.count { !it.passed }

    val allPassed: Boolean
        get() = enabled && failedCount == 0 && outcomes.isNotEmpty()
}

/**
 * Runtime dependencies supplied to each [BuiltinTestCase].
 */
class BuiltinTestContext(
    val server: MinecraftServer?,
    val dimensionService: DimensionService?,
    val worldGenService: WorldGenService?,
    val vfxService: VfxService?,
    val timelineService: GenesisTimelineService?,
    val config: IdeaWorkConfig,
)

/**
 * One self-contained, self-cleaning built-in test case.
 */
interface BuiltinTestCase {
    val id: String
    val description: String
    val requiresLiveServer: Boolean

    fun run(context: BuiltinTestContext): String
}
