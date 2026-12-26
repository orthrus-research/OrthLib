package dev.orthlib.storage.zstd;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * Readers for the local corpora that the optional tests use; none of them is in the repository. A world corpus is a
 * folder of world copies, each with the OpenCubicChunks layout ({@code region3d/*.3dr}, {@code region2d/*.2dr}). The
 * files are only read.
 */
final class LocalCorpora {
    private LocalCorpora() {
    }

    /** The worlds of a world corpus: its subfolders that hold a {@code region3d} folder, by name. */
    static List<Path> worlds(Path corpus) throws IOException {
        try (Stream<Path> s = Files.list(corpus)) {
            return s.filter(p -> Files.isDirectory(p.resolve("region3d"))).sorted().toList();
        }
    }

    /**
     * Up to {@code max} cube (or column) records of a world, spread evenly over all of them in file and slot order,
     * decoded from their gzip sectors to raw bytes. Returns the selection; {@code total[0]} receives the world's count.
     */
    static List<byte[]> entries(Path world, boolean cubes, int max, long[] total) throws IOException {
        Path dir = world.resolve(cubes ? "region3d" : "region2d");
        String suffix = cubes ? ".3dr" : ".2dr";
        int keys = cubes ? 4096 : 1024;
        List<byte[]> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        List<Path> files;
        try (Stream<Path> s = Files.list(dir)) {
            files = s.filter(p -> p.toString().endsWith(suffix)).sorted().toList();
        }
        List<long[]> locations = new ArrayList<>();
        for (int f = 0; f < files.size(); f++) {
            try (FileChannel ch = FileChannel.open(files.get(f), StandardOpenOption.READ)) {
                ByteBuffer header = ByteBuffer.allocate(keys * 4);
                ch.read(header, 0);
                for (int i = 0; i < keys; i++) {
                    int packed = header.getInt(i * 4);
                    if (packed != 0) locations.add(new long[] {f, (long) (packed >>> 8) * 512});
                }
            }
        }
        total[0] = locations.size();
        int n = Math.min(max, locations.size());
        for (int k = 0; k < n; k++) {
            long[] loc = locations.get((int) ((long) k * locations.size() / n));
            try (FileChannel ch = FileChannel.open(files.get((int) loc[0]), StandardOpenOption.READ)) {
                ByteBuffer length = ByteBuffer.allocate(4);
                ch.read(length, loc[1]);
                int size = length.getInt(0);
                if (size <= 0 || size > 64 << 20) continue;
                ByteBuffer gz = ByteBuffer.allocate(size);
                ch.read(gz, loc[1] + 4);
                try (var in = new GZIPInputStream(new ByteArrayInputStream(gz.array()))) {
                    out.add(in.readAllBytes());
                } catch (IOException e) {
                    // A damaged sector in a copy is not this decoder's concern.
                }
            }
        }
        return out;
    }

    /** Every {@code size}-th entry, up to {@code max}, spread over the whole list. */
    static List<byte[]> stride(List<byte[]> all, int max) {
        if (all.size() <= max) return all;
        List<byte[]> out = new ArrayList<>(max);
        for (int i = 0; i < max; i++) out.add(all.get((int) ((long) i * all.size() / max)));
        return out;
    }

    /**
     * A decodecorpus frame turned into the v1 profile: decodecorpus always sets the content checksum, so this clears
     * the flag and drops the checksum's four bytes.
     */
    static byte[] withoutChecksum(byte[] frame) {
        if ((frame[4] & 0x04) == 0) return frame;
        byte[] out = java.util.Arrays.copyOf(frame, frame.length - 4);
        out[4] &= (byte) ~0x04;
        return out;
    }
}
