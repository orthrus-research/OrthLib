package dev.orthlib.verification.coverage.lifetime;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.util.EnumFacing;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Exact owned primitive payload; release is logical ownership release, not a GC claim. */
final class LifetimeStaging {
    static final int WORDS = 168;
    final AtomicInteger created = new AtomicInteger();
    final AtomicInteger released = new AtomicInteger();
    final AtomicInteger live = new AtomicInteger();
    final AtomicInteger peak = new AtomicInteger();
    private final AtomicLong sequence;

    LifetimeStaging(AtomicLong sequence) { this.sequence = sequence; }

    Lease acquire() {
        int count = live.incrementAndGet();
        if (count > 3) { live.decrementAndGet(); throw new IllegalStateException("Owned staging admission exceeded three leases"); }
        created.incrementAndGet();
        peak.accumulateAndGet(count, Math::max);
        return new Lease();
    }

    final class Lease {
        final long createdSeq = sequence.incrementAndGet();
        volatile long releasedSeq;
        private int[] words = new int[WORDS];
        private Thread worker;
        private boolean closed;
        int written;
        int quads;

        synchronized void copy(IBakedModel model) {
            if (closed || worker != null) throw new IllegalStateException("Staging already claimed or released");
            worker = Thread.currentThread();
            var source = new ArrayList<BakedQuad>(model.getQuads(null, null, 0));
            for (EnumFacing face : EnumFacing.values()) source.addAll(model.getQuads(null, face, 0));
            for (BakedQuad quad : source) {
                int[] packed = quad.getVertexData();
                if (written + packed.length > words.length) throw new IllegalStateException("Staging payload exceeded fixed admission");
                System.arraycopy(packed, 0, words, written, packed.length);
                written += packed.length;
            }
            quads = source.size();
            if (written != WORDS || quads != 6) throw new IllegalStateException("Unexpected shared native model payload");
        }

        synchronized void close() {
            if (closed) return;
            if (worker != null && worker != Thread.currentThread()) throw new IllegalStateException("Another thread owns this staging lease");
            release();
        }

        /** Host recovery is permitted only after the actual prior worker has terminated. */
        synchronized void retireAfterWorkerStop() {
            LifetimeModels.owner();
            if (closed) return;
            if (worker != null && worker.isAlive()) throw new IllegalStateException("Staging still has a live native reader");
            release();
        }

        private void release() {
            closed = true;
            words = null;
            releasedSeq = sequence.incrementAndGet();
            released.incrementAndGet();
            live.decrementAndGet();
        }

        synchronized boolean isClosed() { return closed; }
    }
}
