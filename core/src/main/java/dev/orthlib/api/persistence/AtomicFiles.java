package dev.orthlib.api.persistence;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;

/**
 * Required-atomic single-file replacement for caller-coordinated, exclusively written paths.
 * Forces the temporary file before moving it; does not promise directory or power-loss durability.
 */
public final class AtomicFiles {
    public enum Phase { CREATE_TEMP, OPEN_TEMP, WRITE, FORCE, CLOSE, MOVE, CLEANUP }
    public enum Effect { UNCHANGED, REPLACED, UNCERTAIN }

    /** A successful atomic move after the complete temporary file was forced and closed. */
    public record Replacement(int byteCount) {
        public Replacement {
            if (byteCount < 0) throw new IllegalArgumentException("Negative replacement size");
        }
    }

    /** Operational evidence, not a serialized diagnostic payload. Cleanup failures are suppressed. */
    public static final class ReplacementException extends IOException {
        private final Phase phase;
        private final Effect effect;

        private ReplacementException(Phase phase, Effect effect, IOException cause) {
            super("Atomic file replacement failed during " + phase + " (" + effect + ")", cause);
            this.phase = phase;
            this.effect = effect;
        }

        public Phase phase() { return phase; }
        public Effect effect() { return effect; }
    }

    private AtomicFiles() { }

    /**
     * Copies the complete encoding before effects, rejecting an oversized encoding before creating
     * a file. The parent directory must already exist. No non-atomic fallback or backup is made.
     * Callers own schema encoding, writer coordination, path authorization and recovery policy.
     */
    public static Replacement replace(Path target, byte[] completeEncoding, int maxBytes) throws IOException {
        return replace(target, completeEncoding, maxBytes, NativeOperations.INSTANCE);
    }

    static Replacement replace(Path target, byte[] completeEncoding, int maxBytes,
                               Operations operations) throws IOException {
        Objects.requireNonNull(target);
        Objects.requireNonNull(completeEncoding);
        Objects.requireNonNull(operations);
        if (maxBytes < 0 || completeEncoding.length > maxBytes) {
            throw new IllegalArgumentException("Replacement exceeds its byte bound");
        }
        Path destination = target.toAbsolutePath();
        if (destination.getFileName() == null) throw new IllegalArgumentException("Target must name a file");
        byte[] owned = completeEncoding.clone();
        @Nullable Path temporary = null;
        @Nullable Output output = null;
        @Nullable Throwable failure = null;
        Phase phase = Phase.CREATE_TEMP;
        Effect effect = Effect.UNCHANGED;
        try {
            temporary = Objects.requireNonNull(operations.createTemp(destination.getParent()));
            phase = Phase.OPEN_TEMP;
            output = Objects.requireNonNull(operations.open(temporary));
            phase = Phase.WRITE;
            output.write(owned);
            phase = Phase.FORCE;
            output.force();
            phase = Phase.CLOSE;
            Output closing = output;
            output = null;
            closing.close();
            phase = Phase.MOVE;
            effect = Effect.UNCERTAIN;
            operations.move(temporary, destination);
            effect = Effect.REPLACED;
        } catch (IOException operational) {
            if (phase == Phase.MOVE && operational instanceof AtomicMoveNotSupportedException) {
                effect = Effect.UNCHANGED;
            }
            failure = new ReplacementException(phase, effect, operational);
        } catch (RuntimeException | Error unexpected) {
            failure = unexpected;
        }

        if (output != null) {
            try { output.close(); }
            catch (IOException cleanup) { failure = combine(failure, new ReplacementException(Phase.CLOSE, effect, cleanup)); }
            catch (RuntimeException | Error cleanup) { failure = combine(failure, cleanup); }
        }
        if (temporary != null && effect != Effect.REPLACED) {
            try { operations.delete(temporary); }
            catch (IOException cleanup) { failure = combine(failure, new ReplacementException(Phase.CLEANUP, effect, cleanup)); }
            catch (RuntimeException | Error cleanup) { failure = combine(failure, cleanup); }
        }
        if (failure instanceof IOException io) throw io;
        if (failure instanceof RuntimeException runtime) throw runtime;
        if (failure instanceof Error fatal) throw fatal;
        return new Replacement(owned.length);
    }

    private static Throwable combine(@Nullable Throwable primary, Throwable cleanup) {
        if (primary == null) return cleanup;
        if (cleanup instanceof Error && !(primary instanceof Error)) {
            cleanup.addSuppressed(primary);
            return cleanup;
        }
        if (primary != cleanup) primary.addSuppressed(cleanup);
        return primary;
    }

    interface Operations {
        Path createTemp(Path directory) throws IOException;
        Output open(Path path) throws IOException;
        void move(Path source, Path destination) throws IOException;
        void delete(Path path) throws IOException;
    }

    interface Output extends AutoCloseable {
        void write(byte[] data) throws IOException;
        void force() throws IOException;
        @Override void close() throws IOException;
    }

    private enum NativeOperations implements Operations {
        INSTANCE;

        @Override
        public Path createTemp(Path directory) throws IOException {
            return Files.createTempFile(directory, ".orthlib-", ".tmp");
        }

        @Override
        public Output open(Path path) throws IOException {
            FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
            return new Output() {
                @Override
                public void write(byte[] data) throws IOException {
                    ByteBuffer buffer = ByteBuffer.wrap(data);
                    while (buffer.hasRemaining()) {
                        if (channel.write(buffer) == 0) throw new IOException("Temporary file write made no progress");
                    }
                }

                @Override public void force() throws IOException { channel.force(true); }
                @Override public void close() throws IOException { channel.close(); }
            };
        }

        @Override
        public void move(Path source, Path destination) throws IOException {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }

        @Override
        public void delete(Path path) throws IOException { Files.deleteIfExists(path); }
    }
}
