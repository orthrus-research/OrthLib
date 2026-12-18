package dev.orthlib.client.mesh;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.util.ResourceLocation;

/**
 * A resource manager over the game's own client jar, the one the build's Cleanroom Gradle plugin keeps in Gradle's
 * cache (named by {@code orthlib.gameClientJar}), with an optional pack of replaced files on top. No game file is
 * copied into the repository.
 */
final class GameResources implements IResourceManager {
    private static final Map<String, byte[]> JAR = new HashMap<>();
    private final Map<ResourceLocation, String> pack;

    GameResources(Map<ResourceLocation, String> pack) { this.pack = Map.copyOf(pack); }

    GameResources() { this(Map.of()); }

    /** The bytes of one file of the game's client jar, such as {@code assets/minecraft/models/block/block.json}. */
    static synchronized byte[] jarFile(String name) throws IOException {
        byte[] known = JAR.get(name);
        if (known != null) return known;
        String property = System.getProperty("orthlib.gameClientJar", "");
        Path jar = Path.of(property);
        if (property.isEmpty() || !Files.isRegularFile(jar)) {
            throw new IllegalStateException("The game's client jar is not at orthlib.gameClientJar: '" + property + "'");
        }
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(name);
            if (entry == null) throw new FileNotFoundException(name);
            try (InputStream in = zip.getInputStream(entry)) { known = in.readAllBytes(); }
        }
        JAR.put(name, known);
        return known;
    }

    /** The text of a file as this manager serves it. */
    String text(ResourceLocation location) throws IOException {
        String replaced = pack.get(location);
        if (replaced != null) return replaced;
        return new String(jarFile("assets/" + location.getNamespace() + "/" + location.getPath()), StandardCharsets.UTF_8);
    }

    @Override public Set<String> getResourceDomains() { return Set.of("minecraft"); }

    @Override public IResource getResource(ResourceLocation location) throws IOException {
        byte[] bytes = text(location).getBytes(StandardCharsets.UTF_8);
        return new IResource() {
            @Override public ResourceLocation getResourceLocation() { return location; }
            @Override public InputStream getInputStream() { return new ByteArrayInputStream(bytes); }
            @Override public boolean hasMetadata() { return false; }
            @Override public <T extends IMetadataSection> T getMetadata(String section) { return null; }
            @Override public String getResourcePackName() { return "probe"; }
            @Override public void close() { }
        };
    }

    @Override public List<IResource> getAllResources(ResourceLocation location) throws IOException {
        return List.of(getResource(location));
    }
}
