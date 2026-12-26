package dev.orthlib.verification.coverage.composition;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.util.EnumFacing;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Native BLOCK draws copied without alpha compositing into fixed-layout contact sheets. */
final class CompositionPixels {
    static final int SIZE=128;
    static final int[] COLORS={0xffe02b41,0xff36c977,0xff385fe1,0xfff0c331};
    private CompositionPixels() { }
    static void run(CoverageContext context,Object atlas) throws Exception {
        var state=new CoverageState();var grids=new LinkedHashMap<String,Object>();
        int binding=GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING),front=GL11.glGetInteger(GL11.GL_FRONT_FACE);
        int attributes=GL11.glGetInteger(GL11.GL_ATTRIB_STACK_DEPTH),clients=GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH);
        int checker=0,white=0,fbo=0,colorTexture=0,depth=0;Framebuffer target=null;boolean saved=false;
        try {
            GL11.glPushAttrib(GL11.GL_CURRENT_BIT|GL11.GL_TEXTURE_BIT);GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);saved=true;
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,0);
            target=new Framebuffer(SIZE,SIZE,true);fbo=target.framebufferObject;colorTexture=target.framebufferTexture;depth=target.depthBuffer;
            target.bindFramebuffer(true);state.configure(SIZE);
            GlStateManager.matrixMode(GL11.GL_PROJECTION);GlStateManager.loadIdentity();GlStateManager.ortho(-.6,.6,-.6,.6,-2,2);
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);GlStateManager.disableDepth();GlStateManager.disableBlend();GlStateManager.disableAlpha();
            GlStateManager.enableCull();GlStateManager.cullFace(GlStateManager.CullFace.BACK);GL11.glFrontFace(GL11.GL_CCW);
            GL11.glTexEnvi(GL11.GL_TEXTURE_ENV,GL11.GL_TEXTURE_ENV_MODE,GL11.GL_MODULATE);
            checker=texture(false);white=texture(true);var sprite=new PixelSprite();
            grids.put("aligned",grid(context,atlas,"aligned",CompositionInputs.aligned(),6,6,0,checker,sprite));
            grids.put("multiblock",grid(context,atlas,"multiblock",CompositionInputs.multiblock(),8,6,1,checker,sprite));
            grids.put("block_checker",grid(context,atlas,"block_checker",CompositionInputs.blockChecker(),6,2,0,checker,sprite));
            grids.put("color_operations",colors(context,atlas,white,sprite));
        } finally {
            if(checker!=0)GlStateManager.deleteTexture(checker);if(white!=0)GlStateManager.deleteTexture(white);
            if(target!=null)target.deleteFramebuffer();if(saved){GL11.glPopClientAttrib();GL11.glPopAttrib();}
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER,binding);GL11.glFrontFace(front);state.close();
        }
        var restored=new LinkedHashMap<String,Object>();restored.put("before",state.before());restored.put("after",CoverageState.snapshot());
        restored.put("arrayBefore",binding);restored.put("arrayAfter",GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING));
        restored.put("frontBefore",front);restored.put("frontAfter",GL11.glGetInteger(GL11.GL_FRONT_FACE));
        restored.put("attributesBefore",attributes);restored.put("attributesAfter",GL11.glGetInteger(GL11.GL_ATTRIB_STACK_DEPTH));
        restored.put("clientsBefore",clients);restored.put("clientsAfter",GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH));
        var owned=Map.of("textures",List.of(checker,white,colorTexture),"framebuffer",fbo,"depth",depth,
            "liveTextures",List.of(GL11.glIsTexture(checker),GL11.glIsTexture(white),GL11.glIsTexture(colorTexture)),
            "liveFramebuffer",GL30.glIsFramebuffer(fbo),"liveDepth",GL30.glIsRenderbuffer(depth));
        context.data("pixels",Map.of("schema",1,"tileSize",SIZE,"checkerColors",COLORS,"grids",grids,"state",restored,"ownedResources",owned,
            "scope","Finite native BLOCK output; aligned/multiblock sheets display the selected overlay pass only; color sheets retain unassociated RGBA"));
        context.check("block_checker_draws",grids.size()==4,"All registered checker and color cells were drawn from native BLOCK arrays");
        context.check("pixel_host_state",state.restored()&&binding==GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING)
            &&front==GL11.glGetInteger(GL11.GL_FRONT_FACE)&&attributes==GL11.glGetInteger(GL11.GL_ATTRIB_STACK_DEPTH)
            &&clients==GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH),"Finite draws restore native host, array, winding and attribute-stack state");
        context.check("pixel_owned_cleanup",!GL11.glIsTexture(checker)&&!GL11.glIsTexture(white)&&!GL11.glIsTexture(colorTexture)
            &&!GL30.glIsFramebuffer(fbo)&&!GL30.glIsRenderbuffer(depth),"Every finite framebuffer, depth buffer and texture was deleted by its owner");
    }
    private static Map<String,Object> grid(CoverageContext context,Object atlas,String name,List<CompositionCase> inputs,int columns,int rows,
                                           int passIndex,int texture,TextureAtlasSprite sprite) throws Exception {
        BufferedImage sheet=new BufferedImage(columns*SIZE,rows*SIZE,BufferedImage.TYPE_INT_ARGB);
        var cells=new ArrayList<Map<String,Object>>();
        try {
            for(int index=0;index<inputs.size();index++) {
                var input=inputs.get(index);String face=(String)input.inputs().get(input.family().equals("multiblock")?"front":"side");
                var raw=CompositionNative.pixelWords(context,atlas,input.passes().get(passIndex),sprite);
                clear(false);GlStateManager.bindTexture(texture);orient(EnumFacing.valueOf(face));draw((int[])raw.get("blockWords"));
                BufferedImage pixels=read();try{copy(sheet,pixels,index%columns,index/columns);}finally{pixels.flush();}
                var cell=new LinkedHashMap<String,Object>(raw);cell.put("id",input.id());cell.put("column",index%columns);cell.put("row",index/columns);
                cell.put("selectedPass",passIndex);cell.put("cameraFace",face);cells.add(cell);
            }
            context.saveImage(name,sheet);
        }finally{sheet.flush();}
        return Map.of("columns",columns,"rows",rows,"cells",cells,"backgroundArgb",0xff000000,"spriteBounds",List.of(0,1,0,1));
    }
    private static Map<String,Object> colors(CoverageContext context,Object atlas,int texture,TextureAtlasSprite sprite) throws Exception {
        var inputs=CompositionInputs.colorOperations();BufferedImage sheet=new BufferedImage(2*SIZE,inputs.size()*SIZE,BufferedImage.TYPE_INT_ARGB);
        var cells=new ArrayList<Map<String,Object>>();
        try {
            for(int row=0;row<inputs.size();row++)for(int column=0;column<2;column++) {
                var input=inputs.get(row);var raw=CompositionNative.pixelWords(context,atlas,input.passes().get(column),sprite);
                clear(true);GlStateManager.bindTexture(texture);orient(EnumFacing.SOUTH);if(column==1)GlStateManager.translate(-2,0,0);
                draw((int[])raw.get("blockWords"));BufferedImage pixels=read();try{copy(sheet,pixels,column,row);}finally{pixels.flush();}
                var cell=new LinkedHashMap<String,Object>(raw);cell.put("id",input.id());cell.put("column",column);cell.put("row",row);
                cell.put("selectedPass",column);cell.put("cameraFace","SOUTH");cells.add(cell);
            }
            context.saveImage("color_operations",sheet);
        }finally{sheet.flush();}
        return Map.of("columns",2,"rows",inputs.size(),"cells",cells,"backgroundArgb",0,"spriteBounds",List.of(0,1,0,1));
    }
    private static void copy(BufferedImage sheet,BufferedImage tile,int column,int row){sheet.setRGB(column*SIZE,row*SIZE,SIZE,SIZE,tile.getRGB(0,0,SIZE,SIZE,null,0,SIZE),0,SIZE);}
    private static void clear(boolean transparent){GlStateManager.clearColor(0,0,0,transparent?0:1);GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT|GL11.GL_DEPTH_BUFFER_BIT);}
    private static void orient(EnumFacing face) {
        GlStateManager.loadIdentity();switch(face){case WEST->GlStateManager.rotate(90,0,1,0);case EAST->GlStateManager.rotate(-90,0,1,0);
            case DOWN->GlStateManager.rotate(-90,1,0,0);case UP->GlStateManager.rotate(90,1,0,0);case NORTH->GlStateManager.rotate(180,0,1,0);case SOUTH->{}}
        GlStateManager.translate(-.5,-.5,-.5);
    }
    private static void draw(int[] words){var buffer=new BufferBuilder(2048);buffer.begin(7,DefaultVertexFormats.BLOCK);
        try{buffer.addVertexData(words);buffer.finishDrawing();new WorldVertexBufferUploader().draw(buffer);}finally{buffer.reset();}}
    private static int texture(boolean white) {
        int id=GlStateManager.generateTexture();GlStateManager.bindTexture(id);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_NEAREST);GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,GL12.GL_CLAMP_TO_EDGE);GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,GL12.GL_CLAMP_TO_EDGE);
        ByteBuffer data=BufferUtils.createByteBuffer(16*16*4);
        for(int y=0;y<16;y++)for(int x=0;x<16;x++){int argb=white?0xffffffff:COLORS[(y<8?0:2)+(x<8?0:1)];
            if(!white&&(x==0||x==15||y==0||y==15))argb=0xffffffff;
            data.put((byte)(argb>>>16)).put((byte)(argb>>>8)).put((byte)argb).put((byte)(argb>>>24));}
        data.flip();GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT,1);GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA8,16,16,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,data);return id;
    }
    private static BufferedImage read(){var bytes=BufferUtils.createByteBuffer(SIZE*SIZE*4);GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT,1);
        GL11.glReadPixels(0,0,SIZE,SIZE,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,bytes);var image=new BufferedImage(SIZE,SIZE,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<SIZE;y++)for(int x=0;x<SIZE;x++){int i=(y*SIZE+x)*4;image.setRGB(x,SIZE-y-1,((bytes.get(i+3)&255)<<24)|((bytes.get(i)&255)<<16)|((bytes.get(i+1)&255)<<8)|(bytes.get(i+2)&255));}return image;}
    private static final class PixelSprite extends TextureAtlasSprite {
        PixelSprite(){super("orthlib_coverage_probe:composition_checker");setIconWidth(16);setIconHeight(16);initSprite(16,16,0,0,false);}
    }
}
