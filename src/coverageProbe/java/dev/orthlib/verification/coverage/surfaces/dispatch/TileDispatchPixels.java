package dev.orthlib.verification.coverage.surfaces.dispatch;

import dev.orthlib.verification.coverage.CoverageContext;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Independent projection and hue checks over an actual completed world framebuffer. */
final class TileDispatchPixels {
    private static final double[] BODY_POINT = {.2, .5, .1};
    private static final double[] COVER_POINT = {.5, .5, -.01};
    private static final int PATCH_RADIUS = 2;

    private TileDispatchPixels() { }

    static Map<String, Object> capture(CoverageContext context, String name,
                                     Map<String, Object> normal, Map<String, Object> fast) throws Exception {
        context.requireOwner();
        long normalFrame = ((Number) normal.get("frame")).longValue();
        long fastFrame = ((Number) fast.get("frame")).longValue();
        if (normalFrame != fastFrame) throw new IllegalStateException("Tile dispatch samples belong to different native frames");
        BufferedImage image = context.image();
        try {
            var samples = List.of(
                sample(image, normal, "normal", "body", BODY_POINT, new int[]{220, 48, 48}),
                sample(image, normal, "normal", "cover", COVER_POINT, new int[]{255, 208, 48}),
                sample(image, fast, "fast", "body", BODY_POINT, new int[]{48, 96, 220}),
                sample(image, fast, "fast", "cover", COVER_POINT, new int[]{208, 48, 208}));
            context.saveImage(name, image);
            var result = new LinkedHashMap<String, Object>();
            result.put("name", name);
            result.put("capture", "screenshots/" + context.group() + "-" + name + ".png");
            result.put("width", image.getWidth());
            result.put("height", image.getHeight());
            result.put("samples", samples);
            result.put("passed", samples.stream().allMatch(sample -> Boolean.TRUE.equals(sample.get("passed"))));
            return result;
        } finally { image.flush(); }
    }

    private static Map<String, Object> sample(BufferedImage image, Map<String, Object> callback,
                                              String route, String part, double[] local, int[] expected) {
        double[] position = numbers(callback.get("callback"), 3);
        double[] modelView = numbers(callback.get("modelView"), 16);
        double[] projection = numbers(callback.get("projection"), 16);
        double[] viewport = numbers(callback.get("viewport"), 4);
        for (double value : viewport) {
            if (value != Math.rint(value)) throw new IllegalStateException("Native viewport must contain integers");
        }
        if (!(viewport[2] > 0 && viewport[3] > 0)) throw new IllegalStateException("Native viewport has no extent");
        double[] cameraRelative = {position[0] + local[0], position[1] + local[1], position[2] + local[2], 1};
        double[] clip = transform(projection, transform(modelView, cameraRelative));
        if (!(clip[3] > 0)) throw new IllegalStateException("Tile dispatch sample is behind the native camera");
        double ndcX = clip[0] / clip[3], ndcY = clip[1] / clip[3], ndcZ = clip[2] / clip[3];
        if (Math.abs(ndcX) > 1 || Math.abs(ndcY) > 1 || Math.abs(ndcZ) > 1) {
            throw new IllegalStateException("Tile dispatch sample is outside the native clip volume: " + route + "/" + part);
        }
        int screenX = (int) Math.floor(viewport[0] + (ndcX + 1) * .5 * viewport[2]);
        int bottomY = (int) Math.floor(viewport[1] + (ndcY + 1) * .5 * viewport[3]);
        int screenY = image.getHeight() - 1 - bottomY;
        if (screenX - PATCH_RADIUS < viewport[0] || screenX + PATCH_RADIUS >= viewport[0] + viewport[2]
                || bottomY - PATCH_RADIUS < viewport[1] || bottomY + PATCH_RADIUS >= viewport[1] + viewport[3]
                || screenX - PATCH_RADIUS < 0 || screenX + PATCH_RADIUS >= image.getWidth()
                || screenY - PATCH_RADIUS < 0 || screenY + PATCH_RADIUS >= image.getHeight()) {
            throw new IllegalStateException("Tile dispatch sample patch is outside the screenshot viewport: " + route + "/" + part);
        }
        var rgba = new ArrayList<List<Integer>>(25);
        int matching = 0;
        // PNG coordinates are top-left based. Patches use row-major order from (-2,-2) to (+2,+2).
        for (int dy = -PATCH_RADIUS; dy <= PATCH_RADIUS; dy++) {
            for (int dx = -PATCH_RADIUS; dx <= PATCH_RADIUS; dx++) {
                int packed = image.getRGB(screenX + dx, screenY + dy);
                int red = (packed >>> 16) & 255, green = (packed >>> 8) & 255;
                int blue = packed & 255, alpha = (packed >>> 24) & 255;
                rgba.add(List.of(red, green, blue, alpha));
                if (matches(red, green, blue, alpha, expected)) matching++;
            }
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("route", route);
        result.put("part", part);
        result.put("local", List.of(local[0], local[1], local[2]));
        result.put("screen", List.of(screenX, screenY));
        result.put("expectedRgb", List.of(expected[0], expected[1], expected[2]));
        result.put("rgba", rgba);
        result.put("matchingPixels", matching);
        result.put("passed", matching >= 21);
        return result;
    }

    private static boolean matches(int red, int green, int blue, int alpha, int[] expected) {
        double numerator = (double) red * expected[0] + (double) green * expected[1] + (double) blue * expected[2];
        double denominator = (double) expected[0] * expected[0] + (double) expected[1] * expected[1]
            + (double) expected[2] * expected[2];
        double scale = numerator / denominator;
        double residual = Math.max(Math.abs(red - scale * expected[0]),
            Math.max(Math.abs(green - scale * expected[1]), Math.abs(blue - scale * expected[2])));
        return scale >= .3 && scale <= 1.1 && residual <= 16 && alpha >= 250;
    }

    /** OpenGL stores columns consecutively; multiply each row by the supplied vector explicitly. */
    private static double[] transform(double[] matrix, double[] vector) {
        double[] result = new double[4];
        for (int row = 0; row < 4; row++) {
            for (int column = 0; column < 4; column++) result[row] += matrix[column * 4 + row] * vector[column];
            if (!Double.isFinite(result[row])) throw new IllegalStateException("Non-finite native projection result");
        }
        return result;
    }

    private static double[] numbers(Object value, int count) {
        double[] result = new double[count];
        switch (value) {
            case double[] values -> {
                if (values.length != count) throw new IllegalStateException("Native projection array length");
                System.arraycopy(values, 0, result, 0, count);
            }
            case float[] values -> {
                if (values.length != count) throw new IllegalStateException("Native projection array length");
                for (int index = 0; index < count; index++) result[index] = values[index];
            }
            case int[] values -> {
                if (values.length != count) throw new IllegalStateException("Native projection array length");
                for (int index = 0; index < count; index++) result[index] = values[index];
            }
            case List<?> values -> {
                if (values.size() != count) throw new IllegalStateException("Native projection list length");
                for (int index = 0; index < count; index++) result[index] = ((Number) values.get(index)).doubleValue();
            }
            case null, default -> throw new IllegalStateException("Missing native projection input");
        }
        for (double number : result) if (!Double.isFinite(number)) throw new IllegalStateException("Non-finite native projection input");
        return result;
    }
}
