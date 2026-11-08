package dev.orthlib.verification.platform;

import net.minecraft.client.Minecraft;

import java.nio.file.Path;

/** Explicit development fixture extension; never included in production artifacts. */
public interface PlatformClientExtension {
    String name();

    /** Runs synchronously on the current client/context thread; owns all temporary fixture resources. */
    void run(Minecraft minecraft, CheckSink checks, Path output) throws Exception;

    interface CheckSink {
        void check(String id, boolean passed, String detail);
        void observed(String key, Object value);
        /** Register a completed PNG below the fixture's screenshots directory. */
        void screenshot(String relativePath);
    }
}
