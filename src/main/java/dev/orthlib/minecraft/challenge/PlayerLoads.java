package dev.orthlib.minecraft.challenge;

import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.ticks.ParticipantKey;
import dev.orthlib.api.validation.DecodeException;
import dev.orthlib.api.validation.DecodePath;
import dev.orthlib.api.validation.DecodeProblem;
import dev.orthlib.api.validation.DecodeResult;
import dev.orthlib.minecraft.nbt.NbtDecoder;
import dev.orthlib.minecraft.nbt.NbtLimits;
import dev.orthlib.minecraft.nbt.NbtNode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTPrimitive;
import net.minecraft.nbt.NBTTagCompound;
import org.jspecify.annotations.Nullable;

/**
 * One player's saved loads. They are kept in the player's own data, in the part Forge carries over to a new entity
 * ({@link EntityPlayer#PERSISTED_NBT_TAG}), under {@link #TAG}. The form is described in
 * {@code docs/environmental-challenges.md}; a change to it needs a new {@link #VERSION}.
 *
 * <p>What this version does not know stays in the saved data as it was. A form with a later version, or one past the
 * decoder's limits, is not touched at all: the loads then start at zero and are not saved.
 */
final class PlayerLoads {

    static final String TAG = "orthlib:challenges";
    static final int VERSION = 1;

    private static final String VERSION_FIELD = "version";
    private static final String STEP_FIELD = "step";
    private static final String LOADS_FIELD = "loads";
    private static final String LOAD_FIELD = "load";
    private static final String SOURCE_FIELD = "source";
    private static final String TIME_LEFT_FIELD = "timeLeft";

    /** A load above 0 and the source that won last. */
    record Load(double load, ParticipantKey source) {
    }

    private final Map<ChallengeKey, Load> loads = new HashMap<>();
    private final Map<String, int[]> timeLeft = new HashMap<>();
    private final List<DecodeProblem> problems = new ArrayList<>();
    /** The keys of the loads in the form that could be read. */
    private final Set<String> readable = new HashSet<>();
    private final boolean saved;
    private NBTTagCompound form = new NBTTagCompound();
    private long step;

    private PlayerLoads(boolean saved) {
        this.saved = saved;
        // The clock in seconds: at one step a second it is past every id given out before, saved or lost in a crash.
        step = System.currentTimeMillis() / 1000;
    }

    static PlayerLoads read(NBTTagCompound entityData) {
        NBTBase source = entityData.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG).getTag(TAG);
        if (source == null) return new PlayerLoads(true);
        // Before decoding, which would refuse a later form for its size or for the type of its version.
        if (source instanceof NBTTagCompound later && later.getTag(VERSION_FIELD) instanceof NBTPrimitive version
                && version.getDouble() > VERSION) {
            return rejected(false, new DecodeProblem(DecodeProblem.Code.UNSUPPORTED_VERSION,
                DecodePath.ROOT.field(VERSION_FIELD), "A later OrthLib saved this"));
        }
        DecodeResult<PlayerLoads> result = NbtDecoder.decodeVersioned(source, NbtLimits.DEFAULT, VERSION_FIELD,
            Map.of(VERSION, PlayerLoads::readForm));
        return switch (result) {
            case DecodeResult.Success<PlayerLoads> success -> {
                PlayerLoads read = success.value();
                read.form = (NBTTagCompound) source;
                read.dropDamagedLoads();
                yield read;
            }
            case DecodeResult.Rejected<PlayerLoads> rejected ->
                rejected(rejected.problem().code() != DecodeProblem.Code.LIMIT, rejected.problem());
        };
    }

    private static PlayerLoads rejected(boolean saved, DecodeProblem problem) {
        var fresh = new PlayerLoads(saved);
        fresh.problems.add(problem);
        return fresh;
    }

    /** They are among the problems, so they are reported this once and not at every login. */
    private void dropDamagedLoads() {
        if (!form.hasKey(LOADS_FIELD)) return;
        if (!(form.getTag(LOADS_FIELD) instanceof NBTTagCompound all)) {
            form.removeTag(LOADS_FIELD);
            return;
        }
        for (String key : List.copyOf(all.getKeySet())) if (!readable.contains(key)) all.removeTag(key);
    }

    private static PlayerLoads readForm(NbtNode root) throws DecodeException {
        var read = new PlayerLoads(true);
        read.part(() -> {
            NbtNode step = root.field(STEP_FIELD);
            if (step.longValue() < 0) throw step.invalid("A step id is not negative");
            // Ids given out after the last save, before a crash, are not in the form, but the clock is past them.
            read.step = Math.max(step.longValue(), read.step);
        });
        if (root.has(LOADS_FIELD)) read.part(() -> {
            NbtNode all = root.field(LOADS_FIELD);
            for (String key : all.keys()) read.part(() -> read.readLoad(key, all.field(key)));
        });
        if (root.has(TIME_LEFT_FIELD)) read.part(() -> {
            NbtNode all = root.field(TIME_LEFT_FIELD);
            for (String entry : all.keys()) read.part(() -> read.timeLeft.put(entry, all.field(entry).intArray()));
        });
        return read;
    }

    private void readLoad(String key, NbtNode node) throws DecodeException {
        double load = node.field(LOAD_FIELD).doubleValue();
        if (!(load > 0 && load <= 1)) throw node.field(LOAD_FIELD).invalid("A saved load is above 0 and at most 1");
        String source = node.field(SOURCE_FIELD).string();
        try {
            loads.put(new ChallengeKey(key), new Load(load, new ParticipantKey(source)));
            readable.add(key);
        } catch (IllegalArgumentException notAName) {
            throw node.invalid("Not the name of a challenge or a source");
        }
    }

    private interface Part {
        void read() throws DecodeException;
    }

    /** One damaged part is noted and left out; the others are still read. */
    private void part(Part part) {
        try {
            part.read();
        } catch (DecodeException damaged) {
            problems.add(damaged.problem());
        }
    }

    /** What could not be read, each once. */
    List<DecodeProblem> problems() {
        return List.copyOf(problems);
    }

    /** Whether these loads are written back: not where the form there is kept, as a later version's is. */
    boolean saved() {
        return saved;
    }

    long nextStep() {
        return ++step;
    }

    @Nullable Load get(ChallengeKey challenge) {
        return loads.get(challenge);
    }

    double load(ChallengeKey challenge) {
        Load load = loads.get(challenge);
        return load == null ? 0 : load.load();
    }

    /** A load of 0 is not kept, and neither is its source. */
    void set(ChallengeKey challenge, double load, ParticipantKey source) {
        NBTTagCompound all = form.getCompoundTag(LOADS_FIELD);
        if (load > 0) {
            loads.put(challenge, new Load(load, source));
            NBTTagCompound one = all.getCompoundTag(challenge.key());
            one.setDouble(LOAD_FIELD, load);
            one.setString(SOURCE_FIELD, source.key());
            all.setTag(challenge.key(), one);
            form.setTag(LOADS_FIELD, all);
        } else if (loads.remove(challenge) != null) {
            all.removeTag(challenge.key());
        }
    }

    /**
     * The ticks already paid for by the given stack of a pack-file entry, counted among that entry's stacks. An entry
     * that spends items or fluid pays once for the player, as stack 0.
     */
    int timeLeft(String entry, int stack) {
        int[] left = timeLeft.get(entry);
        return left == null || stack >= left.length ? 0 : Math.max(0, left[stack]);
    }

    void setTimeLeft(String entry, int stack, int ticks) {
        int[] before = timeLeft.getOrDefault(entry, new int[0]);
        if (ticks == timeLeft(entry, stack)) return;
        int[] left = Arrays.copyOf(before, Math.max(before.length, stack + 1));
        left[stack] = ticks;
        NBTTagCompound all = form.getCompoundTag(TIME_LEFT_FIELD);
        if (Arrays.stream(left).allMatch(none -> none == 0)) {
            timeLeft.remove(entry);
            all.removeTag(entry);
        } else {
            timeLeft.put(entry, left);
            all.setIntArray(entry, left);
        }
        form.setTag(TIME_LEFT_FIELD, all);
    }

    /** Drops the paid time of entries that are not among the given ones. */
    void keepTimeLeft(Set<String> entries) {
        timeLeft.keySet().retainAll(entries);
        if (!(form.getTag(TIME_LEFT_FIELD) instanceof NBTTagCompound all)) return;
        for (String entry : List.copyOf(all.getKeySet())) if (!entries.contains(entry)) all.removeTag(entry);
        if (all.isEmpty()) form.removeTag(TIME_LEFT_FIELD);
    }

    /** Every load to zero, those of absent mods and unreadable ones included. The step ids go on. */
    void clear() {
        loads.clear();
        timeLeft.clear();
        form.removeTag(LOADS_FIELD);
        form.removeTag(TIME_LEFT_FIELD);
    }

    void write(NBTTagCompound entityData) {
        if (!saved) return;
        form.setInteger(VERSION_FIELD, VERSION);
        form.setLong(STEP_FIELD, step);
        NBTTagCompound persisted = entityData.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
        persisted.setTag(TAG, form);
        entityData.setTag(EntityPlayer.PERSISTED_NBT_TAG, persisted);
    }

    static boolean isSaved(NBTTagCompound entityData) {
        return entityData.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG).hasKey(TAG);
    }
}
