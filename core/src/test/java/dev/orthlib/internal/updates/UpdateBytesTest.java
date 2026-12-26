package dev.orthlib.internal.updates;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.ticks.SectionPosition;
import dev.orthlib.api.world.BlockPosition;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

final class UpdateBytesTest {

    private static final BlockPosition A = new BlockPosition(-1, 255, -16);
    private static final BlockPosition B = new BlockPosition(-16, 0, -1);
    private static final BlockPosition C = new BlockPosition(-2, 70, -2);
    private static final BlockPosition CUBE = new BlockPosition(1 << 24, -4801, 37);
    private static final SectionPosition COLUMN = new SectionPosition(-1, 0, -1);
    /** Of the first chunk in a packet: its own length, and within it the first tile entity's length. */
    private static final int FIRST_CHUNK = 9;
    private static final int FIRST_TILE_LENGTH = FIRST_CHUNK + 4 + 16 + 2;

    /** Reads bytes of its own number, and does what a test asks of it. */
    private static final class Client implements UpdateBytes.Target<BlockPosition> {
        final Map<BlockPosition, List<Byte>> got = new LinkedHashMap<>();
        final List<String> faults = new ArrayList<>();
        final List<String> malformed = new ArrayList<>();
        BlockPosition missing;
        BlockPosition throwing;
        Error error;
        BlockPosition unfindable;
        BlockPosition greedy;
        BlockPosition lazy;

        @Override
        public BlockPosition find(BlockPosition position) {
            if (position.equals(unfindable)) throw error;
            return position.equals(missing) ? null : position;
        }

        @Override
        public int read(BlockPosition tile, byte[] packet, int from, int length) throws Exception {
            var in = ByteBuffer.wrap(packet, from, length).slice();
            if (tile.equals(throwing) && error != null) throw error;
            if (tile.equals(throwing)) throw new java.io.IOException("a broken reader");
            var bytes = new ArrayList<Byte>();
            while (in.remaining() > (tile.equals(lazy) ? 1 : 0)) bytes.add(in.get());
            if (tile.equals(greedy)) in.get();
            got.put(tile, bytes);
            return in.remaining();
        }

        @Override
        public void failed(BlockPosition tile, BlockPosition position, String problem, Throwable error) {
            faults.add(position + " " + problem);
        }

        @Override
        public void malformed(String problem) {
            malformed.add(problem);
        }
    }

    private static byte[] packet() {
        var tiles = new LinkedHashMap<BlockPosition, byte[]>();
        tiles.put(A, new byte[] {1, 2, 3});
        tiles.put(B, new byte[] {4});
        tiles.put(C, new byte[] {5, 6});
        var cube = UpdateBytes.chunk(new SectionPosition(1 << 20, -301, 2), Map.of(CUBE, new byte[] {7}));
        return UpdateBytes.packets(-1, List.of(UpdateBytes.chunk(COLUMN, tiles), cube), 1000).getFirst();
    }

    private static Client read(byte[] packet, Client client) {
        UpdateBytes.read(packet, -1, client);
        return client;
    }

    @Test
    void whatIsReadIsWhatWasWritten() {
        var client = read(packet(), new Client());
        assertEquals(List.of(A, B, C, CUBE), List.copyOf(client.got.keySet()));
        assertEquals(List.of((byte) 1, (byte) 2, (byte) 3), client.got.get(A));
        assertEquals(List.of((byte) 7), client.got.get(CUBE));
        assertEquals(List.of(), client.faults);
        assertEquals(List.of(), client.malformed);
    }

    @Test
    void anotherDimensionsPacketIsIgnored() {
        var client = new Client();
        UpdateBytes.read(packet(), 0, client);
        assertTrue(client.got.isEmpty());
        assertTrue(client.malformed.isEmpty());
    }

    @Test
    void aMissingTileEntityIsPassedOver() {
        var client = new Client();
        client.missing = B;
        read(packet(), client);
        assertEquals(List.of(A, C, CUBE), List.copyOf(client.got.keySet()));
        assertTrue(client.faults.isEmpty());
    }

    @Test
    void aReaderThatThrowsReadsTooLittleOrTooMuchHarmsNoOther() {
        var client = new Client();
        client.throwing = A;
        client.lazy = B;
        client.greedy = C;
        read(packet(), client);
        assertEquals(List.of((byte) 7), client.got.get(CUBE));
        assertEquals(List.of(A + " failed to read its updates", B + " left 1 of 1 bytes unread",
            C + " failed to read its updates"), client.faults);
    }

    @Test
    void aStackOverflowOrAFailedAssertionHarmsNoOther() {
        for (var error : List.of(new StackOverflowError(), new AssertionError())) {
            var client = new Client();
            client.error = error;
            client.unfindable = A;
            client.throwing = B;
            read(packet(), client);
            assertEquals(List.of(C, CUBE), List.copyOf(client.got.keySet()));
            assertEquals(1, client.malformed.size());
            assertEquals(List.of(B + " failed to read its updates"), client.faults);
        }
    }

    @Test
    void anErrorOfTheVmIsLetThrough() {
        var client = new Client();
        client.error = new OutOfMemoryError();
        client.throwing = A;
        assertThrows(OutOfMemoryError.class, () -> read(packet(), client));
        client.unfindable = A;
        assertThrows(OutOfMemoryError.class, () -> read(packet(), client));
        assertEquals(List.of(), client.faults);
        assertEquals(List.of(), client.malformed);
    }

    @Test
    void aWrongTileLengthEndsOnlyItsOwnChunk() {
        for (int wrong : new int[] {-1, Integer.MIN_VALUE, Integer.MAX_VALUE, 1000}) {
            byte[] packet = packet();
            ByteBuffer.wrap(packet).putInt(FIRST_TILE_LENGTH, wrong);
            var client = read(packet, new Client());
            assertEquals(List.of(CUBE), List.copyOf(client.got.keySet()));
            assertEquals(1, client.malformed.size());
        }
    }

    @Test
    void aWrongTileCountEndsOnlyItsOwnChunk() {
        for (int wrong : new int[] {-1, Integer.MAX_VALUE, 100}) {
            byte[] packet = packet();
            ByteBuffer.wrap(packet).putInt(FIRST_CHUNK + 4 + 12, wrong);
            var client = read(packet, new Client());
            assertEquals(List.of(CUBE), List.copyOf(client.got.keySet()));
            assertEquals(1, client.malformed.size());
        }
    }

    @Test
    void aWrongChunkLengthOrCountEndsThePacket() {
        for (int at : new int[] {5, FIRST_CHUNK}) {
            for (int wrong : new int[] {-1, Integer.MAX_VALUE, 1000}) {
                byte[] packet = packet();
                ByteBuffer.wrap(packet).putInt(at, wrong);
                var client = read(packet, new Client());
                assertTrue(client.got.isEmpty());
                assertEquals(1, client.malformed.size());
            }
        }
    }

    @Test
    void anUnknownFormatIsNotRead() {
        byte[] packet = packet();
        packet[0] = 9;
        var client = read(packet, new Client());
        assertTrue(client.got.isEmpty());
        assertEquals(1, client.malformed.size());
    }

    @Test
    void noBytesWhateverMakeItThrow() {
        var random = new Random(1);
        byte[] whole = packet();
        for (int length = 0; length < whole.length; length++) read(java.util.Arrays.copyOf(whole, length), new Client());
        for (int i = 0; i < 20_000; i++) {
            byte[] packet = whole.clone();
            for (int j = 0; j < 3; j++) packet[random.nextInt(packet.length)] = (byte) random.nextInt();
            read(packet, new Client());
        }
    }

    @Test
    void theLogIsLimitedInRate() {
        var now = new long[1];
        var rate = new LogRate(2, 100, () -> now[0]);
        assertEquals(0, rate.ask());
        assertEquals(0, rate.ask());
        assertEquals(-1, rate.ask());
        assertEquals(-1, rate.ask());
        now[0] = 100;
        assertEquals(2, rate.ask());
        assertEquals(0, rate.ask());
        assertEquals(-1, rate.ask());
        now[0] = 200;
        assertEquals(1, rate.ask());
    }

    @Test
    void theFirstFaultOfEachTypeIsLoggedWhateverTheRate() {
        var now = new long[1];
        var log = new FaultLog(3, new LogRate(1, 100, () -> now[0]));
        assertEquals(0, log.ask("a"));
        assertEquals(0, log.ask("a"), "the first did not count towards the rate");
        assertEquals(-1, log.ask("a"));
        assertEquals(-1, log.ask());
        assertEquals(0, log.ask("b"), "not hidden by a's");
        assertEquals(-1, log.ask("b"));
        assertEquals(0, log.ask("c"));
        assertEquals(-1, log.ask("d"), "no more types are remembered");
        now[0] = 100;
        assertEquals(4, log.ask("d"));
        assertEquals(-1, log.ask("a"));
    }
}
