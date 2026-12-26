package dev.orthlib.verification.coverage.composition;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import net.minecraft.util.EnumFacing;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Frozen consumer inputs; matrices describe intent without retained mutable donor objects. */
final class CompositionInputs {
    static final List<EnumFacing> FACES=List.of(EnumFacing.DOWN,EnumFacing.UP,EnumFacing.NORTH,EnumFacing.SOUTH,EnumFacing.WEST,EnumFacing.EAST);
    static final List<EnumFacing> UPS=List.of(EnumFacing.NORTH,EnumFacing.EAST,EnumFacing.SOUTH,EnumFacing.WEST);
    private static final int[][] ALIGNED={{0,0,2,0,-1,1},{0,0,2,0,-1,1},{-1,1,0,0,2,0},
        {1,-1,0,0,0,2},{-1,1,0,2,0,0},{1,-1,2,0,0,0}};
    static final Bounds3 UNIT=Bounds3.of(0,0,0,1,1,1);
    static final Bounds3 NONUNIT=Bounds3.of(.125,.1875,.0625,.875,.8125,.6875);
    private CompositionInputs() { }
    static List<CompositionCase> aligned() {
        var result=new ArrayList<CompositionCase>();
        for(int side=0;side<6;side++)for(int front=0;front<6;front++) {
            EnumFacing face=FACES.get(side);int axis=face.getAxis()==EnumFacing.Axis.Y?1:face.getAxis()==EnumFacing.Axis.Z?2:0;
            int quarter=ALIGNED[side][front];Affine3 transform=centered(rotation(axis,quarter),face,.0005);
            MeshQuad quad=MeshQuad.cuboidFace(UNIT,CompositionNative.face(face),0,true).transformed(transform);
            result.add(new CompositionCase("aligned_s"+side+"_f"+front,"aligned",Map.of("side",face.name(),"front",FACES.get(front).name(),
                "axis",axis,"quarter",quarter,"transform",values(transform),"mirrorDownV",true),
                List.of(new CompositionCase.Pass("aligned_overlay",definition(List.of(quad),0xffffffff),false))));
        }
        return List.copyOf(result);
    }
    static List<CompositionCase> multiblock() {
        var result=new ArrayList<CompositionCase>();
        for(int f=0;f<6;f++)for(int u=0;u<4;u++)for(boolean extended:new boolean[]{false,true}) {
            EnumFacing front=FACES.get(f),up=UPS.get(u);int q=switch(up){case EAST->-1;case SOUTH->2;case WEST->1;default->0;};
            int axis=switch(front.getAxis()){case X->0;case Y->1;case Z->2;};
            int sign=front.getAxisDirection()==EnumFacing.AxisDirection.POSITIVE?1:-1;
            int[][] r=extended?rotation(axis,q*sign):rotation(0,0);
            boolean special=extended&&front==EnumFacing.DOWN&&up.getAxis()==EnumFacing.Axis.Z;
            if(special)r=multiply(rotation(1,2),r);
            Affine3 transform=centered(r,front,0);
            var base=new ArrayList<MeshQuad>();for(EnumFacing side:FACES)base.add(MeshQuad.cuboidFace(UNIT,CompositionNative.face(side),0,true));
            var overlay=MeshQuad.cuboidFace(UNIT,CompositionNative.face(front),0,true)
                .transformed(Affine3.translation(front.getXOffset()*.001,front.getYOffset()*.001,front.getZOffset()*.001)).transformed(transform);
            result.add(new CompositionCase("multiblock_f"+f+"_u"+u+"_e"+(extended?1:0),"multiblock",Map.of("front",front.name(),"up",up.name(),
                "extended",extended,"downZHalfTurn",special,"transform",values(transform),"basePaintArgb",0xff719bcb,
                "passOrder",List.of("base","later_overlay")),List.of(new CompositionCase.Pass("base",definition(base,0xff719bcb),false),
                new CompositionCase.Pass("later_overlay",definition(List.of(overlay),0xffffffff),false))));
        }
        return List.copyOf(result);
    }
    static List<CompositionCase> miner() {
        var result=new ArrayList<CompositionCase>();
        for(int origin=0;origin<2;origin++)for(int length:new int[]{0,1,3}) {
            double[] p=origin==0?new double[]{0,0,0}:new double[]{-2.25,3.5,1.75};
            var passes=new ArrayList<CompositionCase.Pass>();
            passes.add(new CompositionCase.Pass("inlet",definition(List.of(MeshQuad.cuboidFace(UNIT,CompositionNative.face(EnumFacing.DOWN),0,true)
                .transformed(Affine3.translation(p[0],p[1],p[2]))),0xffffffff),false));
            for(int segment=1;segment<=length;segment++) {
                var quads=new ArrayList<MeshQuad>();
                for(EnumFacing side:FACES)quads.add(MeshQuad.cuboidFace(Bounds3.of(.25,0,.25,.75,1,.75),CompositionNative.face(side),0,true)
                    .transformed(Affine3.translation(p[0],p[1]-segment,p[2])));
                passes.add(new CompositionCase.Pass("segment_"+segment,definition(quads,0xff81b7d9),false));
            }
            result.add(new CompositionCase("miner_o"+origin+"_n"+length,"miner",Map.of("length",length,"origin",List.of(p[0],p[1],p[2]),
                "terminalTranslation",List.of(p[0],p[1]-length,p[2]),"segmentBounds",List.of(.25,0,.25,.75,1,.75)),passes));
        }
        return List.copyOf(result);
    }
    static List<CompositionCase> blockChecker() {
        var result=new ArrayList<CompositionCase>();
        for(int shape=0;shape<2;shape++)for(int face=0;face<6;face++) {
            var bounds=shape==0?UNIT:NONUNIT;
            result.add(new CompositionCase("block_checker_b"+shape+"_s"+face,"block_checker",
                Map.of("shape",shape==0?"unit":"nonunit","side",FACES.get(face).name(),"mirrorDownV",true,
                    "bounds",List.of(bounds.minimum().x(),bounds.minimum().y(),bounds.minimum().z(),bounds.maximum().x(),bounds.maximum().y(),bounds.maximum().z())),
                List.of(new CompositionCase.Pass("checker",definition(List.of(MeshQuad.cuboidFace(bounds,CompositionNative.face(FACES.get(face)),0,true)),0xffffffff),false))));
        }
        return List.copyOf(result);
    }
    static List<CompositionCase> colorOperations() {
        var result=new ArrayList<CompositionCase>();int index=0,source=0x31c75b9d;
        for(String operation:List.of("replace","multiply"))for(int alpha:new int[]{0,128,255})for(int rgb:new int[]{0xb36ad5,0x55d18b}) {
            int modifier=alpha<<24|rgb,output=operation.equals("replace")?modifier:multiplyArgb(source,modifier);
            var quad=MeshQuad.cuboidFace(UNIT,CompositionNative.face(EnumFacing.SOUTH),0,true);
            result.add(new CompositionCase("color_operation_"+index++,"color_operation",Map.of("operation",operation,"sourceArgb",source,
                "modifierArgb",modifier,"resultArgb",output,"rounding","unsigned-channel-product-floor-div255"),
                List.of(new CompositionCase.Pass("operation",definition(List.of(quad),output),false),
                    new CompositionCase.Pass("unrelated_white",definition(List.of(quad.transformed(Affine3.translation(2,0,0))),0xffffffff),false))));
        }
        return List.copyOf(result);
    }
    static MeshDefinition definition(List<MeshQuad> quads,int argb) {
        return MeshDefinition.of(quads,List.of(new MeshMaterial("minecraft:blocks/stone",argb,-1,false)));
    }
    private static int multiplyArgb(int source,int modifier) {
        int result=0;for(int shift:new int[]{0,8,16,24})result|=(((source>>>shift)&255)*((modifier>>>shift)&255)/255)<<shift;return result;
    }
    private static List<Double> values(Affine3 transform){return Arrays.stream(transform.coefficients()).boxed().toList();}
    static Affine3 centered(int[][] r,EnumFacing normal,double offset) {
        double[] a=new double[12];int[] n={normal.getXOffset(),normal.getYOffset(),normal.getZOffset()};
        for(int row=0;row<3;row++){for(int col=0;col<3;col++)a[row*4+col]=r[row][col];a[row*4+3]=.5-.5*(r[row][0]+r[row][1]+r[row][2])+n[row]*offset;}
        return Affine3.of(a);
    }
    private static int[][] rotation(int axis,int quarter) {
        int[][] step=switch(axis){case 0->new int[][]{{1,0,0},{0,0,-1},{0,1,0}};case 1->new int[][]{{0,0,1},{0,1,0},{-1,0,0}};default->new int[][]{{0,-1,0},{1,0,0},{0,0,1}};};
        int[][] r={{1,0,0},{0,1,0},{0,0,1}};for(int i=0;i<Math.floorMod(quarter,4);i++)r=multiply(step,r);return r;
    }
    private static int[][] multiply(int[][] a,int[][] b) {
        int[][] result=new int[3][3];for(int r=0;r<3;r++)for(int c=0;c<3;c++)for(int k=0;k<3;k++)result[r][c]+=a[r][k]*b[k][c];return result;
    }
}
