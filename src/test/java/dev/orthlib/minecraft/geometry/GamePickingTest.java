package dev.orthlib.minecraft.geometry;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.IndexedShape;
import dev.orthlib.api.geometry.Orientation;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.geometry.ShapeHit;
import dev.orthlib.api.geometry.ShapeSet;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Piece N6 against the game's own ray tracing: {@link AxisAlignedBB#calculateIntercept} and a plain
 * block's {@code collisionRayTrace}. Expected values come from the game, never from the code under test.
 */
class GamePickingTest {
    private static final double CLOSE = 1e-9;
    private static final BlockPos ORIGIN = BlockPos.ORIGIN;
    private static final BlockPos FAR = new BlockPos(29_999_000, 200, -29_998_500);

    /** The game's answer for boxes in block coordinates: each box's intercept, nearest strictly first. */
    private record GameHit(int index, Vec3d point, EnumFacing side) {}

    private static @Nullable GameHit game(List<AxisAlignedBB> boxes, BlockPos pos, Vec3d start, Vec3d end) {
        // As the game's Block.rayTrace: move the segment to the block, intercept, move the point back.
        Vec3d localStart = start.subtract(pos.getX(), pos.getY(), pos.getZ());
        Vec3d localEnd = end.subtract(pos.getX(), pos.getY(), pos.getZ());
        GameHit best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int index = 0; index < boxes.size(); index++) {
            RayTraceResult hit = boxes.get(index).calculateIntercept(localStart, localEnd);
            if (hit == null) continue;
            double distance = localStart.squareDistanceTo(hit.hitVec);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = new GameHit(index, hit.hitVec.add(new Vec3d(pos)), hit.sideHit);
            }
        }
        return best;
    }

    private static ShapeSet<Integer> shapes(List<AxisAlignedBB> boxes) {
        var shapes = new ArrayList<IndexedShape<Integer>>();
        for (int index = 0; index < boxes.size(); index++) {
            shapes.add(new IndexedShape<>(index, GameBoxes.bounds(boxes.get(index))));
        }
        return ShapeSet.of(shapes, 64);
    }

    private static void assertAgrees(List<AxisAlignedBB> boxes, BlockPos pos, Vec3d start, Vec3d end, String what) {
        GameHit expected = game(boxes, pos, start, end);
        RayTraceResult actual = GamePicking.trace(shapes(boxes), pos, start, end);
        if (expected == null) {
            assertNull(actual, what);
            return;
        }
        assertNotNull(actual, what);
        assertEquals(RayTraceResult.Type.BLOCK, actual.typeOfHit, what);
        assertEquals(pos, actual.getBlockPos(), what);
        assertEquals(expected.side(), actual.sideHit, what);
        assertEquals(expected.index(), actual.subHit, what);
        assertEquals(expected.point().x, actual.hitVec.x, CLOSE, what);
        assertEquals(expected.point().y, actual.hitVec.y, CLOSE, what);
        assertEquals(expected.point().z, actual.hitVec.z, CLOSE, what);
        ShapeHit<Integer> hit = GamePicking.shapeHit(actual, Integer.class);
        assertNotNull(hit, what);
        assertEquals(actual.subHit, hit.shapeIndex(), what);
        assertEquals(Integer.valueOf(expected.index()), hit.value(), what);
    }

    private static double in(SplittableRandom random, double low, double high) {
        return low + random.nextDouble() * (high - low);
    }

    private static Vec3d point(SplittableRandom random, BlockPos pos, double low, double high) {
        return new Vec3d(pos.getX() + in(random, low, high), pos.getY() + in(random, low, high),
                pos.getZ() + in(random, low, high));
    }

    private static AxisAlignedBB randomBox(SplittableRandom random) {
        double x = in(random, -0.5, 1.2), y = in(random, -0.5, 1.2), z = in(random, -0.5, 1.2);
        return new AxisAlignedBB(x, y, z, x + in(random, 0.05, 0.8), y + in(random, 0.05, 0.8),
                z + in(random, 0.05, 0.8));
    }

    /** One box, segments starting anywhere (outside, inside), at an ordinary and a far block. */
    @Test void oneBoxAgreesWithTheGamesIntercept() {
        var random = new SplittableRandom(0x06_01);
        int hits = 0;
        for (BlockPos pos : List.of(ORIGIN, FAR)) {
            for (int run = 0; run < 20_000; run++) {
                List<AxisAlignedBB> boxes = List.of(randomBox(random));
                Vec3d start = point(random, pos, -1.5, 2.5), end = point(random, pos, -1.5, 2.5);
                assertAgrees(boxes, pos, start, end, pos + " run " + run);
                if (game(boxes, pos, start, end) != null) hits++;
            }
        }
        assertTrue(hits > 1_000, "enough hits to mean something: " + hits);
    }

    /** Many boxes: the nearest wins, and its index is the hit's subHit. */
    @Test void manyBoxesAgreeWithTheGamesNearestIntercept() {
        var random = new SplittableRandom(0x06_02);
        for (BlockPos pos : List.of(ORIGIN, FAR)) {
            for (int run = 0; run < 10_000; run++) {
                var boxes = new ArrayList<AxisAlignedBB>();
                int count = 1 + random.nextInt(8);
                for (int index = 0; index < count; index++) boxes.add(randomBox(random));
                assertAgrees(boxes, pos, point(random, pos, -1.5, 2.5), point(random, pos, -1.5, 2.5),
                        pos + " run " + run);
            }
        }
    }

    /** A full block agrees with the game's own block trace, Block.collisionRayTrace of a plain block. */
    @SuppressWarnings("deprecation")
    @Test void aFullBlockAgreesWithTheGamesBlockTrace() {
        net.minecraft.init.Bootstrap.register();
        var block = new Block(Material.ROCK);
        var full = ShapeSet.of(List.of(new IndexedShape<>("full", Bounds3.of(0, 0, 0, 1, 1, 1))), 1);
        var random = new SplittableRandom(0x06_03);
        for (BlockPos pos : List.of(ORIGIN, FAR, new BlockPos(-17, 3, 40))) {
            for (int run = 0; run < 10_000; run++) {
                Vec3d start = point(random, pos, -2, 3), end = point(random, pos, -2, 3);
                RayTraceResult expected = block.collisionRayTrace(block.getDefaultState(), null, pos, start, end);
                RayTraceResult actual = GamePicking.trace(full, pos, start, end);
                if (expected == null) {
                    assertNull(actual);
                    continue;
                }
                assertNotNull(actual);
                assertEquals(expected.getBlockPos(), actual.getBlockPos());
                assertEquals(expected.sideHit, actual.sideHit);
                assertEquals(expected.typeOfHit, actual.typeOfHit);
                assertEquals(expected.hitVec.x, actual.hitVec.x, CLOSE);
                assertEquals(expected.hitVec.y, actual.hitVec.y, CLOSE);
                assertEquals(expected.hitVec.z, actual.hitVec.z, CLOSE);
                assertEquals(0, actual.subHit);
                assertEquals("full", GamePicking.shapeHit(actual, String.class).value());
            }
        }
    }

    /** A pipe of the given thickness: its middle, then an arm for each connected face in the game's facing order. */
    private static List<AxisAlignedBB> pipe(int mask, double thickness) {
        double low = (1 - thickness) / 2, high = (1 + thickness) / 2;
        var boxes = new ArrayList<AxisAlignedBB>();
        boxes.add(new AxisAlignedBB(low, low, low, high, high, high));
        for (EnumFacing side : EnumFacing.VALUES) {
            if ((mask & 1 << side.getIndex()) == 0) continue;
            double[] min = {low, low, low}, max = {high, high, high};
            int axis = side.getAxis().ordinal();
            if (side.getAxisDirection() == EnumFacing.AxisDirection.NEGATIVE) {
                min[axis] = 0;
                max[axis] = low;
            } else {
                min[axis] = high;
                max[axis] = 1;
            }
            // An arm of no length cannot be hit and is left out (R-209).
            if (min[axis] < max[axis]) boxes.add(new AxisAlignedBB(min[0], min[1], min[2], max[0], max[1], max[2]));
        }
        return boxes;
    }

    /** The 64 connection masks, at three thicknesses: straight in at each face, and oblique segments. */
    @Test void theSixtyFourPipeMasksAgreeWithTheGame() {
        var random = new SplittableRandom(0x06_04);
        for (double thickness : new double[] {0.25, 0.375, 0.75}) {
            for (int mask = 0; mask < 64; mask++) {
                List<AxisAlignedBB> boxes = pipe(mask, thickness);
                assertEquals(1 + Integer.bitCount(mask), boxes.size());
                assertEquals(boxes, GameBoxes.collisionBoxes(shapes(boxes)), "collision boxes are the shapes");
                for (BlockPos pos : List.of(ORIGIN, FAR)) {
                    Vec3d centre = new Vec3d(pos).add(0.5, 0.5, 0.5);
                    for (EnumFacing side : EnumFacing.VALUES) {
                        Vec3d direction = new Vec3d(side.getDirectionVec());
                        Vec3d start = centre.add(direction.scale(2)), end = centre.subtract(direction.scale(2));
                        assertAgrees(boxes, pos, start, end, "mask " + mask + " from " + side);
                        RayTraceResult hit = GamePicking.trace(shapes(boxes), pos, start, end);
                        assertEquals(side, hit.sideHit);
                        boolean connected = (mask & 1 << side.getIndex()) != 0;
                        assertEquals(connected ? 1 + Integer.bitCount(mask & ((1 << side.getIndex()) - 1)) : 0,
                                hit.subHit, "the arm, or the middle, for mask " + mask + " from " + side);
                    }
                    for (int run = 0; run < 40; run++) {
                        assertAgrees(boxes, pos, point(random, pos, -1, 2), point(random, pos, -1, 2), "mask " + mask);
                    }
                }
            }
        }
    }

    /** A full-width pipe's arms have no length: the game box is refused, so the arms are left out (R-209). */
    @Test void armsOfNoLengthAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> GameBoxes.bounds(new AxisAlignedBB(0, 0, 0, 1, 1, 0)));
        assertEquals(1, pipe(0b111111, 1).size());
    }

    /** Equal hits keep the given order, and the game's strict comparison agrees. */
    @Test void tiesKeepTheGivenOrder() {
        var box = new AxisAlignedBB(0.25, 0.25, 0.25, 0.75, 0.75, 0.75);
        var shapes = ShapeSet.of(List.of(new IndexedShape<>("first", GameBoxes.bounds(box)),
                new IndexedShape<>("second", GameBoxes.bounds(box))), 2);
        Vec3d start = new Vec3d(0.5, 0.5, -1), end = new Vec3d(0.5, 0.5, 2);
        RayTraceResult hit = GamePicking.trace(shapes, ORIGIN, start, end);
        assertEquals(0, hit.subHit);
        assertEquals("first", GamePicking.shapeHit(hit, String.class).value());
        assertEquals(0, game(List.of(box, box), ORIGIN, start, end).index());
    }

    /**
     * A block of one shape traces as the same shape does through the pick's loop (a set of the shape twice, whose tie
     * keeps the first), to the bit, at an ordinary and a far block: from inside, from a face, along a face, through an
     * edge or a corner, ending on the surface, wholly inside, and missing. The game's answers for such boxes are held
     * by the tests above.
     */
    @Test void oneShapeTracesAsTheSameShapeThroughTheLoop() {
        var random = new SplittableRandom(0x06_09);
        int hits = 0, misses = 0, boundaryStarts = 0, edges = 0;
        for (BlockPos pos : List.of(ORIGIN, FAR)) {
            for (int run = 0; run < 20_000; run++) {
                // a box of sixteenths, as block models give them
                int x = random.nextInt(16), y = random.nextInt(16), z = random.nextInt(16);
                var box = new AxisAlignedBB(x / 16.0, y / 16.0, z / 16.0, (x + 1 + random.nextInt(16 - x)) / 16.0,
                        (y + 1 + random.nextInt(16 - y)) / 16.0, (z + 1 + random.nextInt(16 - z)) / 16.0);
                var shape = new IndexedShape<>("only", GameBoxes.bounds(box));
                Vec3d start = sixteenths(random, pos, box, random.nextInt(4));
                Vec3d end = sixteenths(random, pos, box, random.nextInt(4));
                if (random.nextInt(4) == 0) end = new Vec3d(start.x, end.y, end.z); // along a plane
                RayTraceResult alone = GamePicking.trace(ShapeSet.of(List.of(shape), 1), pos, start, end);
                RayTraceResult looping = GamePicking.trace(ShapeSet.of(List.of(shape, shape), 2), pos, start, end);
                String what = pos + " run " + run + ": " + box + " from " + start + " to " + end;
                if (looping == null) {
                    assertNull(alone, what);
                    misses++;
                    continue;
                }
                assertNotNull(alone, what);
                hits++;
                assertEquals(looping.typeOfHit, alone.typeOfHit, what);
                assertEquals(looping.getBlockPos(), alone.getBlockPos(), what);
                assertEquals(looping.sideHit, alone.sideHit, what);
                assertEquals(looping.subHit, alone.subHit, what);
                assertEquals(looping.hitInfo, alone.hitInfo, what);
                assertBits(looping.hitVec.x, alone.hitVec.x, what);
                assertBits(looping.hitVec.y, alone.hitVec.y, what);
                assertBits(looping.hitVec.z, alone.hitVec.z, what);
                ShapeHit<?> hit = GamePicking.shapeHit(alone);
                if (hit.fraction() == 0) boundaryStarts++;
                Vec3d local = alone.hitVec.subtract(pos.getX(), pos.getY(), pos.getZ());
                int planes = (local.x == box.minX || local.x == box.maxX ? 1 : 0)
                        + (local.y == box.minY || local.y == box.maxY ? 1 : 0)
                        + (local.z == box.minZ || local.z == box.maxZ ? 1 : 0);
                if (planes > 1) edges++;
            }
        }
        assertTrue(hits > 5_000, "hits " + hits);
        assertTrue(misses > 5_000, "misses " + misses);
        assertTrue(boundaryStarts > 1_000, "starts on the surface " + boundaryStarts);
        assertTrue(edges > 1_000, "contacts on an edge or a corner " + edges);
    }

    private static void assertBits(double expected, double actual, String what) {
        assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actual), what);
    }

    /**
     * A point of sixteenths about the block at {@code pos}: anywhere near it (kind 0), strictly inside the box (1), on
     * an x face of it (2), or on one of the edges where an x face meets a y face (3).
     */
    private static Vec3d sixteenths(SplittableRandom random, BlockPos pos, AxisAlignedBB box, int kind) {
        double x = random.nextInt(-24, 41) / 16.0, y = random.nextInt(-24, 41) / 16.0;
        double z = random.nextInt(-24, 41) / 16.0;
        double margin = kind == 1 ? 1 / 32.0 : 0;
        if (kind > 0) {
            x = Math.min(Math.max(x, box.minX + margin), box.maxX - margin);
            y = Math.min(Math.max(y, box.minY + margin), box.maxY - margin);
            z = Math.min(Math.max(z, box.minZ + margin), box.maxZ - margin);
        }
        if (kind >= 2) x = random.nextBoolean() ? box.minX : box.maxX;
        if (kind == 3) y = random.nextBoolean() ? box.minY : box.maxY;
        return new Vec3d(pos.getX() + x, pos.getY() + y, pos.getZ() + z);
    }

    /**
     * Where OrthLib's surface rules meet the game's: a start on a face hits there, and a start inside reports the exit,
     * as the game's intercept does; a
     * start sliding along a face hits at once in OrthLib (a boundary start is a hit), while the game, which skips a
     * plane the segment is parallel to, reports the far face. Pinned, not hidden by a tolerance.
     */
    @Test void boundaryStartsArePinned() {
        var box = new AxisAlignedBB(0, 0, 0, 1, 1, 1);
        assertAgrees(List.of(box), ORIGIN, new Vec3d(0, 0.5, 0.5), new Vec3d(2, 0.6, 0.4), "on the west face, inward");
        assertAgrees(List.of(box), ORIGIN, new Vec3d(0, 0.5, 0.5), new Vec3d(-2, 0.6, 0.4), "on the west face, outward");

        assertAgrees(List.of(box), ORIGIN, new Vec3d(0.4, 0.5, 0.5), new Vec3d(3, 0.7, 0.6), "inside: the exit");
        assertAgrees(List.of(box), FAR, new Vec3d(FAR).add(0.4, 0.5, 0.5), new Vec3d(FAR).add(0.45, -2, 0.6),
                "inside, far: the exit");
        assertNull(GamePicking.trace(shapes(List.of(box)), ORIGIN, new Vec3d(0.2, 0.2, 0.2), new Vec3d(0.8, 0.8, 0.8)),
                "wholly inside: no surface crossed");
        RayTraceResult exit = GamePicking.trace(shapes(List.of(box)), ORIGIN, new Vec3d(0.4, 0.5, 0.5),
                new Vec3d(3, 0.7, 0.6));
        assertEquals(EnumFacing.EAST, exit.sideHit);
        assertEquals(1, exit.hitVec.x, CLOSE);

        Vec3d along = new Vec3d(0, 0.5, 0.2), alongEnd = new Vec3d(0, 0.5, 3);
        RayTraceResult orthlib = GamePicking.trace(shapes(List.of(box)), ORIGIN, along, alongEnd);
        assertEquals(EnumFacing.WEST, orthlib.sideHit);
        assertEquals(0.2, orthlib.hitVec.z, 0);
        RayTraceResult vanilla = box.calculateIntercept(along, alongEnd);
        assertEquals(EnumFacing.SOUTH, vanilla.sideHit);
        assertEquals(1, vanilla.hitVec.z, 0);
    }

    /** Nothing the game passes in makes the adapter throw: no length and refused numbers are misses. */
    @Test void refusedInputIsAMiss() {
        var shapes = shapes(List.of(new AxisAlignedBB(0, 0, 0, 1, 1, 1)));
        Vec3d at = new Vec3d(-1, 0.5, 0.5);
        assertNull(GamePicking.trace(shapes, ORIGIN, at, at));
        assertNull(GamePicking.trace(shapes, ORIGIN, at, new Vec3d(Double.NaN, 0.5, 0.5)));
        assertNull(GamePicking.trace(shapes, ORIGIN, new Vec3d(-Double.MAX_VALUE, 0.5, 0.5),
                new Vec3d(Double.MAX_VALUE, 0.5, 0.5)));
        assertNull(GamePicking.trace(ShapeSet.<Integer>of(List.of(), 0), ORIGIN, at, new Vec3d(2, 0.5, 0.5)));
        assertNull(GamePicking.shapeHit(null));
        assertNull(GamePicking.shapeHit(new RayTraceResult(at, EnumFacing.UP, ORIGIN)));
        RayTraceResult hit = GamePicking.trace(shapes, ORIGIN, at, new Vec3d(2, 0.5, 0.5));
        assertNull(GamePicking.shapeHit(hit, String.class), "a value of another type is not handed out");
    }

    /** A turned shape traces as its turned box does in the game, and its side is the turned face. */
    @Test void orientedShapesTraceAsTheirGameBoxes() {
        var random = new SplittableRandom(0x06_05);
        Bounds3 local = Bounds3.of(0.125, 0, 0.25, 0.5, 0.75, 1);
        for (Orientation orientation : Orientation.all()) {
            var shape = new IndexedShape<>(7, local, orientation.aboutBlockCentre());
            var set = ShapeSet.of(List.of(shape), 1);
            List<AxisAlignedBB> turned = GameBoxes.collisionBoxes(set);
            for (int run = 0; run < 400; run++) {
                Vec3d start = point(random, FAR, -1, 2), end = point(random, FAR, -1, 2);
                GameHit expected = game(turned, FAR, start, end);
                RayTraceResult actual = GamePicking.trace(set, FAR, start, end);
                if (expected == null) {
                    assertNull(actual);
                    continue;
                }
                assertEquals(expected.side(), actual.sideHit, orientation.toString());
                assertEquals(expected.point().x, actual.hitVec.x, CLOSE);
                assertEquals(expected.point().y, actual.hitVec.y, CLOSE);
                assertEquals(expected.point().z, actual.hitVec.z, CLOSE);
                BoxFace localFace = GamePicking.shapeHit(actual).localFace();
                assertEquals(Facings.face(actual.sideHit), orientation.apply(localFace), "the side is the turned face");
            }
        }
    }

    /** Client and server get the same hit from the same shapes and segment: the result is a function of them. */
    @Test void theSameShapesAndSegmentGiveTheSameHit() {
        var random = new SplittableRandom(0x06_06);
        for (int run = 0; run < 2_000; run++) {
            List<AxisAlignedBB> boxes = pipe(random.nextInt(64), 0.375);
            Vec3d start = point(random, FAR, -1, 2), end = point(random, FAR, -1, 2);
            RayTraceResult one = GamePicking.trace(shapes(boxes), FAR, start, end);
            RayTraceResult two = GamePicking.trace(shapes(List.copyOf(boxes)), FAR,
                    new Vec3d(start.x, start.y, start.z), new Vec3d(end.x, end.y, end.z));
            if (one == null) {
                assertNull(two);
                continue;
            }
            assertEquals(one.hitVec, two.hitVec);
            assertEquals(one.sideHit, two.sideHit);
            assertEquals(one.subHit, two.subHit);
            assertEquals(one.hitInfo, two.hitInfo);
        }
    }

    /** Collision boxes are offset and filtered as the game's addCollisionBoxToList does. */
    @Test void collisionBoxesAreOffsetAndFiltered() {
        List<AxisAlignedBB> boxes = pipe(0b000011, 0.375);
        var set = shapes(boxes);
        var entity = new AxisAlignedBB(FAR).offset(0, -0.8, 0).grow(-0.1);
        var expected = new ArrayList<AxisAlignedBB>();
        for (AxisAlignedBB box : boxes) {
            AxisAlignedBB offset = box.offset(FAR);
            if (offset.intersects(entity)) expected.add(offset);
        }
        var actual = new ArrayList<AxisAlignedBB>();
        GameBoxes.addCollisionBoxes(set, FAR, entity, actual);
        assertEquals(expected, actual);
        assertEquals(1, actual.size(), "only the down arm reaches below the block");
    }

    /** A map that does not keep the axes has no exact game box, so collision refuses it; picking still works. */
    @Test void collisionRefusesMapsThatBreakTheAxes() {
        var sheared = Affine3.of(1, 0.5, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0);
        var set = ShapeSet.of(List.of(new IndexedShape<>(1, Bounds3.of(0, 0, 0, 0.5, 0.5, 0.5), sheared)), 1);
        assertThrows(IllegalArgumentException.class, () -> GameBoxes.collisionBoxes(set));
        assertThrows(IllegalArgumentException.class,
                () -> GameBoxes.addCollisionBoxes(set, ORIGIN, new AxisAlignedBB(ORIGIN), new ArrayList<>()));
        RayTraceResult hit = GamePicking.trace(set, ORIGIN, new Vec3d(0.3, 0.25, -1), new Vec3d(0.3, 0.25, 2));
        assertEquals(EnumFacing.NORTH, hit.sideHit);
        var scaled = ShapeSet.of(List.of(new IndexedShape<>(1, Bounds3.of(0, 0, 0, 1, 1, 1),
                Affine3.scale(-0.5, 1, 0.25))), 1);
        assertEquals(List.of(new AxisAlignedBB(-0.5, 0, 0, 0, 1, 0.25)), GameBoxes.collisionBoxes(scaled));
    }

    @Test void boxesConvertBothWays() {
        var box = new AxisAlignedBB(-0.25, 0.125, 0.5, 1, 2, 3.5);
        assertEquals(box, GameBoxes.box(GameBoxes.bounds(box)));
        assertEquals(new Point3(-0.25, 0.125, 0.5), GameBoxes.bounds(box).minimum());
    }

    /**
     * The side is the facing of the hit's normal and the point is the hit's position moved to the block, exactly,
     * for shapes with and without a map, on a lattice of eighths where corners and edges are common.
     */
    @Test void theSideIsTheFacingOfTheNormalAndThePointIsTheHitsPosition() {
        var random = new SplittableRandom(0x06_07);
        var maps = new ArrayList<Affine3>();
        maps.add(Affine3.identity());
        maps.add(Affine3.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0));
        maps.add(Affine3.of(1, 0.5, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0));
        maps.add(Affine3.scale(-0.5, 1, 0.25));
        for (Orientation orientation : Orientation.all()) maps.add(orientation.aboutBlockCentre());
        int hits = 0;
        for (Affine3 map : maps) {
            for (int mask = 0; mask < 64; mask += 1 + random.nextInt(4)) {
                var shapes = new ArrayList<IndexedShape<Integer>>();
                for (AxisAlignedBB box : pipe(mask, 0.375)) shapes.add(new IndexedShape<>(shapes.size(), GameBoxes.bounds(box), map));
                var set = ShapeSet.of(shapes, 64);
                for (BlockPos pos : List.of(ORIGIN, FAR)) {
                    for (int run = 0; run < 200; run++) {
                        Vec3d start = new Vec3d(pos).add((random.nextInt(25) - 8) / 8.0, (random.nextInt(25) - 8) / 8.0,
                                (random.nextInt(25) - 8) / 8.0);
                        Vec3d end = new Vec3d(pos).add((random.nextInt(25) - 8) / 8.0, (random.nextInt(25) - 8) / 8.0,
                                (random.nextInt(25) - 8) / 8.0);
                        RayTraceResult actual = GamePicking.trace(set, pos, start, end);
                        if (actual == null) continue;
                        hits++;
                        ShapeHit<?> hit = GamePicking.shapeHit(actual);
                        assertEquals(GamePicking.facing(hit.normal()), actual.sideHit, map + " " + start + " " + end);
                        Point3 at = hit.position();
                        assertEquals(new Vec3d(at.x() + pos.getX(), at.y() + pos.getY(), at.z() + pos.getZ()), actual.hitVec);
                        assertEquals(hit.shapeIndex(), actual.subHit);
                    }
                }
            }
        }
        assertTrue(hits > 5_000, "hits " + hits);
    }

    /** The rule facing had before it answered directly, through BoxFace and Facings: the facing must answer as it did. */
    private static EnumFacing facingAsBefore(Point3 normal) {
        double x = Math.abs(normal.x()), y = Math.abs(normal.y()), z = Math.abs(normal.z());
        int axis = x >= y && x >= z ? 0 : y >= z ? 1 : 2;
        double component = axis == 0 ? normal.x() : axis == 1 ? normal.y() : normal.z();
        BoxFace face = switch (axis) {
            case 0 -> component < 0 ? BoxFace.MIN_X : BoxFace.MAX_X;
            case 1 -> component < 0 ? BoxFace.MIN_Y : BoxFace.MAX_Y;
            default -> component < 0 ? BoxFace.MIN_Z : BoxFace.MAX_Z;
        };
        return Facings.facing(face);
    }

    @Test void theFacingOfANormalIsAsBefore() {
        var normals = new ArrayList<Point3>();
        double[] parts = {-1, -0.6, -0.5, -0.0, 0.0, 0.5, 0.6, 1, Math.sqrt(0.5), -Math.sqrt(0.5)};
        for (double x : parts) for (double y : parts) for (double z : parts) normals.add(new Point3(x, y, z));
        var random = new SplittableRandom(0x06_08);
        for (int i = 0; i < 10_000; i++) normals.add(new Point3(in(random, -1, 1), in(random, -1, 1), in(random, -1, 1)));
        for (Orientation orientation : Orientation.all()) {
            for (BoxFace face : BoxFace.values()) normals.add(orientation.aboutBlockCentre().normal(face));
        }
        for (Point3 normal : normals) assertEquals(facingAsBefore(normal), GamePicking.facing(normal), normal.toString());
    }

    @Test void theSideIsTheNearestFacingWithTiesInFaceOrder() {
        assertEquals(EnumFacing.WEST, GamePicking.facing(new Point3(-1, 0, 0)));
        assertEquals(EnumFacing.UP, GamePicking.facing(new Point3(0.6, 0.8, 0)));
        double half = Math.sqrt(0.5);
        assertEquals(EnumFacing.EAST, GamePicking.facing(new Point3(half, half, 0)));
        assertEquals(EnumFacing.DOWN, GamePicking.facing(new Point3(0, -half, half)));
    }
}
