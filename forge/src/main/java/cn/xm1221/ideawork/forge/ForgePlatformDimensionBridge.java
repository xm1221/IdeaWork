package cn.xm1221.ideawork.forge;

import cn.xm1221.ideawork.biome.runtime.PlatformBiomeBridge;
import cn.xm1221.ideawork.dimension.runtime.DimensionRegistryEditor;
import cn.xm1221.ideawork.dimension.runtime.PlatformDimensionBridge;
import com.mojang.serialization.Lifecycle;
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
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.level.LevelEvent;

import java.util.Collection;
import java.util.Map;

/**
 * Forge 1.20.1 bridge using Forge's registry unfreeze hook, live world map and world events.
 */
public final class ForgePlatformDimensionBridge implements PlatformDimensionBridge, PlatformBiomeBridge {
    public static final ForgePlatformDimensionBridge INSTANCE = new ForgePlatformDimensionBridge();

    private ForgePlatformDimensionBridge() {
    }

    @Override
    public boolean registerLevelStem(MinecraftServer server, ResourceKey<LevelStem> key, LevelStem stem) {
        MappedRegistry<LevelStem> registry = levelStems(server);
        registry.unfreeze();
        try {
            if (registry.containsKey(key)) {
                return false;
            }
            registry.register(key, stem, Lifecycle.stable());
            DimensionRegistryEditor.clearHolderCache(registry);
            return true;
        } finally {
            registry.freeze();
        }
    }

    @Override
    public boolean unregisterLevelStem(MinecraftServer server, ResourceKey<LevelStem> key) {
        MappedRegistry<LevelStem> registry = levelStems(server);
        registry.unfreeze();
        try {
            LevelStem removed = DimensionRegistryEditor.removeLevelStem(registry, key);
            if (removed != null) {
                DimensionRegistryEditor.clearHolderCache(registry);
            }
            return removed != null;
        } finally {
            registry.freeze();
        }
    }

    @Override
    public boolean attachLevel(MinecraftServer server, ServerLevel level) {
        Map<ResourceKey<Level>, ServerLevel> levels = server.forgeGetWorldMap();
        ServerLevel previous = levels.put(level.dimension(), level);
        if (previous != null && previous != level) {
            levels.put(level.dimension(), previous);
            return false;
        }
        server.markWorldsDirty();
        return true;
    }

    @Override
    public boolean detachLevel(MinecraftServer server, ServerLevel level) {
        Map<ResourceKey<Level>, ServerLevel> levels = server.forgeGetWorldMap();
        if (levels.get(level.dimension()) != level) {
            return false;
        }
        levels.remove(level.dimension());
        server.markWorldsDirty();
        return true;
    }

    @Override
    public void notifyLevelLoaded(MinecraftServer server, ServerLevel level) {
        MinecraftForge.EVENT_BUS.post(new LevelEvent.Load(level));
    }

    @Override
    public void notifyLevelUnloaded(MinecraftServer server, ServerLevel level) {
        MinecraftForge.EVENT_BUS.post(new LevelEvent.Unload(level));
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
            registry.unfreeze();
            try {
                holder = registry.register(key, biome, Lifecycle.experimental());
                rawId = registry.getId(biome);
                DimensionRegistryEditor.clearHolderCache(registry);
            } finally {
                registry.freeze();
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
        registry.unfreeze();
        try {
            holder = registry.registerMapping(rawId, key, biome, Lifecycle.experimental());
            DimensionRegistryEditor.clearHolderCache(registry);
        } finally {
            registry.freeze();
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
}
