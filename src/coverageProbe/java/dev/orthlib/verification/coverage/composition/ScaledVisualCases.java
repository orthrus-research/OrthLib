package dev.orthlib.verification.coverage.composition;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Independently authored supplied compositions for AUD-04/C03/C05. Native execution,
 * borrowed atlas lifetime and output observations belong to the composition host.
 * The selected turbine material-slot outcomes are explicit inputs, not a legacy
 * pipeline implementation. Color controls separately compose raw vertex colors.
 */
final class ScaledVisualCases {
    static final int CASE_COUNT = 190;
    private static final Bounds3 UNIT = Bounds3.of(0, 0, 0, 1, 1, 1);
    private static final Bounds3 GLASS = Bounds3.of(1.0 / 16, 1.0 / 16, 1.0 / 16,
        15.0 / 16, 15.0 / 16, 15.0 / 16);
    private static final int WHITE = 0xffffffff;
    private static final int PAINT = 0x803c7bc5;
    private static final int[] ROTOR_RGB = {0xb257d9, 0xffffff};
    private static final int LIQUID_ARGB = 0xcc247db3;
    private static final int GAS_ARGB = 0x884fd28a;
    private static final String RING = "minecraft:blocks/iron_block";
    private static final String BACKGROUND = "minecraft:blocks/stone";
    private static final String IDLE = "minecraft:blocks/diamond_block";
    private static final String ACTIVE = "minecraft:blocks/gold_block";
    private static final String LIQUID = "minecraft:blocks/wool_colored_light_blue";
    private static final String GAS = "minecraft:blocks/wool_colored_lime";
    private static final String SCREEN = "minecraft:blocks/glass";
    private static final String SHELL = "minecraft:blocks/quartz_block_side";
    private static final List<CompositionCase> CASES = build();

    private ScaledVisualCases() { }

    static List<CompositionCase> cases() { return CASES; }

    static List<CompositionCase> representatives() {
        List<String> ids = List.of("turbine_north_b1_r1_a1_c0", "turbine_up_b1_r1_a0_c1",
            "turbine_east_b1_r1_a1_c0", "turbine_color_alpha128_c0", "turbine_color_alpha128_c1",
            "quantum_fluid_north_liquid_half", "quantum_fluid_north_gas_half",
            "quantum_fluid_up_liquid_full", "quantum_fluid_down_gas_over",
            "quantum_shell_north", "quantum_shell_up");
        return ids.stream().map(id -> CASES.stream().filter(value -> value.id().equals(id)).findFirst().orElseThrow()).toList();
    }

    private static List<CompositionCase> build() {
        var result = new ArrayList<CompositionCase>(CASE_COUNT);
        for (Side side : Side.values()) for (int base = 0; base < 2; base++)
            for (int rotor = 0; rotor < 2; rotor++) for (int active = 0; active < 2; active++)
                for (int color = 0; color < ROTOR_RGB.length; color++) {
                    String id = "turbine_" + side.key() + "_b" + base + "_r" + rotor + "_a" + active + "_c" + color;
                    result.add(turbine(id, side, base == 1, rotor == 1, active == 1, color,
                        WHITE, PAINT, false, Admission.MATCH, 63, "matrix", ""));
                }
        for (int alpha : new int[]{0, 128, 255}) for (int color = 0; color < ROTOR_RGB.length; color++) {
            String id = "turbine_color_alpha" + alpha + "_c" + color;
            String next = color == 0 ? "turbine_color_alpha" + alpha + "_c1" : "";
            result.add(turbine(id, Side.NORTH, true, true, false, color,
                alpha << 24 | 0x3c7bc5, WHITE, true, Admission.MATCH, 63, "color", next));
        }
        double[] fills = {0, .5, 1, 2};
        String[] fillNames = {"empty", "half", "full", "over"};
        for (Side front : Side.values()) for (boolean gas : new boolean[]{false, true}) {
            for (int fill = 0; fill < fills.length; fill++) {
                String id = "quantum_fluid_" + front.key() + "_" + fluidName(gas) + "_" + fillNames[fill];
                result.add(fluid(id, front, gas, fills[fill], true, true, true, Admission.MATCH, 63, "matrix"));
            }
        }
        for (Side front : Side.values()) result.add(shell("quantum_shell_" + front.key(), front, Admission.MATCH, 63, "matrix"));
        result.add(fluid("quantum_guard_config_off", Side.NORTH, false, .5, false, true, true, Admission.MATCH, 63, "config_off"));
        result.add(fluid("quantum_guard_stack_absent", Side.NORTH, false, .5, true, false, true, Admission.MATCH, 63, "stack_absent"));
        result.add(fluid("quantum_guard_amount_zero", Side.NORTH, false, 0, true, true, true, Admission.MATCH, 63, "amount_zero"));
        result.add(fluid("quantum_guard_fluid_absent", Side.NORTH, false, .5, true, true, false, Admission.MATCH, 63, "fluid_absent"));
        for (Side side : Side.values()) result.add(turbine("turbine_admission_" + side.key() + "_mask0", side,
            true, true, false, 0, WHITE, PAINT, false, Admission.MATCH, 0, "mask0", ""));
        for (Admission admission : new Admission[]{Admission.MISMATCH, Admission.UNBOUND}) {
            result.add(turbine("turbine_admission_north_" + admission.key(), Side.NORTH,
                true, true, false, 0, WHITE, PAINT, false, admission, 0, admission.key(), ""));
        }
        for (boolean gas : new boolean[]{false, true}) for (Admission admission : Admission.values()) {
            String label = admission == Admission.MATCH ? "mask0" : admission.key();
            result.add(fluid("quantum_fluid_admission_" + fluidName(gas) + "_" + label,
                Side.NORTH, gas, .5, true, true, true, admission, 0, label));
        }
        for (Side front : Side.values()) {
            result.add(shell("quantum_shell_admission_" + front.key() + "_mask0", front, Admission.MATCH, 0, "mask0"));
            result.add(shell("quantum_shell_admission_" + front.key() + "_frontbit", front, Admission.MATCH,
                1 << front.ordinal(), "frontbit"));
        }
        for (Side front : new Side[]{Side.NORTH, Side.UP}) for (Admission admission : new Admission[]{Admission.MISMATCH, Admission.UNBOUND}) {
            result.add(shell("quantum_shell_admission_" + front.key() + "_" + admission.key(), front, admission, 0, admission.key()));
        }
        if (result.size() != CASE_COUNT || result.stream().map(CompositionCase::id).distinct().count() != CASE_COUNT) {
            throw new IllegalStateException("Scaled composition case inventory changed");
        }
        return List.copyOf(result);
    }

    private static CompositionCase turbine(String id, Side side, boolean base, boolean rotor, boolean active,
                                            int color, int source, int paint, boolean colorControl,
                                            Admission admission, int mask, String control, String next) {
        int rotorColor = 0xff000000 | ROTOR_RGB[color];
        // A white appended multiplier is a no-op in the selected source. Its
        // predecessor stays selected; a colored appended multiplier replaces it.
        int selectedRotor = rotorColor == WHITE ? paint : rotorColor;
        var transform = turbineTransform(side);
        var requests = new ArrayList<Request>(3);
        if (base) {
            requests.add(new Request("ring", side, UNIT, transform, RING, multiply(source, paint), true, "inherit"));
            requests.add(new Request("background", side, UNIT, transform, BACKGROUND, WHITE, true, "replace_white"));
        }
        if (rotor) requests.add(new Request("rotor", side, UNIT, transform, active ? ACTIVE : IDLE,
            multiply(source, selectedRotor), false, colorControl ? "source_times_opaque_rotor" : "selected_multiplier"));
        var inputs = input(control);
        inputs.put("side", side.name()); inputs.put("hasBase", base); inputs.put("hasRotor", rotor);
        inputs.put("active", active); inputs.put("colorIndex", color); inputs.put("rotorRgb", ROTOR_RGB[color]);
        inputs.put("sourceArgb", unsigned(source)); inputs.put("incomingPaintArgb", unsigned(paint));
        inputs.put("selectedRotorMultiplierArgb", unsigned(selectedRotor));
        inputs.put("colorPolicy", colorControl ? "supplied_raw_vertex_color_product_floor_255" : "selected_colored_or_white_multiplier_slot");
        inputs.put("nextDifferentCaseId", next);
        inputs.put("transform", coefficients(transform));
        inputs.put("sourceAnchor", "LargeTurbineRenderer.renderSided:53-82; S01916-S01953");
        return compose(id, "turbine", inputs, requests, admission, mask);
    }

    private static CompositionCase fluid(String id, Side front, boolean gas, double fill, boolean enabled,
                                          boolean stackPresent, boolean fluidPresent, Admission admission,
                                          int mask, String control) {
        var requests = new ArrayList<Request>(2);
        if (enabled && stackPresent && fluidPresent && fill != 0) {
            double lowY = gas ? Math.max(223 - 190 * fill, 32) / 256 : 33.0 / 256;
            double highY = gas ? 239.0 / 256 : Math.min(190 * fill + 33, 224) / 256;
            Bounds3 bounds = Bounds3.of(17.0 / 256, lowY, 17.0 / 256, 239.0 / 256, highY, 239.0 / 256);
            String sprite = gas ? GAS : LIQUID;
            int argb = gas ? GAS_ARGB : LIQUID_ARGB;
            requests.add(new Request("fluid_front", front, bounds, Affine3.identity(), sprite, argb, false, "fluid_argb"));
            requests.add(new Request("fluid_surface", gas ? Side.DOWN : Side.UP, bounds, Affine3.identity(), sprite, argb, false, "fluid_argb"));
        }
        var inputs = input(control);
        inputs.put("front", front.name()); inputs.put("gas", gas); inputs.put("fill", fill);
        inputs.put("enabled", enabled); inputs.put("stackPresent", stackPresent); inputs.put("fluidPresent", fluidPresent);
        inputs.put("fluidArgb", unsigned(gas ? GAS_ARGB : LIQUID_ARGB));
        inputs.put("brightnessPolicy", "supplied_dark_finite_view; no fluid or world provider lookup");
        inputs.put("sourceAnchor", "QuantumStorageRenderer.renderTankFluid:145-186; S01969-S01999");
        return compose(id, "quantum_fluid", inputs, requests, admission, mask);
    }

    private static CompositionCase shell(String id, Side front, Admission admission, int mask, String control) {
        var requests = new ArrayList<Request>(15);
        requests.add(new Request("glass", front, GLASS, Affine3.identity(), SCREEN, PAINT, false, "inherit"));
        for (Side slab : Side.values()) {
            if (slab == front) continue;
            requests.add(new Request("shell_" + slab.key() + "_outer", slab, slabBounds(slab), Affine3.identity(), SHELL, PAINT, false, "inherit"));
            requests.add(new Request("shell_" + slab.key() + "_inner", slab.opposite(), slabBounds(slab), Affine3.identity(), SHELL, PAINT, false, "inherit"));
        }
        if (front.axis != 1) {
            Side left = switch (front) {
                case NORTH -> Side.WEST;
                case SOUTH -> Side.EAST;
                case WEST -> Side.SOUTH;
                case EAST -> Side.NORTH;
                default -> throw new AssertionError(front);
            };
            for (Side slab : new Side[]{Side.DOWN, Side.UP, left, left.opposite()}) {
                requests.add(new Request("rim_" + slab.key(), front, slabBounds(slab), Affine3.identity(), SHELL, PAINT, false, "inherit"));
            }
        }
        var inputs = input(control);
        inputs.put("front", front.name()); inputs.put("incomingPaintArgb", unsigned(PAINT));
        inputs.put("sourceAnchor", "QuantumStorageRenderer.renderMachine:73-114; supplied shell/glass catalog");
        return compose(id, "quantum_shell", inputs, requests, admission, mask);
    }

    private static CompositionCase compose(String id, String family, Map<String, Object> inputs,
                                            List<Request> requests, Admission admission, int mask) {
        var passes = new ArrayList<CompositionCase.Pass>(requests.size());
        var observations = new ArrayList<Map<String, Object>>(requests.size());
        for (Request request : requests) {
            boolean admitted = admit(request, admission, mask);
            var row = new LinkedHashMap<String, Object>();
            row.put("name", request.name); row.put("face", request.side.name()); row.put("bounds", bounds(request.bounds));
            row.put("transform", coefficients(request.transform)); row.put("sprite", request.sprite);
            row.put("argb", unsigned(request.argb)); row.put("operation", request.operation);
            row.put("fullbright", request.fullbright); row.put("diffuse", false); row.put("admitted", admitted);
            observations.add(Map.copyOf(row));
            if (admitted) {
                MeshQuad quad = MeshQuad.cuboidFace(request.bounds, request.side.face, 0, true).transformed(request.transform);
                MeshMaterial material = new MeshMaterial(request.sprite, request.argb, -1, false);
                passes.add(new CompositionCase.Pass(request.name, MeshDefinition.of(List.of(quad), List.of(material)), request.fullbright));
            }
        }
        inputs.put("requestedLayer", "CUTOUT_MIPPED"); inputs.put("currentLayer", admission.layer);
        inputs.put("sideMask", mask); inputs.put("requestCount", requests.size());
        inputs.put("admittedRequestCount", passes.size()); inputs.put("requests", List.copyOf(observations));
        inputs.put("admissionBounds", "original_untransformed_request_bounds");
        return new CompositionCase(id, family, inputs, passes);
    }

    private static boolean admit(Request request, Admission admission, int mask) {
        if (admission == Admission.UNBOUND) return true;
        if (admission == Admission.MISMATCH) return false;
        if ((mask & 1 << request.side.ordinal()) != 0) return true;
        List<Double> coordinates = bounds(request.bounds);
        return request.side.sign < 0 ? coordinates.get(request.side.axis) > 0 : coordinates.get(request.side.axis + 3) < 1;
    }

    private static Affine3 turbineTransform(Side side) {
        double[] scale = {3, 3, 3};
        double[] offset = {-1, -1, -1};
        scale[side.axis] = 1; offset[side.axis] = .01 * side.sign;
        return Affine3.of(scale[0], 0, 0, offset[0], 0, scale[1], 0, offset[1], 0, 0, scale[2], offset[2]);
    }

    private static Bounds3 slabBounds(Side side) {
        double[] low = {0, 0, 0}, high = {1, 1, 1};
        if (side.sign < 0) high[side.axis] = 1.0 / 8;
        else low[side.axis] = 7.0 / 8;
        return Bounds3.of(low[0], low[1], low[2], high[0], high[1], high[2]);
    }

    private static Map<String, Object> input(String control) {
        var result = new LinkedHashMap<String, Object>(); result.put("control", control); return result;
    }
    private static List<Double> bounds(Bounds3 box) {
        return List.of(box.minimum().x(), box.minimum().y(), box.minimum().z(), box.maximum().x(), box.maximum().y(), box.maximum().z());
    }
    private static List<Double> coefficients(Affine3 value) { return Arrays.stream(value.coefficients()).boxed().toList(); }
    private static long unsigned(int value) { return Integer.toUnsignedLong(value); }
    private static String fluidName(boolean gas) { return gas ? "gas" : "liquid"; }
    private static int multiply(int first, int second) {
        int result = 0;
        for (int shift : new int[]{0, 8, 16, 24}) result |= ((first >>> shift & 255) * (second >>> shift & 255) / 255) << shift;
        return result;
    }

    private record Request(String name, Side side, Bounds3 bounds, Affine3 transform,
                           String sprite, int argb, boolean fullbright, String operation) { }
    private enum Admission {
        MATCH("CUTOUT_MIPPED"), MISMATCH("SOLID"), UNBOUND("UNBOUND");
        final String layer;
        Admission(String layer) { this.layer = layer; }
        String key() { return name().toLowerCase(java.util.Locale.ROOT); }
    }
    private enum Side {
        DOWN(BoxFace.MIN_Y, 1, -1), UP(BoxFace.MAX_Y, 1, 1), NORTH(BoxFace.MIN_Z, 2, -1),
        SOUTH(BoxFace.MAX_Z, 2, 1), WEST(BoxFace.MIN_X, 0, -1), EAST(BoxFace.MAX_X, 0, 1);
        final BoxFace face;
        final int axis, sign;
        Side(BoxFace face, int axis, int sign) { this.face = face; this.axis = axis; this.sign = sign; }
        String key() { return name().toLowerCase(java.util.Locale.ROOT); }
        Side opposite() { return values()[ordinal() ^ 1]; }
    }
}
