package dev.orthlib.verification.challenge;

import dev.orthlib.api.challenge.StandardChallenges;
import dev.orthlib.client.challenge.ChallengeLook;
import dev.orthlib.client.challenge.ChallengeLooks;
import dev.orthlib.minecraft.challenge.ChallengeStatus;
import dev.orthlib.minecraft.challenge.Challenges;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.MovingSound;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.init.SoundEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.event.sound.PlaySoundEvent;
import net.minecraftforge.client.event.sound.SoundEvent.SoundSourceEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;

/**
 * A mod's own looks, by the client command {@code /challengelook plain|icon|own|hidden|throwing|unfinished}, with a loop that
 * follows the load of the air while the look is {@code own}. {@code text} hides or shows the values written at the top.
 * The log tells of each sound the client starts.
 */
@Mod.EventBusSubscriber(value = Side.CLIENT, modid = ChallengeProbeMod.MOD_ID)
public final class ProbeLook {

    private static final Logger LOG = LogManager.getLogger("OrthLib Challenge Probe");
    private static final List<Challenges.Registration> LOOKS = new ArrayList<>();
    private static final ResourceLocation CALM = new ResourceLocation("textures/items/snowball.png");
    private static final ResourceLocation BAD = new ResourceLocation("textures/items/ender_pearl.png");
    private static String chosen = "plain";
    private static Breath breath;
    private static int ticks;

    private ProbeLook() {
    }

    @SubscribeEvent
    public static void models(ModelRegistryEvent event) {
        ClientCommandHandler.instance.registerCommand(new CommandBase() {
            @Override
            public String getName() {
                return "challengelook";
            }

            @Override
            public String getUsage(ICommandSender sender) {
                return "/challengelook plain|icon|own|hidden|throwing|unfinished|text";
            }

            @Override
            public int getRequiredPermissionLevel() {
                return 0;
            }

            @Override
            public void execute(MinecraftServer server, ICommandSender sender, String[] arguments) {
                var word = arguments.length == 0 ? "plain" : arguments[0];
                if (word.equals("text")) ReceivedOverlay.written = !ReceivedOverlay.written;
                else choose(word);
            }
        });
    }

    private static void choose(String name) {
        LOOKS.forEach(Challenges.Registration::close);
        LOOKS.clear();
        chosen = name;
        var plain = ChallengeLook.plain();
        switch (name) {
            case "icon" -> LOOKS.add(ChallengeLooks.register("probe:air", StandardChallenges.AIR, plain
                .icon(status -> status.load() < 0.5 ? CALM : BAD).color(0x40E0A0).edges(0x102060, 0.2)));
            case "own" -> {
                LOOKS.add(ChallengeLooks.register("probe:air", StandardChallenges.AIR, plain.meter(ProbeLook::pips)));
                LOOKS.add(ChallengeLooks.register("probe:heat", StandardChallenges.HEAT, plain.edges(ProbeLook::shimmer)));
            }
            case "hidden" -> LOOKS.add(
                ChallengeLooks.register("probe:air", StandardChallenges.AIR, plain.withoutMeter().withoutEdges()));
            case "throwing" -> LOOKS.add(ChallengeLooks.register("probe:air", StandardChallenges.AIR,
                plain.meter(ProbeLook::fail).edges(ProbeLook::fail).icon(status -> {
                    throw new IllegalStateException("the probe's icon");
                })));
            // Returns with the game's shared buffer begun, which would end the game if OrthLib did not close it.
            case "unfinished" -> LOOKS.add(ChallengeLooks.register("probe:air", StandardChallenges.AIR, plain.meter(
                (status, area) -> Tessellator.getInstance().getBuffer().begin(7, DefaultVertexFormats.POSITION))));
            default -> { }
        }
        LOG.info("Look: {}", name);
    }

    /** Ten squares that go out one by one. */
    private static void pips(ChallengeStatus status, ChallengeLook.Area area) {
        for (int pip = 0; pip < 10; pip++) {
            int left = area.left() + area.width() - 9 - pip * 8;
            Gui.drawRect(left, area.top(), left + 9, area.top() + 9, 0xFF101820);
            Gui.drawRect(left + 1, area.top() + 1, left + 8, area.top() + 8,
                pip < Math.round(10 * (1 - status.load())) ? 0xFF60C8F0 : 0xFF283038);
        }
    }

    /** Slow red waves at the left and right edges. */
    private static void shimmer(ChallengeStatus status, ChallengeLook.Area area) {
        if (status.load() < 0.7) return;
        double seconds = Minecraft.getSystemTime() / 1000.0;
        GlStateManager.disableTexture2D();
        GlStateManager.disableAlpha();
        GlStateManager.shadeModel(GL11.GL_SMOOTH);
        var tessellator = Tessellator.getInstance();
        for (int side = 0; side < 2; side++) {
            double edge = side == 0 ? 0 : area.width();
            double inner = side == 0 ? area.width() * 0.2 : area.width() * 0.8;
            var buffer = tessellator.getBuffer();
            GlStateManager.disableCull();
            buffer.begin(GL11.GL_QUAD_STRIP, DefaultVertexFormats.POSITION_COLOR);
            for (int row = 0; row <= 24; row++) {
                double wave = 0.6 + 0.4 * Math.sin(row * 0.8 + seconds * 2);
                float alpha = (float) (0.7 * wave * area.strength());
                buffer.pos(edge, area.height() * row / 24.0, 0).color(1F, 0.15F, 0F, alpha).endVertex();
                buffer.pos(inner, area.height() * row / 24.0, 0).color(1F, 0.15F, 0F, 0F).endVertex();
            }
            tessellator.draw();
            GlStateManager.enableCull();
        }
    }

    /** Leaves as much undone as a drawing can. */
    private static void fail(ChallengeStatus status, ChallengeLook.Area area) {
        GlStateManager.pushMatrix();
        GlStateManager.translate(40, 40, 0);
        GlStateManager.color(1, 0, 1, 0.3F);
        GlStateManager.disableTexture2D();
        Tessellator.getInstance().getBuffer().begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        throw new IllegalStateException("the probe's drawing");
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        var sounds = Minecraft.getMinecraft().getSoundHandler();
        // Once a second is enough, also while the volume is 0 and the game starts none.
        if (event.phase != TickEvent.Phase.END || !chosen.equals("own") || ++ticks % 20 != 0) return;
        if (breath != null && sounds.isSoundPlaying(breath)) return;
        var air = Challenges.received().get(StandardChallenges.AIR);
        if (air == null || air.load() < Breath.FROM) return;
        breath = new Breath();
        sounds.playSound(breath);
    }

    /** Louder as the load grows, and gone when it is low again. */
    private static final class Breath extends MovingSound {

        static final double FROM = 0.3;

        Breath() {
            super(SoundEvents.ENTITY_PLAYER_BREATH, SoundCategory.PLAYERS);
            repeat = true;
            attenuationType = AttenuationType.NONE;
            volume = 0.3F;
        }

        @Override
        public void update() {
            var air = Challenges.received().get(StandardChallenges.AIR);
            if (!chosen.equals("own") || air == null || air.load() < FROM) {
                donePlaying = true;
                LOG.info("Loop ends");
            } else {
                volume = (float) air.load();
            }
        }
    }

    @SubscribeEvent
    public static void asked(PlaySoundEvent event) {
        if (isOurs(event.getName())) LOG.info("Sound asked for: {}, {}", event.getName(), loads());
    }

    @SubscribeEvent
    public static void started(SoundSourceEvent event) {
        if (isOurs(event.getName())) LOG.info("Sound started: {}", event.getName());
    }

    private static boolean isOurs(String name) {
        return name.contains("breath") || name.contains("note.") || name.contains("bell");
    }

    private static String loads() {
        var loads = new StringBuilder();
        Challenges.received().forEach((challenge, status) -> loads.append(challenge.key()).append(' ').append(status.load())
            .append(' '));
        return loads.toString();
    }
}
