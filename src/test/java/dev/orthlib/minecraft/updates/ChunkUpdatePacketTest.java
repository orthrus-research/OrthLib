package dev.orthlib.minecraft.updates;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

class ChunkUpdatePacketTest {

    @Test
    void theBufferHoldsTheBytesAndNoSpareRoomForForgeToSend() {
        for (int size : new int[] {0, 1, 255, 256, 257, 300_000}) {
            byte[] bytes = new byte[size];
            for (int i = 0; i < size; i++) bytes[i] = (byte) (i * 31);
            var buffer = Unpooled.buffer();
            buffer.writeByte(0);
            new ChunkUpdatePacket(bytes).toBytes(buffer);
            assertEquals(size + 1, buffer.array().length);
            assertEquals(0, buffer.readByte());
            var received = new ChunkUpdatePacket();
            received.fromBytes(buffer);
            assertArrayEquals(bytes, received.bytes());
            assertEquals(0, buffer.readableBytes());
        }
    }

    @Test
    void cubatureWithoutTheAdapterIsNotServed() {
        assertTrue(ChunkUpdateService.serves(true, false, false));
        assertTrue(ChunkUpdateService.serves(true, true, true));
        assertFalse(ChunkUpdateService.serves(true, true, false));
        assertFalse(ChunkUpdateService.serves(false, false, false));
        assertFalse(ChunkUpdateService.serves(false, true, true));
    }
}
