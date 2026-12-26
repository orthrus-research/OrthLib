package dev.orthlib.client.render;

import static dev.orthlib.client.render.RenderFixture.FORGE;
import static dev.orthlib.client.render.RenderFixture.declare;
import static dev.orthlib.client.render.RenderFixture.define;
import static dev.orthlib.client.render.RenderFixture.emissive;
import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.LightFloor;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshPart;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.PartLayer;
import dev.orthlib.api.mesh.PartSelection;
import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.api.render.GameLayer;
import dev.orthlib.client.mesh.PartCatalog;
import java.util.List;
import java.util.Map;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.BlockRenderLayer;
import net.minecraftforge.common.property.IUnlistedProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A part in a declared layer, beside a body in SOLID and an overlay in CUTOUT, by OrthLib's currentness table: in its
 * fallback outside every provider scope, alone while the provider meshes it, and never inside {@code providing}.
 */
class SelectingModelLayerTest {
    private static final String SPRITE = "orthlib:test";
    private static final IUnlistedProperty<Integer> KEY = new IUnlistedProperty<>() {
        @Override public String getName() { return "key"; }
        @Override public boolean isValid(Integer value) { return true; }
        @Override public Class<Integer> getType() { return Integer.class; }
        @Override public String valueToString(Integer value) { return String.valueOf(value); }
    };

    private RenderFixture fixture;
    private DeclaredLayer<IBlockState> glow;
    private IBakedModel model;
    private List<BakedQuad> body, overlay, emissive;

    @BeforeAll static void bootstrap() { net.minecraft.init.Bootstrap.register(); }

    @BeforeEach void build() {
        fixture = new RenderFixture();
        define("bloom");
        glow = declare(emissive("glow", "bloom", GameLayer.CUTOUT));
        Bounds3 unit = new Bounds3(new Point3(0, 0, 0), new Point3(1, 1, 1));
        List<MeshMaterial> plain = List.of(new MeshMaterial(SPRITE, -1, -1, true));
        List<MeshMaterial> floored = List.of(new MeshMaterial(SPRITE, -1, -1, true, LightFloor.full()));
        List<MeshPart> parts = List.of(
                new MeshPart(MeshDefinition.of(List.of(MeshQuad.cuboidFace(unit, BoxFace.MIN_Z, 0, false)), plain),
                        PartLayer.game(GameLayer.SOLID)),
                new MeshPart(MeshDefinition.of(List.of(MeshQuad.cuboidFace(unit, BoxFace.MAX_Z, 0, false)), plain),
                        PartLayer.game(GameLayer.CUTOUT)),
                new MeshPart(MeshDefinition.of(List.of(MeshQuad.cuboidFace(unit, BoxFace.MAX_Y, 0, false)), floored),
                        PartLayer.declared(glow.definition().key())));
        TextureAtlasSprite sprite = new Sprite();
        PartCatalog catalog = PartCatalog.bake(parts, new Object(), Map.of(SPRITE, sprite),
                Map.of(glow.definition().key(), glow), () -> { });
        PartSelection all = PartSelection.of(0, 1, 2);
        model = catalog.model(KEY, key -> all, sprite);
        FORGE.remove();
        List<BakedQuad> every = model.getQuads(null, null, 0);
        assertEquals(3, every.size());
        body = List.of(every.get(0));
        overlay = List.of(every.get(1));
        emissive = List.of(every.get(2));
    }

    @AfterEach void cleanUp() { fixture.close(); }

    @Test void outsideEveryScopeTheDeclaredLayerJoinsItsFallback() {
        FORGE.set(BlockRenderLayer.SOLID);
        assertEquals(body, model.getQuads(null, null, 0));
        FORGE.set(BlockRenderLayer.CUTOUT);
        assertEquals(List.of(overlay.getFirst(), emissive.getFirst()), model.getQuads(null, null, 0));
        assertSame(model.getQuads(null, null, 0), model.getQuads(null, null, 1), "the joined list is kept");
        FORGE.set(BlockRenderLayer.TRANSLUCENT);
        assertSame(List.of(), model.getQuads(null, null, 0));
    }

    @Test void whileTheProviderMeshesTheLayerItAloneIsDrawn() {
        var handle = RenderFixture.register();
        try (var _ = handle.meshing(glow)) {
            assertEquals(emissive, model.getQuads(null, null, 0));
        }
        try (var _ = handle.providing()) {
            FORGE.set(BlockRenderLayer.CUTOUT);
            assertEquals(overlay, model.getQuads(null, null, 0), "the provider meshes the declared layer itself");
            FORGE.set(BlockRenderLayer.SOLID);
            assertEquals(body, model.getQuads(null, null, 0));
        }
    }

    @Test void theDeclaredLayerPathsAllocateNothingOnceWarm() {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        var handle = RenderFixture.register();
        long sink = 0;
        for (int round = 0; round < 4; round++) {
            if (round == 3) threads.getCurrentThreadAllocatedBytes();
            long before = threads.getCurrentThreadAllocatedBytes();
            for (int repeat = 0; repeat < 500; repeat++) {
                FORGE.set(BlockRenderLayer.CUTOUT);
                sink += model.getQuads(null, null, repeat).size();
                FORGE.set(BlockRenderLayer.SOLID);
                sink += model.getQuads(null, null, repeat).size();
                FORGE.remove();
                try (var _ = handle.meshing(glow)) {
                    sink += model.getQuads(null, null, repeat).size();
                }
            }
            long after = threads.getCurrentThreadAllocatedBytes();
            if (round == 3) {
                // The meshing scope is the provider's own object, opened per call; only the model is measured here.
                long scopes = after - before;
                long withoutScopes = measureScopes(threads, handle);
                assertEquals(withoutScopes, scopes, "the model adds nothing to what opening the scopes allocates");
            }
        }
        assertTrue(sink > 0);
    }

    /** What the same loop allocates with the model's requests left out: the scopes and the fixture alone. */
    private long measureScopes(com.sun.management.ThreadMXBean threads, ProviderHandle handle) {
        long sink = 0;
        for (int round = 0; round < 4; round++) {
            long before = threads.getCurrentThreadAllocatedBytes();
            for (int repeat = 0; repeat < 500; repeat++) {
                FORGE.set(BlockRenderLayer.CUTOUT);
                sink += repeat;
                FORGE.set(BlockRenderLayer.SOLID);
                sink += repeat;
                FORGE.remove();
                try (var _ = handle.meshing(glow)) {
                    sink += repeat;
                }
            }
            long after = threads.getCurrentThreadAllocatedBytes();
            if (round == 3) return after - before + (sink < 0 ? 1 : 0);
        }
        throw new AssertionError();
    }

    @Test void aRetiredLayerIsNotDrawnInItsFallback() {
        FORGE.set(BlockRenderLayer.CUTOUT);
        glow.close();
        assertEquals(overlay, model.getQuads(null, null, 0));
        FORGE.remove();
        assertEquals(3, model.getQuads(null, null, 0).size(), "with no layer current, every quad");
    }

    @Test void aLayerRetiredWhileTheProviderMeshesItGetsNothing() {
        var handle = RenderFixture.register();
        try (var _ = handle.meshing(glow)) {
            assertEquals(emissive, model.getQuads(null, null, 0));
            glow.close();
            assertSame(List.of(), model.getQuads(null, null, 0), "nothing is current, so nothing goes into its buffer");
            for (var side : net.minecraft.util.EnumFacing.values()) assertSame(List.of(), model.getQuads(null, side, 0));
            FORGE.set(BlockRenderLayer.SOLID);
            assertSame(List.of(), model.getQuads(null, null, 0), "no game layer is current inside a meshing scope");
        }
        FORGE.remove();
        assertEquals(3, model.getQuads(null, null, 0).size(), "outside every scope with no layer, every quad, as before");
    }

    @Test void theRetiredMeshingPathAllocatesNothingOnceWarm() {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        var handle = RenderFixture.register();
        try (var _ = handle.meshing(glow)) {
            glow.close();
            long sink = 0;
            for (int round = 0; round < 4; round++) {
                long before = threads.getCurrentThreadAllocatedBytes();
                for (int repeat = 0; repeat < 1_000; repeat++) sink += model.getQuads(null, null, repeat).size();
                long after = threads.getCurrentThreadAllocatedBytes();
                if (round == 3) assertEquals(0, after - before - (sink < 0 ? 1 : 0));
            }
        }
    }

    @Test void aMissingOrRetiredDeclarationIsRefused() {
        MeshPart part = new MeshPart(MeshDefinition.of(List.of(MeshQuad.cuboidFace(
                new Bounds3(new Point3(0, 0, 0), new Point3(1, 1, 1)), BoxFace.MAX_Y, 0, false)),
                List.of(new MeshMaterial(SPRITE, -1, -1, true))), PartLayer.declared(glow.definition().key()));
        Map<String, TextureAtlasSprite> sprites = Map.of(SPRITE, new Sprite());
        assertThrows(IllegalArgumentException.class, () -> PartCatalog.bake(List.of(part), new Object(), sprites, Map.of(), () -> { }));
        glow.close();
        assertThrows(IllegalArgumentException.class, () -> PartCatalog.bake(List.of(part), new Object(), sprites,
                Map.of(glow.definition().key(), glow), () -> { }));
    }

    private static final class Sprite extends TextureAtlasSprite {
        Sprite() {
            super(SPRITE);
            setIconWidth(16); setIconHeight(16); initSprite(128, 128, 16, 32, false);
        }
    }
}
