package dev.orthlib.verification.r3;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;

/** CPU-only native packing oracle. It creates no game, renderer or GL context. */
public final class NativeColorProbe {
    private NativeColorProbe() { }

    private static final class FixtureSprite extends TextureAtlasSprite {
        FixtureSprite() {
            super("orthlib:r3_color");
            setIconWidth(16);
            setIconHeight(16);
            initSprite(64, 64, 8, 8, false);
        }
    }

    private static boolean elementMatches(VertexFormat format, int index,
            VertexFormatElement.EnumUsage usage, VertexFormatElement.EnumType type,
            int components, int offset) {
        var element = format.getElement(index);
        return element.getUsage() == usage && element.getType() == type
            && element.getElementCount() == components && element.getIndex() == 0
            && format.getOffset(index) == offset;
    }

    public static void main(String[] args) {
        Checks checks = new Checks();
        List<ColorCases.Sample> samples = ColorCases.samples();
        var materials = new ArrayList<MeshMaterial>(samples.size());
        var faces = new ArrayList<MeshQuad>(samples.size());
        var bounds = new Bounds3(new Point3(0.125, 0.25, 0.375), new Point3(0.75, 0.875, 0.9375));
        for (int index = 0; index < samples.size(); index++) {
            materials.add(samples.get(index).material());
            faces.add(MeshQuad.cuboidFace(bounds, BoxFace.MAX_Z, index, false));
        }
        MeshDefinition definition = MeshDefinition.of(faces, materials);
        Object atlas = new Object();
        Thread owner = Thread.currentThread();
        Runnable checkThread = () -> {
            if (Thread.currentThread() != owner) throw new IllegalStateException("Wrong fixture owner thread");
        };
        var sprite = new FixtureSprite();
        MeshPlan plan = MeshPlan.bake(definition, atlas, Map.of("minecraft:blocks/stone", sprite), checkThread);
        try {
            List<BakedQuad> baked = plan.borrowModel(atlas).getQuads(null, null, 0);
            checks.check("nativecolor_quad_count", baked.size() == samples.size());
            for (int index = 0; index < samples.size(); index++) {
                ColorCases.Sample sample = samples.get(index);
                BakedQuad quad = baked.get(index);
                String id = "nativecolor_" + sample.id();
                var format = quad.getFormat();
                checks.check(id + "_format", format.getSize() == 28 && format.getElementCount() == 5
                    && elementMatches(format, 0, VertexFormatElement.EnumUsage.POSITION,
                        VertexFormatElement.EnumType.FLOAT, 3, 0)
                    && elementMatches(format, 1, VertexFormatElement.EnumUsage.COLOR,
                        VertexFormatElement.EnumType.UBYTE, 4, 12)
                    && elementMatches(format, 2, VertexFormatElement.EnumUsage.UV,
                        VertexFormatElement.EnumType.FLOAT, 2, 16)
                    && elementMatches(format, 3, VertexFormatElement.EnumUsage.NORMAL,
                        VertexFormatElement.EnumType.BYTE, 3, 24)
                    && elementMatches(format, 4, VertexFormatElement.EnumUsage.PADDING,
                        VertexFormatElement.EnumType.BYTE, 1, 27));
                int[] words = quad.getVertexData();
                checks.check(id + "_word_count", words.length == 28);
                ByteBuffer bytes = ByteBuffer.allocate(words.length * Integer.BYTES).order(ByteOrder.nativeOrder());
                bytes.asIntBuffer().put(words);
                for (int vertex = 0; vertex < 4; vertex++) {
                    int color = vertex * format.getSize() + format.getOffset(1);
                    byte[] rgba = {bytes.get(color), bytes.get(color + 1), bytes.get(color + 2), bytes.get(color + 3)};
                    checks.check(id + "_vertex_" + vertex, ColorCases.matchesNativeColor(sample, rgba));
                }
                checks.check(id + "_tint", quad.getTintIndex() == sample.material().tintIndex());
                checks.check(id + "_diffuse", quad.shouldApplyDiffuseLighting() == sample.material().diffuse());
                checks.check(id + "_borrowed_sprite", quad.getSprite() == sprite);
                checks.check(id + "_description_intact", definition.materials().get(index).equals(sample.material())
                    && definition.quads().get(index).vertices().equals(faces.get(index).vertices()));
            }
            checks.check("nativecolor_payload", plan.packedVertexBytes() == 1296L * 4 * 28);
        } finally {
            plan.close();
        }
        checks.check("nativecolor_retired", !plan.isUsable(atlas));
        boolean rejected = false;
        try { plan.borrowModel(atlas); }
        catch (IllegalStateException expected) { rejected = true; }
        checks.check("nativecolor_retired_borrow", rejected);
        System.out.println("{\"result\":" + checks.json() + ",\"javaRuntimeVersion\":\""
            + System.getProperty("java.runtime.version") + "\",\"byteOrder\":\"" + ByteOrder.nativeOrder()
            + "\",\"meshSource\":\"" + MeshPlan.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm()
            + "\",\"nativeQuadSource\":\"" + BakedQuad.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm()
            + "\",\"nativePackingExecuted\":true,\"minecraftLaunched\":false,\"glContextCreated\":false}");
    }
}
