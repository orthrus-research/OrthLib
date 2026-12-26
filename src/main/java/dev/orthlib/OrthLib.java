package dev.orthlib;

import dev.orthlib.minecraft.challenge.ChallengeService;
import dev.orthlib.minecraft.updates.ChunkUpdateService;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerAboutToStartEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;
import org.jspecify.annotations.Nullable;

/**
 * Cleanroom library entry point. Presentation services are owned explicitly by their consumers. The challenge step and
 * the sending of chunk updates are run by OrthLib.
 */
@Mod(modid = OrthLib.MOD_ID, name = "OrthLib", version = OrthLibBuild.VERSION,
    acceptedMinecraftVersions = "[1.12.2]", dependencies = "required-after:cleanroom@[" + OrthLibBuild.CLEANROOM + "]",
    acceptableRemoteVersions = "*", guiFactory = "dev.orthlib.client.challenge.ChallengeSettings")
public final class OrthLib {
    public static final String MOD_ID = "orthlib";

    private @Nullable ChallengeService challenges;

    @Mod.EventHandler
    public void preInitialize(FMLPreInitializationEvent event) {
        challenges = ChallengeService.install(event.getModConfigurationDirectory().toPath());
        ChunkUpdateService.install();
    }

    @Mod.EventHandler
    public void serverAboutToStart(FMLServerAboutToStartEvent event) {
        if (challenges != null) challenges.serverStarting();
    }

    @Mod.EventHandler
    public void serverStopped(FMLServerStoppedEvent event) {
        if (challenges != null) challenges.serverStopped();
        ChunkUpdateService.serverStopped();
    }
}
