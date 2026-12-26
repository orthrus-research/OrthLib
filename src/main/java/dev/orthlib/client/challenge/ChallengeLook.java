package dev.orthlib.client.challenge;

import dev.orthlib.minecraft.challenge.ChallengeStatus;
import java.util.Objects;
import java.util.function.Function;
import net.minecraft.util.ResourceLocation;
import org.jspecify.annotations.Nullable;

/**
 * How one challenge looks. <b>Version 0.1: this may still change.</b> {@link #plain()} is what OrthLib draws by itself,
 * and each method returns a copy with one thing changed.
 *
 * <p>Whatever a look does, OrthLib decides when it is drawn: never in creative or spectator, nor with the HUD hidden.
 * The code of a look runs on the client thread, once for each frame.
 */
public final class ChallengeLook {

    /** Draws a meter or the screen's edges in a mod's own way. */
    @FunctionalInterface
    public interface Drawing {

        /**
         * Draws within the area. Each time, blending, textures, the depth test and the alpha test are on, lighting is off,
         * shading is flat and the colour is white. OrthLib puts those back afterwards, and pops matrices left pushed on
         * the model view.
         *
         * <p>It cannot put back anything else, so leave as it was: whatever is set through {@code GL11} directly and not
         * through {@code GlStateManager}, scissor, culling, the active texture unit, the projection matrix and the
         * translation of the shared vertex buffer. Never pop more matrices than were pushed. A drawing that begins the
         * shared buffer must draw it before it returns; one that does not counts as having thrown.
         */
        void draw(ChallengeStatus status, Area area);
    }

    /**
     * Where to draw, in the scaled pixels of the game's own HUD.
     *
     * @param width {@value ChallengeMeter#WIDTH} for a meter, the whole screen's for the edges
     * @param height {@value ChallengeMeter#HEIGHT} for a meter, the whole screen's for the edges
     * @param strength how strong the player wants the edges, above 0 and at most 1: multiply the opacity by it. Always 1
     *     for a meter
     * @param partialTicks how far the frame is between two ticks, 0 to 1
     */
    public record Area(int left, int top, int width, int height, double strength, float partialTicks) {
    }

    /**
     * Edges of one colour.
     *
     * @param from the load at which they begin; they are strongest at 1
     */
    record Edges(int rgb, double from) {
    }

    private static final ChallengeLook PLAIN = new ChallengeLook(null, null, null, null, null, true, true);

    private final @Nullable Integer color;
    private final @Nullable Function<ChallengeStatus, @Nullable ResourceLocation> icon;
    private final @Nullable Edges edges;
    private final @Nullable Drawing meterDrawing;
    private final @Nullable Drawing edgesDrawing;
    private final boolean hasMeter;
    private final boolean hasEdges;

    private ChallengeLook(@Nullable Integer color,
            @Nullable Function<ChallengeStatus, @Nullable ResourceLocation> icon, @Nullable Edges edges,
            @Nullable Drawing meterDrawing, @Nullable Drawing edgesDrawing, boolean hasMeter, boolean hasEdges) {
        this.color = color;
        this.icon = icon;
        this.edges = edges;
        this.meterDrawing = meterDrawing;
        this.edgesDrawing = edgesDrawing;
        this.hasMeter = hasMeter;
        this.hasEdges = hasEdges;
    }

    /** OrthLib's own look. */
    public static ChallengeLook plain() {
        return PLAIN;
    }

    /** The colour of the plain meter's bar and shape, as {@code 0xRRGGBB}. */
    public ChallengeLook color(int rgb) {
        return new ChallengeLook(requireColor(rgb), icon, edges, meterDrawing, edgesDrawing, hasMeter, hasEdges);
    }

    /** A texture in place of the plain meter's shape. The whole texture is drawn, 9 by 9. */
    public ChallengeLook icon(ResourceLocation texture) {
        Objects.requireNonNull(texture);
        return icon(status -> texture);
    }

    /**
     * As {@link #icon(ResourceLocation)}, chosen anew for each frame, such as a full, a half and an empty one. Null is
     * the plain shape.
     */
    public ChallengeLook icon(Function<ChallengeStatus, @Nullable ResourceLocation> texture) {
        return new ChallengeLook(color, Objects.requireNonNull(texture), edges, meterDrawing, edgesDrawing, hasMeter,
            hasEdges);
    }

    /**
     * Plain edges of another colour, or that begin at another load.
     *
     * @param rgb as {@code 0xRRGGBB}
     * @param from the load at which they begin, 0 or more and below 1. They grow from there and are strongest at 1
     * @throws IllegalArgumentException if either is outside its range
     */
    public ChallengeLook edges(int rgb, double from) {
        if (!(from >= 0 && from < 1)) throw new IllegalArgumentException("Edges begin at a load from 0 to below 1: " + from);
        return new ChallengeLook(color, icon, new Edges(requireColor(rgb), from), meterDrawing, null, hasMeter, true);
    }

    /** A meter of the mod's own in place of the plain one, in the same row beside the hunger bar. */
    public ChallengeLook meter(Drawing drawing) {
        return new ChallengeLook(color, icon, edges, Objects.requireNonNull(drawing), edgesDrawing, true, hasEdges);
    }

    /**
     * Edges of the mod's own in place of the plain ones, drawn beneath the HUD at every load. Leave the middle of the
     * screen clear, and never flash: a flicker of more than three times a second can harm a player. They are not drawn
     * for a player who turned the edges off.
     */
    public ChallengeLook edges(Drawing drawing) {
        return new ChallengeLook(color, icon, edges, meterDrawing, Objects.requireNonNull(drawing), hasMeter, true);
    }

    /** No meter and no row for one. */
    public ChallengeLook withoutMeter() {
        return new ChallengeLook(color, icon, edges, null, edgesDrawing, false, hasEdges);
    }

    /** Nothing at the screen's edges. */
    public ChallengeLook withoutEdges() {
        return new ChallengeLook(color, icon, edges, meterDrawing, null, hasMeter, false);
    }

    private static int requireColor(int rgb) {
        if (rgb < 0 || rgb > 0xFFFFFF) {
            throw new IllegalArgumentException("A colour is from 0x000000 to 0xFFFFFF: 0x" + Integer.toHexString(rgb));
        }
        return rgb;
    }

    int colorOr(int plain) {
        return color == null ? plain : color;
    }

    Edges edgesOr(Edges plain) {
        return edges == null ? plain : edges;
    }

    @Nullable Function<ChallengeStatus, @Nullable ResourceLocation> icon() {
        return icon;
    }

    @Nullable Drawing meterDrawing() {
        return meterDrawing;
    }

    @Nullable Drawing edgesDrawing() {
        return edgesDrawing;
    }

    boolean hasMeter() {
        return hasMeter;
    }

    boolean hasEdges() {
        return hasEdges;
    }
}
