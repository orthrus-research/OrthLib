package dev.orthlib.testkit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class ProcessCheckpointTest {
    @TempDir Path folder;
    private static final ProcessCheckpoint.Fingerprints FINGERPRINTS = new ProcessCheckpoint.Fingerprints("1".repeat(64), "2".repeat(64), "3".repeat(64));
    private Process child(Path file, String source) throws Exception {
        String classes = Path.of(CheckpointChild.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        String main = Path.of(ProcessCheckpoint.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                classes + java.io.File.pathSeparator + main, CheckpointChild.class.getName(), file.toString(), source,
                FINGERPRINTS.dependencies(), FINGERPRINTS.resources()).redirectErrorStream(true).start();
    }
    private int exit(Process process) throws Exception {
        try {
            assertTrue(process.waitFor(10, TimeUnit.SECONDS), "child timed out");
            return process.exitValue();
        } finally { if (process.isAlive()) process.destroyForcibly(); }
    }
    @Test void requiresFreshJvmAndOwnsPayload() throws Exception {
        Path file = folder.resolve("checkpoint");
        byte[] payload = {7, 8, 9}; ProcessCheckpoint.prepare(file, "inventory-saved", FINGERPRINTS, payload); payload[0] = 0;
        assertThrows(IOException.class, () -> ProcessCheckpoint.resume(file, "inventory-saved", FINGERPRINTS));
        var process = child(file, FINGERPRINTS.source()); assertEquals(0, exit(process));
        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(output.contains(ProcessCheckpoint.processIdentity().toString()));
        assertThrows(IOException.class, () -> ProcessCheckpoint.prepare(file, "inventory-saved", FINGERPRINTS, payload));
    }
    @Test void detectsChangedEnvironmentAndTamperedPayload() throws Exception {
        Path file = folder.resolve("checkpoint"); ProcessCheckpoint.prepare(file, "inventory-saved", FINGERPRINTS, new byte[] {7, 8, 9});
        assertNotEquals(0, exit(child(file, "4".repeat(64))));
        byte[] data = Files.readAllBytes(file); data[data.length - 1] ^= 1; Files.write(file, data);
        assertNotEquals(0, exit(child(file, FINGERPRINTS.source())));
    }
    @Test void rejectsOversizedAndMalformedEvidence() throws Exception {
        Path file = folder.resolve("large"); Files.write(file, new byte[ProcessCheckpoint.MAX_PAYLOAD + 4097]);
        assertThrows(IOException.class, () -> ProcessCheckpoint.resume(file, "inventory-saved", FINGERPRINTS));
        assertThrows(IllegalArgumentException.class, () -> ProcessCheckpoint.prepare(folder.resolve("out"), "inventory-saved", FINGERPRINTS, new byte[ProcessCheckpoint.MAX_PAYLOAD + 1]));
        assertThrows(IllegalArgumentException.class, () -> new ProcessCheckpoint.Fingerprints("wrong", "2".repeat(64), "3".repeat(64)));
    }
}
