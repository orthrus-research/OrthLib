"""Tests of plog.py over small synthetic dm-log-writes logs. No root and no devices: logs and images are files."""

import os
import random
import struct
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import plog  # noqa: E402

SECTOR = 512
BLOCK = 4096
SECTORS = BLOCK // SECTOR


def build_log(path, entries):
    """Writes a log as dm-log-writes does. Each entry is (flags, sector, data, mark): data is bytes for a write, an int
    sector count for a discard, None for a flush or mark."""
    with open(path, "wb") as f:
        f.write(struct.pack("<QQQI", plog.MAGIC, 1, len(entries), SECTOR).ljust(SECTOR, b"\0"))
        for flags, sector, data, mark in entries:
            if mark is not None:
                text = mark.encode()
                f.write((struct.pack("<QQQQ", 0, 0, flags | plog.MARK, len(text)) + text).ljust(SECTOR, b"\0"))
            elif isinstance(data, int):
                f.write(struct.pack("<QQQQ", sector, data, flags | plog.DISCARD, 0).ljust(SECTOR, b"\0"))
            elif data is None:
                f.write(struct.pack("<QQQQ", 0, 0, flags, 0).ljust(SECTOR, b"\0"))
            else:
                assert len(data) % SECTOR == 0
                f.write(struct.pack("<QQQQ", sector, len(data) // SECTOR, flags, len(data)).ljust(SECTOR, b"\0"))
                f.write(data)


def mark(text):
    return (0, 0, None, text)


def flush():
    return (plog.FLUSH, 0, None, None)


def write(block, fill, flags=0, blocks=1):
    return (flags, block * SECTORS, bytes([fill]) * (BLOCK * blocks), None)


class Case(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.log = os.path.join(self.tmp.name, "log.img")
        self.image = os.path.join(self.tmp.name, "data.img")

    def make(self, entries, image_blocks=16, fill=0):
        build_log(self.log, entries)
        with open(self.image, "wb") as f:
            f.write(bytes([fill]) * (BLOCK * image_blocks))
        return plog.read_log(self.log)

    def blocks(self):
        with open(self.image, "rb") as f:
            data = f.read()
        return [data[i:i + BLOCK] for i in range(0, len(data), BLOCK)]

    def cli(self, *args):
        return subprocess.run([sys.executable, "-B", os.path.join(HERE, "plog.py"), *args], capture_output=True,
                              text=True)


# A round as the file systems log one: the harness's mark, a flush, a plain write, a PREFLUSH+FUA commit (split into an
# empty flush and a FUA write), the round's mark, plain writes the next flush covers, that flush, then the kernel's mark.
ROUND = [
    mark("mkfs-done"),           # 0
    write(0, 0x10),              # 1
    flush(),                     # 2
    mark("round-begin-1"),       # 3
    write(1, 0x11),              # 4
    write(2, 0x12),              # 5
    flush(),                     # 6
    write(3, 0x13, plog.FUA),    # 7  the commit block, on stable media once it completed
    mark("round-done-1"),        # 8
    write(4, 0x14),              # 9
    write(5, 0x15),              # 10
    write(6, 0x16, plog.FUA),    # 11
    flush(),                     # 12
    mark("dm-log-writes-end"),   # 13
]


class ReadAndPlan(Case):
    def test_the_log_reads_back_as_written(self):
        sectorsize, entries = self.make(ROUND)
        self.assertEqual(SECTOR, sectorsize)
        self.assertEqual(len(ROUND), len(entries))
        self.assertEqual("round-done-1", entries[8].mark)
        self.assertTrue(entries[7].flags & plog.FUA and entries[7].is_write())
        self.assertEqual(3 * SECTORS, entries[7].sector)

    def test_every_flush_fua_and_mark_is_a_prefix_point_and_so_is_the_start(self):
        _, entries = self.make(ROUND)
        for seed in range(20):
            points = plog.plan(entries, samples=2, subsets=5, seed=seed)
            prefix = {p[1] for p in points if p[0] == "prefix"}
            for e in entries:
                if e.flags & (plog.FLUSH | plog.FUA | plog.MARK):
                    self.assertIn(e.index, prefix, f"seed {seed}: entry {e.index}")
            self.assertIn(-1, prefix)
            self.assertIn(len(entries) - 1, prefix)

    def test_phases_follow_the_workload_marks_only(self):
        _, entries = self.make(ROUND)
        ph = plog.phases(entries)
        self.assertEqual(["none"] * 3, ph[0:3], "mkfs-done is the harness's, before any workload mark")
        self.assertEqual("round-begin-1", ph[7])
        self.assertEqual("round-done-1", ph[8])
        self.assertEqual("round-done-1", ph[13], "the kernel's end mark is not a workload phase")

    def test_the_plan_replays_forward_once_and_subsets_sit_between_flushes(self):
        _, entries = self.make(ROUND)
        ph = plog.phases(entries)
        for seed in range(20):
            points = plog.plan(entries, samples=3, subsets=10, seed=seed)
            pos = -2
            for kind, entry, before, _, phase in points:
                self.assertGreaterEqual(entry, pos)
                if kind == "prefix":
                    pos = entry
                    self.assertEqual("none" if entry < 0 else ph[entry], phase)
                else:
                    assert isinstance(before, int)
                    self.assertEqual(pos, entry, "a subset follows the prefix point at its first flush")
                    self.assertTrue(entry == -1 or entries[entry].flags & plog.FLUSH)
                    self.assertTrue(entries[before].flags & plog.FLUSH)
                    self.assertEqual([], [e.index for e in entries[entry + 1:before] if e.flags & plog.FLUSH])
                    self.assertEqual(ph[before - 1], phase, "the crash comes just before the later flush completes")
            windows = {(p[1], p[2]) for p in points if p[0] == "subset"}
            # (2, 6) and (6, 12) hold two plain writes each; (-1, 2) holds one, too few to choose from.
            self.assertEqual({(2, 6), (6, 12)}, windows)


class Subsets(Case):
    def test_a_fua_write_in_the_window_is_always_kept(self):
        sectorsize, entries = self.make(ROUND)
        kept_counts = set()
        for seed in range(64):
            with open(self.image, "wb") as f:
                f.write(b"\0" * (BLOCK * 16))
            fua, kept, plain, _ = plog.subset(self.log, self.image, sectorsize, entries, 6, 12, seed)
            b = self.blocks()
            self.assertEqual((2, 2), (fua, plain))
            self.assertEqual(bytes([0x13]) * BLOCK, b[3], f"seed {seed}: the FUA commit block was dropped")
            self.assertEqual(bytes([0x16]) * BLOCK, b[6], f"seed {seed}: the FUA write was dropped")
            kept_counts.add(kept)
            for blk, fill in ((4, 0x14), (5, 0x15)):
                self.assertIn(b[blk], (b"\0" * BLOCK, bytes([fill]) * BLOCK))
        self.assertEqual({0, 1, 2}, kept_counts, "the plain writes are a random subset")

    def test_a_subset_never_writes_outside_its_window(self):
        sectorsize, entries = self.make(ROUND)
        for seed in range(64):
            with open(self.image, "wb") as f:
                f.write(b"\0" * (BLOCK * 16))
            plog.subset(self.log, self.image, sectorsize, entries, 2, 6, seed)
            b = self.blocks()
            for blk in (0, 3, 4, 5, 6):
                self.assertEqual(b"\0" * BLOCK, b[blk], f"seed {seed}: block {blk} is outside the window")

    def test_tears_fall_on_4_kib_blocks(self):
        data = b"".join(bytes([0x40 + i]) * BLOCK for i in range(8))
        sectorsize, entries = self.make([flush(), (0, 0, data, None), flush()])
        torn_seen = False
        for seed in range(64):
            with open(self.image, "wb") as f:
                f.write(b"\0" * (BLOCK * 16))
            torn = plog.apply(self.log, self.image, sectorsize, [entries[1]], tear_rng=random.Random(seed))
            b = self.blocks()
            missing = 0
            for i in range(8):
                if b[i] == b"\0" * BLOCK:
                    missing += 1
                else:
                    self.assertEqual(bytes([0x40 + i]) * BLOCK, b[i], f"seed {seed}: block {i} is partly written")
            self.assertEqual(torn, missing)
            torn_seen |= 0 < torn < 8
        self.assertTrue(torn_seen, "some seed tears the write")

    def test_the_cli_refuses_a_window_that_does_not_end_at_a_flush(self):
        self.make(ROUND)
        r = self.cli("subset", self.log, self.image, "--after", "2", "--before", "5", "--seed", "1")
        self.assertNotEqual(0, r.returncode)
        self.assertIn("--before must be a flush", r.stderr)
        r = self.cli("subset", self.log, self.image, "--after", "6", "--before", "12", "--seed", "1")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertRegex(r.stdout, r"^fua=2 kept=\d of=2 torn_blocks=0$")


class Replay(Case):
    def test_replay_through_an_entry_writes_that_prefix(self):
        self.make(ROUND)
        r = self.cli("replay", self.log, self.image, "--through", "7")
        self.assertEqual(0, r.returncode, r.stderr)
        b = self.blocks()
        for blk, fill in ((0, 0x10), (1, 0x11), (2, 0x12), (3, 0x13)):
            self.assertEqual(bytes([fill]) * BLOCK, b[blk])
        for blk in (4, 5, 6):
            self.assertEqual(b"\0" * BLOCK, b[blk])

    def test_a_discard_writes_zeros_and_skips_a_chunk_over_128_mib(self):
        big = (129 << 20) // SECTOR
        sectorsize, entries = self.make([(0, SECTORS, SECTORS, None), (0, 4 * SECTORS, big, None)], fill=0xFF)
        with open(self.image, "r+b") as f:
            f.truncate(4 * BLOCK + (129 << 20))
        plog.apply(self.log, self.image, sectorsize, entries)
        b = self.blocks()
        self.assertEqual(bytes([0xFF]) * BLOCK, b[0])
        self.assertEqual(b"\0" * BLOCK, b[1], "a discard is zeroed, as replay-log does onto a file")
        self.assertEqual(bytes([0xFF]) * BLOCK, b[2])
        self.assertEqual(bytes([0xFF]) * BLOCK, b[3])
        self.assertTrue(all(x == bytes([0xFF]) * BLOCK for x in b[4:16]), "a 129 MiB chunk is skipped, as replay-log does")
        self.assertEqual(plog.DISCARD, entries[1].flags & plog.DISCARD)
        self.assertEqual(entries[0].data_at + SECTOR, entries[1].data_at, "a discard carries no data")

    def test_an_image_that_is_not_a_regular_file_is_refused(self):
        self.make(ROUND)
        fifo = os.path.join(self.tmp.name, "fifo")
        os.mkfifo(fifo)
        for target in (fifo, self.tmp.name):
            for args in (("replay", "--through", "3"), ("subset", "--after", "6", "--before", "12")):
                r = self.cli(args[0], self.log, target, *args[1:])
                self.assertNotEqual(0, r.returncode)
                self.assertIn("not a regular file", r.stderr)

    def test_a_log_of_another_format_is_refused(self):
        with open(self.log, "wb") as f:
            f.write(b"\0" * SECTOR)
        r = self.cli("stats", self.log)
        self.assertNotEqual(0, r.returncode)
        self.assertIn("not a dm-log-writes log", r.stderr)


if __name__ == "__main__":
    unittest.main()
