package dev.orthlib.storage.zstd;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Generated inputs for the zstd tests: NBT-shaped cube records of a made-up terrain, and plain shapes (text, runs,
 * noise). Nothing here comes from a real world.
 */
final class TestData {
    private TestData() {
    }

    private static final String[] TILES = {"minecraft:chest", "minecraft:furnace", "minecraft:sign", "orthlib:probe",
        "gregtech:machine", "gregtech:cable", "minecraft:hopper"};
    private static final String[] ITEMS = {"minecraft:cobblestone", "minecraft:iron_ingot", "minecraft:coal",
        "gregtech:meta_item_1", "minecraft:torch", "minecraft:dirt"};

    /**
     * A cube record: 16 x 16 x 16 block ids under a height field, block metadata, light, a height map and a few tile
     * entities, as big-endian NBT.
     */
    static byte[] cube(SplittableRandom r) {
        int cy = r.nextInt(-2, 8);
        int surface = r.nextInt(40, 90);
        int roughness = r.nextInt(1, 8);
        boolean modded = r.nextInt(3) == 0;
        var bytes = new ByteArrayOutputStream(8192);
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(10);
            out.writeUTF("");
            out.writeByte(10);
            out.writeUTF("Level");
            out.writeByte(3);
            out.writeUTF("v");
            out.writeInt(1);
            out.writeByte(3);
            out.writeUTF("y");
            out.writeInt(cy);
            out.writeByte(1);
            out.writeUTF("populated");
            out.writeByte(r.nextInt(2));
            int[] height = new int[256];
            for (int i = 0; i < 256; i++) height[i] = surface + r.nextInt(roughness) - ((i >> 4) + (i & 15)) / 8;
            byte[] blocks = new byte[4096];
            byte[] meta = new byte[2048];
            byte[] sky = new byte[2048];
            byte[] light = new byte[2048];
            for (int y = 0; y < 16; y++) {
                int wy = cy * 16 + y;
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int i = y << 8 | z << 4 | x;
                        int h = height[z << 4 | x];
                        int id;
                        if (wy > h) id = wy < 62 ? 9 : 0;
                        else if (wy == h) id = 2;
                        else if (wy > h - 4) id = 3;
                        else if (r.nextInt(60) == 0) id = 14 + r.nextInt(3);
                        else if (r.nextInt(40) == 0) id = 0;
                        else id = modded && r.nextInt(25) == 0 ? 200 + r.nextInt(30) : 1;
                        blocks[i] = (byte) id;
                        if (id == 1 && r.nextInt(8) == 0) meta[i >> 1] |= (byte) ((r.nextInt(1, 7)) << ((i & 1) * 4));
                        int s = wy > h ? 15 : Math.max(0, 15 - (h - wy) * 3);
                        sky[i >> 1] |= (byte) (s << ((i & 1) * 4));
                        if (id == 0 && wy <= h && r.nextInt(30) == 0) light[i >> 1] |= (byte) (14 << ((i & 1) * 4));
                    }
                }
            }
            out.writeByte(9);
            out.writeUTF("Sections");
            out.writeByte(10);
            out.writeInt(1);
            writeBytes(out, "Blocks", blocks);
            writeBytes(out, "Data", meta);
            writeBytes(out, "BlockLight", light);
            writeBytes(out, "SkyLight", sky);
            if (modded) {
                byte[] add = new byte[2048];
                for (int i = 0; i < 4096; i++) if ((blocks[i] & 0xFF) >= 200) add[i >> 1] |= (byte) (1 << ((i & 1) * 4));
                writeBytes(out, "Add", add);
            }
            out.writeByte(0);
            out.writeByte(11);
            out.writeUTF("HeightMap");
            out.writeInt(256);
            for (int h : height) out.writeInt(h);
            int tiles = r.nextInt(4) == 0 ? r.nextInt(1, 6) : 0;
            out.writeByte(9);
            out.writeUTF("TileEntities");
            out.writeByte(10);
            out.writeInt(tiles);
            for (int t = 0; t < tiles; t++) {
                writeString(out, "id", TILES[r.nextInt(TILES.length)]);
                writeInt(out, "x", r.nextInt(-3000, 3000));
                writeInt(out, "y", cy * 16 + r.nextInt(16));
                writeInt(out, "z", r.nextInt(-3000, 3000));
                int items = r.nextInt(8);
                out.writeByte(9);
                out.writeUTF("Items");
                out.writeByte(10);
                out.writeInt(items);
                for (int k = 0; k < items; k++) {
                    writeString(out, "id", ITEMS[r.nextInt(ITEMS.length)]);
                    out.writeByte(1);
                    out.writeUTF("Count");
                    out.writeByte(r.nextInt(1, 65));
                    out.writeByte(1);
                    out.writeUTF("Slot");
                    out.writeByte(k);
                    out.writeByte(0);
                }
                out.writeByte(0);
            }
            out.writeByte(9);
            out.writeUTF("Entities");
            out.writeByte(10);
            out.writeInt(0);
            out.writeByte(0);
            out.writeByte(0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static void writeBytes(DataOutputStream out, String name, byte[] b) throws IOException {
        out.writeByte(7);
        out.writeUTF(name);
        out.writeInt(b.length);
        out.write(b);
    }

    private static void writeString(DataOutputStream out, String name, String value) throws IOException {
        out.writeByte(8);
        out.writeUTF(name);
        out.writeUTF(value);
    }

    private static void writeInt(DataOutputStream out, String name, int value) throws IOException {
        out.writeByte(3);
        out.writeUTF(name);
        out.writeInt(value);
    }

    static List<byte[]> cubes(long seed, int count) {
        SplittableRandom r = new SplittableRandom(seed);
        List<byte[]> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) out.add(cube(r));
        return out;
    }

    private static final String[] WORDS = ("the of and to in is was that for on with as by at from region storage "
        + "record cube column dictionary frame block literal sequence offset match length huffman table state "
        + "stream window content checksum").split(" ");

    static byte[] text(SplittableRandom r, int n) {
        StringBuilder b = new StringBuilder(n + 16);
        while (b.length() < n) {
            b.append(WORDS[r.nextInt(WORDS.length)]);
            b.append(r.nextInt(12) == 0 ? ".\n" : " ");
            if (r.nextInt(50) == 0) b.append(r.nextLong());
        }
        return b.substring(0, n).getBytes(StandardCharsets.US_ASCII);
    }

    static byte[] noise(SplittableRandom r, int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = (byte) r.nextInt(256);
        return b;
    }

    /** Runs of repeated bytes and short patterns, for RLE blocks, RLE literals and overlapping matches. */
    static byte[] runs(SplittableRandom r, int n) {
        byte[] b = new byte[n];
        int i = 0;
        while (i < n) {
            int len = Math.min(n - i, r.nextInt(1, r.nextInt(4) == 0 ? 3000 : 40));
            int period = r.nextInt(1, 9);
            for (int k = 0; k < period && i + k < n; k++) b[i + k] = (byte) r.nextInt(256);
            for (int k = period; k < len; k++) b[i + k] = b[i + k - period];
            i += len;
        }
        return b;
    }

    /** Few distinct symbols with a skewed distribution: Huffman literals with long codes. */
    static byte[] skewed(SplittableRandom r, int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) {
            int v = Integer.numberOfTrailingZeros(r.nextInt() | 1 << 20);
            b[i] = (byte) ('a' + v);
        }
        return b;
    }
}
