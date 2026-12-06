package dev.interview.jvm.m08.ex3;

import java.lang.invoke.MethodHandle;
import java.util.List;

// The compiled form of one (source, target) pair: a factory of type ()Object and one step of type
// (Object,Object)void per copied component, each "read the component, then call the setter".
public record CopyPlan(MethodHandle factory, List<MethodHandle> steps, CopyReport report) {

    public CopyPlan {
        steps = List.copyOf(steps);
    }

    // invokeExact with the erased types the handles were adapted to; a handle propagates the target's exceptions
    // unchanged.
    Object apply(Object source) {
        try {
            Object target = (Object) factory.invokeExact();
            for (MethodHandle step : steps) {
                step.invokeExact(target, source);
            }
            return target;
        } catch (Throwable failure) {
            throw PropertyCopyException.propagate(failure);
        }
    }
}
