package cn.xm1221.ideawork.dimension.testing

import cn.xm1221.ideawork.command.DimensionControlAuthorizer
import cn.xm1221.ideawork.command.IdeaWorkCommands
import cn.xm1221.ideawork.config.IdeaWorkConfig
import cn.xm1221.ideawork.dimension.runtime.DefaultDimensionService
import cn.xm1221.ideawork.vfx.DefaultGenesisTimelineService
import cn.xm1221.ideawork.vfx.DefaultVfxService
import cn.xm1221.ideawork.worldgen.DefaultWorldGenService
import com.mojang.brigadier.CommandDispatcher
import net.minecraft.commands.CommandSourceStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BuiltinTestSuiteTest {
    @Test
    fun `disabled suite runs zero cases and reports disabled`() {
        val suite = BuiltinTestSuite { false }
        val context = BuiltinTestContext(
            server = null,
            dimensionService = null,
            worldGenService = null,
            vfxService = null,
            timelineService = null,
            config = IdeaWorkConfig(enableBuiltinTests = false),
        )

        val allReport = suite.runAll(context)
        assertFalse(allReport.enabled)
        assertTrue(allReport.outcomes.isEmpty())
        assertFalse(allReport.allPassed)

        val singleReport = suite.runCase("acl_policy_matrix", context)
        assertFalse(singleReport.enabled)
        assertTrue(singleReport.outcomes.isEmpty())
    }

    @Test
    fun `enabled suite executes all jvm cases cleanly and rejects unknown case id`() {
        val suite = BuiltinTestSuite { true }
        val context = BuiltinTestContext(
            server = null,
            dimensionService = null,
            worldGenService = null,
            vfxService = null,
            timelineService = null,
            config = IdeaWorkConfig(enableBuiltinTests = true),
        )

        val report = suite.runAll(context)
        assertTrue(report.enabled)
        assertEquals(5, report.outcomes.size)
        assertTrue(report.allPassed, report.outcomes.joinToString("\n") { "${it.id}: ${it.passed} - ${it.detail}" })

        val unknown = suite.runCase("does_not_exist", context)
        assertTrue(unknown.enabled)
        assertFalse(unknown.allPassed)
        assertEquals(1, unknown.failedCount)
    }

    @Test
    fun `test command subtree is present only when enabled`() {
        val dimService = DefaultDimensionService()
        val vfxService = DefaultVfxService()
        val worldGenService = DefaultWorldGenService()
        val timelineService = DefaultGenesisTimelineService(
            vfxServiceProvider = { vfxService },
            worldGenServiceProvider = { worldGenService },
        )

        val disabledDispatcher = CommandDispatcher<CommandSourceStack>()
        IdeaWorkCommands.register(disabledDispatcher, dimService, worldGenService, vfxService, timelineService)
        IdeaWorkTestCommands.register(
            disabledDispatcher,
            BuiltinTestSuite { false },
            dimService,
            worldGenService,
            vfxService,
            timelineService,
        )
        val disabledRoot = disabledDispatcher.root.getChild(IdeaWorkCommands.ROOT_LITERAL)
        assertNotNull(disabledRoot)
        assertNotNull(disabledRoot.getChild("info"))
        assertNull(disabledRoot.getChild(IdeaWorkTestCommands.SUBCOMMAND_TEST))

        val enabledDispatcher = CommandDispatcher<CommandSourceStack>()
        IdeaWorkCommands.register(enabledDispatcher, dimService, worldGenService, vfxService, timelineService)
        IdeaWorkTestCommands.register(
            enabledDispatcher,
            BuiltinTestSuite { true },
            dimService,
            worldGenService,
            vfxService,
            timelineService,
            DimensionControlAuthorizer.operatorOnly(),
        )
        val enabledRoot = enabledDispatcher.root.getChild(IdeaWorkCommands.ROOT_LITERAL)
        assertNotNull(enabledRoot)
        val testNode = enabledRoot.getChild(IdeaWorkTestCommands.SUBCOMMAND_TEST)
        assertNotNull(testNode)
        assertNotNull(testNode.getChild("run"))
        assertNotNull(testNode.getChild("vfx"))
        assertNotNull(testNode.getChild("genesis"))
    }
}
