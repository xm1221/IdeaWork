package cn.xm1221.ideawork.vfx

import cn.xm1221.ideawork.IdeaWork
import cn.xm1221.ideawork.api.dimension.DimensionService
import cn.xm1221.ideawork.api.vfx.VfxCue
import cn.xm1221.ideawork.api.vfx.VfxService
import cn.xm1221.ideawork.dimension.runtime.IdeaWorkDimensionRuntime
import cn.xm1221.ideawork.protocol.Capability
import cn.xm1221.ideawork.protocol.IdeaWorkNetwork
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import java.util.UUID

/**
 * Server-side [VfxService] coordinating range/dimension/ACL-filtered subscriptions and network
 * synchronization via [IdeaWorkNetwork].
 */
internal class DefaultVfxService(
    private val serverProvider: () -> MinecraftServer? = { IdeaWorkDimensionRuntime.currentServerOrNull() },
    private val dimensionServiceProvider: () -> DimensionService? = { null },
) : VfxService {
    private val tracker = VfxSubscriptionTracker()

    override fun play(cue: VfxCue): UUID {
        val id = tracker.start(cue)
        serverProvider()?.let { server ->
            if (server.isSameThread) {
                dispatchTick(server)
            }
        }
        return id
    }

    override fun cancel(instanceId: UUID): Boolean {
        val (existed, directives) = tracker.cancel(instanceId)
        val server = serverProvider()
        if (server != null && server.isSameThread && directives.isNotEmpty()) {
            sendDirectives(server, directives)
        }
        return existed
    }

    override fun cancelAllInDimension(dimensionId: ResourceLocation): Int {
        val (count, directives) = tracker.cancelAllInDimension(dimensionId)
        val server = serverProvider()
        if (server != null && server.isSameThread && directives.isNotEmpty()) {
            sendDirectives(server, directives)
        }
        return count
    }

    override fun activeCount(): Int = tracker.activeCount()

    override fun subscriberCount(instanceId: UUID): Int = tracker.subscriberCount(instanceId)

    fun onPlayerQuit(playerId: UUID) {
        tracker.removePlayer(playerId)
    }

    fun clearAll() {
        tracker.clear()
    }

    fun tick(server: MinecraftServer) {
        if (!server.isSameThread || tracker.activeCount() == 0) {
            return
        }
        dispatchTick(server)
    }

    private fun dispatchTick(server: MinecraftServer) {
        val dimService = dimensionServiceProvider()
        val candidates = server.playerList.players.map { player ->
            val dimId = player.level().dimension().location()
            val canView = if (dimId.namespace == IdeaWork.MOD_ID && dimService != null) {
                dimService.canEnter(dimId, player.uuid, player.hasPermissions(2))
            } else {
                true
            }
            SubscriberCandidate(
                playerId = player.uuid,
                dimensionId = dimId,
                x = player.x,
                y = player.y,
                z = player.z,
                canView = canView,
                supportsVfxSync = IdeaWorkNetwork.hasNegotiatedCapability(player.uuid, Capability.VFX_SYNC),
            )
        }
        val directives = tracker.step(candidates)
        if (directives.isNotEmpty()) {
            sendDirectives(server, directives)
        }
    }

    private fun sendDirectives(server: MinecraftServer, directives: List<VfxSyncDirective>) {
        for (directive in directives) {
            val player = server.playerList.getPlayer(directive.playerId) ?: continue
            IdeaWorkNetwork.sendVfxPacket(player, directive.packet)
        }
    }
}
