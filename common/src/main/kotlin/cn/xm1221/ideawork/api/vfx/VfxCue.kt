package cn.xm1221.ideawork.api.vfx

import net.minecraft.resources.ResourceLocation
import net.minecraft.world.phys.Vec3

/**
 * Compact server-side VFX trigger descriptor synchronized to nearby capable clients.
 */
class VfxCue private constructor(
    val presetId: ResourceLocation,
    val dimensionId: ResourceLocation,
    val anchor: Vec3,
    val radius: Float,
    val durationTicks: Int,
    val seed: Long,
    val curveId: ResourceLocation,
    val intensity: Float,
    val maxViewDistance: Double,
    val colorRgb: Int,
) {
    val hasCustomColor: Boolean
        get() = colorRgb >= 0

    init {
        require(radius in 0.5f..256.0f) { "radius must be in 0.5..256.0, got $radius" }
        require(durationTicks in 1..12000) { "durationTicks must be in 1..12000, got $durationTicks" }
        require(intensity in 0.05f..8.0f) { "intensity must be in 0.05..8.0, got $intensity" }
        require(maxViewDistance in 4.0..512.0) { "maxViewDistance must be in 4.0..512.0, got $maxViewDistance" }
    }

    class Builder(
        private val presetId: ResourceLocation,
        private val dimensionId: ResourceLocation,
        private val anchor: Vec3,
    ) {
        private var radius: Float = 6.0f
        private var durationTicks: Int = 60
        private var seed: Long = 0L
        private var curveId: ResourceLocation = VfxCurve.EASE_OUT
        private var intensity: Float = 1.0f
        private var maxViewDistance: Double = 96.0
        private var colorRgb: Int = DEFAULT_COLOR_RGB

        fun radius(radius: Float): Builder = apply { this.radius = radius }

        fun durationTicks(durationTicks: Int): Builder = apply { this.durationTicks = durationTicks }

        fun seed(seed: Long): Builder = apply { this.seed = seed }

        fun curveId(curveId: ResourceLocation): Builder = apply { this.curveId = curveId }

        fun intensity(intensity: Float): Builder = apply { this.intensity = intensity }

        fun maxViewDistance(maxViewDistance: Double): Builder = apply {
            this.maxViewDistance = maxViewDistance
        }

        fun colorRgb(colorRgb: Int): Builder = apply {
            this.colorRgb = if (colorRgb == DEFAULT_COLOR_RGB) DEFAULT_COLOR_RGB else (colorRgb and 0xFFFFFF)
        }

        fun build(): VfxCue = VfxCue(
            presetId = presetId,
            dimensionId = dimensionId,
            anchor = anchor,
            radius = radius,
            durationTicks = durationTicks,
            seed = seed,
            curveId = curveId,
            intensity = intensity,
            maxViewDistance = maxViewDistance,
            colorRgb = colorRgb,
        )
    }

    companion object {
        const val DEFAULT_COLOR_RGB: Int = -1

        @JvmStatic
        fun builder(
            presetId: ResourceLocation,
            dimensionId: ResourceLocation,
            anchor: Vec3,
        ): Builder = Builder(presetId, dimensionId, anchor)
    }
}
