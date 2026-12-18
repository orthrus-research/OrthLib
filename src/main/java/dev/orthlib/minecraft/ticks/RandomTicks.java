package dev.orthlib.minecraft.ticks;

import dev.orthlib.api.ticks.PassIdentity;
import dev.orthlib.api.ticks.RandomTickParticipant;
import dev.orthlib.api.ticks.RandomTickPass;
import dev.orthlib.api.ticks.RandomTickRegistry;
import java.util.List;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.WorldServer;

/**
 * Random-tick participation for server worlds. Mods register participants here and never mix into an
 * owner's random-tick loop. OrthLib drives vanilla worlds itself; a cubic owner's OrthLib adapter drives its
 * worlds through {@link #ownerPass}. Passes and their statistics are confined to the server thread.
 */
public final class RandomTicks {

    private static final RandomTickRegistry<WorldServer, IBlockState> REGISTRY = new RandomTickRegistry<>();

    private RandomTicks() {}

    /**
     * Registers a participant for every server world; the lease removes it. A world's pass keeps the participants
     * it opened with, so a change reaches each world by its next world tick.
     */
    public static RandomTickRegistry<WorldServer, IBlockState>.Registration register(
            RandomTickParticipant<WorldServer, IBlockState> participant) {
        return REGISTRY.register(participant);
    }

    /** Whether any participant is registered; owners skip all OrthLib calls while none is. */
    public static boolean hasParticipants() {
        return !REGISTRY.isEmpty();
    }

    /**
     * For owner adapters: this world's pass for its current world tick, opened with the registry's snapshot on
     * first use in that tick.
     */
    public static RandomTickPass<WorldServer, IBlockState> ownerPass(WorldServer world) {
        requireServerThread(world);
        long tick = world.getTotalWorldTime();
        var holder = (RandomTickPassHolder) world;
        var pass = holder.orthlib$randomTickPass();
        if (pass == null || pass.identity().worldTick() != tick) {
            pass = RandomTickPass.open(REGISTRY, world, new PassIdentity(world.getSeed(), world.provider.getDimension(), tick),
                () -> requireServerThread(world));
            holder.orthlib$randomTickPass(pass);
        }
        return pass;
    }

    /** The counts of this world's latest pass, or an empty list before its first. */
    public static List<RandomTickPass.Statistics> latestStatistics(WorldServer world) {
        requireServerThread(world);
        var pass = ((RandomTickPassHolder) world).orthlib$randomTickPass();
        return pass == null ? List.of() : pass.statistics();
    }

    private static void requireServerThread(WorldServer world) {
        if (!world.getMinecraftServer().isCallingFromMinecraftThread()) {
            throw new IllegalStateException("Random-tick passes run only on the server thread");
        }
    }
}
