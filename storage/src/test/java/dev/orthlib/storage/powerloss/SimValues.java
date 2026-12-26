package dev.orthlib.storage.powerloss;

import dev.orthlib.storage.Dictionary;
import dev.orthlib.storage.Key;
import dev.orthlib.storage.ReadResult;
import dev.orthlib.storage.StorageConfig;
import dev.orthlib.storage.StorageGroup;
import dev.orthlib.storage.Store;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.Stream;

/**
 * The values the workload writes: base records, either sampled from a storage group copy (a lab world's records) or
 * generated in the shape of cube and column records, each stamped with its key and round so that every version of a
 * key differs from the one before it.
 */
final class SimValues {
    /** The size of an incompressible value of the large-record class: it makes a column file grow past 1 MiB. */
    static final int LARGE_BYTES = 256 << 10;

    private final List<byte[]> cubes;
    private final List<byte[]> columns;

    private SimValues(List<byte[]> cubes, List<byte[]> columns) {
        if (cubes.isEmpty() || columns.isEmpty()) {
            throw new IllegalArgumentException("the value source has no cube or no column records");
        }
        this.cubes = cubes;
        this.columns = columns;
    }

    /** Generated records: NBT-shaped cubes of 9 to 10 KB and columns of about 1.4 KB, compressible as real ones are. */
    static SimValues generated(long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        List<byte[]> cubes = new ArrayList<>();
        List<byte[]> columns = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            cubes.add(cube(r));
            columns.add(column(r));
        }
        return new SimValues(cubes, columns);
    }

    /**
     * Up to {@code max} records of each store of a storage group copy ({@code cubes/} and {@code columns/}), read
     * through the library with the group opened read-only; the copy is never written.
     */
    static SimValues corpus(Path group, Dictionary cubeDict, Dictionary columnDict, int max) throws IOException {
        StorageConfig config = StorageConfig.builder(SimGroup.OWNER_FORMAT).store(SimGroup.CUBES, cubeDict)
                .store(SimGroup.COLUMNS, columnDict).readOnly(true).build();
        try (StorageGroup g = StorageGroup.open(group, config)) {
            return new SimValues(sample(g.store("cubes"), group.resolve("cubes"), 3, 16, max),
                    sample(g.store("columns"), group.resolve("columns"), 2, 32, max));
        }
    }

    private static List<byte[]> sample(Store store, Path dir, int axes, int edge, int max) throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.list(dir)) {
            files = s.filter(p -> p.toString().endsWith(".region")).sorted().toList();
        }
        List<byte[]> out = new ArrayList<>();
        for (Path f : files) {
            String[] parts = f.getFileName().toString().split("\\.");
            int rx = Integer.parseInt(parts[0]);
            int ry = axes == 3 ? Integer.parseInt(parts[1]) : 0;
            int rz = Integer.parseInt(parts[axes == 3 ? 2 : 1]);
            for (int a = 0; a < edge && out.size() < max; a++) {
                for (int b = 0; b < (axes == 3 ? edge : 1) && out.size() < max; b++) {
                    for (int c = 0; c < edge && out.size() < max; c++) {
                        Key key = axes == 3 ? Key.of(rx * edge + a, ry * edge + b, rz * edge + c)
                                : Key.of(rx * edge + a, rz * edge + c);
                        if (store.read(key) instanceof ReadResult.Present p) {
                            out.add(p.value());
                        }
                    }
                }
            }
            if (out.size() >= max) {
                break;
            }
        }
        return out;
    }

    int cubeCount() {
        return cubes.size();
    }

    int columnCount() {
        return columns.size();
    }

    /** The value of a key in a round: a base record picked by key and round, with a 16-byte stamp written into it. */
    byte[] value(String store, Key key, int round, long seed) {
        List<byte[]> pool = store.equals("cubes") ? cubes : columns;
        long h = mix(seed, round, key);
        byte[] base = pool.get((int) Long.remainderUnsigned(h, pool.size()));
        byte[] v = base.length >= 16 ? base.clone() : java.util.Arrays.copyOf(base, 16);
        int at = (int) Long.remainderUnsigned(h >>> 17, v.length - 15);
        ByteBuffer.wrap(v, at, 16).putInt(round).putInt(key.x()).putInt(key.y()).putInt(key.z());
        return v;
    }

    /** An incompressible value of {@link #LARGE_BYTES}, unique to its key and round. */
    static byte[] large(Key key, int round, long seed) {
        byte[] v = new byte[LARGE_BYTES];
        new SplittableRandom(mix(seed, round, key)).nextBytes(v);
        return v;
    }

    private static long mix(long seed, int round, Key key) {
        long h = seed * 0x9E3779B97F4A7C15L + round;
        h = h * 31 + key.x();
        h = h * 31 + key.y();
        h = h * 31 + key.z();
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        return h;
    }

    // ---------------------------------------------------------------- generated records

    private static final String[] TILES = {"minecraft:chest", "minecraft:furnace", "minecraft:hopper",
        "gregtech:machine", "gregtech:cable"};

    private static byte[] cube(SplittableRandom r) {
        int surface = r.nextInt(2, 14);
        var bytes = new ByteArrayOutputStream(10_000);
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(10);
            out.writeUTF("Level");
            out.writeByte(3);
            out.writeUTF("y");
            out.writeInt(r.nextInt(-2, 8));
            byte[] blocks = new byte[4096];
            byte[] light = new byte[2048];
            for (int i = 0; i < 4096; i++) {
                int y = i >> 8;
                blocks[i] = (byte) (y < surface - 3 ? 1 : y < surface ? 3 : y == surface ? 2 : 0);
                if (r.nextInt(40) == 0) {
                    blocks[i] = (byte) r.nextInt(1, 60);
                }
            }
            for (int i = 0; i < 2048; i++) {
                light[i] = (byte) ((i >> 7) > surface ? 0xff : r.nextInt(3) == 0 ? r.nextInt(256) : 0);
            }
            tag(out, 7, "Blocks", blocks);
            tag(out, 7, "Data", new byte[2048]);
            tag(out, 7, "SkyLight", light);
            tag(out, 7, "BlockLight", new byte[2048]);
            out.writeByte(9);
            out.writeUTF("TileEntities");
            int tiles = r.nextInt(4);
            out.writeByte(10);
            out.writeInt(tiles);
            for (int t = 0; t < tiles; t++) {
                out.writeByte(8);
                out.writeUTF("id");
                out.writeUTF(TILES[r.nextInt(TILES.length)]);
                out.writeByte(3);
                out.writeUTF("x");
                out.writeInt(r.nextInt(16));
                out.writeByte(0);
            }
            out.writeByte(0);
            out.writeByte(0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static byte[] column(SplittableRandom r) {
        var bytes = new ByteArrayOutputStream(1_500);
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(10);
            out.writeUTF("Level");
            byte[] biomes = new byte[256];
            int biome = r.nextInt(40);
            for (int i = 0; i < 256; i++) {
                biomes[i] = (byte) (r.nextInt(30) == 0 ? r.nextInt(40) : biome);
            }
            tag(out, 7, "Biomes", biomes);
            out.writeByte(11);
            out.writeUTF("HeightMap");
            out.writeInt(256);
            int h = r.nextInt(50, 90);
            for (int i = 0; i < 256; i++) {
                out.writeInt(h + r.nextInt(3));
            }
            out.writeByte(0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static void tag(DataOutputStream out, int type, String name, byte[] b) throws IOException {
        out.writeByte(type);
        out.writeUTF(name);
        out.writeInt(b.length);
        out.write(b);
    }
}
