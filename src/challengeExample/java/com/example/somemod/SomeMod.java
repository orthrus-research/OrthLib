package com.example.somemod;

import dev.orthlib.api.challenge.Cover;
import dev.orthlib.api.challenge.Reading;
import dev.orthlib.api.challenge.Stage;
import dev.orthlib.api.challenge.StandardChallenges;
import dev.orthlib.minecraft.challenge.BodyPlace;
import dev.orthlib.minecraft.challenge.Challenges;
import java.util.List;
import net.minecraft.init.Items;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;

/**
 * The example of docs/environmental-challenges.md: the air is thin deep down, and an iron helmet stands in for a mask.
 */
@Mod(modid = SomeMod.MOD_ID, name = "Some Mod", version = "1", dependencies = "required-after:orthlib")
public final class SomeMod {

    public static final String MOD_ID = "somemod";

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        danger();
        mask();
        if (event.getSide().isClient()) Look.register();
    }

    private static void danger() {
        Challenges.source("somemod:deep_air", StandardChallenges.AIR, 1.0 / 30,
            List.of(
                Stage.at(0.25).message("somemod.deep_air.thin").sound("minecraft:block.note.bell", 1, 1, 200),
                Stage.at(0.5).effect("minecraft:weakness", 1),
                Stage.at(1).message("somemod.deep_air.choking").damage(2, 40)),
            (player, feet) -> feet.getY() < 32 ? Reading.of(0.1, 1.0 / 60) : Reading.nothing());
    }

    private static void mask() {
        Challenges.answerItem("somemod:mask", Items.IRON_HELMET, BodyPlace.HEAD, StandardChallenges.AIR,
            (need, stack) -> {
                stack.damageItem(1, need.player()); // The price of this step, about a second.
                return Cover.blocks(0.5);
            });
    }
}
