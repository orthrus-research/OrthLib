package dev.orthlib.verification.world;

import dev.orthlib.api.ticks.ParticipantKey;
import dev.orthlib.api.ticks.PassIdentity;
import dev.orthlib.api.ticks.RandomTickParticipant;
import dev.orthlib.api.ticks.RandomTickRegistry;
import dev.orthlib.api.ticks.SectionPosition;
import dev.orthlib.api.ticks.TickStream;
import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.minecraft.ticks.RandomTicks;
import io.github.opencubicchunks.cubicchunks.api.util.CubePos;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorldServer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.ForgeChunkManager;

/**
 * Random-tick participation on both owners: a cubic overworld through the Cubature adapter, and the fixture's
 * vanilla End through OrthLib's own adapter. Each world gets one forced section the probe admits and one it
 * denies, both filled with a block that ticks randomly and counts its ticks, so every owner draw there is a
 * probe block and every count below is exact.
 */
final class WorldProbeRandomTicks {

    static final int SPEED = 64;
    static final int WORK_BUDGET = 5;
    static final int TICKS = 2;
    static final ParticipantKey POLICY = new ParticipantKey(WorldProbeMod.MOD_ID + ":policy");
    static final ParticipantKey DRAWS = new ParticipantKey(WorldProbeMod.MOD_ID + ":draws");
    static final ParticipantKey WORK = new ParticipantKey(WorldProbeMod.MOD_ID + ":work");
    static final int CUBIC = 0;
    /** Cubature makes every dimension of a cubic world type cubic except its excluded ones; the probe excludes this one. */
    static final int VANILLA = 1;

    /** Random-ticks and counts; nothing else. */
    static final class ProbeBlock extends Block {
        ProbeBlock() {
            super(Material.ROCK);
            setTickRandomly(true);
            setLightOpacity(0);
            setRegistryName(WorldProbeMod.MOD_ID, "random_tick_probe");
            setTranslationKey(WorldProbeMod.MOD_ID + ".random_tick_probe");
        }

        @Override public boolean isOpaqueCube(IBlockState state) { return false; }

        @Override public void randomTick(World world, BlockPos pos, IBlockState state, Random random) {
            if (world.isRemote) return;
            var track = TRACKS.get(world.provider.getDimension());
            if (track == null) return;
            var position = new BlockPosition(pos.getX(), pos.getY(), pos.getZ());
            if (track.admitted.contains(position)) track.probeTicksAdmitted++;
            if (track.denied.contains(position)) track.probeTicksDenied++;
        }
    }

    /** One world's counts; written only on the server thread. */
    static final class Track {
        final SectionPosition admitted;
        final SectionPosition denied;
        long policyAny, policyAdmitted, policyDenied, draws, suppressed, drawsInDenied, workDraws, streamChecks, streamMismatches;
        long probeTicksAdmitted, probeTicksDenied;
        boolean workInside = true;
        final Set<TickStream> streams = Collections.newSetFromMap(new IdentityHashMap<>());

        Track(SectionPosition admitted, SectionPosition denied) {
            this.admitted = admitted;
            this.denied = denied;
        }
    }

    static final ProbeBlock BLOCK = new ProbeBlock();
    static final Map<Integer, Track> TRACKS = new ConcurrentHashMap<>();
    private static final List<RandomTickRegistry<WorldServer, IBlockState>.Registration> LEASES = new ArrayList<>();

    private WorldProbeRandomTicks() {}

    /** After the observation checks: force and fill the sections, raise the tick speed, register participants. */
    static void setup(MinecraftServer server, Object mod) {
        WorldServer cubic = server.getWorld(CUBIC);
        WorldServer vanilla = server.getWorld(VANILLA);
        if (((io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld) vanilla).isCubicWorld()) {
            throw new IllegalStateException("The vanilla fixture world is cubic");
        }
        // The isolated fixture writes allow-nether=false, so only dimension 0 would tick. The dedicated server reads
        // the property on every tick; enabling it here, for this run only, lets the vanilla End tick.
        if (!(server instanceof net.minecraft.server.dedicated.DedicatedServer dedicated)) {
            throw new IllegalStateException("The random-tick fixture needs the isolated dedicated server");
        }
        dedicated.setProperty("allow-nether", true);
        if (!server.getAllowNether()) throw new IllegalStateException("The vanilla fixture world would not tick");
        cubic.getGameRules().setOrCreateGameRule("randomTickSpeed", Integer.toString(SPEED));

        var cubicTicket = ForgeChunkManager.requestTicket(mod, cubic, ForgeChunkManager.Type.NORMAL);
        var admittedCube = new CubePos(8, 40, 8);
        var deniedCube = new CubePos(8, 41, 8);
        ((ICubicWorldServer) cubic).forceChunk(cubicTicket, admittedCube);
        ((ICubicWorldServer) cubic).forceChunk(cubicTicket, deniedCube);
        var cubicTrack = new Track(new SectionPosition(8, 40, 8), new SectionPosition(8, 41, 8));

        var vanillaTicket = ForgeChunkManager.requestTicket(mod, vanilla, ForgeChunkManager.Type.NORMAL);
        ForgeChunkManager.forceChunk(vanillaTicket, new ChunkPos(8, 8));
        var vanillaTrack = new Track(new SectionPosition(8, 4, 8), new SectionPosition(8, 5, 8));

        for (var entry : Map.of(cubic, cubicTrack, vanilla, vanillaTrack).entrySet()) {
            fill(entry.getKey(), entry.getValue().admitted);
            fill(entry.getKey(), entry.getValue().denied);
            TRACKS.put(entry.getKey().provider.getDimension(), entry.getValue());
        }

        LEASES.add(RandomTicks.register(RandomTickParticipant.<WorldServer, IBlockState>builder(POLICY)
            .policy((world, section) -> {
                var track = TRACKS.get(world.provider.getDimension());
                if (track == null) return true;
                track.policyAny++;
                if (section.equals(track.denied)) {
                    track.policyDenied++;
                    return false;
                }
                if (section.equals(track.admitted)) track.policyAdmitted++;
                return true;
            }).build()));
        LEASES.add(RandomTicks.register(RandomTickParticipant.<WorldServer, IBlockState>builder(DRAWS)
            .draws((world, position, state, stream) -> {
                var track = TRACKS.get(world.provider.getDimension());
                if (track == null) return true;
                if (track.denied.contains(position)) track.drawsInDenied++;
                if (!track.admitted.contains(position)) return true;
                track.draws++;
                if (track.streams.add(stream)) {
                    var identity = new PassIdentity(world.getSeed(), world.provider.getDimension(), world.getTotalWorldTime());
                    long expected = TickStream.of(identity, track.admitted, DRAWS, TickStream.DRAW_SALT).nextLong();
                    track.streamChecks++;
                    if (stream.nextLong() != expected) track.streamMismatches++;
                }
                boolean suppress = ((position.x() + position.y() + position.z()) & 1) == 0;
                if (suppress) track.suppressed++;
                return !suppress;
            }).build()));
        LEASES.add(RandomTicks.register(RandomTickParticipant.<WorldServer, IBlockState>builder(WORK)
            .work(WORK_BUDGET, (world, section, draws) -> {
                var track = TRACKS.get(world.provider.getDimension());
                if (track == null || !section.equals(track.admitted)) return;
                while (draws.remaining() > 0) {
                    if (!section.contains(draws.next())) track.workInside = false;
                    track.workDraws++;
                }
            }).build()));
    }

    private static void fill(WorldServer world, SectionPosition section) {
        var state = BLOCK.getDefaultState();
        for (int x = 0; x < 16; x++) for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) {
            var block = section.block(x, y, z);
            world.setBlockState(new BlockPos(block.x(), block.y(), block.z()), state, 2 | 16);
        }
    }

    /** After {@link #TICKS} server ticks: the twelve exact checks, then the participants are removed. */
    static void check(WorldProbeChecks.Sink sink, MinecraftServer server) {
        try {
            var observed = new LinkedHashMap<String, Object>();
            var vanilla = server.getWorld(VANILLA);
            observed.put("vanillaFixture", Map.of("dimension", VANILLA, "allowNetherEnabledByProbe", server.getAllowNether(),
                "persistentChunk", ForgeChunkManager.getPersistentChunksFor(vanilla).containsKey(new ChunkPos(8, 8)),
                "chunkLoaded", vanilla.getChunkProvider().getLoadedChunk(8, 8) != null,
                "randomTickSpeed", vanilla.getGameRules().getInt("randomTickSpeed")));
            var sides = List.of(Map.entry("cubic", CUBIC), Map.entry("vanilla", VANILLA));
            for (var side : sides) {
                var t = TRACKS.get(side.getValue());
                var counts = new LinkedHashMap<String, Object>();
                counts.put("policyAny", t.policyAny);
                counts.put("policyAdmitted", t.policyAdmitted);
                counts.put("policyDenied", t.policyDenied);
                counts.put("draws", t.draws);
                counts.put("suppressed", t.suppressed);
                counts.put("probeTicksAdmitted", t.probeTicksAdmitted);
                counts.put("probeTicksDenied", t.probeTicksDenied);
                counts.put("drawsInDenied", t.drawsInDenied);
                counts.put("workDraws", t.workDraws);
                counts.put("streamChecks", t.streamChecks);
                observed.put(side.getKey(), counts);
            }
            // Recorded before the checks, so a failure's receipt still shows every count.
            sink.observed("randomTicks", observed);
            for (var side : sides) {
                var t = TRACKS.get(side.getValue());
                String p = "world_ticks_" + side.getKey() + "_";
                sink.check(p + "driven", t.policyAdmitted >= 1,
                    "The owner's pass reported the admitted section through OrthLib's adapter on " + t.policyAdmitted + " ticks");
                sink.check(p + "draw_count", t.draws == (long) SPEED * t.policyAdmitted,
                    "Every pass drew exactly randomTickSpeed positions in the admitted section: " + t.draws);
                sink.check(p + "suppression", t.probeTicksAdmitted == t.draws - t.suppressed && t.suppressed > 0
                    && t.suppressed < t.draws, "Probe ticks equal draws minus suppressions: " + t.probeTicksAdmitted);
                sink.check(p + "denied", t.policyDenied >= 1 && t.drawsInDenied == 0 && t.probeTicksDenied == 0,
                    "A denied section got no draws and no random ticks");
                sink.check(p + "work", t.workInside && t.workDraws == (long) WORK_BUDGET * t.policyAdmitted,
                    "Section work drew its budget inside its section each pass: " + t.workDraws);
                sink.check(p + "streams", t.streamChecks == t.policyAdmitted && t.streamMismatches == 0,
                    "Each pass's draw stream equals TickStream.of(seed, dimension, tick, section, key)");
            }
        } finally {
            LEASES.forEach(lease -> lease.close());
            LEASES.clear();
        }
    }
}
