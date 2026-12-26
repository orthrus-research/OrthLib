package dev.orthlib.testkit.mixin;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Command line for the offline Mixin check, for a build to run as a Java task.
 *
 * <pre>
 * apply   --out report.txt --config a.json[,b.json] [--production] [--server] [--strict] classpath-entry...
 * compare [--by-target] [--removed handler@mixin[,...]] before.txt after.txt
 * rename  --mapping names.tsrg --out directory jar...
 * </pre>
 *
 * Exit status: 0 clean, 1 Mixins failed to apply or the reports differ, 2 wrong usage. With {@code --strict},
 * an injector that hooks nothing also fails {@code apply}.
 */
public final class MixinCheck {
    private MixinCheck() {}

    public static void main(String[] arguments) throws IOException {
        System.exit(run(arguments, System.out));
    }

    static int run(String[] arguments, PrintStream out) throws IOException {
        if (arguments.length == 0) return usage(out);
        List<String> rest = new ArrayList<>(List.of(arguments).subList(1, arguments.length));
        return switch (arguments[0]) {
            case "apply" -> apply(rest, out);
            case "compare" -> compare(rest, out);
            case "rename" -> rename(rest, out);
            default -> usage(out);
        };
    }

    private static int usage(PrintStream out) {
        out.println("apply   --out report.txt --config a.json[,b.json] [--production] [--server] [--strict] classpath-entry...");
        out.println("compare [--by-target] [--removed handler@mixin[,...]] before.txt after.txt");
        out.println("rename  --mapping names.tsrg --out directory jar...");
        return 2;
    }

    private static String option(List<String> arguments, String name) {
        int at = arguments.indexOf(name);
        if (at < 0 || at + 1 >= arguments.size()) return null;
        String value = arguments.remove(at + 1);
        arguments.remove(at);
        return value;
    }

    private static int apply(List<String> arguments, PrintStream out) throws IOException {
        String report = option(arguments, "--out");
        String configurations = option(arguments, "--config");
        boolean production = arguments.remove("--production");
        boolean server = arguments.remove("--server");
        boolean strict = arguments.remove("--strict");
        if (report == null || configurations == null || arguments.isEmpty()) return usage(out);
        List<Path> classPath = new ArrayList<>();
        for (String entry : arguments) {
            // A build's class path may name output directories it never created.
            Path path = Path.of(entry);
            if (Files.exists(path)) classPath.add(path);
            else out.println("not present, skipped: " + entry);
        }
        MixinReport result = MixinApplicator.apply(new MixinApplicator.Request(classPath, List.of(configurations.split(",")),
            production ? MixinApplicator.Names.PRODUCTION : MixinApplicator.Names.DEVELOPMENT,
            server ? MixinApplicator.Side.SERVER : MixinApplicator.Side.CLIENT));
        result.write(Path.of(report));
        for (MixinReport.Failure failure : result.failures()) {
            out.println("failed: " + failure.target() + " <- " + failure.mixins() + ": " + failure.message());
        }
        for (String target : result.missing()) out.println("missing: " + target);
        List<String> idle = result.idle();
        for (String injector : idle) out.println("hooks nothing: " + injector);
        out.println("targets=" + result.targets().size() + " hooks=" + result.hookCount() + " failed=" + result.failures().size()
            + " missing=" + result.missing().size() + " idle=" + idle.size() + " notes=" + result.notes().size());
        return result.applied() && !(strict && !idle.isEmpty()) ? 0 : 1;
    }

    private static int compare(List<String> arguments, PrintStream out) throws IOException {
        boolean byTarget = arguments.remove("--by-target");
        String removed = option(arguments, "--removed");
        if (arguments.size() != 2) return usage(out);
        Set<String> gone = removed == null ? Set.of() : new HashSet<>(List.of(removed.split(",")));
        MixinReport before = MixinReport.read(Path.of(arguments.get(0)));
        MixinReport after = MixinReport.read(Path.of(arguments.get(1)));
        List<String> differences = before.differences(after, byTarget ? MixinReport.Scope.TARGET : MixinReport.Scope.METHOD, gone::contains);
        differences.forEach(out::println);
        out.println("targets=" + after.targets().size() + " hooks=" + after.hookCount() + " differences=" + differences.size());
        return differences.isEmpty() ? 0 : 1;
    }

    private static int rename(List<String> arguments, PrintStream out) throws IOException {
        String mapping = option(arguments, "--mapping");
        String directory = option(arguments, "--out");
        if (mapping == null || directory == null || arguments.isEmpty()) return usage(out);
        List<Path> jars = new ArrayList<>();
        for (String jar : arguments) jars.add(Path.of(jar));
        for (Path output : MemberRenamer.rename(Path.of(mapping), Path.of(directory), jars)) out.println(output);
        return 0;
    }
}
