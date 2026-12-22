package dev.interview.concurrency.m11.ex1;

import java.time.Duration;

// Jobs the tests need besides the lab's three: one that finishes, one that fails, one whose clean-up fails, one that
// ends the worker with an Error, and three ways a job may meet the interrupt from inside a sleep.
final class TestJobs {

    static final Duration LONG = Duration.ofHours(1);

    private TestJobs() {}

    static Job quick(String id) {
        return new SimulatedIoJob(id, Duration.ZERO);
    }

    static Job failing(String id, Exception cause) {
        return new Body(id, () -> {
            throw cause;
        });
    }

    static Job crashing(String id, Error error) {
        return new Body(id, () -> {
            throw error;
        });
    }

    // Finishes its work, then fails to release what it holds.
    static Job failingCleanUp(String id, RuntimeException cause) {
        return new Job() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public void execute() {}

            @Override
            public void cleanUp() {
                throw cause;
            }
        };
    }

    // Written against an API that cannot declare InterruptedException: restores the status and returns.
    static Job restoresAndReturns(String id) {
        return new Body(id, () -> {
            try {
                Thread.sleep(LONG);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    // Restores the status, then wraps the exception in an unchecked one (05 §9's adapter).
    static Job restoresAndWraps(String id) {
        return new Body(id, () -> {
            try {
                Thread.sleep(LONG);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(id + " interrupted", e);
            }
        });
    }

    // The bug: logs and carries on. The status was cleared when sleep threw, so the request is gone.
    static Job swallows(String id) {
        return new Body(id, () -> {
            try {
                Thread.sleep(LONG);
            } catch (InterruptedException e) {
                System.getLogger(id).log(System.Logger.Level.DEBUG, "interrupted, carrying on");
            }
        });
    }

    @FunctionalInterface
    interface Step {
        void run() throws Exception;
    }

    record Body(String id, Step step) implements Job {
        @Override
        public void execute() throws Exception {
            step.run();
        }
    }
}
