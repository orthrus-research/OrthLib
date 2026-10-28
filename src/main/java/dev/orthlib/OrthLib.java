package dev.orthlib;

import net.minecraftforge.fml.common.Mod;

/** Cleanroom library entry point. Presentation services are owned explicitly by their consumers. */
@Mod(modid = OrthLib.MOD_ID, name = "OrthLib", version = OrthLibBuild.VERSION,
    acceptedMinecraftVersions = "[1.12.2]", dependencies = "required-after:cleanroom@[" + OrthLibBuild.CLEANROOM + ",)",
    acceptableRemoteVersions = "*")
public final class OrthLib {
    public static final String MOD_ID = "orthlib";
}
