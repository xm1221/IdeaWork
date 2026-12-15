package cn.xm1221.ideawork.api.vfx

import net.minecraft.resources.ResourceLocation
import java.util.UUID

/**
 * Server-side service for triggering, cancelling, and tracking timeline VFX cues.
 */
interface VfxService {
    fun play(cue: VfxCue): UUID

    fun cancel(instanceId: UUID): Boolean

    fun cancelAllInDimension(dimensionId: ResourceLocation): Int

    fun activeCount(): Int

    fun subscriberCount(instanceId: UUID): Int
}
