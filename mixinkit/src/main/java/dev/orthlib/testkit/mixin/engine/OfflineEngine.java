package dev.orthlib.testkit.mixin.engine;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.llamalad7.mixinextras.MixinExtrasBootstrap;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

/**
 * Runs one offline application. Every class in this package, Mixin and MixinExtras are defined by the run's
 * own class loader, so Mixin's static state belongs to the run. The result crosses back as plain lines.
 */
public final class OfflineEngine {
    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String MERGED = "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";
    /** The injector prefix and per-mixin id Mixin puts before a merged handler, e.g. {@code wrapOperation$zbg000$}. */
    private static final Pattern UNIQUE = Pattern.compile("^[A-Za-z]+\\$[a-z]{3}[0-9a-f]{3}\\$");
    /** Per-run ids in generated lambda and accessor names. */
    private static final Pattern SESSION = Pattern.compile("md\\$?[0-9a-f]{6}");
    private static final String OWNED = OfflineMixinService.CONTAINER + "$";

    private OfflineEngine() {}

    /** Field separator of the returned lines; class, method and handler names cannot contain it. */
    public static final String SEPARATOR = "\t";

    public static List<String> run(String[] configurations, URL[] classPath, String side) throws Exception {
        OfflineMixinService.bytes = new URLClassLoader(classPath, ClassLoader.getPlatformClassLoader());
        OfflineMixinService.plugins = new URLClassLoader(classPath, OfflineEngine.class.getClassLoader());
        OfflineMixinService.side = side;
        List<String> lines = new ArrayList<>();
        try {
            MixinBootstrap.init();
            IMixinTransformer transformer = OfflineMixinService.instance.createTransformer();
            MixinExtrasBootstrap.init();
            for (String configuration : configurations) Mixins.addConfiguration(configuration);

            Map<String, TreeSet<String>> targets = new TreeMap<>();
            for (String configuration : configurations) {
                try (InputStream in = OfflineMixinService.bytes.getResourceAsStream(configuration)) {
                    if (in == null) throw new IllegalArgumentException("No Mixin configuration " + configuration + " on the class path");
                    JsonObject json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                    String root = json.get("package").getAsString();
                    for (String list : new String[] {"mixins", side.equals("SERVER") ? "server" : "client"}) {
                        if (!json.has(list)) continue;
                        for (JsonElement entry : json.getAsJsonArray(list)) {
                            String mixin = root + "." + entry.getAsString();
                            for (String target : targetsOf(mixin)) targets.computeIfAbsent(target, k -> new TreeSet<>()).add(mixin);
                        }
                    }
                }
            }

            for (Map.Entry<String, TreeSet<String>> entry : targets.entrySet()) {
                String target = entry.getKey();
                String mixins = String.join(",", entry.getValue());
                byte[] original = OfflineMixinService.classBytes(target);
                if (original == null) {
                    lines.add(String.join(SEPARATOR, "MISSING", target, mixins));
                    continue;
                }
                byte[] transformed;
                try {
                    transformed = transformer.transformClassBytes(target, target, original);
                } catch (Throwable failure) {
                    StringBuilder chain = new StringBuilder();
                    for (Throwable cause = failure; cause != null && chain.length() < 4000; cause = cause.getCause()) {
                        if (chain.length() > 0) chain.append(" | ");
                        chain.append(cause.getClass().getSimpleName()).append(": ").append(flat(String.valueOf(cause.getMessage())));
                    }
                    lines.add(String.join(SEPARATOR, "FAIL", target, mixins, chain));
                    continue;
                }
                describe(lines, target, transformed);
            }
            synchronized (OfflineMixinService.DIAGNOSTICS) {
                for (String diagnostic : OfflineMixinService.DIAGNOSTICS) lines.add("NOTE" + SEPARATOR + flat(diagnostic));
            }
            return lines;
        } finally {
            OfflineMixinService.bytes.close();
            OfflineMixinService.plugins.close();
        }
    }

    private static String flat(String text) {
        return text.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
    }

    @SuppressWarnings("unchecked")
    private static List<String> targetsOf(String mixin) throws Exception {
        List<String> result = new ArrayList<>();
        byte[] data = OfflineMixinService.classBytes(mixin);
        if (data == null) throw new IllegalArgumentException("No class for the registered Mixin " + mixin);
        ClassNode node = new ClassNode();
        new ClassReader(data).accept(node, ClassReader.SKIP_CODE);
        if (node.invisibleAnnotations == null) return result;
        for (AnnotationNode annotation : node.invisibleAnnotations) {
            if (!MIXIN.equals(annotation.desc) || annotation.values == null) continue;
            for (int i = 0; i < annotation.values.size(); i += 2) {
                Object value = annotation.values.get(i + 1);
                if ("value".equals(annotation.values.get(i))) {
                    for (Type type : (List<Type>) value) result.add(type.getClassName());
                } else if ("targets".equals(annotation.values.get(i))) {
                    for (String name : (List<String>) value) result.add(name.replace('/', '.'));
                }
            }
        }
        return result;
    }

    private static String handlerName(String name) {
        String stripped = UNIQUE.matcher(name).replaceFirst("");
        if (stripped.startsWith(OWNED)) stripped = stripped.substring(OWNED.length());
        return SESSION.matcher(stripped).replaceAll("md");
    }

    private static void describe(List<String> lines, String target, byte[] transformed) {
        ClassNode node = new ClassNode();
        new ClassReader(transformed).accept(node, 0);
        // name + descriptor of each method a Mixin merged in -> {handler, mixin}
        Map<String, String[]> merged = new LinkedHashMap<>();
        for (MethodNode method : node.methods) {
            String mixin = mergedFrom(method);
            if (mixin == null) continue;
            // Mixin renames an injector's handler with the injector's prefix; other merged members keep their names.
            String kind = UNIQUE.matcher(method.name).find() ? "injector" : "member";
            merged.put(method.name + method.desc, new String[] {handlerName(method.name), mixin, kind});
        }
        lines.add("TARGET" + SEPARATOR + target);
        TreeSet<String> names = new TreeSet<>();
        for (String[] handler : merged.values()) names.add(handler[0] + SEPARATOR + handler[1] + SEPARATOR + handler[2]);
        for (String name : names) lines.add("MERGED" + SEPARATOR + name);
        for (MethodNode method : node.methods) {
            String[] self = merged.get(method.name + method.desc);
            String where = self != null ? self[0] + "@" + self[1] : SESSION.matcher(method.name).replaceAll("md") + method.desc;
            int line = -1;
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof LineNumberNode number) line = number.line;
                if (!(insn instanceof MethodInsnNode call) || !call.owner.equals(node.name)) continue;
                String[] handler = merged.get(call.name + call.desc);
                if (handler == null) continue;
                // The source line places a hook in the target's own code; a merged body keeps the Mixin's lines.
                lines.add(String.join(SEPARATOR, "HOOK", where, handler[0], handler[1], Integer.toString(self == null ? line : -1)));
            }
        }
    }

    private static String mergedFrom(MethodNode method) {
        for (List<AnnotationNode> annotations : List.of(orEmpty(method.visibleAnnotations), orEmpty(method.invisibleAnnotations))) {
            for (AnnotationNode annotation : annotations) {
                if (!MERGED.equals(annotation.desc) || annotation.values == null) continue;
                for (int i = 0; i < annotation.values.size(); i += 2) {
                    if ("mixin".equals(annotation.values.get(i))) return (String) annotation.values.get(i + 1);
                }
            }
        }
        return null;
    }

    private static List<AnnotationNode> orEmpty(List<AnnotationNode> annotations) {
        return annotations == null ? List.of() : annotations;
    }
}
