# Region storage format, version 1.1

This is the on-disk format and the behaviour contract of `orthlib-storage` (package `dev.orthlib.storage`), the region
storage library Cubature uses for its `cubature:regions` world format. It replaces the OpenCubicChunks RegionLib
layout (`region3d/`, `region2d/`), which Cubature refuses from this format on: there is no converter, and worlds in
the old layout are regenerated.

## In short

- A dimension's storage is a **group**: one folder that holds a manifest, a dictionary folder, and two **stores**,
  `cubes/` and `columns/`. Each store is a set of **region files**, one per region of keys.
- Every region file starts with two 4 KiB **root slots**. A commit writes its new records and its changed index
  pages into free space, then writes a new root into the slot that does not hold the current root, then makes the
  file durable with **one fsync**. Nothing the current root points at is ever overwritten, so after a crash every
  entry is either its old value or its new value.
- On open, the library takes the newest root whose index pages and whose last commit's records all verify, and
  otherwise the previous root, whole.
- Every record carries its own length, key, commit sequence, epoch and CRC32C, so it can be checked on every read
  and found again by a salvage scan even when its index is lost.
- Records are compressed with raw deflate and a preset dictionary (codec 1) by default. Codec 2 (a zstd frame) is
  decoded by every build from the start. Our own pure-Java encoder writes it when a configuration opts in, and it
  becomes the default only once that encoder qualifies. No build ships native code.
- A **round** of commits to many files is all-or-nothing (format 1.1, section 6.4): after a crash, every file of the
  last round is at that round's state, or every one is at the state before it. It costs no extra fsync per round.
  After an unclean stop, the open scans every region file's two root slots once to decide that round.
- Everything is little-endian. Every checksum is CRC32C (Castagnoli, as `java.util.zip.CRC32C`).

The library knows nothing about Minecraft. Cubature maps cubes and columns to keys and calls the library. Cubature
also names the format (`cubature:regions`) in its world data, and refuses worlds whose format name it does not know.

## 1. Terms

| Term | Meaning |
|---|---|
| Group | A dimension's storage folder. It owns the stores, the manifest, the dictionaries and the commit rounds. |
| Store | A set of region files with one key shape: `cubes` (3 axes) or `columns` (2 axes). |
| Region file | One file of a store. It holds the keys of one region: 16 × 16 × 16 cubes, or 32 × 32 columns. |
| Key | Integer coordinates of an entry. A key belongs to the region `key >> regionShift` on each axis. |
| Slot index | A key's index inside its region (section 4.4). |
| Record | One stored value: a 32-byte header, then the payload. |
| Index page | A copy-on-write block that maps 64 slot indexes to records. |
| Root | The checksummed block that names a file's index pages and dictionaries. Each file has two root slots. |
| Commit | One file's step from one root to the next. It is atomic for that file. |
| Round | One group-level write. It collects the commits of many files, forces them in parallel, and returns when they are durable. |
| Sequence | A file's commit counter (u64 in the root, low 32 bits in pages and records). |
| Epoch | The group's round counter (u64 in the root, low 32 bits in pages and records). |
| Decided epoch W | Every round with an epoch below W is decided: committed, or listed as aborted (section 6.4). |
| Aborted range | A half-open range of epochs [a, b) the manifest lists: data roots in it are void (section 6.4). |
| Data root | A root with a non-zero round file count N: written by a 1.1 round. Creation roots and 1.0 roots have N = 0. |
| Unit | The allocation unit: 64 bytes in v1 (`unitLog2 = 6`). Every record and page starts on a unit boundary. |

## 2. Files and folders

A group lives in the dimension's save folder: `world/` for the overworld, `world/DIM-1/` and so on for the others.

```
<dimension folder>/
  regions.manifest              the group manifest (section 6)
  regions.lock                  empty; holds the process lock (section 9.4)
  region-dicts/<sha256>.dict    dictionaries, named by the lowercase hex SHA-256 of their bytes (section 7)
  cubes/<rx>.<ry>.<rz>.region   the cubes store: 3-axis region files
  columns/<rx>.<rz>.region      the columns store: 2-axis region files
```

`rx`, `ry` and `rz` are signed decimal region coordinates, with no leading zeros and with `-` for negative values.
A region file with no entries may be deleted, and a missing file means "no entries". Any other file in these folders
is ignored by readers and never touched by writers.

## 3. Conventions

- **Byte order:** every multi-byte integer is little-endian, in every structure.
- **Checksums:** CRC32C. A structure's CRC covers its bytes with the CRC field itself read as zero, unless the
  structure's section says otherwise.
- **Magics:** four ASCII bytes at offset 0 of each structure: `OSMF` manifest slot, `OSRT` root, `OSIX` index page,
  `OSRC` record.
- **Reserved fields** are written as zero. Readers ignore reserved fields, except where a section says a non-zero
  value is refused.
- **Offsets** inside a region file are in units (64 bytes). Offset 0 is never a valid record or page, because the
  first 8 KiB of every file belong to the root slots. So 0 means "absent".
- **Limits:** a u32 unit offset bounds a region file at 256 GiB.

## 4. Region file

### 4.1 Layout

| Bytes | Content |
|---|---|
| 0 – 4095 | Root slot 0 (even sequences) |
| 4096 – 8191 | Root slot 1 (odd sequences) |
| 8192 – end | Data area: records and index pages, each at a unit boundary, padded with zeros to a whole unit |

There is no separate superblock. The fields that never change for a file (group UUID, kind tag, axes, layout, unit,
limits, region coordinates) are repeated in every root. This saves a 4 KiB block per file (about 4.6 bytes a cube at
today's 880 cubes a file), and leaves the root as the only structure that is double-slotted.

A root is written into slot `sequence & 1`. A commit therefore always writes the slot that does not hold the current
root.

### 4.2 Root

A root is at most 4,096 bytes. It is a 128-byte fixed part, then the page table, then the dictionary table.

| Offset | Size | Field |
|---|---|---|
| 0 | 4 | magic `OSRT` |
| 4 | 2 | format major version = 1 |
| 6 | 2 | format minor version: 1 (0 in roots a 1.0 writer made) |
| 8 | 4 | root length L in bytes, including both tables (≤ 4096) |
| 12 | 4 | CRC32C over bytes [0, L) |
| 16 | 8 | file sequence (≥ 1) |
| 24 | 8 | epoch of the round that wrote this root |
| 32 | 8 | incompat feature flags |
| 40 | 8 | read-only-compat feature flags |
| 48 | 8 | compat feature flags |
| 56 | 16 | group UUID |
| 72 | 4 | caller kind tag (opaque to the library; Cubature writes ASCII `cube` or `colm`) |
| 76 | 1 | axes: 3 or 2 |
| 77 | 1 | region shift: log2 of the region edge in keys (4 for cubes, 5 for columns) |
| 78 | 1 | index layout id (section 4.4) |
| 79 | 1 | unit log2 = 6 |
| 80 | 4 | region x (signed) |
| 84 | 4 | region y (signed; 0 when axes = 2) |
| 88 | 4 | region z (signed) |
| 92 | 4 | maximum record bytes, header included |
| 96 | 4 | maximum raw (decoded) bytes |
| 100 | 4 | data end, in units: no record or page of this root reaches past it |
| 104 | 4 | live entry count |
| 108 | 2 | page count P (64 for layout 1, 16 for layout 2) |
| 110 | 1 | dictionary count D (≤ 32) |
| 111 | 1 | reserved |
| 112 | 4 | round file count N (u32): how many files the round that wrote this root wrote; 0 in a creation root and in 1.0 roots (section 6.4). Decoded only up to 2³¹ − 1: a root with a larger N is not valid |
| 116 | 4 | round digest: CRC32C of the round's sorted file list (section 6.4.2); 0 when N = 0 |
| 120 | 8 | session tag: the tag of the writer session that wrote this root (section 6.4.1); 0 in 1.0 roots |
| 128 | 12 × P | page table (below) |
| 128 + 12P | 44 × D | dictionary table (below) |

Page table entry, one for each page number 0 … P − 1:

| Size | Field |
|---|---|
| 4 | page offset in units; 0 when the page is absent, which means all 64 of its slots are empty |
| 4 | CRC32C of the page's 800 bytes, the same value the page holds at its offset 28 |
| 4 | low 32 bits of the sequence that wrote this version of the page |

Dictionary table entry (section 7):

| Size | Field |
|---|---|
| 1 | dictionary slot, 1 … 255, unique in this file; slot 0 means "no dictionary" and never appears here |
| 1 | kind: 1 = zstd-format dictionary |
| 2 | reserved |
| 4 | dictionary length in bytes |
| 4 | zstd dictionary id |
| 32 | SHA-256 of the dictionary bytes |

The root holds the file's sequence, the epoch, every page's offset and CRC, and every dictionary the file's records
may name. So one root write commits the whole file state at once.

### 4.3 Index page

An index page is 800 bytes, stored in 13 units (832 bytes, with zero padding).

| Offset | Size | Field |
|---|---|---|
| 0 | 4 | magic `OSIX` |
| 4 | 2 | page number |
| 6 | 2 | index layout id |
| 8 | 4 | low 32 bits of the sequence that wrote this page version |
| 12 | 4 | low 32 bits of the epoch |
| 16 | 4 | live entries in this page |
| 20 | 8 | reserved |
| 28 | 4 | CRC32C over the page's 800 bytes |
| 32 | 12 × 64 | entries, in entry order (section 4.4) |

Index entry:

| Size | Field |
|---|---|
| 4 | record offset in units; 0 when the slot is empty |
| 4 | record length in bytes: 32 + stored payload length |
| 4 | low 32 bits of the sequence that wrote the record |

Pages are copy-on-write. A commit that changes any entry of a page writes a whole new version of the page into free
space and names it in the new root. The old version stays where it is until the new root is durable (section 5.3).

### 4.4 Keys, slot indexes and index layouts

Let `s` be the region shift and `x`, `y`, `z` the key's coordinates inside its region (`key & (2^s − 1)` on each axis).

- **Slot index** with 3 axes: `(x << 2s) | (y << s) | z`. With 2 axes: `(x << s) | z`.
- **Layout 1**, cubes (3 axes, s = 4), bricks of 4 × 4 × 4. 64 pages of 64 entries:
  - page = `((x >> 2) << 4) | ((y >> 2) << 2) | (z >> 2)`
  - entry = `((x & 3) << 4) | ((y & 3) << 2) | (z & 3)`
- **Layout 2**, columns (2 axes, s = 5), tiles of 8 × 8. 16 pages of 64 entries (P = 16 in the root, so the root's
  page table is 192 bytes):
  - page = `((x >> 3) << 2) | (z >> 3)`
  - entry = `((x & 7) << 3) | (z & 7)`

A reader refuses a layout id it does not know, and refuses a layout that does not match the root's axes and shift.

These layouts were chosen from a trace of four test worlds.

- Commits of 30 cubes, the measured average batch, dirty 7–11 bricks. That is 5.9–9.2 KiB of index per commit,
  against 20–26 KiB for 16 Y-layer pages of 256 entries and 48 KiB for one dense index.
- Live bricks cost 19–21 bytes a cube, against 27–34 for Y-layer pages.

### 4.5 Record

A record is a 32-byte header, then the payload, padded with zeros to a whole unit. Records are self-validating: a
reader that has only the record (no index) can delimit and verify it.

| Offset | Size | Field |
|---|---|---|
| 0 | 4 | magic `OSRC` |
| 4 | 1 | codec id (section 8) |
| 5 | 1 | dictionary slot: 0 = none, otherwise a slot in the root's dictionary table |
| 6 | 2 | slot index of the key |
| 8 | 4 | stored payload length in bytes |
| 12 | 4 | raw (decoded) length in bytes |
| 16 | 4 | low 32 bits of the sequence that wrote the record |
| 20 | 4 | low 32 bits of the epoch |
| 24 | 4 | flags; must be 0 in v1 (a non-zero value makes the record corrupt) |
| 28 | 4 | CRC32C over header bytes [0, 28), then the stored payload |

The CRC covers the stored (compressed) bytes, so a corrupt record is caught before any decoder runs. Neither the
codecs nor the zstd frames carry checksums of their own (section 8).

A reader accepts a record only when all of these hold:

- the magic is right;
- the CRC matches;
- the slot index equals the slot it looked up;
- the sequence equals the index entry's sequence;
- `32 + stored length` equals the index entry's record length;
- the stored length is at most the root's maximum record bytes minus 32;
- the raw length is at most the root's maximum raw bytes;
- the codec and dictionary slot are known.

Otherwise the record is corrupt for that read (section 9.6).

### 4.6 Size limits

The limits are format fields in every root and in the store descriptor, not runtime options. A writer refuses a value
over either limit with a typed error and writes nothing for that key.

| Field | v1 value | Why |
|---|---|---|
| Maximum record bytes | 16 MiB | 16 times the largest chunk a vanilla region file can hold (255 sectors of 4 KiB). The largest cube in the test worlds is 3.7 KiB stored. |
| Maximum raw bytes | 32 MiB | Bounds every decoder's output allocation before it runs. The largest entry in the test worlds is 17 KiB raw. |

## 5. Commit and recovery

### 5.1 The commit, for one file

1. Encode each changed entry into a record (section 8). A deleted entry needs no record.
2. Build the new version of every index page that has a changed slot. A page whose last entry was deleted becomes
   absent (offset 0 in the root).
3. Allocate space for each new record and page version on its own (section 5.3): the smallest free extent that
   holds it, else the data end.
4. Write the records and pages with positional writes. Pieces that the allocation placed next to each other go out
   as one write.
5. Write the new root, with `sequence = current + 1`, into slot `sequence & 1`.
6. Force the file once (`FileChannel.force(false)`, which is `fdatasync` on Linux and covers a file size that has
   grown).
7. The commit is durable. Publish the new index to readers (section 9.5), and release the space the old versions
   held (section 5.3).

One fsync per commit is enough. Step 5 may reach the disk before step 4, so the recovery rule checks that the root's
pages and its own commit's records are on disk (section 5.2). One force took 5.2 ms (p50) for a 30-record commit,
against 9.7 ms for the two forces of the current backend. The whole commit of 30 cubes, codec 1 encoding included,
took 6.8–8.7 ms (p50) and 10–15 ms (p99) on four test worlds.

### 5.2 Recovery: choosing the root on open

1. Read both root slots. A slot is valid when its magic, version, length and CRC are right, and its group UUID, kind
   tag, axes, shift, layout, unit and region coordinates match what the store expects. A slot whose feature flags are
   not accepted (section 10) refuses the whole file: recovery never falls back from it to the other slot, which could
   silently roll back a newer root. In a 1.1 group, a data root (N ≠ 0) whose epoch lies in an aborted range is
   invalid too, and so is a root from the future (section 6.4.7, rule 6), which refuses writing instead.
2. Take the valid root with the higher sequence as the candidate.
3. Verify the candidate:
   - read every page it names, and check the page's magic, CRC (against both the root's table and the page's own
     field), page number and layout;
   - then, for every entry whose sequence equals the root's own low 32 bits (the records this commit wrote), read
     the record and check it as in section 4.5. Also check that its epoch equals the root's epoch (low 32 bits).
     Pages that this commit wrote must carry the root's epoch too.
4. If the candidate verifies, use it. Otherwise use the other valid root, after verifying it the same way.
5. If neither root verifies, the file is corrupt: refuse it with a typed error that names the file. The salvage tool
   (section 12) is the way out. Never guess.
6. A file of at most 8,192 bytes whose two slots are both invalid is an aborted creation (section 9.1). It holds no
   data, and it is set up again as a new file.
7. A writer that recovered the file, rather than knowing its durable root from its own commits, makes the chosen root
   durable before its first commit to the file. It writes the chosen root's own-commit records, the pages that commit
   wrote and the root itself again, in place and byte for byte, then forces the file once.

Step 7 is needed because "verified at open" does not mean "on disk". Verification reads the page cache. After a
process crash, the cache can still hold writes that never reached the disk. After an earlier process's failed fsync,
the kernel may have dropped dirty pages while the cache keeps showing them (section 9.2). Either way, a later
commit that freed space the chosen root does not name could, after a power loss, leave neither root whole. Writing
the same bytes again dirties them in this process, so the force makes them durable or fails. A failure is handled as
a failed commit (section 9.2). Readers, and a read-only open, skip step 7: they never write.

Verification reads at most the index (≤ 53 KiB) plus one commit's records. It runs once per file per process: the
group remembers the files it has verified, and handles reopened later (for example after the handle cache evicted
them) skip it. A failed commit clears that mark for its file (section 9.2).

After recovery picks the older root, the next commit reuses the rejected root's sequence and slot. The older root
itself is never overwritten by that commit.

A reused sequence is safe because of the epoch. A retry always runs in a later round, so it has a new epoch. The
rejected attempt may have left records in space the retry reuses, with valid CRCs, the same slot and the same
sequence. If the retry's root then reaches the disk but one of its records does not, the stale record at that offset
still fails the epoch check. Recovery then falls back to the older root, rather than returning a value that was never
committed.

### 5.3 Space: the rule that keeps the old root whole

- **Durable root.** The most recent root known to be on disk: verified at open and then made durable by step 7 of
  section 5.2, or forced by a successful commit.
- **Never overwrite what the durable root names.** A commit allocates only from space that neither the durable root
  nor the commit itself uses.
- **Free only after durable.** Space that a commit stops using (old record versions, old page versions, deleted
  entries) is released only after that commit's force has succeeded. A failed commit releases nothing.
- **Rebuilt at open.** The free map is rebuilt from the chosen root, with no free list on disk.
- **No zeroing.** Freed space is not zeroed. A stale record is told apart by its sequence, its epoch and its index
  entry.
- **Truncation.** After a durable commit, a free tail of at least 1 MiB and 25% of the file may be cut off with
  `truncate`. The next commit's force makes the new size durable, and a crash before that leaves a file that is only
  longer than it needs to be.

This rule closes the hole that design review found in a per-page "fall back to the other slot" scheme:

- Commit n + 1 writes only into space that root n does not name. So if commit n + 1 is torn, root n is still whole.
- Recovery never mixes versions page by page, so there is no merge state to make durable.

### 5.4 Guarantee

- Every entry reads back as either its last committed value or the value before it, after a crash at any point,
  including power loss. A crash, a reopen, a commit and a second crash all keep this.
- A file's commit is atomic: all of its entries move together.
- A round is atomic across files in a 1.1 group (section 6.4): after any crash, the last round is either wholly on
  disk or wholly absent, and every round before it is wholly on disk unless it was aborted, in which case it is
  wholly absent. A 1.0 group gave no ordering between files, and a 1.0 group's last round before its upgrade keeps
  whatever mix of files a crash left.
- This holds against crashes, not against media damage. A file damaged below the decided epoch falls back to its
  other root on its own, as in 1.0 (section 6.4.7, rule 7).

## 6. Group, manifest and epochs

### 6.1 Manifest

`regions.manifest` is 8 KiB: two 4 KiB slots, as in a region file. A slot is written into `sequence & 1`, then the
file is forced, and on open the valid slot with the higher sequence wins. The manifest changes rarely: when the group
is created, when a writer opens it and reserves an epoch block (section 6.2), when a block runs out, when a round is
aborted (section 6.4.4), when a writer closes it cleanly (section 6.4.5), when a dictionary is added, and when a store
is added.

| Offset | Size | Field |
|---|---|---|
| 0 | 4 | magic `OSMF` |
| 4 | 2 | format major = 1 |
| 6 | 2 | format minor: 1 (0 in a 1.0 manifest) |
| 8 | 4 | length L (≤ 4096) |
| 12 | 4 | CRC32C over [0, L) |
| 16 | 8 | manifest sequence |
| 24 | 16 | group UUID (random, version 4, made when the group is created) |
| 40 | 8 | incompat feature flags |
| 48 | 8 | read-only-compat feature flags |
| 56 | 8 | compat feature flags |
| 64 | 8 | epoch reservation: every epoch below this value may already have been used |
| 72 | 8 | decided epoch W (section 6.4; 0 in a 1.0 manifest) |
| 80 | 1 | owner format name length N (≤ 63) |
| 81 | 63 | owner format name, UTF-8, zero padded (Cubature writes `cubature:regions`; the library only stores and reports it) |
| 144 | 1 | store count S (≤ 8) |
| 145 | 1 | dictionary count D (≤ 32) |
| 146 | 2 | aborted range count A (≤ 128; 0 in a 1.0 manifest) |
| 148 | 2 | session count T (≤ 14; 0 in a 1.0 manifest) |
| 150 | 10 | reserved |
| 160 | 32 × S | store descriptors |
| 160 + 32S | 44 × D | dictionary entries, as in the root's dictionary table, with slot = 0 |
| 160 + 32S + 44D | 16 × A | aborted ranges: start epoch (u64), end epoch (u64, exclusive), sorted by start, start < end, not overlapping |
| 160 + 32S + 44D + 16A | 16 × T | writer sessions: first epoch (u64), session tag (u64, never 0), sorted by first epoch (section 6.4.1) |

L is exactly 160 + 32S + 44D + 16A + 16T, and at most 160 + 256 + 1,408 + 2,048 + 224 = 4,096 bytes.

Store descriptor:

| Size | Field |
|---|---|
| 16 | folder name, ASCII, zero padded (`cubes`, `columns`) |
| 4 | caller kind tag |
| 1 | axes |
| 1 | region shift |
| 1 | index layout id |
| 1 | unit log2 |
| 4 | maximum record bytes |
| 4 | maximum raw bytes |

Roots repeat their store's fields, so a file copied into the wrong store, the wrong group or the wrong name is
refused (section 5.2, step 1).

### 6.2 Epochs

The epoch is a u64 that grows strictly across the group's whole life, process restarts included. Every round takes
the next epoch, and every root, page and record it writes carries it.

The manifest is not rewritten for each round. When a group is opened for writing, the library reads the epoch
reservation R, writes a manifest with reservation R + 65,536 and forces it, and then hands out epochs R, R + 1, …
When the block runs out, it reserves the next block the same way. A block lasts about 4.5 hours at four rounds a
second. An epoch that a crash leaves unused is simply skipped.

### 6.3 Round

A round is the group's unit of writing:

1. **Prepare.** For every file with changes: encode, allocate, and write records, pages and root (section 5.1, steps
   1–5). Create any new files first (section 9.1).
2. **Force in parallel.** Force every file of the round at once, on the force executor the caller gave the group (the
   compression executor when it gave none). The design brief measured 16 files forced serially at 80 ms, against
   5–15 ms in parallel. The files force concurrently only as far as that executor runs tasks concurrently, so a force
   executor with a thread per task (virtual threads) forces a whole round at once, where a small compression pool
   queues the forces behind each other.
3. **Decide.** The round is committed at the moment its last force returns successfully (the commit point). If any
   file's preparation or force failed before that, the round is aborted as a whole (section 6.4.4). A 1.0 writer
   decided each file alone.
4. **Publish.** Publish every file of a committed round to readers, release their freed space, and return one result
   per file.

`commit()` returns only after step 4. A committed result means durable. There is no separate flush.

### 6.4 All-or-nothing rounds (format 1.1)

A 1.1 group makes each round atomic across its files: after any crash, every file of the round in flight is at that
round's state, or every one is at the state before it. The group is the unit, so a round is "everything one commit
writes for one dimension". The library knows nothing of cubes and columns: it is the caller's job to put records that
depend on each other into the same round.

The mechanism adds no file, no extra write and no extra fsync to a round that commits. It costs one manifest write
and fsync when a round is aborted, and one when a writer closes the group. A scan of every region file's two root slots
runs at an open after an unclean stop, and at one writer open in 14 to check the session tags (section 6.4.1).

#### 6.4.1 What a 1.1 group records

- **`GROUP_ATOMIC`**, incompat bit 0 of the manifest (section 10). It is bound to exactly this mechanism. A 1.0
  library refuses the group.
- **The decided epoch W** (manifest offset 72). Every round with an epoch below W is decided: it committed, or it lies
  in an aborted range.
- **The aborted ranges** (manifest, section 6.1): at most 128 half-open ranges [a, b) of epochs. A data root whose
  epoch lies in a range is void: recovery treats it as invalid and uses the file's other root (section 5.2).
- **Clean or not** needs no flag. A clean close writes W = R, where R is the epoch reservation (section 6.2), and a
  writer's open writes R past W. So the group was stopped uncleanly exactly when W < R.
- **In each data root** (root offsets 112 and 116): the round's file count N (u32) and the round digest. Every data
  root of a round carries the same N and digest.
- **Writer sessions.** Each writer open takes a random, non-zero 64-bit session tag, and every root it writes carries
  the tag (root offset 120; creation roots too). The manifest lists the sessions as (first epoch, tag): a session's
  first epoch is the epoch reservation R it opened at, and its roots have epochs from there up to the next session's
  first epoch. A root's epoch thus names the one session that may have written it, and a root that carries another
  tag is foreign (rule 6). A root with an epoch below the first listed session is trusted: its tag is not checked.
  The scan that started the list again checked the files the folder held at that moment, and no others, so a file put
  into the folder later with such a root, for example from a copy of the group that diverged before the list started
  again, is not refused (rule 6 states this limit).
- **The session list** holds at most 14 sessions, what is left of the slot beside full tables. A writer open appends
  its own session. When the list is full, the writer open scans every root slot and checks every root's tag, and then
  the list starts again with the new session alone. Any scan that checked every root (an unclean open's, or a
  compaction's at open) starts it again the same way. So at most one writer open in 14 pays a scan for the tags.

A creation root (section 9.1) and every root a 1.0 writer made carry N = 0. They are never data roots: the scan does
not count them, and aborted ranges do not apply to them. A creation root holds no entries, so whether it survives an
aborted round makes no difference to any read.

#### 6.4.2 The round digest

The digest is the CRC32C of the round's files, sorted, each as 13 bytes:

| Size | Field |
|---|---|
| 1 | store index: the store's position in the manifest's store list (section 6.1) |
| 4 | region x (signed) |
| 4 | region y (signed; 0 when axes = 2) |
| 4 | region z (signed) |

They are sorted by store index, then x, then y, then z. The digest lets the scan tell the round's own files from a
file that carries the same epoch and count but belongs to another copy of the group.

A round of more than 65,535 files is refused before anything is written. N is a u32 in the root; the limit is this
library's, so that a round's bookkeeping stays small.

#### 6.4.3 The commit and the commit point

1. **Checks before anything is written.** The round is refused, with nothing written and no epoch taken, when any of
   these holds; every file of the round fails with the reason:
   - an earlier abort's note is not yet durable and cannot be written now (section 6.4.4);
   - a file of the round is dead or refused for the process (section 9.2); `StorageGroup.deadFiles()` names them
     before a round, so that the caller can leave them out, or revive them (section 9.2, step 6);
   - the round has more than 65,535 files;
   - the group refused writing (section 6.4.7, rule 6).
2. **Encode** every value. If any value is refused by the size limits (section 4.6), the round writes nothing, and
   returns every refused value with every file failed, so that the caller can leave out what depends on them.
3. **Ready and create** the files (section 6.3 step 1, and section 9.1).
4. **Prepare** every file as in section 5.1, steps 1–5, with N and the digest in its new root.
5. **Force** every file in parallel, on the force executor.
6. **The commit point.** The round is committed at the moment its last force returns successfully. From then on it is
   never aborted. Publish every file and release the space its old versions held (section 5.3).

An `Error` that escapes the round after the commit point fails the files not yet published, as in section 9.2,
step 5. Each recovers before its next commit, finds its new root and adopts it, which agrees with "committed". Readers
of a file not yet published keep its old snapshot until then.

A failure before the commit point aborts the round (section 6.4.4). The space rule of section 5.3 needs no change:
the old versions are released only at the commit point, so until then every file's previous root stays whole.

#### 6.4.4 Aborting a round

A round fails as a whole when any file's readying, creation, preparation or force fails, or when an `Error` escapes
before the commit point.

1. Publish nothing. Every file the round prepared is failed as in section 9.2 (its own failure counts towards its
   three, unless it was for lack of space; the others' do not), and recovers before its next commit. Every file of
   the round returns failed: the file that failed with its own cause, the others with `RoundAbortedException`. The
   caller keeps every entry.
2. If no file's preparation had started, no data root of this epoch exists: the epoch is simply skipped, and nothing
   more is written.
3. Otherwise, write the **range note**: add [E, E + 1) for the round's epoch E to the aborted ranges (merging it with
   a range that ends at E), write the manifest and force it. This runs on the force executor, never on the committing
   thread, which an interrupt may have hit. One manifest write and fsync, on the failure path only.
4. If the note cannot be written (for example, btrfs has no space for the copy-on-write of the manifest slot), the
   group is **abort pending**. The range applies in memory at once, so recovery in this process already skips the
   round's roots. Reads go on from the published snapshots.
5. While an abort is pending, each round first writes the note again, and writes nothing else until it is durable.
   So the group recovers by itself once space is freed, as 1.0 does (section 9.2). Any manifest write (an epoch
   block's renewal, a clean close) carries the pending range too.
6. While an abort is pending, no later round can reach its commit point. So a crash leaves the pending round as the
   last data round, and the open after it decides that round (section 6.4.6).

Zeroing a void root is never needed for correctness: the range note, once durable, is what voids it. A file's next
commit writes into the slot of its void root (its recovery chose the other root, and a commit writes the slot that
does not hold the chosen root), and the library drops a range once every file that held a root in it has committed
again since (section 6.4.8).

#### 6.4.5 Clean close

`close()` waits for the round in flight, and then writes the manifest with W = R = the next unused epoch, the ranges
that are still needed, and forces it: one manifest write and fsync per group. The write runs on the force executor;
if that executor refuses it (it was shut down), the write runs on the calling thread. If the write fails, the group
stays unclean, the counter `closeFailures` counts it, and the next open scans it. A close while an abort is pending carries the pending range, as every
manifest write does (section 6.4.4).

#### 6.4.6 Opening

- **A 1.0 group** (`GROUP_ATOMIC` clear) opened for writing is upgraded in place (section 6.4.9).
- **After a clean close** (W = R), there is nothing to decide. Recovery stays lazy and per file (section 5.2), with two
  additions: a data root in an aborted range is invalid, and a root from the future refuses writing (rule 6).
- **After an unclean stop** (W < R), the open decides the last round before it writes anything:

  1. **Scan.** List every store folder of the manifest (a folder that does not exist is empty; one that cannot be
     listed refuses the open). Read both root slots of every region file whole (8 KiB), and validate each slot as
     section 5.2 step 1 does: magic, version, length, CRC over the root's full length, and the fixed fields. The reads
     run on the force executor, at most 64 files in flight.
  2. **Choose the round.** Keep the data roots (N ≠ 0) with an epoch in [W, R) that lie in no aborted range.
     E_last is the highest such epoch. If there is none, nothing is undecided: go to step 6 with no range to add.
  3. **Count.** Every file with a valid data root at E_last must carry the same N and digest; a mismatch means
     the files come from different moments, and refuses writing (rule 5). Verify each such file as section 5.2 step 3
     does; k is how many verify.
  4. **k = N, and the digest of the files found equals the round digest: committed.** Make it durable first (rule 4):
     rewrite each of those files' chosen root, the pages it names that its own commit wrote, and their records, in
     place and byte for byte, and force the files in one parallel batch. The writer then knows each file's durable
     root, so its first commit costs no recovery force.
  5. **Otherwise (k < N, or the digest differs): aborted**, if rule 5 proves the rollback safe. Add the range
     [E_last, R) to the aborted ranges. If rule 5 fails, write nothing, and refuse (section 6.4.7).
  6. **Make what the scan saw durable**, then **write the open's manifest** (the epoch reservation it makes anyway,
     section 6.2) with W = R, the ranges, the new session list, and the new reservation, and force it. Only now does W
     pass E_last.

  The manifest write drops every range the scan found no root in. What the scan read may be only in the page cache: an
  earlier process can have stopped before its force, or seen its force fail while the cache kept showing the bytes.
  So before the manifest write, the open writes the root slots it relied on again, byte for byte as it read them, and
  forces those files in one parallel batch: every file that holds a root in a range, every file with a void mark in
  a range (section 6.4.8), and, unless the verdict is committed (step 4 makes those durable itself), E_last's files.
  A rewrite is needed, not a plain force: after a failed fsync, the cache can show bytes as clean that never reached
  the disk. This is not recovery: a slot with neither a valid root nor a void mark is left alone. If any of these
  files fails, no range is dropped. When more than 64 ranges are listed, the open then compacts (section 6.4.8).

  A read-only open makes the same decision in memory and writes nothing: a committed round is read as it is, an
  aborted one through an in-memory range, and a round whose rollback is not provably safe is read file by file, as in
  1.0.

- **The scan's cost.** What a server pays is the first open in a fresh JVM. Measured with `ScanBench` on btrfs on an
  NVMe drive, a read-only open of an unclean 11,000-file group (the scan and the decision) took 0.30–0.42 s in a fresh
  JVM with the file data out of the page cache, 64 reads in flight on virtual threads, at a host load of 10–16, and
  0.30–0.71 s at load 22–28. Opens repeated in one JVM are faster (0.07–0.27 s) only because the JIT and the file
  system's metadata are warm. A hard disk is estimated at tens of seconds; that is not measured. A writer open then
  verifies E_last's files and forces them (committed), or reads them in full (aborted), and rewrites and forces the
  files listed under step 6.

Lazy per-file checks could not decide the last round soundly once later rounds overwrite the evidence, which is why
the scan runs once, before any write.

#### 6.4.7 The rules

These rules hold for every 1.1 writer. Each was found necessary by the design review.

1. **The commit point.** A round is committed when its last force returns successfully, and is never aborted after
   that (section 6.4.3).
2. **The abort is a durable note, not erased data.** A void root is void because its epoch is in a durable range,
   never because its slot was zeroed (section 6.4.4).
3. **The abort is resumable, and runs on the force executor** (section 6.4.4, steps 3–5).
4. **A verdict is durable before it counts.** The scan reads the page cache, which after a process crash can show
   writes the disk never got. A committed verdict rewrites and forces the round's files before W passes the round
   (section 6.4.6, step 4). An aborted verdict depends only on the range, which the same manifest write that moves W
   makes durable.
5. **No rollback without proof that it is safe.** Before an aborted verdict, every file whose newest root is at E_last
   and verifies must have an other root that is whole: the root is valid, and every page and every record it names
   (not only its own commit's) lies within the file and passes its CRC and header checks (section 4.5). A file of a
   committed round may already have released and truncated the space its older root named, and a rollback would leave
   it with no root at all: this happens when another file of the round is damaged and so fails to verify. The check
   reads at most the round's files in full.
6. **A foreign root refuses writing.** A valid root in a file this process has not written is foreign when its epoch
   is at or above the R the manifest held when the group was opened (a root from the future), or when it carries
   another tag than the session the manifest lists for its epoch (section 6.4.1). Either means that the manifest is
   older than the files, or the files come from another copy: a manifest restored alone, or a folder copied from
   another moment. The tag catches what the epoch cannot once a later session has taken epochs past the foreign
   ones: its roots reuse those epoch numbers, but never the tag, as long as the manifest still lists that session. The scan finds a foreign root at an unclean open and
   at a full session list; lazy recovery finds it after a clean open, when the file is first read or readied. The
   writer open is then refused with `ForeignEpochException`, which names the file, or, when it is found later, the
   group refuses every later round with it. Reads go on, file by file. Recovery checks this rule before the aborted
   ranges, so a range of this group never voids a foreign root silently. The counter `foreignRefusals` counts each
   refusal. There is no override: new rounds would build on roots that this manifest never issued.

   Two cases are not caught. First, a manifest copied during a session and restored after the same session wrote a
   later range note. That session's roots carry the tag the copy lists, with epochs below its R, so the copy accepts
   them, and the round the note voided can read again. Second, once the session list starts again (at most 14 sessions,
   section 6.4.1), roots with an epoch below its first session are trusted. A file put into the folder afterwards from
   a copy of the group that diverged before then carries an epoch below R and below the first listed session, so
   neither its epoch nor its tag is checked: it is not refused, its values read, and the next round builds on it.
   Before the list starts again, the same file is refused. Restoring a manifest alone and mixing the files of two
   copies are not supported; the epochs and tags catch them only within these limits.
7. **Below W, damage is per file.** Once a round is decided, a damaged file falls back to its other root as in 1.0
   (section 9.6). A round is all-or-nothing against crashes, not against media damage.

At most one round can be undecided at a crash: rounds are serial, and a round cannot reach its commit point while an
earlier abort is pending. Every round below E_last in [W, R), outside the ranges, committed.

**When rollback is not provably safe** (rule 5 fails, or the files at E_last disagree on N or digest), the writer
open writes nothing and throws `UnsafeRecoveryException`, which names each file and the reason. The group is not
open; the caller can open it read-only, which reads it file by file. One explicit switch, `StorageConfig.Builder.recoverPerFile(epoch)`, given the refused epoch that
`UnsafeRecoveryException.epoch()` reports, accepts per-file recovery for that round alone: every file at E_last that
verifies keeps its root (rewritten and forced, as a committed verdict), every other file uses its other root, and W
passes the round with no range added. The switch applies to that epoch only, so a configuration left in place does
not accept a later refusal. The counter `refusedRollbacks` counts each refusal, accepted or not.

#### 6.4.8 Bounding the aborted ranges

- The library tracks, for each range, the files that held a root in it: the files an abort prepared, or the files a
  scan found. A file's next durable commit overwrites its void root, and removes it from the set. A range whose set
  is empty is dropped at the next manifest write.
- A range kept from an earlier session that no scan has seen has no known set, and stays until a scan.
- When the list is full, or when a writer opens a group with more than 64 ranges, the library **compacts**: it scans
  the group, overwrites the first sector of every void root of the durable ranges with a **void mark**, forces those
  files, and then drops those ranges in the next manifest write. Overwriting is safe because the ranges are already
  durable: a mark that does not reach the disk leaves a root the range still voids. It never touches a file's chosen
  root, which is in the other slot.
- A void mark is 512 bytes: the magic `OSVD` (u32), a CRC32C (u32) over the first 16 bytes with its own field read as
  zero, the void root's epoch (u64), then zeros. It is not a root. It makes a mark that only the page cache holds
  visible to a later scan: a process can stop after writing marks and before forcing them, or see the force fail
  while the cache keeps showing the marks. A scan that then saw an empty slot would drop the range, and a power loss
  would bring the void root back. A slot with a mark of an epoch in a range in force is instead written again and
  forced before any range is dropped (section 6.4.6, step 6). A mark outside every range is ignored: its range was
  dropped only after the mark was durable.
- What the scan read may be only in the page cache, so a compaction also writes again, as it read them, the root slots
  of every file that may hold a root in a durable range (the known holders the scan still saw, or every file with a
  root in a range when the holders are not known) and of every file with a void mark in a range, and forces them with
  the marked files. A range stays while a file that may hide a root in it failed this.
- A compaction that fails, or that keeps a range because a file failed it, counts in the counter
  `compactionFailures`. At a writer open the open goes on with the ranges kept, and a later compaction drops them; in
  a session, a compaction that fails leaves the note it made room for pending (section 6.4.4).

#### 6.4.9 Upgrading a 1.0 group

A writer open of a 1.0 group runs 1.0's recovery as before (lazy and per file), and then writes the manifest it writes
anyway, with `GROUP_ATOMIC` set, W = R and no ranges. Every 1.0 root (N = 0) is then decided. A crash before that
write leaves a 1.0 group. Afterwards, 1.0 libraries refuse the group: by the incompat bit, or, while ranges are
listed, by the manifest's length, which they do not expect. No data moves, and read-only opens never upgrade. Records
that a 1.0 crash already left mismatched stay as they are.

#### 6.4.10 Costs

| Path | Cost |
|---|---|
| A round that commits | none: N and the digest cost one CRC32C over 13 bytes a file |
| An aborted round | one manifest write and fsync; each prepared file pays one recovery force (section 5.2 step 7) on its next commit; the caller's retry encodes every value again |
| A clean close | one manifest write and fsync per group |
| An unclean open | the scan, then verifying E_last's files and forcing them (committed) or reading them in full (aborted); rewriting and forcing the files that hold a root or a void mark in a range, and E_last's files when aborted; then the open's manifest write as before |
| A writer open with a full session list (one open in 14) | the scan, and the session list starts again |
| The read path | unchanged |

## 7. Dictionaries

- **Format.** A dictionary is a standard zstd dictionary: magic `0xEC30A437`, dictionary id, entropy tables, then
  content. One dictionary serves both codecs:
  - codec 2 uses it whole;
  - codec 1 uses its last `min(32768, length)` bytes as the deflate preset.
- **Identity** is the SHA-256 of the bytes. A dictionary is never changed: a retrained dictionary is a new
  dictionary, with a new hash, a new id and a new slot.
- **Id.** A zstd dictionary id is in the private range 32,768 … 2³¹ − 1 (RFC 8878, section 3.1.1.1.3, reserves ids up to
  32,767 and from 2³¹ up for registered dictionaries). Our training tool derives it as
  `32768 + (first four bytes, little-endian, of the SHA-256 of the dictionary with its id field zeroed) mod (2³¹ − 32768)`.
  A group refuses to add a dictionary whose id equals the id of a different dictionary it already has.
- **Validity.** A group refuses to add a dictionary that does not parse as a standard zstd dictionary, whatever
  decoder its configuration has, before it writes or lists the dictionary. A dictionary the group already lists that
  the codec 2 decoder cannot use does not stop the group from opening: each codec 2 record against it reads as corrupt
  with the reason `DECODE_FAILED`, and its codec 1 records read as usual.
- **Location.** The bytes are stored once per group, in `region-dicts/<sha256>.dict`. They are written, forced, and
  their folder fsynced before the manifest names them, and the manifest names a dictionary before any root uses it.
- **Source and repair.** Cubature's jar carries its default dictionaries as resources, each with its SHA-256. A
  missing or damaged group copy whose hash matches a jar copy is rewritten from the jar.
- **Missing dictionary.** A root may name only dictionaries the manifest lists, so checking the manifest's list at
  group open covers every file. When a listed dictionary is missing and cannot be repaired, the group refuses to
  open, before any write, with a typed error that names the hash. A file over 16 MiB is treated as damaged before any
  of it is read. A root that names a dictionary the manifest does
  not list fails root validation.
- **Per-file table.** A file's root lists the dictionaries its records use, as (slot, kind, length, id, hash). Slots
  are file-local: they are given out in order of first use and never reused in that file. A record names its
  dictionary by slot.
- **Defaults.** v1 ships one default dictionary per store kind: 32 KiB for cubes and 16 KiB for columns. They are
  trained by a tool that never ships, on regenerated test worlds of several seeds and generators, with modded
  content included.

## 8. Codecs

| Id | Codec | Payload |
|---|---|---|
| 0 | Stored | The raw bytes. Stored length equals raw length. |
| 1 | Raw deflate (RFC 1951, no zlib or gzip wrapper) | With dictionary slot ≠ 0, compressed against the preset described in section 7. |
| 2 | zstd frame (RFC 8878) | One frame in the profile below. |

- **Reading.** Every build decodes all three codecs with no native code of its own. Codec 1 uses the JDK's
  `Inflater`. Codec 2 uses our pure-Java decoder, with no `sun.misc.Unsafe`.
- **Writing.** v1 writes codec 1 at level 6 with the store's default dictionary. A configuration may opt into codec 2,
  written by our pure-Java encoder; the default switches to codec 2 only when that encoder matches deflate plus
  dictionary on size and CPU across several worlds. The writer decode-checks every codec 2 record with our decoder
  before committing it (and with the group's own decoder too, when it is another), and falls back to codec 1 (then
  0) when the encoder fails, the check fails, or the frame is not smaller than the raw bytes. The group counts those
  outcomes (section 11.1). A record whose codec 1 output is not smaller than its raw bytes is written as codec 0.
- **Codec 1 detail.** With a dictionary, both sides set the preset before any input:
  - the encoder uses `Deflater(level, true)`, then `setDictionary`;
  - the decoder calls `setDictionary` right after `Inflater(true)` or `reset()`.

  Raw deflate never asks for a dictionary through `needsDictionary`, so a decoder that waits for that signal fails
  with "invalid distance too far back".

  A record decodes only when the inflater finishes on exactly the stored bytes and yields exactly the raw length.
- **zstd frame profile for codec 2.** A writer emits exactly this:
  - one frame (magic `0xFD2FB528`), with nothing after it and no skippable frames;
  - `Single_Segment_flag` = 1, and a `Frame_Content_Size` equal to the record's raw length;
  - `Content_Checksum_flag` = 0, because the record CRC already covers the stored bytes;
  - with a dictionary: a 4-byte `Dictionary_ID` field equal to the dictionary's id; without one: no dictionary id.

  A reader accepts these frames:
  - `Single_Segment_flag` = 0 only with a window no larger than the root's maximum raw bytes;
  - block types raw, RLE and compressed.

  A reader refuses:
  - a content checksum;
  - a missing content size, or one that differs from the record's raw length;
  - a dictionary id that differs from the slot's dictionary;
  - any output past the raw length;
  - any bytes left after the frame.

  This profile was checked against frames from libzstd 1.6.0, decoding 1,000 of them with Python 3.14's
  `compression.zstd`.

Measured for one cube on one core, across four test worlds:

| Codec | Size | Compress | Decompress |
|---|---|---|---|
| Codec 1 at level 6, with a 32 KiB dictionary trained on other worlds | 177–305 B | 54–77 µs | 4.0–6.0 µs (JDK zlib) |
| zstd level 7 with a 64 KiB dictionary trained on other worlds (libzstd) | 162–287 B | 13–23 µs | 1.2–2.2 µs |
| Today's gzip, 512-byte sectors | 564 B stored, 827 B a cube on disk on a default test world | | |

With Cubature's shipped dictionaries, across seven worlds, the writer's codec 2 at level 5 (our encoder, with its
decode check and the small-frame rule of section 11.1) stores a cube in 116–279 B, 165–345 B on disk (codec 1:
122–289 B, 171–357 B), and takes 28–37 µs to encode and 1.6–3.3 µs to decode (codec 1: 48–74 µs and 3.5–5.9 µs).
Columns compare the same way.

## 9. Behaviour policies

### 9.1 Creating files and directory fsync

A new file is only durable once its directory entry is, and on POSIX only an fsync of the parent directory makes it
so. The library therefore follows these rules:

- **Folders.** A new folder (`cubes/`, `columns/`, `region-dicts/`) is followed by an fsync of its parent before
  anything inside it is relied on.
- **Region files.** A new region file is created with `CREATE_NEW`. Its 8 KiB of root slots is written, slot 1
  holding root sequence 1 with no pages, and the file is forced. Then its folder is fsynced. Only after that does a
  data commit (sequence 2) start in it. In a round, every new file is set up first, the forces run in parallel, and
  each folder is fsynced once.
- **Manifest and dictionaries.** The manifest and each dictionary file follow the same rule: write, force, fsync the
  folder.
- **Order at group creation.** The manifest is made durable before any other folder of the group exists. So a
  manifest that is missing, empty or has no valid slot, with neither `region-dicts/` nor a store folder beside it, is
  an aborted creation (or no group yet), and is set up again. A manifest that is missing, empty or has no valid slot
  next to any of those folders is corrupt, and the group is refused: a writer never starts a new group over data.
- **A manifest read at open.** A writer that reads an existing manifest writes the slot it chose again, byte for byte,
  forces it and fsyncs the group folder, before it creates any folder or file, a dictionary repaired from a supplied
  copy included. The slot it read may be only in the
  page cache (an earlier process stopped before its force or its folder fsync, or saw that force fail), and a folder
  made next to a manifest that a power loss then takes away would leave a group that is refused.
- **Once per writer process.** A writer that opens a group fsyncs the group folder and each store folder once, before
  its first commit. An earlier process may have created files and stopped before it fsynced their folder, and a
  file whose root this process verified must not lose its directory entry to a later power loss.
- **Aborted creation.** A region file of at most 8,192 bytes whose two slots are invalid holds no data: its creation
  stopped before its first force finished. It is set up again as a new file (section 5.2, step 6).
- **Cost.** Measured: 4.5 ms to create and force a file and 5.2 ms to fsync its folder. New files are rare
  (one per region).
- **Windows.** Java cannot open a directory there, so the folder fsync is skipped, and NTFS's metadata journal is
  relied on. This is not qualified (section 13).

### 9.2 Failed write or fsync

On Linux, after a failed fsync the kernel may drop the dirty pages and report success on the next fsync, without
the data. A failed commit is therefore never retried by forcing again:

1. A failed write, force or directory fsync fails that file's commit with a typed error. The caller keeps every
   entry of that commit: the library never drops caller data, and Cubature's pending queue retains it.
2. The library closes that file's writer and reader channels and forgets its allocator and its "verified" mark.
   Readers keep the published index snapshot, which is the file's durable root (step 4 relies on it), and reopen the
   reader channel as needed.
3. The next commit to that file belongs to a later round, with a new epoch. It reopens the file and runs the full
   recovery of section 5.2, including step 7. It then writes the entries again, in full, into new allocations. If
   recovery finds that the failed commit's root verifies, that root is adopted, and the retry simply commits the same
   values again. Adopting it is safe only because step 7 rewrites its records, pages and root and forces them first:
   the root may verify from a page cache whose pages the failed fsync dropped from the disk. Readers see the adopted
   root only once that force has succeeded (section 9.5).
4. After three failures in a row on one file, the file is **dead** for the process, until it is revived (step 6):
   - commits to it fail at once;
   - reads keep working from its durable root while the reader channel works.

   Cubature decides what to tell the player. Interrupts do not count towards the three (section 9.3), and neither do
   refusals: a task that the group's executor refuses (it throws from `execute`) fails its file for that round with a
   refusal error. A round that starts while either executor is shut down fails every file at once with that error and
   writes nothing. Nor does a failure for lack of space that the library recognises (below).
5. An `Error` (for example out of memory) that escapes a round fails every file of the round that was not yet
   published, without counting towards the three, and is rethrown. An `Error` from the executor itself (a thread that
   could not be made) leaves the round only after the tasks already handed to it have finished. A file whose force succeeded but whose commit was
   never published therefore recovers before its next commit, rather than reusing that commit's sequence and slot.
   Before the commit point, the `Error` also aborts the round (section 6.4.4).
6. **Reviving.** `StorageGroup.reviveFiles(paths)` takes dead files back. It waits for the commit permit, as a round
   does, so it never changes a file during a round, and it writes and forces nothing. A revived file is left exactly
   as a failure leaves it (step 2): no writer, no allocator, not ready. So its next commit runs the full recovery of
   section 5.2, step 7 included, as after any failed commit, and the file keeps what this process knows of it: its
   durable root, that this process wrote it (rule 6 must not take its own roots of this session for roots from the
   future), and the aborted ranges that list it. A revived file is on **probation**: one more failure that counts,
   before a commit succeeds, makes it dead again; a commit ends the probation. A file that recovery refused (it is
   corrupt) is not revived: that is the salvage tool's work (section 12).

   Reviving is explicit, not automatic after a backoff. The library starts no threads and keeps no clock, and only
   the caller knows when the cause has gone (it may wait for free space, or for an administrator). The probation
   bounds what a revive of a file that is really broken costs: at most one aborted round each time.

**Lack of space.** A failure for lack of space is a state of the file system, not of the file: every file of the
group fails until space is freed. So a write, force, creation or folder sync of a region file that fails for lack of
space fails its round as any failure does (in a 1.1 group the round aborts, and the caller keeps every entry), but
does not count towards the three. Only those operations can lack space: a read that fails (recovery's, for example)
is a failure of the medium, however full the disk, and counts, so a damaged file on a nearly full disk still dies.
The file's result carries `OutOfSpaceException`, whose cause is the system's failure. The round's other files carry
`RoundAbortedException`, whose cause is a failure for lack of space when any file of the round had one (the failure
the caller can wait out), and otherwise the first file's failure; a caller that needs every reason reads each file's
own result. A manifest write that a round needs and that fails for lack of space carries an `OutOfSpaceException`
that names the manifest: as every file's cause when it was a new epoch block, and as the cause of
`RoundRefusedException` while an aborted round's note is pending (section 6.4.4). The counter `outOfSpaceFailures`
counts each of these failures. The library knows which operation a failure came from by the exception's identity, so
an I/O seam should throw a fresh exception for each failure; one that throws a cached instance again gets it judged by
the last operation that threw it.

Java gives a failed write neither an errno nor an exception type of its own, only the system's text, so the library
recognises lack of space from what Java does give, in this order:

1. **The JVM's own text for ENOSPC.** The library learns it once per process, on the first failure, by a write to
   `/dev/full`, which fails with ENOSPC by definition. The text is in whatever language the JVM gives its messages, so
   ENOSPC is recognised in any language where `/dev/full` exists (Linux). btrfs reports a lack of room for metadata
   as ENOSPC too, so this covers it whatever the free space shows. The lesson is kept only when it looks like ENOSPC.
   `/dev/full` must be the character device 1:7, and the text is checked against three controls, the JVM's own texts
   for ENOTDIR (opening `/dev/full/x`), EISDIR (opening `/dev` for writing) and ENAMETOOLONG (opening a 300-character
   name in `/dev`). Each control must give a text of its own. Exactly this is guaranteed:
   - When the controls are English, only English ENOSPC is learned: a `/dev/full` that fails with any other errno
     teaches nothing.
   - When the controls are in another language, the lesson is learned unless it is one of the controls' texts or one
     of the English texts of item 2. So a `/dev/full` that fails with ENOTDIR, EISDIR or ENAMETOOLONG teaches
     nothing, but one emulated to fail with yet another errno (EIO, say) would teach that errno's text: Java cannot
     raise every errno on purpose to compare. That errno would then count as lack of space on writes, forces,
     creations and folder syncs, never on reads.
   - When some controls are English and some are not, or one could not be made, nothing is learned.

   When nothing is learned, the built-in texts and the usable space remain. The write runs with the thread's
   interrupt status cleared (and set again after). A lesson that an interrupt or a close still cut short is not
   kept, and a later failure tries again, three attempts in all; after that, or once the lesson has settled either
   way, it is not asked again in the process.
2. **The English texts** of ENOSPC and EDQUOT (glibc and macOS: "No space left on device", "Disk quota exceeded",
   "Disc quota exceeded") and Windows' `ERROR_DISK_FULL` and `ERROR_HANDLE_DISK_FULL` ("There is not enough space on
   the disk", "The disk is full"). For a `FileSystemException` only its reason is read, never the file name in its
   message.
3. **The usable space**, from the I/O seam (`StorageIo.usableSpace`, which the default seam answers with
   `FileStore.getUsableSpace`): when the file's file system has less than 64 MiB usable, a failed write, force,
   creation or folder sync counts as lack of space, whatever its text. It is asked only when the text does not
   decide, at most once a second for each folder (the group keeps the last 16 folders' figures), and
   `OutOfSpaceException.usableBytes()` reports it. On Windows this figure is the bytes available to the caller,
   which honours the user's disk quota by the API's definition; that is not tested.

The library's own typed errors (a refused recovery, for example), interrupts and unchecked exceptions are never lack
of space. All of this runs only after a failure: a commit that succeeds costs nothing more.

What stays heuristic:

- **EDQUOT in another language** on a file system whose usable space shows room (a Linux user or project quota, a
  btrfs qgroup limit), and Windows' messages in another language when the usable space shows room, are not
  recognised. Each such failure counts, so the file dies after three, and the caller revives it once there is room.
- **The other way round**, an unrelated failure of a write, force, creation or folder sync on a file system with less
  than 64 MiB usable counts as lack of space. The file then stays writable, and every round that names it fails until
  space is freed. A failed read never counts as lack of space, so a medium that cannot be read still kills its file.
- `/dev/full` may be missing (a container without it, macOS). Then only the English texts and the usable space
  remain.
- **A `/dev/full` that lies.** In a JVM whose messages are not English, a 1:7 device emulated to fail with an errno
  other than ENOSPC and the three controls would teach that errno's text (item 1), and that errno's write-side
  failures would then never kill a file.

In a 1.1 group, these steps apply to the file whose operation failed, and its failure aborts the whole round
(section 6.4.4): the other files of the round return failed with `RoundAbortedException`, and a later round writes
them again. A dead file (step 4), or a file recovery refused (section 5.2), would abort every round it is in, so a
round that names one is refused before anything is written. `StorageGroup.deadFiles()` names them, so that the caller
can leave them, and what depends on them, out of its rounds, and revive a dead one (step 6) once its cause has gone.

### 9.3 Interrupts

An interrupt during a `FileChannel` operation closes the channel for every thread that uses it.

- **Channels.** Each open file has one writer channel, used only inside a commit, and one read-only channel shared by
  readers through positional reads.
- **The interrupted reader.** It gets a typed interrupted error, and its interrupt status stays set.
- **Other readers.** A reader that finds the channel closed under it (`AsynchronousCloseException`,
  `ClosedChannelException`, or a close by the open-file budget of section 11.1) reopens the reader channel and
  retries. One reopen happens per closed channel, through a generation counter. A read follows up to 64 closes; past
  that it fails with a typed error.
- **The writer channel.** A writer channel closed by an interrupt fails that commit, which then follows section 9.2,
  except that an interrupt does not count towards the three failures that fail a file.
- **The committing thread.** A round whose thread is already interrupted when it commits fails every file at once
  with a typed interrupted error, and writes nothing. The interrupt status stays set.
- **During a round.** The committing thread waits for the round's tasks without being interruptible. With the default
  executor the tasks run on the committing thread, so an interrupt that arrives mid-round fails the file whose
  operation it reaches. With an executor of other threads (a pool, or a separate force executor, section 6.3) an
  interrupt of the committing thread reaches no task: the round goes on, and the interrupt status is set again when
  `commit()` returns.
- **In a 1.1 group** a file that an interrupt fails aborts the round (section 6.4.4). The range note runs on the force
  executor; if that executor runs tasks on the calling thread, the note clears the interrupt status for its write and
  sets it again afterwards.
- **The executors' threads.** An interrupt of a thread that runs one of the round's tasks (for example a pool's
  `shutdownNow()`) closes that file's writer channel only. That file fails for the round, without counting, and the
  round's other files go on. A `shutdownNow()` also drops the tasks still queued, and the round then waits for them
  for ever, so the caller must stop its rounds before it shuts an executor down.
- **The manifest.** An interrupt during a manifest write (an epoch reservation) closes the manifest channel. The next
  manifest write reopens it and writes the whole slot again (section 9.2). The process lock is not on the manifest,
  so it survives (section 9.4).
- **The library itself.** It never interrupts a thread. Cubature must stop cancelling storage work by interrupt.

### 9.4 Exclusive commit guard and process lock

- **Commit guard.** One round at a time may write to a group. The guard is a permit, not a lock tied to a thread: a
  round may be prepared on one thread, forced on executor threads and published on a third. A second `round()` waits
  for the permit, or fails at once in its `try` form.
- **Readers.** They never take the guard.
- **Process lock.** A group opened for writing holds an exclusive `FileChannel` lock on `regions.lock` until it is
  closed, creating the empty file if needed. A group opened read-only (tools) takes a shared lock on it when the file
  exists. A second writer process is refused, on top of Minecraft's own `session.lock`.
- **Why its own file.** These are POSIX record locks: closing any channel on a file drops every lock the process holds
  on it. So nothing else ever opens `regions.lock`. In particular, an interrupt that closes the manifest channel
  cannot release the lock.
- **In one process.** For the same reason, a second open of the group in the same process never opens the lock file:
  the library keeps its open groups by folder, refuses a second writer, or a reader next to a writer, with the same
  typed error, and lets read-only opens of one folder share one channel and its shared lock. A folder is known by its
  real path (symlinks resolved), whatever I/O seam opens it; only a folder that does not exist in its path's file
  system (a seam with its own name space) is known by seam and path. When the lock file is reached under a name the
  library cannot match (a hard link, a bind mount) and the lock is refused, the channel stays open, rather than
  dropping this process's lock, until the process holds no group.

### 9.5 Reads

Reads take no lock:

1. Read the file's published index snapshot (immutable, swapped in with a release store after each durable commit).
2. Read the record with one positional read of its exact length.
3. Check it (section 4.5), then decode it with the limits from its header.
4. On a check failure, read the snapshot again. If it changed, a concurrent commit could explain the failure (the
   space was released and reused): retry with the new one. A read retries up to 1,000 times, which only a pathological
   stream of commits reaches, and then fails with a typed error. If the snapshot did not change, the record is
   corrupt (section 9.6).

**Readers never see a value that is not durable.** A snapshot is published only after the force that makes its root
durable: a commit's own force, or the force of recovery step 7 (section 5.2) when a writer recovers a file. Until
step 7 has succeeded, readers keep the previous snapshot, so a root that a failed fsync left only in the page cache is
never shown and then taken back by a power loss.

One case is weaker. A process that opens a group after a crash reads each file's root from the page cache, before
any step 7 of its own. If the crash was a process kill and the machine then loses power before the new process
commits to that file, a value it read can be one that never reached the disk, and it comes back as the value before
it. The guarantee of section 5.4 (the last committed value or the one before it) still holds.

In a 1.1 group this case is gone after an unclean stop: the open decides the last round and makes a committed verdict
durable before any reader runs (section 6.4.6), and every root of an earlier round was forced by its own commit.

### 9.6 Corruption

A record that fails its check with a current snapshot is reported as corrupt for that key, with a typed result that
names the file, the slot and the reason. The read never returns bytes in that case, and it never falls back to an
older version on its own. A file that fails recovery is refused as a whole (section 5.2). Both results are counted,
and Cubature decides how to surface them.

## 10. Feature flags and versions

- **Incompat.** A reader refuses to open anything that has an incompat bit it does not know.
- **Read-only-compat.** An unknown bit lets a reader open the group or file read-only. A writer refuses it.
- **Refusal is whole.** A region file whose newer or older root carries a flag the reader refuses is refused as a
  whole. Recovery does not treat that slot as invalid and fall back to the other one (section 5.2, step 1).
- **Compat.** An unknown bit is ignored.
- **Where the flags live.** The manifest's flags apply to the group, a root's to its file.

| Bit | Field | Name | Meaning |
|---|---|---|---|
| 0 | incompat (manifest) | `GROUP_ATOMIC` | All-or-nothing rounds (section 6.4): W, the aborted ranges, and N and the digest in roots. Set by every 1.1 writer. |

No other bit is defined, and every other flag field is written as 0.

The minor version (1 in this format) is informational: readers do not check it, and a root or manifest that is
rewritten in place keeps the bytes it had.

The format major version changes only for a layout that a v1 reader cannot be taught to refuse through a flag. A
reader refuses a major version it does not know.

## 11. API contract (summary)

The library is pure Java, depends on nothing but the JDK, and starts no threads of its own. The caller gives it
executors for compression and parallel forces (`StorageConfig.Builder.executor` and `forceExecutor`).

- `StorageGroup.open(path, config)`: opens or creates a group, checks the manifest, the dictionaries and the
  process lock, and reserves an epoch block.
- `group.store("cubes")`: a store.
- `store.read(key)`: returns present (the decoded bytes), absent, or corrupt (a reason). Never null, and never a
  silent fallback.
- `group.round()`: begins a round under the commit guard. On the round:
  - `put(store, key, bytes)` and `delete(store, key)` add changes;
  - `commit()` returns one result per file, committed or failed with a cause, and returns only once every committed
    file is durable. In a 1.1 group, either every file of the round committed or every one failed (section 6.4);
  - `close()` releases the guard.
- `group.deadFiles()`: the region files that every round naming them would be refused for (section 9.2).
- `group.reviveFiles(paths)`: takes dead files back, on probation, and returns those it revived (section 9.2, step 6).
- `group.abortPending()`: whether an aborted round's note is not yet durable (section 6.4.4).
- `group.close()`: waits for an open round, writes the clean-close manifest (section 6.4.5), then closes every channel
  and releases the lock.
- **Typed refusals.** `RoundAbortedException` (a file failed with the rest of its round), `RoundRefusedException` (a
  round refused before anything was written: a dead file, a refused value, more than 65,535 files, an abort note still
  pending), `OutOfSpaceException` (a failure for lack of space, which does not count towards a file's three, section
  9.2), `UnsafeRecoveryException` (a writer open that would roll back without proof, section 6.4.7) and
  `ForeignEpochException` (rule 6).
- **I/O seam.** Every file operation goes through one interface: open, read, write, force, directory sync and
  truncate, and, after a failure only, the usable space. Listeners on it receive synchronous events that carry the
  round id, file, operation, offset and length.
  The same seam serves:
  - the in-memory power-loss double used in tests;
  - fault injection;
  - tracing;
  - a block-level write-log harness (dm-log-writes), which places its marks from these events.

### 11.1 Choices of the v1 implementation

These are not format rules: another writer may choose differently and stay compatible.

- **Slot writes.** A root or manifest slot is written in whole 512-byte sectors up to its length L, not as the full
  4 KiB. Readers check only [0, L).
- **Best fit.** Records are allocated before pages, each in the smallest free extent that holds it, the lowest of
  those that tie. Measured across four test worlds, giving a whole commit one extent left 23% of the files free
  after an import and 56% after rewrites, because released records and pages leave holes smaller than a commit.
  Best fit per piece leaves about 1% after an import. After each world was rewritten three times over, it leaves
  15–17% with values of random size and 13–14% when each value's size drifts by at most 10%. Moving live records
  into holes, so that the tail can be cut, would lower that without a format change.
- **Rejected values.** `put` refuses a value over the store's maximum raw bytes with a typed error. A value whose
  record would be over the maximum record bytes after encoding is listed in the round's result as rejected, with its
  key and cause. Since the round is atomic, nothing of it is written: every file fails with `RoundRefusedException`,
  and the caller commits again without the refused values and what depends on them.
- **Counters of 1.1.** `counters()` adds, since the group opened: `abortedRounds` (rounds aborted before their
  commit point), `pendingAborts` (abort notes that could not be written at once), `scans` and `scanMillis` (the
  scans of section 6.4.6 step 1 and 6.4.8, and the time they took to list the folders and read and choose the roots),
  `refusedRollbacks` and `foreignRefusals` (section 6.4.7), `closeFailures` (clean-close manifest writes that failed,
  section 6.4.5) and `compactionFailures` (section 6.4.8); and of section 9.2, `outOfSpaceFailures` (failures
  recognised as lack of space) and `revivedFiles` (dead files `reviveFiles` took back).
- **A full dictionary table.** A file whose table already holds 32 dictionaries writes records that need another
  one with codec 0.
- **Codec 2 encoder.** With `StorageConfig.WriteCodec.ZSTD`, records are written by the library's pure-Java encoder
  (`PureJavaZstdFrameEncoder`, level 5), one encoder per writing thread. Each frame is decoded by the pure-Java
  decoder, and by the configuration's decoder when that is another, and compared with the value before it is
  committed; a frame that fails is replaced by codec 1 (or 0). `StorageGroup.counters()` reports, since the group
  opened, the values written as codec 2 (`zstdFrames`), those that fell back because the encoder threw or a check
  failed (`zstdFallbacks`, which should stay 0), those whose frame was not smaller (`zstdNotSmaller`), those whose
  small frame gave way to codec 1 (`zstdSmallFramesToCodec1`, below), and why the first fallback happened, with the
  value's length and its dictionary's SHA-256 (`firstZstdFallback`). Counting costs one `LongAdder` increment a
  value.
- **Small frames.** A frame of 33 to 48 bytes makes a record of two 64-byte units. The writer then encodes the value
  with codec 1 as well and keeps that when it takes one unit: the frame's fixed 13 or 14 bytes would otherwise cost a
  whole unit on small records, which are common (an empty cube is one).
- **Codec 2 decoder.** The configuration's `ZstdFrameDecoder` is the library's pure-Java decoder by default, one
  instance shared by the process's groups. A caller may supply another. With none, a codec 2 record reads as corrupt
  with the reason `CODEC_UNAVAILABLE`, so a configuration that writes codec 2 with none is refused when it is built:
  the group could not read its own records. A read-only one may have none.
- **Open files.** The configured number of open files (256 by default) bounds the region files that hold a channel,
  readers' channels included. Opening a channel past it closes the reader channels of the least recently used files
  that have no open writer, and after a round the channels of the least recently used files outside the round are
  closed. Their published index stays, so reopening them needs no verification. Readers opening channels at the
  same moment can pass the bound by at most one file each, until the next open closes the excess.
- **Decoders.** A decoder that throws an unchecked exception on a record's bytes gives a corrupt result with the
  reason `DECODE_FAILED`, as a codec error does. A plugged-in decoder therefore cannot throw out of `read`.
- **Truncation.** A failed `truncate` fails nothing that is durable. It closes the file's writer, and the next commit
  to the file recovers it first, as after a failed commit.

## 12. Salvage

A salvage tool (not part of the runtime) reads a damaged file:

1. Scan the data area at every unit boundary for `OSRC` headers whose CRC verifies.
2. Group the records by slot index.
3. Keep, for each slot, the record with the highest (epoch, sequence) that is not above the highest root sequence
   seen, and whose epoch is in no aborted range of the manifest.
4. Write the result to a new file.

Salvage is possible because records are self-validating and freed space is never reused before a durable root no
longer names it.

## 13. Platform notes

| Platform | Qualification |
|---|---|
| Linux | Qualified by process-kill tests, the power-loss double, and dm-log-writes replays on loop devices (docs/storage-powerloss-sim.md). |
| Windows (NTFS) | Plain writes plus `force` (FlushFileBuffers), no rename, and no directory fsync (section 9.1). Not qualified for power loss. |
| macOS | `force` maps to `fsync`, not `F_FULLFSYNC`, so a drive cache may hold data past a "durable" commit. Not qualified. |

**Sector atomicity.** The design assumes that a 512-byte sector is written whole or not at all, as on the Linux
devices it is qualified on, and the power-loss double models exactly that. On media without that property, two
writes become hazards: recovery step 7, which rewrites the durable root in place (section 5.2), and commits whose
records share a sector with durable records (records are aligned to 64 bytes, not to sectors). A torn sector there
could damage the durable root or a durable record. This is not a v1 problem, but a port to such media needs
sector-aligned allocation and a step 7 that does not write over the durable root.
## 14. Packaging and landing

- **The artifact.** `orthlib-storage` is the OrthLib subproject `storage`, package `dev.orthlib.storage`. OrthLib
  publishes it as `[artifacts.storage]` in its `project.toml`. Cubature embeds it in Cubature's jar, and it is not
  part of the OrthLib root mod.
- **No relocation.** Cubature embeds the classes unchanged:
  - Relocating would rewrite their bytes. The embedded copy would then no longer match the artifact hash the Set
    pins, and that match is how we prove which storage code a Cubature build carries.
  - Only Cubature embeds the package, and the OrthLib root mod does not contain it, so a pack has one copy.
- **Build guards that make the two points above hold:**
  - OrthLib's root check fails if `dev/orthlib/storage/` appears in the root mod jar.
  - Cubature's build checks that its embedded classes match the `storage` artifact of the OrthLib the Set names.
  - If a second mod ever wants to embed the package, revisit the relocation decision then.
- **The two-way dependency.** The repositories depend on each other, and that is accepted for now:
  - OrthLib's `cubature-adapter` builds against Cubature;
  - Cubature embeds OrthLib's `storage`.

  The gate tooling refuses a pair whose `project.toml` files declare `[uses]` of each other. So:
  - OrthLib never declares `[uses]` of Cubature (it does not today);
  - Cubature declares `[uses] orthlib = { artifacts = ["storage"] }`.
- **Landing order.** Two landings in a row: first OrthLib with `storage` and `[artifacts.storage]`, then Cubature with
  the `[uses]` line and the new backend. A third landing (OrthLib again) is needed only if the Cubature adapter must
  change.
- **Cubature's side.** Cubature names the format `cubature:regions` in its world data, and keeps `cubes/` and
  `columns/` in each dimension folder. It refuses worlds in the old layout (`cubicchunks:cubature`,
  `cubicchunks:anvil3d`, `region3d/`, `region2d/`) with a message telling the player to regenerate the world. It has
  no converter, legacy reader or importer.
