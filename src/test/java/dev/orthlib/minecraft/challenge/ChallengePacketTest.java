package dev.orthlib.minecraft.challenge;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ChallengePacketTest {

    /** Stands for the connection, a new one in each test. */
    private final Object server = new Object();

    @AfterEach
    void forget() {
        ChallengePacket.forgetReceived(server);
    }

    private int receive(ChallengePacket sent) {
        var buffer = Unpooled.buffer();
        sent.toBytes(buffer);
        int size = buffer.readableBytes();
        var received = new ChallengePacket();
        received.fromBytes(buffer);
        assertEquals(0, buffer.readableBytes());
        received.receive(server);
        return size;
    }

    @Test
    void theClientHoldsWhatItWasToldUntilToldOtherwise() {
        var air = new ChallengeStatus(0.5, -0.25, 0.75, OptionalDouble.of(0.125), false);
        var heat = new ChallengeStatus(1, 0, 1, OptionalDouble.empty(), true);
        // Not in the order of the keys, which is the order the client keeps.
        receive(new ChallengePacket(StepFixture.HEAT, heat));
        assertTrue(receive(new ChallengePacket(StepFixture.AIR, air)) <= 32);
        assertEquals(Map.of(StepFixture.AIR, air, StepFixture.HEAT, heat), ChallengePacket.received());
        var before = Challenges.received();
        assertEquals(List.of(StepFixture.AIR, StepFixture.HEAT), List.copyOf(before.keySet()));
        assertThrows(UnsupportedOperationException.class, before::clear);
        receive(new ChallengePacket(StepFixture.AIR, null));
        assertEquals(2, before.size(), "what a caller holds never changes");
        assertEquals(Map.of(StepFixture.HEAT, heat), ChallengePacket.received());
    }

    @Test
    void leavingAServerForgetsOnlyWhatThatServerTold() {
        var air = new ChallengeStatus(0.5, 0, 1, OptionalDouble.empty(), false);
        var next = new Object();
        try {
            new ChallengePacket(StepFixture.AIR, air).receive(server);
            new ChallengePacket(StepFixture.HEAT, air).receive(next);
            assertEquals(Map.of(StepFixture.HEAT, air), ChallengePacket.received(), "nothing of the old server is left");
            ChallengePacket.forgetReceived(server);
            assertEquals(Map.of(StepFixture.HEAT, air), ChallengePacket.received(), "the old server's end comes late");
            new ChallengePacket(StepFixture.AIR, air).receive(server);
            assertEquals(Map.of(StepFixture.HEAT, air), ChallengePacket.received(), "its last packet comes later still");
        } finally {
            ChallengePacket.forgetReceived(next);
        }
        assertEquals(Map.of(), ChallengePacket.received());
    }

    private static ByteBuf packet(int flags, float... numbers) {
        var buffer = Unpooled.buffer();
        ByteBufUtils.writeUTF8String(buffer, StepFixture.AIR.key());
        buffer.writeByte(flags);
        for (float number : numbers) buffer.writeFloat(number);
        return buffer;
    }

    @Test
    void aMalformedPacketIsRefused() {
        for (float bad : new float[] {Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            assertThrows(DecoderException.class, () -> new ChallengePacket().fromBytes(packet(1, bad, 0, 1)));
            assertThrows(DecoderException.class, () -> new ChallengePacket().fromBytes(packet(5, 0.5F, 0, 1, bad)));
        }
        var noKey = Unpooled.buffer();
        ByteBufUtils.writeUTF8String(noKey, "air");
        assertThrows(DecoderException.class, () -> new ChallengePacket().fromBytes(noKey));
    }

    @Test
    void aLevelPastAFloatIsSentAsTheLargestFloat() {
        receive(new ChallengePacket(StepFixture.AIR, new ChallengeStatus(1, 0, 1, OptionalDouble.of(1e300), false)));
        assertEquals(OptionalDouble.of(Float.MAX_VALUE), ChallengePacket.received().get(StepFixture.AIR).level());
    }

    @Test
    void whatALaterVersionAddsAtTheEndIsIgnored() {
        var received = new ChallengePacket();
        received.fromBytes(packet(1 | 4 | 64, 0.5F, 0, 1, 0.25F, 7, 8));
        received.receive(server);
        assertEquals(Map.of(StepFixture.AIR, new ChallengeStatus(0.5, 0, 1, OptionalDouble.of(0.25), false)),
            ChallengePacket.received());
    }
}
