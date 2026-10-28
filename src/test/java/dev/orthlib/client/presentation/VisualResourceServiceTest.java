package dev.orthlib.client.presentation;

import dev.orthlib.api.presentation.StyleToken;
import dev.orthlib.api.presentation.VisualModule;
import dev.orthlib.api.presentation.VisualSlot;

import org.junit.jupiter.api.Test;

import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.resource.VanillaResourceType;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class VisualResourceServiceTest {

    private static final String SLOT = "test:panel";
    private static final String COLOR = "test:color";
    private static final VisualModule MODULE = new VisualModule("test:module", "test", "native",
        List.of(new VisualSlot(SLOT, "test", null, 16, 16, List.of())),
        List.of(new StyleToken(COLOR, StyleToken.Kind.COLOR))
    );

    private final Images images = new Images();
    private final ResourceFailures failures = new ResourceFailures(f -> { });

    private VisualResourceService service() {
        var service = new VisualResourceService(new ResourceLocation("test:presentation"), Set.of("test"),
            () -> { }, images, failures);
        service.register(MODULE, Map.of("test", Map.of(SLOT, "test:textures/default.png", COLOR, "#112233")));
        images.invalidations = 0;
        return service;
    }

    @Test
    void orderedOverridesNullFallbackAndReloadInvalidateTogether() {
        var service = service();
        var manager = new Manager();
        manager.images = List.of(new Resource("{\"format\":1,\"theme\":\"test\",\"images\":{\"test:panel\":\"test:textures/changed.png\"}}"
            ),
            new Resource("{\"format\":1,\"theme\":\"test\",\"images\":{\"test:panel\":null}}")
        );
        assertNull(service.image(SLOT, "test", manager));
        long epoch = service.epoch();
        manager.images = List.of();
        assertNull(service.image(SLOT, "test", manager));
        service.reloading(manager);
        assertTrue(service.epoch() > epoch);
        assertEquals("test:textures/default.png", service.image(SLOT, "test", manager).toString());
        assertEquals(2, images.invalidations);
    }

    @Test
    void malformedImagesAndStylesHaveIndependentFallbackScopes() {
        var service = service();
        var manager = new Manager();
        manager.images = List.of(new Resource("{\"format\":1}"));
        manager.styles = List.of(
            new Resource("{\"format\":1,\"theme\":\"test\",\"values\":{\"test:color\":\"#445566\"}}"));
        assertNull(service.image(SLOT, "test", manager));
        assertEquals("#445566", service.style(COLOR, "test"));
        assertEquals(ResourceFailures.Kind.INVALID_FORMAT, failures.recent().getFirst().kind());
        manager.styles = List.of(new Resource("{\"format\":1}"));
        service.reloading(manager);
        assertEquals("#112233", service.style(COLOR, "test"));
    }

    @Test
    void closeEveryLayerEvenWhenEarlierCloseFails() {
        var service = service();
        var manager = new Manager();
        var first = new IOException("first close");
        var second = new IOException("second close");
        String doc = "{\"format\":1,\"theme\":\"test\",\"images\":{}}";
        var a = new Resource(doc, first);
        var b = new Resource(doc, second);
        manager.images = List.of(a, b);
        assertNull(service.image(SLOT, "test", manager));
        assertEquals(1, a.closes);
        assertEquals(1, b.closes);
        assertSame(first, failures.recent().getFirst().cause());
        assertArrayEquals(new Throwable[] { second }, first.getSuppressed());
    }

    @Test
    void contextFailureKeepsEpochAndLeaseRetryable() throws Exception {
        var service = service();
        var addon = new VisualModule("addon:module", "addon", "native",
            List.of(new VisualSlot("addon:slot", "test", null, 16, 16, List.of()))
        );
        var lease = service.register(addon, Map.of());
        long epoch = service.epoch();
        images.preflightFailure = true;
        assertThrows(IllegalStateException.class, lease::close);
        assertEquals(epoch, service.epoch());
        assertTrue(service.catalog().modules().containsKey("addon:module"));
        images.preflightFailure = false;
        lease.close();
        assertFalse(service.catalog().modules().containsKey("addon:module"));
        long closedEpoch = service.epoch();
        lease.close();
        assertEquals(closedEpoch, service.epoch());
    }

    @Test
    void cleanupFailureDoesNotStrandOldBindingState() {
        var service = service();
        var manager = new Manager();
        service.image(SLOT, "test", manager);
        long epoch = service.epoch();
        images.closeFailure = true;
        service.reloading(manager);
        assertTrue(service.epoch() > epoch);
        assertEquals(ResourceFailures.Kind.CLEANUP, failures.recent().getFirst().kind());
        assertEquals("test:textures/default.png", service.image(SLOT, "test", manager).toString());
    }

    @Test
    void diagnosticsAreBoundedAndResetPerEpoch() {
        var reported = new ArrayList<ResourceFailures.Failure>();
        var failures = new ResourceFailures(reported::add);
        var cause = new FileNotFoundException("optional");
        assertEquals(ResourceFailures.Kind.ABSENT, ResourceFailures.classify(cause));
        for (int i = 0; i < 100; i++) {
            failures.report(ResourceFailures.Kind.ABSENT, "image" + i, "theme", SLOT, cause);
        }
        assertEquals(64, reported.size());
        assertEquals(64, failures.recent().size());
        assertEquals(100, failures.total());
        failures.report(ResourceFailures.Kind.ABSENT, "image0", "theme", SLOT, cause);
        assertEquals(64, reported.size());
        failures.nextEpoch();
        failures.report(ResourceFailures.Kind.ABSENT, "image0", "theme", SLOT, cause);
        assertEquals(65, reported.size());
    }

    @Test
    void parsedColorsFollowReloadAndModuleGenerationAndNeverCacheFallback() throws Exception {
        var service = service();
        var manager = new Manager();
        service.reloading(manager);
        assertEquals(0xFF112233, service.color(COLOR, "test", 0));
        assertEquals(123, service.color("unknown:color", "test", 123));
        assertEquals(456, service.color("unknown:color", "test", 456));
        manager.styles = List.of(
            new Resource("{\"format\":1,\"theme\":\"test\",\"values\":{\"test:color\":\"#556677\"}}"));
        service.reloading(manager);
        assertEquals(0xFF556677, service.color(COLOR, "test", 0));
        var addon = new VisualModule("addon:module", "addon", "native", List.of(),
            List.of(new StyleToken("addon:color", StyleToken.Kind.COLOR))
        );
        var lease = service.register(addon, Map.of("test", Map.of("addon:color", "#123456")));
        assertEquals(0xFF123456, service.color("addon:color", "test", 9));
        lease.close();
        assertEquals(9, service.color("addon:color", "test", 9));
    }

    @Test
    void styleNullRestoresShippedDefaultWhileImageOmissionInherits() {
        var service = service();
        var manager = new Manager();
        manager.styles = List.of(
            new Resource("{\"format\":1,\"theme\":\"test\",\"values\":{\"test:color\":\"#445566\"}}"),
            new Resource("{\"format\":1,\"theme\":\"test\",\"values\":{\"test:color\":null}}"));
        manager.images = List.of(
            new Resource("{\"format\":1,\"theme\":\"test\",\"images\":{\"test:panel\":\"test:textures/changed.png\"}}"),
            new Resource("{\"format\":1,\"theme\":\"test\",\"images\":{}}"));
        assertEquals("test:textures/changed.png", service.image(SLOT, "test", manager).toString());
        assertEquals("#112233", service.style(COLOR, "test"));
        assertEquals(List.of("test:presentation/themes/test.json", "test:presentation/styles/test.json"),
            manager.requested);
    }

    @Test
    void malformedEarlierLayerStillClosesEveryReturnedResource() {
        var service = service();
        var manager = new Manager();
        var broken = new Resource("{\"format\":1}");
        var unread = new Resource("{\"format\":1,\"theme\":\"test\",\"images\":{}}");
        manager.images = List.of(broken, unread);
        assertNull(service.image(SLOT, "test", manager));
        assertEquals(1, broken.closes);
        assertEquals(1, unread.closes);
    }

    @Test
    void clientThreadRejectionPrecedesReadsMutationAndLeaseRelease() throws Exception {
        boolean[] allowed = { true };
        Runnable thread = () -> {
            if (!allowed[0]) {
                throw new IllegalStateException("not client thread");
            }
        };
        var service = new VisualResourceService(new ResourceLocation("consumer:ui/presentation"), Set.of("test"),
            thread, images, failures);
        var lease = service.register(MODULE, Map.of());
        long epoch = service.epoch();
        int invalidations = images.invalidations;
        allowed[0] = false;
        assertThrows(IllegalStateException.class, service::catalog);
        assertThrows(IllegalStateException.class, service::epoch);
        assertThrows(IllegalStateException.class, service::diagnostics);
        assertThrows(IllegalStateException.class, () -> service.color(COLOR, "test", 4));
        assertThrows(IllegalStateException.class, () -> service.style(COLOR, "test"));
        assertThrows(IllegalStateException.class, () -> service.shippedStyle(COLOR, "test"));
        assertThrows(IllegalStateException.class, () -> service.image(SLOT, "test", new Manager()));
        assertThrows(IllegalStateException.class, () -> service.reloading(new Manager()));
        assertThrows(IllegalStateException.class, service::invalidate);
        assertThrows(IllegalStateException.class, lease::close);
        assertEquals(invalidations, images.invalidations);
        allowed[0] = true;
        assertEquals(epoch, service.epoch());
        assertTrue(service.catalog().modules().containsKey(MODULE.id()));
        lease.close();
        assertFalse(service.catalog().modules().containsKey(MODULE.id()));
    }

    @Test
    void eachMutationPreflightsOnceAndRejectedRegistrationHasNoVisibleEffect() throws Exception {
        var service = new VisualResourceService(new ResourceLocation("consumer:ui"), Set.of("test"),
            () -> { }, images, failures);
        images.preflightFailure = true;
        assertThrows(IllegalStateException.class, () -> service.register(MODULE, Map.of()));
        assertEquals(0, service.epoch());
        assertTrue(service.catalog().modules().isEmpty());
        images.preflightFailure = false;
        images.preflights = 0;
        var lease = service.register(MODULE, Map.of());
        assertEquals(1, images.preflights);
        assertThrows(IllegalStateException.class, () -> service.register(MODULE, Map.of()));
        assertEquals(1, service.epoch());
        int beforeClose = images.preflights;
        lease.close();
        assertEquals(beforeClose + 1, images.preflights);
        images.preflightFailure = true;
        lease.close();
        assertEquals(beforeClose + 1, images.preflights);
        assertThrows(UnsupportedOperationException.class, () -> service.catalog().modules().put(MODULE.id(), MODULE));
    }

    @Test
    void selectiveReloadIncludesTexturesManifestsAndFullReloadButSkipsUnrelatedTypes() {
        var service = service();
        var manager = new Manager();
        var listener = service.reloadListener();
        long epoch = service.epoch();
        listener.onResourceManagerReload(manager, type -> type == VanillaResourceType.SOUNDS);
        assertEquals(epoch, service.epoch());
        listener.onResourceManagerReload(manager, type -> type == VanillaResourceType.TEXTURES);
        assertEquals(++epoch, service.epoch());
        listener.onResourceManagerReload(manager, type -> type == VisualResourceService.ResourceType.MANIFESTS);
        assertEquals(++epoch, service.epoch());
        listener.onResourceManagerReload(manager, type -> true);
        assertEquals(++epoch, service.epoch());
    }

    @Test
    void instancesHaveIndependentCatalogsAndUseConfiguredResourceRoot() {
        var service = service();
        var independent = new VisualResourceService(new ResourceLocation("consumer:ui/presentation"), Set.of("test"),
            () -> { }, new Images(), new ResourceFailures(f -> { }));
        assertTrue(independent.catalog().modules().isEmpty());
        independent.register(MODULE, Map.of());
        var manager = new Manager();
        independent.image(SLOT, "test", manager);
        assertEquals(List.of("consumer:ui/presentation/themes/test.json"), manager.requested);
        assertEquals(1, service.epoch());
    }

    @Test
    void absentOverlayUsesRegisteredDefaultsButMissingStreamRemainsAFailure() {
        var service = service();
        var manager = new Manager();
        manager.absentLookup = true;
        assertEquals("test:textures/default.png", service.image(SLOT, "test", manager).toString());
        assertEquals("#112233", service.style(COLOR, "test"));
        assertEquals(0, failures.total());
        manager.absentLookup = false;
        var resource = new Resource("unused");
        resource.missingStream = true;
        manager.images = List.of(resource);
        service.reloading(manager);
        assertNull(service.image(SLOT, "test", manager));
        assertEquals(ResourceFailures.Kind.INVALID_FORMAT, failures.recent().getFirst().kind());
        assertTrue(failures.recent().getFirst().cause().getCause() instanceof FileNotFoundException);
        assertEquals(1, resource.closes);
    }

    @Test
    void throwingDiagnosticSinkCannotLoseRegistrationLeaseOrStopReload() throws Exception {
        var diagnostics = new ResourceFailures(failure -> {
            throw new IllegalStateException("observer failed");
        });
        var service = new VisualResourceService(new ResourceLocation("test:presentation"), Set.of("test"),
            () -> { }, images, diagnostics);
        images.closeFailure = true;
        var lease = service.register(MODULE, Map.of());
        assertTrue(service.catalog().modules().containsKey(MODULE.id()));
        assertEquals(1, diagnostics.sinkFailures());
        service.reloading(new Manager());
        assertEquals(2, diagnostics.sinkFailures());
        lease.close();
        assertTrue(service.catalog().modules().isEmpty());
        assertEquals(3, diagnostics.sinkFailures());
        assertEquals(ResourceFailures.Kind.CLEANUP, diagnostics.recent().getFirst().kind());
        assertEquals("partial cleanup", diagnostics.recent().getFirst().cause().getMessage());
        assertEquals(3L, service.diagnostics().get("diagnostic_sink_failures"));
    }

    private static final class Images implements VisualResourceService.Images {

        int invalidations;
        int preflights;
        boolean preflightFailure;
        boolean closeFailure;

        @Override
        public boolean valid(ResourceLocation location, int width, int height, String theme, String slot) {
            return true;
        }

        @Override
        public void prepareInvalidation() {
            preflights++;
            if (preflightFailure) {
                throw new IllegalStateException("context unavailable");
            }
        }

        @Override
        public void invalidate() {
            invalidations++;
            if (closeFailure) {
                throw new IllegalStateException("partial cleanup");
            }
        }

    }

    private static final class Resource implements IResource {

        final String json;
        final IOException closeFailure;

        int closes;
        boolean missingStream;

        Resource(String json) {
            this(json, null);
        }

        Resource(String json, IOException closeFailure) {
            this.json = json;
            this.closeFailure = closeFailure;
        }

        @Override
        public ResourceLocation getResourceLocation() {
            return new ResourceLocation("test:data");
        }

        @Override
        public InputStream getInputStream() {
            if (missingStream) {
                return new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new FileNotFoundException("pack entry disappeared");
                    }
                };
            }
            return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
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
            return "controlled test pack";
        }

        @Override
        public void close() throws IOException {
            closes++;
            if (closeFailure != null) {
                throw closeFailure;
            }
        }

    }

    private static final class Manager implements IResourceManager {

        List<IResource> images = List.of();
        List<IResource> styles = List.of();
        final List<String> requested = new ArrayList<>();
        boolean absentLookup;

        @Override
        public Set<String> getResourceDomains() {
            return Set.of("test");
        }

        @Override
        public IResource getResource(ResourceLocation location) throws IOException {
            return getAllResources(location).getLast();
        }

        @Override
        public List<IResource> getAllResources(ResourceLocation location) throws IOException {
            requested.add(location.toString());
            if (absentLookup) {
                throw new FileNotFoundException(location.toString());
            }
            return location.toString().contains("/styles/") ? styles : images;
        }

    }

}
