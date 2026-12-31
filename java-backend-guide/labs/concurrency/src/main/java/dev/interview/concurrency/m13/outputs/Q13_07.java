package dev.interview.concurrency.m13.outputs;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// Q13.07: core 2, max 4, a queue of 2, and seven tasks that block until released. Every task waits on one latch, so
// nothing in the pool changes between two readings and every count is exact.
public final class Q13_07 {

    private Q13_07() {}

    public static void main(String[] args) throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch fourRunning = new CountDownLatch(4); // counted down by each task as it starts
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                2,
                4,
                60,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(2),
                Thread.ofPlatform().name("bounded-", 1).factory());
        List<Job> jobs = new ArrayList<>();
        try {
            for (int i = 1; i <= 7; i++) {
                Job job = new Job(i, fourRunning, release);
                try {
                    pool.execute(job);
                    jobs.add(job);
                    System.out.println("task " + i + ": threads=" + pool.getPoolSize() + " queued="
                            + pool.getQueue().size());
                } catch (RejectedExecutionException e) {
                    String message = e.getMessage();
                    System.out.println("task " + i + ": rejected " + message.substring(message.indexOf('[')));
                }
                if (i == 6) {
                    fourRunning.await(10, TimeUnit.SECONDS); // let the tasks that have a thread start running
                }
            }
            List<String> running = new ArrayList<>();
            for (Job job : jobs) {
                if (job.hasStarted()) {
                    running.add("task " + job.number + " on " + job.thread);
                }
            }
            System.out.println("running: " + String.join(", ", running));
        } finally {
            release.countDown();
            pool.shutdown();
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }
        System.out.println(
                "after shutdown: completed=" + pool.getCompletedTaskCount() + " largest=" + pool.getLargestPoolSize());
    }

    private static final class Job implements Runnable {

        private final int number;
        private final CountDownLatch running;
        private final CountDownLatch release;
        private volatile String thread;

        Job(int number, CountDownLatch running, CountDownLatch release) {
            this.number = number;
            this.running = running;
            this.release = release;
        }

        @Override
        public void run() {
            thread = Thread.currentThread().getName();
            running.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        boolean hasStarted() {
            return thread != null;
        }
    }
}
