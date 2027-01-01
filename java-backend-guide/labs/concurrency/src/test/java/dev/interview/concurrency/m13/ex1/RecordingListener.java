package dev.interview.concurrency.m13.ex1;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.awaitility.Awaitility;

// A PoolListener that keeps every report, for Ex13.1's tests. Reports arrive on worker threads, hence the
// thread-safe list and the bounded wait.
final class RecordingListener implements PoolListener {

    record Report(String poolName, Thread worker, Throwable failure) {}

    private final List<Report> reports = new CopyOnWriteArrayList<>();

    @Override
    public void taskFailed(String poolName, Thread worker, Throwable failure) {
        reports.add(new Report(poolName, worker, failure));
    }

    List<Report> reports() {
        return List.copyOf(reports);
    }

    void awaitReports(int count, Duration bound) {
        Awaitility.await().atMost(bound).until(() -> reports.size() >= count);
    }
}
