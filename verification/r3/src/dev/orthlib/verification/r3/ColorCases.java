package dev.orthlib.verification.r3;

import dev.orthlib.api.mesh.MeshMaterial;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/** Independent channel tuples retained for both CPU and installed native fixtures. */
public final class ColorCases {
    private static final int[] CHANNELS = {0, 1, 127, 128, 254, 255};
    private ColorCases() { }

    public record Sample(String id, int red, int green, int blue, int alpha, MeshMaterial material) {
        public byte[] expectedRgbaBytes() {
            return new byte[] {(byte) red, (byte) green, (byte) blue, (byte) alpha};
        }
        public int expectedLittleEndianWord() {
            return ByteBuffer.wrap(expectedRgbaBytes()).order(ByteOrder.LITTLE_ENDIAN).getInt();
        }
    }

    public static List<Sample> samples() {
        var samples = new ArrayList<Sample>(1296);
        for (int a : CHANNELS) for (int r : CHANNELS) for (int g : CHANNELS) for (int b : CHANNELS) {
            int index = samples.size();
            int argb = a * 16_777_216 + r * 65_536 + g * 256 + b;
            int tint = switch (index % 3) { case 0 -> -1; case 1 -> 0; default -> 65_535; };
            var material = new MeshMaterial("minecraft:blocks/stone", argb, tint, (index & 1) == 0);
            samples.add(new Sample("rgba_" + r + '_' + g + '_' + b + '_' + a, r, g, b, a, material));
        }
        return List.copyOf(samples);
    }

    /** Observe RGBA bytes at the native color element, never a presumed logical-int layout. */
    public static boolean matchesNativeColor(Sample sample, byte[] observed) {
        return observed.length == 4 && (observed[0] & 255) == sample.red()
            && (observed[1] & 255) == sample.green() && (observed[2] & 255) == sample.blue()
            && (observed[3] & 255) == sample.alpha();
    }

    public static void run(Checks checks) {
        List<Sample> samples = samples();
        checks.check("color_tuple_count", samples.size() == 1296);
        for (int index = 0; index < samples.size(); index++) {
            Sample sample = samples.get(index);
            String id = "color_" + sample.id();
            int argb = sample.material().argb();
            checks.check(id + "_alpha", (argb >>> 24) == sample.alpha());
            checks.check(id + "_red", (argb >>> 16 & 255) == sample.red());
            checks.check(id + "_green", (argb >>> 8 & 255) == sample.green());
            checks.check(id + "_blue", (argb & 255) == sample.blue());
            checks.check(id + "_tint", sample.material().tintIndex() == switch (index % 3) {
                case 0 -> -1; case 1 -> 0; default -> 65_535;
            });
            checks.check(id + "_diffuse", sample.material().diffuse() == ((index & 1) == 0));
            int donorRgba = sample.red() * 16_777_216 + sample.green() * 65_536
                + sample.blue() * 256 + sample.alpha();
            int convertedArgb = Integer.rotateRight(donorRgba, 8);
            checks.check(id + "_donor_boundary", convertedArgb == argb);
        }
        Sample asymmetric = new Sample("oracle", 1, 127, 254, 128,
            new MeshMaterial("minecraft:blocks/stone", 0x80017ffe, -1, true));
        checks.check("color_byte_oracle_accepts_tuple", matchesNativeColor(asymmetric,
            new byte[] {1, 127, (byte) 254, (byte) 128}));
        checks.check("color_byte_oracle_rejects_argb", !matchesNativeColor(asymmetric,
            new byte[] {(byte) 128, 1, 127, (byte) 254}));
        checks.check("color_byte_oracle_rejects_reversed", !matchesNativeColor(asymmetric,
            new byte[] {(byte) 128, (byte) 254, 127, 1}));
        checks.check("color_little_endian_word", asymmetric.expectedLittleEndianWord() == 0x80fe7f01);
        checks.check("color_reject_tint_low", rejectedTint(-2));
        checks.check("color_reject_tint_high", rejectedTint(65_536));
    }

    private static boolean rejectedTint(int tint) {
        try { new MeshMaterial("minecraft:blocks/stone", 0, tint, true); return false; }
        catch (IllegalArgumentException expected) { return true; }
    }
}
