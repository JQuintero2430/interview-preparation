package shop.mapper;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;

public final class FieldMapper {

    private FieldMapper() {}

    // Deep reflection: setAccessible on private fields works only if the object's package is open to this module.
    public static Map<String, Object> toMap(Object object) throws IllegalAccessException {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Field field : object.getClass().getDeclaredFields()) {
            field.setAccessible(true);
            values.put(field.getName(), field.get(object));
        }
        return values;
    }
}
