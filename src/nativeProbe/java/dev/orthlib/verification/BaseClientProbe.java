package dev.orthlib.verification;

import dev.orthlib.api.presentation.VisualModule;
import dev.orthlib.api.presentation.VisualSlot;
import net.minecraftforge.fml.common.Loader;

import java.io.IOException;
import java.util.List;

/** Checks actual startup with the optional adapter and MUI absent from the runtime classpath. */
public final class BaseClientProbe extends ClientProbe {
    public BaseClientProbe() throws IOException { }

    @Override
    protected void advance() throws IOException {
        check("orthlib_loaded", Loader.isModLoaded("orthlib"), "The packaged OrthLib mod completed native startup");
        check("mui_absent", !Loader.isModLoaded("modularui"), "Optional ModularUI is absent in the base profile");
        boolean adapterAbsent;
        try {
            Class.forName("dev.orthlib.integration.mui.MuiPresentation", false, getClass().getClassLoader());
            adapterAbsent = false;
        } catch (ClassNotFoundException absent) {
            adapterAbsent = true;
        }
        check("adapter_absent", adapterAbsent, "No optional adapter classes are available in the base profile");
        var slot = new VisualSlot("orthlib_native:panel", "probe", null, 16, 16, List.of());
        var module = new VisualModule("orthlib_native:module", "Native base probe", "Consumer-owned screen", List.of(slot));
        check("core_contract_usable", module.slots().getFirst().equals(slot), "Core contracts work without optional MUI classes");
        capture("01-base-menu.png").flush();
        finish();
    }
}
