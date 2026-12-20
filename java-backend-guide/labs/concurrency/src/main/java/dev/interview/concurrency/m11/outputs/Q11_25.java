package dev.interview.concurrency.m11.outputs;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

// Q11.25: a lazily created, application-wide exchange-rate table, three times. BrokenRateTable is double-checked
// locking as old articles wrote it (BROKEN on purpose): a plain static field, read twice outside the lock. The lock
// still makes the constructor run once, so a test that counts constructions passes; what is wrong is that a thread
// on the unlocked fast path has no happens-before edge to the constructor's writes (JLS §17.4.5). VolatileRateTable
// fixes it with volatile and one read into a local; HolderRateTable lets class initialization do the work (Q08.12).
public final class Q11_25 {

    private static final Map<String, Long> RATES = Map.of("EUR", 108L, "GBP", 127L, "JPY", 1L);

    private Q11_25() {}

    public static final class BrokenRateTable {

        static final AtomicInteger CONSTRUCTIONS = new AtomicInteger();
        private static BrokenRateTable instance; // BUG: missing volatile

        private Map<String, Long> centsPerUnit; // plain field: a racing reader may see null

        private BrokenRateTable() {
            centsPerUnit = RATES;
            CONSTRUCTIONS.incrementAndGet();
        }

        public static BrokenRateTable getInstance() {
            if (instance == null) { // racy read 1, outside the lock
                synchronized (BrokenRateTable.class) {
                    if (instance == null) {
                        instance = new BrokenRateTable();
                    }
                }
            }
            return instance; // racy read 2: may see a different write than read 1
        }

        public long centsPer(String currency) {
            return centsPerUnit.get(currency);
        }
    }

    public static final class VolatileRateTable {

        static final AtomicInteger CONSTRUCTIONS = new AtomicInteger();
        private static volatile VolatileRateTable instance;

        private Map<String, Long> centsPerUnit;

        private VolatileRateTable() {
            centsPerUnit = RATES;
            CONSTRUCTIONS.incrementAndGet();
        }

        public static VolatileRateTable getInstance() {
            VolatileRateTable result = instance; // one volatile read on the fast path
            if (result != null) {
                return result;
            }
            synchronized (VolatileRateTable.class) {
                result = instance; // re-check under the lock
                if (result == null) {
                    result = new VolatileRateTable();
                    instance = result; // volatile write: publishes the constructor's writes
                }
                return result;
            }
        }

        public long centsPer(String currency) {
            return centsPerUnit.get(currency);
        }
    }

    public static final class HolderRateTable {

        static final AtomicInteger CONSTRUCTIONS = new AtomicInteger();

        private final Map<String, Long> centsPerUnit;

        private HolderRateTable() {
            centsPerUnit = RATES;
            CONSTRUCTIONS.incrementAndGet();
        }

        // Holder is initialized on the first getInstance(), under the JVM's class-initialization lock (JLS §12.4.2).
        private static final class Holder {
            static final HolderRateTable INSTANCE = new HolderRateTable();
        }

        public static HolderRateTable getInstance() {
            return Holder.INSTANCE;
        }

        public long centsPer(String currency) {
            return centsPerUnit.get(currency);
        }
    }
}
