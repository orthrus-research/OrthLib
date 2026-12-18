package dev.orthlib.client.mesh;

import java.util.List;
import java.util.Objects;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.EnumFacing;

/**
 * Fits a block's native baked quads to a plate against one of its faces, keeping every vertex attribute: a facade
 * drawn from another block's own model. The plate lies against the face {@code side} names and reaches
 * {@code thickness} into the block.
 *
 * <ul>
 * <li><b>Depth.</b> Along the side's axis each vertex's depth is clamped into the plate's span, and 1/512 of the
 *     remainder is kept, so layers stacked in the source stay in order in the plate.</li>
 * <li><b>Inside quads.</b> A quad lying neither wholly on the covered face nor wholly on the opposite face is inside.
 *     If it is not flat in depth, its other two coordinates are held 1/256 inside the block's edges, except at vertices
 *     on the covered face.</li>
 * <li><b>Walls.</b> An inside quad with a constant coordinate other than depth is a wall. Its UVs are made again from
 *     its projected position, through its own sprite, and its tint index becomes -1.</li>
 * </ul>
 *
 * <p>Every other word is copied, so colours, lightmaps, normals, padding and any further element stay as the source
 * had them, and the result keeps the source's format, face, sprite and diffuse flag. An {@code ITEM} quad keeps its
 * source normal bytes; a {@code BLOCK} quad's lightmap word, its light floor, is kept for {@link PlainWriter}.
 * Sources are never changed. Any thread may call it.
 */
public final class PlateProjection {
    private static final double RESIDUAL = 1.0 / 512;
    private static final double EDGE = 1.0 / 256;

    private PlateProjection() {}

    /**
     * Projects one quad onto the plate.
     *
     * @throws IllegalArgumentException for a thickness outside (0, 1], a format whose position is not three floats or
     *     whose first UV is not two floats on a word boundary, vertex data other than four vertices, a position that is
     *     not finite, or a wall with no sprite
     */
    public static BakedQuad project(BakedQuad quad, EnumFacing side, double thickness) {
        Objects.requireNonNull(quad);
        Objects.requireNonNull(side);
        checkThickness(thickness);
        return projectOne(quad, side, thickness);
    }

    /**
     * Projects every quad of {@code quads}, in order, into a new immutable list.
     *
     * @throws IllegalArgumentException as {@link #project(BakedQuad, EnumFacing, double)} does, for any quad
     */
    public static List<BakedQuad> project(List<BakedQuad> quads, EnumFacing side, double thickness) {
        Objects.requireNonNull(quads);
        Objects.requireNonNull(side);
        checkThickness(thickness);
        BakedQuad[] out = new BakedQuad[quads.size()];
        for (int i = 0; i < out.length; i++) out[i] = projectOne(Objects.requireNonNull(quads.get(i)), side, thickness);
        return List.of(out);
    }

    private static void checkThickness(double thickness) {
        if (!(thickness > 0 && thickness <= 1)) throw new IllegalArgumentException("Plate thickness outside (0, 1]: " + thickness);
    }

    private static BakedQuad projectOne(BakedQuad source, EnumFacing side, double thickness) {
        VertexFormat format = source.getFormat();
        int position = wordOf(format, VertexFormatElement.EnumUsage.POSITION, 3);
        int uv = wordOf(format, VertexFormatElement.EnumUsage.UV, 2);
        int stride = format.getIntegerSize();
        int[] data = source.getVertexData().clone();
        if (data.length != stride * 4) throw new IllegalArgumentException("A quad must have exactly four vertices");

        double[][] p = new double[4][3];
        for (int v = 0; v < 4; v++) {
            for (int c = 0; c < 3; c++) {
                float value = Float.intBitsToFloat(data[v * stride + position + c]);
                if (!Float.isFinite(value)) throw new IllegalArgumentException("A position is not finite");
                p[v][c] = value;
            }
        }
        int axis = side.getAxis().ordinal();
        boolean positive = side.getAxisDirection() == EnumFacing.AxisDirection.POSITIVE;
        double face = positive ? 1 : 0;
        double low = positive ? 1 - thickness : 0, high = positive ? 1 : thickness;

        boolean onFace = true, onOpposite = true;
        boolean[] constant = {true, true, true};
        for (int v = 0; v < 4; v++) {
            onFace &= p[v][axis] == face;
            onOpposite &= p[v][axis] == 1 - face;
            for (int c = 0; c < 3; c++) constant[c] &= p[v][c] == p[0][c];
        }
        boolean inside = !onFace && !onOpposite;
        int wall = -1;
        if (inside) {
            for (int c = 0; c < 3; c++) {
                if (c != axis && constant[c]) { wall = c; break; }
            }
        }
        boolean holdEdges = inside && !constant[axis];
        TextureAtlasSprite sprite = source.getSprite();
        if (wall >= 0 && sprite == null) throw new IllegalArgumentException("A wall needs a sprite to take new UVs from");

        for (int v = 0; v < 4; v++) {
            double depth = p[v][axis];
            double clamped = Math.max(low, Math.min(high, depth));
            if (holdEdges && depth != face) {
                for (int c = 0; c < 3; c++) {
                    if (c != axis) p[v][c] = Math.max(EDGE, Math.min(1 - EDGE, p[v][c]));
                }
            }
            p[v][axis] = clamped + (depth - clamped) * RESIDUAL;
            int base = v * stride;
            for (int c = 0; c < 3; c++) data[base + position + c] = Float.floatToRawIntBits((float) p[v][c]);
            if (wall >= 0) {
                int uAxis = wall == 0 ? 1 : 0, vAxis = wall == 2 ? 1 : 2;
                double u = Math.max(0, Math.min(1, p[v][uAxis])), w = Math.max(0, Math.min(1, p[v][vAxis]));
                data[base + uv] = Float.floatToRawIntBits(sprite.getInterpolatedU(u * 16));
                data[base + uv + 1] = Float.floatToRawIntBits(sprite.getInterpolatedV(w * 16));
            }
        }
        return new BakedQuad(data, wall >= 0 ? -1 : source.getTintIndex(), source.getFace(), sprite,
                source.shouldApplyDiffuseLighting(), format);
    }

    /** The word at which the format's element of this usage (index 0) starts, if it holds at least {@code count} floats. */
    private static int wordOf(VertexFormat format, VertexFormatElement.EnumUsage usage, int count) {
        for (int i = 0; i < format.getElementCount(); i++) {
            VertexFormatElement element = format.getElement(i);
            if (element.getUsage() != usage || element.getIndex() != 0) continue;
            int offset = format.getOffset(i);
            if (element.getType() != VertexFormatElement.EnumType.FLOAT || element.getElementCount() < count
                    || offset % 4 != 0) {
                break;
            }
            return offset / 4;
        }
        throw new IllegalArgumentException("The format needs " + count + " floats of " + usage + " on a word boundary");
    }
}
