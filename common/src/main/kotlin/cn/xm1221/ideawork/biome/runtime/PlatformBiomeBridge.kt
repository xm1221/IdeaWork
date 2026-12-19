package cn.xm1221.ideawork.biome.runtime

import net.minecraft.core.RegistryAccess
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.biome.Biome

/**
 * Loader-specific bridge for unfreezing/registering runtime biomes on both server and client.
 */
interface PlatformBiomeBridge {
    fun registerServerBiome(
        server: MinecraftServer,
        key: ResourceKey<Biome>,
        biome: Biome,
        tags: Collection<@JvmSuppressWildcards ResourceLocation>,
    ): Int

    fun registerClientBiome(
        registryAccess: RegistryAccess,
        rawId: Int,
        key: ResourceKey<Biome>,
        biome: Biome,
        tags: Collection<@JvmSuppressWildcards ResourceLocation>,
    ): Boolean
}

object IdeaWorkBiomeRuntime {
    @Volatile
    private var bridge: PlatformBiomeBridge? = null

    @JvmStatic
    @Synchronized
    fun installBridge(bridge: PlatformBiomeBridge) {
        val existing = this.bridge
        if (existing === bridge) {
            return
        }
        this.bridge = bridge
    }

    internal fun registerServerBiome(
        server: MinecraftServer,
        key: ResourceKey<Biome>,
        biome: Biome,
        tags: Collection<ResourceLocation>,
    ): Int {
        val active = bridge ?: throw IllegalStateException("No PlatformBiomeBridge is installed")
        return active.registerServerBiome(server, key, biome, tags)
    }

    internal fun registerClientBiome(
        registryAccess: RegistryAccess,
        rawId: Int,
        key: ResourceKey<Biome>,
        biome: Biome,
        tags: Collection<ResourceLocation>,
    ): Boolean {
        val active = bridge ?: throw IllegalStateException("No PlatformBiomeBridge is installed")
        return active.registerClientBiome(registryAccess, rawId, key, biome, tags)
    }
}
