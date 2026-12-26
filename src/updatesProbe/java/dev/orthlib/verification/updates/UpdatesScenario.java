package dev.orthlib.verification.updates;

import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import dev.orthlib.minecraft.updates.ChunkUpdateService;
import dev.orthlib.minecraft.updates.ChunkUpdates;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.EnumConnectionState;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.handshake.NetworkDispatcher;
import org.apache.logging.log4j.LogManager;

/**
 * One tick after another once the real player's chunks have come: what is marked, and what each player must be sent for
 * it. The end compares the packets of every tick, and the client's own log, with that.
 */
public final class UpdatesScenario {

    private static final int NETHER = -1;
    private static final int FINISH = -1;
    private static final int QUIET_TICKS = 60;
    private static final int GIVE_UP_TICKS = 2_400;
    private static final int LOGIN = 60;
    private static final int BULK = 130;

    private final MinecraftServer server;
    private final Path output;
    private final Map<String, Object> checks = new LinkedHashMap<>();
    private final Map<String, Object> measured = new LinkedHashMap<>();
    /** Of each tick, each changed tile entity in the order marked, with its changes. */
    private final TreeMap<Integer, Map<BlockPos, List<int[]>>> expected = new TreeMap<>();
    private final List<BlockPos> many = new ArrayList<>();
    private final List<BlockPos> others = new ArrayList<>();

    private WorldServer world;
    private EntityPlayerMP real;
    private Wire realWire;
    private EntityPlayerMP second;
    private Wire secondWire;
    private WorldServer nether;
    private boolean passed = true;
    private boolean done;
    private int waited;
    private int quietSince;
    private int chunksSeen;
    private int tick = Integer.MIN_VALUE;
    private int next = 1;

    UpdatesScenario(MinecraftServer server, Path output) {
        this.server = server;
        this.output = output;
    }

    @SubscribeEvent
    public void tickBegins(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.START || done) return;
        guarded(() -> {
            if (tick == Integer.MIN_VALUE && !ready()) return;
            tick = tick == Integer.MIN_VALUE ? 0 : tick + 1;
            mark(Wire.Part.TICK);
            beforeSeal();
        });
    }

    /** After OrthLib sealed. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void sealed(TickEvent.WorldTickEvent event) {
        if (event.phase == TickEvent.Phase.START && playing(event)) guarded(this::betweenSealAndSend);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void sends(TickEvent.WorldTickEvent event) {
        if (event.phase == TickEvent.Phase.END && playing(event)) mark(Wire.Part.END);
    }

    /** Where another mod sends at the end of a tick. */
    @SubscribeEvent
    public void othersSend(TickEvent.WorldTickEvent event) {
        if (event.phase == TickEvent.Phase.END && playing(event)) mark(Wire.Part.AFTER);
    }

    private boolean playing(TickEvent.WorldTickEvent event) {
        return !done && tick >= 0 && event.world == world;
    }

    private void mark(Wire.Part part) {
        realWire.at(tick, part);
        if (secondWire != null) secondWire.at(tick, part);
    }

    /** A real player is there, and no chunk was sent to them for a while. */
    private boolean ready() {
        if (real == null) {
            if (server.getPlayerList().getPlayers().isEmpty()) return false;
            real = server.getPlayerList().getPlayers().getFirst();
            world = real.getServerWorld();
            realWire = new Wire(real.connection.netManager.channel(), true);
            return false;
        }
        waited++;
        int chunks = (int) realWire.all().stream().filter(s -> s.kind() == Wire.Kind.CHUNK).count();
        if (chunks != chunksSeen) quietSince = waited;
        chunksSeen = chunks;
        if (waited > GIVE_UP_TICKS) throw new IllegalStateException("Chunks are still being sent");
        if (waited < 200 || waited - quietSince < QUIET_TICKS) return false;
        var chunk = real.getPosition();
        int x = (chunk.getX() >> 4) + 1 << 4;
        int z = chunk.getZ() >> 4 << 4;
        for (int i = 0; i < 100; i++) many.add(new BlockPos(x + i % 10, 10, z + i / 10));
        for (int i = 0; i < 24; i++) others.add(new BlockPos(x - 16 * (i / 8) + i % 8, 10, z + 16));
        return true;
    }

    private void beforeSeal() throws Exception {
        if (tick >= 10 && tick < 50 || tick >= 100 && tick < 120 || tick == LOGIN || tick == LOGIN + 1 || tick == 155) {
            changeAll(tick);
        }
        switch (tick) {
            case 0 -> place(many.subList(0, 40));
            case 1 -> {
                place(many.subList(40, 100));
                place(others);
            }
            case 5 -> everywhere(at -> {
                for (int slot = 0; slot < 3; slot++) change(tick, at, slot, next++);
            });
            case 55 -> {
                for (int i = 0; i < 4; i++) changeUnsent(many.get(i));
                expect(tick, many.get(0), 1, 7);
                expect(tick, many.get(3), 1, 7);
            }
            case 125 -> offThread();
            case BULK -> bulk();
            case 140 -> {
                nether = server.getWorld(NETHER);
                var at = new BlockPos(0, 64, 0);
                nether.setBlockState(at, UpdatesProbeMod.BLOCK.getDefaultState());
                ((GaugeTile) nether.getTileEntity(at)).set(0, 1);
                check("a marked world is held", held().contains(nether), held().size());
                DimensionManager.unloadWorld(NETHER);
            }
            case 150 -> server.getPlayerList().playerLoggedOut(second);
            case 160 -> {
                check("the marked world was unloaded", DimensionManager.getWorld(NETHER) != nether, "");
                check("nothing is left of an unloaded world", !held().contains(nether), held().size());
                nether = null;
            }
            case 165 -> change(tick, many.get(5), 3, FINISH);
            default -> {
            }
        }
        if (tick > 170 && (tick % 20 == 0)) finishIfClientDid();
    }

    private void betweenSealAndSend() throws Exception {
        switch (tick) {
            case 5 -> many.forEach(at -> change(tick + 1, at, 3, next++));
            case 55 -> {
                var kept = replace(many.get(0));
                var next = (GaugeTile) world.getTileEntity(many.get(0));
                next.takeOver(kept);
                change(tick + 1, many.get(0), 2, 8);
                replace(many.get(1));
                change(tick + 1, many.get(1), 2, 9);
                world.setBlockToAir(many.get(2));
            }
            case LOGIN -> logInSecond();
            default -> {
            }
        }
    }

    private GaugeTile replace(BlockPos at) {
        var old = (GaugeTile) world.getTileEntity(at);
        world.setTileEntity(at, new ProbeTile());
        return old;
    }

    private void place(List<BlockPos> positions) {
        for (var at : positions) {
            world.setBlockState(at, UpdatesProbeMod.BLOCK.getDefaultState());
            change(tick, at, 0, next++);
        }
    }

    private void everywhere(java.util.function.Consumer<BlockPos> action) {
        for (var at : many) if (world.getTileEntity(at) != null) action.accept(at);
        others.forEach(action);
    }

    private void changeAll(int value) {
        everywhere(at -> change(tick, at, 0, value));
    }

    private void changeUnsent(BlockPos at) {
        ((GaugeTile) world.getTileEntity(at)).set(1, 7);
    }

    private void change(int sentIn, BlockPos at, int slot, int value) {
        ((GaugeTile) world.getTileEntity(at)).set(slot, value);
        expect(sentIn, at, slot, value);
    }

    private void expect(int sentIn, BlockPos at, int slot, int value) {
        expected.computeIfAbsent(sentIn, t -> new LinkedHashMap<>()).computeIfAbsent(at, p -> new ArrayList<>())
            .add(new int[] {slot, value});
    }

    /** Two chunks fit one packet, the third starts the next, and the fourth is alone over Forge's own limit of 1 MiB. */
    private void bulk() {
        int[] sizes = {24_000, 24_000, 24_000, 300_000};
        var tiles = List.of(many.get(9), others.get(0), others.get(8), others.get(16));
        for (int i = 0; i < sizes.length; i++) {
            for (int j = 0; j < sizes[i]; j++) change(tick, tiles.get(i), j & 3, j);
        }
    }

    private void offThread() throws InterruptedException {
        var accepted = new boolean[1];
        var thread = new Thread(() -> accepted[0] = ChunkUpdates.mark(world, many.get(5)), "updates probe");
        thread.start();
        thread.join();
        check("a mark from another thread is refused", !accepted[0], accepted[0]);
    }

    private void logInSecond() throws ReflectiveOperationException {
        var profile = new GameProfile(
            UUID.nameUUIDFromBytes("OfflinePlayer:Second".getBytes(StandardCharsets.UTF_8)), "Second");
        var manager = new NetworkManager(EnumPacketDirection.SERVERBOUND);
        var client = new EmbeddedChannel(manager);
        manager.setConnectionState(EnumConnectionState.PLAY);
        var dispatcher = NetworkDispatcher.allocAndSet(manager, server.getPlayerList());
        // The handshake would fill this from the client's own list.
        var mods = NetworkDispatcher.class.getDeclaredMethod("setModList", Map.class);
        mods.setAccessible(true);
        mods.invoke(dispatcher, Map.of("orthlib", "probe"));
        secondWire = new Wire(client, false);
        secondWire.at(tick, Wire.Part.TICK);
        second = server.getPlayerList().createPlayerForUser(profile);
        server.getPlayerList().initializeConnectionToPlayer(manager, second,
            new NetHandlerPlayServer(server, manager, second));
    }

    private static java.util.Set<?> held() throws ReflectiveOperationException {
        var worlds = ChunkUpdateService.class.getDeclaredField("WORLDS");
        worlds.setAccessible(true);
        return ((Map<?, ?>) worlds.get(null)).keySet();
    }

    private void finishIfClientDid() throws IOException {
        var log = ProbeTile.clientLog();
        var lines = Files.exists(log) ? Files.readAllLines(log) : List.<String>of();
        boolean finished = !lines.isEmpty() && lines.getLast().endsWith(" 3=" + FINISH);
        if (!finished && tick < GIVE_UP_TICKS) return;
        check("the client read the last update", finished, lines.size() + " lines");
        judge(lines);
        write();
    }

    private void judge(List<String> client) {
        boolean cubature = Loader.isModLoaded("cubicchunks");
        measured.put("cubature", cubature);
        measured.put("world", world.getClass().getName() + ", " + world.getWorldType().getName());
        check("the world is served", ChunkUpdates.serves(world), "");

        var realSent = realWire.all();
        var realUpdates = updates(realSent);
        var wanted = new TreeMap<Integer, List<String>>();
        expected.forEach((when, tiles) -> wanted.put(when,
            tiles.entrySet().stream().map(e -> ProbeTile.line(e.getKey(), e.getValue())).toList()));
        checkTicks("the real player", realUpdates, wanted);
        checkPackets("the real player", realSent);

        var secondSent = secondWire.all();
        var secondUpdates = updates(secondSent);
        checkPackets("the second player", secondSent);
        var both = new TreeMap<>(wanted.subMap(100, 140));
        checkTicks("the second player, once they have the chunks", new TreeMap<>(secondUpdates.subMap(100, 140)), both);
        long chunksAtLogin = secondSent.stream()
            .filter(s -> s.tick() == LOGIN && s.kind() == Wire.Kind.CHUNK && s.part() == Wire.Part.TICK).count();
        measured.put("chunk packets to the second player between START and END", chunksAtLogin);
        check("the second player got chunks and no update in the tick their chunks came",
            chunksAtLogin > 0 && !secondUpdates.containsKey(LOGIN),
            chunksAtLogin + " chunk packets and " + secondUpdates.getOrDefault(LOGIN, List.of()).size() + " updates");

        long resent = realSent.stream().filter(s -> s.tick() >= 5 && s.tick() < 50 && s.kind() != Wire.Kind.UPDATE)
            .count();
        check("124 marks in a tick send no chunk, block or tile entity packet", resent == 0, resent);
        var bulk = realSent.stream().filter(s -> s.tick() == BULK && s.kind() == Wire.Kind.UPDATE)
            .map(Wire.Sent::bytes).toList();
        check("a large tick is split only between chunks", bulk.size() == 3 && bulk.getLast() > 1 << 20, bulk);

        var order = realUpdates.values().stream().flatMap(List::stream).toList();
        int same = 0;
        while (same < Math.min(order.size(), client.size()) && order.get(same).equals(client.get(same))) same++;
        check("the client read all of it in the order sent, each block there before", order.equals(client),
            same + " of " + order.size() + " sent and " + client.size() + " read agree"
                + (same < client.size() ? ", then " + client.get(same) : ""));
        measured.put("tile entity updates read by the client", client.size());
        measured.put("ticks with updates", realUpdates.size());
    }

    private static TreeMap<Integer, List<String>> updates(List<Wire.Sent> sent) {
        var byTick = new TreeMap<Integer, List<String>>();
        for (var packet : sent) {
            if (packet.kind() == Wire.Kind.UPDATE) {
                byTick.computeIfAbsent(packet.tick(), t -> new ArrayList<>()).addAll(packet.lines());
            }
        }
        return byTick;
    }

    private void checkTicks(String who, TreeMap<Integer, List<String>> seen, TreeMap<Integer, List<String>> wanted) {
        var wrong = new ArrayList<Integer>();
        for (int t = 0; t <= tick; t++) {
            if (!seen.getOrDefault(t, List.of()).equals(wanted.getOrDefault(t, List.of()))) wrong.add(t);
        }
        check(who + " is sent what was due in each tick, in order", wrong.isEmpty() && !seen.isEmpty(),
            seen.size() + " ticks with updates; wrong: " + wrong);
    }

    private void checkPackets(String who, List<Wire.Sent> sent) {
        var perTick = new TreeMap<Integer, Integer>();
        var late = new ArrayList<Integer>();
        var faults = new ArrayList<String>();
        for (var packet : sent) {
            if (packet.kind() != Wire.Kind.UPDATE) continue;
            if (packet.tick() != BULK) perTick.merge(packet.tick(), 1, Integer::sum);
            if (packet.part() != Wire.Part.END) late.add(packet.tick());
            if (!packet.fault().isEmpty()) faults.add(packet.tick() + ": " + packet.fault());
        }
        check(who + " gets one packet a tick", !perTick.isEmpty() && perTick.values().stream().allMatch(n -> n == 1),
            perTick.size() + " ticks, at most " + perTick.values().stream().max(Integer::compare).orElse(0));
        check(who + " gets it at the end, before other mods send", late.isEmpty(), late);
        check(who + " gets whole packets", faults.isEmpty(), faults);
    }

    private void check(String name, boolean ok, Object seen) {
        checks.put(name, Map.of("passed", ok, "seen", String.valueOf(seen)));
        passed &= ok;
    }

    private interface Step {
        void run() throws Exception;
    }

    private void guarded(Step step) {
        try {
            step.run();
        } catch (Exception | LinkageError failure) {
            LogManager.getLogger("OrthLib updates probe").error("The scenario broke in tick {}", tick, failure);
            check("the scenario runs", false, "tick " + tick + ": " + failure);
            write();
        }
    }

    private void write() {
        done = true;
        var result = new LinkedHashMap<String, Object>();
        result.put("passed", passed);
        result.put("checks", checks);
        result.put("measured", measured);
        try {
            Files.writeString(output.resolve("updates-probe.json"),
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(result) + "\n");
        } catch (IOException failure) {
            LogManager.getLogger("OrthLib updates probe").error("Cannot write the result", failure);
        }
        LogManager.getLogger("OrthLib updates probe").info("ORTHLIB_UPDATES_PROBE_RESULT {}", passed ? "PASS" : "FAIL");
    }
}
