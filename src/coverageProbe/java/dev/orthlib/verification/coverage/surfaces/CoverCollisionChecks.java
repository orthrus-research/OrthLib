package dev.orthlib.verification.coverage.surfaces;

import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Explicit consumer overlap tolerance, distinct from native strict AABB intersection. */
public final class CoverCollisionChecks {
    private static final double EPSILON = 1e-5;
    private CoverCollisionChecks() { }
    public static void run(CoverageContext context) throws Exception {
        AxisAlignedBB fixed = new AxisAlignedBB(-4, 7, -3, -3, 8, -2);
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean correct = true, distinct = true;
        String[] labels = {"touching", "half_epsilon", "epsilon", "twice_epsilon"};
        double[] depths = {0, EPSILON / 2, EPSILON, EPSILON * 2};
        for (EnumFacing face : EnumFacing.VALUES) for (int sample = 0; sample < depths.length; sample++) {
            int axis = face.getAxis() == EnumFacing.Axis.X ? 0 : face.getAxis() == EnumFacing.Axis.Y ? 1 : 2;
            int sign = face.getAxisDirection() == EnumFacing.AxisDirection.POSITIVE ? 1 : -1;
            double[] low = {-4, 7, -3}, high = {-3, 8, -2};
            if (sign > 0) { low[axis] = high[axis] - depths[sample]; high[axis] = low[axis] + 1; }
            else { high[axis] = low[axis] + depths[sample]; low[axis] = high[axis] - 1; }
            AxisAlignedBB adjacent = new AxisAlignedBB(low[0], low[1], low[2], high[0], high[1], high[2]);
            boolean actual = overlaps(fixed, adjacent), reverse = overlaps(adjacent, fixed);
            boolean nativeStrict = fixed.intersects(adjacent);
            boolean expected = sample == 3;
            correct &= actual == expected && reverse == expected;
            distinct &= nativeStrict == (sample > 0);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", "cover_collision_" + face.name().toLowerCase(java.util.Locale.ROOT) + "_" + labels[sample]);
            row.put("face", face.name()); row.put("depth", depths[sample]); row.put("first", bounds(fixed)); row.put("second", bounds(adjacent));
            row.put("epsilon", EPSILON); row.put("expected", expected); row.put("actual", actual); row.put("reverse", reverse); row.put("native_strict", nativeStrict);
            rows.add(row);
        }
        List<Map<String, Object>> gates = new ArrayList<>();
        for (double thickness : new double[]{-.125, 0, .0625}) for (boolean nonempty : List.of(false, true)) {
            List<AxisAlignedBB> supplied = nonempty ? List.of(fixed) : List.of();
            boolean actual = collides(thickness, fixed, supplied), expected = thickness > 0 && nonempty;
            correct &= actual == expected;
            gates.add(Map.of("thickness", thickness, "supplied_count", supplied.size(), "expected", expected, "actual", actual));
        }
        context.check("cover_collision_tolerance", rows.size() == 24 && gates.size() == 6 && correct && distinct,
                "Explicit consumer epsilon overlap rejects contact and penetration at/below 1e-5; native strict AABB intersection is separately recorded");
        context.data("cover_collision", Map.of("schema", 1, "rows", rows, "gates", gates, "epsilon", EPSILON,
                "source_sha256", "0942fc3d118a0f7eb210a9bf881468cdd8fcc09621b0a6e7677937e03a197d7c",
                "scope", "Owner six-comparison placement policy over supplied native boxes; no generic OrthLib or native AABB behavior replacement"));
    }
    private static boolean collides(double thickness, AxisAlignedBB plate, List<AxisAlignedBB> suppliedBodyBoxes) {
        if (!(thickness > 0)) return false;
        for (AxisAlignedBB box : suppliedBodyBoxes) if (overlaps(plate, box)) return true;
        return false;
    }
    private static boolean overlaps(AxisAlignedBB first, AxisAlignedBB second) {
        return first.maxX - EPSILON > second.minX && second.maxX - EPSILON > first.minX
                && first.maxY - EPSILON > second.minY && second.maxY - EPSILON > first.minY
                && first.maxZ - EPSILON > second.minZ && second.maxZ - EPSILON > first.minZ;
    }
    private static double[] bounds(AxisAlignedBB box) { return new double[]{box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ}; }
}
