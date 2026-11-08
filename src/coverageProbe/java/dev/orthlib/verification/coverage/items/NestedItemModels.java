package dev.orthlib.verification.coverage.items;

import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.tileentity.TileEntityItemStackRenderer;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.event.RegistryEvent;
import org.apache.commons.lang3.tuple.Pair;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import javax.vecmath.Matrix4f;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** New consumer composition fixture; no owner Toolbelt implementation is copied. */
final class NestedItemModels {
    static final int RED = 0xffff2020, BLUE = 0xff2020ff, GREEN = 0xff20ff20;
    final Item shellItem = item("nested_shell");
    final Item selectedItem = item("nested_selected");
    final List<MeshPlan> retainedPlans = new ArrayList<>();
    int generations, closedPlans;
    private final List<Map<String, Object>> generationRows = new ArrayList<>();
    private final List<Map<String, Object>> definitionRows = new ArrayList<>();
    private final Map<TransformType, Trace> latest = new EnumMap<>(TransformType.class);
    private final Map<IBakedModel, Integer> modelIds = new IdentityHashMap<>();
    private int nextModelId;
    private final NestedRenderer renderer = new NestedRenderer();
    private CoverageContext context;
    private String caseId = "unarmed";
    private Generation current;
    private Transaction active;
    private long transactions;

    NestedItemModels() { shellItem.setTileEntityItemStackRenderer(renderer); }
    private static Item item(String name) {
        return new Item().setRegistryName(new ResourceLocation(CoverageContext.MOD_ID, name))
            .setTranslationKey(CoverageContext.MOD_ID + "." + name);
    }
    void registerItems(RegistryEvent.Register<Item> event) { event.getRegistry().registerAll(shellItem, selectedItem); }
    void registerModels(ModelRegistryEvent event) {
        ModelLoader.setCustomModelResourceLocation(shellItem, 0, location(shellItem));
        ModelLoader.setCustomModelResourceLocation(selectedItem, 0, location(selectedItem));
    }
    private static ModelResourceLocation location(Item item) { return new ModelResourceLocation(item.getRegistryName(), "inventory"); }

    void bake(ModelBakeEvent event) {
        ItemModels.owner();
        if (generations >= 3) throw new IllegalStateException("Unexpected nested resource generation");
        int generation = generations + 1;
        Object atlas = new Object();
        IBakedModel nativeTool = event.getModelRegistry().getObject(location(shellItem));
        IBakedModel nativeSelected = event.getModelRegistry().getObject(location(selectedItem));
        if (nativeTool == null || nativeSelected == null || nativeTool.isBuiltInRenderer()) throw new IllegalStateException("Missing native source models");
        TextureAtlasSprite sprite = event.getModelManager().getTextureMap().getAtlasSprite("minecraft:blocks/iron_block");
        var staged = new ArrayList<MeshPlan>();
        try {
            MeshPlan storedPlan = bakePlan(atlas, sprite, GREEN, true); staged.add(storedPlan);
            MeshPlan selectedA = bakePlan(atlas, sprite, RED, false); staged.add(selectedA);
            MeshPlan selectedB = bakePlan(atlas, sprite, BLUE, false); staged.add(selectedB);
            var stored = new ComponentModel("stored", storedPlan.borrowModel(atlas));
            var first = new ComponentModel("selected", selectedA.borrowModel(atlas));
            var second = new ComponentModel("selected", selectedB.borrowModel(atlas));
            // Exercise the native registry capture-before-wrapper seam under our own namespace.
            event.getModelRegistry().putObject(location(shellItem), stored);
            IBakedModel originalStored = event.getModelRegistry().getObject(location(shellItem));
            var outer = new OuterModel(nativeTool, originalStored);
            var selectedEntry = new SelectedEntry(nativeSelected, first, second);
            event.getModelRegistry().putObject(location(shellItem), outer);
            event.getModelRegistry().putObject(location(selectedItem), selectedEntry);
            current = new Generation(generation, outer, stored, first, second, selectedEntry);
            retainedPlans.addAll(staged);
            generations = generation;
            generationRows.add(Map.of("generation", generation, "storedOriginalModelId", stored.id,
                "storedRetainedModelId", originalStored == stored ? stored.id : -1,
                "storedOriginalBuiltIn", originalStored.isBuiltInRenderer(), "outerWrapperModelId", outer.id,
                "selectedEntryModelId", selectedEntry.id, "selectedAModelId", first.id, "selectedBModelId", second.id,
                "storedRegisteredBeforeWrap", originalStored == stored,
                "outerRegisteredAfterWrap", event.getModelRegistry().getObject(location(shellItem)) == outer));
            for (ComponentModel model : List.of(stored, first, second)) {
                var nativeQuads = ItemModels.quads(model.delegate).stream().map(quad -> Map.<String, Object>of(
                    "face", quad.getFace().name(), "words", quad.getVertexData().clone(), "tint", quad.getTintIndex(),
                    "diffuse", quad.shouldApplyDiffuseLighting())).toList();
                definitionRows.add(Map.of("generation", generation, "modelId", model.id, "role", model.role,
                    "argb", model == stored ? GREEN : model == first ? RED : BLUE, "quads", nativeQuads));
            }
        } catch (RuntimeException | Error failure) {
            staged.forEach(MeshPlan::close); throw failure;
        }
    }

    private static MeshPlan bakePlan(Object atlas, TextureAtlasSprite sprite, int argb, boolean frame) {
        List<double[]> pieces = frame ? List.of(new double[]{.1, .1, .3, .9}, new double[]{.7, .1, .9, .9},
            new double[]{.3, .1, .7, .3}, new double[]{.3, .7, .7, .9}) : List.of(new double[]{.25, .25, .75, .75});
        var quads = new ArrayList<MeshQuad>();
        for (double[] piece : pieces) {
            var vertices = List.of(vertex(piece[0], piece[1]), vertex(piece[2], piece[1]),
                vertex(piece[2], piece[3]), vertex(piece[0], piece[3]));
            quads.add(MeshQuad.of(vertices, 0, Optional.empty()));
            quads.add(MeshQuad.of(List.of(vertices.get(0), vertices.get(3), vertices.get(2), vertices.get(1)), 0, Optional.empty()));
        }
        return MeshPlan.bake(MeshDefinition.of(quads, List.of(new MeshMaterial("minecraft:blocks/iron_block", argb, -1, false))),
            atlas, Map.of("minecraft:blocks/iron_block", sprite), ItemModels::owner);
    }
    private static MeshVertex vertex(double x, double y) { return new MeshVertex(new Point3(x, y, .5), x, 1 - y); }

    void start(CoverageContext context) { this.context = context; }
    void arm(String id) { ItemModels.owner(); caseId = id; latest.clear(); }
    List<Trace> latest() { ItemModels.owner(); return List.copyOf(latest.values()); }
    IBakedModel outerModel() { return current.outer; }
    List<Map<String, Object>> generationInfo() { return List.copyOf(generationRows); }
    Map<String, Object> definitions() {
        return Map.of("models", List.copyOf(definitionRows), "selectedBounds", List.of(.25, .25, .5, .75, .75, .5),
            "storedBounds", List.of(List.of(.1, .1, .5, .3, .9, .5), List.of(.7, .1, .5, .9, .9, .5),
                List.of(.3, .1, .5, .7, .3, .5), List.of(.3, .7, .5, .7, .9, .5)),
            "policy", "opaque unlit untextured coplanar component composition; not texture parity");
    }
    boolean activeEmpty() { return active == null; }
    ItemStack stack(int selection, boolean postSelectedFailure) {
        ItemStack stack = new ItemStack(shellItem);
        var tag = new NBTTagCompound(); tag.setInteger("selection", selection); tag.setBoolean("postSelectedFailure", postSelectedFailure);
        stack.setTagCompound(tag); return stack;
    }
    void close() { ItemModels.owner(); for (MeshPlan plan : retainedPlans) { plan.close(); closedPlans++; } retainedPlans.clear(); }
    static boolean causedByInjection(Throwable failure) {
        for (int i = 0; failure != null && i < 20; i++, failure = failure.getCause()) if (failure instanceof InjectedFailure) return true;
        return false;
    }

    record Trace(Map<String, Object> data, List<NestedPixelChecks.Component> components) { }
    private record Generation(int number, OuterModel outer, ComponentModel stored, ComponentModel first,
                              ComponentModel second, SelectedEntry selectedEntry) { }

    private class DelegateModel implements IBakedModel {
        final int id;
        final IBakedModel delegate;
        DelegateModel(IBakedModel delegate) { this.id = modelIds.computeIfAbsent(this, ignored -> ++nextModelId); this.delegate = delegate; }
        @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) { return delegate.getQuads(state, side, seed); }
        @Override public boolean isAmbientOcclusion() { return false; }
        @Override public boolean isGui3d() { return false; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return delegate.getParticleTexture(); }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
        @Override public ItemCameraTransforms getItemCameraTransforms() { return delegate.getItemCameraTransforms(); }
        @Override public Pair<? extends IBakedModel, Matrix4f> handlePerspective(TransformType type) {
            if (active != null) active.innerPerspectives++;
            return Pair.of(this, delegate.handlePerspective(type).getRight());
        }
    }
    private final class ComponentModel extends DelegateModel {
        final String role;
        ComponentModel(String role, IBakedModel delegate) { super(delegate); this.role = role; }
        @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) {
            List<BakedQuad> result = super.getQuads(state, side, seed);
            if (active != null) {
                var event = active.event(role + "_quads", id);
                event.put("bucket", side == null ? "GENERAL" : side.name()); event.put("quads", result.size());
                event.put("nativeState", emissionState());
                if (side == null && !result.isEmpty()) active.components.add(new NestedPixelChecks.Component(role,
                    floats(GL11.GL_MODELVIEW_MATRIX), floats(GL11.GL_PROJECTION_MATRIX), viewport()));
            }
            return result;
        }
    }
    private final class OuterModel extends DelegateModel {
        final IBakedModel stored;
        TransformType transform = TransformType.NONE;
        OuterModel(IBakedModel nativeTool, IBakedModel stored) { super(nativeTool); this.stored = stored; }
        @Override public boolean isBuiltInRenderer() { return true; }
        @Override public Pair<? extends IBakedModel, Matrix4f> handlePerspective(TransformType type) {
            transform = type;
            return super.handlePerspective(type);
        }
    }
    private final class SelectedEntry extends DelegateModel {
        private final ComponentModel first, second;
        SelectedEntry(IBakedModel nativeSource, ComponentModel first, ComponentModel second) {
            super(nativeSource); this.first = first; this.second = second;
        }
        @Override public ItemOverrideList getOverrides() {
            return new ItemOverrideList(List.of()) {
                @Override public IBakedModel handleItemState(IBakedModel original, ItemStack stack, World world, EntityLivingBase entity) {
                    if (active == null) throw new IllegalStateException("Unscoped nested override");
                    var event = active.event("override_enter", id);
                    event.put("worldNull", world == null); event.put("entityNull", entity == null);
                    event.put("originalModelId", original == SelectedEntry.this ? id : -1);
                    event.put("selectedStack", stackFacts(stack));
                    if (world != null || entity != null || original != SelectedEntry.this) throw new IllegalStateException("Unexpected native override inputs");
                    int variant = stack.getTagCompound().getInteger("variant");
                    if (variant == 3) {
                        active.exceptionStage = "override"; active.event("override_throw", id); throw new InjectedFailure();
                    }
                    ComponentModel selected = variant == 1 ? first : variant == 2 ? second : null;
                    if (selected == null) throw new IllegalStateException("Unregistered nested selection");
                    active.selectedModel = selected.id;
                    active.event("override_return", selected.id);
                    return selected;
                }
            };
        }
    }

    private final class NestedRenderer extends TileEntityItemStackRenderer {
        @Override public void renderByItem(ItemStack outer) {
            ItemModels.owner();
            if (active != null || context == null || outer.getItem() != shellItem) throw new IllegalStateException("Invalid nested fixture owner/context");
            Generation generation = current;
            var transaction = new Transaction(++transactions, generation, outer);
            active = transaction;
            CoverageState state = null;
            ItemLighting lights = null;
            boolean arraysPushed = false;
            Map<String, Object> arraysBefore = ItemPixelChecks.clientArrays();
            ItemStack selected = ItemStack.EMPTY;
            transaction.event("outer_enter", generation.outer.id);
            try {
                state = new CoverageState(); lights = new ItemLighting();
                GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT); arraysPushed = true;
                OpenGlHelper.glUseProgram(0);
                GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit); GlStateManager.disableTexture2D();
                GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit); GlStateManager.disableTexture2D();
                GlStateManager.disableLighting(); GlStateManager.disableFog(); GlStateManager.disableBlend();
                GlStateManager.enableDepth(); GlStateManager.depthFunc(GL11.GL_LEQUAL); GlStateManager.depthMask(true);
                GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
                GlStateManager.color(1, 1, 1, 1); GlStateManager.matrixMode(GL11.GL_MODELVIEW);
                GlStateManager.translate(.5f, .5f, .5f);
                if (transaction.selection != 0) {
                    selected = new ItemStack(selectedItem); var tag = new NBTTagCompound(); tag.setInteger("variant", transaction.selection); selected.setTagCompound(tag);
                    transaction.selectedBefore = stackFacts(selected);
                    IBakedModel model = context.minecraft.getRenderItem().getItemModelWithOverrides(selected, null, null);
                    GlStateManager.disableLighting();
                    transaction.event("selected_begin", transaction.selectedModel);
                    context.minecraft.getRenderItem().renderItem(selected, model);
                    transaction.event("selected_end", transaction.selectedModel);
                    if (transaction.postFailure) {
                        transaction.exceptionStage = "post_selected";
                        transaction.event("post_selected_throw", transaction.selectedModel); throw new InjectedFailure();
                    }
                }
                // The native segmented item path can enable lighting on return.
                GlStateManager.disableLighting();
                transaction.event("stored_begin", generation.stored.id);
                context.minecraft.getRenderItem().renderItem(outer, generation.outer.stored);
                transaction.event("stored_end", generation.stored.id);
                transaction.completed = true;
            } finally {
                if (arraysPushed) GL11.glPopClientAttrib();
                if (state != null) state.close();
                if (lights != null) lights.close();
                transaction.outerAfter = stackFacts(outer); transaction.selectedAfter = stackFacts(selected);
                transaction.stateRestored = state != null && state.restored();
                transaction.lightingRestored = lights != null && lights.restored();
                transaction.arraysBefore = arraysBefore; transaction.arraysAfter = ItemPixelChecks.clientArrays();
                transaction.event("outer_finally", generation.outer.id);
                active = null;
                latest.put(generation.outer.transform, transaction.freeze());
            }
        }
        @Override public void renderByItem(ItemStack outer, float partialTicks) { renderByItem(outer); }
    }

    private final class Transaction {
        final long id;
        final Generation generation;
        final TransformType transform;
        final int selection;
        final boolean postFailure;
        final long frame, tick;
        final String armedCase;
        final Map<String, Object> outerBefore;
        final List<Map<String, Object>> events = new ArrayList<>();
        final List<NestedPixelChecks.Component> components = new ArrayList<>();
        Map<String, Object> outerAfter = Map.of(), selectedBefore = stackFacts(ItemStack.EMPTY), selectedAfter = Map.of();
        Map<String, Object> arraysBefore = Map.of(), arraysAfter = Map.of();
        int selectedModel, innerPerspectives;
        boolean completed, stateRestored, lightingRestored;
        String exceptionStage = "none";
        Transaction(long id, Generation generation, ItemStack outer) {
            this.id = id; this.generation = generation; transform = generation.outer.transform;
            selection = outer.hasTagCompound() ? outer.getTagCompound().getInteger("selection") : 0;
            postFailure = outer.hasTagCompound() && outer.getTagCompound().getBoolean("postSelectedFailure");
            frame = context.frames(); tick = context.ticks(); armedCase = caseId; outerBefore = stackFacts(outer);
        }
        Map<String, Object> event(String name, int model) {
            var row = new LinkedHashMap<String, Object>(); row.put("event", name); row.put("sequence", events.size() + 1);
            row.put("modelId", model); row.put("nativeStack", nativeStack()); events.add(row); return row;
        }
        Trace freeze() {
            var data = new LinkedHashMap<String, Object>();
            data.put("transactionId", id); data.put("caseId", armedCase); data.put("transform", transform.name());
            data.put("threadId", Thread.currentThread().threadId()); data.put("ownerThread", context.minecraft.isCallingFromMinecraftThread());
            data.put("generation", generation.number); data.put("drawFrame", frame); data.put("drawTick", tick);
            data.put("outerModelId", generation.outer.id); data.put("storedModelId", generation.stored.id);
            data.put("selectedModelId", selectedModel); data.put("selection", selection); data.put("postSelectedFailure", postFailure);
            data.put("outerStackBefore", outerBefore); data.put("outerStackAfter", outerAfter);
            data.put("selectedStackBefore", selectedBefore); data.put("selectedStackAfter", selectedAfter);
            data.put("events", List.copyOf(events)); data.put("contextEmpty", active == null);
            data.put("completed", completed); data.put("exceptionStage", exceptionStage); data.put("innerPerspectiveCalls", innerPerspectives);
            data.put("stateRestored", stateRestored); data.put("lightingRestored", lightingRestored);
            data.put("clientArraysBefore", arraysBefore); data.put("clientArraysAfter", arraysAfter);
            return new Trace(Map.copyOf(data), List.copyOf(components));
        }
    }

    private static Map<String, Object> stackFacts(ItemStack stack) {
        if (stack.isEmpty()) return Map.of("item", "empty", "count", 0, "selection", 0, "variant", 0,
            "postSelectedFailure", false, "nbt", "", "nbtSha256", sha(""));
        var tag = stack.getTagCompound(); String nbt = tag == null ? "" : tag.toString();
        return Map.of("item", stack.getItem().getRegistryName().toString(), "count", stack.getCount(),
            "selection", tag == null ? 0 : tag.getInteger("selection"), "variant", tag == null ? 0 : tag.getInteger("variant"),
            "postSelectedFailure", tag != null && tag.getBoolean("postSelectedFailure"), "nbt", nbt, "nbtSha256", sha(nbt));
    }
    private static String sha(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static List<Map<String, Object>> nativeStack() {
        return StackWalker.getInstance().walk(frames -> frames.limit(32)
            .map(frame -> Map.<String, Object>of("class", frame.getClassName(), "method", frame.getMethodName())).toList());
    }
    private static Map<String, Object> emissionState() {
        var result = new LinkedHashMap<String, Object>();
        result.put("lighting", GL11.glIsEnabled(GL11.GL_LIGHTING)); result.put("fog", GL11.glIsEnabled(GL11.GL_FOG));
        result.put("blend", GL11.glIsEnabled(GL11.GL_BLEND)); result.put("program", GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
        result.put("srgb", GL11.glIsEnabled(GL30.GL_FRAMEBUFFER_SRGB)); result.put("depthFunc", GL11.glGetInteger(GL11.GL_DEPTH_FUNC));
        result.put("depthWrite", GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit); result.put("lightmapTexture", GL11.glIsEnabled(GL11.GL_TEXTURE_2D));
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit); result.put("defaultTexture", GL11.glIsEnabled(GL11.GL_TEXTURE_2D));
        return result;
    }
    private static float[] floats(int key) {
        var values = BufferUtils.createFloatBuffer(16); GL11.glGetFloatv(key, values); float[] result = new float[16]; values.get(result); return result;
    }
    private static int[] viewport() {
        var values = BufferUtils.createIntBuffer(4); GL11.glGetIntegerv(GL11.GL_VIEWPORT, values); int[] result = new int[4]; values.get(result); return result;
    }
    private static final class InjectedFailure extends RuntimeException { }
}
