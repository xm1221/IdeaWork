package cn.xm1221.ideawork.api.dimension

import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.dimension.LevelStem
import java.util.UUID
import java.util.function.Function

/**
 * Immutable creation specification for an IdeaWork-managed dimension.
 *
 * Construct via [DimensionSpec.builder] in Java or Kotlin.
 */
class DimensionSpec private constructor(
    val id: ResourceLocation,
    val owner: UUID?,
    val access: AccessMode,
    val lifetime: DimensionLifetime,
    val preset: DimensionPreset,
    val mountImmediately: Boolean,
    val customStemFactory: ((MinecraftServer) -> LevelStem)?,
) {
    init {
        require(isValidId(id)) {
            "Dimension id '$id' must be a canonical resource location in the '$MANAGED_NAMESPACE' namespace"
        }
        require(access != AccessMode.PRIVATE || owner != null) {
            "Private dimension '$id' requires a non-null owner"
        }
    }

    class Builder(private val id: ResourceLocation) {
        private var owner: UUID? = null
        private var access: AccessMode = AccessMode.PUBLIC
        private var lifetime: DimensionLifetime = DimensionLifetime.PERSISTENT
        private var preset: DimensionPreset = DimensionPreset.OVERWORLD_LIKE
        private var mountImmediately: Boolean = true
        private var customStemFactory: ((MinecraftServer) -> LevelStem)? = null

        fun owner(owner: UUID?): Builder = apply { this.owner = owner }

        fun access(access: AccessMode): Builder = apply { this.access = access }

        fun lifetime(lifetime: DimensionLifetime): Builder = apply { this.lifetime = lifetime }

        fun preset(preset: DimensionPreset): Builder = apply { this.preset = preset }

        fun mountImmediately(mountImmediately: Boolean): Builder = apply {
            this.mountImmediately = mountImmediately
        }

        fun customStemFactory(factory: Function<MinecraftServer, LevelStem>?): Builder = apply {
            this.customStemFactory = if (factory == null) null else { server -> factory.apply(server) }
        }

        fun customStemFactory(factory: ((MinecraftServer) -> LevelStem)?): Builder = apply {
            this.customStemFactory = factory
        }

        fun build(): DimensionSpec = DimensionSpec(
            id = id,
            owner = owner,
            access = access,
            lifetime = lifetime,
            preset = preset,
            mountImmediately = mountImmediately,
            customStemFactory = customStemFactory,
        )
    }

    companion object {
        const val MANAGED_NAMESPACE: String = "ideawork"

        private val PATH_PATTERN: Regex = Regex("[a-z0-9_.-]+(/[a-z0-9_.-]+)*")

        @JvmStatic
        fun builder(id: ResourceLocation): Builder = Builder(id)

        @JvmStatic
        fun isValidId(id: ResourceLocation): Boolean =
            id.namespace == MANAGED_NAMESPACE && PATH_PATTERN.matches(id.path)

        @JvmStatic
        fun isValidId(id: String): Boolean {
            val colon = id.indexOf(':')
            if (colon <= 0 || id.substring(0, colon) != MANAGED_NAMESPACE) {
                return false
            }
            return PATH_PATTERN.matches(id.substring(colon + 1))
        }
    }
}
