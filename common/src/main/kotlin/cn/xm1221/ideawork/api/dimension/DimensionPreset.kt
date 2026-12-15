package cn.xm1221.ideawork.api.dimension

/**
 * Built-in world generator presets for IdeaWork runtime dimensions.
 */
enum class DimensionPreset {
    OVERWORLD_LIKE,
    FLAT,
    VOID,
    NETHER_LIKE,
    END_LIKE,
    ;

    companion object {
        @JvmStatic
        fun parseOrNull(raw: String): DimensionPreset? {
            val normalized = raw.trim()
            if (normalized.isEmpty()) {
                return null
            }
            return entries.firstOrNull { it.name.equals(normalized, ignoreCase = true) }
        }
    }
}
