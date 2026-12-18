package dev.orthlib.verification.coverage.items;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageScenario;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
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
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Real native GUI, camera/held-layer and server-spawned dropped-item scenes. */
public final class ItemsScenario implements CoverageScenario {
    private static final List<String> HOSTS = List.of("first_person", "third_person", "dropped");
    private final ItemModels models = new ItemModels(this::perspective);
    private final List<Map<String, Object>> cases = new ArrayList<>();
    private final List<Map<String, Object>> nextDraws = new ArrayList<>();
    private final List<Map<String, Object>> ownedDraws = new ArrayList<>();
    private final Map<String, Map<String, Object>> witnesses = new LinkedHashMap<>();
    private final Map<String, Object> result = new LinkedHashMap<>();
    private CoverageContext context;
    private ItemPixelChecks pixels;
    private ActualGuiScreen screen;
    private CompletableFuture<Integer> operation;
    private String caseId;
    private String kind;
    private String host;
    private int readyTick = -1;
    private int phaseTick;
    private int sceneIndex = -1;
    private int droppedId = -1;
    private int initialGeneration;
    private int savedCamera;
    private float savedFov;
    private boolean savedBobbing, savedHideGui;
    private EnumHandSide savedMainHand;
    private boolean settingsSaved, running, finished, closed, retired;
    private boolean guiStateClean = true;
    private Map<String, Object> lastGuiState = Map.of();
    private int guiFrames;
    private int guiFrameStart;
    private long worldIdentity;

    @Override public String group() { return "items"; }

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
        return Math.abs(context.minecraft.player.posX - .5) < .1
            && Math.abs(context.minecraft.player.posY - 5) < .1
            && Math.abs(context.minecraft.player.posZ + 4.5) < .1;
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
        worldIdentity = Integer.toUnsignedLong(System.identityHashCode(context.minecraft.world));
        models.installTint();
        initialGeneration = models.generations;
        result.put("schemaVersion", 1);
        result.put("scope", "bounded native item routes; no consumer migration or full-pack qualification");
        result.put("worldIdentity", worldIdentity);
        result.put("attributes", models.validateAttributes());
        result.put("initialGeneration", initialGeneration);
        pixels = new ItemPixelChecks(context);
        saveOwned("next_baseline", pixels.baseline());
        result.put("baseline", withCapture("next_baseline", pixels.baseline().evidence()));
        result.put("transforms", pixels.transforms(models.models, (ignored, type) -> ItemModels.expectedMatrix(type)));
        ItemStack tintStack = models.stack("facade");
        result.put("tints", pixels.tints(tintStack, models.models.get("facade"), argb -> ItemModels.setArgb(tintStack, argb),
            () -> models.tintCallbacks));
        for (String name : List.of("tint_a", "tint_b")) {
            ItemModels.setArgb(tintStack, name.equals("tint_a") ? 0xff3791cd : 0xffd26327);
            try (var capture = pixels.gui(tintStack)) { saveOwned(name, capture); }
            next(name);
        }
        builtinCases();
        running = true;
        gui("gui");
    }

    private void builtinCases() throws Exception {
        var rows = new ArrayList<Map<String, Object>>();
        for (String policy : List.of("builtin", "fast", "invalid", "exception")) {
            ItemStack stack = models.stack("builtin");
            if (policy.equals("fast")) ItemModels.flag(stack, "fast");
            if (policy.equals("invalid")) ItemModels.flag(stack, "invalid");
            if (policy.equals("exception")) ItemModels.flag(stack, "throw");
            int calls = models.builtin.calls, fast = models.builtin.fastCalls;
            int invalid = models.builtin.invalidCalls, thrown = models.builtin.thrown;
            try (var capture = pixels.gui(stack, policy.equals("exception") ? ItemModels::causedByInjection : null)) {
                String name = "fbo_" + policy;
                saveOwned(name, capture);
                var row = new LinkedHashMap<String, Object>(withCapture(name, capture.evidence()));
                row.put("policy", policy); row.put("callsDelta", models.builtin.calls - calls);
                row.put("fastDelta", models.builtin.fastCalls - fast);
                row.put("invalidDelta", models.builtin.invalidCalls - invalid);
                row.put("thrownDelta", models.builtin.thrown - thrown);
                row.put("activeEmpty", models.builtin.active.isEmpty());
                rows.add(row);
            }
            next(policy);
        }
        result.put("builtin", rows);
    }

    private void gui(String id) {
        caseId = id; host = "gui"; kind = "all";
        witnesses.clear(); readyTick = context.ticks(); phaseTick = readyTick;
        guiFrameStart = guiFrames;
        screen = new ActualGuiScreen();
        context.minecraft.gameSettings.thirdPersonView = 0;
        context.minecraft.displayGuiScreen(screen);
    }

    private void scene(int index) {
        sceneIndex = index;
        kind = ItemModels.KINDS.get(index / HOSTS.size()); host = HOSTS.get(index % HOSTS.size());
        caseId = kind + "_" + host;
        witnesses.clear(); readyTick = -1; phaseTick = context.ticks();
        context.minecraft.displayGuiScreen(null);
        context.minecraft.gameSettings.thirdPersonView = host.equals("third_person") ? 2 : 0;
        context.minecraft.gameSettings.hideGUI = false;
        String selectedKind = kind, selectedHost = host;
        int oldDrop = droppedId;
        droppedId = -1;
        operation = context.server((world, player) -> {
            if (oldDrop >= 0 && world.getEntityByID(oldDrop) != null) world.getEntityByID(oldDrop).setDead();
            player.connection.setPlayerLocation(.5, 5, -4.5, 0, selectedHost.equals("dropped") ? 5 : 0);
            if (selectedHost.equals("dropped")) {
                player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
                player.setHeldItem(EnumHand.OFF_HAND, ItemStack.EMPTY);
                EntityItem dropped = new EntityItem(world, .5, 6.1, -1, models.stack(selectedKind));
                dropped.setNoGravity(true); dropped.setInfinitePickupDelay(); dropped.setNoDespawn();
                dropped.motionX = dropped.motionY = dropped.motionZ = 0;
                dropped.hoverStart = 0;
                if (!world.spawnEntity(dropped)) throw new IllegalStateException("Native item spawn rejected");
                player.inventoryContainer.detectAndSendChanges();
                return dropped.getEntityId();
            }
            player.setHeldItem(EnumHand.MAIN_HAND, models.stack(selectedKind));
            player.setHeldItem(EnumHand.OFF_HAND, models.stack(selectedKind));
            player.inventoryContainer.detectAndSendChanges();
            return -1;
        });
    }

    @Override public boolean frame(CoverageContext context) throws Exception {
        if (finished) return true;
        if (context.ticks() - phaseTick > 400) throw new IllegalStateException("Native item scene timed out: " + caseId + " " + witnesses);
        if (!host.equals("gui")) {
            if (!operation.isDone()) return false;
            droppedId = operation.join();
            boolean ready;
            if (host.equals("dropped")) {
                ready = context.minecraft.world.getEntityByID(droppedId) instanceof EntityItem entity
                    && entity.getItem().getItem() == models.items.get(kind);
            } else {
                ready = context.minecraft.player.getHeldItemMainhand().getItem() == models.items.get(kind)
                    && context.minecraft.player.getHeldItemOffhand().getItem() == models.items.get(kind);
            }
            if (!ready) return false;
            if (readyTick < 0) { readyTick = context.ticks(); witnesses.clear(); }
        }
        if (context.ticks() - readyTick < 24 || !hasWitnesses()) return false;
        if (host.equals("gui") && guiFrames - guiFrameStart < 24) return false;
        recordCase();
        next(caseId);
        if (caseId.equals("gui_reload")) {
            running = false; finished = true;
            result.put("cases", cases); result.put("nextDraws", nextDraws); result.put("ownedDraws", ownedDraws);
            result.put("finalGeneration", models.generations); result.put("guiFrames", guiFrames);
            result.put("guiStateClean", guiStateClean);
            result.put("postReloadAttributes", models.validateAttributes());
            return true;
        }
        if (sceneIndex < 8) { scene(sceneIndex + 1); return false; }
        context.minecraft.displayGuiScreen(null);
        // The actual resource manager retires the old atlas and calls this fixture's ModelBakeEvent.
        context.minecraft.refreshResources();
        if (models.generations != initialGeneration + 1) throw new IllegalStateException("Expected one real item resource rebake");
        gui("gui_reload");
        return false;
    }

    private boolean hasWitnesses() {
        if (host.equals("gui")) return List.of("machine", "pipe", "facade", "builtin").stream()
            .allMatch(model -> witnesses.containsKey(model + ":GUI"));
        if (host.equals("dropped")) return witnesses.containsKey(kind + ":GROUND");
        String prefix = host.equals("first_person") ? "FIRST_PERSON_" : "THIRD_PERSON_";
        return witnesses.containsKey(kind + ":" + prefix + "RIGHT_HAND")
            && witnesses.containsKey(kind + ":" + prefix + "LEFT_HAND");
    }

    private void perspective(String model, TransformType transform) {
        if (!running || context == null || caseId == null) return;
        String requiredClass = switch (host) {
            case "gui" -> ActualGuiScreen.class.getName();
            case "first_person" -> "net.minecraft.client.renderer.ItemRenderer";
            case "third_person" -> "net.minecraft.client.renderer.entity.layers.LayerHeldItem";
            case "dropped" -> "net.minecraft.client.renderer.entity.RenderEntityItem";
            default -> throw new IllegalStateException("Unknown native item host");
        };
        boolean correctTransform = switch (host) {
            case "gui" -> transform == TransformType.GUI;
            case "first_person" -> transform == TransformType.FIRST_PERSON_RIGHT_HAND || transform == TransformType.FIRST_PERSON_LEFT_HAND;
            case "third_person" -> transform == TransformType.THIRD_PERSON_RIGHT_HAND || transform == TransformType.THIRD_PERSON_LEFT_HAND;
            case "dropped" -> transform == TransformType.GROUND;
            default -> false;
        };
        if (!correctTransform || (!kind.equals("all") && !kind.equals(model))) return;
        String key = model + ":" + transform.name();
        if (witnesses.containsKey(key)) return;
        List<Map<String, Object>> stack = StackWalker.getInstance().walk(frames -> frames.limit(30)
            .map(frame -> Map.<String, Object>of("class", frame.getClassName(), "method", frame.getMethodName())).toList());
        if (stack.stream().noneMatch(frame -> frame.get("class").equals(requiredClass))) return;
        var witness = new LinkedHashMap<String, Object>();
        witness.put("model", model); witness.put("transform", transform.name());
        witness.put("requiredClass", requiredClass); witness.put("stack", stack);
        witness.put("tick", context.ticks()); witness.put("frame", context.frames());
        witness.put("generation", models.generations); witness.put("ownerThread", context.minecraft.isCallingFromMinecraftThread());
        witnesses.put(key, witness);
    }

    private void recordCase() throws Exception {
        var player = context.minecraft.player;
        var row = new LinkedHashMap<String, Object>();
        row.put("caseId", caseId); row.put("model", kind); row.put("host", host);
        row.put("cameraMode", context.minecraft.gameSettings.thirdPersonView);
        row.put("worldIdentity", Integer.toUnsignedLong(System.identityHashCode(context.minecraft.world)));
        row.put("generation", models.generations); row.put("ticksWaited", context.ticks() - readyTick);
        row.put("witnesses", new ArrayList<>(witnesses.values()));
        row.put("mainHandItem", itemId(player.getHeldItemMainhand()));
        row.put("offHandItem", itemId(player.getHeldItemOffhand()));
        row.put("primaryHand", player.getPrimaryHand().name());
        row.put("playerPosition", new double[]{player.posX, player.posY, player.posZ});
        row.put("playerAngles", new float[]{player.rotationYaw, player.rotationPitch});
        row.put("entityId", host.equals("dropped") ? droppedId : -1);
        if (host.equals("gui")) {
            row.put("guiState", lastGuiState);
            row.put("nativeGuiFrames", guiFrames - guiFrameStart);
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
            row.put("capture", "screenshots/items-" + caseId + ".png");
            row.put("width", image.getWidth()); row.put("height", image.getHeight());
            row.put("hash", imageHash(image)); row.put("pixelSamples", samples(image));
        } finally { image.flush(); }
        cases.add(row);
    }

    private static String itemId(ItemStack stack) { return stack.isEmpty() ? "empty" : stack.getItem().getRegistryName().toString(); }

    private void next(String id) throws Exception {
        try (var capture = pixels.compareNext(id)) {
            String name = "next_" + id;
            context.saveImage(name, capture.image());
            nextDraws.add(withCapture(name, capture.evidence()));
        }
    }

    private void saveOwned(String name, ItemPixelChecks.Capture capture) throws Exception {
        context.saveImage(name, capture.image());
        ownedDraws.add(withCapture(name, capture.evidence()));
    }

    private static Map<String, Object> withCapture(String name, Map<String, Object> values) {
        var row = new LinkedHashMap<>(values); row.put("capture", "screenshots/items-" + name + ".png"); return row;
    }

    @Override public void close(CoverageContext context) {
        if (closed) return;
        closed = true; running = false;
        if (context.minecraft.currentScreen instanceof ActualGuiScreen) context.minecraft.displayGuiScreen(null);
        if (settingsSaved) {
            var settings = context.minecraft.gameSettings;
            settings.thirdPersonView = savedCamera; settings.fovSetting = savedFov;
            settings.viewBobbing = savedBobbing; settings.hideGUI = savedHideGui; settings.mainHand = savedMainHand;
        }
        if (pixels != null) pixels.close();
    }

    @Override public void afterWorldClosed(CoverageContext context) throws Exception {
        if (retired) return;
        retired = true;
        int plans = models.retainedPlans.size();
        models.close();
        if (!finished) return;
        int atlas = context.minecraft.getTextureManager().getTexture(TextureMap.LOCATION_BLOCKS_TEXTURE).getGlTextureId();
        boolean borrowedAlive = GL11.glIsTexture(atlas);
        int glError = GL11.glGetError();
        result.put("plansCreated", plans); result.put("plansClosed", models.closedPlans);
        result.put("borrowedAtlasAlive", borrowedAlive); result.put("worldRetired", context.minecraft.world == null);
        result.put("activeItemContextEmpty", models.builtin.active.isEmpty()); result.put("glError", glError);
        result.put("hashEncoding", "SHA-256 of top-left row-major RGBA bytes");
        context.data("contexts", result);
        context.observed("itemCases", cases.size()); context.observed("itemTransformRows", 54);
        context.observed("itemPlansClosed", models.closedPlans); context.observed("itemModelGenerations", models.generations);
        checks(context, borrowedAlive, plans, glError);
    }

    @SuppressWarnings("unchecked")
    private void checks(CoverageContext context, boolean borrowedAlive, int plans, int glError) {
        Map<String, Object> transforms = (Map<String, Object>) result.get("transforms");
        Map<String, Object> tints = (Map<String, Object>) result.get("tints");
        List<Map<String, Object>> builtins = (List<Map<String, Object>>) result.get("builtin");
        context.check("baked_attributes", models.models.size() == 4, "Three six-face native ITEM models plus per-item built-in dispatch model; raw attributes retained");
        context.check("transform_matrix", ((Number) transforms.get("rowsCount")).intValue() == 54
            && ((Number) transforms.get("maxError")).doubleValue() <= ItemPixelChecks.MATRIX_TOLERANCE
            && yes(transforms, "returnedSameModels") && yes(transforms, "stateRestored"), "All nine native perspective transforms, both handedness values, three models");
        context.check("tint_provider", yes(tints, "allColorsMatch") && ((Number) tints.get("callbacksDelta")).intValue() == 12,
            "Actual native RenderItem tint provider, two sequential logical ARGB colors, 24 ITEM vertices each");
        context.check("tint_immutable", yes(tints, "quadUnchanged"), "Borrowed source vertex arrays equal before and after native tint emission");
        context.check("builtin_dispatch", integer(builtins.get(0), "callsDelta") == 1 && integer(builtins.get(0), "foregroundPixels") > 100,
            "Actual per-item TileEntityItemStackRenderer selected by native built-in model route");
        context.check("builtin_fast", integer(builtins.get(1), "callsDelta") == 1 && integer(builtins.get(1), "fastDelta") == 1
            && !builtins.get(0).get("hash").equals(builtins.get(1).get("hash")), "Optional consumer-owned fast mesh adds visible output");
        context.check("builtin_invalid", integer(builtins.get(2), "invalidDelta") == 1 && integer(builtins.get(2), "foregroundPixels") == 0,
            "Invalid represented stack admitted to native renderer, rejected before item context or mesh work");
        context.check("builtin_exception", integer(builtins.get(3), "thrownDelta") == 1 && yes(builtins.get(3), "expectedFailureCaught")
            && builtins.stream().allMatch(row -> yes(row, "activeEmpty")), "Injected post-draw failure clears consumer item context through finally");
        boolean cleanup = ownedDraws.stream().allMatch(ItemsScenario::clean) && nextDraws.stream().allMatch(ItemsScenario::clean);
        context.check("borrowed_cleanup", cleanup && guiStateClean, "Declared GL state, client arrays, lighting, atlas filters and native GUI zLevel restored");
        context.check("next_unrelated", nextDraws.size() == 17 && nextDraws.stream().allMatch(row -> yes(row, "equal") && integer(row, "differingPixels") == 0),
            "Each of eleven actual contexts and six supplementary cases followed by identical native vanilla stone pixels");
        context.check("actual_gui", cases.stream().filter(row -> row.get("host").equals("gui")).count() == 2 && guiFrames >= 48,
            "Actual native GuiScreen drew all fixture models before and after resource reload");
        context.check("actual_first_person", count("first_person") == 3, "Actual player first-person ItemRenderer; both held hands witnessed for each model");
        context.check("actual_third_person", count("third_person") == 3, "Actual player third-person LayerHeldItem; both held hands witnessed for each model");
        context.check("actual_dropped", count("dropped") == 3, "Actual server-spawned EntityItem consumed by native RenderEntityItem");
        context.check("actual_inventory", cases.size() == 11 && new LinkedHashSet<>(cases.stream().map(row -> row.get("caseId")).toList()).size() == 11,
            "Exact eleven distinct native case IDs; direct transform calls cannot satisfy host witnesses");
        context.check("resource_reload", models.generations == initialGeneration + 1, "Actual Minecraft resource refresh rebaked the registered item models");
        context.check("plan_retirement", plans == models.generations * 4 && models.closedPlans == plans && context.minecraft.world == null,
            "All four plans per generation retired after native world teardown");
        context.check("borrowed_atlas", borrowedAlive, "Host atlas still exists after owned model retirement");
        context.check("context_empty", models.builtin.active.isEmpty(), "No represented item survives normal, invalid or exceptional dispatch");
        context.check("gl_error", glError == GL11.GL_NO_ERROR, "No pending GL error after declared item state restoration and teardown");
    }

    private long count(String host) { return cases.stream().filter(row -> row.get("host").equals(host)).count(); }
    private static boolean yes(Map<String, Object> values, String key) { return Boolean.TRUE.equals(values.get(key)); }
    private static int integer(Map<String, Object> values, String key) { return ((Number) values.get(key)).intValue(); }
    private static boolean clean(Map<String, Object> row) {
        return List.of("stateRestored", "clientArraysRestored", "lightingRestored", "zLevelRestored", "atlasFiltersRestored",
            "framebufferDeleted", "textureDeleted", "depthBufferDeleted").stream().allMatch(key -> yes(row, key));
    }

    private static String imageHash(BufferedImage image) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            int argb = image.getRGB(x, y);
            digest.update((byte) (argb >>> 16)); digest.update((byte) (argb >>> 8));
            digest.update((byte) argb); digest.update((byte) (argb >>> 24));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static List<Map<String, Object>> samples(BufferedImage image) {
        var rows = new ArrayList<Map<String, Object>>();
        for (int y : new int[]{image.getHeight() / 4, image.getHeight() / 2, image.getHeight() * 3 / 4}) {
            for (int x : new int[]{image.getWidth() / 4, image.getWidth() / 2, image.getWidth() * 3 / 4}) {
                rows.add(Map.of("x", x, "y", y, "argb", Integer.toUnsignedLong(image.getRGB(x, y))));
            }
        }
        return rows;
    }

    /** Invoked by Minecraft's actual screen pass; this is not a manually selected perspective enum. */
    private final class ActualGuiScreen extends GuiScreen {
        @Override public boolean doesGuiPauseGame() { return false; }
        @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
            drawRect(0, 0, width, height, 0xff1f2b3b);
            drawCenteredString(fontRenderer, "OrthLib native item contexts", width / 2, 20, 0xffffffff);
            CoverageState state = new CoverageState();
            ItemLighting lighting = new ItemLighting();
            float z = mc.getRenderItem().zLevel;
            var arraysBefore = ItemPixelChecks.clientArrays();
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
            int[] filtersBefore = ItemPixelChecks.filters();
            int[] filtersAfter;
            GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
            try {
                lighting.configure();
                GlStateManager.enableDepth(); GlStateManager.enableRescaleNormal();
                GlStateManager.color(1, 1, 1, 1);
                List<String> names = List.of("machine", "pipe", "facade", "builtin");
                for (int i = 0; i < names.size(); i++) {
                    GlStateManager.pushMatrix();
                    try {
                        GlStateManager.translate(width / 2f - 128 + i * 64, height / 2f - 24, 0);
                        GlStateManager.scale(3, 3, 3);
                        mc.getRenderItem().renderItemAndEffectIntoGUI(mc.player, models.stack(names.get(i)), 0, 0);
                    } finally { GlStateManager.popMatrix(); }
                }
            } finally {
                mc.getRenderItem().zLevel = z;
                GL11.glPopClientAttrib();
                GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
                mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                filtersAfter = ItemPixelChecks.filters();
                state.close(); lighting.close();
                var arraysAfter = ItemPixelChecks.clientArrays();
                boolean clean = state.restored() && lighting.restored() && arraysBefore.equals(arraysAfter)
                    && java.util.Arrays.equals(filtersBefore, filtersAfter);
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
