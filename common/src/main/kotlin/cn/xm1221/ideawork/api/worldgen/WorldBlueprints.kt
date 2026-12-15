package cn.xm1221.ideawork.api.worldgen

import cn.xm1221.ideawork.api.vfx.BuiltinVfxPresets
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.block.Blocks

/**
 * Built-in deterministic [WorldBlueprint] factories.
 */
object WorldBlueprints {
    @JvmField
    val GENESIS_ISLAND_ID: ResourceLocation = ResourceLocation("ideawork", "genesis_island")

    /**
     * Three-stage floating island blueprint:
     * 1. `foundation` (`ideawork:terra_pulse`): tapered deepslate/stone underside.
     * 2. `surface` (`ideawork:realm_shimmer`): grass surface with deterministic amethyst & lantern accents.
     * 3. `altar` (`ideawork:genesis_bloom`): central quartz/sea-lantern genesis focal pillar.
     */
    @JvmStatic
    @JvmOverloads
    fun genesisIsland(maxRadius: Int = 16): WorldBlueprint {
        val clampedMax = maxRadius.coerceIn(1, 64)
        return WorldBlueprint.builder(GENESIS_ISLAND_ID)
            .maxRadius(clampedMax)
            .maxTotalBlocks(50_000)
            .addStage(FoundationStage)
            .addStage(SurfaceStage)
            .addStage(AltarStage)
            .build()
    }

    private object FoundationStage : GenerationStage {
        override val id: String = "foundation"
        override val order: Int = 10
        override val vfxPresetId: ResourceLocation = BuiltinVfxPresets.TERRA_PULSE
        override val vfxDurationTicks: Int = 45

        override fun compile(context: StageCompileContext): List<BlockPlacement> {
            val r = context.radius.coerceAtLeast(1)
            val rSq = r * r
            val depth = (r / 2).coerceIn(2, 6)
            val placements = ArrayList<BlockPlacement>()
            val origin = context.origin
            val random = context.createRandom(101L)

            for (dx in -r..r) {
                for (dz in -r..r) {
                    val distSq = dx * dx + dz * dz
                    if (distSq > rSq) {
                        continue
                    }
                    val radialFraction = kotlin.math.sqrt(distSq.toDouble()) / r.toDouble()
                    val columnDepth = ((1.0 - radialFraction * 0.8) * depth).toInt().coerceAtLeast(1)
                    for (dy in 1..columnDepth) {
                        val pos = BlockPos(origin.x + dx, origin.y - dy, origin.z + dz)
                        val state = when {
                            dy == columnDepth -> Blocks.DEEPSLATE.defaultBlockState()
                            dy == 1 -> Blocks.DIRT.defaultBlockState()
                            random.nextInt(5) == 0 -> Blocks.COBBLESTONE.defaultBlockState()
                            else -> Blocks.STONE.defaultBlockState()
                        }
                        placements.add(BlockPlacement(pos, state))
                    }
                }
            }
            return placements
        }
    }

    private object SurfaceStage : GenerationStage {
        override val id: String = "surface"
        override val order: Int = 20
        override val vfxPresetId: ResourceLocation = BuiltinVfxPresets.REALM_SHIMMER
        override val vfxDurationTicks: Int = 45

        override fun compile(context: StageCompileContext): List<BlockPlacement> {
            val r = context.radius.coerceAtLeast(1)
            val rSq = r * r
            val placements = ArrayList<BlockPlacement>()
            val origin = context.origin
            val random = context.createRandom(202L)

            for (dx in -r..r) {
                for (dz in -r..r) {
                    val distSq = dx * dx + dz * dz
                    if (distSq > rSq) {
                        continue
                    }
                    val groundPos = BlockPos(origin.x + dx, origin.y, origin.z + dz)
                    val topBlock = if (distSq <= 4) {
                        Blocks.MOSS_BLOCK.defaultBlockState()
                    } else {
                        Blocks.GRASS_BLOCK.defaultBlockState()
                    }
                    placements.add(BlockPlacement(groundPos, topBlock))

                    if (distSq >= 9 && random.nextInt(14) == 0) {
                        val above = groundPos.above()
                        val accent = if (random.nextInt(3) == 0) {
                            Blocks.AMETHYST_CLUSTER.defaultBlockState()
                        } else {
                            Blocks.GRASS.defaultBlockState()
                        }
                        placements.add(BlockPlacement(above, accent))
                    }
                }
            }
            return placements
        }
    }

    private object AltarStage : GenerationStage {
        override val id: String = "altar"
        override val order: Int = 30
        override val vfxPresetId: ResourceLocation = BuiltinVfxPresets.GENESIS_BLOOM
        override val vfxDurationTicks: Int = 60

        override fun compile(context: StageCompileContext): List<BlockPlacement> {
            val origin = context.origin
            val placements = ArrayList<BlockPlacement>()
            for (dx in -1..1) {
                for (dz in -1..1) {
                    placements.add(
                        BlockPlacement(
                            BlockPos(origin.x + dx, origin.y, origin.z + dz),
                            Blocks.QUARTZ_BRICKS.defaultBlockState(),
                        ),
                    )
                }
            }
            placements.add(BlockPlacement(origin.above(1), Blocks.CHISELED_QUARTZ_BLOCK.defaultBlockState()))
            placements.add(BlockPlacement(origin.above(2), Blocks.SEA_LANTERN.defaultBlockState()))
            placements.add(BlockPlacement(origin.above(3), Blocks.AMETHYST_BLOCK.defaultBlockState()))
            return placements
        }
    }
}
