package dev.interview.concurrency.m11.s09;

// A background worker that spins until another thread asks it to stop (M11 §9). The stop flag is volatile: the
// requester's write happens-before every later read of the flag (JLS §17.4.5), and a compiler may not read a volatile
// field once and reuse the value, so the loop sees the request. Without volatile the loop is allowed to run forever
// (JLS §17.3).
public final class SpinningWorker implements Runnable {

    private volatile boolean stopRequested;
    private long rounds; // written only by the worker thread; other threads read it only after join()

    @Override
    public void run() {
        while (!stopRequested) {
            rounds++;
        }
    }

    // Called by any other thread. One volatile write, no lock: a single writer and a flag nobody reads-and-modifies.
    public void requestStop() {
        stopRequested = true;
    }

    public long rounds() {
        return rounds;
    }
}
