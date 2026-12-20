package dev.interview.concurrency.m11.outputs;

import java.time.Duration;

// Q11.21: a worker spins on a stop flag that main sets after one second, and main waits at most three seconds for it.
// The argument picks the flag: "plain" (a data race, JLS §17.3 allows the loop to run forever) or "volatile" (the
// write happens-before every later read, JLS §17.4.5). The worker is a daemon, so the JVM exits either way.
public final class Q11_21 {

    static boolean plainStop;
    static volatile boolean volatileStop;

    private Q11_21() {}

    public static void main(String[] args) throws InterruptedException {
        boolean useVolatile = args.length > 0 && args[0].equals("volatile");
        Thread worker = Thread.ofPlatform()
                .name("worker")
                .daemon(true)
                .start(useVolatile ? Q11_21::spinOnVolatile : Q11_21::spinOnPlain);

        Thread.sleep(1_000); // head start: the loop runs hot long enough to be compiled
        if (useVolatile) {
            volatileStop = true;
        } else {
            plainStop = true;
        }
        boolean stopped = worker.join(Duration.ofSeconds(3));

        String flag = useVolatile ? "volatile" : "plain";
        System.out.println(flag + " flag: " + (stopped ? "worker stopped" : "worker still running"));
    }

    static void spinOnPlain() {
        while (!plainStop) {
            // spin: nothing in the body creates a happens-before edge
        }
    }

    static void spinOnVolatile() {
        while (!volatileStop) {
            // spin: each iteration is a fresh volatile read
        }
    }
}
