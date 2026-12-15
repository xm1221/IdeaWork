package cn.xm1221.ideawork.dimension.runtime

import cn.xm1221.ideawork.api.dimension.DimensionPreset
import net.minecraft.core.HolderSet
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.biome.Biomes
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.dimension.BuiltinDimensionTypes
import net.minecraft.world.level.dimension.LevelStem
import net.minecraft.world.level.levelgen.FlatLevelSource
import net.minecraft.world.level.levelgen.flat.FlatLayerInfo
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings
import net.minecraft.world.level.levelgen.structure.StructureSet
import java.util.Optional

/**
 * Constructs fresh [LevelStem] instances for IdeaWork's built-in [DimensionPreset]s.
 *
 * Every call returns a brand-new [LevelStem] instance so `MappedRegistry`'s identity-based
 * `byValue` / `toId` tables never collide with `minecraft:overworld`, `the_nether`, or `the_end`.
 */
internal object DimensionStemFactory {
    @JvmStatic
    fun createStem(server: MinecraftServer, presetName: String): LevelStem {
        val preset = DimensionPreset.parseOrNull(presetName)
            ?: throw IllegalArgumentException("Unknown IdeaWork dimension preset '$presetName'")
        return createStem(server, preset)
    }

    @JvmStatic
    fun createStem(server: MinecraftServer, preset: DimensionPreset): LevelStem =
        when (preset) {
            DimensionPreset.OVERWORLD_LIKE -> cloneBuiltinStem(server, LevelStem.OVERWORLD)
            DimensionPreset.NETHER_LIKE -> cloneBuiltinStem(server, LevelStem.NETHER)
            DimensionPreset.END_LIKE -> cloneBuiltinStem(server, LevelStem.END)
            DimensionPreset.FLAT -> createFlatStem(
                server = server,
                biomeKey = Biomes.PLAINS,
                layers = listOf(
                    FlatLayerInfo(1, Blocks.BEDROCK),
                    FlatLayerInfo(2, Blocks.DIRT),
                    FlatLayerInfo(1, Blocks.GRASS_BLOCK),
                ),
            )
            DimensionPreset.VOID -> createFlatStem(
                server = server,
                biomeKey = Biomes.THE_VOID,
                layers = listOf(
                    FlatLayerInfo(1, Blocks.AIR),
                ),
            )
        }

    private fun cloneBuiltinStem(server: MinecraftServer, key: ResourceKey<LevelStem>): LevelStem {
        val registry = server.registryAccess().registryOrThrow(Registries.LEVEL_STEM)
        val base = registry.get(key)
            ?: throw IllegalStateException("Builtin LevelStem '${key.location()}' is missing from server registries")
        return LevelStem(base.type(), base.generator())
    }

    private fun createFlatStem(
        server: MinecraftServer,
        biomeKey: ResourceKey<net.minecraft.world.level.biome.Biome>,
        layers: List<FlatLayerInfo>,
    ): LevelStem {
        val access = server.registryAccess()
        val dimensionTypes = access.registryOrThrow(Registries.DIMENSION_TYPE)
        val typeHolder = dimensionTypes.getHolder(BuiltinDimensionTypes.OVERWORLD)
            .orElseThrow { IllegalStateException("Builtin DimensionType minecraft:overworld is missing") }

        val biomes = access.registryOrThrow(Registries.BIOME)
        val biomeHolder: net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> =
            biomes.getHolder(biomeKey)
                .map { it as net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> }
                .orElseGet { FlatLevelGeneratorSettings.getDefaultBiome(biomes.asLookup()) }

        val emptyStructures = Optional.of<HolderSet<StructureSet>>(HolderSet.direct(emptyList()))
        val settings = FlatLevelGeneratorSettings(emptyStructures, biomeHolder, emptyList())
            .withBiomeAndLayers(layers, emptyStructures, biomeHolder)

        return LevelStem(typeHolder, FlatLevelSource(settings))
    }
}
