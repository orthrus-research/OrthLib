package dev.orthlib.minecraft.updates;

import io.netty.buffer.ByteBuf;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;

/**
 * Finished bytes on their way to a client. Public only because the network layer makes it; it is no part of the API.
 *
 * <p>Nothing is parsed here: an exception on the network's thread would end the connection.
 */
public final class ChunkUpdatePacket implements IMessage {

    private byte[] bytes = {};

    /** For the network layer. */
    public ChunkUpdatePacket() {
    }

    ChunkUpdatePacket(byte[] bytes) {
        this.bytes = bytes;
    }

    byte[] bytes() {
        return bytes;
    }

    /** Forge sends and measures the buffer's whole capacity, not what was written, so it is cut to size first. */
    @Override
    public void toBytes(ByteBuf buffer) {
        buffer.capacity(buffer.writerIndex() + bytes.length);
        buffer.writeBytes(bytes);
    }

    @Override
    public void fromBytes(ByteBuf buffer) {
        bytes = new byte[buffer.readableBytes()];
        buffer.readBytes(bytes);
    }
}
