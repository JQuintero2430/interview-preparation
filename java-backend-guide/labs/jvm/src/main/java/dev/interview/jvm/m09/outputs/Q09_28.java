package dev.interview.jvm.m09.outputs;

import java.lang.management.ManagementFactory;
import java.util.concurrent.CountDownLatch;
import javax.management.JMException;
import javax.management.ObjectName;

// Q09.28: the quote service under review, reduced to its threads. A risk job simulates loss paths on a scheduler
// thread, a refresher sleeps between cache reloads, an audit writer waits on a lock, and main stands in for the
// request threads: once the risk job is running, it triggers one collection and prints how long that took.
// The risk job starts only once C2 has installed lossProbability: UseCountedLoopSafepoints is a C2 flag, and
// interpreted or C1 code still polls, so on a loaded machine, where the compile queue lags, a risk job started
// early would reach the safepoint promptly and the program would show nothing.
public final class Q09_28 {

    static final int PATHS_PER_RUN = 1_500_000_000;
    private static final long WARM_UP_CALLS = 20_000;
    private static final long COMPILE_TIMEOUT_NANOS = 60_000_000_000L;
    private static final String METHOD = Q09_28.class.getName() + ".lossProbability(IJ)D";
    private static final long RISK_JOB_CPU_NANOS = 50_000_000L;
    private static final Object AUDIT_LOCK = new Object();
    static volatile double lossProbability;

    private Q09_28() {}

    // Monte Carlo estimate: the share of simulated paths whose loss falls in the worst 5%.
    public static double lossProbability(int paths, long seed) {
        long state = seed;
        long losses = 0;
        for (int path = 0; path < paths; path++) {
            state = state * 6364136223846793005L + 1442695040888963407L; // next pseudo-random step
            if ((state >>> 33) % 100 < 5) {
                losses++;
            }
        }
        return (double) losses / paths;
    }

    public static void main(String[] args) throws Exception {
        warmUpUntilC2Compiled();
        start("cache-refresher", Q09_28::refreshCaches);
        start("audit-writer", Q09_28::writeAudit);
        Thread riskJob = start("risk-job", () -> lossProbability = lossProbability(PATHS_PER_RUN, 42));
        awaitCpu(riskJob);

        long begin = System.nanoTime();
        System.gc();
        System.out.println("System.gc() returned after ms: " + (System.nanoTime() - begin) / 1_000_000);
    }

    private static void warmUpUntilC2Compiled() throws JMException {
        long deadline = System.nanoTime() + COMPILE_TIMEOUT_NANOS;
        long seed = 0;
        do {
            for (int call = 0; call < WARM_UP_CALLS; call++) {
                lossProbability = lossProbability(10_000, seed++);
            }
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("no C2 code for " + METHOD + " after 60 s:\n" + codeList());
            }
        } while (!onlyC2CodeInUse(codeList()));
    }

    // Compiler.codelist prints "<compile id> <tier> <state> <method> [...]", state 0 = in use. OSR code is not marked,
    // so the test is: some tier-4 code in use and no C1 (tier 1 to 3) code still in use, which holds only once
    // C2's standard entry has replaced the C1 one.
    static boolean onlyC2CodeInUse(String codeList) {
        var inUse = codeList.lines()
                .map(line -> line.split(" "))
                .filter(fields -> fields.length > 3 && fields[2].equals("0") && fields[3].equals(METHOD))
                .map(fields -> fields[1])
                .toList();
        return inUse.contains("4") && inUse.stream().allMatch("4"::equals);
    }

    private static String codeList() throws JMException {
        return (String) ManagementFactory.getPlatformMBeanServer()
                .invoke(
                        new ObjectName("com.sun.management:type=DiagnosticCommand"),
                        "compilerCodelist",
                        new Object[] {null},
                        new String[] {String[].class.getName()});
    }

    private static void refreshCaches() {
        try {
            while (true) {
                Thread.sleep(60_000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void writeAudit() {
        synchronized (AUDIT_LOCK) {
            try {
                AUDIT_LOCK.wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static Thread start(String name, Runnable body) throws InterruptedException {
        var started = new CountDownLatch(1);
        var thread = new Thread(
                () -> {
                    started.countDown();
                    body.run();
                },
                name);
        thread.setDaemon(true);
        thread.start();
        started.await();
        return thread;
    }

    // Reading another thread's CPU time needs no safepoint, so waiting this way does not disturb the measurement.
    private static void awaitCpu(Thread thread) {
        var threads = ManagementFactory.getThreadMXBean();
        while (threads.getThreadCpuTime(thread.threadId()) < RISK_JOB_CPU_NANOS) {
            Thread.onSpinWait();
        }
    }
}
