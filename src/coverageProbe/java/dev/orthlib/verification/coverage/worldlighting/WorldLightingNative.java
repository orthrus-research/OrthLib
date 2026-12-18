package dev.orthlib.verification.coverage.worldlighting;

import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.model.pipeline.ForgeBlockModelRenderer;

import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Actual shipped renderer dispatch with a client-owned scratch buffer and an unmodified real-world query seam. */
final class WorldLightingNative {
    static Map<String,Object> draw(CoverageContext context,WorldLightingAccess access,IBakedModel model,String mode) {
        context.requireOwner();
        IBlockState state=access.world.getBlockState(access.center);
        var source=model.getQuads(state,null,0);var before=new ArrayList<int[]>();
        for(var quad:source)before.add(quad.getVertexData().clone());
        var renderer=new Routing(context.minecraft.getBlockColors());
        var buffer=new BufferBuilder(1024);int[] words;int vertices;boolean rendered;
        access.queries.clear();
        buffer.begin(7,DefaultVertexFormats.BLOCK);
        buffer.setTranslation(-access.center.getX(),-access.center.getY(),-access.center.getZ());
        try {
            rendered=switch(mode){
                case "flat"->renderer.renderModelFlat(access,model,state,access.center,buffer,false,0);
                case "smooth"->renderer.renderModelSmooth(access,model,state,access.center,buffer,false,0);
                case "auto"->renderer.renderModel(access,model,state,access.center,buffer,false,0);
                default->throw new IllegalArgumentException(mode);
            };
            vertices=buffer.getVertexCount();buffer.finishDrawing();words=new int[vertices*7];
            buffer.getByteBuffer().duplicate().order(ByteOrder.nativeOrder()).asIntBuffer().get(words);
        }finally{buffer.reset();buffer.setTranslation(0,0,0);}
        var after=new ArrayList<int[]>();boolean unchanged=true;
        for(int index=0;index<source.size();index++){int[] raw=source.get(index).getVertexData().clone();after.add(raw);unchanged&=Arrays.equals(before.get(index),raw);}
        var row=new LinkedHashMap<String,Object>();row.put("itemWordsBefore",before);row.put("itemWordsAfter",after);
        row.put("sourceStride",source.getFirst().getFormat().getIntegerSize());row.put("sourceFace",source.getFirst().getFace().name());
        row.put("sourceTint",source.getFirst().getTintIndex());row.put("sourceDiffuse",source.getFirst().shouldApplyDiffuseLighting());
        row.put("spriteIdentity",System.identityHashCode(source.getFirst().getSprite()));
        row.put("blockWords",words);row.put("vertices",vertices);row.put("rendered",rendered);
        row.put("flatCalls",renderer.flat);row.put("smoothCalls",renderer.smooth);row.put("queries",new ArrayList<>(access.queries));
        row.put("ownerThread",Thread.currentThread().threadId());row.put("resetVertices",buffer.getVertexCount());row.put("sourceUnchanged",unchanged);
        return row;
    }
    private static final class Routing extends ForgeBlockModelRenderer {
        int flat,smooth;Routing(BlockColors colors){super(colors);}
        @Override public boolean renderModelFlat(IBlockAccess world,IBakedModel model,IBlockState state,BlockPos pos,BufferBuilder out,boolean sides,long seed){
            flat++;return super.renderModelFlat(world,model,state,pos,out,sides,seed);}
        @Override public boolean renderModelSmooth(IBlockAccess world,IBakedModel model,IBlockState state,BlockPos pos,BufferBuilder out,boolean sides,long seed){
            smooth++;return super.renderModelSmooth(world,model,state,pos,out,sides,seed);}
    }
}
