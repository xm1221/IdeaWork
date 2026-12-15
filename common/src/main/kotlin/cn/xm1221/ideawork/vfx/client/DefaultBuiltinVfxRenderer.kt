package cn.xm1221.ideawork.vfx.client

import cn.xm1221.ideawork.api.vfx.BuiltinVfxPresets
import cn.xm1221.ideawork.api.vfx.VfxClientContext
import cn.xm1221.ideawork.api.vfx.VfxRenderer
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.particles.ParticleOptions
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.resources.ResourceLocation
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Built-in vanilla-safe [VfxRenderer] implementing all 5 `ideawork:*` genesis VFX presets.
 *
 * Uses only standard `Level.addParticle` and `ClientLevel.playLocalSound`, never modifying global
 * shaders or framebuffer state so it remains compatible with Sodium/Embeddium + Iris/Oculus.
 */
internal object DefaultBuiltinVfxRenderer : VfxRenderer {
    override val id: ResourceLocation = ResourceLocation("ideawork", "builtin_genesis_vfx")
    override val priority: Int = 0

    private val supportedPresets: Set<ResourceLocation> = BuiltinVfxPresets.ALL.toSet()

    override fun supports(presetId: ResourceLocation): Boolean = supportedPresets.contains(presetId)

    override fun isAvailable(): Boolean = true

    override fun renderTick(context: VfxClientContext) {
        val tick = context.elapsedTicks
        val scale = (context.tier.densityScale * context.intensity).coerceIn(0.2f, 4.0f)
        val random = Random(context.seed xor (tick.toLong() * 0x9E3779B97F4A7C15UL.toLong()))

        when (context.presetId) {
            BuiltinVfxPresets.GENESIS_RIFT -> renderGenesisRift(context, scale, random)
            BuiltinVfxPresets.TERRA_PULSE -> renderTerraPulse(context, scale, random)
            BuiltinVfxPresets.REALM_SHIMMER -> renderRealmShimmer(context, scale, random)
            BuiltinVfxPresets.GENESIS_BLOOM -> renderGenesisBloom(context, scale, random)
            BuiltinVfxPresets.DIMENSIONAL_COLLAPSE -> renderDimensionalCollapse(context, scale, random)
        }
    }

    private fun renderGenesisRift(ctx: VfxClientContext, scale: Float, random: Random) {
        val level = ctx.level
        val anchor = ctx.anchor
        val t = ctx.easedProgress
        val count = (14 * scale).roundToInt().coerceAtLeast(3)
        val baseAngle = ctx.elapsedTicks * 0.25

        for (i in 0 until count) {
            val angle = baseAngle + (i.toDouble() / count) * (2.0 * PI)
            val armRadius = ctx.radius * (1.0 - t * 0.72) * (0.4 + 0.6 * random.nextDouble())
            val px = anchor.x + cos(angle) * armRadius
            val pz = anchor.z + sin(angle) * armRadius
            val py = anchor.y + (random.nextDouble() - 0.3) * 1.4
            val vx = (anchor.x - px) * 0.05
            val vz = (anchor.z - pz) * 0.05
            spawn(level, ParticleTypes.REVERSE_PORTAL, px, py, pz, vx, 0.06, vz)
            if (i % 3 == 0) {
                spawn(level, ParticleTypes.PORTAL, px, py + 0.4, pz, 0.0, 0.08, 0.0)
            }
        }

        // Ascending light pillar at the anchor.
        val pillarCount = (6 * scale).roundToInt().coerceAtLeast(2)
        for (i in 0 until pillarCount) {
            val py = anchor.y + random.nextDouble() * (2.5 + ctx.radius * 0.6)
            val jx = anchor.x + (random.nextDouble() - 0.5) * 0.6
            val jz = anchor.z + (random.nextDouble() - 0.5) * 0.6
            val particle = if (i % 2 == 0) ParticleTypes.END_ROD else ParticleTypes.SOUL_FIRE_FLAME
            spawn(level, particle, jx, py, jz, 0.0, 0.09, 0.0)
        }

        if (ctx.elapsedTicks == 0) {
            playSound(level, anchor.x, anchor.y, anchor.z, SoundEvents.PORTAL_TRIGGER, 0.7f, 0.85f)
        } else if (ctx.elapsedTicks % 20 == 0) {
            playSound(level, anchor.x, anchor.y, anchor.z, SoundEvents.BEACON_AMBIENT, 0.55f, 1.05f)
        }
    }

    private fun renderTerraPulse(ctx: VfxClientContext, scale: Float, random: Random) {
        val level = ctx.level
        val anchor = ctx.anchor
        val ringRadius = (ctx.radius * ctx.easedProgress).coerceAtLeast(0.4f)
        val count = (20 * scale).roundToInt().coerceAtLeast(5)

        for (i in 0 until count) {
            val angle = (i.toDouble() / count) * (2.0 * PI) + (ctx.elapsedTicks * 0.04)
            val px = anchor.x + cos(angle) * ringRadius
            val pz = anchor.z + sin(angle) * ringRadius
            val py = anchor.y + 0.15 + random.nextDouble() * 0.35
            val vx = cos(angle) * 0.06
            val vz = sin(angle) * 0.06
            val particle = when {
                i % 4 == 0 -> ParticleTypes.ELECTRIC_SPARK
                i % 2 == 0 -> ParticleTypes.END_ROD
                else -> ParticleTypes.CLOUD
            }
            spawn(level, particle, px, py, pz, vx, 0.03, vz)
        }

        if (ctx.elapsedTicks == 0) {
            playSound(level, anchor.x, anchor.y, anchor.z, SoundEvents.RESPAWN_ANCHOR_CHARGE, 0.75f, 0.8f)
        } else if (ctx.elapsedTicks % 15 == 0) {
            playSound(level, anchor.x, anchor.y, anchor.z, SoundEvents.AMETHYST_CLUSTER_PLACE, 0.55f, 0.95f)
        }
    }

    private fun renderRealmShimmer(ctx: VfxClientContext, scale: Float, random: Random) {
        val level = ctx.level
        val anchor = ctx.anchor
        val count = (16 * scale).roundToInt().coerceAtLeast(4)

        for (i in 0 until count) {
            val angle = random.nextDouble() * 2.0 * PI
            val r = sqrt(random.nextDouble()) * ctx.radius
            val px = anchor.x + cos(angle) * r
            val pz = anchor.z + sin(angle) * r
            val py = anchor.y + random.nextDouble() * 2.4
            val particle = when (i % 3) {
                0 -> ParticleTypes.ENCHANT
                1 -> ParticleTypes.GLOW
                else -> ParticleTypes.END_ROD
            }
            spawn(level, particle, px, py, pz, 0.0, 0.04 + random.nextDouble() * 0.04, 0.0)
        }

        if (ctx.elapsedTicks % 18 == 0) {
            playSound(level, anchor.x, anchor.y, anchor.z, SoundEvents.AMETHYST_BLOCK_CHIME, 0.65f, 1.15f)
        }
    }

    private fun renderGenesisBloom(ctx: VfxClientContext, scale: Float, random: Random) {
        val level = ctx.level
        val anchor = ctx.anchor
        val t = ctx.easedProgress
        val count = (24 * scale).roundToInt().coerceAtLeast(6)

        if (ctx.elapsedTicks < (ctx.durationTicks / 3).coerceAtLeast(6)) {
            val burstRadius = 0.6 + ctx.radius * t
            for (i in 0 until count) {
                val theta = (i.toDouble() / count) * 2.0 * PI
                val phi = (random.nextDouble() - 0.25) * PI * 0.6
                val vx = cos(theta) * cos(phi) * 0.14
                val vy = sin(phi) * 0.12 + 0.08
                val vz = sin(theta) * cos(phi) * 0.14
                val px = anchor.x + cos(theta) * burstRadius * 0.25
                val pz = anchor.z + sin(theta) * burstRadius * 0.25
                val particle = if (i % 2 == 0) ParticleTypes.TOTEM_OF_UNDYING else ParticleTypes.END_ROD
                spawn(level, particle, px, anchor.y + 0.6, pz, vx, vy, vz)
            }
        } else {
            val afterglow = (count / 2).coerceAtLeast(3)
            for (i in 0 until afterglow) {
                val angle = random.nextDouble() * 2.0 * PI
                val r = random.nextDouble() * ctx.radius * 0.85
                val px = anchor.x + cos(angle) * r
                val pz = anchor.z + sin(angle) * r
                val py = anchor.y + 0.5 + random.nextDouble() * 3.0
                val particle = if (i % 2 == 0) ParticleTypes.GLOW else ParticleTypes.END_ROD
                spawn(level, particle, px, py, pz, 0.0, 0.03, 0.0)
            }
        }

        if (ctx.elapsedTicks == 0) {
            playSound(level, anchor.x, anchor.y, anchor.z, SoundEvents.BEACON_ACTIVATE, 0.85f, 1.1f)
            playSound(level, anchor.x, anchor.y, anchor.z, SoundEvents.AMETHYST_BLOCK_CHIME, 0.75f, 1.25f)
        }
    }

    private fun renderDimensionalCollapse(ctx: VfxClientContext, scale: Float, random: Random) {
        val level = ctx.level
        val anchor = ctx.anchor
        val t = ctx.easedProgress
        val currentRadius = ctx.radius * (1.0f - t).coerceAtLeast(0.05f)
        val count = (18 * scale).roundToInt().coerceAtLeast(4)
        val spin = ctx.elapsedTicks * 0.35

        for (i in 0 until count) {
            val angle = spin + (i.toDouble() / count) * 2.0 * PI
            val px = anchor.x + cos(angle) * currentRadius
            val pz = anchor.z + sin(angle) * currentRadius
            val py = anchor.y + 0.4 + (1.0 - t) * 2.0 * random.nextDouble()
            val vx = (anchor.x - px) * 0.12
            val vy = (anchor.y + 0.6 - py) * 0.08
            val vz = (anchor.z - pz) * 0.12
            val particle = when (i % 3) {
                0 -> ParticleTypes.REVERSE_PORTAL
                1 -> ParticleTypes.DRAGON_BREATH
                else -> ParticleTypes.WITCH
            }
            spawn(level, particle, px, py, pz, vx, vy, vz)
        }

        if (ctx.elapsedTicks == 0) {
            playSound(level, anchor.x, anchor.y, anchor.z, SoundEvents.BEACON_DEACTIVATE, 0.8f, 0.8f)
        } else if (ctx.elapsedTicks == ctx.durationTicks - 1) {
            playSound(level, anchor.x, anchor.y, anchor.z, SoundEvents.ENDERMAN_TELEPORT, 0.7f, 0.75f)
        }
    }

    private fun spawn(
        level: net.minecraft.world.level.Level,
        particle: ParticleOptions,
        x: Double,
        y: Double,
        z: Double,
        vx: Double,
        vy: Double,
        vz: Double,
    ) {
        level.addParticle(particle, x, y, z, vx, vy, vz)
    }

    private fun playSound(
        level: net.minecraft.world.level.Level,
        x: Double,
        y: Double,
        z: Double,
        sound: SoundEvent,
        volume: Float,
        pitch: Float,
    ) {
        if (level is ClientLevel) {
            level.playLocalSound(x, y, z, sound, SoundSource.AMBIENT, volume, pitch, false)
        }
    }
}
