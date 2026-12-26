package dev.orthlib.verification.coverage.worldlighting;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.surfaces.facade.NativeFacadeModel;
import dev.orthlib.verification.coverage.surfaces.facade.NativeFacadeProjection;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.model.pipeline.IVertexConsumer;

import java.util.List;
import java.util.Map;

/** Owned production plans plus an attribute-preserving native facade consumer. */
final class WorldLightingModels implements AutoCloseable {
    static final String SPRITE = "minecraft:blocks/stone";
    static final int[] FACADE_ARGB = {0xff5080c0, 0xff90c040, 0xffc06090, 0xff40a0e0};
    static final int[][] FACADE_LIGHT = {{16,32},{32,16},{48,64},{64,48}};
    static final VertexFormat FACADE_FORMAT = new VertexFormat()
        .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumUsage.POSITION, 3))
        .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.UBYTE, VertexFormatElement.EnumUsage.COLOR, 4))
        .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumUsage.UV, 2))
        .addElement(new VertexFormatElement(1, VertexFormatElement.EnumType.SHORT, VertexFormatElement.EnumUsage.UV, 2))
        .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.BYTE, VertexFormatElement.EnumUsage.NORMAL, 3))
        .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.BYTE, VertexFormatElement.EnumUsage.PADDING, 1));
    final TextureAtlasSprite sprite;
    final Object atlas = new Object();
    final MeshPlan bodyPlan, overlayPlan;
    final IBakedModel body, overlay, emissive, facade;
    final BakedQuad facadeSource, facadeProjected;
    final int[] facadeBefore;

    WorldLightingModels(CoverageContext context) {
        sprite = context.minecraft.getTextureMapBlocks().getAtlasSprite(SPRITE);
        bodyPlan = plan(context, Bounds3.of(0,0,0,1,1,1), 0xff90a0b0);
        MeshPlan second = null;
        try {
            second = plan(context, Bounds3.of(.25,0,.25,.75,1.001,.75), 0xffcc8040);
            overlayPlan = second;
            body = bodyPlan.borrowModel(atlas); overlay = overlayPlan.borrowModel(atlas);
            emissive = new NativeFacadeModel(overlay.getQuads(null,null,0).stream()
                .map(q -> (BakedQuad)new FullLightQuad(q)).toList(),sprite,true);
            facadeSource = source(sprite);
            facadeBefore = facadeSource.getVertexData().clone();
            facadeProjected = NativeFacadeProjection.project(facadeSource,EnumFacing.UP,Bounds3.of(0,.75,0,1,.875,1));
            facade = new NativeFacadeModel(List.of(facadeProjected),sprite,true);
        } catch (Throwable failure) { if(second!=null)second.close();bodyPlan.close();throw failure; }
    }

    private MeshPlan plan(CoverageContext context, Bounds3 bounds, int color) {
        var definition=MeshDefinition.of(List.of(MeshQuad.cuboidFace(bounds,BoxFace.MAX_Y,0,false)),
            List.of(new MeshMaterial(SPRITE,color,-1,false)));
        return MeshPlan.bake(definition,atlas,Map.of(SPRITE,sprite),context::requireOwner);
    }

    private static BakedQuad source(TextureAtlasSprite sprite) {
        // Outward UP winding. UVs are asymmetric and retained through native projection.
        double[][] xyz={{0,1,0},{0,1,1},{1,1,1},{1,1,0}};
        double[][] uv={{.125,.25},{.125,.875},{.75,.875},{.75,.25}};
        int[] words=new int[32];
        for(int i=0;i<4;i++) {
            for(int axis=0;axis<3;axis++)words[i*8+axis]=Float.floatToRawIntBits((float)xyz[i][axis]);
            int argb=FACADE_ARGB[i];words[i*8+3]=argb&0xff00ff00|(argb>>>16&255)|(argb&255)<<16;
            words[i*8+4]=Float.floatToRawIntBits(sprite.getInterpolatedU(uv[i][0]*16));
            words[i*8+5]=Float.floatToRawIntBits(sprite.getInterpolatedV(uv[i][1]*16));
            words[i*8+6]=FACADE_LIGHT[i][0]|FACADE_LIGHT[i][1]<<16;
            words[i*8+7]=0x5a007f00;
        }
        return new BakedQuad(words,-1,EnumFacing.UP,sprite,false,FACADE_FORMAT);
    }

    @Override public void close(){overlayPlan.close();bodyPlan.close();}

    /** Consumer's explicit full-light route; no production material contract is changed. */
    private static final class FullLightQuad extends BakedQuad {
        FullLightQuad(BakedQuad source) { super(source.getVertexData(),source.getTintIndex(),source.getFace(),
            source.getSprite(),source.shouldApplyDiffuseLighting(),source.getFormat()); }
        @Override public void pipe(IVertexConsumer target) {
            super.pipe(new IVertexConsumer() {
                @Override public VertexFormat getVertexFormat(){return target.getVertexFormat();}
                @Override public void setQuadTint(int tint){target.setQuadTint(tint);}
                @Override public void setQuadOrientation(EnumFacing face){target.setQuadOrientation(face);}
                @Override public void setApplyDiffuseLighting(boolean diffuse){target.setApplyDiffuseLighting(diffuse);}
                @Override public void setTexture(TextureAtlasSprite texture){target.setTexture(texture);}
                @Override public void put(int index,float... values){
                    var element=getVertexFormat().getElement(index);
                    if(element.getUsage()==VertexFormatElement.EnumUsage.UV&&element.getIndex()==1)
                        target.put(index,480f/65535f,480f/65535f);
                    else target.put(index,values);
                }
            });
        }
    }
}
