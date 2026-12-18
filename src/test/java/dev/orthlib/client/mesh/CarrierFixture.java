package dev.orthlib.client.mesh;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.LightFloor;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshPart;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.PartLayer;
import dev.orthlib.api.mesh.PartSelection;
import dev.orthlib.api.mesh.PartSelector;
import dev.orthlib.api.render.GameLayer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.common.property.ExtendedBlockState;
import net.minecraftforge.common.property.IExtendedBlockState;
import net.minecraftforge.common.property.IUnlistedProperty;

/**
 * A carrier block whose extended state holds an integer key, three parts and a selector by key: key 0 draws the body,
 * key 1 the body and a cutout overlay, key 2 those and a floored emissive face; no key draws the body.
 */
final class CarrierFixture {
    static final String SPRITE = "orthlib:test";
    static final BlockPos ORIGIN = new BlockPos(0, 64, 0);

    static final IUnlistedProperty<Integer> KEY = new IUnlistedProperty<>() {
        @Override public String getName() { return "key"; }
        @Override public boolean isValid(Integer value) { return value != null; }
        @Override public Class<Integer> getType() { return Integer.class; }
        @Override public String valueToString(Integer value) { return value.toString(); }
    };

    static final PartSelection BODY = PartSelection.of(0);
    static final PartSelection[] BY_KEY = {BODY, PartSelection.of(0, 1), PartSelection.of(0, 1, 2)};
    static final PartSelector<Integer> SELECTOR = key -> key == null ? BODY : BY_KEY[key];

    /** Parts: 0 the body in SOLID (five general faces, the top culled to UP), 1 an overlay in CUTOUT, 2 a floored face in SOLID. */
    static List<MeshPart> parts() {
        Bounds3 unit = new Bounds3(new Point3(0, 0, 0), new Point3(1, 1, 1));
        List<MeshMaterial> plain = List.of(new MeshMaterial(SPRITE, -1, -1, true));
        List<MeshQuad> body = new ArrayList<>();
        for (BoxFace face : BoxFace.values()) {
            MeshQuad quad = MeshQuad.cuboidFace(unit, face, 0, false);
            body.add(face == BoxFace.MAX_Y ? MeshQuad.of(quad.vertices(), 0, Optional.of(BoxFace.MAX_Y)) : quad);
        }
        Bounds3 plate = new Bounds3(new Point3(0, 0, -0.001), new Point3(1, 1, 0));
        MeshQuad overlay = MeshQuad.cuboidFace(plate, BoxFace.MIN_Z, 0, false);
        List<MeshMaterial> floored = List.of(new MeshMaterial(SPRITE, -1, -1, true, LightFloor.full()));
        MeshQuad glow = MeshQuad.cuboidFace(new Bounds3(new Point3(0.25, 0.25, -0.002), new Point3(0.75, 0.75, 0)),
                BoxFace.MIN_Z, 0, false);
        return List.of(
                new MeshPart(MeshDefinition.of(body, plain), PartLayer.game(GameLayer.SOLID)),
                new MeshPart(MeshDefinition.of(List.of(overlay), plain), PartLayer.game(GameLayer.CUTOUT)),
                new MeshPart(MeshDefinition.of(List.of(glow), floored), PartLayer.game(GameLayer.SOLID)));
    }

    static Map<String, TextureAtlasSprite> sprites() {
        return Map.of(SPRITE, new LightFloorBakeTest.Sprite());
    }

    /** A block of render type MODEL whose extended state carries the key the view holds for its position. */
    static final class Carrier extends Block {
        Carrier() { super(Material.ROCK); }

        @Override protected BlockStateContainer createBlockState() {
            return new ExtendedBlockState(this, new IProperty<?>[0], new IUnlistedProperty<?>[] {KEY});
        }

        @Override public IBlockState getExtendedState(IBlockState state, IBlockAccess world, BlockPos pos) {
            Integer key = world instanceof View view ? view.key : null;
            return key == null ? state : ((IExtendedBlockState) state).withProperty(KEY, key);
        }
    }

    /** The carrier at the origin, air elsewhere, lit to full sky light; the carrier's key is fixed per view. */
    record View(IBlockState carrier, Integer key) implements IBlockAccess {
        @Override public TileEntity getTileEntity(BlockPos pos) { return null; }
        @Override public int getCombinedLight(BlockPos pos, int lightValue) { return 15 << 20 | lightValue << 4; }
        @Override public IBlockState getBlockState(BlockPos pos) {
            return pos.equals(ORIGIN) ? carrier : Blocks.AIR.getDefaultState();
        }
        @Override public boolean isAirBlock(BlockPos pos) { return !pos.equals(ORIGIN); }
        @Override public Biome getBiome(BlockPos pos) { return Biomes.PLAINS; }
        @Override public int getStrongPower(BlockPos pos, EnumFacing direction) { return 0; }
        @Override public WorldType getWorldType() { return WorldType.DEFAULT; }
        @Override public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean fallback) { return pos.equals(ORIGIN); }
    }

    private CarrierFixture() {}
}
