package cn.xm1221.ideawork.dimension

import cn.xm1221.ideawork.api.dimension.AccessMode
import cn.xm1221.ideawork.api.dimension.DimensionLifetime
import cn.xm1221.ideawork.dimension.acl.AclResult
import cn.xm1221.ideawork.dimension.acl.DimensionAclService
import cn.xm1221.ideawork.dimension.model.DimensionManifestException
import cn.xm1221.ideawork.dimension.model.DimensionManifestRepository
import cn.xm1221.ideawork.dimension.model.DimensionRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

class DimensionDataTest {
    private val owner: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val friend: UUID = UUID.fromString("00000000-0000-0000-0000-000000000002")
    private val stranger: UUID = UUID.fromString("00000000-0000-0000-0000-000000000003")

    @Test
    fun `public dimensions admit everyone`() {
        val record = DimensionRecord(id = "ideawork:public_market")

        assertTrue(DimensionAclService.canEnter(record, stranger, isOp = false))
        assertTrue(DimensionAclService.canEnter(record, stranger, isOp = true))
        assertEquals(AccessMode.PUBLIC, record.access)
    }

    @Test
    fun `private dimensions admit only owner trusted players and operators`() {
        val record = DimensionRecord(
            id = "ideawork:personal/home",
            owner = owner,
            access = AccessMode.PRIVATE,
            trusted = mutableSetOf(friend),
            preset = "OVERWORLD_LIKE",
        )

        assertTrue(DimensionAclService.canEnter(record, owner, isOp = false))
        assertTrue(DimensionAclService.canEnter(record, friend, isOp = false))
        assertTrue(DimensionAclService.canEnter(record, stranger, isOp = true))
        assertFalse(DimensionAclService.canEnter(record, stranger, isOp = false))
    }

    @Test
    fun `acl mutations validate invariants and report their outcome`() {
        val ownerless = DimensionRecord(id = "ideawork:ownerless")
        assertEquals(
            AclResult.REJECTED_PRIVATE_REQUIRES_OWNER,
            DimensionAclService.setAccess(ownerless, AccessMode.PRIVATE),
        )
        assertFalse(AclResult.REJECTED_PRIVATE_REQUIRES_OWNER.isSuccess)
        assertEquals(AccessMode.PUBLIC, ownerless.access)

        val record = DimensionRecord(id = "ideawork:friends", owner = owner)
        assertEquals(AclResult.APPLIED, DimensionAclService.setAccess(record, AccessMode.PRIVATE))
        assertEquals(AclResult.UNCHANGED, DimensionAclService.setAccess(record, AccessMode.PRIVATE))
        assertFalse(DimensionAclService.canEnter(record, friend, isOp = false))

        assertEquals(AclResult.APPLIED, DimensionAclService.setTrusted(record, friend, true))
        assertEquals(AclResult.UNCHANGED, DimensionAclService.setTrusted(record, friend, true))
        assertTrue(DimensionAclService.canEnter(record, friend, isOp = false))
        assertEquals(AclResult.APPLIED, DimensionAclService.setTrusted(record, friend, false))
        assertFalse(DimensionAclService.canEnter(record, friend, isOp = false))

        assertEquals(AclResult.APPLIED, DimensionAclService.setAccess(record, AccessMode.PUBLIC))
        assertTrue(DimensionAclService.canEnter(record, stranger, isOp = false))
    }

    @Test
    fun `invalid record fields are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            DimensionRecord(id = "minecraft:overworld")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DimensionRecord(id = "other:smuggled")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DimensionRecord(id = "ideawork:")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DimensionRecord(id = "ideawork:private_place", access = AccessMode.PRIVATE)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DimensionRecord(id = "ideawork:no_preset", preset = " ")
        }
        assertFalse(DimensionRecord.isValidId("ideawork:BadCase"))
        assertFalse(DimensionRecord.isValidId("ideawork:nested//path"))
        assertTrue(DimensionRecord.isValidId("ideawork:personal/home"))
    }

    @Test
    fun `v2 manifest round trips through json and migrates v1`(@TempDir tempDir: Path) {
        val manifest = tempDir.resolve("data").resolve("ideawork-dimensions.json")
        val repository = DimensionManifestRepository(manifest)

        val friends = DimensionRecord(
            id = "ideawork:friends",
            owner = owner,
            lifetime = DimensionLifetime.PERSISTENT,
            access = AccessMode.PRIVATE,
            trusted = linkedSetOf(friend),
            preset = "FLAT",
            mounted = true,
            createdAtEpochMs = 123456789L,
        )
        val ephemeral = DimensionRecord(
            id = "ideawork:temp",
            owner = null,
            lifetime = DimensionLifetime.EPHEMERAL,
            access = AccessMode.PUBLIC,
            trusted = linkedSetOf(),
            preset = "VOID",
            mounted = false,
            createdAtEpochMs = 999L,
        )
        repository.put(friends)
        repository.put(ephemeral)
        assertEquals(2, repository.saveAll())

        val onDisk = Files.readString(manifest, StandardCharsets.UTF_8)
        assertTrue(onDisk.contains("\"formatVersion\": 2"))
        assertTrue(onDisk.contains("\"lifetime\": \"EPHEMERAL\""))
        assertTrue(onDisk.contains("\"mounted\": true"))

        val reloaded = DimensionManifestRepository(manifest)
        assertEquals(friends, reloaded.find("ideawork:friends"))
        assertEquals(ephemeral, reloaded.find("ideawork:temp"))

        // Legacy v1 manifest migration
        val v1File = tempDir.resolve("v1.json")
        Files.writeString(
            v1File,
            """
            {
              "formatVersion": 1,
              "dimensions": [
                {
                  "id": "ideawork:legacy",
                  "owner": "$owner",
                  "lifetime": 77,
                  "access": "PRIVATE",
                  "trusted": ["$friend"],
                  "preset": "OVERWORLD_LIKE"
                }
              ]
            }
            """.trimIndent(),
            StandardCharsets.UTF_8,
        )
        val v1Repo = DimensionManifestRepository(v1File)
        val migrated = v1Repo.find("ideawork:legacy")!!
        assertEquals(DimensionLifetime.PERSISTENT, migrated.lifetime)
        assertFalse(migrated.mounted)
        assertEquals(setOf(friend), migrated.trusted)
    }

    @Test
    fun `manifest with foreign namespace or malformed json preserves prior state`(@TempDir tempDir: Path) {
        val manifest = tempDir.resolve("ideawork-dimensions.json")
        val repository = DimensionManifestRepository(manifest)
        val valid = DimensionRecord(id = "ideawork:kept", owner = owner)
        repository.put(valid)
        repository.saveAll()

        Files.writeString(
            manifest,
            """
            {
              "formatVersion": 2,
              "dimensions": [
                {
                  "id": "other:smuggled",
                  "owner": "$owner",
                  "lifetime": "PERSISTENT",
                  "access": "PRIVATE",
                  "trusted": [],
                  "preset": "OVERWORLD_LIKE",
                  "mounted": false,
                  "createdAtEpochMs": 0
                }
              ]
            }
            """.trimIndent(),
            StandardCharsets.UTF_8,
        )

        val error = assertThrows(DimensionManifestException::class.java) {
            repository.reload()
        }
        assertTrue(error.message.orEmpty().contains("dimensions[0]"))
        assertEquals(valid, repository.find("ideawork:kept"))

        Files.writeString(manifest, "{ bad json", StandardCharsets.UTF_8)
        assertThrows(DimensionManifestException::class.java) {
            repository.reload()
        }
        assertEquals(valid, repository.find("ideawork:kept"))
    }
}
