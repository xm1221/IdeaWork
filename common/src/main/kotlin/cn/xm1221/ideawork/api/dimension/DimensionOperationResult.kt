package cn.xm1221.ideawork.api.dimension

/**
 * Explicit outcome codes for [DimensionService] operations.
 */
enum class DimensionOperationStatus {
    SUCCESS,
    UNCHANGED,
    ALREADY_EXISTS,
    ALREADY_MOUNTED,
    NOT_FOUND,
    NOT_MOUNTED,
    INVALID_ARGUMENT,
    PERMISSION_DENIED,
    PRIVATE_REQUIRES_OWNER,
    HAS_PLAYERS,
    NOT_READY,
    WRONG_THREAD,
    FAILED,
}

/**
 * Explicit, non-throwing result returned by [DimensionService] operations.
 */
data class DimensionOperationResult<T> @JvmOverloads constructor(
    val status: DimensionOperationStatus,
    val message: String,
    val value: T? = null,
) {
    val isSuccess: Boolean
        get() = status == DimensionOperationStatus.SUCCESS || status == DimensionOperationStatus.UNCHANGED

    companion object {
        @JvmStatic
        @JvmOverloads
        fun <T> success(message: String, value: T? = null): DimensionOperationResult<T> =
            DimensionOperationResult(DimensionOperationStatus.SUCCESS, message, value)

        @JvmStatic
        @JvmOverloads
        fun <T> unchanged(message: String, value: T? = null): DimensionOperationResult<T> =
            DimensionOperationResult(DimensionOperationStatus.UNCHANGED, message, value)

        @JvmStatic
        fun <T> failure(status: DimensionOperationStatus, message: String): DimensionOperationResult<T> =
            DimensionOperationResult(status, message, null)
    }
}
