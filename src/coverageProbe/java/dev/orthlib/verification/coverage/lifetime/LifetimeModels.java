package dev.orthlib.verification.coverage.lifetime;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.common.property.ExtendedBlockState;
import net.minecraftforge.common.property.IExtendedBlockState;
import net.minecraftforge.common.property.IUnlistedProperty;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** One immutable native model shared by the real world renderer and both private workers. */
final class LifetimeModels {
    static final ResourceLocation NAME = new ResourceLocation(CoverageContext.MOD_ID, "lifetime_shared");
    private static final ContextProperty CONTEXT = new ContextProperty();
    final Block block = new SharedBlock();
    final Object atlas = new Object();
    MeshPlan plan;
    int bakes;

    IBakedModel bake(TextureAtlasSprite sprite) {
        owner();
        if (plan != null) throw new IllegalStateException("Lifetime scene permits one atlas generation");
        var quads = new ArrayList<MeshQuad>(6);
        for (BoxFace face : BoxFace.values()) quads.add(MeshQuad.cuboidFace(Bounds3.of(0, 0, 0, 1, 1, 1), face, 0, false));
        plan = MeshPlan.bake(MeshDefinition.of(quads,
            List.of(new MeshMaterial("minecraft:blocks/iron_block", 0xffffffff, -1, true))),
            atlas, Map.of("minecraft:blocks/iron_block", sprite), LifetimeModels::owner);
        bakes++;
        MeshPlan bound = plan;
        IBakedModel fallback = bound.borrowModel(atlas);
        return new IBakedModel() {
            @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) {
                if (state instanceof IExtendedBlockState extended && extended.getValue(CONTEXT) != null) {
                    LifetimeChunk.Attempt attempt = extended.getValue(CONTEXT);
                    attempt.modelCalls.incrementAndGet();
                    var selection = bound.select(attempt.capture);
                    if (!(selection instanceof MeshPlan.Selection.Ready ready)) {
                        throw new IllegalStateException("Admitted concurrent request rejected native model selection");
                    }
                    attempt.firstModel(ready.model(), bound);
                    return ready.model().getQuads(state, side, seed);
                }
                return fallback.getQuads(state, side, seed);
            }
            @Override public boolean isAmbientOcclusion() { return true; }
            @Override public boolean isGui3d() { return true; }
            @Override public boolean isBuiltInRenderer() { return false; }
            @Override public TextureAtlasSprite getParticleTexture() { return fallback.getParticleTexture(); }
            @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
        };
    }

    static void owner() {
        if (!Minecraft.getMinecraft().isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong lifetime model owner");
    }

    interface View { LifetimeChunk.Attempt attempt(); }
    private static final class ContextProperty implements IUnlistedProperty<LifetimeChunk.Attempt> {
        @Override public String getName() { return "lifetime_request"; }
        @Override public boolean isValid(LifetimeChunk.Attempt value) { return value != null; }
        @Override public Class<LifetimeChunk.Attempt> getType() { return LifetimeChunk.Attempt.class; }
        @Override public String valueToString(LifetimeChunk.Attempt value) { return Integer.toString(value.id); }
    }

    private static final class SharedBlock extends Block {
        SharedBlock() { super(Material.IRON); setRegistryName(NAME); setTranslationKey("orthlib_coverage_probe.lifetime_shared"); }
        @Override protected BlockStateContainer createBlockState() {
            return new ExtendedBlockState(this, new net.minecraft.block.properties.IProperty<?>[0], new IUnlistedProperty<?>[]{CONTEXT});
        }
        @Override public IBlockState getExtendedState(IBlockState state, IBlockAccess view, BlockPos position) {
            return view instanceof View captured ? ((IExtendedBlockState) state).withProperty(CONTEXT, captured.attempt()) : state;
        }
    }
}
