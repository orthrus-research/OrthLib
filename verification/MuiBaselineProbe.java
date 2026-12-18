package dev.orthlib.verification;

import dev.orthlib.client.presentation.VisualResourceService;

import com.cleanroommc.modularui.api.IThemeApi;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.drawable.UITexture;
import com.cleanroommc.modularui.screen.ModularPanel;

import net.minecraft.client.resources.IResourceManager;

/**
 * Compile-only external-consumer probe against the published MUI 3.1.6 API.
 * No main method, static initializer, registration or runtime invocation is supplied.
 * This is excluded from OrthLib production sources and is not a delivered MUI adapter.
 */
public final class MuiBaselineProbe {
    private MuiBaselineProbe() {}

    /**
     * Describes a new consumer-owned panel, so no foreign widget state or restoration is implied.
     * Calling this in a game would require a ready client thread, resources and initialized MUI;
     * the verification task only compiles it.
     */
    public static ModularPanel describeOwnedPanel(VisualResourceService resources, IResourceManager manager,
                                                  String slotId, String themeId, String label,
                                                  String colorToken, int fallbackColor) {
        ModularPanel panel = ModularPanel.defaultPanel("orthlib_api_probe", 176, 166);
        IThemeApi themes = IThemeApi.get();
        if (themes.hasTheme(themeId)) {
            panel.themeOverride(themeId);
        }

        var slot = resources.catalog().slots().get(slotId);
        if (slot != null) {
            var image = resources.image(slotId, themeId, manager);
            if (image != null && resources.valid(image, slot.width(), slot.height(), themeId, slotId)) {
                IDrawable background = UITexture.fullImage(image);
                panel.background(background);
            }
        }

        panel.child(IKey.str(label)
            .color(resources.color(colorToken, themeId, fallbackColor))
            .asWidget()
            .pos(8, 8));
        return panel;
    }
}
