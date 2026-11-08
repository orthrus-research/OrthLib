package dev.orthlib.verification.coverage.geometry;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Actual finite framebuffer tests of exported native ITEM attributes, separate from the world renderer. */
final class NativePixelCases {
    private static final int SIZE=128;
    private static final int[] CHECKER={0xffe02b41,0xff36c977,0xff385fe1,0xfff0c331};
    private NativePixelCases() { }
    static void run(CoverageContext context,Object atlas) throws Exception {
        context.requireOwner();
        var rows=new ArrayList<Map<String,Object>>();
        var state=new CoverageState();
        Framebuffer target=null;
        int checker=0,white=0;
        int framebufferId=0,framebufferTexture=0,depthBuffer=0;
        Map<String,Object> output=new LinkedHashMap<>();
        int arrayBinding=GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int frontFace=GL11.glGetInteger(GL11.GL_FRONT_FACE);
        int attributeDepth=GL11.glGetInteger(GL11.GL_ATTRIB_STACK_DEPTH);
        int clientDepth=GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH);
        boolean clientSaved=false;
        boolean attributesSaved=false;
        boolean allChecker=true,allBlend=true;
        try {
            GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);clientSaved=true;
            GL11.glPushAttrib(GL11.GL_CURRENT_BIT|GL11.GL_TEXTURE_BIT);attributesSaved=true;
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0); // Native uploader supplies client-memory pointers.
            target=new Framebuffer(SIZE,SIZE,true);target.bindFramebuffer(true);state.configure(SIZE);
            framebufferId=target.framebufferObject;framebufferTexture=target.framebufferTexture;depthBuffer=target.depthBuffer;
            GlStateManager.matrixMode(GL11.GL_PROJECTION);GlStateManager.loadIdentity();GlStateManager.ortho(-.6,.6,-.6,.6,-2,2);
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.disableDepth();GlStateManager.disableAlpha();GlStateManager.enableCull();
            GlStateManager.cullFace(GlStateManager.CullFace.BACK);
            GL11.glFrontFace(GL11.GL_CCW);
            GL11.glTexEnvi(GL11.GL_TEXTURE_ENV,GL11.GL_TEXTURE_ENV_MODE,GL11.GL_MODULATE);
            checker=texture(false);white=texture(true);
            var sprite=new ProbeSprite();
            for(BoxFace face:BoxFace.values()) {
                try(MeshPlan plan=plan(context,atlas,sprite,face,0xffffffff)) {
                    clear();GlStateManager.bindTexture(checker);GlStateManager.disableBlend();orient(face);
                    List<BakedQuad> quads=NativeAttributeOracles.all(plan.borrowModel(atlas));draw(quads);
                    BufferedImage image=read();
                    try {
                        var probes=new ArrayList<Map<String,Object>>();
                        boolean flip=face==BoxFace.MIN_Z||face==BoxFace.MAX_X;
                        for(int y=0;y<2;y++)for(int x=0;x<2;x++) {
                            int px=x==0?32:96,py=y==0?32:96;
                            int expected=CHECKER[y*2+(flip?1-x:x)];int actual=image.getRGB(px,py);
                            boolean matches=rgbNear(actual,expected,1);allChecker&=matches;
                            probes.add(Map.of("x",px,"y",py,"expectedArgb",expected,"actualArgb",actual));
                        }
                        String id="checker_"+face.name().toLowerCase(Locale.ROOT);
                        context.saveImage(id,image);
                        rows.add(Map.of("id",id,"face",face.name(),"uFlippedInView",flip,"probes",probes,
                            "nativeWords",quads.getFirst().getVertexData().clone()));
                    }finally{image.flush();}
                }
            }
            var blendRows=new ArrayList<Map<String,Object>>();
            int[] alphas={0,1,127,128,254,255};
            for(int alpha:alphas) {
                try(MeshPlan plan=plan(context,atlas,sprite,BoxFace.MAX_Z,(alpha<<24)|0xd34b91)) {
                    GlStateManager.clearColor(37/255f,83/255f,149/255f,1);GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT|GL11.GL_DEPTH_BUFFER_BIT);
                    GlStateManager.bindTexture(white);GlStateManager.enableBlend();
                    GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA,GL11.GL_ONE_MINUS_SRC_ALPHA,GL11.GL_ONE,GL11.GL_ONE_MINUS_SRC_ALPHA);
                    orient(BoxFace.MAX_Z);draw(NativeAttributeOracles.all(plan.borrowModel(atlas)));
                    BufferedImage image=read();
                    try {
                        int expected=0xff000000|blend(211,37,alpha)<<16|blend(75,83,alpha)<<8|blend(145,149,alpha);
                        int actual=image.getRGB(64,64);allBlend&=rgbNear(actual,expected,1)&&(actual>>>24)==255;
                        String id="blend_"+alpha;context.saveImage(id,image);
                        blendRows.add(Map.of("alpha",alpha,"foregroundRgb",0xd34b91,"backgroundRgb",0x255395,
                            "x",64,"y",64,"expectedArgb",expected,"actualArgb",actual));
                    }finally{image.flush();}
                }
            }
            output.putAll(Map.of("schema",1,"scope","finite-native-ITEM-framebuffer","width",SIZE,"height",SIZE,
                "checkerColors",CHECKER,"spriteBounds",List.of(sprite.getMinU(),sprite.getMaxU(),sprite.getMinV(),sprite.getMaxV()),
                "checker",rows,"blend",blendRows,"channelTolerance",1));
        } finally {
            if(checker!=0)GlStateManager.deleteTexture(checker);
            if(white!=0)GlStateManager.deleteTexture(white);
            if(target!=null)target.deleteFramebuffer();
            if(clientSaved)GL11.glPopClientAttrib();
            if(attributesSaved)GL11.glPopAttrib();
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,arrayBinding);
            GL11.glFrontFace(frontFace);
            state.close();
        }
        var restored=new LinkedHashMap<String,Object>();restored.put("before",state.before());restored.put("after",CoverageState.snapshot());
        restored.put("arrayBindingBefore",arrayBinding);restored.put("arrayBindingAfter",GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING));
        restored.put("frontFaceBefore",frontFace);restored.put("frontFaceAfter",GL11.glGetInteger(GL11.GL_FRONT_FACE));
        restored.put("attributeDepthBefore",attributeDepth);restored.put("attributeDepthAfter",GL11.glGetInteger(GL11.GL_ATTRIB_STACK_DEPTH));
        restored.put("clientDepthBefore",clientDepth);restored.put("clientDepthAfter",GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH));
        output.put("state",restored);
        boolean deleted=!GL11.glIsTexture(checker)&&!GL11.glIsTexture(white)&&!GL11.glIsTexture(framebufferTexture)
            &&!GL30.glIsFramebuffer(framebufferId)&&!GL30.glIsRenderbuffer(depthBuffer);
        output.put("ownedResources",Map.of("textureIds",List.of(checker,white,framebufferTexture),"framebufferId",framebufferId,
            "depthBufferId",depthBuffer,"liveTextures",List.of(GL11.glIsTexture(checker),GL11.glIsTexture(white),GL11.glIsTexture(framebufferTexture)),
            "liveFramebuffer",GL30.glIsFramebuffer(framebufferId),"liveDepthBuffer",GL30.glIsRenderbuffer(depthBuffer)));
        context.data("pixels",output);
        context.check("checker_pixels",allChecker&&rows.size()==6,"Native ITEM positions, UVs and winding draw every oriented asymmetric checker correctly");
        context.check("alpha_blend_pixels",allBlend,"Native material alpha0/1/127/128/254/255 blends each RGB channel against a known opaque background");
        context.check("pixel_state_restored",state.restored()&&GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING)==arrayBinding
            &&GL11.glGetInteger(GL11.GL_FRONT_FACE)==frontFace&&GL11.glGetInteger(GL11.GL_ATTRIB_STACK_DEPTH)==attributeDepth
            &&GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH)==clientDepth&&deleted,
            "Finite framebuffer restores declared host GL state and client-array stack plus VBO binding");
        context.observed("checkerViews",6);context.observed("alphaPixelCases",6);
        context.observed("pixelStateBefore",state.before());context.observed("pixelStateAfter",CoverageState.snapshot());
    }
    private static MeshPlan plan(CoverageContext context,Object atlas,TextureAtlasSprite sprite,BoxFace face,int argb) {
        var definition=MeshDefinition.of(List.of(MeshQuad.cuboidFace(Bounds3.of(0,0,0,1,1,1),face,0,true)),
            List.of(new MeshMaterial("orthlib_coverage_probe:geometry_checker",argb,-1,false)));
        return MeshPlan.bake(definition,atlas,Map.of("orthlib_coverage_probe:geometry_checker",sprite),context::requireOwner);
    }
    private static int texture(boolean white) {
        int id=GlStateManager.generateTexture();GlStateManager.bindTexture(id);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,GL12.GL_CLAMP_TO_EDGE);
        ByteBuffer data=BufferUtils.createByteBuffer(16*16*4);
        for(int y=0;y<16;y++)for(int x=0;x<16;x++) {
            int argb=white?-1:CHECKER[(y<8?0:2)+(x<8?0:1)];
            if(!white&&(x==0||y==0||x==15||y==15))argb=0xffffffff;
            data.put((byte)(argb>>>16)).put((byte)(argb>>>8)).put((byte)argb).put((byte)(argb>>>24));
        }
        data.flip();GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT,1);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA8,16,16,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,data);
        return id;
    }
    private static void orient(BoxFace face) {
        GlStateManager.loadIdentity();
        switch(face){case MIN_X->GlStateManager.rotate(90,0,1,0);case MAX_X->GlStateManager.rotate(-90,0,1,0);
            case MIN_Y->GlStateManager.rotate(-90,1,0,0);case MAX_Y->GlStateManager.rotate(90,1,0,0);
            case MIN_Z->GlStateManager.rotate(180,0,1,0);case MAX_Z->{}}
        GlStateManager.translate(-.5,-.5,-.5);
    }
    private static void clear(){GlStateManager.clearColor(0,0,0,1);GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT|GL11.GL_DEPTH_BUFFER_BIT);}
    private static void draw(List<BakedQuad> quads) {
        BufferBuilder buffer=new BufferBuilder(256);buffer.begin(GL11.GL_QUADS,DefaultVertexFormats.ITEM);
        try{for(BakedQuad quad:quads)buffer.addVertexData(quad.getVertexData());buffer.finishDrawing();new WorldVertexBufferUploader().draw(buffer);}
        finally{buffer.reset();}
    }
    private static BufferedImage read() {
        ByteBuffer pixels=BufferUtils.createByteBuffer(SIZE*SIZE*4);GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT,1);
        GL11.glReadPixels(0,0,SIZE,SIZE,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,pixels);
        BufferedImage image=new BufferedImage(SIZE,SIZE,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<SIZE;y++)for(int x=0;x<SIZE;x++) {
            int offset=(y*SIZE+x)*4;
            image.setRGB(x,SIZE-y-1,((pixels.get(offset+3)&255)<<24)|((pixels.get(offset)&255)<<16)
                |((pixels.get(offset+1)&255)<<8)|(pixels.get(offset+2)&255));
        }
        return image;
    }
    private static int blend(int foreground,int background,int alpha){return Math.round((foreground*alpha+background*(255-alpha))/255f);}
    private static boolean rgbNear(int a,int b,int tolerance){for(int shift:new int[]{0,8,16})if(Math.abs(((a>>>shift)&255)-((b>>>shift)&255))>tolerance)return false;return true;}
    private static final class ProbeSprite extends TextureAtlasSprite {
        ProbeSprite(){super("orthlib_coverage_probe:geometry_checker");setIconWidth(16);setIconHeight(16);initSprite(16,16,0,0,false);}
    }
}
