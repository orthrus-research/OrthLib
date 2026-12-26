package dev.orthlib.minecraft.challenge;

import dev.orthlib.api.challenge.Cover;
import net.minecraft.item.ItemStack;

/**
 * An answer given by an item the player wears, holds or carries. Registered with {@link Challenges#answerItem}. It
 * makes the same promise as an {@link Answer}, and is asked at most once per stack, challenge and step.
 *
 * <p>The stack is the player's own, not a copy, so paying from it works. It may be used up or break while paying: the
 * step it paid for is still covered.
 */
@FunctionalInterface
public interface ItemAnswer {

    Cover cover(Need need, ItemStack stack);
}
