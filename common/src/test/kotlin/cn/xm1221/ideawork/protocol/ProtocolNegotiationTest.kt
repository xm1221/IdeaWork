package cn.xm1221.ideawork.protocol

import io.netty.buffer.Unpooled
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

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
        assertFalse(result.hasCapability(Capability.DIMENSION_SYNC))
        assertFalse(result.hasCapability(Capability.VFX_SYNC))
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
    fun `the current protocol advertises handshake, dimension sync, and vfx sync`() {
        val info = ProtocolNegotiation.localInfo("0.1.0-SNAPSHOT")
        val result = ProtocolNegotiation.negotiate(info, info)

        assertEquals(ProtocolNegotiation.CURRENT_PROTOCOL, info.protocolVersion)
        assertTrue(result.hasCapability(Capability.HANDSHAKE))
        assertTrue(result.hasCapability(Capability.DIMENSION_SYNC))
        assertTrue(result.hasCapability(Capability.VFX_SYNC))
    }

    @Test
    fun `dimension sync and vfx event packets round trip through FriendlyByteBuf`() {
        val sync = DimensionSyncPacket(
            added = listOf(ResourceLocation("ideawork", "alpha"), ResourceLocation("ideawork", "beta")),
            removed = listOf(ResourceLocation("ideawork", "gamma")),
        )
        val syncBuf = FriendlyByteBuf(Unpooled.buffer())
        try {
            sync.write(syncBuf)
            assertEquals(sync, DimensionSyncPacket.read(syncBuf))
        } finally {
            syncBuf.release()
        }

        val vfx = VfxEventPacket(
            action = VfxPacketAction.START,
            instanceId = UUID.randomUUID(),
            presetId = ResourceLocation("ideawork", "genesis_rift"),
            dimensionId = ResourceLocation("ideawork", "alpha"),
            anchorX = 12.5,
            anchorY = 64.0,
            anchorZ = -8.25,
            radius = 9.0f,
            durationTicks = 80,
            elapsedTicks = 12,
            seed = 777L,
            curveId = ResourceLocation("ideawork", "ease_out"),
            intensity = 1.5f,
        )
        val vfxBuf = FriendlyByteBuf(Unpooled.buffer())
        try {
            vfx.write(vfxBuf)
            assertEquals(vfx, VfxEventPacket.read(vfxBuf))
        } finally {
            vfxBuf.release()
        }
    }
}
