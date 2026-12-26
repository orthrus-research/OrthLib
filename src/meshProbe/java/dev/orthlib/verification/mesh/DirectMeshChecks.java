package dev.orthlib.verification.mesh;

import dev.orthlib.client.mesh.MeshEmission;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Explicit separate caller buffer; it is never described as the chunk's borrowed sink. */
final class DirectMeshChecks {
    private DirectMeshChecks() { }

    static Result emit(ObservedMeshChunk.Attempt attempt, boolean smooth, Mode mode) {
        if (attempt.directCosts.size() >= 5) throw new IllegalStateException("Too many native direct cost samples");
        MeshCosts.Span setupTiming = MeshCosts.start();
        BufferBuilder buffer = new BufferBuilder(4096);
        buffer.begin(7, DefaultVertexFormats.BLOCK);
        boolean hostCleaned = false;
        try {
        for (int vertex = 0; vertex < 4; vertex++) {
            buffer.pos(-99 + vertex, -99, -99).color(17, 33, 55, 255).tex(0, 0).lightmap(0, 0).endVertex();
        }
        int[] before = buffer.getVertexState().getRawBuffer();
        var fired = new AtomicBoolean();
        IBlockAccess view = mode == Mode.NORMAL ? attempt.cache : new DelegatingView(attempt.cache) {
            @Override public int getCombinedLight(BlockPos position, int minimum) {
                if (fired.compareAndSet(false, true)) {
                    if (mode == Mode.THROW) throw new InjectedFailure();
                    attempt.task.finish(); // Actual native request cancellation, not a manufactured token.
                }
                return super.getCombinedLight(position, minimum);
            }
        };
        var plan = MeshModels.current.body();
        var capture = attempt.capture();
        var renderer = Minecraft.getMinecraft().getBlockRendererDispatcher().getBlockModelRenderer();
        var state = MeshModels.MACHINE.getDefaultState();
        int capacityBefore = buffer.getByteBuffer().capacity();
        var setupCost = setupTiming.end();
        String kind;
        String reason = "";
        int vertices = 0;
        boolean injectedCaught = false;
        Map<String, Object> emissionCost;
        MeshCosts.Span emissionTiming = MeshCosts.start();
        MeshEmission result = null;
        try {
            result = plan.emit(capture, renderer, view, state, attempt.owner.machinePosition, buffer, smooth, false, 0);
        } catch (RuntimeException failure) {
            if (mode != Mode.THROW || !causedByInjection(failure)) throw failure;
            injectedCaught = true;
        } finally { emissionCost = emissionTiming.end(); }
        MeshCosts.Span inspectionTiming = MeshCosts.start();
        if (injectedCaught) kind = "Exception";
        else {
            if (result instanceof MeshEmission.Written written) { kind = "Written"; vertices = written.vertices(); }
            else if (result instanceof MeshEmission.Rejected rejected) { kind = "Rejected"; reason = rejected.reason().name(); }
            else if (result instanceof MeshEmission.Invalidated invalidated) {
                kind = "Invalidated"; reason = invalidated.reason().name(); vertices = invalidated.vertices();
            } else throw new IllegalStateException("Unknown direct emission result");
        }
        int afterVertices = buffer.getVertexCount();
        int[] after = buffer.getVertexState().getRawBuffer();
        boolean prefix = Arrays.equals(before, Arrays.copyOf(after, before.length));
        int capacityAfter = buffer.getByteBuffer().capacity();
        var inspectionCost = inspectionTiming.end();
        // Success here proves the library left finalization to this borrowing host.
        MeshCosts.Span finalizationTiming = MeshCosts.start();
        buffer.finishDrawing();
        buffer.reset();
        hostCleaned = true;
        var finalizationCost = finalizationTiming.end();
        var data = new LinkedHashMap<String, Object>();
        data.put("kind", kind);
        data.put("reason", reason);
        data.put("vertices", vertices);
        data.put("beforeVertices", 4);
        data.put("afterVertices", afterVertices);
        data.put("beforeBytes", before.length * 4);
        data.put("afterBytes", after.length * 4);
        data.put("sentinelUnchanged", prefix);
        data.put("allBytesUnchanged", Arrays.equals(before, after));
        data.put("hostFinalized", true);
        data.put("hostReset", buffer.getVertexCount() == 0);
        data.put("callbackFired", fired.get());
        data.put("injectedCaught", injectedCaught);
        data.put("actualNativeTaskFinished", attempt.task.isFinished());
        var cost = new LinkedHashMap<String, Object>();
        cost.put("call", attempt.directCosts.size() + 1);
        cost.put("sequence", attempt.id == 1 && attempt.directCosts.isEmpty() ? "first-observed-direct" : "subsequent-direct");
        cost.put("thread", Thread.currentThread().threadId());
        cost.put("smooth", smooth);
        cost.put("mode", mode.name());
        cost.put("bufferScope", "separate-mesh-only-host-buffer");
        cost.put("requestedCapacityInts", 4096);
        cost.put("capacityBeforeBytes", capacityBefore);
        cost.put("capacityAfterBytes", capacityAfter);
        cost.put("setup", setupCost);
        cost.put("emission", emissionCost);
        cost.put("inspection", inspectionCost);
        cost.put("hostFinalizeReset", finalizationCost);
        cost.put("outcome", Map.copyOf(data));
        attempt.directCosts.add(Map.copyOf(cost));
        return new Result(Map.copyOf(data), after);
        } finally {
            // Successful and deliberately injected cases finalize once inside the measured
            // host interval. Unexpected exits still release this host's logical staging.
            if (!hostCleaned) {
                try { buffer.finishDrawing(); } catch (IllegalStateException alreadyFinalized) { }
                buffer.reset();
            }
        }
    }

    static int colorDifferences(Result a, Result b) {
        if (a.words.length != b.words.length) throw new IllegalStateException("AO comparison count differs");
        int different = 0;
        for (int offset = 4 * 7 + 3; offset < a.words.length; offset += 7) {
            if (a.words[offset] != b.words[offset]) different++;
        }
        return different;
    }

    private static boolean causedByInjection(Throwable failure) {
        for (int depth = 0; failure != null && depth < 16; depth++, failure = failure.getCause()) {
            if (failure instanceof InjectedFailure) return true;
        }
        return false;
    }

    enum Mode { NORMAL, THROW, CANCEL_REQUEST }
    record Result(Map<String, Object> observed, int[] words) { }
    private static final class InjectedFailure extends RuntimeException { }

    private static class DelegatingView implements IBlockAccess {
        private final IBlockAccess delegate;
        DelegatingView(IBlockAccess delegate) { this.delegate = delegate; }
        @Override public TileEntity getTileEntity(BlockPos pos) { return delegate.getTileEntity(pos); }
        @Override public int getCombinedLight(BlockPos pos, int light) { return delegate.getCombinedLight(pos, light); }
        @Override public IBlockState getBlockState(BlockPos pos) { return delegate.getBlockState(pos); }
        @Override public boolean isAirBlock(BlockPos pos) { return delegate.isAirBlock(pos); }
        @Override public Biome getBiome(BlockPos pos) { return delegate.getBiome(pos); }
        @Override public int getStrongPower(BlockPos pos, EnumFacing side) { return delegate.getStrongPower(pos, side); }
        @Override public WorldType getWorldType() { return delegate.getWorldType(); }
        @Override public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean fallback) { return delegate.isSideSolid(pos, side, fallback); }
    }
}
