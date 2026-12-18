package dev.orthlib.verification.coverage.tilefailures;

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
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.event.RegistryEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Four independently composed static plans shared by the failure and recovery scenes. */
final class FailureModels {
    static final String MATERIAL = CoverageContext.MOD_ID + ":tile_failure_white";
    static final ResourceLocation SPRITE = new ResourceLocation(CoverageContext.MOD_ID, "blocks/surfaces_white");
    static final Bounds3 BODY = Bounds3.of(.1, .1, .1, .9, .9, .9);
    // The consumer renders this plan at the owner's north neighbor for native cover lighting.
    // Its resulting owner-local depth is -.01 through .01, separate from the body's .1 face.
    static final Bounds3 COVER = Bounds3.of(.3, .3, .99, .7, .7, 1.01);
    static final int NORMAL_BODY = 0xffdc3030;
    static final int NORMAL_COVER = 0xffffd030;
    static final int FAST_BODY = 0xff3060dc;
    static final int FAST_COVER = 0xffd030d0;
    final Block normalBlock = new DispatchBlock(Route.NORMAL);
    final Block fastBlock = new DispatchBlock(Route.FAST);
    final Block prefixBlock = new DispatchBlock(Route.PREFIX);
    final AtomicLong generation = new AtomicLong();
    final List<Plans> generations = new ArrayList<>();
    volatile Plans current;
    int created;
    int closed;
    private boolean retired;
    private List<Map<String, Object>> retirement = List.of();

    void blocks(RegistryEvent.Register<Block> event) {
        event.getRegistry().registerAll(normalBlock, fastBlock, prefixBlock);
    }

    void stitch(TextureStitchEvent.Pre event) { event.getMap().registerSprite(SPRITE); }

    void bake(ModelBakeEvent event) {
        owner();
        if (retired || generations.size() >= 16) throw new IllegalStateException("Tile failure model generation bound");
        Object atlas = new Object();
        var sprites = Map.of(MATERIAL, event.getModelManager().getTextureMap().getAtlasSprite(SPRITE.toString()));
        var prepared = new ArrayList<MeshPlan>(4);
        try {
            prepared.add(MeshPlan.bake(cuboid(BODY, NORMAL_BODY), atlas, sprites, FailureModels::owner));
            prepared.add(MeshPlan.bake(cuboid(COVER, NORMAL_COVER), atlas, sprites, FailureModels::owner));
            prepared.add(MeshPlan.bake(cuboid(BODY, FAST_BODY), atlas, sprites, FailureModels::owner));
            prepared.add(MeshPlan.bake(cuboid(COVER, FAST_COVER), atlas, sprites, FailureModels::owner));
        } catch (RuntimeException | Error failure) {
            prepared.forEach(MeshPlan::close);
            throw failure;
        }
        Plans next = new Plans(atlas, prepared.get(0), prepared.get(1), prepared.get(2), prepared.get(3));
        generations.add(next);
        current = next;
        created += 4;
        generation.incrementAndGet();
        // Old CPU plans stay open until every native world reader has stopped.
        // Neither a model-bake event nor a consumer's finished callback retires a generation.
    }

    private static MeshDefinition cuboid(Bounds3 bounds, int argb) {
        var quads = new ArrayList<MeshQuad>(6);
        for (BoxFace face : BoxFace.values()) quads.add(MeshQuad.cuboidFace(bounds, face, 0, false));
        return MeshDefinition.of(quads, List.of(new MeshMaterial(MATERIAL, argb, -1, false)));
    }

    /** Returns stable per-plan before/after evidence; repeated cleanup cannot double-count closure. */
    List<Map<String, Object>> closeAfterWorld() {
        owner();
        if (retired) return retirement;
        if (Minecraft.getMinecraft().world != null) throw new IllegalStateException("Tile failure plans retired before native world teardown");
        retired = true;
        var rows = new ArrayList<Map<String, Object>>(created);
        int generationNumber = 0;
        for (Plans plans : generations) {
            generationNumber++;
            int index = 0;
            for (MeshPlan plan : plans.plans()) {
                var row = new LinkedHashMap<String, Object>();
                row.put("generation", generationNumber);
                row.put("kind", List.of("normal_body", "normal_cover", "fast_body", "fast_cover").get(index++));
                row.put("identity", System.identityHashCode(plan));
                row.put("quadCount", plan.quadCount());
                row.put("usableBeforeClose", plan.isUsable(plans.atlas));
                plan.close();
                closed++;
                row.put("usableAfterClose", plan.isUsable(plans.atlas));
                rows.add(Map.copyOf(row));
            }
        }
        retirement = List.copyOf(rows);
        return retirement;
    }

    boolean allClosed() {
        return retired && generations.stream().allMatch(plans ->
            plans.plans().stream().noneMatch(plan -> plan.isUsable(plans.atlas)));
    }

    private static void owner() {
        if (!Minecraft.getMinecraft().isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong tile failure model owner thread");
    }

    public record Plans(Object atlas, MeshPlan normalBody, MeshPlan normalCover, MeshPlan fastBody, MeshPlan fastCover) {
        public List<MeshPlan> plans() { return List.of(normalBody, normalCover, fastBody, fastCover); }
    }

    private enum Route { NORMAL, FAST, PREFIX }

    private static final class DispatchBlock extends Block {
        private final Route route;
        DispatchBlock(Route route) {
            super(Material.IRON);
            this.route = route;
            fullBlock = false;
            String name = "tile_failure_" + route.name().toLowerCase(java.util.Locale.ROOT);
            setRegistryName(new ResourceLocation(CoverageContext.MOD_ID, name));
            setTranslationKey(CoverageContext.MOD_ID + "." + name);
            setHardness(1);
            setLightOpacity(0);
            setLightLevel(1F);
        }
        @Override public boolean hasTileEntity(IBlockState state) { return true; }
        @Override public TileEntity createTileEntity(World world, IBlockState state) {
            return switch (route) {
                case NORMAL -> new TileFailuresScenario.NormalTile();
                case FAST -> new TileFailuresScenario.FastTile();
                case PREFIX -> new TileFailuresScenario.PrefixTile();
            };
        }
        @Override public EnumBlockRenderType getRenderType(IBlockState state) { return EnumBlockRenderType.ENTITYBLOCK_ANIMATED; }
        @Override public boolean isOpaqueCube(IBlockState state) { return false; }
        @Override public boolean isFullCube(IBlockState state) { return false; }
    }
}
