package cn.xm1221.ideawork.forge;

import cn.xm1221.ideawork.IdeaWork;
import cn.xm1221.ideawork.biome.runtime.IdeaWorkBiomeRuntime;
import cn.xm1221.ideawork.dimension.runtime.IdeaWorkDimensionRuntime;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;

final class IdeaWorkForgeEvents {
    private IdeaWorkForgeEvents() {
    }

    /**
     * Called from common setup (never from the mod constructor), so Kotlin for Forge has already
     * initialized its language provider before any Kotlin class is resolved.
     */
    static void onCommonSetup(FMLCommonSetupEvent event) {
        IdeaWorkDimensionRuntime.installBridge(ForgePlatformDimensionBridge.INSTANCE);
        IdeaWorkBiomeRuntime.installBridge(ForgePlatformDimensionBridge.INSTANCE);
        IdeaWork.initialize();
    }
}
