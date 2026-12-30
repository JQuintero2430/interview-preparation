package dev.interview.concurrency.m13.s10;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.scheduling.annotation.Scheduled;

// Two independent jobs on whatever scheduler Boot provides: a report whose first run is long, and a cache refresh.
public class NightlyJobs {

    private final JobGate gate;
    private final ThreadLog reportThreads;
    private final AtomicInteger refreshes = new AtomicInteger();

    public NightlyJobs(JobGate gate, ThreadLog reportThreads) {
        this.gate = gate;
        this.reportThreads = reportThreads;
    }

    @Scheduled(fixedDelay = 50)
    public void buildReport() throws InterruptedException {
        reportThreads.record();
        gate.holdFirstRun();
    }

    @Scheduled(initialDelay = 20, fixedDelay = 20)
    public void refreshCache() {
        refreshes.incrementAndGet();
    }

    public int refreshes() {
        return refreshes.get();
    }
}
