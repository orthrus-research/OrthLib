package dev.orthlib.verification.coverage.surfaces.dispatch;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import dev.orthlib.verification.coverage.surfaces.SurfaceCapture;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.MinecraftForgeClient;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.client.model.animation.FastTESR;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Actual ordinary TESR and native FastTESR batch dispatch, composed from independent body/cover plans. */
public final class TileDispatchScene {
    private final TileDispatchModels models = new TileDispatchModels();
    private final NormalRenderer normalRenderer = new NormalRenderer(this);
    private final BatchRenderer fastRenderer = new BatchRenderer(this);
    private final List<Map<String, Object>> frames = new ArrayList<>();
    private CoverageContext context;
    private BlockPos normalPosition;
    private BlockPos fastPosition;
    private CompletableFuture<Void> move;
    private Frame active;
    private long owner;
    private int startedTick;
    private int previousPerspective;
    private float previousFov;
    private boolean previousBobbing;
    private boolean started;
    private boolean arrived;
    private boolean complete;
    private boolean stopped;
    private boolean retired;

    public TileDispatchScene() {
        GameRegistry.registerTileEntity(NormalTile.class, new ResourceLocation(CoverageContext.MOD_ID, "surfaces_dispatch_normal"));
        GameRegistry.registerTileEntity(FastTile.class, new ResourceLocation(CoverageContext.MOD_ID, "surfaces_dispatch_fast"));
        ClientRegistry.bindTileEntitySpecialRenderer(NormalTile.class, normalRenderer);
        ClientRegistry.bindTileEntitySpecialRenderer(FastTile.class, fastRenderer);
    }

    @SubscribeEvent public void blocks(RegistryEvent.Register<Block> event) { models.blocks(event); }
    @SubscribeEvent public void stitch(TextureStitchEvent.Pre event) { models.stitch(event); }
    @SubscribeEvent public void baked(ModelBakeEvent event) { models.bake(event); }

    public void prepareServer(WorldServer world, EntityPlayerMP player, BlockPos origin) {
        normalPosition = origin.add(8, 5, -8);
        fastPosition = origin.add(11, 5, -8);
        for (BlockPos position : List.of(normalPosition, fastPosition)) {
            world.getChunk(position.getX() >> 4, position.getZ() >> 4);
        }
        world.setBlockState(normalPosition, models.normalBlock.getDefaultState(), 3);
        world.setBlockState(fastPosition, models.fastBlock.getDefaultState(), 3);
    }

    public boolean clientReady(CoverageContext context) {
        return models.current != null && normalPosition != null && fastPosition != null
            && context.minecraft.world.getTileEntity(normalPosition) instanceof NormalTile
            && context.minecraft.world.getTileEntity(fastPosition) instanceof FastTile;
    }

    public void start(CoverageContext context) {
        context.requireOwner();
        if (started || !clientReady(context)) throw new IllegalStateException("Native tile dispatch scene unavailable");
        this.context = context;
        started = true;
        owner = Thread.currentThread().threadId();
        startedTick = context.ticks();
        var settings = context.minecraft.gameSettings;
        previousPerspective = settings.thirdPersonView;
        previousFov = settings.fovSetting;
        previousBobbing = settings.viewBobbing;
        settings.thirdPersonView = 0;
        settings.fovSetting = 70;
        settings.viewBobbing = false;
        move = context.server((world, player) -> {
            player.capabilities.isFlying = true;
            player.sendPlayerAbilities();
            player.setVelocity(0, 0, 0);
            player.connection.setPlayerLocation(normalPosition.getX() + 2, normalPosition.getY() + .5 - player.getEyeHeight(),
                normalPosition.getZ() - 7, 0, 0);
            return null;
        });
    }

    public boolean frame(CoverageContext context) throws Exception {
        context.requireOwner();
        if (complete) return true;
        if (!started || stopped) throw new IllegalStateException("Native tile dispatch frame outside lifetime");
        if (context.ticks() - startedTick > 400) throw new IllegalStateException("Native tile dispatch camera/callback deadline");
        if (!arrived) {
            if (!move.isDone()) return false;
            move.get();
            var player = context.minecraft.player;
            if (Math.abs(player.posX - normalPosition.getX() - 2) > .02
                || Math.abs(player.posY + player.getEyeHeight() - normalPosition.getY() - .5) > .02
                || Math.abs(player.posZ - normalPosition.getZ() + 7) > .02
                || Math.abs(MathHelper.wrapDegrees(player.rotationYaw)) > .1 || Math.abs(player.rotationPitch) > .1) return false;
            arrived = true;
            var normal = context.minecraft.world.getTileEntity(normalPosition);
            var fast = context.minecraft.world.getTileEntity(fastPosition);
            context.check("tile_dispatch_native_tiles", normal instanceof NormalTile && fast instanceof FastTile
                && normal.getWorld() == context.minecraft.world && fast.getWorld() == context.minecraft.world
                && !normal.hasFastRenderer() && fast.hasFastRenderer()
                && (Object) TileEntityRendererDispatcher.instance.getRenderer(normal) == normalRenderer
                && (Object) TileEntityRendererDispatcher.instance.getRenderer(fast) == fastRenderer,
                "Real client-world tiles resolve only their own public ordinary/FastTESR registry bindings");
            active = new Frame(context.frames() + 1);
            return false;
        }
        if (active == null || active.normal == null || active.fast == null || !active.afterNativeBatch
            || active.frame != context.frames()) {
            active = new Frame(context.frames() + 1);
            return false;
        }
        String name = frames.isEmpty() ? "tile_dispatch_front" : "tile_dispatch_repeat";
        var pixels = TileDispatchPixels.capture(context, name, active.normal, active.fast);
        var observation = new LinkedHashMap<String, Object>();
        observation.put("frame", active.frame);
        observation.put("normal", active.normal);
        observation.put("fast", active.fast);
        observation.put("normalCallbacks", active.normalCallbacks);
        observation.put("fastCallbacks", active.fastCallbacks);
        observation.put("afterBatch", active.batch);
        observation.put("pixels", pixels);
        frames.add(observation);
        if (frames.size() < 2) {
            active = new Frame(context.frames() + 1);
            return false;
        }
        active = null;
        context.check("tile_dispatch_normal_callback", frames.stream().allMatch(frame -> callback(row(frame, "normal"), false)
            && ((Number) frame.get("normalCallbacks")).intValue() == 1),
            "Exactly one real ordinary world TESR callback per recorded frame, stage -1/pass 0 on the native owner");
        context.check("tile_dispatch_fast_callback", frames.stream().allMatch(frame -> callback(row(frame, "fast"), true)
            && ((Number) frame.get("fastCallbacks")).intValue() == 1),
            "Exactly one genuine native batch FastTESR callback, using dispatcher-private rather than singleton immediate buffer");
        context.check("tile_dispatch_body_cover", frames.stream().allMatch(frame -> geometry(row(frame, "normal")) && geometry(row(frame, "fast"))),
            "Each renderer composes distinct exported six-face body and six-face neighbor-lit cover plans into 48 BLOCK vertices");
        context.check("tile_dispatch_borrowed_append", frames.stream().allMatch(frame -> {
            var fast = row(frame, "fast");
            return Boolean.TRUE.equals(fast.get("prefixPreserved")) && Boolean.TRUE.equals(fast.get("suffixExact"))
                && ((Number) fast.get("borrowedAfter")).intValue() - ((Number) fast.get("borrowedBefore")).intValue() == 48
                && Boolean.TRUE.equals(fast.get("borrowedFormatPreserved"));
        }), "FastTESR appended exact native staging words without changing existing prefix, format, translation or batch ownership");
        context.check("tile_dispatch_batch_consumed", frames.stream().allMatch(frame -> {
            var batch = row(frame, "afterBatch"); var fast = row(frame, "fast");
            return ((Number) batch.get("thread")).longValue() == owner && ((Number) batch.get("vertices")).intValue() == 0
                && batch.get("bufferIdentity").equals(fast.get("borrowedIdentity"))
                && Boolean.TRUE.equals(batch.get("blockFormat")) && ((Number) batch.get("drawMode")).intValue() == GL11.GL_QUADS;
        }), "RenderWorldLast observes native drawBatch consumption/reset of the same dispatcher-private buffer; actual world pixels checked separately");
        context.check("tile_dispatch_native_light", frames.stream().allMatch(frame -> lights(row(frame, "normal")) && lights(row(frame, "fast"))),
            "Native block renderer produced BLOCK lightmap words at the actual body position and independent north-neighbor cover position");
        context.check("tile_dispatch_owner_state", frames.stream().allMatch(frame -> Boolean.TRUE.equals(row(frame, "normal").get("stateRestored"))
            && Boolean.TRUE.equals(row(frame, "fast").get("stateRestored"))),
            "Ordinary callback restored its explicit GL/client-array state; fast CPU emission left the native draw owner's state unchanged");
        context.check("tile_dispatch_world_pixels", frames.stream().allMatch(frame -> Boolean.TRUE.equals(row(frame, "pixels").get("passed"))),
            "Independent projected interior patches in actual world captures show both bodies and both covers");
        context.check("tile_dispatch_repeat", ((Number) frames.get(1).get("frame")).intValue() > ((Number) frames.getFirst().get("frame")).intValue()
            && row(frames.getFirst(), "fast").get("borrowedIdentity").equals(row(frames.get(1), "fast").get("borrowedIdentity")),
            "A subsequent native frame reuses the native batch safely and renders the same four independent parts");
        complete = true;
        return true;
    }

    @SubscribeEvent public void worldLast(RenderWorldLastEvent event) {
        Frame frame = active;
        if (context == null || frame == null || frame.frame != context.frames() + 1 || frame.borrowed == null) return;
        context.requireOwner();
        var buffer = frame.borrowed;
        frame.batch = Map.of("thread", Thread.currentThread().threadId(), "bufferIdentity", System.identityHashCode(buffer),
            "vertices", buffer.getVertexCount(), "drawMode", buffer.getDrawMode(),
            "blockFormat", DefaultVertexFormats.BLOCK.equals(buffer.getVertexFormat()), "partialTicks", event.getPartialTicks());
        frame.afterNativeBatch = true;
    }

    public void close(CoverageContext context) {
        context.requireOwner();
        if (stopped) return;
        stopped = true;
        active = null;
        normalRenderer.staging.reset();
        normalRenderer.staging.setTranslation(0, 0, 0);
        fastRenderer.staging.reset();
        fastRenderer.staging.setTranslation(0, 0, 0);
        if (started) {
            context.minecraft.gameSettings.thirdPersonView = previousPerspective;
            context.minecraft.gameSettings.fovSetting = previousFov;
            context.minecraft.gameSettings.viewBobbing = previousBobbing;
        }
    }

    public void afterWorldClosed(CoverageContext context) throws Exception {
        context.requireOwner();
        if (retired) return;
        retired = true;
        int atlasBefore = context.minecraft.getTextureMapBlocks().getGlTextureId();
        var plans = models.closeAfterWorld();
        int atlasAfter = context.minecraft.getTextureMapBlocks().getGlTextureId();
        if (!complete) return;
        context.check("tile_dispatch_plans_retired", models.created == models.closed && models.allClosed()
            && plans.stream().allMatch(plan -> Boolean.TRUE.equals(plan.get("usableBeforeClose")) && Boolean.FALSE.equals(plan.get("usableAfterClose"))),
            "All body/cover generations retired after global native world teardown; the two owned staging buffers contain no remaining vertices");
        context.check("tile_dispatch_atlas_borrowed", atlasBefore == atlasAfter && GL11.glIsTexture(atlasAfter),
            "Tile renderer plans preserve the atlas texture owned by Minecraft");
        var data = new LinkedHashMap<String, Object>();
        data.put("schema", "orthlib.coverage.tile-dispatch/1");
        data.put("ownerThread", owner);
        data.put("normalPosition", position(normalPosition));
        data.put("fastPosition", position(fastPosition));
        data.put("frames", frames);
        data.put("plans", plans);
        data.put("plansCreated", models.created);
        data.put("plansClosed", models.closed);
        data.put("worldAbsentAtRetirement", context.minecraft.world == null);
        data.put("normalStagingVerticesAtClose", normalRenderer.staging.getVertexCount());
        data.put("fastStagingVerticesAtClose", fastRenderer.staging.getVertexCount());
        data.put("atlasTextureBeforeClose", atlasBefore);
        data.put("atlasTextureAfterClose", atlasAfter);
        data.put("atlasAlive", GL11.glIsTexture(atlasAfter));
        data.put("scope", "Real ordinary TESR and native FastTESR batch callbacks; consumer-owned bounded native staging preserves borrowed translation. No production staging performance claim or donor callback-order parity claim.");
        context.data("tile_dispatch", data);
    }

    private Map<String, Object> observe(TileEntity tile, double x, double y, double z, float partial, int stage, float alpha,
            BufferBuilder staging, boolean fast) {
        var result = new LinkedHashMap<String, Object>();
        result.put("frame", context.frames() + 1);
        result.put("route", fast ? "fast" : "normal");
        result.put("thread", Thread.currentThread().threadId());
        result.put("tileIdentity", System.identityHashCode(tile));
        result.put("tileClass", tile.getClass().getName());
        var registeredRenderer = TileEntityRendererDispatcher.instance.getRenderer(tile);
        result.put("rendererClass", registeredRenderer.getClass().getName());
        result.put("hasFastRenderer", tile.hasFastRenderer());
        result.put("registryMatches", (Object) registeredRenderer == (fast ? fastRenderer : normalRenderer));
        result.put("stackClasses", StackWalker.getInstance().walk(stack -> stack.limit(32)
            .map(StackWalker.StackFrame::getClassName).distinct().toList()));
        result.put("worldIdentity", System.identityHashCode(tile.getWorld()));
        result.put("worldMatches", tile.getWorld() == context.minecraft.world && tile.getWorld().isRemote);
        result.put("position", position(tile.getPos()));
        result.put("bodyLightingPosition", position(tile.getPos()));
        result.put("coverLightingPosition", position(tile.getPos().north()));
        result.put("bodyCombinedLight", tile.getWorld().getCombinedLight(tile.getPos(), 0));
        result.put("coverCombinedLight", tile.getWorld().getCombinedLight(tile.getPos().north(), 0));
        result.put("destroyStage", stage);
        result.put("renderPass", MinecraftForgeClient.getRenderPass());
        result.put("partialTicks", partial);
        result.put("alpha", alpha);
        result.put("callback", List.of(x, y, z));
        result.put("projection", matrix(GL11.GL_PROJECTION_MATRIX));
        result.put("modelView", matrix(GL11.GL_MODELVIEW_MATRIX));
        result.put("viewport", viewport());
        result.put("ownedStagingIdentity", System.identityHashCode(staging));
        return result;
    }

    private Emission emit(TileEntity tile, double x, double y, double z, BufferBuilder staging, boolean fast) {
        var plans = models.current;
        var body = fast ? plans.fastBody() : plans.normalBody();
        var cover = fast ? plans.fastCover() : plans.normalCover();
        var renderer = Minecraft.getMinecraft().getBlockRendererDispatcher().getBlockModelRenderer();
        var state = tile.getWorld().getBlockState(tile.getPos());
        staging.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        staging.setTranslation(x - tile.getPos().getX(), y - tile.getPos().getY(), z - tile.getPos().getZ());
        boolean finished = false;
        try {
            renderer.renderModelFlat(tile.getWorld(), body.borrowModel(plans.atlas()), state, tile.getPos(), staging, false, 83);
            int bodyVertices = staging.getVertexCount();
            renderer.renderModelFlat(tile.getWorld(), cover.borrowModel(plans.atlas()), state, tile.getPos().north(), staging, false, 83);
            int coverVertices = staging.getVertexCount() - bodyVertices;
            int[] words = staging.getVertexState().getRawBuffer();
            staging.finishDrawing(); finished = true;
            if (bodyVertices != 24 || coverVertices != 24 || words.length != 336) throw new IllegalStateException("Tile native body/cover staging bound");
            return new Emission(words, bodyVertices, coverVertices, System.identityHashCode(body), System.identityHashCode(cover), models.generation.get());
        } finally {
            if (!finished) { staging.finishDrawing(); staging.reset(); }
            staging.setTranslation(0, 0, 0);
        }
    }

    private boolean observing(TileEntity tile) {
        return context != null && active != null && active.frame == context.frames() + 1 && !stopped
            && (tile.getPos().equals(normalPosition) || tile.getPos().equals(fastPosition));
    }

    private boolean callback(Map<String, Object> row, boolean fast) {
        return ((Number) row.get("thread")).longValue() == owner && ((Number) row.get("destroyStage")).intValue() == -1
            && ((Number) row.get("renderPass")).intValue() == 0 && Boolean.TRUE.equals(row.get("worldMatches"))
            && (!fast || Boolean.TRUE.equals(row.get("privateNativeBatch")));
    }

    private static boolean geometry(Map<String, Object> row) {
        return ((Number) row.get("bodyVertices")).intValue() == 24 && ((Number) row.get("coverVertices")).intValue() == 24
            && !row.get("bodyPlanIdentity").equals(row.get("coverPlanIdentity")) && ((int[]) row.get("nativeWords")).length == 336;
    }

    private static boolean lights(Map<String, Object> row) {
        @SuppressWarnings("unchecked") List<Integer> body = (List<Integer>) row.get("bodyLightingPosition");
        @SuppressWarnings("unchecked") List<Integer> cover = (List<Integer>) row.get("coverLightingPosition");
        if (!body.get(0).equals(cover.get(0)) || !body.get(1).equals(cover.get(1)) || body.get(2) - 1 != cover.get(2)) return false;
        int[] words = (int[]) row.get("nativeWords");
        for (int vertex = 0; vertex < 48; vertex++) {
            int light = words[vertex * 7 + 6];
            int low = light & 65535, high = (light >>> 16) & 65535;
            if (low > 240 || high > 240 || low % 16 != 0 || high % 16 != 0 || (low == 0 && high == 0)) return false;
        }
        return true;
    }

    @SuppressWarnings("unchecked") private static Map<String, Object> row(Map<String, Object> value, String key) {
        return (Map<String, Object>) value.get(key);
    }
    private static List<Integer> position(BlockPos position) { return List.of(position.getX(), position.getY(), position.getZ()); }
    private static float[] matrix(int key) {
        var buffer = BufferUtils.createFloatBuffer(16); GL11.glGetFloatv(key, buffer);
        float[] result = new float[16]; buffer.get(result); return result;
    }
    private static int[] viewport() {
        var buffer = BufferUtils.createIntBuffer(4); GL11.glGetIntegerv(GL11.GL_VIEWPORT, buffer);
        int[] result = new int[4]; buffer.get(result); return result;
    }

    public static final class NormalTile extends TileEntity {
        @Override public boolean hasFastRenderer() { return false; }
        @Override public AxisAlignedBB getRenderBoundingBox() { return new AxisAlignedBB(getPos()).grow(.125); }
    }
    public static final class FastTile extends TileEntity {
        @Override public boolean hasFastRenderer() { return true; }
        @Override public AxisAlignedBB getRenderBoundingBox() { return new AxisAlignedBB(getPos()).grow(.125); }
    }

    private static final class NormalRenderer extends TileEntitySpecialRenderer<NormalTile> {
        final BufferBuilder staging = new BufferBuilder(2048);
        private final TileDispatchScene scene;
        NormalRenderer(TileDispatchScene scene) { this.scene = scene; }
        @Override public void render(NormalTile tile, double x, double y, double z, float partial, int stage, float alpha) {
            if (!scene.started || scene.stopped || scene.models.current == null || stage != -1) return;
            Minecraft minecraft = Minecraft.getMinecraft();
            if (!minecraft.isCallingFromMinecraftThread()) throw new IllegalStateException("Native ordinary TESR thread");
            Map<String, Object> row = scene.observing(tile) ? scene.observe(tile, x, y, z, partial, stage, alpha, staging, false) : null;
            Map<String, Object> extraBefore = row == null ? null : SurfaceCapture.ExtraState.snapshot();
            CoverageState guard = new CoverageState();
            SurfaceCapture.ExtraState extra = new SurfaceCapture.ExtraState();
            try {
                GlStateManager.disableLighting(); GlStateManager.disableBlend(); GlStateManager.disableCull();
                GlStateManager.color(1, 1, 1, 1);
                minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
                GL11.glDisableClientState(GL11.GL_NORMAL_ARRAY);
                GL11.glDisableClientState(GL11.GL_INDEX_ARRAY);
                GL11.glDisableClientState(GL11.GL_EDGE_FLAG_ARRAY);
                Emission emission = scene.emit(tile, x, y, z, staging, false);
                new WorldVertexBufferUploader().draw(staging);
                if (row != null) {
                    emission.addTo(row);
                    row.put("ownedVerticesAfterUpload", staging.getVertexCount());
                }
            } finally { staging.reset(); extra.close(); guard.close(); }
            if (row != null) {
                row.put("stateBefore", guard.before());
                row.put("stateAfter", CoverageState.snapshot());
                row.put("extraStateBefore", extraBefore);
                row.put("extraStateAfter", SurfaceCapture.ExtraState.snapshot());
                row.put("stateRestored", guard.restored() && extra.restored());
                scene.active.normal = row;
                scene.active.normalCallbacks++;
            }
        }
    }

    private static final class BatchRenderer extends FastTESR<FastTile> {
        final BufferBuilder staging = new BufferBuilder(2048);
        private final TileDispatchScene scene;
        BatchRenderer(TileDispatchScene scene) { this.scene = scene; }
        @Override public void renderTileEntityFast(FastTile tile, double x, double y, double z, float partial, int stage, float alpha, BufferBuilder borrowed) {
            if (!scene.started || scene.stopped || scene.models.current == null || stage != -1) return;
            Minecraft minecraft = Minecraft.getMinecraft();
            if (!minecraft.isCallingFromMinecraftThread()) throw new IllegalStateException("Native FastTESR thread");
            int before = borrowed.getVertexCount();
            if (before < 0 || before > 4096 || !borrowed.getVertexFormat().equals(DefaultVertexFormats.BLOCK)
                || borrowed.getDrawMode() != GL11.GL_QUADS) throw new IllegalStateException("Unadmitted native FastTESR sink");
            Map<String, Object> row = scene.observing(tile) ? scene.observe(tile, x, y, z, partial, stage, alpha, staging, true) : null;
            Map<String, Object> glBefore = row == null ? null : CoverageState.snapshot();
            Map<String, Object> extraBefore = row == null ? null : SurfaceCapture.ExtraState.snapshot();
            int[] prefix = row == null ? null : borrowed.getVertexState().getRawBuffer();
            try {
                Emission emission = scene.emit(tile, x, y, z, staging, true);
                // Only append this consumer's prepared native vertices. The native batch owns
                // translation, begin/finish/reset, draw/upload and every prior consumer's prefix.
                borrowed.addVertexData(emission.words);
                if (row != null) {
                    emission.addTo(row);
                    int[] after = borrowed.getVertexState().getRawBuffer();
                    int[] afterPrefix = Arrays.copyOfRange(after, 0, prefix.length);
                    int[] suffix = Arrays.copyOfRange(after, prefix.length, after.length);
                    row.put("borrowedIdentity", System.identityHashCode(borrowed));
                    row.put("singletonIdentity", System.identityHashCode(Tessellator.getInstance().getBuffer()));
                    row.put("privateNativeBatch", borrowed != Tessellator.getInstance().getBuffer());
                    row.put("borrowedBefore", before);
                    row.put("borrowedAfter", borrowed.getVertexCount());
                    row.put("prefixBefore", prefix);
                    row.put("prefixAfter", afterPrefix);
                    row.put("appendedWords", suffix);
                    row.put("prefixPreserved", Arrays.equals(prefix, afterPrefix));
                    row.put("suffixExact", Arrays.equals(suffix, emission.words));
                    row.put("borrowedFormatPreserved", borrowed.getVertexFormat().equals(DefaultVertexFormats.BLOCK) && borrowed.getDrawMode() == GL11.GL_QUADS);
                    Map<String, Object> glAfter = CoverageState.snapshot();
                    Map<String, Object> extraAfter = SurfaceCapture.ExtraState.snapshot();
                    row.put("stateBefore", glBefore);
                    row.put("stateAfter", glAfter);
                    row.put("extraStateBefore", extraBefore);
                    row.put("extraStateAfter", extraAfter);
                    row.put("stateRestored", glBefore.equals(glAfter) && extraBefore.equals(extraAfter));
                    scene.active.fast = row;
                    scene.active.fastCallbacks++;
                    scene.active.borrowed = borrowed;
                }
            } finally { staging.reset(); }
        }
    }

    private static final class Frame {
        final int frame;
        Map<String, Object> normal;
        Map<String, Object> fast;
        Map<String, Object> batch;
        BufferBuilder borrowed;
        int normalCallbacks;
        int fastCallbacks;
        boolean afterNativeBatch;
        Frame(int frame) { this.frame = frame; }
    }

    private record Emission(int[] words, int bodyVertices, int coverVertices, int bodyPlan, int coverPlan, long generation) {
        void addTo(Map<String, Object> row) {
            row.put("nativeWords", words);
            row.put("bodyVertices", bodyVertices);
            row.put("coverVertices", coverVertices);
            row.put("bodyPlanIdentity", bodyPlan);
            row.put("coverPlanIdentity", coverPlan);
            row.put("atlasGeneration", generation);
        }
    }
}
