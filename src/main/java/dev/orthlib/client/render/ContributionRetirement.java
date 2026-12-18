package dev.orthlib.client.render;

import dev.orthlib.OrthLib;
import net.minecraft.world.World;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

/**
 * OrthLib's client-side retirement of emissive contributions. Forge registers this class on the physical client only,
 * from its annotation, so the common mod entry point never links it. Its handlers are called by the event bus, not
 * by mods.
 */
@Mod.EventBusSubscriber(modid = OrthLib.MOD_ID, value = Side.CLIENT)
public final class ContributionRetirement {

    private ContributionRetirement() {}

    /** At the end of each client tick, retires contributions whose source's {@code valid()} answers false. */
    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) RenderInterface.retireInvalid();
    }

    /**
     * When a client world unloads, retires the contributions whose source names it. Server worlds of an integrated
     * server unload on the server thread and are left alone; a client world unloads on the client thread.
     */
    @SubscribeEvent
    public static void worldUnload(WorldEvent.Unload event) {
        World world = event.getWorld();
        if (world.isRemote && RenderInterface.onClientThread()) RenderInterface.retireWorld(world);
    }
}
