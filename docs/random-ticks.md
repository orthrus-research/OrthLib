# Random-tick participation

Random ticks have no Cleanroom or Forge event, so mods that need them mix into the owner's loop, and an
owner that replaces the loop makes those hooks inert: Cubature's cubic worlds replace vanilla's
`WorldServer.updateBlocks`. OrthLib gives mods one surface that both owners drive. Mods register
participants with `dev.orthlib.minecraft.ticks.RandomTicks` and never mix into an owner's loop.

## Contract (`dev.orthlib.api.ticks`)

An owner runs its pass and reports each 16 x 16 x 16 section it would random-tick (a vanilla chunk
section, or a cube) before its draws, and each position it draws there. A participant takes one or more
roles:

- **Section policy** allows or denies a section. Any denial gives the section no owner draws. A policy
  never scales the owner's draw count: fewer ticks are a position participant that suppresses with a
  probability from its own stream, and more ticks are section work.
- **Position participant** sees every drawn position and state of an admitted section, whether or not
  its block ticks randomly, and may suppress that block's tick. Every participant sees every draw; any
  suppression wins.
- **Section work** runs once per admitted section, before the owner's draws, with a budget of 1..4096
  positions (`SectionDraws`).

Participants run in key order (`ParticipantKey`, namespaced), so registration order never changes
outcomes. A pass keeps the registry snapshot it opened with, so a registration reaches each world by its
next world tick. `RandomTickPass.statistics()` reports per-participant counts.

Each participant draws from its own `TickStream`: SplitMix64 seeded by the world seed, dimension, world
tick, section, participant key and a role salt. It never reads the owner's `updateLCG` or `world.rand`,
so an owner may change its draws, and other participants may come and go, without moving a
participant's positions. Passes, streams and statistics are confined to the server thread.

## Adapters

- **Vanilla (root mod).** OrthLib's one Mixin, registered by its CleanMix connector, wraps three calls inside
  `WorldServer.updateBlocks`: `ExtendedBlockStorage.needsRandomTick` (the section), `get(III)` (each draw)
  and `Block.randomTick` (suppression). It never changes which sections vanilla visits or what it draws.
  A cubic world never reaches these points; its owner reports instead.
- **Cubature (`orthlib-*-cubature.jar`).** Cubature exposes `ICubicRandomTickListener` on its cubic pass
  (Cubature `c3e240d1`). The adapter's mod, `orthlib_cubature`, adds one `CubatureRandomTicks` listener to
  each cubic server world while any participant is registered and removes it when none is, so the
  cubic pass keeps its listener-free path otherwise. Cubes map to sections and Cubature's draws to draws.

Each world keeps its latest pass on itself (the Mixin's `RandomTickPassHolder`), and the adapter's
binding is weak and never reaches the world, so nothing OrthLib holds outlives an unloaded world and no
unload handler runs off the server thread.

Random ticks that leave the owner's loop are not reported. StellarCore's `ParallelRandomBlockTicker`
(off by default) empties vanilla's section array and ticks sections itself, so with it on, vanilla
dimensions report no sections. Fluidlogged API ticks its fluids beside the loop. If another Cubature
listener refuses a cube that OrthLib admitted, the cube gets no draws, but participants' section work for
it has already run.

## Qualification

[T1 random-tick owners](acceptance/t1-random-tick-owners.md) records the native run on both owners. Core
behavior is covered by `dev.orthlib.api.ticks` tests (stream determinism and a fixed vector, independence
from other participants, denial, suppression, work budgets, ordering and leases) and the adapter's
`CubatureRandomTicksTest`.
