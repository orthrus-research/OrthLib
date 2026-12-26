package com.example.somemod;

import dev.orthlib.api.challenge.StandardChallenges;
import dev.orthlib.client.challenge.ChallengeLook;
import dev.orthlib.client.challenge.ChallengeLooks;

/** Client only: nothing but {@link SomeMod} on a client may name this class. */
final class Look {

    private Look() {
    }

    static void register() {
        ChallengeLooks.register("somemod:air", StandardChallenges.AIR,
            ChallengeLook.plain().color(0x40E0A0).edges(0x102060, 0.2));
    }
}
