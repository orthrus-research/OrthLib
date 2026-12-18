package dev.orthlib.verification.coverage.geometry;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.r3.PipeCases;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.properties.PropertyInteger;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.block.statemap.StateMap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.MinecraftForgeClient;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.common.property.ExtendedBlockState;
import net.minecraftforge.common.property.IExtendedBlockState;
import net.minecraftforge.common.property.IUnlistedProperty;
import net.minecraftforge.event.RegistryEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Consumer policy: immutable state chooses separately baked body and overlay plans. */
final class GeometryModels {
    static final PropertyInteger VARIANT = PropertyInteger.create("variant", 0, 3);
    static final InputProperty INPUT = new InputProperty();
    final AtomicLong actualCalls = new AtomicLong();
    final AtomicLong extendedCalls = new AtomicLong();
    final Map<String, AtomicLong> modelCalls = new ConcurrentHashMap<>();
    final AtomicInteger tintCalls = new AtomicInteger();
    final AtomicInteger tintColor = new AtomicInteger(0xffffffff);
    final AtomicBoolean throwTint = new AtomicBoolean();
    final ProbeBlock machine = new ProbeBlock("machine");
    final ProbeBlock pipe = new ProbeBlock("pipe");
    final ProbeBlock frame = new ProbeBlock("frame");
    final List<ProbeBlock> styles = List.of(new ProbeBlock("cable"),new ProbeBlock("fluid"),new ProbeBlock("item"),
        new ProbeBlock("optical"),new ProbeBlock("laser"));
    final List<MeshPlan> retained = new ArrayList<>();
    volatile Generation current;
    int generations;
    int retired;

    List<ProbeBlock> blocks() { var result=new ArrayList<>(List.of(machine,pipe,frame));result.addAll(styles);return List.copyOf(result); }
    void blocks(RegistryEvent.Register<Block> event) { for(Block block:blocks())event.getRegistry().register(block); }
    void items(RegistryEvent.Register<Item> event) {
        for (Block block : blocks()) event.getRegistry().register(new ItemBlock(block).setRegistryName(block.getRegistryName()));
    }
    void mappings(ModelRegistryEvent event) {
        for (Block block : blocks()) {
            ModelLoader.setCustomStateMapper(block, new StateMap.Builder().ignore(VARIANT).build());
            for (int meta = 0; meta < 4; meta++) ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(block), meta,
                new ModelResourceLocation(block.getRegistryName(), "inventory"));
        }
    }
    void bake(ModelBakeEvent event) {
        owner();
        if (generations >= 3) throw new IllegalStateException("Unexpected geometry model generation");
        Object atlas = new Object();
        var textures = event.getModelManager().getTextureMap();
        var sprites = new LinkedHashMap<>(Map.of("minecraft:blocks/iron_block", textures.getAtlasSprite("minecraft:blocks/iron_block"),
            "minecraft:blocks/gold_block", textures.getAtlasSprite("minecraft:blocks/gold_block"),
            "minecraft:blocks/stone", textures.getAtlasSprite("minecraft:blocks/stone"),
            "orthlib:verification/pipe_open", textures.getAtlasSprite("minecraft:blocks/gold_block"),
            "orthlib:verification/pipe_side", textures.getAtlasSprite("minecraft:blocks/iron_block")));
        sprites.putAll(NativeMaterialPolicies.sprites(textures));
        List<MeshPlan> staged = new ArrayList<>();
        try {
            MeshPlan full = plan(box(Bounds3.of(0, 0, 0, 1, 1, 1), "minecraft:blocks/iron_block", 0xff85b6d9), atlas, sprites, staged);
            MeshPlan inset = plan(box(Bounds3.of(.125, .25, .375, .875, .75, .625), "minecraft:blocks/iron_block", 0xffd98937), atlas, sprites, staged);
            MeshPlan overlay = plan(MeshDefinition.of(List.of(MeshQuad.cuboidFace(Bounds3.of(.2, .2, -.003, .8, .8, -.002),
                BoxFace.MIN_Z, 0, true)), List.of(new MeshMaterial("minecraft:blocks/gold_block", 0xffffffff, -1, true))), atlas, sprites, staged);
            MeshPlan southOverlay = plan(MeshDefinition.of(List.of(MeshQuad.cuboidFace(Bounds3.of(.2, .3, .626, .8, .7, .627),
                BoxFace.MAX_Z, 0, true)), List.of(new MeshMaterial("minecraft:blocks/gold_block", 0xffffffff, -1, true))), atlas, sprites, staged);
            var pipeInput = new PipeCases.PipeInput("world_six_connections", .375f, 63, 0, 0);
            MeshPlan pipePlan = plan(PipeCases.fixture(pipeInput).definition(), atlas, sprites, staged);
            MeshPlan framePlan = plan(PipeCases.frameDefinition(0x15).orElseThrow(), atlas, sprites, staged);
            MeshPlan frameBorder = plan(BorderMeshes.definition(EnumFacing.SOUTH,5).orElseThrow(),atlas,sprites,staged);
            Map<String,Map<BlockRenderLayer,MeshPlan>> stylePlans=new LinkedHashMap<>();
            for(var style:NativeMaterialPolicies.representativeWorldCases()) {
                BlockRenderLayer layer=style.inputs().get("currentLayer").equals("BLOOM")?BlockRenderLayer.TRANSLUCENT:BlockRenderLayer.CUTOUT;
                stylePlans.computeIfAbsent(style.family(),ignored->new LinkedHashMap<>()).put(layer,
                    plan(NativeMaterialPolicies.definition(style).orElseThrow(),atlas,sprites,staged));
            }
            Map<String,List<Float>> spriteBounds=new LinkedHashMap<>();
            stylePlans.replaceAll((family,layers)->Map.copyOf(layers));
            sprites.forEach((id,sprite)->spriteBounds.put(id,List.of(sprite.getMinU(),sprite.getMaxU(),sprite.getMinV(),sprite.getMaxV())));
            Generation next = new Generation(atlas, ++generations, full, inset, overlay, southOverlay, pipePlan, framePlan,
                frameBorder,Map.copyOf(stylePlans),Map.copyOf(spriteBounds));
            for (ProbeBlock block : blocks()) {
                IBakedModel model = new DynamicModel(block.kind, next);
                event.getModelRegistry().putObject(new ModelResourceLocation(block.getRegistryName(), "normal"), model);
                event.getModelRegistry().putObject(new ModelResourceLocation(block.getRegistryName(), "inventory"), model);
            }
            retained.addAll(staged); current = next;
        } catch (Throwable failure) { staged.forEach(MeshPlan::close); throw failure; }
    }
    void installTint() {
        owner();
        Minecraft.getMinecraft().getBlockColors().registerBlockColorHandler((state, view, position, index) -> {
            tintCalls.incrementAndGet();
            if (throwTint.getAndSet(false)) throw new IllegalStateException("coverage deliberate tint failure");
            return tintColor.get();
        }, machine);
    }
    void retire() { owner(); for (MeshPlan plan : retained) { plan.close(); retired++; } retained.clear(); current = null; }
    private static MeshPlan plan(MeshDefinition definition, Object atlas, Map<String, TextureAtlasSprite> sprites, List<MeshPlan> staged) {
        MeshPlan plan = MeshPlan.bake(definition, atlas, sprites, GeometryModels::owner); staged.add(plan); return plan;
    }
    static MeshDefinition box(Bounds3 bounds, String sprite, int argb) {
        List<MeshQuad> faces = new ArrayList<>();
        for (BoxFace face : BoxFace.values()) faces.add(MeshQuad.cuboidFace(bounds, face, 0, true));
        return MeshDefinition.of(faces, List.of(new MeshMaterial(sprite, argb, -1, true)));
    }
    static void owner() { if (!Minecraft.getMinecraft().isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong geometry model owner"); }
    record Generation(Object atlas, int id, MeshPlan full, MeshPlan inset, MeshPlan overlay, MeshPlan southOverlay,
                      MeshPlan pipe, MeshPlan frame, MeshPlan frameBorder,
                      Map<String,Map<BlockRenderLayer,MeshPlan>> styles,Map<String,List<Float>> spriteBounds) { }
    record MachineInput(int variant, int paint, EnumFacing front) { }
    private static final class InputProperty implements IUnlistedProperty<MachineInput> {
        public String getName() { return "geometry_immutable_input"; }
        public boolean isValid(MachineInput input) { return input != null; }
        public Class<MachineInput> getType() { return MachineInput.class; }
        public String valueToString(MachineInput input) { return input.toString(); }
    }
    final class ProbeBlock extends Block {
        final String kind;
        ProbeBlock(String kind) {
            super(Material.IRON); this.kind = kind; this.fullBlock = false;
            setRegistryName(new ResourceLocation(CoverageContext.MOD_ID, "geometry_" + kind));
            setTranslationKey(CoverageContext.MOD_ID + ".geometry_" + kind);
            setDefaultState(blockState.getBaseState().withProperty(VARIANT, 0)); setLightOpacity(0); setHardness(1);
        }
        @Override protected BlockStateContainer createBlockState() {
            return new ExtendedBlockState(this, new IProperty<?>[] {VARIANT}, new IUnlistedProperty<?>[] {INPUT});
        }
        @Override public IBlockState getStateFromMeta(int meta) { return getDefaultState().withProperty(VARIANT, meta & 3); }
        @Override public int getMetaFromState(IBlockState state) { return state.getValue(VARIANT); }
        @Override public IBlockState getActualState(IBlockState state, IBlockAccess world, BlockPos pos) { actualCalls.incrementAndGet(); return state; }
        @Override public IBlockState getExtendedState(IBlockState state, IBlockAccess world, BlockPos pos) {
            extendedCalls.incrementAndGet(); int variant = state.getValue(VARIANT);
            if (variant == 2) return state; // Actual absent immutable input, rather than another valid selection.
            return ((IExtendedBlockState) state).withProperty(INPUT, new MachineInput(variant,
                variant == 1 ? 0xffd98937 : 0xff85b6d9, variant == 1 ? EnumFacing.SOUTH : EnumFacing.NORTH));
        }
        @Override public boolean isOpaqueCube(IBlockState state) { return false; }
        @Override public boolean isFullCube(IBlockState state) { return false; }
        @Override public boolean canRenderInLayer(IBlockState state, BlockRenderLayer layer) {
            if(List.of("cable","fluid","item","optical","laser").contains(kind))
                return layer==BlockRenderLayer.CUTOUT||(kind.equals("laser")&&layer==BlockRenderLayer.TRANSLUCENT);
            return layer == BlockRenderLayer.SOLID || ((kind.equals("machine")||kind.equals("frame")) && layer == BlockRenderLayer.CUTOUT);
        }
    }
    final class DynamicModel implements IBakedModel {
        final String kind; final Generation generation;
        DynamicModel(String kind, Generation generation) { this.kind = kind; this.generation = generation; }
        public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) {
            BlockRenderLayer layer = MinecraftForgeClient.getRenderLayer();
            MachineInput input = state instanceof IExtendedBlockState extended ? extended.getValue(INPUT) : null;
            int variant = input == null ? -1 : input.variant();
            String key = generation.id + ":" + kind + ":" + variant + ":" + (layer == null ? "ITEM" : layer.name())
                + ":" + (Minecraft.getMinecraft().isCallingFromMinecraftThread() ? "owner" : "worker");
            modelCalls.computeIfAbsent(key, ignored -> new AtomicLong()).incrementAndGet();
            if(generation.styles.containsKey(kind)) {
                MeshPlan style=generation.styles.get(kind).get(layer==null?BlockRenderLayer.CUTOUT:layer);
                return style==null?List.of():style.borrowModel(generation.atlas).getQuads(state,side,seed);
            }
            if (layer != null && layer != BlockRenderLayer.SOLID && layer != BlockRenderLayer.CUTOUT) return List.of();
            if (kind.equals("machine") && (input == null || !valid(input))) return List.of();
            if (kind.equals("pipe") && layer == BlockRenderLayer.CUTOUT) return List.of();
            MeshPlan plan = kind.equals("pipe") ? generation.pipe : kind.equals("frame")
                ? (layer==BlockRenderLayer.CUTOUT?generation.frameBorder:generation.frame)
                : layer == BlockRenderLayer.CUTOUT ? (input.front() == EnumFacing.SOUTH ? generation.southOverlay : generation.overlay)
                : variant == 1 ? generation.inset : generation.full;
            return plan.borrowModel(generation.atlas).getQuads(state, side, seed);
        }
        public boolean isAmbientOcclusion() { return true; }
        public boolean isGui3d() { return true; }
        public boolean isBuiltInRenderer() { return false; }
        public TextureAtlasSprite getParticleTexture() { return generation.full.borrowModel(generation.atlas).getParticleTexture(); }
        public ItemCameraTransforms getItemCameraTransforms() { return ItemCameraTransforms.DEFAULT; }
        public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
        private boolean valid(MachineInput input) {
            return (input.variant()==0 && input.paint()==0xff85b6d9 && input.front()==EnumFacing.NORTH)
                || (input.variant()==1 && input.paint()==0xffd98937 && input.front()==EnumFacing.SOUTH);
        }
    }
}
