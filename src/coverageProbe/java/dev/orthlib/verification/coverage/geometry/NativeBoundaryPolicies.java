package dev.orthlib.verification.coverage.geometry;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.util.EnumFacing;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Partial cuboids keep interior faces while respecting masks only at reached block boundaries. */
final class NativeBoundaryPolicies {
    private NativeBoundaryPolicies() { }
    static void run(CoverageContext context,Object atlas) throws Exception {
        var sprite=context.minecraft.getTextureMapBlocks().getAtlasSprite("minecraft:blocks/stone");
        List<Map<String,Object>> rows=new ArrayList<>();
        for(boolean crossing:new boolean[]{false,true})for(EnumFacing boundary:EnumFacing.values())for(int mask=0;mask<64;mask++) {
            double[] lo={.125,.25,.375},hi={.875,.75,.625};
            int axis=switch(boundary.getAxis()){case X->0;case Y->1;case Z->2;};
            if(boundary.getAxisDirection()==EnumFacing.AxisDirection.NEGATIVE)lo[axis]=crossing?-.25:0;
            else hi[axis]=crossing?1.25:1;
            Bounds3 bounds=Bounds3.of(lo[0],lo[1],lo[2],hi[0],hi[1],hi[2]);
            var quads=new ArrayList<MeshQuad>();
            for(EnumFacing face:EnumFacing.values()) {
                int component=switch(face.getAxis()){case X->0;case Y->1;case Z->2;};
                boolean reaches=face.getAxisDirection()==EnumFacing.AxisDirection.NEGATIVE?lo[component]<=0:hi[component]>=1;
                if(!reaches||(mask&(1<<face.getIndex()))!=0) {
                    var quad=MeshQuad.cuboidFace(bounds,NativeAttributeOracles.face(face),0,true);
                    quads.add(MeshQuad.of(quad.vertices(),0,reaches?Optional.of(NativeAttributeOracles.face(face)):Optional.empty()));
                }
            }
            try(MeshPlan plan=NativeAttributeOracles.bake(context,MeshDefinition.of(quads,List.of(
                    new MeshMaterial("minecraft:blocks/stone",0xffffffff,-1,true))),atlas,sprite)) {
                var model=plan.borrowModel(atlas);var packed=new ArrayList<Map<String,Object>>();var buckets=new ArrayList<Integer>();
                for(var quad:NativeAttributeOracles.all(model))packed.add(Map.of("face",quad.getFace().name(),"words",quad.getVertexData().clone()));
                for(EnumFacing face:EnumFacing.values())buckets.add(model.getQuads(null,face,0).size());
                int expected=5+((mask&(1<<boundary.getIndex()))==0?0:1);
                NativeAttributeOracles.require(packed.size()==expected&&model.getQuads(null,null,0).size()==5
                    &&buckets.get(boundary.getIndex())==expected-5,"Partial-boundary native side admission");
                rows.add(Map.of("crossing",crossing,"boundary",boundary.name(),"mask",mask,"bounds",List.of(lo[0],lo[1],lo[2],hi[0],hi[1],hi[2]),
                    "quads",packed.size(),"generalCount",5,"faceBucketCounts",buckets,"nativeQuads",packed));
            }
        }
        context.data("partial_masks",Map.of("schema",1,"spriteBounds",List.of(sprite.getMinU(),sprite.getMaxU(),sprite.getMinV(),sprite.getMaxV()),"cases",rows));
        context.check("machine_partial_masks",rows.size()==768,"Every side mask on every touched/crossed block boundary preserves the other five interior faces");
        context.observed("partialMaskCases",rows.size());
    }
}
