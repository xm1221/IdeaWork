package cn.xm1221.ideawork.biome

import cn.xm1221.ideawork.api.biome.AmbientParticleSpec
import cn.xm1221.ideawork.api.biome.BiomeGrassColorModifier
import cn.xm1221.ideawork.api.biome.BiomeTemperatureModifier
import cn.xm1221.ideawork.api.biome.BiomeVegetationPreset
import cn.xm1221.ideawork.api.biome.DynamicBiomeSpec
import cn.xm1221.ideawork.api.biome.MobSpawnEntry
import cn.xm1221.ideawork.biome.runtime.BiomeManifestException
import cn.xm1221.ideawork.biome.runtime.BiomeManifestRepository
import cn.xm1221.ideawork.biome.runtime.PersistedBiomeRecord
import cn.xm1221.ideawork.protocol.BiomeSyncEntry
import cn.xm1221.ideawork.protocol.BiomeSyncPacket
import cn.xm1221.ideawork.protocol.Capability
import cn.xm1221.ideawork.protocol.ProtocolNegotiation
import io.netty.buffer.Unpooled
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class DynamicBiomeTest {
    @Test
    fun `dynamic biome spec round-trips json, nbt, and friendly byte buf`() {
        val spec = DynamicBiomeSpec.builder()
            .preferredId(ResourceLocation("ideawork", "crystal_meadow"))
            .skyColor(0x99CCFF)
            .fogColor(0xDDEEAA)
            .waterColor(0x2288AA)
            .waterFogColor(0x114455)
            .grassColorOverride(0xFF88CC)
            .foliageColorOverride(0xEE77BB)
            .grassColorModifier(BiomeGrassColorModifier.DARK_FOREST)
            .temperature(0.65f)
            .downfall(0.75f)
            .hasPrecipitation(true)
            .temperatureModifier(BiomeTemperatureModifier.FROZEN)
            .ambientParticle(AmbientParticleSpec(ResourceLocation("minecraft", "cherry_leaves"), 0.02f))
            .ambientLoopSoundId(ResourceLocation("minecraft", "ambient.crimson_forest.loop"))
            .baseBiomeId(ResourceLocation("minecraft", "cherry_grove"))
            .vegetationPreset(BiomeVegetationPreset.CHERRY_GROVE)
            .addPlacedFeature(ResourceLocation("minecraft", "amethyst_geode"))
            .addMobSpawn(MobSpawnEntry(ResourceLocation("minecraft", "bee"), "creature", 10, 2, 4))
            .replaceBaseMobSpawns(true)
            .biomeTags(listOf(ResourceLocation("minecraft", "is_overworld"), ResourceLocation("minecraft", "is_forest")))
            .build()

        val fromJson = DynamicBiomeSpec.fromJson(spec.toJson())
        assertEquals(spec, fromJson)

        val fromTag = DynamicBiomeSpec.fromTag(spec.toTag())
        assertNotNull(fromTag)
        assertEquals(spec, fromTag)

        val buf = FriendlyByteBuf(Unpooled.buffer())
        try {
            spec.writeToBuf(buf)
            assertEquals(spec, DynamicBiomeSpec.readFromBuf(buf))
        } finally {
            buf.release()
        }
    }

    @Test
    fun `canonical hash ignores preferredId and collection ordering while separating distinct specs`() {
        val base = DynamicBiomeSpec.builder()
            .skyColor(0x4488FF)
            .fogColor(0x88BBFF)
            .mobSpawns(
                listOf(
                    MobSpawnEntry(ResourceLocation("minecraft", "fox"), "creature", 8, 2, 4),
                    MobSpawnEntry(ResourceLocation("minecraft", "wolf"), "creature", 5, 1, 3),
                ),
            )
            .biomeTags(listOf(ResourceLocation("minecraft", "is_forest"), ResourceLocation("minecraft", "is_overworld")))
            .build()

        val reorderedWithPreferredId = base.copy(
            preferredId = ResourceLocation("ideawork", "custom_name"),
            mobSpawns = base.mobSpawns.reversed(),
            biomeTags = base.biomeTags.reversed(),
        )
        assertEquals(base.canonicalHash(), reorderedWithPreferredId.canonicalHash())

        val differentSky = base.copy(skyColor = 0x5588FF)
        assertNotEquals(base.canonicalHash(), differentSky.canonicalHash())
    }

    @Test
    fun `biome manifest repository persists and reloads records atomically and rejects malformed files`(@TempDir tempDir: Path) {
        val repo = BiomeManifestRepository.inDirectory(tempDir)
        assertEquals(0, repo.load())

        val spec = DynamicBiomeSpec.builder()
            .skyColor(0xABCDEF)
            .baseBiomeId(ResourceLocation("minecraft", "plains"))
            .build()
        val id = spec.derivedId().toString()
        repo.put(
            PersistedBiomeRecord(
                id = id,
                contentHash = spec.canonicalHash(),
                spec = spec,
                createdAtEpochMs = 123456789L,
            ),
        )
        assertEquals(1, repo.saveAll())

        val reloaded = BiomeManifestRepository.inDirectory(tempDir)
        val record = reloaded.find(id)
        assertNotNull(record)
        assertEquals(spec, record!!.spec)
        assertEquals(spec.canonicalHash(), record.contentHash)

        val broken = tempDir.resolve("broken.json")
        Files.writeString(broken, "{not json", StandardCharsets.UTF_8)
        assertThrows(BiomeManifestException::class.java) {
            BiomeManifestRepository(broken)
        }
    }

    @Test
    fun `protocol advertises biome sync and round-trips biome sync packet`() {
        val info = ProtocolNegotiation.localInfo("0.2.0")
        val negotiated = ProtocolNegotiation.negotiate(info, info)
        assertTrue(negotiated.hasCapability(Capability.BIOME_SYNC))

        val spec = DynamicBiomeSpec.builder()
            .skyColor(0x112233)
            .vegetationPreset(BiomeVegetationPreset.FLOWER_MEADOW)
            .build()
        val packet = BiomeSyncPacket(listOf(BiomeSyncEntry(spec.derivedId(), 77, spec)))
        val buf = FriendlyByteBuf(Unpooled.buffer())
        try {
            packet.write(buf)
            assertEquals(packet, BiomeSyncPacket.read(buf))
        } finally {
            buf.release()
        }
    }
}
