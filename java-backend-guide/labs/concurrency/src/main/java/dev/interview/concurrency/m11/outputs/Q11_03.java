package dev.interview.concurrency.m11.outputs;

// Q11.03: run() is an ordinary call on the caller's thread; start() creates a thread, and only once.
public final class Q11_03 {

    private Q11_03() {}

    public static void main(String[] args) throws InterruptedException {
        Thread worker = new Thread(
                () -> System.out.println(
                        "task runs on " + Thread.currentThread().getName()),
                "worker");

        worker.run();
        System.out.println("after run(): " + worker.getState());

        worker.start();
        worker.join();
        System.out.println("after start() and join(): " + worker.getState());

        try {
            worker.start();
        } catch (IllegalThreadStateException e) {
            System.out.println("second start(): " + e);
        }
    }
}
