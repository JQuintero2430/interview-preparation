package dev.interview.concurrency.m13.ex1;

import java.util.concurrent.ThreadPoolExecutor;

// What a saturated pool does with one more task (Ex13.1): the Strategy pattern, one constant per choice. It is called
// only while the pool is running, with every thread busy and the queue full; a pool that is shut down refuses the
// task before any strategy is asked (CountingRejection).
public enum OverflowStrategy {

    // Fail fast: the caller learns at once that this pool is full and can shed, degrade or answer 503 (M13 §4).
    REJECT {
        @Override
        void overflow(Runnable task, ThreadPoolExecutor pool, String name, long rejection) {
            throw new PoolSaturatedException(
                    name,
                    pool.getPoolSize(),
                    pool.getMaximumPoolSize(),
                    pool.getQueue().size(),
                    rejection);
        }
    },

    // Back-pressure: the submitting thread runs the task itself, so it cannot submit more until the task is done
    // (M13 §4). Only for callers that may be slowed down: never a request thread with a latency budget.
    CALLER_RUNS {
        @Override
        void overflow(Runnable task, ThreadPoolExecutor pool, String name, long rejection) {
            task.run();
        }
    };

    abstract void overflow(Runnable task, ThreadPoolExecutor pool, String name, long rejection);
}
