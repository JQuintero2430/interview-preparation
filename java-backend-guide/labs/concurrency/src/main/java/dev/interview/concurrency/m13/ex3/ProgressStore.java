package dev.interview.concurrency.m13.ex3;

// Durable progress (Ex13.3): the highest index below which every chunk has been uploaded. A restart resumes at
// lastContiguous() + 1. NOTHING means no chunk has been recorded yet.
public interface ProgressStore {

    long NOTHING = -1;

    long lastContiguous();

    void save(long lastContiguous);
}
