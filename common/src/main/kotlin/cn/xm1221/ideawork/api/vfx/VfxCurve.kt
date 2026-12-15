package cn.xm1221.ideawork.api.vfx

import net.minecraft.resources.ResourceLocation
import kotlin.math.PI
import kotlin.math.sin

/**
 * Standard animation easing curves for [VfxCue]s and [VfxRenderer] implementations.
 */
object VfxCurve {
    @JvmField
    val LINEAR: ResourceLocation = ResourceLocation("ideawork", "linear")

    @JvmField
    val EASE_IN: ResourceLocation = ResourceLocation("ideawork", "ease_in")

    @JvmField
    val EASE_OUT: ResourceLocation = ResourceLocation("ideawork", "ease_out")

    @JvmField
    val EASE_IN_OUT: ResourceLocation = ResourceLocation("ideawork", "ease_in_out")

    @JvmField
    val PULSE: ResourceLocation = ResourceLocation("ideawork", "pulse")

    /**
     * Evaluates [curveId] for [progress] clamped to `[0, 1]`, returning a value in `[0, 1]`.
     * Unknown curve IDs safely fall back to [LINEAR].
     */
    @JvmStatic
    fun evaluate(curveId: ResourceLocation, progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        val raw = when (curveId) {
            EASE_IN -> t * t
            EASE_OUT -> 1f - (1f - t) * (1f - t)
            EASE_IN_OUT -> if (t < 0.5f) 2f * t * t else 1f - (-2f * t + 2f) * (-2f * t + 2f) / 2f
            PULSE -> sin(t * PI).toFloat()
            else -> t
        }
        return raw.coerceIn(0f, 1f)
    }
}
