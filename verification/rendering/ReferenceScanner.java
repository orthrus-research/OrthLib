import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import javax.tools.ToolProvider;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.*;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.reflect.AccessFlag;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** Development-only detached source and class-file reference inventory. Does not load consumer classes. */
public final class ReferenceScanner {
    private static final String PREFIX = "codechicken.lib.";
    private static final Pattern BINARY_TYPE = Pattern.compile("codechicken[/\\.]lib[/\\.][A-Za-z0-9_$/\\.]+");
    private final Map<String, TypeInfo> types = new TreeMap<>();
    private record TypeInfo(Map<String, Set<String>> fields, Map<String, Set<String>> returns, Set<String> members) {}

    public static void main(String[] args) throws Exception {
        if (args.length != 4 || Runtime.version().feature() != 26) {
            throw new IllegalArgumentException("Java 26 required: ReferenceScanner <source-root> <ccl-jar> <consumer-jar> <output>");
        }
        var scanner = new ReferenceScanner();
        scanner.loadTypes(Path.of(args[1]));
        var result = new LinkedHashMap<String, Object>();
        result.put("javaRuntime", System.getProperty("java.runtime.version"));
        result.put("source", scanner.scanSource(Path.of(args[0])));
        result.put("binary", scanner.scanBinary(Path.of(args[2])));
        result.put("cclTypes", scanner.types.keySet());
        Files.writeString(Path.of(args[3]), json(result) + "\n", StandardCharsets.UTF_8);
    }

    private static String canonical(String name) { return name.replace('/', '.').replace('$', '.'); }
    private static Set<String> descriptorTypes(String text) {
        var found = new TreeSet<String>();
        var matcher = BINARY_TYPE.matcher(text);
        while (matcher.find()) found.add(canonical(matcher.group()));
        return found;
    }
    private void loadTypes(Path archive) throws Exception {
        try (var zip = new ZipFile(archive.toFile())) {
            for (var entry : Collections.list(zip.entries())) {
                if (!entry.getName().endsWith(".class")) continue;
                var model = ClassFile.of().parse(zip.getInputStream(entry).readAllBytes());
                var fields = new TreeMap<String, Set<String>>();
                var returns = new TreeMap<String, Set<String>>();
                var members = new TreeSet<String>();
                for (var field : model.fields()) {
                    fields.put(field.fieldName().stringValue(), descriptorTypes(field.fieldType().stringValue()));
                    members.add(field.fieldName().stringValue());
                }
                for (var method : model.methods()) {
                    String descriptor = method.methodType().stringValue();
                    returns.computeIfAbsent(method.methodName().stringValue(), ignored -> new TreeSet<>())
                        .addAll(descriptorTypes(descriptor.substring(descriptor.indexOf(')') + 1)));
                    members.add(method.methodName().stringValue());
                }
                types.put(canonical(model.thisClass().asInternalName()), new TypeInfo(fields, returns, members));
            }
        }
    }

    private List<Map<String, Object>> scanSource(Path root) throws Exception {
        List<Path> files;
        try (var stream = Files.walk(root.resolve("src/main/java"))) {
            files = stream.filter(path -> path.toString().endsWith(".java")).sorted()
                .filter(path -> {
                    try { return Files.readString(path).contains("codechicken"); }
                    catch (Exception failure) { throw new IllegalStateException(failure); }
                }).toList();
        }
        if (files.size() > 4096) throw new IllegalArgumentException("Source fixture exceeds 4096 selected units");
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new javax.tools.DiagnosticCollector<javax.tools.JavaFileObject>();
        try (var manager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            var task = (JavacTask) compiler.getTask(null, manager, diagnostics,
                List.of("-proc:none", "--release", "26"), null, manager.getJavaFileObjectsFromPaths(files));
            var units = task.parse(); // Deliberately no analyze(): this is lexical evidence, not dependency attribution.
            var positions = Trees.instance(task).getSourcePositions();
            var results = new ArrayList<Map<String, Object>>();
            for (var unit : units) {
                var path = Path.of(unit.getSourceFile().toUri());
                var scanner = new SourceScan(unit, positions, Files.readString(path));
                scanner.scan(unit, null);
                results.add(map("path", root.relativize(path).toString().replace('\\', '/'),
                    "imports", scanner.imports, "references", scanner.rows));
            }
            var errors = diagnostics.getDiagnostics().stream().filter(d -> d.getKind() == javax.tools.Diagnostic.Kind.ERROR).toList();
            if (!errors.isEmpty()) throw new IllegalArgumentException("Source parse errors: " + errors);
            return results;
        }
    }

    private final class SourceScan extends TreePathScanner<Void, Void> {
        final CompilationUnitTree unit;
        final SourcePositions positions;
        final String content;
        final List<Map<String, Object>> imports = new ArrayList<>();
        final List<Map<String, Object>> rows = new ArrayList<>();
        final Map<String, Set<String>> aliases = new HashMap<>();
        final Map<String, Set<String>> staticAliases = new HashMap<>();
        final Deque<Map<String, Set<String>>> variables = new ArrayDeque<>();
        final Set<String> emitted = new HashSet<>();

        SourceScan(CompilationUnitTree unit, SourcePositions positions, String content) {
            this.unit = unit; this.positions = positions; this.content = content;
            for (var item : unit.getImports()) {
                String qualified = item.getQualifiedIdentifier().toString();
                if (!qualified.startsWith(PREFIX)) continue;
                imports.add(map("line", line(item), "name", qualified, "static", item.isStatic()));
                if (qualified.endsWith(".*")) {
                    String owner = qualified.substring(0, qualified.length() - 2);
                    if (item.isStatic() && types.containsKey(owner)) {
                        for (String member : types.get(owner).members()) add(staticAliases, member, owner);
                    } else {
                        for (String candidate : types.keySet()) {
                            if (candidate.startsWith(owner + ".") && candidate.substring(owner.length() + 1).indexOf('.') < 0)
                                add(aliases, candidate.substring(owner.length() + 1), candidate);
                        }
                    }
                } else if (item.isStatic()) {
                    int dot = qualified.lastIndexOf('.');
                    add(staticAliases, qualified.substring(dot + 1), qualified.substring(0, dot));
                } else add(aliases, qualified.substring(qualified.lastIndexOf('.') + 1), qualified);
            }
        }

        private void add(Map<String, Set<String>> map, String key, String value) {
            map.computeIfAbsent(key, ignored -> new TreeSet<>()).add(value);
        }
        private long line(Tree node) { return unit.getLineMap().getLineNumber(positions.getStartPosition(unit, node)); }
        private String enclosing() {
            for (TreePath path = getCurrentPath(); path != null; path = path.getParentPath()) {
                if (path.getLeaf() instanceof MethodTree method) {
                    return method.getName() + "(" + String.join(", ", method.getParameters().stream()
                        .map(parameter -> parameter.getType().toString()).toList()) + ")";
                }
                if (path.getLeaf() instanceof VariableTree variable && path.getParentPath() != null
                        && path.getParentPath().getLeaf() instanceof ClassTree) return "field " + variable.getName();
            }
            return "<class/import/initializer>";
        }
        private String context(Tree node) {
            long start = positions.getStartPosition(unit, node), end = positions.getEndPosition(unit, node);
            if (start < 0 || end < start) return node.toString();
            String text = content.substring((int) start, Math.min((int) end, (int) start + 600));
            return text.replaceAll("\\s+", " ").strip();
        }
        private void emit(Tree node, String kind, Set<String> targets, String member, String confidence) {
            if (targets.isEmpty()) return;
            long start = positions.getStartPosition(unit, node);
            String key = start + "|" + kind + "|" + targets + "|" + member;
            if (emitted.add(key)) rows.add(map("line", line(node), "offset", start, "kind", kind,
                "enclosingMember", enclosing(), "targets", new TreeSet<>(targets), "referencedMember", member,
                "source", context(node), "binding", confidence));
        }
        private Set<String> resolveType(String text) {
            var result = new TreeSet<String>();
            if (types.containsKey(text)) result.add(text);
            for (String token : text.split("[^A-Za-z0-9_$.]+")) {
                result.addAll(aliases.getOrDefault(token, Set.of()));
                int dot = token.indexOf('.');
                if (dot > 0) for (String parent : aliases.getOrDefault(token.substring(0, dot), Set.of())) {
                    String nested = parent + token.substring(dot);
                    if (types.containsKey(nested)) result.add(nested);
                }
            }
            return result;
        }
        private Set<String> receiverType(String text) {
            // A List<CCQuad> is a CCL-bearing signature, but List.clear is not CCQuad.clear.
            // Keep container arguments in declaration rows without attributing container calls to them.
            if (text.contains("[")) return Set.of();
            int generic = text.indexOf('<');
            return resolveType(generic < 0 ? text : text.substring(0, generic));
        }
        private Set<String> resolve(ExpressionTree expression) {
            if (expression instanceof ParenthesizedTree parentheses) return resolve(parentheses.getExpression());
            if (expression instanceof TypeCastTree cast) return receiverType(cast.getType().toString());
            if (expression instanceof NewClassTree instance) return receiverType(instance.getIdentifier().toString());
            if (expression instanceof IdentifierTree identifier) {
                String name = identifier.getName().toString();
                for (var scope : variables) if (scope.containsKey(name)) return scope.get(name);
                return aliases.getOrDefault(name, Set.of());
            }
            if (expression instanceof MemberSelectTree selection) {
                var exact = resolveType(selection.toString());
                if (!exact.isEmpty()) return exact;
                var result = new TreeSet<String>();
                for (String owner : resolve(selection.getExpression())) {
                    if (types.containsKey(owner)) result.addAll(types.get(owner).fields()
                        .getOrDefault(selection.getIdentifier().toString(), Set.of()));
                }
                return result;
            }
            if (expression instanceof MethodInvocationTree invocation) {
                var result = new TreeSet<String>();
                String member;
                Set<String> owners;
                if (invocation.getMethodSelect() instanceof MemberSelectTree selection) {
                    member = selection.getIdentifier().toString(); owners = resolve(selection.getExpression());
                } else {
                    member = invocation.getMethodSelect().toString(); owners = staticAliases.getOrDefault(member, Set.of());
                }
                for (String owner : owners) if (types.containsKey(owner))
                    result.addAll(types.get(owner).returns().getOrDefault(member, Set.of()));
                return result;
            }
            return Set.of();
        }
        @Override public Void visitImport(ImportTree node, Void unused) {
            String name = node.getQualifiedIdentifier().toString();
            if (name.startsWith(PREFIX)) emit(node, "import", Set.of(name), "", "explicit-import");
            return null;
        }
        @Override public Void visitClass(ClassTree node, Void unused) {
            variables.push(new HashMap<>());
            // Predeclare class fields so methods preceding a field can still record its receiver type.
            for (Tree member : node.getMembers()) if (member instanceof VariableTree field)
                variables.peek().put(field.getName().toString(), receiverType(field.getType().toString()));
            try { return super.visitClass(node, unused); } finally { variables.pop(); }
        }
        @Override public Void visitMethod(MethodTree node, Void unused) {
            variables.push(new HashMap<>());
            for (VariableTree parameter : node.getParameters()) variables.peek().put(parameter.getName().toString(), receiverType(parameter.getType().toString()));
            var exported = new TreeSet<String>();
            if (node.getReturnType() != null) exported.addAll(resolveType(node.getReturnType().toString()));
            node.getParameters().forEach(parameter -> exported.addAll(resolveType(parameter.getType().toString())));
            boolean visible = node.getModifiers().getFlags().contains(javax.lang.model.element.Modifier.PUBLIC)
                || node.getModifiers().getFlags().contains(javax.lang.model.element.Modifier.PROTECTED)
                || (getCurrentPath().getParentPath() != null && getCurrentPath().getParentPath().getLeaf() instanceof ClassTree enclosing
                    && enclosing.getKind() == Tree.Kind.INTERFACE);
            if (visible) emit(node, "exported-signature", exported, node.getName().toString(), "lexical-declaration");
            try { return super.visitMethod(node, unused); } finally { variables.pop(); }
        }
        @Override public Void visitBlock(BlockTree node, Void unused) {
            variables.push(new HashMap<>());
            try { return super.visitBlock(node, unused); } finally { variables.pop(); }
        }
        @Override public Void visitVariable(VariableTree node, Void unused) {
            String type = node.getType() == null ? "" : node.getType().toString();
            Set<String> bound = resolveType(type);
            Set<String> receiver = receiverType(type);
            if (type.equals("var") && node.getInitializer() != null) bound = receiver = resolve(node.getInitializer());
            if (!variables.isEmpty()) variables.peek().put(node.getName().toString(), receiver);
            emit(node, "typed-declaration", bound, node.getName().toString(), "lexical-declaration");
            if (node.getModifiers().getFlags().contains(javax.lang.model.element.Modifier.PUBLIC)
                    || node.getModifiers().getFlags().contains(javax.lang.model.element.Modifier.PROTECTED))
                emit(node, "exported-field-signature", bound, node.getName().toString(), "lexical-declaration");
            return super.visitVariable(node, unused);
        }
        @Override public Void visitIdentifier(IdentifierTree node, Void unused) {
            String name = node.getName().toString();
            emit(node, "type-or-static-name", aliases.getOrDefault(name, staticAliases.getOrDefault(name, Set.of())), name,
                "import-alias-candidate-not-attributed");
            return super.visitIdentifier(node, unused);
        }
        @Override public Void visitMemberSelect(MemberSelectTree node, Void unused) {
            emit(node, "member-access", resolve(node.getExpression()), node.getIdentifier().toString(),
                "lexical-receiver-type-candidate-not-attributed");
            if (node.toString().startsWith(PREFIX)) emit(node, "qualified-name", resolveType(node.toString()),
                node.getIdentifier().toString(), "explicit-qualified-name");
            return super.visitMemberSelect(node, unused);
        }
        @Override public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            if (node.getMethodSelect() instanceof MemberSelectTree select) {
                emit(node, "invocation", resolve(select.getExpression()), select.getIdentifier().toString(),
                    "lexical-receiver-type-candidate-not-attributed");
            } else emit(node, "static-invocation", staticAliases.getOrDefault(node.getMethodSelect().toString(), Set.of()),
                node.getMethodSelect().toString(), "static-import-candidate-not-attributed");
            return super.visitMethodInvocation(node, unused);
        }
        @Override public Void visitLiteral(LiteralTree node, Void unused) {
            if (node.getValue() instanceof String text && text.contains("codechicken"))
                emit(node, "textual-reference", Set.of(text), "", "string-not-executable-reachability");
            return super.visitLiteral(node, unused);
        }
    }

    private Map<String, Object> scanBinary(Path path) throws Exception {
        var rows = new ArrayList<Map<String, Object>>();
        int count = 0;
        try (var zip = new ZipFile(path.toFile())) {
            for (var entry : Collections.list(zip.entries())) {
                if (!entry.getName().endsWith(".class")) continue;
                count++;
                var model = ClassFile.of().parse(zip.getInputStream(entry).readAllBytes());
                String owner = model.thisClass().asInternalName();
                var constants = new TreeSet<String>();
                for (var constant : model.constantPool()) {
                    if (constant instanceof MemberRefEntry member && member.owner().asInternalName().startsWith("codechicken/lib/"))
                        rows.add(map("class", owner, "kind", "constant-pool-member", "enclosingMember", "<constant-pool>",
                            "target", canonical(member.owner().asInternalName()), "referencedMember", member.name().stringValue(),
                            "descriptor", member.type().stringValue()));
                    if (constant instanceof Utf8Entry value) constants.addAll(descriptorTypes(value.stringValue()));
                }
                for (String target : constants) rows.add(map("class", owner, "kind", "constant-pool-type-or-text",
                    "enclosingMember", "<constant-pool>", "target", target, "referencedMember", "", "descriptor", ""));
                for (var field : model.fields()) if (field.flags().has(AccessFlag.PUBLIC) || field.flags().has(AccessFlag.PROTECTED))
                    for (String target : descriptorTypes(field.fieldType().stringValue()))
                        rows.add(map("class", owner, "kind", "exported-field-descriptor", "enclosingMember", field.fieldName().stringValue(),
                            "target", target, "referencedMember", "", "descriptor", field.fieldType().stringValue()));
                for (var method : model.methods()) {
                    String member = method.methodName().stringValue() + method.methodType().stringValue();
                    if (method.flags().has(AccessFlag.PUBLIC) || method.flags().has(AccessFlag.PROTECTED))
                        for (String target : descriptorTypes(method.methodType().stringValue()))
                            rows.add(map("class", owner, "kind", "exported-descriptor", "enclosingMember", member,
                                "target", target, "referencedMember", "", "descriptor", method.methodType().stringValue()));
                    if (method.code().isPresent()) for (var element : method.code().get()) {
                        if (element instanceof InvokeInstruction instruction && instruction.owner().asInternalName().startsWith("codechicken/lib/"))
                            rows.add(map("class", owner, "kind", "invoke-instruction", "enclosingMember", member,
                                "target", canonical(instruction.owner().asInternalName()), "referencedMember", instruction.name().stringValue(),
                                "descriptor", instruction.type().stringValue()));
                        if (element instanceof FieldInstruction instruction && instruction.owner().asInternalName().startsWith("codechicken/lib/"))
                            rows.add(map("class", owner, "kind", "field-instruction", "enclosingMember", member,
                                "target", canonical(instruction.owner().asInternalName()), "referencedMember", instruction.name().stringValue(),
                                "descriptor", instruction.type().stringValue()));
                    }
                }
            }
        }
        return map("scannedClasses", count, "references", rows);
    }
    private static Map<String, Object> map(Object... entries) {
        var result = new LinkedHashMap<String, Object>();
        for (int index = 0; index < entries.length; index += 2) result.put((String) entries[index], entries[index + 1]);
        return result;
    }
    private static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Map<?, ?> values) return "{" + String.join(",", values.entrySet().stream()
            .map(entry -> json(entry.getKey()) + ":" + json(entry.getValue())).toList()) + "}";
        if (value instanceof Iterable<?> values) {
            var strings = new ArrayList<String>(); for (Object entry : values) strings.add(json(entry));
            return "[" + String.join(",", strings) + "]";
        }
        return "\"" + value.toString().replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\"";
    }
}
