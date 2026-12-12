package dev.interview.jvm.m10.s08;

import dev.interview.jvm.m10.support.RunningJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

// Child main for the histogram diff: a static map of quotes that is never cleaned, the textbook leak. Each time a file
// named "grow" appears in its working directory it adds BATCH entries, deletes the file and prints "size <n>"; the
// test decides when the "traffic" happens, so it can take one histogram before and one after.
public final class GrowingRegistry {

    static final int BATCH = 20_000;
    static final int PAYLOAD_BYTES = 256;

    private static final Map<Long, CachedQuote> QUOTES = new HashMap<>();
    private static final long MAX_LIFETIME_NANOS = TimeUnit.MINUTES.toNanos(5);

    record CachedQuote(long id, byte[] payload) {}

    private GrowingRegistry() {}

    public static void main(String[] args) throws Exception {
        Path trigger = Path.of("grow");
        System.out.println(RunningJvm.READY);
        long deadline = System.nanoTime() + MAX_LIFETIME_NANOS;
        while (System.nanoTime() < deadline) {
            if (Files.deleteIfExists(trigger)) {
                grow();
                System.out.println("size " + QUOTES.size());
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
    }

    private static void grow() {
        long next = QUOTES.size();
        for (int i = 0; i < BATCH; i++) {
            QUOTES.put(next + i, new CachedQuote(next + i, new byte[PAYLOAD_BYTES]));
        }
    }
}
