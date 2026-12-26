package dev.orthlib.minecraft.network;

import dev.orthlib.OrthLib;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.fml.common.network.handshake.NetworkDispatcher;

/** Which players' clients have OrthLib. A client may play without it, and is sent nothing it does not know. */
public final class OrthLibClients {

    private OrthLibClients() {
    }

    public static boolean has(EntityPlayerMP player) {
        if (player.connection == null) return false;
        var dispatcher = NetworkDispatcher.get(player.connection.netManager);
        return dispatcher != null && dispatcher.getModList().containsKey(OrthLib.MOD_ID);
    }
}
