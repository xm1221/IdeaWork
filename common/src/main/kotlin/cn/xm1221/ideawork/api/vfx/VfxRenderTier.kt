package cn.xm1221.ideawork.api.vfx

/**
 * Client-side quality/density tier selected according to local particle settings or capability.
 */
enum class VfxRenderTier(val densityScale: Float) {
    MINIMAL(0.35f),
    STANDARD(1.0f),
    ENHANCED(1.6f),
}
