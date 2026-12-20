package dev.interview.concurrency.m11.ex1;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.awaitility.Awaitility;

// Records what a ReportWorker reports, in order, from the worker's thread. The tests read it after
// awaitTermination returns true: join's happens-before edge makes every recorded event visible (M11 §3).
final class RecordingListener implements JobListener {

    private final List<String> events = new CopyOnWriteArrayList<>();
    private final Map<String, Exception> failures = new ConcurrentHashMap<>();
    private final Map<String, Boolean> interruptedWhenFinished = new ConcurrentHashMap<>();

    @Override
    public void started(String jobId) {
        events.add("started " + jobId);
    }

    @Override
    public void finished(String jobId, JobOutcome outcome) {
        interruptedWhenFinished.put(jobId, Thread.currentThread().isInterrupted());
        events.add(jobId + " " + outcome);
    }

    @Override
    public void failed(String jobId, Exception cause) {
        failures.put(jobId, cause);
        events.add("failed " + jobId);
    }

    void awaitStarted(String jobId) {
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> events.contains("started " + jobId));
    }

    List<String> events() {
        return List.copyOf(events);
    }

    Map<String, Exception> failures() {
        return Map.copyOf(failures);
    }

    // The worker thread's interrupt status at the moment the worker reported the job as finished.
    boolean interruptedWhenFinished(String jobId) {
        return interruptedWhenFinished.get(jobId);
    }
}
