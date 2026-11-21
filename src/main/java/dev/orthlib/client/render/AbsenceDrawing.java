package dev.orthlib.client.render;

import dev.orthlib.OrthLib;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/**
 * OrthLib's drawing of emissive contributions where no provider draws them: at the end of each world pass the
 * provider has not marked with {@link ProviderHandle#drawingContributions()}, every live contribution is drawn
 * plainly, without glow, through the game's own fixed-function drawing. Forge registers this class on the physical
 * client only, from its annotation, so the common mod entry point never links it. Its handler is called by the event
 * bus, not by mods.
 */
@Mod.EventBusSubscriber(modid = OrthLib.MOD_ID, value = Side.CLIENT)
public final class AbsenceDrawing {

    private AbsenceDrawing() {}

    /**
     * At the end of the world pass, after the event's other handlers: draws the contributions unless the provider
     * marked the pass, and clears the mark. An event posted off the client thread draws nothing.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void worldPassEnd(RenderWorldLastEvent event) {
        if (RenderInterface.onClientThread()) RenderInterface.endWorldPass(event.getPartialTicks());
    }
}
