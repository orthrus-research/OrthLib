package dev.orthlib.client.render;

import static dev.orthlib.client.render.RenderFixture.CAPABILITIES;
import static dev.orthlib.client.render.RenderFixture.OPAQUE_QUADS;
import static dev.orthlib.client.render.RenderFixture.contribute;
import static dev.orthlib.client.render.RenderFixture.define;
import static dev.orthlib.client.render.RenderFixture.onAnotherThread;
import static dev.orthlib.client.render.RenderFixture.provider;
import static dev.orthlib.client.render.RenderFixture.thrownOnAnotherThread;
import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.InterfaceVersion;
import dev.orthlib.api.render.ProviderInfo;
import dev.orthlib.api.render.RenderCapability;
import dev.orthlib.api.render.RenderProvider;
import dev.orthlib.client.render.RenderFixture.TestSource;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Exactly one provider, registered on the client thread before mod loading completes, of the same major version. */
class ProviderRegistrationTest {

    private RenderFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new RenderFixture();
    }

    @AfterEach
    void cleanUp() {
        fixture.close();
    }

    @Test
    void withNoProviderNothingIsSupportedAndThereIsNoProvider() {
        for (var capability : CAPABILITIES) assertFalse(RenderInterface.supports(capability));
        assertEquals(java.util.Optional.empty(), RenderInterface.provider());
        assertEquals(new InterfaceVersion(1, 0), RenderInterface.version());
        assertEquals(List.of(32, 32, 4096),
            List.of(RenderInterface.maxLayers(), RenderInterface.maxKinds(), RenderInterface.maxContributions()));
    }

    @Test
    void theProvidersCapabilitiesAreSupportedOnAnyThread() throws Exception {
        var renderer = provider("Test renderer", RenderCapability.DECLARED_LAYERS, RenderCapability.BLOOM);
        RenderInterface.registerProvider(renderer);
        assertTrue(RenderInterface.supports(RenderCapability.DECLARED_LAYERS));
        assertTrue(RenderInterface.supports(RenderCapability.BLOOM));
        assertFalse(RenderInterface.supports(RenderCapability.EMISSIVE_CONTRIBUTIONS));
        assertEquals(renderer.info(), RenderInterface.provider().orElseThrow());
        assertTrue(onAnotherThread(() -> RenderInterface.supports(RenderCapability.BLOOM)));
        assertEquals("Test renderer", onAnotherThread(() -> RenderInterface.provider().orElseThrow().name()));
    }

    @Test
    void aSecondProviderIsRefusedNamingBothAndChangesNothing() {
        var first = provider("First renderer", RenderCapability.BLOOM);
        RenderInterface.registerProvider(first);
        var refusal = assertThrows(IllegalStateException.class,
            () -> RenderInterface.registerProvider(provider("Second renderer", RenderCapability.DECLARED_LAYERS)));
        assertTrue(refusal.getMessage().contains("First renderer") && refusal.getMessage().contains("Second renderer"),
            refusal.getMessage());
        assertEquals(first.info(), RenderInterface.provider().orElseThrow());
        assertFalse(RenderInterface.supports(RenderCapability.DECLARED_LAYERS));
    }

    @Test
    void aProviderOfAnotherMajorVersionIsRefused() {
        var info = new ProviderInfo("Future renderer", new InterfaceVersion(2, 0), Set.of(RenderCapability.BLOOM));
        RenderProvider future = () -> info;
        assertThrows(IllegalArgumentException.class, () -> RenderInterface.registerProvider(future));
        assertTrue(RenderInterface.provider().isEmpty());
    }

    @Test
    void registrationClosesWhenModLoadingCompletes() {
        fixture.loadingComplete.set(true);
        assertThrows(IllegalStateException.class, () -> RenderInterface.registerProvider(provider("Late renderer")));
        assertTrue(RenderInterface.provider().isEmpty());
    }

    @Test
    void registrationIsOnTheClientThreadAndNeedsAProvider() throws Exception {
        assertInstanceOf(IllegalStateException.class,
            thrownOnAnotherThread(() -> RenderInterface.registerProvider(provider("Elsewhere"))));
        assertThrows(NullPointerException.class, () -> RenderInterface.registerProvider(null));
        assertTrue(RenderInterface.provider().isEmpty());
    }

    @Test
    void theHandleReadsTheDeclarations() throws Exception {
        var handle = RenderFixture.register();
        var glow = define("glow");
        var contribution = contribute(OPAQUE_QUADS, glow, new TestSource(null));
        var snapshot = handle.snapshot();
        assertEquals(List.of(glow), snapshot.kinds());
        assertEquals(List.of(contribution), snapshot.contributions());
        assertSame(snapshot, onAnotherThread(handle::snapshot));
        contribution.close();
        assertTrue(handle.snapshot().generation() > snapshot.generation());
        assertEquals(List.of(contribution), snapshot.contributions(), "A held snapshot stays whole");
    }
}
