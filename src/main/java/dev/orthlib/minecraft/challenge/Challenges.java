package dev.orthlib.minecraft.challenge;

import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.challenge.ChallengeRegistry;
import dev.orthlib.api.challenge.Stage;
import dev.orthlib.api.ticks.ParticipantKey;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Where other mods take part in environmental challenges. <b>Version 0.1: this may still change.</b>
 *
 * <p>Register normally during startup; any thread may, at any time, and it takes effect on each player's next step.
 * Every registration has a namespaced name of its own, such as {@code somemod:mask_air}, which must not change between
 * versions of a mod: a source's is saved with the loads. The lease returned removes the registration.
 *
 * <pre>{@code Challenges.answerItem("somemod:mask", MASK, BodyPlace.HEAD, StandardChallenges.AIR, (need, stack) -> {
 *     stack.damageItem(need.ticks(), need.player());
 *     return Cover.blocks(0.5);
 * });}</pre>
 */
public final class Challenges {

    static final Logger LOG = LogManager.getLogger("OrthLib challenges");
    static final AnswerFile FILE = new AnswerFile(LOG);

    private static final ChallengeRegistry<ChallengeStep.Source> SOURCES = new ChallengeRegistry<>();
    private static final ChallengeRegistry<ChallengeStep.General> GENERAL = new ChallengeRegistry<>();
    private static final ChallengeRegistry<ChallengeStep.OfItem> ITEMS = new ChallengeRegistry<>();

    static final ChallengeStep STEP =
        new ChallengeStep(SOURCES, GENERAL, ITEMS, FILE::entries, FILE::ids, new ChallengeService.ServerGame(),
            LOG);

    /** Removes what was registered. Closing it again does nothing. */
    public interface Registration extends AutoCloseable {

        @Override
        void close();
    }

    private Challenges() {
    }

    /**
     * Registers the source of one challenge, for the mod that owns the place.
     *
     * @param recoveryPerSecond the share of a full load a player loses each second while the load falls, 0 or more
     * @param stages what happens as the load grows, in any order
     * @throws IllegalArgumentException if the name is taken or malformed, or the recovery is negative or not finite
     */
    public static Registration source(String name, ChallengeKey challenge, double recoveryPerSecond, List<Stage> stages,
            ChallengeSource source) {
        Objects.requireNonNull(challenge);
        Objects.requireNonNull(source);
        if (!(recoveryPerSecond >= 0 && Double.isFinite(recoveryPerSecond))) {
            throw new IllegalArgumentException("A recovery speed is 0 or more and finite: " + recoveryPerSecond);
        }
        return SOURCES.register(new ParticipantKey(name),
            new ChallengeStep.Source(challenge, source, recoveryPerSecond, stages))::close;
    }

    /**
     * Registers a general answer. They are asked before the item answers, so that a powered room spares the player's own
     * supplies.
     *
     * @throws IllegalArgumentException if the name is taken or malformed
     */
    public static Registration answer(String name, ChallengeKey challenge, Answer answer) {
        Objects.requireNonNull(challenge);
        Objects.requireNonNull(answer);
        return GENERAL.register(new ParticipantKey(name), new ChallengeStep.General(challenge, answer))::close;
    }

    /** As {@link #answerItem(String, Item, Set, ChallengeKey, ItemAnswer)}, for one place. */
    public static Registration answerItem(String name, Item item, BodyPlace place, ChallengeKey challenge,
            ItemAnswer answer) {
        return answerItem(name, item, Set.of(place), challenge, answer);
    }

    /**
     * Registers an answer given by the stacks of an item in the given places. Worn stacks are asked first, then held,
     * then carried ones. An entry in the pack's own file for the item, by id or ore name, replaces this answer for that
     * challenge.
     *
     * @throws IllegalArgumentException if the name is taken or malformed, or there is no place
     */
    public static Registration answerItem(String name, Item item, Set<BodyPlace> places, ChallengeKey challenge,
            ItemAnswer answer) {
        Objects.requireNonNull(item);
        Objects.requireNonNull(challenge);
        Objects.requireNonNull(answer);
        if (places.isEmpty()) throw new IllegalArgumentException("An item answer needs a place on the body");
        return ITEMS.register(new ParticipantKey(name),
            new ChallengeStep.OfItem(challenge, item, Set.copyOf(places), answer))::close;
    }

    /**
     * What a challenge did to a player in the player's last step. Empty where it does nothing, and before the first step
     * after a login.
     *
     * @throws IllegalStateException if called off the server thread
     */
    public static Optional<ChallengeStatus> status(EntityPlayerMP player, ChallengeKey challenge) {
        Objects.requireNonNull(challenge);
        if (!player.getServerWorld().getMinecraftServer().isCallingFromMinecraftThread()) {
            throw new IllegalStateException("Challenges are read only on the server thread");
        }
        return STEP.status(player, challenge);
    }

    /**
     * What the server last told this client about its own player, in the order of the keys: only the challenges that do
     * something to the player now. A mod's own drawing or sound loop reads it, for each frame or tick if it likes. The
     * map never changes; ask again for newer values. Empty outside a world and on a dedicated server.
     */
    public static Map<ChallengeKey, ChallengeStatus> received() {
        return ChallengePacket.received();
    }
}
