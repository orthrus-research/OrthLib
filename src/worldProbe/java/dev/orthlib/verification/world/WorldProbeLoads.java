package dev.orthlib.verification.world;

import io.github.opencubicchunks.cubicchunks.api.world.CubeEvent;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/** Counts actual owner publication events without changing a provider or installing a transformer. */
public final class WorldProbeLoads implements AutoCloseable {
    private final World world;
    private int loads;

    WorldProbeLoads(World world) {
        this.world = world;
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void loaded(CubeEvent.Load event) {
        if (event.getCube().getWorld() == world) loads++;
    }

    int count() { return loads; }

    @Override public void close() { MinecraftForge.EVENT_BUS.unregister(this); }
}
