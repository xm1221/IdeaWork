package cn.xm1221.ideawork.vfx.client

import cn.xm1221.ideawork.IdeaWork
import cn.xm1221.ideawork.api.vfx.VfxClientContext
import cn.xm1221.ideawork.api.vfx.VfxRenderTier
import cn.xm1221.ideawork.api.vfx.VfxRendererRegistry
import cn.xm1221.ideawork.protocol.VfxEventPacket
import cn.xm1221.ideawork.protocol.VfxPacketAction
import dev.architectury.event.events.client.ClientPlayerEvent
import dev.architectury.event.events.client.ClientTickEvent
import net.minecraft.client.Minecraft
import net.minecraft.client.ParticleStatus
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.phys.Vec3
import org.apache.logging.log4j.LogManager
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Client-only VFX runtime manager.
 *
 * Registers [DefaultBuiltinVfxRenderer] and ticks active synced cues against [VfxRendererRegistry]
 * with graceful fallback and automatic cleanup on dimension switch or disconnect.
 */
internal object ClientVfxManager {
    private val logger = LogManager.getLogger("${IdeaWork.MOD_ID}/vfx-client")
    private val active = ConcurrentHashMap<UUID, ActiveClientVfx>()
    private val initLock = Any()

    @Volatile
    private var initialized = false

    fun initializeClient() {
        if (initialized) {
            return
        }
        synchronized(initLock) {
            if (initialized) {
                return
            }
            VfxRendererRegistry.register(DefaultBuiltinVfxRenderer)
            ClientTickEvent.CLIENT_POST.register { minecraft -> onClientTick(minecraft) }
            ClientPlayerEvent.CLIENT_PLAYER_QUIT.register { _ -> active.clear() }
            initialized = true
        }
    }

    fun handlePacket(packet: VfxEventPacket) {
        when (packet.action) {
            VfxPacketAction.START -> {
                active[packet.instanceId] = ActiveClientVfx(
                    instanceId = packet.instanceId,
                    presetId = packet.presetId,
                    dimensionId = packet.dimensionId,
                    anchor = Vec3(packet.anchorX, packet.anchorY, packet.anchorZ),
                    radius = packet.radius,
                    durationTicks = packet.durationTicks,
                    elapsedTicks = packet.elapsedTicks,
                    seed = packet.seed,
                    curveId = packet.curveId,
                    intensity = packet.intensity,
                    colorRgb = packet.colorRgb,
                )
            }
            VfxPacketAction.CANCEL -> {
                active.remove(packet.instanceId)
            }
        }
    }

    private fun onClientTick(minecraft: Minecraft) {
        if (active.isEmpty() || minecraft.isPaused) {
            return
        }
        val level = minecraft.level ?: run {
            active.clear()
            return
        }
        val currentDim = level.dimension().location()
        val tier = detectRenderTier(minecraft)
        val iterator = active.entries.iterator()

        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if (entry.dimensionId != currentDim || entry.elapsedTicks >= entry.durationTicks) {
                iterator.remove()
                continue
            }

            val renderers = VfxRendererRegistry.resolve(entry.presetId)
            if (renderers.isNotEmpty()) {
                val context = VfxClientContext(
                    level = level,
                    instanceId = entry.instanceId,
                    presetId = entry.presetId,
                    anchor = entry.anchor,
                    radius = entry.radius,
                    elapsedTicks = entry.elapsedTicks,
                    durationTicks = entry.durationTicks,
                    seed = entry.seed,
                    curveId = entry.curveId,
                    intensity = entry.intensity,
                    tier = tier,
                    colorRgb = entry.colorRgb,
                )
                for (renderer in renderers) {
                    try {
                        renderer.renderTick(context)
                        break
                    } catch (t: Throwable) {
                        logger.warn(
                            "VfxRenderer '{}' failed on preset '{}'; falling back: {}",
                            renderer.id,
                            entry.presetId,
                            t.message,
                        )
                    }
                }
            }
            entry.elapsedTicks++
        }
    }

    private fun detectRenderTier(minecraft: Minecraft): VfxRenderTier =
        when (minecraft.options.particles().get()) {
            ParticleStatus.MINIMAL -> VfxRenderTier.MINIMAL
            ParticleStatus.DECREASED -> VfxRenderTier.STANDARD
            ParticleStatus.ALL, null -> VfxRenderTier.ENHANCED
        }

    private class ActiveClientVfx(
        val instanceId: UUID,
        val presetId: ResourceLocation,
        val dimensionId: ResourceLocation,
        val anchor: Vec3,
        val radius: Float,
        val durationTicks: Int,
        var elapsedTicks: Int,
        val seed: Long,
        val curveId: ResourceLocation,
        val intensity: Float,
        val colorRgb: Int,
    )
}
