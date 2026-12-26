package dev.orthlib.minecraft.appearance;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import net.minecraft.block.Block;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

/** Reports a block's failed appearance, once for each block. */
final class AppearanceFailures {

    private static final Logger LOG = LogManager.getLogger("OrthLib");
    private static final Set<Block> REPORTED = ConcurrentHashMap.newKeySet();

    // The game's log; a test installs its own.
    static volatile BiConsumer<String, @Nullable Exception> sink = (message, failure) -> LOG.error(message, failure);

    private AppearanceFailures() {}

    static void report(Block block, String what, @Nullable Exception failure) {
        if (!REPORTED.add(block)) return;
        try {
            sink.accept("Block " + block.getRegistryName() + ": its appearance " + what
                + " and answers the stored state where it does", failure);
        } catch (RuntimeException ignored) {
            // The block's failure is already contained; a failing report changes nothing else.
        }
    }
}
