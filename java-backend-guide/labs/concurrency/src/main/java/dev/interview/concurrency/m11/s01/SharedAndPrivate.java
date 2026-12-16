package dev.interview.concurrency.m11.s01;

// Threads share the heap and keep their locals on their own stacks (M11 §1).
public final class SharedAndPrivate {

    private SharedAndPrivate() {}

    public static int[] countInWorkers(int workers, int iterationsEach) throws InterruptedException {
        int[] results = new int[workers]; // one heap object, reachable from every worker
        Thread[] threads = new Thread[workers];
        for (int i = 0; i < workers; i++) {
            int slot = i; // each worker gets its own slot
            threads[i] = Thread.ofPlatform().name("worker-" + i).start(() -> {
                int local = 0; // lives in this worker's own stack frame
                for (int k = 0; k < iterationsEach; k++) {
                    local++;
                }
                results[slot] = local; // a write to the shared heap object
            });
        }
        for (Thread thread : threads) {
            thread.join(); // waits for the worker and makes its writes visible here (§3, §8)
        }
        return results;
    }
}
