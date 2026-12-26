package dev.interview.concurrency.m12.outputs;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Q12.21: a memoized Fibonacci whose computeIfAbsent loader calls the same cache. Each nested call updates the map
// from inside the outer call's mapping function, which the Javadoc forbids. What happens is deterministic for one
// thread but depends on where the keys land: ConcurrentHashMap detects the recursion only when a nested call (or a
// resize) meets the bin the outer call holds, and HashMap detects the change after the function returns.
public final class Q12_21 {

    private Q12_21() {}

    public static void main(String[] args) {
        System.out.println("ConcurrentHashMap fib(13): " + run(new Memo(new ConcurrentHashMap<>()), 13));
        System.out.println("ConcurrentHashMap fib(14): " + run(new Memo(new ConcurrentHashMap<>()), 14));
        System.out.println("ConcurrentHashMap fib(20): " + run(new Memo(new ConcurrentHashMap<>()), 20));
        System.out.println("HashMap fib(20): " + run(new Memo(new HashMap<>()), 20));
        System.out.println("loaded outside the map fib(20): " + run(new OutsideMemo(new ConcurrentHashMap<>()), 20));
    }

    private static String run(Fibonacci fibonacci, int n) {
        try {
            return fibonacci.fib(n) + ", cached " + fibonacci.cached();
        } catch (RuntimeException e) {
            return e + ", cached " + fibonacci.cached();
        }
    }

    interface Fibonacci {
        long fib(int n);

        int cached();
    }

    // The loader of key n calls fib(n - 1) and fib(n - 2), which call computeIfAbsent on the same map.
    static final class Memo implements Fibonacci {

        private final Map<Integer, Long> cache;

        Memo(Map<Integer, Long> cache) {
            this.cache = cache;
        }

        @Override
        public long fib(int n) {
            if (n < 2) {
                return n;
            }
            return cache.computeIfAbsent(n, k -> fib(k - 1) + fib(k - 2));
        }

        @Override
        public int cached() {
            return cache.size();
        }
    }

    // The fix: compute outside any map call, then store with putIfAbsent. Two threads may both compute a value, but
    // the map is never modified from inside one of its own functions.
    static final class OutsideMemo implements Fibonacci {

        private final ConcurrentHashMap<Integer, Long> cache;

        OutsideMemo(ConcurrentHashMap<Integer, Long> cache) {
            this.cache = cache;
        }

        @Override
        public long fib(int n) {
            if (n < 2) {
                return n;
            }
            Long known = cache.get(n);
            if (known != null) {
                return known;
            }
            long value = fib(n - 1) + fib(n - 2);
            Long raced = cache.putIfAbsent(n, value);
            return raced != null ? raced : value;
        }

        @Override
        public int cached() {
            return cache.size();
        }
    }
}
