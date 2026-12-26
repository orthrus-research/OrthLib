package dev.orthlib.client.challenge;

import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.challenge.ChallengeRegistry;
import dev.orthlib.api.ticks.ParticipantKey;
import dev.orthlib.minecraft.challenge.Challenges;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Where a mod gives a challenge a look of its own. <b>Version 0.1: this may still change.</b> Client side only, so call
 * it from client code. What to draw or play from is {@link Challenges#received()}.
 *
 * <pre>{@code ChallengeLooks.register("somemod:air_look", StandardChallenges.AIR, ChallengeLook.plain()
 *     .icon(status -> status.load() < 0.5 ? FULL : EMPTY)
 *     .edges(0x000000, 0.9));}</pre>
 */
public final class ChallengeLooks {

    static final Looks LOOKS = new Looks(LogManager.getLogger("OrthLib challenges"), Minecraft::getSystemTime);

    private ChallengeLooks() {
    }

    /**
     * Gives a challenge a look, from any thread and at any time. Where a challenge has several, the first by name is
     * used, and each one ignored is logged as it is registered. Code of the look that throws is logged once, and the
     * plain look takes its place for a minute. So is a drawing that begins the game's shared vertex buffer and returns
     * without drawing it.
     *
     * @param name a namespaced name of the look's own, such as {@code somemod:air_look}
     * @return removes the look
     * @throws IllegalArgumentException if the name is taken or malformed
     */
    public static Challenges.Registration register(String name, ChallengeKey challenge, ChallengeLook look) {
        return LOOKS.register(name, challenge, look);
    }

    /** The parts of a look that run a mod's code. */
    enum Part { ICON, METER, EDGES }

    /** A look in use, and which of its parts failed. Client thread only, apart from its making. */
    static final class InUse {

        final ChallengeKey challenge;
        final ChallengeLook look;
        private final String name;
        private final Map<Part, Long> pausedAt = new EnumMap<>(Part.class);
        private boolean logged;

        InUse(String name, ChallengeKey challenge, ChallengeLook look) {
            this.name = name;
            this.challenge = Objects.requireNonNull(challenge);
            this.look = Objects.requireNonNull(look);
        }
    }

    /** The looks by name, and the care for those that throw. */
    static final class Looks {

        private static final long PAUSE_MILLIS = 60_000;

        private final ChallengeRegistry<InUse> looks = new ChallengeRegistry<>();
        private final Logger log;
        private final LongSupplier millis;

        Looks(Logger log, LongSupplier millis) {
            this.log = log;
            this.millis = millis;
        }

        synchronized Challenges.Registration register(String name, ChallengeKey challenge, ChallengeLook look) {
            var added = new InUse(name, challenge, look);
            var registration = looks.register(new ParticipantKey(name), added);
            var all = looks.snapshot().stream().map(ChallengeRegistry.Entry::value)
                .filter(other -> other.challenge.equals(challenge)).toList();
            if (all.size() > 1) {
                // Either the new one is ignored, or the one used until now.
                InUse ignored = all.getFirst() == added ? all.get(1) : added;
                log.warn("{} has more than one look. {} is used, the first by name, and {} is ignored", challenge.key(),
                    all.getFirst().name, ignored.name);
            }
            return registration::close;
        }

        InUse of(ChallengeKey challenge) {
            for (var entry : looks.snapshot()) if (entry.value().challenge.equals(challenge)) return entry.value();
            return new InUse("", challenge, ChallengeLook.plain());
        }

        /**
         * Runs a mod's code for one part of its look.
         *
         * @return whether it worked. If not, the plain part is to be drawn
         */
        boolean run(InUse look, Part part, Runnable code) {
            Long since = look.pausedAt.get(part);
            if (since != null) {
                if (millis.getAsLong() - since < PAUSE_MILLIS) return false;
                look.pausedAt.remove(part);
            }
            Throwable failure;
            try {
                code.run();
                return true;
            } catch (Exception | LinkageError thrown) {
                failure = thrown;
            }
            look.pausedAt.put(part, millis.getAsLong());
            if (!look.logged) {
                look.logged = true;
                log.error("The look {} of {} failed at its {}. The plain one takes its place, and it is tried again after "
                    + "a minute. Later failures are not logged", look.name, look.challenge.key(),
                    part.name().toLowerCase(Locale.ROOT), failure);
            }
            return false;
        }
    }
}
