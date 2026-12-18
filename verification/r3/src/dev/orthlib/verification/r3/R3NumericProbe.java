package dev.orthlib.verification.r3;

import dev.orthlib.api.mesh.MeshDefinition;

/** Standalone exported-core entrypoint; no Minecraft or GL imports. */
public final class R3NumericProbe {
    private R3NumericProbe() { }
    public static void main(String[] args) {
        var checks = new Checks();
        if (args.length != 0) {
            switch (args[0]) {
                case "false-assertion" -> checks.check("selftest_false", false);
                case "duplicate-id" -> { checks.check("selftest_duplicate", true); checks.check("selftest_duplicate", true); }
                case "nonfinite-near" -> checks.near("selftest_nan", Double.NaN, 0, 1);
                default -> throw new IllegalArgumentException("Unknown self-test");
            }
            throw new AssertionError("Negative harness case unexpectedly passed");
        }
        checks.check("runtime_java26", Runtime.version().feature() == 26);
        GeometryCases.run(checks);
        ColorCases.run(checks);
        PipeCases.run(checks);
        CoverCases.run(checks);
        System.out.println("{\"result\":" + checks.json() + ",\"javaRuntimeVersion\":\""
            + System.getProperty("java.runtime.version") + "\",\"coreSource\":\""
            + MeshDefinition.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm()
            + "\",\"nativeExecuted\":false,\"minecraftLaunched\":false}");
    }
}
