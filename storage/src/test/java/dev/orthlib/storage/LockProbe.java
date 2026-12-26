package dev.orthlib.storage;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Asks another process whether a file is locked. POSIX locks belong to the process, so a lock one JVM dropped by
 * closing some channel is invisible from inside it: only another process sees the file unlocked.
 */
final class LockProbe {
    private static final int HELD = 3;
    private static final int FREE = 4;

    private LockProbe() {
    }

    /** Exits {@value #HELD} when another process holds a lock on the file, {@value #FREE} when it could take one. */
    public static void main(String[] args) throws IOException {
        try (FileChannel c = FileChannel.open(Path.of(args[0]), StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            FileLock l = c.tryLock(0, Long.MAX_VALUE, false);
            System.exit(l == null ? HELD : FREE);
        }
    }

    /** Whether a separate process finds the file locked. */
    static boolean lockedElsewhere(Path file) throws IOException, InterruptedException {
        String java = ProcessHandle.current().info().command().orElse("java");
        List<String> cmd = new ArrayList<>(List.of(java, "-cp", System.getProperty("java.class.path"),
                LockProbe.class.getName(), file.toString()));
        Process p = new ProcessBuilder(cmd).inheritIO().start();
        if (!p.waitFor(60, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new AssertionError("the lock probe did not finish");
        }
        int code = p.exitValue();
        if (code != HELD && code != FREE) {
            throw new AssertionError("the lock probe failed with exit code " + code);
        }
        return code == HELD;
    }
}
