package cn.xm1221.ideawork.forge;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

/**
 * Forge entry point. This class must not touch any Kotlin class during construction: Kotlin for
 * Forge may not have initialized its language provider yet. The common bootstrap is invoked from
 * the common setup event instead.
 */
@Mod(IdeaWorkForge.MOD_ID)
public final class IdeaWorkForge {
    public static final String MOD_ID = "ideawork";

    @SuppressWarnings("removal")
    public IdeaWorkForge() {
        FMLJavaModLoadingContext.get().getModEventBus().addListener(IdeaWorkForgeEvents::onCommonSetup);
    }
}
