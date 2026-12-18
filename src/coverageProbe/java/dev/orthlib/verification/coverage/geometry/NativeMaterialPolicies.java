package dev.orthlib.verification.coverage.geometry;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.r3.PipeCases;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Independently composed consumer material policies over the frozen pipe shapes.
 * Logical sprites use borrowed vanilla images, not donor assets. BLOOM is a policy
 * label; the world fixture maps its representative to its own TRANSLUCENT pass.
 * Native ITEM packing does not establish full-bright BLOCK lighting or owner migration.
 */
public final class NativeMaterialPolicies {
    private static final int[] MATERIALS = { 0x215789, 0xd4a32f };
    private static final int CUSTOM = 0x3e81c7;
    private static final String[] CABLE = { "WIRE_SINGLE", "WIRE_DOUBLE", "WIRE_QUADRUPLE", "WIRE_OCTAL", "WIRE_HEX",
        "CABLE_SINGLE", "CABLE_DOUBLE", "CABLE_QUADRUPLE", "CABLE_OCTAL", "CABLE_HEX" };
    private static final float[] CABLE_WIDTH = { .125f, .25f, .375f, .5f, .75f, .25f, .375f, .5f, .75f, 1f };
    private static final String[] FLUID = { "TINY", "SMALL", "NORMAL", "LARGE", "HUGE", "QUADRUPLE", "NONUPLE" };
    private static final float[] FLUID_WIDTH = { .25f, .375f, .5f, .75f, .875f, .95f, .95f };
    private static final String[] ITEM = { "SMALL", "NORMAL", "LARGE", "HUGE", "RESTRICTIVE_SMALL", "RESTRICTIVE_NORMAL",
        "RESTRICTIVE_LARGE", "RESTRICTIVE_HUGE" };
    private static final float[] ITEM_WIDTH = { .375f, .5f, .75f, .875f };
    private static final Map<String, String> SPRITES = catalog();
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().serializeNulls().create();

    private NativeMaterialPolicies() { }

    public record Layer(String role, String spriteId, int argb, boolean defaultTint, boolean emission) { }
    public record PolicyCase(String id, String family, String type, float thickness, int connected,
                             Map<String, Object> inputs, List<Layer> layers) {
        public PolicyCase { inputs = Map.copyOf(inputs); layers = List.copyOf(layers); }
    }

    /** Stable exhaustive bounded input order; item/null masks other than12 are marked synthetic. */
    public static List<PolicyCase> cases() {
        var out = new ArrayList<PolicyCase>(20744);
        for (int type = 0; type < CABLE.length; type++) for (int mask = 0; mask < 64; mask++)
            for (String context : List.of("item", "default", "explicit_default", "custom")) for (int material : MATERIALS)
                add(out, "cable", CABLE[type], CABLE_WIDTH[type], mask, context, material,
                    context.equals("explicit_default") ? 0x404040 : CUSTOM,
                    type < 5 ? -1 : type - 5, false, false, false, "BLOOM", "CUTOUT", true, true);
        for (int type = 0; type < FLUID.length; type++) for (boolean wood : new boolean[]{false, true})
            for (String context : List.of("item", "default", "custom")) for (int material : MATERIALS) for (int mask = 0; mask < 64; mask++)
                add(out, "fluid", FLUID[type], FLUID_WIDTH[type], mask, context, material, CUSTOM,
                    -1, wood, false, false, "BLOOM", "CUTOUT", true, true);
        for (int type = 0; type < ITEM.length; type++) for (int mask = 0; mask < 64; mask++)
            for (String context : List.of("item", "default", "custom")) for (int material : MATERIALS)
                add(out, "item", ITEM[type], ITEM_WIDTH[type % 4], mask, context, material, CUSTOM,
                    -1, false, type >= 4, false, "BLOOM", "CUTOUT", true, true);
        for (String context : List.of("item", "inactive", "active")) for (boolean prevent : new boolean[]{false, true})
            for (int mask = 0; mask < 64; mask++) for (int paint : new int[]{CUSTOM, 0xc76a3e})
                add(out, "optical", "NORMAL", .375f, mask, context, 0xffffff, paint,
                    -1, false, false, prevent, "BLOOM", "CUTOUT", true, true);
        for (String context : List.of("item", "inactive", "inactive_painted", "active", "active_painted"))
            for (boolean prevent : new boolean[]{false, true}) for (int mask = 0; mask < 64; mask++)
                for (String effective : List.of("BLOOM", "CUTOUT"))
                    for (String layer : List.of("CUTOUT", "CUTOUT_MIPPED", "SOLID", "TRANSLUCENT", "BLOOM"))
                        add(out, "laser", "NORMAL", .375f, mask, context, 0xffffff, CUSTOM,
                            -1, false, false, prevent, effective, layer, true, true);
        for (String family : List.of("cable", "fluid", "item")) {
            add(out, family, "GUARD", .375f, 12, "default", MATERIALS[0], CUSTOM, -1, false, false,
                false, "BLOOM", "CUTOUT", false, true);
            add(out, family, "GUARD", .375f, 12, "default", MATERIALS[0], CUSTOM, -1, false, false,
                false, "BLOOM", "CUTOUT", true, false);
        }
        for (String family : List.of("optical", "laser")) add(out, family, "GUARD", .375f, 12, "inactive",
            0xffffff, CUSTOM, -1, false, false, false, "BLOOM", "CUTOUT", true, false);
        if (out.size() != 20744) throw new IllegalStateException("Material case inventory changed");
        return List.copyOf(out);
    }

    private static void add(List<PolicyCase> out, String family, String type, float thickness, int mask,
                            String context, int material, int paint, int insulation, boolean wood, boolean restrictive,
                            boolean prevent, String effective, String current, boolean validMaterial, boolean validType) {
        boolean active = context.startsWith("active");
        boolean painted = context.equals("custom") || context.equals("explicit_default")
            || context.endsWith("_painted") || family.equals("optical") && !context.equals("item");
        var inputs = new LinkedHashMap<String, Object>();
        inputs.put("context", context); inputs.put("materialRgb", material); inputs.put("paintRgb", paint);
        inputs.put("insulationLevel", insulation); inputs.put("wood", wood); inputs.put("restrictive", restrictive);
        inputs.put("active", active); inputs.put("painted", painted); inputs.put("preventAnimated", prevent);
        inputs.put("effectiveBloom", effective); inputs.put("currentLayer", current);
        inputs.put("validMaterial", validMaterial); inputs.put("validType", validType);
        inputs.put("ownerRouteCompatible", validMaterial && validType && (!context.equals("item") || mask == 12)
            && (!context.equals("item") || current.equals("CUTOUT")));
        var layers = new ArrayList<Layer>();
        boolean admitted = validType && (validMaterial || family.equals("optical") || family.equals("laser"));
        int color = context.equals("custom") ? paint : material;
        if (admitted && current.equals("CUTOUT")) switch (family) {
            case "cable" -> {
                int wire = context.equals("custom") ? paint : material;
                int coat = context.equals("custom") ? paint : 0x404040;
                if (insulation < 0) {
                    layer(layers, "OPEN", "wire", wire, false, false);
                    layer(layers, "SIDE", "wire", wire, false, false);
                } else if (mask == 0) layer(layers, "OPEN", "insulation_5", coat, false, false);
                else {
                    layer(layers, "OPEN", "wire", wire, false, false);
                    layer(layers, "OPEN", "insulation_" + insulation, coat, false, false);
                    layer(layers, "SIDE", "insulation_5", coat, false, false);
                }
            }
            case "fluid" -> {
                boolean woodOpen = wood && List.of("SMALL", "NORMAL", "LARGE").contains(type);
                layer(layers, "OPEN", (woodOpen ? "wood_" : "pipe_") + type.toLowerCase(java.util.Locale.ROOT), color, true, false);
                layer(layers, "SIDE", wood ? "side_wood" : "side", color, true, false);
            }
            case "item" -> {
                layer(layers, "OPEN", "pipe_" + type.replace("RESTRICTIVE_", "").toLowerCase(java.util.Locale.ROOT), color, true, false);
                layer(layers, "SIDE", "side", color, true, false);
                if (restrictive) layer(layers, "SIDE", "restrictive", 0xffffff, false, false);
            }
            case "optical" -> {
                int tint = context.equals("item") ? 0xffffff : paint;
                layer(layers, "OPEN", "optical_in", tint, true, false);
                layer(layers, "SIDE", "optical_side", 0xffffff, false, false);
                layer(layers, "SIDE", !prevent && active ? "optical_active" : "optical_normal", tint, true, false);
            }
            case "laser" -> {
                int tint = painted ? paint : 0xffffff;
                layer(layers, "OPEN", "laser_in", tint, true, false);
                layer(layers, "SIDE", "laser_side", 0xffffff, false, false);
                if (painted) layer(layers, "SIDE", "laser_overlay", tint, true, false);
            }
            default -> throw new IllegalArgumentException(family);
        }
        if (admitted && family.equals("laser") && !current.equals("CUTOUT") && current.equals(effective)
                && !prevent && active && mask != 0) layer(layers, "SIDE", "laser_emissive", 0xffffff, false, true);
        out.add(new PolicyCase("material_" + out.size(), family, type, thickness, mask, inputs, layers));
    }

    private static void layer(List<Layer> layers, String role, String sprite, int color, boolean tint, boolean emission) {
        layers.add(new Layer(role, key(sprite), color | 0xff000000, tint, emission));
    }

    /** One native model description preserves per-surface operation order; empty selection has no plan. */
    public static Optional<MeshDefinition> definition(PolicyCase input) {
        if (input.layers().isEmpty()) return Optional.empty();
        var fixture = PipeCases.fixture(new PipeCases.PipeInput(input.id(), input.thickness(), input.connected(), 0, 0));
        var quads = new ArrayList<MeshQuad>();
        var materials = input.layers().stream().map(layer -> new MeshMaterial(layer.spriteId(), layer.argb(), -1, true)).toList();
        for (int surface = 0; surface < fixture.surfaces().size(); surface++) {
            var tag = fixture.surfaces().get(surface);
            for (int index = 0; index < input.layers().size(); index++) if (input.layers().get(index).role().equals(tag.role().name())) {
                MeshQuad source = fixture.definition().quads().get(surface);
                quads.add(MeshQuad.of(source.vertices(), index, source.cullFace()));
            }
        }
        return quads.isEmpty() ? Optional.empty() : Optional.of(MeshDefinition.of(quads, materials));
    }

    public static Map<String, TextureAtlasSprite> sprites(TextureMap atlas) {
        var result = new LinkedHashMap<String, TextureAtlasSprite>();
        SPRITES.forEach((logical, nativeName) -> {
            TextureAtlasSprite sprite = atlas.getAtlasSprite(nativeName);
            NativeAttributeOracles.require(sprite != atlas.getMissingSprite(), "Material fixture sprite missing: " + nativeName);
            result.put(logical, sprite);
        });
        return Map.copyOf(result);
    }

    /** Six actual world plans for five families; complete native bake coverage is a separate observation. */
    public static List<PolicyCase> representativeWorldCases() {
        var representatives = new ArrayList<PolicyCase>();
        add(representatives, "cable", "CABLE_SINGLE", .25f, 12, "custom", MATERIALS[0], CUSTOM, 0, false, false, false, "BLOOM", "CUTOUT", true, true);
        add(representatives, "fluid", "SMALL", .375f, 12, "custom", MATERIALS[0], CUSTOM, -1, true, false, false, "BLOOM", "CUTOUT", true, true);
        add(representatives, "item", "RESTRICTIVE_NORMAL", .5f, 12, "custom", MATERIALS[0], CUSTOM, -1, false, true, false, "BLOOM", "CUTOUT", true, true);
        add(representatives, "optical", "NORMAL", .375f, 12, "active", 0xffffff, CUSTOM, -1, false, false, false, "BLOOM", "CUTOUT", true, true);
        add(representatives, "laser", "NORMAL", .375f, 12, "active_painted", 0xffffff, CUSTOM, -1, false, false, false, "BLOOM", "CUTOUT", true, true);
        add(representatives, "laser", "NORMAL", .375f, 12, "active_painted", 0xffffff, CUSTOM, -1, false, false, false, "BLOOM", "BLOOM", true, true);
        return java.util.stream.IntStream.range(0, representatives.size()).mapToObj(index -> {
            var input = representatives.get(index);
            return new PolicyCase("world_material_" + index, input.family(), input.type(), input.thickness(),
                input.connected(), input.inputs(), input.layers());
        }).toList();
    }

    public static void run(CoverageContext context, Object atlas) throws Exception {
        context.requireOwner();
        var sprites = sprites(context.minecraft.getTextureMapBlocks());
        var catalog = new LinkedHashMap<String, Object>();
        sprites.forEach((logical, sprite) -> catalog.put(logical, Map.of("nativeName", sprite.getIconName(),
            "minU", sprite.getMinU(), "maxU", sprite.getMaxU(), "minV", sprite.getMinV(), "maxV", sprite.getMaxV(),
            "width", sprite.getIconWidth(), "height", sprite.getIconHeight())));
        var counts = new LinkedHashMap<String, Integer>();
        var parts = new ArrayList<String>();
        var rows = new ArrayList<Map<String, Object>>();
        int partChars = 0, plans = 0, retired = 0, totalQuads = 0, emissionQuads = 0, empty = 0;
        for (PolicyCase input : cases()) {
            counts.merge(input.family(), 1, Integer::sum);
            var row = new LinkedHashMap<String, Object>();
            row.put("case", input); row.put("thicknessBits", Float.floatToRawIntBits(input.thickness()));
            Optional<MeshDefinition> description = definition(input);
            int expected = expectedCount(input);
            NativeAttributeOracles.require(description.map(MeshDefinition::quadCount).orElse(0) == expected, input.id() + ": independent pass count");
            List<BakedQuad> nativeQuads = List.of();
            if (description.isPresent()) {
                MeshPlan plan = MeshPlan.bake(description.orElseThrow(), atlas, sprites, context::requireOwner);
                plans++;
                try {
                    nativeQuads = NativeAttributeOracles.all(plan.borrowModel(atlas));
                    NativeAttributeOracles.require(nativeQuads.size() == expected, input.id() + ": native count");
                    for (int index = 0; index < nativeQuads.size(); index++) {
                        BakedQuad quad = nativeQuads.get(index);
                        Layer layer = input.layers().get(description.orElseThrow().quads().get(index).material());
                        NativeAttributeOracles.require(quad.getFormat().equals(DefaultVertexFormats.ITEM) && quad.getVertexData().length == 28,
                            input.id() + ": ITEM representation");
                        NativeAttributeOracles.require(quad.getSprite() == sprites.get(layer.spriteId()) && quad.getTintIndex() == -1
                            && quad.shouldApplyDiffuseLighting(), input.id() + ": native sprite/material selection");
                        int word = Integer.reverseBytes(Integer.rotateLeft(layer.argb(), 8));
                        for (int vertex = 0; vertex < 4; vertex++) NativeAttributeOracles.require(quad.getVertexData()[vertex * 7 + 3] == word,
                            input.id() + ": native material RGBA");
                        if (layer.emission()) {
                            emissionQuads++;
                            int axis = switch (quad.getFace().getAxis()) { case X -> 0; case Y -> 1; case Z -> 2; };
                            for (int vertex = 0; vertex < 4; vertex++) {
                                float plane = Float.intBitsToFloat(quad.getVertexData()[vertex * 7 + axis]);
                                NativeAttributeOracles.require(plane > 0 && plane < 1, input.id() + ": emission included terminal plane");
                            }
                        }
                    }
                } finally { plan.close(); retired++; }
            } else empty++;
            totalQuads += nativeQuads.size();
            row.putAll(packed(nativeQuads, input, sprites));
            int rowBound = 2500 + 256 * expected;
            String rowJson = JSON.toJson(row);
            int actualNestedBytes = rowJson.getBytes(StandardCharsets.UTF_8).length + 4 * (int) rowJson.lines().count() + 16;
            NativeAttributeOracles.require(actualNestedBytes <= rowBound, input.id() + ": registered UTF-8 row bound exceeded");
            if (!rows.isEmpty() && partChars + rowBound > 3_500_000) {
                writePart(context, parts, rows); rows = new ArrayList<>(); partChars = 0;
            }
            rows.add(row); partChars += rowBound;
        }
        if (!rows.isEmpty()) writePart(context, parts, rows);
        while (parts.size() < 44) writePart(context, parts, List.of());
        NativeAttributeOracles.require(plans == retired, "Material plans leaked");
        context.check("material_case_inventory", counts.values().stream().mapToInt(Integer::intValue).sum() == 20744,
            "Complete registered material/state matrix emitted bounded raw native observations");
        context.check("material_cable", counts.get("cable") == 5122, "Ten exact cable aliases, value-equal default paint and ordered insulation passes");
        context.check("material_fluid", counts.get("fluid") == 5378, "Seven fluid aliases, wood-open availability/fallback and material/paint contexts");
        context.check("material_item", counts.get("item") == 3074, "Eight item aliases preserve white restrictive overlay immediately after tinted side");
        context.check("material_optical", counts.get("optical") == 769, "Untinted optical base precedes tinted normal/active overlay under exact animation policy");
        context.check("material_laser", counts.get("laser") == 6401, "Explicit layer/activity/config table separates ordinary body from side-only emission");
        context.check("material_native_attributes", totalQuads > 0 && ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN,
            "Every admitted quad retains native ITEM sprite, color, metadata and ordered packed attributes");
        context.check("material_emission_terminals", emissionQuads > 0, "Actual emission vertices exclude every open terminal plane");
        context.check("material_plan_retirement", plans == retired, "Every temporary native material plan retired on its owner");
        var manifest = new LinkedHashMap<String, Object>();
        manifest.put("schema", 1); manifest.put("cases", 20744); manifest.put("familyCounts", counts); manifest.put("parts", parts);
        manifest.put("spriteCatalog", catalog); manifest.put("plansCreated", plans); manifest.put("plansRetired", retired);
        manifest.put("emptySelections", empty); manifest.put("quads", totalQuads); manifest.put("emissionQuads", emissionQuads);
        manifest.put("packing", "quad-major 28 signed int32 words, little-endian, Base64; native ITEM format");
        manifest.put("partition", Map.of("slots", 44, "maxPartRowBytes", 3_500_000,
            "fixedCaseBytes", 2500, "perQuadBytes", 256, "emptyTails", true));
        manifest.put("scope", "complete bounded native bake matrix; separate six representative world plans; supplied consumer policies, not owner adapter migration");
        manifest.put("invalidLaserTypeScope", "Fresh rejected fixture admission only; does not reproduce or repair donor singleton active-state leakage");
        manifest.put("ownerRouteScope", "Input dispatch compatibility only; material/type registration reachability is not qualified");
        manifest.put("worldRepresentatives", representativeWorldCases());
        context.data("material_policy", manifest);
        context.observed("materialCases", 20744); context.observed("materialParts", parts.size());
        context.observed("materialNativeQuads", totalQuads); context.observed("materialEmissionQuads", emissionQuads);
        context.observed("materialPlansCreated", plans); context.observed("materialPlansRetired", retired);
    }

    private static int expectedCount(PolicyCase input) {
        int n = Integer.bitCount(input.connected());
        int total = input.thickness() == 1 ? 6 : 6 + 4 * n;
        int open = n == 0 ? 6 : n + (n == 1 ? 1 : 0);
        return input.layers().stream().mapToInt(layer -> layer.role().equals("OPEN") ? open : total - open).sum();
    }

    private static Map<String, Object> packed(List<BakedQuad> quads, PolicyCase input, Map<String, TextureAtlasSprite> sprites) {
        var bytes = ByteBuffer.allocate(quads.size() * 112).order(ByteOrder.LITTLE_ENDIAN);
        var faces = new int[quads.size()]; var spriteIndices = new int[quads.size()];
        var tints = new int[quads.size()]; var diffuse = new boolean[quads.size()];
        for (int index = 0; index < quads.size(); index++) {
            BakedQuad quad = quads.get(index);
            for (int word : quad.getVertexData()) bytes.putInt(word);
            faces[index] = quad.getFace().getIndex(); tints[index] = quad.getTintIndex(); diffuse[index] = quad.shouldApplyDiffuseLighting();
            int material = -1;
            for (int layer = 0; layer < input.layers().size(); layer++) if (sprites.get(input.layers().get(layer).spriteId()) == quad.getSprite()) {
                if (material != -1 && !input.layers().get(material).spriteId().equals(input.layers().get(layer).spriteId()))
                    throw new IllegalStateException("Native sprite aliases make layer observation ambiguous");
                if (material == -1) material = layer;
            }
            if (material < 0) throw new IllegalStateException("Native material sprite absent");
            spriteIndices[index] = material;
        }
        return Map.of("quads", quads.size(), "wordsBase64", Base64.getEncoder().encodeToString(bytes.array()),
            "nativeFaceOrdinals", faces, "nativeSpriteIndices", spriteIndices, "nativeTintIndices", tints, "nativeDiffuse", diffuse);
    }

    private static void writePart(CoverageContext context, List<String> parts, List<Map<String, Object>> rows) throws Exception {
        if (parts.size() >= 44) throw new IllegalStateException("Material artifact budget exceeded");
        String name = "material_part" + parts.size();
        context.data(name, Map.of("schema", 1, "part", parts.size(), "rows", rows));
        parts.add("data/geometry-" + name + ".json");
    }

    private static String key(String shortName) { return "orthlib:verification/policy/" + shortName; }
    private static Map<String, String> catalog() {
        var values = new LinkedHashMap<String, String>();
        String[][] entries = {
            {"wire", "gold_block"}, {"insulation_0", "coal_block"}, {"insulation_1", "obsidian"},
            {"insulation_2", "lapis_block"}, {"insulation_3", "redstone_block"}, {"insulation_4", "diamond_block"},
            {"insulation_5", "iron_block"}, {"pipe_tiny", "stone"}, {"pipe_small", "cobblestone"},
            {"pipe_normal", "stonebrick"}, {"pipe_large", "brick"}, {"pipe_huge", "sandstone_normal"},
            {"pipe_quadruple", "quartz_block_side"}, {"pipe_nonuple", "end_stone"},
            {"wood_small", "planks_oak"}, {"wood_normal", "planks_spruce"}, {"wood_large", "planks_birch"},
            {"side", "clay"}, {"side_wood", "log_oak"}, {"restrictive", "gold_block"},
            {"optical_in", "emerald_block"}, {"optical_side", "quartz_block_side"},
            {"optical_normal", "diamond_block"}, {"optical_active", "glowstone"},
            {"laser_in", "lapis_block"}, {"laser_side", "obsidian"}, {"laser_overlay", "redstone_block"},
            {"laser_emissive", "sea_lantern"}
        };
        for (String[] entry : entries) values.put(key(entry[0]), "minecraft:blocks/" + entry[1]);
        return Map.copyOf(values);
    }
}
