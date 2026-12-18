package dev.orthlib.client.render;

import static dev.orthlib.client.render.RenderFixture.FORGE;
import static dev.orthlib.client.render.RenderFixture.declare;
import static dev.orthlib.client.render.RenderFixture.define;
import static dev.orthlib.client.render.RenderFixture.emissive;
import static dev.orthlib.client.render.RenderFixture.onAnotherThread;
import static dev.orthlib.client.render.RenderFixture.plain;
import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.api.render.GameLayer;
import java.lang.management.ManagementFactory;
import java.util.concurrent.CountDownLatch;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The design's table: which layer is current on the calling thread, by the provider scopes open on it. */
class CurrentnessTest {

    private RenderFixture fixture;
    private DeclaredLayer<IBlockState> emissive;
    private DeclaredLayer<IBlockState> plain;

    @BeforeEach
    void declareLayers() {
        fixture = new RenderFixture();
        define("glow");
        emissive = declare(emissive("emissive", "glow", GameLayer.CUTOUT));
        plain = declare(plain("plain", GameLayer.SOLID));
    }

    @AfterEach
    void cleanUp() {
        fixture.close();
    }

    @Test
    void outsideEveryScopeADeclaredLayerIsCurrentWhileForgesLayerIsItsFallback() {
        FORGE.set(BlockRenderLayer.CUTOUT);
        assertTrue(RenderInterface.isCurrent(emissive));
        assertFalse(RenderInterface.isCurrent(plain));
        assertTrue(RenderInterface.isCurrent(BlockRenderLayer.CUTOUT));
        assertFalse(RenderInterface.isCurrent(BlockRenderLayer.SOLID));

        FORGE.set(BlockRenderLayer.SOLID);
        assertFalse(RenderInterface.isCurrent(emissive));
        assertTrue(RenderInterface.isCurrent(plain));
        assertTrue(RenderInterface.isCurrent(BlockRenderLayer.SOLID));

        FORGE.set(BlockRenderLayer.CUTOUT_MIPPED);
        assertFalse(RenderInterface.isCurrent(emissive), "CUTOUT_MIPPED is not the CUTOUT fallback");

        FORGE.remove();
        assertFalse(RenderInterface.isCurrent(emissive));
        assertFalse(RenderInterface.isCurrent(plain));
        for (var layer : BlockRenderLayer.values()) assertFalse(RenderInterface.isCurrent(layer));
        assertNull(RenderInterface.currentDeclaredLayer());
    }

    @Test
    void outsideEveryScopeADeclaredLayersGameLayerIsItsFallbackByName() {
        assertEquals(BlockRenderLayer.CUTOUT, RenderInterface.gameLayerFor(emissive));
        assertEquals(BlockRenderLayer.SOLID, RenderInterface.gameLayerFor(plain));
        for (var fallback : GameLayer.values()) {
            var layer = declare(plain("fallback_" + fallback.name().toLowerCase(), fallback));
            assertEquals(fallback.name(), RenderInterface.gameLayerFor(layer).name());
        }
    }

    @Test
    void aRegisteredProviderChangesNothingOnAThreadWithoutItsScopes() {
        RenderFixture.register();
        FORGE.set(BlockRenderLayer.CUTOUT);
        assertTrue(RenderInterface.isCurrent(emissive), "A mod's preview draws the declared layer in its fallback");
        assertTrue(RenderInterface.isCurrent(BlockRenderLayer.CUTOUT));
        assertEquals(BlockRenderLayer.CUTOUT, RenderInterface.gameLayerFor(emissive));
        assertNull(RenderInterface.currentDeclaredLayer());
    }

    @Test
    void insideProvidingADeclaredLayerIsNotCurrentInItsFallback() {
        var handle = RenderFixture.register();
        try (var _ = handle.providing()) {
            for (var forge : BlockRenderLayer.values()) {
                FORGE.set(forge);
                assertFalse(RenderInterface.isCurrent(emissive));
                assertFalse(RenderInterface.isCurrent(plain));
                assertTrue(RenderInterface.isCurrent(forge), "A game layer is current while Forge's layer is it");
            }
            assertNull(RenderInterface.gameLayerFor(emissive));
            assertNull(RenderInterface.gameLayerFor(plain));
            assertNull(RenderInterface.currentDeclaredLayer());
        }
        assertEquals(BlockRenderLayer.TRANSLUCENT, FORGE.get(), "Providing leaves Forge's layer alone");
    }

    @Test
    void insideMeshingOnlyThatLayerIsCurrentAndForgesLayerIsNull() {
        var handle = RenderFixture.register();
        FORGE.set(BlockRenderLayer.CUTOUT);
        try (var _ = handle.meshing(emissive)) {
            assertNull(FORGE.get(), "Forge's layer is null while a declared layer is meshed");
            assertTrue(RenderInterface.isCurrent(emissive));
            assertFalse(RenderInterface.isCurrent(plain));
            assertSame(emissive, RenderInterface.currentDeclaredLayer());
            assertNull(RenderInterface.gameLayerFor(emissive));
            FORGE.set(BlockRenderLayer.CUTOUT);
            for (var layer : BlockRenderLayer.values()) {
                assertFalse(RenderInterface.isCurrent(layer), "No game layer is current while a declared layer is meshed");
            }
        }
        assertEquals(BlockRenderLayer.CUTOUT, FORGE.get(), "Forge's layer is restored");
        assertTrue(RenderInterface.isCurrent(emissive), "Back to the absence answers");
    }

    @Test
    void isMeshingAnswersForAMeshingScopeOnlyAndOutlivesItsLayer() {
        var handle = RenderFixture.register();
        assertFalse(RenderInterface.isMeshing(), "outside every scope");
        try (var _ = handle.providing()) {
            assertFalse(RenderInterface.isMeshing(), "providing is not meshing");
            try (var _ = handle.meshing(emissive)) {
                assertTrue(RenderInterface.isMeshing());
                try (var _ = handle.providing()) {
                    assertFalse(RenderInterface.isMeshing(), "the innermost scope decides");
                }
                emissive.close();
                assertTrue(RenderInterface.isMeshing(), "a retired layer is still being meshed");
                assertNull(RenderInterface.currentDeclaredLayer());
                assertFalse(RenderInterface.isCurrent(emissive));
                FORGE.set(BlockRenderLayer.SOLID);
                for (var layer : BlockRenderLayer.values()) assertFalse(RenderInterface.isCurrent(layer));
            }
            assertFalse(RenderInterface.isMeshing());
        }
        assertFalse(RenderInterface.isMeshing());
    }

    @Test
    void theInnermostScopeDecides() {
        var handle = RenderFixture.register();
        FORGE.set(BlockRenderLayer.SOLID);
        try (var _ = handle.providing()) {
            try (var _ = handle.meshing(emissive)) {
                assertSame(emissive, RenderInterface.currentDeclaredLayer());
                try (var _ = handle.providing()) {
                    assertFalse(RenderInterface.isCurrent(emissive), "Providing inside meshing: the game's layers again");
                    assertNull(RenderInterface.currentDeclaredLayer());
                    FORGE.set(BlockRenderLayer.SOLID);
                    assertTrue(RenderInterface.isCurrent(BlockRenderLayer.SOLID));
                }
                try (var _ = handle.meshing(plain)) {
                    assertTrue(RenderInterface.isCurrent(plain));
                    assertFalse(RenderInterface.isCurrent(emissive));
                }
                assertTrue(RenderInterface.isCurrent(emissive));
            }
            assertNull(RenderInterface.currentDeclaredLayer());
            assertTrue(RenderInterface.isCurrent(BlockRenderLayer.SOLID));
            assertFalse(RenderInterface.isCurrent(plain));
        }
        assertTrue(RenderInterface.isCurrent(plain));
    }

    @Test
    void aRetiredLayerIsNeverCurrentAndHasNoGameLayer() {
        var handle = RenderFixture.register();
        emissive.close();
        var redeclared = declare(emissive("emissive", "glow", GameLayer.CUTOUT));
        assertNotSame(emissive, redeclared);

        FORGE.set(BlockRenderLayer.CUTOUT);
        assertFalse(RenderInterface.isCurrent(emissive), "Outside every scope");
        assertNull(RenderInterface.gameLayerFor(emissive));
        assertTrue(RenderInterface.isCurrent(redeclared));
        try (var _ = handle.providing()) {
            assertFalse(RenderInterface.isCurrent(emissive), "Providing");
        }
        try (var _ = handle.meshing(emissive)) {
            assertFalse(RenderInterface.isCurrent(emissive), "Its own meshing scope");
            assertFalse(RenderInterface.isCurrent(redeclared));
            assertNull(RenderInterface.currentDeclaredLayer());
            assertFalse(RenderInterface.isCurrent(BlockRenderLayer.CUTOUT), "Meshing a retired layer makes nothing current");
        }
    }

    @Test
    void aScopeOnOneThreadIsInvisibleToAnother() throws Exception {
        var handle = RenderFixture.register();
        var opened = new CountDownLatch(1);
        var checked = new CountDownLatch(1);
        var mesher = new Thread(() -> {
            try (var _ = handle.meshing(emissive)) {
                opened.countDown();
                checked.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        mesher.start();
        opened.await();
        try {
            FORGE.set(BlockRenderLayer.CUTOUT);
            assertTrue(RenderInterface.isCurrent(emissive), "The other thread's scope is not this thread's");
            assertTrue(RenderInterface.isCurrent(BlockRenderLayer.CUTOUT));
            assertNull(RenderInterface.currentDeclaredLayer());
        } finally {
            checked.countDown();
            mesher.join();
        }
    }

    @Test
    void theAnswersHoldOnAnyThread() throws Exception {
        assertTrue(onAnotherThread(() -> {
            FORGE.set(BlockRenderLayer.CUTOUT);
            return RenderInterface.isCurrent(emissive) && RenderInterface.isCurrent(BlockRenderLayer.CUTOUT)
                && RenderInterface.gameLayerFor(emissive) == BlockRenderLayer.CUTOUT;
        }), "Absence answers on a meshing thread follow that thread's Forge layer");
        assertFalse(RenderInterface.isCurrent(emissive), "Another thread's Forge layer is not this thread's");

        var handle = RenderFixture.register();
        assertTrue(onAnotherThread(() -> {
            try (var _ = handle.meshing(emissive)) {
                return RenderInterface.isCurrent(emissive) && !RenderInterface.isCurrent(plain)
                    && RenderInterface.currentDeclaredLayer() == emissive && RenderInterface.gameLayerFor(emissive) == null;
            }
        }), "A meshing scope on a meshing thread");
        assertTrue(onAnotherThread(() -> {
            try (var _ = handle.providing()) {
                FORGE.set(BlockRenderLayer.CUTOUT);
                return !RenderInterface.isCurrent(emissive) && RenderInterface.isCurrent(BlockRenderLayer.CUTOUT);
            }
        }), "A providing scope on a meshing thread");
    }

    @Test
    void queriesAllocateNothingInAnyState() {
        var handle = RenderFixture.register();
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(threads.isThreadAllocatedMemoryEnabled(), "The JVM measures each thread's allocation");
        FORGE.set(BlockRenderLayer.CUTOUT);
        int answers = queryInEveryState(handle, 100_000);
        long before = threads.getCurrentThreadAllocatedBytes();
        answers += queryInEveryState(handle, 500_000);
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        assertTrue(answers > 0);
        // 6 million queries; the two scopes the measurement opens are its only allocations.
        assertTrue(allocated < 1024, "Queries allocated " + allocated + " bytes");
    }

    private int queryInEveryState(ProviderHandle handle, int times) {
        int answers = query(times);
        try (var _ = handle.providing()) {
            answers += query(times);
        }
        try (var _ = handle.meshing(emissive)) {
            answers += query(times);
        }
        return answers;
    }

    private int query(int times) {
        int answers = 0;
        for (int i = 0; i < times; i++) {
            if (RenderInterface.isCurrent(emissive)) answers++;
            if (RenderInterface.isCurrent(BlockRenderLayer.CUTOUT)) answers++;
            if (RenderInterface.gameLayerFor(plain) != null) answers++;
            if (RenderInterface.currentDeclaredLayer() != null) answers++;
        }
        return answers;
    }
}
