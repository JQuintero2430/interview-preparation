package dev.interview.jvm.m08.ex3;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// The second version: the lookups, the access checks and the type adaptation happen once per (source, target)
// pair, when the plan is built; a copy is then a few invokeExact calls. Plans are cached in ClassValues, which
// store each value with the Class object it belongs to, so the cache does not keep a plugin's classes alive.
public final class HandleCopier implements PropertyCopier {

    // Minimal trust: only public members of public classes in exported packages, the same rule as for any caller.
    private static final MethodHandles.Lookup LOOKUP = MethodHandles.publicLookup();
    private static final MethodType FACTORY = MethodType.methodType(Object.class);
    private static final MethodType STEP = MethodType.methodType(void.class, Object.class, Object.class);

    // Outer key: the target type; inner key: the source type.
    private final ClassValue<ClassValue<CopyPlan>> plans = new ClassValue<>() {
        @Override
        protected ClassValue<CopyPlan> computeValue(Class<?> targetType) {
            return new ClassValue<>() {
                @Override
                protected CopyPlan computeValue(Class<?> sourceType) {
                    return build(sourceType, targetType);
                }
            };
        }
    };

    @Override
    public <T> CopyResult<T> copy(Record source, Class<T> targetType) {
        CopyPlan plan = plan(source.getClass(), targetType);
        return new CopyResult<>(targetType.cast(plan.apply(source)), plan.report());
    }

    public CopyPlan plan(Class<? extends Record> sourceType, Class<?> targetType) {
        return plans.get(targetType).get(sourceType);
    }

    private static CopyPlan build(Class<?> sourceType, Class<?> targetType) {
        Matches matches = PropertyMatcher.match(sourceType, targetType);
        try {
            MethodHandle factory =
                    LOOKUP.unreflectConstructor(matches.constructor()).asType(FACTORY);
            var steps = matches.matched().stream().map(HandleCopier::step).toList();
            return new CopyPlan(factory, steps, matches.report());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    // accessor (S)C, adapted to (S)P, feeds argument 1 of the setter (T,P)R; the result is erased to
    // (Object,Object)void, which casts the two references and drops any return value.
    private static MethodHandle step(PropertyMatch match) {
        try {
            MethodHandle accessor = LOOKUP.unreflect(match.component().getAccessor());
            MethodHandle setter = LOOKUP.unreflect(match.setter());
            Class<?> parameter = match.setter().getParameterTypes()[0];
            MethodHandle read = accessor.asType(accessor.type().changeReturnType(parameter));
            return MethodHandles.filterArguments(setter, 1, read).asType(STEP);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}
