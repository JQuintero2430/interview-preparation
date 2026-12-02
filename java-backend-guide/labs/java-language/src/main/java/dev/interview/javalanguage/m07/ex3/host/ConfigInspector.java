package dev.interview.javalanguage.m07.ex3.host;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.Map;

// Reads an object's private instance fields, the way a framework does. setAccessible succeeds only if the
// object's package is open to the module this class is in: the same code works in app.host and fails elsewhere.
public final class ConfigInspector {

    private ConfigInspector() {}

    public static Map<String, Object> privateFields(Object target) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Field field : target.getClass().getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true); // InaccessibleObjectException if the package is not open to us
                values.put(field.getName(), read(field, target));
            }
        }
        return values;
    }

    private static Object read(Field field, Object target) {
        try {
            return field.get(target);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("accessible field could not be read: " + field, e);
        }
    }
}
