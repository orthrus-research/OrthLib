package dev.orthlib.client.mesh;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class MeshCaptureTest {
    private final Object request = new String("request");
    private final Object world = new String("world");
    private final Object atlas = new String("atlas");
    private final MeshCapture.Identity captured = new MeshCapture.Identity(request, world, atlas);

    @Test void equalValuesDoNotReplaceIdentity() {
        assertEquals(MeshFailure.REQUEST_CHANGED, capture(new MeshCapture.Identity(new String("request"), world, atlas)).assess());
        assertEquals(MeshFailure.WORLD_CHANGED, capture(new MeshCapture.Identity(request, new String("world"), atlas)).assess());
        assertEquals(MeshFailure.ATLAS_CHANGED, capture(new MeshCapture.Identity(request, world, new String("atlas"))).assess());
        assertNull(capture(captured).assess());
    }

    @Test void retirementAndFailurePrecedenceAreExplicit() {
        assertEquals(MeshFailure.WORLD_CHANGED, capture(null).assess());
        assertEquals(MeshFailure.WORLD_CHANGED, capture(new MeshCapture.Identity(new Object(), new Object(), new Object())).assess());
        assertEquals(MeshFailure.ATLAS_CHANGED, capture(new MeshCapture.Identity(new Object(), world, new Object())).assess());
    }

    @Test void threadAdmissionPrecedesCurrentStateCallback() {
        AtomicInteger reads = new AtomicInteger();
        MeshCapture capture = new MeshCapture(captured, () -> { throw new IllegalStateException("Wrong thread"); }, () -> {
            reads.incrementAndGet(); return captured;
        });
        assertThrows(IllegalStateException.class, capture::assess);
        assertThrows(IllegalStateException.class, capture::enterEmission);
        assertEquals(0, reads.get());
    }

    @Test void reentrantCurrentStateCallbackRejectsAndUnwinds() {
        AtomicReference<MeshCapture> holder = new AtomicReference<>();
        AtomicInteger calls = new AtomicInteger();
        MeshCapture capture = new MeshCapture(captured, () -> { }, () -> {
            if (calls.getAndIncrement() == 0) holder.get().assess();
            return captured;
        });
        holder.set(capture);
        assertThrows(IllegalStateException.class, capture::assess);
        assertNull(capture.assess());
    }

    @Test void exclusiveEmissionGuardCanBeReusedAfterScopeExit() {
        MeshCapture capture = capture(captured);
        capture.enterEmission();
        assertThrows(IllegalStateException.class, capture::enterEmission);
        capture.leaveEmission();
        assertDoesNotThrow(capture::enterEmission);
        capture.leaveEmission();
    }

    @Test void capturedIdentityCannotContainMissingComponents() {
        assertThrows(NullPointerException.class, () -> new MeshCapture.Identity(null, world, atlas));
        assertThrows(NullPointerException.class, () -> new MeshCapture.Identity(request, null, atlas));
        assertThrows(NullPointerException.class, () -> new MeshCapture.Identity(request, world, null));
    }

    private MeshCapture capture(MeshCapture.Identity current) { return new MeshCapture(captured, () -> { }, () -> current); }
}
