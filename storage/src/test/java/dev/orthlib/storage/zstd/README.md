# zstd decoder and encoder tests

The decoder and the encoder in `dev.orthlib.storage.zstd` are checked against libzstd, which the tests reach through
zstd-jni in test scope only. `./gradlew :storage:test` runs everything that needs nothing outside the repository:

- `ZstdDecoderTest`: hand-made frames for each block type and each refusal of the v1 profile, every truncation of a
  few frames, dictionary ids and malformed dictionaries, and the `MemorySegment` edge.
- `ZstdRoundTripTest`: generated cube records at every level from 1 to 19 (and two fast levels), with no dictionary
  and with dictionaries of 16, 32 and 64 KiB; plain shapes (text, noise, runs, skewed bytes, zeros) of 0 bytes to
  300 KB; frames that are not single-segment; multi-block frames with a dictionary; matches that copy from the first
  bytes of a dictionary; the committed decodecorpus seeds. Each frame is decoded twice, the second time at an offset
  into a buffer whose other bytes hold a canary, which the decode must leave alone.
- `ZstdFuzzTest`: 200,000 executions of the differential mutation fuzzer (`ZstdFuzzer`) on generated seeds and the
  committed decodecorpus seeds. Every input must give the same bytes as libzstd or a typed refusal, never another
  exception. No decode may allocate more than 16 KiB beyond its output array, or write anything before its output
  offset or in the 256 bytes after its raw length. One execution in 40 damages the frame's dictionary as well.
- `PureJavaZstdFrameDecoderTest`: the engine adapter: its limits, its refusals (all `CodecException`, including a
  caller's bad range), a dictionary it cannot parse, a decode allocating only its output, and eight threads sharing
  one adapter and dictionary.
- `ZstdEncoderTest`: frames our encoder writes, decoded by our decoder and by libzstd and compared byte for byte:
  generated cube records at every level with no dictionary and with dictionaries of 16, 32 and 64 KiB; text, noise,
  runs, skewed bytes and zeros at every edge size from 0 bytes through the 1-byte, 2-byte and 4-byte content-size
  boundaries and one, two and three blocks; a 16 MiB input (the v1 limit on stored bytes) of mixed blocks; multi-block
  frames with a dictionary. Each frame's header is checked against the v1 profile, and an encoder that has encoded
  other inputs and dictionaries first, or an input of 3 MiB, must give the same frame as a new one. Inputs over
  128 MiB are refused.
- `ZstdEncoderStagesTest`: the encoder's stages one at a time, each frame decoded by both decoders. Every
  repeat-offset rule of RFC 8878 (section 3.1.1.5), with literals before the match and without, driven case by case
  through the sequence store into three blocks the entropy stage codes, so tables are also repeated across blocks; the
  block types the encoder picks (RLE, raw, compressed) at and around the 128 KiB block limit; the match finder's
  generation wrap, and heads that wrap past `Integer.MAX_VALUE`, neither of which may change the matches it finds.
  Then the format's rarer paths, each driven on purpose: sequence counts of each field size (one, two and three
  bytes, the last from 0x7F00 to the 0x8000 a block can hold); a Fibonacci literal histogram whose optimal code is 21
  bits deep, which must be limited to 11; literals of only 0x00 and 0xFF, whose 255 weights only an FSE-compressed
  tree description can carry; a block whose new tables are dropped because it is stored raw, followed by one with
  its statistics (a control that keeps the tables shows the test would see them repeated); a hand-built dictionary
  whose Huffman and FSE tables cannot code every literal, length or offset, used where it can and refused where it
  cannot; and an encode at levels 1, 5 and 9, with and without a dictionary, that allocates nothing once compiled.
- `ZstdEncoderFuzzTest`: 20,000 random inputs (mutated and spliced cube records, short noise, runs up to 300 KB,
  pieces of the dictionaries) at random levels, with and without dictionaries; one encoder per level serves them all.
  Every frame must be in the profile and within its bound, and decode to its input with both decoders.
- `ZstdEncoderJazzerTest`: coverage-guided fuzzing with Jazzer: level, dictionary, buffer offsets and input all come
  from the fuzzer, and every frame must fit its bound, keep to the profile, and decode to its input with both
  decoders. The build replays its seed corpus of 417 inputs, 190 of them over 128 KiB (Jazzer's regression mode);
  see "The encoder's Jazzer run" below.
- `dev.orthlib.storage.ZstdWriteTest`: codec 2 written by the library's encoder (`WriteCodec.ZSTD`), and the writer's
  decode check: frames that decode to other bytes, are damaged or cut short, name no dictionary, carry trailing bytes,
  or whose encoder throws, are written as codec 1 instead, and a value whose frame is not smaller goes to codec 1 or
  0. A frame of 33 to 48 bytes gives way to codec 1 when that takes one allocation unit fewer. The group's counters
  count each outcome across its writing threads and say why the first fallback happened; a configuration that writes
  codec 2 with no decoder is refused; a group with a decoder of its own checks frames with it too, and writes codec 1
  where it cannot read them. The default still writes codec 1.
- `dev.orthlib.storage.ZstdCodecTest`: codec 2 end to end. It writes records as zstd frames, made by libzstd,
  through stores with and without a dictionary. It reads them back after the group reopens and from eight threads at
  once, and checks that a configuration naming no decoder reads them with the default one and that they read
  `CODEC_UNAVAILABLE` with none. For a dictionary that is not a zstd dictionary,
  it checks that a group refuses to add it, with or without a decoder, and writes no file for it or for the store
  dictionaries checked before it. It also checks that a group already listing one still opens, for writing and
  read-only, with only the codec 2 records against it reading `DECODE_FAILED`.

The round-trip and decoder tests time out after 5 minutes, and the fuzz test after 120 s plus 1 s for every 20,000
executions, so a decoder that never returns fails the build.

The committed seeds, `src/test/resources/dev/orthlib/storage/zstd/decodecorpus-seeds.*`, are 300 frames that zstd
1.6.0's `decodecorpus` wrote: random plain frames, and frames against its random 8 KiB dictionary (kept beside them),
with their checksums removed. They were chosen, small ones first, so that together they reach the decoder's rarer paths:
treeless literals, direct and FSE-coded Huffman weights, RLE and repeat-mode sequence tables, the long-offset bit
reload, copies out of the dictionary, raw, RLE and multi-block frames. They are random generated data; their raw bytes
come from libzstd when the tests load them. Everything else is generated in the tests. No world data is committed.

## Local runs

These runs need corpora that are not in the repository. Pass them as Gradle properties.

### decodecorpus frames

zstd's `decodecorpus` tool writes random valid frames that reach every part of the format. Build it from the zstd
release source (check the tarball against its published `.sha256` first), then write a few sets into a scratch
folder:

```sh
make -C zstd-1.6.0/tests decodecorpus
dc=zstd-1.6.0/tests/decodecorpus
mkdir -p corpus/plain/{z,o} corpus/dict/{z,o} corpus/dict2/{z,o}
$dc -s1 -n20000 --content-size -pcorpus/plain/z -ocorpus/plain/o
$dc -s2 -n5000 --content-size --use-dict=65536 -pcorpus/dict/z -ocorpus/dict/o
$dc -s3 -n5000 --content-size --use-dict=8192 -pcorpus/dict2/z -ocorpus/dict2/o
./gradlew :storage:test --tests 'dev.orthlib.storage.zstd.ZstdCorpusTest' -Pzstd.decodecorpus=<path to corpus>
```

decodecorpus always writes a content checksum, which the v1 profile refuses; the test clears the flag and drops the
checksum's four bytes before decoding (`LocalCorpora.withoutChecksum`).

### World records

`-Pzstd.corpus=<folder>` names a folder of world copies, one subfolder each, in the OpenCubicChunks layout
(`region3d/*.3dr`, `region2d/*.2dr`). Copy the region folders out of a world first, and run against the copies:
the tests only read them, but a live world is not a test fixture. `ZstdCorpusTest` then compresses 2,000 cubes and
500 columns of each world at every level from 1 to 19, with no dictionary and with a 64 KiB dictionary trained on
the other worlds, and decodes each frame.

### The long fuzz run

The build's 200,000 executions take about a second. The qualification run is 10^8 executions, which takes about two
minutes on 16 threads:

```sh
./gradlew :storage:test --tests 'dev.orthlib.storage.zstd.ZstdFuzzTest' \
    -Pzstd.fuzz.executions=100000000 -Pzstd.fuzz.threads=16 -Pzstd.fuzz.seed=2 \
    [-Pzstd.decodecorpus=<path to corpus>]
```

With `zstd.decodecorpus`, 3,000 of its frames join the generated seeds. A run is reproducible from its seed and
thread count. Failing inputs, and samples of inputs that libzstd decodes but we refuse, are written to
`storage/build/zstd-fuzz/` with their raw length, limit and dictionary. The summary counts the refusals of inputs
that libzstd decodes by reason. They are not failures:

- The v1 profile refuses valid zstd features on purpose: a missing content size, a checksum, another dictionary id,
  a raw length or window over the caller's limit, bytes after the one frame, and input too short for a magic number.
- libzstd's fast four-stream Huffman loop does not check that each stream ends exactly where its literals do, and
  accepts a stream that is empty or whose last byte is zero. RFC 8878 and our decoder require both.
- libzstd allows Huffman codes of 12 bits. RFC 8878 caps them at 11.
- libzstd reads an 8-byte content size of all ones as "unknown" and skips its size check. RFC 8878 reads it as a size,
  so for us it differs from the raw length.
- When an FSE table description runs off the end of its section, libzstd's bit counter can wrap and re-read the
  section's last four bytes, so it accepts a description that overlaps the bitstream after it. We refuse it as
  truncated.

The reverse case, which is a failure, has one known rule we follow for libzstd's sake: libzstd decodes Huffman
weights in a fixed workspace, and refuses a weight table that names more symbols than it holds (above 11 at accuracy
log 6, above 91 at log 5), so we refuse it too.

### The encoder's long fuzz runs

The seeded fuzzer takes a count and a seed; 400,000 executions take about three minutes on one thread:

```sh
./gradlew :storage:test --tests 'dev.orthlib.storage.zstd.ZstdEncoderFuzzTest' \
    -Pzstd.encoder.fuzz.executions=400000 -Pzstd.fuzz.seed=20261219
```

### The encoder's Jazzer run

`JAZZER_FUZZ=1` turns `ZstdEncoderJazzerTest` from a replay into ten minutes of fuzzing, with inputs of up to
300,000 bytes (`storage/build.gradle`; one input in eight is tiled out to a length of its own choosing, so short ones
reach past the 128 KiB block limit too):

```sh
JAZZER_FUZZ=1 ./gradlew :storage:test --tests 'dev.orthlib.storage.zstd.ZstdEncoderJazzerTest'
```

Jazzer keeps its generated corpus in `storage/.cifuzz-corpus/` (ignored). An input that fails is written under
`src/test/resources/dev/orthlib/storage/zstd/ZstdEncoderJazzerTestInputs/`; commit it with the fix, and the build
replays it from then on.

The build also replays a seed corpus in that folder's `framesDecodeToTheirInput/`: 417 inputs (101 KB) that cover
what 1,613 inputs of two fuzzing runs did. Of the frames they make, 190 are over 128 KiB and 131 over 256 KiB, up to
298,913 bytes. To refresh it after a fuzzing run, merge with libFuzzer's `-merge=1`. That flag re-runs the fuzzer as
a program, which a JUnit run cannot be, so it goes through Jazzer's own main: compile a class with a
`public static void fuzzerTestOneInput(FuzzedDataProvider data)` that calls `framesDecodeToTheirInput(data)`, then
run, with the test runtime classpath,

```sh
java --enable-native-access=ALL-UNNAMED -cp <driver>:<test runtime classpath> com.code_intelligence.jazzer.Jazzer \
    --target_class=<driver class> '--instrumentation_includes=dev.orthlib.**' -max_len=300000 \
    -merge=1 <new empty folder> <generated corpus> <current seed corpus>
```

and replace `framesDecodeToTheirInput/` with the new folder.

### Silesia

`-Pzstd.silesia=<folder>` runs `ZstdSilesiaBenchTest` on the twelve files of the Silesia corpus (from its home page,
`sun.aei.polsl.pl/~sdeor/corpus/silesia.zip`; it is not in the repository): each file as one frame with no
dictionary, by our encoder and libzstd at levels 1 to 9 and by aircompressor's pure-Java encoder (its one level, 3).
It reports size, ratio and encode and decode speed in MB per CPU second (the median of three runs), in
`storage/build/zstd-qualify/silesia.tsv`. Our encoder is
tuned for records of kilobytes, so its ratio on files of megabytes trails libzstd's.

### Encoder qualification

`-Pzstd.qualify=<folder>` runs `ZstdQualificationTest`, the phase 4 bench: our encoder at every level against codec 1
(raw deflate level 6 with the dictionary's last 32 KiB as its preset, as the engine writes it) and libzstd, on up to
8,000 cubes and 2,000 columns a world, with the shipped dictionaries, and the engine's own write path (`engine-*`
rows: codec 1, and codec 2 at levels 3 to 5 with its decode check and fallbacks). The folder holds `dicts/cubes.dict`,
`dicts/columns.dict`, and `regions/<world>/`, copies of storage groups (`regions.manifest`, `region-dicts/`, `cubes/`,
`columns/`), read through the library. With `-Pzstd.corpus`, its OpenCubicChunks worlds join them. It reports stored
and on-disk bytes a record, encode and decode time a record in the thread's CPU time, and bytes allocated a record,
in `storage/build/zstd-qualify/rows.tsv`. Times are the median of five passes after a warm-up pass, every codec
timed once a pass in an order shuffled for each pass, so that a change in the host's speed falls on all of them.
Every frame is decoded by our decoder, ours by libzstd too, and libzstd's by ours.

### Decode time

`-Pzstd.bench=1` runs `ZstdBenchTest`: decode time per record on one thread against libzstd, with `zstd.corpus` on
world copies (8,000 cubes a world, the test half of them timed), otherwise on generated cubes.
