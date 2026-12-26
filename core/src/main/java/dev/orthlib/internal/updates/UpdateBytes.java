package dev.orthlib.internal.updates;

import dev.orthlib.api.ticks.SectionPosition;
import dev.orthlib.api.world.BlockPosition;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The bytes of an update packet, big-endian:
 *
 * <pre>
 * packet: byte format (1), int dimension, int number of chunks, chunks
 * chunk:  int length of the rest, int section x, y, z, int number of tile entities, tile entities
 * tile:   byte x and z in the section (x * 16 + z), byte y above the section's lowest block, int length, bytes
 * </pre>
 *
 * A column has section Y 0. Each length keeps a fault inside its own chunk or tile entity.
 */
public final class UpdateBytes {

    private static final byte FORMAT = 1;
    private static final int PACKET_HEAD = 1 + 4 + 4;
    private static final int CHUNK_HEAD = 4 * 4;
    private static final int TILE_HEAD = 1 + 1 + 4;

    /**
     * Where a packet's updates go.
     *
     * @param <T> a tile entity
     */
    public interface Target<T> {

        /** The tile entity at a position, or null if there is none to update. */
        @Nullable T find(BlockPosition position);

        /** Reads {@code length} bytes at {@code from}, and returns how many of them were left unread. */
        int read(T tile, byte[] packet, int from, int length) throws Exception;

        /** One tile entity's update failed. The others go on. */
        void failed(T tile, BlockPosition position, String problem, @Nullable Throwable error);

        /** The packet itself is wrong: what the text names was skipped. */
        void malformed(String problem);
    }

    private UpdateBytes() {
    }

    static byte[] chunk(SectionPosition chunk, Map<BlockPosition, byte[]> tiles) {
        int size = CHUNK_HEAD;
        for (byte[] tile : tiles.values()) size = Math.addExact(size, TILE_HEAD + tile.length);
        var out = ByteBuffer.allocate(Math.addExact(size, 4));
        out.putInt(size).putInt(chunk.x()).putInt(chunk.y()).putInt(chunk.z()).putInt(tiles.size());
        tiles.forEach((position, bytes) -> {
            int y = position.y() - (chunk.y() << 4);
            if (y < 0 || y > 255) throw new IllegalArgumentException(position + " is not in " + chunk);
            out.put((byte) ((position.x() & 15) << 4 | position.z() & 15)).put((byte) y);
            out.putInt(bytes.length).put(bytes);
        });
        return out.array();
    }

    /** Packets of whole chunks, in order. */
    static List<byte[]> packets(int dimension, List<byte[]> chunks, int softLimit) {
        var packets = new ArrayList<byte[]>();
        int first = 0;
        int size = PACKET_HEAD;
        for (int i = 0; i < chunks.size(); i++) {
            int next = chunks.get(i).length;
            if (i > first && (long) size + next > softLimit) {
                packets.add(packet(dimension, chunks.subList(first, i), size));
                first = i;
                size = PACKET_HEAD;
            }
            size = Math.addExact(size, next);
        }
        if (first < chunks.size()) packets.add(packet(dimension, chunks.subList(first, chunks.size()), size));
        return packets;
    }

    private static byte[] packet(int dimension, List<byte[]> chunks, int size) {
        var out = ByteBuffer.allocate(size).put(FORMAT).putInt(dimension).putInt(chunks.size());
        chunks.forEach(out::put);
        return out.array();
    }

    /** Gives each tile entity its bytes. A packet for another dimension than the one shown is ignored. */
    public static <T> void read(byte[] packet, int dimensionShown, Target<T> target) {
        var in = ByteBuffer.wrap(packet);
        if (in.remaining() < PACKET_HEAD) {
            target.malformed("a packet of " + packet.length + " bytes");
            return;
        }
        byte format = in.get();
        if (format != FORMAT) {
            target.malformed("a packet of the unknown format " + format);
            return;
        }
        if (in.getInt() != dimensionShown) return;
        int chunks = in.getInt();
        if (chunks < 0 || chunks > in.remaining() / (4 + CHUNK_HEAD)) {
            target.malformed("a packet that claims " + chunks + " chunks in " + in.remaining() + " bytes");
            return;
        }
        for (int i = 0; i < chunks; i++) {
            int length = in.remaining() < 4 ? -1 : in.getInt();
            if (length < 0 || length > in.remaining()) {
                target.malformed("the packet from chunk " + i + " of " + chunks + " on, whose length is wrong");
                return;
            }
            int end = in.position() + length;
            readChunk(packet, ByteBuffer.wrap(packet, in.position(), length), target);
            in.position(end);
        }
        if (in.hasRemaining()) target.malformed(in.remaining() + " bytes after the last chunk");
    }

    private static <T> void readChunk(byte[] packet, ByteBuffer in, Target<T> target) {
        if (in.remaining() < CHUNK_HEAD) {
            target.malformed("a chunk of " + in.remaining() + " bytes");
            return;
        }
        int x = in.getInt();
        int y = in.getInt();
        int z = in.getInt();
        int tiles = in.getInt();
        String name = "chunk " + x + ", " + y + ", " + z;
        if (tiles < 0 || tiles > in.remaining() / TILE_HEAD) {
            target.malformed(name + ", which claims " + tiles + " tile entities in " + in.remaining() + " bytes");
            return;
        }
        for (int i = 0; i < tiles; i++) {
            if (in.remaining() < TILE_HEAD) {
                target.malformed(name + " from tile entity " + i + " of " + tiles + " on, which is cut off");
                return;
            }
            int xz = in.get() & 255;
            var position = new BlockPosition((x << 4) + (xz >> 4), (y << 4) + (in.get() & 255), (z << 4) + (xz & 15));
            int length = in.getInt();
            if (length < 0 || length > in.remaining()) {
                target.malformed(name + " from " + position + " on, whose length is wrong");
                return;
            }
            int from = in.position();
            in.position(from + length);
            readTile(packet, from, length, position, target);
        }
        if (in.hasRemaining()) target.malformed(in.remaining() + " bytes after the last tile entity of " + name);
    }

    private static <T> void readTile(byte[] packet, int from, int length, BlockPosition position, Target<T> target) {
        T tile;
        try {
            tile = target.find(position);
        } catch (Exception | LinkageError | StackOverflowError | AssertionError error) {
            target.malformed("the updates at " + position + ", where looking for a tile entity threw " + error);
            return;
        }
        if (tile == null) return;
        try {
            int unread = target.read(tile, packet, from, length);
            if (unread > 0) target.failed(tile, position, "left " + unread + " of " + length + " bytes unread", null);
        } catch (Exception | LinkageError | StackOverflowError | AssertionError error) {
            target.failed(tile, position, "failed to read its updates", error);
        }
    }
}
