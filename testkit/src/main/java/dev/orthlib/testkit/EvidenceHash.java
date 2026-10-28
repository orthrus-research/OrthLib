package dev.orthlib.testkit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** SHA-256 helpers for source-bound development evidence. */
public final class EvidenceHash {
    private EvidenceHash() {}
    public static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    public static String bytes(byte[] value) { return HexFormat.of().formatHex(sha256().digest(value)); }
    public static String file(Path path) throws IOException {
        var digest = sha256();
        try (var input = Files.newInputStream(path)) {
            byte[] buffer = new byte[8192];
            for (int n; (n = input.read(buffer)) != -1;) digest.update(buffer, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    public static void requireFile(Path path, String expected) throws IOException {
        requireDigest(expected);
        if (!file(path).equals(expected)) throw new IOException("Evidence digest mismatch");
    }
    public static String requireDigest(String digest) {
        if (digest == null || !digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Expected lowercase SHA-256");
        return digest;
    }
}
