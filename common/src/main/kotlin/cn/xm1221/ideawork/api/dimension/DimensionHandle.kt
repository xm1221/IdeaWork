package cn.xm1221.ideawork.api.dimension

import net.minecraft.resources.ResourceLocation
import java.util.UUID

/**
 * Read-only snapshot of an IdeaWork-managed dimension's persisted and live runtime state.
 */
data class DimensionHandle(
    val id: ResourceLocation,
    val owner: UUID?,
    val lifetime: DimensionLifetime,
    val access: AccessMode,
    val trusted: Set<UUID>,
    val preset: String,
    val mounted: Boolean,
    val playerCount: Int,
    val createdAtEpochMs: Long,
)
