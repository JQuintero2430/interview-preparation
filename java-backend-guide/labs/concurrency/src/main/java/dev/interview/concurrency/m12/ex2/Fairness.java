package dev.interview.concurrency.m12.ex2;

// Exercise 12.2: how LimitedClient hands out permits when callers are waiting. FIFO serves waiters in arrival order
// (a fair Semaphore); BARGING lets a caller that arrives just as a permit is released take it ahead of the queue (the
// default Semaphore), which keeps the permit busy but may make one caller wait again and again.
public enum Fairness {
    FIFO,
    BARGING;

    boolean fair() {
        return this == FIFO;
    }
}
