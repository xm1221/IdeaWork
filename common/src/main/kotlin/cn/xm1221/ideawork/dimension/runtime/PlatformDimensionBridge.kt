package cn.xm1221.ideawork.dimension.runtime

import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import net.minecraft.world.level.dimension.LevelStem

/**
 * Loader-specific part of dynamic dimension mounting for Minecraft 1.20.1.
 *
 * IdeaWork calls every method on the server thread while the server is running. Implementations
 * live in the loader modules because unfreezing the level-stem registry and publishing a level in
 * the live server map require loader/access changes that must not leak into the common module.
 *
 * A method returns `true` only when it actually changed platform state. Failures that cannot be
 * represented by the boolean result must throw; callers turn exceptions into an explicit failed
 * [DimensionRuntimeResult]. All methods are reentrant only in the sense that a second call for
 * already-applied state must return `false` without corrupting state.
 */
interface PlatformDimensionBridge {
    /**
     * Unfreezes the server's `LEVEL_STEM` registry, registers [stem] under [key], restores the
     * registry's frozen state and returns `true`. Returns `false` when [key] is already present.
     */
    fun registerLevelStem(server: MinecraftServer, key: ResourceKey<LevelStem>, stem: LevelStem): Boolean

    /**
     * Removes [key] from the server's `LEVEL_STEM` registry, restores the frozen state and returns
     * `true`. Returns `false` when the key was not registered. Must only run after the matching
     * [ServerLevel] has been detached and closed.
     */
    fun unregisterLevelStem(server: MinecraftServer, key: ResourceKey<LevelStem>): Boolean

    /**
     * Publishes [level] in the server's live level map. On Forge this must also invalidate the
     * cached world map (`markWorldsDirty`). Returns `false` when the slot is occupied by another
     * level or the platform refused the publication.
     */
    fun attachLevel(server: MinecraftServer, level: ServerLevel): Boolean

    /**
     * Removes [level] from the server's live level map, invalidating loaders' cached maps where
     * necessary. It does not save or close the level. Returns `false` when [level] is not the
     * current level for its dimension key.
     */
    fun detachLevel(server: MinecraftServer, level: ServerLevel): Boolean

    /** Fires the loader's world-load notification after [level] is attached. */
    fun notifyLevelLoaded(server: MinecraftServer, level: ServerLevel)

    /** Fires the loader's world-unload notification after [level] has been detached. */
    fun notifyLevelUnloaded(server: MinecraftServer, level: ServerLevel)
}

/**
 * Resource keys that denote the same [ResourceLocation] in the level and level-stem registries.
 * Kept here so platform bridges do not have to duplicate the mapping convention.
 */
internal fun levelKeyOf(id: net.minecraft.resources.ResourceLocation): ResourceKey<Level> =
    ResourceKey.create(Registries.DIMENSION, id)

internal fun levelStemKeyOf(id: net.minecraft.resources.ResourceLocation): ResourceKey<LevelStem> =
    ResourceKey.create(Registries.LEVEL_STEM, id)
