package dev.orthlib.testkit.mixin.engine;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.launch.platform.container.ContainerHandleVirtual;
import org.spongepowered.asm.launch.platform.container.IContainerHandle;
import org.spongepowered.asm.logging.ILogger;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.IMixinTransformerFactory;
import org.spongepowered.asm.service.IAdviceProvider;
import org.spongepowered.asm.service.IClassBytecodeProvider;
import org.spongepowered.asm.service.IClassProvider;
import org.spongepowered.asm.service.IClassTracker;
import org.spongepowered.asm.service.IFeatureValidator;
import org.spongepowered.asm.service.IMixinAuditTrail;
import org.spongepowered.asm.service.ITransformer;
import org.spongepowered.asm.service.ITransformerProvider;
import org.spongepowered.asm.service.MixinServiceAbstract;
import org.spongepowered.asm.service.clean.ICleanMixinService;

/**
 * A Mixin service with no game behind it. Class bytes come from the run's class path, read as resources and
 * never loaded; the classes Mixin asks to load (configuration plugins) come from a loader over the same path.
 */
public final class OfflineMixinService extends MixinServiceAbstract
        implements ICleanMixinService, IClassProvider, IClassBytecodeProvider, ITransformerProvider, IClassTracker {

    /** The container name Mixin puts into merged handler names; reports strip it again. */
    static final String CONTAINER = "offline";

    static volatile OfflineMixinService instance;
    static volatile URLClassLoader bytes;
    static volatile URLClassLoader plugins;
    static volatile String side = "CLIENT";
    static final List<String> DIAGNOSTICS = Collections.synchronizedList(new ArrayList<>());

    public OfflineMixinService() {
        instance = this;
    }

    IMixinTransformer createTransformer() {
        return getInternal(IMixinTransformerFactory.class).createTransformer();
    }

    static byte[] classBytes(String name) throws IOException {
        String path = name.replace('.', '/') + ".class";
        InputStream in = bytes.getResourceAsStream(path);
        if (in == null) in = Object.class.getResourceAsStream("/" + path);
        if (in == null) return null;
        try (InputStream stream = in) {
            return stream.readAllBytes();
        }
    }

    @Override protected ILogger createLogger(String name) { return new CollectingLogger(name, DIAGNOSTICS); }

    @Override public String getName() { return "OrthLib mixinkit"; }
    @Override public boolean isValid() { return true; }
    @Override public MixinEnvironment.Phase getInitialPhase() { return MixinEnvironment.Phase.DEFAULT; }
    @Override public IClassProvider getClassProvider() { return this; }
    @Override public IClassBytecodeProvider getBytecodeProvider() { return this; }
    @Override public ITransformerProvider getTransformerProvider() { return this; }
    @Override public IClassTracker getClassTracker() { return this; }
    @Override public IMixinAuditTrail getAuditTrail() { return null; }
    @Override public IFeatureValidator getFeatureValidator() { return IFeatureValidator.ALLOW_ALL; }
    @Override public IAdviceProvider getAdviceProvider() { return IAdviceProvider.GENERIC; }
    @Override public Collection<String> getPlatformAgents() { return Collections.emptyList(); }
    @Override public IContainerHandle getPrimaryContainer() { return new ContainerHandleVirtual(CONTAINER); }
    @Override public InputStream getResourceAsStream(String name) { return bytes.getResourceAsStream(name); }
    @Override public String getSideName() { return side; }

    // ICleanMixinService
    @Override public URL getResource(String name) { return bytes.getResource(name); }
    @Override public String getSourceId(URI uri) { return CONTAINER; }
    @Override public void acceptPhaseTransitioner(Consumer<MixinEnvironment.Phase> transitioner) { }

    // IClassProvider
    @SuppressWarnings("deprecation") // the interface still declares it
    @Override public URL[] getClassPath() { return bytes.getURLs(); }
    @Override public Class<?> findClass(String name) throws ClassNotFoundException { return Class.forName(name, true, plugins); }
    @Override public Class<?> findClass(String name, boolean initialize) throws ClassNotFoundException {
        return Class.forName(name, initialize, plugins);
    }
    @Override public Class<?> findAgentClass(String name, boolean initialize) throws ClassNotFoundException {
        return Class.forName(name, initialize, OfflineMixinService.class.getClassLoader());
    }

    // IClassBytecodeProvider
    @Override public ClassNode getClassNode(String name) throws ClassNotFoundException, IOException {
        return getClassNode(name, true, 0);
    }
    @Override public ClassNode getClassNode(String name, boolean runTransformers) throws ClassNotFoundException, IOException {
        return getClassNode(name, runTransformers, 0);
    }
    @Override public ClassNode getClassNode(String name, boolean runTransformers, int flags)
            throws ClassNotFoundException, IOException {
        byte[] data = classBytes(name);
        if (data == null) throw new ClassNotFoundException(name);
        ClassNode node = new ClassNode();
        new ClassReader(data).accept(node, flags);
        return node;
    }

    // ITransformerProvider
    @Override public Collection<ITransformer> getTransformers() { return Collections.emptyList(); }
    @Override public Collection<ITransformer> getDelegatedTransformers() { return Collections.emptyList(); }
    @Override public void addTransformerExclusion(String name) { }

    // IClassTracker
    @Override public void registerInvalidClass(String name) { }
    @Override public boolean isClassLoaded(String name) { return false; }
    @Override public String getClassRestrictions(String name) { return ""; }
}
