package dev.orthlib.verification.coverage.items;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageScenario;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import net.minecraft.util.EnumHandSide;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.opengl.GL11;

import java.awt.image.BufferedImage;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** A separate AUD-05 fixture; accepted ordinary item cases keep their original contract. */
public final class NestedItemsScenario implements CoverageScenario {
    private static final List<String> CASES = List.of("gui_empty", "gui_selected_a", "gui_selected_b",
        "first_person", "third_person", "dropped", "gui_reload");
    private static final List<String> BUCKETS = List.of("DOWN", "UP", "NORTH", "SOUTH", "WEST", "EAST", "GENERAL");
    private static final int RED = 0xffff2020;
    private static final int BLUE = 0xff2020ff;
    private final NestedItemModels models = new NestedItemModels();
    private final List<Map<String, Object>> cases = new ArrayList<>();
    private final List<Map<String, Object>> faults = new ArrayList<>();
    private final List<Map<String, Object>> nextDraws = new ArrayList<>();
    private final Map<String, Object> result = new LinkedHashMap<>();
    private CoverageContext context;
    private ItemPixelChecks pixels;
    private CompletableFuture<Integer> operation;
    private String caseId;
    private String host;
    private int selection;
    private int caseIndex;
    private int phaseTick;
    private int readyTick;
    private int droppedId = -1;
    private int initialGeneration;
    private int savedCamera;
    private float savedFov;
    private boolean savedBobbing, savedHideGui;
    private EnumHandSide savedMainHand;
    private boolean settingsSaved, finished, closed, retired;
    private boolean guiStateClean = true;
    private int guiFrames;
    private int guiFrameStart;
    private Map<String, Object> lastGuiState = Map.of();

    @Override public String group() { return "nested_items"; }

    @SubscribeEvent public void registerItems(RegistryEvent.Register<Item> event) { models.registerItems(event); }
    @SubscribeEvent public void registerModels(ModelRegistryEvent event) { models.registerModels(event); }
    @SubscribeEvent public void bakeModels(ModelBakeEvent event) { models.bake(event); }

    @Override public void prepareServer(WorldServer world, EntityPlayerMP player, BlockPos origin) {
        player.capabilities.isFlying = true;
        player.sendPlayerAbilities();
        player.connection.setPlayerLocation(.5, 5, -4.5, 0, 0);
        player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
        player.setHeldItem(EnumHand.OFF_HAND, ItemStack.EMPTY);
        player.inventoryContainer.detectAndSendChanges();
    }

    @Override public boolean clientReady(CoverageContext context) {
        var player = context.minecraft.player;
        return Math.abs(player.posX - .5) < .001 && Math.abs(player.posY - 5) < .001
            && Math.abs(player.posZ + 4.5) < .001 && player.rotationYaw == 0 && player.rotationPitch == 0
            && player.motionX == 0 && player.motionY == 0 && player.motionZ == 0
            && player.capabilities.allowFlying && player.capabilities.isFlying && player.capabilities.isCreativeMode;
    }

    @Override public void start(CoverageContext context) throws Exception {
        this.context = context;
        context.requireOwner();
        var settings = context.minecraft.gameSettings;
        savedCamera = settings.thirdPersonView; savedFov = settings.fovSetting;
        savedBobbing = settings.viewBobbing; savedHideGui = settings.hideGUI; savedMainHand = settings.mainHand;
        settingsSaved = true;
        settings.thirdPersonView = 0; settings.fovSetting = 70; settings.viewBobbing = false;
        settings.hideGUI = false; settings.mainHand = EnumHandSide.RIGHT;
        models.start(context);
        initialGeneration = models.generations;
        result.put("schemaVersion", 1);
        result.put("scope", "native nested item override and retained-model composition; GUI pixel regions and actual host routes; no owner selection policy or CCL transform compatibility claim");
        result.put("worldIdentity", Integer.toUnsignedLong(System.identityHashCode(context.minecraft.world)));
        result.put("initialGeneration", initialGeneration);
        result.put("resources", NestedPixelChecks.resources(context));
        result.put("transforms", NestedPixelChecks.transforms(context, models.outerModel()));
        result.put("definitions", models.definitions());
        pixels = new ItemPixelChecks(context);
        context.saveImage("next_baseline", pixels.baseline().image());
        result.put("baseline", capture("next_baseline", pixels.baseline().evidence()));
        fault("override_failure", 3, false, "override", "NONE");
        fault("post_selected_failure", 1, true, "post_selected", "SELECTED_ONLY");
        showCase(0);
    }

    private void fault(String id, int selected, boolean afterSelected, String stage, String mode) throws Exception {
        models.arm(id);
        try (var image = pixels.gui(models.stack(selected, afterSelected), NestedItemModels::causedByInjection)) {
            List<NestedItemModels.Trace> traces = models.latest();
            if (traces.size() != 1) throw new IllegalStateException("Expected one native nested fault dispatch: " + id);
            NestedItemModels.Trace trace = traces.getFirst();
            require(trace.data().get("caseId").equals(id) && trace.data().get("transform").equals("GUI")
                && number(trace.data(), "drawFrame") == context.frames(), "Fault transaction must describe this direct native FBO draw");
            require(trace.data().get("exceptionStage").equals(stage) && !yes(trace.data(), "completed")
                && yes(trace.data(), "contextEmpty"), "Native nested failure must stop at the registered stage");
            context.saveImage(id, image.image());
            var row = new LinkedHashMap<String, Object>();
            row.put("caseId", id); row.put("selection", selected); row.put("postSelectedFailure", afterSelected);
            row.put("capturePhase", "direct_owned_fbo"); row.put("captureFrame", context.frames());
            row.put("capture", capture(id, image.evidence())); row.put("transaction", transaction(trace));
            row.put("regions", NestedPixelChecks.reconcile(image.image(), trace.components(), RED, mode));
            faults.add(row);
        }
        next(id);
    }

    private void showCase(int index) {
        caseIndex = index; caseId = CASES.get(index);
        host = caseId.startsWith("gui_") ? "gui" : caseId;
        selection = index == 0 ? 0 : (index == 2 || index == 6) ? 2 : 1;
        models.arm(caseId);
        phaseTick = context.ticks(); readyTick = -1;
        if (host.equals("gui")) {
            context.minecraft.gameSettings.thirdPersonView = 0;
            readyTick = context.ticks(); guiFrameStart = guiFrames;
            context.minecraft.displayGuiScreen(new ActualGuiScreen());
            return;
        }
        context.minecraft.displayGuiScreen(null);
        context.minecraft.gameSettings.thirdPersonView = host.equals("third_person") ? 2 : 0;
        context.minecraft.gameSettings.hideGUI = false;
        int oldDrop = droppedId; droppedId = -1;
        String requestedHost = host;
        operation = context.server((world, player) -> {
            if (oldDrop >= 0 && world.getEntityByID(oldDrop) != null) world.getEntityByID(oldDrop).setDead();
            player.connection.setPlayerLocation(.5, 5, -4.5, 0, requestedHost.equals("dropped") ? 5 : 0);
            if (requestedHost.equals("dropped")) {
                player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
                player.setHeldItem(EnumHand.OFF_HAND, ItemStack.EMPTY);
                EntityItem entity = new EntityItem(world, .5, 6.1, -1, models.stack(1, false));
                entity.setNoGravity(true); entity.setInfinitePickupDelay(); entity.setNoDespawn();
                entity.motionX = entity.motionY = entity.motionZ = 0; entity.hoverStart = 0;
                if (!world.spawnEntity(entity)) throw new IllegalStateException("Nested item spawn rejected");
                player.inventoryContainer.detectAndSendChanges();
                return entity.getEntityId();
            }
            player.setHeldItem(EnumHand.MAIN_HAND, models.stack(1, false));
            player.setHeldItem(EnumHand.OFF_HAND, models.stack(1, false));
            player.inventoryContainer.detectAndSendChanges();
            return -1;
        });
    }

    @Override public boolean frame(CoverageContext context) throws Exception {
        if (finished) return true;
        if (context.ticks() - phaseTick > 400) throw new IllegalStateException("Nested native context timed out: " + caseId);
        if (!host.equals("gui")) {
            if (!operation.isDone()) return false;
            droppedId = operation.join();
            ItemStack desired = models.stack(1, false);
            boolean ready = host.equals("dropped")
                ? context.minecraft.world.getEntityByID(droppedId) instanceof EntityItem entity && ItemStack.areItemStacksEqual(entity.getItem(), desired)
                : ItemStack.areItemStacksEqual(context.minecraft.player.getHeldItemMainhand(), desired)
                    && ItemStack.areItemStacksEqual(context.minecraft.player.getHeldItemOffhand(), desired);
            if (!ready) return false;
            if (readyTick < 0) { readyTick = context.ticks(); models.arm(caseId); }
        }
        if (context.ticks() - readyTick < 24 || (host.equals("gui") && guiFrames - guiFrameStart < 24)) return false;
        List<NestedItemModels.Trace> traces = actualTraces();
        if (traces == null) return false;
        recordCase(traces);
        next(caseId);
        if (caseIndex == CASES.size() - 1) {
            result.put("cases", cases); result.put("faults", faults); result.put("nextDraws", nextDraws);
            result.put("finalGeneration", models.generations); result.put("generations", models.generationInfo());
            result.put("definitions", models.definitions());
            result.put("guiFrames", guiFrames); result.put("guiStateClean", guiStateClean);
            finished = true;
            return true;
        }
        if (caseIndex == 5) {
            context.minecraft.displayGuiScreen(null);
            context.minecraft.refreshResources();
            require(models.generations == initialGeneration + 1, "Nested resource refresh must replace the retained model generation once");
        }
        showCase(caseIndex + 1);
        return false;
    }

    private List<NestedItemModels.Trace> actualTraces() {
        String requiredClass = switch (host) {
            case "gui" -> ActualGuiScreen.class.getName();
            case "first_person" -> "net.minecraft.client.renderer.ItemRenderer";
            case "third_person" -> "net.minecraft.client.renderer.entity.layers.LayerHeldItem";
            case "dropped" -> "net.minecraft.client.renderer.entity.RenderEntityItem";
            default -> throw new IllegalStateException("Unknown nested native host");
        };
        List<String> transforms = switch (host) {
            case "gui" -> List.of("GUI");
            case "first_person" -> List.of("FIRST_PERSON_RIGHT_HAND", "FIRST_PERSON_LEFT_HAND");
            case "third_person" -> List.of("THIRD_PERSON_RIGHT_HAND", "THIRD_PERSON_LEFT_HAND");
            case "dropped" -> List.of("GROUND");
            default -> throw new IllegalStateException("Unknown nested native host");
        };
        var observed = new ArrayList<NestedItemModels.Trace>();
        for (String transform : transforms) {
            var matches = models.latest().stream().filter(trace -> trace.data().get("caseId").equals(caseId)
                && trace.data().get("transform").equals(transform) && number(trace.data(), "drawFrame") == context.frames() - 1
                && yes(trace.data(), "completed") && nativeCaller(trace.data(), requiredClass)).toList();
            if (matches.size() != 1) return null;
            observed.add(matches.getFirst());
        }
        return observed;
    }

    private void recordCase(List<NestedItemModels.Trace> traces) throws Exception {
        var player = context.minecraft.player;
        var row = new LinkedHashMap<String, Object>();
        row.put("caseId", caseId); row.put("host", host); row.put("selection", selection);
        row.put("capturePhase", "actual_native_frame"); row.put("captureFrame", context.frames()); row.put("captureTick", context.ticks());
        row.put("generation", models.generations); row.put("cameraMode", context.minecraft.gameSettings.thirdPersonView);
        row.put("ticksWaited", context.ticks() - readyTick);
        row.put("worldIdentity", Integer.toUnsignedLong(System.identityHashCode(context.minecraft.world)));
        row.put("mainHandItem", itemId(player.getHeldItemMainhand())); row.put("offHandItem", itemId(player.getHeldItemOffhand()));
        row.put("primaryHand", player.getPrimaryHand().name());
        row.put("playerPosition", new double[]{player.posX, player.posY, player.posZ});
        row.put("playerAngles", new float[]{player.rotationYaw, player.rotationPitch});
        row.put("transactions", traces.stream().map(NestedItemsScenario::transaction).toList());
        row.put("entityId", host.equals("dropped") ? droppedId : -1);
        if (host.equals("gui")) {
            row.put("nativeGuiFrames", guiFrames - guiFrameStart); row.put("guiState", lastGuiState);
        }
        if (host.equals("dropped")) {
            var entity = (EntityItem) context.minecraft.world.getEntityByID(droppedId);
            row.put("entityClass", entity.getClass().getName()); row.put("entityItem", itemId(entity.getItem()));
            row.put("entityPosition", new double[]{entity.posX, entity.posY, entity.posZ});
            row.put("entityAge", entity.getAge()); row.put("entityNoGravity", entity.hasNoGravity());
        }
        BufferedImage image = context.image();
        try {
            context.saveImage(caseId, image);
            row.put("capture", capture(caseId, imageEvidence(image)));
            if (host.equals("gui")) row.put("regions", NestedPixelChecks.reconcile(image, traces.getFirst().components(),
                selection == 2 ? BLUE : RED, selection == 0 ? "EMPTY" : "COMPLETE"));
        } finally { image.flush(); }
        cases.add(row);
    }

    private void next(String id) throws Exception {
        try (var image = pixels.compareNext(id)) {
            context.saveImage("next_" + id, image.image());
            nextDraws.add(capture("next_" + id, image.evidence()));
        }
    }

    private static Map<String, Object> capture(String id, Map<String, Object> values) {
        var data = new LinkedHashMap<>(values); data.put("capture", "screenshots/nested_items-" + id + ".png"); return data;
    }

    private static Map<String, Object> transaction(NestedItemModels.Trace trace) {
        var data = new LinkedHashMap<>(trace.data());
        data.put("components", trace.components().stream().map(component -> Map.<String, Object>of("role", component.role(),
            "modelView", component.modelView(), "projection", component.projection(), "viewport", component.viewport())).toList());
        return data;
    }

    @Override public void close(CoverageContext context) {
        if (closed) return;
        context.requireOwner();
        if (context.minecraft.currentScreen instanceof ActualGuiScreen) context.minecraft.displayGuiScreen(null);
        if (settingsSaved) {
            var settings = context.minecraft.gameSettings;
            settings.thirdPersonView = savedCamera; settings.fovSetting = savedFov;
            settings.viewBobbing = savedBobbing; settings.hideGUI = savedHideGui; settings.mainHand = savedMainHand;
        }
        if (pixels != null) pixels.close();
        closed = true;
    }

    @Override public void afterWorldClosed(CoverageContext context) throws Exception {
        if (retired) return;
        context.requireOwner();
        require(context.minecraft.world == null && closed, "Native world readers must stop before nested plan retirement");
        int plans = models.retainedPlans.size();
        models.close();
        retired = true;
        if (!finished) return;
        int atlas = context.minecraft.getTextureManager().getTexture(TextureMap.LOCATION_BLOCKS_TEXTURE).getGlTextureId();
        boolean borrowedAlive = GL11.glIsTexture(atlas);
        int glError = GL11.glGetError();
        result.put("plansCreated", plans); result.put("plansClosed", models.closedPlans);
        result.put("borrowedAtlasAlive", borrowedAlive); result.put("worldRetired", context.minecraft.world == null);
        result.put("activeContextEmpty", models.activeEmpty()); result.put("glError", glError);
        result.put("hashEncoding", "SHA-256 of top-left row-major RGBA bytes");
        context.data("contexts", result);
        context.observed("nestedCases", cases.size()); context.observed("nestedFaults", faults.size());
        context.observed("nestedTransformRows", 18); context.observed("nestedPlansClosed", models.closedPlans);
        context.observed("nestedModelGenerations", models.generations);
        checks(context, plans, borrowedAlive, glError);
    }

    @SuppressWarnings("unchecked")
    private void checks(CoverageContext context, int plans, boolean borrowedAlive, int glError) {
        List<Map<String, Object>> traces = cases.stream().flatMap(row -> ((List<Map<String, Object>>) row.get("transactions")).stream()).toList();
        Map<String, Object> empty = ((List<Map<String, Object>>) cases.getFirst().get("transactions")).getFirst();
        Map<String, Object> selectedA = ((List<Map<String, Object>>) cases.get(1).get("transactions")).getFirst();
        Map<String, Object> selectedB = ((List<Map<String, Object>>) cases.get(2).get("transactions")).getFirst();
        Map<String, Object> firstFault = (Map<String, Object>) faults.get(0).get("transaction");
        Map<String, Object> secondFault = (Map<String, Object>) faults.get(1).get("transaction");
        context.check("native_contexts", cases.stream().map(row -> row.get("caseId")).toList().equals(CASES) && traces.size() == 9,
            "Seven exact native GUI/player-held/dropped contexts with both held hands and capture-frame transactions");
        context.check("override_empty", number(empty, "selectedModelId") == 0 && eventCount(empty, "override_enter") == 0
            && eventCount(empty, "selected_quads") == 0 && bucketOrder(empty, "stored_quads"), "Empty selection skips resolution and selected emission while retaining the stored frame");
        context.check("override_a_b", number(selectedA, "selectedModelId") != number(selectedB, "selectedModelId")
            && eventCount(selectedA, "override_return") == 1 && eventCount(selectedB, "override_return") == 1,
            "Actual public native override callback selects distinct A and B models");
        context.check("draw_order", traces.stream().allMatch(NestedItemsScenario::ordered), "Native seven-bucket selected emission completes before the retained original model");
        context.check("outer_transform_only", traces.stream().allMatch(row -> number(row, "innerPerspectiveCalls") == 0),
            "Native tool transform belongs to the outer composition; selected and retained draws do not reapply a perspective");
        Map<String, Object> transforms = (Map<String, Object>) result.get("transforms");
        context.check("native_tool_transforms", ((List<?>) transforms.get("rows")).size() == 18 && yes(transforms, "stateRestored")
            && yes(transforms, "returnedSameModels"),
            "Nine native tool perspectives and both mirroring choices retain raw matrices for independent JSON-derived reconciliation");
        var resources = (Map<String, Object>) result.get("resources");
        context.check("native_tool_sources", ((List<?>) resources.get("entries")).size() == 3
            && resources.get("terminalParent").equals("builtin/generated"), "Fixture child and native handheld/generated source resources retained with exact UTF-8 bytes and hashes");
        context.check("gui_pixels", guiStateClean && cases.stream().filter(row -> row.get("host").equals("gui")).count() == 4
            && cases.stream().filter(row -> row.get("host").equals("gui")).allMatch(row -> yes((Map<String, Object>) row.get("regions"), "matches"))
            && faults.stream().allMatch(row -> yes((Map<String, Object>) row.get("regions"), "matches")),
            "Actual GUI capture regions retain selected A/B, stored-only and stored-last overlap evidence for independent reconciliation");
        context.check("override_failure", firstFault.get("exceptionStage").equals("override") && eventCount(firstFault, "override_throw") == 1
            && eventCount(firstFault, "selected_quads") == 0 && eventCount(firstFault, "stored_quads") == 0 && yes(firstFault, "contextEmpty")
            && number((Map<String, Object>) faults.get(0).get("capture"), "foregroundPixels") == 0,
            "Native resolver exception stops both component draws and clears the temporary composition context");
        context.check("post_selected_failure", secondFault.get("exceptionStage").equals("post_selected")
            && eventCount(secondFault, "selected_end") == 1 && bucketOrder(secondFault, "selected_quads")
            && eventCount(secondFault, "stored_quads") == 0 && yes(secondFault, "contextEmpty"),
            "Failure after native selected rendering returns leaves selected-only output and clears temporary state");
        context.check("next_unrelated", nextDraws.size() == 9 && nextDraws.stream().allMatch(row -> yes(row, "equal") && number(row, "differingPixels") == 0),
            "Every actual context and both faults are followed by identical native vanilla stone pixels within the configured FBO");
        context.check("borrowed_cleanup", guiStateClean && clean((Map<String, Object>) result.get("baseline"))
            && faults.stream().allMatch(row -> clean((Map<String, Object>) row.get("capture"))) && nextDraws.stream().allMatch(NestedItemsScenario::clean),
            "Declared borrowed GUI state, lighting, client arrays, atlas filters and zLevel restored; owned framebuffer resources deleted");
        context.check("resource_reload", models.generations == initialGeneration + 1,
            "Actual resource refresh installs new selected and retained model identities before the final GUI draw");
        context.check("plan_retirement", plans == models.generations * 3 && models.closedPlans == plans,
            "Three owned CPU plans per atlas generation retired after native world teardown");
        context.check("borrowed_atlas", borrowedAlive, "Retiring nested CPU plans leaves the native borrowed atlas alive");
        context.check("context_empty", models.activeEmpty() && traces.stream().allMatch(row -> yes(row, "contextEmpty")),
            "No represented selected or outer item survives successful or exceptional dispatch");
        context.check("gl_error", glError == GL11.GL_NO_ERROR, "No pending GL error after nested fixture cleanup and world teardown");
    }

    @SuppressWarnings("unchecked") private static List<Map<String, Object>> events(Map<String, Object> trace) {
        return (List<Map<String, Object>>) trace.get("events");
    }
    private static long eventCount(Map<String, Object> trace, String event) {
        return events(trace).stream().filter(row -> row.get("event").equals(event)).count();
    }
    private static int eventIndex(Map<String, Object> trace, String event) {
        var events = events(trace);
        for (int index = 0; index < events.size(); index++) if (events.get(index).get("event").equals(event)) return index;
        return -1;
    }
    private static boolean bucketOrder(Map<String, Object> trace, String event) {
        return events(trace).stream().filter(row -> row.get("event").equals(event)).map(row -> row.get("bucket")).toList().equals(BUCKETS);
    }
    private static boolean ordered(Map<String, Object> trace) {
        if (!bucketOrder(trace, "stored_quads") || eventCount(trace, "stored_end") != 1) return false;
        if (number(trace, "selection") == 0) return eventCount(trace, "override_enter") == 0 && eventCount(trace, "selected_begin") == 0;
        return bucketOrder(trace, "selected_quads") && eventCount(trace, "override_enter") == 1 && eventCount(trace, "override_return") == 1
            && eventIndex(trace, "override_enter") < eventIndex(trace, "override_return")
            && eventIndex(trace, "override_return") < eventIndex(trace, "selected_begin")
            && eventIndex(trace, "selected_begin") < eventIndex(trace, "selected_end")
            && eventIndex(trace, "selected_end") < eventIndex(trace, "stored_begin")
            && eventIndex(trace, "stored_begin") < eventIndex(trace, "stored_end");
    }
    @SuppressWarnings("unchecked") private static boolean nativeCaller(Map<String, Object> trace, String requiredClass) {
        return events(trace).stream().filter(event -> event.get("event").equals("outer_enter"))
            .flatMap(event -> ((List<Map<String, Object>>) event.get("nativeStack")).stream())
            .anyMatch(frame -> frame.get("class").equals(requiredClass));
    }
    private static String itemId(ItemStack stack) { return stack.isEmpty() ? "empty" : stack.getItem().getRegistryName().toString(); }
    private static boolean yes(Map<String, Object> values, String key) { return Boolean.TRUE.equals(values.get(key)); }
    private static long number(Map<String, Object> values, String key) { return ((Number) values.get(key)).longValue(); }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
    private static boolean clean(Map<String, Object> row) {
        return List.of("stateRestored", "clientArraysRestored", "lightingRestored", "zLevelRestored", "atlasFiltersRestored",
            "framebufferDeleted", "textureDeleted", "depthBufferDeleted").stream().allMatch(key -> yes(row, key));
    }
    private static Map<String, Object> imageEvidence(BufferedImage image) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            int argb = image.getRGB(x, y);
            hash.update((byte) (argb >>> 16)); hash.update((byte) (argb >>> 8)); hash.update((byte) argb); hash.update((byte) (argb >>> 24));
        }
        var samples = new ArrayList<Map<String, Object>>();
        for (int y : new int[]{image.getHeight() / 4, image.getHeight() / 2, image.getHeight() * 3 / 4}) {
            for (int x : new int[]{image.getWidth() / 4, image.getWidth() / 2, image.getWidth() * 3 / 4}) {
                samples.add(Map.of("x", x, "y", y, "argb", Integer.toUnsignedLong(image.getRGB(x, y))));
            }
        }
        return Map.of("width", image.getWidth(), "height", image.getHeight(), "hash", HexFormat.of().formatHex(hash.digest()), "pixelSamples", samples);
    }

    /** Native Minecraft screen dispatch; no manually selected perspective substitutes for this route. */
    private final class ActualGuiScreen extends GuiScreen {
        @Override public boolean doesGuiPauseGame() { return false; }
        @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
            drawRect(0, 0, width, height, ItemPixelChecks.BACKGROUND);
            drawCenteredString(fontRenderer, "OrthLib nested item composition", width / 2, 20, 0xffffffff);
            CoverageState state = new CoverageState();
            ItemLighting lighting = new ItemLighting();
            float z = mc.getRenderItem().zLevel;
            var arraysBefore = ItemPixelChecks.clientArrays();
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
            int[] filtersBefore = ItemPixelChecks.filters();
            GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
            try {
                lighting.configure();
                GlStateManager.enableDepth(); GlStateManager.enableRescaleNormal(); GlStateManager.color(1, 1, 1, 1);
                GlStateManager.translate(width / 2f - 64, height / 2f - 64, 0);
                // Magnify GUI X/Y while retaining the native GUI camera's depth range.
                GlStateManager.scale(8, 8, 1);
                mc.getRenderItem().renderItemAndEffectIntoGUI(mc.player, models.stack(selection, false), 0, 0);
            } finally {
                mc.getRenderItem().zLevel = z;
                GL11.glPopClientAttrib();
                GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
                mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                int[] filtersAfter = ItemPixelChecks.filters();
                state.close(); lighting.close();
                var arraysAfter = ItemPixelChecks.clientArrays();
                boolean clean = state.restored() && lighting.restored() && arraysBefore.equals(arraysAfter)
                    && Arrays.equals(filtersBefore, filtersAfter);
                guiStateClean &= clean;
                lastGuiState = Map.of("stateRestored", state.restored(), "lightingRestored", lighting.restored(),
                    "clientArraysBefore", arraysBefore, "clientArraysAfter", arraysAfter,
                    "atlasFiltersBefore", filtersBefore, "atlasFiltersAfter", filtersAfter,
                    "zLevelBefore", z, "zLevelAfter", mc.getRenderItem().zLevel, "clean", clean);
            }
            guiFrames++;
        }
    }
}
