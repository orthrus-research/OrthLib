package dev.orthlib.verification.coverage.items;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.ItemTransformVec3f;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.tileentity.TileEntityItemStackRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.event.RegistryEvent;
import org.apache.commons.lang3.tuple.Pair;
import org.lwjgl.util.vector.Vector3f;

import javax.vecmath.Matrix4f;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/** Consumer-owned model, represented-stack and optional fast-mesh policy. */
final class ItemModels {
    static final List<String> KINDS = List.of("machine", "pipe", "facade");
    final Map<String, Item> items = new LinkedHashMap<>();
    final Map<String, IBakedModel> models = new LinkedHashMap<>();
    final List<MeshPlan> retainedPlans = new ArrayList<>();
    final BuiltinRenderer builtin = new BuiltinRenderer();
    final BiConsumer<String, TransformType> perspective;
    final Item builtinItem;
    long tintCallbacks;
    int generations;
    int closedPlans;
    private Object atlas;
    private MeshPlan fastPlan;
    private MeshPlan machinePlan;

    ItemModels(BiConsumer<String, TransformType> perspective) {
        this.perspective = perspective;
        for (String kind : KINDS) items.put(kind, item(kind));
        builtinItem = item("builtin");
        builtinItem.setTileEntityItemStackRenderer(builtin);
    }

    private static Item item(String kind) {
        return new Item().setRegistryName(new ResourceLocation(CoverageContext.MOD_ID, "item_" + kind))
            .setTranslationKey(CoverageContext.MOD_ID + ".item_" + kind).setMaxStackSize(64);
    }

    void registerItems(RegistryEvent.Register<Item> event) {
        for (Item item : items.values()) event.getRegistry().register(item);
        event.getRegistry().register(builtinItem);
    }

    void registerModels(ModelRegistryEvent event) {
        for (Item item : allItems()) {
            ModelLoader.setCustomModelResourceLocation(item, 0, new ModelResourceLocation(item.getRegistryName(), "inventory"));
        }
    }

    private List<Item> allItems() {
        var result = new ArrayList<>(items.values()); result.add(builtinItem); return result;
    }

    void bake(ModelBakeEvent event) {
        owner();
        if (generations >= 3) throw new IllegalStateException("Unexpected repeated item atlas bake");
        Object nextAtlas = new Object();
        var textures = event.getModelManager().getTextureMap();
        var sprites = Map.of("orthlib_coverage_probe:iron", textures.getAtlasSprite("minecraft:blocks/iron_block"),
            "orthlib_coverage_probe:gold", textures.getAtlasSprite("minecraft:blocks/gold_block"),
            "orthlib_coverage_probe:stone", textures.getAtlasSprite("minecraft:blocks/stone"));
        Map<String, Bounds3> boxes = Map.of("machine", Bounds3.of(.08, .08, .08, .92, .92, .92),
            "pipe", Bounds3.of(.3, .3, 0, .7, .7, 1), "facade", Bounds3.of(.05, .05, .42, .95, .95, .58));
        var staged = new ArrayList<MeshPlan>();
        var nextModels = new LinkedHashMap<String, IBakedModel>();
        try {
            for (String kind : KINDS) {
                String sprite = kind.equals("machine") ? "iron" : kind.equals("pipe") ? "gold" : "stone";
                MeshPlan plan = MeshPlan.bake(definition(boxes.get(kind), sprite, kind.equals("facade") ? 0 : -1),
                    nextAtlas, sprites, ItemModels::owner);
                staged.add(plan);
                if (kind.equals("machine")) machinePlan = plan;
                nextModels.put(kind, new ObservedModel(kind, plan, nextAtlas, false));
            }
            fastPlan = MeshPlan.bake(definition(Bounds3.of(.36, .98, .36, .64, 1.23, .64), "gold", -1),
                nextAtlas, sprites, ItemModels::owner);
            staged.add(fastPlan);
            IBakedModel builtIn = new ObservedModel("builtin", machinePlan, nextAtlas, true);
            for (String kind : KINDS) event.getModelRegistry().putObject(
                new ModelResourceLocation(items.get(kind).getRegistryName(), "inventory"), nextModels.get(kind));
            event.getModelRegistry().putObject(new ModelResourceLocation(builtinItem.getRegistryName(), "inventory"), builtIn);
            retainedPlans.addAll(staged);
            models.clear(); models.putAll(nextModels); models.put("builtin", builtIn);
            atlas = nextAtlas;
            generations++;
        } catch (Throwable failure) {
            staged.forEach(MeshPlan::close);
            throw failure;
        }
    }

    void installTint() {
        owner();
        Minecraft.getMinecraft().getItemColors().registerItemColorHandler((stack, index) -> {
            tintCallbacks++;
            return stack.hasTagCompound() && stack.getTagCompound().hasKey("argb")
                ? stack.getTagCompound().getInteger("argb") : 0xffffffff;
        }, items.get("facade"));
    }

    static MeshDefinition definition(Bounds3 bounds, String sprite, int tint) {
        List<MeshQuad> quads = new ArrayList<>(6);
        for (BoxFace face : BoxFace.values()) quads.add(MeshQuad.cuboidFace(bounds, face, 0, false));
        return MeshDefinition.of(quads, List.of(new MeshMaterial("orthlib_coverage_probe:" + sprite, 0xffffffff, tint, true)));
    }

    ItemStack stack(String kind) {
        ItemStack stack = new ItemStack(kind.equals("builtin") ? builtinItem : items.get(kind));
        if (kind.equals("facade")) setArgb(stack, 0xff3791cd);
        return stack;
    }

    static void setArgb(ItemStack stack, int argb) {
        if (!stack.hasTagCompound()) stack.setTagCompound(new NBTTagCompound());
        stack.getTagCompound().setInteger("argb", argb);
    }

    static void flag(ItemStack stack, String flag) {
        if (!stack.hasTagCompound()) stack.setTagCompound(new NBTTagCompound());
        stack.getTagCompound().setBoolean(flag, true);
    }

    Map<String, Object> validateAttributes() {
        owner();
        var rows = new ArrayList<Map<String, Object>>();
        for (String kind : KINDS) {
            var quads = quads(models.get(kind));
            var rawQuads = new ArrayList<Map<String, Object>>();
            boolean positions = quads.size() == 6;
            boolean normals = true, uv = true;
            for (BakedQuad quad : quads) {
                rawQuads.add(Map.of("face", quad.getFace().name(), "vertexWords", quad.getVertexData().clone(),
                    "spriteBounds", new float[] { quad.getSprite().getMinU(), quad.getSprite().getMaxU(),
                        quad.getSprite().getMinV(), quad.getSprite().getMaxV() }));
                positions &= quad.getFormat().equals(DefaultVertexFormats.ITEM) && quad.getVertexData().length == 28;
                int[] words = quad.getVertexData();
                for (int vertex = 0; vertex < 4; vertex++) {
                    int offset = vertex * 7;
                    for (int axis = 0; axis < 3; axis++) positions &= Float.isFinite(Float.intBitsToFloat(words[offset + axis]));
                    float u = Float.intBitsToFloat(words[offset + 4]), v = Float.intBitsToFloat(words[offset + 5]);
                    uv &= Float.isFinite(u) && Float.isFinite(v) && u >= quad.getSprite().getMinU() - 1e-5
                        && u <= quad.getSprite().getMaxU() + 1e-5 && v >= quad.getSprite().getMinV() - 1e-5
                        && v <= quad.getSprite().getMaxV() + 1e-5;
                    int packed = words[offset + 6];
                    normals &= Math.abs((byte) packed / 127f - quad.getFace().getXOffset()) < .01
                        && Math.abs((byte) (packed >>> 8) / 127f - quad.getFace().getYOffset()) < .01
                        && Math.abs((byte) (packed >>> 16) / 127f - quad.getFace().getZOffset()) < .01;
                }
            }
            rows.add(Map.of("model", kind, "quads", quads.size(), "vertices", quads.size() * 4,
                "format", "ITEM", "finitePositions", positions, "normals", normals, "spriteUvs", uv,
                "quadHash", quadHash(quads), "rawQuads", rawQuads));
            if (!positions || !normals || !uv) throw new IllegalStateException("Invalid exported ITEM attributes: " + kind);
        }
        return Map.of("models", rows, "modelCount", 3, "wordsPerVertex", 7, "wordsPerQuad", 28);
    }

    static List<BakedQuad> quads(IBakedModel model) {
        var result = new ArrayList<>(model.getQuads(null, null, 0));
        for (EnumFacing face : EnumFacing.values()) result.addAll(model.getQuads(null, face, 0));
        return result;
    }

    static long quadHash(List<BakedQuad> quads) {
        long hash = 1;
        for (BakedQuad quad : quads) hash = hash * 31 + Arrays.hashCode(quad.getVertexData());
        return hash;
    }

    static float[] expectedMatrix(TransformType type) {
        float[] matrix = new float[16]; matrix[15] = 1;
        if (type == TransformType.NONE) { matrix[0] = matrix[5] = matrix[10] = 1; return matrix; }
        int ordinal = type.ordinal();
        matrix[0] = matrix[5] = matrix[10] = .35f + .025f * ordinal;
        matrix[12] = .01f * ordinal; matrix[13] = .015f * ordinal; matrix[14] = -.005f * ordinal;
        return matrix;
    }

    private static ItemTransformVec3f camera(TransformType type) {
        float[] matrix = expectedMatrix(type);
        return new ItemTransformVec3f(new Vector3f(0, 0, 0),
            new Vector3f(matrix[12], matrix[13], matrix[14]), new Vector3f(matrix[0], matrix[5], matrix[10]));
    }

    private static final ItemCameraTransforms CAMERAS = new ItemCameraTransforms(
        camera(TransformType.THIRD_PERSON_LEFT_HAND), camera(TransformType.THIRD_PERSON_RIGHT_HAND),
        camera(TransformType.FIRST_PERSON_LEFT_HAND), camera(TransformType.FIRST_PERSON_RIGHT_HAND),
        camera(TransformType.HEAD), camera(TransformType.GUI), camera(TransformType.GROUND), camera(TransformType.FIXED));

    void close() {
        owner();
        for (MeshPlan plan : retainedPlans) { plan.close(); closedPlans++; }
        retainedPlans.clear();
    }

    static void owner() {
        if (!Minecraft.getMinecraft().isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong item fixture owner thread");
    }

    static boolean causedByInjection(Throwable failure) {
        for (int depth = 0; failure != null && depth < 20; failure = failure.getCause(), depth++) {
            if (failure instanceof InjectedItemFailure) return true;
        }
        return false;
    }

    private final class ObservedModel implements IBakedModel {
        private final String kind;
        private final MeshPlan plan;
        private final Object modelAtlas;
        private final boolean builtIn;
        ObservedModel(String kind, MeshPlan plan, Object modelAtlas, boolean builtIn) {
            this.kind = kind; this.plan = plan; this.modelAtlas = modelAtlas; this.builtIn = builtIn;
        }
        private IBakedModel delegate() { return plan.borrowModel(modelAtlas); }
        @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) { return delegate().getQuads(state, side, seed); }
        @Override public boolean isAmbientOcclusion() { return true; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean isBuiltInRenderer() { return builtIn; }
        @Override public TextureAtlasSprite getParticleTexture() { return delegate().getParticleTexture(); }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
        @Override public ItemCameraTransforms getItemCameraTransforms() { return CAMERAS; }
        @Override public Pair<? extends IBakedModel, Matrix4f> handlePerspective(TransformType type) {
            perspective.accept(kind, type);
            return IBakedModel.super.handlePerspective(type);
        }
    }

    final class BuiltinRenderer extends TileEntityItemStackRenderer {
        ItemStack active = ItemStack.EMPTY;
        int calls, fastCalls, invalidCalls, thrown;
        @Override public void renderByItem(ItemStack raw) {
            owner(); calls++;
            if (raw.isEmpty() || raw.getItem() != builtinItem || (raw.hasTagCompound() && raw.getTagCompound().getBoolean("invalid"))) {
                invalidCalls++; return;
            }
            if (!active.isEmpty()) throw new IllegalStateException("Reentrant fixture item context");
            active = raw;
            try {
                draw(machinePlan);
                if (raw.hasTagCompound() && raw.getTagCompound().getBoolean("fast")) { fastCalls++; draw(fastPlan); }
                if (raw.hasTagCompound() && raw.getTagCompound().getBoolean("throw")) { thrown++; throw new InjectedItemFailure(); }
            } finally { active = ItemStack.EMPTY; }
        }
        @Override public void renderByItem(ItemStack raw, float partialTicks) { renderByItem(raw); }
        private void draw(MeshPlan plan) {
            GlStateManager.pushMatrix();
            try {
                // The outer native built-in route already translated by -.5.
                GlStateManager.translate(.5f, .5f, .5f);
                Minecraft.getMinecraft().getRenderItem().renderItem(active, plan.borrowModel(atlas));
            } finally { GlStateManager.popMatrix(); }
        }
    }

    private static final class InjectedItemFailure extends RuntimeException { }
}
