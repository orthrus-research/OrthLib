package dev.orthlib.client.render;

import static dev.orthlib.client.render.RenderFixture.ALPHA_QUADS;
import static dev.orthlib.client.render.RenderFixture.OPAQUE_QUADS;
import static dev.orthlib.client.render.RenderFixture.define;
import static dev.orthlib.client.render.RenderFixture.endWorldPass;
import static dev.orthlib.client.render.RenderFixture.quad;
import static dev.orthlib.client.render.RenderFixture.thrownOnAnotherThread;
import static dev.orthlib.client.render.RenderFixture.world;
import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.Blend;
import dev.orthlib.api.render.BloomKind;
import dev.orthlib.api.render.Contribution;
import dev.orthlib.api.render.ContributionShape;
import dev.orthlib.api.render.Primitive;
import dev.orthlib.api.render.VertexLayout;
import dev.orthlib.client.render.RenderFixture.FakeDrawing;
import dev.orthlib.client.render.RenderFixture.TestSource;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

/**
 * OrthLib's drawing of the contributions at the end of each world pass the provider has not marked, through a
 * recorded fake of the game's drawing: which frames it draws, which contributions, in which state, and what a
 * source's failure does.
 */
class AbsenceDrawingTest {

    private RenderFixture fixture;
    private FakeDrawing game;
    private World client;
    private BloomKind glow;

    @BeforeEach
    void setUp() {
        fixture = new RenderFixture();
        game = fixture.drawing;
        client = world(true);
        game.world = client;
        glow = define("glow");
    }

    @AfterEach
    void cleanUp() {
        fixture.close();
    }

    private Contribution<EmissiveSource> contribute(ContributionShape shape, TestSource source) {
        return RenderFixture.contribute(shape, glow, source);
    }

    /** A source in {@code world} that writes one untextured quad. */
    private static TestSource quadIn(@Nullable World world) {
        var source = new TestSource(world);
        source.vertices = buffer -> quad(buffer, false);
        return source;
    }

    @Test
    void withNoProviderEveryLiveContributionIsDrawnPlainly() {
        var ring = quadIn(client);
        var particle = quadIn(null);
        contribute(OPAQUE_QUADS, ring);
        contribute(ALPHA_QUADS, particle);

        endWorldPass(0.625f);
        assertEquals(List.of(4, 4), game.drawn, "Both are drawn, each with its four vertices");
        assertSame(game.buffer, ring.written, "Into the game's buffer");
        assertEquals(1, game.restored, "What the drawing set is put back once, after the pass");
        FrameView view = ring.writtenView;
        assertNotNull(view);
        assertEquals(0.625f, view.partialTicks(), "The frame is the game's at the event's partial tick");
        assertEquals(List.of(FakeDrawing.CAMERA_X, FakeDrawing.CAMERA_Y, FakeDrawing.CAMERA_Z),
            List.of(view.cameraX(), view.cameraY(), view.cameraZ()));
        assertSame(client, view.world());
        assertSame(game.viewer, view.viewer());
        assertTrue(fixture.failures.isEmpty());

        endWorldPass(0.5f);
        assertEquals(List.of(4, 4, 4, 4), game.drawn, "And again in every frame");
    }

    @Test
    void aRegisteredProviderThatDoesNotMarkAFrameLeavesItToOrthLib() {
        RenderFixture.register();
        contribute(OPAQUE_QUADS, quadIn(client));
        endWorldPass(0.5f);
        assertEquals(List.of(4), game.drawn, "For instance a frame of a world the provider's terrain does not draw");
    }

    @Test
    void aMarkedFrameIsTheProvidersAndTheMarkClearsForTheNext() {
        var handle = RenderFixture.register();
        var ring = quadIn(client);
        contribute(OPAQUE_QUADS, ring);

        handle.drawingContributions();
        handle.drawingContributions();
        endWorldPass(0.5f);
        assertEquals(0, ring.shouldDrawCalls.get() + ring.writeCalls.get(), "The provider draws this frame");
        assertTrue(game.begun.isEmpty());
        assertEquals(0, game.restored, "Nothing was set, so nothing is put back");

        endWorldPass(0.5f);
        assertEquals(List.of(4), game.drawn, "Marking twice is marking once: the next frame is OrthLib's again");

        handle.drawingContributions();
        endWorldPass(0.5f);
        endWorldPass(0.5f);
        assertEquals(2, ring.writeCalls.get(), "Each frame decides afresh");
    }

    @Test
    void theMarkClearsInAFrameWithNothingToDraw() {
        var handle = RenderFixture.register();
        handle.drawingContributions();
        endWorldPass(0.5f);
        contribute(OPAQUE_QUADS, quadIn(client));
        endWorldPass(0.5f);
        assertEquals(List.of(4), game.drawn);
    }

    @Test
    void markingIsRefusedOffTheClientThreadAndChangesNothing() throws Exception {
        var handle = RenderFixture.register();
        contribute(OPAQUE_QUADS, quadIn(client));
        assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(() -> {
            handle.drawingContributions();
            return null;
        }));
        endWorldPass(0.5f);
        assertEquals(List.of(4), game.drawn);
    }

    @Test
    void aPassEndingOffTheClientThreadDrawsNothing() throws Exception {
        var ring = quadIn(client);
        contribute(OPAQUE_QUADS, ring);
        assertNull(thrownOnAnotherThread(() -> {
            endWorldPass(0.5f);
            return null;
        }));
        assertEquals(0, ring.shouldDrawCalls.get());
        assertTrue(game.begun.isEmpty());
    }

    @Test
    void onlyContributionsOfTheClientWorldOrOfNoWorldAreDrawn() {
        var here = quadIn(client);
        var elsewhere = quadIn(world(true));
        var anywhere = quadIn(null);
        contribute(OPAQUE_QUADS, here);
        contribute(OPAQUE_QUADS, elsewhere);
        contribute(OPAQUE_QUADS, anywhere);

        endWorldPass(0.5f);
        assertEquals(0, elsewhere.shouldDrawCalls.get(), "Another world's contribution is not asked");
        assertEquals(1, here.writeCalls.get());
        assertEquals(1, anywhere.writeCalls.get());
        assertEquals(List.of(4, 4), game.drawn);
    }

    @Test
    void aSourceThatShouldNotDrawIsNeitherBegunNorWritten() {
        var ring = quadIn(client);
        ring.draw = false;
        contribute(OPAQUE_QUADS, ring);
        endWorldPass(0.5f);
        assertEquals(1, ring.shouldDrawCalls.get());
        assertEquals(0, ring.writeCalls.get());
        assertTrue(game.begun.isEmpty(), "No state is set for a contribution that is not drawn");
        assertEquals(0, game.restored);
    }

    @Test
    void withNoClientWorldOrViewEntityNothingIsDrawn() {
        var anywhere = quadIn(null);
        contribute(OPAQUE_QUADS, anywhere);
        game.world = null;
        endWorldPass(0.5f);
        assertEquals(0, anywhere.shouldDrawCalls.get());
        assertTrue(game.begun.isEmpty());
    }

    @Test
    void aContributionRetiredDuringThePassIsNotDrawn() {
        var later = new AtomicReference<@Nullable Contribution<EmissiveSource>>();
        var closer = new TestSource(client);
        closer.vertices = buffer -> {
            Contribution<EmissiveSource> next = later.get();
            if (next != null) next.close();
        };
        var retiredSource = quadIn(client);
        contribute(OPAQUE_QUADS, closer);
        later.set(contribute(OPAQUE_QUADS, retiredSource));

        endWorldPass(0.5f);
        assertEquals(1, closer.writeCalls.get());
        assertEquals(0, retiredSource.shouldDrawCalls.get(), "A source may close a lease; a retired one is skipped");
        assertEquals(List.of(0), game.drawn);
    }

    @Test
    void aThrowingWriteIsDiscardedReportedOnceAndRetiresOnlyThatContribution() {
        var broken = quadIn(client);
        broken.failWrite = new IllegalStateException("Broken beam");
        var healthy = quadIn(client);
        var failing = contribute(OPAQUE_QUADS, broken);
        var working = contribute(OPAQUE_QUADS, healthy);

        endWorldPass(0.5f);
        assertFalse(failing.isLive());
        assertTrue(working.isLive());
        assertEquals(1, game.discarded, "The vertices it wrote before throwing are not drawn");
        assertEquals(List.of(4), game.drawn);
        assertEquals(1, fixture.failures.size());
        assertTrue(fixture.failures.getFirst().contains("write()"), fixture.failures.getFirst());

        endWorldPass(0.5f);
        assertEquals(1, broken.writeCalls.get(), "A retired contribution's source is not called again");
        assertEquals(1, fixture.failures.size(), "Reported once");
        assertEquals(List.of(4, 4), game.drawn);
        assertEquals(List.of(working), fixture.snapshot().contributions());
    }

    @Test
    void throwingWorldAndShouldDrawAreReportedOnceAndRetireBeforeAnythingIsBegun() {
        var worldFails = quadIn(client);
        worldFails.failWorld = new NullPointerException("No world");
        var drawFails = quadIn(client);
        drawFails.failShouldDraw = new IllegalArgumentException("No camera");
        var first = contribute(OPAQUE_QUADS, worldFails);
        var second = contribute(ALPHA_QUADS, drawFails);

        endWorldPass(0.5f);
        endWorldPass(0.5f);
        assertFalse(first.isLive() || second.isLive());
        assertTrue(game.begun.isEmpty());
        assertEquals(1, drawFails.shouldDrawCalls.get());
        assertEquals(0, worldFails.writeCalls.get() + drawFails.writeCalls.get());
        assertEquals(2, fixture.failures.size());
        assertTrue(fixture.failures.get(0).contains("world()"), fixture.failures.get(0));
        assertTrue(fixture.failures.get(1).contains("shouldDraw()"), fixture.failures.get(1));
    }

    @Test
    void aSourceThatFinishesTheBufferItselfIsReportedOnceAndRetired() {
        var rogue = new TestSource(client);
        rogue.vertices = buffer -> {
            quad(buffer, false);
            buffer.finishDrawing();
        };
        var finishing = contribute(OPAQUE_QUADS, rogue);
        var working = contribute(OPAQUE_QUADS, quadIn(client));

        endWorldPass(0.5f);
        assertFalse(finishing.isLive());
        assertTrue(working.isLive());
        assertEquals(1, fixture.failures.size());
        assertTrue(fixture.failures.getFirst().contains("could not be drawn"), fixture.failures.getFirst());
        assertEquals(List.of(4), game.drawn, "The next contribution is begun in a free buffer");
    }

    @Test
    void aThrowingWriteThatFinishedTheBufferIsReportedOnce() {
        var rogue = new TestSource(client);
        rogue.vertices = BufferBuilder::finishDrawing;
        rogue.failWrite = new IllegalStateException("Broken beam");
        var failing = contribute(OPAQUE_QUADS, rogue);
        endWorldPass(0.5f);
        assertFalse(failing.isLive());
        assertEquals(1, fixture.failures.size(), fixture.failures.toString());
        assertTrue(fixture.failures.getFirst().contains("write()"), fixture.failures.getFirst());
    }

    @Test
    void anErrorPropagatesWithTheBufferDiscardedAndTheStatePutBack() {
        var fatal = quadIn(client);
        fatal.failWrite = new AssertionError("Fatal");
        var contribution = contribute(OPAQUE_QUADS, fatal);

        assertThrows(AssertionError.class, () -> endWorldPass(0.5f));
        assertTrue(contribution.isLive(), "Errors keep their meaning and are not turned into retirement");
        assertTrue(fixture.failures.isEmpty());
        assertEquals(1, game.discarded);
        assertEquals(1, game.restored);

        fatal.failWrite = null;
        endWorldPass(0.5f);
        assertEquals(List.of(4), game.drawn, "The game's buffer is free for the next frame");
    }

    @Test
    void eachLayoutPrimitiveAndBlendReachesTheGameAsStated() {
        for (var layout : VertexLayout.values()) {
            for (var primitive : Primitive.values()) {
                for (var blend : Blend.values()) {
                    var source = new TestSource(null);
                    source.vertices = buffer -> quad(buffer, layout == VertexLayout.POSITION_TEXTURE_COLOR);
                    contribute(new ContributionShape(layout, primitive, blend), source);
                }
            }
        }

        endWorldPass(0.5f);
        assertTrue(fixture.failures.isEmpty(), fixture.failures.toString());
        assertEquals(12, game.drawn.size(), "Each wrote its vertices in its layout's format");
        int index = 0;
        for (var layout : VertexLayout.values()) {
            for (var primitive : Primitive.values()) {
                for (var blend : Blend.values()) {
                    var state = game.begun.get(index++);
                    String shape = layout + " " + primitive + " " + blend;
                    assertEquals(primitive == Primitive.QUADS ? GL11.GL_QUADS : GL11.GL_TRIANGLES, state.mode(), shape);
                    assertSame(layout == VertexLayout.POSITION_COLOR ? DefaultVertexFormats.POSITION_COLOR
                        : DefaultVertexFormats.POSITION_TEX_COLOR, state.format(), shape);
                    assertEquals(layout == VertexLayout.POSITION_TEXTURE_COLOR, state.textured(),
                        shape + ": the blocks atlas only with texture coordinates, untextured otherwise");
                    switch (blend) {
                        case OPAQUE -> {
                            assertFalse(state.blend(), shape);
                            assertTrue(state.depthWrites(), shape);
                        }
                        case ALPHA -> {
                            assertTrue(state.blend(), shape);
                            assertEquals(GL11.GL_SRC_ALPHA, state.sourceFactor(), shape);
                            assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, state.destinationFactor(), shape);
                            assertFalse(state.depthWrites(), shape);
                        }
                        case ADDITIVE -> {
                            assertTrue(state.blend(), shape);
                            assertEquals(GL11.GL_SRC_ALPHA, state.sourceFactor(), shape);
                            assertEquals(GL11.GL_ONE, state.destinationFactor(), shape);
                            assertFalse(state.depthWrites(), shape);
                        }
                    }
                }
            }
        }
        assertEquals(1, game.restored);
    }
}
