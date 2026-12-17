package cn.xm1221.ideawork.api.worldgen

import cn.xm1221.ideawork.api.vfx.VfxCue
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import java.util.Random

/**
 * Deterministic inputs supplied to [GenerationStage.compile].
 */
data class StageCompileContext(
    val origin: BlockPos,
    val seed: Long,
    val radius: Int,
) {
    /**
     * Returns a deterministic PRNG seeded from [seed], [origin], and [stageSalt].
     */
    fun createRandom(stageSalt: Long): Random {
        var mixed = seed xor (origin.asLong() * 0x9E3779B97F4A7C15UL.toLong())
        mixed = mixed xor (stageSalt * 0xBF58476D1CE4E5B9UL.toLong())
        mixed = (mixed xor (mixed ushr 30)) * 0xBF58476D1CE4E5B9UL.toLong()
        return Random(mixed)
    }
}

/**
 * One deterministic stage in a [WorldBlueprint].
 *
 * Stages compile into pure data ([BlockPlacement] lists) before the server writes anything to the
 * world, and may optionally trigger a synchronized VFX preset when the stage begins.
 */
interface GenerationStage {
    val id: String
    val order: Int
    val vfxPresetId: ResourceLocation?
        get() = null
    val vfxDurationTicks: Int
        get() = 40
    val vfxColorRgb: Int
        get() = VfxCue.DEFAULT_COLOR_RGB

    fun compile(context: StageCompileContext): List<BlockPlacement>
}
