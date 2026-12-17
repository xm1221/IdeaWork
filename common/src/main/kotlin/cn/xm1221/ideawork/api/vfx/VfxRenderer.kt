package cn.xm1221.ideawork.api.vfx

import net.minecraft.resources.ResourceLocation
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Per-tick client rendering inputs passed to a [VfxRenderer].
 *
 * Uses common [Level] so implementations can be referenced in common code without pulling
 * client-only classes into dedicated server classloading.
 */
data class VfxClientContext(
    val level: Level,
    val instanceId: UUID,
    val presetId: ResourceLocation,
    val anchor: Vec3,
    val radius: Float,
    val elapsedTicks: Int,
    val durationTicks: Int,
    val seed: Long,
    val curveId: ResourceLocation,
    val intensity: Float,
    val tier: VfxRenderTier,
    val colorRgb: Int = VfxCue.DEFAULT_COLOR_RGB,
) {
    val hasCustomColor: Boolean
        get() = colorRgb >= 0

    val progress: Float
        get() = (elapsedTicks.toFloat() / durationTicks.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)

    val easedProgress: Float
        get() = VfxCurve.evaluate(curveId, progress)
}

/**
 * Client-side VFX renderer extension point.
 *
 * Renderers declare [priority] and [isAvailable]; when a higher-priority renderer is unavailable
 * or throws at runtime, the client manager falls back down the resolved chain (ultimately to
 * IdeaWork's built-in vanilla particle/sound renderer).
 */
interface VfxRenderer {
    val id: ResourceLocation
    val priority: Int
        get() = 0

    fun supports(presetId: ResourceLocation): Boolean

    fun isAvailable(): Boolean = true

    fun renderTick(context: VfxClientContext)
}

/**
 * Thread-safe registry of [VfxRenderer] implementations.
 */
object VfxRendererRegistry {
    private val renderers = CopyOnWriteArrayList<VfxRenderer>()

    @JvmStatic
    fun register(renderer: VfxRenderer) {
        synchronized(renderers) {
            renderers.removeIf { it.id == renderer.id }
            renderers.add(renderer)
            renderers.sortWith(compareByDescending<VfxRenderer> { it.priority }.thenBy { it.id.toString() })
        }
    }

    @JvmStatic
    fun unregister(id: ResourceLocation): Boolean {
        synchronized(renderers) {
            return renderers.removeIf { it.id == id }
        }
    }

    @JvmStatic
    fun resolve(presetId: ResourceLocation): List<VfxRenderer> =
        renderers.filter { it.supports(presetId) && runCatching { it.isAvailable() }.getOrDefault(false) }

    @JvmStatic
    fun allIds(): List<ResourceLocation> = renderers.map { it.id }
}
