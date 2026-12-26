package dev.orthlib.minecraft.challenge;

import dev.orthlib.api.challenge.Reading;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.BlockPos;

/**
 * Says how bad one challenge is where a player stands. Registered with {@link Challenges#source} by the mod that owns
 * the place.
 *
 * <p>It is called on the server thread once per player and step, and must not load chunks. An exception or a null
 * reading counts as nothing here. It is logged once, and the source is asked again for that player after a minute.
 */
@FunctionalInterface
public interface ChallengeSource {

    /** @param position the block the player's feet are in */
    Reading read(EntityPlayerMP player, BlockPos position);
}
