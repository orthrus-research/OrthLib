package dev.orthlib.verification.challenge;

import dev.orthlib.minecraft.challenge.Challenges;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.util.text.ChatType;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.apache.logging.log4j.LogManager;

/** Writes what this client was told about its challenges, as it was received, and what the player shows of it. */
@Mod.EventBusSubscriber(value = Side.CLIENT, modid = ChallengeProbeMod.MOD_ID)
public final class ReceivedOverlay {

    /** Off for pictures. */
    static boolean written = true;

    private ReceivedOverlay() {
    }

    @SubscribeEvent
    public static void overlay(RenderGameOverlayEvent.Text event) {
        if (!written) return;
        var game = Minecraft.getMinecraft();
        var told = Challenges.received();
        event.getLeft().add("Received by the client: " + (told.isEmpty() ? "nothing" : ""));
        told.forEach((challenge, status) -> event.getLeft().add(challenge.key() + " " + status));
        event.getLeft().add(String.format(Locale.ROOT, "%s, %s, health %.1f, x %.0f",
            game.isIntegratedServerRunning() ? "Single player" : "Remote server", game.world.getDifficulty(),
            game.player.getHealth(), game.player.posX));
        game.player.getActivePotionEffects().forEach(effect -> event.getLeft().add(effect.toString()));
    }

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent event) {
        if (event.getType() == ChatType.GAME_INFO) {
            LogManager.getLogger("OrthLib Challenge Probe").info("Shown: {}", event.getMessage().getUnformattedText());
        }
    }
}
