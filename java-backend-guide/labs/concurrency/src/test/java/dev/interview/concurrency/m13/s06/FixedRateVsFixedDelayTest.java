package dev.interview.concurrency.m13.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.s06.RunLog.Run;
import dev.interview.concurrency.m13.support.Pools;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

class FixedRateVsFixedDelayTest {

    private static final ThreadFactory DAEMONS =
            Thread.ofPlatform().name("s06-rate-", 1).daemon().factory();
    private static final Duration PERIOD = Duration.ofMillis(40);

    @RepeatedTest(20)
    @DisplayName("M13 §6 · scheduleWithFixedDelay starts each run a full delay after the previous one ends")
    void fixedDelayCountsFromTheEndOfTheRun() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(2, DAEMONS);
        RunLog log = new RunLog(4, (index, self) -> {
            if (index == 0) {
                RunLog.overrunUntil(self, PERIOD, 3.5); // the first run takes three and a half periods
            }
        });
        try {
            ScheduledFuture<?> future =
                    scheduler.scheduleWithFixedDelay(log.task(), 0, PERIOD.toNanos(), TimeUnit.NANOSECONDS);
            log.bind(future);

            List<Run> runs = log.awaitRuns();
            future.cancel(false);

            for (int i = 0; i + 1 < runs.size(); i++) {
                // The next run's own scheduled instant is at least one delay after this run ended: no catching up.
                assertThat(runs.get(i + 1).scheduledNanos())
                        .isGreaterThanOrEqualTo(runs.get(i).endNanos() + PERIOD.toNanos());
            }
            assertThat(log.maxInFlight()).isEqualTo(1);
        } finally {
            Pools.shutdownAndAwait(scheduler);
        }
    }

    @RepeatedTest(20)
    @DisplayName("M13 §6 · scheduleAtFixedRate never overlaps an overrunning task, even with idle threads in the pool")
    void fixedRateNeverOverlaps() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(4, DAEMONS);
        RunLog log = new RunLog(5, (index, self) -> RunLog.busyFor(PERIOD.multipliedBy(2))); // every run overruns
        try {
            ScheduledFuture<?> future =
                    scheduler.scheduleAtFixedRate(log.task(), 0, PERIOD.toNanos(), TimeUnit.NANOSECONDS);
            log.bind(future);

            List<Run> runs = log.awaitRuns();
            future.cancel(false);

            assertThat(log.maxInFlight()).isEqualTo(1);
            for (int i = 0; i + 1 < runs.size(); i++) {
                assertThat(runs.get(i + 1).startNanos())
                        .isGreaterThanOrEqualTo(runs.get(i).endNanos());
            }
        } finally {
            Pools.shutdownAndAwait(scheduler);
        }
    }

    @RepeatedTest(20)
    @DisplayName("M13 §6 · after a long overrun, scheduleAtFixedRate runs the missed periods late, back to back")
    void fixedRateCatchesUp() throws Exception {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, DAEMONS);
        RunLog log = new RunLog(4, (index, self) -> {
            if (index == 0) {
                RunLog.overrunUntil(self, PERIOD, 3.5); // runs 2, 3 and 4 were due while run 1 was still busy
            }
        });
        try {
            ScheduledFuture<?> future =
                    scheduler.scheduleAtFixedRate(log.task(), 0, PERIOD.toNanos(), TimeUnit.NANOSECONDS);
            log.bind(future);

            List<Run> runs = log.awaitRuns();
            future.cancel(false);

            // Each next instant is the previous scheduled instant plus the period, so the three missed instants are
            // already in the past when run 1 ends: they are neither skipped nor overlapped, they start late.
            assertThat(runs.subList(1, 4)).allMatch(Run::startedLate);
            for (int i = 1; i + 1 < runs.size(); i++) {
                assertThat(runs.get(i + 1).startNanos())
                        .isGreaterThanOrEqualTo(runs.get(i).endNanos());
            }
        } finally {
            Pools.shutdownAndAwait(scheduler);
        }
    }
}
