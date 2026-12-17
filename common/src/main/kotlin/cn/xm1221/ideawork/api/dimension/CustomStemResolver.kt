package cn.xm1221.ideawork.api.dimension

import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.dimension.LevelStem
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Extension point for supplying a custom [LevelStem] when IdeaWork mounts or restores
 * a recorded dimension by id (e.g. on server restart).
 */
fun interface CustomStemResolver {
    fun resolve(server: MinecraftServer, dimensionId: ResourceLocation): LevelStem?
}

/**
 * Thread-safe registry of [CustomStemResolver]s queried in deterministic id order
 * when [DimensionService.mount] is invoked without an explicit `customStem`.
 */
object CustomStemResolverRegistry {
    private data class Entry(
        val id: ResourceLocation,
        val resolver: CustomStemResolver,
    )

    private val entries = CopyOnWriteArrayList<Entry>()

    @JvmStatic
    fun register(id: ResourceLocation, resolver: CustomStemResolver) {
        synchronized(entries) {
            entries.removeIf { it.id == id }
            entries.add(Entry(id, resolver))
            entries.sortBy { it.id.toString() }
        }
    }

    @JvmStatic
    fun unregister(id: ResourceLocation): Boolean {
        synchronized(entries) {
            return entries.removeIf { it.id == id }
        }
    }

    @JvmStatic
    fun resolve(server: MinecraftServer, dimensionId: ResourceLocation): LevelStem? {
        for (entry in entries) {
            val resolved = runCatching { entry.resolver.resolve(server, dimensionId) }.getOrNull()
            if (resolved != null) {
                return resolved
            }
        }
        return null
    }

    @JvmStatic
    fun allIds(): List<ResourceLocation> = entries.map { it.id }

    @JvmStatic
    fun clear() {
        synchronized(entries) {
            entries.clear()
        }
    }
}
