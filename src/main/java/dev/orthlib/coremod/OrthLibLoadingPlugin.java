package dev.orthlib.coremod;

import java.util.Map;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.Mixins;

/** Registers OrthLib's one Mixin configuration: the vanilla random-tick adapter. It adds no class transformer. */
@IFMLLoadingPlugin.Name("OrthLib")
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.TransformerExclusions("dev.orthlib.coremod")
public final class OrthLibLoadingPlugin implements IFMLLoadingPlugin {

    public OrthLibLoadingPlugin() {
        MixinBootstrap.init();
        Mixins.addConfiguration("orthlib.mixins.json");
    }

    @Override public String[] getASMTransformerClass() { return new String[0]; }
    @Override public @Nullable String getModContainerClass() { return null; }
    @Override public @Nullable String getSetupClass() { return null; }
    @Override public void injectData(Map<String, Object> data) {}
    @Override public @Nullable String getAccessTransformerClass() { return null; }
}
