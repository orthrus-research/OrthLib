package dev.orthlib.verification.mesh;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.common.MinecraftForge;

/** Standalone isolated client fixture, excluded from production artifacts. */
@Mod(modid = MeshProbeMod.MOD_ID, name = "OrthLib Native Mesh Probe", version = "1",
    clientSideOnly = true, dependencies = "required-after:orthlib", acceptableRemoteVersions = "*")
public final class MeshProbeMod {
    public static final String MOD_ID = "orthlib_mesh_probe";

    @Mod.EventHandler
    public void beforeRegistries(FMLPreInitializationEvent event) {
        if (Boolean.getBoolean("orthlib.platform.enabled")) MinecraftForge.EVENT_BUS.register(MeshModels.INSTANCE);
    }

    @Mod.EventHandler
    public void initialized(FMLPostInitializationEvent event) {
        if (Boolean.getBoolean("orthlib.platform.enabled")) new MeshProbeClient().install();
    }
}
