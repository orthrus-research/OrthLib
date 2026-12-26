package dev.orthlib.internal.updates;

import dev.orthlib.api.ticks.SectionPosition;
import dev.orthlib.api.world.BlockPosition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The marks of one world. {@link #seal} at the start of a tick fixes what is due, {@link #send} at its end sends it.
 * It holds positions only, and players only between those two calls. Not thread-safe: the server thread owns it.
 *
 * <p>A chunk is what players watch: a cube, or a column, whose section Y is then 0 whatever the block's Y.
 *
 * @param <P> a player
 */
public final class UpdateCollector<P> {

    /**
     * A packet is closed before the chunk that would take it past this many bytes. A larger chunk travels alone. Well
     * below the 1 MiB at which Forge cuts a packet into parts.
     */
    public static final int SOFT_LIMIT = 256 * 1024;

    /**
     * The world and its tile entities.
     *
     * @param <T> a tile entity
     * @param <P> a player
     */
    public interface Host<T, P> {

        /** The tile entity at a position, or null if it has no updates to give or its chunk is not loaded. Loads nothing. */
        @Nullable T find(BlockPosition position);

        void seal(T tile);

        /** The bytes of what is sealed; empty if nothing is. */
        byte[] write(T tile);

        /** Forgets what is sealed, sent or not. */
        void clear(T tile);

        /** The players the chunk has been sent to. */
        Iterable<? extends P> watchers(SectionPosition chunk);

        void send(P player, byte[] packet);

        /** A tile entity threw. The others go on. An error of the VM itself, other than a stack overflow, never comes here. */
        void failed(T tile, BlockPosition position, String doing, Throwable error);
    }

    private final int softLimit;
    private Map<SectionPosition, Set<BlockPosition>> marked = new LinkedHashMap<>();
    private final Map<SectionPosition, Set<BlockPosition>> sealed = new LinkedHashMap<>();
    /** By chunk, the players it was sent to since the seal: that chunk's data already holds what is sealed. */
    private final Map<SectionPosition, Set<P>> upToDate = new HashMap<>();

    public UpdateCollector() {
        this(SOFT_LIMIT);
    }

    UpdateCollector(int softLimit) {
        this.softLimit = softLimit;
    }

    public void mark(SectionPosition chunk, BlockPosition position) {
        marked.computeIfAbsent(chunk, c -> new LinkedHashSet<>()).add(position);
    }

    /** Everything marked so far is due at the next {@link #send}; a mark made from here on waits for the next seal. */
    public <T> void seal(Host<T, P> host) {
        upToDate.clear();
        if (marked.isEmpty()) return;
        var due = marked;
        marked = new LinkedHashMap<>();
        due.forEach((chunk, positions) -> {
            for (var position : positions) {
                T tile = host.find(position);
                if (tile == null) continue;
                try {
                    host.seal(tile);
                } catch (Exception | LinkageError | StackOverflowError | AssertionError error) {
                    host.failed(tile, position, "seal its updates", error);
                    continue;
                }
                sealed.computeIfAbsent(chunk, c -> new LinkedHashSet<>()).add(position);
            }
        });
    }

    /** A chunk's whole data has just gone to a player. */
    public void chunkSent(SectionPosition chunk, P player) {
        if (sealed.containsKey(chunk)) upToDate.computeIfAbsent(chunk, c -> new HashSet<>()).add(player);
    }

    /** Sends what is sealed: to each player one packet with all their chunks, or more past the soft limit. */
    public <T> void send(int dimension, Host<T, P> host) {
        if (sealed.isEmpty()) return;
        try {
            var chunks = new LinkedHashMap<P, List<byte[]>>();
            sealed.forEach((chunk, positions) -> {
                var receivers = new ArrayList<P>();
                var skipped = upToDate.getOrDefault(chunk, Set.of());
                for (P player : host.watchers(chunk)) if (!skipped.contains(player)) receivers.add(player);
                byte[] bytes = finish(chunk, positions, host, !receivers.isEmpty());
                if (bytes == null) return;
                for (P player : receivers) chunks.computeIfAbsent(player, p -> new ArrayList<>()).add(bytes);
            });
            chunks.forEach((player, theirs) -> {
                for (byte[] packet : UpdateBytes.packets(dimension, theirs, softLimit)) host.send(player, packet);
            });
        } finally {
            sealed.clear();
            upToDate.clear();
        }
    }

    /** Writes a chunk if someone receives it, and clears its tile entities either way. Null if there is nothing to send. */
    private static <T> byte @Nullable [] finish(SectionPosition chunk, Set<BlockPosition> positions, Host<T, ?> host,
                                                boolean wanted) {
        var tiles = new LinkedHashMap<BlockPosition, byte[]>();
        for (var position : positions) {
            T tile = host.find(position);
            if (tile == null) continue;
            if (wanted) {
                try {
                    byte[] bytes = host.write(tile);
                    if (bytes.length > 0) tiles.put(position, bytes);
                } catch (Exception | LinkageError | StackOverflowError | AssertionError error) {
                    host.failed(tile, position, "write its updates", error);
                }
            }
            try {
                host.clear(tile);
            } catch (Exception | LinkageError | StackOverflowError | AssertionError error) {
                host.failed(tile, position, "clear its updates", error);
            }
        }
        return tiles.isEmpty() ? null : UpdateBytes.chunk(chunk, tiles);
    }

    /** Whether nothing is marked, sealed or remembered. */
    public boolean isEmpty() {
        return marked.isEmpty() && sealed.isEmpty() && upToDate.isEmpty();
    }
}
