package cn.xm1221.ideawork.api.worldgen

import net.minecraft.resources.ResourceLocation

/**
 * Immutable, validated blueprint of ordered [GenerationStage]s for staged world creation.
 */
class WorldBlueprint private constructor(
    val id: ResourceLocation,
    val stages: List<GenerationStage>,
    val maxRadius: Int,
    val maxTotalBlocks: Int,
) {
    class Builder(private val id: ResourceLocation) {
        private val stages = ArrayList<GenerationStage>()
        private var maxRadius: Int = 32
        private var maxTotalBlocks: Int = 50_000

        fun addStage(stage: GenerationStage): Builder = apply {
            stages.add(stage)
        }

        fun maxRadius(maxRadius: Int): Builder = apply {
            this.maxRadius = maxRadius
        }

        fun maxTotalBlocks(maxTotalBlocks: Int): Builder = apply {
            this.maxTotalBlocks = maxTotalBlocks
        }

        fun build(): WorldBlueprint {
            require(stages.isNotEmpty()) { "WorldBlueprint '$id' must contain at least one stage" }
            require(maxRadius in 1..64) { "WorldBlueprint '$id' maxRadius must be in 1..64, got $maxRadius" }
            require(maxTotalBlocks in 1..200_000) {
                "WorldBlueprint '$id' maxTotalBlocks must be in 1..200000, got $maxTotalBlocks"
            }

            val seenIds = HashSet<String>(stages.size)
            for (stage in stages) {
                require(stage.id.isNotBlank()) { "WorldBlueprint '$id' contains a blank stage id" }
                require(seenIds.add(stage.id)) {
                    "WorldBlueprint '$id' contains duplicate stage id '${stage.id}'"
                }
                require(stage.vfxDurationTicks >= 1) {
                    "Stage '${stage.id}' vfxDurationTicks must be >= 1"
                }
            }

            val ordered = stages.sortedWith(compareBy<GenerationStage> { it.order }.thenBy { it.id })
            return WorldBlueprint(
                id = id,
                stages = ordered.toList(),
                maxRadius = maxRadius,
                maxTotalBlocks = maxTotalBlocks,
            )
        }
    }

    companion object {
        @JvmStatic
        fun builder(id: ResourceLocation): Builder = Builder(id)
    }
}
