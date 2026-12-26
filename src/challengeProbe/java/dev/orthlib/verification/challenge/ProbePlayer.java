package dev.orthlib.verification.challenge;

import com.mojang.authlib.GameProfile;
import dev.orthlib.api.challenge.Reading;
import io.netty.buffer.ByteBuf;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.EnumConnectionState;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.handshake.NetworkDispatcher;
import net.minecraftforge.fml.common.network.internal.FMLProxyPacket;

/** A player whose client is a channel in memory: the server's own login, logout and respawn, and the packets it sends. */
final class ProbePlayer {

    /** One OrthLib packet. {@code present} is false for "this challenge no longer does anything". */
    record Told(String challenge, boolean present, float load, float uncovered) {
    }

    final String name;
    final GameProfile profile;
    private final boolean hasOrthLib;

    Reading air;
    Reading heat = Reading.nothing();
    EntityPlayerMP body;
    /** Steps taken, counted by the times the air source was asked. */
    int steps;
    /** The step in which the challenge first did damage, or 0. */
    int harmedAtStep;
    int harms;
    int lastHarmTick;
    final List<Told> told = new ArrayList<>();
    private EmbeddedChannel client;

    ProbePlayer(String name, Reading air, boolean hasOrthLib) {
        this.name = name;
        this.air = air;
        this.hasOrthLib = hasOrthLib;
        profile = new GameProfile(
            UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8)), name);
    }

    void logIn(MinecraftServer server) throws ReflectiveOperationException {
        var manager = new NetworkManager(EnumPacketDirection.SERVERBOUND);
        client = new EmbeddedChannel(manager);
        manager.setConnectionState(EnumConnectionState.PLAY);
        var dispatcher = NetworkDispatcher.allocAndSet(manager, server.getPlayerList());
        // The handshake would fill this from the client's own list.
        var mods = NetworkDispatcher.class.getDeclaredMethod("setModList", Map.class);
        mods.setAccessible(true);
        mods.invoke(dispatcher, hasOrthLib ? Map.of("orthlib", "probe") : Map.of());
        body = server.getPlayerList().createPlayerForUser(profile);
        server.getPlayerList().initializeConnectionToPlayer(manager, body,
            new NetHandlerPlayServer(server, manager, body));
    }

    void logOut(MinecraftServer server) {
        server.getPlayerList().playerLoggedOut(body);
        receive();
        client.close();
    }

    void respawn(MinecraftServer server) {
        body = server.getPlayerList().recreatePlayerEntity(body, 0, false);
        body.connection.player = body;
    }

    /** Takes what the server sent since the last call. */
    void receive() {
        for (Object message = client.readOutbound(); message != null; message = client.readOutbound()) {
            if (message instanceof FMLProxyPacket packet && packet.channel().equals("orthlib")) {
                ByteBuf data = packet.payload().copy();
                data.readByte();
                String challenge = ByteBufUtils.readUTF8String(data);
                boolean present = (data.readByte() & 1) != 0;
                float load = present ? data.readFloat() : 0;
                if (present) data.readFloat();
                told.add(new Told(challenge, present, load, present ? data.readFloat() : 1));
                data.release();
            }
        }
    }

    NBTTagCompound persisted() {
        var data = body.getEntityData();
        if (!data.hasKey(EntityPlayer.PERSISTED_NBT_TAG)) {
            data.setTag(EntityPlayer.PERSISTED_NBT_TAG, new NBTTagCompound());
        }
        return data.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
    }

    NBTTagCompound saved() {
        return persisted().getCompoundTag("orthlib:challenges");
    }

    double savedLoad(String challenge) {
        return saved().getCompoundTag("loads").getCompoundTag(challenge).getDouble("load");
    }
}
