package dev.orthlib.client.render;

import static dev.orthlib.client.render.RenderFixture.FORGE;
import static dev.orthlib.client.render.RenderFixture.declare;
import static dev.orthlib.client.render.RenderFixture.plain;
import static dev.orthlib.client.render.RenderFixture.thrownOnAnotherThread;
import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.api.render.GameLayer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Provider scopes: per thread, nested, closed in reverse order on their own thread. */
class ProviderScopeTest {

    private RenderFixture fixture;
    private ProviderHandle handle;
    private DeclaredLayer<IBlockState> outer;
    private DeclaredLayer<IBlockState> inner;

    @BeforeEach
    void setUp() {
        fixture = new RenderFixture();
        handle = RenderFixture.register();
        outer = declare(plain("outer", GameLayer.SOLID));
        inner = declare(plain("inner", GameLayer.CUTOUT));
        FORGE.set(BlockRenderLayer.SOLID);
    }

    @AfterEach
    void cleanUp() {
        try {
            assertOutsideEveryScope();
        } finally {
            fixture.close();
        }
    }

    private void assertOutsideEveryScope() {
        assertNull(ProviderScope.innermost());
        assertEquals(BlockRenderLayer.SOLID, FORGE.get(), "Forge's layer is as it was");
        assertTrue(RenderInterface.isCurrent(outer), "The absence answers again");
    }

    @Test
    void aScopeRestoresTheThreadsStateOnNormalExit() {
        try (var _ = handle.meshing(outer)) {
            assertTrue(RenderInterface.isCurrent(outer));
            assertNull(FORGE.get());
        }
        try (var _ = handle.providing()) {
            assertFalse(RenderInterface.isCurrent(outer));
        }
    }

    @Test
    void aScopeRestoresTheThreadsStateOnExceptionalExit() {
        var failure = assertThrows(IllegalStateException.class, () -> {
            try (var _ = handle.providing()) {
                try (var _ = handle.meshing(inner)) {
                    throw new IllegalStateException("A block's model failed");
                }
            }
        });
        assertEquals("A block's model failed", failure.getMessage());
    }

    @Test
    void nestedMeshingScopesRestoreForgesLayerInTurn() {
        try (var _ = handle.meshing(outer)) {
            FORGE.set(BlockRenderLayer.CUTOUT_MIPPED);
            try (var _ = handle.meshing(inner)) {
                assertNull(FORGE.get());
                assertSame(inner, RenderInterface.currentDeclaredLayer());
            }
            assertEquals(BlockRenderLayer.CUTOUT_MIPPED, FORGE.get(), "The inner scope restores what it found");
            assertSame(outer, RenderInterface.currentDeclaredLayer());
        }
    }

    @Test
    void closingAScopeTwiceDoesNothing() {
        try (var _ = handle.providing()) {
            var nested = handle.meshing(inner);
            nested.close();
            nested.close();
            assertFalse(RenderInterface.isCurrent(inner), "The second close leaves the providing scope open");
            assertNotNull(ProviderScope.innermost());
        }
    }

    @Test
    void closingOutOfOrderIsRefusedAndChangesNothing() {
        var providing = handle.providing();
        var meshing = handle.meshing(inner);
        try {
            assertThrows(IllegalStateException.class, providing::close);
            assertSame(inner, RenderInterface.currentDeclaredLayer(), "The meshing scope is still the innermost");
            assertNull(FORGE.get());
        } finally {
            meshing.close();
            providing.close();
        }
    }

    @Test
    void closingOnAnotherThreadIsRefusedAndChangesNothing() throws Exception {
        var scope = handle.meshing(outer);
        try {
            assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(() -> {
                scope.close();
                return null;
            }));
            assertSame(outer, RenderInterface.currentDeclaredLayer(), "The scope is still open on its own thread");
        } finally {
            scope.close();
        }
    }

    @Test
    void aMeshingScopeIsOpenedForALayer() {
        assertThrows(NullPointerException.class, () -> handle.meshing(null));
    }
}
