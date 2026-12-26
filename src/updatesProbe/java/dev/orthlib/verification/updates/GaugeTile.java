package dev.orthlib.verification.updates;

import dev.orthlib.minecraft.updates.ChunkUpdates;
import dev.orthlib.minecraft.updates.ChunkUpdating;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;

/** The example of docs/chunk-updates.md: four numbers a client shows. */
public class GaugeTile extends TileEntity implements ChunkUpdating {

    private int[] values = new int[4];
    /** Changes not sent yet, the oldest first. The first {@code sealed} of them are due. */
    private final List<int[]> queue = new ArrayList<>();
    private int sealed;

    /** On the server. */
    public void set(int slot, int value) {
        values[slot] = value;
        markDirty();
        if (ChunkUpdates.mark(world, pos)) {
            queue.add(new int[] {slot, value});
        } else {
            var state = world.getBlockState(pos);
            world.notifyBlockUpdate(pos, state, state, 2);
        }
    }

    @Override
    public void sealUpdates() {
        sealed = queue.size();
    }

    @Override
    public void writeSealedUpdates(PacketBuffer out) {
        for (int[] change : queue.subList(0, sealed)) {
            out.writeVarInt(change[0]);
            out.writeInt(change[1]);
        }
    }

    @Override
    public void clearSealedUpdates() {
        queue.subList(0, sealed).clear();
        sealed = 0;
    }

    @Override
    public void readUpdates(PacketBuffer in) {
        while (in.isReadable()) show(in.readVarInt(), in.readInt());
    }

    /** On the client. */
    protected void show(int slot, int value) {
        values[slot] = value;
    }

    /** Call it once this tile entity is in the world in the old one's place, before it has changes of its own. */
    public void takeOver(GaugeTile old) {
        values = old.values.clone();
        queue.addAll(old.queue);
        sealed = old.sealed;
        old.queue.clear();
        old.sealed = 0;
        if (!queue.isEmpty()) ChunkUpdates.mark(world, pos);
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        tag.setIntArray("values", values);
        return super.writeToNBT(tag);
    }

    @Override
    public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        int[] read = tag.getIntArray("values");
        if (read.length == values.length) values = read;
    }

    @Override
    public NBTTagCompound getUpdateTag() {
        return writeToNBT(new NBTTagCompound());
    }

    @Override
    public SPacketUpdateTileEntity getUpdatePacket() {
        return new SPacketUpdateTileEntity(pos, 0, getUpdateTag());
    }

    @Override
    public void onDataPacket(NetworkManager manager, SPacketUpdateTileEntity packet) {
        readFromNBT(packet.getNbtCompound());
    }
}
