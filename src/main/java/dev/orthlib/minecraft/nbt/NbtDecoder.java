package dev.orthlib.minecraft.nbt;

import dev.orthlib.api.validation.DecodeException;
import dev.orthlib.api.validation.DecodePath;
import dev.orthlib.api.validation.DecodeProblem;
import dev.orthlib.api.validation.DecodeResult;
import dev.orthlib.api.validation.RejectedData;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;

import org.jspecify.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Map;
import java.util.Objects;

/**
 * Decodes already-materialized native trees on the caller's owning thread. The caller must exclude
 * concurrent source mutation. This is not a bounded decompressor, NBT wire parser or registry codec.
 */
public final class NbtDecoder {

    private NbtDecoder() { }

    public static <T> DecodeResult<T> decode(@Nullable NBTBase source, NbtLimits limits, NbtSchema<T> schema) {
        Objects.requireNonNull(limits);
        Objects.requireNonNull(schema);
        NBTBase snapshot;
        try {
            if (source == null) throw NbtNode.problem(DecodeProblem.Code.MISSING, DecodePath.ROOT, "NBT value is missing");
            new NbtValidation(limits).validate(source);
            snapshot = source.copy();
        } catch (DecodeException failure) {
            RejectedData retained = limits.maxRetainedBytes() == 0 ? new RejectedData.None() :
                new RejectedData.Omitted(failure.problem().code() == DecodeProblem.Code.LIMIT ?
                    RejectedData.Reason.LIMIT : RejectedData.Reason.UNSAFE_STRUCTURE);
            return new DecodeResult.Rejected<>(failure.problem(), retained);
        }
        try {
            return new DecodeResult.Success<>(schema.decode(new NbtNode(snapshot, DecodePath.ROOT)));
        } catch (DecodeException failure) {
            return new DecodeResult.Rejected<>(failure.problem(), retain(snapshot, limits.maxRetainedBytes()));
        }
    }

    /** Exact INT version; absent, wrong-type and unsupported versions never decode as an empty/default value. */
    public static <T> DecodeResult<T> decodeVersioned(@Nullable NBTBase source, NbtLimits limits,
                                                      String versionField, Map<Integer, NbtSchema<T>> versions) {
        Objects.requireNonNull(versionField);
        Map<Integer, NbtSchema<T>> ownedVersions = Map.copyOf(versions);
        return decode(source, limits, root -> {
            NbtNode version = root.field(versionField);
            NbtSchema<T> schema = ownedVersions.get(version.intValue());
            if (schema == null) {
                throw NbtNode.problem(DecodeProblem.Code.UNSUPPORTED_VERSION, version.path(), "Unsupported NBT schema version");
            }
            return schema.decode(root);
        });
    }

    private static RejectedData retain(NBTBase snapshot, int limit) {
        if (limit == 0) return new RejectedData.None();
        NBTTagCompound envelope = new NBTTagCompound();
        envelope.setTag("value", snapshot);
        RetentionOutput bytes = new RetentionOutput(limit);
        try {
            CompressedStreamTools.write(envelope, new DataOutputStream(bytes));
            return new RejectedData.Complete("orthlib:nbt-envelope-v1", bytes.result());
        } catch (IOException failure) {
            return new RejectedData.Omitted(bytes.exceeded ? RejectedData.Reason.LIMIT : RejectedData.Reason.ENCODING_FAILURE);
        }
    }

    private static final class RetentionOutput extends OutputStream {
        private final int limit;
        private final ByteArrayOutputStream bytes;
        private boolean exceeded;

        private RetentionOutput(int limit) {
            this.limit = limit;
            bytes = new ByteArrayOutputStream(Math.min(limit, 1024));
        }

        private void admit(int count) throws IOException {
            if (count > limit - bytes.size()) {
                exceeded = true;
                throw new IOException("Rejected-data retention limit exceeded");
            }
        }

        @Override
        public void write(int value) throws IOException { admit(1); bytes.write(value); }

        @Override
        public void write(byte[] data, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, data.length);
            admit(length);
            bytes.write(data, offset, length);
        }

        byte[] result() { return bytes.toByteArray(); }
    }
}
