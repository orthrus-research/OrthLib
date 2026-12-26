package dev.orthlib.client.render;

import static dev.orthlib.client.render.RenderFixture.OPAQUE_QUADS;
import static dev.orthlib.client.render.RenderFixture.define;
import static dev.orthlib.client.render.RenderFixture.thrownOnAnotherThread;
import static dev.orthlib.client.render.RenderFixture.viewer;
import static dev.orthlib.client.render.RenderFixture.world;
import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.BloomKind;
import dev.orthlib.api.render.Contribution;
import dev.orthlib.client.render.RenderFixture.TestSource;
import java.util.List;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.world.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The provider's boundary around a source: what it calls, and what a source's exception does. */
class ContributionWriteTest {

    private RenderFixture fixture;
    private ProviderHandle handle;
    private BloomKind glow;
    private World world;
    private FrameView view;
    private BufferBuilder buffer;

    @BeforeEach
    void setUp() {
        fixture = new RenderFixture();
        handle = RenderFixture.register();
        glow = define("glow");
        world = world(true);
        view = new FrameView(0.5f, 10, 64, -3, viewer(), world);
        buffer = new BufferBuilder(64);
    }

    @AfterEach
    void cleanUp() {
        fixture.close();
    }

    private Contribution<EmissiveSource> contribute(TestSource source) {
        return RenderFixture.contribute(OPAQUE_QUADS, glow, source);
    }

    @Test
    void aSourceThatShouldDrawWritesIntoTheProvidersBuffer() {
        var source = new TestSource(world);
        assertTrue(handle.writeContribution(contribute(source), buffer, view));
        assertEquals(1, source.shouldDrawCalls.get());
        assertEquals(1, source.writeCalls.get());
        assertSame(buffer, source.written);
        assertSame(view, source.writtenView);
    }

    @Test
    void aSourceThatShouldNotDrawIsNotAskedToWrite() {
        var source = new TestSource(world);
        source.draw = false;
        assertFalse(handle.writeContribution(contribute(source), buffer, view));
        assertEquals(1, source.shouldDrawCalls.get());
        assertEquals(0, source.writeCalls.get());
    }

    @Test
    void aSourceIsDrawnOnlyInItsWorldAndOneWithNoWorldInAny() {
        var elsewhere = new TestSource(world(true));
        var anywhere = new TestSource(null);
        assertFalse(handle.writeContribution(contribute(elsewhere), buffer, view));
        assertEquals(0, elsewhere.shouldDrawCalls.get());
        assertTrue(handle.writeContribution(contribute(anywhere), buffer, view));
    }

    @Test
    void aRetiredContributionIsNotDrawn() {
        var source = new TestSource(world);
        var contribution = contribute(source);
        contribution.close();
        assertFalse(handle.writeContribution(contribution, buffer, view));
        assertEquals(0, source.shouldDrawCalls.get());
    }

    @Test
    void aWriteFailureIsReportedOnceAndRetiresOnlyThatContribution() {
        var failing = new TestSource(world);
        failing.failWrite = new IllegalStateException("Broken beam");
        var healthy = new TestSource(world);
        var broken = contribute(failing);
        var working = contribute(healthy);

        assertFalse(handle.writeContribution(broken, buffer, view));
        assertFalse(broken.isLive());
        assertEquals(1, fixture.failures.size());
        assertTrue(fixture.failures.getFirst().contains("write()"), fixture.failures.getFirst());

        assertFalse(handle.writeContribution(broken, buffer, view), "A retired contribution's source is not called again");
        assertEquals(1, failing.writeCalls.get());
        assertEquals(1, fixture.failures.size(), "Reported once");

        assertTrue(handle.writeContribution(working, buffer, view));
        assertTrue(working.isLive());
        assertEquals(List.of(working), fixture.snapshot().contributions());
    }

    @Test
    void shouldDrawAndWorldFailuresAreCaughtTheSameWay() {
        var drawFails = new TestSource(world);
        drawFails.failShouldDraw = new IllegalArgumentException("No camera");
        var worldFails = new TestSource(world);
        worldFails.failWorld = new NullPointerException("No world");
        var first = contribute(drawFails);
        var second = contribute(worldFails);

        assertFalse(handle.writeContribution(first, buffer, view));
        assertFalse(handle.writeContribution(second, buffer, view));
        assertFalse(first.isLive() || second.isLive());
        assertEquals(0, drawFails.writeCalls.get() + worldFails.writeCalls.get());
        assertEquals(2, fixture.failures.size());
        assertTrue(fixture.failures.get(0).contains("shouldDraw()"), fixture.failures.get(0));
        assertTrue(fixture.failures.get(1).contains("world()"), fixture.failures.get(1));
    }

    @Test
    void aFailingReportStillRetires() {
        fixture.reportsFail = true;
        var source = new TestSource(world);
        source.failWrite = new IllegalStateException("Broken beam");
        var contribution = contribute(source);
        assertFalse(handle.writeContribution(contribution, buffer, view));
        assertFalse(contribution.isLive());
    }

    @Test
    void anErrorIsNotCaught() {
        var source = new TestSource(world);
        source.failWrite = new AssertionError("Fatal");
        var contribution = contribute(source);
        assertThrows(AssertionError.class, () -> handle.writeContribution(contribution, buffer, view));
        assertTrue(contribution.isLive(), "Errors keep their meaning and are not turned into retirement");
        assertTrue(fixture.failures.isEmpty());
    }

    @Test
    void drawingOffTheClientThreadIsRefusedBeforeTheSourceIsCalled() throws Exception {
        var source = new TestSource(world);
        var contribution = contribute(source);
        assertInstanceOf(IllegalStateException.class,
            thrownOnAnotherThread(() -> handle.writeContribution(contribution, buffer, view)));
        assertEquals(0, source.shouldDrawCalls.get());
        assertTrue(contribution.isLive());
    }

    @Test
    void theArgumentsAreRequired() {
        var contribution = contribute(new TestSource(world));
        assertThrows(NullPointerException.class, () -> handle.writeContribution(null, buffer, view));
        assertThrows(NullPointerException.class, () -> handle.writeContribution(contribution, null, view));
        assertThrows(NullPointerException.class, () -> handle.writeContribution(contribution, buffer, null));
    }

    @Test
    void aFrameViewIsFiniteAndNamesItsViewerAndWorld() {
        var entity = view.viewer();
        assertThrows(IllegalArgumentException.class, () -> new FrameView(Float.NaN, 0, 0, 0, entity, world));
        assertThrows(IllegalArgumentException.class, () -> new FrameView(0, Double.POSITIVE_INFINITY, 0, 0, entity, world));
        assertThrows(IllegalArgumentException.class, () -> new FrameView(0, 0, Double.NaN, 0, entity, world));
        assertThrows(IllegalArgumentException.class, () -> new FrameView(0, 0, 0, Double.NEGATIVE_INFINITY, entity, world));
        assertThrows(NullPointerException.class, () -> new FrameView(0, 0, 0, 0, null, world));
        assertThrows(NullPointerException.class, () -> new FrameView(0, 0, 0, 0, entity, null));
    }
}
