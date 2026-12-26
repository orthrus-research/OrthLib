package dev.orthlib.minecraft.appearance;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The guarded resolver of what a block shows. */
class BlockAppearanceTest {

    private final List<String> failures = new CopyOnWriteArrayList<>();
    private BiConsumer<String, @Nullable Exception> game;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @BeforeEach
    void setUp() {
        game = AppearanceFailures.sink;
        AppearanceFailures.sink = (message, failure) -> failures.add(message);
    }

    @AfterEach
    void cleanUp() {
        AppearanceFailures.sink = game;
    }

    /** A block that shows what the test says; a fresh one has not been reported. */
    private static final class Covered extends Block implements BlockAppearance {
        private final Supplier<IBlockState> answer;
        final AtomicInteger calls = new AtomicInteger();
        @Nullable BlockPos asker;
        @Nullable IBlockState askerState;

        Covered(Supplier<IBlockState> answer) {
            super(Material.ROCK);
            this.answer = answer;
        }

        @Override
        public IBlockState appearance(IBlockAccess world, BlockPos pos, IBlockState state, EnumFacing face,
                @Nullable BlockPos queryPos, @Nullable IBlockState queryState) {
            assertEquals(BlockPos.ORIGIN, pos);
            assertEquals(EnumFacing.NORTH, face);
            calls.incrementAndGet();
            asker = queryPos;
            askerState = queryState;
            return answer.get();
        }
    }

    // Neither the resolver nor these blocks read the world.
    private static IBlockState shown(IBlockState state, @Nullable BlockPos queryPos, @Nullable IBlockState queryState) {
        return BlockAppearance.shown(null, BlockPos.ORIGIN, state, EnumFacing.NORTH, queryPos, queryState);
    }

    @Test
    void aBlockWithoutTheInterfaceShowsItsState() {
        IBlockState stone = Blocks.STONE.getDefaultState();
        assertSame(stone, shown(stone, null, null));
    }

    @Test
    void theAppearanceIsAskedOnceWithTheQuerierAndNotChained() {
        var inner = new Covered(Blocks.DIRT::getDefaultState);
        var outer = new Covered(inner::getDefaultState);
        var querier = BlockPos.ORIGIN.up();
        IBlockState asking = Blocks.STONE.getDefaultState();
        assertSame(inner.getDefaultState(), shown(outer.getDefaultState(), querier, asking));
        assertEquals(1, outer.calls.get());
        assertEquals(0, inner.calls.get());
        assertEquals(querier, outer.asker);
        assertSame(asking, outer.askerState);
        assertTrue(failures.isEmpty());
    }

    @Test
    void aThrowingAppearanceShowsTheStateAndIsReportedOnce() {
        var block = new Covered(() -> {
            throw new IllegalStateException("No tile");
        });
        var state = block.getDefaultState();
        for (int i = 0; i < 3; i++) assertSame(state, shown(state, null, null));
        assertEquals(3, block.calls.get());
        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.getFirst().contains("threw"), failures.getFirst());
    }

    @Test
    void aNullAppearanceShowsTheStateAndIsReportedOnce() {
        var block = new Covered(() -> null);
        var state = block.getDefaultState();
        for (int i = 0; i < 3; i++) assertSame(state, shown(state, null, null));
        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.getFirst().contains("returned null"), failures.getFirst());
    }

    @Test
    void theReportIsMadeOnceForABlockWhenThreadsAskTogether() throws Exception {
        var blocks = new ArrayList<Covered>();
        for (int i = 0; i < 256; i++) blocks.add(new Covered(() -> null));
        var start = new CyclicBarrier(4);
        var failure = new AtomicReference<Throwable>();
        var threads = new ArrayList<Thread>();
        for (int i = 0; i < 4; i++) {
            var thread = new Thread(() -> {
                try {
                    for (var block : blocks) {
                        start.await();
                        shown(block.getDefaultState(), null, null);
                    }
                } catch (Throwable caught) {
                    failure.set(caught);
                    start.reset();
                }
            });
            thread.start();
            threads.add(thread);
        }
        for (var thread : threads) thread.join();
        assertNull(failure.get());
        assertEquals(blocks.size(), failures.size(), "One report for each block");
    }

    @Test
    void aFailingReportChangesNothing() {
        AppearanceFailures.sink = (message, failure) -> {
            throw new IllegalStateException("The log is gone");
        };
        var block = new Covered(() -> null);
        assertSame(block.getDefaultState(), shown(block.getDefaultState(), null, null));
    }

    @Test
    void anErrorIsNotCaught() {
        var block = new Covered(() -> {
            throw new AssertionError("Fatal");
        });
        assertThrows(AssertionError.class, () -> shown(block.getDefaultState(), null, null));
        assertTrue(failures.isEmpty());
    }
}
