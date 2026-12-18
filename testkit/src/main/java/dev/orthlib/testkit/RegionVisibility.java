package dev.orthlib.testkit;

import java.util.Objects;

/** Optional asset check. A consumer decides whether a particular region must be visible. */
public final class RegionVisibility {
    private RegionVisibility() {}
    public interface Pixels {
        int width();
        int height();
        int argb(int x, int y);
    }
    public record Region(int x, int y, int width, int height) {}
    public record Result(long pixels, long visible, boolean accepted) {}
    public static Result inspect(Pixels image, Region region, int minimumAlpha, long minimumVisible) {
        Objects.requireNonNull(image); Objects.requireNonNull(region);
        if (region.x() < 0 || region.y() < 0 || region.width() <= 0 || region.height() <= 0
                || (long) region.x() + region.width() > image.width() || (long) region.y() + region.height() > image.height()
                || minimumAlpha < 1 || minimumAlpha > 255 || minimumVisible < 0)
            throw new IllegalArgumentException("Invalid region or visibility policy");
        long pixels = (long) region.width() * region.height();
        if (minimumVisible > pixels) throw new IllegalArgumentException("Impossible visibility threshold");
        long visible = 0;
        for (int y = region.y(); y < region.y() + region.height(); y++)
            for (int x = region.x(); x < region.x() + region.width(); x++)
                if ((image.argb(x, y) >>> 24) >= minimumAlpha) visible++;
        return new Result(pixels, visible, visible >= minimumVisible);
    }
}
