package dev.orthlib.minecraft.updates;

import dev.orthlib.OrthLib;
import dev.orthlib.api.ticks.SectionPosition;
import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.client.updates.ChunkUpdateReceiver;
import dev.orthlib.internal.updates.FaultLog;
import dev.orthlib.internal.updates.LogRate;
import dev.orthlib.internal.updates.UpdateCollector;
import dev.orthlib.minecraft.network.OrthLibClients;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.INetHandler;
import net.minecraft.network.PacketBuffer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.ChunkWatchEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

/** Ties chunk updates to the running game. Public only for OrthLib's own mods and the event bus. */
public final class ChunkUpdateService {

    /** A channel of its own: a client whose OrthLib is older ignores it, where a new packet on a known one would end the connection. */
    private static final String CHANNEL = OrthLib.MOD_ID + ":updates";
    private static final Logger LOG = LogManager.getLogger("OrthLib chunk updates");
    private static final FaultLog FAULTS =
        new FaultLog(256, new LogRate(8, TimeUnit.MINUTES.toNanos(1), System::nanoTime));
    private static final LogRate WRONG_THREAD = new LogRate(2, TimeUnit.MINUTES.toNanos(1), System::nanoTime);

    /** Weak, so that a mark made while a world closes cannot keep it. Synchronized, as an unload may run on another thread. */
    private static final Map<World, UpdateCollector<EntityPlayerMP>> WORLDS =
        Collections.synchronizedMap(new WeakHashMap<>());

    private static @Nullable SimpleNetworkWrapper network;
    private static boolean cubatureInstalled;
    private static volatile @Nullable CubeLink cubes;

    private ChunkUpdateService() {
    }

    /** Called once by OrthLib. */
    public static void install() {
        SimpleNetworkWrapper channel = NetworkRegistry.INSTANCE.newSimpleChannel(CHANNEL);
        channel.registerMessage((ChunkUpdatePacket packet, MessageContext context) -> {
            // The game's own packets go through the same queue, so all of them are handled in the order they were sent.
            INetHandler server = context.netHandler;
            FMLCommonHandler.instance().getWorldThread(server).addScheduledTask(
                () -> ChunkUpdateReceiver.receive(server, packet.bytes()));
            return null;
        }, ChunkUpdatePacket.class, 0, Side.CLIENT);
        network = channel;
        cubatureInstalled = Loader.isModLoaded("cubicchunks");
        MinecraftForge.EVENT_BUS.register(ChunkUpdateService.class);
    }

    /** Called by OrthLib's Cubature adapter before any world loads. */
    public static void linkCubes(CubeLink link) {
        cubes = link;
    }

    public static void serverStopped() {
        WORLDS.clear();
    }

    static boolean serves(World world) {
        return serves(world instanceof WorldServer, cubatureInstalled, cubes != null);
    }

    static boolean serves(boolean serverWorld, boolean cubature, boolean linked) {
        return serverWorld && (linked || !cubature);
    }

    static boolean mark(World world, BlockPos position) {
        if (!serves(world) || world.isOutsideBuildHeight(position)) return false;
        var server = world.getMinecraftServer();
        if (server == null || !server.isCallingFromMinecraftThread()) {
            int silenced = WRONG_THREAD.ask();
            if (silenced >= 0) {
                LOG.error("Refused an update marked at {} in dimension {} from the thread {}: only the server thread may "
                    + "mark one ({} more like this were not logged)", position, world.provider.getDimension(),
                    Thread.currentThread().getName(), silenced, new IllegalStateException("Marked here"));
            }
            return false;
        }
        WORLDS.computeIfAbsent(world, w -> new UpdateCollector<>()).mark(chunk((WorldServer) world, position),
            new BlockPosition(position.getX(), position.getY(), position.getZ()));
        return true;
    }

    private static SectionPosition chunk(WorldServer world, BlockPos position) {
        return new SectionPosition(position.getX() >> 4, isCubic(world) ? position.getY() >> 4 : 0, position.getZ() >> 4);
    }

    private static boolean isCubic(WorldServer world) {
        CubeLink link = cubes;
        return link != null && link.isCubic(world);
    }

    /** At the end of the tick, before what other mods send then at normal priority. */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void worldTick(TickEvent.WorldTickEvent event) {
        var updates = WORLDS.get(event.world);
        if (updates == null || !(event.world instanceof WorldServer world)) return;
        var game = new Game(world, isCubic(world) ? cubes : null);
        if (event.phase == TickEvent.Phase.START) updates.seal(game);
        else updates.send(world.provider.getDimension(), game);
    }

    /** Posted right after the chunk's data was sent. The player may be on the way to another world, the chunk is not. */
    @SubscribeEvent
    public static void columnSent(ChunkWatchEvent.Watch event) {
        var chunk = event.getChunkInstance();
        if (chunk == null || !(chunk.getWorld() instanceof WorldServer world) || isCubic(world)) return;
        sent(world, event.getPlayer(), chunk.x, 0, chunk.z);
    }

    /** Called by OrthLib's Cubature adapter right after a cube's data was sent. */
    public static void cubeSent(World world, EntityPlayerMP player, int cubeX, int cubeY, int cubeZ) {
        sent(world, player, cubeX, cubeY, cubeZ);
    }

    private static void sent(World world, EntityPlayerMP player, int x, int y, int z) {
        var updates = WORLDS.get(world);
        if (updates != null) updates.chunkSent(new SectionPosition(x, y, z), player);
    }

    @SubscribeEvent
    public static void unloaded(WorldEvent.Unload event) {
        WORLDS.remove(event.getWorld());
    }

    /** Logs a fault with a packet, if not too many were logged just before. */
    public static void logFault(String text, @Nullable Throwable error) {
        log(FAULTS.ask(), text, error);
    }

    /** Logs a fault with a tile entity, if it is the first of its class or not too many were logged just before. */
    public static void logFault(ChunkUpdating tile, BlockPosition at, World world, String problem,
                                @Nullable Throwable error) {
        String type = tile.getClass().getName();
        log(FAULTS.ask(type), type + " at " + at.x() + ", " + at.y() + ", " + at.z() + " in dimension "
            + world.provider.getDimension() + " " + problem, error);
    }

    private static void log(int silenced, String text, @Nullable Throwable error) {
        if (silenced < 0) return;
        LOG.error(silenced == 0 ? text : text + " (" + silenced + " more faults were not logged)", error);
    }

    /** One world for one step. {@code cubes} is null if it is not cubic. */
    private record Game(WorldServer world, @Nullable CubeLink cubes)
        implements UpdateCollector.Host<ChunkUpdating, EntityPlayerMP> {

        @Override
        public @Nullable ChunkUpdating find(BlockPosition at) {
            var position = new BlockPos(at.x(), at.y(), at.z());
            TileEntity tile = cubes != null ? cubes.loadedTileEntity(world, position) : inColumn(position);
            return tile instanceof ChunkUpdating updating && !tile.isInvalid() ? updating : null;
        }

        /** Straight from the map: the provider's own lookups would keep a chunk that is about to unload. */
        private @Nullable TileEntity inColumn(BlockPos position) {
            var chunk = world.getChunkProvider().loadedChunks.get(
                ChunkPos.asLong(position.getX() >> 4, position.getZ() >> 4));
            return chunk == null ? null : chunk.getTileEntityMap().get(position);
        }

        @Override
        public void seal(ChunkUpdating tile) {
            tile.sealUpdates();
        }

        @Override
        public byte[] write(ChunkUpdating tile) {
            var out = new PacketBuffer(Unpooled.buffer());
            tile.writeSealedUpdates(out);
            byte[] bytes = new byte[out.readableBytes()];
            out.readBytes(bytes);
            return bytes;
        }

        @Override
        public void clear(ChunkUpdating tile) {
            tile.clearSealedUpdates();
        }

        @Override
        public List<EntityPlayerMP> watchers(SectionPosition chunk) {
            if (cubes == null) {
                var entry = world.getPlayerChunkMap().getEntry(chunk.x(), chunk.z());
                return entry == null ? List.of() : entry.getWatchingPlayers();
            }
            var watching = new ArrayList<EntityPlayerMP>();
            for (EntityPlayer player : world.playerEntities) {
                if (player instanceof EntityPlayerMP real
                        && cubes.hasCube(world, real, chunk.x(), chunk.y(), chunk.z())) {
                    watching.add(real);
                }
            }
            return watching;
        }

        @Override
        public void send(EntityPlayerMP player, byte[] packet) {
            if (network != null && player.world == world && OrthLibClients.has(player)) {
                network.sendTo(new ChunkUpdatePacket(packet), player);
            }
        }

        @Override
        public void failed(ChunkUpdating tile, BlockPosition at, String doing, Throwable error) {
            logFault(tile, at, world, "failed to " + doing, error);
        }
    }
}
