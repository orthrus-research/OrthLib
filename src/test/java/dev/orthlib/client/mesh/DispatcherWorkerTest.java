package dev.orthlib.client.mesh;

import static dev.orthlib.client.mesh.CarrierFixture.*;
import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Field;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockModelShapes;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.ForgeHooksClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The selecting model drawn by the game's own {@link BlockRendererDispatcher}, on a worker thread with Forge's layer
 * set there, as a chunk rebuild draws it. The dispatcher's constructor reads the game instance's block atlas, so the
 * test gives it a bare instance, made without its constructor, holding only an atlas and settings. The model is looked
 * up through a {@link BlockModelShapes} that answers the carrier's model in place of the game's bake.
 */
class DispatcherWorkerTest {
    private static Carrier carrier;
    private static volatile IBakedModel current;
    private static BlockRendererDispatcher dispatcher;
    private static ExecutorService worker;
    private static Thread workerThread;

    @BeforeAll static void game() throws Exception {
        net.minecraft.init.Bootstrap.register();
        carrier = new Carrier();
        Minecraft minecraft = allocate(Minecraft.class);
        GameSettings settings = allocate(GameSettings.class);
        TextureMap atlas = new TextureMap("textures");
        set(Minecraft.class, minecraft, "gameSettings", settings);
        set(Minecraft.class, minecraft, "textureMapBlocks", atlas);
        set(Minecraft.class, null, "instance", minecraft);
        BlockModelShapes shapes = new BlockModelShapes(new ModelManager(atlas)) {
            @Override public IBakedModel getModelForState(IBlockState state) {
                assertSame(carrier, state.getBlock());
                return current;
            }
        };
        dispatcher = new BlockRendererDispatcher(shapes, new BlockColors());
        worker = Executors.newSingleThreadExecutor(task -> workerThread = new Thread(task, "orthlib-test-chunk-worker"));
    }

    @AfterAll static void stop() throws Exception {
        worker.shutdownNow();
        set(Minecraft.class, null, "instance", null);
    }

    @Test void theGamesDispatcherDrawsTheSelectedParts() throws Exception {
        PartCatalog catalog = PartCatalog.bake(parts(), new Object(), sprites(), Map.of(), () -> { });
        current = catalog.model(KEY, SELECTOR, new LightFloorBakeTest.Sprite());
        for (int key = 0; key < 3; key++) {
            for (int smooth = 0; smooth <= 2; smooth += 2) {
                Minecraft.getMinecraft().gameSettings.ambientOcclusion = smooth;
                for (BlockRenderLayer layer : new BlockRenderLayer[] {BlockRenderLayer.SOLID, BlockRenderLayer.CUTOUT,
                        BlockRenderLayer.TRANSLUCENT}) {
                    Drawn drawn = drawOnWorker(key, layer);
                    assertNotSame(Thread.currentThread(), drawn.thread);
                    assertSame(workerThread, drawn.thread);
                    List<BakedQuad> expected = expected(key, layer);
                    String where = "key " + key + ", " + layer + ", ao " + smooth;
                    assertEquals(!expected.isEmpty(), drawn.any, where);
                    assertEquals(expected.size() * 4, drawn.words.length / 7, where);
                    assertEquals(positionsAndUvs(expected), positionsAndUvs(drawn.words), where);
                }
            }
        }
        Minecraft.getMinecraft().gameSettings.ambientOcclusion = 0;
    }

    @Test void aReloadRetiresTheOldCatalog() throws Exception {
        Object firstAtlas = new Object();
        PartCatalog first = PartCatalog.bake(parts(), firstAtlas, sprites(), Map.of(), () -> { });
        current = first.model(KEY, SELECTOR, new LightFloorBakeTest.Sprite());
        assertEquals(7 * 4, drawOnWorker(2, BlockRenderLayer.SOLID).words.length / 7);

        // The reload: a new atlas generation and catalog, the old one closed while the worker still holds its model.
        Object secondAtlas = new Object();
        PartCatalog second = PartCatalog.bake(parts(), secondAtlas, sprites(), Map.of(), () -> { });
        first.close();
        Drawn stale = drawOnWorker(2, BlockRenderLayer.SOLID);
        assertFalse(stale.any, "the old model draws nothing");
        assertEquals(0, stale.words.length);
        assertFalse(first.isUsable(firstAtlas));
        assertFalse(first.isUsable(secondAtlas));
        assertThrows(IllegalStateException.class, () -> first.model(KEY, SELECTOR, new LightFloorBakeTest.Sprite()));

        current = second.model(KEY, SELECTOR, new LightFloorBakeTest.Sprite());
        assertTrue(second.isUsable(secondAtlas));
        assertFalse(second.isUsable(firstAtlas));
        assertEquals(7 * 4, drawOnWorker(2, BlockRenderLayer.SOLID).words.length / 7);
        second.close();
    }

    private record Drawn(int[] words, boolean any, Thread thread) { }

    private static Drawn drawOnWorker(int key, BlockRenderLayer layer) throws Exception {
        IBlockState state = carrier.getDefaultState();
        View view = new View(state, key);
        return worker.submit(() -> {
            ForgeHooksClient.setRenderLayer(layer);
            try {
                BufferBuilder buffer = new BufferBuilder(1 << 12);
                buffer.begin(7, DefaultVertexFormats.BLOCK);
                boolean any = dispatcher.renderBlock(state, ORIGIN, view, buffer);
                int[] words = new int[buffer.getVertexCount() * 7];
                IntBuffer ints = buffer.getByteBuffer().asIntBuffer();
                ints.get(words);
                buffer.finishDrawing();
                return new Drawn(words, any, Thread.currentThread());
            } finally {
                ForgeHooksClient.setRenderLayer(null);
            }
        }).get(30, TimeUnit.SECONDS);
    }

    /** Which parts each key draws and each part's layer, by hand: the fixture's table, not the model's. */
    private static final int[][] PARTS_BY_KEY = {{0}, {0, 1}, {0, 1, 2}};
    private static final BlockRenderLayer[] LAYER_OF_PART = {BlockRenderLayer.SOLID, BlockRenderLayer.CUTOUT, BlockRenderLayer.SOLID};

    /** The quads the selected parts draw in a layer, every face, each part baked alone by {@link MeshPlan}. */
    private static List<BakedQuad> expected(int key, BlockRenderLayer layer) {
        List<BakedQuad> quads = new ArrayList<>();
        Object atlas = new Object();
        for (int part : PARTS_BY_KEY[key]) {
            if (LAYER_OF_PART[part] != layer) continue;
            IBakedModel plan = MeshPlan.bake(parts().get(part).mesh(), atlas, sprites(), () -> { }).borrowModel(atlas);
            for (EnumFacing side : SelectingModelTest.sides()) quads.addAll(plan.getQuads(null, side, 0));
        }
        return quads;
    }

    /** Position and UV words of each vertex, sorted: the lighter rewrites colour and lightmap, and the order of faces. */
    private static List<String> positionsAndUvs(List<BakedQuad> quads) {
        List<String> all = new ArrayList<>();
        for (BakedQuad quad : quads) {
            int[] data = quad.getVertexData();
            for (int vertex = 0; vertex < 4; vertex++) all.add(vertexKey(data, vertex * 7, ORIGIN.getX(), ORIGIN.getY(), ORIGIN.getZ()));
        }
        all.sort(null);
        return all;
    }

    private static List<String> positionsAndUvs(int[] words) {
        List<String> all = new ArrayList<>();
        for (int at = 0; at < words.length; at += 7) all.add(vertexKey(words, at, 0, 0, 0));
        all.sort(null);
        return all;
    }

    private static String vertexKey(int[] words, int at, int dx, int dy, int dz) {
        return (Float.intBitsToFloat(words[at]) + dx) + "," + (Float.intBitsToFloat(words[at + 1]) + dy) + ","
                + (Float.intBitsToFloat(words[at + 2]) + dz) + "," + words[at + 4] + "," + words[at + 5];
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> type) throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        Field instance = unsafe.getDeclaredField("theUnsafe");
        instance.setAccessible(true);
        return (T) unsafe.getMethod("allocateInstance", Class.class).invoke(instance.get(null), type);
    }

    private static void set(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
