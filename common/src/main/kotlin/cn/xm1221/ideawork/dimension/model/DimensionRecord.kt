package cn.xm1221.ideawork.dimension.model

import cn.xm1221.ideawork.api.dimension.AccessMode
import cn.xm1221.ideawork.api.dimension.DimensionLifetime
import cn.xm1221.ideawork.api.dimension.DimensionPreset
import cn.xm1221.ideawork.api.dimension.DimensionSpec
import java.util.UUID

/**
 * Persistent description of one IdeaWork-managed dimension.
 *
 * Invariants checked by [validate]:
 * - [id] is a well-formed resource location in the `ideawork` namespace;
 * - [preset] is not blank;
 * - a [AccessMode.PRIVATE] record has a non-null [owner];
 * - [createdAtEpochMs] is non-negative.
 */
data class DimensionRecord(
    val id: String,
    var owner: UUID? = null,
    var lifetime: DimensionLifetime = DimensionLifetime.PERSISTENT,
    var access: AccessMode = AccessMode.PUBLIC,
    var trusted: MutableSet<UUID> = linkedSetOf(),
    var preset: String = DEFAULT_PRESET,
    var mounted: Boolean = false,
    var createdAtEpochMs: Long = 0L,
) {
    init {
        validate()
    }

    /** Re-checks the data-model invariants, throwing [IllegalArgumentException] when violated. */
    fun validate() {
        require(isValidId(id)) {
            "Dimension id '$id' must be a resource location in the '$MANAGED_NAMESPACE' namespace"
        }
        require(preset.isNotBlank()) { "Dimension '$id' must have a non-blank preset" }
        require(access != AccessMode.PRIVATE || owner != null) {
            "Private dimension '$id' requires an owner"
        }
        require(createdAtEpochMs >= 0L) {
            "Dimension '$id' createdAtEpochMs must not be negative"
        }
    }

    companion object {
        const val MANAGED_NAMESPACE: String = DimensionSpec.MANAGED_NAMESPACE
        val DEFAULT_PRESET: String = DimensionPreset.OVERWORLD_LIKE.name

        @JvmStatic
        fun isValidId(id: String): Boolean = DimensionSpec.isValidId(id)
    }
}
