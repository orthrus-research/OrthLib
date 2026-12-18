package dev.orthlib.client.mesh;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.renderer.block.model.ItemTransformVec3f;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

/**
 * N7 against two oracles: the game's own {@link ModelBlock#getAllTransforms} over its model files, parents linked by
 * hand, and an independent reading of the same files with plain Gson by the rules the game's deserializers follow.
 */
// ItemTransformVec3f and getTransform are the game's own; Forge marks them deprecated.
@SuppressWarnings("deprecation")
class ItemTransformsTest {
    /** The eight views, each with the key a model file names it by. */
    static final Map<TransformType, String> VIEWS = Map.of(
            TransformType.THIRD_PERSON_LEFT_HAND, "thirdperson_lefthand",
            TransformType.THIRD_PERSON_RIGHT_HAND, "thirdperson_righthand",
            TransformType.FIRST_PERSON_LEFT_HAND, "firstperson_lefthand",
            TransformType.FIRST_PERSON_RIGHT_HAND, "firstperson_righthand",
            TransformType.HEAD, "head", TransformType.GUI, "gui", TransformType.GROUND, "ground",
            TransformType.FIXED, "fixed");
    private static final Map<String, String> RIGHT_OF = Map.of(
            "thirdperson_lefthand", "thirdperson_righthand", "firstperson_lefthand", "firstperson_righthand");

    @Test void theStandardsAreTheGamesOwn() throws IOException {
        GameResources game = new GameResources();
        ItemTransforms standards = ItemTransforms.read(game);
        Map<ResourceLocation, ItemCameraTransforms> read = Map.of(ItemTransforms.BLOCK, standards.block(),
                ItemTransforms.ITEM, standards.item(), ItemTransforms.TOOL, standards.tool());
        for (var entry : read.entrySet()) {
            ItemCameraTransforms games = gamesOwn(game, entry.getKey());
            for (TransformType view : VIEWS.keySet()) {
                assertEqual(games.getTransform(view), entry.getValue().getTransform(view), entry.getKey() + " " + view);
                assertEqual(byGson(game, entry.getKey(), VIEWS.get(view)), entry.getValue().getTransform(view),
                        entry.getKey() + " " + view);
            }
        }
        // The standards differ from one another and from the identity where the game's files say they do.
        assertFalse(same(standards.block().gui, ItemTransformVec3f.DEFAULT));
        assertTrue(same(standards.block().thirdperson_right, standards.block().thirdperson_left),
                "block.json sets no left hand, so it takes the right");
        assertFalse(same(standards.tool().thirdperson_right, standards.item().thirdperson_right));
        assertTrue(same(standards.tool().ground, standards.item().ground), "handheld takes ground from generated");
    }

    @Test void aPackThatReplacesAParentIsRead() throws IOException {
        String block = """
                {"display": {"gui": {"rotation": [10, 20, 30], "translation": [16, -32, 200], "scale": [0.5, 9, -0.25]},
                             "firstperson_righthand": {"rotation": [0, 90, 0]}}}
                """;
        GameResources pack = new GameResources(Map.of(file(ItemTransforms.BLOCK), block));
        ResourceLocation thin = new ResourceLocation("minecraft", "block/thin_block");
        for (ResourceLocation model : List.of(ItemTransforms.BLOCK, thin)) {
            ItemCameraTransforms read = ItemTransforms.read(pack, model);
            for (TransformType view : VIEWS.keySet()) {
                assertEqual(byGson(pack, model, VIEWS.get(view)), read.getTransform(view), model + " " + view);
            }
        }
        ItemCameraTransforms replaced = ItemTransforms.read(pack, ItemTransforms.BLOCK);
        assertEquals(1, replaced.gui.translation.x);
        assertEquals(-2, replaced.gui.translation.y);
        assertEquals(5, replaced.gui.translation.z, "translation is clamped to five blocks");
        assertEquals(4, replaced.gui.scale.y, "scale is clamped to four");
        assertTrue(same(ItemTransformVec3f.DEFAULT, replaced.ground), "the replaced file no longer sets ground");
        assertFalse(same(ItemTransforms.read(new GameResources()).block().gui, replaced.gui));
    }

    @Test void anyModelReadsTheSameWay() throws IOException {
        GameResources game = new GameResources();
        for (String path : List.of("item/handheld_rod", "block/thin_block", "block/cube_all", "item/generated")) {
            ResourceLocation model = new ResourceLocation("minecraft", path);
            ItemCameraTransforms read = ItemTransforms.read(game, model);
            ItemCameraTransforms games = gamesOwn(game, model);
            for (TransformType view : VIEWS.keySet()) {
                assertEqual(games.getTransform(view), read.getTransform(view), path + " " + view);
                assertEqual(byGson(game, model, VIEWS.get(view)), read.getTransform(view), path + " " + view);
            }
        }
    }

    @Test void refusals() {
        ResourceLocation a = new ResourceLocation("probe", "item/a"), b = new ResourceLocation("probe", "item/b");
        GameResources cycle = new GameResources(Map.of(file(a), "{\"parent\": \"probe:item/b\"}",
                file(b), "{\"parent\": \"probe:item/a\"}"));
        assertThrows(IllegalArgumentException.class, () -> ItemTransforms.read(cycle, a));
        GameResources orphan = new GameResources(Map.of(file(a), "{\"parent\": \"minecraft:block/nothing\"}"));
        assertThrows(FileNotFoundException.class, () -> ItemTransforms.read(orphan, a));
        assertThrows(FileNotFoundException.class,
                () -> ItemTransforms.read(new GameResources(), new ResourceLocation("minecraft", "block/nothing")));
        assertThrows(IllegalArgumentException.class,
                () -> ItemTransforms.read(new GameResources(), new ResourceLocation("minecraft", "builtin/generated")));
        assertThrows(NullPointerException.class, () -> ItemTransforms.read(null, ItemTransforms.BLOCK));
    }

    @Test void eachViewAsAnAffineIsWhatTheGameApplies() throws Exception {
        ItemTransforms standards = ItemTransforms.read(new GameResources());
        java.lang.reflect.Field field = net.minecraftforge.client.ForgeHooksClient.class.getDeclaredField("flipX");
        field.setAccessible(true);
        javax.vecmath.Matrix4f flip = (javax.vecmath.Matrix4f) field.get(null);
        int posed = 0, mirrored = 0;
        for (ItemCameraTransforms transforms : List.of(standards.block(), standards.item(), standards.tool())) {
            var games = new net.minecraft.client.renderer.block.model.BuiltInModel(transforms,
                    net.minecraft.client.renderer.block.model.ItemOverrideList.NONE);
            for (TransformType view : TransformType.values()) {
                // ForgeHooksClient.handleCameraTransforms: the model's matrix, mirrored on both sides for a left hand.
                javax.vecmath.Matrix4f applied = net.minecraftforge.client.ForgeHooksClient.handlePerspective(games, view)
                        .getRight();
                dev.orthlib.api.geometry.Affine3 affine = standards.affine(transforms, view);
                assertEquals(ItemTransforms.toAffine(transforms, view), affine);
                if (applied == null) {
                    assertEquals(dev.orthlib.api.geometry.Affine3.identity(), affine, view.toString());
                    continue;
                }
                posed++;
                javax.vecmath.Matrix4f matrix = new javax.vecmath.Matrix4f(applied);
                boolean left = view == TransformType.FIRST_PERSON_LEFT_HAND || view == TransformType.THIRD_PERSON_LEFT_HAND;
                if (left) {
                    matrix.mul(flip, matrix);
                    matrix.mul(matrix, flip);
                }
                for (int row = 0; row < 3; row++) {
                    for (int column = 0; column < 4; column++) {
                        assertEquals((double) matrix.getElement(row, column), affine.coefficient(row * 4 + column),
                                view + " " + row + "," + column);
                    }
                }
                assertEquals(0, matrix.m30); assertEquals(0, matrix.m31); assertEquals(0, matrix.m32);
                assertEquals(1, matrix.m33);
                if (left && !ItemTransforms.toAffine(transforms, view).equals(dev.orthlib.api.geometry.Affine3.of(
                        applied.m00, applied.m01, applied.m02, applied.m03, applied.m10, applied.m11, applied.m12,
                        applied.m13, applied.m20, applied.m21, applied.m22, applied.m23))) mirrored++;
            }
        }
        assertTrue(posed >= 15, "views with a pose: " + posed);
        // A pose with no x rotation or x shift is its own mirror; the others are not.
        assertTrue(mirrored >= 3, "left-hand views the mirror changes: " + mirrored);
    }

    @Test void askingForAViewAllocatesNothing() throws IOException {
        ItemTransforms standards = ItemTransforms.read(new GameResources());
        ItemCameraTransforms[] all = {standards.block(), standards.item(), standards.tool()};
        TransformType[] views = TransformType.values();
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        long sink = 0;
        for (int round = 0; round < 3; round++) sink += ask(standards, all, views);
        threads.getCurrentThreadAllocatedBytes();
        long before = threads.getCurrentThreadAllocatedBytes();
        sink += ask(standards, all, views);
        long after = threads.getCurrentThreadAllocatedBytes();
        assertTrue(sink != 0);
        assertEquals(0, after - before);
        assertThrows(IllegalArgumentException.class,
                () -> standards.affine(ItemTransforms.read(new GameResources()).block(), TransformType.GUI));
        assertThrows(IllegalArgumentException.class, () -> standards.affine(ItemCameraTransforms.DEFAULT, TransformType.GUI));
    }

    private static long ask(ItemTransforms standards, ItemCameraTransforms[] all, TransformType[] views) {
        long sink = 0;
        for (int round = 0; round < 1000; round++) {
            for (ItemCameraTransforms transforms : all) {
                for (TransformType view : views) sink += Double.doubleToRawLongBits(standards.affine(transforms, view).coefficient(0));
            }
        }
        return sink;
    }

    @Test void theCurrentSnapshotIsRefusedBeforeTheFirstLoad() throws IOException {
        ItemTransforms.forget();
        try {
            assertThrows(IllegalStateException.class, ItemTransforms::current);
            ItemTransforms.load(new GameResources());
            ItemTransforms current = ItemTransforms.current();
            ItemTransforms fresh = ItemTransforms.read(new GameResources());
            for (TransformType view : VIEWS.keySet()) {
                assertTrue(same(fresh.block().getTransform(view), current.block().getTransform(view)));
                assertTrue(same(fresh.tool().getTransform(view), current.tool().getTransform(view)));
            }
            GameResources broken = new GameResources(Map.of(file(ItemTransforms.BLOCK), "{\"parent\": \"block/nothing\"}"));
            ItemTransforms.load(broken);
            IllegalStateException refused = assertThrows(IllegalStateException.class, ItemTransforms::current);
            assertInstanceOf(FileNotFoundException.class, refused.getCause());
            ItemTransforms.load(new GameResources());
            assertNotSame(current, ItemTransforms.current(), "each load is a new snapshot");
        } finally {
            ItemTransforms.forget();
        }
    }

    static ResourceLocation file(ResourceLocation model) {
        return new ResourceLocation(model.getNamespace(), "models/" + model.getPath() + ".json");
    }

    /** The game's own resolution: each file through its deserializer, parents set by hand, then getAllTransforms. */
    static ItemCameraTransforms gamesOwn(GameResources resources, ResourceLocation model) throws IOException {
        ModelBlock child = null, first = null;
        for (ResourceLocation at = model; at != null && !at.getPath().startsWith("builtin/"); ) {
            ModelBlock read = ModelBlock.deserialize(new StringReader(resources.text(file(at))));
            if (child != null) child.parent = read;
            if (first == null) first = read;
            child = read;
            at = read.getParentLocation();
        }
        return first.getAllTransforms();
    }

    /** One view by plain Gson: the nearest file that sets it (a left hand set by its right), sixteenths and clamps. */
    static float[][] byGson(GameResources resources, ResourceLocation model, String key) throws IOException {
        for (ResourceLocation at = model; at != null && !at.getPath().startsWith("builtin/"); ) {
            JsonObject json = JsonParser.parseString(resources.text(file(at))).getAsJsonObject();
            JsonObject display = json.has("display") ? json.getAsJsonObject("display") : new JsonObject();
            String own = display.has(key) ? key : RIGHT_OF.containsKey(key) && display.has(RIGHT_OF.get(key)) ? RIGHT_OF.get(key) : null;
            if (own != null) {
                JsonObject view = display.getAsJsonObject(own);
                float[] rotation = triple(view, "rotation", 0), translation = triple(view, "translation", 0);
                float[] scale = triple(view, "scale", 1);
                for (int i = 0; i < 3; i++) {
                    translation[i] = Math.clamp(translation[i] * 0.0625f, -5f, 5f);
                    scale[i] = Math.clamp(scale[i], -4f, 4f);
                }
                return new float[][] {rotation, translation, scale};
            }
            at = json.has("parent") ? new ResourceLocation(json.get("parent").getAsString()) : null;
        }
        return new float[][] {{0, 0, 0}, {0, 0, 0}, {1, 1, 1}};
    }

    private static float[] triple(JsonObject view, String name, float otherwise) {
        if (!view.has(name)) return new float[] {otherwise, otherwise, otherwise};
        JsonArray array = view.getAsJsonArray(name);
        return new float[] {array.get(0).getAsFloat(), array.get(1).getAsFloat(), array.get(2).getAsFloat()};
    }

    private static void assertEqual(ItemTransformVec3f expected, ItemTransformVec3f actual, String what) {
        assertEqual(components(expected), actual, what);
    }

    static boolean same(ItemTransformVec3f a, ItemTransformVec3f b) {
        return java.util.Arrays.deepEquals(components(a), components(b));
    }

    static float[][] components(ItemTransformVec3f t) {
        return new float[][] {{t.rotation.x, t.rotation.y, t.rotation.z}, {t.translation.x, t.translation.y, t.translation.z},
                {t.scale.x, t.scale.y, t.scale.z}};
    }

    private static void assertEqual(float[][] expected, ItemTransformVec3f actual, String what) {
        assertArrayEquals(expected[0], new float[] {actual.rotation.x, actual.rotation.y, actual.rotation.z}, what + " rotation");
        assertArrayEquals(expected[1], new float[] {actual.translation.x, actual.translation.y, actual.translation.z},
                what + " translation");
        assertArrayEquals(expected[2], new float[] {actual.scale.x, actual.scale.y, actual.scale.z}, what + " scale");
    }
}
