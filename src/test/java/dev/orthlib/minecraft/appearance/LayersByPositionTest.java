package dev.orthlib.minecraft.appearance;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.Admission;
import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.api.render.GameLayer;
import dev.orthlib.api.render.LayerDefinition;
import dev.orthlib.api.render.LayerRole;
import dev.orthlib.api.render.RenderKey;
import dev.orthlib.api.render.RenderRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.common.util.EnumHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The guarded resolver of the layers a block draws in at one position. */
class LayersByPositionTest {

    private static final long GAME = 0b1111L;

    private final List<String> failures = new CopyOnWriteArrayList<>();
    private final RenderRegistry<IBlockState, Object> registry = new RenderRegistry<>(() -> {});
    private BiConsumer<String, Exception> game;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @BeforeEach
    void setUp() {
        game = LayerFailures.sink;
        LayerFailures.sink = (message, failure) -> failures.add(message);
    }

    @AfterEach
    void cleanUp() {
        LayerFailures.sink = game;
    }

    /** A block that narrows as the test says; a fresh one has not been reported. */
    private static final class Narrowing extends Block implements LayersByPosition {
        private final Consumer<LayerSet> narrowing;
        int calls;

        Narrowing(Consumer<LayerSet> narrowing) {
            super(Material.ROCK);
            this.narrowing = narrowing;
        }

        @Override
        public void narrowLayers(IBlockAccess world, BlockPos pos, IBlockState state, LayerSet layers) {
            assertNull(world);
            assertEquals(BlockPos.ORIGIN.up(), pos);
            assertSame(getDefaultState(), state);
            calls++;
            narrowing.accept(layers);
        }
    }

    // Neither the resolver nor these blocks read the world.
    private static long narrowed(Block block, long allowed, LayerSet scratch) {
        return LayersByPosition.narrowed(null, BlockPos.ORIGIN.up(), block.getDefaultState(), allowed, scratch);
    }

    private DeclaredLayer<IBlockState> declare(String path) {
        var definition = new LayerDefinition(new RenderKey("orthlib:" + path), LayerRole.PLAIN, GameLayer.CUTOUT, null);
        return ((Admission.Admitted<DeclaredLayer<IBlockState>>) registry.declare(definition, state -> true)).handle();
    }

    private static long declaredBit(int index) {
        return 1L << (32 + index);
    }

    @Test
    void aBlockWithoutTheInterfaceKeepsWhatItsStateAllows() {
        long allowed = GAME | declaredBit(0);
        assertEquals(allowed, narrowed(Blocks.STONE, allowed, new LayerSet(List.of())));
    }

    @Test
    void gameAndDeclaredLayersAreRemovedByTheirOwnBits() {
        var first = declare("first");
        var second = declare("second");
        var block = new Narrowing(layers -> {
            assertTrue(layers.has(BlockRenderLayer.CUTOUT));
            assertTrue(layers.has(second));
            layers.remove(BlockRenderLayer.CUTOUT);
            layers.remove(second);
            layers.remove(second);
            assertFalse(layers.has(BlockRenderLayer.CUTOUT));
            assertFalse(layers.has(second));
            assertTrue(layers.has(first));
            assertTrue(layers.has(BlockRenderLayer.SOLID));
        });
        long allowed = GAME | declaredBit(0) | declaredBit(1);
        long expected = allowed & ~(1L << BlockRenderLayer.CUTOUT.ordinal()) & ~declaredBit(1);
        assertEquals(expected, narrowed(block, allowed, new LayerSet(List.of(first, second))));
        assertEquals(1, block.calls);
        assertTrue(failures.isEmpty(), failures.toString());
    }

    @Test
    void aLayerThatWasNotAllowedIsNotThere() {
        var layer = declare("absent");
        var block = new Narrowing(layers -> {
            assertFalse(layers.has(BlockRenderLayer.TRANSLUCENT));
            assertFalse(layers.has(layer));
            layers.remove(BlockRenderLayer.TRANSLUCENT);
            layers.remove(layer);
        });
        assertEquals(1, narrowed(block, 1, new LayerSet(List.of(layer))));
        assertTrue(failures.isEmpty(), failures.toString());
    }

    @Test
    void theLastDeclaredLayerHasTheTopBit() {
        var declared = new ArrayList<DeclaredLayer<IBlockState>>();
        for (int i = 0; i < 32; i++) declared.add(declare("layer" + i));
        var block = new Narrowing(layers -> layers.remove(declared.get(31)));
        assertEquals(declaredBit(0), narrowed(block, declaredBit(0) | declaredBit(31), new LayerSet(declared)));
        declared.add(declared.getFirst());
        assertThrows(IllegalArgumentException.class, () -> new LayerSet(declared));
    }

    @Test
    void aGameLayerAnotherModAddedHasItsOrdinalsBit() {
        var added = EnumHelper.addEnum(BlockRenderLayer.class, "ORTHLIB_TEST", new Class<?>[] {String.class}, "Test");
        assertNotNull(added);
        assertTrue(added.ordinal() >= 4);
        var block = new Narrowing(layers -> {
            assertTrue(layers.has(added));
            layers.remove(added);
            assertFalse(layers.has(added));
        });
        long allowed = GAME | 1L << added.ordinal();
        assertEquals(GAME, narrowed(block, allowed, new LayerSet(List.of())));
        assertTrue(failures.isEmpty(), failures.toString());
    }

    @Test
    void aHandleTheProviderDoesNotKnowIsNotThereAndRemovesNothing() {
        var known = declare("known");
        var retired = declare("renewed");
        retired.close();
        var renewed = declare("renewed");
        var block = new Narrowing(layers -> {
            assertFalse(layers.has(retired));
            layers.remove(retired);
            assertTrue(layers.has(known));
            assertTrue(layers.has(renewed));
        });
        long allowed = GAME | declaredBit(0) | declaredBit(1);
        assertEquals(allowed, narrowed(block, allowed, new LayerSet(List.of(known, renewed))));
        assertTrue(failures.isEmpty(), failures.toString());
    }

    @Test
    void aThrowAfterARemovalKeepsEveryLayerAndIsReportedOncePerBlock() {
        Consumer<LayerSet> failing = layers -> {
            layers.remove(BlockRenderLayer.SOLID);
            throw new IllegalStateException("No tile");
        };
        var block = new Narrowing(failing);
        var other = new Narrowing(failing);
        var scratch = new LayerSet(List.of());
        for (int i = 0; i < 3; i++) assertEquals(GAME, narrowed(block, GAME, scratch));
        assertEquals(3, block.calls);
        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.getFirst().contains("threw"), failures.getFirst());
        for (int i = 0; i < 3; i++) assertEquals(GAME, narrowed(other, GAME, scratch));
        assertEquals(2, failures.size(), failures.toString());
    }

    @Test
    void aFailingReportChangesNothing() {
        LayerFailures.sink = (message, failure) -> {
            throw new IllegalStateException("The log is gone");
        };
        var block = new Narrowing(layers -> {
            throw new IllegalStateException("No tile");
        });
        assertEquals(GAME, narrowed(block, GAME, new LayerSet(List.of())));
    }

    @Test
    void anErrorIsNotCaught() {
        var block = new Narrowing(layers -> {
            throw new AssertionError("Fatal");
        });
        assertThrows(AssertionError.class, () -> narrowed(block, GAME, new LayerSet(List.of())));
        assertTrue(failures.isEmpty());
    }

    @Test
    void nothingCarriesOverWhenASetIsUsedAgain() {
        var layer = declare("reused");
        var scratch = new LayerSet(List.of(layer));
        var removes = new Narrowing(layers -> {
            layers.remove(BlockRenderLayer.SOLID);
            layers.remove(layer);
        });
        var keeps = new Narrowing(layers -> {});
        long allowed = GAME | declaredBit(0);
        assertEquals(allowed & ~1 & ~declaredBit(0), narrowed(removes, allowed, scratch));
        assertEquals(allowed, narrowed(keeps, allowed, scratch));
        assertEquals(1, narrowed(keeps, 1, scratch));
    }
}
