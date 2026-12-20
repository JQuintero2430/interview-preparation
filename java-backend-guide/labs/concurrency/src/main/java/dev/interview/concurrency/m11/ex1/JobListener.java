package dev.interview.concurrency.m11.ex1;

// What the ReportWorker reports, on its own thread, as it runs the jobs. failed() carries the job id and the
// exception; finished() follows it with FAILED. An Error is not reported here: it ends the worker and goes to the
// thread's UncaughtExceptionHandler.
public interface JobListener {

    default void started(String jobId) {}

    void finished(String jobId, JobOutcome outcome);

    void failed(String jobId, Exception cause);
}
