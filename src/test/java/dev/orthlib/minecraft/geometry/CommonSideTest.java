package dev.orthlib.minecraft.geometry;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.minecraft.appearance.BlockAppearance;
import dev.orthlib.minecraft.appearance.LayerSet;
import dev.orthlib.minecraft.appearance.LayersByPosition;
import dev.orthlib.minecraft.challenge.Challenges;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.OperatorInstruction;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * These packages live on the common side: a dedicated server must be able to load and run them. Ordinary tests run on
 * the merged development jar, where client-only members still exist, so they cannot show it. This test resolves every
 * game reference of the package's classes against that jar and refuses any that a dedicated server lacks: a class
 * under {@code net/minecraft/client}, or a class or member marked {@code @SideOnly(Side.CLIENT)}, which Forge strips
 * on a server. It then runs the adapters under a class loader that refuses {@code net.minecraft.client}.
 */
class CommonSideTest {
    private static final String SIDE_ONLY = "Lnet/minecraftforge/fml/relauncher/SideOnly;";
    private static final Pattern TYPE = Pattern.compile("L([^;<]+)[;<]");
    private static final ClassLoader LOADER = CommonSideTest.class.getClassLoader();
    private final Map<String, Optional<ClassModel>> models = new HashMap<>();

    private Optional<ClassModel> model(String internalName) {
        return models.computeIfAbsent(internalName, name -> {
            try (InputStream in = LOADER.getResourceAsStream(name + ".class")) {
                return in == null ? Optional.empty() : Optional.of(ClassFile.of().parse(in.readAllBytes()));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        });
    }

    private static boolean clientOnly(Optional<RuntimeVisibleAnnotationsAttribute> annotations) {
        return annotations.stream().flatMap(attribute -> attribute.annotations().stream())
                .filter(annotation -> annotation.className().stringValue().equals(SIDE_ONLY))
                .flatMap(annotation -> annotation.elements().stream())
                .anyMatch(element -> element.value() instanceof AnnotationValue.OfEnum side
                        && side.constantName().stringValue().equals("CLIENT"));
    }

    private static boolean game(String internalName) {
        return internalName.startsWith("net/minecraft/") || internalName.startsWith("net/minecraftforge/");
    }

    /** Why a dedicated server lacks the class, or null if it has it. */
    private String classProblem(String internalName) {
        if (internalName.startsWith("net/minecraft/client/")) return "client package";
        Optional<ClassModel> model = model(internalName);
        if (model.isEmpty()) return "not found";
        if (clientOnly(model.get().findAttribute(Attributes.runtimeVisibleAnnotations()))) return "class @SideOnly(CLIENT)";
        return null;
    }

    /** Finds the member through the owner's supertypes, as the JVM resolves it; reports a client-only one. */
    private String memberProblem(String owner, String name, String descriptor, boolean field) {
        var pending = new ArrayList<>(List.of(owner));
        while (!pending.isEmpty()) {
            String type = pending.removeFirst();
            if (!game(type)) continue;
            String problem = classProblem(type);
            if (problem != null) return type + ": " + problem;
            ClassModel model = model(type).orElseThrow();
            if (field) {
                for (FieldModel candidate : model.fields()) {
                    if (candidate.fieldName().equalsString(name) && candidate.fieldType().equalsString(descriptor)) {
                        return clientOnly(candidate.findAttribute(Attributes.runtimeVisibleAnnotations()))
                                ? "member @SideOnly(CLIENT)" : null;
                    }
                }
            } else {
                for (MethodModel candidate : model.methods()) {
                    if (candidate.methodName().equalsString(name) && candidate.methodType().equalsString(descriptor)) {
                        return clientOnly(candidate.findAttribute(Attributes.runtimeVisibleAnnotations()))
                                ? "member @SideOnly(CLIENT)" : null;
                    }
                }
            }
            model.superclass().ifPresent(superclass -> pending.add(superclass.asInternalName()));
            model.interfaces().forEach(entry -> pending.add(entry.asInternalName()));
        }
        // Declared outside the game (java.lang.Object, an enum's values), which every side has.
        return null;
    }

    /** Every reference of the class to the game that a dedicated server could not satisfy. */
    private List<String> serverProblems(ClassModel scanned) {
        var problems = new TreeSet<String>();
        for (PoolEntry entry : scanned.constantPool()) {
            if (entry instanceof ClassEntry type) {
                String name = type.asInternalName().replaceFirst("^\\[+L?", "").replaceFirst(";$", "");
                if (game(name) && classProblem(name) != null) problems.add(name + ": " + classProblem(name));
            } else if (entry instanceof MemberRefEntry member) {
                String owner = member.owner().asInternalName();
                String descriptor = member.type().stringValue();
                Matcher types = TYPE.matcher(descriptor);
                while (types.find()) {
                    String name = types.group(1);
                    if (game(name) && classProblem(name) != null) problems.add(name + ": " + classProblem(name));
                }
                if (game(owner)) {
                    String problem = memberProblem(owner, member.name().stringValue(), descriptor,
                            member instanceof FieldRefEntry);
                    if (problem != null) problems.add(owner + "." + member.name().stringValue() + descriptor + ": " + problem);
                }
            }
        }
        return List.copyOf(problems);
    }

    private static List<ClassModel> packageClasses(Class<?> member) throws Exception {
        URL location = member.getResource(member.getSimpleName() + ".class");
        assertNotNull(location);
        assertEquals("file", location.getProtocol(), "the package is read from the compiled class folder");
        Path folder = Path.of(location.toURI()).getParent();
        var classes = new ArrayList<ClassModel>();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".class")).sorted().toList()) {
                classes.add(ClassFile.of().parse(Files.readAllBytes(file)));
            }
        }
        return classes;
    }

    @Test void thePackageUsesNothingADedicatedServerLacks() throws Exception {
        List<ClassModel> classes = packageClasses(GamePicking.class);
        var names = classes.stream().map(model -> model.thisClass().asInternalName()).toList();
        assertTrue(names.contains("dev/orthlib/minecraft/geometry/GamePicking"), names.toString());
        assertTrue(names.contains("dev/orthlib/minecraft/geometry/GameBoxes"), names.toString());
        assertTrue(names.contains("dev/orthlib/minecraft/geometry/Facings"), names.toString());
        for (ClassModel scanned : classes) {
            assertEquals(List.of(), serverProblems(scanned), scanned.thisClass().asInternalName());
        }
    }

    /** The challenge step runs on dedicated servers too. */
    @Test void theChallengePackageUsesNothingADedicatedServerLacks() throws Exception {
        List<ClassModel> classes = packageClasses(Challenges.class);
        var names = classes.stream().map(model -> model.thisClass().asInternalName()).toList();
        assertTrue(names.contains("dev/orthlib/minecraft/challenge/ChallengeService"), names.toString());
        assertTrue(names.contains("dev/orthlib/minecraft/challenge/ChallengePacket"), names.toString());
        for (ClassModel scanned : classes) {
            assertEquals(List.of(), serverProblems(scanned), scanned.thisClass().asInternalName());
        }
    }

    /** A block implements the appearance and layer interfaces on both sides. */
    @Test void theAppearancePackageUsesNothingADedicatedServerLacks() throws Exception {
        List<ClassModel> classes = packageClasses(BlockAppearance.class);
        var names = classes.stream().map(model -> model.thisClass().asInternalName()).toList();
        assertTrue(names.contains("dev/orthlib/minecraft/appearance/BlockAppearance"), names.toString());
        assertTrue(names.contains("dev/orthlib/minecraft/appearance/LayersByPosition"), names.toString());
        assertTrue(names.contains("dev/orthlib/minecraft/appearance/LayerSet"), names.toString());
        for (ClassModel scanned : classes) {
            assertEquals(List.of(), serverProblems(scanned), scanned.thisClass().asInternalName());
        }
    }

    /** The check finds what it is for: a client class, and client-only members of common classes. */
    @SuppressWarnings("unused")
    private static final class ReachesForTheClient {
        static Object crosshair(net.minecraft.entity.Entity entity) { return entity.rayTrace(5, 1); }
        static Object centre(net.minecraft.util.math.AxisAlignedBB box) { return box.getCenter(); }
        static Object minecraft() { return net.minecraft.client.Minecraft.getMinecraft(); }
    }

    @Test void theCheckFindsClientReferences() throws IOException {
        ClassModel model;
        try (InputStream in = LOADER.getResourceAsStream(
                ReachesForTheClient.class.getName().replace('.', '/') + ".class")) {
            model = ClassFile.of().parse(in.readAllBytes());
        }
        String found = String.join("\n", serverProblems(model));
        assertTrue(found.contains("net/minecraft/entity/Entity.rayTrace(DF)Lnet/minecraft/util/math/RayTraceResult;: member @SideOnly(CLIENT)"), found);
        assertTrue(found.contains("net/minecraft/util/math/AxisAlignedBB.getCenter()Lnet/minecraft/util/math/Vec3d;: member @SideOnly(CLIENT)"), found);
        assertTrue(found.contains("net/minecraft/client/Minecraft: client package"), found);
    }

    /** Loads the package's classes and the script fresh, refusing every class under net.minecraft.client. */
    private static final class ServerLoader extends URLClassLoader {
        private final List<String> refused = new ArrayList<>();

        ServerLoader(URL[] urls) { super("server-side", urls, ClassLoader.getPlatformClassLoader()); }

        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("net.minecraft.client.")) {
                refused.add(name);
                throw new ClassNotFoundException("a dedicated server has no " + name);
            }
            return super.loadClass(name, resolve);
        }
    }

    @Test void theAdaptersRunWithoutClientClasses() throws Exception {
        var urls = new ArrayList<URL>();
        for (String entry : System.getProperty("java.class.path").split(java.io.File.pathSeparator)) {
            urls.add(Path.of(entry).toUri().toURL());
        }
        try (var loader = new ServerLoader(urls.toArray(URL[]::new))) {
            Class<?> script = loader.loadClass(ServerSideScript.class.getName());
            assertNotSame(ServerSideScript.class, script, "the script is loaded apart");
            Method run = script.getDeclaredMethod("run");
            run.setAccessible(true);
            assertEquals("EAST 1 0.9999999999999999 63.5 0.5 4.5", run.invoke(null));
            assertEquals(List.of(), loader.refused, "no client class was asked for");
            assertSame(loader, loader.loadClass(GamePicking.class.getName()).getClassLoader());
        }
    }

    @Test void blockAppearanceLoadsWithoutClientClasses() throws Exception {
        var urls = new ArrayList<URL>();
        for (String entry : System.getProperty("java.class.path").split(java.io.File.pathSeparator)) {
            urls.add(Path.of(entry).toUri().toURL());
        }
        try (var loader = new ServerLoader(urls.toArray(URL[]::new))) {
            Class<?> type = Class.forName(BlockAppearance.class.getName(), true, loader);
            assertNotSame(BlockAppearance.class, type, "the interface is loaded apart");
            assertTrue(type.getDeclaredMethods().length >= 2, "every signature type resolves");
            assertEquals(List.of(), loader.refused, "no client class was asked for");
        }
    }

    @Test void layersByPositionLoadsWithoutClientClasses() throws Exception {
        var urls = new ArrayList<URL>();
        for (String entry : System.getProperty("java.class.path").split(java.io.File.pathSeparator)) {
            urls.add(Path.of(entry).toUri().toURL());
        }
        try (var loader = new ServerLoader(urls.toArray(URL[]::new))) {
            for (Class<?> common : List.of(LayersByPosition.class, LayerSet.class)) {
                Class<?> type = Class.forName(common.getName(), true, loader);
                assertNotSame(common, type, "the class is loaded apart");
                assertTrue(type.getDeclaredMethods().length >= 2, "every signature type resolves");
            }
            assertEquals(List.of(), loader.refused, "no client class was asked for");
        }
    }

    /**
     * The reach rule is the game's client crosshair rule, pinned from its bytecode: the attribute as a float, less
     * 0.5 outside creative ({@code PlayerControllerMP.getBlockReachDistance}, client-only and not called here).
     */
    @Test void theCrosshairReachIsTheGamesCrosshairRule() {
        ClassModel controller = model("net/minecraft/client/multiplayer/PlayerControllerMP").orElseThrow();
        MethodModel reach = controller.methods().stream()
                .filter(method -> method.methodName().equalsString("getBlockReachDistance")).findFirst().orElseThrow();
        List<CodeElement> code = reach.code().orElseThrow().elementList();
        assertTrue(code.stream().anyMatch(element -> element instanceof InvokeInstruction invoke
                && invoke.name().equalsString("isCreative")));
        assertTrue(code.stream().anyMatch(element -> element instanceof ConstantInstruction constant
                && Float.valueOf(0.5F).equals(constant.constantValue())));
        assertTrue(code.stream().anyMatch(element -> element instanceof OperatorInstruction operator
                && operator.opcode() == java.lang.classfile.Opcode.FSUB));

        assertEquals(4.5, GamePicking.crosshairReach(5.0, false));
        assertEquals(5.0, GamePicking.crosshairReach(5.0, true));
        assertEquals((double) (float) 7.3 - 0.5F, GamePicking.crosshairReach(7.3, false), 0);
        assertEquals((double) (float) 7.3, GamePicking.crosshairReach(7.3, true), 0);
    }

    /**
     * The server's reach is the raw attribute, pinned from the bytecode of the server's
     * {@code PlayerInteractionManager.getBlockReachDistance}: one attribute read, no arithmetic. {@code serverReach}
     * reads the same attribute and returns it as it is (its own references are checked by the scan above).
     */
    @Test void theServerReachIsTheServersRawAttribute() {
        ClassModel manager = model("net/minecraft/server/management/PlayerInteractionManager").orElseThrow();
        MethodModel reach = manager.methods().stream()
                .filter(method -> method.methodName().equalsString("getBlockReachDistance")).findFirst().orElseThrow();
        List<CodeElement> code = reach.code().orElseThrow().elementList();
        assertTrue(code.stream().anyMatch(element -> element instanceof InvokeInstruction invoke
                && invoke.name().equalsString("getAttributeValue")));
        assertFalse(code.stream().anyMatch(element -> element instanceof OperatorInstruction), "no arithmetic");
        assertFalse(code.stream().anyMatch(element -> element instanceof ConstantInstruction), "no constant");

        ClassModel ours = model("dev/orthlib/minecraft/geometry/GamePicking").orElseThrow();
        MethodModel server = ours.methods().stream()
                .filter(method -> method.methodName().equalsString("serverReach")).findFirst().orElseThrow();
        List<CodeElement> serverCode = server.code().orElseThrow().elementList();
        assertTrue(serverCode.stream().anyMatch(element -> element instanceof InvokeInstruction invoke
                && invoke.name().equalsString("getAttributeValue")));
        assertFalse(serverCode.stream().anyMatch(element -> element instanceof OperatorInstruction), "no arithmetic");
    }
}
