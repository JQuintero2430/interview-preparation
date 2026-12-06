package dev.interview.jvm.m08.ex3;

import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

// Matches record components to public setters, shared by both copiers. Every check that depends only on the two
// types happens here, so a bad pair fails before any object exists. It uses only public members (getMethods,
// getConstructor) and never calls setAccessible.
final class PropertyMatcher {

    private PropertyMatcher() {}

    static Matches match(Class<?> sourceType, Class<?> targetType) {
        initialize(targetType);
        Constructor<?> constructor = noArgConstructor(targetType);
        List<PropertyMatch> matched = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (RecordComponent component : sourceType.getRecordComponents()) {
            setterFor(component, targetType)
                    .ifPresentOrElse(
                            setter -> matched.add(new PropertyMatch(component, setter)),
                            () -> skipped.add(component.getName()));
        }
        List<String> copied = matched.stream().map(m -> m.component().getName()).toList();
        return new Matches(constructor, matched, new CopyReport(copied, skipped));
    }

    // Runs the target's static initializer now, while the plan is built, so a failing initializer surfaces here
    // and not inside the first copy. Looking up members and method handles does not initialize a class.
    private static void initialize(Class<?> targetType) {
        try {
            Class.forName(targetType.getName(), true, targetType.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Constructor<?> noArgConstructor(Class<?> targetType) {
        try {
            return targetType.getConstructor();
        } catch (NoSuchMethodException e) {
            throw new CopyPlanException(targetType.getSimpleName() + " has no public no-arg constructor");
        }
    }

    // An absent public setter is not an error (the component is skipped); an unusable one is.
    private static Optional<Method> setterFor(RecordComponent component, Class<?> targetType) {
        String name = "set" + Character.toUpperCase(component.getName().charAt(0))
                + component.getName().substring(1);
        List<Method> candidates = Arrays.stream(targetType.getMethods())
                .filter(m -> m.getName().equals(name) && isInstanceSetter(m))
                .toList();
        if (candidates.size() > 1) {
            throw new CopyPlanException("cannot copy %s: %s.%s is overloaded"
                    .formatted(describe(component), targetType.getSimpleName(), name));
        }
        return candidates.stream().findFirst().map(setter -> requireCompatible(component, setter));
    }

    private static boolean isInstanceSetter(Method method) {
        return method.getParameterCount() == 1 && !Modifier.isStatic(method.getModifiers());
    }

    private static Method requireCompatible(RecordComponent component, Method setter) {
        Class<?> parameter = setter.getParameterTypes()[0];
        if (!accepts(parameter, component.getType())) {
            throw new CopyPlanException("cannot copy %s (%s) into %s.%s(%s)"
                    .formatted(
                            describe(component),
                            component.getType().getName(),
                            setter.getDeclaringClass().getSimpleName(),
                            setter.getName(),
                            parameter.getName()));
        }
        return setter;
    }

    // The same type, or a reference parameter that accepts the value once boxed (int into Integer, Number or
    // Object). A reference into a primitive is refused: a null component could not be unboxed.
    private static boolean accepts(Class<?> parameter, Class<?> value) {
        Class<?> boxed = MethodType.methodType(value).wrap().returnType();
        return parameter == value || (!parameter.isPrimitive() && parameter.isAssignableFrom(boxed));
    }

    private static String describe(RecordComponent component) {
        return component.getDeclaringRecord().getSimpleName() + "." + component.getName();
    }
}
