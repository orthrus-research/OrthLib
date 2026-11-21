package dev.orthlib.client.render;

import dev.orthlib.api.render.Admission;
import dev.orthlib.api.render.Contribution;
import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.api.render.LayerDefinition;
import dev.orthlib.api.render.RenderProvider;
import dev.orthlib.api.render.RenderRegistry;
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
 * mod loading has completed, Forge's current layer) and where it reports a consumer's failure. The game has one;
 * tests build their own.
 */
final class RenderHost {

    /** Forge's current layer on the calling thread. */
    interface ForgeLayer {
        @Nullable BlockRenderLayer get();

        void set(@Nullable BlockRenderLayer layer);
    }

    final RenderRegistry<IBlockState, EmissiveSource> registry;
    final ForgeLayer forgeLayer;
    private final BooleanSupplier clientThread;
    private final BooleanSupplier loadingComplete;
    private final BiConsumer<String, Exception> failures;

    RenderHost(BooleanSupplier clientThread, BooleanSupplier loadingComplete, ForgeLayer forgeLayer,
            BiConsumer<String, Exception> failures) {
        this.clientThread = Objects.requireNonNull(clientThread);
        this.loadingComplete = Objects.requireNonNull(loadingComplete);
        this.forgeLayer = Objects.requireNonNull(forgeLayer);
        this.failures = Objects.requireNonNull(failures);
        this.registry = new RenderRegistry<>(this::requireClientThread);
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
        if (!contribution.isLive()) return false;
        EmissiveSource source = contribution.source();
        String stage = "world";
        try {
            World world = source.world();
            if (world != null && world != view.world()) return false;
            stage = "shouldDraw";
            if (!source.shouldDraw(view)) return false;
            stage = "write";
            source.write(buffer, view);
            return true;
        } catch (Exception failure) {
            retire(contribution, stage, failure);
            return false;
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
                retire(contribution, "valid", failure);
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
                retire(contribution, "world", failure);
                continue;
            }
            if (bound == world) contribution.close();
        }
    }

    /** Retires a contribution whose source threw, then reports it; a retired contribution's source is not called again. */
    private void retire(Contribution<EmissiveSource> contribution, String stage, Exception failure) {
        contribution.close();
        report("Retired " + contribution + ": its source threw from " + stage + "()", failure);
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
