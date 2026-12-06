package dev.interview.jvm.m08.ex3;

import java.lang.reflect.InvocationTargetException;

// The first version: everything through core reflection, on every call. It matches the types again for each
// copy (each lookup returns fresh Method copies), calls each accessor and setter with Method.invoke (an Object[]
// of boxed arguments, an access check per call) and unwraps InvocationTargetException.
public final class ReflectiveCopier implements PropertyCopier {

    @Override
    public <T> CopyResult<T> copy(Record source, Class<T> targetType) {
        Matches matches = PropertyMatcher.match(source.getClass(), targetType);
        T target = targetType.cast(call(() -> matches.constructor().newInstance()));
        for (PropertyMatch match : matches.matched()) {
            Object value = call(() -> match.component().getAccessor().invoke(source));
            call(() -> match.setter().invoke(target, value));
        }
        return new CopyResult<>(target, matches.report());
    }

    // The target's own exception is the cause of InvocationTargetException; the caller gets it as it was thrown.
    private static Object call(ReflectiveCall call) {
        try {
            return call.run();
        } catch (InvocationTargetException e) {
            throw PropertyCopyException.propagate(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw PropertyCopyException.propagate(e);
        }
    }

    @FunctionalInterface
    private interface ReflectiveCall {
        Object run() throws ReflectiveOperationException;
    }
}
