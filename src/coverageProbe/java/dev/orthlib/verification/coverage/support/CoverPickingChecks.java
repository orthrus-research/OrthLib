package dev.orthlib.verification.coverage.support;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.IndexedShape;
import dev.orthlib.api.geometry.PickResult;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.geometry.Segment3;
import dev.orthlib.api.geometry.ShapeHit;
import dev.orthlib.api.geometry.ShapeSet;
import net.minecraft.client.Minecraft;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Probe-owned cover policy over supplied G1 shapes. Native vectors/results are adapted
 * on actual client and integrated-server threads; no block/provider lookup occurs.
 * Source references define the behavior obligation, not an implementation to copy.
 */
public final class CoverPickingChecks {
    public static final int EXPECTED_CASES = 957;
    private static final Bounds3 UNIT = Bounds3.of(0, 0, 0, 1, 1, 1);
    private static final EnumFacing[] FACES = { EnumFacing.DOWN, EnumFacing.UP, EnumFacing.NORTH,
        EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST };
    private static final List<BlockPos> ORIGINS = List.of(BlockPos.ORIGIN, new BlockPos(-17, -3, 31),
        new BlockPos(29_999_999, 4096, -29_999_999));
    private static final double[] CELLS = { .125, .5, .875 };
    // Independent expected table: tangent A major, tangent B minor. No production
    // classifier is called while constructing these expected outcomes.
    private static final EnumFacing[][] GRID_EXPECTED = {
        { EnumFacing.UP, EnumFacing.WEST, EnumFacing.UP, EnumFacing.NORTH, EnumFacing.DOWN,
            EnumFacing.SOUTH, EnumFacing.UP, EnumFacing.EAST, EnumFacing.UP },
        { EnumFacing.DOWN, EnumFacing.WEST, EnumFacing.DOWN, EnumFacing.NORTH, EnumFacing.UP,
            EnumFacing.SOUTH, EnumFacing.DOWN, EnumFacing.EAST, EnumFacing.DOWN },
        { EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.SOUTH, EnumFacing.DOWN, EnumFacing.NORTH,
            EnumFacing.UP, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.SOUTH },
        { EnumFacing.NORTH, EnumFacing.WEST, EnumFacing.NORTH, EnumFacing.DOWN, EnumFacing.SOUTH,
            EnumFacing.UP, EnumFacing.NORTH, EnumFacing.EAST, EnumFacing.NORTH },
        { EnumFacing.EAST, EnumFacing.NORTH, EnumFacing.EAST, EnumFacing.DOWN, EnumFacing.WEST,
            EnumFacing.UP, EnumFacing.EAST, EnumFacing.SOUTH, EnumFacing.EAST },
        { EnumFacing.WEST, EnumFacing.NORTH, EnumFacing.WEST, EnumFacing.DOWN, EnumFacing.EAST,
            EnumFacing.UP, EnumFacing.WEST, EnumFacing.SOUTH, EnumFacing.WEST }
    };

    private CoverPickingChecks() { }

    public record Result(int cases, boolean clientThread, boolean serverThread, boolean worldSideParity,
                         String clientDigest, String serverDigest, Map<String, Object> observations) {
        public Result {
            Objects.requireNonNull(clientDigest);
            Objects.requireNonNull(serverDigest);
            observations = Map.copyOf(observations);
        }
    }

    /** Actual native-adapted outcomes, retained separately for each owner thread. */
    public record CaseRow(String id, String group, List<Integer> origin, List<Double> rayStart,
                          List<Double> rayEnd, String payload, boolean hit, String geometricFace,
                          String selectedFace, int shapeIndex, Double fraction, List<Double> localHit,
                          List<Double> worldHit) {
        public CaseRow {
            origin = List.copyOf(origin);
            rayStart = List.copyOf(rayStart);
            rayEnd = List.copyOf(rayEnd);
            if (localHit != null) localHit = List.copyOf(localHit);
            if (worldHit != null) worldHit = List.copyOf(worldHit);
        }
    }

    /** Completes on the integrated-server thread. The caller consumes the result on its own thread. */
    public static CompletableFuture<Result> start(Minecraft minecraft) {
        Objects.requireNonNull(minecraft);
        if (!minecraft.isCallingFromMinecraftThread()) throw new IllegalStateException("Picking fixture requires client owner");
        var server = minecraft.getIntegratedServer();
        var clientWorld = minecraft.world;
        if (server == null || clientWorld == null || !clientWorld.isRemote || server.isDedicatedServer()) {
            throw new IllegalStateException("Picking fixture requires an actual connected integrated world");
        }
        long clientThreadId = Thread.currentThread().threadId();
        Evaluation client = evaluate();
        var completion = new CompletableFuture<Result>();
        server.addScheduledTask(() -> {
            try {
                boolean serverOwner = server.isCallingFromMinecraftThread();
                var serverWorld = server.getWorld(0);
                if (!serverOwner || serverWorld == null || serverWorld.isRemote) {
                    throw new IllegalStateException("Picking fixture did not reach the integrated-server world owner");
                }
                long serverThreadId = Thread.currentThread().threadId();
                if (serverThreadId == clientThreadId) throw new IllegalStateException("Native side threads were not distinct");
                Evaluation remote = evaluate();
                if (client.cases != remote.cases || !client.digest.equals(remote.digest)
                        || !client.groupCounts.equals(remote.groupCounts) || !client.rows.equals(remote.rows)
                        || !client.rowsDigest.equals(remote.rowsDigest)) {
                    throw new IllegalStateException("Native supplied-geometry side results differ");
                }
                var facts = new LinkedHashMap<String, Object>();
                facts.put("casesPerSide", client.cases);
                facts.put("totalEvaluations", client.cases + remote.cases);
                facts.put("caseGroups", client.groupCounts);
                facts.put("rowSchema", 1);
                facts.put("clientRows", client.rows);
                facts.put("serverRows", remote.rows);
                facts.put("clientRowsDigest", client.rowsDigest);
                facts.put("serverRowsDigest", remote.rowsDigest);
                facts.put("rowDigestFormat", "UTF-8 lines: id|group|payload|H-or-M|origin CSV|rayStart bits CSV|rayEnd bits CSV|geometric-or--|selected-or--|shapeIndex|fraction bits-or--|localHit bits CSV-or--|worldHit bits CSV-or--; LF terminator; double bits are 16 lowercase hexadecimal digits");
                facts.put("clientThreadId", clientThreadId);
                facts.put("serverThreadId", serverThreadId);
                facts.put("clientWorldRemote", true);
                facts.put("serverWorldRemote", false);
                facts.put("originCount", ORIGINS.size());
                facts.put("origins", ORIGINS.stream().map(pos -> List.of(pos.getX(), pos.getY(), pos.getZ())).toList());
                facts.put("policyOwner", "probe-owned cover/pipe/primary/grid adapter");
                facts.put("geometryOwner", "identical explicitly supplied immutable shapes");
                facts.put("nativeScope", "actual client and integrated-server threads in one installed client process");
                facts.put("blockOrProviderReadScope", "adapter performs no block/provider query or world ray trace");
                facts.put("dedicatedServerQualified", false);
                facts.put("consumerAdapterQualified", false);
                completion.complete(new Result(client.cases, true, serverOwner, clientWorld.isRemote && !serverWorld.isRemote,
                    client.digest, remote.digest, facts));
            } catch (Throwable failure) { completion.completeExceptionally(failure); }
        });
        return completion;
    }

    private static Evaluation evaluate() {
        Accumulator results = new Accumulator();
        for (BlockPos origin : ORIGINS) {
            for (int faceIndex = 0; faceIndex < FACES.length; faceIndex++) {
                EnumFacing face = FACES[faceIndex];
                for (int a = 0; a < CELLS.length; a++) for (int b = 0; b < CELLS.length; b++) {
                    Point3 target = facePoint(face, CELLS[a], CELLS[b]);
                    Segment3 ray = approach(face, target);
                    EnumFacing gridExpected = GRID_EXPECTED[faceIndex][a * 3 + b];
                    hit(results, "primary-grid", origin, one(new Primary(true)), ray, face, gridExpected, 2.0 / 3, 0);
                    hit(results, "unknown-fallback", origin, one(Fallback.UNKNOWN), ray, face, gridExpected, 2.0 / 3, 0);
                    hit(results, "plain-fallback", origin, one(Fallback.PLAIN), ray, face, gridExpected, 2.0 / 3, 0);
                    hit(results, "primary-direct", origin, one(new Primary(false)), ray, face, face, 2.0 / 3, 0);
                }
                for (double[] coordinates : new double[][] { { .25, .5 }, { .75, .5 }, { .5, .25 }, { .5, .75 } }) {
                    Segment3 ray = approach(face, facePoint(face, coordinates[0], coordinates[1]));
                    for (Payload payload : List.of(new Primary(true), Fallback.UNKNOWN, Fallback.PLAIN)) {
                        hit(results, "quarter-boundary", origin, one(payload), ray, face, face, 2.0 / 3, 0);
                    }
                }
                EnumFacing coverSide = face.getOpposite();
                EnumFacing pipeSide = FACES[(faceIndex + 1) % FACES.length];
                Segment3 central = approach(face, facePoint(face, .5, .5));
                hit(results, "cover-payload", origin, one(new Cover(coverSide)), central, face, coverSide, 2.0 / 3, 0);
                hit(results, "pipe-payload", origin, one(new Pipe(pipeSide)), central, face, pipeSide, 2.0 / 3, 0);
                Point3 center = new Point3(.5, .5, .5);
                hit(results, "inside-first-exit", origin, one(new Primary(false)),
                    new Segment3(center, outside(face, facePoint(face, .5, .5))), face, face, 1.0 / 3, 0);
                hit(results, "boundary-start", origin, one(new Primary(false)),
                    new Segment3(facePoint(face, .5, .5), center), face, face, 0, 0);
            }
            misses(results, "contained-miss", origin, new Segment3(new Point3(.25, .5, .5), new Point3(.75, .5, .5)));
            misses(results, "outside-miss", origin, new Segment3(new Point3(-1, 2, -1), new Point3(-1, 2, 2)));
            Segment3 tieRay = new Segment3(new Point3(.5, .5, -1), new Point3(.5, .5, .5));
            var cover = new IndexedShape<Payload>(new Cover(EnumFacing.WEST), UNIT);
            var pipe = new IndexedShape<Payload>(new Pipe(EnumFacing.EAST), UNIT);
            hit(results, "ordered-tie", origin, ShapeSet.of(List.of(cover, pipe), 2), tieRay,
                EnumFacing.NORTH, EnumFacing.WEST, 2.0 / 3, 0);
            hit(results, "ordered-tie", origin, ShapeSet.of(List.of(pipe, cover), 2), tieRay,
                EnumFacing.NORTH, EnumFacing.EAST, 2.0 / 3, 0);
            hit(results, "corner-tie", origin, one(new Primary(false)),
                new Segment3(new Point3(-1, -1, -1), new Point3(.5, .5, .5)), EnumFacing.WEST, EnumFacing.WEST, 2.0 / 3, 0);
            hit(results, "corner-tie", origin, one(new Primary(false)),
                new Segment3(new Point3(2, 2, 2), new Point3(.5, .5, .5)), EnumFacing.EAST, EnumFacing.EAST, 2.0 / 3, 0);
            hit(results, "corner-tie", origin, one(new Primary(false)),
                new Segment3(new Point3(.5, .5, .5), new Point3(2, 2, 2)), EnumFacing.EAST, EnumFacing.EAST, 1.0 / 3, 0);
        }
        if (results.cases != EXPECTED_CASES) throw new IllegalStateException("Picking case inventory changed: " + results.cases);
        return new Evaluation(results.cases, results.finish(), Map.copyOf(results.groups),
            List.copyOf(results.rows), results.finishRows());
    }

    private static ShapeSet<Payload> one(Payload payload) {
        return ShapeSet.of(List.of(new IndexedShape<>(payload, UNIT)), 1);
    }

    private static void hit(Accumulator results, String group, BlockPos origin, ShapeSet<Payload> shapes,
                            Segment3 ray, EnumFacing expectedGeometric, EnumFacing expectedSelected,
                            double expectedFraction, int expectedIndex) {
        PickResult<Payload> result = shapes.pick(ray);
        if (!(result instanceof PickResult.Hit<Payload> found)) throw new IllegalStateException(group + " unexpectedly missed");
        ShapeHit<Payload> hit = found.hit();
        EnumFacing geometric = facing(hit.localFace());
        // Translate in double precision; subtract the exact integer origin before
        // the consumer's float grid conversion, including negative/large origins.
        Vec3d worldHit = new Vec3d(origin.getX() + hit.position().x(), origin.getY() + hit.position().y(),
            origin.getZ() + hit.position().z());
        RayTraceResult nativeHit = new RayTraceResult(worldHit, geometric, origin);
        EnumFacing selected = choose(hit.value(), nativeHit);
        if (nativeHit.typeOfHit != RayTraceResult.Type.BLOCK || geometric != expectedGeometric
                || selected != expectedSelected || hit.shapeIndex() != expectedIndex
                || Math.abs(hit.fraction() - expectedFraction) > 1e-12) {
            throw new IllegalStateException(group + " expected " + expectedGeometric + "/" + expectedSelected
                + " at " + expectedFraction + " but got " + geometric + "/" + selected + " at " + hit.fraction());
        }
        CaseRow row = new CaseRow(results.nextId(origin), group, coordinates(origin), coordinates(ray.start()),
            coordinates(ray.end()), payloadName(hit.value()), true, nativeHit.sideHit.name(), selected.name(),
            hit.shapeIndex(), hit.fraction(), coordinates(hit.position()),
            List.of(nativeHit.hitVec.x, nativeHit.hitVec.y, nativeHit.hitVec.z));
        results.add(group, origin + ":" + geometric + ":" + selected + ":" + hit.shapeIndex() + ":"
            + Double.toHexString(hit.fraction()) + ":" + Double.toHexString(worldHit.x) + ":"
            + Double.toHexString(worldHit.y) + ":" + Double.toHexString(worldHit.z), row);
    }

    private static void misses(Accumulator results, String group, BlockPos origin, Segment3 ray) {
        if (!(one(Fallback.PLAIN).pick(ray) instanceof PickResult.Miss<?>)) throw new IllegalStateException(group + " hit unexpectedly");
        CaseRow row = new CaseRow(results.nextId(origin), group, coordinates(origin), coordinates(ray.start()),
            coordinates(ray.end()), "PLAIN", false, null, null, -1, null, null, null);
        results.add(group, origin + ":MISS", row);
    }

    private static List<Integer> coordinates(BlockPos position) {
        return List.of(position.getX(), position.getY(), position.getZ());
    }

    private static List<Double> coordinates(Point3 point) { return List.of(point.x(), point.y(), point.z()); }

    private static String payloadName(Payload payload) {
        return switch (payload) {
            case Cover cover -> "COVER:" + cover.side.name();
            case Pipe pipe -> "PIPE:" + pipe.side.name();
            case Primary primary -> primary.grid ? "PRIMARY:GRID" : "PRIMARY:DIRECT";
            case Fallback fallback -> fallback.name();
        };
    }

    private static EnumFacing choose(Payload payload, RayTraceResult hit) {
        if (payload instanceof Cover cover) return cover.side;
        if (payload instanceof Pipe pipe) return pipe.side;
        if (payload instanceof Primary primary && !primary.grid) return hit.sideHit;
        return grid(hit);
    }

    /** Independent axis classifier expressing the registered consumer grid policy. */
    private static EnumFacing grid(RayTraceResult hit) {
        BlockPos origin = hit.getBlockPos();
        float[] local = { (float) (hit.hitVec.x - origin.getX()), (float) (hit.hitVec.y - origin.getY()),
            (float) (hit.hitVec.z - origin.getZ()) };
        int normalAxis = switch (hit.sideHit.getAxis()) { case X -> 0; case Y -> 1; case Z -> 2; };
        int first = normalAxis == 0 ? 2 : 0;
        int second = normalAxis == 1 ? 2 : 1;
        int a = band(local[first]), b = band(local[second]);
        if (a != 0 && b != 0) return hit.sideHit.getOpposite();
        if (a != 0) return axisFace(first, a);
        return b != 0 ? axisFace(second, b) : hit.sideHit;
    }

    private static int band(float coordinate) { return coordinate < .25f ? -1 : coordinate > .75f ? 1 : 0; }

    private static EnumFacing axisFace(int axis, int sign) {
        return switch (axis) {
            case 0 -> sign < 0 ? EnumFacing.WEST : EnumFacing.EAST;
            case 1 -> sign < 0 ? EnumFacing.DOWN : EnumFacing.UP;
            case 2 -> sign < 0 ? EnumFacing.NORTH : EnumFacing.SOUTH;
            default -> throw new AssertionError(axis);
        };
    }

    private static EnumFacing facing(BoxFace face) { return axisFace(face.axis(), face.sign()); }

    private static Point3 facePoint(EnumFacing face, double a, double b) {
        double normal = face.getAxisDirection() == EnumFacing.AxisDirection.NEGATIVE ? 0 : 1;
        return switch (face.getAxis()) {
            case X -> new Point3(normal, b, a);
            case Y -> new Point3(a, normal, b);
            case Z -> new Point3(a, b, normal);
        };
    }

    private static Point3 outside(EnumFacing face, Point3 target) {
        double normal = face.getAxisDirection() == EnumFacing.AxisDirection.NEGATIVE ? -1 : 2;
        return switch (face.getAxis()) {
            case X -> new Point3(normal, target.y(), target.z());
            case Y -> new Point3(target.x(), normal, target.z());
            case Z -> new Point3(target.x(), target.y(), normal);
        };
    }

    private static Segment3 approach(EnumFacing face, Point3 target) {
        Point3 inner = switch (face.getAxis()) {
            case X -> new Point3(.5, target.y(), target.z());
            case Y -> new Point3(target.x(), .5, target.z());
            case Z -> new Point3(target.x(), target.y(), .5);
        };
        return new Segment3(outside(face, target), inner);
    }

    private sealed interface Payload permits Cover, Pipe, Primary, Fallback { }
    private record Cover(EnumFacing side) implements Payload { }
    private record Pipe(EnumFacing side) implements Payload { }
    private record Primary(boolean grid) implements Payload { }
    private enum Fallback implements Payload { PLAIN, UNKNOWN }
    private record Evaluation(int cases, String digest, Map<String, Integer> groupCounts,
                              List<CaseRow> rows, String rowsDigest) { }

    private static final class Accumulator {
        final MessageDigest digest;
        final MessageDigest rowsDigest;
        final Map<String, Integer> groups = new LinkedHashMap<>();
        final List<CaseRow> rows = new ArrayList<>(EXPECTED_CASES);
        int cases;
        Accumulator() {
            try {
                digest = MessageDigest.getInstance("SHA-256");
                rowsDigest = MessageDigest.getInstance("SHA-256");
            }
            catch (NoSuchAlgorithmException unavailable) { throw new AssertionError(unavailable); }
        }
        String nextId(BlockPos origin) { return ORIGINS.indexOf(origin) + ":" + cases % (EXPECTED_CASES / ORIGINS.size()); }
        void add(String group, String outcome, CaseRow row) {
            if (++cases > EXPECTED_CASES) throw new IllegalStateException("Picking fixture case budget exceeded");
            groups.merge(group, 1, Integer::sum);
            digest.update((group + ":" + outcome + "\n").getBytes(StandardCharsets.UTF_8));
            rows.add(row);
            rowsDigest.update(canonical(row).getBytes(StandardCharsets.UTF_8));
        }
        String finish() { return HexFormat.of().formatHex(digest.digest()); }
        String finishRows() { return HexFormat.of().formatHex(rowsDigest.digest()); }

        private static String canonical(CaseRow row) {
            return row.id + "|" + row.group + "|" + row.payload + "|" + (row.hit ? "H" : "M") + "|"
                + row.origin.get(0) + "," + row.origin.get(1) + "," + row.origin.get(2) + "|"
                + bits(row.rayStart) + "|" + bits(row.rayEnd) + "|"
                + (row.geometricFace == null ? "-" : row.geometricFace) + "|"
                + (row.selectedFace == null ? "-" : row.selectedFace) + "|" + row.shapeIndex + "|"
                + (row.fraction == null ? "-" : bits(row.fraction)) + "|"
                + bits(row.localHit) + "|" + bits(row.worldHit) + "\n";
        }

        private static String bits(List<Double> values) {
            return values == null ? "-" : bits(values.get(0)) + "," + bits(values.get(1)) + "," + bits(values.get(2));
        }

        private static String bits(double value) { return HexFormat.of().toHexDigits(Double.doubleToRawLongBits(value)); }
    }
}
