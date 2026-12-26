package dev.orthlib.verification.coverage.surface_lifecycle;

import dev.orthlib.client.mesh.MeshCapture;
import dev.orthlib.client.mesh.MeshEmission;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageScenario;
import dev.orthlib.verification.coverage.CoverageState;
import dev.orthlib.verification.coverage.surfaces.SurfaceCapture;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** C09/C10/C12 only: bounded depth, concrete cover input admission, and actual native damage reload. */
public final class SurfaceLifecycleScenario implements CoverageScenario {
    private static final int BREAKER = 762103;
    private final LifecycleModels models = new LifecycleModels();
    private final IdentityHashMap<Object, Integer> identities = new IdentityHashMap<>();
    private final List<Map<String, Object>> depths = new ArrayList<>(), covers = new ArrayList<>(), damage = new ArrayList<>();
    private final List<Map<String, Object>> transitions = new ArrayList<>(), readerEvents = new ArrayList<>();
    private final List<Map<String, Object>> retirement = new ArrayList<>();
    private final Renderer renderer = new Renderer(this);
    private CoverageContext context;
    private BlockPos position;
    private CompletableFuture<Map<String, Object>> change;
    private IBlockState initialCover;
    private MeshCapture initialCapture;
    private LifecycleModels.Generation initialGeneration;
    private Map<String, Object> staleAtlas;
    private Map<String, Object> callback;
    private Throwable callbackFailure;
    private String damagePhase;
    private int phase, armedFrame, activeReaders, callbackCount;
    private int reloadFrame, lastOrdinaryGeneration, lastOrdinaryFrame, afterOrdinaryGeneration, afterOrdinaryFrame;
    private int oldPerspective;
    private boolean oldBobbing;
    private float oldFov;
    private boolean started, completed, closed, retired;
    private long owner;
    private int reloadReaders;
    private int oldSpriteIdentity, oldDestroyIdentity;

    public SurfaceLifecycleScenario() {
        GameRegistry.registerTileEntity(LifecycleTile.class, new ResourceLocation(CoverageContext.MOD_ID, "surface_lifecycle"));
        ClientRegistry.bindTileEntitySpecialRenderer(LifecycleTile.class, renderer);
    }
    @Override public String group() { return "surface_lifecycle"; }
    @SubscribeEvent public void blocks(RegistryEvent.Register<Block> event) { models.blocks(event); }
    @SubscribeEvent public void mappings(ModelRegistryEvent event) { models.mappings(event); }
    @SubscribeEvent public void stitch(TextureStitchEvent.Pre event) { models.stitch(event); }
    @SubscribeEvent public void bake(ModelBakeEvent event) { models.bake(event); }

    @Override public void prepareServer(WorldServer world, EntityPlayerMP player, BlockPos origin) {
        position = origin.add(24, 8, 0);
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) world.getChunk((position.getX() >> 4) + x, (position.getZ() >> 4) + z);
        world.setBlockState(position, models.block.getDefaultState(), 3);
        player.capabilities.isFlying = true; player.sendPlayerAbilities(); player.setVelocity(0, 0, 0);
        player.connection.setPlayerLocation(position.getX() + .5, position.getY() + .5 - player.getEyeHeight(), position.getZ() - 6, 0, 0);
    }
    @Override public boolean clientReady(CoverageContext context) {
        return position != null && models.current != null && context.minecraft.world.getTileEntity(position) instanceof LifecycleTile
                && context.minecraft.world.getBlockState(position).getBlock() == models.block
                && context.minecraft.world.getBlockState(position).getValue(LifecycleModels.COVER) == 0
                && Math.abs(context.minecraft.player.posX - position.getX() - .5) < .05
                && Math.abs(context.minecraft.player.posZ - position.getZ() + 6) < .05;
    }
    @Override public void start(CoverageContext context) throws Exception {
        this.context = context; context.requireOwner(); started = true; owner = Thread.currentThread().threadId();
        oldPerspective = context.minecraft.gameSettings.thirdPersonView; oldBobbing = context.minecraft.gameSettings.viewBobbing; oldFov = context.minecraft.gameSettings.fovSetting;
        context.minecraft.gameSettings.thirdPersonView = 0; context.minecraft.gameSettings.viewBobbing = false; context.minecraft.gameSettings.fovSetting = 70;
        initialGeneration = models.current; initialCover = context.minecraft.world.getBlockState(position);
        oldSpriteIdentity = identity(initialGeneration.sprite()); oldDestroyIdentity = identity(initialGeneration.destroy());
        initialCapture = capture(initialCover, initialGeneration.atlas());
        captureDepth("before");
        covers.add(admit("present_written", initialGeneration.coverA(), initialCapture, initialCover, false));
        change = changeCover(1); phase = 1;
    }
    @Override public boolean frame(CoverageContext context) throws Exception {
        context.requireOwner();
        if (callbackFailure != null) throw new IllegalStateException("Lifecycle native callback failed", callbackFailure);
        if (completed) return true;
        if (phase == 1) {
            if (!changed(1)) return false;
            covers.add(admit("old_present_absent_rejected", initialGeneration.coverA(), initialCapture, initialCover, false));
            IBlockState absent = context.minecraft.world.getBlockState(position);
            covers.add(admit("absence_omitted", null, capture(absent, models.current.atlas()), absent, true));
            change = changeCover(2); phase = 2;
        } else if (phase == 2) {
            if (!changed(2)) return false;
            covers.add(admit("old_present_replacement_rejected", initialGeneration.coverA(), initialCapture, initialCover, false));
            IBlockState replacement = context.minecraft.world.getBlockState(position);
            covers.add(admit("replacement_written", models.current.coverB(), capture(replacement, models.current.atlas()), replacement, false));
            armDamage("before"); phase = 3;
        } else if (phase == 3) {
            if (!damageObserved()) return false;
            captureDamage("before");
            context.minecraft.renderGlobal.sendBlockBreakProgress(BREAKER, position, -1); damagePhase = null;
            reloadReaders = activeReaders;
            if (activeReaders != 0) throw new IllegalStateException("Reload while a fixture reader is active");
            reloadFrame = context.frames();
            context.minecraft.refreshResources();
            if (models.current == initialGeneration || models.current.number() != initialGeneration.number() + 1) throw new IllegalStateException("Native atlas reload did not replace generation");
            IBlockState current = context.minecraft.world.getBlockState(position);
            staleAtlas = admit("stale_atlas_rejected", initialGeneration.collision(), capture(current, initialGeneration.atlas()), current, false);
            captureDepth("after");
            phase = 4;
        } else if (phase == 4) {
            // Reload discards native chunk visibility. The breaking route can directly find
            // the tile before a rebuilt visible chunk exposes its ordinary TESR callback.
            if (context.frames() - reloadFrame > 1200) throw new IllegalStateException("No ordinary native lifecycle reader within the post-reload frame bound");
            if (lastOrdinaryGeneration != models.current.number()) {
                return false;
            }
            afterOrdinaryGeneration = lastOrdinaryGeneration; afterOrdinaryFrame = lastOrdinaryFrame;
            armDamage("after"); phase = 5;
        } else if (phase == 5) {
            if (!damageObserved()) return false;
            captureDamage("after"); context.minecraft.renderGlobal.sendBlockBreakProgress(BREAKER, position, -1); damagePhase = null;
            completed = true; return true;
        }
        return false;
    }

    private CompletableFuture<Map<String, Object>> changeCover(int cover) {
        return context.server((world, player) -> {
            IBlockState before = world.getBlockState(position);
            boolean changed = world.setBlockState(position, before.withProperty(LifecycleModels.COVER, cover), 3);
            return Map.of("requested", cover, "before", before.getValue(LifecycleModels.COVER),
                    "after", world.getBlockState(position).getValue(LifecycleModels.COVER), "changed", changed,
                    "server_thread", Thread.currentThread().threadId(), "server_thread_name", Thread.currentThread().getName());
        });
    }
    private boolean changed(int desired) {
        if (!change.isDone()) return false;
        Map<String, Object> server = change.join();
        IBlockState actual = context.minecraft.world.getBlockState(position);
        if (actual.getBlock() != models.block || actual.getValue(LifecycleModels.COVER) != desired) return false;
        var row = new LinkedHashMap<>(server);
        row.put("client_meta", actual.getValue(LifecycleModels.COVER)); row.put("client_state_identity", identity(actual));
        row.put("client_thread", Thread.currentThread().threadId()); transitions.add(row); return true;
    }
    private MeshCapture capture(IBlockState state, Object atlas) {
        return new MeshCapture(new MeshCapture.Identity(state, context.minecraft.world, atlas), context::requireOwner,
                () -> context.minecraft.world == null ? null : new MeshCapture.Identity(context.minecraft.world.getBlockState(position), context.minecraft.world, models.current.atlas()));
    }
    private Map<String, Object> admit(String id, MeshPlan plan, MeshCapture capture, IBlockState captured, boolean absence) {
        context.requireOwner();
        LifecycleModels.Generation generation = models.generations.stream().filter(value -> value.atlas() == capture.captured().atlas()).findFirst().orElseThrow();
        enter("admission_" + id, generation);
        BufferBuilder sink = new BufferBuilder(4096);
        sink.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        for (double[] p : new double[][]{{3,3,3},{4,3,3},{4,4,3},{3,4,3}}) sink.pos(p[0],p[1],p[2]).color(17,34,51,255).tex(0,0).lightmap(32,48).endVertex();
        int[] before = sink.getVertexState().getRawBuffer().clone();
        int countBefore = sink.getVertexCount();
        MeshEmission result = null;
        try {
            if (!absence) result = plan.emit(capture, context.minecraft.getBlockRendererDispatcher().getBlockModelRenderer(), context.minecraft.world,
                    context.minecraft.world.getBlockState(position), position, sink, false, false, 83);
            int[] after = sink.getVertexState().getRawBuffer().clone();
            IBlockState current = context.minecraft.world.getBlockState(position);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id); row.put("captured_meta", captured.getValue(LifecycleModels.COVER)); row.put("current_meta", current.getValue(LifecycleModels.COVER));
            row.put("captured_state_identity", identity(captured)); row.put("current_state_identity", identity(current)); row.put("same_state_reference", captured == current);
            row.put("captured_state_text", captured.toString()); row.put("current_state_text", current.toString());
            row.put("world_identity", identity(context.minecraft.world)); row.put("current_atlas_identity", identity(models.current.atlas()));
            row.put("captured_world_identity", identity(capture.captured().world())); row.put("captured_atlas_identity", identity(capture.captured().atlas()));
            row.put("plan_identity", absence ? null : identity(plan)); row.put("captured_generation", generation.number());
            row.put("plan_usable_captured_atlas", !absence && plan.isUsable(capture.captured().atlas()));
            row.put("plan_usable_current_atlas", !absence && plan.isUsable(models.current.atlas()));
            row.put("sink_identity", identity(sink)); row.put("draw_mode", sink.getDrawMode()); row.put("format", sink.getVertexFormat().toString());
            row.put("block_format", DefaultVertexFormats.BLOCK.equals(sink.getVertexFormat())); row.put("stride_bytes", sink.getVertexFormat().getSize());
            row.put("translation", new double[]{0,0,0});
            row.put("prefix_before", before); row.put("sink_after", after); row.put("vertices_before", countBefore); row.put("vertices_after", sink.getVertexCount());
            row.put("result", absence ? "ABSENT_OWNER_OMISSION" : result instanceof MeshEmission.Written ? "WRITTEN" : result instanceof MeshEmission.Rejected ? "REJECTED" : "INVALIDATED");
            row.put("reason", result instanceof MeshEmission.Rejected rejected ? rejected.reason().name() : result instanceof MeshEmission.Invalidated invalid ? invalid.reason().name() : null);
            row.put("emitted_vertices", result instanceof MeshEmission.Written written ? written.vertices() : 0);
            row.put("prefix_preserved", Arrays.equals(before, Arrays.copyOf(after, before.length)));
            row.put("unchanged", Arrays.equals(before, after)); row.put("absence", absence); row.put("thread", Thread.currentThread().threadId());
            return row;
        } finally {
            try { sink.finishDrawing(); sink.reset(); sink.setTranslation(0,0,0); }
            finally { leave("admission_" + id, generation); }
        }
    }
    private void captureDepth(String phase) throws Exception {
        var generation = models.current;
        for (boolean near : List.of(false, true)) {
            enter("depth_" + phase, generation);
            try { depths.add(DepthCapture.capture(context, generation, context.minecraft.world.getBlockState(position), position, phase, near, identity(generation.sprite()))); }
            finally { leave("depth_" + phase, generation); }
        }
    }
    private void armDamage(String phase) {
        damagePhase = phase; callback = null; armedFrame = context.frames();
        context.minecraft.renderGlobal.sendBlockBreakProgress(BREAKER, position, 6);
    }
    private boolean damageObserved() { return callback != null && context.frames() > armedFrame && ((Number) callback.get("generation")).intValue() == models.current.number(); }
    private void captureDamage(String phase) throws Exception {
        var generation = models.current; IBlockState state = context.minecraft.world.getBlockState(position);
        MeshCapture current = capture(state, generation.atlas());
        MeshPlan.Selection selected = generation.collision().select(current);
        if (!(selected instanceof MeshPlan.Selection.Ready ready)) throw new IllegalStateException("Fresh damage plan was not admitted");
        IBakedModel overlay = generation.damage(state, position);
        Map<String, Object> row = new LinkedHashMap<>(callback);
        enter("damage_capture_" + phase, generation);
        try {
            var captured = SurfaceCapture.composition(context, ready.model(), overlay, state, position, EnumFacing.NORTH, 128);
            try {
                context.saveImage("damage_" + phase, captured.image());
                row.put("capture_words", captured.packed()); row.put("capture_vertices", captured.vertices()); row.put("capture_foreground", captured.foreground());
                row.put("capture_state_restored", captured.restored()); row.put("capture_pixel_sha256", SurfaceCapture.pixelHash(captured.image()));
            } finally { captured.image().flush(); }
        } finally { leave("damage_capture_" + phase, generation); }
        context.capture("damage_world_" + phase);
        row.put("id", "damage_" + phase); row.put("selected_model_identity", identity(ready.model()));
        row.put("source_model_identity", identity(generation.collision().borrowModel(generation.atlas())));
        row.put("source_words", quads(generation.collision().borrowModel(generation.atlas()), state).stream().map(q -> q.getVertexData().clone()).toList());
        row.put("damage_words", quads(overlay, state).stream().map(q -> q.getVertexData().clone()).toList());
        row.put("quad_sprite_identities", quads(overlay, state).stream().map(q -> identity(q.getSprite())).toList());
        row.put("fresh_selection", ready.model() == generation.collision().borrowModel(generation.atlas()));
        row.put("source_sprite_bounds", DepthCapture.spriteBounds(generation.sprite()));
        row.put("destroy_sprite_bounds", DepthCapture.spriteBounds(generation.destroy()));
        row.put("destroy_name", generation.destroy().getIconName());
        damage.add(row);
    }

    private int identity(Object object) { context.requireOwner(); return identities.computeIfAbsent(object, unused -> identities.size() + 1); }
    private void enter(String route, LifecycleModels.Generation generation) {
        context.requireOwner();
        if (readerEvents.size() >= 2046) throw new IllegalStateException("Lifecycle reader event bound exceeded; receipt cannot omit readers");
        activeReaders++;
        readerEvents.add(Map.of("event", "enter", "route", route, "generation", generation.number(), "active", activeReaders, "thread", Thread.currentThread().threadId(), "frame", context.frames()));
    }
    private void leave(String route, LifecycleModels.Generation generation) {
        activeReaders--;
        if (activeReaders < 0) throw new IllegalStateException("Lifecycle reader accounting underflow");
        readerEvents.add(Map.of("event", "leave", "route", route, "generation", generation.number(), "active", activeReaders, "thread", Thread.currentThread().threadId(), "frame", context.frames()));
    }
    @Override public void close(CoverageContext context) {
        context.requireOwner();
        if (this.context == null) this.context = context;
        if (closed) return;
        damagePhase = null;
        if (position != null && context.minecraft.world != null) context.minecraft.renderGlobal.sendBlockBreakProgress(BREAKER, position, -1);
        if (activeReaders != 0) throw new IllegalStateException("Lifecycle reader still active; plans retained");
        if (started) {
            context.minecraft.gameSettings.thirdPersonView = oldPerspective; context.minecraft.gameSettings.viewBobbing = oldBobbing; context.minecraft.gameSettings.fovSetting = oldFov;
        }
        closed = true;
    }
    @Override public void afterWorldClosed(CoverageContext context) throws Exception {
        context.requireOwner();
        if (this.context == null) this.context = context;
        if (retired) return;
        if (!closed || activeReaders != 0 || context.minecraft.world != null) throw new IllegalStateException("Lifecycle retirement before reader/world shutdown");
        int atlasTexture = context.minecraft.getTextureMapBlocks().getGlTextureId();
        for (var generation : models.generations) for (int index = 0; index < generation.plans().size(); index++) {
            var plan = generation.plans().get(index);
            boolean usable = plan.isUsable(generation.atlas()); plan.close();
            retirement.add(Map.of("generation", generation.number(), "plan_index", index, "plan_identity", identity(plan),
                    "usable_before", usable, "usable_after", plan.isUsable(generation.atlas()), "readers", activeReaders, "world_absent", context.minecraft.world == null));
        }
        retired = true;
        if (!started) return;
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("schema", 1); report.put("complete", completed); report.put("owner_thread", owner); report.put("position", coordinates(position));
        report.put("depth", depths); report.put("cover", covers); report.put("transitions", transitions); report.put("damage", damage); report.put("stale_atlas", staleAtlas);
        report.put("reader_events", readerEvents); report.put("readers_at_reload", reloadReaders); report.put("readers_at_retirement", activeReaders); report.put("retirement", retirement);
        report.put("generation_before", initialGeneration.number()); report.put("generation_after", models.current.number());
        report.put("reload_frame", reloadFrame); report.put("after_ordinary_generation", afterOrdinaryGeneration); report.put("after_ordinary_frame", afterOrdinaryFrame);
        report.put("sprite_before", oldSpriteIdentity); report.put("sprite_after", identity(models.current.sprite()));
        report.put("destroy_before", oldDestroyIdentity); report.put("destroy_after", identity(models.current.destroy()));
        report.put("atlas_texture", atlasTexture); report.put("atlas_alive", GL11.glIsTexture(atlasTexture));
        report.put("reader_scope", "Only fixture client TESR and synchronous direct captures borrow these private plans; no plan is published to a native chunk model. Old CPU references survive reload, with no stale admitted use; retirement follows native world teardown and disabled readers.");
        context.data("cases", report);
        if (completed) validate(context, report);
    }

    private void validate(CoverageContext context, Map<String, Object> report) {
        context.check("lifecycle_depth_inventory", depths.size() == 4 && depths.stream().allMatch(row -> (int) row.get("vertices") == 28 && ((int[]) row.get("emitted_words")).length == 196), "Four exact seven-quad native depth captures");
        context.check("lifecycle_depth_order", depths.get(0).get("pixel_sha256").equals(depths.get(1).get("pixel_sha256")) && depths.get(2).get("pixel_sha256").equals(depths.get(3).get("pixel_sha256"))
                && Arrays.equals((float[]) depths.get(0).get("depth"), (float[]) depths.get(1).get("depth")) && Arrays.equals((float[]) depths.get(2).get("depth"), (float[]) depths.get(3).get("depth")), "Depth winners are independent of front-to-back/reverse submission order");
        context.check("lifecycle_depth_regions", depths.stream().allMatch(SurfaceLifecycleScenario::depthRegions), "Independent interior/occluded and clear regions have declared native RGBA/depth");
        context.check("lifecycle_depth_state", depths.stream().allMatch(row -> Boolean.TRUE.equals(row.get("state_restored")) && Boolean.TRUE.equals(row.get("framebuffer_deleted")) && Boolean.TRUE.equals(row.get("texture_deleted")) && Boolean.TRUE.equals(row.get("depth_deleted"))), "Touched state restored and every owned FBO attachment retired");
        context.check("lifecycle_cover_transitions", transitions.size() == 2 && (int) transitions.get(0).get("client_meta") == 1 && (int) transitions.get(1).get("client_meta") == 2
                && transitions.stream().allMatch(row -> Boolean.TRUE.equals(row.get("changed")) && ((Number) row.get("server_thread")).longValue() != owner), "Actual integrated-server changes reached concrete absent/replacement client states");
        context.check("lifecycle_cover_stale", covers.size() == 5 && rejected(covers.get(1), "REQUEST_CHANGED") && rejected(covers.get(3), "REQUEST_CHANGED"), "The same captured present cover is rejected after absence and distinct replacement, preserving nonempty sink prefix");
        context.check("lifecycle_cover_outputs", written(covers.get(0), 4) && written(covers.get(4), 4) && Boolean.TRUE.equals(covers.get(2).get("absence")) && Boolean.TRUE.equals(covers.get(2).get("unchanged"))
                && !covers.get(0).get("captured_state_identity").equals(covers.get(4).get("captured_state_identity")), "Present/replacement emit their own four vertices; actual absence is an explicit zero-write owner omission");
        context.check("lifecycle_damage_callbacks", damage.size() == 2 && damage.stream().allMatch(row -> (int) row.get("stage") == 6 && (int) row.get("callback_vertices") == 24 && (int) row.get("capture_vertices") == 24 && ((Number) row.get("thread")).longValue() == owner)
                && afterOrdinaryGeneration == models.current.number() && afterOrdinaryFrame > reloadFrame && afterOrdinaryFrame == (int) damage.get(1).get("armed_frame"), "Actual native breaking-progress TESR and composed native capture run before/after atlas reload, following an observed new-generation ordinary callback");
        context.check("lifecycle_damage_fresh", damage.stream().allMatch(row -> Boolean.TRUE.equals(row.get("fresh_selection")) && (int) row.get("capture_foreground") > 100)
                && !damage.get(0).get("destroy_identity").equals(damage.get(1).get("destroy_identity")), "Fresh selected collision model and stage-six sprite produce native geometry and pixels after reload");
        context.check("lifecycle_damage_state", damage.stream().allMatch(row -> Boolean.TRUE.equals(row.get("state_restored")) && Boolean.TRUE.equals(row.get("capture_state_restored"))), "Native breaking callbacks and captures restore their touched state");
        context.check("lifecycle_stale_atlas", rejected(staleAtlas, "ATLAS_CHANGED"), "Old atlas capture rejects before touching a nonempty native sink");
        context.check("lifecycle_reload_identity", models.current.number() == initialGeneration.number() + 1 && identity(models.current.sprite()) != oldSpriteIdentity && identity(models.current.destroy()) != oldDestroyIdentity,
                "One actual native resource reload replaces the borrowed white and destroy sprite objects");
        context.check("lifecycle_reader_retirement", closed && activeReaders == 0 && reloadReaders == 0 && context.minecraft.world == null, "Private client readers stop before retirement; old plans are not handed to native chunk workers");
        context.check("lifecycle_plan_retirement", retirement.size() == models.generations.size() * 7 && retirement.stream().allMatch(row -> Boolean.TRUE.equals(row.get("usable_before")) && Boolean.FALSE.equals(row.get("usable_after"))), "All seven plans per actual generation retire after world/reader teardown");
        context.check("lifecycle_atlas_borrowed", Boolean.TRUE.equals(report.get("atlas_alive")), "CPU plan retirement preserves the current native atlas texture");
    }
    private static boolean rejected(Map<String, Object> row, String reason) { return "REJECTED".equals(row.get("result")) && reason.equals(row.get("reason")) && Boolean.TRUE.equals(row.get("unchanged")) && (int) row.get("vertices_before") == 4; }
    private static boolean written(Map<String, Object> row, int vertices) { return "WRITTEN".equals(row.get("result")) && (int) row.get("emitted_vertices") == vertices && (int) row.get("vertices_after") == vertices + 4 && Boolean.TRUE.equals(row.get("prefix_preserved")); }
    @SuppressWarnings("unchecked") private static boolean depthRegions(Map<String, Object> row) {
        int[] wanted = {LifecycleModels.COLORS[0], LifecycleModels.COLORS[1], LifecycleModels.COLORS[2], LifecycleModels.COLORS[3], LifecycleModels.COLORS[3], LifecycleModels.COLORS[2], 0xff1f2b3b};
        double[] distances = {.53,.52,.51,.5025,.5025,.51,1};
        var samples = (List<Map<String, Object>>) row.get("samples");
        for (int i = 0; i < samples.size(); i++) {
            for (int[] color : (List<int[]>) samples.get(i).get("rgba")) {
                int expected = wanted[i]; int[] rgba = {expected >>> 16 & 255, expected >>> 8 & 255, expected & 255, expected >>> 24};
                for (int c = 0; c < 4; c++) if (Math.abs(color[c] - rgba[c]) > 1) return false;
            }
            for (float depth : (List<Float>) samples.get(i).get("depth")) if (Math.abs(depth - distances[i]) > 2e-6) return false;
        }
        return samples.size() == 7;
    }
    private static int[] coordinates(BlockPos position) { return new int[]{position.getX(),position.getY(),position.getZ()}; }
    private static List<BakedQuad> quads(IBakedModel model, IBlockState state) {
        List<BakedQuad> result = new ArrayList<>(model.getQuads(state, null, 83));
        for (EnumFacing side : EnumFacing.VALUES) result.addAll(model.getQuads(state, side, 83));
        return result;
    }

    public static final class LifecycleTile extends TileEntity {
        @Override public boolean canRenderBreaking() { return true; }
        @Override public AxisAlignedBB getRenderBoundingBox() { return new AxisAlignedBB(getPos()).grow(.25); }
    }
    private static final class Renderer extends TileEntitySpecialRenderer<LifecycleTile> {
        private final SurfaceLifecycleScenario scene;
        Renderer(SurfaceLifecycleScenario scene) { this.scene = scene; }
        @Override public void render(LifecycleTile tile, double x, double y, double z, float partial, int stage, float alpha) {
            if (!scene.started || scene.closed || scene.models.current == null) return;
            scene.context.requireOwner();
            var generation = scene.models.current; IBlockState state = tile.getWorld().getBlockState(tile.getPos());
            if (state.getBlock() != scene.models.block) return;
            scene.enter(stage >= 0 ? "native_damage" : "native_ordinary", generation);
            CoverageState guard = new CoverageState();
            Map<String, Object> extraBefore = SurfaceCapture.ExtraState.snapshot();
            SurfaceCapture.ExtraState extra = new SurfaceCapture.ExtraState();
            BufferBuilder buffer = new BufferBuilder(8192); boolean begun = false;
            int[] words = new int[0]; int vertices = 0;
            IBakedModel admittedSource = null, nativeDamage = null;
            try {
                GlStateManager.matrixMode(GL11.GL_MODELVIEW); GlStateManager.translate(x,y,z);
                GlStateManager.disableLighting(); GlStateManager.disableCull();
                scene.context.minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                if (stage >= 0) {
                    GlStateManager.enableBlend(); GlStateManager.tryBlendFuncSeparate(GL11.GL_DST_COLOR,GL11.GL_SRC_COLOR,GL11.GL_ONE,GL11.GL_ZERO);
                    GlStateManager.enablePolygonOffset(); GlStateManager.doPolygonOffset(-1,-10);
                } else GlStateManager.disableBlend();
                buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK); begun = true;
                buffer.setTranslation(-tile.getPos().getX(),-tile.getPos().getY(),-tile.getPos().getZ());
                var renderer = scene.context.minecraft.getBlockRendererDispatcher().getBlockModelRenderer();
                if (stage >= 0) {
                    if (stage != 6) throw new IllegalStateException("Unexpected lifecycle damage stage");
                    MeshPlan.Selection admission = generation.collision().select(scene.capture(state, generation.atlas()));
                    if (!(admission instanceof MeshPlan.Selection.Ready ready)) throw new IllegalStateException("Native damage callback was not admitted");
                    admittedSource = ready.model(); nativeDamage = generation.damage(state,tile.getPos());
                    renderer.renderModelFlat(tile.getWorld(), nativeDamage,state,tile.getPos(),buffer,false,83);
                } else {
                    for (MeshPlan plan : generation.parts()) renderer.renderModelFlat(tile.getWorld(),plan.borrowModel(generation.atlas()),state,tile.getPos(),buffer,false,83);
                    MeshPlan cover = generation.cover(state.getValue(LifecycleModels.COVER));
                    if (cover != null) renderer.renderModelFlat(tile.getWorld(),cover.borrowModel(generation.atlas()),state,tile.getPos(),buffer,false,83);
                }
                vertices = buffer.getVertexCount(); words = buffer.getVertexState().getRawBuffer().clone();
                buffer.finishDrawing(); begun = false; GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0);
                GL11.glDisableClientState(GL11.GL_NORMAL_ARRAY); GL11.glDisableClientState(GL11.GL_INDEX_ARRAY); GL11.glDisableClientState(GL11.GL_EDGE_FLAG_ARRAY);
                new WorldVertexBufferUploader().draw(buffer);
            } catch (Throwable failure) { scene.callbackFailure = failure; }
            finally {
                try { if (begun) buffer.finishDrawing(); }
                finally {
                    try { buffer.reset(); buffer.setTranslation(0,0,0); }
                    finally {
                        try { extra.close(); }
                        finally {
                            try { guard.close(); }
                            finally { scene.leave(stage >= 0 ? "native_damage" : "native_ordinary",generation); }
                        }
                    }
                }
            }
            if (stage < 0 && scene.callbackFailure == null) {
                scene.lastOrdinaryGeneration = generation.number(); scene.lastOrdinaryFrame = scene.context.frames() + 1;
            }
            if (stage == 6 && scene.damagePhase != null && scene.callbackFailure == null) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("generation",generation.number()); row.put("stage",stage); row.put("thread",Thread.currentThread().threadId());
                row.put("frame",scene.context.frames()+1); row.put("armed_frame",scene.armedFrame); row.put("partial_ticks",partial);
                row.put("world_identity",scene.identity(tile.getWorld())); row.put("position",coordinates(tile.getPos()));
                row.put("tile_identity",scene.identity(tile)); row.put("destroy_identity",scene.identity(generation.destroy()));
                row.put("callback_source_model_identity",scene.identity(admittedSource)); row.put("callback_damage_model_identity",scene.identity(nativeDamage));
                row.put("callback_sprite_identities",quads(nativeDamage,state).stream().map(q -> scene.identity(q.getSprite())).toList());
                row.put("callback_atlas_identity",scene.identity(generation.atlas())); row.put("callback_request_identity",scene.identity(state));
                row.put("callback_vertices",vertices); row.put("callback_words",words); row.put("callback_number",++scene.callbackCount);
                row.put("stack_classes",StackWalker.getInstance().walk(stack -> stack.limit(32).map(StackWalker.StackFrame::getClassName).distinct().toList()));
                row.put("state_before",guard.before()); row.put("state_after",CoverageState.snapshot()); row.put("extra_before",extraBefore); row.put("extra_after",SurfaceCapture.ExtraState.snapshot());
                row.put("state_restored",guard.restored()&&extra.restored()); scene.callback=row;
            }
        }
    }
}
