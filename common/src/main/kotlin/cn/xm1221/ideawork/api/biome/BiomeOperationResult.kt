package cn.xm1221.ideawork.api.biome

enum class BiomeOperationStatus {
    SUCCESS,
    ALREADY_EXISTS,
    QUOTA_EXCEEDED,
    INVALID_ARGUMENT,
    NOT_READY,
    WRONG_THREAD,
    FAILED,
}

data class BiomeOperationResult<T> @JvmOverloads constructor(
    val status: BiomeOperationStatus,
    val message: String,
    val value: T? = null,
) {
    val isSuccess: Boolean
        get() = status == BiomeOperationStatus.SUCCESS || status == BiomeOperationStatus.ALREADY_EXISTS

    companion object {
        @JvmStatic
        @JvmOverloads
        fun <T> success(message: String, value: T? = null): BiomeOperationResult<T> =
            BiomeOperationResult(BiomeOperationStatus.SUCCESS, message, value)

        @JvmStatic
        @JvmOverloads
        fun <T> alreadyExists(message: String, value: T? = null): BiomeOperationResult<T> =
            BiomeOperationResult(BiomeOperationStatus.ALREADY_EXISTS, message, value)

        @JvmStatic
        fun <T> failure(status: BiomeOperationStatus, message: String): BiomeOperationResult<T> =
            BiomeOperationResult(status, message, null)
    }
}
