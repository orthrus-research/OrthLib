package dev.orthlib.storage;

import static dev.orthlib.storage.Fx.assertCommitted;
import static dev.orthlib.storage.Fx.commit;
import static dev.orthlib.storage.Fx.value;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The group's read and committed-record counters (StorageGroup.Counters). */
class CountersTest {
    private static Map<Key, byte[]> puts(int n) {
        Map<Key, byte[]> m = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            m.put(Key.of(i, 0, 0), value("c" + i, 300));
        }
        return m;
    }

    @Test
    void readsAndMissesAreCountedAndAbsentIsAMiss() throws IOException {
        try (StorageGroup g = Fx.open(Fx.memory())) {
            Store s = g.store("cubes");
            StorageGroup.Counters zero = g.counters();
            assertEquals(0, zero.reads());
            assertEquals(0, zero.readMisses());
            assertCommitted(commit(g, puts(3)));
            assertEquals(0, g.counters().reads(), "a commit is not a read");
            s.read(Key.of(0, 0, 0));
            s.read(Key.of(2, 0, 0));
            s.read(Key.of(5, 0, 0));
            s.read(Key.of(900, 900, 900));
            StorageGroup.Counters c = g.counters();
            assertEquals(4, c.reads());
            assertEquals(2, c.readMisses());
            assertEquals(0, c.corruptReads());
        }
    }

    @Test
    void aReadOfAnEmptyGroupIsAMiss() throws IOException {
        try (StorageGroup g = Fx.open(Fx.memory())) {
            g.store("columns").read(Key.of(1, 0, 1));
            assertEquals(1, g.counters().reads());
            assertEquals(1, g.counters().readMisses());
        }
    }

    @Test
    void everyCommittedRecordIsCountedByItsCodecAndDeletionsAreNot() throws IOException {
        for (StorageConfig.WriteCodec codec : new StorageConfig.WriteCodec[] {StorageConfig.WriteCodec.STORED,
                StorageConfig.WriteCodec.DEFLATE}) {
            try (StorageGroup g = Fx.open(Fx.memory(), c -> c.writeCodec(codec))) {
                assertCommitted(commit(g, puts(5)));
                Map<Key, byte[]> change = new LinkedHashMap<>();
                change.put(Key.of(0, 0, 0), null);
                change.put(Key.of(1, 0, 0), value("again", 300));
                assertCommitted(commit(g, change));
                StorageGroup.Counters c = g.counters();
                assertEquals(6, c.committedRecords(), codec.toString());
                boolean stored = codec == StorageConfig.WriteCodec.STORED;
                assertEquals(stored ? 6 : 0, c.committedCodec0(), codec.toString());
                assertEquals(stored ? 0 : 6, c.committedCodec1(), codec.toString());
                assertEquals(0, c.committedCodec2());
            }
        }
    }

    @Test
    void aReadThatThrowsIsCountedAsAReadAndAFailure(@TempDir Path dir) throws Exception {
        try (StorageGroup g = StorageGroup.open(dir, StorageConfig.builder("test:regions").store(Fx.CUBES, null).build())) {
            assertCommitted(commit(g, puts(4)));
            Store s = g.store("cubes");
            Thread.currentThread().interrupt();
            try {
                assertThrows(StorageInterruptedException.class, () -> s.read(Key.of(0, 0, 0)));
            } finally {
                Thread.interrupted();
            }
            s.read(Key.of(1, 0, 0));
            StorageGroup.Counters c = g.counters();
            assertEquals(2, c.reads());
            assertEquals(1, c.readFailures());
            assertEquals(0, c.readMisses());
        }
    }

    @Test
    void aSnapshotNeverShowsMoreMissesThanReads() throws Exception {
        try (StorageGroup g = Fx.open(Fx.memory())) {
            Store s = g.store("cubes");
            AtomicBoolean stop = new AtomicBoolean();
            Thread reader = new Thread(() -> {
                try {
                    for (int i = 0; !stop.get(); i++) {
                        s.read(Key.of(i & 15, 0, 0));
                    }
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            reader.start();
            try {
                for (int i = 0; i < 20_000; i++) {
                    StorageGroup.Counters c = g.counters();
                    assertTrue(c.readMisses() + c.readFailures() <= c.reads(), c.toString());
                }
            } finally {
                stop.set(true);
                reader.join();
            }
        }
    }

    @Test
    void aRecordTheFullDictionaryTableTurnedIntoCodec0IsCountedAsCodec0() throws Exception {
        // A file's dictionary table holds 32 dictionaries, and so does a group's, so the public API cannot fill the
        // table and then ask for a 33rd: this drives RegionFile.prepare, which swaps the record to codec 0, directly.
        PowerLossIo io = Fx.memory();
        Key last = Key.of(15, 1, 0);
        for (int i = 0; i < 32; i++) {
            Dictionary d = TestDictionaries.of(40_001 + i, "dictionary " + i + " ", 4096);
            Key key = Key.of(i % 16, i / 16, 0);
            try (StorageGroup g = StorageGroup.open(Fx.WORLD, StorageConfig.builder("test:regions")
                    .store(Fx.CUBES, d).io(io).writeCodec(StorageConfig.WriteCodec.DEFLATE).build())) {
                assertCommitted(commit(g, Map.of(key, value("v" + i + " ", 600))));
                if (i == 31) {
                    StorageGroup.Counters before = g.counters();
                    assertEquals(1, before.committedCodec1(), "counters are per open group");
                    RegionFile file = g.store("cubes").file(last);
                    assertEquals(32, file.snapshot().dictionaries.entries().size(), "the file's table is full");
                    Dictionary extra = TestDictionaries.of(40_100, "extra ", 4096);
                    byte[] raw = value("raw ", 900);
                    Codecs.Encoded deflated = new Codecs.Encoded(Codecs.DEFLATE, extra, new byte[300], 300, raw.length);
                    RegionFile.Prepared p = file.prepare(1_000, 1_000,
                            List.of(new RegionFile.Change(g.store("cubes").slot(Key.of(3, 3, 3)), deflated, raw)), 1, 0);
                    assertEquals(0, p.storedByCodec[Codecs.DEFLATE], "the record is stored raw, not as codec 1");
                    assertEquals(1, p.storedByCodec[Codecs.STORED]);
                    assertEquals(Codecs.DEFLATE, deflated.codec(), "the encoder had chosen codec 1");
                }
            }
        }
    }
}
