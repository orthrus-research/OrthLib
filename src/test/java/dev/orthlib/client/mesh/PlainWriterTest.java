package dev.orthlib.client.mesh;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Orientation;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.LightFloor;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshPart;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import dev.orthlib.api.mesh.PartLayer;
import dev.orthlib.api.render.GameLayer;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraftforge.client.model.pipeline.LightUtil;
import org.junit.jupiter.api.Test;

/**
 * The plain writer's bytes, against vertices written by hand through the game's own {@link BufferBuilder} from the
 * parts' descriptions: positions and winding from {@link MeshQuad#transformed}, normals from the mapped quad's own
 * geometry, UVs through the sprite, shade from Forge's {@link LightUtil#diffuseLight(float, float, float)}.
 */
class PlainWriterTest {
    private static final String SPRITE = "orthlib:test";
    private static final Bounds3 BOX = new Bounds3(new Point3(0.25, 0.125, 0.25), new Point3(0.75, 1, 0.75));
    private static final int COLOUR = 0x80a06020;
    private static final LightFloor FLOOR = LightFloor.of(9, 3);
    private static final List<VertexFormat> TARGETS = List.of(DefaultVertexFormats.BLOCK, DefaultVertexFormats.ITEM,
            DefaultVertexFormats.POSITION_TEX_COLOR, DefaultVertexFormats.POSITION_COLOR,
            DefaultVertexFormats.POSITION_TEX_LMAP_COLOR, DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL);

    /** Material 0 plain, 1 tinted, 2 floored; each quad a face of {@link #BOX}. */
    private static final List<MeshMaterial> MATERIALS = List.of(new MeshMaterial(SPRITE, COLOUR, -1, true),
            new MeshMaterial(SPRITE, COLOUR, 0, true), new MeshMaterial(SPRITE, COLOUR, -1, true, FLOOR));
    private static final List<MeshQuad> QUADS = List.of(MeshQuad.cuboidFace(BOX, BoxFace.MAX_Y, 0, false),
            MeshQuad.cuboidFace(BOX, BoxFace.MIN_X, 1, false), MeshQuad.cuboidFace(BOX, BoxFace.MAX_Z, 2, false),
            MeshQuad.cuboidFace(BOX, BoxFace.MIN_Y, 1, true));

    private final LightFloorBakeTest.Sprite sprite = new LightFloorBakeTest.Sprite();

    private PartCatalog catalog(List<MeshMaterial> materials) {
        MeshPart part = new MeshPart(MeshDefinition.of(QUADS, materials), PartLayer.game(GameLayer.SOLID));
        MeshPart other = new MeshPart(MeshDefinition.of(List.of(MeshQuad.cuboidFace(BOX, BoxFace.MAX_X, 0, false)),
                materials), PartLayer.game(GameLayer.CUTOUT));
        return PartCatalog.bake(List.of(other, part), new Object(), Map.of(SPRITE, sprite), Map.of(), () -> { });
    }

    private static List<Affine3> transforms() {
        List<Affine3> maps = new ArrayList<>();
        maps.add(Affine3.identity());
        maps.add(Affine3.translation(1.5, -2, 0.25));
        for (Orientation orientation : Orientation.all()) {
            maps.add(orientation.aboutBlockCentre());
            maps.add(orientation.aboutBlockCentre().then(Affine3.translation(0, -7, 0)));
        }
        maps.add(Affine3.scale(2, 0.5, 1));
        maps.add(Affine3.scale(-1, 1, 1));
        maps.add(Affine3.scale(1, 1, -1).then(Affine3.translation(0.5, 0, 3)));
        return maps;
    }

    @Test void bytesForEachTransform() {
        PartCatalog catalog = catalog(MATERIALS);
        int argb = 0xC0FF8040, light = 7 << 4 | 12 << 20;
        for (Affine3 map : transforms()) {
            for (VertexFormat format : TARGETS) {
                BufferBuilder written = begun(format);
                assertEquals(16, PlainWriter.write(catalog.quads(1), map, argb, light, written));
                BufferBuilder oracle = begun(format);
                for (MeshQuad quad : QUADS) expected(oracle, quad, MATERIALS.get(quad.material()), map, argb, light);
                assertArrayEquals(bytes(oracle), bytes(written), format + " under " + java.util.Arrays.toString(map.coefficients()));
            }
        }
    }

    @Test void aShearIsWrittenWithinOneStepOfEachByte() {
        // A sheared normal is not exact in float, so its normal and shade bytes may differ by one.
        PartCatalog catalog = catalog(MATERIALS);
        Affine3 shear = Affine3.of(1, 0.5, 0, 0, 0, 1, 0, 0, 0.25, 0, 1, 0);
        for (VertexFormat format : TARGETS) {
            BufferBuilder written = begun(format);
            PlainWriter.write(catalog.quads(1), shear, -1, 0, written);
            BufferBuilder oracle = begun(format);
            for (MeshQuad quad : QUADS) expected(oracle, quad, MATERIALS.get(quad.material()), shear, -1, 0);
            byte[] want = bytes(oracle), got = bytes(written);
            assertEquals(want.length, got.length);
            for (int index = 0; index < want.length; index++) {
                VertexFormatElement element = elementAt(format, index % format.getSize());
                if (element.getUsage() == VertexFormatElement.EnumUsage.POSITION
                        || element.getUsage() == VertexFormatElement.EnumUsage.UV) {
                    assertEquals(want[index], got[index], format + " byte " + index);
                } else {
                    assertTrue(Math.abs(want[index] - got[index]) <= 1, format + " byte " + index);
                }
            }
        }
    }

    @Test void theIdentityWritesTheBakedWords() {
        List<MeshMaterial> unshaded = List.of(new MeshMaterial(SPRITE, COLOUR, -1, false),
                new MeshMaterial(SPRITE, COLOUR, 0, false), new MeshMaterial(SPRITE, COLOUR, -1, false, FLOOR));
        List<BakedQuad> quads = catalog(unshaded).quads(1);
        for (BakedQuad quad : quads) {
            BufferBuilder buffer = begun(quad.getFormat());
            PlainWriter.write(List.of(quad), Affine3.identity(), -1, 0, buffer);
            assertArrayEquals(quad.getVertexData(), words(buffer), quad.getFormat().toString());
        }
    }

    @Test void anItemQuadWithNoNormalTakesItsGeometricNormal() {
        BakedQuad baked = catalog(MATERIALS).quads(1).getFirst();
        int[] data = baked.getVertexData().clone();
        for (int corner = 0; corner < 4; corner++) data[corner * 7 + 6] = 0;
        BakedQuad unnormalled = new BakedQuad(data, -1, baked.getFace(), sprite, true, DefaultVertexFormats.ITEM);
        BufferBuilder written = begun(DefaultVertexFormats.ITEM), oracle = begun(DefaultVertexFormats.ITEM);
        PlainWriter.write(List.of(unnormalled), Affine3.identity(), -1, 0, written);
        PlainWriter.write(List.of(baked), Affine3.identity(), -1, 0, oracle);
        assertArrayEquals(bytes(oracle), bytes(written), "the top face's normal, (0, 1, 0)");
    }

    @Test void aReflectionReversesTheWinding() {
        PartCatalog catalog = catalog(MATERIALS);
        for (Affine3 map : List.of(Affine3.scale(-1, 1, 1), Affine3.scale(1, -2, 1), Affine3.scale(-1, -1, -1))) {
            BufferBuilder buffer = begun(DefaultVertexFormats.POSITION_COLOR);
            PlainWriter.write(catalog.quads(1), map, -1, 0, buffer);
            ByteBuffer data = buffer.getByteBuffer();
            int size = DefaultVertexFormats.POSITION_COLOR.getSize();
            for (int quad = 0; quad < QUADS.size(); quad++) {
                double[][] p = new double[3][3];
                for (int corner = 0; corner < 3; corner++) {
                    for (int axis = 0; axis < 3; axis++) p[corner][axis] = data.getFloat((quad * 4 + corner) * size + axis * 4);
                }
                double[] a = {p[1][0] - p[0][0], p[1][1] - p[0][1], p[1][2] - p[0][2]};
                double[] b = {p[2][0] - p[1][0], p[2][1] - p[1][1], p[2][2] - p[1][2]};
                Point3 outward = QUADS.get(quad).transformed(map).normal();
                double dot = (a[1] * b[2] - a[2] * b[1]) * outward.x() + (a[2] * b[0] - a[0] * b[2]) * outward.y()
                        + (a[0] * b[1] - a[1] * b[0]) * outward.z();
                assertTrue(dot > 0, "quad " + quad + " stays outward");
            }
        }
    }

    @Test void colourMultipliesTintedQuadsOnly() {
        PartCatalog catalog = catalog(MATERIALS);
        BufferBuilder buffer = begun(DefaultVertexFormats.ITEM);
        PlainWriter.write(catalog.quads(1), Affine3.identity(), 0x80408000, 0, buffer);
        ByteBuffer data = buffer.getByteBuffer();
        int size = DefaultVertexFormats.ITEM.getSize();
        // Quad 0 untinted: its baked a0 60 20 80. Quad 1 tinted: red, green and blue times the multiplier's over 255,
        // and its own alpha kept, as the game's block colours keep it.
        assertArrayEquals(new byte[] {(byte) 0xa0, 0x60, 0x20, (byte) 0x80}, colour(data, 0, size));
        assertArrayEquals(new byte[] {(byte) (int) (0xa0 * (0x40 / 255f)), (byte) (int) (0x60 * (0x80 / 255f)), 0,
                (byte) 0x80}, colour(data, 4, size));
        assertArrayEquals(colour(data, 4, size), colour(data, 12, size), "every tinted quad");
    }

    @Test void aTintedQuadKeepsItsAlphaWhateverTheMultipliersAlpha() {
        PartCatalog catalog = catalog(MATERIALS);
        byte[] reference = null;
        for (int alpha : new int[] {0xFF, 0x80, 0x01, 0x00}) {
            BufferBuilder buffer = begun(DefaultVertexFormats.ITEM);
            PlainWriter.write(catalog.quads(1), Affine3.identity(), alpha << 24 | 0x408000, 0, buffer);
            byte[] tinted = colour(buffer.getByteBuffer(), 4, DefaultVertexFormats.ITEM.getSize());
            assertEquals((byte) (COLOUR >>> 24), tinted[3], "the baked alpha under multiplier alpha " + alpha);
            if (reference == null) reference = tinted;
            assertArrayEquals(reference, tinted, "the multiplier's alpha byte changes nothing");
        }
    }

    @Test void lightIsTheLargerOfPackedAndFloor() {
        PartCatalog catalog = catalog(MATERIALS);
        int[][] cases = {{0, 0, 9, 3}, {12, 1, 12, 3}, {2, 15, 9, 15}, {15, 15, 15, 15}};
        for (int[] c : cases) {
            BufferBuilder buffer = begun(DefaultVertexFormats.BLOCK);
            PlainWriter.write(catalog.quads(1), Affine3.identity(), -1, c[0] << 4 | c[1] << 20, buffer);
            int[] words = words(buffer);
            assertEquals(c[0] << 4 | c[1] << 20, words[6], "an unfloored quad takes the packed light");
            assertEquals(c[2] << 4 | c[3] << 20, words[2 * 28 + 6], "the floored quad keeps the larger of each channel");
        }
    }

    @Test void theBuffersTranslationAppliesAndStateIsKept() {
        PartCatalog catalog = catalog(MATERIALS);
        BufferBuilder buffer = begun(DefaultVertexFormats.BLOCK);
        buffer.setTranslation(10, -20, 30.5);
        PlainWriter.write(catalog.quads(1), Affine3.identity(), -1, 0, buffer);
        assertSame(DefaultVertexFormats.BLOCK, buffer.getVertexFormat());
        assertEquals(7, buffer.getDrawMode());
        assertEquals(16, buffer.getVertexCount());
        assertFalse(buffer.isColorDisabled());
        ByteBuffer data = buffer.getByteBuffer();
        MeshVertex first = QUADS.getFirst().vertices().getFirst();
        assertEquals((float) (first.position().x() + 10), data.getFloat(0));
        assertEquals((float) (first.position().y() - 20), data.getFloat(4));
        assertEquals((float) (first.position().z() + 30.5), data.getFloat(8));
        // The translation is still the host's: the next vertex the host writes is moved by it.
        buffer.pos(0, 0, 0).color(0, 0, 0, 0).tex(0, 0).lightmap(0, 0).endVertex();
        int at = 16 * DefaultVertexFormats.BLOCK.getSize();
        assertEquals(10f, data.getFloat(at));
        assertEquals(-20f, data.getFloat(at + 4));
        assertEquals(30.5f, data.getFloat(at + 8));
    }

    @Test void aRefusedWriteWritesNothing() {
        List<BakedQuad> good = catalog(MATERIALS).quads(1);
        BufferBuilder buffer = begun(DefaultVertexFormats.BLOCK);
        PlainWriter.write(good, Affine3.identity(), -1, 0, buffer);
        byte[] before = bytes(buffer);
        for (BakedQuad foreign : unreadable()) {
            List<BakedQuad> mixed = new ArrayList<>(good);
            mixed.add(foreign);
            assertThrows(IllegalArgumentException.class, () -> PlainWriter.write(mixed, Affine3.identity(), -1, 0, buffer),
                    foreign.getFormat() + " of " + foreign.getVertexData().length + " words");
            assertArrayEquals(before, bytes(buffer));
            assertEquals(16, buffer.getVertexCount());
        }

        VertexFormat floatNormal = new VertexFormat().addElement(DefaultVertexFormats.POSITION_3F)
                .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumUsage.NORMAL, 3));
        BufferBuilder unsupported = begun(floatNormal);
        assertThrows(IllegalArgumentException.class, () -> PlainWriter.write(good, Affine3.identity(), -1, 0, unsupported));
        assertEquals(0, unsupported.getVertexCount());

        BufferBuilder triangles = new BufferBuilder(1024);
        triangles.begin(4, DefaultVertexFormats.BLOCK);
        assertThrows(IllegalArgumentException.class, () -> PlainWriter.write(good, Affine3.identity(), -1, 0, triangles));
        assertEquals(0, triangles.getVertexCount());

        BufferBuilder colourless = begun(DefaultVertexFormats.BLOCK);
        colourless.noColor();
        assertThrows(IllegalArgumentException.class, () -> PlainWriter.write(good, Affine3.identity(), -1, 0, colourless));
        assertEquals(0, colourless.getVertexCount());
    }

    @Test void partQuadsAreTheDescriptionsInOrderAndEmptyOnceRetired() {
        PartCatalog catalog = catalog(MATERIALS);
        List<BakedQuad> quads = catalog.quads(1);
        assertEquals(4, quads.size());
        assertSame(quads, catalog.quads(1), "made at bake");
        int[] formats = {0, 0, 1, 0};
        for (int index = 0; index < 4; index++) {
            assertSame(formats[index] == 1 ? DefaultVertexFormats.BLOCK : DefaultVertexFormats.ITEM, quads.get(index).getFormat());
            float x = Float.intBitsToFloat(quads.get(index).getVertexData()[0]);
            assertEquals((float) QUADS.get(index).vertices().getFirst().position().x(), x);
        }
        assertEquals(1, catalog.quads(0).size());
        assertThrows(IndexOutOfBoundsException.class, () -> catalog.quads(2));
        assertThrows(IndexOutOfBoundsException.class, () -> catalog.quads(-1));
        assertThrows(UnsupportedOperationException.class, () -> quads.add(quads.getFirst()));
        catalog.close();
        assertSame(List.of(), catalog.quads(1));
    }

    /** Forge's position, UV, colour and normal format, which has no lightmap. */
    private static final VertexFormat TEX_COLOR_NORMAL = DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL;
    /** Every element the writer reads, in an order of its own, with a padding byte after the normal. */
    private static final VertexFormat PADDED = new VertexFormat().addElement(DefaultVertexFormats.POSITION_3F)
            .addElement(DefaultVertexFormats.NORMAL_3B).addElement(DefaultVertexFormats.PADDING_1B)
            .addElement(DefaultVertexFormats.TEX_2F).addElement(DefaultVertexFormats.TEX_2S)
            .addElement(DefaultVertexFormats.COLOR_4UB);
    /** A normal whose bytes start one byte into a word: padding, then the normal, then the rest. */
    private static final VertexFormat SHIFTED = new VertexFormat().addElement(DefaultVertexFormats.POSITION_3F)
            .addElement(DefaultVertexFormats.PADDING_1B).addElement(DefaultVertexFormats.NORMAL_3B)
            .addElement(DefaultVertexFormats.COLOR_4UB).addElement(DefaultVertexFormats.TEX_2F);

    /**
     * The catalog's quads packed by hand into {@code format}: each element the format has is taken from the game's
     * {@code ITEM} or {@code BLOCK} words (position, colour, UV, and the normal or the light floor, whichever the source
     * quad bakes); an element the source lacks is left zero.
     */
    private static List<BakedQuad> repacked(List<BakedQuad> quads, VertexFormat format) {
        List<BakedQuad> out = new ArrayList<>();
        int stride = format.getIntegerSize();
        for (BakedQuad quad : quads) {
            int[] source = quad.getVertexData(), data = new int[4 * stride];
            boolean block = quad.getFormat() == DefaultVertexFormats.BLOCK;
            for (int corner = 0; corner < 4; corner++) {
                for (int index = 0; index < format.getElementCount(); index++) {
                    VertexFormatElement element = format.getElement(index);
                    int at = corner * stride, word = at + format.getOffset(index) / 4, shift = format.getOffset(index) % 4 * 8;
                    int from = corner * 7;
                    switch (element.getUsage()) {
                        case POSITION -> { data[word] = source[from]; data[word + 1] = source[from + 1]; data[word + 2] = source[from + 2]; }
                        case COLOR -> data[word] = source[from + 3];
                        case UV -> {
                            if (element.getIndex() == 0) { data[word] = source[from + 4]; data[word + 1] = source[from + 5]; }
                            else if (block) data[word] = source[from + 6];
                        }
                        case NORMAL -> { if (!block) data[word] |= (source[from + 6] & 0xFFFFFF) << shift; }
                        default -> { }
                    }
                }
            }
            out.add(new BakedQuad(data, quad.getTintIndex(), quad.getFace(), quad.getSprite(),
                    quad.shouldApplyDiffuseLighting(), format));
        }
        return out;
    }

    @Test void otherFormatsAreReadByTheirOffsets() {
        PartCatalog catalog = catalog(MATERIALS);
        int argb = 0xC0FF8040, light = 7 << 4 | 12 << 20;
        for (VertexFormat source : List.of(TEX_COLOR_NORMAL, PADDED, SHIFTED)) {
            List<BakedQuad> quads = repacked(catalog.quads(1), source);
            // Without a lightmap the floored quad has no floor; with one it keeps the floor BLOCK baked.
            boolean floors = source.hasUvOffset(1);
            for (Affine3 map : transforms()) {
                for (VertexFormat format : TARGETS) {
                    BufferBuilder written = begun(format);
                    assertEquals(16, PlainWriter.write(quads, map, argb, light, written));
                    BufferBuilder oracle = begun(format);
                    for (MeshQuad quad : QUADS) {
                        MeshMaterial material = MATERIALS.get(quad.material());
                        if (!floors) material = new MeshMaterial(material.spriteId(), material.argb(), material.tintIndex(), material.diffuse());
                        expected(oracle, quad, material, map, argb, light);
                    }
                    assertArrayEquals(bytes(oracle), bytes(written), source + " into " + format + " under "
                            + java.util.Arrays.toString(map.coefficients()));
                }
            }
        }
    }

    @Test void aQuadWithoutColourIsWhite() {
        // POSITION_TEX: no colour, no normal, no lightmap. The normal comes from the geometry: the top face, (0, 1, 0).
        BakedQuad top = repacked(catalog(MATERIALS).quads(1), DefaultVertexFormats.POSITION_TEX).getFirst();
        BakedQuad tinted = new BakedQuad(top.getVertexData(), 0, top.getFace(), sprite, false, top.getFormat());
        BufferBuilder buffer = begun(DefaultVertexFormats.POSITION_COLOR);
        PlainWriter.write(List.of(top, tinted), Affine3.identity(), 0x00408000, 0, buffer);
        ByteBuffer data = buffer.getByteBuffer();
        int size = DefaultVertexFormats.POSITION_COLOR.getSize();
        float shade = LightUtil.diffuseLight(0, 1, 0);
        byte white = (byte) (int) (255 * shade);
        assertArrayEquals(new byte[] {white, white, white, (byte) 0xFF}, colour(data, 0, size), "untinted white, shaded");
        assertArrayEquals(new byte[] {(byte) (int) (255 * (0x40 / 255f)), (byte) (int) (255 * (0x80 / 255f)), 0, (byte) 0xFF},
                colour(data, 4, size), "tinted white, unshaded, alpha kept");
    }

    /** Quads the writer cannot read: each would be refused before anything is written. */
    private List<BakedQuad> unreadable() {
        net.minecraft.util.EnumFacing up = net.minecraft.util.EnumFacing.UP;
        VertexFormatElement floatNormal =
                new VertexFormatElement(0, VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumUsage.NORMAL, 3);
        VertexFormatElement floatLightmap =
                new VertexFormatElement(1, VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumUsage.UV, 2);
        List<VertexFormat> formats = List.of(
                new VertexFormat(DefaultVertexFormats.POSITION_TEX).addElement(floatNormal),
                new VertexFormat(DefaultVertexFormats.POSITION_TEX).addElement(floatLightmap),
                new VertexFormat(DefaultVertexFormats.POSITION_COLOR), // no UV
                new VertexFormat().addElement(DefaultVertexFormats.TEX_2F).addElement(DefaultVertexFormats.COLOR_4UB), // no position
                new VertexFormat().addElement(DefaultVertexFormats.POSITION_3F).addElement(DefaultVertexFormats.PADDING_1B)
                        .addElement(DefaultVertexFormats.TEX_2F).addElement(DefaultVertexFormats.PADDING_1B)
                        .addElement(DefaultVertexFormats.PADDING_1B).addElement(DefaultVertexFormats.PADDING_1B), // UV off a word
                new VertexFormat().addElement(DefaultVertexFormats.POSITION_3F).addElement(DefaultVertexFormats.PADDING_1B)
                        .addElement(DefaultVertexFormats.PADDING_1B).addElement(DefaultVertexFormats.NORMAL_3B)
                        .addElement(DefaultVertexFormats.PADDING_1B).addElement(DefaultVertexFormats.PADDING_1B)
                        .addElement(DefaultVertexFormats.PADDING_1B).addElement(DefaultVertexFormats.TEX_2F), // normal across words
                new VertexFormat(DefaultVertexFormats.POSITION_TEX).addElement(DefaultVertexFormats.TEX_2F), // two first UVs
                new VertexFormat(DefaultVertexFormats.POSITION_TEX).addElement(DefaultVertexFormats.PADDING_1B)); // not whole words
        List<BakedQuad> quads = new ArrayList<>();
        for (VertexFormat format : formats) {
            quads.add(new BakedQuad(new int[4 * Math.max(1, format.getIntegerSize())], -1, up, sprite, true, format));
        }
        quads.add(new BakedQuad(new int[4 * 7 - 1], -1, up, sprite, true, DefaultVertexFormats.ITEM)); // short
        quads.add(new BakedQuad(new int[4 * 7], -1, up, sprite, true, DefaultVertexFormats.POSITION_TEX)); // long
        return quads;
    }

    @Test void manyFormatsAndAChangedFormatAreReadAgain() {
        // More formats than the writer keeps: each is read again when it comes back, and writes the same bytes.
        List<BakedQuad> source = catalog(MATERIALS).quads(1);
        List<List<BakedQuad>> lists = new ArrayList<>();
        for (int index = 0; index < 24; index++) lists.add(repacked(source, new VertexFormat(PADDED)));
        BufferBuilder reference = begun(DefaultVertexFormats.BLOCK);
        PlainWriter.write(lists.getFirst(), Affine3.identity(), 0xC0FF8040, 240, reference);
        for (int round = 0; round < 2; round++) {
            for (List<BakedQuad> quads : lists) {
                BufferBuilder buffer = begun(DefaultVertexFormats.BLOCK);
                PlainWriter.write(quads, Affine3.identity(), 0xC0FF8040, 240, buffer);
                assertArrayEquals(bytes(reference), bytes(buffer));
            }
        }
        // A format changed after the writer read it is read again: a quad of its old length no longer fits it.
        VertexFormat changing = new VertexFormat(DefaultVertexFormats.POSITION_TEX);
        BakedQuad quad = repacked(source, changing).getFirst();
        BufferBuilder buffer = begun(DefaultVertexFormats.POSITION_TEX_COLOR);
        assertEquals(4, PlainWriter.write(List.of(quad), Affine3.identity(), -1, 0, buffer));
        changing.addElement(DefaultVertexFormats.COLOR_4UB);
        assertThrows(IllegalArgumentException.class, () -> PlainWriter.write(List.of(quad), Affine3.identity(), -1, 0, buffer));
        assertEquals(4, buffer.getVertexCount());
    }

    @Test void writingAllocatesNothing() {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        PartCatalog catalog = catalog(MATERIALS);
        List<BakedQuad> padded = repacked(catalog.quads(1), PADDED), shifted = repacked(catalog.quads(1), SHIFTED);
        Affine3[] segments = new Affine3[256];
        for (int index = 0; index < segments.length; index++) segments[index] = Affine3.translation(0, -1 - index, 0);
        for (VertexFormat format : TARGETS) {
            BufferBuilder buffer = new BufferBuilder(3 * segments.length * 16 * format.getSize() / 4 + 64);
            long sink = 0;
            for (int round = 0; round < 4; round++) {
                buffer.begin(7, format);
                long before = threads.getCurrentThreadAllocatedBytes();
                for (Affine3 segment : segments) sink += PlainWriter.write(catalog.quads(1), segment, 0xff808080, 240, buffer);
                // Formats other than the game's two, read from the writer's cache once the first round has seen them.
                for (Affine3 segment : segments) sink += PlainWriter.write(padded, segment, 0xff808080, 240, buffer);
                for (Affine3 segment : segments) sink += PlainWriter.write(shifted, segment, 0x00808080, 240, buffer);
                long after = threads.getCurrentThreadAllocatedBytes();
                buffer.finishDrawing();
                if (round == 3) assertEquals(0, after - before - (sink < 0 ? 1 : 0), format.toString());
            }
        }
    }

    @Test void writingMakesNoGlCall() throws IOException {
        for (String file : List.of("PlainWriter.class", "PlainWriter$Layout.class")) {
            try (InputStream in = PlainWriter.class.getResourceAsStream(file)) {
                String pool = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
                for (String forbidden : List.of("org/lwjgl", "GlStateManager", "OpenGlHelper", "Tessellator",
                        "finishDrawing", "setTranslation", "drawBatch")) {
                    assertFalse(pool.contains(forbidden), file + ": " + forbidden);
                }
                assertFalse(pool.contains("\u0000\u0005begin"), file + ": no call named begin");
            }
        }
    }

    /** One quad as the arithmetic of the acceptance profile has it, written through the game's own buffer. */
    private void expected(BufferBuilder oracle, MeshQuad source, MeshMaterial material, Affine3 map, int argb, int light) {
        MeshQuad mapped = source.transformed(map);
        Point3 n = mapped.normal();
        float nx = (float) n.x(), ny = (float) n.y(), nz = (float) n.z();
        VertexFormat format = oracle.getVertexFormat();
        float shade = !format.hasNormal() && material.diffuse() ? LightUtil.diffuseLight(nx, ny, nz) : 1f;
        int c = material.argb();
        int r = c >>> 16 & 255, g = c >>> 8 & 255, b = c & 255, a = c >>> 24;
        boolean tinted = material.tintIndex() >= 0;
        int outR = tinted ? (int) (r * ((argb >>> 16 & 255) / 255f) * shade) : (int) (r * shade);
        int outG = tinted ? (int) (g * ((argb >>> 8 & 255) / 255f) * shade) : (int) (g * shade);
        int outB = tinted ? (int) (b * ((argb & 255) / 255f) * shade) : (int) (b * shade);
        int outA = a;
        LightFloor floor = material.lightFloor();
        int block = Math.max(light & 0xFFFF, floor.block() << 4), sky = Math.max(light >>> 16, floor.sky() << 4);
        for (MeshVertex vertex : mapped.vertices()) {
            for (int index = 0; index < format.getElementCount(); index++) {
                VertexFormatElement element = format.getElement(index);
                switch (element.getUsage()) {
                    case POSITION -> oracle.pos(vertex.position().x(), vertex.position().y(), vertex.position().z());
                    case COLOR -> oracle.color(outR, outG, outB, outA);
                    case UV -> {
                        if (element.getIndex() == 0) {
                            oracle.tex(sprite.getInterpolatedU(vertex.u() * 16), sprite.getInterpolatedV(vertex.v() * 16));
                        } else {
                            oracle.lightmap(sky, block);
                        }
                    }
                    case NORMAL -> oracle.normal(nx, ny, nz);
                    default -> { }
                }
            }
            oracle.endVertex();
        }
    }

    private static BufferBuilder begun(VertexFormat format) {
        BufferBuilder buffer = new BufferBuilder(4096);
        buffer.begin(7, format);
        return buffer;
    }

    private static byte[] bytes(BufferBuilder buffer) {
        byte[] out = new byte[buffer.getVertexCount() * buffer.getVertexFormat().getSize()];
        buffer.getByteBuffer().duplicate().position(0).get(out);
        return out;
    }

    private static int[] words(BufferBuilder buffer) {
        int[] out = new int[buffer.getVertexCount() * buffer.getVertexFormat().getIntegerSize()];
        buffer.getByteBuffer().duplicate().position(0).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer().get(out);
        return out;
    }

    private static byte[] colour(ByteBuffer data, int vertex, int size) {
        byte[] out = new byte[4];
        for (int index = 0; index < 4; index++) out[index] = data.get(vertex * size + 12 + index);
        return out;
    }

    private static VertexFormatElement elementAt(VertexFormat format, int byteOffset) {
        for (int index = format.getElementCount() - 1; index >= 0; index--) {
            if (format.getOffset(index) <= byteOffset) return format.getElement(index);
        }
        throw new AssertionError();
    }
}
