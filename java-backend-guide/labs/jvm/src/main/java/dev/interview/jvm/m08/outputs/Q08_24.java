package dev.interview.jvm.m08.outputs;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

// Q08.24 (Production scenario): a CSV exporter that finds the getters of any object by reflection. naiveRow repeats
// the lookup for every row; cachedRow looks the getters up once per class and keeps them in a ClassValue.
public final class Q08_24 {

    private static final AtomicInteger LOOKUPS = new AtomicInteger();

    private static final ClassValue<List<Method>> GETTERS = new ClassValue<>() {
        @Override
        protected List<Method> computeValue(Class<?> type) {
            return getters(type);
        }
    };

    private Q08_24() {}

    // Before: every row pays for getDeclaredMethods (a fresh array of fresh Method copies), the filter and the sort.
    public static String naiveRow(Object bean) {
        return row(bean, getters(bean.getClass()));
    }

    // After: the lookup runs once per class; each row only invokes the cached Method objects.
    public static String cachedRow(Object bean) {
        return row(bean, GETTERS.get(bean.getClass()));
    }

    public static int lookups() {
        return LOOKUPS.get();
    }

    private static List<Method> getters(Class<?> type) {
        LOOKUPS.incrementAndGet();
        // getDeclaredMethods returns the methods in no particular order, so the columns are sorted by name.
        return Arrays.stream(type.getDeclaredMethods())
                .filter(Q08_24::isGetter)
                .sorted(Comparator.comparing(Method::getName))
                .toList();
    }

    private static boolean isGetter(Method method) {
        return Modifier.isPublic(method.getModifiers())
                && method.getName().startsWith("get")
                && method.getParameterCount() == 0
                && method.getReturnType() != void.class;
    }

    private static String row(Object bean, List<Method> getters) {
        return getters.stream().map(getter -> read(getter, bean)).collect(Collectors.joining(","));
    }

    private static String read(Method getter, Object bean) {
        try {
            return String.valueOf(getter.invoke(bean));
        } catch (InvocationTargetException e) {
            // The wrapper's message is null: report the getter and keep the real exception as the cause.
            throw new IllegalStateException("getter " + getter.getName() + " failed", e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    public static final class Order {
        private final long id;
        private final String customer;
        private final long totalCents;

        public Order(long id, String customer, long totalCents) {
            this.id = id;
            this.customer = customer;
            this.totalCents = totalCents;
        }

        public long getId() {
            return id;
        }

        public String getCustomer() {
            return customer;
        }

        public long getTotalCents() {
            return totalCents;
        }

        public boolean isLarge() {
            return totalCents > 100_000;
        }
    }
}
