package dev.orthlib.client.render;

import static dev.orthlib.client.render.RenderFixture.ALPHA_QUADS;
import static dev.orthlib.client.render.RenderFixture.OPAQUE_QUADS;
import static dev.orthlib.client.render.RenderFixture.contribute;
import static dev.orthlib.client.render.RenderFixture.define;
import static dev.orthlib.client.render.RenderFixture.world;
import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.BloomKind;
import dev.orthlib.client.render.RenderFixture.TestSource;
import java.util.List;
import net.minecraft.world.World;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** OrthLib's client tick and client world unload, driven through the event handlers with fake worlds and ticks. */
class RetirementTest {

    private RenderFixture fixture;
    private BloomKind main;
    private BloomKind heat;

    @BeforeEach
    void setUp() {
        fixture = new RenderFixture();
        main = define("main");
        heat = define("heat");
    }

    @AfterEach
    void cleanUp() {
        fixture.close();
    }

    private static void tick(TickEvent.Phase phase) {
        ContributionRetirement.clientTick(new TickEvent.ClientTickEvent(phase));
    }

    private static void unload(World world) {
        ContributionRetirement.worldUnload(new WorldEvent.Unload(world));
    }

    @Test
    void aContributionIsRetiredAtTheClientTickAfterItsSourceIsNoLongerValid() {
        var ring = new TestSource(world(true));
        var reactor = contribute(OPAQUE_QUADS, main, ring);
        tick(TickEvent.Phase.END);
        assertTrue(reactor.isLive());

        ring.valid = false;
        tick(TickEvent.Phase.START);
        assertTrue(reactor.isLive(), "Retirement runs at the end of the tick");
        assertEquals(1, ring.validCalls.get());

        tick(TickEvent.Phase.END);
        assertFalse(reactor.isLive());
        assertTrue(fixture.snapshot().contributions().isEmpty());
        assertTrue(fixture.failures.isEmpty(), "An invalid source is ordinary, not a failure");

        tick(TickEvent.Phase.END);
        assertEquals(2, ring.validCalls.get(), "A retired contribution's source is not asked again");
    }

    @Test
    void aThrowingValidityTestIsReportedOnceAndRetiresOnlyThatContribution() {
        var broken = new TestSource(world(true));
        broken.failValid = new IllegalStateException("Particle state lost");
        var particle = contribute(ALPHA_QUADS, heat, broken);
        var healthy = contribute(OPAQUE_QUADS, main, new TestSource(world(true)));

        tick(TickEvent.Phase.END);
        tick(TickEvent.Phase.END);
        assertFalse(particle.isLive());
        assertTrue(healthy.isLive());
        assertEquals(1, broken.validCalls.get());
        assertEquals(1, fixture.failures.size());
        assertTrue(fixture.failures.getFirst().contains("valid()"), fixture.failures.getFirst());
    }

    @Test
    void aClientWorldsUnloadRetiresTheContributionsBoundToIt() {
        World leaving = world(true);
        World staying = world(true);
        var bound = contribute(OPAQUE_QUADS, main, new TestSource(leaving));
        var secondBound = contribute(ALPHA_QUADS, heat, new TestSource(leaving));
        var other = contribute(OPAQUE_QUADS, main, new TestSource(staying));
        var unbound = contribute(OPAQUE_QUADS, main, new TestSource(null));

        unload(leaving);
        assertFalse(bound.isLive() || secondBound.isLive());
        assertEquals(List.of(other, unbound), fixture.snapshot().contributions());
        assertTrue(fixture.failures.isEmpty());
    }

    @Test
    void aServerWorldsUnloadRetiresNothing() {
        World server = world(false);
        var contribution = contribute(OPAQUE_QUADS, main, new TestSource(server));
        unload(server);
        assertTrue(contribution.isLive());
    }

    @Test
    void anUnloadOffTheClientThreadRetiresNothing() throws Exception {
        World leaving = world(true);
        var contribution = contribute(OPAQUE_QUADS, main, new TestSource(leaving));
        assertNull(RenderFixture.thrownOnAnotherThread(() -> {
            unload(leaving);
            return null;
        }));
        assertTrue(contribution.isLive());
    }

    @Test
    void aThrowingWorldAtUnloadIsReportedOnceAndRetiresOnlyThatContribution() {
        World leaving = world(true);
        var broken = new TestSource(leaving);
        broken.failWorld = new IllegalStateException("Detached");
        var failing = contribute(OPAQUE_QUADS, main, broken);
        var other = contribute(OPAQUE_QUADS, main, new TestSource(world(true)));

        unload(leaving);
        unload(leaving);
        assertFalse(failing.isLive());
        assertTrue(other.isLive());
        assertEquals(1, fixture.failures.size());
        assertTrue(fixture.failures.getFirst().contains("world()"), fixture.failures.getFirst());
    }

    @Test
    void retirementHappensWithAProviderAsWithout() {
        RenderFixture.register();
        World leaving = world(true);
        var invalid = new TestSource(world(true));
        var byTick = contribute(OPAQUE_QUADS, main, invalid);
        var byUnload = contribute(OPAQUE_QUADS, main, new TestSource(leaving));
        var byLease = contribute(OPAQUE_QUADS, main, new TestSource(null));
        invalid.valid = false;
        tick(TickEvent.Phase.END);
        unload(leaving);
        byLease.close();
        assertFalse(byTick.isLive() || byUnload.isLive() || byLease.isLive());
        assertTrue(fixture.snapshot().contributions().isEmpty());
    }

    @Test
    void withNoProviderAContributionIsDrawnUntilItIsRetired() {
        var source = new TestSource(fixture.drawing.world);
        var contribution = contribute(OPAQUE_QUADS, main, source);
        for (int i = 0; i < 3; i++) {
            tick(TickEvent.Phase.END);
            RenderFixture.endWorldPass(0.5f);
        }
        assertEquals(3, source.writeCalls.get(), "OrthLib draws it plainly in every frame");
        source.valid = false;
        tick(TickEvent.Phase.END);
        assertFalse(contribution.isLive());
        RenderFixture.endWorldPass(0.5f);
        assertEquals(3, source.writeCalls.get(), "A retired contribution is not drawn again");
    }

    @Test
    void aKindIsRetiredOnceItsContributionsAre() {
        var source = new TestSource(world(true));
        contribute(ALPHA_QUADS, heat, source);
        assertThrows(IllegalStateException.class, heat::close);
        source.valid = false;
        tick(TickEvent.Phase.END);
        heat.close();
        assertEquals(List.of(main), fixture.snapshot().kinds());
    }
}
