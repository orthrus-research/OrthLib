package dev.orthlib.client.render;

import static dev.orthlib.client.render.RenderFixture.admitted;
import static dev.orthlib.client.render.RenderFixture.key;
import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.Admission;
import dev.orthlib.api.render.DeclaredRule;
import dev.orthlib.api.render.InterfaceVersion;
import dev.orthlib.api.render.ProviderInfo;
import dev.orthlib.api.render.RenderCapability;
import dev.orthlib.api.render.RenderProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Connection rules through the client entry: admission, the guard, and who ever calls them. */
class ConnectionRuleTest {

    private RenderFixture fixture;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @BeforeEach
    void setUp() {
        fixture = new RenderFixture();
    }

    @AfterEach
    void cleanUp() {
        fixture.close();
    }

    private static DeclaredRule<ConnectionRule> declare(String path, ConnectionRule rule) {
        return admitted(RenderInterface.declareConnectionRule(key(path), rule));
    }

    // The guard passes its arguments on unread, so most tests need none.
    private static boolean ask(DeclaredRule<ConnectionRule> declared) {
        return declared.rule().joins(null, null, null, null, null, EnumFacing.UP);
    }

    private static ConnectionRule counting(AtomicInteger calls) {
        return (world, pos, state, other, otherState, face) -> {
            calls.incrementAndGet();
            return true;
        };
    }

    @Test
    void theAnswerPassesThroughAndTheProviderSeesTheRule() {
        var handle = RenderFixture.register();
        assertEquals(0, handle.connectionRules().generation());
        var calls = new AtomicInteger();
        var rule = declare("glass", (world, pos, state, other, otherState, face) -> calls.incrementAndGet() == 1);
        var snapshot = handle.connectionRules();
        assertEquals(1, snapshot.generation());
        assertSame(rule, snapshot.get(key("glass")));
        assertTrue(ask(rule));
        assertFalse(ask(rule));
        rule.close();
        assertEquals(2, handle.connectionRules().generation());
        assertNull(handle.connectionRules().get(key("glass")));
        assertFalse(ask(rule), "A closed rule may still be called by builds in progress");
        assertEquals(3, calls.get());
        assertNotSame(rule, declare("glass", counting(calls)));
    }

    @Test
    void theGuardPassesEachArgumentInItsPlace() {
        var pos = new BlockPos(1, 2, 3);
        var other = new BlockPos(4, 5, 6);
        IBlockState state = Blocks.STONE.getDefaultState();
        IBlockState otherState = Blocks.DIRT.getDefaultState();
        var asked = new ArrayList<>();
        var rule = declare("glass", (world, p, s, o, os, face) -> asked.addAll(List.of(p, s, o, os, face)));
        assertTrue(rule.rule().joins(null, pos, state, other, otherState, EnumFacing.WEST));
        assertEquals(List.of(pos, state, other, otherState, EnumFacing.WEST), asked);
    }

    @Test
    void theLimitDuplicatesAndOtherThreadsAreRefused() throws Exception {
        assertEquals(256, RenderInterface.maxConnectionRules());
        var rules = new ArrayList<DeclaredRule<ConnectionRule>>();
        for (int i = 0; i < 256; i++) rules.add(declare("r" + i, counting(new AtomicInteger())));
        assertEquals(new Admission.Exhausted<>(256),
            RenderInterface.declareConnectionRule(key("extra"), counting(new AtomicInteger())));
        assertThrows(IllegalArgumentException.class, () -> declare("r0", counting(new AtomicInteger())));
        assertInstanceOf(IllegalStateException.class, RenderFixture.thrownOnAnotherThread(
            () -> RenderInterface.declareConnectionRule(key("other"), counting(new AtomicInteger()))));
        assertInstanceOf(IllegalStateException.class, RenderFixture.thrownOnAnotherThread(() -> {
            rules.getFirst().close();
            return null;
        }));
        assertTrue(rules.getFirst().isLive());
    }

    @Test
    void rulesAreNamedApartFromKindsAndLayers() {
        RenderFixture.define("same");
        RenderFixture.declare(RenderFixture.plain("same", dev.orthlib.api.render.GameLayer.SOLID));
        assertTrue(declare("same", counting(new AtomicInteger())).isLive());
    }

    @Test
    void aThrowingRuleAnswersFalseIsReportedOnceAcrossThreadsAndStaysLive() throws Exception {
        // One instance, so that no thread spends time building its own before the report.
        var thrown = new IllegalStateException("Unknown variant");
        var rules = new ArrayList<DeclaredRule<ConnectionRule>>();
        // Many fresh rules, since one start seldom collides. All but the first are closed, and may still be called.
        for (int i = 0; i < 2048; i++) {
            rules.add(declare("ores" + i, (world, pos, state, other, otherState, face) -> {
                throw thrown;
            }));
            if (i > 0) rules.getLast().close();
        }
        var answeredTrue = new AtomicInteger();
        var arrived = new AtomicInteger();
        var failure = new AtomicReference<Throwable>();
        var threads = new ArrayList<Thread>();
        for (int i = 0; i < 4; i++) {
            var thread = new Thread(() -> {
                try {
                    int round = 0;
                    for (var rule : rules) {
                        // Spinning releases the threads far closer together than a barrier wakes them.
                        arrived.incrementAndGet();
                        round++;
                        while (arrived.get() < 4 * round && failure.get() == null) Thread.onSpinWait();
                        if (ask(rule)) answeredTrue.incrementAndGet();
                    }
                } catch (Throwable caught) {
                    failure.set(caught);
                }
            });
            thread.start();
            threads.add(thread);
        }
        for (var thread : threads) thread.join();
        assertNull(failure.get());
        assertEquals(0, answeredTrue.get());
        assertEquals(rules.size(), fixture.failures.size(), "One report for each rule");
        assertTrue(fixture.failures.getFirst().contains("test:ores0"), fixture.failures.getFirst());
        assertTrue(rules.getFirst().isLive());
    }

    @Test
    void aFailingReportChangesNothing() {
        fixture.reportsFail = true;
        var rule = declare("ores", (world, pos, state, other, otherState, face) -> {
            throw new IllegalStateException("Unknown variant");
        });
        assertFalse(ask(rule));
    }

    @Test
    void anErrorIsNotCaught() {
        var rule = declare("broken", (world, pos, state, other, otherState, face) -> {
            throw new AssertionError("Fatal");
        });
        assertThrows(AssertionError.class, () -> ask(rule));
        assertTrue(fixture.failures.isEmpty());
    }

    @Test
    void withoutAProviderTheRuleIsAdmittedAndNeverCalled() {
        var calls = new AtomicInteger();
        assertTrue(declare("glass", counting(calls)).isLive());
        assertFalse(RenderInterface.supports(RenderCapability.CONNECTED_TEXTURES));
        RenderInterface.retireInvalid();
        RenderFixture.endWorldPass(0);
        assertEquals(0, calls.get());
    }

    @Test
    void aProviderBuiltAgainst11IsStillAdmittedAndCallsNoRule() {
        var info = new ProviderInfo("Older renderer", new InterfaceVersion(1, 1),
            Set.copyOf(RenderFixture.CAPABILITIES));
        RenderProvider older = () -> info;
        var handle = RenderInterface.registerProvider(older);
        var calls = new AtomicInteger();
        assertTrue(declare("glass", counting(calls)).isLive());
        var layer = RenderFixture.declare(RenderFixture.plain("lamps", dev.orthlib.api.render.GameLayer.CUTOUT));
        assertEquals(List.of(layer), handle.snapshot().layers());
        assertTrue(RenderInterface.supports(RenderCapability.DECLARED_LAYERS));
        assertFalse(RenderInterface.supports(RenderCapability.CONNECTED_TEXTURES));
        RenderInterface.retireInvalid();
        RenderFixture.endWorldPass(0);
        assertEquals(0, calls.get());
    }

    @Test
    void theProviderReadsWhileRulesAreDeclared() throws Exception {
        var handle = RenderFixture.register();
        var done = new AtomicBoolean();
        var failure = new AtomicReference<Throwable>();
        var reader = new Thread(() -> {
            try {
                while (!done.get()) {
                    for (var rule : handle.connectionRules().rules()) assertTrue(ask(rule));
                }
            } catch (Throwable thrown) {
                failure.set(thrown);
            }
        });
        reader.start();
        for (int i = 0; i < 256; i++) declare("r" + i, counting(new AtomicInteger()));
        done.set(true);
        reader.join();
        assertNull(failure.get());
    }
}
