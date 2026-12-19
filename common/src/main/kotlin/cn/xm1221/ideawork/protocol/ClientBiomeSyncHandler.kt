package cn.xm1221.ideawork.protocol

import cn.xm1221.ideawork.biome.runtime.BiomeBuilderFactory
import cn.xm1221.ideawork.biome.runtime.IdeaWorkBiomeRuntime
import net.minecraft.client.Minecraft
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey

/**
 * Client-only handler for [BiomeSyncPacket].
 *
 * Kept in its own class and invoked exclusively inside `EnvExecutor.runInEnv(Env.CLIENT)` so
 * dedicated servers never load client classes.
 */
internal object ClientBiomeSyncHandler {
    fun applySync(entries: List<BiomeSyncEntry>) {
        if (entries.isEmpty()) return
        val connection = Minecraft.getInstance().connection ?: return
        val registryAccess = connection.registryAccess()
        for (entry in entries) {
            val key = ResourceKey.create(Registries.BIOME, entry.id)
            val clientBiome = BiomeBuilderFactory.buildClientBiome(entry.spec)
            IdeaWorkBiomeRuntime.registerClientBiome(
                registryAccess = registryAccess,
                rawId = entry.rawId,
                key = key,
                biome = clientBiome,
                tags = entry.spec.biomeTags,
            )
        }
    }
}
