import dev.orthlib.api.world.BlockObservation;
import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.api.world.NonLoadingBlockView;
import dev.orthlib.api.world.VerticalBounds;
import dev.orthlib.api.world.WorldBounds;
import java.util.HashMap;
import java.util.Optional;

/** Exported-core consumer: no Minecraft, loader, test framework or external runtime library. */
public final class WorldBoundsConsumerProbe {
    public static void main(String[] args) {
        var bounds = new WorldBounds(new VerticalBounds(-1664, 384), -32, -32, 32, 32);
        var blocks = new HashMap<BlockPosition, String>();
        blocks.put(new BlockPosition(7, 0, 11), "air");
        blocks.put(new BlockPosition(7, 4096, 11), "high");
        require(blocks.size() == 2);
        var thread = Thread.currentThread();
        var view = new NonLoadingBlockView<>(bounds, () -> {
            if (Thread.currentThread() != thread) throw new IllegalStateException("owner thread required");
        }, pos -> Optional.ofNullable(blocks.get(pos)));
        require(describe(view.observe(new BlockPosition(7, 0, 11))).equals("air"));
        require(describe(view.observe(new BlockPosition(7, 16, 11))).equals("pending"));
        require(describe(view.observe(new BlockPosition(7, 4096, 11))).equals("outside"));
        require(!bounds.containsBox(0, 383, 0, 0.6, 384.8, 0.6));
        require(bounds.containsBox(0, 382.2, 0, 0.6, 384, 0.6));
        require(new VerticalBounds(Integer.MIN_VALUE, Integer.MAX_VALUE).height() == 4_294_967_295L);
        System.out.println("ORTHLIB_WORLD_CONSUMER_OK 7");
    }

    private static String describe(BlockObservation<String> observation) {
        return switch (observation) {
            case BlockObservation.Known<String> known -> known.value();
            case BlockObservation.Unavailable<String> ignored -> "pending";
            case BlockObservation.OutsideBounds<String> ignored -> "outside";
        };
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("World consumer contract failed");
    }
}
