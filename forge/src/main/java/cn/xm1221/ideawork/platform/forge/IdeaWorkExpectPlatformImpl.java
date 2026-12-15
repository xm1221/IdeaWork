package cn.xm1221.ideawork.platform.forge;

import net.minecraftforge.fml.ModList;

public final class IdeaWorkExpectPlatformImpl {
    private IdeaWorkExpectPlatformImpl() {
    }

    public static String platformName() {
        return "Forge";
    }

    public static String modVersion() {
        return ModList.get()
                .getModContainerById("ideawork")
                .map(container -> container.getModInfo().getVersion().toString())
                .orElse("unknown");
    }
}
