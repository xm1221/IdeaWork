package cn.xm1221.ideawork.vfx

import cn.xm1221.ideawork.api.vfx.BuiltinVfxPresets
import cn.xm1221.ideawork.api.vfx.VfxClientContext
import cn.xm1221.ideawork.api.vfx.VfxCue
import cn.xm1221.ideawork.api.vfx.VfxCurve
import cn.xm1221.ideawork.api.vfx.VfxRenderer
import cn.xm1221.ideawork.api.vfx.VfxRendererRegistry
import cn.xm1221.ideawork.protocol.VfxEventPacket
import cn.xm1221.ideawork.protocol.VfxPacketAction
import io.netty.buffer.Unpooled
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.phys.Vec3
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class VfxEngineTest {
    @Test
    fun `five built-in genesis vfx presets parse cleanly`() {
        assertEquals(5, BuiltinVfxPresets.ALL.size)
        assertEquals(BuiltinVfxPresets.GENESIS_RIFT, BuiltinVfxPresets.parseOrNull("genesis_rift"))
        assertEquals(BuiltinVfxPresets.TERRA_PULSE, BuiltinVfxPresets.parseOrNull("ideawork:TERRA_PULSE"))
        assertEquals(BuiltinVfxPresets.REALM_SHIMMER, BuiltinVfxPresets.parseOrNull("realm_shimmer"))
        assertEquals(BuiltinVfxPresets.GENESIS_BLOOM, BuiltinVfxPresets.parseOrNull("genesis_bloom"))
        assertEquals(BuiltinVfxPresets.DIMENSIONAL_COLLAPSE, BuiltinVfxPresets.parseOrNull("dimensional_collapse"))
        assertNull(BuiltinVfxPresets.parseOrNull("unknown_fx"))
    }

    @Test
    fun `vfx curves stay clamped in zero to one`() {
        for (curve in listOf(VfxCurve.LINEAR, VfxCurve.EASE_IN, VfxCurve.EASE_OUT, VfxCurve.EASE_IN_OUT, VfxCurve.PULSE)) {
            assertTrue(VfxCurve.evaluate(curve, -0.5f) in 0f..1f)
            assertTrue(VfxCurve.evaluate(curve, 0.5f) in 0f..1f)
            assertTrue(VfxCurve.evaluate(curve, 1.5f) in 0f..1f)
        }
        assertEquals(0.0f, VfxCurve.evaluate(VfxCurve.LINEAR, 0.0f), 1e-4f)
        assertEquals(1.0f, VfxCurve.evaluate(VfxCurve.LINEAR, 1.0f), 1e-4f)
        assertEquals(1.0f, VfxCurve.evaluate(VfxCurve.PULSE, 0.5f), 1e-3f)
        assertEquals(0.0f, VfxCurve.evaluate(VfxCurve.PULSE, 1.0f), 1e-3f)
    }

    @Test
    fun `subscription tracker enforces dimension, range, reconnect, and cancel`() {
        val tracker = VfxSubscriptionTracker()
        val dimA = ResourceLocation("ideawork", "realm_a")
        val dimB = ResourceLocation("ideawork", "realm_b")
        val p1 = UUID.randomUUID()
        val p2 = UUID.randomUUID()

        val cue = VfxCue.builder(BuiltinVfxPresets.TERRA_PULSE, dimA, Vec3(0.0, 64.0, 0.0))
            .radius(8.0f)
            .durationTicks(10)
            .maxViewDistance(20.0)
            .build()
        val instanceId = tracker.start(cue)

        // Tick 0: p1 in dimA & in range, p2 in dimB -> only p1 subscribes.
        val t0 = tracker.step(
            listOf(
                SubscriberCandidate(p1, dimA, 4.0, 64.0, 0.0, canView = true, supportsVfxSync = true),
                SubscriberCandidate(p2, dimB, 0.0, 64.0, 0.0, canView = true, supportsVfxSync = true),
            ),
        )
        assertEquals(1, t0.size)
        assertEquals(p1, t0[0].playerId)
        assertEquals(VfxPacketAction.START, t0[0].packet.action)
        assertEquals(0, t0[0].packet.elapsedTicks)

        // Tick 1: p1 stays, p2 enters dimA within range -> p2 receives START with elapsedTicks=1.
        val t1 = tracker.step(
            listOf(
                SubscriberCandidate(p1, dimA, 4.0, 64.0, 0.0, canView = true, supportsVfxSync = true),
                SubscriberCandidate(p2, dimA, 8.0, 64.0, 0.0, canView = true, supportsVfxSync = true),
            ),
        )
        assertEquals(1, t1.size)
        assertEquals(p2, t1[0].playerId)
        assertEquals(VfxPacketAction.START, t1[0].packet.action)
        assertEquals(1, t1[0].packet.elapsedTicks)

        // Tick 2: p1 disconnects (absent), p2 moves out of range -> p2 receives CANCEL.
        val t2 = tracker.step(
            listOf(
                SubscriberCandidate(p2, dimA, 40.0, 64.0, 0.0, canView = true, supportsVfxSync = true),
            ),
        )
        assertEquals(1, t2.size)
        assertEquals(p2, t2[0].playerId)
        assertEquals(VfxPacketAction.CANCEL, t2[0].packet.action)

        // Tick 3: p1 reconnects -> receives START at elapsedTicks=3.
        val t3 = tracker.step(
            listOf(
                SubscriberCandidate(p1, dimA, 2.0, 64.0, 0.0, canView = true, supportsVfxSync = true),
            ),
        )
        assertEquals(1, t3.size)
        assertEquals(p1, t3[0].playerId)
        assertEquals(3, t3[0].packet.elapsedTicks)

        // Cancel emits CANCEL to active subscribers and clears instance.
        val (cancelled, directives) = tracker.cancel(instanceId)
        assertTrue(cancelled)
        assertEquals(1, directives.size)
        assertEquals(VfxPacketAction.CANCEL, directives[0].packet.action)
        assertEquals(0, tracker.activeCount())
    }

    @Test
    fun `vfx renderer registry sorts by priority and filters availability`() {
        val lowId = ResourceLocation("ideawork", "test_low")
        val highId = ResourceLocation("ideawork", "test_high")
        val offId = ResourceLocation("ideawork", "test_off")

        fun renderer(id: ResourceLocation, priority: Int, available: Boolean) = object : VfxRenderer {
            override val id: ResourceLocation = id
            override val priority: Int = priority
            override fun supports(presetId: ResourceLocation): Boolean = presetId == BuiltinVfxPresets.GENESIS_RIFT
            override fun isAvailable(): Boolean = available
            override fun renderTick(context: VfxClientContext) {}
        }

        try {
            VfxRendererRegistry.register(renderer(lowId, 0, true))
            VfxRendererRegistry.register(renderer(highId, 10, true))
            VfxRendererRegistry.register(renderer(offId, 100, false))

            val resolved = VfxRendererRegistry.resolve(BuiltinVfxPresets.GENESIS_RIFT)
            assertEquals(listOf(highId, lowId), resolved.map { it.id })
            assertFalse(resolved.any { it.id == offId })
        } finally {
            VfxRendererRegistry.unregister(lowId)
            VfxRendererRegistry.unregister(highId)
            VfxRendererRegistry.unregister(offId)
        }
    }

    @Test
    fun `vfx cue and event packet preserve optional custom colorRgb`() {
        val dim = ResourceLocation("ideawork", "color_test")
        val defaultCue = VfxCue.builder(BuiltinVfxPresets.GENESIS_RIFT, dim, Vec3.ZERO).build()
        assertEquals(VfxCue.DEFAULT_COLOR_RGB, defaultCue.colorRgb)
        assertFalse(defaultCue.hasCustomColor)

        val coloredCue = VfxCue.builder(BuiltinVfxPresets.GENESIS_BLOOM, dim, Vec3(1.0, 64.0, 2.0))
            .colorRgb(0xAB123456.toInt())
            .build()
        assertEquals(0x123456, coloredCue.colorRgb)
        assertTrue(coloredCue.hasCustomColor)

        val tracker = VfxSubscriptionTracker()
        tracker.start(coloredCue)
        val p1 = UUID.randomUUID()
        val directives = tracker.step(
            listOf(SubscriberCandidate(p1, dim, 1.0, 64.0, 2.0, canView = true, supportsVfxSync = true)),
        )
        assertEquals(1, directives.size)
        val packet = directives[0].packet
        assertEquals(0x123456, packet.colorRgb)

        val buf = FriendlyByteBuf(Unpooled.buffer())
        packet.write(buf)
        val decoded = VfxEventPacket.read(buf)
        assertEquals(0x123456, decoded.colorRgb)

        val legacyBuf = FriendlyByteBuf(Unpooled.buffer())
        val legacyPacket = packet.copy(colorRgb = -1)
        legacyPacket.write(legacyBuf)
        val decodedLegacy = VfxEventPacket.read(legacyBuf)
        assertEquals(-1, decodedLegacy.colorRgb)
    }
}
