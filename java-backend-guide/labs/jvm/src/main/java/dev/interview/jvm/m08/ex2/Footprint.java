package dev.interview.jvm.m08.ex2;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import java.util.stream.Stream;

// The memory an object graph costs: the root's shallow size, and its retained size, the sum of every object
// reachable from the root that is not shared with the rest of the program. Each object counts once, however many
// references lead to it. The walk stops at Class objects and at whatever `shared` accepts (interned strings,
// cached boxes), because dropping the entry would not free them. Sizes come from the `sizer` strategy, in practice
// Instrumentation.getObjectSize; reading JDK classes' private fields needs --add-opens for their packages.
public record Footprint(long shallowBytes, long retainedBytes, List<Part> parts) {

    // One object of the graph: its class, its array length (-1 for a non-array) and its shallow size.
    public record Part(Class<?> type, int arrayLength, long bytes) {}

    public static Footprint of(Object root, Predicate<Object> shared, ToLongFunction<Object> sizer) {
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Object> pending = new ArrayDeque<>(List.of(root));
        List<Part> parts = new ArrayList<>();
        while (!pending.isEmpty()) {
            Object current = pending.pop();
            if (seen.add(current) && !(current instanceof Class<?>) && !shared.test(current)) {
                parts.add(new Part(current.getClass(), arrayLength(current), sizer.applyAsLong(current)));
                referents(current).forEach(pending::push);
            }
        }
        long retained = parts.stream().mapToLong(Part::bytes).sum();
        return new Footprint(parts.getFirst().bytes(), retained, List.copyOf(parts));
    }

    private static int arrayLength(Object object) {
        return object.getClass().isArray() ? Array.getLength(object) : -1;
    }

    private static Stream<Object> referents(Object object) {
        Class<?> type = object.getClass();
        if (type.isArray()) {
            return type.getComponentType().isPrimitive() ? Stream.empty() : elements((Object[]) object);
        }
        return referenceFields(type).map(field -> read(field, object)).filter(value -> value != null);
    }

    private static Stream<Object> elements(Object[] array) {
        return Stream.of(array).filter(element -> element != null);
    }

    // Instance fields of reference type, declared by the class or any superclass.
    static Stream<Field> referenceFields(Class<?> type) {
        return instanceFields(type).filter(field -> !field.getType().isPrimitive());
    }

    static Stream<Field> instanceFields(Class<?> type) {
        return Stream.<Class<?>>iterate(type, current -> current != null, Class::getSuperclass)
                .flatMap(current -> Stream.of(current.getDeclaredFields()))
                .filter(field -> !Modifier.isStatic(field.getModifiers()));
    }

    private static Object read(Field field, Object owner) {
        try {
            field.setAccessible(true);
            return field.get(owner);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("cannot read " + field, e);
        }
    }
}
