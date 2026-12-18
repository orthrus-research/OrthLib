package dev.orthlib.testkit.mixin.engine;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.spongepowered.asm.service.IGlobalPropertyService;
import org.spongepowered.asm.service.IPropertyKey;

/** Mixin's global properties for one offline run: a map owned by the run's class loader, not a launcher. */
public final class OfflineProperties implements IGlobalPropertyService {
    private record Key(String name) implements IPropertyKey {}

    private final Map<String, Object> values = new ConcurrentHashMap<>();

    @Override public IPropertyKey resolveKey(String name) { return new Key(name); }

    @SuppressWarnings("unchecked")
    @Override public <T> T getProperty(IPropertyKey key) { return (T) values.get(((Key) key).name()); }

    @Override public void setProperty(IPropertyKey key, Object value) {
        if (value == null) values.remove(((Key) key).name());
        else values.put(((Key) key).name(), value);
    }

    @SuppressWarnings("unchecked")
    @Override public <T> T getProperty(IPropertyKey key, T fallback) {
        Object value = values.get(((Key) key).name());
        return value == null ? fallback : (T) value;
    }

    @Override public String getPropertyString(IPropertyKey key, String fallback) {
        Object value = values.get(((Key) key).name());
        return value == null ? fallback : value.toString();
    }
}
