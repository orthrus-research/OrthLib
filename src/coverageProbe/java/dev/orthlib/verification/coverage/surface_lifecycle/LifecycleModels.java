package dev.orthlib.verification.coverage.surface_lifecycle;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyInteger;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.block.statemap.StateMap;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.event.RegistryEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Private client-reader plans. None is installed into a native chunk model registry. */
final class LifecycleModels {
    static final PropertyInteger COVER = PropertyInteger.create("cover", 0, 2);
    static final String SPRITE = CoverageContext.MOD_ID + ":blocks/surface_lifecycle_white";
    static final int[] COLORS = {0xffcc3030, 0xff3060dc, 0xffffd030, 0xff30d070};
    static final List<String> PARTS = List.of("base", "frame", "border", "cap");
    static final List<List<double[]>> RECTANGLES = List.of(
            List.of(new double[]{0, 0, 1, 1, .6}),
            List.of(new double[]{0, 0, .125, 1, .4}, new double[]{.875, 0, 1, 1, .4},
                    new double[]{.125, 0, .875, .125, .4}, new double[]{.125, .875, .875, 1, .4}),
            List.of(new double[]{.375, 0, .625, 1, .2}),
            List.of(new double[]{.025, .375, .75, .625, .05}));
    final SceneBlock block = new SceneBlock();
    final List<Generation> generations = new ArrayList<>();
    volatile Generation current;

    void blocks(RegistryEvent.Register<Block> event) { event.getRegistry().register(block); }
    void mappings(ModelRegistryEvent event) { ModelLoader.setCustomStateMapper(block, new StateMap.Builder().ignore(COVER).build()); }
    void stitch(TextureStitchEvent.Pre event) { event.getMap().registerSprite(new ResourceLocation(SPRITE)); }
    void bake(ModelBakeEvent event) {
        owner();
        if (generations.size() >= 4) throw new IllegalStateException("Lifecycle atlas generation bound");
        Object atlas = new Object();
        var texture = event.getModelManager().getTextureMap().getAtlasSprite(SPRITE);
        var sprites = Map.of(SPRITE, texture);
        List<MeshPlan> staged = new ArrayList<>();
        try {
            List<MeshPlan> parts = new ArrayList<>();
            for (int i = 0; i < PARTS.size(); i++) {
                List<MeshQuad> quads = new ArrayList<>();
                for (double[] r : RECTANGLES.get(i)) quads.add(MeshQuad.cuboidFace(Bounds3.of(r[0], r[1], r[4], r[2], r[3], r[4] + .001), BoxFace.MIN_Z, 0, false));
                parts.add(plan(quads, COLORS[i], atlas, sprites, staged));
            }
            MeshPlan coverA = plan(List.of(MeshQuad.cuboidFace(Bounds3.of(.125, .125, -.02, .875, .875, 0), BoxFace.MIN_Z, 0, false)),
                    0xffa050d0, atlas, sprites, staged);
            MeshPlan coverB = plan(List.of(MeshQuad.cuboidFace(Bounds3.of(.25, .2, -.04, .75, .8, -.02), BoxFace.MIN_Z, 0, false)),
                    0xff30b8c8, atlas, sprites, staged);
            List<MeshQuad> collisionFaces = new ArrayList<>();
            for (BoxFace side : BoxFace.values()) collisionFaces.add(MeshQuad.cuboidFace(Bounds3.of(.125, .125, .125, .875, .875, .875), side, 0, false));
            MeshPlan collision = plan(collisionFaces, 0xffffffff, atlas, sprites, staged);
            Generation next = new Generation(generations.size() + 1, atlas, texture,
                    event.getModelManager().getTextureMap().getAtlasSprite("minecraft:blocks/destroy_stage_6"),
                    List.copyOf(parts), coverA, coverB, collision, List.copyOf(staged));
            generations.add(next); current = next;
        } catch (RuntimeException | Error failure) { staged.forEach(MeshPlan::close); throw failure; }
    }
    private static MeshPlan plan(List<MeshQuad> quads, int color, Object atlas, Map<String, TextureAtlasSprite> sprites, List<MeshPlan> staged) {
        MeshPlan plan = MeshPlan.bake(MeshDefinition.of(quads, List.of(new MeshMaterial(SPRITE, color, -1, false))), atlas, sprites, LifecycleModels::owner);
        staged.add(plan); return plan;
    }
    static void owner() { if (!Minecraft.getMinecraft().isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong lifecycle model owner"); }
    record Generation(int number, Object atlas, TextureAtlasSprite sprite, TextureAtlasSprite destroy,
                      List<MeshPlan> parts, MeshPlan coverA, MeshPlan coverB, MeshPlan collision, List<MeshPlan> plans) {
        MeshPlan cover(int state) { return state == 0 ? coverA : state == 2 ? coverB : null; }
        IBakedModel damage(IBlockState state, BlockPos position) {
            return new SimpleBakedModel.Builder(state, collision.borrowModel(atlas), destroy, position).makeBakedModel();
        }
    }
    static final class SceneBlock extends Block {
        SceneBlock() {
            super(Material.IRON); fullBlock = false;
            setRegistryName(new ResourceLocation(CoverageContext.MOD_ID, "surface_lifecycle_scene"));
            setTranslationKey(CoverageContext.MOD_ID + ".surface_lifecycle_scene");
            setDefaultState(blockState.getBaseState().withProperty(COVER, 0));
            setLightOpacity(0); setLightLevel(1F); setHardness(2);
        }
        @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, COVER); }
        @Override public IBlockState getStateFromMeta(int meta) { return getDefaultState().withProperty(COVER, Math.min(meta & 3, 2)); }
        @Override public int getMetaFromState(IBlockState state) { return state.getValue(COVER); }
        @Override public boolean hasTileEntity(IBlockState state) { return true; }
        @Override public TileEntity createTileEntity(World world, IBlockState state) { return new SurfaceLifecycleScenario.LifecycleTile(); }
        @Override public EnumBlockRenderType getRenderType(IBlockState state) { return EnumBlockRenderType.ENTITYBLOCK_ANIMATED; }
        @Override public boolean isOpaqueCube(IBlockState state) { return false; }
        @Override public boolean isFullCube(IBlockState state) { return false; }
        @Override public boolean hasCustomBreakingProgress(IBlockState state) { return true; }
    }
}
