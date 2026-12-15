package cn.xm1221.ideawork.platform;

import dev.architectury.injectables.annotations.ExpectPlatform;

/**
 * Loader-specific details used by the common Kotlin code. Implementations live in the
 * {@code cn.xm1221.ideawork.fabric} and {@code cn.xm1221.ideawork.forge} packages.
 */
public final class IdeaWorkExpectPlatform {
    private IdeaWorkExpectPlatform() {
    }

    @ExpectPlatform
    public static String platformName() {
        throw new AssertionError("This method should be replaced by Architectury");
    }

    @ExpectPlatform
    public static String modVersion() {
        throw new AssertionError("This method should be replaced by Architectury");
    }
}
