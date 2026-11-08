package dev.orthlib.verification.coverage.geometry;

import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.r3.PipeCases;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Complete blocked-side admission table with explicitly shared immutable native lateral templates. */
final class NativeBlockedPolicies {
    private NativeBlockedPolicies() { }
    static void run(CoverageContext context,Object atlas) throws Exception {
        var sprite=context.minecraft.getTextureMapBlocks().getAtlasSprite("minecraft:blocks/stone");
        List<Map<String,Object>> templates=new ArrayList<>();
        int actualTemplates=0,totalRows=0;
        for(int width=0;width<8;width++) {
            float thickness=PipeCases.thicknesses().get(width);
            for(var arm:PipeCases.Direction.values()) {
                var source=PipeCases.fixture(new PipeCases.PipeInput("template",thickness,arm.bit(),0,0));
                int ordinal=0;
                for(var lateral:PipeCases.Direction.values()) if(lateral.axis()!=arm.axis()) {
                    int id=width*24+arm.ordinal()*4+ordinal++;
                    List<Map<String,Object>> nativeQuads=List.of();
                    if(thickness<1) {
                        int index=-1;
                        for(int i=0;i<source.surfaces().size();i++) {
                            var tag=source.surfaces().get(i);
                            if(tag.face()==lateral&&tag.connection().equals(Optional.of(arm)))index=i;
                        }
                        NativeAttributeOracles.require(index>=0,"Native full-blocked lateral template exists");
                        var original=source.definition().quads().get(index);
                        var definition=MeshDefinition.of(List.of(MeshQuad.of(original.vertices(),0,Optional.empty())),
                            List.of(new MeshMaterial("minecraft:blocks/stone",0xffffffff,-1,false)));
                        try(MeshPlan plan=NativeAttributeOracles.bake(context,definition,atlas,sprite)) {
                            var quad=NativeAttributeOracles.all(plan.borrowModel(atlas)).getFirst();
                            NativeAttributeOracles.require(quad.getFace()==NativeAttributeOracles.nativeFace(lateral.face()),"Native lateral normal");
                            nativeQuads=List.of(Map.of("face",quad.getFace().name(),"words",quad.getVertexData().clone(),
                                "tintIndex",quad.getTintIndex(),"diffuse",quad.shouldApplyDiffuseLighting()));
                            actualTemplates++;
                        }
                    }
                    templates.add(Map.of("id",id,"widthIndex",width,"thicknessBits",Float.floatToRawIntBits(thickness),
                        "arm",arm.ordinal(),"lateral",lateral.ordinal(),"omitted",thickness==1,"nativeQuads",nativeQuads));
                }
            }
            var rows=new ArrayList<Map<String,Object>>(4096);
            for(int connected=0;connected<64;connected++) {
                var fixture=PipeCases.fixture(new PipeCases.PipeInput("blocked",thickness,connected,0,0));
                for(int blocked=0;blocked<64;blocked++) {
                    var borders=new ArrayList<int[]>();var full=new ArrayList<Integer>();
                    for(int index=0;index<fixture.surfaces().size();index++) {
                        var tag=fixture.surfaces().get(index);
                        if(tag.role()!=PipeCases.Role.SIDE)continue;
                        int border=PipeCases.restrictorBorders(tag.face(),connected,blocked);
                        if(border!=0)borders.add(new int[]{index,border});
                        if(tag.connection().isPresent()) {
                            var arm=tag.connection().orElseThrow();
                            if(tag.face().axis()!=arm.axis()&&(blocked&arm.bit())!=0) {
                                int ordinal=0;
                                for(var side:PipeCases.Direction.values())if(side.axis()!=arm.axis()) {
                                    if(side==tag.face())full.add(width*24+arm.ordinal()*4+ordinal);
                                    ordinal++;
                                }
                            }
                        }
                    }
                    int expectedFull=thickness==1?0:4*Integer.bitCount(connected&blocked);
                    int expectedBorder=borderCount(thickness,connected,blocked);
                    NativeAttributeOracles.require(full.size()==expectedFull&&borders.size()==expectedBorder,"Complete blocked-side admission/count row");
                    rows.add(Map.of("values",new int[]{connected,blocked,borders.size(),full.size()},"borders",borders,"fullTemplates",full));
                }
            }
            totalRows+=rows.size();
            context.data("blocked_part"+width,Map.of("schema",1,"widthIndex",width,"thicknessBits",Float.floatToRawIntBits(thickness),
                "rowColumns",List.of("connected","blocked","borderCount","fullOverlayCount"),"rows",rows));
        }
        context.data("blocked_templates",Map.of("schema",1,"spriteBounds",List.of(sprite.getMinU(),sprite.getMaxU(),sprite.getMinV(),sprite.getMaxV()),
            "templates",templates,"sidePassOrder",List.of("material","optional_border","optional_full_overlay"),
            "scope","Complete count/admission rows use shared native lateral templates; no per-combination framebuffer claim"));
        context.check("blocked_matrix",totalRows==32768,"Every connection/blocked-side combination at every width matches independent border/full-overlay counts");
        context.check("blocked_templates",templates.size()==192&&actualTemplates==168,"Each selected lateral overlay maps to a native template; full-width zero-area laterals explicitly omit");
        context.observed("blockedCases",totalRows);context.observed("blockedTemplates",templates.size());context.observed("nativeBlockedTemplates",actualTemplates);
    }
    /** Independent surface multiplicity count; does not call the face-relative orientation selector. */
    private static int borderCount(float thickness,int connected,int blocked) {
        int n=Integer.bitCount(connected),count=0;
        for(var face:PipeCases.Direction.values()) {
            int present=(connected&face.bit())==0?0:1;
            int opposite=(connected&face.opposite().bit())==0?0:1;
            int central=n>0&&present==0&&!(n==1&&opposite==1)?1:0;
            int laterals=thickness<1?n-present-opposite:0;
            if(((connected&blocked)&~(face.bit()|face.opposite().bit()))!=0)count+=central+laterals;
        }
        return count;
    }
}
