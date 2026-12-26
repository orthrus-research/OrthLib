package dev.orthlib.client.updates;

import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.internal.updates.UpdateBytes;
import dev.orthlib.minecraft.updates.ChunkUpdateService;
import dev.orthlib.minecraft.updates.ChunkUpdating;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.network.INetHandler;
import net.minecraft.network.PacketBuffer;
import net.minecraft.util.math.BlockPos;
import org.jspecify.annotations.Nullable;

/** Hands an update packet to the tile entities of the world the client shows. */
public final class ChunkUpdateReceiver {

    private ChunkUpdateReceiver() {
    }

    /** On the client's thread. A packet of a connection already left is ignored. */
    public static void receive(INetHandler server, byte[] packet) {
        var game = Minecraft.getMinecraft();
        WorldClient world = game.world;
        if (world == null || game.getConnection() != server) return;
        UpdateBytes.read(packet, world.provider.getDimension(), new Shown(world));
    }

    private record Shown(WorldClient world) implements UpdateBytes.Target<ChunkUpdating> {

        @Override
        public @Nullable ChunkUpdating find(BlockPosition at) {
            var position = new BlockPos(at.x(), at.y(), at.z());
            return world.isBlockLoaded(position) && world.getTileEntity(position) instanceof ChunkUpdating tile
                ? tile : null;
        }

        @Override
        public int read(ChunkUpdating tile, byte[] packet, int from, int length) throws IOException {
            var in = new PacketBuffer(Unpooled.wrappedBuffer(packet, from, length));
            tile.readUpdates(in);
            return in.readableBytes();
        }

        @Override
        public void failed(ChunkUpdating tile, BlockPosition at, String problem, @Nullable Throwable error) {
            ChunkUpdateService.logFault(tile, at, world, problem, error);
        }

        @Override
        public void malformed(String problem) {
            ChunkUpdateService.logFault("Skipped part of an update packet: " + problem, null);
        }
    }
}
