# Environmental challenges

`core`, `dev.orthlib.api.challenge`, and the game side, `dev.orthlib.minecraft.challenge`. **Version 0.1: this API may
still change.** Its reference answers pass on the game side; it becomes 1.0 only after a real hook has also used it in a
mod other than OrthLib and other than the first mod that supplies places (that mod's own source does not count).

A challenge is a danger of a place that builds up in a player: a load from 0 (safe) to 1 (being harmed). The mod
that owns the place says how bad it is and what each load does. OrthLib counts, saves and syncs each player's load and
applies those stages. The answering mod pays for its own cover. `core` holds the contract without Minecraft types.

Without a mod that registers a source, OrthLib does nothing to any player and draws nothing. With one, the player sees a
plain meter and darker or redder screen edges, and a mod can give its challenge a look of its own.

This page is in two parts. [Add a danger to your mod](#add-a-danger-to-your-mod) goes from nothing to a working
danger, an answer to it, its settings file entry and its look. What follows it is the reference.

## Add a danger to your mod

The code here is that of the example mod in [`src/challengeExample`](../src/challengeExample), a whole mod of two
classes; take the imports from there. In it the air is thin below y = 32, an iron helmet stands in for a mask that keeps
half of it out, and the meter is green. Every code block on this page is checked against those files when OrthLib is
built.

### 1. Depend on OrthLib

Compile with JDK 26 against OrthLib's development jar, `orthlib-<version>-mcp.jar`, as an ordinary mod dependency. The
game runs the released `orthlib-<version>.jar`. Do not put OrthLib's classes in your own jar.

A mod that cannot do without OrthLib says so, and has it loaded first:

```java
@Mod(modid = SomeMod.MOD_ID, name = "Some Mod", version = "1", dependencies = "required-after:orthlib")
public final class SomeMod {

    public static final String MOD_ID = "somemod";

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        danger();
        mask();
        if (event.getSide().isClient()) Look.register();
    }
```

Where OrthLib is optional, name its classes from one class of yours only, and call that class only if
`Loader.isModLoaded("orthlib")`.

### 2. Add a danger

A source says what a place is like for a player. Register it once, at startup; this is the body of `danger()`:

```java
Challenges.source("somemod:deep_air", StandardChallenges.AIR, 1.0 / 30,
    List.of(
        Stage.at(0.25).message("somemod.deep_air.thin").sound("minecraft:block.note.bell", 1, 1, 200),
        Stage.at(0.5).effect("minecraft:weakness", 1),
        Stage.at(1).message("somemod.deep_air.choking").damage(2, 40)),
    (player, feet) -> feet.getY() < 32 ? Reading.of(0.1, 1.0 / 60) : Reading.nothing());
```

- `"somemod:deep_air"` is the source's own name. It is saved with a player's load, so never change it.
- `StandardChallenges.AIR` is what kind of danger it is. Use a key OrthLib names ([Challenges](#challenges)) where one
  fits, so that answers other mods give for it work against your place too. Otherwise make your own, such as
  `new ChallengeKey("somemod:radiation")`.
- `1.0 / 30` is the recovery speed: a full load is gone after 30 seconds away.
- A player's load runs from 0 to 1. Each `Stage` applies from its load on: a message above the hotbar and a bell at 0.25
  (again every 200 ticks), weakness at 0.5, and 2 health every 40 ticks at 1.
- The last argument reads the place. `feet` is the block at the player's feet; do not load chunks to answer.
  `Reading.of(0.1, 1.0 / 60)` says 10% of the oxygen of surface air, and full after 60 seconds without cover.
  `Reading.nothing()` lets the load fall. `Reading.hold()` keeps it as it is.

The messages are ordinary language keys of your mod, in `assets/somemod/lang/en_us.lang`:

```properties
somemod.deep_air.thin=The air is getting thin
somemod.deep_air.choking=You cannot breathe
```

The death message for `orthlib:air` and `orthlib:heat` comes with OrthLib. For a key of your own, add
`death.attack.somemod.radiation` yourself.

### 3. Add an answer

An answer replies with the share of the danger it keeps out. This one, the body of `mask()`, is an item worn on the
head:

```java
Challenges.answerItem("somemod:mask", Items.IRON_HELMET, BodyPlace.HEAD, StandardChallenges.AIR,
    (need, stack) -> {
        stack.damageItem(1, need.player()); // The price of this step, about a second.
        return Cover.blocks(0.5);
    });
```

OrthLib asks once a second while the player is somewhere with a level. Replying is paying: take the price in the answer
itself, and reply `Cover.none()` if you cannot. `Cover.full()` keeps everything out. Use your own item; the iron helmet
is only so that the example needs no art.

Cover that is not an item, such as a powered room, is registered with `Challenges.answer(name, challenge, answer)` and
gets the same `Need`.

**Two half covers make 75%, not 100%.** The second keeps out half of what the first let through
([What an answer promises](#what-an-answer-promises)).

`orthlib:air` means oxygen, not toxins. Give it to something that supplies air, not to a filter mask.

### 4. The settings file entry

A pack changes your answer, or answers for any item, without code, in `config/orthlib/challenge-answers.json` on the
server. This entry, in the example's [`challenge-answers.json`](../src/challengeExample/challenge-answers.json), makes
the helmet lose durability five times more slowly:

```json
{ "version": 1, "answers": [
  { "item": "minecraft:iron_helmet", "meta": "any", "where": ["head"],
    "challenge": "orthlib:air", "share": 0.5,
    "spend": { "durability": 1, "everyTicks": 100 } } ] }
```

An entry for an item **replaces** what code answers for that item and challenge: with it, your lambda of step 3 is no
longer called for the helmet. The file is read when a server or a world starts. All its keys are in
[Answers from the pack](#answers-from-the-pack).

### 5. Give it a look

Without any of this the player already sees OrthLib's plain meter and screen edges. To change them, register a look on
the client:

```java
ChallengeLooks.register("somemod:air", StandardChallenges.AIR,
    ChallengeLook.plain().color(0x40E0A0).edges(0x102060, 0.2));
```

That code is in a class of its own, `Look`, which the mod calls only on a client (step 1), so a dedicated server never
loads it. A look belongs to the challenge, not to your source: it shows wherever a player meets that challenge, and where
two mods give one, the first by name wins. More in [A mod's own look](#a-mods-own-look).

### 6. Try it

`./gradlew challengeExampleBuild` builds the example as `build/libs/orthlib-challenge-example-<version>.jar`. Put it in
`mods` beside OrthLib, wear an iron helmet and go below y = 32; in a flat world you are already there.

## When nothing happens, and when it does

| Case | What happens |
| --- | --- |
| No mod registers a source | Nothing: OrthLib does nothing to any player and draws nothing |
| No mod supplies an answer | The danger builds at its full rate; the player can only leave, unless the pack's file answers |
| Peaceful | It builds, and messages, sounds, weakness and slowness come; a stage's damage, wither and poison never do |
| Creative, spectator | Every load of the player's is cleared, and nothing is drawn |
| Death | Every load starts at zero |

[Special cases](#special-cases) has the rest.

## Challenges

| Key | Unit | Worse when |
| --- | --- | --- |
| `orthlib:air` | oxygen available, as a share of surface air, 0 to 1 | lower |
| `orthlib:heat` | degrees Celsius | higher |

`orthlib:air` is oxygen, not toxins: a filter mask does not answer it. A mod can name its own challenge, such as
`somemod:radiation`. A key's unit never changes.

## What an answer promises

When OrthLib asks, an answer replies with the share, 0 to 1, of the exposure reaching it that it blocks for this whole
step. Any reply above none is already paid, and there is no refund or preview call.

**Two halves block 75%, not 100%.** The second half blocks half of what the first let through.

| Answers | Blocked | Time to harm |
| --- | --- | --- |
| One half | 50% | 2 times as long |
| Two halves | 75% | 4 times |
| Three halves | 87.5% | 8 times |
| Any full one | 100% | Never |

The order of answers decides only who pays, never how much is covered. It may change in a minor version.

## A step

1. Each source gives a `Reading`: nothing here, hold, or a level and a rate (the share of a full load per second).
2. Where several sources speak, `LoadRules.strongest` takes each reading under its source's name and returns the
   winner, so that the game side can use that source's stages and recovery speed. It picks by what happens to the load,
   worst first: a level with a rate above 0 (the higher rate wins), then hold, then a level at rate 0; equals go by
   name order. Where there is no source, or all say nothing here, there is no winner. The load then falls at the recovery
   speed of the last source that won, which the game side remembers with the saved load, and that source's stages keep
   applying until the load is 0.
3. `LoadRules.uncovered` asks the answers only where there is a level, rate zero included: uncovered starts at 1, each
   reply makes it `uncovered × (1 - share)`, and asking stops at 0.
4. `LoadRules.next` gives the new load. Hold keeps it. Where rate and uncovered share are above 0 it grows by
   rate × uncovered × time; otherwise it falls at the recovery speed the caller passes.
5. A `Stage` applies while the load is at or above its threshold, which is above 0 and at most 1. It can hold potion
   effects, damage, a message and a sound, each added with the method of that name. The sound of the highest stage that
   applies and has one is played at the step that reaches the stage and again after each of its periods, so a sound
   meant once gets a long period. A load that falls below a stage plays nothing then; the lower stage's period starts
   anew. A load that comes back to a stage within 100 ticks of that stage's last sound plays nothing either, so a player at
   the edge of a place is not warned again and again: the sound's period goes on from when it was last played, but the
   sound is not heard before the 100 ticks are over. A first rise, and one after that gap, is heard at once. Death,
   creative and spectator mode end the gap. It is not saved, so a login begins without it.

The game side takes this step once a second for each player, on the server thread, with players spread over the ticks
between. All of one player's challenges are asked in the same tick under one step id. Ids go on from the last one saved
or from the clock, but one can repeat after the clock is set back, or on a login within the same second while a saved
form is kept unread, so compare ids for equality only. The proposed limit is 0.05 ms for each player's step; the challenge probe below measures it.

## Registration

`ChallengeRegistry<E>` keeps sources or answers, one instance for each kind. An entry has a namespaced name of its own,
not the challenge's. Names use `dev.orthlib.api.ticks.ParticipantKey`, the type that names random-tick participants. Entries are ordered by name, a duplicate name
is refused, and the handle returned removes that entry. Any thread may register or remove; a step works on the
snapshot it took, so a change takes effect on the next step.

Other mods register through `dev.orthlib.minecraft.challenge.Challenges`, normally during startup.

| Type | What it is |
| --- | --- |
| `Challenges` | Registers sources and answers, and tells a server-side caller a player's `ChallengeStatus` |
| `ChallengeSource` | Gives the `Reading` for a player and a position |
| `Answer`, `ItemAnswer` | Give the `Cover` for a `Need`; an item answer also gets the stack |
| `Need` | Player, position, challenge, level, whether the load is rising, load, ticks, step id and the uncovered share |
| `BodyPlace` | Head, chest, legs, feet, hands (either one) or inventory (anywhere but worn) |
| `ChallengeStatus` | Load, change per second, uncovered share, level and hold |

General answers are asked first, by name, then the player's stacks: worn, held, carried, and by name within each. OrthLib
lists the stacks before it asks, so one that breaks while paying upsets nothing. That step is still covered.

An answer that covers several challenges and pays once remembers the step id it last paid for. An answer or source that
throws or replies null counts as none for that step. It is logged once, and is asked again for that player after a
minute.

## Special cases

| Case | What happens |
| --- | --- |
| No mod answers | The uncovered share stays 1 |
| Creative, spectator | Every load of the player's is cleared |
| Peaceful | Messages, sounds and effects such as weakness and slowness; never a stage's damage, wither or poison |
| A stage names an instant effect | Never given, in any difficulty; logged once for each stage |
| Two challenges harm at once | Only the one with the most health per tick does |
| Death | Every load starts at zero |
| Logout, another dimension | The load stays as it was |
| The mod of a saved load is absent | Its load is kept unread until the mod is back, the player dies or the player is seen in creative or spectator |

Harm belongs in a stage's `damage`. OrthLib cannot recognise a harmful effect of another mod, so such an effect hurts in
a peaceful world too.

A stage's damage ignores armour. Where a faster harm takes over from a slower one, it waits at most its own period. Its death message is `death.attack.<namespace>.<path>` of the challenge; OrthLib ships
the two for its own challenges.

## Answers from the pack

A pack can make an item or a potion effect answer without code, in `config/orthlib/challenge-answers.json` on the
server. OrthLib writes the file with notes and no entries where there is none, and reads it when a server or a world
starts.

The file is `{ "version": 1, "answers": [ ... ] }`, as in step 4 above. An entry for an item or an ore name gives
`challenge`, `share`, `where` and `spend`, all required. An effect entry gives `challenge` and `share` only.

`where` is a list of `head`, `chest`, `legs`, `feet`, `hands` and `inventory`.

Each entry names exactly one of:

- `item`, with `meta`: a number, or `"any"`.
- `ore`: an ore dictionary name, without `meta`. Which items it names is looked up when the
  file is taken into use, and again when code registers a source or an answer. Which `meta` of such an item matches
  follows the list as it stands, and a listed item that takes damage matches whatever its damage.
- `effect`: a potion id. The entry has no `where` and no `spend`, and covers while the player has the effect.

`spend` holds `everyTicks` and exactly one of the following. The price is taken when a period of `everyTicks` starts,
for all the periods that start in one step, and either all of it or none of it. Where it cannot be paid, nothing is taken
and nothing is covered, save that a step with some paid time left, less than the whole step, is covered in full and uses
that time up. This holds for every kind, durability included.

| Kind | Price | Paid by |
| --- | --- | --- |
| `durability` | Damage points | Each matching stack for itself |
| `items` | A count of the item itself, or of the ore name's items | The entry, once, from all matching stacks |
| `energy` | Forge Energy | Each matching stack for itself |
| `fluid`, with `amount` | Millibuckets of the named fluid | The entry, once, from one matching stack |

- Durability: the last payment may break the item, and only that step is covered. An item without durability cannot
  pay, so its entry is a failing answer. An unbreakable item covers for ever and spends nothing. This is intended: such
  items cannot be made in survival.
- Items and fluid: the time paid for belongs to the player and the entry, not to a stack, so it goes on covering after
  what paid for it is gone, until it runs out. Carried stacks are used before held and worn ones.
- Items: the price may come from several stacks. A used item leaves nothing behind, not even its container item.
- Fluid: the whole price comes from one stack, the first that can give it. The container its fluid handler returns goes
  back into the slot the stack came from. The fluid must be untagged.
- Energy and fluid: a stack of more than one, or one without the capability, cannot pay. Neither can an item that does
  not offer the whole price in one call, one that can only be charged, or a bucket asked for anything but 1,000 mB. A
  handler that offers the price and then gives less is a failing answer.
- An effect costs nothing and is asked before the items, so supplies are spared while it covers in full.

The rest of the file's rules:

- Shares multiply here too: two entries of 0.5 block 75%. Two entries for one item, one for each challenge, each spend
  their own.
- What is left of a period is saved with the player's loads and lasts through a logout. For durability and energy it is
  kept for each of the player's stacks by its order and not by the stack itself.
- Entries with the same target, challenge and places are told apart by their order, so reordering or removing one can
  move or drop up to one period of paid time.
- An entry for an item, by id or by ore name, replaces what code answers for that item and challenge, wherever the player
  has the item. It does not replace a general answer that code registered without naming an item.
- An unknown item, an ore name without items, an unknown effect or an unknown fluid is logged and that entry skipped.
  A file that cannot be read as a whole is logged, and the entries read before stay in use.

## Saved form

The loads are in the player's own data, in the part Forge carries over to a new body: `ForgeData`, `PlayerPersisted`,
`orthlib:challenges`. This is version 1.

| Key | Type | Meaning |
| --- | --- | --- |
| `version` | int | 1 |
| `step` | long | The last step id given out. The next login goes on from it or from the clock in seconds, whichever is larger |
| `loads` | compound | One compound for each challenge with a load above 0, under the challenge's key |
| `loads.<challenge>.load` | double | Above 0, at most 1 |
| `loads.<challenge>.source` | string | The name of the source that won last. Its recovery speed and stages go on applying |
| `timeLeft` | compound | For each pack-file entry that spends, an int array: the ticks already paid for, one number for each stack, or one number for `items` or `fluid` |

An entry's key in `timeLeft` is its item and `meta` or its ore name, then its challenge and places, so editing one of these forgets the rest of its
period. At login, keys the pack file no longer has are dropped, unless the file could not be read.

- A key this version does not know is kept as it was.
- A damaged load or period is logged and starts anew; the others are still read. A damaged load is taken out of the form,
  so it is logged once.
- Without a readable `version` the whole form starts anew. Step ids then go on from the clock in seconds, which is past
  every id used before.
- A form whose `version` is a number above 1, of any type, is left untouched, and so is one too large or too deep to
  read. The loads start at zero, and that session's are not saved.

## What a client is told

One packet on the channel `orthlib` carries a challenge's key and the five values of `ChallengeStatus`. It is sent to
that player only, when the player would see a change: 0.005 of a load, 0.01 of the uncovered share, 1% of the level or
of the speed, or reaching or leaving 0 or 1. A client without OrthLib is sent nothing.

The packet has no version. New data goes at its end behind a new flag bit, which older clients ignore; anything else needs
a packet with a new discriminator, sent only to clients known to have it. A number that is not finite is malformed.

The client's code reads the same values from `Challenges.received()`: a map from challenge to `ChallengeStatus` that
never changes, so ask again for newer values. A challenge that does nothing to the player now is not in it.

## What a player sees

`dev.orthlib.client.challenge`, on the client only. It draws the values received and decides nothing.

**The meter** is a row above the hunger bar and whatever the game and other mods put there: armour of other mods, a
mount's health, the air bubbles. Chat, titles and the action bar's messages are drawn on top of it. The name of an
item just taken in hand is not: a meter that stands as high as that name covers part of it. The meter shows while the
load is above 0 or the player is in a place with the challenge. Several stand one above the other, ordered by key.

| Part | Meaning |
| --- | --- |
| Bar | The load. Its frame turns red from 0.9 |
| Arrow | Up while the load rises, down while it falls, none while it stays |
| Tick mark and pale green frame | Fully covered |
| Shape | A ring for air, a triangle for heat, a diamond for any other |

**The edges of the screen** darken, or redden for heat, from a load of 0.4 and faster near harm. The middle stays clear,
nothing flashes, and they lie beneath the HUD. A player weakens them or turns them off with OrthLib's Config button in
the mod list, or in `config/orthlib/client.cfg`: `edgeStrength`, in percent, 0 for off. A number outside 0 to 100 is used as the nearest of
the two and stays in the file as it is. The file is read when the game starts, so an edit made while the game runs waits
for the next start, and the Config screen overwrites it.

Neither is drawn in creative or spectator, or while the HUD is hidden. No text or shape says what would help, as a game
may have nothing that does.

### A mod's own look

`ChallengeLooks.register` gives a challenge a `ChallengeLook`, from client code. Begin with `ChallengeLook.plain()` and
change what should differ:

| Method | Effect |
| --- | --- |
| `icon` | A 9 by 9 texture in place of the shape, fixed or chosen from the status. Where the choice is null, the plain shape |
| `color` | The colour of the bar and the shape |
| `edges(rgb, from)` | Plain edges of another colour, or from another load |
| `meter(drawing)`, `edges(drawing)` | The mod draws that part itself, from the status and an `Area` |
| `withoutMeter`, `withoutEdges` | That part is not drawn |

Register from client code only, during startup; step 5 above does.

A drawing multiplies its opacity by `area.strength()`, the player's setting for the edges. Edges a mod draws must leave
the middle clear and never flash. Where a challenge has several looks, the first by name is used, and each one
ignored is logged when it is registered. Code of a look that throws is logged once; the plain look takes that part's
place and the mod's is tried again after a minute. A drawing that begins the game's shared vertex buffer and returns
without drawing it counts as having thrown.

A drawing finds blending, textures, the depth test and the alpha test on, lighting off, flat shading and the colour white.
OrthLib puts those back afterwards, and pops matrices left pushed on the model view. Anything else a drawing must leave
as it was: what it sets through `GL11` directly and not through `GlStateManager`, scissor, culling, the active texture
unit, the projection matrix and the translation of the shared buffer. It must never pop more matrices than it pushed.

### A mod's own loop

OrthLib plays the stages' sounds and has no loops. A breathing loop or a heartbeat is an ordinary `MovingSound` of the
mod's that follows the load:

In the loop's `update()`, read `Challenges.received()`, set `donePlaying` once the load is low again, and otherwise set
the volume from the load. Give it a volume above 0 from the start: the game does not start a silent sound.

Start it from a client tick when the load passes your threshold and `SoundHandler.isSoundPlaying` says that the last one
is not playing. Do not go by `donePlaying`: the game never starts a sound while the volume is 0, and so never ends it.

## Challenge probe

`./gradlew challengeProbeBuild` builds a test mod, never part of a release. In a game with a real player it makes the air
thin from x = 100 on and the ground hot from z = 100 on, and writes what the client receives. Its `air_mask` on the head
covers half of the air and its `helmet` all of it. `/challengelook icon`, `own`, `hidden`, `throwing`, `unfinished` and
`plain` change the look; `/challengelook text` hides or shows the written values. On a dedicated server with its driver it logs
stand-in players in, runs the four reference answers, pack-file entries that spend items, energy and fluid, and the
special cases in real time, about four minutes, and measures the step.

| Reference answer, at air 0.026 and 90 seconds to harm | Cost per minute | Time to harm |
| --- | --- | --- |
| Powered helmet, full cover | 1,200 energy | Never while charged; 90 s after it runs out |
| Pack-file mask, half cover | 1,200 durability | 180 s |
| Room with two players | 1,200 energy, once for both | Never inside; 90 s outside |
| Suit against air and heat | 1,200 energy, once for both | Never |
