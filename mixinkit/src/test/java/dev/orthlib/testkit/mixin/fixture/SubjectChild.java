package dev.orthlib.testkit.mixin.fixture;

/** Calls an inherited method through its own type, which a renamer must follow up the hierarchy. */
public class SubjectChild extends Subject {
    public String twice() {
        return label() + label();
    }
}
