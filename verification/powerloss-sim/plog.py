#!/usr/bin/env python3
"""Reads a dm-log-writes log, plans the power-loss simulation's replay points, and writes a window's writes.

The log format is the one dm-log-writes writes and xfstests' replay-log reads: a superblock in sector 0, then one
entry per sector-aligned header (sector, sector count, flags, data length, then inline mark text), each followed by
its data sectors. Entries are numbered from 0, marks included, as replay-log numbers them.

Commands:
  stats  LOG                     counts of entries by kind
  list   LOG                     one line per entry: index, flags, sector, sectors, mark
  plan   LOG [--samples N] [--subsets M] [--seed S]
                                 the replay points, one per line (see plan())
  replay LOG IMAGE --through N   writes entries 0..N into IMAGE (the harness's cross-check of replay-log)
  subset LOG IMAGE --after F --before G --seed S
                                 writes the FUA writes between two flushes, F and G, and a random subset of the
                                 other writes and discards between them, into IMAGE, which holds the replay through
                                 F; a multi-block write of the subset may be torn into a subset of its 4 KiB blocks

How dm-log-writes orders its log matters to the plan: a mark, a FUA write and a flush are logged when they complete,
but a plain write is held back and logged just before the next flush that was issued after it completed. So between
two flushes the log holds marks and FUA writes in the order they happened, then the plain writes the second flush
covers. A crash just before that flush completes keeps every FUA write and mark before it, and any subset of those
plain writes (a drive with a volatile cache may have kept any of them).

Only regular image files are written; the script never opens a block device.
"""

import argparse
import os
import random
import stat
import struct
import sys

MAGIC = 0x6A736677736872
FLUSH, FUA, DISCARD, MARK, METADATA = 1, 2, 4, 8, 16
FLAG_NAMES = [(FLUSH, "FLUSH"), (FUA, "FUA"), (DISCARD, "DISCARD"), (MARK, "MARK"), (METADATA, "METADATA")]
TEAR_BLOCK = 4096


class Entry:
    __slots__ = ("index", "sector", "sectors", "flags", "mark", "data_at")

    def __init__(self, index, sector, sectors, flags, mark, data_at):
        self.index, self.sector, self.sectors, self.flags = index, sector, sectors, flags
        self.mark, self.data_at = mark, data_at

    def is_write(self):
        return self.sectors > 0 and not self.flags & (DISCARD | MARK)


def read_log(path):
    """The log's sector size and its entries."""
    with open(path, "rb") as f:
        magic, version, count, sectorsize = struct.unpack("<QQQI", f.read(28))
        if magic != MAGIC or version != 1:
            sys.exit(f"{path}: not a dm-log-writes log of version 1")
        entries = []
        pos = sectorsize
        for i in range(count):
            f.seek(pos)
            header = f.read(32)
            if len(header) < 32:
                sys.exit(f"{path}: entry {i} is cut short")
            sector, sectors, flags, data_len = struct.unpack("<QQQQ", header)
            mark = None
            if flags & MARK:
                mark = f.read(data_len).split(b"\0", 1)[0].decode("utf-8", "replace")
            data_at = pos + sectorsize
            entries.append(Entry(i, sector, sectors, flags, mark, data_at))
            pos = data_at + (0 if flags & DISCARD else sectors * sectorsize)
        return sectorsize, entries


def flag_text(flags):
    return "|".join(n for b, n in FLAG_NAMES if flags & b) or "WRITE"


def check_image(path):
    st = os.stat(path)
    if not stat.S_ISREG(st.st_mode):
        sys.exit(f"{path}: not a regular file; this script writes image files only")


def apply(log, image, sectorsize, entries, tear_rng=None):
    """Writes entries into the image: data as logged, a discard as zeros (as replay-log does). Returns blocks torn."""
    torn = 0
    with open(log, "rb") as src, open(image, "r+b") as dst:
        for e in entries:
            if e.flags & MARK or e.sectors == 0:
                continue
            at = e.sector * sectorsize
            size = e.sectors * sectorsize
            if e.flags & DISCARD:
                # As replay-log does onto a file: zeros, in chunks of 1 GiB, each skipped when over 128 MiB.
                while size:
                    chunk = min(size, 1 << 30)
                    if chunk <= 128 << 20:
                        dst.seek(at)
                        dst.write(b"\0" * chunk)
                    at += chunk
                    size -= chunk
                continue
            src.seek(e.data_at)
            data = src.read(size)
            if tear_rng is not None and size > TEAR_BLOCK and tear_rng.random() < 0.3:
                for off in range(0, size, TEAR_BLOCK):
                    if tear_rng.random() < 0.5:
                        dst.seek(at + off)
                        dst.write(data[off:off + TEAR_BLOCK])
                    else:
                        torn += 1
            else:
                dst.seek(at)
                dst.write(data)
        dst.flush()
        os.fsync(dst.fileno())
    return torn


# Marks that are not the workload's: the harness's mark after mkfs, which the workload's first mark follows, and the one
# dm-log-writes adds when the target is removed, after the workload's last.
HARNESS_MARKS = {"mkfs-done": "none"}
KERNEL_MARKS = {"dm-log-writes-end"}


def phases(entries):
    """The last workload mark at or before each entry, or "none"."""
    out, last = [], "none"
    for e in entries:
        if e.flags & MARK and e.mark not in KERNEL_MARKS:
            last = HARNESS_MARKS.get(e.mark, e.mark)
        out.append(last)
    return out


def plan(entries, samples, subsets, seed):
    """Replay points, sorted so that a harness can replay the log forward once.

    Each line is: point, kind, entry, before, seed, phase.

    - prefix: the device after entries 0..entry (entry -1 is the device as it was before the log). Every flush, FUA
      and mark entry, the last entry, and `samples` writes chosen at random between them. Phase: the last mark at or
      before the entry.
    - subset: the device after entries 0..entry (a flush, or -1), then every FUA write logged before the next flush
      (`before`) and a random subset (by `seed`) of the plain writes and discards logged before it, some torn. Those
      were not yet covered by a flush, so a drive with a volatile cache may keep any of them. Phase: the last mark
      before `before`, since the crash comes just before that flush completes.
    """
    rng = random.Random(seed)
    ph = phases(entries)
    prefix = {-1}
    for e in entries:
        if e.flags & (FLUSH | FUA | MARK):
            prefix.add(e.index)
    if entries:
        prefix.add(entries[-1].index)
    plain = [e.index for e in entries if e.is_write() and not e.flags & (FLUSH | FUA)]
    prefix.update(rng.sample(plain, min(samples, len(plain))))
    flushes = [-1] + [e.index for e in entries if e.flags & FLUSH]
    windows = []
    for a, b in zip(flushes, flushes[1:]):
        writes = sum(1 for e in entries[a + 1:b] if e.sectors > 0 and not e.flags & (MARK | FUA))
        if writes >= 2:
            windows.append((a, b))
    chosen = sorted(rng.sample(windows, min(subsets, len(windows))))
    points = [("prefix", n, "-", "-", "none" if n < 0 else ph[n]) for n in sorted(prefix)]
    points += [("subset", a, b, rng.randrange(1 << 31), ph[b - 1] if b > 0 else "none") for a, b in chosen]
    points.sort(key=lambda p: (p[1], p[0] != "prefix", str(p[2])))
    return points


def subset(log, image, sectorsize, entries, after, before, seed):
    """Writes a crash state between flushes `after` and `before` into the image, which holds the replay through
    `after`: every FUA write between them (it completed, so it is on stable media), then a random half of the plain
    writes and discards, some torn. Returns the counts: FUA writes, plain ones kept, plain ones, blocks torn."""
    rng = random.Random(seed)
    window = entries[after + 1:before]
    fua = [e for e in window if e.flags & FUA and e.sectors > 0]
    plain = [e for e in window if e.sectors > 0 and not e.flags & (MARK | FUA)]
    kept = [e for e in plain if rng.random() < 0.5]
    apply(log, image, sectorsize, fua)
    torn = apply(log, image, sectorsize, kept, tear_rng=rng)
    return len(fua), len(kept), len(plain), torn


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("command", choices=["stats", "list", "plan", "replay", "subset"])
    ap.add_argument("log")
    ap.add_argument("image", nargs="?")
    ap.add_argument("--samples", type=int, default=20)
    ap.add_argument("--subsets", type=int, default=20)
    ap.add_argument("--seed", type=int, default=1)
    ap.add_argument("--through", type=int)
    ap.add_argument("--after", type=int)
    ap.add_argument("--before", type=int)
    a = ap.parse_args()
    sectorsize, entries = read_log(a.log)
    if a.command == "stats":
        counts = {"entries": len(entries), "writes": 0, "flush": 0, "fua": 0, "discard": 0, "mark": 0,
                  "write_bytes": 0}
        for e in entries:
            counts["flush"] += bool(e.flags & FLUSH)
            counts["fua"] += bool(e.flags & FUA)
            counts["discard"] += bool(e.flags & DISCARD)
            counts["mark"] += bool(e.flags & MARK)
            if e.is_write():
                counts["writes"] += 1
                counts["write_bytes"] += e.sectors * sectorsize
        print(" ".join(f"{k}={v}" for k, v in counts.items()) + f" sectorsize={sectorsize}")
    elif a.command == "list":
        for e in entries:
            print(f"{e.index}\t{flag_text(e.flags)}\t{e.sector}\t{e.sectors}\t{e.mark or ''}")
    elif a.command == "plan":
        for i, p in enumerate(plan(entries, a.samples, a.subsets, a.seed)):
            print("\t".join(str(x) for x in (i,) + p))
    elif a.command == "replay":
        check_image(a.image)
        apply(a.log, a.image, sectorsize, entries[:a.through + 1])
    elif a.command == "subset":
        check_image(a.image)
        if not 0 <= a.before < len(entries) or a.before <= a.after or not entries[a.before].flags & FLUSH:
            sys.exit("--before must be a flush after --after")
        fua, kept, plain, torn = subset(a.log, a.image, sectorsize, entries, a.after, a.before, a.seed)
        print(f"fua={fua} kept={kept} of={plain} torn_blocks={torn}")


if __name__ == "__main__":
    main()
