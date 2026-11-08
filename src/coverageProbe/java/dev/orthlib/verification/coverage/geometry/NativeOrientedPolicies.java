package dev.orthlib.verification.coverage.geometry;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.client.model.pipeline.ForgeBlockModelRenderer;
import net.minecraftforge.common.ForgeModContainer;

import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Independently authored consumer policy tables consumed by the shipped native
 * ITEM-to-BLOCK lighting pipeline. Route names are consumer output buckets:
 * this finite-view fixture does not install a bloom layer or run a bloom FBO.
 */
final class NativeOrientedPolicies {
    private static final List<EnumFacing> FACES = List.of(EnumFacing.DOWN, EnumFacing.UP, EnumFacing.NORTH,
        EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST);
    // Rows select a role from a geometric face. Columns use FACES above.
    // These are literal fixture inputs, not a runtime copy of a donor renderer.
    private static final String[][] SIMPLE_ROLES = {
        {"FRONT", "BACK", "LEFT", "RIGHT", "TOP", "BOTTOM"},
        {"BACK", "FRONT", "LEFT", "RIGHT", "TOP", "BOTTOM"},
        {"BOTTOM", "TOP", "FRONT", "BACK", "LEFT", "RIGHT"},
        {"BOTTOM", "TOP", "BACK", "FRONT", "RIGHT", "LEFT"},
        {"BOTTOM", "TOP", "RIGHT", "LEFT", "FRONT", "BACK"},
        {"BOTTOM", "TOP", "LEFT", "RIGHT", "BACK", "FRONT"}
    };
    private static final Map<String, String> NORMAL_SPRITES = Map.of(
        "FRONT", "minecraft:blocks/iron_block", "BACK", "minecraft:blocks/gold_block",
        "RIGHT", "minecraft:blocks/diamond_block", "LEFT", "minecraft:blocks/emerald_block",
        "TOP", "minecraft:blocks/lapis_block", "BOTTOM", "minecraft:blocks/redstone_block",
        "SIDE", "minecraft:blocks/stone");
    private static final String EMISSIVE_SPRITE = "minecraft:blocks/glowstone";
    private static final String SCOPE = "finite native ITEM-to-BLOCK face-local material/light branches; no bloom FBO, live-world publication or owner composition catalog claim";
    private static final String LIGHT_OVERRIDE = "NativeLightingCases.lightModel supplies UV1 through public BakedQuad.pipe; diffuse=false alone is not emissive";
    private static final BlockPos POSITION = BlockPos.ORIGIN;
    private static final IBlockState STATE = Blocks.STONE.getDefaultState();

    private NativeOrientedPolicies() { }

    static void run(CoverageContext context, Object atlas) throws Exception {
        context.requireOwner();
        NativeAttributeOracles.require(ForgeModContainer.forgeLightPipelineEnabled, "Oriented policy requires the selected native Forge light pipeline");
        NativeAttributeOracles.require(ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN, "Registered native BLOCK word byte order");
        var plans = new LinkedHashMap<String, MeshPlan>();
        var rows = new ArrayList<Map<String, Object>>(864);
        var renderer = new Renderer(context.minecraft.getBlockColors());
        var view = new DarkView(context.minecraft.world);
        int retired = 0;
        try {
            for (String policy : List.of("simple_oriented", "firebox")) {
                for (int frontIndex = 0; frontIndex < FACES.size(); frontIndex++) {
                    EnumFacing front = FACES.get(frontIndex);
                    for (int faceIndex = 0; faceIndex < FACES.size(); faceIndex++) {
                        EnumFacing face = FACES.get(faceIndex);
                        String slot = policy.equals("simple_oriented") ? SIMPLE_ROLES[frontIndex][faceIndex] : fireboxRole(front, face);
                        for (boolean normalPresent : policy.equals("simple_oriented") ? List.of(true) : List.of(false, true)) {
                            for (boolean emissivePresent : List.of(false, true)) {
                                for (boolean enabled : List.of(false, true)) {
                                    for (boolean bloom : List.of(false, true)) {
                                        var passes = new ArrayList<Map<String, Object>>(2);
                                        if (normalPresent) {
                                            passes.add(pass(context, atlas, plans, renderer, view, face, NORMAL_SPRITES.get(slot),
                                                "normal", "CUTOUT_MIPPED", false));
                                            boolean admitted = emissivePresent && (policy.equals("simple_oriented")
                                                || (face != front && face.getAxis() != EnumFacing.Axis.Y));
                                            if (admitted) {
                                                boolean simple = policy.equals("simple_oriented");
                                                String sprite = simple ? NORMAL_SPRITES.get(slot) : EMISSIVE_SPRITE;
                                                String route = simple ? (bloom ? "BLOOM" : "CUTOUT")
                                                    : (enabled && bloom ? "BLOOM" : "CUTOUT_MIPPED");
                                                passes.add(pass(context, atlas, plans, renderer, view, face, sprite,
                                                    "emissive", route, !simple || enabled));
                                            }
                                        }
                                        var row = new LinkedHashMap<String, Object>();
                                        String id = (policy.equals("simple_oriented") ? "soc_" : "fb_") + front.name() + "_" + face.name()
                                            + (policy.equals("simple_oriented") ? "" : "_n" + bit(normalPresent))
                                            + "_e" + bit(emissivePresent) + "_l" + bit(enabled) + "_b" + bit(bloom);
                                        row.put("id", id); row.put("renderer", policy); row.put("front", front.name());
                                        row.put("face", face.name()); row.put("slot", slot); row.put("normalPresent", normalPresent);
                                        row.put("emissivePresent", emissivePresent); row.put("emissiveEnabled", enabled);
                                        row.put("bloomAvailable", bloom); row.put("passes", passes);
                                        rows.add(row);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            for (MeshPlan plan : plans.values()) { plan.close(); retired++; }
        }
        int nativePasses = 0, simpleRows = 0, fireboxRows = 0;
        int simpleOverlays = 0, simpleDisabledBloom = 0, fireboxOverlays = 0, fireboxFallback = 0;
        int missingNormalRows = 0;
        boolean normalSpriteRetained = true, fullbright = true, cleaned = true;
        for (Map<String, Object> row : rows) {
            @SuppressWarnings("unchecked") var passes = (List<Map<String, Object>>) row.get("passes");
            nativePasses += passes.size();
            boolean simple = row.get("renderer").equals("simple_oriented");
            if (simple) simpleRows++; else fireboxRows++;
            if (!Boolean.TRUE.equals(row.get("normalPresent"))) {
                missingNormalRows++;
                NativeAttributeOracles.require(passes.isEmpty(), "Absent ordinary sprite prevents all native emission");
            }
            for (Map<String, Object> pass : passes) {
                cleaned &= Boolean.TRUE.equals(pass.get("bufferReset"))
                    && Arrays.equals((int[]) pass.get("itemWordsBefore"), (int[]) pass.get("itemWordsAfter"));
                if (pass.get("kind").equals("emissive")) {
                    if (simple) {
                        simpleOverlays++;
                        normalSpriteRetained &= pass.get("nativeSprite").equals(NORMAL_SPRITES.get(row.get("slot")));
                        if (!Boolean.TRUE.equals(row.get("emissiveEnabled")) && pass.get("route").equals("BLOOM")) simpleDisabledBloom++;
                    } else {
                        fireboxOverlays++;
                        if (pass.get("route").equals("CUTOUT_MIPPED")) fireboxFallback++;
                        for (int vertex = 0; vertex < 4; vertex++) fullbright &= ((int[]) pass.get("blockWords"))[vertex * 7 + 6] == (240 | 240 << 16);
                    }
                }
            }
        }
        var summary = new LinkedHashMap<String, Object>();
        summary.put("rows", rows.size()); summary.put("simpleRows", simpleRows); summary.put("fireboxRows", fireboxRows);
        summary.put("nativePasses", nativePasses); summary.put("nativeVertices", nativePasses * 4);
        summary.put("simpleOverlays", simpleOverlays); summary.put("simpleDisabledBloom", simpleDisabledBloom);
        summary.put("fireboxOverlays", fireboxOverlays); summary.put("fireboxFallback", fireboxFallback);
        summary.put("missingNormalRows", missingNormalRows); summary.put("plansCreated", plans.size()); summary.put("plansRetired", retired);
        var data = new LinkedHashMap<String, Object>();
        data.put("schema", 1); data.put("scope", SCOPE);
        data.put("frontOrder", FACES.stream().map(EnumFacing::name).toList()); data.put("faceOrder", FACES.stream().map(EnumFacing::name).toList());
        data.put("normalSprites", NORMAL_SPRITES); data.put("emissiveSprite", EMISSIVE_SPRITE); data.put("lightOverride", LIGHT_OVERRIDE);
        data.put("position", List.of(0, 0, 0)); data.put("bounds", List.of(0, 0, 0, 1, 1, 1));
        data.put("materialArgb", 0xffffffff); data.put("diffuse", false); data.put("mirrorDownV", false);
        data.put("nativeByteOrder", ByteOrder.nativeOrder().toString()); data.put("forgeLightPipelineEnabled", ForgeModContainer.forgeLightPipelineEnabled);
        data.put("rows", rows); data.put("summary", summary);
        context.data("oriented", data);
        context.check("oriented_face_policy", simpleRows == 288 && fireboxRows == 576 && rows.size() == 864,
            "All registered face-local front, presence, emissive-setting and bloom-availability branches emitted through the native pipeline");
        context.check("oriented_normal_overlay", normalSpriteRetained && simpleOverlays == 144,
            "Simple oriented overlay passes use the ordinary role sprite even when a distinct emissive resource is present");
        context.check("oriented_route_policy", simpleDisabledBloom == 36,
            "Simple oriented bloom-bucket selection is independent of the emissive-light setting");
        context.check("firebox_admission", fireboxOverlays == 80 && missingNormalRows == 288,
            "Firebox overlay admission requires ordinary and emissive resources and a lateral face other than front");
        context.check("firebox_fallback_light", fullbright && fireboxFallback == 60,
            "Firebox overlays retain native (240,240) light on the CUTOUT_MIPPED fallback route");
        context.check("oriented_native_emission", nativePasses == 800 && renderer.calls == 800,
            "Eight hundred separate native flat-light invocations retain raw source ITEM and resulting BLOCK words");
        context.check("oriented_native_cleanup", cleaned && retired == plans.size(),
            "Every owned begun buffer finalized and reset, borrowed quad words unchanged, every owned CPU plan retired");
        context.observed("orientedPolicyRows", rows.size()); context.observed("orientedNativePasses", nativePasses);
        context.observed("orientedPlansRetired", retired);
    }

    private static int bit(boolean value) { return value ? 1 : 0; }

    private static String fireboxRole(EnumFacing front, EnumFacing face) {
        if (front == face) return "FRONT";
        if (front == face.getOpposite()) return "BACK";
        return switch (face) { case UP -> "TOP"; case DOWN -> "BOTTOM"; default -> "SIDE"; };
    }

    private static Map<String, Object> pass(CoverageContext context, Object atlas, Map<String, MeshPlan> plans,
            Renderer renderer, IBlockAccess view, EnumFacing face, String spriteId, String kind, String route, boolean lit) {
        String key = face.name() + ":" + spriteId;
        MeshPlan plan = plans.computeIfAbsent(key, ignored -> {
            var sprite = context.minecraft.getTextureMapBlocks().getAtlasSprite(spriteId);
            NativeAttributeOracles.require(sprite != context.minecraft.getTextureMapBlocks().getMissingSprite(), "Fixture sprite must be a real borrowed atlas sprite");
            var definition = MeshDefinition.of(List.of(MeshQuad.cuboidFace(Bounds3.of(0, 0, 0, 1, 1, 1),
                NativeAttributeOracles.face(face), 0, false)), List.of(new MeshMaterial(spriteId, 0xffffffff, -1, false)));
            return MeshPlan.bake(definition, atlas, Map.of(spriteId, sprite), context::requireOwner);
        });
        IBakedModel source = plan.borrowModel(atlas);
        var quads = NativeAttributeOracles.all(source);
        NativeAttributeOracles.require(quads.size() == 1 && quads.getFirst().getFace() == face, "Exact native oriented face");
        var quad = quads.getFirst();
        int[] before = quad.getVertexData().clone();
        NativeAttributeOracles.require(before.length == 28, "Native source ITEM word count");
        IBakedModel selected = lit ? NativeLightingCases.lightModel(source, 240, 240) : source;
        var target = new BufferBuilder(1024);
        int calls = renderer.calls;
        int vertices;
        int[] words;
        boolean returned;
        target.begin(7, DefaultVertexFormats.BLOCK);
        try {
            returned = renderer.renderModelFlat(view, selected, STATE, POSITION, target, false, 0);
            vertices = target.getVertexCount();
            words = target.getVertexState().getRawBuffer().clone();
        } finally {
            target.finishDrawing();
            target.reset();
        }
        NativeAttributeOracles.require(returned && vertices == 4 && words.length == 28 && renderer.calls - calls == 1,
            "One real native flat-light invocation per selected face/pass");
        for (int vertex = 0; vertex < vertices; vertex++) {
            NativeAttributeOracles.require(words[vertex * 7 + 6] == (lit ? 240 | 240 << 16 : 0), "Exact native block/sky light coordinates");
        }
        var row = new LinkedHashMap<String, Object>();
        row.put("kind", kind); row.put("route", route); row.put("requestedLight", lit ? List.of(240, 240) : List.of(0, 0));
        row.put("nativeSprite", quad.getSprite().getIconName()); row.put("nativeFace", quad.getFace().name());
        row.put("spriteBounds", List.of(quad.getSprite().getMinU(), quad.getSprite().getMaxU(), quad.getSprite().getMinV(), quad.getSprite().getMaxV()));
        row.put("itemWordsBefore", before); row.put("itemWordsAfter", quad.getVertexData().clone()); row.put("blockWords", words);
        row.put("vertices", vertices); row.put("strideBytes", DefaultVertexFormats.BLOCK.getSize());
        row.put("nativeFlatCalls", renderer.calls - calls); row.put("nativeReturned", returned);
        row.put("bufferReset", target.getVertexCount() == 0);
        return row;
    }

    private static final class Renderer extends ForgeBlockModelRenderer {
        int calls;
        Renderer(BlockColors colors) { super(colors); }
        @Override public boolean renderModelFlat(IBlockAccess view, IBakedModel model, IBlockState state,
                BlockPos position, BufferBuilder target, boolean checkSides, long seed) {
            calls++;
            return super.renderModelFlat(view, model, state, position, target, checkSides, seed);
        }
    }

    /** Deliberately finite dark input; biome/world-type queries retain the native host context. */
    private record DarkView(IBlockAccess delegate) implements IBlockAccess {
        @Override public TileEntity getTileEntity(BlockPos position) { return null; }
        @Override public int getCombinedLight(BlockPos position, int minimum) { return Math.max(0, minimum) << 4; }
        @Override public IBlockState getBlockState(BlockPos position) { return position.equals(POSITION) ? STATE : Blocks.AIR.getDefaultState(); }
        @Override public boolean isAirBlock(BlockPos position) { return !position.equals(POSITION); }
        @Override public Biome getBiome(BlockPos position) { return delegate.getBiome(position); }
        @Override public int getStrongPower(BlockPos position, EnumFacing face) { return 0; }
        @Override public WorldType getWorldType() { return delegate.getWorldType(); }
        @Override public boolean isSideSolid(BlockPos position, EnumFacing face, boolean fallback) {
            return getBlockState(position).isSideSolid(this, position, face);
        }
    }
}
