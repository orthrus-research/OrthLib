package dev.orthlib.minecraft.challenge;

import dev.orthlib.api.challenge.ChallengeKey;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.TreeMap;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import org.jspecify.annotations.Nullable;

/**
 * Tells one client what one challenge does to its player, or that it no longer does anything. Public only because the
 * network layer makes it; it is no part of the API.
 *
 * <p>The packet has no version, and server and client may have different versions of OrthLib. So what is here never
 * changes its place or meaning. New data goes at the end behind a new flag bit, which an older client ignores together
 * with the bytes after those it knows. Anything else needs a packet with a discriminator of its own, sent only to
 * clients known to have it, since a client without it cannot read it.
 */
public final class ChallengePacket implements IMessage {

    private static final int PRESENT = 1;
    private static final int HOLD = 2;
    private static final int LEVEL = 4;

    /** What this client was told last, by key. Replaced as a whole, as it is read for every frame and told of rarely. */
    private static volatile Map<ChallengeKey, ChallengeStatus> received = Map.of();

    /** The handler of the connection that {@link #received} came through. Client thread only. */
    private static @Nullable Object receivedFrom;
    /** That of the connection left last. Weak, as it holds a world. Client thread only. */
    private static WeakReference<@Nullable Object> left = new WeakReference<>(null);

    private @Nullable ChallengeKey challenge;
    private @Nullable ChallengeStatus status;

    /** For the network layer. */
    public ChallengePacket() {
    }

    ChallengePacket(ChallengeKey challenge, @Nullable ChallengeStatus status) {
        this.challenge = challenge;
        this.status = status;
    }

    static Map<ChallengeKey, ChallengeStatus> received() {
        return received;
    }

    /**
     * On the client's own thread, once a connection has ended. What a new connection has told already stays, and nothing
     * more is taken from the old one.
     */
    static void forgetReceived(Object connection) {
        left = new WeakReference<>(connection);
        if (receivedFrom != connection) return;
        receivedFrom = null;
        received = Map.of();
    }

    private static void receive(Object connection, ChallengeKey challenge, @Nullable ChallengeStatus status) {
        if (left.refersTo(connection)) return;
        var next = new TreeMap<ChallengeKey, ChallengeStatus>();
        if (receivedFrom == connection) next.putAll(received);
        receivedFrom = connection;
        if (status == null) next.remove(challenge);
        else next.put(challenge, status);
        received = Collections.unmodifiableMap(next);
    }

    /** On the client's own thread. */
    void receive(Object connection) {
        if (challenge != null) receive(connection, challenge, status);
    }

    @Override
    public void toBytes(ByteBuf buffer) {
        if (challenge == null) throw new IllegalStateException("An empty challenge packet is never sent");
        ByteBufUtils.writeUTF8String(buffer, challenge.key());
        if (status == null) {
            buffer.writeByte(0);
            return;
        }
        buffer.writeByte(PRESENT | (status.hold() ? HOLD : 0) | (status.level().isPresent() ? LEVEL : 0));
        buffer.writeFloat((float) status.load());
        buffer.writeFloat((float) status.changePerSecond());
        buffer.writeFloat((float) status.uncovered());
        if (status.level().isPresent()) buffer.writeFloat(finite(status.level().getAsDouble()));
    }

    /** A level may be past what a float holds, and the client refuses what is not finite. */
    private static float finite(double level) {
        return (float) Math.clamp(level, -Float.MAX_VALUE, Float.MAX_VALUE);
    }

    @Override
    public void fromBytes(ByteBuf buffer) {
        try {
            challenge = new ChallengeKey(ByteBufUtils.readUTF8String(buffer));
        } catch (IllegalArgumentException notAKey) {
            throw new DecoderException("Not a challenge", notAKey);
        }
        int flags = buffer.readByte();
        if ((flags & PRESENT) == 0) return;
        double load = readFinite(buffer);
        double change = buffer.readFloat();
        double uncovered = buffer.readFloat();
        var level = (flags & LEVEL) == 0 ? OptionalDouble.empty() : OptionalDouble.of(readFinite(buffer));
        status = new ChallengeStatus(load, change, uncovered, level, (flags & HOLD) != 0);
    }

    private static double readFinite(ByteBuf buffer) {
        float value = buffer.readFloat();
        if (!Float.isFinite(value)) throw new DecoderException("Not a finite number: " + value);
        return value;
    }
}
