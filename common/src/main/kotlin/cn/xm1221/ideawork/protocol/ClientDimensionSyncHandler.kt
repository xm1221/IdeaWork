package cn.xm1221.ideawork.protocol

import cn.xm1221.ideawork.IdeaWork
import net.minecraft.client.Minecraft
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation

/**
 * Client-only handler for [DimensionSyncPacket].
 *
 * Kept in its own class and invoked exclusively inside `EnvExecutor.runInEnv(Env.CLIENT)` so
 * dedicated servers never load client classes.
 */
internal object ClientDimensionSyncHandler {
    fun applySync(added: List<ResourceLocation>, removed: List<ResourceLocation>) {
        val connection = Minecraft.getInstance().connection ?: return
        val levels = connection.levels()
        for (id in added) {
            if (id.namespace == IdeaWork.MOD_ID) {
                levels.add(ResourceKey.create(Registries.DIMENSION, id))
            }
        }
        for (id in removed) {
            if (id.namespace == IdeaWork.MOD_ID) {
                levels.remove(ResourceKey.create(Registries.DIMENSION, id))
            }
        }
    }
}
