package dev.orthlib.verification.r3;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Bounded assertion stream for standalone fixture evidence; never shipped. */
public final class Checks {
    private static final int MAX_CHECKS = 2_000_000;
    private final Set<String> ids = new HashSet<>();
    private final Map<String, Integer> counts = new HashMap<>();
    private final MessageDigest stream;

    public Checks() {
        try { stream = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    public void check(String id, boolean value) {
        record(id, value, "boolean");
    }

    public void near(String id, double actual, double expected, double tolerance) {
        boolean pass = Double.isFinite(actual) && Double.isFinite(expected)
            && Double.isFinite(tolerance) && tolerance >= 0
            && Math.abs(actual - expected) <= tolerance;
        record(id, pass, Double.toHexString(actual) + "/" + Double.toHexString(expected)
            + "/" + Double.toHexString(tolerance));
    }

    private void record(String id, boolean pass, String detail) {
        if (id == null || id.isBlank() || id.length() > 300 || ids.size() >= MAX_CHECKS) {
            throw new AssertionError("Invalid or excessive assertion identifier");
        }
        if (!ids.add(id)) throw new AssertionError("Duplicate assertion: " + id);
        if (!pass) throw new AssertionError(id + ": " + detail);
        String family = id.contains("_") ? id.substring(0, id.indexOf('_')) : id;
        counts.merge(family, 1, Integer::sum);
        byte[] bytes = (id + "\n" + detail + "\n").getBytes(StandardCharsets.UTF_8);
        stream.update(bytes);
    }

    public String json() {
        StringBuilder result = new StringBuilder("{\"checks\":").append(ids.size())
            .append(",\"assertionStreamSha256\":\"").append(HexFormat.of().formatHex(stream.digest()))
            .append("\",\"families\":{");
        boolean first = true;
        for (var entry : new TreeMap<>(counts).entrySet()) {
            if (!first) result.append(',');
            result.append('"').append(entry.getKey()).append("\":").append(entry.getValue());
            first = false;
        }
        return result.append("}}").toString();
    }
}
