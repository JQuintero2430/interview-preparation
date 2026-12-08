package dev.interview.jvm.m09.s07;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// Stands in for an operating-system table of resources (file descriptors, native memory blocks): a handle opened
// here stays open until someone calls release, whatever happens to the Java object that holds its number.
public final class HandleTable {

    private static final AtomicInteger NEXT_HANDLE = new AtomicInteger();
    private static final Map<Integer, AtomicInteger> RELEASES = new ConcurrentHashMap<>();
    private static final Map<Integer, CountDownLatch> FIRST_RELEASE = new ConcurrentHashMap<>();

    private HandleTable() {}

    public static int open() {
        int handle = NEXT_HANDLE.incrementAndGet();
        RELEASES.put(handle, new AtomicInteger());
        FIRST_RELEASE.put(handle, new CountDownLatch(1));
        return handle;
    }

    public static void release(int handle) {
        RELEASES.get(handle).incrementAndGet();
        FIRST_RELEASE.get(handle).countDown();
    }

    public static void write(int handle, byte value) {
        if (releaseCount(handle) > 0) {
            throw new IllegalStateException("handle " + handle + " is already released");
        }
    }

    public static int releaseCount(int handle) {
        return RELEASES.get(handle).get();
    }

    // Releases by a Cleaner happen on the Cleaner's thread, so a caller that wants to see one has to wait for it.
    public static boolean awaitRelease(int handle, Duration limit) throws InterruptedException {
        return FIRST_RELEASE.get(handle).await(limit.toMillis(), TimeUnit.MILLISECONDS);
    }
}
