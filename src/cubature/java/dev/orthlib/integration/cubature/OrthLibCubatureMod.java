package dev.orthlib.integration.cubature;

import dev.orthlib.OrthLibBuild;
import dev.orthlib.minecraft.ticks.RandomTicks;
import dev.orthlib.minecraft.updates.ChunkUpdateService;
import io.github.opencubicchunks.cubicchunks.api.world.CubeWatchEvent;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorldServer;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * Binds OrthLib's random-tick participation to each cubic server world. The listener is added only while a
 * participant is registered, so Cubature's pass keeps its listener-free path otherwise. It also tells OrthLib's chunk
 * updates which cubes each player has.
 */
@Mod(modid = OrthLibCubatureMod.MOD_ID, name = "OrthLib Cubature integration", version = OrthLibBuild.VERSION,
    dependencies = "required-after:orthlib;required-after:cubicchunks", acceptableRemoteVersions = "*")
@Mod.EventBusSubscriber(modid = OrthLibCubatureMod.MOD_ID)
public final class OrthLibCubatureMod {
    public static final String MOD_ID = "orthlib_cubature";

    // Weak: a listener never reaches its world, so an unloaded world's entry lapses on its own. Nothing is
    // removed at unload, which can run on the dedicated server's shutdown thread, off the server thread.
    private static final Map<WorldServer, CubatureRandomTicks<WorldServer>> BOUND = new WeakHashMap<>();

    @Mod.EventHandler
    public void preInitialize(FMLPreInitializationEvent event) {
        ChunkUpdateService.linkCubes(new CubatureCubeLink());
    }

    /** Posted right after the cube's data was sent. The player may be on the way to another world, the cube is not. */
    @SubscribeEvent
    public static void cubeSent(CubeWatchEvent event) {
        var cube = event.getCube();
        World world = cube == null ? event.getPlayer().world : cube.getWorld();
        var at = event.getCubePos();
        ChunkUpdateService.cubeSent(world, event.getPlayer(), at.getX(), at.getY(), at.getZ());
    }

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

}
