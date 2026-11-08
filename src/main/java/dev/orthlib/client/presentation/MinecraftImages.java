package dev.orthlib.client.presentation;

import dev.orthlib.api.presentation.VisualSlot;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.zip.CRC32;

/**
 * Validates PNG bindings before a consumer borrows Minecraft's native texture path.
 * Only validation results belong to this backend; Minecraft retains texture allocation,
 * upload and reload ownership. No texture is allocated or deleted here.
 */
public final class MinecraftImages implements VisualResourceService.Images {

    private static final byte[] SIGNATURE = { (byte) 137, 80, 78, 71, 13, 10, 26, 10 };
    private static final int IHDR = 0x49484452;
    private static final int IDAT = 0x49444154;
    private static final int IEND = 0x49454E44;

    private final Supplier<IResourceManager> resources;
    private final Runnable requireThread;
    private final ResourceFailures failures;
    private final Limits limits;
    private final Map<ResourceLocation, Result> cache = new LinkedHashMap<>(16, 0.75F, true);
    private @Nullable IResourceManager cachedManager;

    public MinecraftImages(Supplier<IResourceManager> resources, Runnable requireThread, ResourceFailures failures) {
        this(resources, requireThread, failures, Limits.DEFAULTS);
    }

    public MinecraftImages(Supplier<IResourceManager> resources, Runnable requireThread,
                           ResourceFailures failures, Limits limits) {
        this.resources = Objects.requireNonNull(resources);
        this.requireThread = Objects.requireNonNull(requireThread);
        this.failures = Objects.requireNonNull(failures);
        this.limits = Objects.requireNonNull(limits);
    }

    /** Exact slot dimensions are required. Failures select the consumer's native fallback. */
    @Override
    public boolean valid(ResourceLocation location, int width, int height, String theme, String slot) {
        requireThread.run();
        Objects.requireNonNull(location);
        Objects.requireNonNull(theme);
        Objects.requireNonNull(slot);
        if (width <= 0 || height <= 0 || width > 16384 || height > 16384) {
            throw new IllegalArgumentException("Invalid expected image dimensions");
        }
        VisualSlot.requireImage(location.toString());
        var manager = Objects.requireNonNull(resources.get());
        if (cachedManager != manager) {
            cache.clear();
            cachedManager = manager;
        }
        Result result = cache.get(location);
        if (result == null) {
            result = load(manager, location);
            if (cache.size() == limits.maxCachedImages()) {
                cache.remove(cache.keySet().iterator().next());
            }
            cache.put(location, result);
        }
        if (result instanceof Rejected rejection) {
            failures.report(rejection.kind(), location.toString(), theme, slot, rejection.cause());
            return false;
        }
        var dimensions = (Dimensions) result;
        if (dimensions.width() != width || dimensions.height() != height) {
            failures.report(ResourceFailures.Kind.DIMENSIONS, location.toString(), theme, slot,
                new ResourceFailures.InvalidResource(ResourceFailures.Kind.DIMENSIONS,
                    "PNG dimensions do not match the declared visual slot"));
            return false;
        }
        return true;
    }

    @Override
    public void prepareInvalidation() {
        requireThread.run();
    }

    /** Drops only this instance's validation results; it never releases native textures. */
    @Override
    public void invalidate() {
        requireThread.run();
        cache.clear();
        cachedManager = null;
    }

    public int cachedImages() {
        requireThread.run();
        return cache.size();
    }

    private Result load(IResourceManager manager, ResourceLocation location) {
        try (var resource = manager.getResource(location); var input = resource.getInputStream()) {
            byte[] encoded = input.readNBytes(limits.maxEncodedBytes() + 1);
            if (encoded.length > limits.maxEncodedBytes()) {
                throw invalid("PNG encoded input exceeds its byte limit");
            }
            Dimensions dimensions = checkChunks(encoded);
            // Keep ImageIO in memory; its process-global disk-cache setting is not changed.
            try (var imageInput = new MemoryCacheImageInputStream(new ByteArrayInputStream(encoded))) {
                var readers = ImageIO.getImageReadersByFormatName("png");
                if (!readers.hasNext()) {
                    throw invalid("No PNG decoder is available");
                }
                var reader = readers.next();
                try {
                    reader.setInput(imageInput, true, true);
                    if (reader.getWidth(0) != dimensions.width() || reader.getHeight(0) != dimensions.height()) {
                        throw invalid("PNG decoder dimensions disagree with IHDR");
                    }
                    var image = reader.read(0);
                    try {
                        if (image == null || image.getWidth() != dimensions.width() ||
                            image.getHeight() != dimensions.height()) {
                            throw invalid("PNG decoding did not produce the complete declared image");
                        }
                    } finally {
                        if (image != null) {
                            image.flush();
                        }
                    }
                } finally {
                    reader.dispose();
                }
            }
            return dimensions;
        } catch (Exception error) {
            return new Rejected(ResourceFailures.classify(error), error);
        }
    }

    private Dimensions checkChunks(byte[] encoded) throws IOException {
        if (encoded.length < 33 || !Arrays.equals(SIGNATURE, Arrays.copyOf(encoded, SIGNATURE.length))) {
            throw invalid("PNG signature or header is missing");
        }
        var bytes = ByteBuffer.wrap(encoded);
        if (bytes.getInt(8) != 13 || bytes.getInt(12) != IHDR) {
            throw invalid("PNG must begin with one IHDR chunk");
        }
        int width = bytes.getInt(16);
        int height = bytes.getInt(20);
        if (width <= 0 || height <= 0 || width > 16384 || height > 16384 ||
            (long) width * height > limits.maxPixels()) {
            throw new ResourceFailures.InvalidResource(ResourceFailures.Kind.DIMENSIONS,
                "PNG dimensions exceed the image limits");
        }
        boolean data = false;
        for (int offset = 8; offset < encoded.length;) {
            if (encoded.length - offset < 12) {
                throw invalid("PNG chunk is truncated");
            }
            int length = bytes.getInt(offset);
            if (length < 0 || length > encoded.length - offset - 12) {
                throw invalid("PNG chunk length exceeds the available input");
            }
            int type = bytes.getInt(offset + 4);
            if (type == IHDR && offset != 8) {
                throw invalid("PNG contains a repeated IHDR chunk");
            }
            var crc = new CRC32();
            crc.update(encoded, offset + 4, length + 4);
            if (crc.getValue() != Integer.toUnsignedLong(bytes.getInt(offset + 8 + length))) {
                throw invalid("PNG chunk checksum is invalid");
            }
            int next = offset + length + 12;
            if (type == IEND) {
                if (length != 0 || !data || next != encoded.length) {
                    throw invalid("PNG end chunk or image data is invalid");
                }
                return new Dimensions(width, height);
            }
            data |= type == IDAT;
            offset = next;
        }
        throw invalid("PNG end chunk is missing");
    }

    private static ResourceFailures.InvalidResource invalid(String message) {
        return new ResourceFailures.InvalidResource(ResourceFailures.Kind.INVALID_FORMAT, message);
    }

    /** Limits apply per image; the bounded LRU stores only dimensions or rejection metadata. */
    public record Limits(int maxEncodedBytes, long maxPixels, int maxCachedImages) {

        public static final Limits DEFAULTS = new Limits(8 * 1024 * 1024, 16_777_216, 256);

        public Limits {
            if (maxEncodedBytes <= 0 || maxEncodedBytes > 64 * 1024 * 1024 ||
                maxPixels <= 0 || maxPixels > 268_435_456L || maxCachedImages <= 0 || maxCachedImages > 4096) {
                throw new IllegalArgumentException("Invalid image validation limits");
            }
        }
    }

    private sealed interface Result permits Dimensions, Rejected { }

    private record Dimensions(int width, int height) implements Result { }

    private record Rejected(ResourceFailures.Kind kind, Exception cause) implements Result { }
}
