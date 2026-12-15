package cn.xm1221.ideawork.platform.fabric;

import net.fabricmc.loader.api.FabricLoader;

public final class IdeaWorkExpectPlatformImpl {
    private IdeaWorkExpectPlatformImpl() {
    }

    public static String platformName() {
        return "Fabric";
    }

    public static String modVersion() {
        return FabricLoader.getInstance()
                .getModContainer("ideawork")
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }
}
