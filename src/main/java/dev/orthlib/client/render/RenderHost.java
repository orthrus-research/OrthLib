package dev.orthlib.client.render;

import dev.orthlib.api.render.Admission;
import dev.orthlib.api.render.Contribution;
import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.api.render.DeclaredRule;
import dev.orthlib.api.render.LayerDefinition;
import dev.orthlib.api.render.RenderKey;
import dev.orthlib.api.render.RenderProvider;
import dev.orthlib.api.render.RenderRegistry;
import dev.orthlib.api.render.RuleRegistry;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.world.World;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.LoaderState;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

/**
 * The state behind {@link RenderInterface}: its registry and what it reads from the game (the client thread, whether
 * mod loading has completed, Forge's current layer), the game's drawing it draws contributions through where the
 * provider does not, and where it reports a consumer's failure. The game has one; tests build their own.
 */
final class RenderHost {

    /** Forge's current layer on the calling thread. */
    interface ForgeLayer {
        @Nullable BlockRenderLayer get();

        void set(@Nullable BlockRenderLayer layer);
    }

    /**
     * The game's own fixed-function drawing, through which OrthLib draws contributions plainly at the end of a world
     * pass the provider has not marked. Client thread.
     */
    interface GameDrawing {
        /** The frame the world pass drew, at {@code partialTicks}; {@code null} without a client world or view entity. */
        @Nullable FrameView frame(float partialTicks);

        /** Sets {@code state} and returns the game's buffer, begun in its mode and vertex format. */
        BufferBuilder begin(PlainState state);

        /** Draws the vertices written since {@link #begin}, or discards them; either way the buffer is free again. */
        void end(boolean draw);

        /** Puts back the state {@link #begin} changed; called once at the end of each world pass that called it. */
        void restore();
    }

    final RenderRegistry<IBlockState, EmissiveSource> registry;
    final RuleRegistry<ConnectionRule> connectionRules;
    final ForgeLayer forgeLayer;
    private final BooleanSupplier clientThread;
    private final BooleanSupplier loadingComplete;
    private final GameDrawing drawing;
    private final BiConsumer<String, Exception> failures;
    // Whether the provider draws the contributions in the current world pass. Confined to the client thread.
    private boolean drawnByProvider;

    RenderHost(BooleanSupplier clientThread, BooleanSupplier loadingComplete, ForgeLayer forgeLayer,
            GameDrawing drawing, BiConsumer<String, Exception> failures) {
        this.clientThread = Objects.requireNonNull(clientThread);
        this.loadingComplete = Objects.requireNonNull(loadingComplete);
        this.forgeLayer = Objects.requireNonNull(forgeLayer);
        this.drawing = Objects.requireNonNull(drawing);
        this.failures = Objects.requireNonNull(failures);
        this.registry = new RenderRegistry<>(this::requireClientThread);
        this.connectionRules = new RuleRegistry<>(this::requireClientThread);
    }

    /** The game's host. Nothing here touches a game class until it is called. */
    static RenderHost game() {
        Logger log = LogManager.getLogger("OrthLib");
        return new RenderHost(
            () -> {
                Minecraft minecraft = Minecraft.getMinecraft();
                return minecraft != null && minecraft.isCallingFromMinecraftThread();
            },
            // FMLLoadCompleteEvent is the AVAILABLE state's event; the loader is in that state while it is posted.
            () -> Loader.instance().hasReachedState(LoaderState.AVAILABLE),
            new ForgeLayer() {
                @Override
                public @Nullable BlockRenderLayer get() {
                    return MinecraftForgeClient.getRenderLayer();
                }

                @Override
                public void set(@Nullable BlockRenderLayer layer) {
                    ForgeHooksClient.setRenderLayer(layer);
                }
            },
            new FixedFunctionDrawing(),
            (message, failure) -> log.error(message, failure));
    }

    boolean onClientThread() {
        return clientThread.getAsBoolean();
    }

    void requireClientThread() {
        if (!clientThread.getAsBoolean()) {
            throw new IllegalStateException("The render interface changes and draws contributions on the client thread only");
        }
    }

    /** Declares a layer whose membership OrthLib calls through a guard: a throw answers false and is reported once. */
    Admission<DeclaredLayer<IBlockState>> declare(LayerDefinition definition, Predicate<IBlockState> membership) {
        requireClientThread();
        Objects.requireNonNull(definition);
        Objects.requireNonNull(membership);
        var reported = new AtomicBoolean();
        Predicate<IBlockState> guarded = state -> {
            try {
                return membership.test(state);
            } catch (Exception failure) {
                if (reported.compareAndSet(false, true)) {
                    report("Layer " + definition.key().key() + ": its membership threw and answers false where it throws",
                        failure);
                }
                return false;
            }
        };
        return registry.declare(definition, guarded);
    }

    /** Declares a rule that OrthLib calls through a guard: a throw answers false and is reported once. */
    Admission<DeclaredRule<ConnectionRule>> declareConnectionRule(RenderKey key, ConnectionRule rule) {
        requireClientThread();
        Objects.requireNonNull(key);
        Objects.requireNonNull(rule);
        var reported = new AtomicBoolean();
        ConnectionRule guarded = (world, pos, state, other, otherState, face) -> {
            try {
                return rule.joins(world, pos, state, other, otherState, face);
            } catch (Exception failure) {
                if (reported.compareAndSet(false, true)) {
                    report("Connection rule " + key.key() + ": it threw and answers false where it throws", failure);
                }
                return false;
            }
        };
        return connectionRules.declare(key, guarded);
    }

    ProviderHandle registerProvider(RenderProvider provider) {
        requireClientThread();
        Objects.requireNonNull(provider);
        if (loadingComplete.getAsBoolean()) {
            throw new IllegalStateException("Render provider registration closed when mod loading completed; a provider "
                + "registers in pre-initialization, initialization or post-initialization");
        }
        registry.registerProvider(provider);
        return new ProviderHandle(this);
    }

    boolean writeContribution(Contribution<EmissiveSource> contribution, BufferBuilder buffer, FrameView view) {
        requireClientThread();
        Objects.requireNonNull(contribution);
        Objects.requireNonNull(buffer);
        Objects.requireNonNull(view);
        return wanted(contribution, view) && written(contribution, buffer, view);
    }

    /** The provider states that it draws the contributions in the current world pass. */
    void markDrawnByProvider() {
        requireClientThread();
        drawnByProvider = true;
    }

    /**
     * At the end of each world pass: unless the provider marked it, draws every live contribution plainly through the
     * game's drawing, in registration order. The mark is cleared either way, so each pass decides afresh.
     */
    void endWorldPass(float partialTicks) {
        requireClientThread();
        boolean marked = drawnByProvider;
        drawnByProvider = false;
        if (marked) return;
        var contributions = registry.snapshot().contributions();
        if (contributions.isEmpty()) return;
        FrameView view = drawing.frame(partialTicks);
        if (view == null) return;
        boolean began = false;
        try {
            for (var contribution : contributions) {
                if (!wanted(contribution, view)) continue;
                began = true;
                draw(contribution, drawing.begin(PlainState.of(contribution.shape())), view);
            }
        } finally {
            if (began) drawing.restore();
        }
    }

    /** At the end of each client tick: retires contributions whose source is no longer valid. */
    void retireInvalid() {
        for (var contribution : registry.snapshot().contributions()) {
            if (!contribution.isLive()) continue;
            boolean valid;
            try {
                valid = contribution.source().valid();
            } catch (Exception failure) {
                retire(contribution, threw("valid"), failure);
                continue;
            }
            if (!valid) contribution.close();
        }
    }

    /** When a client world unloads: retires the contributions whose source names it. */
    void retireWorld(World world) {
        Objects.requireNonNull(world);
        for (var contribution : registry.snapshot().contributions()) {
            if (!contribution.isLive()) continue;
            World bound;
            try {
                bound = contribution.source().world();
            } catch (Exception failure) {
                retire(contribution, threw("world"), failure);
                continue;
            }
            if (bound == world) contribution.close();
        }
    }

    /**
     * Whether a contribution is to be written in this frame: it is live, its source names the frame's world or none,
     * and its source's {@code shouldDraw} says so. A source's exception retires the contribution.
     */
    private boolean wanted(Contribution<EmissiveSource> contribution, FrameView view) {
        if (!contribution.isLive()) return false;
        EmissiveSource source = contribution.source();
        String stage = "world";
        try {
            World world = source.world();
            if (world != null && world != view.world()) return false;
            stage = "shouldDraw";
            return source.shouldDraw(view);
        } catch (Exception failure) {
            retire(contribution, threw(stage), failure);
            return false;
        }
    }

    /** Has the source write its vertices into {@code buffer}; its exception retires the contribution. */
    private boolean written(Contribution<EmissiveSource> contribution, BufferBuilder buffer, FrameView view) {
        try {
            contribution.source().write(buffer, view);
            return true;
        } catch (Exception failure) {
            retire(contribution, threw("write"), failure);
            return false;
        }
    }

    /**
     * Has the source write into the game's begun buffer, then draws what it wrote, or discards it if the source threw.
     * Either way the buffer is ended, an error included.
     */
    private void draw(Contribution<EmissiveSource> contribution, BufferBuilder buffer, FrameView view) {
        boolean written = false;
        try {
            written = written(contribution, buffer, view);
        } finally {
            try {
                drawing.end(written);
            } catch (Exception failure) {
                // The source left the buffer unusable, for instance by finishing it itself. One that threw is retired
                // and reported already.
                if (contribution.isLive()) {
                    retire(contribution, "the buffer its source wrote into could not be drawn", failure);
                }
            }
        }
    }

    private static String threw(String stage) {
        return "its source threw from " + stage + "()";
    }

    /** Retires a contribution, then reports why; a retired contribution's source is not called again. */
    private void retire(Contribution<EmissiveSource> contribution, String reason, Exception failure) {
        contribution.close();
        report("Retired " + contribution + ": " + reason, failure);
    }

    /** Reporting never interrupts a frame, a tick or a meshing thread. */
    private void report(String message, Exception failure) {
        try {
            failures.accept(message, failure);
        } catch (RuntimeException ignored) {
            // The consumer's failure is already contained; a failing report changes nothing else.
        }
    }
}
