package cn.xm1221.ideawork.fabric;

import cn.xm1221.ideawork.IdeaWork;
import cn.xm1221.ideawork.biome.runtime.IdeaWorkBiomeRuntime;
import cn.xm1221.ideawork.dimension.runtime.IdeaWorkDimensionRuntime;
import net.fabricmc.api.ModInitializer;

public final class IdeaWorkFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        IdeaWorkDimensionRuntime.installBridge(FabricPlatformDimensionBridge.INSTANCE);
        IdeaWorkBiomeRuntime.installBridge(FabricPlatformDimensionBridge.INSTANCE);
        IdeaWork.initialize();
    }
}
