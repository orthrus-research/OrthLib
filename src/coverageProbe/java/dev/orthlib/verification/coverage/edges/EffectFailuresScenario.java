package dev.orthlib.verification.coverage.edges;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageScenario;

/** Independently registered C14 graph failure and immediate recovery profile. */
public final class EffectFailuresScenario implements CoverageScenario {
    private boolean complete;
    @Override public String group() { return "effect_failures"; }
    @Override public void start(CoverageContext context) throws Exception {
        EffectFailureCases.run(context);
        complete = true;
    }
    @Override public boolean frame(CoverageContext context) { return complete; }
}
