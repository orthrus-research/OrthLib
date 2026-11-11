package dev.orthlib.testkit.mixin.fixture.mixin;

import com.llamalad7.mixinextras.expression.Definition;
import com.llamalad7.mixinextras.expression.Expression;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.orthlib.testkit.mixin.fixture.Subject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** One injector of each kind the stack uses. */
@Mixin(Subject.class)
public abstract class SubjectMixin {
    @Inject(method = "name", at = @At("HEAD"))
    private void fixture$named(CallbackInfoReturnable<String> result) {
    }

    @WrapOperation(method = "name",
        at = @At(value = "INVOKE", target = "Ldev/orthlib/testkit/mixin/fixture/Subject;describe(I)Ljava/lang/String;"))
    private String fixture$describe(Subject subject, int number, Operation<String> original) {
        return original.call(subject, number + 1);
    }

    @ModifyExpressionValue(method = "clamp", at = @At(value = "CONSTANT", args = "intValue=255"))
    private int fixture$ceiling(int ceiling) {
        return ceiling * 2;
    }

    @Expression("? >= @(0)")
    @ModifyExpressionValue(method = "clamp", at = @At("MIXINEXTRAS:EXPRESSION"))
    private int fixture$floor(int zero) {
        return zero - 64;
    }

    @Definition(id = "slots", field = "Ldev/orthlib/testkit/mixin/fixture/Subject;slots:[I")
    @Expression("this.slots[?]")
    @WrapOperation(method = "slot", at = @At("MIXINEXTRAS:EXPRESSION"))
    private int fixture$slot(int[] slots, int index, Operation<Integer> original) {
        return original.call(slots, index);
    }

    @WrapOperation(method = "span",
        at = @At(value = "FIELD", target = "Ldev/orthlib/testkit/mixin/fixture/Subject;limit:I"))
    private int fixture$limit(Subject subject, Operation<Integer> original) {
        return original.call(subject);
    }
}
