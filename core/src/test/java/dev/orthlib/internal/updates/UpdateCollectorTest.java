package dev.orthlib.internal.updates;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.ticks.SectionPosition;
import dev.orthlib.api.world.BlockPosition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

final class UpdateCollectorTest {

    private static final int LIMIT = 1000;

    /** Queues bytes, as a mod's tile entity would. */
    private static final class Tile {
        final List<Byte> queue = new ArrayList<>();
        int sealed;
        int writes;
        Throwable onSeal;
        Throwable onWrite;
        Throwable onClear;

        void add(int... values) {
            for (int value : values) queue.add((byte) value);
        }

        void takeOver(Tile old) {
            queue.addAll(0, old.queue);
            sealed += old.sealed;
            old.queue.clear();
            old.sealed = 0;
        }
    }

    /** One update as a player's packets hold it. */
    private record Got(BlockPosition position, List<Byte> bytes) {
        static Got of(BlockPosition position, int... bytes) {
            return new Got(position, IntStream.of(bytes).mapToObj(b -> (byte) b).toList());
        }
    }

    private static class World implements UpdateCollector.Host<Tile, String> {
        final Map<BlockPosition, Tile> tiles = new HashMap<>();
        final Map<SectionPosition, List<String>> watchers = new HashMap<>();
        final Map<String, List<byte[]>> sent = new LinkedHashMap<>();
        final List<String> faults = new ArrayList<>();

        Tile put(BlockPosition at) {
            var tile = new Tile();
            tiles.put(at, tile);
            return tile;
        }

        @Override
        public Tile find(BlockPosition position) {
            return tiles.get(position);
        }

        @Override
        public void seal(Tile tile) {
            raise(tile.onSeal);
            tile.sealed = tile.queue.size();
        }

        @Override
        public byte[] write(Tile tile) {
            tile.writes++;
            raise(tile.onWrite);
            byte[] bytes = new byte[tile.sealed];
            for (int i = 0; i < bytes.length; i++) bytes[i] = tile.queue.get(i);
            return bytes;
        }

        @Override
        public void clear(Tile tile) {
            raise(tile.onClear);
            tile.queue.subList(0, tile.sealed).clear();
            tile.sealed = 0;
        }

        @Override
        public List<String> watchers(SectionPosition chunk) {
            return watchers.getOrDefault(chunk, List.of());
        }

        @Override
        public void send(String player, byte[] packet) {
            sent.computeIfAbsent(player, p -> new ArrayList<>()).add(packet);
        }

        @Override
        public void failed(Tile tile, BlockPosition position, String doing, Throwable error) {
            faults.add(position + " " + doing + " " + error.getMessage());
        }

        private static void raise(Throwable thrown) {
            if (thrown instanceof Error error) throw error;
            if (thrown instanceof RuntimeException exception) throw exception;
        }

        /** What a player was sent since the last call, in order. */
        List<Got> take(String player) {
            var got = new ArrayList<Got>();
            for (byte[] packet : sent.getOrDefault(player, List.of())) {
                UpdateBytes.read(packet, 0, new UpdateBytes.Target<BlockPosition>() {
                    @Override
                    public BlockPosition find(BlockPosition position) {
                        return position;
                    }

                    @Override
                    public int read(BlockPosition tile, byte[] bytes, int from, int length) {
                        var update = new ArrayList<Byte>();
                        for (byte b : Arrays.copyOfRange(bytes, from, from + length)) update.add(b);
                        got.add(new Got(tile, update));
                        return 0;
                    }

                    @Override
                    public void failed(BlockPosition tile, BlockPosition position, String problem, Throwable error) {
                        fail(problem);
                    }

                    @Override
                    public void malformed(String problem) {
                        fail(problem);
                    }
                });
            }
            sent.remove(player);
            return got;
        }
    }

    private static final BlockPosition A = new BlockPosition(1, 64, 1);
    private static final BlockPosition B = new BlockPosition(2, 200, 1);
    private static final BlockPosition FAR = new BlockPosition(-1, 5, -17);
    private static final SectionPosition HERE = column(A);
    private static final SectionPosition THERE = column(FAR);

    private final World world = new World();
    private final UpdateCollector<String> updates = new UpdateCollector<>(LIMIT);

    private static SectionPosition column(BlockPosition at) {
        return new SectionPosition(at.x() >> 4, 0, at.z() >> 4);
    }

    private void mark(BlockPosition at) {
        updates.mark(column(at), at);
    }

    private void seal() {
        updates.seal(world);
    }

    private void send() {
        updates.send(0, world);
    }

    private void tick() {
        seal();
        send();
    }

    @Test
    void manyTileEntitiesInManyChunksMakeOnePacketForEachPlayerInTheOrderMarked() {
        world.watchers.put(HERE, List.of("near", "both"));
        world.watchers.put(THERE, List.of("both"));
        world.put(A).add(1, 2, 3);
        world.put(B).add(4);
        world.put(FAR).add(5);
        mark(B);
        mark(FAR);
        mark(A);
        mark(B);
        tick();
        assertEquals(1, world.sent.get("near").size());
        assertEquals(1, world.sent.get("both").size());
        assertEquals(List.of(Got.of(B, 4), Got.of(A, 1, 2, 3)), world.take("near"));
        assertEquals(List.of(Got.of(B, 4), Got.of(A, 1, 2, 3), Got.of(FAR, 5)), world.take("both"));
        assertEquals(1, world.tiles.get(A).writes, "written once for both players");
        tick();
        assertTrue(world.sent.isEmpty());
        assertTrue(updates.isEmpty());
    }

    @Test
    void whatComesAfterTheSealWaitsForTheNextTick() {
        world.watchers.put(HERE, List.of("player"));
        var tile = world.put(A);
        world.put(B).add(9);
        tile.add(1);
        mark(A);
        seal();
        tile.add(2);
        mark(A);
        mark(B);
        send();
        assertEquals(List.of(Got.of(A, 1)), world.take("player"));
        tick();
        assertEquals(List.of(Got.of(A, 2), Got.of(B, 9)), world.take("player"));
    }

    @Test
    void aPlayerWhoGotTheChunkBetweenSealAndSendIsSkippedForItInThatTick() {
        world.watchers.put(HERE, List.of("old", "new"));
        world.watchers.put(THERE, List.of("new"));
        world.put(A).add(1);
        world.put(FAR).add(2);
        mark(A);
        mark(FAR);
        seal();
        updates.chunkSent(HERE, "new");
        send();
        assertEquals(List.of(Got.of(A, 1)), world.take("old"));
        assertEquals(List.of(Got.of(FAR, 2)), world.take("new"), "only that chunk is skipped");
        world.tiles.get(A).add(3);
        mark(A);
        tick();
        assertEquals(List.of(Got.of(A, 3)), world.take("new"), "and only in that tick");
    }

    @Test
    void ofTwoCubesInOneColumnOnlyTheOneSentIsSkipped() {
        var low = new SectionPosition(0, A.y() >> 4, 0);
        var high = new SectionPosition(0, B.y() >> 4, 0);
        world.watchers.put(low, List.of("player"));
        world.watchers.put(high, List.of("player"));
        world.put(A).add(1);
        world.put(B).add(2);
        updates.mark(low, A);
        updates.mark(high, B);
        seal();
        updates.chunkSent(low, "player");
        send();
        assertEquals(List.of(Got.of(B, 2)), world.take("player"));
    }

    @Test
    void aChunkSentBeforeTheSealSkipsNothing() {
        world.watchers.put(HERE, List.of("player"));
        world.put(A).add(1);
        mark(A);
        updates.chunkSent(HERE, "player");
        tick();
        assertEquals(List.of(Got.of(A, 1)), world.take("player"));
    }

    @Test
    void watchersAreAskedWhenItIsSent() {
        world.watchers.put(HERE, List.of("leaves", "stays"));
        world.put(A).add(1);
        mark(A);
        seal();
        world.watchers.put(HERE, List.of("stays"));
        send();
        assertEquals(List.of(), world.take("leaves"));
        assertEquals(List.of(Got.of(A, 1)), world.take("stays"));
    }

    @Test
    void withoutAReceiverTheSealedPartIsDroppedUnwritten() {
        var tile = world.put(A);
        tile.add(1);
        mark(A);
        seal();
        tile.add(2);
        mark(A);
        send();
        assertEquals(0, tile.writes);
        world.watchers.put(HERE, List.of("later"));
        tick();
        assertEquals(List.of(Got.of(A, 2)), world.take("later"));
    }

    @Test
    void aRemovedTileEntitySendsNothingAndTheOthersGoOn() {
        world.watchers.put(HERE, List.of("player"));
        world.put(A).add(1);
        world.put(B).add(2);
        mark(A);
        mark(B);
        seal();
        world.tiles.remove(A);
        send();
        assertEquals(List.of(Got.of(B, 2)), world.take("player"));
        mark(A);
        tick();
        assertTrue(world.sent.isEmpty());
        assertTrue(updates.isEmpty());
    }

    @Test
    void aReplacementWithoutTheQueueStartsWithTheNextTick() {
        world.watchers.put(HERE, List.of("player"));
        world.put(A).add(1);
        mark(A);
        seal();
        world.put(A).add(7);
        mark(A);
        send();
        assertTrue(world.sent.isEmpty());
        tick();
        assertEquals(List.of(Got.of(A, 7)), world.take("player"));
    }

    @Test
    void aReplacementThatTakesOverTheQueueSlipsNoTick() {
        world.watchers.put(HERE, List.of("player"));
        var old = world.put(A);
        old.add(1, 2);
        mark(A);
        seal();
        old.add(3);
        mark(A);
        var next = world.put(A);
        next.add(4);
        next.takeOver(old);
        mark(A);
        send();
        assertEquals(List.of(Got.of(A, 1, 2)), world.take("player"));
        tick();
        assertEquals(List.of(Got.of(A, 3, 4)), world.take("player"));
    }

    @Test
    void packetsAreSplitOnlyBetweenChunksAndALargeChunkGoesAlone() {
        var sizes = new int[] {400, 400, 400, 3000, 10};
        for (int i = 0; i < sizes.length; i++) {
            var at = new BlockPosition(i * 16, 0, 0);
            world.watchers.put(column(at), List.of("player"));
            world.put(at).add(new int[sizes[i] / 2]);
            world.put(new BlockPosition(i * 16, 1, 0)).add(new int[sizes[i] / 2]);
            mark(at);
            mark(new BlockPosition(i * 16, 1, 0));
        }
        tick();
        var packets = world.sent.get("player");
        assertEquals(4, packets.size());
        assertTrue(packets.get(0).length > 800 && packets.get(0).length <= LIMIT);
        assertTrue(packets.get(1).length > 400 && packets.get(1).length < 500);
        assertTrue(packets.get(2).length > 3000 && packets.get(2).length < 3100);
        assertTrue(packets.get(3).length < 100);
        assertEquals(10, world.take("player").size());
    }

    @Test
    void oneThatThrowsOnTheServerLeavesTheOthersRight() {
        world.watchers.put(HERE, List.of("player"));
        var positions = IntStream.range(0, 4).mapToObj(i -> new BlockPosition(i, 0, 0)).toList();
        for (var at : positions) {
            world.put(at).add(at.x());
            mark(at);
        }
        world.tiles.get(positions.get(0)).onSeal = new IllegalStateException("s");
        world.tiles.get(positions.get(1)).onWrite = new IllegalStateException("w");
        world.tiles.get(positions.get(2)).onClear = new IllegalStateException("c");
        tick();
        assertEquals(List.of(Got.of(positions.get(2), 2), Got.of(positions.get(3), 3)), world.take("player"));
        assertEquals(List.of(positions.get(0) + " seal its updates s", positions.get(1) + " write its updates w",
            positions.get(2) + " clear its updates c"), world.faults);
        assertEquals(0, world.tiles.get(positions.get(1)).sealed, "one that could not be written is cleared as well");
        assertTrue(updates.isEmpty());
    }

    @Test
    void aStackOverflowOrAFailedAssertionLeavesTheOthersRightToo() {
        world.watchers.put(HERE, List.of("player"));
        for (var error : List.of(new StackOverflowError("e"), new AssertionError("e"))) {
            for (String step : List.of("seal", "write", "clear")) {
                var broken = world.put(A);
                broken.add(1);
                switch (step) {
                    case "seal" -> broken.onSeal = error;
                    case "write" -> broken.onWrite = error;
                    default -> broken.onClear = error;
                }
                world.put(B).add(2);
                mark(A);
                mark(B);
                tick();
                assertEquals(Got.of(B, 2), world.take("player").getLast());
                assertEquals(List.of(A + " " + step + " its updates e"), world.faults);
                world.faults.clear();
            }
        }
    }

    @Test
    void anErrorOfTheVmIsLetThrough() {
        world.watchers.put(HERE, List.of("player"));
        world.put(A).onSeal = new OutOfMemoryError("e");
        mark(A);
        assertThrows(OutOfMemoryError.class, this::seal);
        for (boolean writing : new boolean[] {true, false}) {
            var tile = world.put(A);
            tile.add(1);
            if (writing) tile.onWrite = new OutOfMemoryError("e");
            else tile.onClear = new OutOfMemoryError("e");
            mark(A);
            seal();
            assertThrows(OutOfMemoryError.class, this::send);
        }
        assertEquals(List.of(), world.faults);
    }

    @Test
    void aMarkMadeWhileSealingOrSendingWaits() {
        world.watchers.put(HERE, List.of("player"));
        var tile = world.put(A);
        tile.add(1);
        mark(A);
        var marking = new World() {
            @Override
            public byte[] write(Tile written) {
                byte[] bytes = super.write(written);
                written.add(2);
                mark(A);
                return bytes;
            }
        };
        marking.tiles.putAll(world.tiles);
        marking.watchers.putAll(world.watchers);
        updates.seal(marking);
        updates.send(0, marking);
        assertEquals(List.of(Got.of(A, 1)), marking.take("player"));
        assertFalse(updates.isEmpty());
        tick();
        assertEquals(List.of(Got.of(A, 2)), world.take("player"));
    }

    @Test
    void aMissedSendIsMadeUpForByTheNext() {
        world.watchers.put(HERE, List.of("player"));
        world.put(A).add(1);
        world.put(B).add(2);
        mark(A);
        seal();
        mark(B);
        tick();
        assertEquals(List.of(Got.of(A, 1), Got.of(B, 2)), world.take("player"));
    }
}
