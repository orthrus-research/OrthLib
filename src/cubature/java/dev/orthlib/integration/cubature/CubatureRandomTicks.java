package dev.orthlib.integration.cubature;

import dev.orthlib.api.ticks.RandomTickPass;
import dev.orthlib.api.ticks.SectionPosition;
import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.minecraft.ticks.RandomTicks;
import io.github.opencubicchunks.cubicchunks.api.world.ICube;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicRandomTickListener;
import java.util.Objects;
import java.util.function.Function;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

/**
 * Drives OrthLib's random-tick participation in one cubic world through Cubature's public listener API: each
 * cube Cubature would tick is a section of the world's pass, and each position Cubature draws is a draw. One
 * instance per world, on its server thread.
 */
public final class CubatureRandomTicks<W> implements ICubicRandomTickListener {

    private final Function<World, RandomTickPass<W, IBlockState>> passes;
    // A flag, not the pass: the listener must not reach its world, so the adapter's weak binding can lapse.
    private boolean admitted;

    CubatureRandomTicks(Function<World, RandomTickPass<W, IBlockState>> passes) {
        this.passes = Objects.requireNonNull(passes);
    }

    /** The listener for a server world, reporting to {@link RandomTicks#ownerPass}. */
    public static CubatureRandomTicks<WorldServer> forServerWorld() {
        return new CubatureRandomTicks<>(world -> RandomTicks.ownerPass((WorldServer) world));
    }

    @Override
    public boolean admitCube(World world, ICube cube) {
        admitted = false;
        var pass = passes.apply(world);
        if (!pass.active()) return true;
        if (!pass.section(new SectionPosition(cube.getX(), cube.getY(), cube.getZ()))) return false;
        admitted = true;
        return true;
    }

    @Override
    public boolean onDraw(World world, ICube cube, BlockPos pos, IBlockState state) {
        return !admitted || passes.apply(world).draw(new BlockPosition(pos.getX(), pos.getY(), pos.getZ()), state);
    }
}
