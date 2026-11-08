package dev.orthlib.verification.coverage.surfaces.damage;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.block.Block;
import net.minecraft.block.BlockContainer;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.event.RegistryEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Fixture-owned collision policy. Native destroy projection is deliberately separate from the visual model. */
final class DamageModels {
    static final List<String> KINDS = List.of("machine", "cover", "pipe");
    static final int ACTUAL_CONNECTIONS = (1 << EnumFacing.NORTH.getIndex()) | (1 << EnumFacing.EAST.getIndex());
    static final int VISUAL_CONNECTIONS = 63;
    final List<DamageBlock> blocks = new ArrayList<>();
    final List<MeshPlan> plans = new ArrayList<>();
    volatile Generation current;
    int generations;
    int retired;

    DamageModels() {
        for (int i = 0; i < KINDS.size(); i++) blocks.add(new DamageBlock(i));
    }

    void blocks(RegistryEvent.Register<Block> event) {
        for (Block block : blocks) event.getRegistry().register(block);
    }

    void baked(ModelBakeEvent event) {
        owner();
        var atlas = event.getModelManager().getTextureMap();
        Object identity = new Object();
        Map<String, TextureAtlasSprite> sprites = Map.of("orthlib_coverage_probe:damage_body",
                atlas.getAtlasSprite("minecraft:blocks/iron_block"));
        var visuals = new ArrayList<IBakedModel>();
        var collisions = new ArrayList<IBakedModel>();
        var staged = new ArrayList<MeshPlan>();
        try {
            for (int kind = 0; kind < 3; kind++) {
                MeshPlan visual = MeshPlan.bake(definition(visualBounds(kind)), identity, sprites, DamageModels::owner);
                staged.add(visual);
                MeshPlan collision = MeshPlan.bake(definition(collisionBounds(kind)), identity, sprites, DamageModels::owner);
                staged.add(collision);
                visuals.add(visual.borrowModel(identity));
                collisions.add(collision.borrowModel(identity));
            }
            var destroy = new ArrayList<TextureAtlasSprite>();
            for (int stage = 0; stage < 10; stage++) destroy.add(atlas.getAtlasSprite("minecraft:blocks/destroy_stage_" + stage));
            Generation next = new Generation(identity, List.copyOf(visuals), List.copyOf(collisions), List.copyOf(destroy));
            for (int kind = 0; kind < 3; kind++) event.getModelRegistry().putObject(
                    new ModelResourceLocation(blocks.get(kind).getRegistryName(), "normal"), next.visuals.get(kind));
            plans.addAll(staged);
            current = next;
            generations++;
        } catch (Throwable failure) {
            staged.forEach(MeshPlan::close);
            throw failure;
        }
        // Native workers may still borrow the previous generation. Retire only after host world teardown.
    }

    IBakedModel damage(int kind, int stage, IBlockState state, BlockPos position) {
        if (kind < 0 || kind >= 3 || stage < 0 || stage >= 10) throw new IllegalArgumentException("Invalid native damage selection");
        Generation generation = current;
        if (generation == null) throw new IllegalStateException("Damage models not baked");
        return new SimpleBakedModel.Builder(state, generation.collisions.get(kind), generation.destroy.get(stage), position)
                .makeBakedModel();
    }

    static List<Bounds3> collisionBounds(int kind) {
        return switch (kind) {
            case 0 -> List.of(Bounds3.of(.125, .125, .125, .875, .625, .875),
                    Bounds3.of(.25, .625, .25, .75, .875, .75));
            case 1 -> List.of(Bounds3.of(0, 0, 0, 1, 1, 1.0 / 16));
            case 2 -> List.of(Bounds3.of(.3125, .3125, .3125, .6875, .6875, .6875),
                    Bounds3.of(.3125, .3125, 0, .6875, .6875, .3125),
                    Bounds3.of(.6875, .3125, .3125, 1, .6875, .6875));
            default -> throw new IllegalArgumentException("Invalid damage fixture");
        };
    }

    static List<Bounds3> visualBounds(int kind) {
        var bounds = new ArrayList<>(collisionBounds(kind));
        if (kind == 0) bounds.add(Bounds3.of(.4375, .875, .4375, .5625, 1.1875, .5625));
        if (kind == 2) bounds.addAll(List.of(Bounds3.of(0, .3125, .3125, .3125, .6875, .6875),
                Bounds3.of(.3125, 0, .3125, .6875, .3125, .6875),
                Bounds3.of(.3125, .6875, .3125, .6875, 1, .6875),
                Bounds3.of(.3125, .3125, .6875, .6875, .6875, 1)));
        return List.copyOf(bounds);
    }

    static MeshDefinition definition(List<Bounds3> bounds) {
        var quads = new ArrayList<MeshQuad>();
        for (Bounds3 box : bounds) for (BoxFace face : BoxFace.values()) quads.add(MeshQuad.cuboidFace(box, face, 0, false));
        return MeshDefinition.of(quads, List.of(new MeshMaterial("orthlib_coverage_probe:damage_body", 0xffffffff, -1, true)));
    }

    static List<BakedQuad> quads(IBakedModel model, IBlockState state) {
        var result = new ArrayList<>(model.getQuads(state, null, 0));
        for (EnumFacing side : EnumFacing.VALUES) result.addAll(model.getQuads(state, side, 0));
        return result;
    }

    List<Map<String, Object>> geometryData() {
        var result = new ArrayList<Map<String, Object>>();
        for (int kind = 0; kind < 3; kind++) {
            var row = new LinkedHashMap<String, Object>();
            row.put("kind", KINDS.get(kind));
            row.put("collision_bounds", collisionBounds(kind).stream().map(DamageModels::coordinates).toList());
            row.put("visual_bounds", visualBounds(kind).stream().map(DamageModels::coordinates).toList());
            row.put("collision_quads", collisionBounds(kind).size() * 6);
            row.put("visual_quads", visualBounds(kind).size() * 6);
            row.put("actual_connections", kind == 2 ? ACTUAL_CONNECTIONS : 0);
            row.put("visual_connections", kind == 2 ? VISUAL_CONNECTIONS : 0);
            result.add(row);
        }
        return result;
    }

    static double[] coordinates(Bounds3 b) {
        return new double[]{b.minimum().x(), b.minimum().y(), b.minimum().z(), b.maximum().x(), b.maximum().y(), b.maximum().z()};
    }

    void retire() {
        owner();
        for (MeshPlan plan : plans) { plan.close(); retired++; }
        current = null;
    }

    static void owner() {
        if (!Minecraft.getMinecraft().isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong damage model owner");
    }

    record Generation(Object atlas, List<IBakedModel> visuals, List<IBakedModel> collisions, List<TextureAtlasSprite> destroy) { }

    static final class DamageBlock extends BlockContainer {
        final int kind;
        DamageBlock(int kind) {
            super(Material.IRON);
            this.kind = kind;
            setRegistryName(new ResourceLocation(CoverageContext.MOD_ID, "surfaces_damage_" + KINDS.get(kind)));
            setTranslationKey(CoverageContext.MOD_ID + ".surfaces_damage_" + KINDS.get(kind));
            setHardness(2);
            setLightOpacity(0);
        }
        @Override public TileEntity createNewTileEntity(World world, int metadata) { return new DamageScene.DamageTile(); }
        @Override public EnumBlockRenderType getRenderType(IBlockState state) { return EnumBlockRenderType.MODEL; }
        @Override public boolean isOpaqueCube(IBlockState state) { return false; }
        @Override public boolean isFullCube(IBlockState state) { return false; }
        @Override public boolean hasCustomBreakingProgress(IBlockState state) { return true; }
        @Override public AxisAlignedBB getBoundingBox(IBlockState state, IBlockAccess view, BlockPos position) {
            return FULL_BLOCK_AABB;
        }
    }
}
