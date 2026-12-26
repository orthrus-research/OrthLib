package dev.orthlib.storage.powerloss;

import dev.orthlib.storage.Key;
import dev.orthlib.storage.powerloss.SimGroup.Ref;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The workload's account of what it wrote, kept outside the device under test: one tab-separated line per event, in
 * order. Marks name the points the harness also writes into the block log, so that a replay point's last mark tells
 * the verifier which rounds had completed and which one was in flight.
 *
 * <pre>
 * sidecar  1
 * dicts    &lt;cubes dictionary sha256 or -&gt;  &lt;columns dictionary sha256 or -&gt;
 * mark     &lt;name&gt;
 * open     &lt;run&gt;  &lt;codec&gt;  &lt;fault&gt;
 * round    &lt;n&gt;
 * put      &lt;store&gt;  &lt;x&gt;  &lt;y&gt;  &lt;z&gt;  &lt;length&gt;  &lt;sha256&gt;
 * del      &lt;store&gt;  &lt;x&gt;  &lt;y&gt;  &lt;z&gt;
 * commit   &lt;n&gt;  ok | aborted | failed  [detail]
 * decided  &lt;n&gt;  committed | aborted
 * close    &lt;run&gt;
 * stats    &lt;where&gt;  scans=&lt;n&gt;  aborted=&lt;n&gt;  pending=&lt;n&gt;  refusedRollbacks=&lt;n&gt;
 * </pre>
 *
 * <p>A round with no {@code commit} line was in flight when its run stopped; the next run's open decides it, and
 * that run writes the {@code decided} line before its {@code open-done} mark. A round the workload aborted on purpose
 * ({@code --aborts}) is {@code commit <n> aborted}: none of its changes may ever read.
 */
final class Sidecar {
    static final String ABSENT = "-";

    private Sidecar() {
    }

    static String sha256(byte[] b) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    /** Appends lines and forces the file after each {@link #sync}. */
    static final class Writer implements AutoCloseable {
        private final FileChannel ch;
        private final StringBuilder pending = new StringBuilder();

        Writer(Path file) throws IOException {
            ch = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                    StandardOpenOption.APPEND);
        }

        Writer line(Object... fields) {
            for (int i = 0; i < fields.length; i++) {
                String f = String.valueOf(fields[i]);
                if (f.indexOf('\t') >= 0 || f.indexOf('\n') >= 0) {
                    f = f.replace('\t', ' ').replace('\n', ' ');
                }
                pending.append(i == 0 ? "" : "\t").append(f);
            }
            pending.append('\n');
            return this;
        }

        void sync() throws IOException {
            ByteBuffer b = ByteBuffer.wrap(pending.toString().getBytes(StandardCharsets.UTF_8));
            while (b.hasRemaining()) {
                ch.write(b);
            }
            pending.setLength(0);
            ch.force(true);
        }

        @Override
        public void close() throws IOException {
            sync();
            ch.close();
        }
    }

    /**
     * What must be on the device at a mark.
     *
     * @param phase the mark, or empty for a point before the first mark
     * @param durable every key's value (its sha256) after the last completed round
     * @param inflight the changes of the round in flight (a sha256, or {@link #ABSENT} for a delete), or null when no
     *     round is in flight
     * @param inflightRound the round in flight, or 0
     * @param lastDone the last completed round, or 0
     * @param groupExists whether a group open had completed at the mark: the group must then open
     * @param universe every key the whole sidecar names, those of later rounds too: a key outside {@code durable}
     *     and {@code inflight} must read absent
     * @param dictionaries the sidecar's dictionary line
     * @param origins the round that wrote each value the whole sidecar names, by sha256, to describe a violation
     */
    record Expectation(String phase, Map<Ref, String> durable, @Nullable Map<Ref, String> inflight, int inflightRound,
            int lastDone, boolean groupExists, Set<Ref> universe, String dictionaries, Map<String, Integer> origins) {
        String expected(Ref r) {
            return durable.getOrDefault(r, ABSENT);
        }
    }

    /** The state of a sidecar at its end, for a workload that continues it. */
    static Expectation atEnd(Path file) throws IOException {
        return at(file, null);
    }

    /**
     * The expectation at a mark ({@code ""} for a point before the first mark; null for the sidecar's end).
     *
     * @throws IllegalArgumentException when the sidecar names no such mark, or is malformed
     */
    static Expectation at(Path file, @Nullable String mark) throws IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        if (lines.isEmpty() || !lines.get(0).equals("sidecar\t1")) {
            throw new IllegalArgumentException(file + " is not a sidecar of version 1");
        }
        Map<Ref, String> durable = new LinkedHashMap<>();
        Map<Ref, String> pending = new LinkedHashMap<>();
        Set<Ref> universe = new LinkedHashSet<>();
        Map<String, Integer> origins = new java.util.HashMap<>();
        String dictionaries = "-\t-";
        int pendingRound = 0;
        int inflightRound = 0;
        int lastDone = 0;
        boolean groupExists = false;
        boolean stopped = mark != null && mark.isEmpty();
        Expectation at = null;
        for (int n = 1; n < lines.size(); n++) {
            String[] f = lines.get(n).split("\t", -1);
            try {
                switch (f[0]) {
                    case "dicts" -> dictionaries = f[1] + "\t" + f[2];
                    case "open", "close", "stats" -> {
                    }
                    case "round" -> {
                        pendingRound = Integer.parseInt(f[1]);
                        pending = new LinkedHashMap<>();
                    }
                    case "put", "del" -> {
                        Ref r = new Ref(f[1], Key.of(Integer.parseInt(f[2]), Integer.parseInt(f[3]),
                                Integer.parseInt(f[4])));
                        universe.add(r);
                        if (f[0].equals("put")) {
                            origins.putIfAbsent(f[6], pendingRound);
                        }
                        if (!stopped) {
                            pending.put(r, f[0].equals("put") ? f[6] : ABSENT);
                        }
                    }
                    case "decided" -> {
                        if (!stopped) {
                            if (Integer.parseInt(f[1]) != pendingRound || inflightRound != pendingRound) {
                                throw new IllegalArgumentException("decided round " + f[1] + ", but round "
                                        + inflightRound + " is in flight");
                            }
                            if (f[2].equals("committed")) {
                                for (Map.Entry<Ref, String> e : pending.entrySet()) {
                                    if (e.getValue().equals(ABSENT)) {
                                        durable.remove(e.getKey());
                                    } else {
                                        durable.put(e.getKey(), e.getValue());
                                    }
                                }
                                lastDone = pendingRound;
                            } else if (!f[2].equals("aborted")) {
                                throw new IllegalArgumentException("decided is committed or aborted: " + f[2]);
                            }
                            inflightRound = 0;
                        }
                    }
                    case "commit" -> {
                        if (!stopped) {
                            if (Integer.parseInt(f[1]) != pendingRound) {
                                throw new IllegalArgumentException("commit of round " + f[1] + " in round "
                                        + pendingRound);
                            }
                            if (f[2].equals("aborted")) {
                                lastDone = pendingRound;
                                inflightRound = 0;
                                continue;
                            }
                            if (!f[2].equals("ok")) {
                                throw new IllegalArgumentException("round " + f[1] + " failed in the workload: "
                                        + (f.length > 3 ? f[3] : ""));
                            }
                            for (Map.Entry<Ref, String> e : pending.entrySet()) {
                                if (e.getValue().equals(ABSENT)) {
                                    durable.remove(e.getKey());
                                } else {
                                    durable.put(e.getKey(), e.getValue());
                                }
                            }
                            lastDone = pendingRound;
                            inflightRound = 0;
                        }
                    }
                    case "mark" -> {
                        if (!stopped) {
                            String name = f[1];
                            if (name.startsWith("open-done-")) {
                                groupExists = true;
                            }
                            if (name.equals("round-begin-" + pendingRound)) {
                                inflightRound = pendingRound;
                            }
                            if (name.equals(mark)) {
                                stopped = true;
                                at = new Expectation(name, Collections.unmodifiableMap(new LinkedHashMap<>(durable)),
                                        inflightRound != 0 ? Collections.unmodifiableMap(pending) : null,
                                        inflightRound, lastDone, groupExists, universe, dictionaries, origins);
                            }
                        }
                    }
                    default -> throw new IllegalArgumentException("unknown event " + f[0]);
                }
            } catch (ArrayIndexOutOfBoundsException | NumberFormatException e) {
                throw new IllegalArgumentException(file + " line " + (n + 1) + " is malformed: " + lines.get(n), e);
            }
        }
        if (mark != null && mark.isEmpty()) {
            // Before the first mark: nothing is written yet. Built here, once the dictionary line has been read.
            return new Expectation("", Map.of(), null, 0, 0, false, universe, dictionaries, origins);
        }
        if (mark == null) {
            return new Expectation("(end)", durable, inflightRound != 0 ? Collections.unmodifiableMap(pending) : null,
                    inflightRound, lastDone, groupExists, universe, dictionaries, origins);
        }
        if (at == null) {
            throw new IllegalArgumentException(file + " has no mark " + mark);
        }
        return at;
    }
}
