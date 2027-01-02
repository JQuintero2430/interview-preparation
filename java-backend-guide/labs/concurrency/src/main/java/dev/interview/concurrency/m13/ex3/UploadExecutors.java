package dev.interview.concurrency.m13.ex3;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

import dev.interview.concurrency.m13.s06.Schedulers;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;

// The two pools of a pipeline behind one Facade (Ex13.3): N upload threads, and one scheduler thread that only waits
// out retry delays and hands each retry back to the upload pool. The upload queue holds as many tasks as there are
// permits, and every queued or running task holds one, so while the pipeline runs the pool never rejects; a refusal
// can only mean that stop() has shut the pools down, and the caller is told with false instead of an exception.
final class UploadExecutors {

    private final ThreadPoolExecutor uploads;
    private final ScheduledThreadPoolExecutor retries;

    UploadExecutors(PipelineConfig config, PipelineThreads threads) {
        this.uploads = new ThreadPoolExecutor(
                config.uploaders(),
                config.uploaders(),
                0,
                NANOSECONDS,
                new ArrayBlockingQueue<>(config.maxInFlight()),
                threads.factory("upload"));
        // Schedulers (M13 §6): cancelled delays leave the queue, and delays still pending at shutdown are dropped.
        this.retries = Schedulers.create(1, threads.factory("retry"));
    }

    boolean execute(Runnable attempt) {
        try {
            uploads.execute(attempt);
            return true;
        } catch (RejectedExecutionException stopped) {
            return false;
        }
    }

    boolean schedule(Runnable retry, Duration delay) {
        try {
            retries.schedule(retry, delay.toNanos(), NANOSECONDS);
            return true;
        } catch (RejectedExecutionException stopped) {
            return false;
        }
    }

    // Past the deadline: drop the retries still waiting, drain the upload queue, interrupt running uploads.
    void cancelAll() {
        retries.shutdownNow();
        uploads.shutdownNow();
    }

    void shutdown() {
        retries.shutdown();
        uploads.shutdown();
    }
}
