import java.time.Duration;
import java.util.List;
import java.util.concurrent.StructuredTaskScope;

/** Preview candidate isolated from production artifacts and the stable reference. */
final class StructuredPreparation {
    public static void main(String[] args) throws Exception { PreparationFixture.main("structured", args, StructuredPreparation::prepare); }
    static List<PreparationFixture.Owned> prepare(PreparationFixture.Context context) throws Exception {
        StructuredTaskScope.Subtask<PreparationFixture.Owned> late = null;
        try {
            try (var scope = StructuredTaskScope.open(StructuredTaskScope.Joiner.<PreparationFixture.Owned>allSuccessfulOrThrow(),
                    configuration -> configuration.withName("orthlib-x1").withTimeout(Duration.ofMillis(100)))) {
                scope.fork(() -> context.child(0));
                late = scope.fork(() -> context.child(1));
                try { return scope.join(); }
                catch (Exception failure) {
                    context.event("JOIN_" + failure.getClass().getSimpleName());
                    if (!context.scenario.equals("close-interrupt")) context.releaseLate.countDown();
                    throw failure;
                } finally { context.event("BEFORE_CLOSE"); }
            }
        } finally {
            if (late != null) context.lateState = late.state().name();
            context.event("AFTER_CLOSE");
        }
    }
}
