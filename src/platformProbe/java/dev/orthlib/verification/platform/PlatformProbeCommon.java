package dev.orthlib.verification.platform;

import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/** Dedicated-server fixture path with no client or graphics linkage. */
public class PlatformProbeCommon {
    private PlatformReceipt receipt;
    private boolean started;
    private boolean finished;
    private int ticks;

    public void install() {
        try {
            receipt = new PlatformReceipt("server");
            MinecraftForge.EVENT_BUS.register(this);
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot install isolated server platform probe", failure);
        }
    }

    public void serverStarted() {
        started = true;
    }

    @SubscribeEvent
    public final void serverTick(TickEvent.ServerTickEvent event) {
        if (receipt == null || !started || finished || event.phase != TickEvent.Phase.END || ++ticks < 3) return;
        finished = true;
        MinecraftForge.EVENT_BUS.unregister(this);
        MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
        try {
            Runnable requireThread = () -> {
                if (!server.isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong server thread");
            };
            receipt.commonChecks(requireThread);
            receipt.check("dedicated_server", server.isDedicatedServer(), "Dedicated-server bootstrap, not an integrated client server");
            receipt.check("server_started", started, "FML server-started event preceded observed server ticks");
            receipt.check("server_thread", server.isCallingFromMinecraftThread(), "Probe executes on the owning server thread");
            receipt.check("world_available", server.getEntityWorld() != null, "Fresh project-owned server world initialized");
            receipt.observed.put("serverTicksAfterStarted", ticks);
        } catch (Exception | LinkageError failure) {
            receipt.failure(failure);
        } finally {
            try {
                receipt.finish();
            } catch (Exception failure) {
                throw new IllegalStateException("Cannot write server platform receipt", failure);
            } finally {
                if (PlatformReceipt.exitRequested()) server.initiateShutdown();
            }
        }
    }
}
