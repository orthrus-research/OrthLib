package dev.orthlib.minecraft.challenge;

import dev.orthlib.OrthLib;
import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.challenge.Stage;
import dev.orthlib.minecraft.network.OrthLibClients;
import java.nio.file.Path;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.INetHandler;
import net.minecraft.network.play.server.SPacketCustomSound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.SoundCategory;
import net.minecraft.world.EnumDifficulty;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;
import org.jspecify.annotations.Nullable;

/** Ties the challenge step to the running game. Public only for OrthLib's own mod class and the event bus. */
public final class ChallengeService {

    private static final String CHANNEL = OrthLib.MOD_ID;
    private static @Nullable SimpleNetworkWrapper network;

    private final Path answers;

    private ChallengeService(Path answers) {
        this.answers = answers;
    }

    /** Called once by OrthLib, before the game's registries are filled. */
    public static ChallengeService install(Path configDirectory) {
        SimpleNetworkWrapper channel = NetworkRegistry.INSTANCE.newSimpleChannel(CHANNEL);
        channel.registerMessage((ChallengePacket packet, MessageContext context) -> {
            INetHandler server = context.netHandler;
            FMLCommonHandler.instance().getWorldThread(server).addScheduledTask(() -> packet.receive(server));
            return null;
        }, ChallengePacket.class, 0, Side.CLIENT);
        network = channel;
        var service = new ChallengeService(configDirectory.resolve("orthlib").resolve("challenge-answers.json"));
        MinecraftForge.EVENT_BUS.register(service);
        return service;
    }

    public void serverStarting() {
        Challenges.STEP.forgetAll();
        Challenges.FILE.load(answers);
    }

    public void serverStopped() {
        Challenges.STEP.forgetAll();
    }

    @SubscribeEvent
    public void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server != null) Challenges.STEP.tick(server.getPlayerList().getPlayers());
    }

    /** The loads are in the player's data already, which the game saves right after this. */
    @SubscribeEvent
    public void loggedOut(net.minecraftforge.fml.common.gameevent.PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.player instanceof EntityPlayerMP player) Challenges.STEP.forget(player);
    }

    /** Forge has copied the saved loads to the new body by now; only death ends them. */
    @SubscribeEvent
    public void cloned(PlayerEvent.Clone event) {
        if (event.isWasDeath() && event.getEntityPlayer() instanceof EntityPlayerMP player) Challenges.STEP.reborn(player);
    }

    /** Comes on the network's thread. The client's own first takes what this server told before, then forgets it. */
    @SubscribeEvent
    public void leftServer(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        INetHandler server = event.getHandler();
        FMLCommonHandler.instance().getWorldThread(server).addScheduledTask(() -> ChallengePacket.forgetReceived(server));
    }

    static final class ServerGame implements ChallengeStep.Game {

        @Override
        public boolean peaceful(EntityPlayerMP player) {
            return player.world.getDifficulty() == EnumDifficulty.PEACEFUL;
        }

        @Override
        public void show(EntityPlayerMP player, ChallengeKey challenge, @Nullable ChallengeStatus status) {
            if (network != null && OrthLibClients.has(player)) network.sendTo(new ChallengePacket(challenge, status), player);
        }

        /** Sent by name, as the server need not know the sound. */
        @Override
        public void play(EntityPlayerMP player, Stage.Sound sound) {
            if (player.connection == null) return;
            player.connection.sendPacket(new SPacketCustomSound(sound.name(), SoundCategory.PLAYERS, player.posX,
                player.posY + player.getEyeHeight(), player.posZ, (float) sound.volume(), (float) sound.pitch()));
        }
    }
}
