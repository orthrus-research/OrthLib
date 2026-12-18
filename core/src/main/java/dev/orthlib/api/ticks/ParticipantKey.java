package dev.orthlib.api.ticks;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** A participant's stable namespaced name. It orders participants and keys their streams. */
public record ParticipantKey(String key) implements Comparable<ParticipantKey> {

    public static final int MAX_KEY_LENGTH = 128;

    public ParticipantKey {
        Objects.requireNonNull(key);
        if (key.length() > MAX_KEY_LENGTH || !key.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            throw new IllegalArgumentException("Expected a bounded namespaced participant key");
        }
    }

    /** 64-bit FNV-1a over the key's UTF-8 bytes; part of every stream this participant draws. */
    public long fingerprint() {
        long hash = 0xcbf29ce484222325L;
        for (byte b : key.getBytes(StandardCharsets.UTF_8)) {
            hash ^= b & 0xff;
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    @Override
    public int compareTo(ParticipantKey other) {
        return key.compareTo(other.key);
    }
}
