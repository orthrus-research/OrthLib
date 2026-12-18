package dev.orthlib.verification.coverage.surfaces.facade;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.surfaces.SurfaceCapture;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** One actual native atlas-reload observation; the scenario owns resource reload and world readiness. */
public final class FacadeReload {
    private static final int SIZE = 96;
    private final IdentityHashMap<Object, Integer> identities = new IdentityHashMap<>();
    private Saved before;

    /** Captures no native state and performs no GL work. */
    public FacadeReload() { }

    public void before(CoverageContext context, IBakedModel initial, int generation) throws Exception {
        context.requireOwner();
        if (before != null) throw new IllegalStateException("Facade reload before capture already exists");
        List<BakedQuad> quads = quads(Objects.requireNonNull(initial));
        List<int[]> sourceWords = quads.stream().map(quad -> quad.getVertexData().clone()).toList();
        Map<String, Object> observation = capture(context, initial, generation, quads, "facade_reload_before");
        before = new Saved(initial, quads, sourceWords, generation, observation);
    }

    public void after(CoverageContext context, IBakedModel refreshed, int generation) throws Exception {
        context.requireOwner();
        Saved previous = Objects.requireNonNull(before, "Facade reload before capture is required");
        List<BakedQuad> currentQuads = quads(Objects.requireNonNull(refreshed));
        Map<String, Object> current = capture(context, refreshed, generation, currentQuads, "facade_reload_after");
        List<int[]> sourceAfter = previous.quads.stream().map(quad -> quad.getVertexData().clone()).toList();
        boolean unchanged = sourceAfter.size() == previous.words.size();
        for (int i=0;i<sourceAfter.size();i++) unchanged &= Arrays.equals(sourceAfter.get(i),previous.words.get(i));
        boolean spriteChanged = currentQuads.size() == previous.quads.size()
                && refreshed.getParticleTexture() != previous.model.getParticleTexture();
        for (int i=0;i<Math.min(currentQuads.size(),previous.quads.size());i++) {
            spriteChanged &= currentQuads.get(i).getSprite() != previous.quads.get(i).getSprite();
        }
        boolean samePixels = previous.observation.get("pixel_sha256").equals(current.get("pixel_sha256"));
        boolean valid = previous.generation != generation && previous.model != refreshed && spriteChanged && unchanged && samePixels
                && (int) previous.observation.get("vertices") == 24 && (int) current.get("vertices") == 24
                && previous.quads.size() == 6 && currentQuads.size() == 6
                && (int) previous.observation.get("foreground") > 100 && (int) current.get("foreground") > 100
                && (boolean) previous.observation.get("restored") && (boolean) current.get("restored");
        context.check("facade_native_reload", valid,
                "Actual resource reload replaces generation/model/sprites; six borrowed source quads remain byte-identical; both 96px native captures match and restore state");
        Map<String,Object> report = new LinkedHashMap<>();
        report.put("schema",1);
        report.put("before",previous.observation);
        report.put("after",current);
        report.put("old_source_after_reload",sourceAfter);
        report.put("generation_changed",previous.generation != generation);
        report.put("model_reference_changed",previous.model != refreshed);
        report.put("sprite_references_changed",spriteChanged);
        report.put("borrowed_source_unchanged",unchanged);
        report.put("same_rgba",samePixels);
        report.put("identity_policy","Sequential IDs from IdentityHashMap; object reference identity, not identityHashCode");
        report.put("scope","Scenario owns actual resource reload and world readiness; helper measures the same six-face native facade before and after");
        try { context.data("facades_reload",report); }
        finally {
            // Old atlas objects are retained only for this bounded verification interval.
            before=null;
            identities.clear();
        }
    }

    private Map<String,Object> capture(CoverageContext context, IBakedModel model, int generation,
                                       List<BakedQuad> quads, String imageName) throws Exception {
        List<Map<String,Object>> source = new ArrayList<>();
        for (BakedQuad quad:quads) {
            source.add(Map.of("face",quad.getFace().name(),"tint",quad.getTintIndex(),
                    "diffuse",quad.shouldApplyDiffuseLighting(),"sprite_name",quad.getSprite().getIconName(),
                    "sprite_identity",identity(quad.getSprite()),"quad_identity",identity(quad),
                    "stride_words",quad.getFormat().getIntegerSize(),"words",quad.getVertexData().clone(),
                    "atlas_bounds",new double[]{quad.getSprite().getMinU(),quad.getSprite().getMaxU(),quad.getSprite().getMinV(),quad.getSprite().getMaxV()}));
        }
        var position=context.origin.up(5);
        SurfaceCapture.Result output=SurfaceCapture.model(context,model,Blocks.STONE.getDefaultState(),position,EnumFacing.NORTH,SIZE);
        try {
            context.saveImage(imageName,output.image());
            Map<String,Object> result=new LinkedHashMap<>();
            result.put("generation",generation);
            result.put("model_identity",identity(model));
            result.put("particle_identity",identity(model.getParticleTexture()));
            result.put("source_quads",source);
            result.put("source_quad_count",source.size());
            result.put("native_emitted_words",output.packed());
            result.put("vertices",output.vertices());
            result.put("foreground",output.foreground());
            result.put("pixel_sha256",SurfaceCapture.pixelHash(output.image()));
            result.put("restored",output.restored());
            result.put("capture",imageName);
            result.put("size",SIZE);
            result.put("view",EnumFacing.NORTH.name());
            result.put("position",new int[]{position.getX(),position.getY(),position.getZ()});
            result.put("background_argb",SurfaceCapture.BACKGROUND);
            return result;
        } finally { output.image().flush(); }
    }

    private int identity(Object object) { return identities.computeIfAbsent(object,key->identities.size()+1); }

    private static List<BakedQuad> quads(IBakedModel model) {
        List<BakedQuad> result=new ArrayList<>();
        append(result,model.getQuads(Blocks.STONE.getDefaultState(),null,19));
        for(EnumFacing side:EnumFacing.VALUES) append(result,model.getQuads(Blocks.STONE.getDefaultState(),side,19));
        return List.copyOf(result);
    }

    private static void append(List<BakedQuad> destination,List<BakedQuad> source) {
        int count=source.size();
        if(count>64-destination.size()) throw new IllegalArgumentException("Facade reload model exceeds bounded quad inventory");
        for(int index=0;index<count;index++) destination.add(source.get(index));
    }

    private record Saved(IBakedModel model,List<BakedQuad> quads,List<int[]> words,int generation,Map<String,Object> observation) { }
}
