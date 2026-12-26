package dev.orthlib.verification.coverage;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

/** One independently collected native scene group; registered before native registries. */
public interface CoverageScenario {
    String group();
    default void prepareServer(WorldServer world, EntityPlayerMP player, BlockPos origin) throws Exception { }
    default boolean clientReady(CoverageContext context) { return true; }
    default void start(CoverageContext context) throws Exception { }
    /** Called after actual native rendered frames; true means all declared scene checks finished. */
    boolean frame(CoverageContext context) throws Exception;
    /** Stop private readers before world teardown; attempt all cleanup and permit retry after failure. */
    default void close(CoverageContext context) throws Exception { }
    /** Runs after native world teardown and worker shutdown; retire borrowed-model generations here. */
    default void afterWorldClosed(CoverageContext context) throws Exception { }
}
