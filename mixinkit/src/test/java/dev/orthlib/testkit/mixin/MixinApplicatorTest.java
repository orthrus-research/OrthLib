package dev.orthlib.testkit.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.orthlib.testkit.mixin.MixinApplicator.Names;
import dev.orthlib.testkit.mixin.MixinApplicator.Request;
import dev.orthlib.testkit.mixin.MixinApplicator.Side;
import dev.orthlib.testkit.mixin.fixture.Other;
import dev.orthlib.testkit.mixin.fixture.Subject;
import dev.orthlib.testkit.mixin.fixture.SubjectChild;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

class MixinApplicatorTest {
    private static final String SUBJECT = Subject.class.getName();
    private static final String SUBJECT_MIXIN = "dev.orthlib.testkit.mixin.fixture.mixin.SubjectMixin";

    private static Path classes() throws Exception {
        return Path.of(Subject.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    private static Path resources() throws Exception {
        return Path.of(MixinApplicatorTest.class.getResource("/mixinkit.fixture.json").toURI()).getParent();
    }

    private static MixinReport apply(String configuration) throws Exception {
        return MixinApplicator.apply(new Request(List.of(classes(), resources()), List.of(configuration), Names.DEVELOPMENT, Side.CLIENT));
    }

    private static Set<String> handlers(MixinReport report, String target) {
        Set<String> handlers = new TreeSet<>();
        for (MixinReport.Hook hook : report.targets().get(target).hooks()) handlers.add(hook.handler());
        return handlers;
    }

    @Test void everyInjectorKindAppliesAndIsPlacedOnASourceLine() throws Exception {
        MixinReport report = apply("mixinkit.fixture.json");
        assertTrue(report.applied(), () -> report.failures().toString());
        assertEquals(Set.of(SUBJECT), report.targets().keySet());
        assertEquals(Set.of("fixture$named", "fixture$describe", "fixture$ceiling", "fixture$floor", "fixture$slot", "fixture$limit"),
            handlers(report, SUBJECT));
        for (MixinReport.Hook hook : report.targets().get(SUBJECT).hooks()) {
            assertEquals(SUBJECT_MIXIN, hook.mixin());
            // An injection at HEAD precedes the method's first line; every other hook sits on one.
            assertEquals(!hook.handler().equals("fixture$named"), hook.line() > 0, hook::toString);
        }
        assertEquals(List.of(), report.idle());
        // The field is read twice, and both reads are wrapped.
        assertEquals(7, report.hookCount());
    }

    @Test void oneProcessCanApplyRepeatedlyWithTheSameResult() throws Exception {
        MixinReport first = apply("mixinkit.fixture.json");
        MixinReport second = apply("mixinkit.fixture.json");
        assertEquals(first.lines(), second.lines());
        assertEquals(List.of(), first.differences(second, MixinReport.Scope.METHOD, handler -> false));
    }

    @Test void aRequiredInjectorWithoutATargetFailsItsClass() throws Exception {
        MixinReport report = apply("mixinkit.broken.json");
        assertFalse(report.applied());
        assertEquals(1, report.failures().size());
        MixinReport.Failure failure = report.failures().get(0);
        assertEquals(Other.class.getName(), failure.target());
        assertTrue(failure.message().contains("absent"), failure::message);
    }

    @Test void anInjectorThatHooksNothingIsNamedEvenWhenMixinAcceptsIt() throws Exception {
        MixinReport report = apply("mixinkit.lenient.json");
        assertTrue(report.applied(), () -> report.failures().toString());
        assertEquals(List.of(Other.class.getName() + ": fixture$never@dev.orthlib.testkit.mixin.fixture.mixin.LenientMixin"),
            report.idle());
    }

    @Test void aMovedHookIsADifferenceAndTheReportSurvivesAFile(@TempDir Path directory) throws Exception {
        MixinReport before = apply("mixinkit.fixture.json");
        Path file = directory.resolve("report.txt");
        before.write(file);
        assertEquals(before.lines(), MixinReport.read(file).lines());

        List<String> moved = new ArrayList<>();
        for (String line : before.lines()) {
            if (line.startsWith("HOOK") && line.contains("fixture$ceiling")) {
                String[] fields = line.split("\t");
                fields[4] = Integer.toString(Integer.parseInt(fields[4]) + 1);
                line = String.join("\t", fields);
            }
            moved.add(line);
        }
        MixinReport after = MixinReport.parse(moved);
        List<String> differences = before.differences(after, MixinReport.Scope.METHOD, handler -> false);
        assertEquals(1, differences.size(), differences::toString);
        assertTrue(differences.get(0).contains("fixture$ceiling"), differences::toString);
        assertEquals(1, before.differences(after, MixinReport.Scope.TARGET, handler -> false).size());

        // A handler deleted on purpose is named by the caller and then no longer counts as lost.
        List<String> without = new ArrayList<>(before.lines());
        without.removeIf(line -> line.contains("fixture$ceiling"));
        MixinReport deleted = MixinReport.parse(without);
        assertFalse(before.differences(deleted, MixinReport.Scope.METHOD, handler -> false).isEmpty());
        assertEquals(List.of(), before.differences(deleted, MixinReport.Scope.METHOD,
            handler -> handler.equals("fixture$ceiling@" + SUBJECT_MIXIN)));
    }

    private static Path fixtureJar(Path directory) throws Exception {
        Path jar = directory.resolve("fixture.jar");
        try (OutputStream file = Files.newOutputStream(jar); ZipOutputStream out = new ZipOutputStream(file)) {
            for (Class<?> type : List.of(Subject.class, SubjectChild.class, Other.class)) {
                String entry = type.getName().replace('.', '/') + ".class";
                out.putNextEntry(new ZipEntry(entry));
                try (InputStream in = type.getResourceAsStream("/" + entry)) {
                    out.write(in.readAllBytes());
                }
                out.closeEntry();
            }
        }
        return jar;
    }

    private static ClassNode read(Path jar, Class<?> type) throws Exception {
        try (ZipFile zip = new ZipFile(jar.toFile());
             InputStream in = zip.getInputStream(zip.getEntry(type.getName().replace('.', '/') + ".class"))) {
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, 0);
            return node;
        }
    }

    @Test void membersAreRenamedOnTheirOwnerAndThroughSubtypes(@TempDir Path directory) throws Exception {
        Path renamed = MemberRenamer.rename(resources().resolve("mixinkit.fixture.tsrg"), directory.resolve("out"),
            List.of(fixtureJar(directory))).get(0);
        assertEquals("fixture-renamed.jar", renamed.getFileName().toString());
        ClassNode subject = read(renamed, Subject.class);
        List<String> fields = new ArrayList<>();
        for (FieldNode field : subject.fields) fields.add(field.name);
        assertEquals(List.of("f_1", "f_2"), fields);
        Set<String> methods = new TreeSet<>();
        for (MethodNode method : subject.methods) methods.add(method.name);
        assertTrue(methods.containsAll(Set.of("m_1", "m_2", "clamp", "slot", "name")), methods::toString);
        assertFalse(methods.contains("describe") || methods.contains("label"), methods::toString);
        Set<String> called = new TreeSet<>();
        for (MethodNode method : read(renamed, SubjectChild.class).methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && call.owner.endsWith("SubjectChild")) called.add(call.name);
            }
        }
        assertEquals(Set.of("m_2"), called);
    }

    @Test void productionNamesAreFoundThroughTheRefmap(@TempDir Path directory) throws Exception {
        Path renamed = MemberRenamer.rename(resources().resolve("mixinkit.fixture.tsrg"), directory.resolve("out"),
            List.of(fixtureJar(directory))).get(0);
        // The renamed jar comes first, so the target is read under its production names.
        MixinReport production = MixinApplicator.apply(new Request(List.of(renamed, classes(), resources()),
            List.of("mixinkit.fixture.json"), Names.PRODUCTION, Side.CLIENT));
        assertTrue(production.applied(), () -> production.failures() + " notes " + production.notes());
        MixinReport development = apply("mixinkit.fixture.json");
        assertEquals(List.of(), development.differences(production, MixinReport.Scope.TARGET, handler -> false));
        assertEquals(7, production.hookCount());

        // Without the refmap the same production-named class no longer matches what the Mixin wrote.
        MixinReport unmapped = MixinApplicator.apply(new Request(List.of(renamed, classes(), resources()),
            List.of("mixinkit.fixture.json"), Names.DEVELOPMENT, Side.CLIENT));
        assertFalse(unmapped.applied());
    }

    @Test void aFieldTargetCappedByTheRefmapLosesItsLaterHookWithoutFailing(@TempDir Path directory) throws Exception {
        Path renamed = MemberRenamer.rename(resources().resolve("mixinkit.fixture.tsrg"), directory.resolve("out"),
            List.of(fixtureJar(directory))).get(0);
        // The refmap names the field as "f_2{,1}", the way an annotation processor may write it: at most one match.
        MixinReport production = MixinApplicator.apply(new Request(List.of(renamed, classes(), resources()),
            List.of("mixinkit.capped.json"), Names.PRODUCTION, Side.CLIENT));
        // Mixin is content with one match, so neither the application nor the idle list shows the loss.
        assertTrue(production.applied(), () -> production.failures() + " notes " + production.notes());
        assertEquals(List.of(), production.idle());
        assertEquals(6, production.hookCount());
        List<String> differences = apply("mixinkit.fixture.json").differences(production, MixinReport.Scope.TARGET, handler -> false);
        assertEquals(1, differences.size(), differences::toString);
        assertTrue(differences.get(0).contains("lost [fixture$limit@" + SUBJECT_MIXIN) && differences.get(0).endsWith("gained []"),
            differences::toString);
    }

    @Test void membersNamedAfterWhatTheyReplaceDoNotCountAcrossNamings() throws Exception {
        MixinReport development = withMember(apply("mixinkit.fixture.json"), "label", "name()Ljava/lang/String;");
        MixinReport production = withMember(apply("mixinkit.fixture.json"), "m_2", "m_9()Ljava/lang/String;");
        assertEquals(List.of(), development.differences(production, MixinReport.Scope.TARGET, handler -> false));
        // Over one naming the same change is a renamed member and a moved call.
        assertEquals(3, development.differences(production, MixinReport.Scope.METHOD, handler -> false).size());
    }

    /** The report with an overwrite-like member merged in and called once from the target's own code. */
    private static MixinReport withMember(MixinReport report, String member, String caller) {
        List<String> lines = new ArrayList<>();
        for (String line : report.lines()) {
            lines.add(line);
            if (line.startsWith("TARGET")) lines.add(String.join("	", "MERGED", member, SUBJECT_MIXIN, "member"));
        }
        lines.add(String.join("	", "HOOK", caller, member, SUBJECT_MIXIN, "19"));
        return MixinReport.parse(lines);
    }

    @Test void theCommandLineAppliesAndCompares(@TempDir Path directory) throws Exception {
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(text, true, StandardCharsets.UTF_8);
        Path report = directory.resolve("report.txt");
        String[] apply = {"apply", "--out", report.toString(), "--config", "mixinkit.fixture.json",
            classes().toString(), resources().toString()};
        assertEquals(0, MixinCheck.run(apply, out));
        assertEquals(0, MixinCheck.run(new String[] {"compare", report.toString(), report.toString()}, out));
        String[] strict = {"apply", "--out", directory.resolve("lenient.txt").toString(), "--config", "mixinkit.lenient.json",
            "--strict", classes().toString(), resources().toString()};
        assertEquals(1, MixinCheck.run(strict, out));
        assertEquals(2, MixinCheck.run(new String[] {"apply"}, out));
        String printed = text.toString(StandardCharsets.UTF_8);
        assertTrue(printed.contains("hooks=7") && printed.contains("differences=0") && printed.contains("hooks nothing"), printed);
    }
}
