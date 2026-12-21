package dev.interview.concurrency.m11.ex4;

import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

// The two context holders of Exercise 11.4 behind one shape, so that the tests of criteria 1 to 3 and 5 run against
// both: RequestContext (ThreadLocal, the solution) and ScopedRequestContext (ScopedValue, the alternative).
record Implementation(
        String name,
        Binder binder,
        BiConsumer<RequestContext, Runnable> runner,
        Supplier<Optional<RequestContext>> current,
        UnaryOperator<Runnable> taskDecorator) {

    // A generic method, so it can be implemented by a method reference (RequestContext::callWith) but not a lambda.
    @FunctionalInterface
    interface Binder {
        <T> T callWith(RequestContext context, Callable<T> action) throws Exception;
    }

    static Stream<Implementation> both() {
        return Stream.of(
                new Implementation(
                        "ThreadLocal",
                        RequestContext::callWith,
                        RequestContext::runWith,
                        RequestContext::current,
                        RequestContext::wrap),
                new Implementation(
                        "ScopedValue",
                        ScopedRequestContext::callWith,
                        ScopedRequestContext::runWith,
                        ScopedRequestContext::current,
                        ScopedRequestContext::wrap));
    }

    <T> T callWith(RequestContext context, Callable<T> action) throws Exception {
        return binder.callWith(context, action);
    }

    void runWith(RequestContext context, Runnable action) {
        runner.accept(context, action);
    }

    ContextualExecutor over(ExecutorService delegate) {
        return new ContextualExecutor(delegate, taskDecorator);
    }

    @Override
    public String toString() {
        return name;
    }
}
