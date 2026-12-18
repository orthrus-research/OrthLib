package dev.orthlib.verification;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.SidedProxy;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;

/** Separate opt-in verification mod; excluded from every OrthLib runtime artifact. */
@Mod(modid = "orthlib_native_probe", name = "OrthLib Native Probe", version = "1",
    dependencies = "required-after:orthlib", acceptableRemoteVersions = "*")
public final class NativeProbeMod {
    @SidedProxy(clientSide = "dev.orthlib.verification.NativeProbeClient",
        serverSide = "dev.orthlib.verification.NativeProbeCommon")
    public static NativeProbeCommon proxy;

    @Mod.EventHandler
    public void initialized(FMLPostInitializationEvent event) {
        if (Boolean.getBoolean("orthlib.verify.enabled")) proxy.install();
    }
}
