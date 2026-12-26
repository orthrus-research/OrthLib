package dev.orthlib.client.render;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.Admission;
import dev.orthlib.api.render.BloomKind;
import dev.orthlib.api.render.BloomKindDefinition;
import dev.orthlib.api.render.Blend;
import dev.orthlib.api.render.Contribution;
import dev.orthlib.api.render.ContributionShape;
import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.api.render.GameLayer;
import dev.orthlib.api.render.InterfaceVersion;
import dev.orthlib.api.render.LayerDefinition;
import dev.orthlib.api.render.LayerRole;
import dev.orthlib.api.render.Primitive;
import dev.orthlib.api.render.ProviderInfo;
import dev.orthlib.api.render.RenderCapability;
import dev.orthlib.api.render.RenderKey;
import dev.orthlib.api.render.RenderProvider;
import dev.orthlib.api.render.RenderSnapshot;
import dev.orthlib.api.render.VertexLayout;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.world.DimensionType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import org.jspecify.annotations.Nullable;

/**
 * Installs a fresh host for one test, with the test's thread as the client thread, Forge's layer kept per thread as
 * Forge keeps it, a switch for mod loading having completed, a recorded fake of the game's drawing, and a failure
 * log; restores the game's host after.
 */
final class RenderFixture {

    /** Forge's current layer, per thread. */
    static final ThreadLocal<@Nullable BlockRenderLayer> FORGE = new ThreadLocal<>();

    static final ContributionShape OPAQUE_QUADS = new ContributionShape(VertexLayout.POSITION_COLOR, Primitive.QUADS, Blend.OPAQUE);
    static final ContributionShape ALPHA_QUADS = new ContributionShape(VertexLayout.POSITION_COLOR, Primitive.QUADS, Blend.ALPHA);
    static final List<RenderCapability> CAPABILITIES =
        List.of(RenderCapability.DECLARED_LAYERS, RenderCapability.EMISSIVE_CONTRIBUTIONS, RenderCapability.BLOOM);

    final List<String> failures = new CopyOnWriteArrayList<>();
    final AtomicBoolean loadingComplete = new AtomicBoolean();
    /** Makes reporting itself fail. */
    volatile boolean reportsFail;
    final FakeDrawing drawing = new FakeDrawing();
    final RenderHost host;
    private final RenderHost game = RenderInterface.host;

    RenderFixture() {
        Thread client = Thread.currentThread();
        host = new RenderHost(() -> Thread.currentThread() == client, loadingComplete::get, new RenderHost.ForgeLayer() {
            @Override
            public @Nullable BlockRenderLayer get() {
                return FORGE.get();
            }

            @Override
            public void set(@Nullable BlockRenderLayer layer) {
                FORGE.set(layer);
            }
        }, drawing, (message, failure) -> {
            if (reportsFail) throw new IllegalStateException("The log is gone");
            failures.add(message);
        });
        RenderInterface.host = host;
        assertNull(ProviderScope.innermost(), "A test starts outside every provider scope");
    }

    /** Restores the game's host; fails if the test left a provider scope open on its thread. */
    void close() {
        try {
            assertNull(ProviderScope.innermost(), "A test closes every provider scope it opens");
        } finally {
            RenderInterface.host = game;
            FORGE.remove();
        }
    }

    RenderSnapshot<IBlockState, EmissiveSource> snapshot() {
        return host.registry.snapshot();
    }

    static <T> T admitted(Admission<T> admission) {
        if (admission instanceof Admission.Admitted<T>(T handle)) return handle;
        throw new AssertionError("Expected an admission, got " + admission);
    }

    static RenderKey key(String path) {
        return new RenderKey("test:" + path);
    }

    static BloomKindDefinition kind(String path) {
        return new BloomKindDefinition(key(path), 1, 0, 0.1f, 0.9f, 1);
    }

    static LayerDefinition emissive(String path, String kind, GameLayer fallback) {
        return new LayerDefinition(key(path), LayerRole.EMISSIVE, fallback, key(kind));
    }

    static LayerDefinition plain(String path, GameLayer fallback) {
        return new LayerDefinition(key(path), LayerRole.PLAIN, fallback, null);
    }

    static BloomKind define(String path) {
        return admitted(RenderInterface.defineBloomKind(kind(path)));
    }

    static DeclaredLayer<IBlockState> declare(LayerDefinition definition) {
        return declare(definition, state -> true);
    }

    static DeclaredLayer<IBlockState> declare(LayerDefinition definition, Predicate<IBlockState> membership) {
        return admitted(RenderInterface.declareLayer(definition, membership));
    }

    static Contribution<EmissiveSource> contribute(ContributionShape shape, BloomKind kind, EmissiveSource source) {
        return admitted(RenderInterface.contribute(shape, kind, source));
    }

    static RenderProvider provider(String name, RenderCapability... capabilities) {
        var info = new ProviderInfo(name, new InterfaceVersion(1, 0), Set.of(capabilities));
        return () -> info;
    }

    /** Registers a provider stating every capability and returns its handle. */
    static ProviderHandle register() {
        return RenderInterface.registerProvider(provider("Test renderer", CAPABILITIES.toArray(RenderCapability[]::new)));
    }

    /** Runs {@code call} on a new thread and returns what it threw, or null. */
    static @Nullable Throwable thrownOnAnotherThread(Callable<?> call) throws InterruptedException {
        var thrown = new AtomicReference<@Nullable Throwable>();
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

    static <T> T onAnotherThread(Callable<T> call) throws InterruptedException {
        var result = new AtomicReference<@Nullable T>();
        Throwable thrown = thrownOnAnotherThread(() -> {
            result.set(call.call());
            return null;
        });
        if (thrown != null) throw new AssertionError("Failed on another thread", thrown);
        return result.get();
    }

    /** Ends the current world pass, as the game does by posting its last world event at the given partial tick. */
    static void endWorldPass(float partialTicks) {
        AbsenceDrawing.worldPassEnd(new RenderWorldLastEvent(null, partialTicks));
    }

    /** Writes one quad, untextured or with blocks-atlas coordinates, as a source does into a buffer begun for it. */
    static void quad(BufferBuilder buffer, boolean textured) {
        for (int corner = 0; corner < 4; corner++) {
            buffer.pos(corner & 1, 0, corner >> 1);
            if (textured) buffer.tex(0.25, 0.5);
            buffer.color(255, 128, 0, 255).endVertex();
        }
    }

    /** An emissive source that counts its calls and fails where told. */
    static final class TestSource implements EmissiveSource {
        volatile boolean valid = true;
        volatile @Nullable World world;
        volatile boolean draw = true;
        volatile @Nullable RuntimeException failValid;
        volatile @Nullable RuntimeException failWorld;
        volatile @Nullable RuntimeException failShouldDraw;
        volatile @Nullable Throwable failWrite;
        /** What the source writes into the buffer it is given, before failing where told. */
        volatile @Nullable Consumer<BufferBuilder> vertices;
        final AtomicInteger validCalls = new AtomicInteger();
        final AtomicInteger shouldDrawCalls = new AtomicInteger();
        final AtomicInteger writeCalls = new AtomicInteger();
        volatile @Nullable BufferBuilder written;
        volatile @Nullable FrameView writtenView;

        TestSource(@Nullable World world) {
            this.world = world;
        }

        @Override
        public boolean valid() {
            validCalls.incrementAndGet();
            if (failValid != null) throw failValid;
            return valid;
        }

        @Override
        public @Nullable World world() {
            if (failWorld != null) throw failWorld;
            return world;
        }

        @Override
        public boolean shouldDraw(FrameView view) {
            shouldDrawCalls.incrementAndGet();
            if (failShouldDraw != null) throw failShouldDraw;
            return draw;
        }

        @Override
        public void write(BufferBuilder buffer, FrameView view) {
            writeCalls.incrementAndGet();
            Consumer<BufferBuilder> writes = vertices;
            if (writes != null) writes.accept(buffer);
            Throwable failure = failWrite;
            if (failure instanceof RuntimeException exception) throw exception;
            if (failure instanceof Error error) throw error;
            written = buffer;
            writtenView = view;
        }
    }

    /**
     * The game's drawing, recorded: the frame it reports, from a client world a test may change or remove; the state
     * each contribution is begun in; the vertex count of each draw and the number of discards; and each restore. Its
     * buffer is a real one, begun and finished as the game's is, so a source that finishes it itself makes the draw
     * throw as the game's does.
     */
    static final class FakeDrawing implements RenderHost.GameDrawing {
        static final double CAMERA_X = 8.5;
        static final double CAMERA_Y = 70.25;
        static final double CAMERA_Z = -12.75;

        final BufferBuilder buffer = new BufferBuilder(256);
        final Entity viewer = viewer();
        volatile @Nullable World world = world(true);
        final List<PlainState> begun = new ArrayList<>();
        final List<Integer> drawn = new ArrayList<>();
        int discarded;
        int restored;

        @Override
        public @Nullable FrameView frame(float partialTicks) {
            World client = world;
            return client == null ? null : new FrameView(partialTicks, CAMERA_X, CAMERA_Y, CAMERA_Z, viewer, client);
        }

        @Override
        public BufferBuilder begin(PlainState state) {
            begun.add(state);
            buffer.begin(state.mode(), state.format());
            return buffer;
        }

        @Override
        public void end(boolean draw) {
            try {
                buffer.finishDrawing();
                if (draw) {
                    drawn.add(buffer.getVertexCount());
                } else {
                    discarded++;
                }
            } finally {
                buffer.reset();
            }
        }

        @Override
        public void restore() {
            restored++;
        }
    }

    /** A world with nothing in it: a client world when {@code remote}, else a server's. */
    static World world(boolean remote) {
        return new EmptyWorld(remote);
    }

    /**
     * The entity a frame is viewed from. Entity's constructor needs the game's registries, which unit tests do not
     * bootstrap, and a frame view only carries its viewer, so the fixture allocates one without running constructors.
     */
    static Entity viewer() {
        try {
            Class<?> unsafe = Class.forName("sun.misc.Unsafe");
            Field instance = unsafe.getDeclaredField("theUnsafe");
            instance.setAccessible(true);
            return (Entity) unsafe.getMethod("allocateInstance", Class.class).invoke(instance.get(null), Viewer.class);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Cannot allocate a viewer", failure);
        }
    }

    private static final class EmptyWorld extends World {
        EmptyWorld(boolean remote) {
            super(null, null, new EmptyProvider(), null, remote);
        }

        @Override
        protected IChunkProvider createChunkProvider() {
            throw new UnsupportedOperationException();
        }

        @Override
        protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            return false;
        }
    }

    private static final class EmptyProvider extends WorldProvider {
        @Override
        public DimensionType getDimensionType() {
            return DimensionType.OVERWORLD;
        }
    }

    private static final class Viewer extends Entity {
        private Viewer(World world) {
            super(world);
        }

        @Override
        protected void entityInit() {}

        @Override
        protected void readEntityFromNBT(NBTTagCompound compound) {}

        @Override
        protected void writeEntityToNBT(NBTTagCompound compound) {}
    }
}
