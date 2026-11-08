package dev.orthlib.client.mesh;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.Test;

class MeshPlanTest {
    private static final Bounds3 UNIT = new Bounds3(new Point3(0, 0, 0), new Point3(1, 1, 1));
    private static final MeshMaterial MATERIAL = new MeshMaterial("orthlib:test", 0x80a06020, 3, true);

    @Test void nativePackingPreservesFaceColorAndItemNormalLayout() {
        Object atlas = new Object();
        Sprite sprite = new Sprite();
        ArrayList<MeshQuad> quads = new ArrayList<>();
        for (BoxFace face : BoxFace.values()) quads.add(MeshQuad.cuboidFace(UNIT, face, 0, true));
        MeshPlan plan = MeshPlan.bake(MeshDefinition.of(quads, List.of(MATERIAL)), atlas, Map.of("orthlib:test", sprite), () -> { });
        var model = plan.borrowModel(atlas);
        assertEquals(6, model.getQuads(null, null, 0).size());
        assertEquals(6L * 4 * 28, plan.packedVertexBytes());
        assertSame(sprite, model.getParticleTexture());
        for (BakedQuad quad : model.getQuads(null, null, 0)) {
            assertEquals(DefaultVertexFormats.ITEM, quad.getFormat());
            assertEquals(28, quad.getVertexData().length);
            assertEquals(3, quad.getTintIndex());
            assertTrue(quad.shouldApplyDiffuseLighting());
            assertEquals(quad.getFace(), orientation(quad.getVertexData()[6]));
            for (int vertex = 0; vertex < 4; vertex++) {
                int offset = vertex * 7;
                assertEquals(0x802060a0, quad.getVertexData()[offset + 3]);
                float u = Float.intBitsToFloat(quad.getVertexData()[offset + 4]);
                float v = Float.intBitsToFloat(quad.getVertexData()[offset + 5]);
                assertTrue(u >= sprite.getMinU() && u <= sprite.getMaxU());
                assertTrue(v >= sprite.getMinV() && v <= sprite.getMaxV());
                assertEquals(0, quad.getVertexData()[offset + 6] >>> 24, "ITEM padding is not a lightmap word");
            }
        }
    }

    @Test void explicitCullPolicyRemainsSeparateFromGeometryNormal() {
        MeshQuad general = MeshQuad.cuboidFace(UNIT, BoxFace.MAX_Y, 0, false);
        MeshQuad culled = MeshQuad.of(general.vertices(), 0, Optional.of(BoxFace.MIN_X));
        Object atlas = new Object();
        MeshPlan plan = bake(MeshDefinition.of(List.of(culled), List.of(MATERIAL)), atlas, () -> { });
        var model = plan.borrowModel(atlas);
        assertTrue(model.getQuads(null, null, 0).isEmpty());
        assertEquals(1, model.getQuads(null, EnumFacing.WEST, 0).size());
        assertEquals(EnumFacing.UP, model.getQuads(null, EnumFacing.WEST, 0).getFirst().getFace());
        assertTrue(model.getQuads(null, EnumFacing.EAST, 0).isEmpty());
    }

    @Test void staticBorrowChecksAtlasAndRetirementWithoutClaimingWorldAdmission() {
        Object atlas = new String("atlas");
        MeshPlan plan = bake(definition(), atlas, () -> { });
        var prior = plan.borrowModel(atlas);
        assertThrows(IllegalStateException.class, () -> plan.borrowModel(new String("atlas")));
        assertTrue(plan.isUsable(atlas));
        plan.close();
        plan.close();
        assertFalse(plan.isUsable(atlas));
        assertThrows(IllegalStateException.class, () -> plan.borrowModel(atlas));
        assertTrue(prior.getQuads(null, null, 0).isEmpty());
    }

    @Test void wrongOwnerCannotRetireThePlan() {
        AtomicBoolean owner = new AtomicBoolean(true);
        Runnable check = () -> { if (!owner.get()) throw new IllegalStateException("Wrong owner"); };
        Object atlas = new Object();
        MeshPlan plan = bake(definition(), atlas, check);
        owner.set(false);
        assertThrows(IllegalStateException.class, plan::close);
        assertTrue(plan.isUsable(atlas));
        owner.set(true);
        plan.close();
        assertFalse(plan.isUsable(atlas));
    }

    @Test void explicitPreflightRejectsBeforeAnySinkOrRendererAccess() {
        Object atlas = new Object(), request = new Object(), world = new Object();
        MeshPlan plan = bake(definition(), atlas, () -> { });
        MeshCapture.Identity captured = new MeshCapture.Identity(request, world, atlas);
        MeshCapture capture = new MeshCapture(captured, () -> { }, () -> new MeshCapture.Identity(new Object(), world, atlas));
        assertEquals(new MeshPlan.Selection.Rejected(MeshFailure.REQUEST_CHANGED), plan.select(capture));
        assertEquals(new MeshEmission.Rejected(MeshFailure.REQUEST_CHANGED),
                plan.emit(capture, null, null, null, null, null, true, true, 0));
        assertEquals(new MeshEmission.Rejected(MeshFailure.REQUEST_CHANGED),
                plan.emit(capture, null, null, null, null, null, true, true, 0), "Rejected scope releases its admission guard");
    }

    @Test void wrongPlanAtlasAndRetiredPlanHaveTypedRejection() {
        Object atlas = new Object();
        MeshPlan plan = bake(definition(), atlas, () -> { });
        MeshCapture.Identity other = new MeshCapture.Identity(new Object(), new Object(), new Object());
        assertEquals(new MeshPlan.Selection.Rejected(MeshFailure.ATLAS_CHANGED), plan.select(new MeshCapture(other, () -> { }, () -> other)));
        MeshCapture.Identity valid = new MeshCapture.Identity(new Object(), new Object(), atlas);
        MeshCapture capture = new MeshCapture(valid, () -> { }, () -> valid);
        assertInstanceOf(MeshPlan.Selection.Ready.class, plan.select(capture));
        plan.close();
        assertEquals(new MeshPlan.Selection.Rejected(MeshFailure.PLAN_RETIRED), plan.select(capture));
    }

    @Test void nativeFloatCollapseRejectsBeforePublication() {
        MeshQuad tiny = MeshQuad.of(List.of(vertex(1, 0), vertex(1 + 1e-12, 0), vertex(1 + 1e-12, 1), vertex(1, 1)), 0, Optional.empty());
        MeshDefinition source = MeshDefinition.of(List.of(tiny), List.of(MATERIAL));
        assertThrows(IllegalArgumentException.class, () -> bake(source, new Object(), () -> { }));
    }

    @Test void threadFailurePrecedesMaterialCallbacksAndNativePreparation() {
        assertThrows(IllegalStateException.class, () -> MeshPlan.bake(null, null, null, () -> { throw new IllegalStateException("Wrong owner"); }));
    }

    @Test void nonfiniteNativeInterpolationCannotPublishAPlan() {
        for (boolean u : new boolean[] {true, false}) {
            Sprite sprite = new Sprite() {
                @Override public float getInterpolatedU(double value) { return u ? Float.NaN : super.getInterpolatedU(value); }
                @Override public float getInterpolatedV(double value) { return u ? super.getInterpolatedV(value) : Float.POSITIVE_INFINITY; }
            };
            assertThrows(IllegalArgumentException.class,
                    () -> MeshPlan.bake(definition(), new Object(), Map.of("orthlib:test", sprite), () -> { }));
        }
    }

    private static MeshVertex vertex(double x, double y) { return new MeshVertex(new Point3(x, y, 0), 0, 0); }
    private static MeshDefinition definition() { return MeshDefinition.of(List.of(MeshQuad.cuboidFace(UNIT, BoxFace.MAX_Y, 0, false)), List.of(MATERIAL)); }
    private static MeshPlan bake(MeshDefinition source, Object atlas, Runnable check) {
        return MeshPlan.bake(source, atlas, Map.of("orthlib:test", new Sprite()), check);
    }
    private static EnumFacing orientation(int packedNormal) {
        int x = (byte) packedNormal, y = (byte) (packedNormal >>> 8), z = (byte) (packedNormal >>> 16);
        if (x != 0) return x < 0 ? EnumFacing.WEST : EnumFacing.EAST;
        if (y != 0) return y < 0 ? EnumFacing.DOWN : EnumFacing.UP;
        return z < 0 ? EnumFacing.NORTH : EnumFacing.SOUTH;
    }
    private static class Sprite extends TextureAtlasSprite {
        Sprite() {
            super("orthlib:test");
            setIconWidth(16); setIconHeight(16); initSprite(128, 128, 16, 32, false);
        }
    }
}
