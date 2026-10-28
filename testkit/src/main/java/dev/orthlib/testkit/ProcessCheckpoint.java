package dev.orthlib.testkit;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** Bounded checkpoint exchange requiring a different JVM process and identical supplied fingerprints. */
public final class ProcessCheckpoint {
    private static final UUID PROCESS = UUID.randomUUID();
    private static final long PID = ProcessHandle.current().pid();
    private static final int MAGIC = 0x4f525448;
    public static final int MAX_PAYLOAD = 1_048_576;
    private ProcessCheckpoint() {}
    public record Fingerprints(String source, String dependencies, String resources) {
        public Fingerprints {
            EvidenceHash.requireDigest(source); EvidenceHash.requireDigest(dependencies); EvidenceHash.requireDigest(resources);
        }
    }
    public record Receipt(UUID producer, long producerPid, UUID consumer, long consumerPid,
            String checkpoint, Fingerprints fingerprints, byte[] payload) {
        public Receipt { payload = payload.clone(); }
        @Override public byte[] payload() { return payload.clone(); }
    }
    public static UUID processIdentity() { return PROCESS; }
    public static void prepare(Path file, String checkpoint, Fingerprints fingerprints, byte[] payload) throws IOException {
        if (checkpoint == null || checkpoint.isBlank() || checkpoint.length() > 128) throw new IllegalArgumentException("Invalid checkpoint name");
        if (payload.length > MAX_PAYLOAD) throw new IllegalArgumentException("Payload too large");
        byte[] owned = payload.clone();
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeInt(MAGIC); output.writeInt(1); output.writeUTF(checkpoint);
            output.writeLong(PROCESS.getMostSignificantBits()); output.writeLong(PROCESS.getLeastSignificantBits()); output.writeLong(PID);
            output.writeUTF(fingerprints.source()); output.writeUTF(fingerprints.dependencies()); output.writeUTF(fingerprints.resources());
            output.writeUTF(EvidenceHash.bytes(owned)); output.writeInt(owned.length); output.write(owned);
        }
        // Never silently replace prior evidence. A partial failed write is rejected on resume.
        Files.write(file, bytes.toByteArray(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }
    public static Receipt resume(Path file, String checkpoint, Fingerprints fingerprints) throws IOException {
        byte[] bytes;
        try (var stream = Files.newInputStream(file)) { bytes = stream.readNBytes(MAX_PAYLOAD + 4097); }
        if (bytes.length > MAX_PAYLOAD + 4096) throw new IOException("Oversized checkpoint");
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (input.readInt() != MAGIC || input.readInt() != 1) throw new IOException("Unknown checkpoint format");
            String name = input.readUTF();
            if (name.length() > 128 || !name.equals(checkpoint)) throw new IOException("Checkpoint name mismatch");
            UUID producer = new UUID(input.readLong(), input.readLong()); long producerPid = input.readLong();
            if (producer.equals(PROCESS) || producerPid == PID) throw new IOException("A fresh process is required");
            Fingerprints recorded;
            try { recorded = new Fingerprints(input.readUTF(), input.readUTF(), input.readUTF()); }
            catch (IllegalArgumentException malformed) { throw new IOException("Invalid checkpoint fingerprints", malformed); }
            if (!recorded.equals(fingerprints)) throw new IOException("Checkpoint environment changed");
            String hash = input.readUTF(); int length = input.readInt();
            if (length < 0 || length > MAX_PAYLOAD || length != input.available()) throw new IOException("Invalid payload length");
            byte[] payload = input.readNBytes(length);
            if (!EvidenceHash.bytes(payload).equals(hash)) throw new IOException("Checkpoint payload changed");
            return new Receipt(producer, producerPid, PROCESS, PID, name, recorded, payload);
        }
    }
}
