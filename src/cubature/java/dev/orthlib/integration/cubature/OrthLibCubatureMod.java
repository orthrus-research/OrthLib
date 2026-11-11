package dev.orthlib.integration.cubature;

import dev.orthlib.OrthLibBuild;
import dev.orthlib.minecraft.ticks.RandomTicks;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorldServer;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * Binds OrthLib's random-tick participation to each cubic server world. The listener is added only while a
 * participant is registered, so Cubature's pass keeps its listener-free path otherwise.
 */
@Mod(modid = OrthLibCubatureMod.MOD_ID, name = "OrthLib Cubature integration", version = OrthLibBuild.VERSION,
    dependencies = "required-after:orthlib;required-after:cubicchunks", acceptableRemoteVersions = "*")
@Mod.EventBusSubscriber(modid = OrthLibCubatureMod.MOD_ID)
public final class OrthLibCubatureMod {
    public static final String MOD_ID = "orthlib_cubature";

    private static final Map<WorldServer, CubatureRandomTicks<WorldServer>> BOUND = new WeakHashMap<>();

    /** Before the world's tick, so a change applies to that tick's pass. */
    @SubscribeEvent
    public static void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.START || !(event.world instanceof WorldServer world)
                || !((ICubicWorld) world).isCubicWorld()) return;
        boolean wanted = RandomTicks.hasParticipants();
        var bound = BOUND.get(world);
        if (wanted && bound == null) {
            var listener = CubatureRandomTicks.forServerWorld();
            ((ICubicWorldServer) world).addRandomTickListener(listener);
            BOUND.put(world, listener);
        } else if (!wanted && bound != null) {
            ((ICubicWorldServer) world).removeRandomTickListener(bound);
            BOUND.remove(world);
        }
    }

    @SubscribeEvent
    public static void worldUnload(WorldEvent.Unload event) {
        if (!(event.getWorld() instanceof WorldServer world)) return;
        var bound = BOUND.remove(world);
        if (bound != null) ((ICubicWorldServer) world).removeRandomTickListener(bound);
    }
}
