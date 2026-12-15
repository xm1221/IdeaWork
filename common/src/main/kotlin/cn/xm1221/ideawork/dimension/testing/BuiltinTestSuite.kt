package cn.xm1221.ideawork.dimension.testing

import cn.xm1221.ideawork.IdeaWork
import cn.xm1221.ideawork.api.dimension.AccessMode
import cn.xm1221.ideawork.api.dimension.DimensionLifetime
import cn.xm1221.ideawork.api.dimension.DimensionOperationStatus
import cn.xm1221.ideawork.api.dimension.DimensionPreset
import cn.xm1221.ideawork.api.dimension.DimensionSpec
import cn.xm1221.ideawork.api.dimension.EvacuationPolicy
import cn.xm1221.ideawork.api.vfx.BuiltinVfxPresets
import cn.xm1221.ideawork.api.vfx.GenesisTimeline
import cn.xm1221.ideawork.api.vfx.VfxCue
import cn.xm1221.ideawork.api.vfx.VfxCurve
import cn.xm1221.ideawork.api.worldgen.BlockPlacement
import cn.xm1221.ideawork.api.worldgen.GenerationStage
import cn.xm1221.ideawork.api.worldgen.StageCompileContext
import cn.xm1221.ideawork.api.worldgen.WorldBlueprint
import cn.xm1221.ideawork.api.worldgen.WorldBlueprints
import cn.xm1221.ideawork.api.worldgen.WorldGenBudgetConfig
import cn.xm1221.ideawork.api.worldgen.WorldGenCheckpoint
import cn.xm1221.ideawork.api.worldgen.WorldGenJobState
import cn.xm1221.ideawork.config.IdeaWorkConfig
import cn.xm1221.ideawork.dimension.acl.AclResult
import cn.xm1221.ideawork.dimension.acl.DimensionAclService
import cn.xm1221.ideawork.dimension.model.DimensionManifestException
import cn.xm1221.ideawork.dimension.model.DimensionManifestRepository
import cn.xm1221.ideawork.dimension.model.DimensionRecord
import cn.xm1221.ideawork.dimension.runtime.IdeaWorkDimensionRuntime
import cn.xm1221.ideawork.dimension.runtime.levelKeyOf
import cn.xm1221.ideawork.dimension.runtime.levelStemKeyOf
import cn.xm1221.ideawork.protocol.Capability
import cn.xm1221.ideawork.protocol.ProtocolInfo
import cn.xm1221.ideawork.protocol.ProtocolNegotiation
import cn.xm1221.ideawork.protocol.VfxEventPacket
import cn.xm1221.ideawork.protocol.VfxPacketAction
import cn.xm1221.ideawork.vfx.SubscriberCandidate
import cn.xm1221.ideawork.vfx.VfxSubscriptionTracker
import cn.xm1221.ideawork.worldgen.AdaptiveTickBudget
import cn.xm1221.ideawork.worldgen.DefaultWorldGenService
import cn.xm1221.ideawork.worldgen.WorldGenCheckpointStore
import io.netty.buffer.Unpooled
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.Registries
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.dimension.LevelStem
import net.minecraft.world.phys.Vec3
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Registry and runner for IdeaWork's toggleable built-in self-test suite.
 *
 * When [enabledProvider] returns `false`, [runAll] and [runCase] refuse to execute any case and
 * return `TestSuiteReport(enabled = false, ...)`.
 */
class BuiltinTestSuite(
    private val enabledProvider: () -> Boolean,
) {
    val cases: List<BuiltinTestCase> = listOf(
        ConfigAndManifestRoundtripCase,
        AclPolicyMatrixCase,
        ProtocolNegotiationAndSyncSnapshotCase,
        VfxPresetsEncodingAndSubscriptionCase,
        WorldgenBudgetAndDeterminismCase,
        RuntimeMountChunkAndUnmountCase,
        EvacuationAndDestroyLifecycleCase,
        ServiceAclAndReconcileInvariantsCase,
        LiveGenesisWorldgenAndVfxTimelineCase,
    )

    fun isEnabled(): Boolean = enabledProvider()

    fun caseIds(): List<String> = cases.map { it.id }

    fun runAll(context: BuiltinTestContext): TestSuiteReport {
        if (!isEnabled()) {
            return TestSuiteReport(enabled = false, outcomes = emptyList(), totalDurationMs = 0L)
        }
        val suiteStart = System.nanoTime()
        val selected = if (context.server != null) cases else cases.filter { !it.requiresLiveServer }
        val outcomes = selected.map { executeOne(it, context) }
        val totalMs = (System.nanoTime() - suiteStart) / 1_000_000L
        return TestSuiteReport(enabled = true, outcomes = outcomes, totalDurationMs = totalMs)
    }

    fun runCase(caseId: String, context: BuiltinTestContext): TestSuiteReport {
        if (!isEnabled()) {
            return TestSuiteReport(enabled = false, outcomes = emptyList(), totalDurationMs = 0L)
        }
        val target = cases.firstOrNull { it.id == caseId }
            ?: return TestSuiteReport(
                enabled = true,
                outcomes = listOf(
                    TestCaseOutcome(
                        id = caseId,
                        description = "Lookup built-in test case",
                        passed = false,
                        durationMs = 0L,
                        detail = "Unknown built-in test case '$caseId'. Available: ${caseIds().joinToString(", ")}",
                    ),
                ),
                totalDurationMs = 0L,
            )
        val outcome = executeOne(target, context)
        return TestSuiteReport(enabled = true, outcomes = listOf(outcome), totalDurationMs = outcome.durationMs)
    }

    private fun executeOne(testCase: BuiltinTestCase, context: BuiltinTestContext): TestCaseOutcome {
        val start = System.nanoTime()
        if (testCase.requiresLiveServer && context.server == null) {
            return TestCaseOutcome(
                id = testCase.id,
                description = testCase.description,
                passed = false,
                durationMs = 0L,
                detail = "Requires a live MinecraftServer.",
            )
        }
        return try {
            val detail = testCase.run(context)
            val elapsedMs = (System.nanoTime() - start) / 1_000_000L
            TestCaseOutcome(testCase.id, testCase.description, true, elapsedMs, detail)
        } catch (t: Throwable) {
            val elapsedMs = (System.nanoTime() - start) / 1_000_000L
            TestCaseOutcome(
                testCase.id,
                testCase.description,
                false,
                elapsedMs,
                t.message ?: t.javaClass.simpleName,
            )
        }
    }

    private object ConfigAndManifestRoundtripCase : BuiltinTestCase {
        override val id: String = "config_and_manifest_roundtrip"
        override val description: String = "Config defaults/overrides and v1->v2 manifest round-trip"
        override val requiresLiveServer: Boolean = false

        override fun run(context: BuiltinTestContext): String {
            val tempDir = Files.createTempDirectory("ideawork-selftest-cfg-")
            try {
                val cfgPath = tempDir.resolve("ideawork.json")
                val created = IdeaWorkConfig.loadOrCreate(cfgPath, defaultEnableBuiltinTests = false, systemPropertyOverride = null)
                check(!created.enableBuiltinTests) { "Expected default enableBuiltinTests=false" }
                val overridden = IdeaWorkConfig.loadOrCreate(cfgPath, defaultEnableBuiltinTests = false, systemPropertyOverride = "true")
                check(overridden.enableBuiltinTests) { "Expected systemPropertyOverride=true to take precedence" }

                val manifestPath = tempDir.resolve("ideawork-dimensions.json")
                // Seed legacy v1 manifest
                val owner = UUID.fromString("00000000-0000-0000-0000-000000000101")
                Files.writeString(
                    manifestPath,
                    """
                    {
                      "formatVersion": 1,
                      "dimensions": [
                        {
                          "id": "ideawork:legacy_realm",
                          "owner": "$owner",
                          "lifetime": 42,
                          "access": "PRIVATE",
                          "trusted": [],
                          "preset": "FLAT"
                        }
                      ]
                    }
                    """.trimIndent(),
                    StandardCharsets.UTF_8,
                )
                val repo = DimensionManifestRepository(manifestPath)
                val migrated = repo.find("ideawork:legacy_realm")
                    ?: error("Legacy v1 record failed to load")
                check(migrated.lifetime == DimensionLifetime.PERSISTENT) { "Expected v1 lifetime migration to PERSISTENT" }
                migrated.mounted = true
                repo.saveAll()

                val reloaded = DimensionManifestRepository(manifestPath)
                check(reloaded.find("ideawork:legacy_realm")?.mounted == true) { "Expected mounted=true after v2 save" }

                Files.writeString(manifestPath, "{ invalid json", StandardCharsets.UTF_8)
                val threw = try {
                    reloaded.reload()
                    false
                } catch (_: DimensionManifestException) {
                    true
                }
                check(threw) { "Expected malformed manifest reload to throw DimensionManifestException" }
                check(reloaded.contains("ideawork:legacy_realm")) { "Failed reload must preserve prior state" }
                return "Verified config overrides, v1->v2 migration, and rollback on malformed JSON"
            } finally {
                deleteRecursively(tempDir)
            }
        }
    }

    private object AclPolicyMatrixCase : BuiltinTestCase {
        override val id: String = "acl_policy_matrix"
        override val description: String = "PUBLIC/PRIVATE/owner/trusted/operator ACL matrix"
        override val requiresLiveServer: Boolean = false

        override fun run(context: BuiltinTestContext): String {
            val owner = UUID.fromString("00000000-0000-0000-0000-000000000201")
            val friend = UUID.fromString("00000000-0000-0000-0000-000000000202")
            val stranger = UUID.fromString("00000000-0000-0000-0000-000000000203")

            val ownerless = DimensionRecord(id = "ideawork:selftest_ownerless")
            check(DimensionAclService.setAccess(ownerless, AccessMode.PRIVATE) == AclResult.REJECTED_PRIVATE_REQUIRES_OWNER)
            check(DimensionAclService.canEnter(ownerless, stranger, isOp = false))

            val record = DimensionRecord(id = "ideawork:selftest_private", owner = owner, access = AccessMode.PRIVATE)
            check(DimensionAclService.canEnter(record, owner, isOp = false))
            check(DimensionAclService.canEnter(record, stranger, isOp = true))
            check(!DimensionAclService.canEnter(record, friend, isOp = false))
            check(DimensionAclService.setTrusted(record, friend, true) == AclResult.APPLIED)
            check(DimensionAclService.canEnter(record, friend, isOp = false))
            check(DimensionAclService.setAccess(record, AccessMode.PUBLIC) == AclResult.APPLIED)
            check(DimensionAclService.canEnter(record, stranger, isOp = false))
            check(record.trusted.contains(friend)) { "Trusted list must persist across access mode changes" }
            return "Verified all ACL transitions and invariants"
        }
    }

    private object ProtocolNegotiationAndSyncSnapshotCase : BuiltinTestCase {
        override val id: String = "protocol_negotiation_and_sync_snapshot"
        override val description: String = "Protocol handshake, DIMENSION_SYNC & VFX_SYNC capability flags"
        override val requiresLiveServer: Boolean = false

        override fun run(context: BuiltinTestContext): String {
            val local = ProtocolNegotiation.localInfo("0.1.0-SNAPSHOT")
            val matched = ProtocolNegotiation.negotiate(local, local)
            check(matched.compatible)
            check(matched.hasCapability(Capability.HANDSHAKE))
            check(matched.hasCapability(Capability.DIMENSION_SYNC))
            check(matched.hasCapability(Capability.VFX_SYNC))

            val mismatch = ProtocolNegotiation.negotiate(
                local,
                ProtocolInfo(protocolVersion = local.protocolVersion + 1, capabilities = local.capabilities),
            )
            check(!mismatch.compatible && mismatch.sharedCapabilities == 0)

            val synced = IdeaWorkDimensionRuntime.loadedDimensionIdsForSync()
            check(synced.all { it.namespace == IdeaWork.MOD_ID }) { "Sync snapshot leaked foreign namespace" }
            return "Verified HANDSHAKE/DIMENSION_SYNC/VFX_SYNC negotiation and namespace-pure sync snapshot (${synced.size} active)"
        }
    }

    private object VfxPresetsEncodingAndSubscriptionCase : BuiltinTestCase {
        override val id: String = "vfx_presets_encoding_and_subscription"
        override val description: String = "5 built-in VFX presets, curve math, packet codec, and range/cancel subscription"
        override val requiresLiveServer: Boolean = false

        override fun run(context: BuiltinTestContext): String {
            check(BuiltinVfxPresets.ALL.size == 5) { "Expected 5 built-in VFX presets" }
            for (preset in BuiltinVfxPresets.ALL) {
                check(BuiltinVfxPresets.parseOrNull(preset.path) == preset)
                check(BuiltinVfxPresets.parseOrNull(preset.toString()) == preset)
            }
            check(VfxCurve.evaluate(VfxCurve.LINEAR, 0.5f) in 0.49f..0.51f)
            check(VfxCurve.evaluate(VfxCurve.PULSE, 0.5f) > 0.99f)

            val packet = VfxEventPacket(
                action = VfxPacketAction.START,
                instanceId = UUID.randomUUID(),
                presetId = BuiltinVfxPresets.GENESIS_RIFT,
                dimensionId = ResourceLocation("ideawork", "selftest_dim"),
                anchorX = 1.5,
                anchorY = 64.0,
                anchorZ = -2.5,
                radius = 8.0f,
                durationTicks = 60,
                elapsedTicks = 4,
                seed = 999L,
                curveId = VfxCurve.EASE_IN_OUT,
                intensity = 1.25f,
            )
            val buf = FriendlyByteBuf(Unpooled.buffer())
            try {
                packet.write(buf)
                val decoded = VfxEventPacket.read(buf)
                check(decoded == packet) { "VfxEventPacket round-trip mismatch" }
            } finally {
                buf.release()
            }

            val tracker = VfxSubscriptionTracker()
            val dimId = ResourceLocation("ideawork", "selftest_vfx")
            val otherDim = ResourceLocation("minecraft", "overworld")
            val cue = VfxCue.builder(BuiltinVfxPresets.GENESIS_BLOOM, dimId, Vec3(0.0, 64.0, 0.0))
                .radius(6.0f)
                .durationTicks(10)
                .maxViewDistance(32.0)
                .build()
            val instanceId = tracker.start(cue)
            val pNear = UUID.randomUUID()
            val pFar = UUID.randomUUID()
            val pOtherDim = UUID.randomUUID()

            val tick1 = tracker.step(
                listOf(
                    SubscriberCandidate(pNear, dimId, 5.0, 64.0, 5.0, canView = true, supportsVfxSync = true),
                    SubscriberCandidate(pFar, dimId, 100.0, 64.0, 0.0, canView = true, supportsVfxSync = true),
                    SubscriberCandidate(pOtherDim, otherDim, 0.0, 64.0, 0.0, canView = true, supportsVfxSync = true),
                ),
            )
            check(tick1.size == 1 && tick1[0].playerId == pNear && tick1[0].packet.action == VfxPacketAction.START)
            check(tracker.subscriberCount(instanceId) == 1)

            // Move pNear out of range -> receives CANCEL
            val tick2 = tracker.step(
                listOf(SubscriberCandidate(pNear, dimId, 80.0, 64.0, 0.0, canView = true, supportsVfxSync = true)),
            )
            check(tick2.size == 1 && tick2[0].playerId == pNear && tick2[0].packet.action == VfxPacketAction.CANCEL)
            check(tracker.subscriberCount(instanceId) == 0)
            check(tracker.cancel(instanceId).first)
            return "Verified 5 presets, curve evaluation, packet codec, and range/dimension subscription tracking"
        }
    }

    private object WorldgenBudgetAndDeterminismCase : BuiltinTestCase {
        override val id: String = "worldgen_budget_and_determinism"
        override val description: String = "AdaptiveTickBudget contraction, blueprint validation, and checkpoint store"
        override val requiresLiveServer: Boolean = false

        override fun run(context: BuiltinTestContext): String {
            val cfg = WorldGenBudgetConfig(
                baseTimeBudgetNanos = 3_500_000L,
                minTimeBudgetNanos = 500_000L,
                targetMsptMs = 35.0,
                maxBlocksPerTick = 512,
                minBlocksPerTick = 32,
            )
            val normal = AdaptiveTickBudget.compute(cfg, 20.0)
            val stressed = AdaptiveTickBudget.compute(cfg, 42.5)
            val critical = AdaptiveTickBudget.compute(cfg, 55.0)
            check(normal.maxBlocks == 512 && stressed.maxBlocks in 33..511 && critical.maxBlocks == 32)
            check(stressed.timeBudgetNanos in 500_001L..3_499_999L && critical.timeBudgetNanos == 500_000L)

            val stage = object : GenerationStage {
                override val id: String = "s1"
                override val order: Int = 1
                override fun compile(context: StageCompileContext): List<BlockPlacement> = emptyList()
            }
            val bp = WorldBlueprint.builder(ResourceLocation("ideawork", "selftest_bp")).addStage(stage).build()
            check(bp.stages.size == 1)

            val tempDir = Files.createTempDirectory("ideawork-selftest-cp-")
            try {
                val store = WorldGenCheckpointStore(tempDir.resolve("checkpoints.json"))
                val jobId = UUID.randomUUID()
                val cp = WorldGenCheckpoint(
                    jobId = jobId,
                    blueprintId = bp.id,
                    dimensionId = ResourceLocation("ideawork", "selftest_dim"),
                    origin = BlockPos(0, 64, 0),
                    seed = 12345L,
                    radius = 6,
                    completedStageIds = setOf("s1"),
                )
                store.put(cp)
                val reloaded = WorldGenCheckpointStore(store.file)
                check(reloaded.find(jobId) == cp) { "Checkpoint store round-trip mismatch" }
                reloaded.remove(jobId)
                check(WorldGenCheckpointStore(store.file).find(jobId) == null)
                return "Verified adaptive MSPT contraction, blueprint validation, and checkpoint store persistence"
            } finally {
                deleteRecursively(tempDir)
            }
        }
    }

    private object RuntimeMountChunkAndUnmountCase : BuiltinTestCase {
        override val id: String = "runtime_mount_chunk_and_unmount"
        override val description: String = "Live mount, chunk query without NPE, unmount, remount, and Overworld registry integrity"
        override val requiresLiveServer: Boolean = true

        override fun run(context: BuiltinTestContext): String {
            val server = context.server ?: error("Missing live server")
            val service = context.dimensionService ?: error("Missing DimensionService")
            val id = ResourceLocation("ideawork", "selftest/mount_${token()}")

            try {
                val createRes = service.create(
                    DimensionSpec.builder(id)
                        .lifetime(DimensionLifetime.EPHEMERAL)
                        .access(AccessMode.PUBLIC)
                        .preset(DimensionPreset.FLAT)
                        .mountImmediately(true)
                        .build(),
                )
                check(createRes.isSuccess) { "create+mount failed: ${createRes.message}" }

                val level = server.getLevel(levelKeyOf(id)) ?: error("ServerLevel not attached for $id")
                val registry = server.registryAccess().registryOrThrow(Registries.LEVEL_STEM)
                check(registry.containsKey(levelStemKeyOf(id))) { "LevelStem missing after mount" }
                val overworldStem = registry.get(LevelStem.OVERWORLD) ?: error("Overworld stem missing")
                check(registry.getId(overworldStem) >= 0) { "Overworld stem ID corrupted after mount" }

                // Load chunk and inspect block state at minBuildHeight to verify ChunkProgressListener and Executor work cleanly.
                level.getChunk(0, 0)
                val floorPos = BlockPos(0, level.minBuildHeight, 0)
                val state = level.getBlockState(floorPos)
                check(!state.isAir) { "Expected solid bedrock at $floorPos in FLAT preset, got $state" }

                val unmountRes = service.unmount(id, save = true, evacuationPolicy = EvacuationPolicy.REFUSE)
                check(unmountRes.isSuccess) { "unmount failed: ${unmountRes.message}" }
                check(server.getLevel(levelKeyOf(id)) == null) { "Level still attached after unmount" }
                check(!registry.containsKey(levelStemKeyOf(id))) { "LevelStem still present after unmount" }
                check(registry.getId(overworldStem) >= 0) { "Overworld stem ID corrupted after unmount" }

                val remountRes = service.mount(id)
                check(remountRes.isSuccess) { "remount failed: ${remountRes.message}" }
                check(server.getLevel(levelKeyOf(id)) != null) { "Level missing after remount" }
                return "Verified mount -> chunk read -> unmount -> remount with intact Overworld LevelStem"
            } finally {
                service.destroy(id, EvacuationPolicy.EVACUATE_TO_OVERWORLD)
            }
        }
    }

    private object EvacuationAndDestroyLifecycleCase : BuiltinTestCase {
        override val id: String = "evacuation_and_destroy_lifecycle"
        override val description: String = "Live VOID dimension save, destroy, disk cleanup, and idempotent NOT_FOUND"
        override val requiresLiveServer: Boolean = true

        override fun run(context: BuiltinTestContext): String {
            val server = context.server ?: error("Missing live server")
            val service = context.dimensionService ?: error("Missing DimensionService")
            val id = ResourceLocation("ideawork", "selftest/destroy_${token()}")

            try {
                val createRes = service.create(
                    DimensionSpec.builder(id)
                        .lifetime(DimensionLifetime.EPHEMERAL)
                        .access(AccessMode.PUBLIC)
                        .preset(DimensionPreset.VOID)
                        .mountImmediately(true)
                        .build(),
                )
                check(createRes.isSuccess) { "create failed: ${createRes.message}" }

                val level = server.getLevel(levelKeyOf(id)) ?: error("ServerLevel missing for $id")
                level.setBlockAndUpdate(BlockPos(0, 64, 0), Blocks.STONE.defaultBlockState())
                level.save(null, true, false)

                val destroyRes = service.destroy(id, EvacuationPolicy.EVACUATE_TO_OVERWORLD)
                check(destroyRes.isSuccess) { "destroy failed: ${destroyRes.message}" }
                check(service.find(id) == null) { "Manifest still contained $id after destroy" }
                check(server.getLevel(levelKeyOf(id)) == null) { "ServerLevel still loaded after destroy" }

                val worldRoot = IdeaWorkDimensionRuntime.worldRootOrNull(server)
                if (worldRoot != null) {
                    val dimDir = worldRoot.resolve("dimensions").resolve("ideawork").resolve(id.path)
                    check(!Files.exists(dimDir)) { "Dimension disk directory still exists at $dimDir" }
                }

                val secondDestroy = service.destroy(id, EvacuationPolicy.REFUSE)
                check(secondDestroy.status == DimensionOperationStatus.NOT_FOUND) {
                    "Expected NOT_FOUND on second destroy, got ${secondDestroy.status}"
                }
                return "Verified save, destroy, disk directory cleanup, and NOT_FOUND on repeat destroy"
            } finally {
                service.destroy(id, EvacuationPolicy.EVACUATE_TO_OVERWORLD)
            }
        }
    }

    private object ServiceAclAndReconcileInvariantsCase : BuiltinTestCase {
        override val id: String = "service_acl_and_reconcile_invariants"
        override val description: String = "Live DimensionService PRIVATE ACL, allow/deny, and access switching"
        override val requiresLiveServer: Boolean = true

        override fun run(context: BuiltinTestContext): String {
            val service = context.dimensionService ?: error("Missing DimensionService")
            val id = ResourceLocation("ideawork", "selftest/acl_${token()}")
            val owner = UUID.fromString("00000000-0000-0000-0000-000000000301")
            val guest = UUID.fromString("00000000-0000-0000-0000-000000000302")

            try {
                val created = service.create(
                    DimensionSpec.builder(id)
                        .owner(owner)
                        .access(AccessMode.PRIVATE)
                        .lifetime(DimensionLifetime.EPHEMERAL)
                        .preset(DimensionPreset.VOID)
                        .mountImmediately(false)
                        .build(),
                )
                check(created.isSuccess) { "create failed: ${created.message}" }
                check(service.canEnter(id, owner, isOp = false))
                check(!service.canEnter(id, guest, isOp = false))
                check(service.canEnter(id, guest, isOp = true))

                check(service.allowPlayer(id, guest).isSuccess)
                check(service.canEnter(id, guest, isOp = false))
                check(service.denyPlayer(id, guest).isSuccess)
                check(!service.canEnter(id, guest, isOp = false))
                check(service.setAccess(id, AccessMode.PUBLIC).isSuccess)
                check(service.canEnter(id, guest, isOp = false))
                return "Verified DimensionService PRIVATE ACL, allow/deny, and PUBLIC switch"
            } finally {
                service.destroy(id, EvacuationPolicy.EVACUATE_TO_OVERWORLD)
            }
        }
    }

    private object LiveGenesisWorldgenAndVfxTimelineCase : BuiltinTestCase {
        override val id: String = "live_genesis_worldgen_and_vfx_timeline"
        override val description: String = "Live GenesisTimeline + WorldBlueprints.genesisIsland + checkpoint resume + VFX cancel"
        override val requiresLiveServer: Boolean = true

        override fun run(context: BuiltinTestContext): String {
            val server = context.server ?: error("Missing live server")
            val dimService = context.dimensionService ?: error("Missing DimensionService")
            val worldGen = context.worldGenService as? DefaultWorldGenService
                ?: error("Missing DefaultWorldGenService")
            val vfx = context.vfxService ?: error("Missing VfxService")
            val timelineService = context.timelineService ?: error("Missing GenesisTimelineService")
            val id = ResourceLocation("ideawork", "selftest/genesis_${token()}")

            try {
                val created = dimService.create(
                    DimensionSpec.builder(id)
                        .lifetime(DimensionLifetime.EPHEMERAL)
                        .preset(DimensionPreset.VOID)
                        .mountImmediately(true)
                        .build(),
                )
                check(created.isSuccess) { "create failed: ${created.message}" }

                val origin = BlockPos(0, 64, 0)
                val blueprint = WorldBlueprints.genesisIsland(maxRadius = 4)
                val callbackHits = AtomicInteger(0)
                val timeline = GenesisTimeline.builder(id, origin, 20261215L)
                    .addVfxAt(0, BuiltinVfxPresets.GENESIS_RIFT, radius = 4.0f, durationTicks = 30)
                    .addBlueprintAt(0, blueprint, radius = 3, budget = WorldGenBudgetConfig(maxBlocksPerTick = 64))
                    .addCallbackAt(0) { callbackHits.incrementAndGet() }
                    .build()

                val runId = timelineService.launch(timeline)
                check(callbackHits.get() == 1) { "Timeline callback at tick 0 did not execute" }

                val ticksUsed = worldGen.tickNow(server, maxTicks = 200)
                check(ticksUsed in 1..199) { "Worldgen did not complete within bounded ticks ($ticksUsed)" }

                val level = server.getLevel(levelKeyOf(id)) ?: error("ServerLevel missing")
                val altarBlock = level.getBlockState(origin.above(2))
                check(altarBlock.block == Blocks.SEA_LANTERN) {
                    "Expected SEA_LANTERN at altar center, got ${altarBlock.block}"
                }

                // Resume with an already-completed checkpoint for stage "foundation" and "surface" -> only "altar" runs.
                val partialCheckpoint = WorldGenCheckpoint(
                    jobId = UUID.randomUUID(),
                    blueprintId = blueprint.id,
                    dimensionId = id,
                    origin = BlockPos(32, 64, 32),
                    seed = 20261215L,
                    radius = 3,
                    completedStageIds = setOf("foundation", "surface"),
                )
                val resumed = worldGen.resume(partialCheckpoint, blueprint)
                check(resumed.isSuccess) { "resume failed: ${resumed.message}" }
                check(resumed.value?.totalStages == 1) {
                    "Expected 1 remaining stage on resume, got ${resumed.value?.totalStages}"
                }
                worldGen.tickNow(server, maxTicks = 50)
                check(worldGen.status(partialCheckpoint.jobId)?.state == WorldGenJobState.COMPLETED)

                vfx.cancelAllInDimension(id)
                check(!timelineService.isRunning(runId))
                return "Verified GenesisTimeline, genesisIsland placement ($ticksUsed ticks), checkpoint resume, and VFX cleanup"
            } finally {
                vfx.cancelAllInDimension(id)
                dimService.destroy(id, EvacuationPolicy.EVACUATE_TO_OVERWORLD)
            }
        }
    }

    private companion object {
        fun token(): String = UUID.randomUUID().toString().substring(0, 8)

        fun deleteRecursively(root: Path) {
            if (!Files.exists(root)) return
            Files.walk(root).use { stream ->
                stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }
}
