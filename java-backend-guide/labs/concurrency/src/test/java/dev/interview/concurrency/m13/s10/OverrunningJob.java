package dev.interview.concurrency.m13.s10;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.scheduling.annotation.Scheduled;

// A fixed-rate job whose first run lasts far longer than its period; it counts runs and the most in flight at once.
public class OverrunningJob {

    private final JobGate gate;
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicInteger maxInFlight = new AtomicInteger();
    private final AtomicInteger runs = new AtomicInteger();

    public OverrunningJob(JobGate gate) {
        this.gate = gate;
    }

    @Scheduled(fixedRate = 10)
    public void sync() throws InterruptedException {
        maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
        try {
            gate.holdFirstRun();
        } finally {
            inFlight.decrementAndGet();
            runs.incrementAndGet();
        }
    }

    public int runs() {
        return runs.get();
    }

    public int maxInFlight() {
        return maxInFlight.get();
    }
}
