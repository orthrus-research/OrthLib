package dev.orthlib.verification.coverage.surfaces.facade;

import dev.orthlib.api.geometry.Bounds3;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Bounded verification consumer; fresh model lookup and seven buckets on every capture. */
public final class NativeFacadeModel implements IBakedModel {
    private final List<BakedQuad> general;
    private final TextureAtlasSprite particle;
    private final boolean ao;

    public NativeFacadeModel(List<BakedQuad> quads, TextureAtlasSprite particle, boolean ao) {
        this.general = List.copyOf(quads);
        this.particle = Objects.requireNonNull(particle);
        this.ao = ao;
    }

    public List<BakedQuad> allQuads() { return general; }
    @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) {
        return side == null ? general : List.of();
    }
    @Override public boolean isAmbientOcclusion() { return ao; }
    @Override public boolean isGui3d() { return true; }
    @Override public boolean isBuiltInRenderer() { return false; }
    @Override public TextureAtlasSprite getParticleTexture() { return particle; }
    @Override public ItemCameraTransforms getItemCameraTransforms() { return ItemCameraTransforms.DEFAULT; }
    @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }

    @FunctionalInterface public interface Source { IBakedModel lookup(); }

    public static final class Collector {
        private static final int MAX_QUADS = 1024;
        private final Thread owner = Thread.currentThread();
        private boolean active;

        public NativeFacadeModel collect(Source source, IBlockState state, long seed, EnumFacing side, Bounds3 plate) {
            if (Thread.currentThread() != owner) throw new IllegalStateException("Wrong facade collector owner");
            if (active) throw new IllegalStateException("Reentrant facade model callback");
            active = true;
            try {
                IBakedModel model = Objects.requireNonNull(source.lookup());
                var output = new ArrayList<BakedQuad>();
                append(output, model.getQuads(state, null, seed), side, plate);
                for (EnumFacing face : EnumFacing.VALUES) append(output, model.getQuads(state, face, seed), side, plate);
                return new NativeFacadeModel(output, model.getParticleTexture(), model.isAmbientOcclusion());
            } finally { active = false; }
        }

        private static void append(List<BakedQuad> output, List<BakedQuad> input, EnumFacing side, Bounds3 plate) {
            int count = input.size();
            if (count < 0 || count > MAX_QUADS - output.size()) throw new IllegalArgumentException("Facade quad bound exceeded");
            for (int index = 0; index < count; index++) output.add(NativeFacadeProjection.project(input.get(index), side, plate));
            if (input.size() != count) throw new IllegalArgumentException("Facade source bucket changed during capture");
        }
    }
}
