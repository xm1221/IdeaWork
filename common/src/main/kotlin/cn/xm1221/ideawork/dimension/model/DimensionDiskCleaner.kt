package cn.xm1221.ideawork.dimension.model

import java.nio.file.Files
import java.nio.file.Path

/**
 * Safe, path-validated disk cleanup for destroyed IdeaWork dimensions.
 *
 * Vanilla stores custom dimensions under `<worldRoot>/dimensions/<namespace>/<path>`. This helper
 * strictly refuses any path outside `<worldRoot>/dimensions/ideawork/`.
 */
internal object DimensionDiskCleaner {
    fun deleteManagedDimensionDirectory(worldRoot: Path, dimensionId: String): Boolean {
        require(DimensionRecord.isValidId(dimensionId)) {
            "Refusing disk cleanup for non-managed or invalid dimension id '$dimensionId'"
        }
        val pathPart = dimensionId.substringAfter(':')
        val managedRoot = worldRoot
            .resolve("dimensions")
            .resolve(DimensionRecord.MANAGED_NAMESPACE)
            .toAbsolutePath()
            .normalize()
        val target = managedRoot.resolve(pathPart).toAbsolutePath().normalize()
        require(target.startsWith(managedRoot) && target != managedRoot) {
            "Resolved dimension directory '$target' escapes managed root '$managedRoot'"
        }

        if (!Files.exists(target)) {
            return false
        }

        Files.walk(target).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { path ->
                Files.deleteIfExists(path)
            }
        }

        var parent = target.parent
        while (parent != null && parent != managedRoot && parent.startsWith(managedRoot)) {
            val isEmpty = Files.list(parent).use { entries -> !entries.findAny().isPresent }
            if (!isEmpty) {
                break
            }
            Files.deleteIfExists(parent)
            parent = parent.parent
        }
        return true
    }
}
