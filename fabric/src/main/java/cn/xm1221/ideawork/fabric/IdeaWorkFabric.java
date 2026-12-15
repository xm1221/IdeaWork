package cn.xm1221.ideawork.fabric;

import cn.xm1221.ideawork.IdeaWork;
import net.fabricmc.api.ModInitializer;

public final class IdeaWorkFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        IdeaWork.initialize();
    }
}
