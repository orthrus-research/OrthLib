package dev.orthlib.minecraft.challenge;

import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.challenge.ChallengeRegistry;
import dev.orthlib.api.challenge.Reading;
import dev.orthlib.api.challenge.Stage;
import dev.orthlib.api.challenge.StandardChallenges;
import dev.orthlib.api.ticks.ParticipantKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.message.AbstractMessageFactory;
import org.apache.logging.log4j.message.Message;
import org.apache.logging.log4j.message.ParameterizedMessage;
import org.apache.logging.log4j.spi.AbstractLogger;
import org.apache.logging.log4j.spi.ExtendedLoggerWrapper;
import org.jspecify.annotations.Nullable;

/** The step with its own registries and a game that only writes down what it is told. */
final class StepFixture {

    static final ChallengeKey AIR = StandardChallenges.AIR;
    static final ChallengeKey HEAT = StandardChallenges.HEAT;
    /** Air of 0.026 that harms in 90 seconds, as in the reference answers. */
    static final Reading THIN = Reading.of(0.026, 1.0 / 90);

    record Shown(EntityPlayerMP player, ChallengeKey challenge, @Nullable ChallengeStatus status) {
    }

    final ChallengeRegistry<ChallengeStep.Source> sources = new ChallengeRegistry<>();
    final ChallengeRegistry<ChallengeStep.General> general = new ChallengeRegistry<>();
    final ChallengeRegistry<ChallengeStep.OfItem> items = new ChallengeRegistry<>();
    List<AnswerFile.Entry> file = List.of();
    /** Empty as after a pack file with an error. */
    Optional<Set<String>> fileIds = Optional.empty();
    boolean peaceful;
    final List<Shown> shown = new ArrayList<>();
    final List<Stage.Sound> sounds = new ArrayList<>();
    final Log log = new Log();
    ChallengeStep step = newStep();

    /** As after a restart of the server: nothing but the players' data is left. */
    ChallengeStep newStep() {
        return new ChallengeStep(sources, general, items, () -> file, () -> fileIds, new ChallengeStep.Game() {
            @Override
            public boolean peaceful(EntityPlayerMP player) {
                return peaceful;
            }

            @Override
            public void show(EntityPlayerMP player, ChallengeKey challenge, @Nullable ChallengeStatus status) {
                shown.add(new Shown(player, challenge, status));
            }

            @Override
            public void play(EntityPlayerMP player, Stage.Sound sound) {
                sounds.add(sound);
            }
        }, log);
    }

    ChallengeRegistry.Registration source(String name, ChallengeKey challenge, ChallengeSource source, Stage... stages) {
        return source(name, challenge, 0.1, source, stages);
    }

    ChallengeRegistry.Registration source(String name, ChallengeKey challenge, double recovery, ChallengeSource source,
                                          Stage... stages) {
        return sources.register(new ParticipantKey(name),
            new ChallengeStep.Source(challenge, source, recovery, List.of(stages)));
    }

    /** Thin air everywhere, which harms at a full load. */
    void thinAir() {
        source("place:air", AIR, (player, position) -> THIN, Stage.at(1).damage(2, 80));
    }

    void answer(String name, ChallengeKey challenge, Answer answer) {
        general.register(new ParticipantKey(name), new ChallengeStep.General(challenge, answer));
    }

    void answerItem(String name, Item item, BodyPlace place, ChallengeKey challenge, ItemAnswer answer) {
        items.register(new ParticipantKey(name), new ChallengeStep.OfItem(challenge, item, Set.of(place), answer));
    }

    void seconds(int seconds, EntityPlayerMP... players) {
        for (int tick = 0; tick < seconds * 20; tick++) step.tick(List.of(players));
    }

    /** The seconds until the player is first harmed, or -1 if that does not happen within the limit. */
    int secondsToHarm(TestPlayer player, int limit) {
        for (int second = 1; second <= limit; second++) {
            seconds(1, player);
            if (!player.hurts.isEmpty()) return second;
        }
        return -1;
    }

    double load(EntityPlayerMP player, ChallengeKey challenge) {
        return PlayerLoads.read(player.getEntityData()).load(challenge);
    }

    static final class Log extends ExtendedLoggerWrapper {

        private static final long serialVersionUID = 1;
        final transient List<String> lines = new ArrayList<>();

        Log() {
            super((AbstractLogger) LogManager.getLogger("challenge test"), "challenge test", ParameterizedMessages.ALL);
        }

        @Override
        public void logMessage(String caller, org.apache.logging.log4j.Level level,
                org.apache.logging.log4j.Marker marker, Message message, Throwable thrown) {
            lines.add(level + " " + message.getFormattedMessage());
        }
    }

    private static final class ParameterizedMessages extends AbstractMessageFactory {

        private static final long serialVersionUID = 1;
        static final ParameterizedMessages ALL = new ParameterizedMessages();

        @Override
        public Message newMessage(String message, Object... parameters) {
            return new ParameterizedMessage(message, parameters);
        }
    }
}
