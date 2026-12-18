package dev.orthlib.api.transform;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

final class TransformTestSupport {

    private TransformTestSupport() { }

    static final OwnedValuePolicy<List<Integer>> VALUES = new OwnedValuePolicy<>() {
        @Override
        public List<Integer> copy(List<Integer> value) {
            return new ArrayList<>(value);
        }

        @Override
        public boolean isValid(List<Integer> value) {
            return !value.isEmpty() && value.stream().allMatch(number -> number >= 0);
        }
    };

    static List<Integer> source(int value) {
        return new ArrayList<>(List.of(value));
    }

    static List<Integer> value(TransformResult<List<Integer>> result) {
        if (result instanceof TransformResult.Success<List<Integer>> success) return success.value();
        throw new AssertionError("expected success, got " + result);
    }

    static TransformResult.Failure<?> failure(TransformResult<?> result) {
        return assertInstanceOf(TransformResult.Failure.class, result);
    }
}
