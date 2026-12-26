package dev.orthlib.minecraft.challenge;

import java.util.List;
import java.util.Optional;

/**
 * Where on a player an item counts. The places are named constants and not an enum, so that later versions can add more
 * without breaking a switch.
 */
public final class BodyPlace {

    public static final BodyPlace HEAD = new BodyPlace("head");
    public static final BodyPlace CHEST = new BodyPlace("chest");
    public static final BodyPlace LEGS = new BodyPlace("legs");
    public static final BodyPlace FEET = new BodyPlace("feet");
    /** Held in either hand. */
    public static final BodyPlace HANDS = new BodyPlace("hands");
    /** Carried anywhere but worn: the whole main inventory with the hotbar, and what is in either hand. */
    public static final BodyPlace INVENTORY = new BodyPlace("inventory");

    private static final List<BodyPlace> ALL = List.of(HEAD, CHEST, LEGS, FEET, HANDS, INVENTORY);

    private final String name;

    private BodyPlace(String name) {
        this.name = name;
    }

    /** The place's name in the pack file. */
    public String name() {
        return name;
    }

    public static Optional<BodyPlace> named(String name) {
        return ALL.stream().filter(place -> place.name.equals(name)).findFirst();
    }

    @Override
    public String toString() {
        return name;
    }
}
