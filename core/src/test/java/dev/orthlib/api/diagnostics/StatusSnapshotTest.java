package dev.orthlib.api.diagnostics;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class StatusSnapshotTest {

    @Test
    void snapshotsOwnAllListsAndCompareByValue() {
        var args = new ArrayList<StatusSnapshot.Scalar>(List.of(new StatusSnapshot.IntegerValue(17)));
        var detailArgs = new ArrayList<StatusSnapshot.Scalar>(List.of(new StatusSnapshot.Text("iron")));
        var detail = new StatusSnapshot.Detail("test:missing", detailArgs);
        var details = new ArrayList<>(List.of(detail));
        var snapshot = new StatusSnapshot("test:blocked", args, details);
        args.clear();
        detailArgs.clear();
        details.clear();
        var equal = new StatusSnapshot("test:blocked", List.of(new StatusSnapshot.IntegerValue(17)),
            List.of(new StatusSnapshot.Detail("test:missing", List.of(new StatusSnapshot.Text("iron")))));
        assertEquals(equal, snapshot);
        assertEquals(equal.hashCode(), snapshot.hashCode());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.arguments().clear());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.details().clear());
        assertThrows(UnsupportedOperationException.class, () -> detail.arguments().clear());
    }

    @Test
    void scalarsAreClosedToArbitraryObjectsAndFiniteNumbersOnly() {
        assertEquals(Set.of(StatusSnapshot.Text.class, StatusSnapshot.IntegerValue.class,
            StatusSnapshot.DecimalValue.class, StatusSnapshot.BooleanValue.class),
            Set.of(StatusSnapshot.Scalar.class.getPermittedSubclasses()));
        var snapshot = new StatusSnapshot("test:values", List.of(new StatusSnapshot.Text("name"),
            new StatusSnapshot.IntegerValue(Long.MIN_VALUE), new StatusSnapshot.DecimalValue(0.125),
            new StatusSnapshot.BooleanValue(true)), List.of());
        assertEquals(4, snapshot.arguments().size());
        assertThrows(IllegalArgumentException.class, () -> new StatusSnapshot.DecimalValue(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new StatusSnapshot.DecimalValue(Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> new StatusSnapshot.DecimalValue(Double.NEGATIVE_INFINITY));
    }

    @Test
    void identifiersTextAndCollectionLimitsAreStrictAtTheirBoundaries() {
        assertDoesNotThrow(() -> StatusSnapshot.of("x:" + "a".repeat(126)));
        assertThrows(IllegalArgumentException.class, () -> StatusSnapshot.of("x:" + "a".repeat(127)));
        for (String code : new String[] { "", "reason", "X:a", ":x", "x:", "x:with space" }) {
            assertThrows(IllegalArgumentException.class, () -> StatusSnapshot.of(code));
            assertThrows(IllegalArgumentException.class, () -> new StatusSnapshot.Detail(code, List.of()));
        }
        var text = new StatusSnapshot.Text("a".repeat(256));
        assertThrows(IllegalArgumentException.class, () -> new StatusSnapshot.Text("a".repeat(257)));
        assertDoesNotThrow(() -> new StatusSnapshot("x:y", Collections.nCopies(8, text), List.of()));
        assertThrows(IllegalArgumentException.class,
            () -> new StatusSnapshot("x:y", Collections.nCopies(9, text), List.of()));
        assertThrows(IllegalArgumentException.class,
            () -> new StatusSnapshot.Detail("x:y", Collections.nCopies(9, text)));
        var detail = new StatusSnapshot.Detail("x:y", List.of());
        assertDoesNotThrow(() -> new StatusSnapshot("x:y", List.of(), Collections.nCopies(16, detail)));
        assertThrows(IllegalArgumentException.class,
            () -> new StatusSnapshot("x:y", List.of(), Collections.nCopies(17, detail)));
    }

    @Test
    void aggregateBudgetIsCheckedAcrossEveryDetailWithoutSilentTruncation() {
        List<StatusSnapshot.Scalar> full = Collections.nCopies(8, new StatusSnapshot.Text("a".repeat(256)));
        var tail = new ArrayList<StatusSnapshot.Scalar>(Collections.nCopies(7, new StatusSnapshot.Text("a".repeat(256))));
        tail.add(new StatusSnapshot.Text("b".repeat(244)));
        var details = new ArrayList<>(List.of(new StatusSnapshot.Detail("x:y", full),
            new StatusSnapshot.Detail("x:y", full), new StatusSnapshot.Detail("x:y", tail)));
        assertDoesNotThrow(() -> new StatusSnapshot("x:y", full, details)); // 8192 UTF-16 units.
        tail.set(7, new StatusSnapshot.Text("b".repeat(245)));
        details.set(2, new StatusSnapshot.Detail("x:y", tail));
        assertThrows(IllegalArgumentException.class, () -> new StatusSnapshot("x:y", full, details));
    }

    @Test
    void emptyStatusHasNoHiddenPayloadAndNullsAreRejected() {
        assertTrue(StatusSnapshot.EMPTY.isEmpty());
        assertEquals(StatusSnapshot.EMPTY, StatusSnapshot.of("orthlib:none"));
        assertFalse(StatusSnapshot.of("test:problem").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new StatusSnapshot("orthlib:none",
            List.of(new StatusSnapshot.IntegerValue(1)), List.of()));
        assertThrows(NullPointerException.class, () -> new StatusSnapshot.Text(null));
        assertThrows(NullPointerException.class, () -> new StatusSnapshot("x:y", Collections.singletonList(null), List.of()));
        assertThrows(NullPointerException.class, () -> new StatusSnapshot("x:y", List.of(), Collections.singletonList(null)));
    }
}
