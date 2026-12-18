package dev.orthlib.verification.coverage.surfaces.coverextra;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.surfaces.SurfaceCapture;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Independently authored, verification-only composition policies from CoverBase
 * and CoverDigitalInterface occurrence research. No GTCEu classes are imported,
 * no source is transplanted, and no donor API compatibility is asserted.
 */
public final class CoverCompositionChecks {
    private static final int SIZE = 64;
    private static final int COLUMNS = 8;
    private static final double THICKNESS = .125;
    private static final String PLATE = "orthlib:verification/composition-plate";
    private static final String DIGITAL = "orthlib:verification/composition-digital";
    private static final String GLASS = "orthlib:verification/composition-glass";
    private static final int PLATE_COLOR = 0xff7ca9d3;
    private static final EnumFacing[] SPINS = {EnumFacing.NORTH, EnumFacing.WEST, EnumFacing.EAST, EnumFacing.SOUTH};
    private enum Mode { PROXY, FLUID, ITEM, ENERGY, MACHINE_ON, MACHINE_OFF }

    private CoverCompositionChecks() { }

    public static void run(CoverageContext context) throws Exception {
        context.requireOwner();
        var atlas = context.minecraft.getTextureMapBlocks();
        Map<String, TextureAtlasSprite> sprites = Map.of(PLATE, atlas.getAtlasSprite("minecraft:blocks/iron_block"),
                DIGITAL, atlas.getAtlasSprite("minecraft:blocks/stone"), GLASS, atlas.getAtlasSprite("minecraft:blocks/glass"));
        List<Map<String, Object>> adjacency = new ArrayList<>();
        List<Map<String, Object>> digital = new ArrayList<>();
        boolean inventory = true, packed = true, emitted = true, restored = true, glassOffset = true, glassPixels = true;
        for (EnumFacing attached : EnumFacing.VALUES) {
            BufferedImage adjacencySheet = new BufferedImage(SIZE * COLUMNS, SIZE * COLUMNS, BufferedImage.TYPE_INT_ARGB);
            String adjacencyImage = "cover_composition_adjacency_" + lower(attached);
            try {
                for (int mask = 0; mask < 64; mask++) {
                    List<MeshQuad> quads = new ArrayList<>();
                    List<String> sourceFaces = new ArrayList<>();
                    int expected = 2;
                    for (EnumFacing face : EnumFacing.VALUES) {
                        boolean axial = face.getAxis() == attached.getAxis();
                        boolean neighbor = (mask & (1 << face.getIndex())) != 0;
                        if (!axial && !neighbor) expected++;
                        if (axial || !neighbor) {
                            quads.add(MeshQuad.cuboidFace(plate(attached), face(face), 0, true));
                            sourceFaces.add(face.name());
                        }
                    }
                    MeshDefinition mesh = MeshDefinition.of(quads, List.of(new MeshMaterial(PLATE, PLATE_COLOR, -1, true)));
                    Map<String, Object> row = capture(context, mesh, sprites, attached, adjacencySheet, mask);
                    row.put("attachment", attached.name());
                    row.put("adjacent_cover_mask", mask);
                    row.put("thickness", THICKNESS);
                    row.put("source_faces", sourceFaces);
                    row.put("expected_quads", expected);
                    row.put("argb", PLATE_COLOR);
                    row.put("sheet", adjacencyImage);
                    row.put("requested_layer", BlockRenderLayer.CUTOUT_MIPPED.name());
                    inventory &= quads.size() == expected && sourceFaces.contains(attached.name())
                            && sourceFaces.contains(attached.getOpposite().name());
                    packed &= (boolean) row.get("packing_matches_definition");
                    emitted &= (int) row.get("vertices") == expected * 4 && (int) row.get("foreground") > 100;
                    restored &= (boolean) row.get("restored");
                    adjacency.add(row);
                }
                context.saveImage(adjacencyImage, adjacencySheet);
            } finally { adjacencySheet.flush(); }

            BufferedImage digitalSheet = new BufferedImage(SIZE * COLUMNS, SIZE * 3, BufferedImage.TYPE_INT_ARGB);
            BufferedImage baseControlSheet = new BufferedImage(SIZE * 4, SIZE, BufferedImage.TYPE_INT_ARGB);
            String digitalImage = "cover_composition_digital_" + lower(attached);
            String baseControlImage = "cover_composition_fluid_base_" + lower(attached);
            try {
                int tile = 0;
                int baseControlTile = 0;
                for (EnumFacing spin : SPINS) for (Mode mode : Mode.values()) {
                    Affine3 base = digitalTransform(attached, spin, .001);
                    Affine3 glass = digitalTransform(attached, spin, .0025);
                    List<MeshQuad> quads = new ArrayList<>();
                    MeshQuad face = MeshQuad.cuboidFace(plate(attached), face(attached), 0, true);
                    quads.add(face.transformed(base));
                    if (mode == Mode.FLUID) {
                        quads.add(MeshQuad.cuboidFace(plate(attached), face(attached), 1, true).transformed(glass));
                    }
                    List<MeshMaterial> materials = mode == Mode.FLUID
                            ? List.of(new MeshMaterial(DIGITAL, color(mode), -1, true), new MeshMaterial(GLASS, 0xffaaddee, -1, true))
                            : List.of(new MeshMaterial(DIGITAL, color(mode), -1, true));
                    MeshDefinition mesh = MeshDefinition.of(quads, materials);
                    Map<String, Object> row = capture(context, mesh, sprites, attached, digitalSheet, tile++);
                    row.put("attachment", attached.name());
                    row.put("spin", spin.name());
                    row.put("mode", mode.name());
                    row.put("base_transform", base.coefficients());
                    row.put("glass_transform", mode == Mode.FLUID ? glass.coefficients() : null);
                    row.put("incoming_front_offset", .001);
                    row.put("glass_additional_local_offset", mode == Mode.FLUID ? .0015 : 0);
                    row.put("rotation_appended_to_source_ops", mode != Mode.PROXY);
                    row.put("source_rotation_applied_to_translation", attached.getAxis() == EnumFacing.Axis.Y);
                    row.put("expected_quads", mode == Mode.FLUID ? 2 : 1);
                    row.put("base_argb", color(mode));
                    row.put("glass_argb", mode == Mode.FLUID ? 0xffaaddee : null);
                    row.put("requested_layer", BlockRenderLayer.CUTOUT_MIPPED.name());
                    row.put("sheet", digitalImage);
                    if (mode == Mode.FLUID) {
                        MeshDefinition baseOnly = MeshDefinition.of(List.of(quads.getFirst()), List.of(materials.getFirst()));
                        Map<String, Object> control = capture(context, baseOnly, sprites, attached, baseControlSheet, baseControlTile);
                        row.put("base_only_sheet", baseControlImage);
                        row.put("base_only_tile", baseControlTile++);
                        row.put("base_only_pixel_sha256", control.get("pixel_sha256"));
                        row.put("base_only_foreground", control.get("foreground"));
                        row.put("base_only_vertices", control.get("vertices"));
                        row.put("base_only_restored", control.get("restored"));
                        emitted &= (int) control.get("vertices") == 4 && (int) control.get("foreground") > 100;
                        restored &= (boolean) control.get("restored");
                        glassPixels &= !control.get("pixel_sha256").equals(row.get("pixel_sha256"));
                        double[] delta = {quads.get(1).vertices().getFirst().position().x()-quads.getFirst().vertices().getFirst().position().x(),
                                quads.get(1).vertices().getFirst().position().y()-quads.getFirst().vertices().getFirst().position().y(),
                                quads.get(1).vertices().getFirst().position().z()-quads.getFirst().vertices().getFirst().position().z()};
                        row.put("actual_glass_displacement", delta);
                        glassOffset &= Math.abs(delta[0]-.0015*attached.getXOffset()) < 1e-12
                                && Math.abs(delta[1]-.0015*attached.getYOffset()) < 1e-12
                                && Math.abs(delta[2]-.0015*attached.getZOffset()) < 1e-12;
                    }
                    packed &= (boolean) row.get("packing_matches_definition");
                    emitted &= (int) row.get("vertices") == quads.size()*4 && (int) row.get("foreground") > 100;
                    restored &= (boolean) row.get("restored");
                    digital.add(row);
                }
                context.saveImage(digitalImage, digitalSheet);
                context.saveImage(baseControlImage, baseControlSheet);
            } finally { digitalSheet.flush(); baseControlSheet.flush(); }
        }
        context.check("cover_composition_adjacency_inventory", inventory && adjacency.size() == 384,
                "Six attachment faces x64 adjacency masks; attachment-axis pair always retained; only covered lateral faces suppressed");
        context.check("cover_composition_digital_inventory", digital.size() == 144,
                "Six attachment faces x4 spins x6 mode/sprite selections; FLUID has separate glass; horizontal attachments ignore spin");
        context.check("cover_composition_native_packing", packed, "All composition quads pass MeshPlan packing with exact material color and native face");
        context.check("cover_composition_native_emission", emitted, "Every composition case reaches native BLOCK emission and a named 64px framebuffer tile");
        context.check("cover_composition_fluid_glass_offset", glassOffset, "Separate glass face has 0.0015 outward displacement after spin; total front displacement 0.0025");
        context.check("cover_composition_fluid_glass_pixels", glassPixels, "Each FLUID composition differs from its paired native base-only control image");
        context.check("cover_composition_layer_state_restored", restored, "CUTOUT_MIPPED owner layer and native capture GL/resources restored after every case");
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("schema", 1);
        report.put("tile_size", SIZE);
        report.put("columns", COLUMNS);
        report.put("fluid_base_columns", 4);
        report.put("background_argb", SurfaceCapture.BACKGROUND);
        report.put("adjacency_rows", adjacency);
        report.put("digital_rows", digital);
        report.put("sprites", Map.of(PLATE, sprite(sprites.get(PLATE)), DIGITAL, sprite(sprites.get(DIGITAL)), GLASS, sprite(sprites.get(GLASS))));
        report.put("digital_operation_policy", "single_matrix_last_transformation_operation_wins");
        report.put("ccl_reference", Map.of("artifact", "codechickenlib-3.2.3.358-dev.jar",
                "sha256", "b7106bc0e4b2fd97c690087b2b049f614ba5b93b630c27059bc26a8f99a69682",
                "evidence", "Shared Transformation.operationID; CCRenderPipeline.rebuild retains last successful operation; Textures.renderFace appends TransformationList after supplied Rotation"));
        report.put("behavior_references", Map.of(
                "CoverBase.java:73-77", "33826b2c025a4c8e456fb16e520c09fcc1fb0fd9261a9fcf0dfba82e40a6f744",
                "CoverDigitalInterface.java:981-1017", "61fc7e81bd41ae0f5dad8f6ac92a38863429782dfd9648181fd7f3acd366ad48"));
        report.put("limits", List.of("Verification-only consumer policies; no donor API compatibility",
                "Vanilla iron, stone and glass are fixture resources; donor artwork is not reproduced",
                "Glass uses CUTOUT_MIPPED and is not a translucency claim", "Optional emissive route is not exercised",
                "Direct native renderer on actual WorldClient; no native chunk request ownership is inferred"));
        context.data("cover_composition_native", report);
    }

    private static Map<String, Object> capture(CoverageContext context, MeshDefinition definition,
                                                Map<String, TextureAtlasSprite> sprites, EnumFacing view,
                                                BufferedImage sheet, int tile) throws Exception {
        Object atlas = context.minecraft.getTextureMapBlocks();
        MeshPlan plan = MeshPlan.bake(definition, atlas, sprites, context::requireOwner);
        BlockRenderLayer previous = MinecraftForgeClient.getRenderLayer();
        Map<String, Object> row = new LinkedHashMap<>();
        boolean restored = false;
        try {
            ForgeHooksClient.setRenderLayer(BlockRenderLayer.CUTOUT_MIPPED);
            var model = plan.borrowModel(atlas);
            List<BakedQuad> nativeQuads = model.getQuads(Blocks.STONE.getDefaultState(), null, 19);
            List<Map<String, Object>> packed = new ArrayList<>();
            boolean matches = nativeQuads.size() == definition.quadCount();
            for (int i=0;i<nativeQuads.size();i++) {
                BakedQuad nativeQuad = nativeQuads.get(i);
                MeshQuad source = definition.quads().get(i);
                MeshMaterial material = definition.materials().get(source.material());
                int argb = material.argb();
                int rgba = (argb & 0xff00ff00) | ((argb>>>16)&255) | ((argb&255)<<16);
                matches &= nativeQuad.getVertexData().length == 28 && nativeQuad.getTintIndex() == -1
                        && face(nativeQuad.getFace()) == source.lightFace()
                        && nativeQuad.shouldApplyDiffuseLighting();
                double[][] xyz = new double[4][3], uv = new double[4][2];
                for(int v=0;v<4;v++) {
                    var point=source.vertices().get(v);
                    xyz[v]=new double[]{point.position().x(),point.position().y(),point.position().z()};
                    uv[v]=new double[]{point.u(),point.v()};
                    matches &= nativeQuad.getVertexData()[v*7+3] == rgba;
                    for(int axis=0;axis<3;axis++) matches &= Math.abs(Float.intBitsToFloat(nativeQuad.getVertexData()[v*7+axis])-xyz[v][axis]) < 1e-6;
                }
                packed.add(Map.of("face",nativeQuad.getFace().name(),"words",nativeQuad.getVertexData().clone(),
                        "source_xyz",xyz,"source_uv",uv,"argb",argb,"sprite",material.spriteId(),"material",source.material(),
                        "tint",nativeQuad.getTintIndex(),"diffuse",nativeQuad.shouldApplyDiffuseLighting()));
            }
            var output = SurfaceCapture.model(context, model, Blocks.STONE.getDefaultState(), context.origin.up(5), view, SIZE);
            try {
                SurfaceCapture.tile(sheet,output.image(),tile,COLUMNS);
                row.put("native_quads",packed);
                row.put("native_emitted_words",output.packed());
                row.put("vertices",output.vertices());
                row.put("foreground",output.foreground());
                row.put("pixel_sha256",SurfaceCapture.pixelHash(output.image()));
                row.put("tile",tile);
                row.put("view",view.name());
                row.put("packing_matches_definition",matches);
                restored=output.restored();
            } finally { output.image().flush(); }
        } finally {
            ForgeHooksClient.setRenderLayer(previous);
            restored &= MinecraftForgeClient.getRenderLayer() == previous;
            plan.close();
        }
        row.put("restored",restored);
        return row;
    }

    private static Affine3 digitalTransform(EnumFacing attached, EnumFacing spin, double outward) {
        double ox=attached.getXOffset()*outward, oy=attached.getYOffset()*outward, oz=attached.getZOffset()*outward;
        if(attached.getAxis()!=EnumFacing.Axis.Y || spin==EnumFacing.NORTH) return Affine3.translation(ox,oy,oz);
        return switch(spin) {
            case WEST -> Affine3.of(0,0,1,ox, 0,1,0,oy, -1,0,0,1+oz);
            case EAST -> Affine3.of(0,0,-1,1+ox, 0,1,0,oy, 1,0,0,oz);
            case SOUTH -> Affine3.of(-1,0,0,1+ox, 0,1,0,oy, 0,0,-1,1+oz);
            default -> throw new IllegalArgumentException("Horizontal spin required");
        };
    }

    private static Bounds3 plate(EnumFacing side) {
        return switch(side) {
            case DOWN -> Bounds3.of(0,0,0,1,THICKNESS,1);
            case UP -> Bounds3.of(0,1-THICKNESS,0,1,1,1);
            case NORTH -> Bounds3.of(0,0,0,1,1,THICKNESS);
            case SOUTH -> Bounds3.of(0,0,1-THICKNESS,1,1,1);
            case WEST -> Bounds3.of(0,0,0,THICKNESS,1,1);
            case EAST -> Bounds3.of(1-THICKNESS,0,0,1,1,1);
        };
    }

    private static BoxFace face(EnumFacing facing) {
        return switch(facing) {
            case DOWN -> BoxFace.MIN_Y; case UP -> BoxFace.MAX_Y;
            case NORTH -> BoxFace.MIN_Z; case SOUTH -> BoxFace.MAX_Z;
            case WEST -> BoxFace.MIN_X; case EAST -> BoxFace.MAX_X;
        };
    }
    private static int color(Mode mode) {
        return switch(mode) {
            case PROXY -> 0xff9a7ac4; case FLUID -> 0xff3e8bc0; case ITEM -> 0xff86aa65;
            case ENERGY -> 0xffe7bc4b; case MACHINE_ON -> 0xff64bc9b; case MACHINE_OFF -> 0xff8c7b70;
        };
    }
    private static String lower(EnumFacing side) { return side.name().toLowerCase(Locale.ROOT); }
    private static Map<String,Object> sprite(TextureAtlasSprite sprite) {
        return Map.of("name",sprite.getIconName(),"min_u",sprite.getMinU(),"max_u",sprite.getMaxU(),"min_v",sprite.getMinV(),"max_v",sprite.getMaxV());
    }
}
