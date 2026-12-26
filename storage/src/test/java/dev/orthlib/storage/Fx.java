package dev.orthlib.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.orthlib.storage.io.StorageIo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.UnaryOperator;

/** Test helpers: a group on the power-loss double, values, and reads that must succeed. */
final class Fx {
    static final Path ROOT = Path.of("/mem");
    static final Path WORLD = ROOT.resolve("world");
    static final StoreSpec CUBES = StoreSpec.threeAxis("cubes", "cube");
    static final StoreSpec COLUMNS = StoreSpec.twoAxis("columns", "colm");

    private Fx() {
    }

    static PowerLossIo memory() {
        return new PowerLossIo().withDirectory(ROOT).withDirectory(WORLD);
    }

    static StorageConfig.Builder config(StorageIo io) {
        return StorageConfig.builder("test:regions").store(CUBES, null).store(COLUMNS, null).io(io)
                .writeCodec(StorageConfig.WriteCodec.STORED);
    }

    static StorageGroup open(StorageIo io) throws IOException {
        return StorageGroup.open(WORLD, config(io).build());
    }

    static StorageGroup open(StorageIo io, UnaryOperator<StorageConfig.Builder> tweak) throws IOException {
        return StorageGroup.open(WORLD, tweak.apply(config(io)).build());
    }

    static byte[] value(String s, int length) {
        byte[] b = new byte[length];
        byte[] t = s.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < length; i++) {
            b[i] = t[i % t.length];
        }
        return b;
    }

    static RoundResult commit(StorageGroup g, Map<Key, byte[]> puts) throws IOException {
        return commit(g, g.store("cubes"), puts);
    }

    static RoundResult commit(StorageGroup g, Store store, Map<Key, byte[]> puts) throws IOException {
        Round r;
        try {
            r = g.round();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        try (r) {
            for (Map.Entry<Key, byte[]> e : puts.entrySet()) {
                if (e.getValue() == null) {
                    r.delete(store, e.getKey());
                } else {
                    r.put(store, e.getKey(), e.getValue());
                }
            }
            return r.commit();
        }
    }

    static void assertCommitted(RoundResult r) {
        assertTrue(r.allCommitted(), () -> "not committed: " + r);
    }

    static void assertValue(Store s, Key k, byte[] expected) throws IOException {
        ReadResult r = s.read(k);
        ReadResult.Present p = assertInstanceOf(ReadResult.Present.class, r, () -> k + " reads " + r);
        assertArrayEquals(expected, p.value(), () -> k + " holds another value");
    }

    static void assertAbsent(Store s, Key k) throws IOException {
        ReadResult r = s.read(k);
        assertInstanceOf(ReadResult.Absent.class, r, () -> k + " reads " + r);
    }

    static ReadResult.Corrupt assertCorrupt(Store s, Key k) throws IOException {
        ReadResult r = s.read(k);
        return assertInstanceOf(ReadResult.Corrupt.class, r, () -> k + " reads " + r);
    }

    static Path cubeFile(int rx, int ry, int rz) {
        return WORLD.resolve("cubes").resolve(rx + "." + ry + "." + rz + ".region");
    }

    /** Rewrites the root in a slot of a file in the double, after changing its bytes, with a fresh CRC. */
    static void patchRoot(PowerLossIo io, Path file, int slot, java.util.function.Consumer<byte[]> change) {
        byte[] all = io.cacheBytes(file);
        byte[] b = java.util.Arrays.copyOfRange(all, slot * Format.SLOT_BYTES, (slot + 1) * Format.SLOT_BYTES);
        change.accept(b);
        int l = Le.i32(b, RootBlock.LENGTH);
        Le.i32(b, RootBlock.CRC, Crc.withFieldZero(b, 0, l, RootBlock.CRC));
        io.corrupt(file, (long) slot * Format.SLOT_BYTES, b);
    }

    static RootBlock root(PowerLossIo io, Path file, int slot) throws FormatException {
        byte[] all = io.cacheBytes(file);
        return RootBlock.decode(java.util.Arrays.copyOfRange(all, slot * Format.SLOT_BYTES,
                (slot + 1) * Format.SLOT_BYTES), Format.SLOT_BYTES);
    }

    static void assertEq(long expected, long actual, String what) {
        assertEquals(expected, actual, what);
    }
}
