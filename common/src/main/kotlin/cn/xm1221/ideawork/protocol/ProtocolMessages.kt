package cn.xm1221.ideawork.protocol

import cn.xm1221.ideawork.api.biome.DynamicBiomeSpec
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation
import java.util.UUID

internal const val MAX_VERSION_LENGTH: Int = 64
internal const val MAX_SYNC_ENTRIES: Int = 1024

internal data class ServerHello(
    val protocolVersion: Int,
    val modVersion: String,
    val capabilities: Int,
) {
    fun write(buffer: FriendlyByteBuf) {
        buffer.writeVarInt(protocolVersion)
        buffer.writeUtf(modVersion, MAX_VERSION_LENGTH)
        buffer.writeInt(capabilities)
    }

    companion object {
        fun read(buffer: FriendlyByteBuf): ServerHello = ServerHello(
            protocolVersion = buffer.readVarInt(),
            modVersion = buffer.readUtf(MAX_VERSION_LENGTH),
            capabilities = buffer.readInt(),
        )
    }
}

internal data class ClientAck(
    val protocolVersion: Int,
    val modVersion: String,
    val capabilities: Int,
) {
    fun write(buffer: FriendlyByteBuf) {
        buffer.writeVarInt(protocolVersion)
        buffer.writeUtf(modVersion, MAX_VERSION_LENGTH)
        buffer.writeInt(capabilities)
    }

    companion object {
        fun read(buffer: FriendlyByteBuf): ClientAck = ClientAck(
            protocolVersion = buffer.readVarInt(),
            modVersion = buffer.readUtf(MAX_VERSION_LENGTH),
            capabilities = buffer.readInt(),
        )
    }
}

internal data class DimensionSyncPacket(
    val added: List<ResourceLocation>,
    val removed: List<ResourceLocation>,
) {
    fun write(buffer: FriendlyByteBuf) {
        require(added.size <= MAX_SYNC_ENTRIES) { "Too many added dimensions in sync packet: ${added.size}" }
        require(removed.size <= MAX_SYNC_ENTRIES) { "Too many removed dimensions in sync packet: ${removed.size}" }
        buffer.writeVarInt(added.size)
        for (id in added) {
            buffer.writeResourceLocation(id)
        }
        buffer.writeVarInt(removed.size)
        for (id in removed) {
            buffer.writeResourceLocation(id)
        }
    }

    companion object {
        fun read(buffer: FriendlyByteBuf): DimensionSyncPacket {
            val addedCount = buffer.readVarInt()
            require(addedCount in 0..MAX_SYNC_ENTRIES) { "Invalid added dimension count: $addedCount" }
            val added = ArrayList<ResourceLocation>(addedCount)
            repeat(addedCount) {
                added.add(buffer.readResourceLocation())
            }

            val removedCount = buffer.readVarInt()
            require(removedCount in 0..MAX_SYNC_ENTRIES) { "Invalid removed dimension count: $removedCount" }
            val removed = ArrayList<ResourceLocation>(removedCount)
            repeat(removedCount) {
                removed.add(buffer.readResourceLocation())
            }

            return DimensionSyncPacket(added = added, removed = removed)
        }
    }
}

internal enum class VfxPacketAction(val wireId: Int) {
    START(0),
    CANCEL(1),
    ;

    companion object {
        fun fromWireId(id: Int): VfxPacketAction =
            entries.firstOrNull { it.wireId == id }
                ?: throw IllegalArgumentException("Unknown VfxPacketAction wire id: $id")
    }
}

internal data class VfxEventPacket(
    val action: VfxPacketAction,
    val instanceId: UUID,
    val presetId: ResourceLocation,
    val dimensionId: ResourceLocation,
    val anchorX: Double,
    val anchorY: Double,
    val anchorZ: Double,
    val radius: Float,
    val durationTicks: Int,
    val elapsedTicks: Int,
    val seed: Long,
    val curveId: ResourceLocation,
    val intensity: Float,
    val colorRgb: Int = -1,
) {
    init {
        require(radius in 0.5f..256.0f) { "VFX radius out of bounds: $radius" }
        require(durationTicks in 1..12000) { "VFX durationTicks out of bounds: $durationTicks" }
        require(elapsedTicks >= 0) { "VFX elapsedTicks must not be negative: $elapsedTicks" }
        require(intensity in 0.05f..8.0f) { "VFX intensity out of bounds: $intensity" }
    }

    fun write(buffer: FriendlyByteBuf) {
        buffer.writeVarInt(action.wireId)
        buffer.writeUUID(instanceId)
        buffer.writeResourceLocation(presetId)
        buffer.writeResourceLocation(dimensionId)
        buffer.writeDouble(anchorX)
        buffer.writeDouble(anchorY)
        buffer.writeDouble(anchorZ)
        buffer.writeFloat(radius)
        buffer.writeVarInt(durationTicks)
        buffer.writeVarInt(elapsedTicks)
        buffer.writeLong(seed)
        buffer.writeResourceLocation(curveId)
        buffer.writeFloat(intensity)
        buffer.writeInt(colorRgb)
    }

    companion object {
        fun read(buffer: FriendlyByteBuf): VfxEventPacket {
            val action = VfxPacketAction.fromWireId(buffer.readVarInt())
            val instanceId = buffer.readUUID()
            val presetId = buffer.readResourceLocation()
            val dimensionId = buffer.readResourceLocation()
            val anchorX = buffer.readDouble()
            val anchorY = buffer.readDouble()
            val anchorZ = buffer.readDouble()
            val radius = buffer.readFloat()
            val durationTicks = buffer.readVarInt()
            val elapsedTicks = buffer.readVarInt()
            val seed = buffer.readLong()
            val curveId = buffer.readResourceLocation()
            val intensity = buffer.readFloat()
            val colorRgb = if (buffer.isReadable(4)) buffer.readInt() else -1
            return VfxEventPacket(
                action = action,
                instanceId = instanceId,
                presetId = presetId,
                dimensionId = dimensionId,
                anchorX = anchorX,
                anchorY = anchorY,
                anchorZ = anchorZ,
                radius = radius,
                durationTicks = durationTicks,
                elapsedTicks = elapsedTicks,
                seed = seed,
                curveId = curveId,
                intensity = intensity,
                colorRgb = colorRgb,
            )
        }
    }
}

internal data class BiomeSyncEntry(
    val id: ResourceLocation,
    val rawId: Int,
    val spec: DynamicBiomeSpec,
) {
    fun write(buffer: FriendlyByteBuf) {
        buffer.writeResourceLocation(id)
        buffer.writeVarInt(rawId)
        spec.writeToBuf(buffer)
    }

    companion object {
        fun read(buffer: FriendlyByteBuf): BiomeSyncEntry = BiomeSyncEntry(
            id = buffer.readResourceLocation(),
            rawId = buffer.readVarInt(),
            spec = DynamicBiomeSpec.readFromBuf(buffer),
        )
    }
}

internal data class BiomeSyncPacket(
    val entries: List<BiomeSyncEntry>,
) {
    fun write(buffer: FriendlyByteBuf) {
        require(entries.size <= MAX_SYNC_ENTRIES) { "Too many biomes in sync packet: ${entries.size}" }
        buffer.writeVarInt(entries.size)
        for (entry in entries) {
            entry.write(buffer)
        }
    }

    companion object {
        fun read(buffer: FriendlyByteBuf): BiomeSyncPacket {
            val count = buffer.readVarInt()
            require(count in 0..MAX_SYNC_ENTRIES) { "Invalid biome sync count: $count" }
            val entries = ArrayList<BiomeSyncEntry>(count)
            repeat(count) {
                entries.add(BiomeSyncEntry.read(buffer))
            }
            return BiomeSyncPacket(entries)
        }
    }
}
