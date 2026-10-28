package dev.orthlib.api.validation;

import java.util.Objects;

/** A bounded diagnostic, without a raw payload or callback exception message. */
public record DecodeProblem(Code code, DecodePath path, String message) {

    public enum Code { LIMIT, MISSING, WRONG_TYPE, UNSUPPORTED_VERSION, INVALID_VALUE, INVALID_STRUCTURE }

    public DecodeProblem {
        Objects.requireNonNull(code);
        Objects.requireNonNull(path);
        message = boundedText(Objects.requireNonNull(message), 256);
    }

    /** Sanitizes diagnostic display text without walking or copying an arbitrarily long input. */
    public static String boundedText(String text, int maximum) {
        Objects.requireNonNull(text);
        if (maximum < 3) throw new IllegalArgumentException("Diagnostic limit must be at least three");
        boolean truncated = text.length() > maximum;
        int length = truncated ? maximum - 3 : text.length();
        StringBuilder safe = new StringBuilder(Math.min(maximum, text.length()));
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            safe.append(Character.isISOControl(c) ? '?' : c);
        }
        if (truncated) safe.append("...");
        return safe.toString();
    }
}
