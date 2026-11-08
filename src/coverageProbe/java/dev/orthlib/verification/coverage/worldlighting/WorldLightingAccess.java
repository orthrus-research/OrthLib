package dev.orthlib.verification.coverage.worldlighting;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Records only the public IBlockAccess seam; every answer comes from the actual client world. */
final class WorldLightingAccess implements IBlockAccess {
    final WorldClient world;
    final BlockPos center;
    final List<Map<String,Object>> queries=new ArrayList<>();
    WorldLightingAccess(WorldClient world,BlockPos center){this.world=world;this.center=center;}
    private Map<String,Object> query(String method,BlockPos pos) {
        if(queries.size()>=4096)throw new IllegalStateException("World-lighting query bound exceeded");
        var row=new LinkedHashMap<String,Object>();row.put("method",method);row.put("offset",offset(pos));
        row.put("thread",Thread.currentThread().threadId());queries.add(row);return row;
    }
    List<Integer> offset(BlockPos pos){return List.of(pos.getX()-center.getX(),pos.getY()-center.getY(),pos.getZ()-center.getZ());}
    @Override public IBlockState getBlockState(BlockPos pos){var value=world.getBlockState(pos);query("state",pos).put("state",value.toString());return value;}
    @Override public int getCombinedLight(BlockPos pos,int minimum){int value=world.getCombinedLight(pos,minimum);
        var row=query("light",pos);row.put("minimum",minimum);row.put("value",value);return value;}
    @Override public TileEntity getTileEntity(BlockPos pos){var value=world.getTileEntity(pos);query("tile",pos).put("present",value!=null);return value;}
    @Override public boolean isAirBlock(BlockPos pos){boolean value=world.isAirBlock(pos);query("air",pos).put("value",value);return value;}
    @Override public Biome getBiome(BlockPos pos){var value=world.getBiome(pos);query("biome",pos).put("value",Biome.getIdForBiome(value));return value;}
    @Override public int getStrongPower(BlockPos pos,EnumFacing side){int value=world.getStrongPower(pos,side);
        var row=query("power",pos);row.put("side",side.name());row.put("value",value);return value;}
    @Override public WorldType getWorldType(){var value=world.getWorldType();query("world_type",center).put("value",value.getName());return value;}
    @Override public boolean isSideSolid(BlockPos pos,EnumFacing side,boolean fallback){boolean value=world.isSideSolid(pos,side,fallback);
        var row=query("solid",pos);row.put("side",side.name());row.put("fallback",fallback);row.put("value",value);return value;}

    /** Read actual native storage and derived state properties, outside the recorded renderer footprint. */
    List<Map<String,Object>> snapshot(){
        var result=new ArrayList<Map<String,Object>>();
        for(int x=-2;x<=2;x++)for(int y=-2;y<=2;y++)for(int z=-2;z<=2;z++){
            BlockPos pos=center.add(x,y,z);IBlockState state=world.getBlockState(pos);
            var row=new LinkedHashMap<String,Object>();row.put("offset",List.of(x,y,z));row.put("state",state.toString());
            row.put("block",state.getBlock().getRegistryName().toString());row.put("sky",world.getLightFor(EnumSkyBlock.SKY,pos));
            boolean kernel=Math.abs(x)<=1&&Math.abs(y)<=1&&Math.abs(z)<=1;
            row.put("blockLight",world.getLightFor(EnumSkyBlock.BLOCK,pos));row.put("kernel",kernel);
            row.put("combined0",kernel?world.getCombinedLight(pos,0):null);
            row.put("ao",state.getAmbientOcclusionLightValue());row.put("opacity",state.getLightOpacity(world,pos));
            row.put("lightValue",state.getLightValue(world,pos));row.put("fullCube",state.isFullCube());
            row.put("opaque",state.isOpaqueCube());row.put("neighborBrightness",state.useNeighborBrightness());
            var blocked=new ArrayList<Boolean>();for(EnumFacing face:EnumFacing.VALUES)blocked.add(state.doesSideBlockRendering(world,pos,face));
            row.put("blocksFaces",blocked);result.add(row);
        }
        return result;
    }
}
