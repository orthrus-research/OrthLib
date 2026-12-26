package dev.orthlib.client.mesh;

import static dev.orthlib.client.mesh.CarrierFixture.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.mesh.MeshPart;
import dev.orthlib.api.mesh.PartLayer;
import dev.orthlib.api.mesh.PartSelection;
import dev.orthlib.api.mesh.PartSelector;
import dev.orthlib.api.render.RenderKey;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.common.property.IExtendedBlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SelectingModelTest {
    private static Carrier carrier;

    @BeforeAll static void bootstrap() {
        net.minecraft.init.Bootstrap.register();
        carrier = new Carrier();
    }

    @AfterEach void clearLayer() { ForgeHooksClient.setRenderLayer(null); }

    private static PartCatalog catalog() {
        return PartCatalog.bake(parts(), new Object(), sprites(), Map.of(), () -> { });
    }

    private static IBlockState keyed(int key) {
        return ((IExtendedBlockState) carrier.getDefaultState()).withProperty(KEY, key);
    }

    @Test void selectionIsPureAndJoinsOnce() {
        AtomicInteger calls = new AtomicInteger();
        PartSelector<Integer> counting = key -> { calls.incrementAndGet(); return SELECTOR.select(key); };
        IBakedModel model = catalog().model(KEY, counting, new LightFloorBakeTest.Sprite());
        ForgeHooksClient.setRenderLayer(BlockRenderLayer.SOLID);
        for (int key = 0; key < 3; key++) {
            IBlockState state = keyed(key);
            for (EnumFacing side : sides()) {
                assertSame(model.getQuads(state, side, 0), model.getQuads(keyed(key), side, 7), "key " + key + ", side " + side);
            }
        }
        assertEquals(3 * 7 * 2, calls.get(), "the selector is asked on every request");
        // Equal selections made apart share the join.
        PartSelector<Integer> fresh = key -> PartSelection.of(0, 1, 2);
        IBakedModel other = catalog().model(KEY, fresh, new LightFloorBakeTest.Sprite());
        assertSame(other.getQuads(keyed(0), null, 0), other.getQuads(keyed(1), null, 0));
    }

    @Test void selectionAllocatesNothingOnceWarm() {
        IBakedModel model = catalog().model(KEY, SELECTOR, new LightFloorBakeTest.Sprite());
        IBlockState[] states = {keyed(0), keyed(1), keyed(2), carrier.getDefaultState(), Blocks.STONE.getDefaultState(), null};
        EnumFacing[] sides = sides();
        BlockRenderLayer[] layers = {BlockRenderLayer.SOLID, BlockRenderLayer.CUTOUT_MIPPED, BlockRenderLayer.CUTOUT,
                BlockRenderLayer.TRANSLUCENT, null};
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long sink = 0;
        for (int round = 0; round < 3; round++) sink += requests(model, states, sides, layers);
        threads.getCurrentThreadAllocatedBytes();
        long before = threads.getCurrentThreadAllocatedBytes();
        sink += requests(model, states, sides, layers);
        long after = threads.getCurrentThreadAllocatedBytes();
        assertTrue(sink > 0);
        assertEquals(0, after - before, "bytes allocated by " + 200 * states.length * sides.length * layers.length + " requests");
    }

    private static long requests(IBakedModel model, IBlockState[] states, EnumFacing[] sides, BlockRenderLayer[] layers) {
        long quads = 0;
        for (int repeat = 0; repeat < 200; repeat++) {
            for (BlockRenderLayer layer : layers) {
                ForgeHooksClient.setRenderLayer(layer);
                for (IBlockState state : states) {
                    for (EnumFacing side : sides) quads += model.getQuads(state, side, repeat).size();
                }
            }
        }
        ForgeHooksClient.setRenderLayer(null);
        return quads;
    }

    @Test void eachLayerGetsItsOwnQuads() {
        PartCatalog catalog = catalog();
        IBakedModel model = catalog.model(KEY, SELECTOR, new LightFloorBakeTest.Sprite());
        IBakedModel[] single = new IBakedModel[3];
        for (int part = 0; part < 3; part++) {
            int only = part;
            single[part] = catalog.model(KEY, key -> PartSelection.of(only), new LightFloorBakeTest.Sprite());
        }
        IBlockState state = keyed(2);
        ForgeHooksClient.setRenderLayer(BlockRenderLayer.SOLID);
        assertEquals(concat(single[0].getQuads(state, null, 0), single[2].getQuads(state, null, 0)), model.getQuads(state, null, 0));
        assertEquals(5 + 1, model.getQuads(state, null, 0).size(), "five body faces and the floored face");
        assertEquals(1, model.getQuads(state, EnumFacing.UP, 0).size(), "the culled top");
        assertSame(List.of(), model.getQuads(state, EnumFacing.DOWN, 0));
        ForgeHooksClient.setRenderLayer(BlockRenderLayer.CUTOUT);
        assertEquals(1, model.getQuads(state, null, 0).size(), "the overlay");
        assertSame(List.of(), model.getQuads(state, EnumFacing.UP, 0));
        ForgeHooksClient.setRenderLayer(BlockRenderLayer.CUTOUT_MIPPED);
        for (EnumFacing side : sides()) assertSame(List.of(), model.getQuads(state, side, 0), "R-211: nothing drawn here");
        ForgeHooksClient.setRenderLayer(BlockRenderLayer.TRANSLUCENT);
        assertSame(List.of(), model.getQuads(state, null, 0));
        ForgeHooksClient.setRenderLayer(null);
        assertEquals(5 + 1 + 1, model.getQuads(state, null, 0).size(), "no layer: every quad");
        assertEquals(1, model.getQuads(state, EnumFacing.UP, 0).size());
        assertSame(List.of(), single[0].getQuads(keyed(0), EnumFacing.NORTH, 0));
    }

    @Test void noKeyReachesTheSelectorAsNull() {
        List<Integer> seen = new ArrayList<>();
        IBakedModel model = catalog().model(KEY, key -> { seen.add(key); return SELECTOR.select(key); },
                new LightFloorBakeTest.Sprite());
        model.getQuads(null, null, 0);
        model.getQuads(Blocks.STONE.getDefaultState(), null, 0);
        model.getQuads(carrier.getDefaultState(), null, 0);
        model.getQuads(keyed(1), null, 0);
        assertEquals(Arrays.asList(null, null, null, 1), seen);
    }

    @Test void oneListHoldsBothFormats() {
        List<MeshPart> parts = parts();
        IBakedModel model = catalog().model(KEY, SELECTOR, new LightFloorBakeTest.Sprite());
        List<BakedQuad> drawn = model.getQuads(keyed(2), null, 0);
        Object atlas = new Object();
        List<BakedQuad> expected = new ArrayList<>(MeshPlan.bake(parts.get(0).mesh(), atlas, sprites(), () -> { }).borrowModel(atlas).getQuads(null, null, 0));
        // With no layer current, the quads come by layer (SOLID: parts 0 and 2; then CUTOUT: part 1), each in part order.
        expected.addAll(MeshPlan.bake(parts.get(2).mesh(), atlas, sprites(), () -> { }).borrowModel(atlas).getQuads(null, null, 0));
        expected.addAll(MeshPlan.bake(parts.get(1).mesh(), atlas, sprites(), () -> { }).borrowModel(atlas).getQuads(null, null, 0));
        assertEquals(expected.size(), drawn.size());
        for (int index = 0; index < drawn.size(); index++) {
            assertArrayEquals(expected.get(index).getVertexData(), drawn.get(index).getVertexData(), "quad " + index);
            assertSame(expected.get(index).getFormat(), drawn.get(index).getFormat(), "quad " + index);
        }
        assertSame(DefaultVertexFormats.ITEM, drawn.getFirst().getFormat());
        assertSame(DefaultVertexFormats.BLOCK, drawn.get(5).getFormat());
        assertSame(DefaultVertexFormats.ITEM, drawn.getLast().getFormat());
    }

    @Test void refusals() {
        PartCatalog catalog = catalog();
        IBakedModel model = catalog.model(KEY, key -> PartSelection.of(0, 3), new LightFloorBakeTest.Sprite());
        assertThrows(IllegalArgumentException.class, () -> model.getQuads(keyed(0), null, 0), "a part not in the catalog");
        IBakedModel nulls = catalog.model(KEY, key -> null, new LightFloorBakeTest.Sprite());
        assertThrows(NullPointerException.class, () -> nulls.getQuads(keyed(0), null, 0));
        List<MeshPart> declared = List.of(new MeshPart(parts().get(0).mesh(), PartLayer.declared(new RenderKey("test:absent"))));
        assertThrows(IllegalArgumentException.class, () -> PartCatalog.bake(declared, new Object(), sprites(), Map.of(), () -> { }));
        assertThrows(IllegalArgumentException.class, () -> PartCatalog.bake(List.of(), new Object(), sprites(), Map.of(), () -> { }));
        assertThrows(NullPointerException.class, () -> PartCatalog.bake(parts(), new Object(), Map.of(), Map.of(), () -> { }));
        Runnable refuse = () -> { throw new IllegalStateException("not the owner"); };
        assertThrows(IllegalStateException.class, () -> PartCatalog.bake(parts(), new Object(), sprites(), Map.of(), refuse));
        assertEquals(3, catalog.partCount());
        assertEquals(6 + 1 + 1, catalog.quadCount());
    }

    static EnumFacing[] sides() {
        EnumFacing[] sides = new EnumFacing[7];
        System.arraycopy(EnumFacing.values(), 0, sides, 0, 6);
        return sides;
    }

    private static List<BakedQuad> concat(List<BakedQuad> first, List<BakedQuad> second) {
        List<BakedQuad> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    @Test void anItemModelCarriesItsTransforms() throws java.io.IOException {
        ItemTransforms standards = ItemTransforms.read(new GameResources());
        PartCatalog catalog = catalog();
        IBakedModel plain = catalog.model(KEY, SELECTOR, new LightFloorBakeTest.Sprite());
        assertSame(net.minecraft.client.renderer.block.model.ItemCameraTransforms.DEFAULT, plain.getItemCameraTransforms());
        int posed = 0;
        for (var transforms : List.of(standards.block(), standards.item(), standards.tool())) {
            IBakedModel model = catalog.model(KEY, SELECTOR, new LightFloorBakeTest.Sprite(), transforms);
            assertSame(transforms, model.getItemCameraTransforms());
            IBakedModel games = new net.minecraft.client.renderer.block.model.BuiltInModel(transforms,
                    net.minecraft.client.renderer.block.model.ItemOverrideList.NONE);
            for (var view : net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType.values()) {
                var ours = model.handlePerspective(view);
                var expected = ForgeHooksClient.handlePerspective(games, view);
                assertSame(model, ours.getLeft());
                assertEquals(expected.getRight(), ours.getRight(), view.toString());
                if (ours.getRight() != null) posed++;
                assertNull(plain.handlePerspective(view).getRight(), "the three-argument model poses nothing: " + view);
            }
        }
        assertTrue(posed >= 15, "most views of the three standards carry a pose: " + posed);
        assertThrows(NullPointerException.class, () -> catalog.model(KEY, SELECTOR, new LightFloorBakeTest.Sprite(), null));
        catalog.close();
        assertThrows(IllegalStateException.class,
                () -> catalog.model(KEY, SELECTOR, new LightFloorBakeTest.Sprite(), standards.block()));
    }
}
