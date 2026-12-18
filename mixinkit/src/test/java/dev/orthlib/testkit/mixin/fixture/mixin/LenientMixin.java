package dev.orthlib.testkit.mixin.fixture.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.orthlib.testkit.mixin.fixture.Other;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Looks for a constant the target does not use; its configuration requires nothing, so Mixin stays silent. */
@Mixin(Other.class)
public abstract class LenientMixin {
    @ModifyExpressionValue(method = "value", at = @At(value = "CONSTANT", args = "intValue=12345"))
    private int fixture$never(int constant) {
        return constant;
    }
}
