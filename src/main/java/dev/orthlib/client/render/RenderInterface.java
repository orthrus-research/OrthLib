package dev.orthlib.client.render;

import dev.orthlib.api.render.Admission;
import dev.orthlib.api.render.BloomKind;
import dev.orthlib.api.render.BloomKindDefinition;
import dev.orthlib.api.render.Contribution;
import dev.orthlib.api.render.ContributionShape;
import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.api.render.DeclaredRule;
import dev.orthlib.api.render.GameLayer;
import dev.orthlib.api.render.InterfaceVersion;
import dev.orthlib.api.render.LayerDefinition;
import dev.orthlib.api.render.ProviderInfo;
import dev.orthlib.api.render.RenderCapability;
import dev.orthlib.api.render.RenderKey;
import dev.orthlib.api.render.RenderProvider;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

/**
 * The render interface's client entry, version 1.2 (docs/render-interface.md). Consumers declare layers, define bloom
 * kinds and contribute emissive geometry here; one renderer registers as the provider and draws them. A consumer's
 * code is the same with a provider or without one: without one, every call answers with the same result types (the
 * absence answers), OrthLib draws the contributions plainly, and nothing glows. Client side only.
 *
 * <p>Version 1.2 adds connection rules for connected textures. It is not final until the first OrthLib release that
 * names it.
 *
 * <p><b>Which layer is current</b> depends on the calling thread and the provider scopes open on it, never on the
 * world: the same block code runs in the game's chunk rebuild, in the provider's meshing and in mods' own previews.
 * Code that emits geometry per layer asks {@link #isCurrent(DeclaredLayer)} and {@link #isCurrent(BlockRenderLayer)}
 * instead of reading Forge's layer, a model that returns every quad when Forge's layer is null asks
 * {@link #currentDeclaredLayer()} and then {@link #isMeshing()} first, and code answering the game's {@code Block.canRenderInLayer} for a declared
 * layer's geometry asks {@link #gameLayerFor}:
 *
 * <table>
 * <caption>Answers on the calling thread</caption>
 * <tr><th>Innermost scope</th><th>{@code isCurrent(declared)}</th><th>{@code isCurrent(game layer L)}</th>
 *     <th>{@code gameLayerFor(declared)}</th><th>{@code currentDeclaredLayer()}</th><th>{@code isMeshing()}</th></tr>
 * <tr><td>None (absence answers)</td><td>Forge's layer is the declared layer's fallback</td>
 *     <td>Forge's layer is L</td><td>Its fallback</td><td>{@code null}</td><td>false</td></tr>
 * <tr><td>The provider's {@code providing()}</td><td>false</td><td>Forge's layer is L</td><td>{@code null}</td>
 *     <td>{@code null}</td><td>false</td></tr>
 * <tr><td>The provider's {@code meshing(layer)}</td><td>true for that layer only</td><td>false</td><td>{@code null}</td>
 *     <td>That layer, while it is live</td><td>true, live or retired</td></tr>
 * </table>
 *
 * <p>A retired layer is never current, has no game layer and is never the current declared layer. These queries
 * answer on any thread, in constant time, with no lock and no allocation.
 *
 * <p><b>Threads.</b> Declaring, defining, contributing, closing a lease and registering the provider happen on the
 * client thread; any other thread is refused with {@link IllegalStateException} before anything changes. Reaching a
 * limit returns {@link Admission.Exhausted}. A membership predicate or a connection rule that throws answers false
 * where it throws and is reported once.
 *
 * <p><b>Drawing.</b> The provider draws the live contributions, with their glow, in the frames it marks with
 * {@link ProviderHandle#drawingContributions()}. At the end of every other world pass, and of every pass with no
 * provider, OrthLib draws them plainly through the game's own fixed-function drawing: everything appears, nothing
 * glows.
 *
 * <p><b>Retirement.</b> OrthLib retires a contribution when its lease closes, at the end of the client tick after its
 * source's {@code valid()} answers false, and when the client world its source names unloads, with or without a
 * provider. An exception from a source is reported once and retires that contribution only.
 */
public final class RenderInterface {

    // The game's host; a test installs its own.
    static volatile RenderHost host = RenderHost.game();

    private RenderInterface() {}

    /** The interface version this OrthLib implements, 1.2; separate from OrthLib's own version. */
    public static InterfaceVersion version() {
        return host.registry.version();
    }

    /** At most this many declared layers are live: 32. */
    public static int maxLayers() {
        return host.registry.maxLayers();
    }

    /** At most this many bloom kinds are live: 32. */
    public static int maxKinds() {
        return host.registry.maxKinds();
    }

    /** At most this many emissive contributions are live: 4,096. */
    public static int maxContributions() {
        return host.registry.maxContributions();
    }

    /** At most this many connection rules are live: 256. */
    public static int maxConnectionRules() {
        return host.connectionRules.maxRules();
    }

    /**
     * Declares a connection rule under its own name, on the client thread, at any time. The contract of its answers is
     * on {@link ConnectionRule}. The handle's {@code rule()} is the guarded rule: a provider asks that, and a throw
     * answers false. The admitted handle is the lease; closing it retires the rule. The generation of
     * {@link ProviderHandle#connectionRules()} moves and the provider remeshes loaded cubes, with no resource reload.
     * Without a provider, or with one that lacks {@link RenderCapability#CONNECTED_TEXTURES}, the rule is admitted as
     * usual: OrthLib never calls it, and a provider without the capability must not. Added in interface version 1.2.
     *
     * @return the handle, or {@link Admission.Exhausted} if {@link #maxConnectionRules()} rules are live
     * @throws IllegalArgumentException if a live rule has the key
     * @throws IllegalStateException off the client thread
     */
    public static Admission<DeclaredRule<ConnectionRule>> declareConnectionRule(RenderKey key, ConnectionRule rule) {
        return host.declareConnectionRule(key, rule);
    }

    /**
     * Declares a layer, once, on the client thread, from the mod's initialization. {@code membership} says whether a
     * block state draws anything in the layer: it is called on any thread, concurrently, often on meshing threads; it
     * is pure, fast and does not block, may be cached per state until resources reload, and stays safe to call after
     * the lease closes. The admitted handle is the lease; closing it retires the layer.
     *
     * @return the handle, or {@link Admission.Exhausted} if {@link #maxLayers()} layers are live
     * @throws IllegalArgumentException if a live layer has the key, or an emissive layer's bloom kind is not live
     * @throws IllegalStateException off the client thread
     */
    public static Admission<DeclaredLayer<IBlockState>> declareLayer(LayerDefinition definition,
            Predicate<IBlockState> membership) {
        return host.declare(definition, membership);
    }

    /**
     * Defines a bloom kind on the client thread. Define it before the emissive layers that name it; it cannot be
     * retired while a live layer or contribution uses it.
     *
     * @return the handle, or {@link Admission.Exhausted} if {@link #maxKinds()} kinds are live
     * @throws IllegalArgumentException if a live kind has the key
     * @throws IllegalStateException off the client thread
     */
    public static Admission<BloomKind> defineBloomKind(BloomKindDefinition definition) {
        return host.registry.defineBloomKind(definition);
    }

    /**
     * Registers emissive geometry that is not terrain, on the client thread. The provider draws it in the frames it
     * marks; OrthLib draws it plainly in every other frame, and in every frame without a provider. The admitted handle
     * is the lease.
     *
     * @return the handle, or {@link Admission.Exhausted} if {@link #maxContributions()} contributions are live
     * @throws IllegalArgumentException if {@code kind} is retired or not this interface's
     * @throws IllegalStateException off the client thread
     */
    public static Admission<Contribution<EmissiveSource>> contribute(ContributionShape shape, BloomKind kind,
            EmissiveSource source) {
        return host.registry.contribute(shape, kind, source);
    }

    /** Whether {@code layer}'s geometry is to be emitted now, on this thread; see the table above. */
    public static boolean isCurrent(DeclaredLayer<?> layer) {
        Objects.requireNonNull(layer);
        if (!layer.isLive()) return false;
        ProviderScope scope = ProviderScope.innermost();
        if (scope != null) return scope.layer() == layer;
        BlockRenderLayer forge = host.forgeLayer.get();
        return forge != null && forge == gameLayer(layer.definition().fallback());
    }

    /** Whether geometry of the game layer {@code layer} is to be emitted now, on this thread; see the table above. */
    public static boolean isCurrent(BlockRenderLayer layer) {
        Objects.requireNonNull(layer);
        ProviderScope scope = ProviderScope.innermost();
        return (scope == null || scope.layer() == null) && host.forgeLayer.get() == layer;
    }

    /**
     * The game layer in which {@code layer}'s geometry is meshed on this thread: its fallback outside every provider
     * scope, {@code null} inside one (the provider meshes declared layers itself) and for a retired layer.
     */
    public static @Nullable BlockRenderLayer gameLayerFor(DeclaredLayer<?> layer) {
        Objects.requireNonNull(layer);
        if (!layer.isLive() || ProviderScope.innermost() != null) return null;
        return gameLayer(layer.definition().fallback());
    }

    /**
     * The declared layer the provider is meshing on this thread, or {@code null}. Forge's layer is null while a
     * declared layer is meshed, so a model that returns every quad for a null Forge layer asks this first.
     */
    public static @Nullable DeclaredLayer<?> currentDeclaredLayer() {
        ProviderScope scope = ProviderScope.innermost();
        if (scope == null) return null;
        DeclaredLayer<?> layer = scope.layer();
        return layer != null && layer.isLive() ? layer : null;
    }

    /**
     * Whether the provider is meshing a declared layer on this thread: the innermost scope is a meshing scope, whether
     * or not its layer is still live. Forge's layer is null inside one, so no game layer is current there. A model that
     * returns every quad when no layer is current asks this as well as {@link #currentDeclaredLayer()}: inside a
     * meshing scope whose layer was retired, that answers {@code null}, nothing is current, and nothing is emitted.
     * Added in interface version 1.1.
     */
    public static boolean isMeshing() {
        ProviderScope scope = ProviderScope.innermost();
        return scope != null && scope.layer() != null;
    }

    /** Whether the provider states {@code capability}; false for every capability without a provider. Any thread. */
    public static boolean supports(RenderCapability capability) {
        Objects.requireNonNull(capability);
        Optional<RenderProvider> provider = host.registry.provider();
        return provider.isPresent() && provider.get().info().capabilities().contains(capability);
    }

    /** The provider's information, or empty without a provider. Any thread. */
    public static Optional<ProviderInfo> provider() {
        return host.registry.provider().map(RenderProvider::info);
    }

    /**
     * Registers the provider, once, on the client thread, before mod loading completes (in pre-initialization,
     * initialization or post-initialization). The returned handle is the provider's alone; the provider stays
     * registered.
     *
     * @throws IllegalStateException off the client thread, once mod loading has completed (FMLLoadCompleteEvent), or
     *     if a provider is registered (the message names both); nothing changes
     * @throws IllegalArgumentException if the provider was built against another major version of the interface
     */
    public static ProviderHandle registerProvider(RenderProvider provider) {
        return host.registerProvider(provider);
    }

    static boolean onClientThread() {
        return host.onClientThread();
    }

    static void retireInvalid() {
        host.retireInvalid();
    }

    static void retireWorld(World world) {
        host.retireWorld(world);
    }

    static void endWorldPass(float partialTicks) {
        host.endWorldPass(partialTicks);
    }

    private static BlockRenderLayer gameLayer(GameLayer layer) {
        return switch (layer) {
            case SOLID -> BlockRenderLayer.SOLID;
            case CUTOUT_MIPPED -> BlockRenderLayer.CUTOUT_MIPPED;
            case CUTOUT -> BlockRenderLayer.CUTOUT;
            case TRANSLUCENT -> BlockRenderLayer.TRANSLUCENT;
        };
    }
}
