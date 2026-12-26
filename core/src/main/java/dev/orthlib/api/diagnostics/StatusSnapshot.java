package dev.orthlib.api.diagnostics;

import java.util.List;
import java.util.Objects;

/**
 * Immutable, bounded display data. Codes are consumer-defined namespaced identifiers, not
 * executable requirements. Formatting, localization and transport belong to the consumer.
 */
public record StatusSnapshot(String code, List<Scalar> arguments, List<Detail> details) {

    public static final int MAX_CODE_LENGTH = 128;
    public static final int MAX_TEXT_LENGTH = 256;
    public static final int MAX_ARGUMENTS = 8;
    public static final int MAX_DETAILS = 16;
    public static final int MAX_TOTAL_TEXT_LENGTH = 8192;
    public static final StatusSnapshot EMPTY = new StatusSnapshot("orthlib:none", List.of(), List.of());

    public StatusSnapshot {
        requireCode(code);
        arguments = copyArguments(arguments);
        Objects.requireNonNull(details);
        if (details.size() > MAX_DETAILS) {
            throw new IllegalArgumentException("Too many status details");
        }
        details = List.copyOf(details);
        int length = code.length() + textLength(arguments);
        for (Detail detail : details) {
            length += detail.code().length() + textLength(detail.arguments());
        }
        if (length > MAX_TOTAL_TEXT_LENGTH) {
            throw new IllegalArgumentException("Status text budget exceeded");
        }
        if (code.equals("orthlib:none") && (!arguments.isEmpty() || !details.isEmpty())) {
            throw new IllegalArgumentException("Empty status cannot carry details");
        }
    }

    public static StatusSnapshot of(String code) {
        return new StatusSnapshot(code, List.of(), List.of());
    }

    public boolean isEmpty() {
        return code.equals("orthlib:none");
    }

    private static void requireCode(String code) {
        Objects.requireNonNull(code);
        if (code.length() > MAX_CODE_LENGTH || !code.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            throw new IllegalArgumentException("Expected a bounded namespaced status code");
        }
    }

    private static List<Scalar> copyArguments(List<Scalar> arguments) {
        Objects.requireNonNull(arguments);
        if (arguments.size() > MAX_ARGUMENTS) {
            throw new IllegalArgumentException("Too many status arguments");
        }
        return List.copyOf(arguments);
    }

    private static int textLength(List<Scalar> arguments) {
        int length = 0;
        for (Scalar argument : arguments) {
            if (argument instanceof Text text) length += text.value().length();
        }
        return length;
    }

    /** Nonrecursive detail; it cannot embed another status or any native/evaluator object. */
    public record Detail(String code, List<Scalar> arguments) {

        public Detail {
            requireCode(code);
            arguments = copyArguments(arguments);
        }
    }

    public sealed interface Scalar permits Text, IntegerValue, DecimalValue, BooleanValue { }

    public record Text(String value) implements Scalar {

        public Text {
            Objects.requireNonNull(value);
            if (value.length() > MAX_TEXT_LENGTH) {
                throw new IllegalArgumentException("Status text argument too long");
            }
        }
    }

    public record IntegerValue(long value) implements Scalar { }

    public record DecimalValue(double value) implements Scalar {

        public DecimalValue {
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("Status decimal must be finite");
            }
        }
    }

    public record BooleanValue(boolean value) implements Scalar { }
}
