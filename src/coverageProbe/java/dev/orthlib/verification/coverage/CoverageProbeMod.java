package dev.orthlib.verification.coverage;

import dev.orthlib.verification.coverage.geometry.GeometryScenario;
import dev.orthlib.verification.coverage.composition.CompositionScenario;
import dev.orthlib.verification.coverage.edges.EffectFailuresScenario;
import dev.orthlib.verification.coverage.items.ItemsScenario;
import dev.orthlib.verification.coverage.items.NestedItemsScenario;
import dev.orthlib.verification.coverage.items.ItemTransparencyScenario;
import dev.orthlib.verification.coverage.lifetime.LifetimeScenario;
import dev.orthlib.verification.coverage.surfaces.SurfacesScenario;
import dev.orthlib.verification.coverage.support.SupportScenario;
import dev.orthlib.verification.coverage.worldlighting.WorldLightingScenario;
import dev.orthlib.verification.coverage.tilefailures.TileFailuresScenario;
import dev.orthlib.verification.coverage.surface_lifecycle.SurfaceLifecycleScenario;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;

/** Separately collected scenes; no production renderer registration or consumer edits. */
@Mod(modid = CoverageProbeMod.MOD_ID, name = "OrthLib Native Coverage Probe", version = "1",
    clientSideOnly = true, dependencies = "required-after:orthlib", acceptableRemoteVersions = "*")
public final class CoverageProbeMod {
    public static final String MOD_ID = CoverageContext.MOD_ID;
    private CoverageScenario scenario;

    @Mod.EventHandler public void beforeRegistries(FMLPreInitializationEvent event) {
        if (!Boolean.getBoolean("orthlib.platform.enabled")) return;
        scenario = switch (System.getProperty("orthlib.coverage.group", "")) {
            case "geometry" -> new GeometryScenario();
            case "composition" -> new CompositionScenario();
            case "effect_failures" -> new EffectFailuresScenario();
            case "world_lighting" -> new WorldLightingScenario();
            case "tile_failures" -> new TileFailuresScenario();
            case "surface_lifecycle" -> new SurfaceLifecycleScenario();
            case "items" -> new ItemsScenario();
            case "nested_items" -> new NestedItemsScenario();
            case "item_transparency" -> new ItemTransparencyScenario();
            case "surfaces" -> new SurfacesScenario();
            case "support" -> new SupportScenario();
            case "lifetime" -> new LifetimeScenario();
            default -> throw new IllegalArgumentException("Select one registered native coverage group");
        };
        MinecraftForge.EVENT_BUS.register(scenario);
    }

    @Mod.EventHandler public void initialized(FMLPostInitializationEvent event) {
        if (scenario != null) new CoverageClient(scenario).install();
    }
}
