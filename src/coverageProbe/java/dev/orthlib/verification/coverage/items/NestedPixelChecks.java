package dev.orthlib.verification.coverage.items;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.ForgeHooksClient;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Native camera inputs and actual projected nested-item pixels; no expected camera matrices are authored here. */
final class NestedPixelChecks {
    private static final int RED = 0xffff2020;
    private static final int BLUE = 0xff2020ff;
    private static final int GREEN = 0xff20ff20;
    private static final int BACKGROUND = 0xff1f2b3b;
    private static final int RGB_TOLERANCE = 1;
    private static final int RESOURCE_LIMIT = 65_536;
    private static final Set<String> MODES = Set.of("COMPLETE", "EMPTY", "SELECTED_ONLY", "NONE");
    private static final List<String> RESOURCES = List.of("orthlib_coverage_probe:models/item/nested_shell.json",
        "minecraft:models/item/handheld.json", "minecraft:models/item/generated.json");
    private static final double[] CENTER = {.5, .5, .5};
    private static final double[] FRAME = {.2, .5, .5};
    private static final double[] OVERLAP = {.275, .5, .5};

    private NestedPixelChecks() { }

    /** Captures the actual resource-manager inputs, including any active resource-pack selection. */
    static Map<String, Object> resources(CoverageContext context) throws IOException {
        context.requireOwner();
        var entries = new ArrayList<Map<String, Object>>(RESOURCES.size());
        for (String name : RESOURCES) {
            byte[] bytes;
            try (var resource = context.minecraft.getResourceManager().getResource(new ResourceLocation(name));
                 var input = resource.getInputStream()) {
                bytes = input.readNBytes(RESOURCE_LIMIT + 1);
            }
            if (bytes.length == 0 || bytes.length > RESOURCE_LIMIT) throw new IOException("Unbounded or empty camera resource: " + name);
            String utf8 = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            entries.add(Map.of("resource", name, "utf8", utf8, "sha256", sha256(bytes), "byteLength", bytes.length));
        }
        return Map.of("source", "current Minecraft resource manager", "encoding", "UTF-8",
            "entries", entries, "terminalParent", "builtin/generated");
    }

    /** All nine values and both handedness inputs through the actual outer model's native perspective path. */
    static Map<String, Object> transforms(CoverageContext context, IBakedModel outer) {
        context.requireOwner();
        Objects.requireNonNull(outer);
        var rows = new ArrayList<Map<String, Object>>(18);
        CoverageState state = new CoverageState();
        try {
            for (TransformType type : TransformType.values()) for (boolean left : new boolean[]{false, true}) {
                GlStateManager.matrixMode(GL11.GL_MODELVIEW);
                GlStateManager.loadIdentity();
                IBakedModel selected = ForgeHooksClient.handleCameraTransforms(outer, type, left);
                float[] actual = matrix(GL11.GL_MODELVIEW_MATRIX);
                rows.add(Map.of("transform", type.name(), "ordinal", type.ordinal(), "leftHand", left,
                    "actual", actual, "returnedSameModel", selected == outer,
                    "returnedModelClass", selected.getClass().getName()));
            }
        } finally { state.close(); }
        return Map.of("rows", rows, "rowsCount", rows.size(), "matrixOrder", "column-major",
            "stateRestored", state.restored(),
            "returnedSameModels", rows.stream().allMatch(row -> Boolean.TRUE.equals(row.get("returnedSameModel"))),
            "oracle", "independent collector derives transforms from retained native resource JSON");
    }

    /**
     * Matrices observed during actual getQuads calls, after native RenderItem's
     * model-centering translation. The caller supplies one observation per drawn
     * component, not a reconstructed camera matrix.
     */
    record Component(String role, float[] modelView, float[] projection, int[] viewport) {
        Component {
            if (!role.equals("stored") && !role.equals("selected")) throw new IllegalArgumentException("Unknown nested component role");
            if (modelView.length != 16 || projection.length != 16 || viewport.length != 4
                || viewport[2] <= 0 || viewport[3] <= 0) throw new IllegalArgumentException("Invalid component projection shape");
            modelView = modelView.clone(); projection = projection.clone(); viewport = viewport.clone();
            finite(modelView); finite(projection);
        }
        @Override public float[] modelView() { return modelView.clone(); }
        @Override public float[] projection() { return projection.clone(); }
        @Override public int[] viewport() { return viewport.clone(); }
    }

    /**
     * Reconciles current actual pixels against coplanar rectangles. COMPLETE
     * intentionally expects the stored green frame to cover the overlap after
     * selected content; the selected center remains visible through its hole.
     */
    static Map<String, Object> reconcile(BufferedImage image, List<Component> components, int selectedArgb, String mode) {
        Objects.requireNonNull(image); Objects.requireNonNull(components);
        if (!MODES.contains(mode) || (selectedArgb != RED && selectedArgb != BLUE)) {
            throw new IllegalArgumentException("Unregistered nested pixel mode or selected color");
        }
        if (components.size() > 2 || image.getWidth() <= 0 || image.getHeight() <= 0) {
            throw new IllegalArgumentException("Unbounded component set or empty image");
        }
        var byRole = new LinkedHashMap<String, Component>();
        for (Component component : components) {
            if (byRole.putIfAbsent(component.role, component) != null) throw new IllegalArgumentException("Duplicate nested component role");
        }
        Set<String> required = switch (mode) {
            case "COMPLETE" -> Set.of("stored", "selected");
            case "EMPTY" -> Set.of("stored");
            case "SELECTED_ONLY" -> Set.of("selected");
            case "NONE" -> Set.of();
            default -> throw new AssertionError(mode);
        };
        if (!byRole.keySet().equals(required)) throw new IllegalArgumentException("Observed components do not match draw mode: " + mode);
        var observations = new ArrayList<Map<String, Object>>(components.size());
        for (Component component : components) observations.add(Map.of("role", component.role,
            "modelView", component.modelView(), "projection", component.projection(), "viewport", component.viewport()));

        var counts = new LinkedHashMap<String, Integer>();
        for (String color : List.of("red", "blue", "green", "other")) counts.put(color, 0);
        MessageDigest digest = digest();
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            int argb = image.getRGB(x, y);
            String color = classify(argb);
            counts.put(color, counts.get(color) + 1);
            digest.update((byte) (argb >>> 16)); digest.update((byte) (argb >>> 8));
            digest.update((byte) argb); digest.update((byte) (argb >>> 24));
        }
        int coloredPixels = counts.get("red") + counts.get("blue") + counts.get("green");
        var samples = new ArrayList<Map<String, Object>>(3);
        double alignment = 0;
        double depthError = 0;
        if (!mode.equals("NONE")) {
            Component selected = byRole.getOrDefault("selected", byRole.get("stored"));
            Component stored = byRole.getOrDefault("stored", byRole.get("selected"));
            String selectedClass = selectedArgb == RED ? "red" : "blue";
            samples.add(sample("center", CENTER, selected, image, mode.equals("EMPTY") ? "other" : selectedClass));
            samples.add(sample("frame", FRAME, stored, image, mode.equals("SELECTED_ONLY") ? "other" : "green"));
            samples.add(sample("overlap", OVERLAP, stored, image, mode.equals("SELECTED_ONLY") ? selectedClass : "green"));
            if (mode.equals("COMPLETE")) {
                Projected first = project(stored, OVERLAP, image.getWidth(), image.getHeight());
                Projected second = project(selected, OVERLAP, image.getWidth(), image.getHeight());
                alignment = Math.max(Math.abs(first.window[0] - second.window[0]), Math.abs(first.window[1] - second.window[1]));
                depthError = Math.abs(first.window[2] - second.window[2]);
                if (!Double.isFinite(alignment) || !Double.isFinite(depthError)) throw new IllegalStateException("Non-finite component alignment");
            }
        }
        boolean matches = mode.equals("NONE") ? coloredPixels == 0
            : samples.stream().allMatch(row -> Boolean.TRUE.equals(row.get("matches"))) && alignment <= 1e-4 && depthError <= 1e-7;
        var result = new LinkedHashMap<String, Object>();
        result.put("mode", mode); result.put("width", image.getWidth()); result.put("height", image.getHeight());
        result.put("hash", HexFormat.of().formatHex(digest.digest()));
        result.put("hashEncoding", "SHA-256 of top-left row-major RGBA bytes");
        result.put("matrixOrder", "column-major");
        result.put("pixelConvention", "GL window coordinates; x=floor(windowX), top-left y=height-1-floor(windowY)");
        result.put("components", observations); result.put("samples", samples);
        result.put("selectedArgb", Integer.toUnsignedLong(selectedArgb)); result.put("storedArgb", Integer.toUnsignedLong(GREEN));
        result.put("classCounts", counts); result.put("coloredPixelCount", coloredPixels);
        result.put("classification", Map.of("minimumAlpha", 128, "minimumStrongChannel", 160, "maximumOtherChannels", 100));
        result.put("rgbTolerance", RGB_TOLERANCE); result.put("backgroundRgb", List.of(31, 43, 59));
        result.put("overlapAlignmentPixels", alignment); result.put("overlapDepthError", depthError);
        result.put("alignmentTolerancePixels", 1e-4); result.put("depthTolerance", 1e-7); result.put("matches", matches);
        result.put("geometry", Map.of("z", .5, "doubleSided", true, "selectedRectangle", List.of(.25, .25, .75, .75),
            "storedRectangles", List.of(List.of(.1, .1, .3, .9), List.of(.7, .1, .9, .9),
                List.of(.3, .1, .7, .3), List.of(.3, .7, .7, .9)), "rectangleOrder", "minX,minY,maxX,maxY"));
        return result;
    }

    private static Map<String, Object> sample(String name, double[] point, Component component, BufferedImage image, String expected) {
        Projected projected = project(component, point, image.getWidth(), image.getHeight());
        var neighborhood = new ArrayList<Map<String, Object>>(9);
        String observed = "outside";
        long centerArgb = -1;
        int expectedArgb = switch (expected) {
            case "red" -> RED;
            case "blue" -> BLUE;
            case "green" -> GREEN;
            case "other" -> BACKGROUND;
            default -> throw new IllegalArgumentException("Unregistered expected sample color");
        };
        int maxError = 256;
        int matching = 0;
        if (projected.inside) {
            int argb = image.getRGB(projected.pixelX, projected.pixelY);
            centerArgb = Integer.toUnsignedLong(argb); observed = classify(argb);
            maxError = rgbError(argb, expectedArgb);
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                int x = projected.pixelX + dx, y = projected.pixelY + dy;
                if (x < 0 || y < 0 || x >= image.getWidth() || y >= image.getHeight()) continue;
                int neighbor = image.getRGB(x, y);
                String color = classify(neighbor);
                int error = rgbError(neighbor, expectedArgb);
                if (error <= RGB_TOLERANCE) matching++;
                neighborhood.add(Map.of("x", x, "y", y, "argb", Integer.toUnsignedLong(neighbor),
                    "classification", color, "maxRgbError", error));
            }
        }
        var row = new LinkedHashMap<String, Object>();
        row.put("name", name); row.put("point", point.clone()); row.put("projectionRole", component.role);
        row.put("clip", projected.clip); row.put("window", projected.window);
        row.put("x", projected.pixelX); row.put("y", projected.pixelY); row.put("inside", projected.inside);
        row.put("argb", centerArgb); row.put("classification", observed); row.put("expectedClassification", expected);
        row.put("expectedRgb", List.of(expectedArgb >>> 16 & 255, expectedArgb >>> 8 & 255, expectedArgb & 255));
        row.put("maxRgbError", maxError); row.put("rgbTolerance", RGB_TOLERANCE);
        row.put("matches", projected.inside && maxError <= RGB_TOLERANCE);
        row.put("neighborhood", neighborhood); row.put("matchingNeighborhoodPixels", matching);
        return row;
    }

    private static Projected project(Component component, double[] point, int width, int height) {
        double[] eye = multiply(component.modelView, new double[]{point[0], point[1], point[2], 1});
        double[] clip = multiply(component.projection, eye);
        for (double value : clip) if (!Double.isFinite(value)) throw new IllegalStateException("Non-finite component projection");
        if (clip[3] == 0) throw new IllegalStateException("Component projects to zero homogeneous coordinate");
        double nx = clip[0] / clip[3], ny = clip[1] / clip[3], nz = clip[2] / clip[3];
        double wx = component.viewport[0] + (nx + 1) * component.viewport[2] / 2;
        double wy = component.viewport[1] + (ny + 1) * component.viewport[3] / 2;
        double wz = (nz + 1) / 2;
        if (!Double.isFinite(wx) || !Double.isFinite(wy) || !Double.isFinite(wz)
            || Math.abs(wx) > Integer.MAX_VALUE / 2.0 || Math.abs(wy) > Integer.MAX_VALUE / 2.0) {
            throw new IllegalStateException("Unbounded component window coordinate");
        }
        int x = (int) Math.floor(wx), y = height - 1 - (int) Math.floor(wy);
        boolean inside = clip[3] > 0 && nx >= -1 && nx <= 1 && ny >= -1 && ny <= 1 && nz >= -1 && nz <= 1
            && x >= 0 && y >= 0 && x < width && y < height;
        return new Projected(clip, new double[]{wx, wy, wz}, x, y, inside);
    }

    private record Projected(double[] clip, double[] window, int pixelX, int pixelY, boolean inside) { }

    private static double[] multiply(float[] matrix, double[] vector) {
        double[] result = new double[4];
        for (int row = 0; row < 4; row++) for (int column = 0; column < 4; column++) {
            result[row] += (double) matrix[column * 4 + row] * vector[column];
        }
        return result;
    }

    private static String classify(int argb) {
        int r = argb >>> 16 & 255, g = argb >>> 8 & 255, b = argb & 255, a = argb >>> 24;
        if (a < 128) return "other";
        if (r >= 160 && g <= 100 && b <= 100) return "red";
        if (b >= 160 && r <= 100 && g <= 100) return "blue";
        if (g >= 160 && r <= 100 && b <= 100) return "green";
        return "other";
    }

    private static int rgbError(int actual, int expected) {
        return Math.max(Math.abs((actual >>> 16 & 255) - (expected >>> 16 & 255)),
            Math.max(Math.abs((actual >>> 8 & 255) - (expected >>> 8 & 255)), Math.abs((actual & 255) - (expected & 255))));
    }

    private static float[] matrix(int parameter) {
        var buffer = BufferUtils.createFloatBuffer(16);
        GL11.glGetFloatv(parameter, buffer);
        float[] values = new float[16]; buffer.get(values); finite(values); return values;
    }

    private static void finite(float[] values) {
        for (float value : values) if (!Float.isFinite(value)) throw new IllegalArgumentException("Non-finite native matrix");
    }

    private static String sha256(byte[] bytes) { return HexFormat.of().formatHex(digest().digest(bytes)); }
    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
