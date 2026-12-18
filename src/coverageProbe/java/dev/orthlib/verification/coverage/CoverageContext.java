package dev.orthlib.verification.coverage;

import com.google.gson.GsonBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.CompletableFuture;

/** Verification-only host services. Scenarios keep their own finite state machines. */
public final class CoverageContext {
    public static final String MOD_ID = "orthlib_coverage_probe";
    public final Minecraft minecraft;
    public final BlockPos origin;
    private final String group;
    private final Path output;
    private final Sink sink;
    private int ticks;
    private int frames;

    CoverageContext(Minecraft minecraft, BlockPos origin, String group, Path output, Sink sink) {
        this.minecraft = minecraft;
        this.origin = origin;
        this.group = group;
        this.output = output;
        this.sink = sink;
    }

    public String group() { return group; }
    public int ticks() { return ticks; }
    public int frames() { return frames; }
    void tick() { ticks++; }
    void frameRendered() { frames++; }

    public void requireOwner() {
        if (!minecraft.isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong native coverage owner thread");
    }

    public void check(String localId, boolean passed, String detail) {
        requireOwner();
        identifier(localId);
        sink.check("coverage_" + group + "_" + localId, passed, detail);
    }

    public void observed(String key, Object value) {
        requireOwner();
        identifier(key);
        sink.observed(key, value);
    }

    /** Actual current native framebuffer pixels; caller owns and flushes the returned image. */
    public BufferedImage image() {
        requireOwner();
        int activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int packBuffer = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int[] keys = { GL11.GL_PACK_ALIGNMENT, GL11.GL_UNPACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH,
            GL11.GL_PACK_SKIP_ROWS, GL11.GL_PACK_SKIP_PIXELS, GL11.GL_PACK_SWAP_BYTES };
        int[] before = new int[keys.length];
        for (int i = 0; i < keys.length; i++) before[i] = GL11.glGetInteger(keys[i]);
        try {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            for (int i = 0; i < keys.length; i++) GL11.glPixelStorei(keys[i], i < 2 ? 1 : 0);
            return ScreenShotHelper.createScreenshot(minecraft.displayWidth, minecraft.displayHeight, minecraft.getFramebuffer());
        } finally {
            // Native screenshot readback changes these borrowed values without its own finally.
            for (int i = 0; i < keys.length; i++) GL11.glPixelStorei(keys[i], before[i]);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
            GlStateManager.setActiveTexture(activeTexture);
            GlStateManager.bindTexture(binding);
        }
    }

    public void capture(String name) throws Exception {
        var pixels = image();
        try { saveImage(name, pixels); } finally { pixels.flush(); }
    }

    /** Save an actual caller framebuffer/readback image; does not flush caller-owned pixels. */
    public void saveImage(String name, BufferedImage pixels) throws Exception {
        requireOwner();
        identifier(name);
        String relative = "screenshots/" + group + "-" + name + ".png";
        Path path = output.resolve(relative);
        Files.createDirectories(path.getParent());
        if (Files.exists(path)) throw new IllegalStateException("Capture already exists: " + relative);
        if (!ImageIO.write(pixels, "png", path.toFile())) throw new IllegalStateException("PNG encoder unavailable");
        sink.screenshot(relative);
    }

    public void data(String name, Object data) throws Exception {
        requireOwner();
        identifier(name);
        String relative = "data/" + group + "-" + name + ".json";
        Path path = output.resolve(relative);
        Files.createDirectories(path.getParent());
        String text = new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(data) + "\n";
        byte[] encoded = text.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > 4 * 1024 * 1024) throw new IllegalStateException("Coverage data exceeds bound");
        Files.write(path, encoded, StandardOpenOption.CREATE_NEW);
        sink.artifact(relative);
    }

    /** Schedules actual integrated-server owner work; never blocks the client while awaiting it. */
    public <T> CompletableFuture<T> server(ServerAction<T> action) {
        requireOwner();
        var server = minecraft.getIntegratedServer();
        if (server == null || minecraft.player == null) throw new IllegalStateException("Coverage world unavailable");
        var playerId = minecraft.player.getUniqueID();
        var result = new CompletableFuture<T>();
        server.addScheduledTask(() -> {
            try {
                var player = server.getPlayerList().getPlayerByUUID(playerId);
                if (player == null) throw new IllegalStateException("Coverage player unavailable");
                result.complete(action.run(server.getWorld(0), player));
            } catch (Throwable failure) { result.completeExceptionally(failure); }
        });
        return result;
    }

    @FunctionalInterface public interface ServerAction<T> {
        T run(WorldServer world, EntityPlayerMP player) throws Exception;
    }

    interface Sink {
        void check(String id, boolean passed, String detail);
        void observed(String key, Object value);
        void screenshot(String relative);
        void artifact(String relative);
    }

    private static void identifier(String value) {
        if (!value.matches("[a-zA-Z][a-zA-Z0-9_]{0,79}")) throw new IllegalArgumentException("Invalid coverage identifier");
    }
}
