package dev.orthlib.verification.mesh;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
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
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Probe-owned policy and models; production API owns the admitted mesh plans. */
final class MeshModels {
    static final MeshModels INSTANCE = new MeshModels();
    static final AtomicLong GENERATION = new AtomicLong();
    static final ContextProperty CONTEXT = new ContextProperty();
    static final ProbeBlock MACHINE = new ProbeBlock(true);
    static final ProbeBlock PLATE = new ProbeBlock(false);
    static volatile Plans current;
    static volatile Object atlas = new Object();
    static int created;
    static int retired;
    static final List<MeshPlan> retiredPlans = new ArrayList<>();
    static final List<Plans> retiring = new ArrayList<>();

    @SubscribeEvent public void blocks(RegistryEvent.Register<Block> event) {
        event.getRegistry().registerAll(MACHINE, PLATE);
    }

    @SubscribeEvent public void items(RegistryEvent.Register<Item> event) {
        event.getRegistry().registerAll(new ItemBlock(MACHINE).setRegistryName(MACHINE.getRegistryName()),
            new ItemBlock(PLATE).setRegistryName(PLATE.getRegistryName()));
    }

    @SubscribeEvent public void mappings(ModelRegistryEvent event) {
        for (Block block : List.of(MACHINE, PLATE)) {
            ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(block), 0,
                new ModelResourceLocation(block.getRegistryName(), "inventory"));
        }
    }

    @SubscribeEvent public void baked(ModelBakeEvent event) {
        owner();
        MeshCosts.Span setup = MeshCosts.start();
        var textureMap = event.getModelManager().getTextureMap();
        var sprites = Map.of("orthlib_mesh_probe:body", textureMap.getAtlasSprite("minecraft:blocks/iron_block"),
            "orthlib_mesh_probe:overlay", textureMap.getAtlasSprite("minecraft:blocks/glass"),
            "orthlib_mesh_probe:plate", textureMap.getAtlasSprite("minecraft:blocks/gold_block"));
        Object nextAtlas = new Object();
        MeshDefinition body = cuboid(Bounds3.of(0, 0, 0, 1, 1, 1), "body");
        MeshDefinition overlay = MeshDefinition.of(List.of(MeshQuad.cuboidFace(
            Bounds3.of(.15, .15, -.003, .85, .85, -.002), BoxFace.MIN_Z, 0, false)),
            List.of(new MeshMaterial("orthlib_mesh_probe:overlay", 0xffffffff, -1, true)));
        MeshDefinition plate = cuboid(Bounds3.of(.1, .125, .1, .9, .25, .9), "plate");
        var setupCost = setup.end();
        var planCosts = new ArrayList<Map<String, Object>>(3);
        Plans next = new Plans(nextAtlas, MeshCosts.bake("body", body, nextAtlas, sprites, 6, planCosts),
            MeshCosts.bake("overlay", overlay, nextAtlas, sprites, 1, planCosts),
            MeshCosts.bake("plate", plate, nextAtlas, sprites, 6, planCosts));
        created += 3;
        Plans previous = current;
        atlas = nextAtlas;
        current = next;
        GENERATION.incrementAndGet();
        MeshCosts.baked(GENERATION.get(), setupCost, planCosts);
        for (Block block : List.of(MACHINE, PLATE)) {
            IBakedModel model = new ProbeModel(block == MACHINE, next);
            event.getModelRegistry().putObject(new ModelResourceLocation(block.getRegistryName(), "normal"), model);
            event.getModelRegistry().putObject(new ModelResourceLocation(block.getRegistryName(), "inventory"), model);
        }
        // Keep the one old CPU generation until native world workers have stopped.
        // No global renderer lifetime is inferred from ModelBakeEvent alone.
        if (previous != null) {
            if (retiring.size() >= 2) throw new IllegalStateException("Unexpected excess model reloads");
            retiring.add(previous);
        }
    }

    private static MeshDefinition cuboid(Bounds3 bounds, String sprite) {
        List<MeshQuad> faces = new ArrayList<>(6);
        for (BoxFace face : BoxFace.values()) faces.add(MeshQuad.cuboidFace(bounds, face, 0, false));
        return MeshDefinition.of(faces, List.of(new MeshMaterial("orthlib_mesh_probe:" + sprite, 0xffffffff, -1, true)));
    }

    static void validate(MeshReceipt receipt) {
        owner();
        var plans = current;
        if (plans == null) throw new IllegalStateException("Own mesh models were not baked");
        List<BakedQuad> body = quads(plans.body.borrowModel(atlas));
        List<BakedQuad> overlay = quads(plans.overlay.borrowModel(atlas));
        List<BakedQuad> plate = quads(plans.plate.borrowModel(atlas));
        receipt.check("mesh_exported_geometry", body.size() == 6 && body.stream().map(BakedQuad::getFace).distinct().count() == 6,
            "Exported construction produced every native machine-body face");
        receipt.check("mesh_model_input_format", java.util.stream.Stream.of(body, overlay, plate).flatMap(List::stream)
            .allMatch(quad -> quad.getFormat().equals(DefaultVertexFormats.ITEM) && quad.getVertexData().length == 28),
            "Baked model input has native ITEM attributes; final chunk output separately uses BLOCK lightmap");
        receipt.check("mesh_material_overlay", overlay.size() == 1 && overlay.getFirst().getFace() == EnumFacing.NORTH
            && overlay.getFirst().getSprite() != body.getFirst().getSprite(), "Distinct separated overlay and borrowed material");
        receipt.check("mesh_plate_model", plate.size() == 6 && plate.getFirst().getSprite() != body.getFirst().getSprite(),
            "Independent thin plate built through the same exported workflow");
        receipt.observed.put("machineBodyQuads", body.size());
        receipt.observed.put("overlayQuads", overlay.size());
        receipt.observed.put("plateQuads", plate.size());
    }

    private static List<BakedQuad> quads(IBakedModel model) {
        List<BakedQuad> result = new ArrayList<>(model.getQuads(null, null, 0));
        for (EnumFacing face : EnumFacing.values()) result.addAll(model.getQuads(null, face, 0));
        return result;
    }

    static void close() {
        if (current != null) { retire(current); current = null; }
        retiring.forEach(MeshModels::retire);
        retiring.clear();
    }

    private static void retire(Plans plans) {
        for (MeshPlan plan : List.of(plans.body, plans.overlay, plans.plate)) {
            plan.close();
            retiredPlans.add(plan);
            retired++;
        }
    }

    static void owner() {
        if (!Minecraft.getMinecraft().isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong model owner thread");
    }

    record Plans(Object atlas, MeshPlan body, MeshPlan overlay, MeshPlan plate) { }

    interface CapturedView { ObservedMeshChunk.Attempt capture(); }

    static final class ContextProperty implements IUnlistedProperty<ObservedMeshChunk.Attempt> {
        @Override public String getName() { return "orthlib_mesh_native_capture"; }
        @Override public boolean isValid(ObservedMeshChunk.Attempt value) { return value != null; }
        @Override public Class<ObservedMeshChunk.Attempt> getType() { return ObservedMeshChunk.Attempt.class; }
        @Override public String valueToString(ObservedMeshChunk.Attempt value) { return Long.toString(value.id); }
    }

    static final class ProbeBlock extends Block {
        final boolean machine;
        ProbeBlock(boolean machine) {
            super(Material.IRON);
            this.machine = machine;
            this.fullBlock = machine;
            setRegistryName(new ResourceLocation(MeshProbeMod.MOD_ID, machine ? "machine" : "plate"));
            setTranslationKey(machine ? "orthlib_mesh_probe.machine" : "orthlib_mesh_probe.plate");
            setHardness(1);
            setLightOpacity(machine ? 255 : 0);
        }
        @Override protected BlockStateContainer createBlockState() {
            return new ExtendedBlockState(this, new net.minecraft.block.properties.IProperty<?>[0], new IUnlistedProperty<?>[] { CONTEXT });
        }
        @Override public IBlockState getExtendedState(IBlockState state, IBlockAccess view, BlockPos position) {
            return view instanceof CapturedView captured
                ? ((IExtendedBlockState) state).withProperty(CONTEXT, captured.capture()) : state;
        }
        @Override public boolean isOpaqueCube(IBlockState state) { return machine; }
        @Override public boolean isFullCube(IBlockState state) { return machine; }
        @Override public boolean canRenderInLayer(IBlockState state, BlockRenderLayer layer) {
            return layer == BlockRenderLayer.SOLID || (machine && layer == BlockRenderLayer.CUTOUT);
        }
        @Override public AxisAlignedBB getBoundingBox(IBlockState state, IBlockAccess view, BlockPos position) {
            return machine ? FULL_BLOCK_AABB : new AxisAlignedBB(.1, .125, .1, .9, .25, .9);
        }
    }

    private static final class ProbeModel implements IBakedModel {
        private final boolean machine;
        private final Plans plans;
        ProbeModel(boolean machine, Plans plans) { this.machine = machine; this.plans = plans; }
        @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) {
            BlockRenderLayer layer = MinecraftForgeClient.getRenderLayer();
            boolean overlay = machine && layer == BlockRenderLayer.CUTOUT;
            MeshPlan plan = !machine ? plans.plate : overlay ? plans.overlay : plans.body;
            IBakedModel model;
            if (state instanceof IExtendedBlockState extended && extended.getValue(CONTEXT) != null) {
                var attempt = extended.getValue(CONTEXT);
                attempt.modelCalls.incrementAndGet();
                (machine ? overlay ? attempt.overlayCalls : attempt.machineCalls : attempt.plateCalls).incrementAndGet();
                var selection = plan.select(attempt.capture());
                if (selection instanceof MeshPlan.Selection.Ready ready) model = ready.model();
                else { attempt.rejectedSelections.incrementAndGet(); return List.of(); }
            } else model = plan.borrowModel(plans.atlas);
            return model.getQuads(state, side, seed);
        }
        @Override public boolean isAmbientOcclusion() { return true; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() {
            return (machine ? plans.body : plans.plate).borrowModel(plans.atlas).getParticleTexture();
        }
        @Override public ItemCameraTransforms getItemCameraTransforms() { return ItemCameraTransforms.DEFAULT; }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }
}
