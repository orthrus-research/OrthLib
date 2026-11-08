package dev.orthlib.experiments.x4;

import dev.orthlib.api.geometry.G1Reference;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.DoubleSupplier;

/** Deterministic outcome comparison, not a timing benchmark. */
public final class X4Experiment {
    private static final long SEED = 53_020_261_106L;
    private static final int RANDOM_SAMPLES = 8192;
    private static final Map<String, Group> GROUPS = new TreeMap<>();
    private static final class Group {
        int checks;
        final MessageDigest digest;
        Group() {
            try { digest = MessageDigest.getInstance("SHA-256"); }
            catch (NoSuchAlgorithmException failure) { throw new AssertionError(failure); }
        }
    }
    private X4Experiment() {}

    public static void main(String[] args) {
        // Force the preview class to load before producing any results.
        PatternAdmissions.coordinate(0);
        check("harness-self-check", "exception-subclass", "reject:java.lang.NumberFormatException:subclass",
            outcome(() -> { throw new NumberFormatException("subclass"); }));
        var doubles = doubles();
        var longs = longs();
        var integers = integers();
        for (long bits : doubles) {
            double value = Double.longBitsToDouble(bits);
            String id = Long.toHexString(bits);
            compare("g1-coordinate", id, () -> G1Reference.coordinate(value), () -> PatternAdmissions.coordinate(value));
            compare("g1-fraction", id, () -> G1Reference.fraction(value), () -> PatternAdmissions.fraction(value));
            compare("g1-interpolation", id, () -> G1Reference.interpolate(value), () -> PatternAdmissions.interpolate(value));
            compare("g1-reach", id, () -> G1Reference.reach(value), () -> PatternAdmissions.reach(value));
            if (Double.isFinite(value)) {
                compare("g1-difference", id, () -> G1Reference.difference(value, -value),
                    () -> PatternAdmissions.difference(value, -value));
            }
            compare("double-int", id, () -> OrdinaryAdmissions.exactInt(value), () -> PatternAdmissions.exactInt(value));
            compare("bounded-count", id, () -> OrdinaryAdmissions.boundedCount(value), () -> PatternAdmissions.boundedCount(value));
            compare("double-float", id, () -> OrdinaryAdmissions.exactFloat(value), () -> PatternAdmissions.exactFloat(value));
            compare("finite-float", id, () -> OrdinaryAdmissions.finiteFloat(value), () -> PatternAdmissions.finiteFloat(value));
        }
        for (long value : longs) {
            String id = Long.toHexString(value);
            compare("long-int", id, () -> OrdinaryAdmissions.exactInt(value), () -> PatternAdmissions.exactInt(value));
            compare("long-double", id, () -> OrdinaryAdmissions.exactDouble(value), () -> PatternAdmissions.exactDouble(value));
        }
        for (int value : integers) {
            compare("int-float", Integer.toHexString(value), () -> OrdinaryAdmissions.exactFloat(value),
                () -> PatternAdmissions.exactFloat(value));
        }
        namedCases();
        selectorCases();
        System.out.println("CORPUS\t" + SEED + "\t" + RANDOM_SAMPLES + "\t" + doubles.size() + "\t" + longs.size() + "\t" + integers.size());
        GROUPS.forEach((name, group) -> System.out.println("GROUP\t" + name + "\t" + group.checks + "\t"
            + HexFormat.of().formatHex(group.digest.digest())));
    }

    private static LinkedHashSet<Long> doubles() {
        var values = new LinkedHashSet<Long>();
        double[] boundaries = {0, -0.0, 1, -1, .1, -.1, .5, -.5, 65_536, 65_537,
            Integer.MIN_VALUE, Integer.MAX_VALUE, 0x1p24, -0x1p24, 0x1p40, -0x1p40,
            0x1p53, -0x1p53, 0x1p63, -0x1p63, Double.MIN_VALUE, -Double.MIN_VALUE,
            Double.MIN_NORMAL, -Double.MIN_NORMAL, Double.MAX_VALUE, -Double.MAX_VALUE,
            Float.MIN_VALUE, -Float.MIN_VALUE, Float.MIN_NORMAL, -Float.MIN_NORMAL,
            Float.MAX_VALUE, -Float.MAX_VALUE, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN};
        for (double value : boundaries) {
            values.add(Double.doubleToRawLongBits(value));
            values.add(Double.doubleToRawLongBits(Math.nextDown(value)));
            values.add(Double.doubleToRawLongBits(Math.nextUp(value)));
        }
        values.add(0x7ff0000000000001L); // Different NaN payloads: compare classification only.
        values.add(0xfff8000000000042L);
        var random = new Random(SEED);
        for (int i = 0; i < RANDOM_SAMPLES; i++) values.add(random.nextLong());
        return values;
    }

    private static LinkedHashSet<Long> longs() {
        var values = new LinkedHashSet<Long>();
        for (long value : new long[] {Long.MIN_VALUE, Long.MAX_VALUE, Integer.MIN_VALUE,
                Integer.MAX_VALUE, -1, 0, 1, 65_536, 1L << 24, -(1L << 24), 1L << 53, -(1L << 53)}) {
            values.add(value);
            if (value != Long.MIN_VALUE) values.add(value - 1);
            if (value != Long.MAX_VALUE) values.add(value + 1);
        }
        var random = new Random(SEED ^ 0x100L);
        for (int i = 0; i < RANDOM_SAMPLES; i++) values.add(random.nextLong());
        return values;
    }

    private static LinkedHashSet<Integer> integers() {
        var values = new LinkedHashSet<Integer>();
        for (int value : new int[] {Integer.MIN_VALUE, Integer.MAX_VALUE, -1, 0, 1, 65_536, 1 << 24, -(1 << 24)}) {
            values.add(value);
            if (value != Integer.MIN_VALUE) values.add(value - 1);
            if (value != Integer.MAX_VALUE) values.add(value + 1);
        }
        var random = new Random(SEED ^ 0x200L);
        for (int i = 0; i < RANDOM_SAMPLES; i++) values.add(random.nextInt());
        return values;
    }

    private static void namedCases() {
        named("coordinate-negative-zero", value(-0.0), () -> PatternAdmissions.coordinate(-0.0));
        named("hit-fraction-canonical-zero", value(0), () -> PatternAdmissions.fraction(-0.0));
        named("segment-start-negative-zero", value(-0.0), () -> PatternAdmissions.interpolate(-0.0));
        named("coordinate-fraction-preserved", value(.1), () -> PatternAdmissions.coordinate(.1));
        named("coordinate-nan", rejected("Coordinates must be finite"), () -> PatternAdmissions.coordinate(Double.NaN));
        named("overflowing-difference", rejected("Coordinate difference overflows"),
            () -> PatternAdmissions.difference(Double.MAX_VALUE, -Double.MAX_VALUE));
        named("tiny-positive-reach", value(Double.MIN_VALUE), () -> PatternAdmissions.reach(Double.MIN_VALUE));
        named("infinite-reach", rejected("Reach must be finite and positive"), () -> PatternAdmissions.reach(Double.POSITIVE_INFINITY));
        named("fraction-above-one", rejected("Invalid hit fraction"), () -> PatternAdmissions.fraction(Math.nextUp(1.0)));
        named("int-negative-zero", rejected("Not an exact int"), () -> PatternAdmissions.exactInt(-0.0));
        named("int-positive-zero", value(0), () -> PatternAdmissions.exactInt(0.0));
        named("int-fraction-reject", rejected("Not an exact int"), () -> PatternAdmissions.exactInt(.5));
        named("int-maximum", value(Integer.MAX_VALUE), () -> PatternAdmissions.exactInt((double) Integer.MAX_VALUE));
        named("int-above-maximum", rejected("Not an exact int"), () -> PatternAdmissions.exactInt(0x1p31));
        named("int-nan", rejected("Not an exact int"), () -> PatternAdmissions.exactInt(Double.NaN));
        named("int-infinity", rejected("Not an exact int"), () -> PatternAdmissions.exactInt(Double.NEGATIVE_INFINITY));
        named("float-negative-zero", value(-0.0), () -> PatternAdmissions.exactFloat(-0.0));
        named("float-nan-language-exact", value(Double.NaN), () -> PatternAdmissions.exactFloat(Double.NaN));
        named("float-infinity-language-exact", value(Double.POSITIVE_INFINITY), () -> PatternAdmissions.exactFloat(Double.POSITIVE_INFINITY));
        named("float-nan-domain-rejected", rejected("Not finite"), () -> PatternAdmissions.finiteFloat(Double.NaN));
        named("float-infinity-domain-rejected", rejected("Not finite"), () -> PatternAdmissions.finiteFloat(Double.POSITIVE_INFINITY));
        named("float-overflow", rejected("Not an exact float"), () -> PatternAdmissions.exactFloat(Double.MAX_VALUE));
        named("float-underflow", rejected("Not an exact float"), () -> PatternAdmissions.exactFloat(Double.MIN_VALUE));
        named("float-rounding", rejected("Not an exact float"), () -> PatternAdmissions.exactFloat(.1));
        named("float-exact-fraction", value(.5), () -> PatternAdmissions.exactFloat(.5));
        named("int-float-roundtrip-trap", rejected("Not an exact float"), () -> PatternAdmissions.exactFloat(Integer.MAX_VALUE));
        named("long-double-roundtrip-trap", rejected("Not an exact double"), () -> PatternAdmissions.exactDouble(Long.MAX_VALUE));
        named("long-double-exact-power", value(0x1p53), () -> PatternAdmissions.exactDouble(1L << 53));
        named("long-double-adjacent-inexact", rejected("Not an exact double"), () -> PatternAdmissions.exactDouble((1L << 53) + 1));
        named("count-maximum", value(65_536), () -> PatternAdmissions.boundedCount(65_536));
        named("count-over-budget", rejected("Invalid shape budget"), () -> PatternAdmissions.boundedCount(65_537));
    }

    private static void selectorCases() {
        Object[] inputs = {Integer.valueOf(1), Double.valueOf(1), Long.valueOf(1), Float.valueOf(1),
            Short.valueOf((short) 1), Byte.valueOf((byte) 1), new AtomicInteger(1), "1", null};
        for (int i = 0; i < inputs.length; i++) {
            Object input = inputs[i];
            check("selector-static-type", "object-" + i, Boolean.toString(input instanceof Integer),
                Boolean.toString(PatternAdmissions.objectInt(input)));
            if (input instanceof Number number) {
                check("selector-static-type", "number-" + i, Boolean.toString(input instanceof Integer),
                    Boolean.toString(PatternAdmissions.numberInt(number)));
            }
        }
        named("explicit-unboxing-allows-exact-int", value(1), () -> PatternAdmissions.exactInt(Double.valueOf(1).doubleValue()));
    }

    private static String value(double value) { return "value:0x" + Long.toHexString(Double.doubleToLongBits(value)); }
    private static String rejected(String message) { return "reject:java.lang.IllegalArgumentException:" + message; }
    private static String outcome(DoubleSupplier operation) {
        try { return value(operation.getAsDouble()); }
        catch (IllegalArgumentException rejection) {
            return "reject:" + rejection.getClass().getName() + ":" + rejection.getMessage();
        }
    }
    private static void compare(String group, String id, DoubleSupplier ordinary, DoubleSupplier candidate) {
        check(group, id, outcome(ordinary), outcome(candidate));
    }
    private static void named(String name, String expected, DoubleSupplier candidate) {
        String actual = outcome(candidate);
        check("named-boundaries", name, expected, actual);
        System.out.println("CASE\t" + name + "\t" + expected + "\t" + actual);
    }
    private static void check(String groupName, String id, String expected, String actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError(groupName + "/" + id + ": " + expected + " != " + actual);
        }
        Group group = GROUPS.computeIfAbsent(groupName, ignored -> new Group());
        group.checks++;
        group.digest.update((id + "\t" + expected + "\t" + actual + "\n").getBytes(StandardCharsets.UTF_8));
    }
}
