# Region storage: simulated power loss at the block layer

The power-loss double in the storage tests (`PowerLossIo`, run by `ModelChecker`) proves the library's own write and
force order against a model of a file system. This simulation checks what that model assumes about the real kernel,
file system and page cache: that a forced file and an fsynced folder survive a power cut, that metadata reaches the
disk in an order recovery can live with, and that a file that grew or shrank keeps its size. Nobody cuts the power:
`dm-log-writes` records every write and flush the file system sends to the device, and the log is replayed onto
copies of the device at the points where power could have failed.

It is opt-in and needs root for four commands. It is not part of `./gradlew build`, the Workbench checks or CI.

## The pieces

| Piece | Where | Root |
|---|---|---|
| Workload | `PowerLossWorkload` in `storage/src/test/java/dev/orthlib/storage/powerloss/` | no |
| Verifier | `PowerLossVerifier`, same package | no |
| Unit tests of both | `PowerLossSimTest`, run by `:storage:test` | no |
| Log reader and planner | `verification/powerloss-sim/plog.py` | no |
| Harness | `verification/powerloss-sim/powerloss-sim.sh` | `losetup`, `dmsetup`, `mount`, `umount` |
| Replay tool | `replay-log` from xfstests (`src/log-writes/`), built by you | no |

**The workload** opens a storage group on the device under test and commits rounds of cube and column records.
The records are sampled from a storage group copy (`--corpus`, with `--dicts` holding `cubes.dict` and
`columns.dict`), or generated in the shape of cube and column records when no corpus is given. Each version of a key
is stamped with its round, so every round changes the bytes. Its rounds span several files of both stores, and
create files as they go. Three runs follow each other:

- a `fresh` run creates the group (codec 1, or codec 2 at level 5 with `--codec zstd`), closes it cleanly and opens
  it again halfway, and **halts** in its last round: the process ends at once when every file of the round has
  written its root, just before the round's first force, so that every root of the round is written and none is
  forced. The engine's prepare hook places the halt, so a force that readies or creates a file never triggers it;
- a `resume` run, on the same mount, opens the group (so the open decides the halted round from the page cache,
  format section 6.4.6), records the decision, goes on with rounds and halts the same way in its last round: the
  second unclean stop;
- after an unmount and a mount, a `reopen` run opens the group from the device, decides the resume run's halted round,
  rewrites and deletes existing keys, deletes six incompressible 256 KiB column records so that their file can
  shrink, writes them again, and closes the group.

Before and after each step (open, each round, close) the workload writes a mark to a sidecar file, kept off the
device, together with the SHA-256 of every value a round writes and each decision an open made. Then it runs the
harness's mark command, which writes the same mark into the block log.

With `--scenario aborts` the runs also cover the aborted side (format, sections 6.4.4 to 6.4.8):

- in rounds 3, 5 and 8 of each run (by index 2, 4 and 7), the round's first region-file force fails once every root is
  written, as an fsync error would, and forces nothing. The round aborts, and its range note is written;
- the group compacts as early as the format allows: a session's second note compacts the first range in the session
  (a scan, void marks over the void roots, forces, then the note), and every writer open with a range compacts;
- the fresh and resume runs halt in their last round once its first file has written its root. The next open finds
  the round in part, checks rule 5 and decides it aborted: it makes what it saw durable, adds the range and
  compacts. The verifier's opens compact as early too (`--aborts`).

The workload records each aborted round (`commit <n> aborted`), each decision, and its scan and abort counts after
each open and before each close, in the sidecar.

**The verifier** runs in a fresh JVM on a replayed copy and reads the sidecar up to the replay point's last mark.
It checks that:

- the group opens read-only, or, only before any open of it had completed, is refused with one of the storage
  library's own errors (a `StorageException`) that gives a reason and wraps no unchecked exception. Any other
  exception, such as a `NullPointerException` or an index out of bounds, is a violation;
- every key reads its value after the last completed round. A key of the round in flight may instead read the
  round's new value (a delete reads absent). A key that only later rounds write reads absent. Once a round the
  workload aborted has its `round-done` mark, none of its values may read again;
- no read is corrupt, and the group's corrupt-read and refused-file counters stay at zero;
- the round in flight is all old or all new across every file it writes (format, section 6.4), and so is each of
  its files (section 5.4). Once an open has decided a halted round and the workload recorded it, the round must read
  as decided at every later point;
- the group opens for writing (the scan and its decision, recovery and its step 7) and reads the same values. Then a
  probe round that writes a key in every file commits, and a read-only reopen reads the probes and leaves every other
  key unchanged.

It prints `VIOLATION` lines and a last `RESULT pass` or `RESULT fail` line, and exits with 0 on a pass and 1 on a
violation.

## Replay points

`plog.py plan` lists them; the harness replays the log forward once and checks each.

- **Prefix points**: the device after log entries 0 to n, for every flush, every FUA write, every mark, the last
  entry, the device before the log, and `--samples` plain writes chosen at random between them.
- **Subset points**: the device at a flush, then every FUA write logged before the next flush, and a random half of
  the plain writes and discards logged before it. About 30% of the kept writes longer than 4 KiB are torn into a
  random subset of their 4 KiB blocks. `--subsets` windows are chosen at random.

This follows from how dm-log-writes orders its log. Marks, FUA writes and flushes are logged when they complete. A
plain write is held back and logged just before the next flush issued after it completed. A crash just before that
flush completes has kept every FUA write and mark before it, and any subset of those plain writes, because a drive
with a volatile cache may have kept any of them. The phase of a subset point is the last mark before its closing
flush.

## Running it

Run it only when no Workbench timing session or lab simulation is running: it is I/O heavy. A run uses about
1.5 GiB of sparse image files in its own folder, and much less on disk.

1. Build `replay-log` in a scratch folder (it is two C files and a header; no install):

   ```sh
   git clone --depth 1 https://git.kernel.org/pub/scm/fs/xfs/xfstests-dev.git
   gcc -O2 -o replay-log xfstests-dev/src/log-writes/replay-log.c xfstests-dev/src/log-writes/log-writes.c
   ```

2. Run the harness from the repository, once per file system and codec order:

   ```sh
   verification/powerloss-sim/powerloss-sim.sh run --scratch <scratch folder> --fs ext4 --replay-log <replay-log> \
       --codecs deflate,zstd --rounds 10 --samples 60 --subsets 60 --corpus <group copy> --dicts <dictionaries>
   ```

   `--fs` is `ext4` or `btrfs`, made with the tools' defaults and mounted with the default options. `--codecs` names
   the codec of the fresh and resume runs, then the reopen run's. The harness runs
   `./gradlew :storage:powerLossSimClasspath` for the classpath.

3. Read `summary.txt` in the run folder: the commit and how many paths were dirty, the log's counts, whether the
   replays equal the device byte for byte, the number of points, and the pass and fail counts. `results.tsv` has one
   line per point. A failing point keeps its verifier output and its image in `failures/`, so it can be mounted and
   checked again.

   The log is replayed three ways, and each must end at the device as the workload left it: by `replay-log` in one
   go, by `plog.py replay`, and step by step as the points were checked. A mismatch (a log that stopped short when
   its device filled, or writes that went around the log target) stops the run with an error and a non-zero exit.

`--scenario aborts` runs the aborted side described above; the default, `plain`, halts with every root written.

`--fault no-force`, `no-dir-sync`, `free-before-durable`, `decide-per-file`, `decide-from-cache`, `skip-range` or
`drop-range-from-cache` makes a control run. The workload leaves out every file force, or every folder fsync, or plants an engine bug, and the run
should then report violations. The last four are bugs in how an open decides a round: `decide-per-file` recovers
each file alone after an unclean stop, as format 1.0 did; `decide-from-cache` passes the decided epoch before the
round's files are written again and forced; `skip-range` makes recovery ignore the aborted ranges;
`drop-range-from-cache` drops ranges on what the page cache showed, without writing again and forcing the roots the
scan relied on (most useful with `--scenario aborts`). Since the verifier's own opens decide too, it plants the same
bug in them. A control that passes says that this file system
hides that fault at the points sampled. It does not say that the step can go.

### What runs as root

Only `sudo -n losetup`, `dmsetup`, `mount` and `umount`, through guarded functions. A loop device must be one the
run attached, over an image file in its own run folder (its backing file is checked before each use). The dm device
must be the run's own `orthlib-plsim-*` target. A mount point must be in the run folder. `mkfs` runs on the image
file and the replay writes image files, both as the user. Replayed copies are mounted `nosuid,nodev,noexec`. The run
folder's path may hold only letters, digits and `/ . _ -`.

A trap unmounts, removes and detaches everything on any exit, and writes `losetup -a`, `dmsetup ls`, the run's mounts
and `CLEAN` or `LEFT BEHIND` to `teardown.txt`. The run's `state` file lists what it made, and a line goes only once
its object is gone, so `powerloss-sim.sh teardown <run folder>` finishes what a failed teardown left. Ctrl-C, `TERM`
and `HUP` stop the run: the JVM it is waiting for is stopped first (`TERM`, then `KILL` after 10 s), then the trap
tears down. A verifier that ends by a signal stops the run; it is not counted as a failed point.

## What it proves, and what it cannot

It proves that, on this kernel and with these file systems and options, the states the block layer could leave at
every flush, FUA write and mark, and sampled states between flushes (some sampled windows, one random subset of the
unflushed writes each), recover to old or new values. That includes the directory entries of new files and folders, file growth and truncation, and the
file system's own journal or log recovery.

It cannot prove:

- **Drive honesty.** A replay assumes that a flush and a FUA write are durable once they complete. A drive that
  acknowledges a flush from a volatile cache, or loses data in its cache when power fails, breaks that, and only a
  real power cut on that drive shows it.
- **Torn sectors and partial pages inside a write.** Writes are torn only at 4 KiB blocks, and never inside one. A
  drive that tears a sector breaks the format's sector-atomicity assumption (format, section 13).
- **Every reordering.** Subset points are sampled, not enumerated, and only plain writes between two flushes are
  reordered.
- **Other file systems, mount options and kernels.** XFS, `data=journal`, `nobarrier` and other kernels are not
  covered unless run.
- **Timing.** Replays see completion order, not time. Write-back that the kernel delays (`dirty_expire`) shows up
  only in the control runs.
