package dev.orthlib.client.mesh;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.LightFloor;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import java.nio.IntBuffer;
import java.util.List;
import java.util.Map;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BlockModelRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.client.model.pipeline.ForgeBlockModelRenderer;
import net.minecraftforge.common.ForgeModContainer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * A floored quad beside an unfloored one, drawn through the game's own block renderer in a
 * world lit to known levels. The unfloored neighbour shows the light the game computes; the
 * floored quad must show, per channel, the larger of that and its floor.
 */
class DarkSceneTest {
    private static final Bounds3 UNIT = new Bounds3(new Point3(0, 0, 0), new Point3(1, 1, 1));
    private static final String SPRITE = "orthlib:test";
    private static final BlockPos ORIGIN = BlockPos.ORIGIN;

    @BeforeAll static void bootstrap() {
        net.minecraft.init.Bootstrap.register();
    }

    @Test void inTheDarkTheFlooredQuadIsBrightAndItsNeighbourIsNot() {
        assertTrue(ForgeModContainer.forgeLightPipelineEnabled, "Forge's light pipeline is on by default");
        for (boolean smooth : new boolean[] {true, false}) {
            int[][] lightmaps = draw(new ForgeBlockModelRenderer(new BlockColors()), new LitView(0, 0), smooth, LightFloor.full());
            for (int vertex = 0; vertex < 4; vertex++) {
                assertEquals(0x00F000F0, lightmaps[0][vertex], "floored, smooth=" + smooth);
                assertEquals(0, lightmaps[1][vertex], "unfloored, smooth=" + smooth);
            }
        }
    }

    @Test void theLighterKeepsTheLargerOfFloorAndWorld() {
        LightFloor floor = LightFloor.of(12, 2);
        for (boolean smooth : new boolean[] {true, false}) {
            int[][] lightmaps = draw(new ForgeBlockModelRenderer(new BlockColors()), new LitView(7, 9), smooth, floor);
            for (int vertex = 0; vertex < 4; vertex++) {
                int world = lightmaps[1][vertex];
                assertNotEquals(0, world & 0xFFFF, "the world's block light reaches the neighbour");
                assertNotEquals(0, world >>> 16, "the world's sky light reaches the neighbour");
                int block = Math.max(floor.block() << 4, world & 0xFFFF);
                int sky = Math.max(floor.sky() << 4, world >>> 16);
                assertEquals(12 << 4, block, "the floor is above the world's block light");
                assertEquals(world >>> 16, sky, "the world's sky light is above the floor");
                assertEquals(block | sky << 16, lightmaps[0][vertex], "smooth=" + smooth);
            }
        }
    }

    @Test void thePlainRendererOverwritesTheFloorWithoutCorruption() {
        for (boolean smooth : new boolean[] {true, false}) {
            Drawn drawn = drawWords(new BlockModelRenderer(new BlockColors()), new LitView(0, 0), smooth, LightFloor.full());
            assertEquals(8, drawn.vertices);
            for (int quad = 0; quad < 2; quad++) {
                for (int vertex = 0; vertex < 4; vertex++) {
                    int at = (quad * 4 + vertex) * 7;
                    int[] baked = drawn.baked.get(quad).getVertexData();
                    for (int word : new int[] {0, 1, 2, 4, 5}) {
                        assertEquals(baked[vertex * 7 + word], drawn.words[at + word], "quad " + quad + " word " + word);
                    }
                    assertEquals(0, drawn.words[at + 6], "the plain renderer writes the world's light, smooth=" + smooth);
                }
            }
        }
    }

    private record Drawn(int[] words, int vertices, List<BakedQuad> baked) { }

    private static int[][] draw(BlockModelRenderer renderer, IBlockAccess view, boolean smooth, LightFloor floor) {
        Drawn drawn = drawWords(renderer, view, smooth, floor);
        assertEquals(8, drawn.vertices);
        int[][] lightmaps = new int[2][4];
        for (int quad = 0; quad < 2; quad++) {
            for (int vertex = 0; vertex < 4; vertex++) lightmaps[quad][vertex] = drawn.words[(quad * 4 + vertex) * 7 + 6];
        }
        return lightmaps;
    }

    /** Two quads on the top face: the first floored, the second not. */
    private static Drawn drawWords(BlockModelRenderer renderer, IBlockAccess view, boolean smooth, LightFloor floor) {
        List<MeshMaterial> materials = List.of(new MeshMaterial(SPRITE, -1, -1, true, floor), new MeshMaterial(SPRITE, -1, -1, true));
        Bounds3 west = new Bounds3(new Point3(0, 0, 0), new Point3(0.5, 1, 1));
        Bounds3 east = new Bounds3(new Point3(0.5, 0, 0), new Point3(1, 1, 1));
        List<MeshQuad> quads = List.of(MeshQuad.cuboidFace(west, BoxFace.MAX_Y, 0, false), MeshQuad.cuboidFace(east, BoxFace.MAX_Y, 1, false));
        Object atlas = new Object();
        MeshPlan plan = MeshPlan.bake(MeshDefinition.of(quads, materials), atlas, Map.of(SPRITE, new LightFloorBakeTest.Sprite()), () -> { });
        MeshCapture.Identity identity = new MeshCapture.Identity(new Object(), view, atlas);
        MeshCapture capture = new MeshCapture(identity, () -> { }, () -> identity);
        BufferBuilder buffer = new BufferBuilder(256);
        buffer.begin(7, DefaultVertexFormats.BLOCK);
        IBlockState state = Blocks.STONE.getDefaultState();
        MeshEmission emission = plan.emit(capture, renderer, view, state, ORIGIN, buffer, smooth, false, 0);
        int vertices = assertInstanceOf(MeshEmission.Written.class, emission).vertices();
        IntBuffer ints = buffer.getByteBuffer().asIntBuffer();
        int[] words = new int[vertices * 7];
        ints.get(words);
        return new Drawn(words, vertices, plan.borrowModel(atlas).getQuads(null, null, 0));
    }

    /** Air everywhere, lit to one block level and one sky level. */
    private record LitView(int block, int sky) implements IBlockAccess {
        @Override public TileEntity getTileEntity(BlockPos pos) { return null; }
        @Override public int getCombinedLight(BlockPos pos, int lightValue) {
            return sky << 20 | Math.max(block, lightValue) << 4;
        }
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override public boolean isAirBlock(BlockPos pos) { return true; }
        @Override public Biome getBiome(BlockPos pos) { return Biomes.PLAINS; }
        @Override public int getStrongPower(BlockPos pos, EnumFacing direction) { return 0; }
        @Override public WorldType getWorldType() { return WorldType.DEFAULT; }
        @Override public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean fallback) { return false; }
    }
}
