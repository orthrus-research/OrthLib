package dev.orthlib.client.mesh;

import dev.orthlib.api.geometry.Affine3;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraftforge.client.model.pipeline.LightUtil;

/**
 * Writes prepared quads into a buffer the host has begun, with a transform, a colour and a packed light, allocating
 * nothing: for geometry the frame asks for rather than the chunk, geometry outside its own block, dynamic items and
 * previews. The quads are the game's own {@link BakedQuad}s, as {@link PartCatalog#quads(int)} and {@link MeshPlan}
 * bake them in its {@code ITEM} or {@code BLOCK} format, so a part looks the same here as through a model.
 *
 * <p>A quad may be in any format the writer can read: one whose elements are a position (three floats), a first UV
 * (two floats), and optionally a colour (four unsigned bytes), a lightmap (two shorts), a normal (three bytes) and
 * padding, each once; the floats, colour and lightmap on a word boundary and the normal's bytes inside one word. Each
 * element is read at its offset in the format. A quad without a colour is white, one without a lightmap has no light
 * floor, and one without a normal, or whose normal bytes are all zero, takes its normal from its geometry. Layouts
 * are kept by format identity, so a format seen before is read without allocating.
 *
 * <p>The target is any {@code GL_QUADS} buffer whose elements are among position (three floats), colour (four
 * unsigned bytes), texture (two floats), lightmap (two shorts), normal (three bytes) and padding: the game's
 * {@code BLOCK} (Forge's batched block-entity buffer), {@code ITEM}, and the contribution layouts among them. Vertices
 * go through the buffer's own element methods, so its translation applies. An element the target lacks is not written.
 *
 * <ul>
 * <li><b>Transform.</b> Positions are mapped by it; normals by its inverse transpose, renormalised. A reflection
 *     reverses the vertex order, so the face stays outward.</li>
 * <li><b>Colour.</b> An RGB multiplier for the quads that have a tint index, as the game takes a block colour: red,
 *     green and blue are multiplied and the quad's alpha is kept, whatever the multiplier's alpha byte. Other quads keep
 *     their baked colour. {@code -1} changes nothing.</li>
 * <li><b>Light.</b> The game's packed light, block and sky levels shifted left by four in the low and high short. Where
 *     the target has a lightmap, each channel is the larger of it and the quad's own light floor.</li>
 * <li><b>Shade.</b> Where the target has no normal, a quad that asks for diffuse lighting has its red, green and blue
 *     multiplied by the game's face shade ({@link LightUtil#diffuseLight(float, float, float)}) of its mapped normal,
 *     as the flat lighter does. A target with a normal is left to the host's lighting.</li>
 * </ul>
 *
 * <p>The writer never begins, finishes or draws a buffer and makes no GL call; the buffer's format, mode and
 * translation are as it found them. Everything is checked before the first vertex is written, so a refused write
 * leaves the buffer as it was. Run it on the thread that owns the buffer. Once the buffer has room, writing allocates
 * nothing.
 */
public final class PlainWriter {
    private static final int GL_QUADS = 7;
    private static final Layout ITEM = Layout.of(DefaultVertexFormats.ITEM), BLOCK = Layout.of(DefaultVertexFormats.BLOCK);
    /** Other source layouts by format identity, newest first: a copy-on-write array scanned with {@code ==}. */
    private static final int CACHED = 16;
    private static volatile Layout[] layouts = {};

    private PlainWriter() {}

    /**
     * Writes every quad of {@code quads}, in order, and answers the number of vertices written.
     *
     * @throws IllegalArgumentException for a buffer not begun in {@code GL_QUADS}, one with its colour disabled, a format
     *     element outside those above, a format with no position, a quad in a format the writer cannot read (above),
     *     or a quad that is not four vertices of its format; nothing is written then
     */
    public static int write(List<BakedQuad> quads, Affine3 transform, int argb, int packedLight, BufferBuilder buffer) {
        Objects.requireNonNull(quads); Objects.requireNonNull(transform); Objects.requireNonNull(buffer);
        VertexFormat format = buffer.getVertexFormat();
        if (format == null || buffer.getDrawMode() != GL_QUADS) {
            throw new IllegalArgumentException("The host must begin the buffer in GL_QUADS");
        }
        boolean position = false, color = false, normal = false;
        for (int index = 0; index < format.getElementCount(); index++) {
            VertexFormatElement element = format.getElement(index);
            switch (kind(element)) {
                case POSITION -> position = true;
                case COLOR -> color = true;
                case NORMAL -> normal = true;
                case UV, LIGHTMAP, PADDING -> { }
                case UNSUPPORTED -> throw new IllegalArgumentException("Unsupported target element: " + element);
            }
        }
        if (!position) throw new IllegalArgumentException("The target format has no position");
        if (color && buffer.isColorDisabled()) throw new IllegalArgumentException("The buffer's colour is disabled");
        int count = quads.size();
        for (int index = 0; index < count; index++) {
            BakedQuad quad = Objects.requireNonNull(quads.get(index));
            Layout layout = layout(quad.getFormat());
            if (quad.getVertexData().length != 4 * layout.stride) {
                throw new IllegalArgumentException("A quad is not four vertices of its format");
            }
        }

        double m0 = transform.coefficient(0), m1 = transform.coefficient(1), m2 = transform.coefficient(2);
        double m3 = transform.coefficient(3), m4 = transform.coefficient(4), m5 = transform.coefficient(5);
        double m6 = transform.coefficient(6), m7 = transform.coefficient(7), m8 = transform.coefficient(8);
        double m9 = transform.coefficient(9), m10 = transform.coefficient(10), m11 = transform.coefficient(11);
        // The cofactor matrix of the linear part is the determinant times the inverse transpose.
        double c00 = m5 * m10 - m6 * m9, c01 = m6 * m8 - m4 * m10, c02 = m4 * m9 - m5 * m8;
        double c10 = m2 * m9 - m1 * m10, c11 = m0 * m10 - m2 * m8, c12 = m1 * m8 - m0 * m9;
        double c20 = m1 * m6 - m2 * m5, c21 = m2 * m4 - m0 * m6, c22 = m0 * m5 - m1 * m4;
        double determinant = m0 * c00 + m1 * c01 + m2 * c02;
        boolean reflection = determinant < 0;
        double sign = reflection ? -1 : 1;
        float tintR = (argb >>> 16 & 255) / 255f, tintG = (argb >>> 8 & 255) / 255f;
        float tintB = (argb & 255) / 255f;
        int lightBlock = packedLight & 0xFFFF, lightSky = packedLight >>> 16;

        for (int index = 0; index < count; index++) {
            BakedQuad quad = quads.get(index);
            int[] data = quad.getVertexData();
            Layout layout = layout(quad.getFormat());
            int stride = layout.stride, p = layout.position;
            double nx = 0, ny = 0, nz = 0;
            if (layout.normal >= 0) {
                int packed = data[layout.normal] >> layout.normalShift;
                nx = (byte) packed; ny = (byte) (packed >> 8); nz = (byte) (packed >> 16);
            }
            if (nx == 0 && ny == 0 && nz == 0) {
                // No normal is baked, or it was left zero: the cross product of the diagonals, (v2 - v0) x (v3 - v1).
                double ax = f(data, 2 * stride + p) - f(data, p), ay = f(data, 2 * stride + p + 1) - f(data, p + 1);
                double az = f(data, 2 * stride + p + 2) - f(data, p + 2);
                double bx = f(data, 3 * stride + p) - f(data, stride + p);
                double by = f(data, 3 * stride + p + 1) - f(data, stride + p + 1);
                double bz = f(data, 3 * stride + p + 2) - f(data, stride + p + 2);
                nx = ay * bz - az * by; ny = az * bx - ax * bz; nz = ax * by - ay * bx;
            }
            double tx = sign * (c00 * nx + c01 * ny + c02 * nz);
            double ty = sign * (c10 * nx + c11 * ny + c12 * nz);
            double tz = sign * (c20 * nx + c21 * ny + c22 * nz);
            double length = Math.sqrt(tx * tx + ty * ty + tz * tz);
            float normalX = (float) (tx / length), normalY = (float) (ty / length), normalZ = (float) (tz / length);
            float shade = !normal && quad.shouldApplyDiffuseLighting() ? LightUtil.diffuseLight(normalX, normalY, normalZ) : 1f;
            boolean tinted = quad.hasTintIndex();
            for (int corner = 0; corner < 4; corner++) {
                int offset = (reflection && corner != 0 ? 4 - corner : corner) * stride;
                for (int element = 0; element < format.getElementCount(); element++) {
                    switch (kind(format.getElement(element))) {
                        case POSITION -> {
                            double x = f(data, offset + p), y = f(data, offset + p + 1), z = f(data, offset + p + 2);
                            buffer.pos(Math.fma(m0, x, Math.fma(m1, y, m2 * z)) + m3,
                                    Math.fma(m4, x, Math.fma(m5, y, m6 * z)) + m7,
                                    Math.fma(m8, x, Math.fma(m9, y, m10 * z)) + m11);
                        }
                        case COLOR -> {
                            int baked = layout.colour >= 0 ? data[offset + layout.colour] : -1;
                            int r = baked & 255, g = baked >>> 8 & 255, b = baked >>> 16 & 255, a = baked >>> 24;
                            if (tinted) {
                                // As the game takes a block colour: the tint multiplies red, green and blue; alpha is kept.
                                buffer.color((int) (r * tintR * shade), (int) (g * tintG * shade),
                                        (int) (b * tintB * shade), a);
                            } else {
                                buffer.color((int) (r * shade), (int) (g * shade), (int) (b * shade), a);
                            }
                        }
                        case UV -> buffer.tex(f(data, offset + layout.uv), f(data, offset + layout.uv + 1));
                        case LIGHTMAP -> {
                            int floor = layout.lightmap >= 0 ? data[offset + layout.lightmap] : 0;
                            // The game's argument order: sky first, block second; block lands in the low short.
                            buffer.lightmap(Math.max(lightSky, floor >>> 16), Math.max(lightBlock, floor & 0xFFFF));
                        }
                        case NORMAL -> buffer.normal(normalX, normalY, normalZ);
                        case PADDING, UNSUPPORTED -> { }
                    }
                }
                buffer.endVertex();
            }
        }
        return count * 4;
    }

    /** Where a source format's elements lie, in words from a vertex's start; -1 for an element it lacks. */
    private record Layout(VertexFormat format, int size, int elements, int stride, int position, int colour, int uv,
            int lightmap, int normal, int normalShift) {
        /** The format's layout, or {@code IllegalArgumentException} for a format the writer cannot read. */
        static Layout of(VertexFormat format) {
            int size = format.getSize();
            if (size % 4 != 0) throw new IllegalArgumentException("A quad's format is not whole words: " + format);
            int position = -1, colour = -1, uv = -1, lightmap = -1, normal = -1, shift = 0;
            for (int index = 0; index < format.getElementCount(); index++) {
                VertexFormatElement element = format.getElement(index);
                int offset = format.getOffset(index);
                Kind kind = kind(element);
                if (kind == Kind.PADDING) continue;
                boolean aligned = kind == Kind.NORMAL ? (offset & 3) <= 1 : (offset & 3) == 0;
                boolean repeated = switch (kind) {
                    case POSITION -> position >= 0;
                    case COLOR -> colour >= 0;
                    case UV -> uv >= 0;
                    case LIGHTMAP -> lightmap >= 0;
                    case NORMAL -> normal >= 0;
                    case PADDING, UNSUPPORTED -> false;
                };
                if (kind == Kind.UNSUPPORTED || !aligned || repeated) {
                    throw new IllegalArgumentException("A quad's format has an element the writer cannot read: " + element
                            + " at byte " + offset + " of " + format);
                }
                switch (kind) {
                    case POSITION -> position = offset >> 2;
                    case COLOR -> colour = offset >> 2;
                    case UV -> uv = offset >> 2;
                    case LIGHTMAP -> lightmap = offset >> 2;
                    case NORMAL -> { normal = offset >> 2; shift = (offset & 3) * 8; }
                    case PADDING, UNSUPPORTED -> { }
                }
            }
            if (position < 0 || uv < 0) {
                throw new IllegalArgumentException("A quad's format needs a position and a first UV: " + format);
            }
            return new Layout(format, size, format.getElementCount(), size / 4, position, colour, uv, lightmap, normal, shift);
        }

        /** Whether the format still has the size and element count it had when this layout was read. */
        boolean current() {
            return format.getSize() == size && format.getElementCount() == elements;
        }
    }

    /** The source format's layout, from the cache when it holds this format; reading one may allocate, a hit never does. */
    private static Layout layout(VertexFormat format) {
        Objects.requireNonNull(format, "A quad has no format");
        if (format == DefaultVertexFormats.ITEM && ITEM.current()) return ITEM;
        if (format == DefaultVertexFormats.BLOCK && BLOCK.current()) return BLOCK;
        Layout[] cached = layouts;
        for (Layout layout : cached) {
            if (layout.format == format && layout.current()) return layout;
        }
        Layout read = Layout.of(format);
        synchronized (PlainWriter.class) {
            Layout[] now = layouts;
            int kept = 0;
            Layout[] next = new Layout[Math.min(now.length + 1, CACHED)];
            next[kept++] = read;
            for (Layout layout : now) {
                if (kept == next.length) break;
                if (layout.format != format) next[kept++] = layout;
            }
            layouts = kept == next.length ? next : java.util.Arrays.copyOf(next, kept);
        }
        return read;
    }

    private enum Kind { POSITION, COLOR, UV, LIGHTMAP, NORMAL, PADDING, UNSUPPORTED }

    private static Kind kind(VertexFormatElement element) {
        VertexFormatElement.EnumType type = element.getType();
        int elements = element.getElementCount();
        return switch (element.getUsage()) {
            case POSITION -> type == VertexFormatElement.EnumType.FLOAT && elements == 3 ? Kind.POSITION : Kind.UNSUPPORTED;
            case COLOR -> type == VertexFormatElement.EnumType.UBYTE && elements == 4 ? Kind.COLOR : Kind.UNSUPPORTED;
            case UV -> {
                if (element.getIndex() == 0 && type == VertexFormatElement.EnumType.FLOAT && elements == 2) yield Kind.UV;
                if (element.getIndex() == 1 && type == VertexFormatElement.EnumType.SHORT && elements == 2) yield Kind.LIGHTMAP;
                yield Kind.UNSUPPORTED;
            }
            case NORMAL -> type == VertexFormatElement.EnumType.BYTE && elements == 3 ? Kind.NORMAL : Kind.UNSUPPORTED;
            case PADDING -> Kind.PADDING;
            default -> Kind.UNSUPPORTED;
        };
    }

    private static double f(int[] data, int word) {
        return Float.intBitsToFloat(data[word]);
    }
}
