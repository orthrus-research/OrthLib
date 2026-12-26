package dev.orthlib.verification.coverage.composition;

import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.client.model.pipeline.ForgeBlockModelRenderer;
import net.minecraftforge.client.model.pipeline.IVertexConsumer;
import net.minecraftforge.common.ForgeModContainer;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Native observations for supplied immutable composition inputs; not a replacement lighting engine. */
final class CompositionNative {
    private CompositionNative() { }
    static MeshPlan bake(MeshDefinition definition,Object atlas,TextureMap textures,Runnable owner) {
        var sprites=new LinkedHashMap<String,TextureAtlasSprite>();
        for(var material:definition.materials()) {
            var sprite=textures.getAtlasSprite(material.spriteId());
            require(sprite!=textures.getMissingSprite(),"Missing composition sprite "+material.spriteId());
            sprites.put(material.spriteId(),sprite);
        }
        return MeshPlan.bake(definition,atlas,sprites,owner);
    }
    static Map<String,Object> observe(CoverageContext context,Object atlas,CompositionCase input) {
        require(ForgeModContainer.forgeLightPipelineEnabled,"Composition requires selected native Forge light pipeline");
        var renderer=new ForgeBlockModelRenderer(context.minecraft.getBlockColors());
        var view=new DarkView(context.minecraft.world);
        var target=new BufferBuilder(4096);
        var passes=new ArrayList<Map<String,Object>>();
        int[] combined;int vertices;
        target.begin(7,DefaultVertexFormats.BLOCK);
        try {
            for(var pass:input.passes()) {
                MeshPlan plan=bake(pass.definition(),atlas,context.minecraft.getTextureMapBlocks(),context::requireOwner);
                IBakedModel plain=plan.borrowModel(atlas);var quads=all(plain);
                Map<String,Object> row=new LinkedHashMap<>();
                try {
                    var before=quads.stream().map(q->q.getVertexData().clone()).toList();
                    int start=target.getVertexCount();
                    boolean emitted=renderer.renderModelFlat(view,pass.fullbright()?fullbright(plain):plain,
                        Blocks.STONE.getDefaultState(),BlockPos.ORIGIN,target,false,0);
                    int end=target.getVertexCount();
                    require(emitted&&end-start==quads.size()*4,"Native composition append count");
                    int[] block=Arrays.copyOfRange(target.getVertexState().getRawBuffer(),start*7,end*7);
                    boolean unchanged=true;for(int i=0;i<quads.size();i++)unchanged&=Arrays.equals(before.get(i),quads.get(i).getVertexData());
                    require(unchanged,"Native composition borrowed input changed");
                    row.put("name",pass.name());row.put("fullbright",pass.fullbright());row.put("itemWordsBefore",before);
                    row.put("startVertex",start);row.put("endVertex",end);row.put("itemQuads",packed(quads));row.put("blockWords",block);
                    row.put("definition",definition(pass.definition()));row.put("borrowedUnchanged",unchanged);
                }finally{plan.close();}
                row.put("usableAfterClose",plan.isUsable(atlas));row.put("generalAfterClose",plain.getQuads(null,null,0).size());
                row.put("faceBucketsAfterClose",Arrays.stream(EnumFacing.values()).map(face->plain.getQuads(null,face,0).size()).toList());
                row.put("itemWordsAfterRetire",quads.stream().map(q->q.getVertexData().clone()).toList());passes.add(row);
            }
            combined=target.getVertexState().getRawBuffer().clone();vertices=target.getVertexCount();
        }finally{target.finishDrawing();target.reset();}
        require(target.getVertexCount()==0,"Composition caller buffer did not reset");
        var result=new LinkedHashMap<String,Object>();result.put("id",input.id());result.put("family",input.family());result.put("inputs",input.inputs());
        result.put("passes",passes);result.put("vertices",vertices);result.put("combinedWords",combined);result.put("bufferReset",true);
        result.put("bufferVerticesAfterReset",target.getVertexCount());result.put("scope","finite-native-dark-view-ordered-appends");
        result.put("ownerThreadId",Thread.currentThread().threadId());result.put("atlasIdentity",System.identityHashCode(atlas));
        result.put("plansCreated",passes.size());result.put("plansRetired",passes.size());
        int texture=context.minecraft.getTextureMapBlocks().getGlTextureId();result.put("borrowedAtlasTexture",texture);
        result.put("borrowedAtlasAlive",texture!=0&&GL11.glIsTexture(texture));return result;
    }
    static List<BakedQuad> all(IBakedModel model) {
        var result=new ArrayList<>(model.getQuads(null,null,0));
        for(EnumFacing face:EnumFacing.values())result.addAll(model.getQuads(null,face,0));
        return List.copyOf(result);
    }
    static Map<String,Object> pixelWords(CoverageContext context,Object atlas,CompositionCase.Pass pass,TextureAtlasSprite sprite) {
        var sprites=new LinkedHashMap<String,TextureAtlasSprite>();pass.definition().materials().forEach(m->sprites.put(m.spriteId(),sprite));
        try(MeshPlan plan=MeshPlan.bake(pass.definition(),atlas,sprites,context::requireOwner)) {
            var model=plan.borrowModel(atlas);var buffer=new BufferBuilder(2048);buffer.begin(7,DefaultVertexFormats.BLOCK);
            int[] words;int vertices;
            try {
                new ForgeBlockModelRenderer(context.minecraft.getBlockColors()).renderModelFlat(new DarkView(context.minecraft.world),model,
                    Blocks.STONE.getDefaultState(),BlockPos.ORIGIN,buffer,false,0);
                words=buffer.getVertexState().getRawBuffer().clone();vertices=buffer.getVertexCount();
            }finally{buffer.finishDrawing();buffer.reset();}
            return Map.of("itemQuads",packed(all(model)),"blockWords",words,"vertices",vertices,"bufferVerticesAfterReset",buffer.getVertexCount());
        }
    }
    static List<Map<String,Object>> packed(List<BakedQuad> quads) {
        return quads.stream().map(q->Map.<String,Object>of("face",q.getFace().name(),"words",q.getVertexData().clone(),
            "tint",q.getTintIndex(),"diffuse",q.shouldApplyDiffuseLighting(),"sprite",q.getSprite().getIconName(),
            "spriteBounds",List.of(q.getSprite().getMinU(),q.getSprite().getMaxU(),q.getSprite().getMinV(),q.getSprite().getMaxV()))).toList();
    }
    private static Map<String,Object> definition(MeshDefinition definition) {
        var materials=definition.materials().stream().map(m->Map.of("sprite",m.spriteId(),"argb",m.argb(),"tint",m.tintIndex(),"diffuse",m.diffuse())).toList();
        var quads=definition.quads().stream().map(q->Map.of("material",q.material(),"lightFace",q.lightFace().name(),
            "vertices",q.vertices().stream().map(v->List.of(v.position().x(),v.position().y(),v.position().z(),v.u(),v.v())).toList(),
            "normal",List.of(q.normal().x(),q.normal().y(),q.normal().z()))).toList();
        return Map.of("materials",materials,"quads",quads);
    }
    static IBakedModel fullbright(IBakedModel source) {
        var quads=all(source).stream().map(q->(BakedQuad)new LightQuad(q)).toList();
        return new IBakedModel() {
            public List<BakedQuad> getQuads(IBlockState state,EnumFacing side,long seed){return side==null?quads:List.of();}
            public boolean isAmbientOcclusion(){return source.isAmbientOcclusion();}
            public boolean isGui3d(){return source.isGui3d();}
            public boolean isBuiltInRenderer(){return false;}
            public TextureAtlasSprite getParticleTexture(){return source.getParticleTexture();}
            public ItemOverrideList getOverrides(){return ItemOverrideList.NONE;}
        };
    }
    private static final class LightQuad extends BakedQuad {
        LightQuad(BakedQuad source){super(source.getVertexData(),source.getTintIndex(),source.getFace(),source.getSprite(),source.shouldApplyDiffuseLighting(),source.getFormat());}
        @Override public void pipe(IVertexConsumer target) {
            super.pipe(new IVertexConsumer() {
                public VertexFormat getVertexFormat(){return target.getVertexFormat();}
                public void setQuadTint(int tint){target.setQuadTint(tint);}
                public void setQuadOrientation(EnumFacing face){target.setQuadOrientation(face);}
                public void setApplyDiffuseLighting(boolean diffuse){target.setApplyDiffuseLighting(diffuse);}
                public void setTexture(TextureAtlasSprite sprite){target.setTexture(sprite);}
                public void put(int index,float...values){var element=getVertexFormat().getElement(index);
                    if(element.getUsage()==VertexFormatElement.EnumUsage.UV&&element.getIndex()==1)target.put(index,480f/65535f,480f/65535f);
                    else target.put(index,values);}
            });
        }
    }
    static BoxFace face(EnumFacing face){return switch(face){case DOWN->BoxFace.MIN_Y;case UP->BoxFace.MAX_Y;case NORTH->BoxFace.MIN_Z;case SOUTH->BoxFace.MAX_Z;case WEST->BoxFace.MIN_X;case EAST->BoxFace.MAX_X;};}
    static void require(boolean value,String reason){if(!value)throw new IllegalStateException(reason);}
    private record DarkView(IBlockAccess delegate) implements IBlockAccess {
        public TileEntity getTileEntity(BlockPos pos){return null;}
        public int getCombinedLight(BlockPos pos,int minimum){return Math.max(0,minimum)<<4;}
        public IBlockState getBlockState(BlockPos pos){return pos.equals(BlockPos.ORIGIN)?Blocks.STONE.getDefaultState():Blocks.AIR.getDefaultState();}
        public boolean isAirBlock(BlockPos pos){return !pos.equals(BlockPos.ORIGIN);}
        public Biome getBiome(BlockPos pos){return delegate.getBiome(pos);}
        public int getStrongPower(BlockPos pos,EnumFacing side){return 0;}
        public WorldType getWorldType(){return delegate.getWorldType();}
        public boolean isSideSolid(BlockPos pos,EnumFacing side,boolean fallback){return pos.equals(BlockPos.ORIGIN);}
    }
}
