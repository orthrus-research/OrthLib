package dev.orthlib.api.render;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * The render interface's declarations (declared layers, bloom kinds and emissive contributions) and its provider.
 *
 * <p><b>Threads.</b> Every change (a declaration, definition, contribution, lease close or provider registration)
 * first runs the {@code requireThread} check the registry was built with, so a call on another thread is refused
 * before anything changes. Changes take a short internal lock that readers never take. {@link #snapshot()},
 * {@link #provider()}, the version and the limits are read on any thread.
 *
 * <p><b>Admission.</b> Misuse throws before any change: a null, a key already live, an emissive layer whose bloom
 * kind is not live, a contribution whose kind is retired or another registry's. Reaching a limit is not misuse: the
 * call returns {@link Admission.Exhausted} and changes nothing. Retired entries do not count against a limit.
 *
 * <p><b>Snapshots.</b> Each declaration, definition, contribution and retirement publishes one new immutable
 * {@link RenderSnapshot} with the next generation, through one volatile reference. Layers and kinds are listed in key
 * order, so registration order never changes a snapshot; contributions in registration order.
 *
 * <p><b>Leases.</b> A handle is its entry's lease: closing it retires exactly that entry, by identity, and closing it
 * again does nothing. A retired key may be declared again, with a new, distinct handle.
 *
 * <p><b>Provider.</b> Exactly one provider registers, and it stays registered.
 *
 * @param <S> the block-state type membership predicates take
 * @param <C> the source type contributions carry
 */
public final class RenderRegistry<S, C> {

    private static final InterfaceVersion VERSION = new InterfaceVersion(1, 0);
    private static final int MAX_LAYERS = 32;
    private static final int MAX_KINDS = 32;
    private static final int MAX_CONTRIBUTIONS = 4096;

    private final Runnable requireThread;
    private final Object lock = new Object();

    // Live entries, guarded by lock. Handles do not override equals, so the set and removals are by identity.
    private final TreeMap<RenderKey, DeclaredLayer<S>> layers = new TreeMap<>();
    private final TreeMap<RenderKey, BloomKind> kinds = new TreeMap<>();
    private final LinkedHashSet<Contribution<C>> contributions = new LinkedHashSet<>();
    private long generation;

    private volatile RenderSnapshot<S, C> snapshot = new RenderSnapshot<>(0, List.of(), List.of(), List.of());
    // An Optional kept whole, so a read allocates nothing.
    private volatile Optional<RenderProvider> provider = Optional.empty();

    /**
     * @param requireThread throws, typically {@link IllegalStateException}, unless called on the thread that owns
     *     this registry
     */
    public RenderRegistry(Runnable requireThread) {
        this.requireThread = Objects.requireNonNull(requireThread);
    }

    /** The interface version this registry implements: 1.0. */
    public InterfaceVersion version() {
        return VERSION;
    }

    /** At most this many declared layers are live: 32. */
    public int maxLayers() {
        return MAX_LAYERS;
    }

    /** At most this many bloom kinds are live: 32. */
    public int maxKinds() {
        return MAX_KINDS;
    }

    /** At most this many emissive contributions are live: 4,096. */
    public int maxContributions() {
        return MAX_CONTRIBUTIONS;
    }

    /**
     * Declares a layer; the admitted handle is its lease.
     *
     * @throws IllegalArgumentException if a live layer has the key, or an emissive layer's bloom kind is not live
     */
    public Admission<DeclaredLayer<S>> declare(LayerDefinition definition, Predicate<S> membership) {
        requireThread.run();
        Objects.requireNonNull(definition);
        Objects.requireNonNull(membership);
        synchronized (lock) {
            if (layers.containsKey(definition.key())) {
                throw new IllegalArgumentException("A live layer already has the key " + definition.key().key());
            }
            RenderKey kind = definition.bloomKind();
            if (kind != null && !kinds.containsKey(kind)) {
                throw new IllegalArgumentException("Layer " + definition.key().key() + " names bloom kind " + kind.key()
                    + ", which is not live");
            }
            if (layers.size() >= MAX_LAYERS) return new Admission.Exhausted<>(MAX_LAYERS);
            var layer = new DeclaredLayer<>(this, definition, membership);
            layers.put(definition.key(), layer);
            publish();
            return new Admission.Admitted<>(layer);
        }
    }

    /**
     * Defines a bloom kind; the admitted handle is its lease.
     *
     * @throws IllegalArgumentException if a live kind has the key
     */
    public Admission<BloomKind> defineBloomKind(BloomKindDefinition definition) {
        requireThread.run();
        Objects.requireNonNull(definition);
        synchronized (lock) {
            if (kinds.containsKey(definition.key())) {
                throw new IllegalArgumentException("A live bloom kind already has the key " + definition.key().key());
            }
            if (kinds.size() >= MAX_KINDS) return new Admission.Exhausted<>(MAX_KINDS);
            var kind = new BloomKind(this, definition);
            kinds.put(definition.key(), kind);
            publish();
            return new Admission.Admitted<>(kind);
        }
    }

    /**
     * Registers an emissive contribution of the given shape, glowing as {@code kind}; the admitted handle is its lease.
     *
     * @throws IllegalArgumentException if {@code kind} is retired or belongs to another registry
     */
    public Admission<Contribution<C>> contribute(ContributionShape shape, BloomKind kind, C source) {
        requireThread.run();
        Objects.requireNonNull(shape);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(source);
        synchronized (lock) {
            if (kind.registry() != this) {
                throw new IllegalArgumentException("Bloom kind " + kind.definition().key().key() + " belongs to another registry");
            }
            if (!kind.isLive()) {
                throw new IllegalArgumentException("Bloom kind " + kind.definition().key().key() + " is retired");
            }
            if (contributions.size() >= MAX_CONTRIBUTIONS) return new Admission.Exhausted<>(MAX_CONTRIBUTIONS);
            var contribution = new Contribution<>(this, shape, kind, source);
            contributions.add(contribution);
            publish();
            return new Admission.Admitted<>(contribution);
        }
    }

    /** The current snapshot. Any thread; constant time. */
    public RenderSnapshot<S, C> snapshot() {
        return snapshot;
    }

    /**
     * Registers the provider. Its {@link RenderProvider#info()} is read once, first.
     *
     * @throws IllegalStateException if a provider is registered; the message names both, and nothing changes
     * @throws IllegalArgumentException if the provider was built against another major version of the interface
     */
    public void registerProvider(RenderProvider provider) {
        requireThread.run();
        Objects.requireNonNull(provider);
        ProviderInfo info = Objects.requireNonNull(provider.info(), "A provider states its information");
        synchronized (lock) {
            RenderProvider registered = this.provider.orElse(null);
            if (registered != null) {
                throw new IllegalStateException("Render provider " + describe(registered.info()) + " is registered; "
                    + describe(info) + " is refused: exactly one provider registers");
            }
            if (info.version().major() != VERSION.major()) {
                throw new IllegalArgumentException("Render provider " + describe(info) + " was built against interface "
                    + info.version() + "; this registry implements " + VERSION);
            }
            this.provider = Optional.of(provider);
        }
    }

    /** The registered provider, if any. Any thread; constant time. */
    public Optional<RenderProvider> provider() {
        return provider;
    }

    void retire(DeclaredLayer<S> layer) {
        requireThread.run();
        synchronized (lock) {
            if (!layer.isLive()) return;
            layers.remove(layer.definition().key(), layer);
            layer.retired();
            publish();
        }
    }

    void retire(BloomKind kind) {
        requireThread.run();
        synchronized (lock) {
            if (!kind.isLive()) return;
            RenderKey key = kind.definition().key();
            for (var layer : layers.values()) {
                if (key.equals(layer.definition().bloomKind())) {
                    throw new IllegalStateException("Bloom kind " + key.key() + " is still named by layer "
                        + layer.definition().key().key());
                }
            }
            for (var contribution : contributions) {
                if (contribution.kind() == kind) {
                    throw new IllegalStateException("Bloom kind " + key.key() + " still has live contributions");
                }
            }
            kinds.remove(key, kind);
            kind.retired();
            publish();
        }
    }

    void retire(Contribution<C> contribution) {
        requireThread.run();
        synchronized (lock) {
            if (!contribution.isLive()) return;
            contributions.remove(contribution);
            contribution.retired();
            publish();
        }
    }

    /** Under lock. */
    private void publish() {
        generation++;
        snapshot = new RenderSnapshot<>(generation, List.copyOf(layers.values()), List.copyOf(kinds.values()),
            List.copyOf(contributions));
    }

    private static String describe(@Nullable ProviderInfo info) {
        return info == null ? "(no information)" : "'" + info.name() + "' " + info.version();
    }
}
