package dev.interview.jvm.m10.ex1;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

// The three structural rules of Exercise 10.1, read by reflection from a benchmark class (Strategy as an enum: each
// rule inspects the class and names what it found wrong; an empty list means the rule holds). They check what a
// reviewer checks before reading any score; they cannot tell whether the numbers are right.
enum BenchmarkRule {

    // Criterion 1: a result that nobody uses lets the JIT remove the work.
    RESULTS_ARE_CONSUMED {
        @Override
        List<String> violations(Class<?> benchmark) {
            return benchmarkMethods(benchmark)
                    .filter(method -> method.getReturnType() == void.class && !takesBlackhole(method))
                    .map(method -> method.getName() + " returns void and takes no Blackhole")
                    .toList();
        }
    },

    // Criterion 2: inputs the JIT can see as constants let it fold the computation.
    INPUTS_COME_FROM_STATE {
        @Override
        List<String> violations(Class<?> benchmark) {
            Set<Class<?>> states = stateClasses(benchmark);
            List<String> found = new ArrayList<>();
            if (states.isEmpty()) {
                found.add("no @State class holds the inputs");
            }
            if (states.stream().flatMap(BenchmarkRule::fields).noneMatch(BenchmarkRule::isMutableParam)) {
                found.add("no non-final @Param field sets the input size");
            }
            if (states.stream().flatMap(BenchmarkRule::methods).noneMatch(m -> m.isAnnotationPresent(Setup.class))) {
                found.add("no @Setup method builds the inputs");
            }
            Stream.concat(Stream.of(benchmark), states.stream())
                    .distinct()
                    .flatMap(BenchmarkRule::fields)
                    .filter(field -> isInput(field.getType()) && isFinalOrStatic(field))
                    .forEach(field -> found.add(field.getName() + " is a static or final input field"));
            return found;
        }
    },

    // Criterion 3: the run shape is a decision written down, not JMH's defaults or a command line's.
    RUN_SHAPE_IS_DECLARED {
        @Override
        List<String> violations(Class<?> benchmark) {
            List<String> found = new ArrayList<>();
            Fork fork = benchmark.getAnnotation(Fork.class);
            Warmup warmup = benchmark.getAnnotation(Warmup.class);
            Measurement measurement = benchmark.getAnnotation(Measurement.class);
            if (fork == null || fork.value() < 1) {
                found.add("no @Fork with at least one fork");
            }
            if (warmup == null || warmup.iterations() < 1) {
                found.add("no @Warmup with explicit iterations");
            }
            if (measurement == null || measurement.iterations() < 1) {
                found.add("no @Measurement with explicit iterations");
            }
            return found;
        }
    };

    abstract List<String> violations(Class<?> benchmark);

    // The benchmark class itself when it is annotated @State, and every @State type a @Benchmark method receives.
    private static Set<Class<?>> stateClasses(Class<?> benchmark) {
        Set<Class<?>> states = new LinkedHashSet<>();
        Stream.concat(
                        Stream.of(benchmark),
                        benchmarkMethods(benchmark).flatMap(m -> Arrays.stream(m.getParameterTypes())))
                .filter(type -> type.isAnnotationPresent(State.class))
                .forEach(states::add);
        return states;
    }

    private static Stream<Method> benchmarkMethods(Class<?> benchmark) {
        return methods(benchmark).filter(method -> method.isAnnotationPresent(Benchmark.class));
    }

    private static Stream<Method> methods(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods()).filter(method -> !method.isSynthetic());
    }

    // Synthetic fields (a coverage agent's, for example) are not the author's inputs.
    private static Stream<Field> fields(Class<?> type) {
        return Arrays.stream(type.getDeclaredFields()).filter(field -> !field.isSynthetic());
    }

    private static boolean takesBlackhole(Method method) {
        return Arrays.asList(method.getParameterTypes()).contains(Blackhole.class);
    }

    private static boolean isMutableParam(Field field) {
        return field.isAnnotationPresent(Param.class) && !Modifier.isFinal(field.getModifiers());
    }

    private static boolean isInput(Class<?> type) {
        return type.isArray() || Collection.class.isAssignableFrom(type) || Map.class.isAssignableFrom(type);
    }

    private static boolean isFinalOrStatic(Field field) {
        int modifiers = field.getModifiers();
        return Modifier.isFinal(modifiers) || Modifier.isStatic(modifiers);
    }
}
