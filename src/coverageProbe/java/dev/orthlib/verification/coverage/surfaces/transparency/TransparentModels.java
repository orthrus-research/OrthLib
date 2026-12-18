package dev.orthlib.verification.coverage.surfaces.transparency;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.MinecraftForgeClient;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.event.RegistryEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Scene-owned layer and material policy, baked exclusively through the exported mesh API. */
final class TransparentModels {
    static final String NAME = "surfaces_transparency";
    static final String MATERIAL = CoverageContext.MOD_ID + ":transparency_white";
    static final ResourceLocation SPRITE = new ResourceLocation(CoverageContext.MOD_ID, "blocks/surfaces_white");
    final Block block = new SceneBlock();
    final AtomicLong generation = new AtomicLong();
    final List<Plans> generations = new ArrayList<>();
    Plans current;
    int created;
    int closed;

    void blocks(RegistryEvent.Register<Block> event) { event.getRegistry().register(block); }
    void items(RegistryEvent.Register<Item> event) {
        event.getRegistry().register(new ItemBlock(block).setRegistryName(block.getRegistryName()));
    }
    void mappings(ModelRegistryEvent event) {
        ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(block), 0,
            new ModelResourceLocation(block.getRegistryName(), "inventory"));
    }
    void stitch(TextureStitchEvent.Pre event) { event.getMap().registerSprite(SPRITE); }

    void bake(ModelBakeEvent event) {
        owner();
        if (generations.size() >= 16) throw new IllegalStateException("Transparency model generation bound");
        Object atlas = new Object();
        var sprites = Map.of(MATERIAL, event.getModelManager().getTextureMap().getAtlasSprite(SPRITE.toString()));
        // Only the backing facing the viewer survives native GL face culling.
        var green = List.of(
            MeshQuad.cuboidFace(Bounds3.of(0, 0, 1.05, 1, 1, 1.06), BoxFace.MIN_Z, 0, false),
            MeshQuad.cuboidFace(Bounds3.of(0, 0, -.06, 1, 1, -.05), BoxFace.MAX_Z, 0, false));
        var yellow = List.of(
            MeshQuad.cuboidFace(Bounds3.of(0, 0, -.025, .125, 1, -.024), BoxFace.MIN_Z, 0, false),
            MeshQuad.cuboidFace(Bounds3.of(0, 0, 1.024, .125, 1, 1.025), BoxFace.MAX_Z, 0, false));
        var overlap = new ArrayList<MeshQuad>();
        Bounds3 cube = Bounds3.of(.1, .1, .25, .9, .9, .4);
        for (BoxFace face : BoxFace.values()) overlap.add(MeshQuad.cuboidFace(cube, face, 0, false));
        Bounds3 plate = Bounds3.of(0, 0, .65, 1, 1, .651);
        overlap.add(MeshQuad.cuboidFace(plate, BoxFace.MIN_Z, 1, false));
        overlap.add(MeshQuad.cuboidFace(plate, BoxFace.MAX_Z, 1, false));
        Plans next = new Plans(atlas,
            MeshPlan.bake(definition(green, 0xff00ff00), atlas, sprites, TransparentModels::owner),
            MeshPlan.bake(definition(yellow, 0xffffff00), atlas, sprites, TransparentModels::owner),
            MeshPlan.bake(definition(overlap, 0x80ff0000, 0x800000ff), atlas, sprites, TransparentModels::owner));
        current = next;
        generations.add(next);
        created += 3;
        generation.incrementAndGet();
        // A native worker retains this exact immutable generation, not a mutable current-plan lookup.
        IBakedModel nativeModel = new LayerModel(next);
        event.getModelRegistry().putObject(new ModelResourceLocation(block.getRegistryName(), "normal"), nativeModel);
        event.getModelRegistry().putObject(new ModelResourceLocation(block.getRegistryName(), "inventory"), nativeModel);
    }

    private static MeshDefinition definition(List<MeshQuad> quads, int... colors) {
        var materials = new ArrayList<MeshMaterial>(colors.length);
        for (int color : colors) materials.add(new MeshMaterial(MATERIAL, color, -1, false));
        return MeshDefinition.of(quads, materials);
    }

    void closeAfterWorld() {
        owner();
        for (Plans plans : generations) for (MeshPlan plan : plans.plans()) {
            plan.close();
            closed++;
        }
    }

    boolean allClosed() {
        return !generations.isEmpty() && generations.stream().allMatch(plans ->
            plans.plans().stream().noneMatch(plan -> plan.isUsable(plans.atlas)));
    }

    private static void owner() {
        if (!Minecraft.getMinecraft().isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong transparency owner");
    }

    record Plans(Object atlas, MeshPlan solid, MeshPlan cutout, MeshPlan translucent) {
        List<MeshPlan> plans() { return List.of(solid, cutout, translucent); }
    }

    private static final class SceneBlock extends Block {
        SceneBlock() {
            super(Material.GLASS);
            fullBlock = false;
            setRegistryName(new ResourceLocation(CoverageContext.MOD_ID, NAME));
            setTranslationKey(CoverageContext.MOD_ID + "." + NAME);
            setHardness(1);
            setLightOpacity(0);
        }
        @Override public boolean isOpaqueCube(IBlockState state) { return false; }
        @Override public boolean isFullCube(IBlockState state) { return false; }
        @Override public boolean canRenderInLayer(IBlockState state, BlockRenderLayer layer) {
            return layer == BlockRenderLayer.SOLID || layer == BlockRenderLayer.CUTOUT || layer == BlockRenderLayer.TRANSLUCENT;
        }
    }

    private record LayerModel(Plans plans) implements IBakedModel {
        @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) {
            BlockRenderLayer layer = MinecraftForgeClient.getRenderLayer();
            MeshPlan plan = layer == BlockRenderLayer.TRANSLUCENT ? plans.translucent
                : layer == BlockRenderLayer.CUTOUT ? plans.cutout : plans.solid;
            return plan.borrowModel(plans.atlas).getQuads(state, side, seed);
        }
        @Override public boolean isAmbientOcclusion() { return false; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return plans.solid.borrowModel(plans.atlas).getParticleTexture(); }
        @Override public ItemCameraTransforms getItemCameraTransforms() { return ItemCameraTransforms.DEFAULT; }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }
}
