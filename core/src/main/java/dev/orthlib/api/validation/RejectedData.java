package dev.orthlib.api.validation;

import java.util.Objects;

/** Full-or-none rejected-data retention. No truncated prefix is represented as a complete payload. */
public sealed interface RejectedData permits RejectedData.None, RejectedData.Omitted, RejectedData.Complete {

    record None() implements RejectedData { }

    enum Reason { LIMIT, UNSAFE_STRUCTURE, ENCODING_FAILURE }

    record Omitted(Reason reason) implements RejectedData {
        public Omitted { Objects.requireNonNull(reason); }
    }

    /** An owned complete encoding. The producer must enforce its retention budget before constructing this. */
    final class Complete implements RejectedData {
        private final String format;
        private final byte[] bytes;

        public Complete(String format, byte[] bytes) {
            Objects.requireNonNull(format);
            if (format.isEmpty() || format.length() > 128 || !format.matches("[a-z0-9_.:/-]+")) {
                throw new IllegalArgumentException("Invalid retained-data format");
            }
            this.format = format;
            this.bytes = Objects.requireNonNull(bytes).clone();
        }

        public String format() { return format; }
        public byte[] bytes() { return bytes.clone(); }
        public int size() { return bytes.length; }
    }
}
