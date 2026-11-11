package dev.orthlib.testkit.mixin;

import java.lang.reflect.InvocationTargetException;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Applies Mixin configurations to their target classes with no game running, on the Mixin and MixinExtras
 * builds the pinned Cleanroom release supplies. The targets are read as bytes from the given class path and
 * never loaded, so this needs no launcher, no natives and no display.
 *
 * <p>It answers whether each injector still finds its target. It does not run the handlers, so it says
 * nothing about what they do.
 */
public final class MixinApplicator {
    private static final Object LOCK = new Object();
    private static final String DISABLE_REFMAP = "mixin.env.disableRefMap";

    private MixinApplicator() {}

    /** Which names the classes on the class path use. */
    public enum Names {
        /** Development names: injector references match as written, so no refmap is consulted. */
        DEVELOPMENT,
        /** Production names: injector references are found through each configuration's refmap. */
        PRODUCTION
    }

    public enum Side { CLIENT, SERVER }

    /**
     * @param classPath jars and directories holding the Mixins, their configurations and refmaps, the target
     *     classes and every class the targets extend or implement
     * @param configurations configuration resource names, in registration order
     */
    public record Request(List<Path> classPath, List<String> configurations, Names names, Side side) {
        public Request {
            classPath = List.copyOf(classPath);
            configurations = List.copyOf(configurations);
            Objects.requireNonNull(names);
            Objects.requireNonNull(side);
            if (configurations.isEmpty()) throw new IllegalArgumentException("No Mixin configuration given");
            for (Path entry : classPath) {
                if (!Files.exists(entry)) throw new IllegalArgumentException("Class path entry does not exist: " + entry);
            }
        }
    }

    /** One application. Runs are serialized, because Mixin reads the refmap choice from a system property. */
    public static MixinReport apply(Request request) {
        URL[] urls = new URL[request.classPath().size()];
        for (int i = 0; i < urls.length; i++) {
            try {
                urls[i] = request.classPath().get(i).toUri().toURL();
            } catch (MalformedURLException failure) {
                throw new IllegalArgumentException("Unusable class path entry: " + request.classPath().get(i), failure);
            }
        }
        synchronized (LOCK) {
            String before = System.getProperty(DISABLE_REFMAP);
            Thread thread = Thread.currentThread();
            ClassLoader context = thread.getContextClassLoader();
            IsolatedLoader loader = new IsolatedLoader(MixinApplicator.class.getClassLoader());
            try {
                System.setProperty(DISABLE_REFMAP, Boolean.toString(request.names() == Names.DEVELOPMENT));
                thread.setContextClassLoader(loader);
                Class<?> engine = Class.forName("dev.orthlib.testkit.mixin.engine.OfflineEngine", true, loader);
                @SuppressWarnings("unchecked")
                List<String> lines = (List<String>) engine.getMethod("run", String[].class, URL[].class, String.class)
                    .invoke(null, request.configurations().toArray(String[]::new), urls, request.side().name());
                return MixinReport.parse(lines);
            } catch (InvocationTargetException failure) {
                Throwable cause = failure.getCause();
                if (cause instanceof RuntimeException runtime) throw runtime;
                if (cause instanceof Error error) throw error;
                throw new IllegalStateException("Offline Mixin application failed", cause);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("The offline Mixin engine is not on the class path", failure);
            } finally {
                thread.setContextClassLoader(context);
                if (before == null) System.clearProperty(DISABLE_REFMAP);
                else System.setProperty(DISABLE_REFMAP, before);
            }
        }
    }
}
