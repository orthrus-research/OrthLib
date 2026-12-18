package dev.orthlib.testkit.mixin;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;

/**
 * Gives one offline run its own copy of Mixin, MixinExtras and the engine, so their static state starts
 * empty and ends with the run. Mixin finds its services through this loader, and it is shown only the
 * engine's: a launcher's service on the same class path cannot be picked, and the engine's are never
 * registered where a real launcher would find them.
 */
final class IsolatedLoader extends ClassLoader {
    private static final String[] OWNED = {
        "org.spongepowered.", "com.llamalad7.mixinextras.", "dev.orthlib.testkit.mixin.engine."};
    private static final String SERVICES = "META-INF/services/";
    private static final String PROVIDERS = "META-INF/orthlib-mixinkit/services/";
    private static final Set<String> REPLACED = Set.of(
        "org.spongepowered.asm.service.IMixinService",
        "org.spongepowered.asm.service.IMixinServiceBootstrap",
        "org.spongepowered.asm.service.IGlobalPropertyService");

    IsolatedLoader(ClassLoader parent) {
        super("orthlib-mixinkit", parent);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (!owned(name)) return super.loadClass(name, resolve);
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                byte[] bytes;
                try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                    if (in == null) throw new ClassNotFoundException(name);
                    bytes = in.readAllBytes();
                } catch (IOException failure) {
                    throw new ClassNotFoundException(name, failure);
                }
                loaded = defineClass(name, bytes, 0, bytes.length);
            }
            if (resolve) resolveClass(loaded);
            return loaded;
        }
    }

    @Override
    public Enumeration<URL> getResources(String name) throws IOException {
        if (name.startsWith(SERVICES) && REPLACED.contains(name.substring(SERVICES.length()))) {
            URL own = getParent().getResource(PROVIDERS + name.substring(SERVICES.length()));
            return own == null ? Collections.emptyEnumeration() : Collections.enumeration(List.of(own));
        }
        return super.getResources(name);
    }

    private static boolean owned(String name) {
        for (String prefix : OWNED) {
            if (name.startsWith(prefix)) return true;
        }
        return false;
    }
}
