package cn.xm1221.ideawork.api.dimension

import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.dimension.LevelStem
import java.util.UUID

/**
 * Public server-thread service for managing IdeaWork runtime dimensions.
 *
 * Obtain the active instance via [cn.xm1221.ideawork.IdeaWork.dimensionService]. All mutating
 * operations must be called on the Minecraft server thread while a server is running.
 */
interface DimensionService {
    fun create(spec: DimensionSpec): DimensionOperationResult<DimensionHandle>

    fun mount(id: ResourceLocation, customStem: LevelStem?): DimensionOperationResult<DimensionHandle>

    fun mount(id: ResourceLocation): DimensionOperationResult<DimensionHandle> = mount(id, null)

    fun unmount(
        id: ResourceLocation,
        save: Boolean,
        evacuationPolicy: EvacuationPolicy,
    ): DimensionOperationResult<DimensionHandle>

    fun unmount(id: ResourceLocation): DimensionOperationResult<DimensionHandle> =
        unmount(id, save = true, evacuationPolicy = EvacuationPolicy.REFUSE)

    fun destroy(
        id: ResourceLocation,
        evacuationPolicy: EvacuationPolicy,
    ): DimensionOperationResult<Unit>

    fun destroy(id: ResourceLocation): DimensionOperationResult<Unit> =
        destroy(id, EvacuationPolicy.REFUSE)

    fun teleportPlayer(
        id: ResourceLocation,
        player: ServerPlayer,
        checkAcl: Boolean,
    ): DimensionOperationResult<BlockPos>

    fun teleportPlayer(id: ResourceLocation, player: ServerPlayer): DimensionOperationResult<BlockPos> =
        teleportPlayer(id, player, checkAcl = true)

    fun returnPlayerToOverworld(player: ServerPlayer): DimensionOperationResult<BlockPos>

    fun setAccess(id: ResourceLocation, access: AccessMode): DimensionOperationResult<DimensionHandle>

    fun allowPlayer(id: ResourceLocation, playerId: UUID): DimensionOperationResult<DimensionHandle>

    fun denyPlayer(id: ResourceLocation, playerId: UUID): DimensionOperationResult<DimensionHandle>

    fun canEnter(id: ResourceLocation, playerId: UUID, isOp: Boolean): Boolean

    fun find(id: ResourceLocation): DimensionHandle?

    fun list(): List<DimensionHandle>

    fun isMounted(id: ResourceLocation): Boolean
}
