package cn.xm1221.ideawork.dimension.runtime

import it.unimi.dsi.fastutil.objects.Object2IntMap
import it.unimi.dsi.fastutil.objects.ObjectList
import net.minecraft.core.Holder
import net.minecraft.core.MappedRegistry
import net.minecraft.core.Registry
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.tags.TagKey
import net.minecraft.world.level.biome.Biome
import net.minecraft.world.level.dimension.LevelStem
import java.lang.reflect.Modifier

/**
 * Mapping-independent structural edits for a [MappedRegistry] that has already been unfrozen by a
 * platform bridge. Minecraft 1.20.1 has no public unregister operation, so removal touches the
 * registry's internal indexes by field *type* rather than by obfuscated/intermediary/SRG name.
 *
 * This is an implementation detail of the loader bridges and is not a public IdeaWork API. It is
 * public only so Java bridges in the loader modules can call it. It must only run while the
 * registry is unfrozen and on the server thread.
 */
object DimensionRegistryEditor {
    /**
     * Removes [key] and its value from all indexes of [registry] without reusing or renumbering
     * existing ids. Returns the removed stem, or null when [key] was not present.
     *
     * @throws IllegalStateException when the registry layout is not the expected MappedRegistry
     * layout or the key is still visible after the structural edit.
     */
    @JvmStatic
    fun removeLevelStem(registry: Registry<LevelStem>, key: ResourceKey<LevelStem>): LevelStem? {
        val stem = registry.get(key) ?: return null
        if (registry !is MappedRegistry<*>) {
            throw IllegalStateException("LEVEL_STEM registry is ${registry.javaClass.name}, not MappedRegistry")
        }
        @Suppress("UNCHECKED_CAST")
        val mapped = registry as MappedRegistry<LevelStem>

        val id = mapped.getId(stem)
        val holder = mapped.getHolder(key).orElse(null)
        for (field in MappedRegistry::class.java.declaredFields) {
            if (Modifier.isStatic(field.modifiers)) {
                continue
            }
            field.isAccessible = true
            val value = field.get(mapped) ?: continue
            when {
                value is Object2IntMap<*> -> {
                    value.removeInt(stem)
                }
                value is ObjectList<*> -> {
                    if (id >= 0 && id < value.size) {
                        (value as MutableList<Any?>)[id] = null
                    }
                }
                value is MutableMap<*, *> -> {
                    val map = value as MutableMap<Any?, Any?>
                    if (map.containsKey(key)) {
                        map.remove(key)
                    }
                    if (map.containsKey(key.location())) {
                        map.remove(key.location())
                    }
                    if (map.containsKey(stem)) {
                        map.remove(stem)
                    }
                }
                value is List<*> && holder != null && (value as List<Any?>).contains(holder) -> {
                    // Cached holdersInOrder list. Null it so the next access rebuilds from byId.
                    field.set(mapped, null)
                }
            }
        }

        if (mapped.containsKey(key)) {
            throw IllegalStateException("Failed to remove LevelStem $key from MappedRegistry indexes")
        }
        return stem
    }

    /**
     * Drops MappedRegistry's cached ordered holder list. Call after a registration/removal while
     * the registry is unfrozen. Returns true when a cache was present.
     */
    @JvmStatic
    fun clearHolderCache(registry: Registry<*>): Boolean {
        if (registry !is MappedRegistry<*>) {
            return false
        }
        var cleared = false
        for (field in MappedRegistry::class.java.declaredFields) {
            if (Modifier.isStatic(field.modifiers)) {
                continue
            }
            if (ObjectList::class.java.isAssignableFrom(field.type)) {
                continue
            }
            if (!List::class.java.isAssignableFrom(field.type)) {
                continue
            }
            field.isAccessible = true
            if (field.get(registry) != null) {
                field.set(registry, null)
                cleared = true
            }
        }
        return cleared
    }

    /**
     * Appends [holder] to each biome tag in [tagIds] without dropping any existing tags in [registry].
     */
    @JvmStatic
    fun bindBiomeTags(
        registry: MappedRegistry<Biome>,
        holder: Holder<Biome>,
        tagIds: Collection<@JvmSuppressWildcards ResourceLocation>,
    ): Boolean {
        if (tagIds.isEmpty()) {
            return false
        }
        val tagMap = LinkedHashMap<TagKey<Biome>, MutableList<Holder<Biome>>>()
        registry.tags.forEach { pair ->
            tagMap[pair.first] = pair.second.stream().collect(java.util.stream.Collectors.toCollection(::ArrayList))
        }
        var changed = false
        for (tagId in tagIds) {
            val tagKey = TagKey.create(Registries.BIOME, tagId)
            val members = tagMap.computeIfAbsent(tagKey) { ArrayList() }
            if (holder !in members) {
                members.add(holder)
                changed = true
            }
        }
        if (changed) {
            registry.bindTags(tagMap)
        }
        return changed
    }
}
