package cn.xm1221.ideawork.protocol

import net.minecraft.network.FriendlyByteBuf

internal const val MAX_VERSION_LENGTH: Int = 64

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
