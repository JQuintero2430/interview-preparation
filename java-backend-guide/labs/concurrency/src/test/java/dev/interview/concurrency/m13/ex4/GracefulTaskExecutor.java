package dev.interview.concurrency.m13.ex4;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

// A ThreadPoolTaskExecutor with a two-phase shutdown that leaves no caller waiting (Ex13.4).
// - With waitForTasksToCompleteOnShutdown and an await-termination period, Spring's shutdown() calls the pool's
//   shutdown(), waits up to the period, and then only logs a warning: work that outlives the period keeps running
//   after the context has closed. The second phase (M13 §2) interrupts it and cancels what never started.
// - Spring's default submitCompletable hands the pool a task object that is not the caller's future, so cancelling
//   a dropped task leaves the caller's CompletableFuture incomplete forever. CallerCompletingTask links the two.
public class GracefulTaskExecutor extends ThreadPoolTaskExecutor {

    // The path @Async takes for methods that return CompletableFuture (AsyncExecutionAspectSupport.doSubmit).
    @Override
    public <T> CompletableFuture<T> submitCompletable(Callable<T> task) {
        CallerCompletingTask<T> completing = new CallerCompletingTask<>(task);
        execute(completing); // a full pool throws TaskRejectedException here, on the caller
        return completing.caller();
    }

    @Override
    public void shutdown() {
        super.shutdown(); // phase 1: stop accepting, let running and queued work finish within the period
        stopWhatOutlivedThePeriod();
    }

    private void stopWhatOutlivedThePeriod() {
        ThreadPoolExecutor pool = getThreadPoolExecutor(); // shutdown runs only on an initialized executor
        if (pool.isTerminated()) {
            return;
        }
        List<Runnable> neverStarted = pool.shutdownNow(); // phase 2: interrupt the running tasks
        neverStarted.forEach(this::cancelRemainingTask); // reaches the CallerCompletingTask behind each decorator
    }
}
