package cn.xm1221.ideawork.api.biome

import cn.xm1221.ideawork.IdeaWork
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.StringTag
import net.minecraft.nbt.Tag
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

enum class BiomeTemperatureModifier {
    NONE,
    FROZEN,
}

enum class BiomeGrassColorModifier {
    NONE,
    DARK_FOREST,
    SWAMP,
}

enum class BiomeVegetationPreset {
    INHERIT,
    NONE,
    OAK_FOREST,
    BIRCH_FOREST,
    SPRUCE_TAIGA,
    CHERRY_GROVE,
    JUNGLE,
    FLOWER_MEADOW,
    MUSHROOM_ISLAND,
    AMETHYST_CRYSTALS,
    BAMBOO,
    SWAMP_REEDS,
    DESERT_CACTUS,
    CRIMSON_FUNGUS,
    WARPED_FUNGUS,
}

data class AmbientParticleSpec(
    val particleTypeId: ResourceLocation,
    val probability: Float,
) {
    init {
        require(probability.isFinite() && probability in 0.0f..1.0f) {
            "ambientParticle probability must be in [0.0, 1.0], got $probability"
        }
    }

    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("particleTypeId", particleTypeId.toString())
        addProperty("probability", probability)
    }

    fun toTag(): CompoundTag = CompoundTag().apply {
        putString("particleTypeId", particleTypeId.toString())
        putFloat("probability", probability)
    }

    fun writeToBuf(buf: FriendlyByteBuf) {
        buf.writeResourceLocation(particleTypeId)
        buf.writeFloat(probability)
    }

    companion object {
        @JvmStatic
        fun fromJson(obj: JsonObject): AmbientParticleSpec {
            val id = ResourceLocation.tryParse(obj.get("particleTypeId")?.asString ?: "")
                ?: throw IllegalArgumentException("Invalid ambientParticle.particleTypeId")
            val prob = obj.get("probability")?.asFloat
                ?: throw IllegalArgumentException("Missing ambientParticle.probability")
            return AmbientParticleSpec(id, prob)
        }

        @JvmStatic
        fun fromTag(tag: CompoundTag): AmbientParticleSpec? {
            val id = ResourceLocation.tryParse(tag.getString("particleTypeId")) ?: return null
            if (!tag.contains("probability")) return null
            val prob = tag.getFloat("probability")
            if (!prob.isFinite() || prob !in 0.0f..1.0f) return null
            return AmbientParticleSpec(id, prob)
        }

        @JvmStatic
        fun readFromBuf(buf: FriendlyByteBuf): AmbientParticleSpec =
            AmbientParticleSpec(buf.readResourceLocation(), buf.readFloat())
    }
}

data class MobSpawnEntry(
    val entityTypeId: ResourceLocation,
    val category: String,
    val weight: Int,
    val minCount: Int,
    val maxCount: Int,
) {
    init {
        require(category in VALID_CATEGORIES) {
            "Invalid MobSpawnEntry category '$category'; expected one of $VALID_CATEGORIES"
        }
        require(weight > 0) { "MobSpawnEntry weight must be > 0, got $weight" }
        require(minCount >= 1) { "MobSpawnEntry minCount must be >= 1, got $minCount" }
        require(maxCount >= minCount) { "MobSpawnEntry maxCount ($maxCount) must be >= minCount ($minCount)" }
    }

    fun canonicalKey(): String = "$entityTypeId|$category|$weight|$minCount|$maxCount"

    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("entityTypeId", entityTypeId.toString())
        addProperty("category", category)
        addProperty("weight", weight)
        addProperty("minCount", minCount)
        addProperty("maxCount", maxCount)
    }

    fun toTag(): CompoundTag = CompoundTag().apply {
        putString("entityTypeId", entityTypeId.toString())
        putString("category", category)
        putInt("weight", weight)
        putInt("minCount", minCount)
        putInt("maxCount", maxCount)
    }

    fun writeToBuf(buf: FriendlyByteBuf) {
        buf.writeResourceLocation(entityTypeId)
        buf.writeUtf(category, 64)
        buf.writeVarInt(weight)
        buf.writeVarInt(minCount)
        buf.writeVarInt(maxCount)
    }

    companion object {
        val VALID_CATEGORIES: Set<String> = setOf(
            "monster",
            "creature",
            "ambient",
            "axolotls",
            "underground_water_creature",
            "water_creature",
            "water_ambient",
            "misc",
        )

        @JvmStatic
        fun fromJson(obj: JsonObject): MobSpawnEntry {
            val id = ResourceLocation.tryParse(obj.get("entityTypeId")?.asString ?: "")
                ?: throw IllegalArgumentException("Invalid mobSpawn.entityTypeId")
            val category = obj.get("category")?.asString
                ?: throw IllegalArgumentException("Missing mobSpawn.category")
            val weight = obj.get("weight")?.asInt ?: throw IllegalArgumentException("Missing mobSpawn.weight")
            val minCount = obj.get("minCount")?.asInt ?: throw IllegalArgumentException("Missing mobSpawn.minCount")
            val maxCount = obj.get("maxCount")?.asInt ?: throw IllegalArgumentException("Missing mobSpawn.maxCount")
            return MobSpawnEntry(id, category, weight, minCount, maxCount)
        }

        @JvmStatic
        fun fromTag(tag: CompoundTag): MobSpawnEntry? {
            val id = ResourceLocation.tryParse(tag.getString("entityTypeId")) ?: return null
            val category = tag.getString("category")
            if (category !in VALID_CATEGORIES) return null
            val weight = tag.getInt("weight")
            val minCount = tag.getInt("minCount")
            val maxCount = tag.getInt("maxCount")
            if (weight <= 0 || minCount < 1 || maxCount < minCount) return null
            return MobSpawnEntry(id, category, weight, minCount, maxCount)
        }

        @JvmStatic
        fun readFromBuf(buf: FriendlyByteBuf): MobSpawnEntry = MobSpawnEntry(
            entityTypeId = buf.readResourceLocation(),
            category = buf.readUtf(64),
            weight = buf.readVarInt(),
            minCount = buf.readVarInt(),
            maxCount = buf.readVarInt(),
        )
    }
}

/**
 * Immutable specification for a runtime-registered dynamic [net.minecraft.world.level.biome.Biome].
 *
 * Content hashing ignores [preferredId] so structurally identical specifications always
 * deduplicate to the same [BiomeRecord].
 */
data class DynamicBiomeSpec(
    val namespace: String = IdeaWork.MOD_ID,
    val preferredId: ResourceLocation? = null,
    val skyColor: Int = DEFAULT_SKY_COLOR,
    val fogColor: Int = DEFAULT_FOG_COLOR,
    val waterColor: Int = DEFAULT_WATER_COLOR,
    val waterFogColor: Int = DEFAULT_WATER_FOG_COLOR,
    val grassColorOverride: Int? = null,
    val foliageColorOverride: Int? = null,
    val grassColorModifier: BiomeGrassColorModifier = BiomeGrassColorModifier.NONE,
    val temperature: Float = 0.8f,
    val downfall: Float = 0.4f,
    val hasPrecipitation: Boolean = true,
    val temperatureModifier: BiomeTemperatureModifier = BiomeTemperatureModifier.NONE,
    val ambientParticle: AmbientParticleSpec? = null,
    val ambientLoopSoundId: ResourceLocation? = null,
    val baseBiomeId: ResourceLocation? = null,
    val vegetationPreset: BiomeVegetationPreset = BiomeVegetationPreset.INHERIT,
    val extraPlacedFeatures: List<ResourceLocation> = emptyList(),
    val mobSpawns: List<MobSpawnEntry> = emptyList(),
    val replaceBaseMobSpawns: Boolean = false,
    val biomeTags: List<ResourceLocation> = DEFAULT_BIOME_TAGS,
) {
    val sanitizedSkyColor: Int get() = skyColor and 0xFFFFFF
    val sanitizedFogColor: Int get() = fogColor and 0xFFFFFF
    val sanitizedWaterColor: Int get() = waterColor and 0xFFFFFF
    val sanitizedWaterFogColor: Int get() = waterFogColor and 0xFFFFFF
    val sanitizedGrassOverride: Int? get() = grassColorOverride?.let { it and 0xFFFFFF }
    val sanitizedFoliageOverride: Int? get() = foliageColorOverride?.let { it and 0xFFFFFF }
    val clampedTemperature: Float get() = (if (temperature.isFinite()) temperature else 0.8f).coerceIn(-2.0f, 2.0f)
    val clampedDownfall: Float get() = (if (downfall.isFinite()) downfall else 0.4f).coerceIn(0.0f, 1.0f)

    init {
        require(ResourceLocation.tryBuild(namespace, "check") != null) {
            "Invalid biome namespace: '$namespace'"
        }
        require(extraPlacedFeatures.size <= MAX_EXTRA_FEATURES) {
            "Too many extraPlacedFeatures (${extraPlacedFeatures.size} > $MAX_EXTRA_FEATURES)"
        }
        require(mobSpawns.size <= MAX_MOB_SPAWNS) {
            "Too many mobSpawns (${mobSpawns.size} > $MAX_MOB_SPAWNS)"
        }
        require(biomeTags.size <= MAX_BIOME_TAGS) {
            "Too many biomeTags (${biomeTags.size} > $MAX_BIOME_TAGS)"
        }
    }

    /**
     * Deterministic 16-hex-char SHA-256 digest of all biome-defining properties (excluding [preferredId]).
     */
    fun canonicalHash(): String {
        val canonical = buildString(256) {
            append("ns=").append(namespace)
            append("|sky=").append(sanitizedSkyColor)
            append("|fog=").append(sanitizedFogColor)
            append("|water=").append(sanitizedWaterColor)
            append("|wFog=").append(sanitizedWaterFogColor)
            append("|grass=").append(sanitizedGrassOverride ?: -1)
            append("|foliage=").append(sanitizedFoliageOverride ?: -1)
            append("|grassMod=").append(grassColorModifier.name)
            append("|temp=").append(String.format(Locale.ROOT, "%.4f", clampedTemperature))
            append("|down=").append(String.format(Locale.ROOT, "%.4f", clampedDownfall))
            append("|precip=").append(hasPrecipitation)
            append("|tempMod=").append(temperatureModifier.name)
            append("|particle=").append(ambientParticle?.let { "${it.particleTypeId}:${String.format(Locale.ROOT, "%.6f", it.probability)}" } ?: "-")
            append("|sound=").append(ambientLoopSoundId?.toString() ?: "-")
            append("|base=").append(baseBiomeId?.toString() ?: "-")
            append("|veg=").append(vegetationPreset.name)
            append("|features=").append(extraPlacedFeatures.map { it.toString() }.distinct().sorted().joinToString(","))
            append("|mobs=").append(mobSpawns.map { it.canonicalKey() }.distinct().sorted().joinToString(","))
            append("|replaceMobs=").append(replaceBaseMobSpawns)
            append("|tags=").append(biomeTags.map { it.toString() }.distinct().sorted().joinToString(","))
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(StandardCharsets.UTF_8))
        return buildString(16) {
            for (i in 0 until 8) {
                val b = digest[i].toInt() and 0xFF
                append(HEX_CHARS[b ushr 4])
                append(HEX_CHARS[b and 0x0F])
            }
        }
    }

    fun derivedId(): ResourceLocation =
        preferredId ?: ResourceLocation(namespace, "dyn_biome_${canonicalHash()}")

    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("namespace", namespace)
        preferredId?.let { addProperty("preferredId", it.toString()) }
        addProperty("skyColor", sanitizedSkyColor)
        addProperty("fogColor", sanitizedFogColor)
        addProperty("waterColor", sanitizedWaterColor)
        addProperty("waterFogColor", sanitizedWaterFogColor)
        sanitizedGrassOverride?.let { addProperty("grassColorOverride", it) }
        sanitizedFoliageOverride?.let { addProperty("foliageColorOverride", it) }
        addProperty("grassColorModifier", grassColorModifier.name)
        addProperty("temperature", clampedTemperature)
        addProperty("downfall", clampedDownfall)
        addProperty("hasPrecipitation", hasPrecipitation)
        addProperty("temperatureModifier", temperatureModifier.name)
        ambientParticle?.let { add("ambientParticle", it.toJson()) }
        ambientLoopSoundId?.let { addProperty("ambientLoopSoundId", it.toString()) }
        baseBiomeId?.let { addProperty("baseBiomeId", it.toString()) }
        addProperty("vegetationPreset", vegetationPreset.name)
        add("extraPlacedFeatures", JsonArray().apply { extraPlacedFeatures.forEach { add(it.toString()) } })
        add("mobSpawns", JsonArray().apply { mobSpawns.forEach { add(it.toJson()) } })
        addProperty("replaceBaseMobSpawns", replaceBaseMobSpawns)
        add("biomeTags", JsonArray().apply { biomeTags.forEach { add(it.toString()) } })
    }

    fun toTag(): CompoundTag = CompoundTag().apply {
        putString("namespace", namespace)
        preferredId?.let { putString("preferredId", it.toString()) }
        putInt("skyColor", sanitizedSkyColor)
        putInt("fogColor", sanitizedFogColor)
        putInt("waterColor", sanitizedWaterColor)
        putInt("waterFogColor", sanitizedWaterFogColor)
        sanitizedGrassOverride?.let { putInt("grassColorOverride", it) }
        sanitizedFoliageOverride?.let { putInt("foliageColorOverride", it) }
        putString("grassColorModifier", grassColorModifier.name)
        putFloat("temperature", clampedTemperature)
        putFloat("downfall", clampedDownfall)
        putBoolean("hasPrecipitation", hasPrecipitation)
        putString("temperatureModifier", temperatureModifier.name)
        ambientParticle?.let { put("ambientParticle", it.toTag()) }
        ambientLoopSoundId?.let { putString("ambientLoopSoundId", it.toString()) }
        baseBiomeId?.let { putString("baseBiomeId", it.toString()) }
        putString("vegetationPreset", vegetationPreset.name)
        put("extraPlacedFeatures", ListTag().apply { extraPlacedFeatures.forEach { add(StringTag.valueOf(it.toString())) } })
        put("mobSpawns", ListTag().apply { mobSpawns.forEach { add(it.toTag()) } })
        putBoolean("replaceBaseMobSpawns", replaceBaseMobSpawns)
        put("biomeTags", ListTag().apply { biomeTags.forEach { add(StringTag.valueOf(it.toString())) } })
    }

    fun writeToBuf(buf: FriendlyByteBuf) {
        buf.writeUtf(namespace, 64)
        buf.writeBoolean(preferredId != null)
        preferredId?.let { buf.writeResourceLocation(it) }
        buf.writeInt(sanitizedSkyColor)
        buf.writeInt(sanitizedFogColor)
        buf.writeInt(sanitizedWaterColor)
        buf.writeInt(sanitizedWaterFogColor)
        buf.writeBoolean(sanitizedGrassOverride != null)
        sanitizedGrassOverride?.let { buf.writeInt(it) }
        buf.writeBoolean(sanitizedFoliageOverride != null)
        sanitizedFoliageOverride?.let { buf.writeInt(it) }
        buf.writeEnum(grassColorModifier)
        buf.writeFloat(clampedTemperature)
        buf.writeFloat(clampedDownfall)
        buf.writeBoolean(hasPrecipitation)
        buf.writeEnum(temperatureModifier)
        buf.writeBoolean(ambientParticle != null)
        ambientParticle?.writeToBuf(buf)
        buf.writeBoolean(ambientLoopSoundId != null)
        ambientLoopSoundId?.let { buf.writeResourceLocation(it) }
        buf.writeBoolean(baseBiomeId != null)
        baseBiomeId?.let { buf.writeResourceLocation(it) }
        buf.writeEnum(vegetationPreset)
        buf.writeVarInt(extraPlacedFeatures.size)
        extraPlacedFeatures.forEach { buf.writeResourceLocation(it) }
        buf.writeVarInt(mobSpawns.size)
        mobSpawns.forEach { it.writeToBuf(buf) }
        buf.writeBoolean(replaceBaseMobSpawns)
        buf.writeVarInt(biomeTags.size)
        biomeTags.forEach { buf.writeResourceLocation(it) }
    }

    class Builder {
        private var namespace: String = IdeaWork.MOD_ID
        private var preferredId: ResourceLocation? = null
        private var skyColor: Int = DEFAULT_SKY_COLOR
        private var fogColor: Int = DEFAULT_FOG_COLOR
        private var waterColor: Int = DEFAULT_WATER_COLOR
        private var waterFogColor: Int = DEFAULT_WATER_FOG_COLOR
        private var grassColorOverride: Int? = null
        private var foliageColorOverride: Int? = null
        private var grassColorModifier: BiomeGrassColorModifier = BiomeGrassColorModifier.NONE
        private var temperature: Float = 0.8f
        private var downfall: Float = 0.4f
        private var hasPrecipitation: Boolean = true
        private var temperatureModifier: BiomeTemperatureModifier = BiomeTemperatureModifier.NONE
        private var ambientParticle: AmbientParticleSpec? = null
        private var ambientLoopSoundId: ResourceLocation? = null
        private var baseBiomeId: ResourceLocation? = null
        private var vegetationPreset: BiomeVegetationPreset = BiomeVegetationPreset.INHERIT
        private val extraPlacedFeatures = ArrayList<ResourceLocation>()
        private val mobSpawns = ArrayList<MobSpawnEntry>()
        private var replaceBaseMobSpawns: Boolean = false
        private val biomeTags = ArrayList(DEFAULT_BIOME_TAGS)

        fun namespace(namespace: String) = apply { this.namespace = namespace }
        fun preferredId(id: ResourceLocation?) = apply { this.preferredId = id }
        fun skyColor(rgb: Int) = apply { this.skyColor = rgb and 0xFFFFFF }
        fun fogColor(rgb: Int) = apply { this.fogColor = rgb and 0xFFFFFF }
        fun waterColor(rgb: Int) = apply { this.waterColor = rgb and 0xFFFFFF }
        fun waterFogColor(rgb: Int) = apply { this.waterFogColor = rgb and 0xFFFFFF }
        fun grassColorOverride(rgb: Int?) = apply { this.grassColorOverride = rgb?.let { it and 0xFFFFFF } }
        fun foliageColorOverride(rgb: Int?) = apply { this.foliageColorOverride = rgb?.let { it and 0xFFFFFF } }
        fun grassColorModifier(modifier: BiomeGrassColorModifier) = apply { this.grassColorModifier = modifier }
        fun temperature(value: Float) = apply { this.temperature = value }
        fun downfall(value: Float) = apply { this.downfall = value }
        fun hasPrecipitation(value: Boolean) = apply { this.hasPrecipitation = value }
        fun temperatureModifier(modifier: BiomeTemperatureModifier) = apply { this.temperatureModifier = modifier }
        fun ambientParticle(spec: AmbientParticleSpec?) = apply { this.ambientParticle = spec }
        fun ambientLoopSoundId(id: ResourceLocation?) = apply { this.ambientLoopSoundId = id }
        fun baseBiomeId(id: ResourceLocation?) = apply { this.baseBiomeId = id }
        fun vegetationPreset(preset: BiomeVegetationPreset) = apply { this.vegetationPreset = preset }
        fun addPlacedFeature(id: ResourceLocation) = apply { this.extraPlacedFeatures.add(id) }
        fun extraPlacedFeatures(ids: Collection<ResourceLocation>) = apply {
            this.extraPlacedFeatures.clear()
            this.extraPlacedFeatures.addAll(ids)
        }
        fun addMobSpawn(entry: MobSpawnEntry) = apply { this.mobSpawns.add(entry) }
        fun mobSpawns(entries: Collection<MobSpawnEntry>) = apply {
            this.mobSpawns.clear()
            this.mobSpawns.addAll(entries)
        }
        fun replaceBaseMobSpawns(replace: Boolean) = apply { this.replaceBaseMobSpawns = replace }
        fun biomeTags(tags: Collection<ResourceLocation>) = apply {
            this.biomeTags.clear()
            this.biomeTags.addAll(tags)
        }

        fun build(): DynamicBiomeSpec = DynamicBiomeSpec(
            namespace = namespace,
            preferredId = preferredId,
            skyColor = skyColor,
            fogColor = fogColor,
            waterColor = waterColor,
            waterFogColor = waterFogColor,
            grassColorOverride = grassColorOverride,
            foliageColorOverride = foliageColorOverride,
            grassColorModifier = grassColorModifier,
            temperature = temperature,
            downfall = downfall,
            hasPrecipitation = hasPrecipitation,
            temperatureModifier = temperatureModifier,
            ambientParticle = ambientParticle,
            ambientLoopSoundId = ambientLoopSoundId,
            baseBiomeId = baseBiomeId,
            vegetationPreset = vegetationPreset,
            extraPlacedFeatures = extraPlacedFeatures.toList(),
            mobSpawns = mobSpawns.toList(),
            replaceBaseMobSpawns = replaceBaseMobSpawns,
            biomeTags = biomeTags.toList(),
        )
    }

    companion object {
        const val DEFAULT_SKY_COLOR = 0x78A7FF
        const val DEFAULT_FOG_COLOR = 0xC0D8FF
        const val DEFAULT_WATER_COLOR = 0x3F76E4
        const val DEFAULT_WATER_FOG_COLOR = 0x050533
        const val MAX_EXTRA_FEATURES = 32
        const val MAX_MOB_SPAWNS = 32
        const val MAX_BIOME_TAGS = 32
        val DEFAULT_BIOME_TAGS: List<ResourceLocation> = listOf(ResourceLocation("minecraft", "is_overworld"))
        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        @JvmStatic
        fun builder(): Builder = Builder()

        @JvmStatic
        fun fromJson(obj: JsonObject): DynamicBiomeSpec {
            val namespace = obj.get("namespace")?.asString ?: IdeaWork.MOD_ID
            val preferredId = obj.get("preferredId")?.takeIf { !it.isJsonNull }?.asString?.let {
                ResourceLocation.tryParse(it) ?: throw IllegalArgumentException("Invalid preferredId '$it'")
            }
            val skyColor = obj.get("skyColor")?.asInt ?: DEFAULT_SKY_COLOR
            val fogColor = obj.get("fogColor")?.asInt ?: DEFAULT_FOG_COLOR
            val waterColor = obj.get("waterColor")?.asInt ?: DEFAULT_WATER_COLOR
            val waterFogColor = obj.get("waterFogColor")?.asInt ?: DEFAULT_WATER_FOG_COLOR
            val grassColorOverride = obj.get("grassColorOverride")?.takeIf { !it.isJsonNull }?.asInt
            val foliageColorOverride = obj.get("foliageColorOverride")?.takeIf { !it.isJsonNull }?.asInt
            val grassModName = obj.get("grassColorModifier")?.asString ?: BiomeGrassColorModifier.NONE.name
            val grassMod = BiomeGrassColorModifier.entries.firstOrNull { it.name == grassModName }
                ?: throw IllegalArgumentException("Unknown grassColorModifier '$grassModName'")
            val temperature = obj.get("temperature")?.asFloat ?: 0.8f
            val downfall = obj.get("downfall")?.asFloat ?: 0.4f
            val hasPrecipitation = obj.get("hasPrecipitation")?.asBoolean ?: true
            val tempModName = obj.get("temperatureModifier")?.asString ?: BiomeTemperatureModifier.NONE.name
            val tempMod = BiomeTemperatureModifier.entries.firstOrNull { it.name == tempModName }
                ?: throw IllegalArgumentException("Unknown temperatureModifier '$tempModName'")
            val ambientParticle = obj.get("ambientParticle")?.takeIf { it.isJsonObject }?.asJsonObject?.let {
                AmbientParticleSpec.fromJson(it)
            }
            val ambientLoopSoundId = obj.get("ambientLoopSoundId")?.takeIf { !it.isJsonNull }?.asString?.let {
                ResourceLocation.tryParse(it) ?: throw IllegalArgumentException("Invalid ambientLoopSoundId '$it'")
            }
            val baseBiomeId = obj.get("baseBiomeId")?.takeIf { !it.isJsonNull }?.asString?.let {
                ResourceLocation.tryParse(it) ?: throw IllegalArgumentException("Invalid baseBiomeId '$it'")
            }
            val vegName = obj.get("vegetationPreset")?.asString ?: BiomeVegetationPreset.INHERIT.name
            val vegPreset = BiomeVegetationPreset.entries.firstOrNull { it.name == vegName }
                ?: throw IllegalArgumentException("Unknown vegetationPreset '$vegName'")
            val extraFeatures = obj.getAsJsonArray("extraPlacedFeatures")?.map { elem ->
                ResourceLocation.tryParse(elem.asString)
                    ?: throw IllegalArgumentException("Invalid extraPlacedFeature '${elem.asString}'")
            } ?: emptyList()
            val mobSpawns = obj.getAsJsonArray("mobSpawns")?.map { elem ->
                if (!elem.isJsonObject) throw IllegalArgumentException("mobSpawns entry must be a JSON object")
                MobSpawnEntry.fromJson(elem.asJsonObject)
            } ?: emptyList()
            val replaceBaseMobSpawns = obj.get("replaceBaseMobSpawns")?.asBoolean ?: false
            val biomeTags = obj.getAsJsonArray("biomeTags")?.map { elem ->
                ResourceLocation.tryParse(elem.asString)
                    ?: throw IllegalArgumentException("Invalid biomeTag '${elem.asString}'")
            } ?: DEFAULT_BIOME_TAGS

            return DynamicBiomeSpec(
                namespace = namespace,
                preferredId = preferredId,
                skyColor = skyColor,
                fogColor = fogColor,
                waterColor = waterColor,
                waterFogColor = waterFogColor,
                grassColorOverride = grassColorOverride,
                foliageColorOverride = foliageColorOverride,
                grassColorModifier = grassMod,
                temperature = temperature,
                downfall = downfall,
                hasPrecipitation = hasPrecipitation,
                temperatureModifier = tempMod,
                ambientParticle = ambientParticle,
                ambientLoopSoundId = ambientLoopSoundId,
                baseBiomeId = baseBiomeId,
                vegetationPreset = vegPreset,
                extraPlacedFeatures = extraFeatures,
                mobSpawns = mobSpawns,
                replaceBaseMobSpawns = replaceBaseMobSpawns,
                biomeTags = biomeTags,
            )
        }

        @JvmStatic
        fun fromTag(tag: CompoundTag): DynamicBiomeSpec? {
            val namespace = if (tag.contains("namespace", Tag.TAG_STRING.toInt())) {
                tag.getString("namespace")
            } else {
                IdeaWork.MOD_ID
            }
            if (ResourceLocation.tryBuild(namespace, "check") == null) return null
            val preferredId = if (tag.contains("preferredId", Tag.TAG_STRING.toInt())) {
                ResourceLocation.tryParse(tag.getString("preferredId")) ?: return null
            } else {
                null
            }
            val skyColor = if (tag.contains("skyColor")) tag.getInt("skyColor") else DEFAULT_SKY_COLOR
            val fogColor = if (tag.contains("fogColor")) tag.getInt("fogColor") else DEFAULT_FOG_COLOR
            val waterColor = if (tag.contains("waterColor")) tag.getInt("waterColor") else DEFAULT_WATER_COLOR
            val waterFogColor = if (tag.contains("waterFogColor")) tag.getInt("waterFogColor") else DEFAULT_WATER_FOG_COLOR
            val grassColorOverride = if (tag.contains("grassColorOverride")) tag.getInt("grassColorOverride") else null
            val foliageColorOverride = if (tag.contains("foliageColorOverride")) tag.getInt("foliageColorOverride") else null
            val grassMod = if (tag.contains("grassColorModifier", Tag.TAG_STRING.toInt())) {
                BiomeGrassColorModifier.entries.firstOrNull { it.name == tag.getString("grassColorModifier") } ?: return null
            } else {
                BiomeGrassColorModifier.NONE
            }
            val temperature = if (tag.contains("temperature")) tag.getFloat("temperature") else 0.8f
            val downfall = if (tag.contains("downfall")) tag.getFloat("downfall") else 0.4f
            val hasPrecipitation = if (tag.contains("hasPrecipitation")) tag.getBoolean("hasPrecipitation") else true
            val tempMod = if (tag.contains("temperatureModifier", Tag.TAG_STRING.toInt())) {
                BiomeTemperatureModifier.entries.firstOrNull { it.name == tag.getString("temperatureModifier") } ?: return null
            } else {
                BiomeTemperatureModifier.NONE
            }
            val ambientParticle = if (tag.contains("ambientParticle", Tag.TAG_COMPOUND.toInt())) {
                AmbientParticleSpec.fromTag(tag.getCompound("ambientParticle")) ?: return null
            } else {
                null
            }
            val ambientLoopSoundId = if (tag.contains("ambientLoopSoundId", Tag.TAG_STRING.toInt())) {
                ResourceLocation.tryParse(tag.getString("ambientLoopSoundId")) ?: return null
            } else {
                null
            }
            val baseBiomeId = if (tag.contains("baseBiomeId", Tag.TAG_STRING.toInt())) {
                ResourceLocation.tryParse(tag.getString("baseBiomeId")) ?: return null
            } else {
                null
            }
            val vegPreset = if (tag.contains("vegetationPreset", Tag.TAG_STRING.toInt())) {
                BiomeVegetationPreset.entries.firstOrNull { it.name == tag.getString("vegetationPreset") } ?: return null
            } else {
                BiomeVegetationPreset.INHERIT
            }
            val extraFeatures = if (tag.contains("extraPlacedFeatures", Tag.TAG_LIST.toInt())) {
                val list = tag.getList("extraPlacedFeatures", Tag.TAG_STRING.toInt())
                (0 until list.size).mapNotNull { ResourceLocation.tryParse(list.getString(it)) }
            } else {
                emptyList()
            }
            val mobSpawns = if (tag.contains("mobSpawns", Tag.TAG_LIST.toInt())) {
                val list = tag.getList("mobSpawns", Tag.TAG_COMPOUND.toInt())
                (0 until list.size).map { MobSpawnEntry.fromTag(list.getCompound(it)) ?: return null }
            } else {
                emptyList()
            }
            val replaceBaseMobSpawns = tag.getBoolean("replaceBaseMobSpawns")
            val biomeTags = if (tag.contains("biomeTags", Tag.TAG_LIST.toInt())) {
                val list = tag.getList("biomeTags", Tag.TAG_STRING.toInt())
                (0 until list.size).mapNotNull { ResourceLocation.tryParse(list.getString(it)) }
            } else {
                DEFAULT_BIOME_TAGS
            }

            return runCatching {
                DynamicBiomeSpec(
                    namespace = namespace,
                    preferredId = preferredId,
                    skyColor = skyColor,
                    fogColor = fogColor,
                    waterColor = waterColor,
                    waterFogColor = waterFogColor,
                    grassColorOverride = grassColorOverride,
                    foliageColorOverride = foliageColorOverride,
                    grassColorModifier = grassMod,
                    temperature = temperature,
                    downfall = downfall,
                    hasPrecipitation = hasPrecipitation,
                    temperatureModifier = tempMod,
                    ambientParticle = ambientParticle,
                    ambientLoopSoundId = ambientLoopSoundId,
                    baseBiomeId = baseBiomeId,
                    vegetationPreset = vegPreset,
                    extraPlacedFeatures = extraFeatures,
                    mobSpawns = mobSpawns,
                    replaceBaseMobSpawns = replaceBaseMobSpawns,
                    biomeTags = biomeTags,
                )
            }.getOrNull()
        }

        @JvmStatic
        fun readFromBuf(buf: FriendlyByteBuf): DynamicBiomeSpec {
            val namespace = buf.readUtf(64)
            val preferredId = if (buf.readBoolean()) buf.readResourceLocation() else null
            val skyColor = buf.readInt()
            val fogColor = buf.readInt()
            val waterColor = buf.readInt()
            val waterFogColor = buf.readInt()
            val grassColorOverride = if (buf.readBoolean()) buf.readInt() else null
            val foliageColorOverride = if (buf.readBoolean()) buf.readInt() else null
            val grassMod = buf.readEnum(BiomeGrassColorModifier::class.java)
            val temperature = buf.readFloat()
            val downfall = buf.readFloat()
            val hasPrecipitation = buf.readBoolean()
            val tempMod = buf.readEnum(BiomeTemperatureModifier::class.java)
            val ambientParticle = if (buf.readBoolean()) AmbientParticleSpec.readFromBuf(buf) else null
            val ambientLoopSoundId = if (buf.readBoolean()) buf.readResourceLocation() else null
            val baseBiomeId = if (buf.readBoolean()) buf.readResourceLocation() else null
            val vegPreset = buf.readEnum(BiomeVegetationPreset::class.java)
            val featureCount = buf.readVarInt().coerceIn(0, MAX_EXTRA_FEATURES)
            val extraFeatures = ArrayList<ResourceLocation>(featureCount)
            repeat(featureCount) { extraFeatures.add(buf.readResourceLocation()) }
            val mobCount = buf.readVarInt().coerceIn(0, MAX_MOB_SPAWNS)
            val mobSpawns = ArrayList<MobSpawnEntry>(mobCount)
            repeat(mobCount) { mobSpawns.add(MobSpawnEntry.readFromBuf(buf)) }
            val replaceBaseMobSpawns = buf.readBoolean()
            val tagCount = buf.readVarInt().coerceIn(0, MAX_BIOME_TAGS)
            val biomeTags = ArrayList<ResourceLocation>(tagCount)
            repeat(tagCount) { biomeTags.add(buf.readResourceLocation()) }
            return DynamicBiomeSpec(
                namespace = namespace,
                preferredId = preferredId,
                skyColor = skyColor,
                fogColor = fogColor,
                waterColor = waterColor,
                waterFogColor = waterFogColor,
                grassColorOverride = grassColorOverride,
                foliageColorOverride = foliageColorOverride,
                grassColorModifier = grassMod,
                temperature = temperature,
                downfall = downfall,
                hasPrecipitation = hasPrecipitation,
                temperatureModifier = tempMod,
                ambientParticle = ambientParticle,
                ambientLoopSoundId = ambientLoopSoundId,
                baseBiomeId = baseBiomeId,
                vegetationPreset = vegPreset,
                extraPlacedFeatures = extraFeatures,
                mobSpawns = mobSpawns,
                replaceBaseMobSpawns = replaceBaseMobSpawns,
                biomeTags = biomeTags,
            )
        }
    }
}
