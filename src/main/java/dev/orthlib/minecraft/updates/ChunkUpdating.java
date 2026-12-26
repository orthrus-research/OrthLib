package dev.orthlib.minecraft.updates;

import java.io.IOException;
import net.minecraft.network.PacketBuffer;

/**
 * A tile entity whose updates {@link ChunkUpdates} sends. It owns its queue; OrthLib only says when.
 *
 * <p>In a world tick OrthLib calls, on the server thread and only for a marked position:
 * <ol>
 * <li>{@link #sealUpdates} at the start of the tick;
 * <li>{@link #writeSealedUpdates} at its end, only if a player receives it;
 * <li>{@link #clearSealedUpdates} right after, whether or not a player did.
 * </ol>
 *
 * <p>The object of steps 2 and 3 is the one then at the position, not always the one sealed. A tile entity that replaces
 * another between the steps and takes over its queue takes over how much of it is sealed as well, and nothing is
 * late. One that takes over nothing has nothing sealed, writes nothing, and marks its position for its own updates.
 */
public interface ChunkUpdating {

    /** Notes that everything queued by now is due. What is queued later waits for the next seal. */
    void sealUpdates();

    /**
     * Writes what is sealed, in the order it was queued, and keeps it. Writes nothing if nothing is sealed. The bytes are
     * written once and shared by every player who has the chunk. If this throws, nothing of this tile entity is sent.
     */
    void writeSealedUpdates(PacketBuffer out);

    /**
     * Removes what is sealed from the queue. Without a receiver it is dropped too: a player who comes later gets the whole
     * state with the chunk, from {@code getUpdateTag}.
     */
    void clearSealedUpdates();

    /**
     * On the client's thread, reads what {@link #writeSealedUpdates} wrote. The buffer ends where this tile entity's
     * bytes end. If this throws or leaves bytes unread, OrthLib logs it and goes on with the next tile entity.
     *
     * <p>Now and then an update arrives that the chunk's data already held, so it must be harmless to read one twice: set
     * a value, do not add to it. An older value can also follow a newer one: if the game sends the tile entity's own packet
     * or the whole chunk again during the tick, that holds changes made after the seal, and what was sealed arrives
     * after it. The newer value comes again with the next tick's updates. A reader that acts on a change, with a sound for
     * example, can so act on the step back and on the return. To prevent it, number the changes, put the number in
     * {@code getUpdateTag} as well, and skip a change that is not newer than what is shown.
     */
    void readUpdates(PacketBuffer in) throws IOException;
}
