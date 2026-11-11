package dev.orthlib.testkit.mixin.fixture.mixin;

import dev.orthlib.testkit.mixin.fixture.Other;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Names a method the target does not have; its configuration requires every injector. */
@Mixin(Other.class)
public abstract class BrokenMixin {
    @Inject(method = "absent", at = @At("HEAD"))
    private void fixture$absent(CallbackInfo callback) {
    }
}
