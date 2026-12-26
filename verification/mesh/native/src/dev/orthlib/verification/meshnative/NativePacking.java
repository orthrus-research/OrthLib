package dev.orthlib.verification.meshnative;

import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.model.pipeline.UnpackedBakedQuad;

/** Private equal-stage candidates. Production continues to use the shipped builder. */
public final class NativePacking {
    public enum Strategy { NATIVE_BUILDER, DIRECT_ITEM }
    public record Batch(List<BakedQuad> general, Map<EnumFacing, List<BakedQuad>> culled, VertexFormat format) {
        List<BakedQuad> quads(EnumFacing side) { return side == null ? general : culled.get(side); }
        List<BakedQuad> all() {
            ArrayList<BakedQuad> result = new ArrayList<>(general);
            for (EnumFacing side : EnumFacing.values()) result.addAll(culled.get(side));
            return result;
        }
    }

    private NativePacking() { }

    static Batch pack(MeshDefinition source, Map<String, TextureAtlasSprite> sprites, Strategy strategy) {
        VertexFormat format = new VertexFormat(DefaultVertexFormats.ITEM);
        if (format.getSize() != 28 || format.getElementCount() != 5 || !format.hasNormal() || format.hasUvOffset(1)) {
            throw new IllegalStateException("Qualified native ITEM format required");
        }
        VertexFormatElement.EnumUsage[] usages = {VertexFormatElement.EnumUsage.POSITION, VertexFormatElement.EnumUsage.COLOR,
                VertexFormatElement.EnumUsage.UV, VertexFormatElement.EnumUsage.NORMAL, VertexFormatElement.EnumUsage.PADDING};
        VertexFormatElement.EnumType[] types = {VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumType.UBYTE,
                VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumType.BYTE, VertexFormatElement.EnumType.BYTE};
        int[] counts = {3, 4, 2, 3, 1};
        for (int index = 0; index < usages.length; index++) {
            VertexFormatElement element = format.getElement(index);
            if (element.getUsage() != usages[index] || element.getType() != types[index]
                    || element.getElementCount() != counts[index] || element.getIndex() != 0) {
                throw new IllegalStateException("Qualified native ITEM attribute required");
            }
        }
        ArrayList<TextureAtlasSprite> resolved = new ArrayList<>(source.materialCount());
        for (MeshMaterial material : source.materials()) {
            TextureAtlasSprite sprite = Objects.requireNonNull(sprites.get(material.spriteId()));
            if (!Float.isFinite(sprite.getMinU()) || !Float.isFinite(sprite.getMaxU()) || !Float.isFinite(sprite.getMinV())
                    || !Float.isFinite(sprite.getMaxV()) || sprite.getMinU() >= sprite.getMaxU() || sprite.getMinV() >= sprite.getMaxV()) {
                throw new IllegalArgumentException("Invalid sprite bounds");
            }
            resolved.add(sprite);
        }
        ArrayList<BakedQuad> general = new ArrayList<>();
        EnumMap<EnumFacing, List<BakedQuad>> culled = new EnumMap<>(EnumFacing.class);
        for (EnumFacing side : EnumFacing.values()) culled.put(side, new ArrayList<>());
        for (MeshQuad geometry : source.quads()) {
            validateFloatGeometry(geometry);
            MeshMaterial material = source.materials().get(geometry.material());
            TextureAtlasSprite sprite = resolved.get(geometry.material());
            BakedQuad quad = strategy == Strategy.NATIVE_BUILDER
                    ? nativeQuad(geometry, material, sprite, format, false) : directQuad(geometry, material, sprite, format);
            if (geometry.cullFace().isEmpty()) general.add(quad);
            else culled.get(face(geometry.cullFace().get())).add(quad);
        }
        culled.replaceAll((side, quads) -> List.copyOf(quads));
        return new Batch(List.copyOf(general), Map.copyOf(culled), format);
    }

    /** Kept only for reachable-graph accounting of the native unpacked alternative. */
    static List<BakedQuad> unpacked(MeshDefinition source, Map<String, TextureAtlasSprite> sprites) {
        VertexFormat format = new VertexFormat(DefaultVertexFormats.ITEM);
        ArrayList<BakedQuad> result = new ArrayList<>();
        for (MeshQuad geometry : source.quads()) {
            MeshMaterial material = source.materials().get(geometry.material());
            result.add(nativeQuad(geometry, material, sprites.get(material.spriteId()), format, true));
        }
        return List.copyOf(result);
    }

    private static BakedQuad nativeQuad(MeshQuad geometry, MeshMaterial material, TextureAtlasSprite sprite,
                                        VertexFormat format, boolean retainUnpacked) {
        UnpackedBakedQuad.Builder builder = new UnpackedBakedQuad.Builder(format);
        builder.setContractUVs(false); builder.setQuadTint(material.tintIndex());
        builder.setQuadOrientation(face(geometry.lightFace())); builder.setTexture(sprite);
        builder.setApplyDiffuseLighting(material.diffuse());
        Point3 normal = geometry.normal();
        int argb = material.argb();
        for (MeshVertex vertex : geometry.vertices()) {
            float u = sprite.getInterpolatedU(vertex.u() * 16), v = sprite.getInterpolatedV(vertex.v() * 16);
            finiteUv(u, v);
            for (int element = 0; element < format.getElementCount(); element++) {
                switch (format.getElement(element).getUsage()) {
                    case POSITION -> builder.put(element, (float) vertex.position().x(), (float) vertex.position().y(), (float) vertex.position().z(), 1);
                    case COLOR -> builder.put(element, (argb >>> 16 & 255) / 255f, (argb >>> 8 & 255) / 255f, (argb & 255) / 255f, (argb >>> 24) / 255f);
                    case UV -> builder.put(element, u, v, 0, 1);
                    case NORMAL -> builder.put(element, (float) normal.x(), (float) normal.y(), (float) normal.z(), 0);
                    case PADDING -> builder.put(element, 0, 0, 0, 0);
                    default -> throw new IllegalStateException("Unexpected native ITEM element");
                }
            }
        }
        UnpackedBakedQuad unpacked = builder.build();
        int[] words = unpacked.getVertexData();
        return retainUnpacked ? unpacked : new BakedQuad(words, material.tintIndex(), face(geometry.lightFace()), sprite, material.diffuse(), format);
    }

    private static BakedQuad directQuad(MeshQuad geometry, MeshMaterial material, TextureAtlasSprite sprite, VertexFormat format) {
        int[] words = new int[28];
        int argb = material.argb();
        int color = argb & 0xff00ff00 | (argb & 0xff) << 16 | argb >>> 16 & 0xff;
        Point3 normal = geometry.normal();
        int normalWord = (Math.round((float) normal.x() * 127) & 255)
                | (Math.round((float) normal.y() * 127) & 255) << 8
                | (Math.round((float) normal.z() * 127) & 255) << 16;
        for (int corner = 0; corner < 4; corner++) {
            MeshVertex vertex = geometry.vertices().get(corner);
            float u = sprite.getInterpolatedU(vertex.u() * 16), v = sprite.getInterpolatedV(vertex.v() * 16);
            finiteUv(u, v);
            int offset = corner * 7;
            words[offset] = Float.floatToRawIntBits((float) vertex.position().x());
            words[offset + 1] = Float.floatToRawIntBits((float) vertex.position().y());
            words[offset + 2] = Float.floatToRawIntBits((float) vertex.position().z());
            words[offset + 3] = color;
            words[offset + 4] = Float.floatToRawIntBits(u); words[offset + 5] = Float.floatToRawIntBits(v);
            words[offset + 6] = normalWord;
        }
        return new BakedQuad(words, material.tintIndex(), face(geometry.lightFace()), sprite, material.diffuse(), format);
    }

    private static void finiteUv(float u, float v) {
        if (!Float.isFinite(u) || !Float.isFinite(v)) throw new IllegalArgumentException("Nonfinite native interpolation");
    }

    private static void validateFloatGeometry(MeshQuad geometry) {
        float[][] p = new float[4][3];
        for (int index = 0; index < 4; index++) {
            Point3 point = geometry.vertices().get(index).position();
            p[index][0] = (float) point.x(); p[index][1] = (float) point.y(); p[index][2] = (float) point.z();
        }
        Point3 n = geometry.normal();
        for (int index = 0; index < 4; index++) {
            float[] a = p[index], b = p[(index + 1) % 4], c = p[(index + 2) % 4];
            double ax = (double) b[0] - a[0], ay = (double) b[1] - a[1], az = (double) b[2] - a[2];
            double bx = (double) c[0] - b[0], by = (double) c[1] - b[1], bz = (double) c[2] - b[2];
            double agreement = (ay * bz - az * by) * n.x() + (az * bx - ax * bz) * n.y() + (ax * by - ay * bx) * n.z();
            if (!(agreement > 0) || !Double.isFinite(agreement)) throw new IllegalArgumentException("Native float geometry collapsed or reversed");
        }
    }

    static EnumFacing face(BoxFace face) {
        return switch (face) {
            case MIN_X -> EnumFacing.WEST; case MAX_X -> EnumFacing.EAST;
            case MIN_Y -> EnumFacing.DOWN; case MAX_Y -> EnumFacing.UP;
            case MIN_Z -> EnumFacing.NORTH; case MAX_Z -> EnumFacing.SOUTH;
        };
    }
}
