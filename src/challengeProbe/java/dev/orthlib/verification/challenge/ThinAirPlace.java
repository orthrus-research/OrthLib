package dev.orthlib.verification.challenge;

import dev.orthlib.api.challenge.Cover;
import dev.orthlib.api.challenge.Reading;
import dev.orthlib.api.challenge.Stage;
import dev.orthlib.api.challenge.StandardChallenges;
import dev.orthlib.minecraft.challenge.BodyPlace;
import dev.orthlib.minecraft.challenge.Challenges;
import java.util.List;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Places for a real player to try: the air is thin from x = 100 on and it is hot from z = 100 on, and each does harm
 * after a minute there. On the head, the probe's mask covers half of the air and its helmet all of it. The stages name
 * wither and poison beside weakness, so that a peaceful world has something to hold back. The log tells of each harm.
 */
final class ThinAirPlace {

    private static final Logger LOG = LogManager.getLogger("OrthLib Challenge Probe");
    private static final int BEGINS_AT_X = 100;
    private static final int BEGINS_AT_Z = 100;
    private static final String MESSAGE = ChallengeProbeMod.MOD_ID + ".thin_air.";

    private ThinAirPlace() {
    }

    static void open() {
        Challenges.source("probe:thin_air_place", StandardChallenges.AIR, 1.0 / 10,
            List.of(Stage.at(0.25).message(MESSAGE + 1).sound("minecraft:block.note.bell", 1, 1, 6000),
                Stage.at(0.5).message(MESSAGE + 2).effect("minecraft:weakness", 1).effect("minecraft:slowness", 1),
                Stage.at(0.75).message(MESSAGE + 3).sound("minecraft:block.note.pling", 1, 1, 200)
                    .effect("minecraft:wither", 1).effect("minecraft:poison", 1),
                Stage.at(1).message(MESSAGE + 4).damage(2, 40)),
            (player, where) -> player.posX < BEGINS_AT_X ? Reading.nothing() : Reading.of(0.02, 1.0 / 60));
        Challenges.source("probe:hot_place", StandardChallenges.HEAT, 1.0 / 10, List.of(Stage.at(1).damage(1, 40)),
            (player, where) -> player.posZ < BEGINS_AT_Z ? Reading.nothing() : Reading.of(80, 1.0 / 60));
        Challenges.answerItem("probe:place_mask", ChallengeProbeMod.MASK, BodyPlace.HEAD, StandardChallenges.AIR,
            (need, stack) -> Cover.blocks(0.5));
        Challenges.answerItem("probe:place_helmet", ChallengeProbeMod.HELMET, BodyPlace.HEAD, StandardChallenges.AIR,
            (need, stack) -> Cover.full());
    }

    @SubscribeEvent
    public static void harmed(LivingDamageEvent event) {
        if (event.getEntityLiving() instanceof EntityPlayerMP player) {
            LOG.info("{} is harmed by {}: {} of {} health, {}", player.getName(), event.getSource().getDamageType(),
                event.getAmount(), player.getHealth(), player.world.getDifficulty());
        }
    }
}
