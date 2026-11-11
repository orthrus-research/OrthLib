# T1 random-tick participation on both owners

Qualifies OrthLib's random-tick contract through its vanilla adapter and its Cubature adapter in one isolated
dedicated server, and requalifies W0's provider observations on the same new owner input.

## Frozen inputs

| Input | Exact identity |
| --- | --- |
| OrthLib platform | `verification/platform.json`: Temurin 26.0.2.1+1, Cleanroom 0.7.14-alpha, supplied LWJGL 3.4.3 |
| Cubature source | `c3e240d12da170d3e3df33fa0644828d40d0b6f5`, clean owner checkout (adds `ICubicRandomTickListener`) |
| Cubature runtime | `Cubature-cleanroom.jar`; SHA-256 `a8709af51acbd5f1b8d8d17f2e22e2563906d3ded190c6e9eeab54f4846bab18` |
| Cubature sources | SHA-256 `5b1b62002a49b45b5a2e22ead1d36f53b79e0236a67695a4cb7fc1297f1ca234`; all 416 Java entries match the checkout |
| Consumer reference | Riven `d6407939ed94940d8d180822edd868915793bd83`, whose `dev/cc.lock.json` pins that owner |

The machine records are [`cubature-inputs-20261111.json`](../../evidence/world-owner/cubature-inputs-20261111.json)
and [`cubature-bytecode-20261111.json`](../../evidence/world-owner/cubature-bytecode-20261111.json), which adds
the owner's listener dispatcher. The local input cache is `.local/owner-qualification/cubature-c3e240d/`,
filled from Riven `d6407939`'s pinned JARs and lock and Cubature `c3e240d1`'s notices.

## Fixture

The world probe registers a block that ticks randomly and counts its ticks, and three participants: a
policy that denies one section, a position participant that suppresses even-parity positions and checks
its stream against `TickStream.of`, and section work with a budget of 5. After the W0 checks it forces two
sections in each world with Forge tickets, fills them with the probe block and sets `randomTickSpeed` to 64:

- **Cubic:** dimension 0 (`orthlib_world`), cubes (8, 40, 8) admitted and (8, 41, 8) denied.
- **Vanilla:** dimension 1, chunk (8, 8) sections 4 admitted and 5 denied. Cubature makes every dimension of
  a cubic world type cubic except its excluded ones (dimension 1 by default). The shared fixture writes
  `allow-nether=false`, which stops every other dimension ticking; the probe enables the property on the
  running server for its own run and records that it did.

After two server ticks it records the counts, then asserts for each world: the owner reported the admitted
section every tick; draws equal 64 x passes; probe ticks equal draws minus suppressions; the denied section
got no draws and no ticks; work drew its budget inside its section each pass; and each pass's draw stream
equals `TickStream.of(seed, dimension, tick, section, key)`. The receipt is written before the platform
probe's shutdown on the third tick.

## Result (11 November 2026)

[`qualification-20261111`](../../evidence/world-owner/qualification-20261111/index.json): the `world` build
receipt (core 290, root 74, testkit 11 and Cubature adapter 14 tests) supplied the installed artifacts;
the server run passed 50 assertions (35 world checks, 12 of them random-tick, and 15 platform) and the
client run 43. Both owners measured 2 passes, 128 draws, 10 work draws and 2 stream checks, with no draws
or ticks in the denied sections. The aggregate `all` build also passed (core 290, root 74, testkit 11,
MUI 9). Receipts are redacted to `<root>`, `<jdk>`, `<gradle-home>`, `<home>` and `<windows>`.

Not qualified: multiplayer, live players, long runs and full packs. Other mods' hooks in
`updateBlocks` (StellarCore, Susy-Core, Fluidlogged API in Supersymmetry 0.2.0.1) were read from their
bytecode, not run: none removes a call the adapter wraps, and the loops that bypass it are listed in
[random-ticks.md](../random-ticks.md).
