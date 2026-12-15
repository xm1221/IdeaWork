package cn.xm1221.ideawork.dimension.runtime

import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.dimension.LevelStem

/** Outcome of a single runtime mount/unmount attempt. */
enum class DimensionRuntimeStatus {
    SUCCESS,
    ALREADY_LOADED,
    NOT_LOADED,
    NOT_STARTED,
    WRONG_SERVER,
    WRONG_THREAD,
    INVALID_ID,
    REGISTRY_CONFLICT,
    HAS_PLAYERS,
    FAILED,
}

/**
 * Explicit result of [IdeaWorkDimensionRuntime.mountDimension] and
 * [IdeaWorkDimensionRuntime.unmountDimension]. [isSuccess] is true only for [DimensionRuntimeStatus.SUCCESS];
 * `ALREADY_LOADED` and `NOT_LOADED` are reported as their own statuses so callers can decide whether
 * a no-op is acceptable for their workflow.
 */
data class DimensionRuntimeResult @JvmOverloads constructor(
    val status: DimensionRuntimeStatus,
    val message: String,
    val id: ResourceLocation? = null,
    val stem: LevelStem? = null,
) {
    val isSuccess: Boolean
        get() = status == DimensionRuntimeStatus.SUCCESS
}

/**
 * Determines whether a `LEVEL_STEM` entry in the `ideawork` namespace is backed by a persisted
 * IdeaWork record. The runtime deliberately does not depend on the persistence implementation.
 */
fun interface RecordedDimensionPredicate {
    fun isRecorded(id: ResourceLocation): Boolean
}

/**
 * Chosen policy for a `LEVEL_STEM` entry in the `ideawork` namespace for which
 * [RecordedDimensionPredicate.isRecorded] returned false. Called on the server thread.
 *
 * Throwing reports a failed handling; the runtime logs it and fails the scan/start explicitly.
 */
fun interface UnrecordedDimensionHandler {
    fun handle(server: MinecraftServer, key: ResourceKey<LevelStem>, stem: LevelStem)
}
