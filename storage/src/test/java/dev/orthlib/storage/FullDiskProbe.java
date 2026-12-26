package dev.orthlib.storage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.Set;

/**
 * A full disk on a real file system (format section 9.2): commits a round of incompressible cubes into a group in
 * {@code FOLDER}, fills the file system with a filler file next to the folder until a write fails, gives
 * {@code SLACK} KiB of it back (so that a manifest write fits where a round does not) and waits {@code PAUSE} seconds
 * (btrfs gives a qgroup back what a truncate freed only at its next transaction commit, by default within 30 s),
 * commits {@code ROUNDS} rounds on the full disk, deletes the filler, commits again, revives the dead files, and
 * commits once more. Prints one line a round: whether it committed, each file's own failure (its type, its message
 * and, for a lack of space, the rule that recognised it), the dead files, the counter {@code outOfSpaceFailures} and
 * the usable space. Setting up the file system (a loop device, a quota) is the caller's; the JVM's locale chooses the
 * language of the system's messages.
 *
 * <pre>
 * FullDiskProbe FOLDER ROUNDS [SLACK [PAUSE]]
 * FullDiskProbe FOLDER ROUNDS small
 * </pre>
 *
 * <p>With {@code small}, the filler is a folder of 1,800-byte files instead, which btrfs mounted with
 * {@code max_inline=2048} stores in its metadata: that runs the metadata out of room while data space stays free.
 * Its full rounds then go to new region files, since a new file needs metadata where an append to an old one may be
 * paid from btrfs's reserve.
 */
public final class FullDiskProbe {
    static final StoreSpec CUBES = StoreSpec.threeAxis("cubes", "cube");

    private FullDiskProbe() {
    }

    public static void main(String[] a) throws Exception {
        Path folder = Path.of(a[0]);
        int rounds = Integer.parseInt(a[1]);
        boolean small = a.length > 2 && a[2].equals("small");
        long slack = a.length > 2 && !small ? Long.parseLong(a[2]) << 10 : 0;
        Path filler = folder.resolveSibling(folder.getFileName() + ".filler");
        Random random = new Random(20261220);
        int[] next = {0};
        try (StorageGroup g = StorageGroup.open(folder, StorageConfig.builder("probe:full").store(CUBES, null)
                .build())) {
            round(g, "before", random, next);
            if (small) {
                fillSmall(filler);
            } else {
                fill(filler, slack);
            }
            Thread.sleep(a.length > 3 ? Long.parseLong(a[3]) * 1000 : 0);
            for (int r = 1; r <= rounds; r++) {
                round(g, "full " + r, random, next, small ? r << 10 : 0);
            }
            if (small) {
                try (java.util.stream.Stream<Path> w = Files.walk(filler)) {
                    for (Path p : w.sorted(java.util.Comparator.reverseOrder()).toList()) {
                        Files.delete(p);
                    }
                }
            } else {
                Files.deleteIfExists(filler);
            }
            round(g, "room", random, next);
            Set<Path> dead = g.deadFiles();
            Set<Path> revived = g.reviveFiles(dead);
            System.out.println("revive: dead " + dead.size() + ", revived " + revived.size());
            round(g, "revived", random, next);
            System.out.println("counters: " + g.counters());
        }
    }

    /** Writes {@code filler} until a write fails, forces what it wrote, and cuts {@code slack} bytes off its end. */
    private static void fill(Path filler, long slack) throws java.io.IOException {
        byte[] chunk = new byte[1 << 20];
        new Random(1).nextBytes(chunk);
        long written = 0;
        try (java.nio.channels.FileChannel c = java.nio.channels.FileChannel.open(filler,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE)) {
            try {
                for (int size = chunk.length; size >= 4096; ) {
                    try {
                        written += c.write(java.nio.ByteBuffer.wrap(chunk, 0, size), written);
                    } catch (java.io.IOException e) {
                        size /= 2;
                        if (size < 4096) {
                            System.out.println("filled: " + (written >> 10) + " KiB, then [" + e.getMessage() + "]");
                        }
                    }
                }
            } finally {
                try {
                    if (slack > 0) {
                        c.truncate(Math.max(0, written - slack));
                    }
                    c.force(false);
                } catch (java.io.IOException e) {
                    System.out.println("filler force: [" + e.getMessage() + "]");
                }
            }
        }
    }

    /** Creates 1,800-byte files in the folder {@code filler} until one fails. */
    private static void fillSmall(Path filler) throws java.io.IOException {
        byte[] b = new byte[1800];
        new Random(2).nextBytes(b);
        Files.createDirectories(filler);
        for (int n = 0; ; n++) {
            Path sub = filler.resolve(Integer.toString(n / 5000));
            try {
                if (n % 5000 == 0) {
                    Files.createDirectories(sub);
                }
                Files.write(sub.resolve(Integer.toString(n)), b);
            } catch (java.io.IOException e) {
                System.out.println("filled: " + n + " small files, then [" + e.getMessage() + "]");
                return;
            }
        }
    }

    /** One round of 64 new cubes of 16 KiB, in eight region files. */
    private static void round(StorageGroup g, String label, Random random, int[] next) throws Exception {
        round(g, label, random, next, 0);
    }

    /** One round of 64 new cubes of 16 KiB, in eight region files at height {@code z}. */
    private static void round(StorageGroup g, String label, Random random, int[] next, int z) throws Exception {
        Store s = g.store(CUBES.name());
        RoundResult result;
        try (Round round = g.round()) {
            for (int i = 0; i < 64; i++) {
                int n = next[0] + i;
                byte[] v = new byte[16 << 10];
                random.nextBytes(v);
                round.put(s, Key.of((n % 8) * 16, n / 8, z), v);
            }
            result = round.commit();
        }
        StringBuilder b = new StringBuilder(label + ": " + (result.allCommitted() ? "committed" : "failed"));
        if (result.allCommitted()) {
            next[0] += 64;
        }
        for (RoundResult.FileResult f : result.files()) {
            Throwable t = f.failure();
            if (t != null && !(t instanceof RoundAbortedException)) {
                b.append("; ").append(f.file().getFileName()).append(": ").append(t.getClass().getSimpleName())
                        .append(" [").append(t.getMessage()).append(']');
                if (t.getCause() != null) {
                    b.append(" cause [").append(t.getCause().getMessage()).append(']');
                }
                if (t instanceof OutOfSpaceException o) {
                    // The text decides first; usableBytes() is set only when the free space did.
                    b.append(" rule=").append(o.usableBytes() < 0 ? "text" : "free-space (" + o.usableBytes() + " B)");
                } else if (t.getCause() instanceof OutOfSpaceException o) {
                    b.append(" rule=").append(o.usableBytes() < 0 ? "text" : "free-space (" + o.usableBytes() + " B)");
                }
            }
        }
        b.append("; dead ").append(g.deadFiles().size()).append(", outOfSpaceFailures ")
                .append(g.counters().outOfSpaceFailures()).append(", usable ")
                .append(Files.getFileStore(g.folder()).getUsableSpace() >> 10).append(" KiB");
        System.out.println(b);
    }
}
