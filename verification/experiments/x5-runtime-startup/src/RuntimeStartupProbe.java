import com.sun.management.HotSpotDiagnosticMXBean;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import java.lang.management.ManagementFactory;
import java.util.List;
import jdk.jfr.FlightRecorder;
import jdk.jfr.RecordingState;

/** Experiment-only launcher; each unchanged exported consumer executes exactly once. */
public final class RuntimeStartupProbe {
    public static void main(String[] args) {
        if (args.length != 0) throw new AssertionError("Unexpected workload arguments");
        GeometryConsumerProbe.main(args);
        MeshConsumerProbe.main(args);
        List<String> collectors = ManagementFactory.getGarbageCollectorMXBeans().stream()
            .map(bean -> bean.getName()).sorted().toList();
        long recordings = FlightRecorder.isInitialized()
            ? FlightRecorder.getFlightRecorder().getRecordings().stream()
                .filter(recording -> recording.getState() == RecordingState.RUNNING).count() : 0;
        if (!collectors.equals(List.of("G1 Concurrent GC", "G1 Old Generation", "G1 Young Generation")))
            throw new AssertionError("Unexpected collector: " + collectors);
        if (recordings != 0 || Runtime.getRuntime().availableProcessors() != 2
                || Runtime.getRuntime().maxMemory() != 268435456L)
            throw new AssertionError("Runtime conditions differ from registration");
        String options = observedVmOptions();
        System.out.println("{\"kind\":\"x5-runtime-conditions\",\"javaRuntimeVersion\":\""
            + System.getProperty("java.runtime.version") + "\",\"collectors\":[\""
            + String.join("\",\"", collectors) + "\"],\"activeJfrRecordings\":" + recordings
            + ",\"availableProcessors\":2,\"maxHeapBytes\":268435456,\"vmOptions\":{" + options
            + "},\"geometryCodeSource\":\""
            + Point3.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm()
            + "\",\"meshCodeSource\":\""
            + MeshDefinition.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm()
            + "\",\"consumerCodeSource\":\""
            + RuntimeStartupProbe.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm()
            + "\",\"nativeExecuted\":false}");
    }

    private static String observedVmOptions() {
        var diagnostic = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        var names = List.of("UseG1GC", "UseCompressedOops", "UseCompressedClassPointers",
            "UseCompactObjectHeaders", "InitialHeapSize", "MaxHeapSize", "ActiveProcessorCount");
        var expected = List.of("true", "true", "true", "false", "268435456", "268435456", "2");
        var json = new StringBuilder();
        for (int index = 0; index < names.size(); index++) {
            String name = names.get(index), value = diagnostic.getVMOption(name).getValue();
            if (!value.equals(expected.get(index)))
                throw new AssertionError("Unexpected VM option " + name + "=" + value);
            if (index > 0) json.append(',');
            json.append('"').append(name).append("\":\"").append(value).append('"');
        }
        return json.toString();
    }
}
