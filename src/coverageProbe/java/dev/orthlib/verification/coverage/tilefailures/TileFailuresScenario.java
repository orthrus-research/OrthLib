package dev.orthlib.verification.coverage.tilefailures;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageScenario;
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
import net.minecraft.client.shader.Framebuffer;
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
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Native dispatcher exceptions followed by separately observed automatic world recovery frames. */
public final class TileFailuresScenario implements CoverageScenario {
    private static final List<String> CASES = List.of("normal_body", "normal_cover", "fast_body", "fast_cover");
    private final FailureModels models = new FailureModels();
    private final NormalRenderer normalRenderer = new NormalRenderer(this);
    private final BatchRenderer fastRenderer = new BatchRenderer(this);
    private final PrefixRenderer prefixRenderer = new PrefixRenderer(this);
    private final List<Map<String, Object>> cases = new ArrayList<>();
    private CoverageContext context;
    private BlockPos normalPosition;
    private BlockPos fastPosition;
    private BlockPos prefixPosition;
    private CompletableFuture<Void> move;
    private Attempt direct;
    private Recovery recovery;
    private long owner;
    private int worldIdentity;
    private int startedTick;
    private int previousPerspective;
    private float previousFov;
    private boolean previousBobbing;
    private boolean started;
    private boolean arrived;
    private boolean warmed;
    private boolean complete;
    private boolean stopped;
    private boolean retired;

    public TileFailuresScenario() {
        GameRegistry.registerTileEntity(NormalTile.class, new ResourceLocation(CoverageContext.MOD_ID, "tile_failure_normal"));
        GameRegistry.registerTileEntity(FastTile.class, new ResourceLocation(CoverageContext.MOD_ID, "tile_failure_fast"));
        GameRegistry.registerTileEntity(PrefixTile.class, new ResourceLocation(CoverageContext.MOD_ID, "tile_failure_prefix"));
        ClientRegistry.bindTileEntitySpecialRenderer(NormalTile.class, normalRenderer);
        ClientRegistry.bindTileEntitySpecialRenderer(FastTile.class, fastRenderer);
        ClientRegistry.bindTileEntitySpecialRenderer(PrefixTile.class, prefixRenderer);
    }

    @Override public String group() { return "tile_failures"; }
    @SubscribeEvent public void blocks(RegistryEvent.Register<Block> event) { models.blocks(event); }
    @SubscribeEvent public void stitch(TextureStitchEvent.Pre event) { models.stitch(event); }
    @SubscribeEvent public void baked(ModelBakeEvent event) { models.bake(event); }

    @Override public void prepareServer(WorldServer world, EntityPlayerMP player, BlockPos origin) {
        normalPosition = origin.add(8, 5, -8);
        fastPosition = origin.add(11, 5, -8);
        prefixPosition = origin.add(8, 5, -12);
        for (BlockPos pos : List.of(normalPosition, fastPosition, prefixPosition)) world.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
        world.setBlockState(normalPosition, models.normalBlock.getDefaultState(), 3);
        world.setBlockState(fastPosition, models.fastBlock.getDefaultState(), 3);
        world.setBlockState(prefixPosition, models.prefixBlock.getDefaultState(), 3);
    }

    @Override public boolean clientReady(CoverageContext context) {
        return models.current != null && normalPosition != null && fastPosition != null && prefixPosition != null
            && context.minecraft.world.getTileEntity(normalPosition) instanceof NormalTile
            && context.minecraft.world.getTileEntity(fastPosition) instanceof FastTile
            && context.minecraft.world.getTileEntity(prefixPosition) instanceof PrefixTile;
    }

    @Override public void start(CoverageContext context) {
        context.requireOwner();
        if (started || !clientReady(context)) throw new IllegalStateException("Tile failure native scene unavailable");
        this.context = context;
        started = true;
        owner = Thread.currentThread().threadId();
        worldIdentity = System.identityHashCode(context.minecraft.world);
        startedTick = context.ticks();
        var settings = context.minecraft.gameSettings;
        previousPerspective = settings.thirdPersonView;
        previousFov = settings.fovSetting;
        previousBobbing = settings.viewBobbing;
        settings.thirdPersonView = 0;
        settings.fovSetting = 70;
        settings.viewBobbing = false;
        context.observed("caseIds", CASES);
        context.observed("clientThreadId", owner);
        context.observed("worldIdentity", worldIdentity);
        context.observed("scope", "Explicit public dispatcher failure calls after world rendering; the following automatic RenderGlobal frame separately proves ordinary/FastTESR recovery. Consumer-owned staging, not native transaction support.");
        move = context.server((world, player) -> {
            player.capabilities.isFlying = true;
            player.sendPlayerAbilities();
            player.setVelocity(0, 0, 0);
            player.connection.setPlayerLocation(normalPosition.getX() + 2, normalPosition.getY() + .5 - player.getEyeHeight(), normalPosition.getZ() - 7, 0, 0);
            return null;
        });
    }

    @Override public boolean frame(CoverageContext context) throws Exception {
        context.requireOwner();
        if (complete) return true;
        if (!started || stopped || context.ticks() - startedTick > 400) throw new IllegalStateException("Tile failure scene lifetime/deadline");
        if (!arrived) {
            if (!move.isDone()) return false;
            move.get();
            var player = context.minecraft.player;
            if (Math.abs(player.posX - normalPosition.getX() - 2) > .02
                || Math.abs(player.posY + player.getEyeHeight() - normalPosition.getY() - .5) > .02
                || Math.abs(player.posZ - normalPosition.getZ() + 7) > .02
                || Math.abs(MathHelper.wrapDegrees(player.rotationYaw)) > .1 || Math.abs(player.rotationPitch) > .1) return false;
            arrived = true;
            var dispatcher = TileEntityRendererDispatcher.instance;
            context.check("native_tiles", (Object) dispatcher.getRenderer(context.minecraft.world.getTileEntity(normalPosition)) == normalRenderer
                && (Object) dispatcher.getRenderer(context.minecraft.world.getTileEntity(fastPosition)) == fastRenderer
                && (Object) dispatcher.getRenderer(context.minecraft.world.getTileEntity(prefixPosition)) == prefixRenderer,
                "Three real world tiles use their own registered ordinary, FastTESR and prefix-observer renderers");
        }
        if (!warmed) {
            if (recovery == null || recovery.frame != context.frames() || recovery.normal == null || recovery.fast == null || recovery.batch == null) {
                recovery = new Recovery(context.frames() + 1);
                return false;
            }
            var warmup = new LinkedHashMap<String, Object>();
            warmup.put("frame", recovery.frame);
            warmup.put("normal", recovery.normal);
            warmup.put("fast", recovery.fast);
            warmup.put("normalCallbacks", recovery.normalCallbacks);
            warmup.put("fastCallbacks", recovery.fastCallbacks);
            warmup.put("afterBatch", recovery.batch);
            context.observed("warmup", warmup);
            if (!callback(recovery.normal, false) || !callback(recovery.fast, true)
                || recovery.normalCallbacks != 1 || recovery.fastCallbacks != 1) throw new IllegalStateException("Invalid automatic world warmup callbacks");
            warmed = true;
            recovery = null;
        }
        if (recovery == null) {
            runFailure(CASES.get(cases.size()));
            recovery = new Recovery(context.frames() + 1);
            return false;
        }
        if (recovery.frame != context.frames() || recovery.normal == null || recovery.fast == null || recovery.batch == null) {
            var missing = new LinkedHashMap<String, Object>();
            missing.put("expectedFrame", recovery.frame); missing.put("actualFrame", context.frames());
            missing.put("normal", recovery.normal); missing.put("fast", recovery.fast); missing.put("afterBatch", recovery.batch);
            missing.put("normalCallbacks", recovery.normalCallbacks); missing.put("fastCallbacks", recovery.fastCallbacks);
            context.observed("missing_recovery_" + CASES.get(cases.size() - 1), missing);
            throw new IllegalStateException("The first automatic frame following failure did not complete both native tile callbacks");
        }
        String id = CASES.get(cases.size() - 1);
        var row = new LinkedHashMap<String, Object>();
        row.put("frame", recovery.frame);
        row.put("tick", context.ticks());
        row.put("normal", recovery.normal);
        row.put("fast", recovery.fast);
        row.put("normalCallbacks", recovery.normalCallbacks);
        row.put("fastCallbacks", recovery.fastCallbacks);
        row.put("afterBatch", recovery.batch);
        row.put("pixels", FailurePixels.capture(context, "recovery_" + id, recovery.normal, recovery.fast));
        cases.getLast().put("recovery", row);
        context.observed("recovery_" + id, row);
        context.check(id + "_recovery_callbacks", callback(recovery.normal, false) && callback(recovery.fast, true)
            && recovery.normalCallbacks == 1 && recovery.fastCallbacks == 1,
            "Subsequent automatic world frame dispatched both real tiles through RenderGlobal on the owner thread");
        context.check(id + "_recovery_geometry", geometry(recovery.normal) && geometry(recovery.fast)
            && Boolean.TRUE.equals(recovery.fast.get("prefixPreserved")) && Boolean.TRUE.equals(recovery.fast.get("suffixExact"))
            && ((Number) recovery.batch.get("vertices")).intValue() == 0
            && recovery.batch.get("bufferIdentity").equals(recovery.fast.get("borrowedIdentity")),
            "Both body/cover native plans emitted 48 BLOCK vertices and the native batch consumed its exact appended suffix");
        context.check(id + "_recovery_pixels", Boolean.TRUE.equals(map(row, "pixels").get("passed")),
            "Four independently projected body/cover interior patches match the actual next world framebuffer");
        context.check(id + "_recovery_state", Boolean.TRUE.equals(recovery.normal.get("stateRestored"))
            && Boolean.TRUE.equals(recovery.fast.get("stateRestored")), "Valid ordinary and fast callbacks preserved their declared state");
        recovery = null;
        complete = cases.size() == CASES.size();
        return complete;
    }

    /** Invoked only at RenderTick.END, after the native world batch has been consumed. */
    private void runFailure(String id) {
        if (direct != null) throw new IllegalStateException("Reentrant failure batch");
        Attempt attempt = new Attempt(id, context.frames(), context.ticks());
        var dispatcher = TileEntityRendererDispatcher.instance;
        var tile = context.minecraft.world.getTileEntity(attempt.fast ? fastPosition : normalPosition);
        var prefixTile = context.minecraft.world.getTileEntity(prefixPosition);
        CoverageState state = null;
        SurfaceCapture.ExtraState extra = null;
        BatchLightingState lighting = null;
        boolean batch = false;
        Throwable unexpected = null;
        int framebuffer = 0, texture = 0;
        direct = attempt;
        try (Cleanup cleanup = new Cleanup()) {
            state = new CoverageState(); cleanup.add(state::close);
            extra = new SurfaceCapture.ExtraState(); cleanup.add(extra::close);
            lighting = new BatchLightingState(); cleanup.add(lighting::close);
            attempt.row.put("stateBefore", state.before());
            attempt.row.put("extraStateBefore", attempt.extraBefore);
            attempt.row.put("lightingStateBefore", lighting.before());
            Framebuffer target = new Framebuffer(32, 32, false);
            cleanup.add(target::deleteFramebuffer);
            framebuffer = target.framebufferObject;
            texture = target.framebufferTexture;
            target.bindFramebuffer(true);
            state.configure(32);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
            GL11.glDisableClientState(GL11.GL_NORMAL_ARRAY);
            GL11.glDisableClientState(GL11.GL_INDEX_ARRAY);
            GL11.glDisableClientState(GL11.GL_EDGE_FLAG_ARRAY);
            GlStateManager.clearColor(.09F, .13F, .21F, 1);
            GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            GlStateManager.enableBlend();
            GlStateManager.color(.37F, .59F, .83F, .91F);
            try {
                dispatcher.preDrawBatch();
                batch = true;
                attempt.prefixMode = "seed";
                dispatcher.render(prefixTile, 0, 0, 0, 0, -1, 1);
                attempt.prefixMode = "none";
                attempt.row.put("prefixBeforeFailure", words(attempt.borrowed));
                attempt.row.put("callerBeforeDispatch", CoverageState.snapshot());
                try {
                    dispatcher.render(tile, 0, 0, 0, 0, -1, 1);
                } catch (Throwable failure) {
                    attempt.row.put("exception", exception(failure, attempt.failure));
                    if (!contains(failure, attempt.failure)) unexpected = failure;
                }
                attempt.row.put("callerAfterDispatch", CoverageState.snapshot());
                attempt.row.put("prefixAfterFailure", words(attempt.borrowed));
                attempt.prefixMode = "verify";
                dispatcher.render(prefixTile, 0, 0, 0, 0, -1, 1);
                attempt.prefixMode = "none";
                attempt.row.put("prefixAfterVerifier", words(attempt.borrowed));
            } finally {
                if (batch) {
                    attempt.row.put("batchBeforeDraw", buffer(attempt.borrowed));
                    dispatcher.drawBatch(0);
                    attempt.row.put("batchAfterDraw", buffer(attempt.borrowed));
                }
            }
        } finally {
            // Clear callback admission even if a guard constructor or any cleanup action failed.
            direct = null;
            attempt.row.put("framebuffer", framebuffer);
            attempt.row.put("texture", texture);
            attempt.row.put("framebufferAliveAfter", framebuffer != 0 && GL30.glIsFramebuffer(framebuffer));
            attempt.row.put("textureAliveAfter", texture != 0 && GL11.glIsTexture(texture));
            attempt.row.put("stateAfter", CoverageState.snapshot());
            attempt.row.put("extraStateAfter", SurfaceCapture.ExtraState.snapshot());
            attempt.row.put("lightingStateAfter", BatchLightingState.snapshot());
            attempt.row.put("stateRestored", state != null && extra != null && lighting != null && state.restored() && extra.restored() && lighting.restored());
            cases.add(attempt.row);
            context.observed("failure_" + id, new LinkedHashMap<>(attempt.row));
        }
        if (unexpected != null) throw new IllegalStateException("Unexpected native dispatcher failure", unexpected);
        Map<String, Object> failed = attempt.failed;
        context.check(id + "_dispatch", attempt.order.equals(List.of("seed", "failure", "verify"))
            && attempt.row.containsKey("exception") && Boolean.TRUE.equals(map(attempt.row, "exception").get("exactCause"))
            && "net.minecraft.util.ReportedException".equals(map(attempt.row, "exception").get("wrapper")),
            "The public native dispatcher wrapped the exact injected callback failure between distinct seed and verifier callbacks");
        int expectedVertices = attempt.body ? 24 : 48;
        context.check(id + "_stage", failed != null && ((Number) failed.get("stagingVerticesAtFailure")).intValue() == expectedVertices
            && ((int[]) failed.get("stagingWordsAtFailure")).length == expectedVertices * 7
            && ((Number) failed.get("stagingVerticesAfterCleanup")).intValue() == 0
            && ((int[]) failed.get("stagingWordsAfterCleanup")).length == 0,
            "Failure followed the declared actual native stage; bounded owned staging was discarded before upload or borrowed append");
        int[] prefix = (int[]) attempt.row.get("prefixBeforeFailure");
        context.check(id + "_prefix", prefix.length == 168
            && Arrays.equals(prefix, (int[]) attempt.row.get("prefixAfterFailure"))
            && Arrays.equals(prefix, (int[]) attempt.row.get("prefixAfterVerifier")),
            "A preceding registered native FastTESR contributed a nonempty 24-vertex prefix that survived the exception exactly");
        context.check(id + "_state", failed != null && Boolean.TRUE.equals(failed.get("stateRestored"))
            && attempt.row.get("callerBeforeDispatch").equals(attempt.row.get("callerAfterDispatch"))
            && Boolean.TRUE.equals(attempt.row.get("stateRestored")),
            "Immediate callback cleanup and enclosing native batch cleanup restore the full explicitly touched state");
        context.check(id + "_batch", ((Number) map(attempt.row, "batchBeforeDraw").get("vertices")).intValue() == 24
            && ((Number) map(attempt.row, "batchAfterDraw").get("vertices")).intValue() == 0
            && !Boolean.TRUE.equals(attempt.row.get("framebufferAliveAfter")) && !Boolean.TRUE.equals(attempt.row.get("textureAliveAfter")),
            "Native drawBatch alone consumed the preserved prefix; the fixture retired its private framebuffer and attachment");
    }

    @SubscribeEvent public void worldLast(RenderWorldLastEvent event) {
        if (context == null || recovery == null || recovery.frame != context.frames() + 1 || recovery.borrowed == null) return;
        var row = new LinkedHashMap<>(buffer(recovery.borrowed));
        row.put("thread", Thread.currentThread().threadId());
        row.put("partialTicks", event.getPartialTicks());
        recovery.batch = row;
    }

    private Map<String, Object> observe(TileEntity tile, String route, double x, double y, double z, float partial, int stage, float alpha, BufferBuilder staging) {
        var row = new LinkedHashMap<String, Object>();
        row.put("frame", direct == null ? context.frames() + 1 : context.frames());
        row.put("route", route);
        row.put("thread", Thread.currentThread().threadId());
        row.put("tileIdentity", System.identityHashCode(tile));
        row.put("tileClass", tile.getClass().getName());
        var renderer = TileEntityRendererDispatcher.instance.getRenderer(tile);
        row.put("rendererClass", renderer.getClass().getName());
        row.put("hasFastRenderer", tile.hasFastRenderer());
        row.put("registryMatches", (Object) renderer == (route.equals("normal") ? normalRenderer : route.equals("fast") ? fastRenderer : prefixRenderer));
        var stack = StackWalker.getInstance().walk(frames -> frames.limit(48)
            .map(frame -> Map.of("class", frame.getClassName(), "method", frame.getMethodName())).toList());
        row.put("stack", stack);
        row.put("stackClasses", stack.stream().map(frame -> frame.get("class")).toList());
        row.put("worldIdentity", System.identityHashCode(tile.getWorld()));
        row.put("worldMatches", tile.getWorld() == context.minecraft.world && tile.getWorld().isRemote);
        row.put("position", position(tile.getPos()));
        row.put("bodyLightingPosition", position(tile.getPos()));
        row.put("coverLightingPosition", position(tile.getPos().north()));
        row.put("bodyCombinedLight", tile.getWorld().getCombinedLight(tile.getPos(), 0));
        row.put("coverCombinedLight", tile.getWorld().getCombinedLight(tile.getPos().north(), 0));
        row.put("destroyStage", stage);
        row.put("renderPass", MinecraftForgeClient.getRenderPass());
        row.put("partialTicks", partial);
        row.put("alpha", alpha);
        row.put("callback", List.of(x, y, z));
        row.put("projection", matrix(GL11.GL_PROJECTION_MATRIX));
        row.put("modelView", matrix(GL11.GL_MODELVIEW_MATRIX));
        row.put("viewport", viewport());
        row.put("ownedStagingIdentity", System.identityHashCode(staging));
        return row;
    }

    private Emission emit(TileEntity tile, double x, double y, double z, BufferBuilder staging, boolean fast, Map<String, Object> row, boolean prefixOnly) {
        var plans = models.current;
        var body = fast ? plans.fastBody() : plans.normalBody();
        var cover = fast ? plans.fastCover() : plans.normalCover();
        var renderer = Minecraft.getMinecraft().getBlockRendererDispatcher().getBlockModelRenderer();
        var state = tile.getWorld().getBlockState(tile.getPos());
        if (row != null) {
            row.put("bodyPlanIdentity", System.identityHashCode(body));
            row.put("coverPlanIdentity", System.identityHashCode(cover));
            row.put("atlasGeneration", models.generation.get());
        }
        staging.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        staging.setTranslation(x - tile.getPos().getX(), y - tile.getPos().getY(), z - tile.getPos().getZ());
        boolean finished = false;
        try {
            renderer.renderModelFlat(tile.getWorld(), body.borrowModel(plans.atlas()), state, tile.getPos(), staging, false, 83);
            int bodyVertices = staging.getVertexCount();
            if (!prefixOnly) injectAt(true, staging, row);
            if (!prefixOnly) renderer.renderModelFlat(tile.getWorld(), cover.borrowModel(plans.atlas()), state, tile.getPos().north(), staging, false, 83);
            int coverVertices = staging.getVertexCount() - bodyVertices;
            if (!prefixOnly) injectAt(false, staging, row);
            int[] words = words(staging);
            staging.finishDrawing();
            finished = true;
            if (bodyVertices != 24 || coverVertices != (prefixOnly ? 0 : 24)) throw new IllegalStateException("Tile failure native stage bound");
            return new Emission(words, bodyVertices, coverVertices, System.identityHashCode(body), System.identityHashCode(cover), models.generation.get());
        } finally {
            if (!finished) { staging.finishDrawing(); staging.reset(); }
            staging.setTranslation(0, 0, 0);
        }
    }

    private void injectAt(boolean body, BufferBuilder staging, Map<String, Object> row) {
        if (direct == null || direct.body != body || row != direct.failed) return;
        row.put("failurePoint", body ? "after_body_native_stage" : "after_cover_native_stage_before_commit");
        row.put("stagingVerticesAtFailure", staging.getVertexCount());
        row.put("stagingWordsAtFailure", words(staging));
        row.put("stagingBodyVerticesAtFailure", 24);
        row.put("stagingCoverVerticesAtFailure", body ? 0 : 24);
        row.put("stateAtFailure", CoverageState.snapshot());
        row.put("extraStateAtFailure", SurfaceCapture.ExtraState.snapshot());
        throw direct.failure;
    }

    private boolean observing() { return direct != null || recovery != null && recovery.frame == context.frames() + 1; }
    private boolean enabled(int stage) { return started && !stopped && models.current != null && stage == -1; }
    private void record(Map<String, Object> row, boolean fast, BufferBuilder borrowed) {
        if (row == null) return;
        if (direct != null) { direct.failed = row; direct.row.put("failure", row); }
        else if (recovery != null) {
            if (fast) { recovery.fast = row; recovery.fastCallbacks++; recovery.borrowed = borrowed; }
            else { recovery.normal = row; recovery.normalCallbacks++; }
        }
    }

    private boolean callback(Map<String, Object> row, boolean fast) {
        @SuppressWarnings("unchecked") List<String> stack = (List<String>) row.get("stackClasses");
        return ((Number) row.get("thread")).longValue() == owner && ((Number) row.get("destroyStage")).intValue() == -1
            && ((Number) row.get("renderPass")).intValue() == 0 && Boolean.TRUE.equals(row.get("worldMatches"))
            && Boolean.TRUE.equals(row.get("registryMatches")) && stack.contains("net.minecraft.client.renderer.RenderGlobal")
            && stack.contains("net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher")
            && (!fast || Boolean.TRUE.equals(row.get("privateNativeBatch")));
    }
    private static boolean geometry(Map<String, Object> row) {
        return ((Number) row.get("bodyVertices")).intValue() == 24 && ((Number) row.get("coverVertices")).intValue() == 24
            && ((int[]) row.get("nativeWords")).length == 336 && !row.get("bodyPlanIdentity").equals(row.get("coverPlanIdentity"));
    }

    @Override public void close(CoverageContext context) {
        context.requireOwner();
        if (stopped) return;
        stopped = true;
        recovery = null;
        direct = null;
        for (BufferBuilder staging : List.of(normalRenderer.staging, fastRenderer.staging, prefixRenderer.staging)) {
            staging.reset(); staging.setTranslation(0, 0, 0);
        }
        if (started) {
            context.minecraft.gameSettings.thirdPersonView = previousPerspective;
            context.minecraft.gameSettings.fovSetting = previousFov;
            context.minecraft.gameSettings.viewBobbing = previousBobbing;
        }
    }

    @Override public void afterWorldClosed(CoverageContext context) throws Exception {
        context.requireOwner();
        if (retired) return;
        retired = true;
        int atlasBefore = context.minecraft.getTextureMapBlocks().getGlTextureId();
        var plans = models.closeAfterWorld();
        int atlasAfter = context.minecraft.getTextureMapBlocks().getGlTextureId();
        if (!complete) return;
        var data = new LinkedHashMap<String, Object>();
        data.put("schema", "orthlib.coverage.tile-failures/1");
        data.put("ownerThread", owner);
        data.put("worldIdentity", worldIdentity);
        data.put("normalPosition", position(normalPosition));
        data.put("fastPosition", position(fastPosition));
        data.put("prefixPosition", position(prefixPosition));
        data.put("cases", cases);
        data.put("plans", plans);
        data.put("plansCreated", models.created);
        data.put("plansClosed", models.closed);
        data.put("worldAbsentAtRetirement", context.minecraft.world == null);
        data.put("stagingVerticesAtClose", List.of(normalRenderer.staging.getVertexCount(), fastRenderer.staging.getVertexCount(), prefixRenderer.staging.getVertexCount()));
        data.put("atlasTextureBeforeClose", atlasBefore);
        data.put("atlasTextureAfterClose", atlasAfter);
        data.put("atlasAlive", GL11.glIsTexture(atlasAfter));
        var sprite = context.minecraft.getTextureMapBlocks().getAtlasSprite(FailureModels.SPRITE.toString());
        data.put("sprite", Map.of("name", sprite.getIconName(), "minU", sprite.getMinU(), "maxU", sprite.getMaxU(), "minV", sprite.getMinV(), "maxV", sprite.getMaxV()));
        data.put("scope", "Four explicit public native dispatcher failure calls; four subsequent automatic world recovery frames. Consumer staging prevents partial append, native dispatcher owns batch lifecycle. No native transactional renderer or owner migration claim.");
        context.data("tile_failures", data);
        context.check("plans_retired", models.created == models.closed && models.allClosed()
            && plans.stream().allMatch(plan -> Boolean.TRUE.equals(plan.get("usableBeforeClose")) && Boolean.FALSE.equals(plan.get("usableAfterClose"))),
            "Every owned CPU plan retired after native world teardown");
        context.check("atlas_borrowed", atlasBefore == atlasAfter && GL11.glIsTexture(atlasAfter), "Minecraft retains its borrowed atlas texture");
    }

    private static int[] words(BufferBuilder buffer) { return buffer.getVertexState().getRawBuffer(); }
    private static Map<String, Object> buffer(BufferBuilder buffer) {
        if (buffer == null) return Map.of("absent", true);
        return Map.of("bufferIdentity", System.identityHashCode(buffer), "vertices", buffer.getVertexCount(),
            "drawMode", buffer.getDrawMode(), "blockFormat", DefaultVertexFormats.BLOCK.equals(buffer.getVertexFormat()),
            "words", words(buffer), "privateNativeBatch", buffer != Tessellator.getInstance().getBuffer());
    }
    private static boolean contains(Throwable wrapper, Throwable expected) {
        for (int i = 0; wrapper != null && i < 16; i++, wrapper = wrapper.getCause()) if (wrapper == expected) return true;
        return false;
    }
    private static Map<String, Object> exception(Throwable wrapper, Throwable expected) {
        var causes = new ArrayList<Map<String, Object>>();
        for (Throwable value = wrapper; value != null && causes.size() < 16; value = value.getCause()) {
            var row = new LinkedHashMap<String, Object>();
            row.put("class", value.getClass().getName()); row.put("message", value.getMessage()); row.put("injectedIdentity", value == expected);
            causes.add(row);
        }
        return Map.of("wrapper", wrapper.getClass().getName(), "causes", causes, "exactCause", contains(wrapper, expected));
    }
    @SuppressWarnings("unchecked") private static Map<String, Object> map(Map<String, Object> parent, String key) { return (Map<String, Object>) parent.get(key); }
    private static List<Integer> position(BlockPos position) { return List.of(position.getX(), position.getY(), position.getZ()); }
    private static float[] matrix(int key) {
        var data = BufferUtils.createFloatBuffer(16); GL11.glGetFloatv(key, data); float[] result = new float[16]; data.get(result); return result;
    }
    private static int[] viewport() {
        var data = BufferUtils.createIntBuffer(4); GL11.glGetIntegerv(GL11.GL_VIEWPORT, data); int[] result = new int[4]; data.get(result); return result;
    }

    public static final class NormalTile extends TileEntity {
        @Override public boolean hasFastRenderer() { return false; }
        @Override public AxisAlignedBB getRenderBoundingBox() { return new AxisAlignedBB(getPos()).grow(.125); }
    }
    public static final class FastTile extends TileEntity {
        @Override public boolean hasFastRenderer() { return true; }
        @Override public AxisAlignedBB getRenderBoundingBox() { return new AxisAlignedBB(getPos()).grow(.125); }
    }
    public static final class PrefixTile extends TileEntity {
        @Override public boolean hasFastRenderer() { return true; }
        @Override public AxisAlignedBB getRenderBoundingBox() { return new AxisAlignedBB(getPos()).grow(.125); }
    }

    private static final class NormalRenderer extends TileEntitySpecialRenderer<NormalTile> {
        final BufferBuilder staging = new BufferBuilder(2048);
        private final TileFailuresScenario scene;
        NormalRenderer(TileFailuresScenario scene) { this.scene = scene; }
        @Override public void render(NormalTile tile, double x, double y, double z, float partial, int stage, float alpha) {
            if (!scene.enabled(stage)) return;
            scene.context.requireOwner();
            Map<String, Object> row = scene.observing() ? scene.observe(tile, "normal", x, y, z, partial, stage, alpha, staging) : null;
            if (scene.direct != null) { scene.direct.order.add("failure"); scene.direct.failed = row; }
            Map<String, Object> extraBefore = row == null ? null : SurfaceCapture.ExtraState.snapshot();
            CoverageState guard = null;
            SurfaceCapture.ExtraState extra = null;
            try (Cleanup cleanup = new Cleanup()) {
                guard = new CoverageState(); cleanup.add(guard::close);
                extra = new SurfaceCapture.ExtraState(); cleanup.add(extra::close);
                cleanup.add(staging::reset);
                GlStateManager.disableLighting(); GlStateManager.disableBlend(); GlStateManager.disableCull(); GlStateManager.color(1, 1, 1, 1);
                Minecraft.getMinecraft().getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0); GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
                GL11.glDisableClientState(GL11.GL_NORMAL_ARRAY); GL11.glDisableClientState(GL11.GL_INDEX_ARRAY); GL11.glDisableClientState(GL11.GL_EDGE_FLAG_ARRAY);
                Emission emission = scene.emit(tile, x, y, z, staging, false, row, false);
                new WorldVertexBufferUploader().draw(staging);
                if (row != null) { emission.addTo(row); row.put("ownedVerticesAfterUpload", staging.getVertexCount()); }
            } finally {
                if (row != null) {
                    row.put("stagingVerticesAfterCleanup", staging.getVertexCount()); row.put("stagingWordsAfterCleanup", words(staging));
                    row.put("stateBefore", guard == null ? null : guard.before()); row.put("stateAfter", CoverageState.snapshot());
                    row.put("extraStateBefore", extraBefore); row.put("extraStateAfter", SurfaceCapture.ExtraState.snapshot());
                    row.put("stateRestored", guard != null && extra != null && guard.restored() && extra.restored());
                    scene.record(row, false, null);
                }
            }
        }
    }

    private static final class BatchRenderer extends FastTESR<FastTile> {
        final BufferBuilder staging = new BufferBuilder(2048);
        private final TileFailuresScenario scene;
        BatchRenderer(TileFailuresScenario scene) { this.scene = scene; }
        @Override public void renderTileEntityFast(FastTile tile, double x, double y, double z, float partial, int stage, float alpha, BufferBuilder borrowed) {
            if (!scene.enabled(stage)) return;
            scene.context.requireOwner();
            if (!DefaultVertexFormats.BLOCK.equals(borrowed.getVertexFormat()) || borrowed.getDrawMode() != GL11.GL_QUADS) throw new IllegalStateException("Unadmitted FastTESR sink");
            Map<String, Object> row = scene.observing() ? scene.observe(tile, "fast", x, y, z, partial, stage, alpha, staging) : null;
            if (scene.direct != null) { scene.direct.order.add("failure"); scene.direct.failed = row; }
            Map<String, Object> stateBefore = row == null ? null : CoverageState.snapshot();
            Map<String, Object> extraBefore = row == null ? null : SurfaceCapture.ExtraState.snapshot();
            int[] prefix = row == null ? null : words(borrowed);
            int before = borrowed.getVertexCount();
            try {
                Emission emission = scene.emit(tile, x, y, z, staging, true, row, false);
                // The only mutation of the native borrowed sink is an append after both owned stages succeeded.
                borrowed.addVertexData(emission.words);
                if (row != null) emission.addTo(row);
            } finally {
                staging.reset();
                if (row != null) {
                    int[] after = words(borrowed);
                    int[] afterPrefix = Arrays.copyOfRange(after, 0, prefix.length);
                    int[] suffix = Arrays.copyOfRange(after, prefix.length, after.length);
                    row.put("borrowedIdentity", System.identityHashCode(borrowed)); row.put("singletonIdentity", System.identityHashCode(Tessellator.getInstance().getBuffer()));
                    row.put("privateNativeBatch", borrowed != Tessellator.getInstance().getBuffer()); row.put("borrowedBefore", before); row.put("borrowedAfter", borrowed.getVertexCount());
                    row.put("prefixBefore", prefix); row.put("prefixAfter", afterPrefix); row.put("appendedWords", suffix);
                    row.put("prefixPreserved", Arrays.equals(prefix, afterPrefix)); row.put("suffixExact", row.containsKey("nativeWords") && Arrays.equals(suffix, (int[]) row.get("nativeWords")));
                    row.put("borrowedFormatPreserved", DefaultVertexFormats.BLOCK.equals(borrowed.getVertexFormat()) && borrowed.getDrawMode() == GL11.GL_QUADS);
                    row.put("stagingVerticesAfterCleanup", staging.getVertexCount()); row.put("stagingWordsAfterCleanup", words(staging));
                    row.put("stateBefore", stateBefore); row.put("stateAfter", CoverageState.snapshot());
                    row.put("extraStateBefore", extraBefore); row.put("extraStateAfter", SurfaceCapture.ExtraState.snapshot());
                    row.put("stateRestored", stateBefore.equals(CoverageState.snapshot()) && extraBefore.equals(SurfaceCapture.ExtraState.snapshot()));
                    scene.record(row, true, borrowed);
                }
            }
        }
    }

    private static final class PrefixRenderer extends FastTESR<PrefixTile> {
        final BufferBuilder staging = new BufferBuilder(2048);
        private final TileFailuresScenario scene;
        PrefixRenderer(TileFailuresScenario scene) { this.scene = scene; }
        @Override public void renderTileEntityFast(PrefixTile tile, double x, double y, double z, float partial, int stage, float alpha, BufferBuilder borrowed) {
            if (!scene.started || scene.stopped || scene.direct == null || scene.direct.prefixMode.equals("none")) return;
            scene.context.requireOwner();
            Attempt attempt = scene.direct;
            String mode = attempt.prefixMode;
            var row = scene.observe(tile, "prefix", x, y, z, partial, stage, alpha, staging);
            row.put("mode", mode); row.put("before", buffer(borrowed));
            attempt.order.add(mode);
            attempt.borrowed = borrowed;
            try {
                if (mode.equals("seed")) {
                    Emission emission = scene.emit(tile, x, y, z, staging, true, row, true);
                    borrowed.addVertexData(emission.words);
                    emission.addTo(row);
                }
            } finally {
                staging.reset();
                row.put("after", buffer(borrowed)); row.put("stagingVerticesAfterCleanup", staging.getVertexCount());
                attempt.row.put(mode, row);
            }
        }
    }

    private static final class Attempt {
        final String id;
        final boolean fast;
        final boolean body;
        final InjectedFailure failure;
        final List<String> order = new ArrayList<>();
        final Map<String, Object> row = new LinkedHashMap<>();
        final Map<String, Object> extraBefore = SurfaceCapture.ExtraState.snapshot();
        Map<String, Object> failed;
        BufferBuilder borrowed;
        String prefixMode = "none";
        Attempt(String id, int frame, int tick) {
            this.id = id; fast = id.startsWith("fast"); body = id.endsWith("body"); failure = new InjectedFailure(id);
            row.put("id", id); row.put("route", fast ? "fast" : "normal"); row.put("part", body ? "body" : "cover");
            row.put("frame", frame); row.put("tick", tick); row.put("callbackOrder", order);
        }
    }
    private static final class Recovery {
        final int frame;
        Map<String, Object> normal;
        Map<String, Object> fast;
        Map<String, Object> batch;
        BufferBuilder borrowed;
        int normalCallbacks;
        int fastCallbacks;
        Recovery(int frame) { this.frame = frame; }
    }
    private static final class InjectedFailure extends RuntimeException {
        InjectedFailure(String id) { super("coverage-tile-failure:" + id); }
    }
    /** Every successfully acquired fixture scope is attempted, including after another close fails. */
    private static final class Cleanup implements AutoCloseable {
        private final List<Runnable> actions = new ArrayList<>();
        void add(Runnable action) { actions.add(action); }
        @Override public void close() {
            Throwable failure = null;
            for (int index = actions.size() - 1; index >= 0; index--) {
                try { actions.get(index).run(); }
                catch (Throwable problem) {
                    if (failure == null) failure = problem;
                    else if (failure != problem) failure.addSuppressed(problem);
                }
            }
            if (failure instanceof Error error) throw error;
            if (failure instanceof RuntimeException runtime) throw runtime;
            if (failure != null) throw new IllegalStateException("Fixture cleanup failed", failure);
        }
    }
    private record Emission(int[] words, int bodyVertices, int coverVertices, int bodyPlan, int coverPlan, long generation) {
        void addTo(Map<String, Object> row) {
            row.put("nativeWords", words); row.put("bodyVertices", bodyVertices); row.put("coverVertices", coverVertices);
            row.put("bodyPlanIdentity", bodyPlan); row.put("coverPlanIdentity", coverPlan); row.put("atlasGeneration", generation);
        }
    }
}
