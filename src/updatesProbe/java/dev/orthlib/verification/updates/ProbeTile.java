package dev.orthlib.verification.updates;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.network.PacketBuffer;
import net.minecraft.util.math.BlockPos;

/** The example, whose client writes a line for each update it reads. */
public final class ProbeTile extends GaugeTile {

    private final List<int[]> read = new ArrayList<>();

    /** One update of one tile entity, the same text on the server and on the client. */
    static String line(BlockPos at, List<int[]> changes) {
        var text = new StringBuilder().append(at.getX()).append(',').append(at.getY()).append(',').append(at.getZ());
        if (changes.size() <= 8) {
            for (int[] change : changes) text.append(' ').append(change[0]).append('=').append(change[1]);
        } else {
            text.append(" count=").append(changes.size())
                .append(" hash=").append(Arrays.deepHashCode(changes.toArray()));
        }
        return text.toString();
    }

    @Override
    protected void show(int slot, int value) {
        super.show(slot, value);
        read.add(new int[] {slot, value});
    }

    @Override
    public void readUpdates(PacketBuffer in) {
        read.clear();
        super.readUpdates(in);
        boolean blockThere = world.getBlockState(pos).getBlock() == UpdatesProbeMod.BLOCK;
        try {
            Files.writeString(clientLog(), (blockThere ? "" : "NO BLOCK ") + line(pos, read) + "\n",
                StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    static Path clientLog() {
        return Path.of(System.getProperty("orthlib.updatesProbe.out"), "updates-client.log");
    }
}
