package cn.xm1221.ideawork.fabric;

import cn.xm1221.ideawork.biome.runtime.PlatformBiomeBridge;
import cn.xm1221.ideawork.dimension.runtime.DimensionRegistryEditor;
import cn.xm1221.ideawork.dimension.runtime.PlatformDimensionBridge;
import com.mojang.serialization.Lifecycle;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.dimension.LevelStem;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.Map;

/**
 * Fabric 1.20.1 bridge. Vanilla's MappedRegistry has no unfreeze()/unregister API and
 * MinecraftServer.levels is private, so this class reaches the frozen flag by its type and the
 * live level map by its ResourceKey&lt;Level&gt; -&gt; ServerLevel content, caching both fields.
 */
public final class FabricPlatformDimensionBridge implements PlatformDimensionBridge, PlatformBiomeBridge {
    public static final FabricPlatformDimensionBridge INSTANCE = new FabricPlatformDimensionBridge();

    private static volatile Field cachedFrozenField;
    private static volatile Field cachedLevelsField;

    private FabricPlatformDimensionBridge() {
    }

    @Override
    public boolean registerLevelStem(MinecraftServer server, ResourceKey<LevelStem> key, LevelStem stem) {
        MappedRegistry<LevelStem> registry = levelStems(server);
        boolean wasFrozen = setFrozen(registry, false);
        try {
            if (registry.containsKey(key)) {
                return false;
            }
            registry.register(key, stem, Lifecycle.stable());
            DimensionRegistryEditor.clearHolderCache(registry);
            return true;
        } finally {
            if (wasFrozen) {
                registry.freeze();
            }
        }
    }

    @Override
    public boolean unregisterLevelStem(MinecraftServer server, ResourceKey<LevelStem> key) {
        MappedRegistry<LevelStem> registry = levelStems(server);
        boolean wasFrozen = setFrozen(registry, false);
        try {
            LevelStem removed = DimensionRegistryEditor.removeLevelStem(registry, key);
            if (removed != null) {
                DimensionRegistryEditor.clearHolderCache(registry);
            }
            return removed != null;
        } finally {
            if (wasFrozen) {
                registry.freeze();
            }
        }
    }

    @Override
    public boolean attachLevel(MinecraftServer server, ServerLevel level) {
        Map<ResourceKey<Level>, ServerLevel> levels = levelsMap(server);
        ServerLevel previous = levels.put(level.dimension(), level);
        if (previous != null && previous != level) {
            levels.put(level.dimension(), previous);
            return false;
        }
        return true;
    }

    @Override
    public boolean detachLevel(MinecraftServer server, ServerLevel level) {
        Map<ResourceKey<Level>, ServerLevel> levels = levelsMap(server);
        if (levels.get(level.dimension()) != level) {
            return false;
        }
        levels.remove(level.dimension());
        return true;
    }

    @Override
    public void notifyLevelLoaded(MinecraftServer server, ServerLevel level) {
        ServerWorldEvents.LOAD.invoker().onWorldLoad(server, level);
    }

    @Override
    public void notifyLevelUnloaded(MinecraftServer server, ServerLevel level) {
        ServerWorldEvents.UNLOAD.invoker().onWorldUnload(server, level);
    }

    @Override
    public int registerServerBiome(
        MinecraftServer server,
        ResourceKey<Biome> key,
        Biome biome,
        Collection<ResourceLocation> tags
    ) {
        MappedRegistry<Biome> registry = biomes(server.registryAccess());
        Holder<Biome> holder;
        int rawId;
        if (registry.containsKey(key)) {
            Biome existing = registry.get(key);
            rawId = existing != null ? registry.getId(existing) : -1;
            holder = registry.getHolder(key).orElseThrow();
        } else {
            boolean wasFrozen = setFrozen(registry, false);
            try {
                holder = registry.register(key, biome, Lifecycle.experimental());
                rawId = registry.getId(biome);
                DimensionRegistryEditor.clearHolderCache(registry);
            } finally {
                if (wasFrozen) {
                    registry.freeze();
                }
            }
        }
        DimensionRegistryEditor.bindBiomeTags(registry, holder, tags);
        return rawId;
    }

    @Override
    public boolean registerClientBiome(
        RegistryAccess registryAccess,
        int rawId,
        ResourceKey<Biome> key,
        Biome biome,
        Collection<ResourceLocation> tags
    ) {
        MappedRegistry<Biome> registry = biomes(registryAccess);
        if (registry.containsKey(key)) {
            registry.getHolder(key).ifPresent(holder -> DimensionRegistryEditor.bindBiomeTags(registry, holder, tags));
            return false;
        }
        Holder<Biome> holder;
        boolean wasFrozen = setFrozen(registry, false);
        try {
            holder = registry.registerMapping(rawId, key, biome, Lifecycle.experimental());
            DimensionRegistryEditor.clearHolderCache(registry);
        } finally {
            if (wasFrozen) {
                registry.freeze();
            }
        }
        DimensionRegistryEditor.bindBiomeTags(registry, holder, tags);
        return true;
    }

    private static MappedRegistry<Biome> biomes(RegistryAccess registryAccess) {
        Registry<Biome> registry = registryAccess.registryOrThrow(Registries.BIOME);
        if (!(registry instanceof MappedRegistry)) {
            throw new IllegalStateException("BIOME registry is not a MappedRegistry: " + registry.getClass().getName());
        }
        @SuppressWarnings("unchecked")
        MappedRegistry<Biome> mapped = (MappedRegistry<Biome>) registry;
        return mapped;
    }

    private static MappedRegistry<LevelStem> levelStems(MinecraftServer server) {
        Registry<LevelStem> registry = server.registryAccess().registryOrThrow(Registries.LEVEL_STEM);
        if (!(registry instanceof MappedRegistry)) {
            throw new IllegalStateException("LEVEL_STEM registry is not a MappedRegistry: " + registry.getClass().getName());
        }
        @SuppressWarnings("unchecked")
        MappedRegistry<LevelStem> mapped = (MappedRegistry<LevelStem>) registry;
        return mapped;
    }

    private static Field frozenField() {
        Field cached = cachedFrozenField;
        if (cached != null) {
            return cached;
        }
        for (Field field : MappedRegistry.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            if (field.getType() == boolean.class) {
                field.setAccessible(true);
                cachedFrozenField = field;
                return field;
            }
        }
        throw new IllegalStateException("Fabric dimension bridge cannot locate MappedRegistry's frozen flag");
    }

    private static boolean setFrozen(MappedRegistry<?> registry, boolean frozen) {
        Field field = frozenField();
        try {
            boolean previous = field.getBoolean(registry);
            field.setBoolean(registry, frozen);
            return previous;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Fabric dimension bridge cannot change MappedRegistry's frozen flag", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<ResourceKey<Level>, ServerLevel> levelsMap(MinecraftServer server) {
        Field cached = cachedLevelsField;
        if (cached != null && cached.getDeclaringClass().isInstance(server)) {
            try {
                Object value = cached.get(server);
                if (value instanceof Map<?, ?> map) {
                    return (Map<ResourceKey<Level>, ServerLevel>) map;
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Fabric dimension bridge cannot access cached server level map", e);
            }
        }

        for (Class<?> type = server.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                if (!Map.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(server);
                    if (!(value instanceof Map<?, ?> map) || map.isEmpty()) {
                        continue;
                    }
                    boolean matches = true;
                    for (Map.Entry<?, ?> entry : map.entrySet()) {
                        if (!(entry.getKey() instanceof ResourceKey<?>) || !(entry.getValue() instanceof ServerLevel)) {
                            matches = false;
                            break;
                        }
                    }
                    if (matches) {
                        cachedLevelsField = field;
                        return (Map<ResourceKey<Level>, ServerLevel>) map;
                    }
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException("Fabric dimension bridge cannot access MinecraftServer's live level map", e);
                }
            }
        }
        throw new IllegalStateException("Fabric dimension bridge cannot locate MinecraftServer's live level map");
    }
}
