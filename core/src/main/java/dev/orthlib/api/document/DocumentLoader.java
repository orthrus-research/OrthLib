package dev.orthlib.api.document;

import dev.orthlib.api.validation.DecodeException;
import dev.orthlib.api.validation.DecodePath;
import dev.orthlib.api.validation.DecodeProblem;
import dev.orthlib.api.validation.DecodeResult;
import dev.orthlib.api.validation.RejectedData;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded original-byte loading and explicit forward migration of consumer-owned immutable values.
 * This class supplies no document grammar, schema, registrations or writes. Only explicit
 * {@link DecodeException} values are data rejections; other failures keep their operational type.
 */
public final class DocumentLoader<T> {
    public static final int MAX_MIGRATION_STEPS = 256;

    /** Inclusive raw-byte and full-or-none retention bounds. Zero retention disables retention. */
    public record Limits(int maxInputBytes, int maxRetainedBytes, int maxMigrationSteps) {
        public static final Limits DEFAULT = new Limits(2_097_152, 0, 32);

        public Limits {
            if (maxInputBytes < 0 || maxRetainedBytes < 0 || maxMigrationSteps < 0 ||
                    maxMigrationSteps > MAX_MIGRATION_STEPS) {
                throw new IllegalArgumentException("Invalid document limits");
            }
        }
    }

    /** A decoder must validate the complete encoding, including its explicit version field. */
    @FunctionalInterface
    public interface Decoder<T> {
        Versioned<T> decode(InputStream bytes) throws IOException;
    }

    /** Values and every migration output must be immutable or exclusively owned by the consumer. */
    public record Versioned<T>(int version, T value) {
        public Versioned {
            if (version < 0) throw new IllegalArgumentException("Negative document version");
            Objects.requireNonNull(value);
        }
    }

    @FunctionalInterface
    public interface Migration<T> {
        T apply(T previous) throws DecodeException;
    }

    /** One explicit, strictly advancing edge; schema conversion remains consumer policy. */
    public record Step<T>(int fromVersion, int toVersion, Migration<T> migration) {
        public Step {
            if (fromVersion < 0 || toVersion <= fromVersion) {
                throw new IllegalArgumentException("Migration must advance a nonnegative version");
            }
            Objects.requireNonNull(migration);
        }
    }

    /** The path includes its source and target, or one version when no migration was needed. */
    public record Loaded<T>(T value, int sourceVersion, int targetVersion, List<Integer> migrationPath) {
        public Loaded {
            Objects.requireNonNull(value);
            Objects.requireNonNull(migrationPath);
            if (migrationPath.size() > MAX_MIGRATION_STEPS + 1) {
                throw new IllegalArgumentException("Migration path exceeds its bound");
            }
            migrationPath = List.copyOf(migrationPath);
            if (sourceVersion < 0 || targetVersion < sourceVersion || migrationPath.isEmpty() ||
                    migrationPath.getFirst() != sourceVersion || migrationPath.getLast() != targetVersion) {
                throw new IllegalArgumentException("Invalid migration path endpoints");
            }
            for (int i = 1; i < migrationPath.size(); i++) {
                if (migrationPath.get(i) <= migrationPath.get(i - 1)) {
                    throw new IllegalArgumentException("Migration path must advance");
                }
            }
        }
    }

    private final Limits limits;
    private final String retainedFormat;
    private final int targetVersion;
    private final Decoder<T> decoder;
    private final Map<Integer, Step<T>> steps;

    /**
     * Copies and validates the plan without invoking callbacks. At most 256 edges are admitted.
     * The retained format identifies the consumer's original encoding, not an OrthLib envelope.
     */
    public DocumentLoader(Limits limits, String retainedFormat, int targetVersion,
                          Decoder<T> decoder, List<Step<T>> steps) {
        this.limits = Objects.requireNonNull(limits);
        this.retainedFormat = Objects.requireNonNull(retainedFormat);
        if (retainedFormat.isEmpty() || retainedFormat.length() > 128 ||
                !retainedFormat.matches("[a-z0-9_.:/-]+")) {
            throw new IllegalArgumentException("Invalid retained-data format");
        }
        if (targetVersion < 0) throw new IllegalArgumentException("Negative target version");
        this.targetVersion = targetVersion;
        this.decoder = Objects.requireNonNull(decoder);
        Objects.requireNonNull(steps);
        if (steps.size() > MAX_MIGRATION_STEPS) {
            throw new IllegalArgumentException("Migration plan exceeds 256 edges");
        }
        Map<Integer, Step<T>> owned = new HashMap<>();
        for (Step<T> step : steps) {
            Objects.requireNonNull(step);
            if (step.toVersion() > targetVersion || owned.putIfAbsent(step.fromVersion(), step) != null) {
                throw new IllegalArgumentException("Migration edges must be unique and end at or before the target");
            }
        }
        this.steps = Map.copyOf(owned);
    }

    /** Owns and closes the opened file. The file is never rewritten, including after migration. */
    public DecodeResult<Loaded<T>> load(Path source) throws IOException {
        try (InputStream input = Files.newInputStream(Objects.requireNonNull(source))) {
            return load(input);
        }
    }

    /**
     * Borrows the source without closing it. Reads at most maxInputBytes plus one probe byte.
     * Decoding receives a private in-memory stream and cannot close the borrowed source.
     */
    public DecodeResult<Loaded<T>> load(InputStream source) throws IOException {
        Objects.requireNonNull(source);
        ByteArrayOutputStream collected = new ByteArrayOutputStream(Math.min(limits.maxInputBytes(), 8192));
        byte[] buffer = new byte[Math.min(Math.max(limits.maxInputBytes(), 1), 8192)];
        while (collected.size() < limits.maxInputBytes()) {
            int request = Math.min(buffer.length, limits.maxInputBytes() - collected.size());
            int count = source.read(buffer, 0, request);
            if (count < 0) return decode(collected.toByteArray());
            if (count == 0) throw new IOException("Document input made no progress");
            if (count > request) throw new IOException("Document input returned an invalid byte count");
            collected.write(buffer, 0, count);
        }
        if (source.read() != -1) {
            return rejected(problem(DecodeProblem.Code.LIMIT, "Document byte limit exceeded"),
                    limits.maxRetainedBytes() == 0 ? new RejectedData.None() :
                            new RejectedData.Omitted(RejectedData.Reason.LIMIT));
        }
        return decode(collected.toByteArray());
    }

    /**
     * A reporting UTF-8 reader. Malformed encoding is an explicit data rejection, with no raw
     * decoder message retained. Closing this reader closes its input, like InputStreamReader.
     */
    public static Reader utf8Reader(InputStream source) {
        return new Utf8Reader(Objects.requireNonNull(source));
    }

    private DecodeResult<Loaded<T>> decode(byte[] original) throws IOException {
        try {
            Versioned<T> decoded = Objects.requireNonNull(decoder.decode(new ByteArrayInputStream(original)));
            List<Step<T>> route = route(decoded.version());
            List<Integer> path = new ArrayList<>(route.size() + 1);
            path.add(decoded.version());
            T value = decoded.value();
            for (Step<T> step : route) {
                value = Objects.requireNonNull(step.migration().apply(value));
                path.add(step.toVersion());
            }
            return new DecodeResult.Success<>(new Loaded<>(value, decoded.version(), targetVersion, path));
        } catch (DecodeException failure) {
            RejectedData retained = limits.maxRetainedBytes() == 0 ? new RejectedData.None() :
                    original.length <= limits.maxRetainedBytes() ?
                            new RejectedData.Complete(retainedFormat, original) :
                            new RejectedData.Omitted(RejectedData.Reason.LIMIT);
            return rejected(failure.problem(), retained);
        }
    }

    private List<Step<T>> route(int sourceVersion) throws DecodeException {
        if (sourceVersion > targetVersion) {
            throw new DecodeException(problem(DecodeProblem.Code.UNSUPPORTED_VERSION,
                    "Document version is newer than the supported target"));
        }
        List<Step<T>> route = new ArrayList<>();
        int version = sourceVersion;
        while (version != targetVersion) {
            if (route.size() == limits.maxMigrationSteps()) {
                throw new DecodeException(problem(DecodeProblem.Code.LIMIT, "Document migration step limit exceeded"));
            }
            Step<T> step = steps.get(version);
            if (step == null) {
                throw new DecodeException(problem(DecodeProblem.Code.UNSUPPORTED_VERSION,
                        "No complete migration route to the supported version"));
            }
            route.add(step);
            version = step.toVersion();
        }
        return List.copyOf(route);
    }

    private static DecodeProblem problem(DecodeProblem.Code code, String message) {
        return new DecodeProblem(code, DecodePath.ROOT, message);
    }

    private static <T> DecodeResult<T> rejected(DecodeProblem problem, RejectedData retained) {
        return new DecodeResult.Rejected<>(problem, retained);
    }

    private static final class Utf8Reader extends Reader {
        private final Reader source;

        private Utf8Reader(InputStream source) {
            this.source = new InputStreamReader(source, StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT));
        }

        @Override
        public int read(char[] buffer, int offset, int length) throws IOException {
            try {
                return source.read(buffer, offset, length);
            } catch (CharacterCodingException failure) {
                throw new DecodeException(problem(DecodeProblem.Code.INVALID_VALUE, "Invalid UTF-8 document encoding"));
            }
        }

        @Override
        public void close() throws IOException { source.close(); }
    }
}
