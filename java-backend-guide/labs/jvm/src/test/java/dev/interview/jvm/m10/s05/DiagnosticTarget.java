package dev.interview.jvm.m10.s05;

import dev.interview.jvm.m10.support.RunningJvm;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// Child main the §5 tests point jcmd, jstack, jmap, jstat and jinfo at: it keeps PARCELS instances of Parcel
// reachable, starts one thread with a distinctive name that waits, prints the ready line, and waits until the test
// kills it (RunningJvm.close()). The five-minute cap only stops an orphan if a test JVM dies without closing it.
public final class DiagnosticTarget {

    static final int PARCELS = 100_000;
    static final String WORKER_NAME = "parcel-sorter-7";

    private static final List<Parcel> KEPT = new ArrayList<>();

    private DiagnosticTarget() {}

    public static void main(String[] args) throws InterruptedException {
        for (int i = 0; i < PARCELS; i++) {
            KEPT.add(new Parcel(i, "zone-" + (i % 8)));
        }
        var never = new CountDownLatch(1);
        Thread worker = new Thread(() -> awaitQuietly(never), WORKER_NAME);
        worker.setDaemon(true);
        worker.start();
        System.out.println(RunningJvm.READY);
        never.await(5, TimeUnit.MINUTES);
        System.out.println("kept " + KEPT.size());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
