package dev.orthlib.integration.mui;

import dev.orthlib.api.presentation.StyleToken;
import dev.orthlib.api.presentation.VisualModule;
import dev.orthlib.api.presentation.VisualSlot;
import dev.orthlib.client.presentation.ResourceFailures;
import dev.orthlib.client.presentation.VisualResourceService;

import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.screen.viewport.GuiContext;
import com.cleanroommc.modularui.theme.WidgetTheme;

import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.util.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class MuiPresentationTest {
    private static final String SLOT = "test:panel";
    private static final String COLOR = "test:label";

    @Test
    void retainedDrawablesAndColorsObserveReloadWithoutRebuildingPanel() {
        var fixture = new Fixture(List.of());
        IDrawable image = fixture.presentation.image(SLOT, fixture.fallback);
        var color = fixture.presentation.color(COLOR, 0xFF123456);
        assertEquals(0xFF112233, color.getAsInt());
        fixture.draw(image);
        fixture.draw(image);
        assertEquals(1, fixture.bindings.size());
        assertEquals("test:textures/default.png", fixture.bindings.getFirst().location().toString());
        assertEquals(2, fixture.draws.size());

        fixture.manager.images = manifest("test:textures/reloaded.png");
        fixture.manager.styles = styles("#445566");
        fixture.service.reloading(fixture.manager);
        assertEquals(0xFF445566, color.getAsInt());
        fixture.draw(image);
        assertEquals(2, fixture.bindings.size());
        assertEquals("test:textures/reloaded.png", fixture.draws.getLast().location().toString());
        assertEquals(0, fixture.fallback.draws);
    }

    @Test
    void rejectedImagesNullOverridesAndClosedRegistrationUseOriginalNativeDrawable() throws Exception {
        var fixture = new Fixture(List.of());
        IDrawable image = fixture.presentation.image(SLOT, fixture.fallback);
        fixture.images.valid = false;
        fixture.draw(image);
        assertEquals(1, fixture.fallback.draws);
        assertTrue(fixture.draws.isEmpty());

        fixture.images.valid = true;
        fixture.manager.images = "{\"format\":1,\"theme\":\"test\",\"images\":{\"test:panel\":null}}";
        fixture.service.reloading(fixture.manager);
        fixture.draw(image);
        assertEquals(2, fixture.fallback.draws);

        fixture.manager.images = null;
        fixture.service.reloading(fixture.manager);
        fixture.draw(image);
        assertEquals(1, fixture.draws.size());
        fixture.lease.close();
        fixture.draw(image);
        assertEquals(3, fixture.fallback.draws);
        assertEquals(1, fixture.draws.size());
        assertEquals(7, image.getDefaultWidth());
        assertEquals(9, image.getDefaultHeight());
        assertEquals(11, fixture.fallback.lastX);
        assertEquals(12, fixture.fallback.lastY);
        assertEquals(32, fixture.fallback.lastWidth);
        assertEquals(24, fixture.fallback.lastHeight);
    }

    @Test
    void malformedManifestFallsBackInsteadOfDrawingPreviouslyAcceptedTexture() {
        var fixture = new Fixture(List.of());
        IDrawable image = fixture.presentation.image(SLOT, fixture.fallback);
        fixture.draw(image);
        fixture.manager.images = "{\"format\":1}";
        fixture.service.reloading(fixture.manager);
        fixture.draw(image);
        assertEquals(1, fixture.draws.size());
        assertEquals(1, fixture.fallback.draws);
    }

    @Test
    void exactNamedRegionIsRequiredWhenSlotConstrainsNativeUvs() {
        var fixture = new Fixture(List.of(new VisualSlot.Region("center", 4, 2, 8, 6)));
        assertNull(fixture.presentation.resolveImage(SLOT));
        assertNull(fixture.presentation.resolveRegion(SLOT, "missing"));
        assertEquals(0, fixture.managerReads);
        assertEquals(0, fixture.images.validations);
        fixture.draw(fixture.presentation.image(SLOT, fixture.fallback));
        assertEquals(1, fixture.fallback.draws);

        IDrawable region = fixture.presentation.region(SLOT, "center", fixture.fallback);
        fixture.draw(region);
        var binding = fixture.bindings.getFirst();
        assertEquals(0.25f, binding.u0());
        assertEquals(0.125f, binding.v0());
        assertEquals(0.75f, binding.u1());
        assertEquals(0.5f, binding.v1());
        assertEquals(8, region.getDefaultWidth());
        assertEquals(6, region.getDefaultHeight());
    }

    @Test
    void managerIdentityAndThemeChangeAreSeenByExistingColorAndImageBindings() {
        var fixture = new Fixture(List.of());
        var color = fixture.presentation.color(COLOR, 0xFF000000);
        IDrawable image = fixture.presentation.image(SLOT, fixture.fallback);
        fixture.draw(image);
        var replacement = new Manager();
        replacement.styles = styles("#778899");
        replacement.images = manifest("test:textures/replacement.png");
        fixture.manager = replacement;
        assertEquals(0xFF778899, color.getAsInt());
        fixture.draw(image);
        assertEquals("test:textures/replacement.png", fixture.draws.getLast().location().toString());

        fixture.theme = "unapproved";
        fixture.draw(image);
        assertEquals(1, fixture.fallback.draws);
        assertEquals(0xFF000000, color.getAsInt());
    }

    @Test
    void closeDisablesExistingAndFutureBindingsWithoutClosingConsumerServiceOrLeases() throws Exception {
        var fixture = new Fixture(List.of());
        IDrawable image = fixture.presentation.image(SLOT, fixture.fallback);
        var color = fixture.presentation.color(COLOR, 0xFFABCDEF);
        fixture.draw(image);
        int managerReads = fixture.managerReads;
        int themeReads = fixture.themeReads;
        int invalidations = fixture.images.invalidations;
        fixture.presentation.close();
        fixture.presentation.close();
        assertTrue(fixture.presentation.isClosed());
        assertNull(fixture.presentation.resolveImage(SLOT));
        assertNull(fixture.presentation.resolveRegion(SLOT, "region"));
        assertEquals(0xFFABCDEF, color.getAsInt());
        fixture.draw(image);
        fixture.draw(fixture.presentation.image(SLOT, fixture.fallback));
        assertEquals(2, fixture.fallback.draws);
        assertEquals(managerReads, fixture.managerReads);
        assertEquals(themeReads, fixture.themeReads);
        assertEquals(invalidations, fixture.images.invalidations);
        assertTrue(fixture.service.catalog().slots().containsKey(SLOT));
        fixture.lease.close();
        assertFalse(fixture.service.catalog().slots().containsKey(SLOT));
    }

    @Test
    void threadCheckPrecedesSuppliersDrawingReadsAndClose() {
        var fixture = new Fixture(List.of());
        IDrawable image = fixture.presentation.image(SLOT, fixture.fallback);
        var color = fixture.presentation.color(COLOR, 0);
        fixture.allowThread = false;
        assertThrows(IllegalStateException.class, () -> fixture.draw(image));
        assertThrows(IllegalStateException.class, image::getDefaultWidth);
        assertThrows(IllegalStateException.class, image::getDefaultHeight);
        assertThrows(IllegalStateException.class, color::getAsInt);
        assertThrows(IllegalStateException.class, fixture.presentation::close);
        assertThrows(IllegalStateException.class, fixture.presentation::isClosed);
        assertThrows(IllegalStateException.class, () -> fixture.presentation.resolveImage(SLOT));
        assertThrows(IllegalStateException.class, () -> fixture.presentation.resolveRegion(SLOT, "center"));
        assertThrows(IllegalStateException.class, () -> fixture.presentation.image(SLOT, fixture.fallback));
        assertThrows(IllegalStateException.class, () -> fixture.presentation.region(SLOT, "center", fixture.fallback));
        assertThrows(IllegalStateException.class, () -> fixture.presentation.color(COLOR, 0));
        assertThrows(IllegalStateException.class, () -> fixture.presentation.selectTheme(null, "native"));
        assertEquals(0, fixture.managerReads);
        assertEquals(0, fixture.themeReads);
        assertEquals(0, fixture.fallback.draws);
        fixture.allowThread = true;
        assertFalse(fixture.presentation.isClosed());
        fixture.draw(image);
        assertEquals(1, fixture.draws.size());
    }

    @Test
    void imageBindingRejectsUnmeasuredOrNonPngRectangles() {
        assertThrows(IllegalArgumentException.class, () ->
            new MuiPresentation.ImageBinding(new ResourceLocation("test:textures/image.png"), 16, 16, 8, 0, 9, 1));
        assertThrows(IllegalArgumentException.class, () ->
            new MuiPresentation.ImageBinding(new ResourceLocation("test:textures/image.png"), 16, 16, -1, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () ->
            new MuiPresentation.ImageBinding(new ResourceLocation("test:textures/image.png"), 16, 16, 0, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () ->
            new MuiPresentation.ImageBinding(new ResourceLocation("test:image.png"), 16, 16, 0, 0, 1, 1));
    }

    @Test
    void invalidIdsAndRegionNamesRejectBeforeAnyResourceLookup() {
        var fixture = new Fixture(List.of());
        assertThrows(IllegalArgumentException.class, () -> fixture.presentation.image("bad", fixture.fallback));
        assertThrows(IllegalArgumentException.class, () -> fixture.presentation.color("bad", 0));
        assertThrows(IllegalArgumentException.class, () -> fixture.presentation.region(SLOT, " ", fixture.fallback));
        assertEquals(0, fixture.managerReads);
        assertEquals(0, fixture.themeReads);
    }

    private static String manifest(String location) {
        return "{\"format\":1,\"theme\":\"test\",\"images\":{\"test:panel\":\"" + location + "\"}}";
    }

    private static String styles(String color) {
        return "{\"format\":1,\"theme\":\"test\",\"values\":{\"test:label\":\"" + color + "\"}}";
    }

    private static final class Fixture {
        private boolean allowThread = true;
        private Manager manager = new Manager();
        private String theme = "test";
        private int managerReads;
        private int themeReads;
        private final Images images = new Images();
        private final Drawing fallback = new Drawing();
        private final VisualResourceService service;
        private final AutoCloseable lease;
        private final MuiPresentation presentation;
        private final List<MuiPresentation.ImageBinding> bindings = new ArrayList<>();
        private final List<MuiPresentation.ImageBinding> draws = new ArrayList<>();

        private Fixture(List<VisualSlot.Region> regions) {
            Runnable thread = () -> {
                if (!allowThread) {
                    throw new IllegalStateException("Wrong client thread");
                }
            };
            service = new VisualResourceService(new ResourceLocation("test:presentation"), Set.of("test"),
                thread, images, new ResourceFailures(_ -> { }));
            var module = new VisualModule("test:module", "test", "native",
                List.of(new VisualSlot(SLOT, "panel", null, 16, 16, regions)),
                List.of(new StyleToken(COLOR, StyleToken.Kind.COLOR)));
            lease = service.register(module,
                Map.of("test", Map.of(SLOT, "test:textures/default.png", COLOR, "#112233")));
            presentation = new MuiPresentation(service, () -> {
                managerReads++;
                return manager;
            }, () -> {
                themeReads++;
                return theme;
            }, thread, binding -> {
                bindings.add(binding);
                return (context, x, y, width, height, widgetTheme) -> draws.add(binding);
            });
        }

        private void draw(IDrawable drawable) {
            drawable.draw(null, 11, 12, 32, 24, null);
        }
    }

    private static final class Images implements VisualResourceService.Images {
        private boolean valid = true;
        private int validations;
        private int invalidations;

        @Override
        public boolean valid(ResourceLocation location, int width, int height, String theme, String slot) {
            validations++;
            return valid;
        }

        @Override
        public void prepareInvalidation() { }

        @Override
        public void invalidate() {
            invalidations++;
        }
    }

    private static final class Drawing implements IDrawable {
        private int draws;
        private int lastX;
        private int lastY;
        private int lastWidth;
        private int lastHeight;

        @Override
        public void draw(GuiContext context, int x, int y, int width, int height, WidgetTheme widgetTheme) {
            draws++;
            lastX = x;
            lastY = y;
            lastWidth = width;
            lastHeight = height;
        }

        @Override
        public int getDefaultWidth() { return 7; }

        @Override
        public int getDefaultHeight() { return 9; }
    }

    private static final class Manager implements IResourceManager {
        private String images;
        private String styles;

        @Override
        public Set<String> getResourceDomains() { return Set.of("test"); }

        @Override
        public IResource getResource(ResourceLocation location) throws FileNotFoundException {
            return getAllResources(location).getFirst();
        }

        @Override
        public List<IResource> getAllResources(ResourceLocation location) throws FileNotFoundException {
            String selected = location.toString().contains("/styles/") ? styles : images;
            if (selected == null) {
                throw new FileNotFoundException(location.toString());
            }
            return List.of(new Resource(location, selected));
        }
    }

    private record Resource(ResourceLocation location, String text) implements IResource {
        @Override
        public ResourceLocation getResourceLocation() { return location; }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public boolean hasMetadata() { return false; }

        @Override
        public <T extends IMetadataSection> T getMetadata(String section) { return null; }

        @Override
        public String getResourcePackName() { return "test"; }

        @Override
        public void close() { }
    }
}
