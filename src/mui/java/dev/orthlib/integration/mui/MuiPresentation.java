package dev.orthlib.integration.mui;

import dev.orthlib.api.presentation.VisualSlot;
import dev.orthlib.client.presentation.VisualResourceService;

import com.cleanroommc.modularui.api.IThemeApi;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.drawable.UITexture;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.viewport.GuiContext;
import com.cleanroommc.modularui.theme.WidgetTheme;

import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Client-thread bindings from OrthLib presentation resources to an independently owned MUI panel.
 * The host supplies the selected OrthLib theme and current resource manager. The host also forwards
 * reloads to the resource service, including reloads that retain the same manager identity.
 *
 * <p>Drawables and color suppliers resolve current resources when used, so an already open panel
 * observes a new resource epoch or provider registration. This class registers no global MUI
 * themes or listeners, changes no widget size and owns no fonts, panels or native textures.
 * The supplied callbacks must not reenter this bridge or mutate its service.</p>
 */
public final class MuiPresentation implements AutoCloseable {
    private @Nullable VisualResourceService resources;
    private @Nullable Supplier<IResourceManager> managers;
    private @Nullable Supplier<String> themes;
    private final Runnable requireThread;
    private final Function<ImageBinding, IDrawable> textures;
    private @Nullable IResourceManager currentManager;
    private boolean closed;

    /** Requires a ready physical client and the supported external MUI 3.1.6 runtime. */
    public MuiPresentation(VisualResourceService resources, Supplier<IResourceManager> managers,
                           Supplier<String> themes, Runnable requireThread) {
        this(resources, managers, themes, requireThread, MuiPresentation::nativeTexture);
    }

    // Recording texture construction in JVM tests must not execute native GL drawing.
    MuiPresentation(VisualResourceService resources, Supplier<IResourceManager> managers,
                    Supplier<String> themes, Runnable requireThread, Function<ImageBinding, IDrawable> textures) {
        this.requireThread = Objects.requireNonNull(requireThread);
        this.requireThread.run();
        this.resources = Objects.requireNonNull(resources);
        this.managers = Objects.requireNonNull(managers);
        this.themes = Objects.requireNonNull(themes);
        this.textures = Objects.requireNonNull(textures);
    }

    /**
     * A retained full-image binding. An explicitly region-constrained slot must approve its full
     * extent; otherwise use {@link #region(String, String, IDrawable)}. The fallback remains owned
     * by the caller and is invoked unchanged whenever the binding cannot be admitted.
     */
    public IDrawable image(String slotId, IDrawable fallback) {
        requireThread.run();
        return new BoundImage(VisualSlot.requireId(slotId), null, Objects.requireNonNull(fallback));
    }

    /** A retained binding for an exact named region in the current slot's measured contract. */
    public IDrawable region(String slotId, String regionName, IDrawable fallback) {
        requireThread.run();
        Objects.requireNonNull(regionName);
        if (regionName.isBlank()) {
            throw new IllegalArgumentException("A named image region is required");
        }
        return new BoundImage(VisualSlot.requireId(slotId), regionName, Objects.requireNonNull(fallback));
    }

    /** For native {@code TextWidget.color(IntSupplier)} or {@code IKey.color(IntSupplier)}. */
    public IntSupplier color(String token, int fallback) {
        requireThread.run();
        VisualSlot.requireId(token);
        return () -> {
            requireThread.run();
            if (closed) {
                return fallback;
            }
            var service = Objects.requireNonNull(resources);
            synchronizeResources(service);
            return service.color(token, Objects.requireNonNull(themes).get(), fallback);
        };
    }

    /**
     * Selects an already registered native theme on the caller-owned panel. Unknown themes and
     * closed bridges leave the panel untouched. This does not register a theme or couple native
     * MUI theme IDs to the host's OrthLib theme IDs.
     */
    public boolean selectTheme(ModularPanel panel, String nativeThemeId) {
        requireThread.run();
        Objects.requireNonNull(panel);
        Objects.requireNonNull(nativeThemeId);
        if (closed || !IThemeApi.get().hasTheme(nativeThemeId)) {
            return false;
        }
        panel.themeOverride(nativeThemeId);
        return true;
    }

    /** Inspects the current admitted full-image binding without drawing or allocating a texture. */
    public @Nullable ImageBinding resolveImage(String slotId) {
        requireThread.run();
        return resolve(VisualSlot.requireId(slotId), null);
    }

    /** Inspects an exact named region without drawing or allocating a texture. */
    public @Nullable ImageBinding resolveRegion(String slotId, String regionName) {
        requireThread.run();
        Objects.requireNonNull(regionName);
        return resolve(VisualSlot.requireId(slotId), regionName);
    }

    public boolean isClosed() {
        requireThread.run();
        return closed;
    }

    /**
     * Disables retained bindings and releases this bridge's service/host references. Retained
     * drawables subsequently draw their native fallback, and retained color suppliers return the
     * provided fallback. The host still owns service invalidation and provider leases.
     */
    @Override
    public void close() {
        requireThread.run();
        closed = true;
        resources = null;
        managers = null;
        themes = null;
        currentManager = null;
    }

    private @Nullable ImageBinding resolve(String slotId, @Nullable String regionName) {
        if (closed) {
            return null;
        }
        var service = Objects.requireNonNull(resources);
        var slot = service.catalog().slots().get(slotId);
        if (slot == null) {
            return null;
        }
        int x = 0;
        int y = 0;
        int width = slot.width();
        int height = slot.height();
        if (regionName != null) {
            var region = slot.regions().stream().filter(candidate -> candidate.name().equals(regionName))
                .findFirst().orElse(null);
            if (region == null) {
                return null;
            }
            x = region.x();
            y = region.y();
            width = region.width();
            height = region.height();
        }
        if (!slot.acceptsRegion(x, y, width, height, slot.width(), slot.height())) {
            return null;
        }
        IResourceManager manager = synchronizeResources(service);
        String theme = Objects.requireNonNull(Objects.requireNonNull(themes).get(), "Selected theme");
        var image = service.image(slotId, theme, manager);
        if (image == null || !service.valid(image, slot.width(), slot.height(), theme, slotId)) {
            return null;
        }
        return new ImageBinding(image, slot.width(), slot.height(), x, y, width, height);
    }

    private IResourceManager synchronizeResources(VisualResourceService service) {
        IResourceManager manager = Objects.requireNonNull(Objects.requireNonNull(managers).get(), "Resource manager");
        if (manager != currentManager) {
            service.reloading(manager);
            currentManager = manager;
        }
        return manager;
    }

    private static IDrawable nativeTexture(ImageBinding binding) {
        // Minecraft's texture manager remains the owner of this borrowed resource location.
        return new UITexture(binding.location(), binding.u0(), binding.v0(), binding.u1(), binding.v1(), null, true);
    }

    /** An immutable, measured source rectangle. It grants no ownership of the referenced texture. */
    public record ImageBinding(ResourceLocation location, int imageWidth, int imageHeight,
                               int x, int y, int width, int height) {
        public ImageBinding {
            Objects.requireNonNull(location);
            VisualSlot.requireImage(location.toString());
            if (imageWidth < 1 || imageHeight < 1 || imageWidth > 16384 || imageHeight > 16384 ||
                x < 0 || y < 0 || width < 1 || height < 1 ||
                (long) x + width > imageWidth || (long) y + height > imageHeight) {
                throw new IllegalArgumentException("Invalid measured image rectangle");
            }
        }

        public float u0() { return x / (float) imageWidth; }
        public float v0() { return y / (float) imageHeight; }
        public float u1() { return (x + width) / (float) imageWidth; }
        public float v1() { return (y + height) / (float) imageHeight; }
    }

    private final class BoundImage implements IDrawable {
        private final String slotId;
        private final @Nullable String regionName;
        private final IDrawable fallback;
        private @Nullable ImageBinding previous;
        private @Nullable IDrawable texture;

        private BoundImage(String slotId, @Nullable String regionName, IDrawable fallback) {
            this.slotId = slotId;
            this.regionName = regionName;
            this.fallback = fallback;
        }

        @Override
        public void draw(GuiContext context, int x, int y, int width, int height, WidgetTheme widgetTheme) {
            requireThread.run();
            ImageBinding binding = resolve(slotId, regionName);
            if (binding == null) {
                previous = null;
                texture = null;
                fallback.draw(context, x, y, width, height, widgetTheme);
                return;
            }
            if (!binding.equals(previous)) {
                IDrawable next = Objects.requireNonNull(textures.apply(binding), "Native texture drawable");
                texture = next;
                previous = binding;
            }
            Objects.requireNonNull(texture).draw(context, x, y, width, height, widgetTheme);
        }

        @Override
        public int getDefaultWidth() {
            requireThread.run();
            ImageBinding binding = resolve(slotId, regionName);
            return binding == null ? fallback.getDefaultWidth() : binding.width();
        }

        @Override
        public int getDefaultHeight() {
            requireThread.run();
            ImageBinding binding = resolve(slotId, regionName);
            return binding == null ? fallback.getDefaultHeight() : binding.height();
        }
    }
}
