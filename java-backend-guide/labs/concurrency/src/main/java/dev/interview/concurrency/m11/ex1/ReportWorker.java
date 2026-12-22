package dev.interview.concurrency.m11.ex1;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadFactory;

// Exercise 11.1's solution: runs a list of jobs, in order, on one named platform thread that the worker owns, and
// stops them by interruption (§4). The worker's loop is the code that owns the thread, so it is the one place
// that reads the interrupt status and decides: an InterruptedException, or a job that returns or throws with the
// status set, is CANCELLED; the status is restored before anything is reported, and no further job starts.
public final class ReportWorker {

    // A Thread.Builder is not thread safe; the factory it returns is, and it numbers the threads it creates.
    private static final ThreadFactory THREADS =
            Thread.ofPlatform().name("report-worker-", 1).daemon(false).factory();

    private final List<Job> jobs;
    private final JobListener listener;
    private final Thread.UncaughtExceptionHandler crashHandler;
    private Thread thread; // guarded by this

    public ReportWorker(List<Job> jobs, JobListener listener, Thread.UncaughtExceptionHandler crashHandler) {
        this.jobs = List.copyOf(jobs);
        this.listener = listener;
        this.crashHandler = crashHandler;
    }

    public synchronized Thread start() {
        if (thread != null) {
            throw new IllegalStateException(thread.getName() + " was already started; create a new ReportWorker");
        }
        Thread created = THREADS.newThread(this::runJobs);
        created.setUncaughtExceptionHandler(crashHandler);
        created.start();
        thread = created;
        return created;
    }

    // Asks the worker to stop; returns at once. The job in progress ends at its next blocking call or status check.
    public void cancel() {
        started().interrupt();
    }

    // true if the worker's thread has ended within the timeout, false if it is still running when the time is up.
    public boolean awaitTermination(Duration timeout) throws InterruptedException {
        return started().join(timeout);
    }

    private synchronized Thread started() {
        if (thread == null) {
            throw new IllegalStateException("the report worker has not been started");
        }
        return thread;
    }

    private void runJobs() {
        for (Job job : jobs) {
            if (cancelRequested() || runOne(job) == JobOutcome.CANCELLED) {
                return; // the status stays set: nothing below this loop may clear it
            }
        }
    }

    private JobOutcome runOne(Job job) {
        listener.started(job.id());
        JobOutcome outcome = execute(job);
        listener.finished(job.id(), outcome);
        return outcome;
    }

    // Every way out of execute() passes through the finally block once. An Error is not caught: it leaves after the
    // clean-up and reaches the thread's UncaughtExceptionHandler.
    private JobOutcome execute(Job job) {
        JobOutcome outcome = null;
        try {
            outcome = attempt(job);
        } finally {
            outcome = cleanUp(job, outcome);
        }
        return outcome;
    }

    private JobOutcome attempt(Job job) {
        try {
            job.execute();
            return cancelRequested() ? JobOutcome.CANCELLED : JobOutcome.COMPLETED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // catching it cleared the status: put it back first
            return JobOutcome.CANCELLED;
        } catch (Exception e) {
            return cancelRequested() ? JobOutcome.CANCELLED : failed(job, e);
        }
    }

    // A clean-up that throws must not take the worker down with it: the failure is reported like a job's own, a job
    // that had completed becomes FAILED, and the next job still runs. The interrupt status is not touched.
    private JobOutcome cleanUp(Job job, JobOutcome outcome) {
        try {
            job.cleanUp();
            return outcome;
        } catch (RuntimeException e) {
            listener.failed(job.id(), e);
            return outcome == JobOutcome.COMPLETED ? JobOutcome.FAILED : outcome;
        }
    }

    // A job that restored the status (and returned, or wrapped the exception) was cancelled, not completed or failed.
    private static boolean cancelRequested() {
        return Thread.currentThread().isInterrupted();
    }

    private JobOutcome failed(Job job, Exception cause) {
        listener.failed(job.id(), cause);
        return JobOutcome.FAILED;
    }
}
