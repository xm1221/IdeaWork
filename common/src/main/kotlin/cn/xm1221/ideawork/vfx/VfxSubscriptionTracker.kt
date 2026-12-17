package cn.xm1221.ideawork.vfx

import cn.xm1221.ideawork.api.vfx.VfxCue
import cn.xm1221.ideawork.protocol.VfxEventPacket
import cn.xm1221.ideawork.protocol.VfxPacketAction
import net.minecraft.resources.ResourceLocation
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Snapshot of an online player used to evaluate VFX subscriptions without touching Minecraft types.
 */
internal data class SubscriberCandidate(
    val playerId: UUID,
    val dimensionId: ResourceLocation,
    val x: Double,
    val y: Double,
    val z: Double,
    val canView: Boolean,
    val supportsVfxSync: Boolean,
)

/**
 * Network directive produced by [VfxSubscriptionTracker].
 */
internal data class VfxSyncDirective(
    val playerId: UUID,
    val packet: VfxEventPacket,
)

/**
 * Pure JVM tracker managing active VFX lifetimes, per-player range/dimension/ACL subscriptions,
 * reconnect re-sync, and cancellation directives.
 */
internal class VfxSubscriptionTracker {
    private class ActiveCue(
        val instanceId: UUID,
        val cue: VfxCue,
        var elapsedTicks: Int = 0,
        val subscribers: MutableSet<UUID> = LinkedHashSet(),
    ) {
        fun toPacket(action: VfxPacketAction): VfxEventPacket = VfxEventPacket(
            action = action,
            instanceId = instanceId,
            presetId = cue.presetId,
            dimensionId = cue.dimensionId,
            anchorX = cue.anchor.x,
            anchorY = cue.anchor.y,
            anchorZ = cue.anchor.z,
            radius = cue.radius,
            durationTicks = cue.durationTicks,
            elapsedTicks = elapsedTicks.coerceAtLeast(0),
            seed = cue.seed,
            curveId = cue.curveId,
            intensity = cue.intensity,
            colorRgb = cue.colorRgb,
        )
    }

    private val cues = ConcurrentHashMap<UUID, ActiveCue>()

    @Synchronized
    fun start(cue: VfxCue): UUID {
        val instanceId = UUID.randomUUID()
        cues[instanceId] = ActiveCue(instanceId = instanceId, cue = cue)
        return instanceId
    }

    @Synchronized
    fun cancel(instanceId: UUID): Pair<Boolean, List<VfxSyncDirective>> {
        val removed = cues.remove(instanceId) ?: return false to emptyList()
        if (removed.subscribers.isEmpty()) {
            return true to emptyList()
        }
        val packet = removed.toPacket(VfxPacketAction.CANCEL)
        return true to removed.subscribers.map { playerId -> VfxSyncDirective(playerId, packet) }
    }

    @Synchronized
    fun cancelAllInDimension(dimensionId: ResourceLocation): Pair<Int, List<VfxSyncDirective>> {
        val targets = cues.values.filter { it.cue.dimensionId == dimensionId }.map { it.instanceId }
        val directives = ArrayList<VfxSyncDirective>()
        for (id in targets) {
            directives.addAll(cancel(id).second)
        }
        return targets.size to directives
    }

    @Synchronized
    fun removePlayer(playerId: UUID) {
        for (active in cues.values) {
            active.subscribers.remove(playerId)
        }
    }

    @Synchronized
    fun clear(): List<VfxSyncDirective> {
        val directives = ArrayList<VfxSyncDirective>()
        for (id in cues.keys.toList()) {
            directives.addAll(cancel(id).second)
        }
        return directives
    }

    @Synchronized
    fun activeCount(): Int = cues.size

    @Synchronized
    fun subscriberCount(instanceId: UUID): Int = cues[instanceId]?.subscribers?.size ?: 0

    /**
     * Advances all active VFX by one tick, computes subscription additions/removals for
     * [candidates], and prunes expired instances.
     */
    @Synchronized
    fun step(candidates: List<SubscriberCandidate>): List<VfxSyncDirective> {
        if (cues.isEmpty()) {
            return emptyList()
        }
        val directives = ArrayList<VfxSyncDirective>()
        val byPlayer = candidates.associateBy { it.playerId }
        val expired = ArrayList<UUID>()

        for (active in cues.values) {
            if (active.elapsedTicks >= active.cue.durationTicks) {
                expired.add(active.instanceId)
                continue
            }

            val maxDistSq = active.cue.maxViewDistance * active.cue.maxViewDistance
            val anchor = active.cue.anchor
            val nextSubscribers = LinkedHashSet<UUID>()

            for (candidate in candidates) {
                if (!candidate.supportsVfxSync || !candidate.canView) {
                    continue
                }
                if (candidate.dimensionId != active.cue.dimensionId) {
                    continue
                }
                val dx = candidate.x - anchor.x
                val dy = candidate.y - anchor.y
                val dz = candidate.z - anchor.z
                if (dx * dx + dy * dy + dz * dz <= maxDistSq) {
                    nextSubscribers.add(candidate.playerId)
                }
            }

            // Players who left range, changed dimension, disconnected, or lost ACL receive CANCEL.
            val removedPlayers = active.subscribers.filter { !nextSubscribers.contains(it) }
            if (removedPlayers.isNotEmpty()) {
                val cancelPacket = active.toPacket(VfxPacketAction.CANCEL)
                for (playerId in removedPlayers) {
                    if (byPlayer[playerId]?.supportsVfxSync == true) {
                        directives.add(VfxSyncDirective(playerId, cancelPacket))
                    }
                }
            }

            // Newly subscribed or reconnected players receive START with current elapsedTicks.
            val addedPlayers = nextSubscribers.filter { !active.subscribers.contains(it) }
            if (addedPlayers.isNotEmpty()) {
                val startPacket = active.toPacket(VfxPacketAction.START)
                for (playerId in addedPlayers) {
                    directives.add(VfxSyncDirective(playerId, startPacket))
                }
            }

            active.subscribers.clear()
            active.subscribers.addAll(nextSubscribers)
            active.elapsedTicks++
        }

        for (id in expired) {
            cues.remove(id)
        }
        return directives
    }
}
