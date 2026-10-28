package dev.orthlib.testkit;

import java.nio.file.Path;

public final class CheckpointChild {
    private CheckpointChild() {}
    public static void main(String[] args) throws Exception {
        var fingerprints = new ProcessCheckpoint.Fingerprints(args[1], args[2], args[3]);
        var receipt = ProcessCheckpoint.resume(Path.of(args[0]), "inventory-saved", fingerprints);
        if (receipt.payload().length != 3 || receipt.payload()[0] != 7) throw new AssertionError("payload");
        byte[] detached = receipt.payload(); detached[0] = 99;
        if (receipt.payload()[0] != 7) throw new AssertionError("ownership");
        System.out.println(receipt.producer() + " -> " + receipt.consumer());
    }
}
