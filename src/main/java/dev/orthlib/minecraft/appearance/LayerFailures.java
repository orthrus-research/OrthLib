package dev.orthlib.minecraft.appearance;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Reports a block's failed narrowing of its layers, once for each block. */
final class LayerFailures {

    private static final Logger LOG = LogManager.getLogger("OrthLib");
    private static final Set<Block> REPORTED = ConcurrentHashMap.newKeySet();

    // The game's log; a test installs its own.
    static volatile BiConsumer<String, Exception> sink = (message, failure) -> LOG.error(message, failure);

    private LayerFailures() {}

    static void report(Block block, Exception failure) {
        if (!REPORTED.add(block)) return;
        try {
            sink.accept("Block " + block.getRegistryName()
                + ": narrowing its layers threw, and every layer its state allows is drawn where it does", failure);
        } catch (RuntimeException ignored) {
            // The block's failure is already contained; a failing report changes nothing else.
        }
    }
}
