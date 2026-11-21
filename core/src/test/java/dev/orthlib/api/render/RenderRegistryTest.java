package dev.orthlib.api.render;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class RenderRegistryTest {

    private static final ContributionShape QUADS = new ContributionShape(VertexLayout.POSITION_COLOR, Primitive.QUADS, Blend.OPAQUE);
    private static final Predicate<String> ANY = state -> true;

    private final Thread owner = Thread.currentThread();
    private final RenderRegistry<String, String> registry = new RenderRegistry<>(() -> {
        if (Thread.currentThread() != owner) throw new IllegalStateException("Not the owner thread");
    });

    private static RenderKey key(String path) {
        return new RenderKey("test:" + path);
    }

    private static LayerDefinition plain(String path) {
        return new LayerDefinition(key(path), LayerRole.PLAIN, GameLayer.SOLID, null);
    }

    private static LayerDefinition emissive(String path, String kind) {
        return new LayerDefinition(key(path), LayerRole.EMISSIVE, GameLayer.CUTOUT, key(kind));
    }

    private static BloomKindDefinition kind(String path) {
        return new BloomKindDefinition(key(path), 1, 0, 0, 1, 1);
    }

    private static <T> T admitted(Admission<T> admission) {
        if (admission instanceof Admission.Admitted<T>(T handle)) return handle;
        throw new AssertionError("Expected an admission, got " + admission);
    }

    private DeclaredLayer<String> declare(LayerDefinition definition) {
        return admitted(registry.declare(definition, ANY));
    }

    private BloomKind define(String path) {
        return admitted(registry.defineBloomKind(kind(path)));
    }

    private Contribution<String> contribute(BloomKind kind, String source) {
        return admitted(registry.contribute(QUADS, kind, source));
    }

    private static List<String> layerKeys(RenderSnapshot<String, String> snapshot) {
        return snapshot.layers().stream().map(layer -> layer.definition().key().key()).toList();
    }

    private static List<String> kindKeys(RenderSnapshot<String, String> snapshot) {
        return snapshot.kinds().stream().map(kind -> kind.definition().key().key()).toList();
    }

    /** Runs {@code call} on a new thread and returns what it threw, or null. */
    private static Throwable thrownOnAnotherThread(Callable<?> call) throws InterruptedException {
        var thrown = new AtomicReference<Throwable>();
        var thread = new Thread(() -> {
            try {
                call.call();
            } catch (Throwable failure) {
                thrown.set(failure);
            }
        });
        thread.start();
        thread.join();
        return thrown.get();
    }

    private static <T> T onAnotherThread(Callable<T> call) throws Exception {
        var result = new AtomicReference<T>();
        Throwable thrown = thrownOnAnotherThread(() -> {
            result.set(call.call());
            return null;
        });
        if (thrown != null) throw new AssertionError("Read failed on another thread", thrown);
        return result.get();
    }

    private static RenderProvider provider(String name, int major, int minor) {
        var info = new ProviderInfo(name, new InterfaceVersion(major, minor), Set.of(RenderCapability.DECLARED_LAYERS));
        return () -> info;
    }

    @Test
    void theFirstSnapshotIsEmptyAtGenerationZero() {
        var snapshot = registry.snapshot();
        assertEquals(0, snapshot.generation());
        assertTrue(snapshot.layers().isEmpty() && snapshot.kinds().isEmpty() && snapshot.contributions().isEmpty());
        assertTrue(registry.provider().isEmpty());
    }

    @Test
    void theVersionAndLimitsAreAnswered() {
        assertEquals(new InterfaceVersion(1, 0), registry.version());
        assertEquals(32, registry.maxLayers());
        assertEquals(32, registry.maxKinds());
        assertEquals(4096, registry.maxContributions());
    }

    @Test
    void everyChangePublishesOneNewSnapshotWithTheNextGeneration() {
        var seen = new ArrayList<RenderSnapshot<String, String>>();
        seen.add(registry.snapshot());
        var glow = define("glow");
        seen.add(registry.snapshot());
        var layer = declare(emissive("emissive", "glow"));
        seen.add(registry.snapshot());
        var contribution = contribute(glow, "beam");
        seen.add(registry.snapshot());
        contribution.close();
        seen.add(registry.snapshot());
        layer.close();
        seen.add(registry.snapshot());
        glow.close();
        seen.add(registry.snapshot());
        for (int i = 0; i < seen.size(); i++) {
            assertEquals(i, seen.get(i).generation());
            if (i > 0) assertNotSame(seen.get(i - 1), seen.get(i));
        }
        assertEquals(List.of(glow), seen.get(1).kinds());
        assertEquals(List.of(layer), seen.get(2).layers());
        assertEquals(List.of(contribution), seen.get(3).contributions());
        var last = seen.getLast();
        assertTrue(last.layers().isEmpty() && last.kinds().isEmpty() && last.contributions().isEmpty(),
            "Everything retired leaves an empty snapshot");
    }

    @Test
    void aReaderKeepsItsSnapshotWholeAndCannotChangeIt() {
        var glow = define("glow");
        var layer = declare(emissive("emissive", "glow"));
        var contribution = contribute(glow, "beam");
        var held = registry.snapshot();
        contribution.close();
        layer.close();
        glow.close();
        assertEquals(List.of(layer), held.layers());
        assertEquals(List.of(glow), held.kinds());
        assertEquals(List.of(contribution), held.contributions());
        assertFalse(held.layers().getFirst().isLive(), "Its handles say they are retired");
        assertThrows(UnsupportedOperationException.class, () -> held.layers().clear());
        assertThrows(UnsupportedOperationException.class, () -> held.kinds().add(glow));
        assertThrows(UnsupportedOperationException.class, () -> held.contributions().removeFirst());
    }

    @Test
    void layersAndKindsAreInKeyOrderWhateverTheRegistrationOrder() {
        for (String path : List.of("m", "z", "a")) {
            declare(plain(path));
            define(path);
        }
        var other = new RenderRegistry<String, String>(() -> { });
        for (String path : List.of("a", "z", "m")) {
            admitted(other.declare(plain(path), ANY));
            admitted(other.defineBloomKind(kind(path)));
        }
        for (var snapshot : List.of(registry.snapshot(), other.snapshot())) {
            assertEquals(List.of("test:a", "test:m", "test:z"), layerKeys(snapshot));
            assertEquals(List.of("test:a", "test:m", "test:z"), kindKeys(snapshot));
        }
    }

    @Test
    void contributionsAreInRegistrationOrder() {
        var glow = define("glow");
        var first = contribute(glow, "z");
        var second = contribute(glow, "a");
        var third = contribute(glow, "m");
        second.close();
        var fourth = contribute(glow, "b");
        assertEquals(List.of(first, third, fourth), registry.snapshot().contributions());
    }

    @Test
    void aLeaseRetiresExactlyItsEntryOnceByIdentity() {
        var a = declare(plain("a"));
        var b = declare(plain("b"));
        a.close();
        long generation = registry.snapshot().generation();
        a.close();
        assertEquals(generation, registry.snapshot().generation(), "Closing twice does nothing");
        assertFalse(a.isLive());
        assertTrue(b.isLive());
        assertEquals(List.of(b), registry.snapshot().layers());
    }

    @Test
    void aRetiredKeyMayBeDeclaredAgainWithADistinctHandle() {
        var first = declare(plain("a"));
        first.close();
        var second = declare(plain("a"));
        assertNotSame(first, second);
        assertNotEquals(first, second);
        first.close();
        assertTrue(second.isLive(), "A stale lease never retires the key's new declaration");
        assertEquals(List.of(second), registry.snapshot().layers());

        var oldKind = define("glow");
        oldKind.close();
        var newKind = define("glow");
        oldKind.close();
        assertNotSame(oldKind, newKind);
        assertEquals(List.of(newKind), registry.snapshot().kinds());
    }

    @Test
    void aLiveKeyIsRefusedBeforeAnyChange() {
        declare(plain("a"));
        define("glow");
        var before = registry.snapshot();
        assertThrows(IllegalArgumentException.class, () -> registry.declare(plain("a"), ANY));
        assertThrows(IllegalArgumentException.class, () -> registry.declare(emissive("a", "glow"), ANY));
        assertThrows(IllegalArgumentException.class, () -> registry.defineBloomKind(kind("glow")));
        assertSame(before, registry.snapshot());
    }

    @Test
    void layersAndKindsAreNamedSeparately() {
        define("bloom");
        assertTrue(declare(emissive("bloom", "bloom")).isLive());
    }

    @Test
    void anEmissiveLayerNeedsALiveBloomKind() {
        var before = registry.snapshot();
        assertThrows(IllegalArgumentException.class, () -> registry.declare(emissive("emissive", "glow"), ANY));
        assertSame(before, registry.snapshot());
        define("other").close();
        var retired = registry.snapshot();
        assertThrows(IllegalArgumentException.class, () -> registry.declare(emissive("emissive", "other"), ANY));
        assertSame(retired, registry.snapshot());
        define("glow");
        assertTrue(declare(emissive("emissive", "glow")).isLive());
    }

    @Test
    void aContributionNeedsALiveKindOfThisRegistry() {
        var retired = define("old");
        retired.close();
        var foreign = admitted(new RenderRegistry<String, String>(() -> { }).defineBloomKind(kind("glow")));
        define("glow");
        var before = registry.snapshot();
        assertThrows(IllegalArgumentException.class, () -> registry.contribute(QUADS, retired, "beam"));
        assertThrows(IllegalArgumentException.class, () -> registry.contribute(QUADS, foreign, "beam"));
        assertSame(before, registry.snapshot());
    }

    @Test
    void nullsAreRefusedBeforeAnyChange() {
        var glow = define("glow");
        var before = registry.snapshot();
        assertThrows(NullPointerException.class, () -> registry.declare(null, ANY));
        assertThrows(NullPointerException.class, () -> registry.declare(plain("a"), null));
        assertThrows(NullPointerException.class, () -> registry.defineBloomKind(null));
        assertThrows(NullPointerException.class, () -> registry.contribute(null, glow, "beam"));
        assertThrows(NullPointerException.class, () -> registry.contribute(QUADS, null, "beam"));
        assertThrows(NullPointerException.class, () -> registry.contribute(QUADS, glow, null));
        assertThrows(NullPointerException.class, () -> registry.registerProvider(null));
        assertSame(before, registry.snapshot());
        assertTrue(registry.provider().isEmpty());
        assertThrows(NullPointerException.class, () -> new RenderRegistry<String, String>(null));
    }

    @Test
    void aFullRegistryAnswersWithItsLimitAndChangesNothingAndRetiredEntriesDoNotCount() {
        var layers = new ArrayList<DeclaredLayer<String>>();
        for (int i = 0; i < 32; i++) layers.add(declare(plain("l" + i)));
        var kinds = new ArrayList<BloomKind>();
        for (int i = 0; i < 32; i++) kinds.add(define("k" + i));
        var contributions = new ArrayList<Contribution<String>>();
        for (int i = 0; i < 4096; i++) contributions.add(contribute(kinds.getFirst(), "c" + i));

        var full = registry.snapshot();
        assertEquals(new Admission.Exhausted<>(32), registry.declare(plain("extra"), ANY));
        assertEquals(new Admission.Exhausted<>(32), registry.defineBloomKind(kind("extra")));
        assertEquals(new Admission.Exhausted<>(4096), registry.contribute(QUADS, kinds.getFirst(), "extra"));
        assertSame(full, registry.snapshot());
        assertEquals(32, full.layers().size());
        assertEquals(32, full.kinds().size());
        assertEquals(4096, full.contributions().size());

        assertThrows(IllegalArgumentException.class, () -> registry.declare(plain("l0"), ANY),
            "Misuse is refused as misuse, full or not");

        layers.getFirst().close();
        kinds.getLast().close();
        contributions.getFirst().close();
        assertTrue(declare(plain("extra")).isLive());
        assertTrue(define("extra").isLive());
        assertTrue(contribute(kinds.getFirst(), "extra").isLive());
    }

    @Test
    void aKindNamedByALiveLayerCannotBeRetired() {
        var glow = define("glow");
        var layer = declare(emissive("emissive", "glow"));
        declare(plain("plain"));
        var before = registry.snapshot();
        assertThrows(IllegalStateException.class, glow::close);
        assertTrue(glow.isLive());
        assertSame(before, registry.snapshot());
        layer.close();
        glow.close();
        assertFalse(glow.isLive());
        assertTrue(registry.snapshot().kinds().isEmpty());
    }

    @Test
    void aKindUsedByALiveContributionCannotBeRetired() {
        var glow = define("glow");
        var heat = define("heat");
        var contribution = contribute(glow, "beam");
        contribute(heat, "particle");
        var before = registry.snapshot();
        assertThrows(IllegalStateException.class, glow::close);
        assertTrue(glow.isLive());
        assertSame(before, registry.snapshot());
        contribution.close();
        glow.close();
        assertEquals(List.of(heat), registry.snapshot().kinds());
    }

    @Test
    void theWrongThreadIsRefusedBeforeAnyChange() throws Exception {
        var glow = define("glow");
        var layer = declare(emissive("emissive", "glow"));
        var contribution = contribute(glow, "beam");
        var before = registry.snapshot();

        assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(() -> registry.declare(plain("other"), ANY)));
        assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(() -> registry.defineBloomKind(kind("other"))));
        assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(() -> registry.contribute(QUADS, glow, "other")));
        assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(() -> {
            registry.registerProvider(provider("other", 1, 0));
            return null;
        }));
        assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(() -> registry.declare(null, null)),
            "The thread is checked before the arguments");
        for (AutoCloseable lease : List.of(contribution, layer, glow)) {
            assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(() -> {
                lease.close();
                return null;
            }));
        }

        assertSame(before, registry.snapshot());
        assertTrue(contribution.isLive() && layer.isLive() && glow.isLive());
        assertTrue(registry.provider().isEmpty());
    }

    @Test
    void snapshotsAndTheProviderAreReadOnAnyThread() throws Exception {
        declare(plain("a"));
        var provider = provider("first", 1, 0);
        registry.registerProvider(provider);
        assertSame(registry.snapshot(), onAnotherThread(registry::snapshot));
        assertSame(provider, onAnotherThread(() -> registry.provider().orElseThrow()));
        assertEquals(32, (int) onAnotherThread(registry::maxLayers));
    }

    @Test
    void exactlyOneProviderRegistersAndASecondIsRefusedNamingBoth() {
        var first = provider("First renderer", 1, 0);
        registry.registerProvider(first);
        var before = registry.snapshot();

        var refusal = assertThrows(IllegalStateException.class, () -> registry.registerProvider(provider("Second renderer", 1, 0)));
        assertTrue(refusal.getMessage().contains("First renderer") && refusal.getMessage().contains("Second renderer"),
            refusal.getMessage());
        assertThrows(IllegalStateException.class, () -> registry.registerProvider(first), "Registering again is refused too");
        assertSame(first, registry.provider().orElseThrow());
        assertSame(before, registry.snapshot(), "A refusal changes nothing");
    }

    @Test
    void aProviderOfAnotherMajorVersionIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> registry.registerProvider(provider("Old renderer", 0, 9)));
        assertThrows(IllegalArgumentException.class, () -> registry.registerProvider(provider("New renderer", 2, 0)));
        assertTrue(registry.provider().isEmpty());
        var newerMinor = provider("Renderer", 1, 7);
        registry.registerProvider(newerMinor);
        assertSame(newerMinor, registry.provider().orElseThrow(), "Only the major version must match");
    }

    @Test
    void aProviderStatesItsInformation() {
        RenderProvider silent = () -> null;
        RenderProvider failing = () -> {
            throw new IllegalStateException("Not ready");
        };
        assertThrows(NullPointerException.class, () -> registry.registerProvider(silent));
        assertThrows(IllegalStateException.class, () -> registry.registerProvider(failing));
        assertTrue(registry.provider().isEmpty());
    }

    @Test
    void theProviderIsNotPartOfSnapshots() {
        declare(plain("a"));
        var before = registry.snapshot();
        registry.registerProvider(provider("Renderer", 1, 0));
        assertSame(before, registry.snapshot());
    }

    @Test
    void handlesCarryWhatWasRegistered() {
        Predicate<String> membership = "lamp"::equals;
        var layer = admitted(registry.declare(plain("plain"), membership));
        assertSame(membership, layer.membership());
        assertEquals(plain("plain"), layer.definition());
        var glow = define("glow");
        assertEquals(kind("glow"), glow.definition());
        var contribution = contribute(glow, "beam");
        assertSame(glow, contribution.kind());
        assertEquals(QUADS, contribution.shape());
        assertEquals("beam", contribution.source());
    }

    @Test
    void outcomesHoldTheirParts() {
        assertThrows(NullPointerException.class, () -> new Admission.Admitted<>(null));
        assertThrows(IllegalArgumentException.class, () -> new Admission.Exhausted<String>(0));
        assertEquals(new Admission.Exhausted<String>(32), new Admission.Exhausted<String>(32));
    }

    @Test
    void aSnapshotKeepsItsInvariants() {
        var a = declare(plain("a"));
        var b = declare(plain("b"));
        assertThrows(IllegalArgumentException.class, () -> new RenderSnapshot<>(-1, List.of(), List.of(), List.<Contribution<String>>of()));
        assertThrows(IllegalArgumentException.class, () -> new RenderSnapshot<>(3, List.of(b, a), List.of(), List.<Contribution<String>>of()));
        assertThrows(IllegalArgumentException.class, () -> new RenderSnapshot<>(3, List.of(a, a), List.of(), List.<Contribution<String>>of()));
        var layers = new ArrayList<>(List.of(a, b));
        var snapshot = new RenderSnapshot<>(3, layers, List.of(), List.<Contribution<String>>of());
        layers.clear();
        assertEquals(List.of(a, b), snapshot.layers(), "The lists are copied");
    }
}
