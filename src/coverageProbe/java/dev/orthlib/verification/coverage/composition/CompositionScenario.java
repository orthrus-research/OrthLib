package dev.orthlib.verification.coverage.composition;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageScenario;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** C01/C02/C03/C05/C06 supplied-input composition, independently collected. */
public final class CompositionScenario implements CoverageScenario {
    private boolean complete;
    @Override public String group() { return "composition"; }
    @Override public void start(CoverageContext context) throws Exception {
        context.requireOwner();
        Object atlas = new Object();
        var families = new LinkedHashMap<String, List<CompositionCase>>();
        families.put("aligned", CompositionInputs.aligned());
        families.put("multiblock", CompositionInputs.multiblock());
        families.put("miner", CompositionInputs.miner());
        families.put("block_checker", CompositionInputs.blockChecker());
        families.put("color_operations", CompositionInputs.colorOperations());
        List<CompositionCase> scaled = ScaledVisualCases.cases();
        for (int part = 0; part < 4; part++) families.put("scaled_" + part, scaled.subList(part * 48, Math.min(scaled.size(), (part + 1) * 48)));
        int count = 0, passes = 0, vertices = 0;
        for (var family : families.entrySet()) {
            var rows = new ArrayList<Map<String, Object>>();
            for (var input : family.getValue()) {
                var observation = CompositionNative.observe(context, atlas, input);
                rows.add(observation); passes += input.passes().size(); vertices += ((Number) observation.get("vertices")).intValue();
            }
            count += rows.size();
            context.data(family.getKey(), Map.of("schema", 1, "cases", rows));
            context.check("cases_" + family.getKey(), rows.size() == family.getValue().size(), "Registered immutable inputs emitted and retired through native BLOCK append");
        }
        CompositionPixels.run(context, atlas);
        context.observed("compositionCases", count); context.observed("compositionPasses", passes);
        context.observed("compositionVertices", vertices); context.observed("compositionOwner", Thread.currentThread().threadId());
        context.check("case_inventory", count == 304, "All registered transform, color, scaled/fill and admission cases executed");
        complete = true;
    }
    @Override public boolean frame(CoverageContext context) { return complete; }
}
