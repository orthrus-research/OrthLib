package dev.orthlib.testkit.mixin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/**
 * Renames the fields and methods of development-named jars to their production names, with the mapping a
 * build uses for its own artifact. A production-named application needs the game's classes under the names
 * the shipped Mixins' refmaps point at, and the loader publishes only development-named ones.
 *
 * <p>The mapping is TSRG: a class line, then tab-indented {@code name renamed} fields and
 * {@code name descriptor renamed} methods. Class names are not renamed. A member is looked up on its owner
 * and then on the owner's supertypes among the given jars, so the jars must form one hierarchy.
 */
public final class MemberRenamer {
    private MemberRenamer() {}

    /** @return the renamed jars, in input order, named {@code <input>-renamed.jar} inside {@code outputDirectory} */
    public static List<Path> rename(Path mapping, Path outputDirectory, List<Path> jars) throws IOException {
        Map<String, Map<String, String>> fields = new HashMap<>();
        Map<String, Map<String, String>> methods = new HashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(mapping, StandardCharsets.UTF_8)) {
            String owner = null;
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (line.isBlank()) continue;
                if (!Character.isWhitespace(line.charAt(0))) {
                    owner = line.split("\\s+")[0];
                    continue;
                }
                if (owner == null) throw new IOException("Member before any class in " + mapping);
                String[] parts = line.trim().split("\\s+");
                if (parts.length == 2) fields.computeIfAbsent(owner, key -> new HashMap<>()).put(parts[0], parts[1]);
                else if (parts.length == 3) methods.computeIfAbsent(owner, key -> new HashMap<>()).put(parts[0] + parts[1], parts[2]);
            }
        }
        Map<String, String[]> supertypes = new HashMap<>();
        for (Path jar : jars) {
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                for (Enumeration<? extends ZipEntry> entries = zip.entries(); entries.hasMoreElements();) {
                    ZipEntry entry = entries.nextElement();
                    if (!entry.getName().endsWith(".class")) continue;
                    try (InputStream in = zip.getInputStream(entry)) {
                        ClassReader reader = new ClassReader(in);
                        String[] interfaces = reader.getInterfaces();
                        String[] all = new String[interfaces.length + 1];
                        all[0] = reader.getSuperName();
                        System.arraycopy(interfaces, 0, all, 1, interfaces.length);
                        supertypes.put(reader.getClassName(), all);
                    }
                }
            }
        }
        Remapper remapper = new Remapper(Opcodes.ASM9) {
            @Override public String mapFieldName(String owner, String name, String descriptor) {
                String renamed = find(fields, supertypes, owner, name);
                return renamed != null ? renamed : name;
            }
            @Override public String mapMethodName(String owner, String name, String descriptor) {
                String renamed = find(methods, supertypes, owner, name + descriptor);
                return renamed != null ? renamed : name;
            }
        };
        Files.createDirectories(outputDirectory);
        List<Path> outputs = new ArrayList<>();
        for (Path jar : jars) {
            String name = jar.getFileName().toString();
            Path output = outputDirectory.resolve((name.endsWith(".jar") ? name.substring(0, name.length() - 4) : name) + "-renamed.jar");
            try (ZipFile zip = new ZipFile(jar.toFile());
                 OutputStream file = Files.newOutputStream(output);
                 ZipOutputStream out = new ZipOutputStream(file)) {
                for (Enumeration<? extends ZipEntry> entries = zip.entries(); entries.hasMoreElements();) {
                    ZipEntry entry = entries.nextElement();
                    // Signatures and manifests describe the original bytes.
                    if (entry.isDirectory() || entry.getName().startsWith("META-INF/")) continue;
                    byte[] data;
                    try (InputStream in = zip.getInputStream(entry)) {
                        data = in.readAllBytes();
                    }
                    if (entry.getName().endsWith(".class")) {
                        ClassWriter writer = new ClassWriter(0);
                        new ClassReader(data).accept(new ClassRemapper(writer, remapper), 0);
                        data = writer.toByteArray();
                    }
                    out.putNextEntry(new ZipEntry(entry.getName()));
                    out.write(data);
                    out.closeEntry();
                }
            }
            outputs.add(output);
        }
        return outputs;
    }

    private static String find(Map<String, Map<String, String>> table, Map<String, String[]> supertypes, String owner, String key) {
        if (owner == null) return null;
        Map<String, String> members = table.get(owner);
        if (members != null) {
            String renamed = members.get(key);
            if (renamed != null) return renamed;
        }
        String[] parents = supertypes.get(owner);
        if (parents == null) return null;
        for (String parent : parents) {
            String renamed = find(table, supertypes, parent, key);
            if (renamed != null) return renamed;
        }
        return null;
    }
}
