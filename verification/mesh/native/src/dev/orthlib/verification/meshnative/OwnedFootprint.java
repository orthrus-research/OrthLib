package dev.orthlib.verification.meshnative;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;

/** Reachable owned-object accounting; it does not infer physical GC reclamation. */
final class OwnedFootprint {
    record Result(long bytes, long primitiveArrayShallowBytes, int objects, Map<String, Integer> types,
                  Map<String, Integer> sharedExclusions) { }

    static Result of(List<?> roots, Set<Object> borrowed) throws ReflectiveOperationException {
        Set<Object> excluded = Collections.newSetFromMap(new IdentityHashMap<>());
        excluded.addAll(borrowed);
        excluded.add(DefaultVertexFormats.ITEM);
        excluded.addAll(DefaultVertexFormats.ITEM.getElements());
        excluded.add(List.of()); excluded.add(Map.of()); excluded.add(Optional.empty());
        // Java's one-element immutable collection shares this sentinel; it is not owned by a plan.
        Class<?> collections = Class.forName("java.util.ImmutableCollections");
        Field sentinel = collections.getDeclaredField("EMPTY");
        sentinel.setAccessible(true); excluded.add(sentinel.get(null));
        Field universe = EnumMap.class.getDeclaredField("keyUniverse");
        universe.setAccessible(true); excluded.add(universe.get(new EnumMap<EnumFacing, Object>(EnumFacing.class)));
        for (String name : List.of("EMPTY_ELEMENTDATA", "DEFAULTCAPACITY_EMPTY_ELEMENTDATA")) {
            Field emptyArray = ArrayList.class.getDeclaredField(name);
            emptyArray.setAccessible(true); excluded.add(emptyArray.get(null));
        }
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Object> pending = new ArrayDeque<>();
        for (Object root : roots) if (root != null) pending.add(root);
        TreeMap<String, Integer> types = new TreeMap<>();
        TreeMap<String, Integer> sharedExclusions = new TreeMap<>();
        Set<Object> excludedSeen = Collections.newSetFromMap(new IdentityHashMap<>());
        long bytes = 0, primitiveBytes = 0;
        while (!pending.isEmpty()) {
            Object value = pending.removeFirst();
            if (excluded.contains(value) || value instanceof Enum<?> || value instanceof Class<?>
                    || value instanceof Thread || value instanceof Module
                    || value instanceof Integer integer && value == Integer.valueOf(integer.intValue())) {
                if (excludedSeen.add(value)) sharedExclusions.merge(value.getClass().getName(), 1, Integer::sum);
                continue;
            }
            if (!seen.add(value)) continue;
            if (seen.size() > 1_000_000) throw new IllegalStateException("Footprint graph budget exceeded");
            long shallow = HeapAgent.shallowBytes(value);
            bytes = Math.addExact(bytes, shallow);
            types.merge(value.getClass().getName(), 1, Integer::sum);
            Class<?> type = value.getClass();
            if (type.isArray()) {
                Class<?> component = type.componentType();
                if (component.isPrimitive()) primitiveBytes = Math.addExact(primitiveBytes, shallow);
                else for (int index = 0; index < Array.getLength(value); index++) {
                    Object child = Array.get(value, index);
                    if (child != null) pending.add(child);
                }
            } else if (value instanceof String) {
                // Strings are shared detached caller input in source-graph accounting.
                // Count the String object, and its actual backing array without opening java.lang.
                // The oracle marks this source-only contribution incomplete below rather than guessing.
                throw new IllegalStateException("Pass material ID Strings as explicitly borrowed caller input");
            } else {
                for (Class<?> owner = type; owner != null; owner = owner.getSuperclass()) {
                    for (Field field : owner.getDeclaredFields()) {
                        if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                        field.setAccessible(true);
                        Object child = field.get(value);
                        if (child != null) pending.add(child);
                    }
                }
            }
        }
        return new Result(bytes, primitiveBytes, seen.size(), Map.copyOf(types), Map.copyOf(sharedExclusions));
    }
}
