import java.io.IOException;
import java.lang.classfile.*;
import java.lang.classfile.attribute.*;
import java.lang.classfile.constantpool.*;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Symbolic development inspection; never defines or resolves a scanned class. */
public final class ClassFileAudit {
    private static final int MAX_CLASS_BYTES = 8 * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 128L * 1024 * 1024;
    private static final int MAX_CLASSES = 20_000;
    private static final int MAX_ENTRIES = 40_000;
    private static final long MAX_ARCHIVE_BYTES = 256L * 1024 * 1024;
    private static final List<String> PLATFORM_PREFIXES = List.of("net/minecraft/", "net/minecraftforge/",
        "com/cleanroommc/", "org/lwjgl/", "gregtech/", "codechicken/", "com/supersymmetry/");
    private static final List<String> FIXTURE_PREFIXES = List.of("dev/orthlib/verification/", "dev/orthlib/testkit/");

    private ClassFileAudit() { }

    public static void main(String[] args) throws Exception {
        if (args.length < 4 || args.length > 34 || (args.length & 1) != 0) {
            throw new IllegalArgumentException("Usage: ClassFileAudit <major> <minor> <core|testkit|root|adapter|inspect> <jar> ...");
        }
        int major = Integer.parseInt(args[0]), minor = Integer.parseInt(args[1]);
        if (major != 70 || minor != 0) throw new IllegalArgumentException("Production audit requires Java 26 classfile 70.0");
        List<Object> artifacts = new ArrayList<>();
        boolean passed = true;
        for (int index = 2; index < args.length; index += 2) {
            var artifact = inspect(Path.of(args[index + 1]), args[index], major, minor);
            artifacts.add(artifact);
            passed &= Boolean.TRUE.equals(artifact.get("passed"));
        }
        System.out.println(json(Map.of("schema", 1, "passed", passed, "artifacts", artifacts,
            "inspection", "Java Class-File API symbolic parse and traversal; no JVM verification or class loading",
            "reflectionCoverage", "Literal candidates only; dynamic lookup, resources and runtime reachability require separate checks")));
        if (!passed) System.exit(1);
    }

    static Map<String, Object> inspect(Path path, String policy, int major, int minor) throws IOException {
        if (!Set.of("core", "testkit", "root", "adapter", "inspect").contains(policy)) {
            throw new IllegalArgumentException("Unknown audit policy: " + policy);
        }
        List<Object> classes = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        long total = 0;
        String archiveHash = "";
        Set<String> names = new HashSet<>();
        try {
            if (Files.size(path) > MAX_ARCHIVE_BYTES) throw new IOException("Archive byte budget exceeded");
            archiveHash = fileSha256(path);
            try (var archive = new ZipFile(path.toFile())) {
            if (archive.size() > MAX_ENTRIES) throw new IOException("Archive entry budget exceeded");
            var entries = archive.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (!names.add(entry.getName())) throw new IOException("Duplicate archive entry: " + entry.getName());
                if (!entry.getName().endsWith(".class")) continue;
                if (classes.size() >= MAX_CLASSES) throw new IOException("Class count budget exceeded");
                if (entry.getSize() < 0 || entry.getSize() > MAX_CLASS_BYTES) throw new IOException("Class byte budget exceeded");
                byte[] code;
                try (var stream = archive.getInputStream(entry)) { code = stream.readNBytes(MAX_CLASS_BYTES + 1); }
                total = Math.addExact(total, code.length);
                if (code.length > MAX_CLASS_BYTES || total > MAX_TOTAL_BYTES) throw new IOException("Expanded class byte budget exceeded");
                try {
                    var row = inspectClass(code, entry.getName(), policy, major, minor);
                    classes.add(row);
                    if (!((List<?>) row.get("violations")).isEmpty()) errors.add(entry.getName() + ": policy violation");
                } catch (IllegalArgumentException | IllegalStateException | IndexOutOfBoundsException failure) {
                    errors.add(entry.getName() + ": malformed class: " + bounded(failure.toString()));
                    classes.add(Map.of("entry", entry.getName(), "parsePassed", false));
                } catch (StackOverflowError excessiveNesting) {
                    errors.add(entry.getName() + ": class metadata nesting exceeds parser capacity");
                    classes.add(Map.of("entry", entry.getName(), "parsePassed", false));
                }
            }
            }
        } catch (IOException | IllegalArgumentException | ArithmeticException failure) {
            errors.add(bounded(failure.toString()));
        }
        if (classes.isEmpty()) errors.add("Artifact contains no classfiles");
        return sortedMap("path", path.toAbsolutePath().normalize().toString(), "policy", policy,
            "sha256", archiveHash, "classes", classes, "classCount", classes.size(),
            "expandedClassBytes", total, "passed", errors.isEmpty(), "errors", errors);
    }

    static Map<String, Object> inspectClass(byte[] code, String entry, String policy, int major, int minor) {
        // The model and all lazily inflated children stay local to this one scan.
        // Only detached strings, primitive values and immutable lists escape it.
        var model = ClassFile.of().parse(code);
        var refs = new References();
        String name = model.thisClass().asInternalName();
        String expectedName = entry.replaceFirst("^META-INF/versions/[0-9]+/", "");
        if (!expectedName.equals(name + ".class")) throw new IllegalArgumentException("Entry name differs from declared class");
        refs.type(model.thisClass().asSymbol(), refs.linkage);
        model.superclass().ifPresent(type -> refs.type(type.asSymbol(), refs.linkage));
        model.interfaces().forEach(type -> refs.type(type.asSymbol(), refs.linkage));
        for (var pool : model.constantPool()) {
            switch (pool) {
                case ClassEntry value -> refs.type(value.asSymbol(), refs.linkage);
                case NameAndTypeEntry value -> refs.descriptor(value.type().stringValue(), refs.linkage);
                case MethodTypeEntry value -> refs.method(value.asSymbol(), refs.linkage);
                case StringEntry value -> refs.literal(value.stringValue());
                default -> pool.toString(); // Force remaining lazy entry references to be decoded.
            }
        }
        refs.attributes(model, "class", 0);
        for (var field : model.fields()) {
            field.fieldName().stringValue();
            refs.type(field.fieldTypeSymbol(), refs.linkage);
            refs.attributes(field, "field", 0);
        }
        for (var method : model.methods()) {
            method.methodName().stringValue();
            refs.method(method.methodTypeSymbol(), refs.linkage);
            refs.attributes(method, "method", 0);
            method.code().ifPresent(body -> {
                // Decode every instruction and handler. This is not the JVM verifier.
                body.forEach(element -> element.toString());
                body.exceptionHandlers().forEach(handler -> handler.catchType()
                    .ifPresent(type -> refs.type(type.asSymbol(), refs.linkage)));
            });
        }
        List<String> violations = new ArrayList<>();
        if (model.majorVersion() != major || model.minorVersion() != minor) {
            violations.add("Expected classfile " + major + "." + minor + ", found " + model.majorVersion() + "." + model.minorVersion());
        }
        if (policy.equals("core") || policy.equals("testkit")) {
            refs.categories().forEach((category, values) -> values.stream().filter(ClassFileAudit::platformType)
                .forEach(type -> violations.add(category + ": forbidden platform/consumer type " + type)));
        }
        if (policy.equals("root") || policy.equals("core") || policy.equals("adapter")) {
            if (FIXTURE_PREFIXES.stream().anyMatch(name::startsWith)) violations.add("Development class packaged in production: " + name);
            refs.categories().forEach((category, values) -> values.stream()
                .filter(type -> FIXTURE_PREFIXES.stream().anyMatch(type::startsWith))
                .forEach(type -> violations.add(category + ": development dependency " + type)));
        }
        if (policy.equals("root") || policy.equals("core")) {
            refs.categories().forEach((category, values) -> values.stream()
                .filter(type -> type.startsWith("dev/orthlib/integration/") || type.startsWith("com/cleanroommc/modularui/"))
                .forEach(type -> violations.add(category + ": optional adapter dependency " + type)));
        }
        return sortedMap("entry", entry, "name", name, "sha256", sha256(code), "parsePassed", true,
            "major", model.majorVersion(), "minor", model.minorVersion(), "references", refs.categories(),
            "reflectionStringCandidates", List.copyOf(refs.literals), "uninterpretedAttributes", List.copyOf(refs.unknown),
            "violations", List.copyOf(violations));
    }

    private static final class References {
        final Set<String> linkage = new TreeSet<>(), signatures = new TreeSet<>(), annotations = new TreeSet<>(),
            debug = new TreeSet<>(), literals = new TreeSet<>(), unknown = new TreeSet<>();

        Map<String, List<String>> categories() {
            return Map.of("linkage", List.copyOf(linkage), "signatures", List.copyOf(signatures),
                "annotations", List.copyOf(annotations), "debugMetadata", List.copyOf(debug));
        }

        void type(ClassDesc type, Set<String> target) {
            while (type.isArray()) type = type.componentType();
            if (type.isClassOrInterface()) target.add(type.descriptorString().substring(1, type.descriptorString().length() - 1));
        }

        void method(MethodTypeDesc type, Set<String> target) {
            type(type.returnType(), target);
            for (var parameter : type.parameterList()) type(parameter, target);
        }

        void descriptor(String value, Set<String> target) {
            if (value.startsWith("(")) method(MethodTypeDesc.ofDescriptor(value), target);
            else type(ClassDesc.ofDescriptor(value), target);
        }

        void literal(String value) {
            String normalized = value.replace('.', '/');
            if (platformType(normalized) || FIXTURE_PREFIXES.stream().anyMatch(normalized::startsWith)) literals.add(bounded(value));
        }

        void signature(Signature sig, Set<String> target, int depth) {
            depth(depth);
            if (sig instanceof Signature.ClassTypeSig value) {
                type(value.classDesc(), target);
                value.outerType().ifPresent(outer -> signature(outer, target, depth + 1));
                for (var argument : value.typeArgs()) if (argument instanceof Signature.TypeArg.Bounded bounded) {
                    signature(bounded.boundType(), target, depth + 1);
                }
            } else if (sig instanceof Signature.ArrayTypeSig value) signature(value.componentSignature(), target, depth + 1);
        }

        void typeParameters(List<Signature.TypeParam> params, int depth) {
            for (var parameter : params) {
                parameter.classBound().ifPresent(bound -> signature(bound, signatures, depth + 1));
                parameter.interfaceBounds().forEach(bound -> signature(bound, signatures, depth + 1));
            }
        }

        void annotation(Annotation annotation, int depth) {
            depth(depth);
            type(annotation.classSymbol(), annotations);
            for (var element : annotation.elements()) {
                element.name().stringValue();
                annotationValue(element.value(), depth + 1);
            }
        }

        void annotationValue(AnnotationValue value, int depth) {
            depth(depth);
            switch (value) {
                case AnnotationValue.OfClass item -> type(item.classSymbol(), annotations);
                case AnnotationValue.OfEnum item -> { type(item.classSymbol(), annotations); item.constantName().stringValue(); }
                case AnnotationValue.OfAnnotation item -> annotation(item.annotation(), depth + 1);
                case AnnotationValue.OfArray item -> item.values().forEach(child -> annotationValue(child, depth + 1));
                case AnnotationValue.OfString item -> literal(item.stringValue());
                default -> value.toString();
            }
        }

        void attributes(AttributedElement element, String owner, int depth) {
            depth(depth);
            for (var attribute : element.attributes()) {
                switch (attribute) {
                    case SignatureAttribute value -> {
                        if (owner.equals("class")) {
                            var sig = value.asClassSignature();
                            typeParameters(sig.typeParameters(), depth + 1);
                            signature(sig.superclassSignature(), signatures, depth + 1);
                            sig.superinterfaceSignatures().forEach(type -> signature(type, signatures, depth + 1));
                        } else if (owner.equals("method")) {
                            var sig = value.asMethodSignature();
                            typeParameters(sig.typeParameters(), depth + 1);
                            signature(sig.result(), signatures, depth + 1);
                            sig.arguments().forEach(type -> signature(type, signatures, depth + 1));
                            sig.throwableSignatures().forEach(type -> signature(type, signatures, depth + 1));
                        } else signature(value.asTypeSignature(), signatures, depth + 1);
                    }
                    case RuntimeVisibleAnnotationsAttribute value -> value.annotations().forEach(item -> annotation(item, depth + 1));
                    case RuntimeInvisibleAnnotationsAttribute value -> value.annotations().forEach(item -> annotation(item, depth + 1));
                    case RuntimeVisibleTypeAnnotationsAttribute value -> value.annotations().forEach(item -> annotation(item.annotation(), depth + 1));
                    case RuntimeInvisibleTypeAnnotationsAttribute value -> value.annotations().forEach(item -> annotation(item.annotation(), depth + 1));
                    case RuntimeVisibleParameterAnnotationsAttribute value -> value.parameterAnnotations().forEach(items -> items.forEach(item -> annotation(item, depth + 1)));
                    case RuntimeInvisibleParameterAnnotationsAttribute value -> value.parameterAnnotations().forEach(items -> items.forEach(item -> annotation(item, depth + 1)));
                    case AnnotationDefaultAttribute value -> annotationValue(value.defaultValue(), depth + 1);
                    case RecordAttribute value -> value.components().forEach(component -> {
                        type(component.descriptorSymbol(), linkage);
                        attributes(component, "record", depth + 1);
                    });
                    case CodeAttribute value -> attributes(value, "code", depth + 1);
                    case ExceptionsAttribute value -> value.exceptions().forEach(item -> type(item.asSymbol(), linkage));
                    case InnerClassesAttribute value -> value.classes().forEach(item -> {
                        type(item.innerClass().asSymbol(), linkage);
                        item.outerClass().ifPresent(outer -> type(outer.asSymbol(), linkage));
                        item.innerName().ifPresent(inner -> inner.stringValue());
                        item.flagsMask();
                    });
                    case EnclosingMethodAttribute value -> {
                        type(value.enclosingClass().asSymbol(), linkage);
                        value.enclosingMethodTypeSymbol().ifPresent(item -> method(item, linkage));
                        value.enclosingMethodName().ifPresent(item -> item.stringValue());
                    }
                    case BootstrapMethodsAttribute value -> value.bootstrapMethods().forEach(item -> {
                        item.bootstrapMethod().asSymbol();
                        item.arguments().forEach(argument -> argument.constantValue());
                    });
                    case StackMapTableAttribute value -> value.entries().forEach(frame -> {
                        frame.frameType(); frame.target();
                        for (var item : frame.locals()) verificationType(item);
                        for (var item : frame.stack()) verificationType(item);
                    });
                    case MethodParametersAttribute value -> value.parameters().forEach(parameter -> {
                        parameter.name().ifPresent(name -> name.stringValue()); parameter.flagsMask();
                    });
                    case NestHostAttribute value -> type(value.nestHost().asSymbol(), linkage);
                    case NestMembersAttribute value -> value.nestMembers().forEach(item -> type(item.asSymbol(), linkage));
                    case PermittedSubclassesAttribute value -> value.permittedSubclasses().forEach(item -> type(item.asSymbol(), linkage));
                    case SourceFileAttribute value -> value.sourceFile().stringValue();
                    case SourceDebugExtensionAttribute value -> { value.contents(); unknown.add(value.attributeName().stringValue()); }
                    case LineNumberTableAttribute value -> value.lineNumbers().forEach(line -> { line.startPc(); line.lineNumber(); });
                    case ConstantValueAttribute value -> value.constant().constantValue();
                    case ModuleAttribute value -> {
                        value.moduleName().name().stringValue(); value.moduleFlagsMask();
                        value.moduleVersion().ifPresent(version -> version.stringValue());
                        value.requires().forEach(item -> {
                            item.requires().name().stringValue(); item.requiresFlagsMask();
                            item.requiresVersion().ifPresent(version -> version.stringValue());
                        });
                        value.exports().forEach(item -> {
                            item.exportedPackage().name().stringValue(); item.exportsFlagsMask();
                            item.exportsTo().forEach(module -> module.name().stringValue());
                        });
                        value.opens().forEach(item -> {
                            item.openedPackage().name().stringValue(); item.opensFlagsMask();
                            item.opensTo().forEach(module -> module.name().stringValue());
                        });
                        value.uses().forEach(item -> type(item.asSymbol(), linkage));
                        value.provides().forEach(item -> {
                            type(item.provides().asSymbol(), linkage);
                            item.providesWith().forEach(implementation -> type(implementation.asSymbol(), linkage));
                        });
                    }
                    case ModuleMainClassAttribute value -> type(value.mainClass().asSymbol(), linkage);
                    case ModulePackagesAttribute value -> value.packages().forEach(item -> item.name().stringValue());
                    case SyntheticAttribute ignored -> { }
                    case DeprecatedAttribute ignored -> { }
                    case LocalVariableTableAttribute value -> value.localVariables().forEach(local -> type(local.typeSymbol(), debug));
                    case LocalVariableTypeTableAttribute value -> value.localVariableTypes().forEach(local ->
                        signature(Signature.parseFrom(local.signature().stringValue()), debug, depth + 1));
                    case UnknownAttribute value -> unknown.add(value.attributeName().stringValue());
                    default -> unknown.add(attribute.attributeName().stringValue());
                }
            }
        }

        void verificationType(StackMapFrameInfo.VerificationTypeInfo item) {
            if (item instanceof StackMapFrameInfo.ObjectVerificationTypeInfo object) type(object.classSymbol(), linkage);
            else item.toString();
        }
    }

    private static void depth(int depth) { if (depth > 128) throw new IllegalArgumentException("Metadata nesting budget exceeded"); }
    private static boolean platformType(String value) { return PLATFORM_PREFIXES.stream().anyMatch(value::startsWith); }
    private static String bounded(String value) { return value.length() <= 4096 ? value : value.substring(0, 4096) + " [truncated]"; }
    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static String fileSha256(Path path) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var stream = Files.newInputStream(path)) {
                byte[] buffer = new byte[65_536];
                for (int count; (count = stream.read(buffer)) != -1; ) digest.update(buffer, 0, count);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    private static Map<String, Object> sortedMap(Object... pairs) {
        Map<String, Object> result = new TreeMap<>();
        for (int index = 0; index < pairs.length; index += 2) result.put((String) pairs[index], pairs[index + 1]);
        return Collections.unmodifiableMap(result);
    }
    private static String json(Object value) {
        if (value instanceof String text) {
            var out = new StringBuilder("\"");
            for (int index = 0; index < text.length(); index++) {
                char c = text.charAt(index);
                switch (c) {
                    case '"' -> out.append("\\\""); case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n"); case '\r' -> out.append("\\r"); case '\t' -> out.append("\\t");
                    default -> { if (c < 32 || Character.isSurrogate(c)) out.append(String.format(Locale.ROOT, "\\u%04x", (int) c)); else out.append(c); }
                }
            }
            return out.append('"').toString();
        }
        if (value instanceof Map<?, ?> map) {
            List<String> items = new ArrayList<>();
            map.entrySet().stream().sorted(Comparator.comparing(entry -> entry.getKey().toString()))
                .forEach(entry -> items.add(json(entry.getKey()) + ":" + json(entry.getValue())));
            return "{" + String.join(",", items) + "}";
        }
        if (value instanceof Collection<?> items) return "[" + String.join(",", items.stream().map(ClassFileAudit::json).toList()) + "]";
        if (value instanceof Boolean || value instanceof Number) return value.toString();
        if (value == null) return "null";
        throw new IllegalArgumentException("Unserializable detached value");
    }
}
