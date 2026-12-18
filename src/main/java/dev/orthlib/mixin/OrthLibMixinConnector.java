package dev.orthlib.mixin;

import com.cleanroommc.cleanmix.ConditionalMixin;
import org.spongepowered.asm.mixin.connect.IMixinConnector;

/**
 * Registers OrthLib's one Mixin configuration: the vanilla random-tick adapter. CleanMix calls it from the
 * JAR's {@code MixinConnector} manifest attribute before world classes load; it touches no OrthLib API.
 */
public final class OrthLibMixinConnector implements IMixinConnector {

    @Override
    public void connect() {
        ConditionalMixin.of("orthlib.mixins.json").register();
    }
}
