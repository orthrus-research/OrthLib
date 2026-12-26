package dev.orthlib.client.mesh;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.ParticleBreaking;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.ItemModelMesher;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.BuiltInModel;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

/**
 * An item drawn by the item-stack renderer, through the game's own particle path: {@code ItemModelMesher.getParticleIcon},
 * which every item-crack particle asks (eating, a tool breaking, a thrown item's hit), and {@code ParticleBreaking}, which
 * draws with the sprite it answers. The game is a bare instance, made without its constructor, whose item renderer
 * answers a mesher that maps every stack to the test's model.
 */
class BuiltInItemModelTest {
    private static IBakedModel model;

    @BeforeAll static void bootstrap() throws Exception {
        net.minecraft.init.Bootstrap.register();
        Minecraft minecraft = allocate(Minecraft.class);
        set(Minecraft.class, null, "instance", minecraft);
        set(Minecraft.class, minecraft, "renderItem", allocate(Renderer.class));
    }

    @AfterAll static void release() throws Exception { set(Minecraft.class, null, "instance", null); }

    @Test void theGamesBuiltInModelGivesItemParticlesNoSprite() throws IOException {
        model = new BuiltInModel(ItemTransforms.read(new GameResources()).block(), ItemOverrideList.NONE);
        assertNull(model.getParticleTexture());
        assertNull(Minecraft.getMinecraft().getRenderItem().getItemModelMesher().getParticleIcon(Items.IRON_PICKAXE));
        // With no sprite, the particle draws a corner of the block atlas: the first sixteenth, with its jitter.
        for (float[] uv : crack(Items.IRON_PICKAXE)) {
            assertTrue(uv[0] >= 0 && uv[0] <= 1 / 16f && uv[1] >= 0 && uv[1] <= 1 / 16f, uv[0] + ", " + uv[1]);
        }
    }

    @Test void orthLibsBuiltInModelGivesItsSprite() throws IOException {
        ItemCameraTransforms block = ItemTransforms.read(new GameResources()).block();
        TextureAtlasSprite sprite = new LightFloorBakeTest.Sprite();
        BuiltInItemModel built = new BuiltInItemModel(block, sprite);
        model = built;
        assertSame(sprite, built.getParticleTexture());
        assertSame(sprite, Minecraft.getMinecraft().getRenderItem().getItemModelMesher().getParticleIcon(Items.IRON_PICKAXE));
        for (float[] uv : crack(Items.IRON_PICKAXE)) {
            assertTrue(uv[0] >= sprite.getMinU() && uv[0] <= sprite.getMaxU(), "u " + uv[0]);
            assertTrue(uv[1] >= sprite.getMinV() && uv[1] <= sprite.getMaxV(), "v " + uv[1]);
        }
        // Otherwise the game's: no quads, the item-stack renderer, its transforms, no overrides.
        assertTrue(built.isBuiltInRenderer());
        assertTrue(built.getQuads(null, null, 0).isEmpty());
        assertSame(block, built.getItemCameraTransforms());
        assertSame(ItemOverrideList.NONE, built.getOverrides());
        BuiltInModel games = new BuiltInModel(block, ItemOverrideList.NONE);
        assertEquals(games.isGui3d(), built.isGui3d());
        assertEquals(games.isAmbientOcclusion(), built.isAmbientOcclusion());
        assertThrows(NullPointerException.class, () -> new BuiltInItemModel(block, null));
        assertThrows(NullPointerException.class, () -> new BuiltInItemModel(null, sprite));
    }

    /** The UVs of one item-crack particle of the item, drawn by the game's own particle into a buffer. */
    private static float[][] crack(Item item) {
        Crack crack = new Crack(item);
        BufferBuilder buffer = new BufferBuilder(256);
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
        crack.renderParticle(buffer, null, 0, 1, 0, 0, 0, 0);
        buffer.finishDrawing();
        ByteBuffer bytes = buffer.getByteBuffer();
        int stride = DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP.getSize();
        float[][] uvs = new float[buffer.getVertexCount()][];
        assertEquals(4, uvs.length);
        for (int vertex = 0; vertex < uvs.length; vertex++) {
            uvs[vertex] = new float[] {bytes.getFloat(vertex * stride + 12), bytes.getFloat(vertex * stride + 16)};
        }
        return uvs;
    }

    private static final class Crack extends ParticleBreaking {
        Crack(Item item) { super(null, 0, 0, 0, item, 0); }
        @Override public int getBrightnessForRender(float partialTicks) { return 0; }
    }

    /** The game's item renderer, made without its constructor, answering the test's mesher. */
    static class Renderer extends RenderItem {
        private static final ItemModelMesher MESHER = new ItemModelMesher(null) {
            @Override public IBakedModel getItemModel(ItemStack stack) { return model; }
        };

        Renderer() { super(null, null, null); }

        @Override public ItemModelMesher getItemModelMesher() { return MESHER; }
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
