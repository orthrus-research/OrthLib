package dev.orthlib.client.render;

import static dev.orthlib.client.render.RenderFixture.OPAQUE_QUADS;
import static dev.orthlib.client.render.RenderFixture.contribute;
import static dev.orthlib.client.render.RenderFixture.declare;
import static dev.orthlib.client.render.RenderFixture.define;
import static dev.orthlib.client.render.RenderFixture.emissive;
import static dev.orthlib.client.render.RenderFixture.kind;
import static dev.orthlib.client.render.RenderFixture.onAnotherThread;
import static dev.orthlib.client.render.RenderFixture.plain;
import static dev.orthlib.client.render.RenderFixture.thrownOnAnotherThread;
import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.GameLayer;
import dev.orthlib.api.render.RenderCapability;
import dev.orthlib.client.render.RenderFixture.TestSource;
import java.util.List;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The client thread owns every change; any thread reads. */
class RenderInterfaceThreadTest {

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
    void changesOffTheClientThreadAreRefusedBeforeAnythingChanges() throws Exception {
        var glow = define("glow");
        var layer = declare(emissive("emissive", "glow", GameLayer.CUTOUT));
        var contribution = contribute(OPAQUE_QUADS, glow, new TestSource(null));
        var before = fixture.snapshot();

        assertInstanceOf(IllegalStateException.class,
            thrownOnAnotherThread(() -> RenderInterface.declareLayer(plain("other", GameLayer.SOLID), state -> true)));
        assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(() -> RenderInterface.declareLayer(null, null)),
            "The thread is checked before the arguments");
        assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(() -> RenderInterface.defineBloomKind(kind("other"))));
        assertInstanceOf(IllegalStateException.class,
            thrownOnAnotherThread(() -> RenderInterface.contribute(OPAQUE_QUADS, glow, new TestSource(null))));
        for (AutoCloseable held : List.of(contribution, layer, glow)) {
            assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(() -> {
                held.close();
                return null;
            }));
        }

        assertSame(before, fixture.snapshot());
        assertTrue(contribution.isLive() && layer.isLive() && glow.isLive());
    }

    @Test
    void everyReadAnswersOnAnyThread() throws Exception {
        define("glow");
        var layer = declare(emissive("emissive", "glow", GameLayer.CUTOUT));
        var handle = RenderFixture.register();
        assertSame(fixture.snapshot(), onAnotherThread(handle::snapshot));
        assertTrue(onAnotherThread(() -> RenderInterface.provider().isPresent()));
        assertTrue(onAnotherThread(() -> RenderInterface.supports(RenderCapability.BLOOM)));
        assertEquals(BlockRenderLayer.CUTOUT, onAnotherThread(() -> RenderInterface.gameLayerFor(layer)));
        assertFalse(onAnotherThread(() -> RenderInterface.isCurrent(layer)));
        assertFalse(onAnotherThread(() -> RenderInterface.isCurrent(BlockRenderLayer.CUTOUT)));
        assertNull(onAnotherThread(RenderInterface::currentDeclaredLayer));
        assertEquals(4096, (int) onAnotherThread(RenderInterface::maxContributions));
    }
}
