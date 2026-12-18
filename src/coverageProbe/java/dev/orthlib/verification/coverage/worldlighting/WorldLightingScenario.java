package dev.orthlib.verification.coverage.worldlighting;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageScenario;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.ForgeModContainer;
import org.lwjgl.opengl.GL11;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** C04/C11: controlled actual-world light storage, native flat/AO dispatch and attribute-preserving facades. */
public final class WorldLightingScenario implements CoverageScenario {
    private static final BlockPos[] CENTERS={new BlockPos(4,12,4),new BlockPos(12,12,4),new BlockPos(4,12,12),new BlockPos(12,12,12)};
    private final List<Map<String,Object>> retirements=new ArrayList<>();
    private final List<Map<String,Object>> generations=new ArrayList<>();
    private long serverThread;
    private WorldLightingModels models;
    private TextureAtlasSprite priorSprite;
    private int part,initialAo,plansCreated,plansRetired,reloads,draws;
    private int startTick;
    private float initialGamma;
    private boolean initialAnaglyph,initialRendererAnaglyph;
    private boolean started,finished;

    @Override public String group(){return "world_lighting";}
    @Override public void prepareServer(WorldServer world,EntityPlayerMP player,BlockPos origin){
        serverThread=Thread.currentThread().threadId();
        for(int site=0;site<4;site++){
            BlockPos center=CENTERS[site];
            for(int x=-2;x<=2;x++)for(int y=-2;y<=2;y++)for(int z=-2;z<=2;z++)
                world.setBlockState(center.add(x,y,z),Blocks.AIR.getDefaultState(),2);
            for(int x=-1;x<=1;x++)for(int y=-1;y<=1;y++)for(int z=-1;z<=1;z++)
                world.setBlockState(center.add(x,y,z),physical(site,x,y,z),2);
        }
    }
    private static IBlockState physical(int site,int x,int y,int z){
        if(x==0&&y==0&&z==0)return (site>=2?Blocks.GLOWSTONE:Blocks.STONE).getDefaultState();
        boolean obstacle=y>=0&&(x==1&&z>=0||x==0&&z==1);
        return (obstacle?(site%2==0?Blocks.STONE:Blocks.GLASS):Blocks.AIR).getDefaultState();
    }
    @Override public boolean clientReady(CoverageContext context){
        for(int site=0;site<4;site++)for(int x=-2;x<=2;x++)for(int y=-2;y<=2;y++)for(int z=-2;z<=2;z++){
            IBlockState expected=Math.abs(x)<=1&&Math.abs(y)<=1&&Math.abs(z)<=1?physical(site,x,y,z):Blocks.AIR.getDefaultState();
            if(context.minecraft.world.getBlockState(CENTERS[site].add(x,y,z))!=expected)return false;
        }
        return true;
    }
    @Override public void start(CoverageContext context){
        context.requireOwner();initialAo=context.minecraft.gameSettings.ambientOcclusion;
        initialGamma=context.minecraft.gameSettings.gammaSetting;initialAnaglyph=context.minecraft.gameSettings.anaglyph;
        initialRendererAnaglyph=EntityRenderer.anaglyphEnable;
        context.minecraft.gameSettings.ambientOcclusion=2;context.minecraft.gameSettings.gammaSetting=0;
        context.minecraft.gameSettings.anaglyph=false;EntityRenderer.anaglyphEnable=false;started=true;startTick=context.ticks();
        context.check("native_pipeline",ForgeModContainer.forgeLightPipelineEnabled,"Selected shipped Forge light pipeline is enabled");
        context.check("real_world_ready",clientReady(context)&&serverThread>0&&serverThread!=Thread.currentThread().threadId(),
            "Physical asymmetric neighborhoods were prepared by the actual integrated-server owner and arrived in WorldClient");
        createGeneration(context,0);
    }
    private void createGeneration(CoverageContext context,int generation){
        models=new WorldLightingModels(context);plansCreated+=2;
        if(priorSprite!=null&&priorSprite==models.sprite)throw new IllegalStateException("Actual resource reload did not replace the borrowed sprite");
        var row=new LinkedHashMap<String,Object>();row.put("generation",generation);row.put("sprite",WorldLightingModels.SPRITE);
        row.put("spriteIdentity",System.identityHashCode(models.sprite));row.put("atlasIdentity",System.identityHashCode(models.atlas));
        row.put("spriteBounds",List.of(models.sprite.getMinU(),models.sprite.getMaxU(),models.sprite.getMinV(),models.sprite.getMaxV()));
        row.put("atlasTexture",context.minecraft.getTextureMapBlocks().getGlTextureId());row.put("freshReference",priorSprite==null||priorSprite!=models.sprite);
        row.put("facadeSource",models.facadeBefore);row.put("facadeProjected",models.facadeProjected.getVertexData().clone());generations.add(row);
    }
    @Override public boolean frame(CoverageContext context)throws Exception {
        if(finished)return true;
        // Allow the native renderer's regular tick to rebuild its borrowed lightmap using the selected gamma.
        if(context.ticks()<startTick+2)return false;
        if(part==8&&reloads==0){retire();context.minecraft.refreshResources();reloads++;createGeneration(context,1);return false;}
        int generation=part/8,site=part%8/2,regime=part%2;
        var access=new WorldLightingAccess(context.minecraft.world,CENTERS[site]);
        var cases=new ArrayList<Map<String,Object>>();
        var sheet=new BufferedImage(576,288,BufferedImage.TYPE_INT_ARGB);
        WorldLightingPixels pixels=WorldLightingPixels.open(context);
        try {
            int caseIndex=0;
            for(String mode:List.of("flat","smooth","auto"))for(boolean emission:List.of(false,true)){
                seed(context,CENTERS[site],regime);
                var neighborhoodBefore=access.snapshot();var row=new LinkedHashMap<String,Object>();
                row.put("id","g"+generation+"_s"+site+"_"+(regime==0?"dark":"lit")+"_"+mode+"_e"+(emission?1:0));
                row.put("mode",mode);row.put("emissive",emission);row.put("worldIdentity",System.identityHashCode(context.minecraft.world));
                row.put("worldBefore",neighborhoodBefore);var outputs=new ArrayList<Map<String,Object>>();
                List<IBakedModel> selected=List.of(models.body,emission?models.emissive:models.overlay,models.facade);
                for(int draw=0;draw<3;draw++){
                    var output=WorldLightingNative.draw(context,access,selected.get(draw),mode);
                    output.put("role",List.of("body","overlay","facade").get(draw));
                    int tile=caseIndex*3+draw;output.put("tile",tile);
                    BufferedImage image=pixels.draw((int[])output.get("blockWords"));
                    try{sheet.setRGB(tile%6*96,tile/6*96,96,96,image.getRGB(0,0,96,96,null,0,96),0,96);}finally{image.flush();}
                    outputs.add(output);draws++;
                }
                row.put("outputs",outputs);row.put("worldAfter",access.snapshot());cases.add(row);caseIndex++;
            }
        }catch(Throwable failure){sheet.flush();throw failure;}finally{pixels.close();}
        String name=String.format(java.util.Locale.ROOT,"part_%02d",part);
        try{context.saveImage(name,sheet);}finally{sheet.flush();}
        var data=new LinkedHashMap<String,Object>();data.put("schema",1);data.put("part",part);data.put("generation",generation);
        data.put("site",site);data.put("regime",regime==0?"dark":"lit");data.put("center",List.of(CENTERS[site].getX(),12,CENTERS[site].getZ()));
        Map<String,Object> pixelEvidence=pixels.metadata();
        data.put("generationInput",generations.get(generation));data.put("cases",cases);data.put("pixels",pixelEvidence);
        data.put("clientThread",Thread.currentThread().threadId());data.put("serverThread",serverThread);
        data.put("scope","Actual WorldClient blocks/light storage; direct public native renderer calls on client owner, not chunk-worker publication. Query trace covers forwarding seam, not internal World reads. White base texture isolates native corner color and lightmap output.");
        context.data(name,data);
        boolean good=Boolean.TRUE.equals(pixelEvidence.get("closed"))&&Boolean.TRUE.equals(pixelEvidence.get("allStateRestored"))
            &&Boolean.TRUE.equals(pixelEvidence.get("borrowedUnchanged"))&&Boolean.TRUE.equals(pixelEvidence.get("borrowedTextureStillLive"));
        @SuppressWarnings("unchecked")var owned=(Map<String,Object>)pixelEvidence.get("ownedResources");
        for(String key:List.of("liveWhiteTexture","liveFramebuffer","liveColorTexture","liveDepthBuffer"))
            good&=Boolean.FALSE.equals(owned.get(key));
        for(var row:cases){
            good&=row.get("worldBefore").equals(row.get("worldAfter"));
            @SuppressWarnings("unchecked")var outputs=(List<Map<String,Object>>)row.get("outputs");
            for(var output:outputs)good&=(boolean)output.get("rendered")&&(int)output.get("vertices")==4
                &&(boolean)output.get("sourceUnchanged")&&(int)output.get("resetVertices")==0;
        }
        context.check(name,good,"Six registered actual-world cases each emitted body/overlay/facade with unchanged inputs, stable seeded storage and reset owned buffers");
        part++;
        if(part==16){retire();complete(context);finished=true;}
        return finished;
    }
    private static void seed(CoverageContext context,BlockPos center,int regime){
        // The native neighbor-brightness lookup can step one cell beyond the renderer's 3³ kernel.
        // Seed and retain that full 5³ shell rather than silently treating glass like an opaque block.
        for(int x=-2;x<=2;x++)for(int y=-2;y<=2;y++)for(int z=-2;z<=2;z++){
            int block=regime==0?0:Math.floorMod(3+5*(x+1)+2*(y+1)+3*(z+1),16);
            int sky=regime==0?0:Math.floorMod(11+2*(x+1)+3*(y+1)+5*(z+1),16);
            context.minecraft.world.setLightFor(EnumSkyBlock.BLOCK,center.add(x,y,z),block);
            context.minecraft.world.setLightFor(EnumSkyBlock.SKY,center.add(x,y,z),sky);
        }
    }
    private void retire(){
        if(models==null)return;
        priorSprite=models.sprite;models.close();plansRetired+=2;
        var row=new LinkedHashMap<String,Object>();row.put("generation",retirements.size());
        row.put("bodyUsable",models.bodyPlan.isUsable(models.atlas));row.put("overlayUsable",models.overlayPlan.isUsable(models.atlas));
        var counts=new ArrayList<Integer>();
        for(IBakedModel model:List.of(models.body,models.overlay)){counts.add(model.getQuads(null,null,0).size());for(EnumFacing face:EnumFacing.VALUES)counts.add(model.getQuads(null,face,0).size());}
        row.put("retiredBucketCounts",counts);row.put("facadeSourceAfter",models.facadeSource.getVertexData().clone());
        row.put("facadeSourceUnchanged",Arrays.equals(models.facadeBefore,models.facadeSource.getVertexData()));
        row.put("ownerThread",Thread.currentThread().threadId());retirements.add(row);models=null;
    }
    private void complete(CoverageContext context)throws Exception {
        int borrowed=context.minecraft.getTextureMapBlocks().getGlTextureId();
        var summary=new LinkedHashMap<String,Object>();summary.put("schema",1);summary.put("cases",96);summary.put("draws",draws);
        summary.put("parts",part);summary.put("generations",generations);summary.put("retirements",retirements);
        summary.put("plansCreated",plansCreated);summary.put("plansRetired",plansRetired);summary.put("livePlans",plansCreated-plansRetired);
        summary.put("resourceReloads",reloads);summary.put("borrowedAtlasTexture",borrowed);summary.put("borrowedAtlasAlive",GL11.glIsTexture(borrowed));
        summary.put("serverThread",serverThread);summary.put("clientThread",Thread.currentThread().threadId());
        summary.put("settingsBefore",Map.of("ao",initialAo,"gamma",initialGamma,"anaglyph",initialAnaglyph,"rendererAnaglyph",initialRendererAnaglyph));
        restoreSettings(context);
        summary.put("settingsAfter",Map.of("ao",context.minecraft.gameSettings.ambientOcclusion,"gamma",context.minecraft.gameSettings.gammaSetting,
            "anaglyph",context.minecraft.gameSettings.anaglyph,"rendererAnaglyph",EntityRenderer.anaglyphEnable));
        context.data("summary",summary);
        context.check("case_inventory",part==16&&draws==288,"All96 actual-world lighting cases and288 native BLOCK draws completed");
        context.check("fresh_reload",reloads==1&&generations.size()==2,"Actual native resource reload selected a distinct fresh borrowed sprite reference");
        context.check("owned_retirement",plansCreated==4&&plansRetired==4&&models==null,"All owner-only production plans retired before the next atlas generation or scenario completion");
        context.check("borrowed_atlas_alive",GL11.glIsTexture(borrowed),"Atlas texture remains native-owned and alive after fixture cleanup");
        context.observed("worldLightingCases",96);context.observed("worldLightingDraws",draws);context.observed("worldLightingParts",part);
    }
    private void restoreSettings(CoverageContext context){if(started){context.minecraft.gameSettings.ambientOcclusion=initialAo;
        context.minecraft.gameSettings.gammaSetting=initialGamma;context.minecraft.gameSettings.anaglyph=initialAnaglyph;
        EntityRenderer.anaglyphEnable=initialRendererAnaglyph;}}
    @Override public void close(CoverageContext context){try{retire();}finally{restoreSettings(context);}}
}
