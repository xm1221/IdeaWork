package cn.xm1221.ideawork.api.dimension

/**
 * Lifecycle policy of an IdeaWork-managed dimension.
 *
 * - [PERSISTENT]: Kept in the manifest across server restarts and automatically restored when
 *   marked as mounted (unless disabled in config).
 * - [EPHEMERAL]: Intended for temporary sessions; cleaned up on server shutdown when configured.
 */
enum class DimensionLifetime {
    PERSISTENT,
    EPHEMERAL,
}
