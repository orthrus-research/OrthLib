package dev.orthlib.client.mesh;

import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BlockModelRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.model.pipeline.UnpackedBakedQuad;

/**
 * A bounded CPU model prepared for one borrowed atlas generation. Native rendering owns
 * lighting, rebuild cancellation, buffer finalization and upload. No GL resource is owned.
 */
public final class MeshPlan implements AutoCloseable {
    public sealed interface Selection {
        record Ready(IBakedModel model) implements Selection {
            public Ready { Objects.requireNonNull(model); }
        }
        record Rejected(MeshFailure reason) implements Selection {
            public Rejected { Objects.requireNonNull(reason); }
        }
    }

    private final Object atlas;
    private final Runnable ownerThreadCheck;
    private final AtomicBoolean retired = new AtomicBoolean();
    private final NativeModel model;
    private final int quadCount;
    private final long packedVertexBytes;

    private MeshPlan(Object atlas, Runnable ownerThreadCheck, List<BakedQuad> general,
                     Map<EnumFacing, List<BakedQuad>> faces, TextureAtlasSprite particle,
                     int quadCount, long packedVertexBytes) {
        this.atlas = atlas;
        this.ownerThreadCheck = ownerThreadCheck;
        this.quadCount = quadCount;
        this.packedVertexBytes = packedVertexBytes;
        model = new NativeModel(general, faces, particle);
    }

    /**
     * Bake on the resource owner's permitted thread while the supplied atlas is stable.
     * Materials borrow sprites; the input map is consulted at most once per declared material.
     * Descriptions, map callbacks and atlas publication remain caller-owned.
     */
    public static MeshPlan bake(MeshDefinition definition, Object atlasIdentity,
                                Map<String, TextureAtlasSprite> sprites, Runnable ownerThreadCheck) {
        Objects.requireNonNull(ownerThreadCheck).run();
        Objects.requireNonNull(definition); Objects.requireNonNull(atlasIdentity); Objects.requireNonNull(sprites);
        VertexFormat format = new VertexFormat(DefaultVertexFormats.ITEM);
        requireItemFormat(format);
        int wordsPerQuad = Math.multiplyExact(4, format.getIntegerSize());
        long bytes = Math.multiplyExact(Math.multiplyExact((long) definition.quadCount(), wordsPerQuad), Integer.BYTES);
        ArrayList<TextureAtlasSprite> resolved = new ArrayList<>(definition.materials().size());
        for (MeshMaterial material : definition.materials()) {
            TextureAtlasSprite sprite = Objects.requireNonNull(sprites.get(material.spriteId()), "Missing sprite: " + material.spriteId());
            validateSprite(sprite);
            resolved.add(sprite);
        }
        List<BakedQuad> general = new ArrayList<>();
        EnumMap<EnumFacing, List<BakedQuad>> faces = new EnumMap<>(EnumFacing.class);
        for (EnumFacing face : EnumFacing.values()) faces.put(face, new ArrayList<>());
        for (MeshQuad quad : definition.quads()) {
            validateFloatGeometry(quad);
            MeshMaterial material = definition.materials().get(quad.material());
            TextureAtlasSprite sprite = resolved.get(quad.material());
            BakedQuad baked = bakeQuad(quad, material, sprite, format);
            if (baked.getVertexData().length != wordsPerQuad) throw new IllegalStateException("Native quad format changed");
            if (quad.cullFace().isPresent()) faces.get(nativeFace(quad.cullFace().get())).add(baked);
            else general.add(baked);
        }
        EnumMap<EnumFacing, List<BakedQuad>> stableFaces = new EnumMap<>(EnumFacing.class);
        faces.forEach((face, quads) -> stableFaces.put(face, List.copyOf(quads)));
        ownerThreadCheck.run();
        return new MeshPlan(atlasIdentity, ownerThreadCheck, List.copyOf(general), Map.copyOf(stableFaces),
                resolved.getFirst(), definition.quadCount(), bytes);
    }

    /**
     * Borrow the static native model at atlas selection/publication. This method carries no
     * world/request context. The host cancels old native rebuilds before atlas replacement.
     * Native quad arrays and formats are read-only borrowed data, despite their mutable native API.
     */
    public IBakedModel borrowModel(Object currentAtlas) {
        if (!isUsable(currentAtlas)) throw new IllegalStateException("Mesh plan is retired or belongs to another atlas");
        return model;
    }

    public boolean isUsable(Object currentAtlas) { return !retired.get() && atlas == currentAtlas; }
    public int quadCount() { return quadCount; }

    /** Exact native vertex-array payload; excludes model, list, object/array headers and borrowed sprites. */
    public long packedVertexBytes() { return packedVertexBytes; }

    /** Explicit admission, for hosts that actually have the captured native request/world identities. */
    public Selection select(MeshCapture capture) {
        MeshFailure failure = assess(capture);
        return failure == null ? new Selection.Ready(model) : new Selection.Rejected(failure);
    }

    /**
     * Emit into a host-begun GL_QUADS/BLOCK buffer using the shipped renderer. The view/state
     * callback footprint and native renderer must be admitted by the host. Native exceptions
     * propagate; the host discards that preparation. No rollback or finalization is performed.
     */
    public MeshEmission emit(MeshCapture capture, BlockModelRenderer renderer, IBlockAccess view,
                             IBlockState state, BlockPos position, BufferBuilder target,
                             boolean smooth, boolean checkSides, long seed) {
        Objects.requireNonNull(capture).enterEmission();
        try {
            MeshFailure failure = assess(capture);
            if (failure != null) return new MeshEmission.Rejected(failure);
            Objects.requireNonNull(renderer); Objects.requireNonNull(view); Objects.requireNonNull(state);
            Objects.requireNonNull(position); Objects.requireNonNull(target);
            if (target.getDrawMode() != 7 || !DefaultVertexFormats.BLOCK.equals(target.getVertexFormat())) {
                throw new IllegalArgumentException("The host must begin a GL_QUADS native BLOCK buffer");
            }
            int before = target.getVertexCount();
            if (smooth) renderer.renderModelSmooth(view, model, state, position, target, checkSides, seed);
            else renderer.renderModelFlat(view, model, state, position, target, checkSides, seed);
            int vertices = target.getVertexCount() - before;
            if (vertices < 0 || vertices > Math.multiplyExact(quadCount, 4)) {
                throw new IllegalStateException("Native renderer changed the borrowed buffer outside the admitted mesh");
            }
            failure = assess(capture);
            return failure == null ? new MeshEmission.Written(vertices) : new MeshEmission.Invalidated(failure, vertices);
        } finally {
            capture.leaveEmission();
        }
    }

    private MeshFailure assess(MeshCapture capture) {
        MeshFailure failure = Objects.requireNonNull(capture).assess();
        if (failure != null) return failure;
        if (retired.get()) return MeshFailure.PLAN_RETIRED;
        if (capture.captured().atlas() != atlas) return MeshFailure.ATLAS_CHANGED;
        return null;
    }

    /** Logical retirement on the resource owner thread; it deletes no borrowed native resource. */
    @Override public void close() {
        ownerThreadCheck.run();
        retired.set(true);
    }

    private static BakedQuad bakeQuad(MeshQuad quad, MeshMaterial material, TextureAtlasSprite sprite, VertexFormat format) {
        UnpackedBakedQuad.Builder builder = new UnpackedBakedQuad.Builder(format);
        builder.setContractUVs(false);
        builder.setQuadTint(material.tintIndex());
        builder.setQuadOrientation(nativeFace(quad.lightFace()));
        builder.setTexture(sprite);
        builder.setApplyDiffuseLighting(material.diffuse());
        Point3 normal = quad.normal();
        int argb = material.argb();
        for (MeshVertex vertex : quad.vertices()) {
            float u = sprite.getInterpolatedU(vertex.u() * 16);
            float v = sprite.getInterpolatedV(vertex.v() * 16);
            if (!Float.isFinite(u) || !Float.isFinite(v)) {
                throw new IllegalArgumentException("Native sprite interpolation produced nonfinite UV data");
            }
            for (int elementIndex = 0; elementIndex < format.getElementCount(); elementIndex++) {
                VertexFormatElement element = format.getElement(elementIndex);
                switch (element.getUsage()) {
                    case POSITION -> builder.put(elementIndex, (float) vertex.position().x(), (float) vertex.position().y(), (float) vertex.position().z(), 1);
                    case COLOR -> builder.put(elementIndex, (argb >>> 16 & 255) / 255f, (argb >>> 8 & 255) / 255f, (argb & 255) / 255f, (argb >>> 24) / 255f);
                    case UV -> builder.put(elementIndex, u, v, 0, 1);
                    case NORMAL -> builder.put(elementIndex, (float) normal.x(), (float) normal.y(), (float) normal.z(), 0);
                    case PADDING -> builder.put(elementIndex, 0, 0, 0, 0);
                    default -> throw new IllegalStateException("Unsupported native ITEM attribute");
                }
            }
        }
        UnpackedBakedQuad unpacked = builder.build();
        // Eager native packing avoids publishing UnpackedBakedQuad's mutable lazy packing state.
        // The builder is local and never escapes; its packed array is transferred to this native quad.
        return new BakedQuad(unpacked.getVertexData(), material.tintIndex(), nativeFace(quad.lightFace()), sprite,
                material.diffuse(), format);
    }

    private static void validateSprite(TextureAtlasSprite sprite) {
        if (!Float.isFinite(sprite.getMinU()) || !Float.isFinite(sprite.getMaxU())
                || !Float.isFinite(sprite.getMinV()) || !Float.isFinite(sprite.getMaxV())
                || sprite.getMinU() >= sprite.getMaxU() || sprite.getMinV() >= sprite.getMaxV()) {
            throw new IllegalArgumentException("Sprite must have finite ordered atlas bounds");
        }
    }

    private static void validateFloatGeometry(MeshQuad quad) {
        float[][] positions = new float[4][3];
        for (int index = 0; index < 4; index++) {
            Point3 point = quad.vertices().get(index).position();
            positions[index][0] = (float) point.x(); positions[index][1] = (float) point.y(); positions[index][2] = (float) point.z();
        }
        Point3 normal = quad.normal();
        for (int index = 0; index < 4; index++) {
            float[] a = positions[index], b = positions[(index + 1) & 3], c = positions[(index + 2) & 3];
            double x1 = (double) b[0] - a[0], y1 = (double) b[1] - a[1], z1 = (double) b[2] - a[2];
            double x2 = (double) c[0] - b[0], y2 = (double) c[1] - b[1], z2 = (double) c[2] - b[2];
            double dot = (y1 * z2 - z1 * y2) * normal.x() + (z1 * x2 - x1 * z2) * normal.y() + (x1 * y2 - y1 * x2) * normal.z();
            if (!(dot > 0) || !Double.isFinite(dot)) throw new IllegalArgumentException("Geometry collapses or reverses at native float precision");
        }
    }

    private static void requireItemFormat(VertexFormat format) {
        if (format.getElementCount() != 5 || format.getSize() != 28
                || !format.hasNormal() || format.hasUvOffset(1)) {
            throw new IllegalStateException("Selected native ITEM format differs from the qualified format");
        }
        VertexFormatElement.EnumUsage[] usages = {VertexFormatElement.EnumUsage.POSITION, VertexFormatElement.EnumUsage.COLOR,
                VertexFormatElement.EnumUsage.UV, VertexFormatElement.EnumUsage.NORMAL, VertexFormatElement.EnumUsage.PADDING};
        VertexFormatElement.EnumType[] types = {VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumType.UBYTE,
                VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumType.BYTE, VertexFormatElement.EnumType.BYTE};
        int[] counts = {3, 4, 2, 3, 1};
        for (int index = 0; index < usages.length; index++) {
            VertexFormatElement element = format.getElement(index);
            if (element.getUsage() != usages[index] || element.getType() != types[index]
                    || element.getElementCount() != counts[index] || element.getIndex() != 0) {
                throw new IllegalStateException("Selected native ITEM attribute differs from the qualified format");
            }
        }
    }

    private static EnumFacing nativeFace(BoxFace face) {
        return switch (face) {
            case MIN_X -> EnumFacing.WEST;
            case MAX_X -> EnumFacing.EAST;
            case MIN_Y -> EnumFacing.DOWN;
            case MAX_Y -> EnumFacing.UP;
            case MIN_Z -> EnumFacing.NORTH;
            case MAX_Z -> EnumFacing.SOUTH;
        };
    }

    private final class NativeModel implements IBakedModel {
        private final List<BakedQuad> general;
        private final Map<EnumFacing, List<BakedQuad>> faces;
        private final TextureAtlasSprite particle;

        NativeModel(List<BakedQuad> general, Map<EnumFacing, List<BakedQuad>> faces, TextureAtlasSprite particle) {
            this.general = general; this.faces = faces; this.particle = particle;
        }

        @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) {
            if (retired.get()) return List.of();
            return side == null ? general : faces.get(side);
        }
        @Override public boolean isAmbientOcclusion() { return true; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return particle; }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }
}
