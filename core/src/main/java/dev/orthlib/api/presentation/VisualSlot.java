package dev.orthlib.api.presentation;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/** Immutable measured image contract. A slot describes presentation, never input or ownership. */
public record VisualSlot(String id,
    String route,
    @Nullable String nativeResource,
    int width,
    int height,
    List<Region> regions
) {

    public VisualSlot {
        requireId(id);
        Objects.requireNonNull(route);
        if (!route.matches("[a-z0-9_.-]+") || width <= 0 || height <= 0 || width > 16384 || height > 16384) {
            throw new IllegalArgumentException("Invalid slot: " + id);
        }
        if (nativeResource != null) {
            requireId(nativeResource);
        }
        regions = List.copyOf(regions);
        var names = new java.util.HashSet<String>();
        for (var region : regions) {
            if (!names.add(region.name()) ||
                (long) region.x() + region.width() > width ||
                (long) region.y() + region.height() > height) {
                throw new IllegalArgumentException("Invalid region in " + id);
            }
        }
    }

    public static String requireId(String id) {
        if (id == null ||
            !id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") ||
            id.contains("..") ||
            id.endsWith("/") ||
            id.contains(":/") ||
            id.contains("//")) {
            throw new IllegalArgumentException("Namespaced ID required: " + id);
        }
        return id;
    }

    public static String requireImage(String image) {
        requireId(image);
        if (!image.substring(image.indexOf(':') + 1).startsWith("textures/") || !image.endsWith(".png")) {
            throw new IllegalArgumentException("PNG under textures/ required: " + image);
        }
        return image;
    }

    /** Empty region lists permit valid native clipping; listed regions constrain exact native UVs. */
    public boolean acceptsUv(float u0, float v0, float u1, float v1) {
        if (!Float.isFinite(u0) ||
            !Float.isFinite(v0) ||
            !Float.isFinite(u1) ||
            !Float.isFinite(v1) ||
            u0 < 0 ||
            v0 < 0 ||
            u1 > 1 ||
            v1 > 1 ||
            u1 <= u0 ||
            v1 <= v0) {
            return false;
        }
        return regions.isEmpty() ||
            regions.stream()
                .anyMatch(r -> u0 == r.x() / (float) width &&
                    v0 == r.y() / (float) height &&
                    u1 == (r.x() + r.width()) / (float) width &&
                    v1 == (r.y() + r.height()) / (float) height);
    }

    public boolean acceptsRegion(int x, int y, int w, int h, int imageWidth, int imageHeight) {
        return imageWidth == width &&
            imageHeight == height &&
            acceptsUv(x / (float) width, y / (float) height, (x + w) / (float) width, (y + h) / (float) height);
    }

    public record Region(String name, int x, int y, int width, int height) {

        public Region {
            Objects.requireNonNull(name);
            if (name.isBlank() || x < 0 || y < 0 || width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Invalid image region: " + name);
            }
        }

    }

}
