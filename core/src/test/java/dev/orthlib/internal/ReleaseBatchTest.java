package dev.orthlib.internal;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class ReleaseBatchTest {

    @Test
    void attemptsEveryReleaseAndKeepsFirstAndSuppressedFailures() {
        var visits = new ArrayList<Integer>();
        var batch = new ReleaseBatch();
        var first = new IOException("first");
        var second = new IllegalStateException("second");
        batch.attempt(() -> {
            visits.add(1);
            throw first;
        });
        batch.attempt(() -> {
            visits.add(2);
            throw second;
        });
        batch.attempt(() -> visits.add(3));
        assertSame(first, assertThrows(IOException.class, batch::rethrow));
        assertArrayEquals(new Throwable[] { second }, first.getSuppressed());
        assertEquals(List.of(1, 2, 3), visits);
    }

    @Test
    void constructionCauseSurvivesRollbackAndRepeatedExceptionInstance() {
        var construction = new IOException("construction");
        var cleanup = new IllegalStateException("cleanup");
        var batch = new ReleaseBatch();
        batch.attempt(() -> {
            throw cleanup;
        });
        batch.attempt(() -> {
            throw cleanup;
        });
        batch.suppressOn(construction);
        assertArrayEquals(new Throwable[] { cleanup }, construction.getSuppressed());
        assertEquals(0, cleanup.getSuppressed().length);
    }

}
