package dev.interview.concurrency.m11.ex1;

// One unit of work for the ReportWorker of Exercise 11.1. execute() may block or compute; when the worker is
// cancelled it either throws InterruptedException or returns with the interrupt status restored, never both
// swallowing the exception and carrying on. cleanUp() releases what the job holds; the worker calls it exactly once
// for every job it started, however execute() ended, and reports a RuntimeException from it as that job's failure.
public interface Job {

    String id();

    void execute() throws Exception;

    default void cleanUp() {}
}
