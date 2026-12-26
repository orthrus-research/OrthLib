package dev.orthlib.client.presentation;

import org.junit.jupiter.api.Test;

import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.util.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class MinecraftImagesTest {

    private static final ResourceLocation IMAGE = new ResourceLocation("test:textures/panel.png");

    private final Manager manager = new Manager();
    private final ResourceFailures failures = new ResourceFailures(_ -> { });

    private MinecraftImages images() {
        return new MinecraftImages(() -> manager, () -> { }, failures);
    }

    @Test
    void validatesCompletePngCachesDimensionsAndClosesInput() throws IOException {
        manager.entries.put(IMAGE, png(16, 8));
        var images = images();
        assertTrue(images.valid(IMAGE, 16, 8, "dark", "test:panel"));
        assertTrue(images.valid(IMAGE, 16, 8, "light", "test:other"));
        assertEquals(1, manager.lookups);
        assertEquals(1, manager.resourceCloses);
        assertEquals(1, manager.streamCloses);
        assertEquals(1, images.cachedImages());
    }

    @Test
    void exactDimensionsAreCheckedForEachSlotWithoutReloading() throws IOException {
        manager.entries.put(IMAGE, png(16, 8));
        var images = images();
        assertFalse(images.valid(IMAGE, 16, 16, "dark", "test:square"));
        assertEquals(ResourceFailures.Kind.DIMENSIONS, failures.recent().getFirst().kind());
        assertTrue(images.valid(IMAGE, 16, 8, "dark", "test:wide"));
        assertEquals(1, manager.lookups);
    }

    @Test
    void rejectsCorruptionTruncationAndMissingEndChunk() throws IOException {
        byte[] good = png(4, 4);
        byte[] badCrc = good.clone();
        badCrc[29] ^= 1;
        for (byte[] broken : List.of(new byte[] { 1, 2, 3 }, badCrc,
            Arrays.copyOf(good, good.length - 1), Arrays.copyOf(good, good.length - 12),
            Arrays.copyOf(good, good.length + 1))) {
            manager.entries.put(IMAGE, broken);
            var images = images();
            assertFalse(images.valid(IMAGE, 4, 4, "dark", "test:panel"));
        }
        assertTrue(failures.recent().stream().allMatch(f -> f.kind() == ResourceFailures.Kind.INVALID_FORMAT));
        assertEquals(manager.lookups, manager.resourceCloses);
        assertEquals(manager.lookups, manager.streamCloses);
    }

    @Test
    void fullyDecodesEvenWhenFramingAndChecksumsAreValid() throws IOException {
        byte[] corrupt = png(4, 4);
        var bytes = ByteBuffer.wrap(corrupt);
        for (int offset = 8; offset < corrupt.length; offset += bytes.getInt(offset) + 12) {
            int length = bytes.getInt(offset);
            if (bytes.getInt(offset + 4) == 0x49444154) {
                // Break the zlib stream but preserve the PNG chunk's checksum.
                corrupt[offset + 8] = 0;
                updateCrc(corrupt, offset, length);
                break;
            }
        }
        manager.entries.put(IMAGE, corrupt);
        assertFalse(images().valid(IMAGE, 4, 4, "dark", "test:panel"));
        assertEquals(ResourceFailures.Kind.INVALID_FORMAT, failures.recent().getFirst().kind());
    }

    @Test
    void enforcesEncodedAndPixelLimitsBeforeImageAllocation() throws IOException {
        manager.entries.put(IMAGE, new byte[2048]);
        var images = new MinecraftImages(() -> manager, () -> { }, failures,
            new MinecraftImages.Limits(100, 64, 4));
        assertFalse(images.valid(IMAGE, 4, 4, "dark", "test:panel"));
        assertEquals(101, manager.bytesRead);
        assertEquals(ResourceFailures.Kind.INVALID_FORMAT, failures.recent().getFirst().kind());

        manager.entries.put(IMAGE, png(9, 8));
        images = new MinecraftImages(() -> manager, () -> { }, failures,
            new MinecraftImages.Limits(2048, 64, 4));
        assertFalse(images.valid(IMAGE, 9, 8, "dark", "test:panel"));
        assertEquals(ResourceFailures.Kind.DIMENSIONS, failures.recent().getLast().kind());

        byte[] hostileHeader = png(4, 4);
        ByteBuffer.wrap(hostileHeader).putInt(16, Integer.MAX_VALUE);
        updateCrc(hostileHeader, 8, 13);
        manager.entries.put(IMAGE, hostileHeader);
        images.invalidate();
        assertFalse(images.valid(IMAGE, 4, 4, "dark", "test:panel"));
    }

    @Test
    void missingAndRejectedImagesRetryOnlyAfterInvalidation() throws IOException {
        var images = images();
        assertFalse(images.valid(IMAGE, 4, 4, "dark", "test:panel"));
        assertEquals(ResourceFailures.Kind.ABSENT, failures.recent().getFirst().kind());
        manager.entries.put(IMAGE, png(4, 4));
        assertFalse(images.valid(IMAGE, 4, 4, "dark", "test:panel"));
        assertEquals(1, manager.lookups);
        images.prepareInvalidation();
        images.invalidate();
        assertEquals(0, images.cachedImages());
        assertTrue(images.valid(IMAGE, 4, 4, "dark", "test:panel"));
        assertEquals(2, manager.lookups);
    }

    @Test
    void managerReplacementDiscardsPreviousValidation() throws IOException {
        manager.entries.put(IMAGE, png(4, 4));
        var current = new AtomicReference<IResourceManager>(manager);
        var images = new MinecraftImages(current::get, () -> { }, failures);
        assertTrue(images.valid(IMAGE, 4, 4, "dark", "test:panel"));
        var replacement = new Manager();
        replacement.entries.put(IMAGE, png(8, 8));
        current.set(replacement);
        assertFalse(images.valid(IMAGE, 4, 4, "dark", "test:panel"));
        assertTrue(images.valid(IMAGE, 8, 8, "dark", "test:panel"));
        assertEquals(1, replacement.lookups);
    }

    @Test
    void boundedLruEvictsOnlyLeastRecentlyUsedValidation() throws IOException {
        var second = new ResourceLocation("test:textures/second.png");
        var third = new ResourceLocation("test:textures/third.png");
        for (var location : List.of(IMAGE, second, third)) {
            manager.entries.put(location, png(4, 4));
        }
        var images = new MinecraftImages(() -> manager, () -> { }, failures,
            new MinecraftImages.Limits(2048, 64, 2));
        assertTrue(images.valid(IMAGE, 4, 4, "dark", "test:panel"));
        assertTrue(images.valid(second, 4, 4, "dark", "test:panel"));
        assertTrue(images.valid(IMAGE, 4, 4, "dark", "test:panel"));
        assertTrue(images.valid(third, 4, 4, "dark", "test:panel"));
        assertEquals(2, images.cachedImages());
        assertTrue(images.valid(IMAGE, 4, 4, "dark", "test:panel"));
        assertEquals(3, manager.lookups);
        assertTrue(images.valid(second, 4, 4, "dark", "test:panel"));
        assertEquals(4, manager.lookups);
        assertEquals(2, images.cachedImages());
    }

    @Test
    void threadCheckPrecedesLookupAndInvalidation() throws IOException {
        manager.entries.put(IMAGE, png(4, 4));
        var permitted = new boolean[] { true };
        var images = new MinecraftImages(() -> manager, () -> {
            if (!permitted[0]) {
                throw new IllegalStateException("wrong thread");
            }
        }, failures);
        assertTrue(images.valid(IMAGE, 4, 4, "dark", "test:panel"));
        permitted[0] = false;
        assertThrows(IllegalStateException.class, () -> images.valid(IMAGE, 4, 4, "dark", "test:panel"));
        assertThrows(IllegalStateException.class, images::prepareInvalidation);
        assertThrows(IllegalStateException.class, images::invalidate);
        assertThrows(IllegalStateException.class, images::cachedImages);
        permitted[0] = true;
        assertEquals(1, images.cachedImages());
        assertEquals(1, manager.lookups);
    }

    @Test
    void resourceCleanupFailureDoesNotApproveImage() throws IOException {
        manager.entries.put(IMAGE, png(4, 4));
        manager.failClose = true;
        assertFalse(images().valid(IMAGE, 4, 4, "dark", "test:panel"));
        assertEquals(ResourceFailures.Kind.IO, failures.recent().getFirst().kind());
        assertEquals(1, manager.streamCloses);
        assertEquals(1, manager.resourceCloses);
    }

    @Test
    void rejectsInvalidLimitsAndExpectedDimensions() {
        assertThrows(IllegalArgumentException.class, () -> new MinecraftImages.Limits(0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new MinecraftImages.Limits(1, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new MinecraftImages.Limits(1, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new MinecraftImages.Limits(Integer.MAX_VALUE, 1, 1));
        assertThrows(IllegalArgumentException.class,
            () -> images().valid(IMAGE, 0, 4, "dark", "test:panel"));
        assertEquals(0, manager.lookups);
    }

    private static byte[] png(int width, int height) throws IOException {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 0xFF336699);
        var output = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, "png", output));
        image.flush();
        return output.toByteArray();
    }

    private static void updateCrc(byte[] encoded, int offset, int length) {
        var crc = new CRC32();
        crc.update(encoded, offset + 4, length + 4);
        ByteBuffer.wrap(encoded).putInt(offset + length + 8, (int) crc.getValue());
    }

    private static final class Manager implements IResourceManager {

        final Map<ResourceLocation, byte[]> entries = new HashMap<>();
        int lookups;
        int bytesRead;
        int streamCloses;
        int resourceCloses;
        boolean failClose;

        @Override
        public Set<String> getResourceDomains() {
            return Set.of("test");
        }

        @Override
        public IResource getResource(ResourceLocation location) throws IOException {
            lookups++;
            byte[] content = entries.get(location);
            if (content == null) {
                throw new FileNotFoundException(location.toString());
            }
            return new IResource() {
                @Override
                public ResourceLocation getResourceLocation() {
                    return location;
                }

                @Override
                public InputStream getInputStream() {
                    return new InputStream() {
                        private final ByteArrayInputStream backing = new ByteArrayInputStream(content);

                        @Override
                        public int read() {
                            int value = backing.read();
                            bytesRead += value < 0 ? 0 : 1;
                            return value;
                        }

                        @Override
                        public int read(byte[] buffer, int offset, int length) {
                            int count = backing.read(buffer, offset, length);
                            bytesRead += Math.max(0, count);
                            return count;
                        }

                        @Override
                        public void close() {
                            streamCloses++;
                        }
                    };
                }

                @Override
                public boolean hasMetadata() {
                    return false;
                }

                @Override
                public <T extends IMetadataSection> T getMetadata(String section) {
                    return null;
                }

                @Override
                public String getResourcePackName() {
                    return "test";
                }

                @Override
                public void close() throws IOException {
                    resourceCloses++;
                    if (failClose) {
                        throw new IOException("resource cleanup failed");
                    }
                }
            };
        }

        @Override
        public List<IResource> getAllResources(ResourceLocation location) throws IOException {
            return List.of(getResource(location));
        }
    }
}
