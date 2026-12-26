package dev.orthlib.verification.coverage.surfaces;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageScenario;
import dev.orthlib.verification.coverage.surfaces.damage.DamageScene;
import dev.orthlib.verification.coverage.surfaces.transparency.TransparentScene;
import dev.orthlib.verification.coverage.surfaces.coverextra.CoverCompositionChecks;
import dev.orthlib.verification.coverage.surfaces.facade.FacadeReload;
import dev.orthlib.verification.coverage.surfaces.dispatch.TileDispatchScene;
import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.opengl.GL11;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Bounded R3 cover, facade, collision-damage and native sorted-transparency scenes. */
public final class SurfacesScenario implements CoverageScenario {
    private final SurfaceModels models = new SurfaceModels();
    private final DamageScene damage = new DamageScene();
    private final TransparentScene transparency = new TransparentScene();
    private final FacadeReload facadeReload = new FacadeReload();
    private final TileDispatchScene dispatch = new TileDispatchScene();
    private int phase;
    private int startTick;
    private boolean started;
    private boolean complete;
    private boolean stopped;
    private boolean retired;
    private String ordinaryBefore;
    private String ordinaryAfter;
    private Map<String, Object> worldObservation;
    private CompletableFuture<Boolean> returning;
    private int returnedTick = -1;

    public SurfacesScenario() {
        MinecraftForge.EVENT_BUS.register(damage);
        MinecraftForge.EVENT_BUS.register(transparency);
        MinecraftForge.EVENT_BUS.register(dispatch);
    }
    @Override public String group() { return "surfaces"; }
    @SubscribeEvent public void blocks(RegistryEvent.Register<Block> event) { models.blocks(event); }
    @SubscribeEvent public void mappings(ModelRegistryEvent event) { models.mappings(event); }
    @SubscribeEvent public void baked(ModelBakeEvent event) { models.baked(event); }

    @Override public void prepareServer(WorldServer world, EntityPlayerMP player, BlockPos origin) throws Exception {
        for (int variant = 0; variant < 14; variant++) world.setBlockState(sample(origin, variant),
                models.block.getDefaultState().withProperty(SurfaceModels.VARIANT, variant), 3);
        damage.prepareServer(world, player, origin);
        transparency.prepareServer(world, player, origin);
        dispatch.prepareServer(world, player, origin);
    }
    @Override public boolean clientReady(CoverageContext context) {
        for (int variant = 0; variant < 14; variant++) if (context.minecraft.world.getBlockState(sample(context.origin, variant)).getBlock() != models.block) return false;
        return models.current != null && damage.clientReady(context) && dispatch.clientReady(context);
    }
    @Override public void start(CoverageContext context) throws Exception {
        context.requireOwner(); started = true; startTick = context.ticks();
        ordinaryBefore = ordinary(context, "unrelated_before");
        CoverNativeChecks.run(context);
        CoverCollisionChecks.run(context);
        CoverCompositionChecks.run(context);
        FacadeNativeChecks.run(context);
        facadeReload.before(context, models.current.models().get(13), models.current.id());
    }
    @Override public boolean frame(CoverageContext context) throws Exception {
        if (complete) return true;
        if (phase == 0) {
            if (!models.allWorldModelsObserved()) {
                if (context.ticks() - startTick > 400) throw new IllegalStateException("Native world renderer did not consume all cover/facade variants: " + models.observations());
                return false;
            }
            worldObservation = models.observations();
            context.check("surface_world_dispatch", models.allWorldModelsObserved(),
                    "Ordinary native world model callbacks consumed all twelve cover variants and both facade models; native immediate/worker choices recorded separately");
            context.capture("world_samples");
            dispatch.start(context); phase = 4;
        } else if (phase == 4) {
            if (!dispatch.frame(context)) return false;
            damage.start(context); phase = 1;
        } else if (phase == 1) {
            if (!damage.frame(context)) return false;
            transparency.start(context); phase = 2;
        } else if (phase == 2) {
            if (!transparency.frame(context)) return false;
            returning = context.server((world, player) -> {
                player.connection.setPlayerLocation(.5, 9, -10.5, 0, 25);
                player.setVelocity(0, 0, 0);
                return true;
            });
            phase = 3;
        } else if (phase == 3) {
            if (!returning.isDone()) return false;
            returning.join();
            if (Math.abs(context.minecraft.player.posX - .5) > .05 || Math.abs(context.minecraft.player.posZ + 10.5) > .05
                    || !context.minecraft.world.isAreaLoaded(context.origin.add(-16, 0, -16), context.origin.add(16, 16, 16))
                    || !models.currentGenerationObserved()) return false;
            if (returnedTick < 0) { returnedTick = context.ticks(); return false; }
            if (context.ticks() - returnedTick < 2) return false;
            facadeReload.after(context, models.current.models().get(13), models.current.id());
            ordinaryAfter = ordinary(context, "unrelated_after");
            context.check("surface_next_unrelated_draw", ordinaryBefore.equals(ordinaryAfter),
                    "An unrelated native stone model produces identical RGBA pixels before surfaces work and after native reload/sorting/damage");
            complete = true; return true;
        }
        return false;
    }
    @Override public void close(CoverageContext context) throws Exception {
        if (stopped) return;
        // Both helpers are partial-setup safe and own disjoint resources/dispatchers.
        Throwable failure = null;
        try { damage.close(context); } catch (Throwable problem) { failure = problem; }
        try { transparency.close(context); } catch (Throwable problem) {
            if (failure == null) failure = problem; else failure.addSuppressed(problem);
        }
        try { dispatch.close(context); } catch (Throwable problem) {
            if (failure == null) failure = problem; else failure.addSuppressed(problem);
        }
        if (failure instanceof Exception exception) throw exception;
        if (failure instanceof Error error) throw error;
        if (failure != null) throw new IllegalStateException("Surface cleanup failed", failure);
        stopped = true;
    }
    @Override public void afterWorldClosed(CoverageContext context) throws Exception {
        if (retired) return;
        retired = true;
        if (context.minecraft.world != null) throw new IllegalStateException("Surface plan retirement before native world teardown");
        int count = models.plans();
        int atlas = context.minecraft.getTextureMapBlocks().getGlTextureId();
        try {
            try { try { damage.afterWorldClosed(context); } finally { transparency.afterWorldClosed(context); } }
            finally { dispatch.afterWorldClosed(context); }
        }
        finally { models.retire(); }
        if (complete) {
            context.check("surface_plans_retired", models.retired == count && models.plans() == 0,
                    "All world-model generations retired after native world workers stopped");
            context.check("surface_atlas_borrowed", GL11.glIsTexture(atlas), "Retirement preserves the current atlas owned by Minecraft");
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("schema", 1); report.put("world_dispatch", worldObservation); report.put("final_models", models.observations());
            report.put("plans_created", count); report.put("plans_retired", models.retired);
            report.put("ordinary_before", ordinaryBefore); report.put("ordinary_after", ordinaryAfter);
            report.put("complete", complete); report.put("atlas_after_retirement_alive", GL11.glIsTexture(atlas));
            context.data("surface_world", report);
        }
    }
    private static BlockPos sample(BlockPos origin, int variant) {
        return origin.add(-6 + variant % 7 * 2, 4, 1 + variant / 7 * 3);
    }
    private static String ordinary(CoverageContext context, String name) throws Exception {
        var state = Blocks.STONE.getDefaultState();
        var model = context.minecraft.getBlockRendererDispatcher().getModelForState(state);
        var capture = SurfaceCapture.model(context, model, state, context.origin.up(5), EnumFacing.NORTH, 96);
        try {
            if (!capture.restored() || capture.foreground() < 100) throw new IllegalStateException("Unrelated native stone capture failed");
            context.saveImage(name, capture.image());
            return SurfaceCapture.pixelHash(capture.image());
        } finally { capture.image().flush(); }
    }
}
