package cn.xm1221.ideawork.protocol

/**
 * A small capability bit set used by the protocol handshake.
 *
 * Bits only describe capabilities that are actually implemented. New bits are appended; existing
 * meanings never change within a protocol version.
 */
enum class Capability(val bit: Int) {
    HANDSHAKE(1 shl 0),
    DIMENSION_SYNC(1 shl 1),
    VFX_SYNC(1 shl 2),
    BIOME_SYNC(1 shl 3),
}

data class ProtocolInfo(
    val protocolVersion: Int,
    val capabilities: Int,
)

data class NegotiationResult(
    val compatible: Boolean,
    val protocolVersion: Int,
    val sharedCapabilities: Int,
) {
    fun hasCapability(capability: Capability): Boolean =
        compatible && (sharedCapabilities and capability.bit) != 0
}

/**
 * Pure negotiation logic, kept free of Minecraft and loader types so it can be tested directly.
 */
object ProtocolNegotiation {
    const val CURRENT_PROTOCOL: Int = 1

    private val KNOWN_CAPABILITIES: Int = Capability.entries.fold(0) { mask, capability ->
        mask or capability.bit
    }

    fun localInfo(modVersion: String): ProtocolInfo {
        // The mod version is currently carried separately in protocol messages for diagnostics.
        require(modVersion.isNotEmpty()) { "modVersion must not be empty" }
        return ProtocolInfo(
            protocolVersion = CURRENT_PROTOCOL,
            capabilities = KNOWN_CAPABILITIES,
        )
    }

    fun negotiate(local: ProtocolInfo, remote: ProtocolInfo): NegotiationResult {
        if (local.protocolVersion != remote.protocolVersion) {
            return NegotiationResult(
                compatible = false,
                protocolVersion = local.protocolVersion,
                sharedCapabilities = 0,
            )
        }

        return NegotiationResult(
            compatible = true,
            protocolVersion = local.protocolVersion,
            sharedCapabilities = local.capabilities and remote.capabilities,
        )
    }

    internal fun describeCapabilities(capabilities: Int): String {
        if (capabilities == 0) {
            return "none"
        }

        return Capability.entries
            .filter { (capabilities and it.bit) != 0 }
            .joinToString(separator = ",") { it.name.lowercase() }
            .ifEmpty { "unknown(0x${capabilities.toString(16)})" }
    }
}
