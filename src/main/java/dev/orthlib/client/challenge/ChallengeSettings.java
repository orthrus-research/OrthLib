package dev.orthlib.client.challenge;

import dev.orthlib.OrthLib;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.common.config.ConfigElement;
import net.minecraftforge.common.config.Property;
import net.minecraftforge.fml.client.IModGuiFactory;
import net.minecraftforge.fml.client.config.GuiConfig;
import net.minecraftforge.fml.client.config.GuiConfigEntries;
import net.minecraftforge.fml.client.config.IConfigElement;
import net.minecraftforge.fml.client.event.ConfigChangedEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

/**
 * The player's own settings, in {@code config/orthlib/client.cfg} and behind the mod list's Config button. The common
 * mod class names this one only by its text, and Forge makes it on the physical client only.
 */
@Mod.EventBusSubscriber(modid = OrthLib.MOD_ID, value = Side.CLIENT)
public final class ChallengeSettings implements IModGuiFactory {

    private static final String CATEGORY = "challenges";
    private static final Configuration FILE =
        new Configuration(Loader.instance().getConfigDir().toPath().resolve(Path.of("orthlib", "client.cfg")).toFile());
    private static double edgeStrength = read();

    /** Forge makes one for the mod list. */
    public ChallengeSettings() {
    }

    /** From 0, off, to 1. Read as the game starts and after the Config screen; a number outside is taken as the nearest. */
    static double edgeStrength() {
        return edgeStrength;
    }

    private static Property edges() {
        return FILE.get(CATEGORY, "edgeStrength", 100, "How strongly the edges of the screen darken or redden in a "
            + "dangerous place, in percent. 0 turns that off. Read when the game starts.", 0, 100)
            .setLanguageKey("orthlib.config.edge_strength");
    }

    private static double read() {
        double strength = Math.clamp(edges().getInt(), 0, 100) / 100.0;
        if (FILE.hasChanged()) FILE.save();
        return strength;
    }

    @SubscribeEvent
    public static void changed(ConfigChangedEvent.OnConfigChangedEvent event) {
        if (event.getModID().equals(OrthLib.MOD_ID)) edgeStrength = read();
    }

    @Override
    public void initialize(Minecraft game) {
    }

    @Override
    public boolean hasConfigGui() {
        return true;
    }

    @Override
    public GuiScreen createConfigGui(GuiScreen parent) {
        List<IConfigElement> elements =
            List.of(new ConfigElement(edges().setConfigEntryClass(GuiConfigEntries.NumberSliderEntry.class)));
        return new GuiConfig(parent, elements, OrthLib.MOD_ID, false, false, I18n.format("orthlib.config.title"));
    }

    @Override
    public Set<RuntimeOptionCategoryElement> runtimeGuiCategories() {
        return Set.of();
    }
}
