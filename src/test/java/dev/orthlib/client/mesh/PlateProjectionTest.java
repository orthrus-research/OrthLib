package dev.orthlib.client.mesh;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.geometry.Affine3;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.Test;

/**
 * Plate projection against the facade oracles of OrthLib's R3 fixture: hand vectors in a face-local basis, expected
 * positions as exact binary fractions, expected UVs from the sprite's bounds and a hand table of wall axes. The tables
 * are copied from the fixture and are independent of the code under test.
 */
class PlateProjectionTest {
    private static final double EPSILON = 2e-7;
    private static final double THICKNESS = 0.125;
    private static final double EDGE = 1.0 / 256;
    private static final double FAR = 519.0 / 4096;
    private static final int[] COLORS = {0x80000000, 0x40ff0000, 0xc000ff00, 0xff0000ff};
    private static final int[] LIGHT = {0, 0x00f00020, 0x002000f0, 0x00f000f0};
    private static final int[] NORMAL = {0x5a00007f, 0x5a007f00, 0x5a7f0000, 0x5a49b749};
    private static final double[][] SOURCE_UV = {{.125, .25}, {.75, .25}, {.75, .875}, {.125, .875}};
    /** The fixture's eight-word format: position, colour, UV, lightmap, normal and padding. */
    private static final VertexFormat FORMAT = new VertexFormat()
            .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumUsage.POSITION, 3))
            .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.UBYTE, VertexFormatElement.EnumUsage.COLOR, 4))
            .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumUsage.UV, 2))
            .addElement(new VertexFormatElement(1, VertexFormatElement.EnumType.SHORT, VertexFormatElement.EnumUsage.UV, 2))
            .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.BYTE, VertexFormatElement.EnumUsage.NORMAL, 3))
            .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.BYTE, VertexFormatElement.EnumUsage.PADDING, 1));

    private final TextureAtlasSprite sprite = new OracleSprite();

    private record Vector(String name, double[][] source, double[][] projected, boolean wall) {}

    /** The fixture's vectors, as (u, v, inward depth) from the covered face, for a plate 1/8 thick. */
    private static List<Vector> vectors() {
        return List.of(
                new Vector("full_front", points(0,0,0, 1,0,0, 1,1,0, 0,1,0), points(0,0,0, 1,0,0, 1,1,0, 0,1,0), false),
                new Vector("full_opposite", points(0,0,1, 1,0,1, 1,1,1, 0,1,1), points(0,0,FAR, 1,0,FAR, 1,1,FAR, 0,1,FAR), false),
                new Vector("full_wall", points(0,0,0, 0,1,0, 0,1,1, 0,0,1), points(0,0,0, 0,1,0, EDGE,1-EDGE,FAR, EDGE,EDGE,FAR), true),
                new Vector("inset_wall", points(.25,.125,.25, .25,.875,.25, .25,.875,.75, .25,.125,.75),
                        points(.25,.125,513.0/4096, .25,.875,513.0/4096, .25,.875,517.0/4096, .25,.125,517.0/4096), true),
                new Vector("partial_plane", points(.25,.125,.5, .75,.125,.5, .75,.875,.5, .25,.875,.5),
                        points(.25,.125,515.0/4096, .75,.125,515.0/4096, .75,.875,515.0/4096, .25,.875,515.0/4096), false),
                new Vector("sloped_affine", points(.25,.25,.3125, .75,.25,.4375, .75,.75,.4375, .25,.75,.3125),
                        points(.25,.25,1027.0/8192, .75,.25,1029.0/8192, .75,.75,1029.0/8192, .25,.75,1027.0/8192), false),
                new Vector("sloped_threshold_nonplanar", points(.25,.25,0, .75,.25,.25, .75,.75,.5, .25,.75,.25),
                        points(.25,.25,0, .75,.25,513.0/4096, .75,.75,515.0/4096, .25,.75,513.0/4096), false),
                new Vector("sloped_edge_nonplanar", points(0,.25,.25, .5,.25,.375, .75,.75,.4375, .25,.75,.3125),
                        points(EDGE,.25,513.0/4096, .5,.25,514.0/4096, .75,.75,1029.0/8192, .25,.75,1027.0/8192), false));
    }

    /** Face-local (u, v, inward depth) to block coordinates; u cross v is the outward normal. */
    private static double[] map(EnumFacing side, double[] value) {
        double u = value[0], v = value[1], d = value[2];
        return switch (side) {
            case DOWN -> new double[]{u, d, v};
            case UP -> new double[]{v, 1-d, u};
            case NORTH -> new double[]{v, u, d};
            case SOUTH -> new double[]{u, v, 1-d};
            case WEST -> new double[]{d, v, u};
            case EAST -> new double[]{1-d, u, v};
        };
    }

    private static double[][] map(EnumFacing side, double[][] values) {
        double[][] result = new double[4][];
        for (int i = 0; i < 4; i++) result[i] = map(side, values[i]);
        return result;
    }

    /** A wall's UV from its projected face-local position: a hand table per side. */
    private static double[] wallUv(EnumFacing side, double[] p) {
        return switch (side) {
            case DOWN, WEST -> new double[]{p[2], p[1]};
            case UP -> new double[]{p[1], 1-p[2]};
            case NORTH -> new double[]{p[1], p[2]};
            case SOUTH -> new double[]{p[1], 1-p[2]};
            case EAST -> new double[]{1-p[2], p[1]};
        };
    }

    private BakedQuad quad(double[][] xyz, EnumFacing face, int tint) {
        int[] data = new int[32];
        for (int vertex = 0; vertex < 4; vertex++) {
            int base = vertex * 8;
            for (int axis = 0; axis < 3; axis++) data[base + axis] = Float.floatToRawIntBits((float) xyz[vertex][axis]);
            int argb = COLORS[vertex];
            data[base + 3] = (argb & 0xff00ff00) | ((argb >>> 16) & 255) | ((argb & 255) << 16);
            data[base + 4] = Float.floatToRawIntBits(sprite.getInterpolatedU(SOURCE_UV[vertex][0] * 16));
            data[base + 5] = Float.floatToRawIntBits(sprite.getInterpolatedV(SOURCE_UV[vertex][1] * 16));
            data[base + 6] = LIGHT[vertex];
            data[base + 7] = NORMAL[vertex];
        }
        return new BakedQuad(data, tint, face, sprite, face.getIndex() % 2 == 0, FORMAT);
    }

    private static double[][] positions(BakedQuad quad, int stride) {
        double[][] result = new double[4][3];
        for (int v = 0; v < 4; v++) {
            for (int c = 0; c < 3; c++) result[v][c] = Float.intBitsToFloat(quad.getVertexData()[v * stride + c]);
        }
        return result;
    }

    @Test void theFacadeVectorsOnSixSides() {
        int cases = 0;
        for (EnumFacing side : EnumFacing.VALUES) {
            for (Vector vector : vectors()) {
                String where = side + " " + vector.name();
                BakedQuad actual = PlateProjection.project(quad(map(side, vector.source()), side, 3), side, THICKNESS);
                double[][] expected = map(side, vector.projected());
                double[][] got = positions(actual, 8);
                for (int v = 0; v < 4; v++) {
                    for (int c = 0; c < 3; c++) assertEquals(expected[v][c], got[v][c], EPSILON, where + " position");
                    double[] uv = vector.wall() ? wallUv(side, vector.projected()[v]) : SOURCE_UV[v];
                    double u = sprite.getMinU() + uv[0] * ((double) sprite.getMaxU() - sprite.getMinU());
                    double w = sprite.getMinV() + uv[1] * ((double) sprite.getMaxV() - sprite.getMinV());
                    assertEquals(u, Float.intBitsToFloat(actual.getVertexData()[v * 8 + 4]), EPSILON, where + " u");
                    assertEquals(w, Float.intBitsToFloat(actual.getVertexData()[v * 8 + 5]), EPSILON, where + " v");
                }
                assertEquals(vector.wall() ? -1 : 3, actual.getTintIndex(), where + " tint");
                cases++;
            }
        }
        assertEquals(48, cases);
    }

    @Test void everyOtherWordIsKept() {
        for (EnumFacing side : EnumFacing.VALUES) {
            for (Vector vector : vectors()) {
                BakedQuad source = quad(map(side, vector.source()), side, 3);
                BakedQuad actual = PlateProjection.project(source, side, THICKNESS);
                for (int v = 0; v < 4; v++) {
                    assertEquals(source.getVertexData()[v * 8 + 3], actual.getVertexData()[v * 8 + 3], "colour");
                    assertEquals(LIGHT[v], actual.getVertexData()[v * 8 + 6], "lightmap");
                    assertEquals(NORMAL[v], actual.getVertexData()[v * 8 + 7], "normal and padding");
                }
                assertSame(source.getFace(), actual.getFace());
                assertSame(source.getSprite(), actual.getSprite());
                assertSame(source.getFormat(), actual.getFormat());
                assertEquals(source.shouldApplyDiffuseLighting(), actual.shouldApplyDiffuseLighting());
            }
        }
    }

    @Test void theSourceIsNotChanged() {
        for (Vector vector : vectors()) {
            BakedQuad source = quad(map(EnumFacing.EAST, vector.source()), EnumFacing.EAST, 3);
            int[] before = source.getVertexData().clone();
            BakedQuad actual = PlateProjection.project(source, EnumFacing.EAST, THICKNESS);
            assertArrayEquals(before, source.getVertexData());
            assertNotSame(source.getVertexData(), actual.getVertexData());
        }
    }

    @Test void wallsLoseTheirTint() {
        BakedQuad wall = PlateProjection.project(quad(map(EnumFacing.UP, vectors().get(2).source()), EnumFacing.UP, 5),
                EnumFacing.UP, THICKNESS);
        BakedQuad plane = PlateProjection.project(quad(map(EnumFacing.UP, vectors().get(4).source()), EnumFacing.UP, 5),
                EnumFacing.UP, THICKNESS);
        assertEquals(-1, wall.getTintIndex());
        assertEquals(5, plane.getTintIndex());
    }

    /** A plate 1/16 thick: depth 1 goes to 1/16 + (15/16)/512 = 527/8192, depth 1/2 to 1/16 + (7/16)/512 = 519/8192. */
    @Test void aThinPlate() {
        double[][] source = points(0,0,1, 1,0,1, 1,1,1, 0,1,1);
        double[][] middle = points(.25,.25,.5, .75,.25,.5, .75,.75,.5, .25,.75,.5);
        for (EnumFacing side : EnumFacing.VALUES) {
            double[][] far = positions(PlateProjection.project(quad(map(side, source), side, -1), side, 0.0625), 8);
            double[][] mid = positions(PlateProjection.project(quad(map(side, middle), side, -1), side, 0.0625), 8);
            for (int v = 0; v < 4; v++) {
                double[] expectedFar = map(side, new double[]{source[v][0], source[v][1], 527.0 / 8192});
                double[] expectedMid = map(side, new double[]{middle[v][0], middle[v][1], 519.0 / 8192});
                for (int c = 0; c < 3; c++) {
                    assertEquals(expectedFar[c], far[v][c], EPSILON, side + " far");
                    assertEquals(expectedMid[c], mid[v][c], EPSILON, side + " middle");
                }
            }
        }
    }

    @Test void aListProjectsInOrder() {
        List<BakedQuad> sources = new ArrayList<>();
        for (Vector vector : vectors()) sources.add(quad(map(EnumFacing.SOUTH, vector.source()), EnumFacing.SOUTH, 3));
        List<BakedQuad> projected = PlateProjection.project(sources, EnumFacing.SOUTH, THICKNESS);
        assertEquals(sources.size(), projected.size());
        for (int i = 0; i < sources.size(); i++) {
            assertArrayEquals(PlateProjection.project(sources.get(i), EnumFacing.SOUTH, THICKNESS).getVertexData(),
                    projected.get(i).getVertexData());
        }
        assertThrows(UnsupportedOperationException.class, () -> projected.add(sources.getFirst()));
        assertTrue(PlateProjection.project(List.of(), EnumFacing.SOUTH, THICKNESS).isEmpty());
    }

    /**
     * A {@code BLOCK} quad with a light floor and an {@code ITEM} quad with a normal, projected and then written: the
     * writer reads the floor kept in the lightmap word and the normal kept in the normal bytes.
     */
    @Test void blockAndItemQuadsKeepTheWordsTheWriterReads() {
        double[][] opposite = map(EnumFacing.NORTH, points(0,0,1, 1,0,1, 1,1,1, 0,1,1));
        int floor = 9 << 4 | 3 << 20;
        int[] block = new int[28], item = new int[28];
        for (int v = 0; v < 4; v++) {
            for (int c = 0; c < 3; c++) {
                block[v * 7 + c] = item[v * 7 + c] = Float.floatToRawIntBits((float) opposite[v][c]);
            }
            block[v * 7 + 3] = item[v * 7 + 3] = -1;
            block[v * 7 + 4] = item[v * 7 + 4] = Float.floatToRawIntBits(sprite.getInterpolatedU(SOURCE_UV[v][0] * 16));
            block[v * 7 + 5] = item[v * 7 + 5] = Float.floatToRawIntBits(sprite.getInterpolatedV(SOURCE_UV[v][1] * 16));
            block[v * 7 + 6] = floor;
            item[v * 7 + 6] = 127 << 16; // (0, 0, 1): the quad faces south
        }
        BakedQuad blockQuad = PlateProjection.project(new BakedQuad(block, -1, EnumFacing.SOUTH, sprite, false,
                DefaultVertexFormats.BLOCK), EnumFacing.NORTH, THICKNESS);
        BakedQuad itemQuad = PlateProjection.project(new BakedQuad(item, -1, EnumFacing.SOUTH, sprite, false,
                DefaultVertexFormats.ITEM), EnumFacing.NORTH, THICKNESS);
        for (int v = 0; v < 4; v++) {
            assertEquals(floor, blockQuad.getVertexData()[v * 7 + 6]);
            assertEquals(127 << 16, itemQuad.getVertexData()[v * 7 + 6]);
            assertEquals(FAR, Float.intBitsToFloat(blockQuad.getVertexData()[v * 7 + 2]), EPSILON);
        }
        BufferBuilder blockBuffer = begun(DefaultVertexFormats.BLOCK);
        PlainWriter.write(List.of(blockQuad), Affine3.identity(), -1, 0, blockBuffer);
        BufferBuilder itemBuffer = begun(DefaultVertexFormats.ITEM);
        PlainWriter.write(List.of(itemQuad), Affine3.identity(), -1, 0, itemBuffer);
        ByteBuffer blockBytes = blockBuffer.getByteBuffer(), itemBytes = itemBuffer.getByteBuffer();
        for (int v = 0; v < 4; v++) {
            assertEquals(floor, blockBytes.getInt(v * 28 + 24), "the floor, through the writer");
            assertEquals(127 << 16, itemBytes.getInt(v * 28 + 24) & 0xffffff, "the normal, through the writer");
        }
    }

    /**
     * A represented block whose model bakes in another Forge format: the projection keeps that format, and the writer
     * writes it as it writes the same quad in {@code ITEM}, tint included.
     */
    @Test void aProjectionInAnotherFormatIsWritten() {
        VertexFormat other = DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL;
        double[][] xyz = map(EnumFacing.NORTH, vectors().get(0).source());
        int[] item = new int[28], packed = new int[28];
        for (int v = 0; v < 4; v++) {
            int u = Float.floatToRawIntBits(sprite.getInterpolatedU(SOURCE_UV[v][0] * 16));
            int w = Float.floatToRawIntBits(sprite.getInterpolatedV(SOURCE_UV[v][1] * 16));
            for (int c = 0; c < 3; c++) item[v * 7 + c] = packed[v * 7 + c] = Float.floatToRawIntBits((float) xyz[v][c]);
            item[v * 7 + 3] = packed[v * 7 + 5] = 0x80a06020 + v;
            item[v * 7 + 4] = packed[v * 7 + 3] = u;
            item[v * 7 + 5] = packed[v * 7 + 4] = w;
            item[v * 7 + 6] = packed[v * 7 + 6] = 129 << 16 & 0xff0000; // (0, 0, -1): the quad faces north
        }
        BakedQuad fromItem = PlateProjection.project(new BakedQuad(item, 0, EnumFacing.NORTH, sprite, true,
                DefaultVertexFormats.ITEM), EnumFacing.NORTH, THICKNESS);
        BakedQuad fromOther = PlateProjection.project(new BakedQuad(packed, 0, EnumFacing.NORTH, sprite, true, other),
                EnumFacing.NORTH, THICKNESS);
        assertSame(other, fromOther.getFormat());
        for (VertexFormat target : List.of(DefaultVertexFormats.ITEM, DefaultVertexFormats.BLOCK, other)) {
            BufferBuilder want = begun(target), got = begun(target);
            assertEquals(4, PlainWriter.write(List.of(fromItem), Affine3.identity(), 0x004080C0, 7 << 4, want));
            assertEquals(4, PlainWriter.write(List.of(fromOther), Affine3.identity(), 0x004080C0, 7 << 4, got));
            int length = 4 * target.getSize();
            for (int index = 0; index < length; index++) {
                assertEquals(want.getByteBuffer().get(index), got.getByteBuffer().get(index), target + " byte " + index);
            }
        }
    }

    /**
     * The fixture's tint oracle under the owner's choice: the tint stays an index, and the writer's multiplier applies
     * it. With the fixture's lookup 0x4080c0 at full alpha, red, green and blue are multiplied and alpha kept; a wall,
     * whose tint index is gone, is written as it was.
     */
    @Test void theWriterAppliesTheTintTheProjectionKeeps() {
        int[] expected = {0x80000000, 0x40000040, 0xc0008000, 0xffc00000};
        for (boolean wall : new boolean[]{false, true}) {
            double[][] xyz = map(EnumFacing.NORTH, vectors().get(wall ? 2 : 0).source());
            int[] data = new int[28];
            for (int v = 0; v < 4; v++) {
                for (int c = 0; c < 3; c++) data[v * 7 + c] = Float.floatToRawIntBits((float) xyz[v][c]);
                int argb = COLORS[v];
                data[v * 7 + 3] = (argb & 0xff00ff00) | ((argb >>> 16) & 255) | ((argb & 255) << 16);
                data[v * 7 + 4] = Float.floatToRawIntBits(sprite.getInterpolatedU(SOURCE_UV[v][0] * 16));
                data[v * 7 + 5] = Float.floatToRawIntBits(sprite.getInterpolatedV(SOURCE_UV[v][1] * 16));
                data[v * 7 + 6] = 127 << 16;
            }
            BakedQuad projected = PlateProjection.project(new BakedQuad(data, 3, EnumFacing.NORTH, sprite, false,
                    DefaultVertexFormats.ITEM), EnumFacing.NORTH, THICKNESS);
            // The lookup's alpha byte changes nothing: the writer keeps the source alpha, as the fixture does.
            for (int lookup : new int[] {0xFF4080C0, 0x004080C0}) {
                BufferBuilder buffer = begun(DefaultVertexFormats.ITEM);
                PlainWriter.write(List.of(projected), Affine3.identity(), lookup, 0, buffer);
                for (int v = 0; v < 4; v++) {
                    assertEquals(wall ? data[v * 7 + 3] : expected[v], buffer.getByteBuffer().getInt(v * 28 + 12),
                            (wall ? "wall " : "front ") + v + " under " + Integer.toHexString(lookup));
                }
            }
        }
    }

    @Test void refusals() {
        BakedQuad good = quad(map(EnumFacing.NORTH, vectors().get(4).source()), EnumFacing.NORTH, 3);
        assertThrows(IllegalArgumentException.class, () -> PlateProjection.project(good, EnumFacing.NORTH, 0));
        assertThrows(IllegalArgumentException.class, () -> PlateProjection.project(good, EnumFacing.NORTH, 1.0001));
        assertThrows(IllegalArgumentException.class, () -> PlateProjection.project(good, EnumFacing.NORTH, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> PlateProjection.project(List.of(good), EnumFacing.NORTH, -1));
        assertNotNull(PlateProjection.project(good, EnumFacing.NORTH, 1));
        assertThrows(NullPointerException.class, () -> PlateProjection.project((BakedQuad) null, EnumFacing.NORTH, .125));
        assertThrows(NullPointerException.class, () -> PlateProjection.project(good, null, .125));

        int[] nan = good.getVertexData().clone();
        nan[9] = Float.floatToRawIntBits(Float.NaN);
        assertThrows(IllegalArgumentException.class, () -> PlateProjection.project(
                new BakedQuad(nan, 3, EnumFacing.NORTH, sprite, true, FORMAT), EnumFacing.NORTH, .125));
        int[] shortData = Arrays.copyOf(good.getVertexData(), 24);
        assertThrows(IllegalArgumentException.class, () -> PlateProjection.project(
                new BakedQuad(shortData, 3, EnumFacing.NORTH, sprite, true, FORMAT), EnumFacing.NORTH, .125));
        assertThrows(IllegalArgumentException.class, () -> PlateProjection.project(
                new BakedQuad(new int[16], 3, EnumFacing.NORTH, sprite, true, DefaultVertexFormats.POSITION),
                EnumFacing.NORTH, .125));
        BakedQuad wall = quad(map(EnumFacing.NORTH, vectors().get(2).source()), EnumFacing.NORTH, 3);
        assertThrows(IllegalArgumentException.class, () -> PlateProjection.project(
                new BakedQuad(wall.getVertexData(), 3, EnumFacing.NORTH, null, true, FORMAT), EnumFacing.NORTH, .125));
        // A list refuses as a whole.
        assertThrows(IllegalArgumentException.class, () -> PlateProjection.project(List.of(good,
                new BakedQuad(nan, 3, EnumFacing.NORTH, sprite, true, FORMAT)), EnumFacing.NORTH, .125));
    }

    private static BufferBuilder begun(VertexFormat format) {
        BufferBuilder buffer = new BufferBuilder(256);
        buffer.begin(7, format);
        return buffer;
    }

    private static double[][] points(double... components) {
        double[][] result = new double[4][3];
        for (int i = 0; i < 12; i++) result[i / 3][i % 3] = components[i];
        return result;
    }

    /** The fixture's sprite: 16 by 32 at (16, 16) in a 64 by 128 atlas. */
    private static final class OracleSprite extends TextureAtlasSprite {
        OracleSprite() {
            super("orthlib:plate_oracle");
            setIconWidth(16);
            setIconHeight(32);
            initSprite(64, 128, 16, 16, false);
        }
    }
}
