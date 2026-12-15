package cn.xm1221.ideawork.forge;

import cn.xm1221.ideawork.IdeaWork;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;

final class IdeaWorkForgeEvents {
    private IdeaWorkForgeEvents() {
    }

    static void onCommonSetup(FMLCommonSetupEvent event) {
        IdeaWork.initialize();
    }
}
