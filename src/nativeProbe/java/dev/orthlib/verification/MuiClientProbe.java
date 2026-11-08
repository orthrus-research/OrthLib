package dev.orthlib.verification;

import dev.orthlib.api.presentation.StyleToken;
import dev.orthlib.api.presentation.VisualModule;
import dev.orthlib.api.presentation.VisualSlot;
import dev.orthlib.client.presentation.MinecraftImages;
import dev.orthlib.client.presentation.ResourceFailures;
import dev.orthlib.client.presentation.VisualResourceService;
import dev.orthlib.integration.mui.MuiPresentation;

import com.cleanroommc.modularui.api.IThemeApi;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.drawable.Rectangle;
import com.cleanroommc.modularui.factory.ClientGUI;
import com.cleanroommc.modularui.screen.ClientScreenHandler;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.ModularScreen;
import com.cleanroommc.modularui.widget.Widget;

import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.ResourcePackRepository;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.fml.client.FMLClientHandler;
import net.minecraftforge.fml.common.Loader;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;

/** A consumer-owned panel exercising the actual adapter, resource manager, texture manager and framebuffer. */
public final class MuiClientProbe extends ClientProbe {
    private static final String SLOT = "orthlib_native:panel";
    private static final String COLOR = "orthlib_native:label";
    private static final String PACK = "orthlib-native-fixture";
    private static final int INITIAL = 0xFFB43828;
    private static final int UPDATED = 0xFF2476B4;
    private static final int BADGE = 0xFFE4BD40;
    private static final int FALLBACK = 0xFF432658;
    private static final int INITIAL_COLOR = 0xFF55C3F0;
    private static final int UPDATED_COLOR = 0xFF80E0A0;
    private static final int COLOR_FALLBACK = 0xFFDDDDDD;
    private final Runnable requireThread = () -> {
        if (!minecraft.isCallingFromMinecraftThread()) throw new IllegalStateException("Native client thread required");
    };
    private final ResourceFailures failures = new ResourceFailures(failure -> { });
    private final MinecraftImages images = new MinecraftImages(minecraft::getResourceManager, requireThread, failures);
    private final VisualResourceService resources = new VisualResourceService(new ResourceLocation("orthlib_native:presentation"),
        Set.of("probe"), requireThread, images, failures);
    private final List<ResourcePackRepository.Entry> previousPacks;
    private final Path pack;
    private AutoCloseable lease;
    private MuiPresentation binding;
    private IntSupplier color;
    private ModularPanel panel;
    private ModularScreen screen;
    private int stage;
    private int opened;
    private int closed;
    private long epochBefore;
    private int previousScale;
    private boolean selected;

    public MuiClientProbe() throws IOException {
        super();
        previousPacks = List.copyOf(minecraft.getResourcePackRepository().getRepositoryEntries());
        previousScale = minecraft.gameSettings.guiScale;
        Path packs = minecraft.getResourcePackRepository().getDirResourcepacks().toPath().toAbsolutePath().normalize();
        if (!packs.startsWith(minecraft.gameDir.toPath().toAbsolutePath().normalize())) {
            throw new IllegalStateException("Resource-pack directory is outside this isolated client");
        }
        pack = packs.resolve(PACK);
        if (Files.exists(pack)) throw new IllegalStateException("Fresh native fixture pack already exists");
    }

    @Override
    protected void advance() throws Exception {
        switch (stage++) {
            case 0 -> initialize();
            case 1 -> {
                requireOpen();
                check("initial_binding", binding.resolveImage(SLOT) != null && images.cachedImages() == 1,
                    "The native PNG passed validation and one validation result is cached");
                check("named_region", binding.resolveRegion(SLOT, "badge") != null,
                    "The approved named image region resolves through the measured slot contract");
                check("initial_style", color.getAsInt() == INITIAL_COLOR, "Native text uses the registered style value");
                pixels("01-initial.png", INITIAL, INITIAL_COLOR, true);
                epochBefore = resources.epoch();
                manifests("orthlib_native:textures/updated.png", "#80E0A0");
                reloadManifests();
                check("manifest_reload_invalidates_cache", resources.epoch() > epochBefore && images.cachedImages() == 0,
                    "A targeted manifest reload advances the epoch and invalidates image validation before drawing");
                settle();
            }
            case 2 -> {
                requireOpen();
                check("open_panel_retained", opened == 1 && closed == 0, "Reload updates the existing consumer panel");
                check("reloaded_binding", binding.resolveImage(SLOT) != null && binding.resolveImage(SLOT).location()
                    .equals(new ResourceLocation("orthlib_native:textures/updated.png")), "The retained drawable resolves the new image");
                check("reloaded_style", color.getAsInt() == UPDATED_COLOR, "The retained color supplier resolves the new style");
                pixels("02-manifest-reload.png", UPDATED, UPDATED_COLOR, true);
                writePng(pack.resolve("assets/orthlib_native/textures/updated.png"), 16, 16, 0xFF406C38);
                FMLClientHandler.instance().refreshResources(type -> true);
                settle();
            }
            case 3 -> {
                requireOpen();
                pixels("03-texture-reload.png", 0xFF406C38, UPDATED_COLOR, true);
                check("native_texture_reload", opened == 1 && closed == 0,
                    "Actual native texture reload replaces changed PNG bytes while the panel stays open");
                manifests("orthlib_native:textures/absent.png", "#80E0A0");
                reloadManifests();
                settle();
            }
            case 4 -> {
                check("missing_image_fallback", binding.resolveImage(SLOT) == null
                    && failures.recent().stream().anyMatch(f -> f.kind() == ResourceFailures.Kind.ABSENT),
                    "A missing image selects the supplied native fallback with an absent-resource diagnostic");
                pixels("04-missing-fallback.png", FALLBACK, UPDATED_COLOR, false);
                writeText("assets/orthlib_native/presentation/themes/probe.json", "{\"format\":1,");
                reloadManifests();
                settle();
            }
            case 5 -> {
                check("malformed_manifest_fallback", binding.resolveImage(SLOT) == null
                    && failures.recent().stream().anyMatch(f -> f.kind() == ResourceFailures.Kind.INVALID_FORMAT),
                    "Malformed image bindings are rejected with a bounded invalid-format diagnostic");
                check("independent_style_fallback", color.getAsInt() == UPDATED_COLOR,
                    "A rejected image manifest preserves the independently valid style manifest");
                pixels("05-malformed-fallback.png", FALLBACK, UPDATED_COLOR, false);
                manifests("orthlib_native:textures/corrupt.png", "#80E0A0");
                reloadManifests();
                settle();
            }
            case 6 -> {
                check("invalid_png_fallback", binding.resolveImage(SLOT) == null
                    && failures.recent().stream().anyMatch(f -> f.kind() == ResourceFailures.Kind.INVALID_FORMAT),
                    "Corrupt PNG bytes never become an admitted native texture binding");
                manifests("orthlib_native:textures/wrong-size.png", "#80E0A0");
                reloadManifests();
                settle();
            }
            case 7 -> {
                check("wrong_dimensions_fallback", binding.resolveImage(SLOT) == null
                    && failures.recent().stream().anyMatch(f -> f.kind() == ResourceFailures.Kind.DIMENSIONS),
                    "A decodable PNG with the wrong measured dimensions selects native fallback");
                manifests(null, "#80E0A0");
                reloadManifests();
                settle();
            }
            case 8 -> {
                check("explicit_null_native_fallback", binding.resolveImage(SLOT) == null,
                    "Explicit null bindings select the consumer's native fallback");
                pixels("06-explicit-null.png", FALLBACK, UPDATED_COLOR, false);
                manifests("orthlib_native:textures/initial.png", null);
                reloadManifests();
                settle();
            }
            case 9 -> {
                check("style_null_restores_default", color.getAsInt() == INITIAL_COLOR,
                    "An explicit null style restores the consumer's registered default");
                minecraft.gameSettings.guiScale = 3;
                ScaledResolution scaled = new ScaledResolution(minecraft);
                minecraft.currentScreen.setWorldAndResolution(minecraft, scaled.getScaledWidth(), scaled.getScaledHeight());
                settle();
            }
            case 10 -> {
                requireOpen();
                ScaledResolution scaled = new ScaledResolution(minecraft);
                var area = panel.getArea();
                check("native_resize", area.x >= 0 && area.y >= 0 && area.x + area.width <= scaled.getScaledWidth()
                    && area.y + area.height <= scaled.getScaledHeight(), "The consumer panel remains within the resized native viewport");
                pixels("07-resized.png", INITIAL, INITIAL_COLOR, true);
                check("unknown_theme_preserves_native", !binding.selectTheme(panel, "orthlib_native:absent"),
                    "Unknown theme selection is rejected through the public MUI adapter");
                String defaultTheme = IThemeApi.get().getDefaultTheme().getId();
                check("existing_native_theme", binding.selectTheme(panel, defaultTheme),
                    "A registered native MUI theme can be assigned to the consumer's own panel");
                screen.getPanelManager().closeTopPanel();
                settle();
            }
            case 11, 13, 15 -> {
                int cycle = (stage - 10) / 2;
                releaseRetiredOwnedStack();
                event("closed_panel", Map.of("opened", opened, "closed", closed,
                    "panelOpen", panel.isOpen(), "bindingAdmitted", binding.resolveImage(SLOT) != null,
                    "muiStack", ClientScreenHandler.getMuiStack().size()));
                check("native_close_" + cycle, closed == opened && !panel.isOpen() && binding.resolveImage(SLOT) == null,
                    "Native panel close releases the consumer binding exactly once");
                check("closed_color_fallback_" + cycle, color.getAsInt() == COLOR_FALLBACK,
                    "Retained color suppliers use native fallback after consumer disposal");
                check("mui_stack_released_" + cycle, ClientScreenHandler.getMuiStack().isEmpty(),
                    "Native MUI wrappers are released after the panel closes");
                binding.close();
                check("repeated_close_harmless_" + cycle, closed == opened,
                    "Repeated adapter close does not repeat the consumer's panel lifecycle");
                if (stage < 16) {
                    openPanel();
                    settle();
                } else {
                    var texture = minecraft.getTextureManager().getTexture(new ResourceLocation("orthlib_native:textures/initial.png"));
                    int nativeId = texture == null ? 0 : texture.getGlTextureId();
                    lease.close();
                    lease = null;
                    check("lease_releases_provider", resources.catalog().modules().isEmpty() && images.cachedImages() == 0,
                        "The host closes its provider lease and clears the owned validation cache");
                    check("borrowed_texture_preserved", nativeId > 0 && GL11.glIsTexture(nativeId),
                        "Closing the provider and bridge never deletes Minecraft's borrowed native texture");
                    capture("08-closed.png").flush();
                    finish();
                }
            }
            case 12, 14 -> {
                requireOpen();
                check("fresh_reopen_" + ((stage - 11) / 2), closed == opened - 1
                    && binding.resolveImage(SLOT) != null && ClientScreenHandler.getMuiStack().size() == 1,
                    "Reopening creates one fresh live consumer binding and one native wrapper");
                screen.getPanelManager().closeTopPanel();
                settle();
            }
            default -> throw new IllegalStateException("Unknown native presentation stage");
        }
    }

    private void initialize() throws Exception {
        check("orthlib_loaded", Loader.isModLoaded("orthlib"), "The packaged OrthLib mod completed native startup");
        check("exact_mui_version", Loader.isModLoaded("modularui")
            && Loader.instance().getIndexedModList().get("modularui").getVersion().equals("3.1.6"),
            "The selected official MUI 3.1.6 baseline completed native startup");
        writeText("pack.mcmeta", "{\"pack\":{\"pack_format\":3,\"description\":\"OrthLib native verification fixture\"}}");
        writePng(pack.resolve("assets/orthlib_native/textures/initial.png"), 16, 16, INITIAL);
        writePng(pack.resolve("assets/orthlib_native/textures/updated.png"), 16, 16, UPDATED);
        writePng(pack.resolve("assets/orthlib_native/textures/wrong-size.png"), 8, 8, INITIAL);
        writeText("assets/orthlib_native/textures/corrupt.png", "deliberately invalid PNG");
        manifests("orthlib_native:textures/initial.png", "#55C3F0");
        var repository = minecraft.getResourcePackRepository();
        repository.updateRepositoryEntriesAll();
        var selectedPacks = new ArrayList<>(previousPacks);
        selectedPacks.add(repository.getRepositoryEntriesAll().stream()
            .filter(entry -> entry.getResourcePackName().equals(PACK)).findFirst().orElseThrow());
        repository.setRepositories(selectedPacks);
        selected = true;
        FMLClientHandler.instance().refreshResources(type -> true);
        var module = new VisualModule("orthlib_native:module", "Native adapter verification", "Consumer-owned MUI panel",
            List.of(new VisualSlot(SLOT, "native_probe", null, 16, 16,
                List.of(new VisualSlot.Region("full", 0, 0, 16, 16), new VisualSlot.Region("badge", 8, 0, 8, 8)))),
            List.of(new StyleToken(COLOR, StyleToken.Kind.COLOR)));
        lease = resources.register(module, Map.of("probe", Map.of(SLOT, "orthlib_native:textures/initial.png", COLOR, "#55C3F0")));
        ((IReloadableResourceManager) minecraft.getResourceManager()).registerReloadListener(resources.reloadListener());
        minecraft.gameSettings.guiScale = 2;
        openPanel();
        settle();
    }

    private void openPanel() {
        binding = new MuiPresentation(resources, minecraft::getResourceManager, () -> "probe", requireThread);
        MuiPresentation ownedBinding = binding;
        color = binding.color(COLOR, COLOR_FALLBACK);
        IntSupplier ownedColor = color;
        panel = ModularPanel.defaultPanel("orthlib_native_probe", 300, 200)
            .background(binding.image(SLOT, new Rectangle().color(FALLBACK)));
        panel.child(IKey.str("OrthLib native presentation probe").color(ownedColor).asWidget().pos(16, 16));
        panel.child(new Widget<>().size(32, 16).pos(16, 44).background((context, x, y, width, height, theme) ->
            new Rectangle().color(ownedColor.getAsInt()).draw(context, x, y, width, height, theme)));
        panel.child(new Widget<>().size(32, 32).pos(16, 76)
            .background(binding.region(SLOT, "badge", new Rectangle().color(0xFF38444C))));
        screen = new ModularScreen("orthlib_native_probe", panel) {
            @Override
            public void onClose() {
                super.onClose();
                ownedBinding.close();
                closed++;
            }
        };
        opened++;
        ClientGUI.open(screen);
    }

    private void releaseRetiredOwnedStack() {
        var retained = ClientScreenHandler.getMuiStack();
        if (ModularScreen.getCurrent() != null || retained.isEmpty()) return;
        if (retained.stream().anyMatch(wrapper -> wrapper != screen.getScreenWrapper())) {
            throw new IllegalStateException("The fixture cannot dispose a foreign MUI screen");
        }
        // Minecraft substitutes GuiMainMenu before MUI 3.1.6 observes a null close, so its
        // main-menu wrapper stack needs the native cleanup branch. No public remove-stack
        // operation exists. Invoke only MUI's own handler, only for this consumer's retired
        // wrappers, without posting a global event or changing another mod's screen.
        new ClientScreenHandler().onGuiChange(new GuiOpenEvent(null));
    }

    private void requireOpen() throws IOException {
        if (ModularScreen.getCurrent() != screen || !panel.isOpen()) throw new IllegalStateException("Expected consumer panel is not live");
        event("panel", Map.of("opened", opened, "closed", closed, "epoch", resources.epoch(),
            "cachedImages", images.cachedImages(), "muiStack", ClientScreenHandler.getMuiStack().size()));
    }

    private void pixels(String name, int imageColor, int styleColor, boolean region) throws IOException {
        BufferedImage pixels = capture(name);
        try {
            ScaledResolution scaled = new ScaledResolution(minecraft);
            int factor = scaled.getScaleFactor();
            int x = panel.getArea().x;
            int y = panel.getArea().y;
            int background = pixels.getRGB((x + 220) * factor, (y + 150) * factor);
            int style = pixels.getRGB((x + 32) * factor, (y + 52) * factor);
            check("pixels_" + name.replace(".png", ""), sameRgb(background, imageColor) && sameRgb(style, styleColor),
                "Framebuffer background=" + Integer.toHexString(background) + ", style=" + Integer.toHexString(style));
            if (region) {
                int badge = pixels.getRGB((x + 32) * factor, (y + 92) * factor);
                check("region_pixels_" + name.replace(".png", ""), sameRgb(badge, BADGE),
                    "Framebuffer named region=" + Integer.toHexString(badge));
            }
        } finally {
            pixels.flush();
        }
    }

    private static boolean sameRgb(int actual, int expected) {
        return (actual & 0xFFFFFF) == (expected & 0xFFFFFF);
    }

    private void manifests(String image, String value) throws IOException {
        String imageJson = image == null ? "null" : "\"" + image + "\"";
        String valueJson = value == null ? "null" : "\"" + value + "\"";
        writeText("assets/orthlib_native/presentation/themes/probe.json",
            "{\"format\":1,\"theme\":\"probe\",\"images\":{\"" + SLOT + "\":" + imageJson + "}}");
        writeText("assets/orthlib_native/presentation/styles/probe.json",
            "{\"format\":1,\"theme\":\"probe\",\"values\":{\"" + COLOR + "\":" + valueJson + "}}");
    }

    private void reloadManifests() {
        FMLClientHandler.instance().refreshResources(type -> type == VisualResourceService.ResourceType.MANIFESTS);
    }

    private void writeText(String relative, String contents) throws IOException {
        Path target = pack.resolve(relative).normalize();
        if (!target.startsWith(pack)) throw new IllegalArgumentException("Fixture path escapes its owned pack");
        Files.createDirectories(target.getParent());
        Files.writeString(target, contents, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
    }

    private static void writePng(Path target, int width, int height, int base) throws IOException {
        Files.createDirectories(target.getParent());
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        try {
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                image.setRGB(x, y, x >= width / 2 && y < height / 2 ? BADGE : base);
            }
            if (!ImageIO.write(image, "png", target.toFile())) throw new IOException("No PNG encoder");
        } finally {
            image.flush();
        }
    }

    @Override
    protected void cleanup() throws Exception {
        if (binding != null) binding.close();
        if (lease != null) { lease.close(); lease = null; }
        if (selected) {
            minecraft.getResourcePackRepository().setRepositories(previousPacks);
            selected = false;
            FMLClientHandler.instance().refreshResources(type -> true);
        }
        minecraft.gameSettings.guiScale = previousScale;
    }
}
