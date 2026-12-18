package dev.orthlib.verification;

import net.minecraftforge.common.MinecraftForge;

/** Keeps the base scenario loadable when the optional MUI mod and adapter are absent. */
public final class NativeProbeClient extends NativeProbeCommon {
    @Override
    public void install() {
        try {
            String scenario = System.getProperty("orthlib.verify.scenario", "");
            ClientProbe probe = switch (scenario) {
                case "base" -> new BaseClientProbe();
                case "mui" -> (ClientProbe) Class.forName("dev.orthlib.verification.MuiClientProbe")
                    .getDeclaredConstructor().newInstance();
                default -> throw new IllegalArgumentException("Unknown OrthLib native scenario: " + scenario);
            };
            MinecraftForge.EVENT_BUS.register(probe);
        } catch (ReflectiveOperationException | java.io.IOException failure) {
            throw new IllegalStateException("Cannot install explicit OrthLib native verification", failure);
        }
    }
}
