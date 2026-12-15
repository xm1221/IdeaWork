package cn.xm1221.ideawork.command

import cn.xm1221.ideawork.IdeaWork
import cn.xm1221.ideawork.api.dimension.AccessMode
import cn.xm1221.ideawork.api.dimension.DimensionHandle
import cn.xm1221.ideawork.api.dimension.DimensionOperationResult
import cn.xm1221.ideawork.api.dimension.DimensionService
import cn.xm1221.ideawork.api.dimension.DimensionSpec
import cn.xm1221.ideawork.api.vfx.GenesisTimelineService
import cn.xm1221.ideawork.api.vfx.VfxService
import cn.xm1221.ideawork.api.worldgen.WorldGenService
import cn.xm1221.ideawork.config.IdeaWorkConfig
import cn.xm1221.ideawork.protocol.ProtocolNegotiation
import com.mojang.authlib.GameProfile
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.LiteralCommandNode
import dev.architectury.event.events.common.CommandRegistrationEvent
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.commands.arguments.ResourceLocationArgument
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import java.util.UUID

/**
 * Single authorization policy shared by `/ideawork` dimension management commands.
 */
fun interface DimensionControlAuthorizer {
    fun canManage(source: CommandSourceStack, dimensionId: String): Boolean

    companion object {
        const val OPERATOR_PERMISSION_LEVEL: Int = 2

        @JvmStatic
        fun operatorOnly(): DimensionControlAuthorizer =
            DimensionControlAuthorizer { source, _ -> source.hasPermission(OPERATOR_PERMISSION_LEVEL) }
    }
}

/**
 * Production `/ideawork` command tree (`info`, `list`, `status`, `access`, `allow`, `deny`).
 *
 * Registration is additive and idempotent; [IdeaWorkTestCommands] merges its `test` subtree
 * under the same `/ideawork` root via [mergeSubcommand] only when built-in tests are enabled.
 */
object IdeaWorkCommands {
    const val ROOT_LITERAL: String = "ideawork"

    private const val ARG_DIMENSION: String = "dimension"
    private const val ARG_PLAYER: String = "player"

    private val PLAYER_SUGGESTIONS: SuggestionProvider<CommandSourceStack> =
        SuggestionProvider { context, builder ->
            SharedSuggestionProvider.suggest(context.source.onlinePlayerNames, builder)
        }

    private val registrationLock = Any()
    private val listenerLock = Any()

    @Volatile
    private var endpoint: Endpoint? = null

    private var listenerRegistered = false

    @JvmStatic
    @JvmOverloads
    fun initialize(
        dimensionService: DimensionService,
        worldGenService: WorldGenService,
        vfxService: VfxService,
        timelineService: GenesisTimelineService,
        authorizer: DimensionControlAuthorizer = DimensionControlAuthorizer.operatorOnly(),
        configProvider: () -> IdeaWorkConfig = { IdeaWorkConfig() },
    ) {
        endpoint = Endpoint(
            dimensionService = dimensionService,
            worldGenService = worldGenService,
            vfxService = vfxService,
            timelineService = timelineService,
            authorizer = authorizer,
            configProvider = configProvider,
        )
        synchronized(listenerLock) {
            if (listenerRegistered) {
                return
            }
            CommandRegistrationEvent.EVENT.register { dispatcher, _, _ ->
                endpoint?.let { register(dispatcher, it) }
            }
            listenerRegistered = true
        }
    }

    @JvmStatic
    @JvmOverloads
    fun register(
        dispatcher: CommandDispatcher<CommandSourceStack>,
        dimensionService: DimensionService,
        worldGenService: WorldGenService,
        vfxService: VfxService,
        timelineService: GenesisTimelineService,
        authorizer: DimensionControlAuthorizer = DimensionControlAuthorizer.operatorOnly(),
        configProvider: () -> IdeaWorkConfig = { IdeaWorkConfig() },
    ) {
        register(
            dispatcher,
            Endpoint(dimensionService, worldGenService, vfxService, timelineService, authorizer, configProvider),
        )
    }

    private fun register(dispatcher: CommandDispatcher<CommandSourceStack>, current: Endpoint) {
        synchronized(registrationLock) {
            val root = dispatcher.root.getChild(ROOT_LITERAL)
            if (root == null) {
                dispatcher.register(
                    Commands.literal(ROOT_LITERAL)
                        .then(infoNode(current))
                        .then(listNode(current))
                        .then(statusNode(current))
                        .then(accessNode(current))
                        .then(allowNode(current))
                        .then(denyNode(current)),
                )
                return
            }
            addIfMissing(root, "info") { infoNode(current) }
            addIfMissing(root, "list") { listNode(current) }
            addIfMissing(root, "status") { statusNode(current) }
            addIfMissing(root, "access") { accessNode(current) }
            addIfMissing(root, "allow") { allowNode(current) }
            addIfMissing(root, "deny") { denyNode(current) }
        }
    }

    internal fun mergeSubcommand(
        dispatcher: CommandDispatcher<CommandSourceStack>,
        name: String,
        node: () -> LiteralCommandNode<CommandSourceStack>,
    ) {
        synchronized(registrationLock) {
            val root = dispatcher.root.getChild(ROOT_LITERAL)
            if (root == null) {
                dispatcher.register(Commands.literal(ROOT_LITERAL).then(node()))
                return
            }
            addIfMissing(root, name, node)
        }
    }

    internal fun dimensionSuggestions(dimensionService: DimensionService): SuggestionProvider<CommandSourceStack> =
        SuggestionProvider { _, builder ->
            SharedSuggestionProvider.suggest(dimensionService.list().map { it.id.toString() }, builder)
        }

    private fun addIfMissing(
        root: CommandNode<CommandSourceStack>,
        name: String,
        node: () -> LiteralCommandNode<CommandSourceStack>,
    ) {
        if (root.getChild(name) == null) {
            root.addChild(node())
        }
    }

    private fun infoNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("info")
            .requires { it.hasPermission(DimensionControlAuthorizer.OPERATOR_PERMISSION_LEVEL) }
            .executes { context ->
                val cfg = ep.configProvider()
                val handles = ep.dimensionService.list()
                val mounted = handles.count { it.mounted }
                val testFlag = Component.translatable(
                    if (cfg.enableBuiltinTests) "ideawork.command.state.enabled" else "ideawork.command.state.disabled",
                )
                context.source.sendSuccess(
                    {
                        Component.translatable(
                            "ideawork.command.info",
                            IdeaWork.version(),
                            IdeaWork.loaderName(),
                            ProtocolNegotiation.CURRENT_PROTOCOL.toString(),
                            handles.size.toString(),
                            mounted.toString(),
                            ep.worldGenService.activeJobs().size.toString(),
                            ep.vfxService.activeCount().toString(),
                            ep.timelineService.activeRuns().toString(),
                            testFlag,
                        )
                    },
                    false,
                )
                1
            }
            .build()

    private fun listNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("list")
            .requires { it.hasPermission(DimensionControlAuthorizer.OPERATOR_PERMISSION_LEVEL) }
            .executes { context ->
                val records = ep.dimensionService.list()
                if (records.isEmpty()) {
                    context.source.sendSuccess(
                        { Component.translatable("ideawork.command.list.empty") },
                        false,
                    )
                    return@executes 1
                }
                val summary = records.joinToString(separator = " | ") { formatHandle(it) }
                context.source.sendSuccess(
                    { Component.translatable("ideawork.command.list.header", records.size.toString(), summary) },
                    false,
                )
                1
            }
            .build()

    private fun statusNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> =
        Commands.literal("status")
            .then(
                Commands.argument(ARG_DIMENSION, ResourceLocationArgument.id())
                    .suggests(dimensionSuggestions(ep.dimensionService))
                    .executes { context ->
                        val source = context.source
                        val id = parseManagedDimensionId(context) ?: return@executes 0
                        if (!checkControlPermission(source, id, ep.authorizer)) {
                            return@executes 0
                        }
                        val handle = ep.dimensionService.find(id)
                        if (handle == null) {
                            source.sendFailure(Component.translatable("ideawork.command.dimension.not_recorded", id.toString()))
                            return@executes 0
                        }
                        source.sendSuccess({ Component.literal(formatHandle(handle)) }, false)
                        1
                    },
            )
            .build()

    private fun accessNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> {
        val dimension = Commands.argument(ARG_DIMENSION, ResourceLocationArgument.id())
            .suggests(dimensionSuggestions(ep.dimensionService))
        dimension.then(
            Commands.literal("public").executes { context ->
                executeControl(context, ep) { service, id -> service.setAccess(id, AccessMode.PUBLIC) }
            },
        )
        dimension.then(
            Commands.literal("private").executes { context ->
                executeControl(context, ep) { service, id -> service.setAccess(id, AccessMode.PRIVATE) }
            },
        )
        return Commands.literal("access").then(dimension).build()
    }

    private fun allowNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> {
        val player = Commands.argument(ARG_PLAYER, StringArgumentType.word())
            .suggests(PLAYER_SUGGESTIONS)
            .executes { context ->
                executeControl(context, ep) { service, id ->
                    val profile = resolvePlayer(context) ?: return@executeControl null
                    service.allowPlayer(id, profile.id)
                }
            }
        return Commands.literal("allow")
            .then(
                Commands.argument(ARG_DIMENSION, ResourceLocationArgument.id())
                    .suggests(dimensionSuggestions(ep.dimensionService))
                    .then(player),
            )
            .build()
    }

    private fun denyNode(ep: Endpoint): LiteralCommandNode<CommandSourceStack> {
        val player = Commands.argument(ARG_PLAYER, StringArgumentType.word())
            .suggests(PLAYER_SUGGESTIONS)
            .executes { context ->
                executeControl(context, ep) { service, id ->
                    val profile = resolvePlayer(context) ?: return@executeControl null
                    service.denyPlayer(id, profile.id)
                }
            }
        return Commands.literal("deny")
            .then(
                Commands.argument(ARG_DIMENSION, ResourceLocationArgument.id())
                    .suggests(dimensionSuggestions(ep.dimensionService))
                    .then(player),
            )
            .build()
    }

    private fun executeControl(
        context: CommandContext<CommandSourceStack>,
        ep: Endpoint,
        action: (DimensionService, ResourceLocation) -> DimensionOperationResult<DimensionHandle>?,
    ): Int {
        val source = context.source
        val dimensionId = parseManagedDimensionId(context) ?: return 0
        if (!checkControlPermission(source, dimensionId, ep.authorizer)) {
            return 0
        }
        val result = action(ep.dimensionService, dimensionId) ?: return 0
        return if (result.isSuccess) {
            source.sendSuccess({ Component.literal(result.message) }, false)
            1
        } else {
            source.sendFailure(Component.literal(result.message))
            0
        }
    }

    internal fun parseManagedDimensionId(context: CommandContext<CommandSourceStack>): ResourceLocation? {
        val source = context.source
        val dimensionId = ResourceLocationArgument.getId(context, ARG_DIMENSION)
        if (!DimensionSpec.isValidId(dimensionId)) {
            source.sendFailure(
                Component.translatable("ideawork.command.dimension.invalid", dimensionId.toString()),
            )
            return null
        }
        return dimensionId
    }

    private fun checkControlPermission(
        source: CommandSourceStack,
        dimensionId: ResourceLocation,
        authorizer: DimensionControlAuthorizer,
    ): Boolean {
        if (authorizer.canManage(source, dimensionId.toString())) {
            return true
        }
        source.sendFailure(Component.translatable("ideawork.command.permission.denied", dimensionId.toString()))
        return false
    }

    private fun resolvePlayer(context: CommandContext<CommandSourceStack>): GameProfile? {
        val source = context.source
        val raw = StringArgumentType.getString(context, ARG_PLAYER)
        val server = source.server
        val uuid = parsePlayerUuid(raw)
        val profile: GameProfile? = if (uuid != null) {
            server.playerList.getPlayer(uuid)?.gameProfile ?: server.profileCache?.get(uuid)?.orElse(null)
        } else {
            server.playerList.getPlayerByName(raw)?.gameProfile ?: server.profileCache?.get(raw)?.orElse(null)
        }
        if (profile == null) {
            source.sendFailure(
                Component.translatable("ideawork.command.player.unknown", raw),
            )
        }
        return profile
    }

    private fun parsePlayerUuid(raw: String): UUID? {
        if (raw.length != 36) {
            return null
        }
        val uuid = try {
            UUID.fromString(raw)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return if (uuid.toString().equals(raw, ignoreCase = true)) uuid else null
    }

    private fun formatHandle(handle: DimensionHandle): String =
        "${handle.id} [lifetime=${handle.lifetime.name}, access=${handle.access.name}, " +
            "owner=${handle.owner?.toString() ?: "none"}, trusted=${handle.trusted.size}, " +
            "preset=${handle.preset}, mounted=${handle.mounted}, players=${handle.playerCount}]"

    private class Endpoint(
        val dimensionService: DimensionService,
        val worldGenService: WorldGenService,
        val vfxService: VfxService,
        val timelineService: GenesisTimelineService,
        val authorizer: DimensionControlAuthorizer,
        val configProvider: () -> IdeaWorkConfig,
    )
}
