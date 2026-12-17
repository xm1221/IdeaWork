package cn.xm1221.ideawork.api.worldgen

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.state.BlockState

/**
 * A single pre-compiled block placement produced by a [GenerationStage].
 */
data class BlockPlacement @JvmOverloads constructor(
    val pos: BlockPos,
    val state: BlockState,
    val onPlaced: ((ServerLevel, BlockPos) -> Unit)? = null,
)
