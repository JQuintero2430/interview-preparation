package dev.interview.javalanguage.m07.outputs;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

// Module 07 Q07.17: class-path code (the unnamed module) plays a reflection-based framework against the module
// "catalog", which exports catalog.api, opens catalog.model and does neither for catalog.internal.
public final class Q07_17 {

    private Q07_17() {}

    public static void main(String[] args) {
        System.out.println(callMethod("catalog.api.Product", "name"));
        System.out.println(readField("catalog.api.Product", "priceCents"));
        System.out.println(callMethod("catalog.model.Draft", "title"));
        System.out.println(readField("catalog.model.Draft", "note"));
        System.out.println(callMethod("catalog.internal.PriceTable", "region"));
        System.out.println(readField("catalog.internal.PriceTable", "vat"));
    }

    // Plain reflection on a public method: needs the package exported (or opened) to the caller.
    static String callMethod(String className, String methodName) {
        String label = simpleName(className) + "." + methodName + "()";
        try {
            Class<?> type = Class.forName(className);
            Method method = type.getMethod(methodName);
            Object target = Modifier.isStatic(method.getModifiers())
                    ? null
                    : type.getConstructor().newInstance();
            return label + " -> " + method.invoke(target);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return label + " -> " + describe(e);
        }
    }

    // Deep reflection on a private field: needs the package opened to the caller.
    static String readField(String className, String fieldName) {
        String label = simpleName(className) + "." + fieldName;
        try {
            Class<?> type = Class.forName(className);
            Field field = type.getDeclaredField(fieldName);
            field.setAccessible(true);
            return label + " -> " + field.get(type.getConstructor().newInstance());
        } catch (ReflectiveOperationException | RuntimeException e) {
            return label + " -> " + describe(e);
        }
    }

    private static String simpleName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }

    // The message ends with the unnamed module's identity hash ("unnamed module @1b6d3586"), which changes per run.
    private static String describe(Exception e) {
        return e.getClass().getSimpleName() + ": " + e.getMessage().replaceAll(" @\\p{XDigit}+$", "");
    }
}
