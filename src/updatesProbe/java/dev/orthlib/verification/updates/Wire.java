package dev.orthlib.verification.updates;

import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.internal.updates.UpdateBytes;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketBlockChange;
import net.minecraft.network.play.server.SPacketChunkData;
import net.minecraft.network.play.server.SPacketMultiBlockChange;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.common.network.internal.FMLProxyPacket;

/**
 * What the server sends one player, in order, with the tick of each packet. The server's thread moves the tick on
 * through the same queue its packets take, so a packet never counts for another tick than the one that sent it.
 */
final class Wire extends ChannelOutboundHandlerAdapter {

    enum Kind { CHUNK, BLOCK, TILE, UPDATE }

    /** Within a tick: until its END event, from the first handler of END on, and from normal priority on. */
    enum Part { TICK, END, AFTER }

    /** {@code lines} are the tile entities of an update packet, {@link ProbeTile#line} each. */
    record Sent(int tick, Part part, Kind kind, int bytes, List<String> lines, String fault) {
    }

    private static final int CUBATURE_CUBES = 0;
    private static final int CUBATURE_BLOCKS = 4;

    private final Channel channel;
    private final boolean real;
    private final List<Sent> sent = new ArrayList<>();
    private int tick = Integer.MIN_VALUE;
    private Part part = Part.TICK;

    /** Not {@code real} for a channel in memory, where a packet ends here. */
    Wire(Channel channel, boolean real) {
        this.channel = channel;
        this.real = real;
        channel.pipeline().addLast("orthlib_updates_probe", this);
    }

    void at(int nextTick, Part nextPart) {
        Runnable move = () -> {
            tick = nextTick;
            part = nextPart;
        };
        if (real) channel.eventLoop().execute(move);
        else move.run();
    }

    List<Sent> all() {
        synchronized (sent) {
            return List.copyOf(sent);
        }
    }

    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
        record(message);
        if (real) super.write(context, message, promise);
        else promise.trySuccess();
    }

    private void record(Object message) {
        switch (message) {
            case SPacketChunkData chunk -> add(Kind.CHUNK);
            case SPacketBlockChange block -> add(Kind.BLOCK);
            case SPacketMultiBlockChange blocks -> add(Kind.BLOCK);
            case SPacketUpdateTileEntity tile -> add(Kind.TILE);
            case FMLProxyPacket packet when packet.channel().equals("cubicchunks") -> {
                int id = packet.payload().getByte(packet.payload().readerIndex());
                if (id == CUBATURE_CUBES) add(Kind.CHUNK);
                else if (id == CUBATURE_BLOCKS) add(Kind.BLOCK);
            }
            case FMLProxyPacket packet when packet.channel().equals("orthlib:updates") -> update(packet);
            default -> {
            }
        }
    }

    private void add(Kind kind) {
        add(new Sent(tick, part, kind, 0, List.of(), ""));
    }

    private void add(Sent packet) {
        synchronized (sent) {
            sent.add(packet);
        }
    }

    private void update(FMLProxyPacket packet) {
        var payload = packet.payload();
        byte[] bytes = new byte[payload.readableBytes() - 1];
        payload.getBytes(payload.readerIndex() + 1, bytes);
        var lines = new ArrayList<String>();
        var faults = new StringBuilder();
        if (payload.array().length != bytes.length + 1) faults.append("spare room in the buffer; ");
        UpdateBytes.read(bytes, 0, new UpdateBytes.Target<BlockPos>() {
            @Override
            public BlockPos find(BlockPosition at) {
                return new BlockPos(at.x(), at.y(), at.z());
            }

            @Override
            public int read(BlockPos at, byte[] all, int from, int length) {
                var in = new PacketBuffer(Unpooled.wrappedBuffer(all, from, length));
                var changes = new ArrayList<int[]>();
                while (in.isReadable()) changes.add(new int[] {in.readVarInt(), in.readInt()});
                lines.add(ProbeTile.line(at, changes));
                return 0;
            }

            @Override
            public void failed(BlockPos tile, BlockPosition at, String problem, Throwable error) {
                faults.append(problem).append("; ");
            }

            @Override
            public void malformed(String problem) {
                faults.append(problem).append("; ");
            }
        });
        add(new Sent(tick, part, Kind.UPDATE, bytes.length, List.copyOf(lines), faults.toString()));
    }
}
