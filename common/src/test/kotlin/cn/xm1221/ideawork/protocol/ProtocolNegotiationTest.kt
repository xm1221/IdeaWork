package cn.xm1221.ideawork.protocol

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProtocolNegotiationTest {
    private val local = ProtocolInfo(
        protocolVersion = 7,
        capabilities = 0b1011,
    )

    @Test
    fun `matching protocols produce the intersection of capabilities`() {
        val result = ProtocolNegotiation.negotiate(
            local,
            ProtocolInfo(protocolVersion = 7, capabilities = 0b1110),
        )

        assertTrue(result.compatible)
        assertEquals(7, result.protocolVersion)
        assertEquals(0b1010, result.sharedCapabilities)
    }

    @Test
    fun `different protocols are incompatible and share no capabilities`() {
        val result = ProtocolNegotiation.negotiate(
            local,
            ProtocolInfo(protocolVersion = 6, capabilities = 0b1111),
        )

        assertFalse(result.compatible)
        assertEquals(0, result.sharedCapabilities)
        assertFalse(result.hasCapability(Capability.HANDSHAKE))
    }

    @Test
    fun `a missing capability is not reported as shared`() {
        val withoutHandshake = 0b1010
        val result = ProtocolNegotiation.negotiate(
            local,
            ProtocolInfo(protocolVersion = 7, capabilities = withoutHandshake),
        )

        assertTrue(result.compatible)
        assertFalse(result.hasCapability(Capability.HANDSHAKE))
    }

    @Test
    fun `a shared capability is reported`() {
        val result = ProtocolNegotiation.negotiate(local, local)

        assertTrue(result.compatible)
        assertTrue(result.hasCapability(Capability.HANDSHAKE))
        assertEquals(local.capabilities, result.sharedCapabilities)
    }

    @Test
    fun `the current protocol advertises the handshake capability`() {
        val info = ProtocolNegotiation.localInfo("0.1.0-SNAPSHOT")

        assertEquals(ProtocolNegotiation.CURRENT_PROTOCOL, info.protocolVersion)
        assertTrue((info.capabilities and Capability.HANDSHAKE.bit) != 0)
    }
}
