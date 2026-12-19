package cn.xm1221.ideawork.api.biome

import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.biome.Biome

/**
 * Snapshot of a registered dynamic biome, including its session-local [rawId].
 */
data class BiomeRecord(
    val id: ResourceLocation,
    val contentHash: String,
    val spec: DynamicBiomeSpec,
    val rawId: Int,
    val createdAtEpochMs: Long,
) {
    val key: ResourceKey<Biome>
        get() = ResourceKey.create(Registries.BIOME, id)
}
