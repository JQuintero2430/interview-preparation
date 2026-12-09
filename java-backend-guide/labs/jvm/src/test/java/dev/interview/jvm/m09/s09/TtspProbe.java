package dev.interview.jvm.m09.s09;

import java.lang.management.ManagementFactory;
import java.util.concurrent.CountDownLatch;

// Child JVM main. Arg "loop": a daemon thread named hot-loop runs HotLoops.mix(Integer.MAX_VALUE) after warm-up
// (so C2 has compiled it), and main calls System.gc() once that thread has used 50 ms of CPU inside the loop.
// Arg "idle": the same System.gc() with no hot loop. Prints how long System.gc() took to return.
public final class TtspProbe {

    private static final long WARM_UP_CALLS = 20_000;
    private static final long CPU_NANOS_IN_LOOP = 50_000_000L;
    static volatile long sink;

    private TtspProbe() {}

    public static void main(String[] args) throws Exception {
        for (int call = 0; call < WARM_UP_CALLS; call++) {
            sink = HotLoops.mix(10_000);
        }
        if (args[0].equals("loop")) {
            awaitLoopRunning(startHotLoop());
        }
        long start = System.nanoTime();
        System.gc();
        System.out.println("System.gc() returned after ms: " + (System.nanoTime() - start) / 1_000_000);
    }

    private static Thread startHotLoop() throws InterruptedException {
        var started = new CountDownLatch(1);
        var thread = new Thread(
                () -> {
                    started.countDown();
                    sink = HotLoops.mix(Integer.MAX_VALUE);
                },
                "hot-loop");
        thread.setDaemon(true);
        thread.start();
        started.await();
        return thread;
    }

    // Reading another thread's CPU time needs no safepoint, so polling it does not disturb what the test measures.
    private static void awaitLoopRunning(Thread thread) {
        var threads = ManagementFactory.getThreadMXBean();
        while (threads.getThreadCpuTime(thread.threadId()) < CPU_NANOS_IN_LOOP) {
            Thread.onSpinWait();
        }
    }
}
