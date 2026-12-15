package cn.xm1221.ideawork.api.vfx

import net.minecraft.resources.ResourceLocation

/**
 * Built-in genesis VFX preset IDs shipped with IdeaWork.
 */
object BuiltinVfxPresets {
    @JvmField
    val GENESIS_RIFT: ResourceLocation = ResourceLocation("ideawork", "genesis_rift")

    @JvmField
    val TERRA_PULSE: ResourceLocation = ResourceLocation("ideawork", "terra_pulse")

    @JvmField
    val REALM_SHIMMER: ResourceLocation = ResourceLocation("ideawork", "realm_shimmer")

    @JvmField
    val GENESIS_BLOOM: ResourceLocation = ResourceLocation("ideawork", "genesis_bloom")

    @JvmField
    val DIMENSIONAL_COLLAPSE: ResourceLocation = ResourceLocation("ideawork", "dimensional_collapse")

    @JvmField
    val ALL: List<ResourceLocation> = listOf(
        GENESIS_RIFT,
        TERRA_PULSE,
        REALM_SHIMMER,
        GENESIS_BLOOM,
        DIMENSIONAL_COLLAPSE,
    )

    /**
     * Parses either a short preset name (`genesis_rift`) or full id (`ideawork:genesis_rift`),
     * case-insensitively. Returns null when unrecognized.
     */
    @JvmStatic
    fun parseOrNull(raw: String): ResourceLocation? {
        val normalized = raw.trim().lowercase()
        if (normalized.isEmpty()) {
            return null
        }
        val candidate = if (normalized.contains(':')) normalized else "ideawork:$normalized"
        return ALL.firstOrNull { it.toString() == candidate }
    }
}
