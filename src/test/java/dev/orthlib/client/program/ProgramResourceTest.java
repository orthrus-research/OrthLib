package dev.orthlib.client.program;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

@SuppressWarnings("try") // Scope acquisition and close are the tested effects.
class ProgramResourceTest {
    private static final UniformSpec U = new UniformSpec("u_value", UniformValue.Type.FLOAT, false, new UniformValue.Float1(0));
    private static final ProgramDefinition DEFINITION = new ProgramDefinition("fixture", "vertex", "fragment", List.of(U));

    private static final class Backend implements ProgramBackend {
        int next = 1, bound = 900, calls, writes, failWrite = -1, failUse = -1, uses;
        Stage failCompile;
        boolean failLink, zeroAllocation, failDelete;
        Error compileError, useError;
        List<ActiveUniform> active = List.of(new ActiveUniform("u_value", UniformValue.Type.FLOAT, 1));
        final Set<Integer> shaders = new HashSet<>(), programs = new HashSet<>();
        final Map<Integer, Stage> stages = new HashMap<>();
        final Map<Integer, Map<Integer, UniformValue>> values = new HashMap<>();
        final List<String> trace = new ArrayList<>();
        @Override public boolean supported() { return true; }
        @Override public int createShader(Stage stage) {
            calls++;
            if (zeroAllocation) return 0;
            int id = next++; shaders.add(id); stages.put(id, stage); trace.add("shader+" + id); return id;
        }
        @Override public void source(int shader, String source) { calls++; }
        @Override public void compile(int shader) { calls++; if (compileError != null) throw compileError; }
        @Override public boolean compiled(int shader) { calls++; return stages.get(shader) != failCompile; }
        @Override public String shaderLog(int shader, int maximum) { calls++; return "compile rejected"; }
        @Override public int createProgram() { calls++; int id = next++; programs.add(id); trace.add("program+" + id); return id; }
        @Override public void attach(int program, int shader) { calls++; }
        @Override public void detach(int program, int shader) { calls++; }
        @Override public void link(int program) { calls++; }
        @Override public boolean linked(int program) { calls++; return !failLink; }
        @Override public String programLog(int program, int maximum) { calls++; return "link rejected"; }
        @Override public List<ActiveUniform> activeUniforms(int program, int maximum) { calls++; return active; }
        @Override public int uniformLocation(int program, String name) { calls++; return 0; }
        @Override public int currentProgram() { calls++; return bound; }
        @Override public void useProgram(int program) {
            calls++; uses++;
            if (uses == failUse && useError != null) throw useError;
            if (uses == failUse) throw new IllegalStateException("use rejected");
            bound = program; trace.add("bind" + program);
        }
        @Override public void uniform(int location, UniformValue value) {
            calls++; writes++;
            if (writes == failWrite) throw new IllegalStateException("write rejected");
            values.computeIfAbsent(bound, ignored -> new HashMap<>()).put(location, value);
        }
        @Override public void deleteProgram(int program) {
            calls++;
            if (failDelete) throw new IllegalStateException("delete rejected");
            assertNotEquals(bound, program, "Never delete a currently bound owned program");
            assertTrue(programs.remove(program), "Program deletion is identity-safe"); trace.add("program-" + program);
        }
        @Override public void deleteShader(int shader) {
            calls++;
            if (failDelete) throw new IllegalStateException("delete rejected");
            assertTrue(shaders.remove(shader)); trace.add("shader-" + shader);
        }
        UniformValue value(int program) { return values.get(program).get(0); }
    }

    private static final class Fixture {
        final Backend backend = new Backend();
        final AtomicReference<Object> token = new AtomicReference<>(new Object());
        final AtomicBoolean owner = new AtomicBoolean(true);
        final ProgramContext context;
        Fixture() { this(ProgramContext.Limits.DEFAULTS); }
        Fixture(ProgramContext.Limits limits) {
            context = new ProgramContext(() -> { if (!owner.get()) throw new IllegalStateException("Wrong thread"); },
                token::get, token.get(), backend, limits);
        }
        ProgramResource resource() {
            var resource = context.createResource();
            var result = resource.replace(1, DEFINITION);
            assertInstanceOf(ProgramResource.Applied.class, result, result::toString);
            return resource;
        }
        void finish() { context.close(); context.drainRetirements(); assertEquals(0, context.snapshot().nativeObjects()); }
    }

    @Test void replacementKeepsIdentityAndRetiresOldBorrowers() {
        var f = new Fixture(); var resource = f.resource(); var old = resource.borrow().orElseThrow();
        assertEquals(2, f.context.snapshot().deletedShaders());
        assertInstanceOf(ProgramResource.Applied.class, resource.replace(2, DEFINITION));
        assertEquals(ProgramResource.GenerationState.RETIRING, old.state());
        assertThrows(IllegalStateException.class, () -> old.bind(Map.of()));
        assertEquals(2, f.context.snapshot().nativeObjects());
        f.context.drainRetirements();
        assertEquals(ProgramResource.GenerationState.DELETED, old.state());
        assertEquals(2, resource.snapshot().appliedRevision());
        f.finish();
    }

    @Test void compileAndLinkFailuresPreserveAppliedGenerationAndCleanIntermediates() {
        for (var stage : ProgramBackend.Stage.values()) {
            var f = new Fixture(); var resource = f.resource(); long applied = resource.snapshot().appliedGeneration();
            f.backend.failCompile = stage;
            assertInstanceOf(ProgramResource.Failed.class, resource.replace(2, DEFINITION));
            assertEquals(applied, resource.snapshot().appliedGeneration());
            assertEquals(2, resource.snapshot().requestedRevision());
            assertEquals(1, resource.snapshot().appliedRevision());
            assertEquals(1, f.context.snapshot().nativeObjects());
            assertTrue(f.backend.shaders.isEmpty()); f.finish();
        }
        var f = new Fixture(); var resource = f.resource(); f.backend.failLink = true;
        var failed = assertInstanceOf(ProgramResource.Failed.class, resource.replace(2, DEFINITION));
        assertEquals(ProgramResource.Stage.LINK, failed.stage());
        assertEquals(1, f.backend.programs.size()); assertTrue(f.backend.shaders.isEmpty()); f.finish();
    }

    @Test void failedAllocationIsUnavailableWithoutAnAppliedGeneration() {
        var f = new Fixture(); var resource = f.context.createResource(); f.backend.zeroAllocation = true;
        assertInstanceOf(ProgramResource.Failed.class, resource.replace(1, DEFINITION));
        assertTrue(resource.borrow().isEmpty()); assertEquals(0, f.context.snapshot().nativeObjects()); f.finish();
    }

    @Test void nestedBindingsRestorePinnedRetiringGenerationAndForeignProgram() {
        var f = new Fixture(); var a = f.resource(); var b = f.resource(); var old = a.borrow().orElseThrow();
        int idA, idB;
        try (var outer = old.bind(Map.of("u_value", new UniformValue.Float1(7)))) {
            idA = f.backend.bound;
            try (var inner = b.borrow().orElseThrow().bind(Map.of())) {
                idB = f.backend.bound;
                assertNotEquals(idA, idB);
                assertInstanceOf(ProgramResource.Applied.class, a.replace(2, DEFINITION));
                a.close();
                f.context.drainRetirements();
                assertTrue(f.backend.programs.contains(idA));
                assertEquals(ProgramResource.GenerationState.RETIRING, old.state());
            }
            assertEquals(idA, f.backend.bound); assertEquals(new UniformValue.Float1(7), f.backend.value(idA));
        }
        assertEquals(900, f.backend.bound);
        f.context.drainRetirements(); assertFalse(f.backend.programs.contains(idA)); f.finish();
    }

    @Test void nestedSameProgramRestoresOuterValuesAndEveryNewBindWritesDefaults() {
        var f = new Fixture(); var borrower = f.resource().borrow().orElseThrow();
        try (var outer = borrower.bind(Map.of("u_value", new UniformValue.Float1(1)))) {
            int id = f.backend.bound;
            try (var inner = borrower.bind(Map.of("u_value", new UniformValue.Float1(2)))) {
                assertEquals(new UniformValue.Float1(2), f.backend.value(id));
            }
            assertEquals(new UniformValue.Float1(1), f.backend.value(id));
        }
        try (var next = borrower.bind(Map.of())) { assertEquals(new UniformValue.Float1(0), f.backend.value(f.backend.bound)); }
        f.finish();
    }

    @Test void callbackExceptionStillRestoresBinding() {
        var f = new Fixture(); var borrower = f.resource().borrow().orElseThrow();
        assertThrows(UnsupportedOperationException.class, () -> {
            try (var ignored = borrower.bind(Map.of())) { throw new UnsupportedOperationException("draw failed"); }
        });
        assertEquals(900, f.backend.bound); assertEquals(0, f.context.snapshot().activeBindings()); f.finish();
    }

    @Test void failedUniformUploadRestoresAndUnpins() {
        var f = new Fixture(); var borrower = f.resource().borrow().orElseThrow(); f.backend.failWrite = 1;
        assertThrows(IllegalStateException.class, () -> borrower.bind(Map.of()));
        assertEquals(900, f.backend.bound); assertEquals(0, f.context.snapshot().activeBindings()); f.finish();
    }

    @Test void failedRestorationRetainsPinUntilExplicitRecovery() {
        var f = new Fixture(); var resource = f.resource(); var borrower = resource.borrow().orElseThrow();
        var binding = borrower.bind(Map.of()); resource.close(); f.backend.failUse = 2;
        assertThrows(IllegalStateException.class, binding::close);
        assertEquals(1, f.context.snapshot().activeBindings());
        assertEquals(0, f.context.drainRetirements().deleted());
        f.context.recoverBindings(); binding.close();
        assertEquals(900, f.backend.bound); assertEquals(0, f.context.snapshot().activeBindings());
        f.context.drainRetirements(); f.finish();
    }

    @Test void failedBindAndRollbackCannotLoseTheOwnedPin() {
        var f = new Fixture(); var borrower = f.resource().borrow().orElseThrow();
        f.backend.failWrite = 1; f.backend.failUse = 2;
        assertThrows(IllegalStateException.class, () -> borrower.bind(Map.of()));
        assertEquals(1, f.context.snapshot().activeBindings());
        assertThrows(IllegalStateException.class, () -> borrower.bind(Map.of()));
        f.context.recoverBindings(); assertEquals(0, f.context.snapshot().activeBindings()); f.finish();
    }

    @Test void fatalRestorationTakesPrecedenceOverOrdinaryUploadFailure() {
        var f = new Fixture(); var borrower = f.resource().borrow().orElseThrow();
        var fatal = new AssertionError("fatal restoration");
        f.backend.failWrite = 1; f.backend.failUse = 2; f.backend.useError = fatal;
        assertSame(fatal, assertThrows(AssertionError.class, () -> borrower.bind(Map.of())));
        assertEquals(1, fatal.getSuppressed().length);
        assertInstanceOf(IllegalStateException.class, fatal.getSuppressed()[0]);
        f.context.recoverBindings(); f.finish();
    }

    @Test void contextLossAbandonsWithoutLateNativeCallsAndMakesScopesInert() {
        var f = new Fixture(); var resource = f.resource(); var borrower = resource.borrow().orElseThrow();
        var scope = borrower.bind(Map.of()); int calls = f.backend.calls;
        f.token.set(new Object()); f.context.contextLost(); scope.close(); resource.close(); f.context.close();
        assertEquals(calls, f.backend.calls); assertEquals(1, f.context.snapshot().abandonedObjects());
        assertEquals(0, f.context.snapshot().activeBindings()); assertEquals(0, f.context.snapshot().nativeObjects());
        assertEquals(ProgramResource.GenerationState.ABANDONED, borrower.state());
        assertThrows(IllegalStateException.class, () -> borrower.bind(Map.of()));
    }

    @Test void wrongThreadAndWrongContextRejectBeforeOwnershipOrNativeChanges() {
        var f = new Fixture(); var resource = f.resource(); var borrower = resource.borrow().orElseThrow();
        int calls = f.backend.calls; f.owner.set(false);
        assertThrows(IllegalStateException.class, resource::close);
        assertThrows(IllegalStateException.class, () -> resource.replace(2, DEFINITION));
        assertThrows(IllegalStateException.class, () -> borrower.bind(Map.of()));
        f.owner.set(true); assertFalse(resource.snapshot().closed()); assertEquals(calls, f.backend.calls);
        Object original = f.token.get(); f.token.set(new Object());
        assertThrows(IllegalStateException.class, () -> resource.replace(2, DEFINITION));
        assertEquals(calls, f.backend.calls); assertEquals(1, resource.snapshot().requestedRevision());
        f.token.set(original); f.finish();
    }

    @Test void optionalPresenceStillRequiresEveryActiveValueAndRejectsWrongInputsBeforeBinding() {
        var f = new Fixture(); var resource = f.context.createResource();
        var definition = new ProgramDefinition("optional", "v", "f", List.of(new UniformSpec("u_value", UniformValue.Type.FLOAT, true, null)));
        assertInstanceOf(ProgramResource.Applied.class, resource.replace(1, definition));
        var borrower = resource.borrow().orElseThrow(); int calls = f.backend.calls;
        assertThrows(IllegalArgumentException.class, () -> borrower.bind(Map.of()));
        assertThrows(IllegalArgumentException.class, () -> borrower.bind(Map.of("u_value", new UniformValue.Int1(1))));
        assertThrows(IllegalArgumentException.class, () -> borrower.bind(Map.of("other", new UniformValue.Float1(1))));
        assertEquals(calls, f.backend.calls); assertEquals(0, f.context.snapshot().activeBindings());
        f.backend.active = List.of();
        assertInstanceOf(ProgramResource.Applied.class, resource.replace(2, definition));
        try (var scope = resource.borrow().orElseThrow().bind(Map.of())) { assertEquals(1, f.context.snapshot().activeBindings()); }
        f.finish();
    }

    @Test void undeclaredMismatchedArrayAndMissingRequiredUniformsRejectPublication() {
        var cases = List.of(List.of(new ProgramBackend.ActiveUniform("other", UniformValue.Type.FLOAT, 1)),
            List.of(new ProgramBackend.ActiveUniform("u_value", UniformValue.Type.INT, 1)),
            List.of(new ProgramBackend.ActiveUniform("u_value", UniformValue.Type.FLOAT, 2)),
            List.<ProgramBackend.ActiveUniform>of());
        for (var active : cases) {
            var f = new Fixture(); var resource = f.resource(); f.backend.active = active;
            var failed = assertInstanceOf(ProgramResource.Failed.class, resource.replace(2, DEFINITION));
            assertEquals(ProgramResource.Stage.UNIFORMS, failed.stage());
            assertEquals(1, resource.snapshot().appliedRevision()); assertEquals(1, f.context.snapshot().nativeObjects()); f.finish();
        }
    }

    @Test void budgetsIncludeRetiringObjectsAndAdmissionDoesNoNativeWork() {
        var f = new Fixture(new ProgramContext.Limits(1, 3, 1, 1, 100, 2, 32)); var resource = f.resource();
        assertThrows(IllegalStateException.class, f.context::createResource);
        int calls = f.backend.calls;
        var failed = assertInstanceOf(ProgramResource.Failed.class, resource.replace(2, DEFINITION));
        assertEquals(ProgramResource.Stage.ADMISSION, failed.stage()); assertEquals(calls, f.backend.calls);
        try (var binding = resource.borrow().orElseThrow().bind(Map.of())) {
            int boundCalls = f.backend.calls;
            assertThrows(IllegalStateException.class, () -> resource.borrow().orElseThrow().bind(Map.of()));
            assertEquals(boundCalls, f.backend.calls);
        }
        f.finish();
    }

    @Test void deletionFailureRemainsBoundedAndRetryable() {
        var f = new Fixture(new ProgramContext.Limits(3, 8, 3, 3, 100, 2, 20)); var resource = f.resource();
        resource.close(); f.backend.failDelete = true;
        for (int i = 0; i < 4; i++) assertEquals(1, f.context.drainRetirements().pending());
        assertEquals(1, f.context.snapshot().nativeObjects()); assertEquals(2, f.context.snapshot().diagnostics().size());
        assertTrue(f.context.snapshot().diagnostics().stream().allMatch(d -> d.message().length() <= 20));
        f.backend.failDelete = false; assertEquals(1, f.context.drainRetirements().deleted()); f.finish();
    }

    @Test void failedIntermediateDeletionPreventsPublicationAndRetainsAllOwnedCleanup() {
        var f = new Fixture(); var resource = f.context.createResource(); f.backend.failDelete = true;
        var failure = assertInstanceOf(ProgramResource.Failed.class, resource.replace(1, DEFINITION));
        assertEquals(ProgramResource.Stage.CLEANUP, failure.stage()); assertTrue(resource.borrow().isEmpty());
        assertEquals(3, f.context.snapshot().nativeObjects()); assertEquals(3, f.context.snapshot().pendingRetirements());
        f.backend.failDelete = false; assertEquals(3, f.context.drainRetirements().deleted()); f.finish();
    }

    @Test void fatalCompileFailureRetainsTypeAndCleansAllocatedObjects() {
        var f = new Fixture(); var resource = f.context.createResource(); var fatal = new AssertionError("fatal");
        f.backend.compileError = fatal;
        assertSame(fatal, assertThrows(AssertionError.class, () -> resource.replace(1, DEFINITION)));
        assertEquals(0, f.context.snapshot().nativeObjects()); f.finish();
    }

    @Test void outOfOrderCloseRejectsWithoutUnpinning() {
        var f = new Fixture(); var borrower = f.resource().borrow().orElseThrow();
        var outer = borrower.bind(Map.of()); var inner = borrower.bind(Map.of()); int calls = f.backend.calls;
        assertThrows(IllegalStateException.class, outer::close);
        assertEquals(calls, f.backend.calls); assertEquals(2, f.context.snapshot().activeBindings());
        inner.close(); outer.close(); f.finish();
    }

    @Test void invalidDefinitionAndRevisionDoNotConsumeRequestOrAllocate() {
        var f = new Fixture(); var resource = f.resource(); int calls = f.backend.calls;
        assertThrows(IllegalArgumentException.class, () -> resource.replace(1, DEFINITION));
        var huge = new ProgramDefinition("huge", "x".repeat(1_048_576), "f", List.of());
        assertThrows(IllegalArgumentException.class, () -> resource.replace(2, huge));
        assertEquals(1, resource.snapshot().requestedRevision()); assertEquals(calls, f.backend.calls);
        assertThrows(IllegalArgumentException.class, () -> new UniformValue.Float1(Float.NaN));
        assertThrows(IllegalArgumentException.class, () -> new UniformValue.Matrix4(List.of(1f)));
        f.finish();
    }

    @Test void oversizedInputsRejectBeforeCopyAndUtf8BudgetRejectsBeforeNativeWork() {
        var f = new Fixture(new ProgramContext.Limits(2, 8, 3, 3, 100, 2, 20)); var resource = f.resource();
        var borrower = resource.borrow().orElseThrow(); int calls = f.backend.calls;
        Map<String, UniformValue> oversized = new java.util.AbstractMap<>() {
            @Override public int size() { return 1_000_000; }
            @Override public Set<Entry<String, UniformValue>> entrySet() { throw new AssertionError("Unbounded copy attempted"); }
        };
        assertThrows(IllegalArgumentException.class, () -> borrower.bind(oversized));
        List<Float> notMatrix = new java.util.AbstractList<>() {
            @Override public int size() { return 1_000_000; }
            @Override public Float get(int index) { throw new AssertionError("Unbounded copy attempted"); }
        };
        assertThrows(IllegalArgumentException.class, () -> new UniformValue.Matrix4(notMatrix));
        var utf8 = new ProgramDefinition("utf8", "é".repeat(60), "f", List.of());
        assertThrows(IllegalArgumentException.class, () -> resource.replace(2, utf8));
        assertThrows(IllegalArgumentException.class, () -> new ProgramDefinition("bad", "\ud800", "f", List.of()));
        assertEquals(calls, f.backend.calls); assertEquals(1, resource.snapshot().requestedRevision()); f.finish();
    }
}
