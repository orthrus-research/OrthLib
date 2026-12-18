package dev.orthlib.verification.coverage.support;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageScenario;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.ParticleDigging;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Native sufficiency scenes. Particle/effect/payload policy belongs to this consumer fixture. */
public final class SupportScenario implements CoverageScenario {
    private enum Phase { INITIAL_PARTICLES, EXPIRE_INITIAL, RELOAD_SETTLE, RELOADED_PARTICLES, EXPIRE_RELOADED, DONE }
    private final List<AtlasParticle> particles = new ArrayList<>();
    private final List<Map<String, Object>> initialParticles = new ArrayList<>();
    private final List<Map<String, Object>> atlasSamples = new ArrayList<>();
    private CompletableFuture<CoverPickingChecks.Result> picking;
    private Phase phase;
    private int atlasGeneration;
    private int initialGeneration;
    private int phaseTick;
    private int phaseFrame;
    private int reloadFrameTick;
    private int stableReloadFrames;
    private final List<Map<String, Object>> reloadFrames = new ArrayList<>();
    private int expiredRenderCount;
    private int initialAnimationHash;
    private int initialMagentaPixels;
    private int reloadedMagentaPixels;
    private int baselineMagentaPixels;
    private int finalMagentaPixels;
    private int rejectedMissing;

    @Override public String group() { return "support"; }

    @SubscribeEvent public void atlasStitched(TextureStitchEvent.Post event) {
        if (event.getMap() == Minecraft.getMinecraft().getTextureMapBlocks()) atlasGeneration++;
    }

    @Override public void prepareServer(WorldServer world, EntityPlayerMP player, BlockPos origin) {
        world.setWorldTime(6000);
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        player.capabilities.isFlying = true;
        player.sendPlayerAbilities();
        player.connection.setPlayerLocation(origin.getX() + .75, origin.getY() + 2.5, origin.getZ() - 5, 0, 25);
    }

    @Override public boolean clientReady(CoverageContext context) {
        var player = context.minecraft.player;
        // A negative spawn Z can satisfy a one-sided distance test before the
        // server's position and ability packets arrive. Admit the exact pose.
        return player != null && player.posX == context.origin.getX() + .75
            && player.posY == context.origin.getY() + 2.5 && player.posZ == context.origin.getZ() - 5
            && player.rotationYaw == 0 && player.rotationPitch == 25
            && player.motionX == 0 && player.motionY == 0 && player.motionZ == 0
            && player.capabilities.allowFlying && player.capabilities.isFlying && player.capabilities.isCreativeMode;
    }

    @Override public void start(CoverageContext context) throws Exception {
        context.requireOwner();
        EffectCompositionChecks.run(context);
        baselineMagentaPixels = captureParticles(context, "particles_baseline");
        picking = CoverPickingChecks.start(context.minecraft);
        initialGeneration = atlasGeneration;
        var atlas = context.minecraft.getTextureMapBlocks();
        TextureAtlasSprite missing = atlas.getMissingSprite();
        context.check("sprites_missing", atlas.getAtlasSprite("orthlib_coverage_probe:missing_support_sprite") == missing,
            "Native atlas resolves an absent name to its own missing sprite");
        TextureAtlasSprite animation = atlas.getAtlasSprite("minecraft:blocks/lava_still");
        context.check("sprites_animation_source", animation != missing && animation.hasAnimationMetadata()
            && animation.getFrameCount() > 1 && distinctFrames(animation) > 1,
            "Native borrowed animated sprite has multiple distinct source frames");
        int[] initialPixels = atlasPixels(context, animation);
        initialAnimationHash = Arrays.hashCode(initialPixels);
        atlasSamples.add(spriteRow(animation, "before", initialPixels));
        TextureAtlasSprite sprite = atlas.getAtlasSprite("minecraft:blocks/iron_block");
        context.check("sprites_uv", validSprite(sprite) && validSprite(animation), "Native atlas UV and dimensions satisfy bounded sprite reads");
        emitMissing(context);
        phaseTick = context.ticks();
        phaseFrame = context.frames();
        emitInitial(context, sprite);
        observeParticles(context, "particleInitialAdmission", particles, -1);
        context.check("particles_deterministic_count", particles.size() == 92 && rejectedMissing == 1,
            "Six full/thin hit faces plus explicit 64/16 destruction grids, with absent sprite producing no particle");
        phase = Phase.INITIAL_PARTICLES;
    }

    @Override public boolean frame(CoverageContext context) throws Exception {
        switch (phase) {
            case INITIAL_PARTICLES -> {
                if (context.ticks() - phaseTick < 3) return false;
                initialMagentaPixels = captureParticles(context, "particles");
                observeParticles(context, "particleInitialCapture", particles, initialMagentaPixels);
                context.check("particles_native_output", particles.stream().allMatch(p -> p.updates > 0 && p.renders > 0)
                    && baselineMagentaPixels == 0 && initialMagentaPixels >= baselineMagentaPixels + 20,
                    "Every supplied particle was ticked and submitted by the native manager, with tinted atlas pixels absent from the empty scene");
                context.check("particles_faces_bounds_tint", verifyInitialParticles(),
                    "All twelve hit-face positions and explicit full/thin grids match independent bounds/count/tint rules");
                phase = Phase.EXPIRE_INITIAL;
            }
            case EXPIRE_INITIAL -> {
                if (context.ticks() - phaseTick < 18) return false;
                observeParticles(context, "particleInitialExpired", particles, -1);
                context.check("particles_initial_retirement", particles.stream().noneMatch(AtlasParticle::isAlive),
                    "Native manager updates expired all initial bounded-lifetime particles");
                var animation = context.minecraft.getTextureMapBlocks().getAtlasSprite("minecraft:blocks/lava_still");
                int[] laterPixels = atlasPixels(context, animation);
                int laterHash = Arrays.hashCode(laterPixels);
                context.check("sprites_animation_native", laterHash != initialAnimationHash,
                    "Native atlas animation changed actual GPU sprite pixels while native ticks advanced");
                atlasSamples.add(spriteRow(animation, "animated", laterPixels));
                expiredRenderCount = renders();
                int before = atlasGeneration;
                long reloadStarted = System.nanoTime();
                context.minecraft.refreshResources();
                context.observed("particleReloadCompleted", Map.of("tick", context.ticks(), "frame", context.frames(),
                    "durationNanos", System.nanoTime() - reloadStarted, "atlasGeneration", atlasGeneration, "camera", camera(context)));
                context.check("sprites_reload", atlasGeneration > before && atlasGeneration > initialGeneration,
                    "Actual native resource reload/stitch produced a fresh host atlas generation");
                var atlas = context.minecraft.getTextureMapBlocks();
                TextureAtlasSprite sprite = atlas.getAtlasSprite("minecraft:blocks/iron_block");
                context.check("sprites_reload_lookup", validSprite(sprite) && atlas.getMissingSprite()
                    == atlas.getAtlasSprite("orthlib_coverage_probe:missing_support_sprite"), "Post-reload lookups use the native current atlas");
                TextureAtlasSprite reloadedAnimation = atlas.getAtlasSprite("minecraft:blocks/lava_still");
                atlasSamples.add(spriteRow(reloadedAnimation, "reloaded", atlasPixels(context, reloadedAnimation)));
                reloadFrameTick = context.ticks();
                phase = Phase.RELOAD_SETTLE;
            }
            case RELOAD_SETTLE -> {
                int elapsedTicks = context.ticks() - reloadFrameTick;
                reloadFrameTick = context.ticks();
                stableReloadFrames = elapsedTicks <= 1 ? stableReloadFrames + 1 : 0;
                if (reloadFrames.size() == 64) throw new IllegalStateException("Post-reload frame admission budget exceeded");
                reloadFrames.add(Map.of("tick", context.ticks(), "frame", context.frames(), "elapsedTicks", elapsedTicks,
                    "stableFrames", stableReloadFrames));
                context.observed("particleReloadFrame" + (reloadFrames.size() - 1), reloadFrames.getLast());
                if (stableReloadFrames < 2) return false;
                context.observed("particleReloadFrames", List.copyOf(reloadFrames));
                // Admission follows actual rendered frames after the blocking reload.
                // Reload-time catch-up ticks precede this admission; the native
                // six-tick lifetime remains unchanged.
                phaseTick = context.ticks();
                phaseFrame = context.frames();
                TextureAtlasSprite sprite = context.minecraft.getTextureMapBlocks().getAtlasSprite("minecraft:blocks/iron_block");
                emitHits(context, sprite, false, "reload_hit", 6);
                observeParticles(context, "particleReloadAdmission", particles.subList(92, 98), -1);
                phase = Phase.RELOADED_PARTICLES;
            }
            case RELOADED_PARTICLES -> {
                if (context.ticks() - phaseTick < 3) return false;
                reloadedMagentaPixels = captureParticles(context, "particles_reloaded");
                observeParticles(context, "particleReloadCapture", particles.subList(92, particles.size()), reloadedMagentaPixels);
                context.check("particles_reload_output", particles.size() == 98
                    && particles.subList(92, 98).stream().allMatch(p -> p.updates > 0 && p.renders > 0)
                    && reloadedMagentaPixels >= baselineMagentaPixels + 6,
                    "Reload particle capture: ticksSinceAdmission=" + (context.ticks() - phaseTick)
                        + ", framesSinceAdmission=" + (context.frames() - phaseFrame) + ", magentaPixels=" + reloadedMagentaPixels);
                phase = Phase.EXPIRE_RELOADED;
            }
            case EXPIRE_RELOADED -> {
                if (context.ticks() - phaseTick < 14 || !picking.isDone()) return false;
                finalMagentaPixels = captureParticles(context, "particles_retired");
                observeParticles(context, "particleFinalExpired", particles, finalMagentaPixels);
                context.check("particles_no_stale_submission", particles.subList(0, 92).stream().mapToInt(p -> p.renders).sum() == expiredRenderCount
                    && particles.stream().mapToInt(p -> p.staleRenders).sum() == 0,
                    "Expired old-generation particles were never submitted after actual atlas reload");
                context.check("particles_final_retirement", particles.stream().noneMatch(AtlasParticle::isAlive) && finalMagentaPixels == 0,
                    "All 98 fixture-owned particles expired under native update ownership and their tinted pixels left the native scene");
                var result = picking.join();
                context.check("pick_expected_policy", result.cases() == 957, "Every side matched independently expected cover/pipe/primary/grid policy outcomes");
                context.check("pick_native_side_parity", result.clientThread() && result.serverThread() && result.worldSideParity()
                    && result.clientDigest().equals(result.serverDigest()), "Actual client and integrated-server owners agreed on identical supplied geometry and policy");
                context.data("cover_picking", result);
                context.observed("pickCasesPerSide", result.cases());
                context.observed("particleCount", particles.size());
                context.observed("particleNativeRenderCalls", renders());
                context.observed("expiredInitialRenderCount", expiredRenderCount);
                context.observed("particleStaleRenderCalls", particles.stream().mapToInt(p -> p.staleRenders).sum());
                context.observed("particleInitialMagentaPixels", initialMagentaPixels);
                context.observed("particleReloadMagentaPixels", reloadedMagentaPixels);
                context.observed("baselineMagentaPixels", baselineMagentaPixels);
                context.observed("finalMagentaPixels", finalMagentaPixels);
                context.observed("atlasInitialGeneration", initialGeneration);
                context.observed("atlasFinalGeneration", atlasGeneration);
                var particleData = new LinkedHashMap<String, Object>(Map.of("seed", 472026, "initialCount", 92, "reloadCount", 6,
                    "missingSpriteRejected", rejectedMissing, "initialMagentaPixels", initialMagentaPixels,
                    "reloadMagentaPixels", reloadedMagentaPixels, "initial", initialParticles,
                    "final", particles.stream().map(AtlasParticle::snapshot).toList(), "atlas", atlasSamples,
                    "scope", "Native client particle manager and supplied sprites/bounds; no landing world-ray or replacement particle engine"));
                particleData.put("expiredInitialRenderCount", expiredRenderCount);
                particleData.put("baselineMagentaPixels", baselineMagentaPixels);
                particleData.put("finalMagentaPixels", finalMagentaPixels);
                context.data("particles", particleData);
                phase = Phase.DONE;
                return true;
            }
            case DONE -> { return true; }
        }
        return false;
    }

    private void emitMissing(CoverageContext context) {
        int before = particles.size();
        if (!emit(context, null, "missing", -1, false, 0, 0, 0, 0)) rejectedMissing++;
        if (before != particles.size()) throw new IllegalStateException("Absent sprite submitted work");
    }

    private void emitInitial(CoverageContext context, TextureAtlasSprite sprite) {
        emitHits(context, sprite, false, "full_hit", 12);
        emitHits(context, sprite, true, "thin_hit", 12);
        double[] fullCenters = { .125, .375, .625, .875 };
        for (double x : fullCenters) for (double y : fullCenters) for (double z : fullCenters)
            emit(context, sprite, "full_destroy", -1, false, x, y, z, 12);
        for (double x : fullCenters) for (double z : fullCenters)
            emit(context, sprite, "thin_destroy", -1, true, x, 1.0 / 32, z, 12);
    }

    private void emitHits(CoverageContext context, TextureAtlasSprite sprite, boolean thin, String type, int age) {
        double height = thin ? 1.0 / 16 : 1;
        for (EnumFacing side : EnumFacing.values()) {
            double x = .5, y = height / 2, z = .5;
            switch (side) {
                case DOWN -> y = -1.0 / 32;
                case UP -> y = height + 1.0 / 32;
                case NORTH -> z = -1.0 / 32;
                case SOUTH -> z = 1 + 1.0 / 32;
                case WEST -> x = -1.0 / 32;
                case EAST -> x = 1 + 1.0 / 32;
            }
            emit(context, sprite, type, side.getIndex(), thin, x, y, z, age);
        }
    }

    private boolean emit(CoverageContext context, TextureAtlasSprite sprite, String type, int face, boolean thin,
                         double x, double y, double z, int age) {
        if (sprite == null) return false;
        if (particles.size() >= 100) throw new IllegalStateException("Particle budget exceeded");
        double originX = context.origin.getX() + (thin ? 1.5 : 0);
        var particle = new AtlasParticle(context.minecraft.world, originX + x, context.origin.getY() + 1 + y,
            context.origin.getZ() + z, sprite, age, atlasGeneration, particles.size(), type, face, thin,
            x, y, z);
        particles.add(particle);
        initialParticles.add(particle.snapshot());
        context.minecraft.effectRenderer.addEffect(particle);
        return true;
    }

    private boolean verifyInitialParticles() {
        if (particles.size() != 92) return false;
        long full = particles.stream().filter(p -> p.type.equals("full_destroy")).count();
        long thin = particles.stream().filter(p -> p.type.equals("thin_destroy")).count();
        if (full != 64 || thin != 16) return false;
        for (AtlasParticle particle : particles) {
            if (particle.initialGreen != .1f || particle.initialRed != .92f || particle.initialBlue != .75f) return false;
            if (particle.face >= 0) {
                EnumFacing face = EnumFacing.byIndex(particle.face);
                double axis = switch (face.getAxis()) { case X -> particle.localX; case Y -> particle.localY; case Z -> particle.localZ; };
                double maximum = face.getAxis() == EnumFacing.Axis.Y && particle.thin ? 1.0 / 16 : 1;
                if (axis != (face.getAxisDirection() == EnumFacing.AxisDirection.NEGATIVE ? -1.0 / 32 : maximum + 1.0 / 32)) return false;
            } else if (!(particle.localX > 0 && particle.localX < 1 && particle.localZ > 0 && particle.localZ < 1
                    && particle.localY > 0 && particle.localY < (particle.thin ? 1.0 / 16 : 1))) return false;
        }
        return true;
    }

    private static int captureParticles(CoverageContext context, String name) throws Exception {
        BufferedImage pixels = context.image();
        int count = 0;
        try {
            for (int y = 0; y < pixels.getHeight(); y++) for (int x = 0; x < pixels.getWidth(); x++) {
                int argb = pixels.getRGB(x, y), red = argb >> 16 & 255, green = argb >> 8 & 255, blue = argb & 255;
                if (red > 60 && blue > 40 && red > green * 1.8 && blue > green * 1.4) count++;
            }
            context.saveImage(name, pixels);
        } finally { pixels.flush(); }
        return count;
    }

    private void observeParticles(CoverageContext context, String name, List<AtlasParticle> sample, int magentaPixels) {
        context.observed(name, Map.of("tick", context.ticks(), "frame", context.frames(), "admissionTick", phaseTick,
            "admissionFrame", phaseFrame, "atlasGeneration", atlasGeneration, "magentaPixels", magentaPixels,
            "camera", camera(context), "particles", sample.stream().map(AtlasParticle::snapshot).toList()));
    }

    private static Map<String, Object> camera(CoverageContext context) {
        var player = context.minecraft.player;
        return Map.of("position", List.of(player.posX, player.posY, player.posZ),
            "motion", List.of(player.motionX, player.motionY, player.motionZ),
            "yaw", player.rotationYaw, "pitch", player.rotationPitch,
            "allowFlying", player.capabilities.allowFlying, "isFlying", player.capabilities.isFlying,
            "creativeMode", player.capabilities.isCreativeMode);
    }

    private static boolean validSprite(TextureAtlasSprite sprite) {
        return sprite.getIconWidth() > 0 && sprite.getIconHeight() > 0 && Float.isFinite(sprite.getMinU())
            && sprite.getMinU() >= 0 && sprite.getMaxU() <= 1 && sprite.getMinU() < sprite.getMaxU()
            && sprite.getMinV() >= 0 && sprite.getMaxV() <= 1 && sprite.getMinV() < sprite.getMaxV();
    }
    private static long distinctFrames(TextureAtlasSprite sprite) {
        return java.util.stream.IntStream.range(0, sprite.getFrameCount())
            .mapToObj(index -> Arrays.hashCode(sprite.getFrameTextureData(index)[0])).distinct().count();
    }
    private Map<String, Object> spriteRow(TextureAtlasSprite sprite, String stage) {
        var row = new LinkedHashMap<String, Object>();
        row.put("stage", stage); row.put("generation", atlasGeneration); row.put("name", sprite.getIconName());
        row.put("width", sprite.getIconWidth()); row.put("height", sprite.getIconHeight());
        row.put("minU", sprite.getMinU()); row.put("maxU", sprite.getMaxU()); row.put("minV", sprite.getMinV()); row.put("maxV", sprite.getMaxV());
        row.put("frames", sprite.getFrameCount()); row.put("distinctSourceFrames", distinctFrames(sprite));
        row.put("sourceFrameHashes", java.util.stream.IntStream.range(0, sprite.getFrameCount())
            .map(index -> Arrays.hashCode(sprite.getFrameTextureData(index)[0])).toArray());
        return row;
    }

    private Map<String, Object> spriteRow(TextureAtlasSprite sprite, String stage, int[] gpuRgba) {
        var row = spriteRow(sprite, stage);
        row.put("gpuHash", Arrays.hashCode(gpuRgba));
        row.put("gpuRgba", gpuRgba);
        return row;
    }

    private static int[] atlasPixels(CoverageContext context, TextureAtlasSprite sprite) {
        CoverageState state = new CoverageState();
        PixelStoreState pixelStore = new PixelStoreState();
        int packBuffer = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        try {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
            pixelStore.tightlyPacked();
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            context.minecraft.getTextureManager().bindTexture(net.minecraft.client.renderer.texture.TextureMap.LOCATION_BLOCKS_TEXTURE);
            int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
            int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
            if (width < 1 || height < 1 || width > 2048 || height > 2048) throw new IllegalStateException("Atlas readback budget exceeded");
            var pixels = BufferUtils.createByteBuffer(width * height * 4);
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            int[] result = new int[sprite.getIconWidth() * sprite.getIconHeight() * 4];
            int offset = 0;
            for (int y = sprite.getOriginY(); y < sprite.getOriginY() + sprite.getIconHeight(); y++)
                for (int x = sprite.getOriginX(); x < sprite.getOriginX() + sprite.getIconWidth(); x++)
                    for (int channel = 0; channel < 4; channel++) result[offset++] = Byte.toUnsignedInt(pixels.get((y * width + x) * 4 + channel));
            return result;
        } finally {
            try { GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer); }
            finally { try { pixelStore.close(); } finally { state.close(); } }
            if (!state.restored() || !pixelStore.restored()) throw new IllegalStateException("Atlas observation changed native draw state");
        }
    }

    private int renders() { return particles.stream().mapToInt(p -> p.renders).sum(); }
    @Override public void close(CoverageContext context) { particles.forEach(AtlasParticle::setExpired); }
    @Override public void afterWorldClosed(CoverageContext context) {
        context.check("atlas_borrowed", GL11.glIsTexture(context.minecraft.getTextureMapBlocks().getGlTextureId()),
            "Support fixtures retired only owned objects and left native atlas ownership intact");
    }

    private final class AtlasParticle extends ParticleDigging {
        final int createdGeneration, id, face;
        final String type;
        final boolean thin;
        final double localX, localY, localZ;
        final float initialRed, initialGreen, initialBlue;
        int updates, renders, staleRenders;
        AtlasParticle(World world, double x, double y, double z, TextureAtlasSprite sprite, int age, int generation,
                      int id, String type, int face, boolean thin, double localX, double localY, double localZ) {
            super(world, x, y, z, 0, 0, 0, Blocks.STONE.getDefaultState());
            this.id = id; this.type = type; this.face = face; this.thin = thin;
            this.localX = localX; this.localY = localY; this.localZ = localZ;
            createdGeneration = generation;
            rand.setSeed(472026L + id);
            motionX = motionY = motionZ = 0;
            particleGravity = 0; particleScale = .3f; canCollide = false;
            particleTextureJitterX = particleTextureJitterY = 0;
            setMaxAge(age);
            setBlockPos(new BlockPos(x, y, z));
            setParticleTexture(sprite);
            setRBGColorF(.92f, .1f, .75f);
            initialRed = getRedColorF(); initialGreen = getGreenColorF(); initialBlue = getBlueColorF();
        }
        @Override public void onUpdate() { updates++; super.onUpdate(); }
        @Override public void renderParticle(BufferBuilder buffer, Entity camera, float partialTicks,
                                            float rotationX, float rotationZ, float rotationYZ, float rotationXY, float rotationXZ) {
            renders++;
            if (createdGeneration != atlasGeneration) staleRenders++;
            super.renderParticle(buffer, camera, partialTicks, rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ);
        }
        Map<String, Object> snapshot() {
            var row = new LinkedHashMap<String, Object>();
            row.put("id", id); row.put("type", type); row.put("face", face); row.put("thin", thin);
            row.put("x", localX); row.put("y", localY); row.put("z", localZ); row.put("generation", createdGeneration);
            row.put("red", initialRed); row.put("green", initialGreen); row.put("blue", initialBlue);
            row.put("updates", updates); row.put("renders", renders); row.put("staleRenders", staleRenders);
            row.put("alive", isAlive()); row.put("age", particleAge); row.put("maxAge", particleMaxAge);
            return row;
        }
    }
}
