package cn.xm1221.ideawork.api.dimension

import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level

/**
 * How players inside a managed dimension are handled when unmounting or destroying it.
 */
enum class EvacuationMode {
    REFUSE_IF_OCCUPIED,
    EVACUATE_TO_FALLBACK,
}

/**
 * Policy controlling player evacuation before unmounting or destroying a dimension.
 */
data class EvacuationPolicy @JvmOverloads constructor(
    val mode: EvacuationMode = EvacuationMode.REFUSE_IF_OCCUPIED,
    val fallbackDimension: ResourceKey<Level> = Level.OVERWORLD,
) {
    companion object {
        @JvmField
        val REFUSE: EvacuationPolicy = EvacuationPolicy(EvacuationMode.REFUSE_IF_OCCUPIED, Level.OVERWORLD)

        @JvmField
        val EVACUATE_TO_OVERWORLD: EvacuationPolicy =
            EvacuationPolicy(EvacuationMode.EVACUATE_TO_FALLBACK, Level.OVERWORLD)

        @JvmStatic
        fun evacuateTo(dimension: ResourceKey<Level>): EvacuationPolicy =
            EvacuationPolicy(EvacuationMode.EVACUATE_TO_FALLBACK, dimension)
    }
}
