package dev.orthlib.testkit.mixin.fixture;

/** A stand-in for a game class: a call, a constant, a comparison with zero, an array read and two field reads to hook. */
public class Subject {
    private final int[] slots = new int[4];
    private int limit = 16;

    public int clamp(int y) {
        if (y < 0) {
            y = 0;
        }
        return Math.min(y, 255);
    }

    public int slot(int index) {
        return slots[index];
    }

    public int span() {
        int near = limit;
        return near + limit;
    }

    public String name() {
        return describe(7);
    }

    public String label() {
        return "subject";
    }

    private String describe(int number) {
        return "n" + number;
    }
}
