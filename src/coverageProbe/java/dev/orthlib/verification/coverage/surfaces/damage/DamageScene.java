package dev.orthlib.verification.coverage.surfaces.damage;

import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import dev.orthlib.verification.coverage.surfaces.SurfaceCapture;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Native break-progress dispatch over consumer-selected collision geometry in a disposable world. */
public final class DamageScene {
    private static final int BREAKER = 173621;
    private static final int TILE = 96;
    private final DamageModels models = new DamageModels();
    private final List<Map<String, Object>> stages = new ArrayList<>();
    private final List<Map<String, Object>> cases = new ArrayList<>();
    private final BufferedImage[] sheets = new BufferedImage[3];
    private final List<BlockPos> positions = new ArrayList<>();
    private CoverageContext context;
    private CompletableFuture<Boolean> move;
    private Camera camera;
    private int moveTick;
    private int armedFrame;
    private int index;
    private int phase;
    private int priorPerspective;
    private Active active;
    private boolean allStates = true;
    private boolean allCounts = true;
    private boolean complete;
    private boolean started;
    private boolean stopped;
    private boolean retired;
    private long callbackCount;
    private String ordinaryBefore;
    private String ordinaryAfter;
    private int borrowedAtlasTexture;
    private Map<String, Object> exitData;

    public DamageScene() {
        GameRegistry.registerTileEntity(DamageTile.class, new ResourceLocation(CoverageContext.MOD_ID, "surfaces_damage"));
        ClientRegistry.bindTileEntitySpecialRenderer(DamageTile.class, new Renderer(this));
    }

    @SubscribeEvent public void blocks(RegistryEvent.Register<Block> event) { models.blocks(event); }
    @SubscribeEvent public void baked(ModelBakeEvent event) { models.baked(event); }

    public void prepareServer(WorldServer world, EntityPlayerMP player, BlockPos origin) {
        for (int kind = 0; kind < 3; kind++) {
            BlockPos position = origin.add(-18 + kind * 6, 8, -12);
            positions.add(position);
            world.getChunkProvider().provideChunk(position.getX() >> 4, position.getZ() >> 4);
            world.setBlockState(position, models.blocks.get(kind).getDefaultState(), 3);
        }
    }

    public boolean clientReady(CoverageContext context) {
        return models.current != null && positions.size() == 3 && positions.stream().allMatch(position ->
                context.minecraft.world.getTileEntity(position) instanceof DamageTile);
    }

    public void start(CoverageContext context) throws Exception {
        this.context = context;
        context.requireOwner();
        priorPerspective = context.minecraft.gameSettings.thirdPersonView;
        context.minecraft.gameSettings.thirdPersonView = 0;
        borrowedAtlasTexture = context.minecraft.getTextureMapBlocks().getGlTextureId();
        started = true;
        for (int kind = 0; kind < 3; kind++) sheets[kind] = new BufferedImage(TILE * 6, TILE * 10, BufferedImage.TYPE_INT_ARGB);
        numericStages();
        exitChecks();
        ordinaryBefore = ordinary();
        phase = 0;
    }

    /** Actual native world dispatch advances at least one rendered frame after each progress change. */
    public boolean frame(CoverageContext context) throws Exception {
        if (complete) return true;
        int kind = index / 60;
        int viewIndex = index / 10 % 6;
        int stage = index % 10;
        EnumFacing view = EnumFacing.VALUES[viewIndex];
        BlockPos position = positions.get(kind);
        if (phase == 0) {
            context.minecraft.renderGlobal.sendBlockBreakProgress(BREAKER, position, -1);
            camera = Camera.forView(position, view, context.minecraft.player.getEyeHeight());
            move = context.server((world, player) -> {
                player.connection.setPlayerLocation(camera.x, camera.y, camera.z, camera.yaw, camera.pitch);
                player.setVelocity(0, 0, 0);
                player.capabilities.isFlying = true;
                player.sendPlayerAbilities();
                return true;
            });
            phase = 1;
            return false;
        }
        if (phase == 1) {
            if (!move.isDone()) return false;
            move.join();
            if (!camera.matches(context)) return false;
            moveTick = context.ticks();
            phase = 2;
            return false;
        }
        if (phase == 2) {
            if (context.ticks() - moveTick < 2) return false;
            active = new Active(kind, stage, view, position);
            armedFrame = context.frames();
            context.minecraft.renderGlobal.sendBlockBreakProgress(BREAKER, position, stage);
            phase = 3;
            return false;
        }
        if (active.callbacks == 0 || context.frames() <= armedFrame) return false;
        var state = context.minecraft.world.getBlockState(position);
        IBakedModel damage = models.damage(kind, stage, state, position);
        SurfaceCapture.Result capture = SurfaceCapture.composition(context, models.current.visuals().get(kind), damage,
                state, position, view, TILE);
        try {
            int sheetIndex = stage * 6 + viewIndex;
            SurfaceCapture.tile(sheets[kind], capture.image(), sheetIndex, 6);
            String id = "damage_" + DamageModels.KINDS.get(kind) + "_" + view.name().toLowerCase(java.util.Locale.ROOT) + "_stage_" + stage;
            var row = new LinkedHashMap<String, Object>();
            row.put("id", id); row.put("kind", DamageModels.KINDS.get(kind)); row.put("view", view.name()); row.put("stage", stage);
            row.put("position", new int[]{position.getX(), position.getY(), position.getZ()});
            row.put("client_eye", new double[]{context.minecraft.player.posX, context.minecraft.player.posY + context.minecraft.player.getEyeHeight(), context.minecraft.player.posZ});
            row.put("client_rotation", new float[]{context.minecraft.player.rotationYaw, context.minecraft.player.rotationPitch});
            row.put("callbacks", active.callbacks); row.put("callback_vertices", active.vertices);
            row.put("callback_packed", active.packed); row.put("callback_packed_sha256", active.packedHash);
            row.put("capture_vertices", capture.vertices()); row.put("capture_packed", capture.packed().clone());
            row.put("capture_packed_sha256", packedHash(capture.packed())); row.put("tile_sha256", SurfaceCapture.pixelHash(capture.image()));
            row.put("foreground", capture.foreground()); row.put("sheet_x", viewIndex * TILE); row.put("sheet_y", stage * TILE);
            row.put("native_state_restored", active.restored); row.put("capture_state_restored", capture.restored());
            row.put("native_frame", active.frame); row.put("armed_frame", armedFrame);
            cases.add(row);
            int expected = DamageModels.collisionBounds(kind).size() * 24;
            allCounts &= capture.vertices() == expected && active.vertices == expected && capture.foreground() > 0;
            allStates &= capture.restored() && active.restored;
        } finally { capture.image().flush(); }
        if (index == 179) context.capture("damage_world");
        active = null;
        context.minecraft.renderGlobal.sendBlockBreakProgress(BREAKER, position, -1);
        index++;
        if (index == 180) {
            ordinaryAfter = ordinary();
            for (int i = 0; i < 3; i++) context.saveImage("damage_" + DamageModels.KINDS.get(i), sheets[i]);
            context.check("damage_native_dispatch", cases.size() == 180 && callbackCount >= 180,
                    "All three collision selections, six camera views and ten stages reached the actual RenderGlobal breaking-progress TESR callback");
            context.check("damage_native_vertices", allCounts, "Actual callback and native framebuffer overlays emitted exact selected collision vertices");
            context.check("damage_negative_world_views", cases.stream().allMatch(row -> ((int[]) row.get("position"))[0] < 0
                    && ((int[]) row.get("position"))[2] < 0), "All 180 native cases used negative world X/Z positions");
            context.check("damage_state_restored", allStates, "Native damage callbacks and offscreen projections restored scoped GL and client array state");
            context.check("damage_next_unrelated_draw", ordinaryBefore.equals(ordinaryAfter), "Unrelated native stone draw has identical RGBA pixels before and after the damage matrix");
            complete = true;
            return true;
        }
        phase = index % 10 == 0 ? 0 : 2;
        return false;
    }

    private void numericStages() {
        boolean positionsExact = true, countsExact = true, uvExact = true, immutable = true, excluded = true;
        for (int kind = 0; kind < 3; kind++) {
            BlockPos position = positions.get(kind);
            IBlockState state = context.minecraft.world.getBlockState(position);
            var source = DamageModels.quads(models.current.collisions().get(kind), state);
            int[][] original = source.stream().map(quad -> quad.getVertexData().clone()).toArray(int[][]::new);
            int expected = DamageModels.collisionBounds(kind).size() * 6;
            countsExact &= source.size() == expected;
            excluded &= source.size() < DamageModels.quads(models.current.visuals().get(kind), state).size() || kind == 1;
            for (int stage = 0; stage < 10; stage++) {
                var damage = DamageModels.quads(models.damage(kind, stage, state, position), state);
                var sprite = models.current.destroy().get(stage);
                countsExact &= damage.size() == expected;
                var output = new ArrayList<int[]>();
                var sourceAfter = new ArrayList<int[]>();
                var storageDistinct = new ArrayList<Boolean>();
                for (int q = 0; q < damage.size(); q++) {
                    BakedQuad src = source.get(q), dst = damage.get(q);
                    int[] before = src.getVertexData(), after = dst.getVertexData();
                    output.add(after.clone());
                    sourceAfter.add(before.clone());
                    storageDistinct.add(after != before);
                    countsExact &= before.length == 28 && after.length == 28;
                    for (int v = 0; v < 4; v++) {
                        for (int axis = 0; axis < 3; axis++) positionsExact &= before[v * 7 + axis] == after[v * 7 + axis];
                        double u = (Float.intBitsToFloat(before[v * 7 + 4]) - src.getSprite().getMinU())
                                / (src.getSprite().getMaxU() - src.getSprite().getMinU());
                        double vv = (Float.intBitsToFloat(before[v * 7 + 5]) - src.getSprite().getMinV())
                                / (src.getSprite().getMaxV() - src.getSprite().getMinV());
                        double expectedU = sprite.getMinU() + u * (sprite.getMaxU() - sprite.getMinU());
                        double expectedV = sprite.getMinV() + vv * (sprite.getMaxV() - sprite.getMinV());
                        uvExact &= Math.abs(Float.intBitsToFloat(after[v * 7 + 4]) - expectedU) < 2e-6
                                && Math.abs(Float.intBitsToFloat(after[v * 7 + 5]) - expectedV) < 2e-6;
                    }
                    immutable &= Arrays.equals(original[q], before) && after != before;
                }
                var row = new LinkedHashMap<String, Object>();
                row.put("kind", DamageModels.KINDS.get(kind)); row.put("stage", stage);
                row.put("source_packed", original); row.put("damage_packed", output);
                row.put("source_after_packed", sourceAfter); row.put("result_storage_distinct", storageDistinct);
                row.put("source_sprite", spriteUv(source.getFirst().getSprite())); row.put("destroy_sprite", spriteUv(sprite));
                row.put("destroy_name", sprite.getIconName()); row.put("stride", 7);
                stages.add(row);
            }
        }
        context.check("damage_collision_selection", countsExact && excluded, "Machine antenna and non-actual pipe arms are absent from the native damage model");
        context.check("damage_stage_projection", stages.size() == 30 && positionsExact && uvExact,
                "All ten native destroy sprites preserve selected positions and independently calculated sprite UVs");
        context.check("damage_source_immutable", immutable, "Native destroy retexturing leaves every borrowed source quad intact");
    }

    private void exitChecks() throws Exception {
        boolean emptyRejected = false, invalidRejected = false, exceptionObserved = false, cleanup;
        try { MeshDefinition.of(List.of(), List.of(new MeshMaterial("orthlib_coverage_probe:damage_body", -1, -1, true))); }
        catch (IllegalArgumentException expected) { emptyRejected = true; }
        try { models.damage(0, 10, models.blocks.getFirst().getDefaultState(), positions.getFirst()); }
        catch (IllegalArgumentException expected) { invalidRejected = true; }
        CoverageState guard = new CoverageState();
        SurfaceCapture.ExtraState extra = new SurfaceCapture.ExtraState();
        BufferBuilder buffer = new BufferBuilder(4096);
        int emptyVertices = -1;
        boolean begun = false;
        try {
            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK); begun = true;
            context.minecraft.getBlockRendererDispatcher().getBlockModelRenderer().renderModelFlat(context.minecraft.world,
                    new EmptyModel(models.current.visuals().getFirst().getParticleTexture()),
                    models.blocks.getFirst().getDefaultState(), positions.getFirst(), buffer, false, 0);
            emptyVertices = buffer.getVertexCount();
            buffer.finishDrawing(); begun = false; buffer.reset();
            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK); begun = true;
            buffer.setTranslation(4, -7, 2);
            context.minecraft.getBlockRendererDispatcher().getBlockModelRenderer().renderModelFlat(context.minecraft.world,
                    new ThrowingModel(models.current.visuals().getFirst().getParticleTexture()),
                    models.blocks.getFirst().getDefaultState(), positions.getFirst(), buffer, false, 0);
        } catch (ExpectedExit expected) { exceptionObserved = true; }
        finally { if (begun) buffer.finishDrawing(); buffer.reset(); buffer.setTranslation(0, 0, 0); extra.close(); guard.close(); }
        cleanup = buffer.getVertexCount() == 0 && guard.restored() && extra.restored();
        exitData = Map.of("empty_mesh_rejected", emptyRejected, "invalid_stage_rejected", invalidRejected,
                "empty_native_vertices", emptyVertices, "throw_observed", exceptionObserved,
                "buffer_vertices_after", buffer.getVertexCount(), "state_restored", cleanup);
        context.check("damage_exception_exit", emptyRejected && invalidRejected && emptyVertices == 0 && exceptionObserved && cleanup,
                "Empty mesh and invalid stage fail before rendering; expected native model failure releases caller buffer and scoped state");
    }

    private String ordinary() throws Exception {
        IBlockState stone = Blocks.STONE.getDefaultState();
        SurfaceCapture.Result image = SurfaceCapture.model(context, context.minecraft.getBlockRendererDispatcher().getModelForState(stone),
                stone, context.origin, EnumFacing.NORTH, TILE);
        try { allStates &= image.restored(); return SurfaceCapture.pixelHash(image.image()); }
        finally { image.image().flush(); }
    }

    public void close(CoverageContext context) {
        if (stopped) return;
        stopped = true;
        active = null;
        if (context.minecraft.world != null) for (BlockPos position : positions)
            context.minecraft.renderGlobal.sendBlockBreakProgress(BREAKER, position, -1);
        if (started) context.minecraft.gameSettings.thirdPersonView = priorPerspective;
    }

    public void afterWorldClosed(CoverageContext context) throws Exception {
        if (retired) return;
        retired = true;
        models.retire();
        for (BufferedImage sheet : sheets) if (sheet != null) sheet.flush();
        if (!started) return;
        int currentAtlasTexture = context.minecraft.getTextureMapBlocks().getGlTextureId();
        boolean atlasAlive = GL11.glIsTexture(currentAtlasTexture);
        context.check("damage_plans_retired", models.retired == models.plans.size(),
                "All damage and visual CPU plans retired after global native world workers stopped");
        context.check("damage_atlas_borrowed", atlasAlive, "Damage fixture did not delete the borrowed native block atlas");
        var data = new LinkedHashMap<String, Object>();
        data.put("schema", 1); data.put("scope", "isolated_native_damage_collision_matrix");
        data.put("geometry", models.geometryData()); data.put("stages", stages); data.put("cases", cases);
        data.put("exit", exitData); data.put("ordinary_before", ordinaryBefore); data.put("ordinary_after", ordinaryAfter);
        data.put("native_callbacks", callbackCount); data.put("generations", models.generations);
        data.put("plans_created", models.plans.size()); data.put("plans_retired", models.retired);
        data.put("borrowed_atlas_texture_at_start", borrowedAtlasTexture);
        data.put("borrowed_atlas_texture_at_teardown", currentAtlasTexture); data.put("borrowed_atlas_alive", atlasAlive);
        data.put("tile_size", TILE); data.put("complete", complete);
        context.data("damage", data);
    }

    private static double[] spriteUv(TextureAtlasSprite sprite) {
        return new double[]{sprite.getMinU(), sprite.getMaxU(), sprite.getMinV(), sprite.getMaxV()};
    }

    private static String packedHash(int[] words) throws Exception {
        ByteBuffer bytes = ByteBuffer.allocate(words.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int word : words) bytes.putInt(word);
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.array()));
    }

    public static final class DamageTile extends TileEntity {
        @Override public boolean canRenderBreaking() { return true; }
        @Override public AxisAlignedBB getRenderBoundingBox() { return new AxisAlignedBB(getPos()).grow(.25); }
    }

    private static final class Renderer extends TileEntitySpecialRenderer<DamageTile> {
        private final DamageScene scene;
        Renderer(DamageScene scene) { this.scene = scene; }
        @Override public void render(DamageTile tile, double x, double y, double z, float partialTicks, int destroyStage, float alpha) {
            if (destroyStage < 0 || scene.models.current == null) return;
            Minecraft minecraft = Minecraft.getMinecraft();
            IBlockState state = tile.getWorld().getBlockState(tile.getPos());
            if (!(state.getBlock() instanceof DamageModels.DamageBlock block)) return;
            CoverageState guard = new CoverageState();
            SurfaceCapture.ExtraState extra = new SurfaceCapture.ExtraState();
            BufferBuilder buffer = new BufferBuilder(131072);
            boolean begun = false;
            int vertices = 0;
            int[] packed = null;
            String hash = null;
            try {
                GlStateManager.matrixMode(GL11.GL_MODELVIEW);
                GlStateManager.translate(x, y, z);
                GlStateManager.disableLighting();
                GlStateManager.enableBlend();
                GlStateManager.tryBlendFuncSeparate(GL11.GL_DST_COLOR, GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_ZERO);
                GlStateManager.enablePolygonOffset(); GlStateManager.doPolygonOffset(-1, -10);
                minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
                buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK); begun = true;
                buffer.setTranslation(-tile.getPos().getX(), -tile.getPos().getY(), -tile.getPos().getZ());
                IBakedModel model = scene.models.damage(block.kind, destroyStage, state, tile.getPos());
                minecraft.getBlockRendererDispatcher().getBlockModelRenderer().renderModelFlat(tile.getWorld(), model,
                        state, tile.getPos(), buffer, false, 23L);
                vertices = buffer.getVertexCount();
                packed = buffer.getVertexState().getRawBuffer().clone(); hash = packedHash(packed);
                buffer.finishDrawing(); begun = false;
                new WorldVertexBufferUploader().draw(buffer);
            } catch (Exception failure) { throw new IllegalStateException("Native damage fixture callback failed", failure); }
            finally {
                if (begun) buffer.finishDrawing();
                buffer.reset(); buffer.setTranslation(0, 0, 0);
                extra.close(); guard.close();
            }
            boolean restored = guard.restored() && extra.restored();
            scene.allStates &= restored;
            scene.callbackCount++;
            Active observation = scene.active;
            if (observation != null && observation.kind == block.kind && observation.stage == destroyStage
                    && observation.position.equals(tile.getPos())) {
                observation.callbacks++;
                observation.vertices = vertices;
                observation.packed = packed;
                observation.packedHash = hash;
                observation.restored &= restored;
                // The host increments its completed-frame ordinal at the following RenderTick.END.
                observation.frame = scene.context.frames() + 1;
            }
        }
    }

    private static final class Active {
        final int kind, stage;
        final EnumFacing view;
        final BlockPos position;
        long callbacks;
        int vertices, frame;
        int[] packed;
        boolean restored = true;
        String packedHash;
        Active(int kind, int stage, EnumFacing view, BlockPos position) {
            this.kind = kind; this.stage = stage; this.view = view; this.position = position;
        }
    }

    private record Camera(double x, double y, double z, float yaw, float pitch) {
        static Camera forView(BlockPos position, EnumFacing view, float eyeHeight) {
            return new Camera(position.getX() + .5 + view.getXOffset() * 5,
                    position.getY() + .5 + view.getYOffset() * 5 - eyeHeight,
                    position.getZ() + .5 + view.getZOffset() * 5,
                    switch (view) { case NORTH, DOWN, UP -> 0; case SOUTH -> 180; case WEST -> -90; case EAST -> 90; },
                    view == EnumFacing.UP ? 90 : view == EnumFacing.DOWN ? -90 : 0);
        }
        boolean matches(CoverageContext context) {
            var player = context.minecraft.player;
            return Math.abs(player.posX - x) < .04 && Math.abs(player.posY - y) < .04 && Math.abs(player.posZ - z) < .04
                    && Math.abs(net.minecraft.util.math.MathHelper.wrapDegrees(player.rotationYaw - yaw)) < .1
                    && Math.abs(player.rotationPitch - pitch) < .1;
        }
    }

    private static final class ExpectedExit extends RuntimeException { }
    private record ThrowingModel(TextureAtlasSprite sprite) implements IBakedModel {
        @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) { throw new ExpectedExit(); }
        @Override public boolean isAmbientOcclusion() { return false; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return sprite; }
        @Override public ItemCameraTransforms getItemCameraTransforms() { return ItemCameraTransforms.DEFAULT; }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }

    private record EmptyModel(TextureAtlasSprite sprite) implements IBakedModel {
        @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) { return List.of(); }
        @Override public boolean isAmbientOcclusion() { return false; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return sprite; }
        @Override public ItemCameraTransforms getItemCameraTransforms() { return ItemCameraTransforms.DEFAULT; }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }
}
