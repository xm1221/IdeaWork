package cn.xm1221.ideawork.biome.runtime

import cn.xm1221.ideawork.api.biome.BiomeGrassColorModifier
import cn.xm1221.ideawork.api.biome.BiomeTemperatureModifier
import cn.xm1221.ideawork.api.biome.BiomeVegetationPreset
import cn.xm1221.ideawork.api.biome.DynamicBiomeSpec
import net.minecraft.core.Holder
import net.minecraft.core.RegistryAccess
import net.minecraft.core.particles.ParticleOptions
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.data.worldgen.placement.CavePlacements
import net.minecraft.data.worldgen.placement.NetherPlacements
import net.minecraft.data.worldgen.placement.VegetationPlacements
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.sounds.SoundEvent
import net.minecraft.world.entity.MobCategory
import net.minecraft.world.level.biome.AmbientParticleSettings
import net.minecraft.world.level.biome.Biome
import net.minecraft.world.level.biome.BiomeGenerationSettings
import net.minecraft.world.level.biome.BiomeSpecialEffects
import net.minecraft.world.level.biome.MobSpawnSettings
import net.minecraft.world.level.levelgen.GenerationStep
import net.minecraft.world.level.levelgen.placement.PlacedFeature
import org.apache.logging.log4j.LogManager

internal object BiomeBuilderFactory {
    private val logger = LogManager.getLogger("ideawork/biome-factory")

    fun buildServerBiome(registryAccess: RegistryAccess, spec: DynamicBiomeSpec): Biome {
        val effects = buildEffects(spec)
        val baseBiome = spec.baseBiomeId?.let { baseId ->
            registryAccess.registryOrThrow(Registries.BIOME)
                .getOptional(ResourceKey.create(Registries.BIOME, baseId))
                .orElse(null)
        }
        val genSettings = buildGenerationSettings(registryAccess, baseBiome, spec)
        val mobSettings = buildMobSpawnSettings(baseBiome, spec)

        return Biome.BiomeBuilder()
            .hasPrecipitation(spec.hasPrecipitation)
            .temperature(spec.clampedTemperature)
            .downfall(spec.clampedDownfall)
            .temperatureAdjustment(mapTemperatureModifier(spec.temperatureModifier))
            .specialEffects(effects)
            .mobSpawnSettings(mobSettings)
            .generationSettings(genSettings)
            .build()
    }

    fun buildClientBiome(spec: DynamicBiomeSpec): Biome {
        val effects = buildEffects(spec)
        return Biome.BiomeBuilder()
            .hasPrecipitation(spec.hasPrecipitation)
            .temperature(spec.clampedTemperature)
            .downfall(spec.clampedDownfall)
            .temperatureAdjustment(mapTemperatureModifier(spec.temperatureModifier))
            .specialEffects(effects)
            .mobSpawnSettings(MobSpawnSettings.EMPTY)
            .generationSettings(BiomeGenerationSettings.EMPTY)
            .build()
    }

    private fun buildEffects(spec: DynamicBiomeSpec): BiomeSpecialEffects {
        val builder = BiomeSpecialEffects.Builder()
            .skyColor(spec.sanitizedSkyColor)
            .fogColor(spec.sanitizedFogColor)
            .waterColor(spec.sanitizedWaterColor)
            .waterFogColor(spec.sanitizedWaterFogColor)
            .grassColorModifier(mapGrassModifier(spec.grassColorModifier))

        spec.sanitizedGrassOverride?.let { builder.grassColorOverride(it) }
        spec.sanitizedFoliageOverride?.let { builder.foliageColorOverride(it) }

        spec.ambientParticle?.let { particleSpec ->
            val particleType = BuiltInRegistries.PARTICLE_TYPE.getOptional(particleSpec.particleTypeId).orElse(null)
            if (particleType is ParticleOptions) {
                builder.ambientParticle(AmbientParticleSettings(particleType, particleSpec.probability))
            }
        }

        spec.ambientLoopSoundId?.let { soundId ->
            BuiltInRegistries.SOUND_EVENT.getHolder(ResourceKey.create(Registries.SOUND_EVENT, soundId))
                .ifPresent { holder: Holder<SoundEvent> ->
                    builder.ambientLoopSound(holder)
                }
        }

        return builder.build()
    }

    private fun buildGenerationSettings(
        registryAccess: RegistryAccess,
        baseBiome: Biome?,
        spec: DynamicBiomeSpec,
    ): BiomeGenerationSettings {
        val builder = BiomeGenerationSettings.PlainBuilder()
        val vegOrdinal = GenerationStep.Decoration.VEGETAL_DECORATION.ordinal

        if (baseBiome != null) {
            val baseGen = baseBiome.generationSettings
            for (carving in GenerationStep.Carving.entries) {
                for (carver in baseGen.getCarvers(carving)) {
                    builder.addCarver(carving, carver)
                }
            }
            val featuresByStep = baseGen.features()
            for (stepIndex in featuresByStep.indices) {
                if (spec.vegetationPreset != BiomeVegetationPreset.INHERIT && stepIndex == vegOrdinal) {
                    continue
                }
                for (featureHolder in featuresByStep[stepIndex]) {
                    builder.addFeature(stepIndex, featureHolder)
                }
            }
        }

        val placedRegistry = registryAccess.registryOrThrow(Registries.PLACED_FEATURE)
        if (spec.vegetationPreset != BiomeVegetationPreset.INHERIT && spec.vegetationPreset != BiomeVegetationPreset.NONE) {
            for (featureKey in presetFeatureKeys(spec.vegetationPreset)) {
                placedRegistry.getHolder(featureKey).ifPresent { holder ->
                    builder.addFeature(GenerationStep.Decoration.VEGETAL_DECORATION, holder)
                }
            }
        }

        for (extraId in spec.extraPlacedFeatures) {
            val key = ResourceKey.create(Registries.PLACED_FEATURE, extraId)
            val holder = placedRegistry.getHolder(key).orElse(null)
            if (holder != null) {
                builder.addFeature(GenerationStep.Decoration.VEGETAL_DECORATION, holder)
            } else {
                logger.debug("Ignoring unknown extraPlacedFeature '{}' for biome spec", extraId)
            }
        }

        return builder.build()
    }

    private fun buildMobSpawnSettings(baseBiome: Biome?, spec: DynamicBiomeSpec): MobSpawnSettings {
        val builder = MobSpawnSettings.Builder()
        var hasCreature = false

        if (baseBiome != null && !spec.replaceBaseMobSpawns) {
            val baseMob = baseBiome.mobSettings
            val baseProb = baseMob.creatureProbability
            if (baseProb > 0f) {
                builder.creatureGenerationProbability(baseProb)
                hasCreature = true
            }
            for (category in MobCategory.entries) {
                for (spawner in baseMob.getMobs(category).unwrap()) {
                    builder.addSpawn(category, spawner)
                    if (category == MobCategory.CREATURE) {
                        hasCreature = true
                    }
                    val cost = baseMob.getMobSpawnCost(spawner.type)
                    if (cost != null) {
                        builder.addMobCharge(spawner.type, cost.charge(), cost.energyBudget())
                    }
                }
            }
        }

        for (entry in spec.mobSpawns) {
            val category = MobCategory.entries.firstOrNull { it.getName() == entry.category } ?: continue
            val entityType = BuiltInRegistries.ENTITY_TYPE.getOptional(entry.entityTypeId).orElse(null) ?: continue
            builder.addSpawn(
                category,
                MobSpawnSettings.SpawnerData(entityType, entry.weight, entry.minCount, entry.maxCount),
            )
            if (category == MobCategory.CREATURE) {
                hasCreature = true
            }
        }

        if (hasCreature && (baseBiome == null || spec.replaceBaseMobSpawns || baseBiome.mobSettings.creatureProbability <= 0f)) {
            builder.creatureGenerationProbability(0.1f)
        }

        return builder.build()
    }

    private fun presetFeatureKeys(preset: BiomeVegetationPreset): List<ResourceKey<PlacedFeature>> = when (preset) {
        BiomeVegetationPreset.INHERIT, BiomeVegetationPreset.NONE -> emptyList()
        BiomeVegetationPreset.OAK_FOREST -> listOf(
            VegetationPlacements.TREES_BIRCH_AND_OAK,
            VegetationPlacements.FLOWER_DEFAULT,
            VegetationPlacements.PATCH_GRASS_FOREST,
        )
        BiomeVegetationPreset.BIRCH_FOREST -> listOf(
            VegetationPlacements.TREES_BIRCH,
            VegetationPlacements.FLOWER_DEFAULT,
            VegetationPlacements.PATCH_GRASS_FOREST,
        )
        BiomeVegetationPreset.SPRUCE_TAIGA -> listOf(
            VegetationPlacements.TREES_TAIGA,
            VegetationPlacements.PATCH_GRASS_TAIGA,
            VegetationPlacements.PATCH_BERRY_COMMON,
        )
        BiomeVegetationPreset.CHERRY_GROVE -> listOf(
            VegetationPlacements.TREES_CHERRY,
            VegetationPlacements.FLOWER_CHERRY,
            VegetationPlacements.PATCH_GRASS_PLAIN,
        )
        BiomeVegetationPreset.JUNGLE -> listOf(
            VegetationPlacements.TREES_JUNGLE,
            VegetationPlacements.PATCH_GRASS_JUNGLE,
            VegetationPlacements.BAMBOO_LIGHT,
        )
        BiomeVegetationPreset.FLOWER_MEADOW -> listOf(
            VegetationPlacements.FLOWER_MEADOW,
            VegetationPlacements.TREES_MEADOW,
            VegetationPlacements.PATCH_GRASS_PLAIN,
        )
        BiomeVegetationPreset.MUSHROOM_ISLAND -> listOf(
            VegetationPlacements.MUSHROOM_ISLAND_VEGETATION,
            VegetationPlacements.BROWN_MUSHROOM_NORMAL,
            VegetationPlacements.RED_MUSHROOM_NORMAL,
        )
        BiomeVegetationPreset.AMETHYST_CRYSTALS -> listOf(
            CavePlacements.AMETHYST_GEODE,
            VegetationPlacements.PATCH_GRASS_PLAIN,
        )
        BiomeVegetationPreset.BAMBOO -> listOf(
            VegetationPlacements.BAMBOO,
            VegetationPlacements.TREES_JUNGLE,
            VegetationPlacements.PATCH_GRASS_JUNGLE,
        )
        BiomeVegetationPreset.SWAMP_REEDS -> listOf(
            VegetationPlacements.TREES_SWAMP,
            VegetationPlacements.PATCH_SUGAR_CANE_SWAMP,
            VegetationPlacements.FLOWER_SWAMP,
            VegetationPlacements.PATCH_WATERLILY,
        )
        BiomeVegetationPreset.DESERT_CACTUS -> listOf(
            VegetationPlacements.PATCH_CACTUS_DESERT,
            VegetationPlacements.PATCH_DEAD_BUSH_2,
        )
        BiomeVegetationPreset.CRIMSON_FUNGUS -> listOf(
            NetherPlacements.CRIMSON_FOREST_VEGETATION,
            NetherPlacements.PATCH_CRIMSON_ROOTS,
        )
        BiomeVegetationPreset.WARPED_FUNGUS -> listOf(
            NetherPlacements.WARPED_FOREST_VEGETATION,
        )
    }

    private fun mapTemperatureModifier(modifier: BiomeTemperatureModifier): Biome.TemperatureModifier = when (modifier) {
        BiomeTemperatureModifier.NONE -> Biome.TemperatureModifier.NONE
        BiomeTemperatureModifier.FROZEN -> Biome.TemperatureModifier.FROZEN
    }

    private fun mapGrassModifier(modifier: BiomeGrassColorModifier): BiomeSpecialEffects.GrassColorModifier = when (modifier) {
        BiomeGrassColorModifier.NONE -> BiomeSpecialEffects.GrassColorModifier.NONE
        BiomeGrassColorModifier.DARK_FOREST -> BiomeSpecialEffects.GrassColorModifier.DARK_FOREST
        BiomeGrassColorModifier.SWAMP -> BiomeSpecialEffects.GrassColorModifier.SWAMP
    }
}
