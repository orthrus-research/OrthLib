package dev.orthlib.verification.coverage.geometry;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.r3.ColorCases;
import dev.orthlib.verification.r3.GeometryCases;
import dev.orthlib.verification.r3.PipeCases;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Independent native packing observations; expected geometry comes from the frozen input oracles. */
public final class NativeAttributeOracles {
    private static final double POSITION_TOLERANCE = 2e-6;
    private static final double UV_TOLERANCE = 2e-6;
    private NativeAttributeOracles() { }

    public static void run(CoverageContext context, Object atlas) throws Exception {
        context.requireOwner();
        TextureAtlasSprite sprite = context.minecraft.getTextureMapBlocks().getAtlasSprite("minecraft:blocks/stone");
        List<Map<String, Object>> geometry = new ArrayList<>();
        for (GeometryCases.Sample sample : GeometryCases.samples()) {
            try (MeshPlan plan = bake(context, sample.definition(), atlas, sprite)) {
                List<BakedQuad> quads = all(plan.borrowModel(atlas));
                require(quads.size() == 1, sample.id() + ": quad count");
                BakedQuad quad = quads.getFirst();
                require(quad.getFace() == nativeFace(sample.expectedLightFace()), sample.id() + ": light face");
                verifyVertices(quad, sample.expectedVertices(), sprite, sample.id());
                verifyNormal(quad, sample.expectedNormal(), sample.id());
                geometry.add(Map.of("id", sample.id(), "quads", 1, "vertices", 4,
                    "nativeFace", quad.getFace().name(), "sha256", hash(quads), "nativeQuads", packed(quads)));
            }
        }
        context.check("native_geometry", geometry.size() == 12,
            "All frozen nonunit and reflected/nonuniform samples have native positions, UVs, outward normals and light faces");

        List<Map<String, Object>> colors = new ArrayList<>();
        for (ColorCases.Sample sample : ColorCases.samples()) {
            MeshDefinition description = MeshDefinition.of(List.of(MeshQuad.cuboidFace(
                Bounds3.of(0, 0, 0, 1, 1, 1), BoxFace.MAX_Z, 0, false)), List.of(sample.material()));
            try (MeshPlan plan = bake(context, description, atlas, sprite)) {
                BakedQuad quad = all(plan.borrowModel(atlas)).getFirst();
                int[] words = quad.getVertexData();
                require(quad.getTintIndex() == sample.material().tintIndex()
                    && quad.shouldApplyDiffuseLighting() == sample.material().diffuse(), sample.id() + ": material metadata");
                for (int vertex = 0; vertex < 4; vertex++) {
                    int word = words[vertex * 7 + 3];
                    byte[] rgba = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(word).array();
                    require(ColorCases.matchesNativeColor(sample, rgba), sample.id() + ": RGBA bytes");
                    require(word == sample.expectedLittleEndianWord(), sample.id() + ": little-endian word");
                }
                colors.add(Map.of("id", sample.id(), "red", sample.red(), "green", sample.green(), "blue", sample.blue(),
                    "alpha", sample.alpha(), "observedWord", words[3], "tint", quad.getTintIndex(),
                    "diffuse", quad.shouldApplyDiffuseLighting(), "nativeColorWords", List.of(words[3], words[10], words[17], words[24])));
            }
        }
        context.check("native_color_bytes", colors.size() == 1296 && ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN,
            "All channel tuples preserve RGBA bytes separately from logical ARGB and little-endian ABGR words");

        List<Map<String, Object>> pipes = new ArrayList<>();
        List<Map<String, Object>> pipePart = new ArrayList<>();
        int part = 0;
        int aggregatePipeQuads = 0;
        for (PipeCases.PipeInput input : PipeCases.inputs()) {
            PipeCases.PipeFixture fixture = PipeCases.fixture(input);
            PipeCases.ExpectedCounts expected = PipeCases.expectedCounts(input);
            try (MeshPlan plan = bake(context, fixture.definition(), atlas, sprite)) {
                List<BakedQuad> quads = all(plan.borrowModel(atlas));
                require(quads.size() == expected.quads(), input.id() + ": native pipe quad count");
                for (int index = 0; index < quads.size(); index++) {
                    var tag = fixture.surfaces().get(index);
                    PipeCases.ExpectedRectangle rectangle = PipeCases.expectedRectangle(input, tag);
                    verifyRectangle(quads.get(index), rectangle, input.id() + ':' + index);
                    require(quads.get(index).getFace() == nativeFace(tag.face().face()), input.id() + ": pipe face");
                    int expectedArgb = fixture.definition().materials().get(tag.role().ordinal()).argb();
                    int expectedWord = Integer.reverseBytes(Integer.rotateLeft(expectedArgb, 8));
                    require(quads.get(index).getVertexData()[3] == expectedWord, input.id() + ": open/side material order");
                }
                aggregatePipeQuads += quads.size();
                var row = new LinkedHashMap<String, Object>();
                row.put("id", input.id());
                row.put("thicknessBits", Float.floatToRawIntBits(input.thickness()));
                row.put("connected", input.connected()); row.put("smaller", input.smaller()); row.put("covered", input.covered());
                row.put("quads", quads.size()); row.put("openFaces", expected.openFaces()); row.put("sideFaces", expected.sideFaces());
                row.put("omittedZeroAreaFaces", fixture.omittedZeroAreaFaces()); row.put("sha256", hash(quads));
                pipes.add(row);
                pipePart.add(Map.of("id", input.id(), "nativeQuads", packed(quads)));
                if (pipePart.size() == 320) {
                    context.data("pipe_part" + part++, Map.of("schema", 1, "cases", pipePart));
                    pipePart = new ArrayList<>();
                }
            }
        }
        context.check("native_pipe_matrix", pipes.size() == 1280 && aggregatePipeQuads == 21120,
            "Every frozen pipe mask/width and terminal flag case passes native bounds, normal, face and material checks");

        List<Map<String, Object>> frames = new ArrayList<>();
        for (int mask : PipeCases.frameInputs()) {
            var definition = PipeCases.frameDefinition(mask);
            int count = 0;
            String digest = "empty";
            List<Map<String, Object>> packed = List.of();
            if (definition.isPresent()) try (MeshPlan plan = bake(context, definition.get(), atlas, sprite)) {
                List<BakedQuad> quads = all(plan.borrowModel(atlas));
                count = quads.size();
                int seen = 0;
                for (BakedQuad quad : quads) {
                    int bit = 1 << quad.getFace().getIndex();
                    require((mask & bit) == 0 && (seen & bit) == 0, "frame cover mask");
                    seen |= bit;
                    Point3 normal = direction(quad.getFace());
                    double[] min = {.001, .001, .001}, max = {.999, .999, .999};
                    int axis = axis(quad.getFace());
                    min[axis] = max[axis] = sign(quad.getFace()) < 0 ? .001 : .999;
                    verifyRectangle(quad, new PipeCases.ExpectedRectangle(point(min), point(max), normal, .998 * .998), "frame " + mask);
                }
                require(seen == (63 ^ mask), "frame complete face set");
                digest = hash(quads);
                packed = packed(quads);
            }
            require(count == 6 - Integer.bitCount(mask), "frame native count");
            frames.add(Map.of("covered", mask, "quads", count, "sha256", digest, "nativeQuads", packed));
        }
        context.check("native_frame_matrix", frames.size() == 64, "All frame cover masks retain only uncovered inset native faces");

        List<Map<String, Object>> masks = maskOracles(context, atlas, sprite);
        List<Map<String, Object>> borders = new ArrayList<>();
        for (PipeCases.BorderCase input : PipeCases.borderCases()) {
            int observed = PipeCases.restrictorBorders(input.face(), input.connected(), input.blocked());
            int disconnected = PipeCases.restrictorBorders(input.face(), 0, input.blocked());
            require(observed == input.desiredBorders() && disconnected == 0, input.id() + ": border table");
            List<Map<String, Object>> nativeQuads = List.of();
            var borderDefinition = BorderMeshes.definition(nativeFace(input.face().face()), observed);
            if (borderDefinition.isPresent()) try (MeshPlan plan = bake(context, borderDefinition.get(), atlas, sprite)) {
                List<BakedQuad> quads = all(plan.borrowModel(atlas));
                require(quads.size() == Integer.bitCount(observed), input.id() + ": border native count");
                for (BakedQuad quad : quads) {
                    require(quad.getFace() == nativeFace(input.face().face()), input.id() + ": border native direction");
                    verifyNormal(quad, direction(quad.getFace()), input.id());
                }
                nativeQuads = packed(quads);
            }
            borders.add(Map.of("id", input.id(), "face", input.face().ordinal(), "connected", input.connected(),
                "blocked", input.blocked(), "desired", input.desiredBorders(), "observed", observed, "disconnected", disconnected,
                "nativeQuads", nativeQuads));
        }
        context.check("border_inputs", borders.size() == 96, "All96 oriented border cases bake native strips; blocked disconnected faces emit none");
        var inputData = new LinkedHashMap<String, Object>();
        inputData.put("schema", 1); inputData.put("geometry", geometry); inputData.put("colors", colors);
        inputData.put("pipes", pipes); inputData.put("frames", frames); inputData.put("masks", masks);
        inputData.put("borders", borders); inputData.put("positionTolerance", POSITION_TOLERANCE);
        inputData.put("uvTolerance", UV_TOLERANCE);
        inputData.put("spriteBounds", List.of(sprite.getMinU(), sprite.getMaxU(), sprite.getMinV(), sprite.getMaxV()));
        context.data("native_inputs", inputData);
        context.observed("geometryCases", geometry.size()); context.observed("nativeColorCases", colors.size());
        context.observed("nativePipeCases", pipes.size()); context.observed("nativePipeQuads", aggregatePipeQuads);
        context.observed("nativeFrameCases", frames.size()); context.observed("machineMaskCases", masks.size());
        context.observed("borderCases", borders.size()); context.observed("vertexByteOrder", ByteOrder.nativeOrder().toString());
    }

    private static List<Map<String, Object>> maskOracles(CoverageContext context, Object atlas, TextureAtlasSprite sprite) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (boolean inset : new boolean[] {false, true}) for (int mask = 0; mask < 64; mask++) {
            List<MeshQuad> faces = new ArrayList<>();
            Bounds3 bounds = inset ? Bounds3.of(.125, .25, .375, .875, .75, .625) : Bounds3.of(0, 0, 0, 1, 1, 1);
            for (EnumFacing face : EnumFacing.values()) if (inset || (mask & (1 << face.getIndex())) != 0) {
                MeshQuad quad = MeshQuad.cuboidFace(bounds, face(face), 0, true);
                faces.add(MeshQuad.of(quad.vertices(), 0, inset ? Optional.empty() : Optional.of(face(face))));
            }
            int emitted = 0;
            int generalCount = 0;
            List<Integer> bucketCounts = List.of(0, 0, 0, 0, 0, 0);
            List<Map<String, Object>> packed = List.of();
            if (!faces.isEmpty()) {
                MeshDefinition definition = MeshDefinition.of(faces, List.of(new MeshMaterial("minecraft:blocks/stone", -1, -1, true)));
                try (MeshPlan plan = bake(context, definition, atlas, sprite)) {
                    IBakedModel model = plan.borrowModel(atlas);
                    emitted = all(model).size();
                    generalCount = model.getQuads(null, null, 0).size();
                    var counts = new ArrayList<Integer>();
                    for (EnumFacing direction : EnumFacing.values()) counts.add(model.getQuads(null, direction, 0).size());
                    bucketCounts = List.copyOf(counts); packed = packed(all(model));
                    if (inset) require(model.getQuads(null, null, 0).size() == 6, "Inset faces must remain general");
                    else for (EnumFacing face : EnumFacing.values()) require(model.getQuads(null, face, 0).size()
                        == ((mask & (1 << face.getIndex())) == 0 ? 0 : 1), "Boundary cull bucket");
                }
            }
            require(emitted == (inset ? 6 : Integer.bitCount(mask)), "Consumer side admission count");
            rows.add(Map.of("inset", inset, "mask", mask, "quads", emitted, "generalCount", generalCount,
                "faceBucketCounts", bucketCounts, "nativeQuads", packed));
        }
        context.check("machine_side_masks", rows.size() == 128, "All64 consumer side masks distinguish boundary cull buckets and inset general faces");
        return rows;
    }

    static MeshPlan bake(CoverageContext context, MeshDefinition definition, Object atlas, TextureAtlasSprite sprite) {
        Map<String, TextureAtlasSprite> sprites = new LinkedHashMap<>();
        definition.materials().forEach(material -> sprites.put(material.spriteId(), sprite));
        return MeshPlan.bake(definition, atlas, sprites, context::requireOwner);
    }

    static List<BakedQuad> all(IBakedModel model) {
        List<BakedQuad> result = new ArrayList<>(model.getQuads(null, null, 0));
        for (EnumFacing face : EnumFacing.values()) result.addAll(model.getQuads(null, face, 0));
        return result;
    }

    private static List<Map<String, Object>> packed(List<BakedQuad> quads) {
        return quads.stream().map(quad -> Map.<String, Object>of("face", quad.getFace().name(),
            "words", quad.getVertexData().clone())).toList();
    }

    private static void verifyVertices(BakedQuad quad, List<MeshVertex> expected, TextureAtlasSprite sprite, String id) {
        require(quad.getFormat().equals(DefaultVertexFormats.ITEM) && quad.getVertexData().length == 28, id + ": native ITEM format");
        boolean[] seen = new boolean[4];
        int[] words = quad.getVertexData();
        for (int vertex = 0; vertex < 4; vertex++) {
            Point3 point = position(words, vertex);
            int match = -1;
            for (int index = 0; index < expected.size(); index++) if (near(point, expected.get(index).position())) { match = index; break; }
            require(match >= 0 && !seen[match], id + ": position/unique corner");
            seen[match] = true;
            MeshVertex reference = expected.get(match);
            double u = sprite.getMinU() + (sprite.getMaxU() - sprite.getMinU()) * reference.u();
            double v = sprite.getMinV() + (sprite.getMaxV() - sprite.getMinV()) * reference.v();
            require(Math.abs(Float.intBitsToFloat(words[vertex * 7 + 4]) - u) <= UV_TOLERANCE
                && Math.abs(Float.intBitsToFloat(words[vertex * 7 + 5]) - v) <= UV_TOLERANCE, id + ": UV association");
        }
        Point3 a = position(words, 0), b = position(words, 1), c = position(words, 2);
        Point3 normal = unpackedNormal(words[6]);
        double cross = ((b.y()-a.y())*(c.z()-a.z())-(b.z()-a.z())*(c.y()-a.y()))*normal.x()
            + ((b.z()-a.z())*(c.x()-a.x())-(b.x()-a.x())*(c.z()-a.z()))*normal.y()
            + ((b.x()-a.x())*(c.y()-a.y())-(b.y()-a.y())*(c.x()-a.x()))*normal.z();
        require(cross > 0, id + ": outward native winding");
    }

    private static void verifyNormal(BakedQuad quad, Point3 expected, String id) {
        int[] words = quad.getVertexData();
        for (int vertex = 0; vertex < 4; vertex++) {
            Point3 normal = unpackedNormal(words[vertex * 7 + 6]);
            require(Math.abs(normal.x()-expected.x()) <= 1.0/127 + 1e-6
                && Math.abs(normal.y()-expected.y()) <= 1.0/127 + 1e-6
                && Math.abs(normal.z()-expected.z()) <= 1.0/127 + 1e-6, id + ": signed-byte normal");
        }
    }

    private static void verifyRectangle(BakedQuad quad, PipeCases.ExpectedRectangle expected, String id) {
        double[] minimum = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] maximum = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        int[] words = quad.getVertexData();
        for (int vertex=0; vertex<4; vertex++) {
            Point3 position = position(words, vertex);
            double[] components = {position.x(),position.y(),position.z()};
            for (int axis=0; axis<3; axis++) { minimum[axis]=Math.min(minimum[axis],components[axis]); maximum[axis]=Math.max(maximum[axis],components[axis]); }
        }
        require(near(point(minimum),expected.minimum()) && near(point(maximum),expected.maximum()), id + ": rectangle bounds");
        verifyNormal(quad, expected.normal(), id);
    }

    private static Point3 position(int[] words,int vertex) { return new Point3(Float.intBitsToFloat(words[vertex*7]),Float.intBitsToFloat(words[vertex*7+1]),Float.intBitsToFloat(words[vertex*7+2])); }
    private static Point3 unpackedNormal(int word) { return new Point3((byte)word/127.0,(byte)(word>>>8)/127.0,(byte)(word>>>16)/127.0); }
    private static boolean near(Point3 a,Point3 b) { return Math.abs(a.x()-b.x())<=POSITION_TOLERANCE && Math.abs(a.y()-b.y())<=POSITION_TOLERANCE && Math.abs(a.z()-b.z())<=POSITION_TOLERANCE; }
    private static Point3 point(double[] value) { return new Point3(value[0],value[1],value[2]); }
    static void require(boolean condition,String message) { if(!condition) throw new IllegalStateException(message); }
    static BoxFace face(EnumFacing facing) { return switch(facing) {case DOWN->BoxFace.MIN_Y;case UP->BoxFace.MAX_Y;case NORTH->BoxFace.MIN_Z;case SOUTH->BoxFace.MAX_Z;case WEST->BoxFace.MIN_X;case EAST->BoxFace.MAX_X;}; }
    static EnumFacing nativeFace(BoxFace face) { return switch(face) {case MIN_Y->EnumFacing.DOWN;case MAX_Y->EnumFacing.UP;case MIN_Z->EnumFacing.NORTH;case MAX_Z->EnumFacing.SOUTH;case MIN_X->EnumFacing.WEST;case MAX_X->EnumFacing.EAST;}; }
    private static int axis(EnumFacing face) { return switch(face.getAxis()) {case X->0;case Y->1;case Z->2;}; }
    private static int sign(EnumFacing face) { return face.getAxisDirection()==EnumFacing.AxisDirection.POSITIVE?1:-1; }
    private static Point3 direction(EnumFacing face) { return new Point3(face.getXOffset(),face.getYOffset(),face.getZOffset()); }
    private static String hash(List<BakedQuad> quads) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        for(BakedQuad quad:quads) for(int word:quad.getVertexData()) digest.update(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(word).array());
        return HexFormat.of().formatHex(digest.digest());
    }
}
