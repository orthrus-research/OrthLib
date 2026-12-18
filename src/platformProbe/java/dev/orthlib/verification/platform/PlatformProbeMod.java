package dev.orthlib.verification.platform;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.SidedProxy;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;

/** Explicit development fixture, packaged separately from every production artifact. */
@Mod(modid = PlatformProbeMod.MOD_ID, name = "OrthLib Platform Probe", version = "1",
    dependencies = "required-after:orthlib", acceptableRemoteVersions = "*")
public final class PlatformProbeMod {
    public static final String MOD_ID = "orthlib_platform_probe";

    @SidedProxy(clientSide = "dev.orthlib.verification.platform.PlatformProbeClient",
        serverSide = "dev.orthlib.verification.platform.PlatformProbeCommon")
    public static PlatformProbeCommon proxy;

    @Mod.EventHandler
    public void initialized(FMLPostInitializationEvent event) {
        if (Boolean.getBoolean("orthlib.platform.enabled")) proxy.install();
    }

    @Mod.EventHandler
    public void serverStarted(FMLServerStartedEvent event) {
        if (Boolean.getBoolean("orthlib.platform.enabled")) proxy.serverStarted();
    }
}
