package cn.xm1221.ideawork.api.biome

import net.minecraft.resources.ResourceLocation

/**
 * Public entry point for registering and querying runtime dynamic biomes on the active server.
 */
interface BiomeService {
    fun registerOrGet(spec: DynamicBiomeSpec): BiomeOperationResult<BiomeRecord>

    fun get(id: ResourceLocation): BiomeRecord?

    fun findByHash(contentHash: String): BiomeRecord?

    fun listDynamicBiomes(): Collection<BiomeRecord>

    fun count(): Int

    fun maxQuota(): Int
}
