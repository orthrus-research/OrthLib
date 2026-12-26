# Chunk updates

Many tile entities that change every tick cost a player many small packets. With `dev.orthlib.minecraft.updates` a mod's
tile entities say that they have something to tell, and OrthLib sends each player one packet at the end of each world tick
with the updates of every tile entity they have. OrthLib sees only bytes: what they mean stays with the tile entity.

Version 0.1. **This API may still change.**

## Use it in your mod

The code here is that of [`GaugeTile`](../src/updatesProbe/java/dev/orthlib/verification/updates/GaugeTile.java), a tile
entity with four numbers a client shows. It implements `ChunkUpdating` and keeps a queue of its own:

```java
public class GaugeTile extends TileEntity implements ChunkUpdating {

    private int[] values = new int[4];
    /** Changes not sent yet, the oldest first. The first {@code sealed} of them are due. */
    private final List<int[]> queue = new ArrayList<>();
    private int sealed;
```

When a number changes on the server, it marks its position and queues the change. In a world OrthLib does not serve the mark
is refused, and it sends its own update, as it would without OrthLib:

```java
    /** On the server. */
    public void set(int slot, int value) {
        values[slot] = value;
        markDirty();
        if (ChunkUpdates.mark(world, pos)) {
            queue.add(new int[] {slot, value});
        } else {
            var state = world.getBlockState(pos);
            world.notifyBlockUpdate(pos, state, state, 2);
        }
    }
```

The `notifyBlockUpdate` fallback is for unserved worlds, not for other threads. `mark` refuses those too, but neither the
queue nor `notifyBlockUpdate` is safe there. A caller off the server thread must move to it first, for example with
`world.getMinecraftServer().addScheduledTask(() -> gauge.set(slot, value))`.

OrthLib then calls these three on the server, and the last one on the client:

```java
    @Override
    public void sealUpdates() {
        sealed = queue.size();
    }

    @Override
    public void writeSealedUpdates(PacketBuffer out) {
        for (int[] change : queue.subList(0, sealed)) {
            out.writeVarInt(change[0]);
            out.writeInt(change[1]);
        }
    }

    @Override
    public void clearSealedUpdates() {
        queue.subList(0, sealed).clear();
        sealed = 0;
    }

    @Override
    public void readUpdates(PacketBuffer in) {
        while (in.isReadable()) show(in.readVarInt(), in.readInt());
    }
```

The tile entity still needs `getUpdateTag`: a player who gets the chunk later gets the whole state with it, not the
updates before.

## Require it

This facility is in OrthLib from 0.7.1 on:

```java
    dependencies = "required-after:orthlib@[0.7.1,)",
```

Cleanroom takes a 0.7.1-dev build to meet `[0.7.1,)` too, so the same line serves before and after the release. Do not ask
for `[0.7.1-dev,)`: it refuses 0.7.1 itself. A 0.7.1-dev build made before this facility also meets the line and
then fails on the missing class, so until 0.7.1 is out, build and ship against a commit of OrthLib that has it.

If OrthLib is optional for your mod, keep every class that names `ChunkUpdating` out of reach while OrthLib is absent.

## The order in a tick

| When | What happens |
| --- | --- |
| Any time on the server thread | `ChunkUpdates.mark(world, pos)`. Marking twice changes nothing. |
| The world's tick starts | `sealUpdates()` on every marked tile entity. What is queued later is for the next tick. |
| During the tick | The game sends its own block changes and chunks. |
| The world's tick ends | `writeSealedUpdates(out)`, only if a player receives it, then `clearSealedUpdates()`. One packet goes to each player. |
| On the client's thread | `readUpdates(in)`, in the order marked, chunk by chunk. |

- A block placed before its update is sent is there on the client when the update is read.
- The packets leave at high priority of the tick's end, before what other mods send there at normal priority.
- A packet is split only between chunks, once it would pass 256 KiB. One chunk with more than that goes alone. Forge
  cuts and rejoins packets over its own limit.
- The unit is a cube in a cubic world and a column in any other.

## Who gets an update

The players who were sent the chunk, asked at the end of the tick. A player who was sent it between the start and the end of
this tick is left out for that chunk in that tick: the chunk's data held the state already. A player whose client has no
OrthLib gets nothing.

A chunk sent just before a tick starts can hold a change that is then sent once more, so **reading an update twice must do
no harm**: send values to set, not amounts to add. This is also how it stays right when Cubature delays a cube it
sends again.

**An older value can also follow a newer one, until the next tick.** Say 2 is sealed at the start of a tick and a block tick
then sets 3. If the game sends the tile entity's own packet or the whole chunk again in that tick, the client shows 3, goes
back to 2 when the sealed update arrives at the end, and gets 3 again a tick later. For a number on a screen that
is harmless. A reader that acts on a change, with a sound or an animation, can act on the step back and once more on the
return. To prevent it, number the changes, put the number in `getUpdateTag` as well, and skip a change that is not newer
than what is shown.

## Replaced and removed tile entities

Only the position is remembered. OrthLib looks for the tile entity again at the end of the tick, so a removed one sends
nothing. One put in its place can take over the queue, sealed part included, and nothing is a tick late:

```java
    /** Call it once this tile entity is in the world in the old one's place, before it has changes of its own. */
    public void takeOver(GaugeTile old) {
        values = old.values.clone();
        queue.addAll(old.queue);
        sealed = old.sealed;
        old.queue.clear();
        old.sealed = 0;
        if (!queue.isEmpty()) ChunkUpdates.mark(world, pos);
    }
```

## When a mark is refused

`mark` returns false, and nothing is sent, when

- the world is not served. `ChunkUpdates.serves(world)` says so beforehand: false on a client, and false wherever Cubature
  is installed without OrthLib's adapter for it, `orthlib_cubature`;
- the position is above or below the world;
- the caller is not on the server thread. This is also logged, at most twice a minute.

No chunk is ever loaded for an update, and OrthLib keeps no world, tile entity or player after they are gone.

## When something fails

Each tile entity is sealed, written, cleared and read on its own. If one throws an exception, a `LinkageError`, a
`StackOverflowError` or an `AssertionError`, or leaves bytes unread, that is a fault, and the next one goes on. Any other
error, such as an `OutOfMemoryError`, is let through. A fault is logged with the tile entity's class and position: the first
of each class always, for up to 256 classes, and the rest at most eight a minute.

OrthLib asks the server for nothing: the tile entity shows its old state until its next update or until the chunk is sent
again. An update for another dimension than the one the client shows, or for a tile entity the client does not have, is
ignored without a word.

## Updates probe

`./gradlew updatesProbeBuild` builds a fixture that is in no release. On a dedicated server it waits for a player, adds
a second one of its own, and plays marks, replacements, removals, a login within a tick, large updates and an unloaded
world. It records every packet each player is sent with its tick, compares it with what was due and with what the
client read, and writes `updates-probe.json` into the folder `-Dorthlib.updatesProbe.out` names, for client and server
alike. The `updates-probe` and `updates-probe-cubic` launches in `project.toml` run it in an ordinary and a cubic world.
