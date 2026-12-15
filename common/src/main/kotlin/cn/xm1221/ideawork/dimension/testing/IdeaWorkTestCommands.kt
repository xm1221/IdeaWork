package cn.xm1221.ideawork.dimension.testing

import cn.xm1221.ideawork.IdeaWork
import cn.xm1221.ideawork.api.dimension.AccessMode
import cn.xm1221.ideawork.api.dimension.DimensionLifetime
import cn.xm1221.ideawork.api.dimension.DimensionOperationResult
import cn.xm1221.ideawork.api.dimension.DimensionPreset
import cn.xm1221.ideawork.api.dimension.DimensionService
import cn.xm1221.ideawork.api.dimension.DimensionSpec
import cn.xm1221.ideawork.api.dimension.EvacuationPolicy
import cn.xm1221.ideawork.api.vfx.BuiltinVfxPresets
import cn.xm1221.ideawork.api.vfx.GenesisTimeline
import cn.xm1221.ideawork.api.vfx.GenesisTimelineService
import cn.xm1221.ideawork.api.vfx.VfxCue
import cn.xm1221.ideawork.api.vfx.VfxCurve
import cn.xm1221.ideawork.api.vfx.VfxService
import cn.xm1221.ideawork.api.worldgen.WorldBlueprints
import cn.xm1221.ideawork.api.worldgen.WorldGenService
import cn.xm1221.ideawork.command.DimensionControlAuthorizer
import cn.xm1221.ideawork.command.IdeaWorkCommands
import cn.xm1221.ideawork.config.IdeaWorkConfig
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.tree.LiteralCommandNode
import dev.architectury.event.events.common.CommandRegistrationEvent
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.commands.arguments.ResourceLocationArgument
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.phys.Vec3

/**
 * Toggleable `/ideawork test ...` command tree.
 *
 * Only registered when `enabledProvider()` evaluates to `true`. Includes automated self-test
 * execution (`cases`, `run`), interactive lifecycle commands (`create`, `mount`, `unmount`,
 * `destroy`, `enter`, `leave`), and live VFX / genesis island previews (`vfx`, `genesis`).
 */
object IdeaWorkTestCommands {
    const val SUBCOMMAND_TEST: String = "test"

    private const val ARG_CASE_ID: String = "caseId"
    private const val ARG_DIMENSION: String = "dimension"
    private const val ARG_ACCESS: String = "access"
    private const val ARG_LIFETIME: String = "lifetime"
    private const val ARG_PRESET: String = "preset"
    private const val ARG_RADIUS: String = "radius"

    private val listenerLock = Any()

    @Volatile
    private var endpoint: Endpoint? = null

    private var listenerRegistered = false

    @JvmStatic
    @JvmOverloads
    fun initialize(
        suite: BuiltinTestSuite,
        dimensionService: DimensionService,
        worldGenService: WorldGenService,
        vfxService: VfxService,
        timelineService: GenesisTimelineService,
        authorizer: DimensionControlAuthorizer = DimensionControlAuthorizer.operatorOnly(),
        configProvider: () -> IdeaWorkConfig = { IdeaWorkConfig(enableBuiltinTests = true) },
        enabledProvider: () -> Boolean = { suite.isEnabled() },
    ) {
        endpoint = Endpoint(
            suite = suite,
            dimensionService = dimensionService,
            worldGenService = worldGenService,
            vfxService = vfxService,
            timelineService = timelineService,
            authorizer = authorizer,
            configProvider = configProvider,
            enabledProvider = enabledProvider,
        )
        synchronized(listenerLock) {
            if (listenerRegistered) {
                return
            }
            CommandRegistrationEvent.EVENT.register { dispatcher, _, _ ->
                val current = endpoint
                if (current != null && current.enabledProvider()) {
                    register(dispatcher, current)
                }
            }
            listenerRegistered = true
        }
    }

    @JvmStatic
    @JvmOverloads
    fun register(
        dispatcher: CommandDispatcher<CommandSourceStack>,
        suite: BuiltinTestSuite,
        dimensionService: DimensionService,
        worldGenService: WorldGenService,
        vfxService: VfxService,
        timelineService: GenesisTimelineService,
        authorizer: DimensionControlAuthorizer = DimensionControlAuthorizer.operatorOnly(),
        configProvider: () -> IdeaWorkConfig = { IdeaWorkConfig(enableBuiltinTests = true) },
        enabledProvider: () -> Boolean = { suite.isEnabled() },
    ) {
        if (!enabledProvider()) {
            return
        }
        register(
            dispatcher,
            Endpoint(suite, dimensionService, worldGenService, vfxService, timelineService, authorizer, configProvider, enabledProvider),
        )
    }

    private fun register(dispatcher: CommandDispatcher<CommandSourceStack>, current: Endpoint) {
        if (!current.enabledProvider()) {
            return
        }
        IdeaWorkCommands.mergeSubcommand(dispatcher, SUBCOMMAND_TEST) { testNode(current) }
    }

    private fun testNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> =
        Commands.literal(SUBCOMMAND_TEST)
            .then(casesNode(ep))
            .then(runNode(ep))
            .then(createNode(ep))
            .then(mountNode(ep))
            .then(unmountNode(ep))
            .then(destroyNode(ep))
            .then(enterNode(ep))
            .then(leaveNode(ep))
            .then(vfxNode(ep))
            .then(genesisNode(ep))
            .build()

    private fun casesNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("cases")
            .requires { it.hasPermission(DimensionControlAuthorizer.OPERATOR_PERMISSION_LEVEL) }
            .executes { context ->
                val list = ep.suite.cases.joinToString(separator = " | ") {
                    val mode = if (it.requiresLiveServer) "server" else "jvm"
                    "${it.id} ($mode)"
                }
                context.source.sendSuccess(
                    { Component.translatable("ideawork.test.cases.header", ep.suite.cases.size.toString(), list) },
                    false,
                )
                1
            }
            .build()

    private fun runNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> {
        val caseSuggestions = SuggestionProvider<CommandSourceStack> { _, builder ->
            SharedSuggestionProvider.suggest(ep.suite.caseIds(), builder)
        }
        return Commands.literal("run")
            .requires { it.hasPermission(DimensionControlAuthorizer.OPERATOR_PERMISSION_LEVEL) }
            .executes { context -> executeSuite(context, ep, caseId = null) }
            .then(
                Commands.argument(ARG_CASE_ID, StringArgumentType.word())
                    .suggests(caseSuggestions)
                    .executes { context ->
                        executeSuite(context, ep, StringArgumentType.getString(context, ARG_CASE_ID))
                    },
            )
            .build()
    }

    private fun createNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> {
        val accessSuggestions = SuggestionProvider<CommandSourceStack> { _, builder ->
            SharedSuggestionProvider.suggest(listOf("public", "private"), builder)
        }
        val lifetimeSuggestions = SuggestionProvider<CommandSourceStack> { _, builder ->
            SharedSuggestionProvider.suggest(listOf("persistent", "ephemeral"), builder)
        }
        val presetSuggestions = SuggestionProvider<CommandSourceStack> { _, builder ->
            SharedSuggestionProvider.suggest(
                DimensionPreset.entries.map { it.name.lowercase() },
                builder,
            )
        }

        val presetArg = Commands.argument(ARG_PRESET, StringArgumentType.word())
            .suggests(presetSuggestions)
            .executes { context ->
                executeCreate(
                    context,
                    ep,
                    StringArgumentType.getString(context, ARG_ACCESS),
                    StringArgumentType.getString(context, ARG_LIFETIME),
                    StringArgumentType.getString(context, ARG_PRESET),
                )
            }

        val lifetimeArg = Commands.argument(ARG_LIFETIME, StringArgumentType.word())
            .suggests(lifetimeSuggestions)
            .executes { context ->
                executeCreate(
                    context,
                    ep,
                    StringArgumentType.getString(context, ARG_ACCESS),
                    StringArgumentType.getString(context, ARG_LIFETIME),
                    DimensionPreset.OVERWORLD_LIKE.name,
                )
            }
            .then(presetArg)

        val accessArg = Commands.argument(ARG_ACCESS, StringArgumentType.word())
            .suggests(accessSuggestions)
            .executes { context ->
                executeCreate(
                    context,
                    ep,
                    StringArgumentType.getString(context, ARG_ACCESS),
                    DimensionLifetime.PERSISTENT.name,
                    DimensionPreset.OVERWORLD_LIKE.name,
                )
            }
            .then(lifetimeArg)

        val dimArg = Commands.argument(ARG_DIMENSION, ResourceLocationArgument.id())
            .executes { context ->
                executeCreate(
                    context,
                    ep,
                    AccessMode.PUBLIC.name,
                    DimensionLifetime.PERSISTENT.name,
                    DimensionPreset.OVERWORLD_LIKE.name,
                )
            }
            .then(accessArg)

        return Commands.literal("create").then(dimArg).build()
    }

    private fun mountNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("mount")
            .then(
                Commands.argument(ARG_DIMENSION, ResourceLocationArgument.id())
                    .suggests(IdeaWorkCommands.dimensionSuggestions(ep.dimensionService))
                    .executes { context ->
                        executeManaged(context, ep) { id -> ep.dimensionService.mount(id) }
                    },
            )
            .build()

    private fun unmountNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> {
        val dimArg = Commands.argument(ARG_DIMENSION, ResourceLocationArgument.id())
            .suggests(IdeaWorkCommands.dimensionSuggestions(ep.dimensionService))
            .executes { context ->
                executeManaged(context, ep) { id ->
                    ep.dimensionService.unmount(id, true, EvacuationPolicy.REFUSE)
                }
            }
            .then(
                Commands.literal("evacuate").executes { context ->
                    executeManaged(context, ep) { id ->
                        ep.dimensionService.unmount(id, true, EvacuationPolicy.EVACUATE_TO_OVERWORLD)
                    }
                },
            )
        return Commands.literal("unmount").then(dimArg).build()
    }

    private fun destroyNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> {
        val dimArg = Commands.argument(ARG_DIMENSION, ResourceLocationArgument.id())
            .suggests(IdeaWorkCommands.dimensionSuggestions(ep.dimensionService))
            .executes { context ->
                executeManaged(context, ep) { id ->
                    ep.dimensionService.destroy(id, EvacuationPolicy.REFUSE)
                }
            }
            .then(
                Commands.literal("evacuate").executes { context ->
                    executeManaged(context, ep) { id ->
                        ep.dimensionService.destroy(id, EvacuationPolicy.EVACUATE_TO_OVERWORLD)
                    }
                },
            )
        return Commands.literal("destroy").then(dimArg).build()
    }

    private fun enterNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("enter")
            .then(
                Commands.argument(ARG_DIMENSION, ResourceLocationArgument.id())
                    .suggests(IdeaWorkCommands.dimensionSuggestions(ep.dimensionService))
                    .executes { context ->
                        val source = context.source
                        val player = source.player
                        if (player == null) {
                            source.sendFailure(Component.translatable("ideawork.test.player_only"))
                            return@executes 0
                        }
                        val id = IdeaWorkCommands.parseManagedDimensionId(context) ?: return@executes 0
                        reportResult(source, ep.dimensionService.teleportPlayer(id, player, checkAcl = true))
                    },
            )
            .build()

    private fun leaveNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("leave")
            .executes { context ->
                val source = context.source
                val player = source.player
                if (player == null) {
                    source.sendFailure(Component.translatable("ideawork.test.player_only"))
                    return@executes 0
                }
                reportResult(source, ep.dimensionService.returnPlayerToOverworld(player))
            }
            .build()

    private fun vfxNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> {
        val suggestions = SuggestionProvider<CommandSourceStack> { _, builder ->
            SharedSuggestionProvider.suggest(
                BuiltinVfxPresets.ALL.map { it.path } + "showcase",
                builder,
            )
        }
        return Commands.literal("vfx")
            .requires { it.hasPermission(DimensionControlAuthorizer.OPERATOR_PERMISSION_LEVEL) }
            .then(
                Commands.argument(ARG_PRESET, StringArgumentType.word())
                    .suggests(suggestions)
                    .executes { context -> executeVfxPreview(context, ep) },
            )
            .build()
    }

    private fun genesisNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("genesis")
            .requires { it.hasPermission(DimensionControlAuthorizer.OPERATOR_PERMISSION_LEVEL) }
            .executes { context -> executeGenesisPreview(context, ep, radius = 6) }
            .then(
                Commands.argument(ARG_RADIUS, IntegerArgumentType.integer(2, 16))
                    .executes { context ->
                        executeGenesisPreview(context, ep, IntegerArgumentType.getInteger(context, ARG_RADIUS))
                    },
            )
            .build()

    private fun executeSuite(
        context: CommandContext<CommandSourceStack>,
        ep: Endpoint,
        caseId: String?,
    ): Int {
        val source = context.source
        val testContext = BuiltinTestContext(
            server = source.server,
            dimensionService = ep.dimensionService,
            worldGenService = ep.worldGenService,
            vfxService = ep.vfxService,
            timelineService = ep.timelineService,
            config = ep.configProvider(),
        )
        val report = if (caseId == null) {
            ep.suite.runAll(testContext)
        } else {
            ep.suite.runCase(caseId, testContext)
        }
        if (!report.enabled) {
            source.sendFailure(Component.translatable("ideawork.test.disabled"))
            return 0
        }

        for (outcome in report.outcomes) {
            val tag = if (outcome.passed) "PASS" else "FAIL"
            val msg = Component.translatable(
                "ideawork.test.case.result",
                tag,
                outcome.id,
                outcome.durationMs.toString(),
                outcome.detail,
            )
            if (outcome.passed) {
                source.sendSuccess({ msg }, false)
            } else {
                source.sendFailure(msg)
            }
        }
        val summary = Component.translatable(
            "ideawork.test.summary",
            report.passedCount.toString(),
            report.outcomes.size.toString(),
            report.failedCount.toString(),
            report.totalDurationMs.toString(),
        )
        return if (report.allPassed) {
            source.sendSuccess({ summary }, false)
            1
        } else {
            source.sendFailure(summary)
            0
        }
    }

    private fun executeCreate(
        context: CommandContext<CommandSourceStack>,
        ep: Endpoint,
        accessRaw: String,
        lifetimeRaw: String,
        presetRaw: String,
    ): Int {
        val source = context.source
        val id = IdeaWorkCommands.parseManagedDimensionId(context) ?: return 0
        if (!ep.authorizer.canManage(source, id.toString())) {
            source.sendFailure(Component.translatable("ideawork.command.permission.denied", id.toString()))
            return 0
        }
        val access = AccessMode.entries.firstOrNull { it.name.equals(accessRaw, ignoreCase = true) }
        if (access == null) {
            source.sendFailure(Component.translatable("ideawork.test.create.invalid_access", accessRaw))
            return 0
        }
        val lifetime = DimensionLifetime.entries.firstOrNull { it.name.equals(lifetimeRaw, ignoreCase = true) }
        if (lifetime == null) {
            source.sendFailure(Component.translatable("ideawork.test.create.invalid_lifetime", lifetimeRaw))
            return 0
        }
        val preset = DimensionPreset.parseOrNull(presetRaw)
        if (preset == null) {
            source.sendFailure(Component.translatable("ideawork.test.create.invalid_preset", presetRaw))
            return 0
        }

        val owner = source.player?.uuid
        if (access == AccessMode.PRIVATE && owner == null) {
            source.sendFailure(Component.translatable("ideawork.test.create.private_needs_owner"))
            return 0
        }

        val spec = DimensionSpec.builder(id)
            .owner(owner)
            .access(access)
            .lifetime(lifetime)
            .preset(preset)
            .mountImmediately(false)
            .build()
        return reportResult(source, ep.dimensionService.create(spec))
    }

    private fun executeManaged(
        context: CommandContext<CommandSourceStack>,
        ep: Endpoint,
        action: (ResourceLocation) -> DimensionOperationResult<*>,
    ): Int {
        val source = context.source
        val id = IdeaWorkCommands.parseManagedDimensionId(context) ?: return 0
        if (!ep.authorizer.canManage(source, id.toString())) {
            source.sendFailure(Component.translatable("ideawork.command.permission.denied", id.toString()))
            return 0
        }
        return reportResult(source, action(id))
    }

    private fun executeVfxPreview(
        context: CommandContext<CommandSourceStack>,
        ep: Endpoint,
    ): Int {
        val source = context.source
        val raw = StringArgumentType.getString(context, ARG_PRESET)
        val level = source.level
        val dimId = level.dimension().location()
        val anchor = source.player?.position() ?: Vec3.atCenterOf(level.sharedSpawnPos)

        if (raw.equals("showcase", ignoreCase = true)) {
            val blockOrigin = net.minecraft.core.BlockPos.containing(anchor)
            val timeline = GenesisTimeline.builder(dimId, blockOrigin, System.currentTimeMillis())
                .addVfxAt(0, BuiltinVfxPresets.GENESIS_RIFT, 6.0f, 50, VfxCurve.EASE_IN_OUT, 1.0f)
                .addVfxAt(40, BuiltinVfxPresets.TERRA_PULSE, 8.0f, 45, VfxCurve.EASE_OUT, 1.0f)
                .addVfxAt(75, BuiltinVfxPresets.REALM_SHIMMER, 7.0f, 50, VfxCurve.PULSE, 1.0f)
                .addVfxAt(115, BuiltinVfxPresets.GENESIS_BLOOM, 9.0f, 60, VfxCurve.EASE_OUT, 1.2f)
                .addVfxAt(185, BuiltinVfxPresets.DIMENSIONAL_COLLAPSE, 7.0f, 50, VfxCurve.EASE_IN, 1.0f)
                .build()
            val runId = ep.timelineService.launch(timeline)
            source.sendSuccess(
                { Component.translatable("ideawork.test.vfx.showcase", dimId.toString(), runId.toString()) },
                false,
            )
            return 1
        }

        val preset = BuiltinVfxPresets.parseOrNull(raw)
        if (preset == null) {
            source.sendFailure(
                Component.translatable(
                    "ideawork.test.vfx.unknown",
                    raw,
                    BuiltinVfxPresets.ALL.joinToString(", ") { it.path },
                ),
            )
            return 0
        }
        val cue = VfxCue.builder(preset, dimId, anchor)
            .radius(7.0f)
            .durationTicks(60)
            .seed(System.currentTimeMillis())
            .build()
        val instanceId = ep.vfxService.play(cue)
        source.sendSuccess(
            {
                Component.translatable(
                    "ideawork.test.vfx.play",
                    preset.toString(),
                    instanceId.toString(),
                    anchor.x.toInt().toString(),
                    anchor.y.toInt().toString(),
                    anchor.z.toInt().toString(),
                )
            },
            false,
        )
        return 1
    }

    private fun executeGenesisPreview(
        context: CommandContext<CommandSourceStack>,
        ep: Endpoint,
        radius: Int,
    ): Int {
        val source = context.source
        val player = source.player
        if (player == null) {
            source.sendFailure(Component.translatable("ideawork.test.genesis.player_only"))
            return 0
        }
        val dimId = player.level().dimension().location()
        if (dimId.namespace != IdeaWork.MOD_ID) {
            source.sendFailure(
                Component.translatable("ideawork.test.genesis.wrong_dimension", dimId.toString()),
            )
            return 0
        }

        val origin = player.blockPosition().below(1)
        val blueprint = WorldBlueprints.genesisIsland(maxRadius = 16)
        val timeline = GenesisTimeline.builder(dimId, origin, System.currentTimeMillis())
            .addVfxAt(0, BuiltinVfxPresets.GENESIS_RIFT, radius.toFloat() + 2.0f, 40)
            .addBlueprintAt(20, blueprint, radius)
            .build()
        val runId = ep.timelineService.launch(timeline)
        source.sendSuccess(
            { Component.translatable("ideawork.test.genesis.started", dimId.toString(), runId.toString(), radius.toString()) },
            false,
        )
        return 1
    }

    private fun reportResult(
        source: CommandSourceStack,
        result: DimensionOperationResult<*>,
    ): Int {
        return if (result.isSuccess) {
            source.sendSuccess({ Component.literal(result.message) }, false)
            1
        } else {
            source.sendFailure(Component.literal(result.message))
            0
        }
    }

    private class Endpoint(
        val suite: BuiltinTestSuite,
        val dimensionService: DimensionService,
        val worldGenService: WorldGenService,
        val vfxService: VfxService,
        val timelineService: GenesisTimelineService,
        val authorizer: DimensionControlAuthorizer,
        val configProvider: () -> IdeaWorkConfig,
        val enabledProvider: () -> Boolean,
    )
}
