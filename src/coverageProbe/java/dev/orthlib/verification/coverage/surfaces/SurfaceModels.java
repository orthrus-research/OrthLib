package dev.orthlib.verification.coverage.surfaces;

import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.surfaces.facade.FacadeChecks;
import dev.orthlib.verification.r3.CoverCases;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyInteger;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.statemap.StateMap;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.event.RegistryEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Consumer-owned immutable model generations consumed by ordinary native world workers. */
final class SurfaceModels {
    static final PropertyInteger VARIANT = PropertyInteger.create("variant", 0, 13);
    final SampleBlock block = new SampleBlock();
    private final List<MeshPlan> retained = new ArrayList<>();
    private final Map<Integer, AtomicInteger> worldCalls = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> workerCalls = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> nativeCalls = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> generationCalls = new ConcurrentHashMap<>();
    volatile Generation current;
    int generations;
    int retired;

    void blocks(RegistryEvent.Register<Block> event) { event.getRegistry().register(block); }
    void mappings(ModelRegistryEvent event) { ModelLoader.setCustomStateMapper(block, new StateMap.Builder().ignore(VARIANT).build()); }
    void baked(ModelBakeEvent event) {
        owner();
        Object identity = new Object();
        var atlas = event.getModelManager().getTextureMap();
        var sprite = atlas.getAtlasSprite("minecraft:blocks/stone");
        var palette = CoverNativeChecks.sprites(atlas.getAtlasSprite("minecraft:blocks/iron_block"), sprite);
        List<MeshPlan> staged = new ArrayList<>();
        List<IBakedModel> models = new ArrayList<>();
        try {
            for (CoverCases.Side side : CoverCases.Side.values()) for (double thickness : List.of(0.0, 1.0 / 16)) {
                var input = new CoverCases.Input(side, thickness, true, CoverCases.Layer.SOLID, true, true, true, 0xff3a7cb1);
                MeshPlan plan = MeshPlan.bake(CoverCases.build(input).mesh().orElseThrow(), identity, palette, SurfaceModels::owner);
                staged.add(plan); models.add(plan.borrowModel(identity));
            }
            models.add(FacadeChecks.representative(sprite, false));
            models.add(FacadeChecks.representative(sprite, true));
            Generation next = new Generation(identity, ++generations, List.copyOf(models));
            event.getModelRegistry().putObject(new ModelResourceLocation(block.getRegistryName(), "normal"), new Model(next, sprite));
            retained.addAll(staged); current = next;
        } catch (Throwable failure) { staged.forEach(MeshPlan::close); throw failure; }
    }
    boolean allWorldModelsObserved() {
        for (int i = 0; i < 14; i++) if (!worldCalls.containsKey(i) || worldCalls.get(i).get() == 0) return false;
        return !nativeCalls.isEmpty();
    }
    boolean currentGenerationObserved() {
        if (current == null) return false;
        for (int i = 0; i < 14; i++) if (!generationCalls.containsKey(current.id() + ":" + i)) return false;
        return true;
    }
    Map<String, Object> observations() {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (int i = 0; i < 14; i++) counts.put(Integer.toString(i), worldCalls.getOrDefault(i, new AtomicInteger()).get());
        Map<String, Integer> workers = new java.util.TreeMap<>(); workerCalls.forEach((key, value) -> workers.put(key, value.get()));
        Map<String, Integer> nativeThreads = new java.util.TreeMap<>(); nativeCalls.forEach((key, value) -> nativeThreads.put(key, value.get()));
        result.put("variants", counts); result.put("workers", workers); result.put("generations", generations);
        result.put("native_threads", nativeThreads);
        Map<String, Integer> generations = new java.util.TreeMap<>(); generationCalls.forEach((key, value) -> generations.put(key, value.get()));
        result.put("generation_variants", generations);
        return result;
    }
    int plans() { return retained.size(); }
    void retire() { owner(); for (MeshPlan plan : retained) { plan.close(); retired++; } retained.clear(); current = null; }
    private static void owner() { if (!Minecraft.getMinecraft().isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong surface model owner"); }
    record Generation(Object atlas, int id, List<IBakedModel> models) { }

    final class Model implements IBakedModel {
        private final Generation generation;
        private final TextureAtlasSprite sprite;
        Model(Generation generation, TextureAtlasSprite sprite) { this.generation = generation; this.sprite = sprite; }
        @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) {
            int variant = state == null ? 0 : state.getValue(VARIANT);
            worldCalls.computeIfAbsent(variant, unused -> new AtomicInteger()).incrementAndGet();
            generationCalls.computeIfAbsent(generation.id() + ":" + variant, unused -> new AtomicInteger()).incrementAndGet();
            nativeCalls.computeIfAbsent(Thread.currentThread().getName(), unused -> new AtomicInteger()).incrementAndGet();
            if (!Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
                workerCalls.computeIfAbsent(Thread.currentThread().getName(), unused -> new AtomicInteger()).incrementAndGet();
            }
            return generation.models().get(variant).getQuads(state, side, seed);
        }
        @Override public boolean isAmbientOcclusion() { return true; }
        @Override public boolean isAmbientOcclusion(IBlockState state) {
            return generation.models().get(state == null ? 0 : state.getValue(VARIANT)).isAmbientOcclusion();
        }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return sprite; }
        @Override public ItemCameraTransforms getItemCameraTransforms() { return ItemCameraTransforms.DEFAULT; }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }

    static final class SampleBlock extends Block {
        SampleBlock() {
            super(Material.IRON); fullBlock = false;
            setRegistryName(new ResourceLocation(CoverageContext.MOD_ID, "surfaces_samples"));
            setTranslationKey(CoverageContext.MOD_ID + ".surfaces_samples"); setLightOpacity(0);
            setDefaultState(blockState.getBaseState().withProperty(VARIANT, 0));
        }
        @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, VARIANT); }
        @Override public IBlockState getStateFromMeta(int meta) { return getDefaultState().withProperty(VARIANT, Math.min(meta & 15, 13)); }
        @Override public int getMetaFromState(IBlockState state) { return state.getValue(VARIANT); }
        @Override public boolean isOpaqueCube(IBlockState state) { return false; }
        @Override public boolean isFullCube(IBlockState state) { return false; }
    }
}
