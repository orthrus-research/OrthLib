package dev.orthlib.client.render;

import static dev.orthlib.client.render.RenderFixture.ALPHA_QUADS;
import static dev.orthlib.client.render.RenderFixture.CAPABILITIES;
import static dev.orthlib.client.render.RenderFixture.FORGE;
import static dev.orthlib.client.render.RenderFixture.OPAQUE_QUADS;
import static dev.orthlib.client.render.RenderFixture.admitted;
import static dev.orthlib.client.render.RenderFixture.contribute;
import static dev.orthlib.client.render.RenderFixture.key;
import static dev.orthlib.client.render.RenderFixture.world;
import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.Admission;
import dev.orthlib.api.render.BloomKindDefinition;
import dev.orthlib.api.render.GameLayer;
import dev.orthlib.api.render.LayerDefinition;
import dev.orthlib.api.render.LayerRole;
import dev.orthlib.client.render.RenderFixture.TestSource;
import java.util.List;
import java.util.Optional;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.world.World;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The consumer's whole workflow with no provider installed: everything is admitted and answered with the same result
 * types, the game meshes the emissive layer in its cutout fallback, OrthLib draws the contributions plainly, and
 * nothing glows.
 */
class AbsenceTest {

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
    void theConsumersWorkflowRunsUnchangedWithNoProvider() {
        var main = admitted(RenderInterface.defineBloomKind(new BloomKindDefinition(key("main"), 1.5f, 0.1f, 0.1f, 0.9f, 1)));
        admitted(RenderInterface.defineBloomKind(new BloomKindDefinition(key("fusion"), 2, 0, 0.2f, 1, 1.5f)));
        var heat = admitted(RenderInterface.defineBloomKind(new BloomKindDefinition(key("heat"), 1, 0.05f, 0, 0.8f, 0.5f)));
        var bloom = admitted(RenderInterface.declareLayer(
            new LayerDefinition(key("bloom"), LayerRole.EMISSIVE, GameLayer.CUTOUT, key("main")), state -> true));

        FORGE.set(BlockRenderLayer.CUTOUT);
        assertTrue(RenderInterface.isCurrent(bloom), "Emissive quads are emitted while the game meshes cutout");
        assertTrue(RenderInterface.isCurrent(BlockRenderLayer.CUTOUT), "And so are the block's other cutout quads");
        assertEquals(BlockRenderLayer.CUTOUT, RenderInterface.gameLayerFor(bloom), "canRenderInLayer answers cutout");
        FORGE.set(BlockRenderLayer.SOLID);
        assertFalse(RenderInterface.isCurrent(bloom));
        assertNull(RenderInterface.currentDeclaredLayer());

        for (var capability : CAPABILITIES) assertFalse(RenderInterface.supports(capability), "Nothing glows");
        assertEquals(Optional.empty(), RenderInterface.provider());

        World client = world(true);
        fixture.drawing.world = client;
        var ringSource = new TestSource(client);
        var particleSource = new TestSource(client);
        var ring = contribute(OPAQUE_QUADS, main, ringSource);
        var particle = contribute(ALPHA_QUADS, heat, particleSource);
        assertTrue(ring.isLive() && particle.isLive(), "Contributions are accepted");

        RenderFixture.endWorldPass(0.5f);
        assertEquals(1, ringSource.writeCalls.get(), "The reactor ring is drawn");
        assertEquals(1, particleSource.writeCalls.get(), "And so are the heat particles");
        assertEquals(List.of(false, true), fixture.drawing.begun.stream().map(PlainState::blend).toList(),
            "The ring opaque, the particles blended, both plainly: nothing glows");

        particleSource.valid = false;
        ContributionRetirement.clientTick(new TickEvent.ClientTickEvent(TickEvent.Phase.END));
        assertFalse(particle.isLive(), "Retirement happens without a provider");
        ContributionRetirement.worldUnload(new WorldEvent.Unload(client));
        assertFalse(ring.isLive());
        RenderFixture.endWorldPass(0.5f);
        assertEquals(2, ringSource.writeCalls.get() + particleSource.writeCalls.get(),
            "A retired contribution is not drawn again");
    }

    @Test
    void aFullInterfaceAnswersWithItsLimit() {
        var heat = admitted(RenderInterface.defineBloomKind(new BloomKindDefinition(key("heat"), 1, 0, 0, 1, 1)));
        for (int i = 0; i < RenderInterface.maxContributions(); i++) contribute(ALPHA_QUADS, heat, new TestSource(null));
        var before = fixture.snapshot();
        assertEquals(new Admission.Exhausted<>(4096), RenderInterface.contribute(ALPHA_QUADS, heat, new TestSource(null)));
        assertSame(before, fixture.snapshot(), "A full interface changes nothing");
    }
}
