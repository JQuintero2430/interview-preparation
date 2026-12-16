package dev.interview.jvm.m10.ex3;

import dev.interview.jvm.m10.s08.HeapDumps;
import dev.interview.jvm.m10.s08.PostGcOccupancy;
import dev.interview.jvm.m10.support.RunningJvm;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

// Child main of Exercise 10.3: drives a SessionService with rounds of "traffic" and, after each round, prints the old
// generation's usage after a collection: "round <n> <bytes>". Run it with -XX:+UseSerialGC, where System.gc() is a
// full collection of both generations, so each reading is the floor the leak raises. The service is chosen with
// -Dm10.service=leaky|fixed.
//   SessionTraffic <rounds> [dump-directory]   runs the rounds, then dumps the live heap if a directory is given
//   SessionTraffic                             prints "ready", then runs one round each time a file named "round"
//                                              appears in its working directory (for RunningJvm and jcmd)
public final class SessionTraffic {

    static final int REQUESTS_PER_ROUND = 500;
    static final int CART_BYTES = 2048;
    static final int CAPACITY = 500;

    // The static registry of the service: it lives as long as the JVM.
    private static final PriceFeed PRICES = new PriceFeed();
    private static final Map<String, Supplier<SessionService>> SERVICES = Map.of(
            "leaky", () -> new LeakySessionService(PRICES, CART_BYTES),
            "fixed", () -> new FixedSessionService(PRICES, CART_BYTES, CAPACITY));
    private static final long MAX_SERVE_NANOS = TimeUnit.MINUTES.toNanos(5);

    private final SessionService service;
    private int round;

    private SessionTraffic(SessionService service) {
        this.service = service;
    }

    public static void main(String[] args) throws IOException {
        var traffic = new SessionTraffic(
                SERVICES.get(System.getProperty("m10.service")).get());
        if (args.length == 0) {
            traffic.serve(Path.of("round"));
            return;
        }
        traffic.rounds(Integer.parseInt(args[0]));
        if (args.length > 1) {
            System.out.println("dump " + HeapDumps.dump(Path.of(args[1]), "sessions", true));
        }
    }

    private void rounds(int count) {
        for (int i = 0; i < count; i++) {
            round();
        }
    }

    private void serve(Path trigger) throws IOException {
        System.out.println(RunningJvm.READY);
        long deadline = System.nanoTime() + MAX_SERVE_NANOS;
        while (System.nanoTime() < deadline) {
            if (Files.deleteIfExists(trigger)) {
                round();
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
    }

    private void round() {
        round++;
        long first = (long) (round - 1) * REQUESTS_PER_ROUND;
        for (long id = first; id < first + REQUESTS_PER_ROUND; id++) {
            service.handle(id);
        }
        PRICES.publish("sku-1", round);
        System.gc();
        System.out.println("round " + round + " "
                + PostGcOccupancy.oldGenUsedAfterLastCollection().orElseThrow());
    }
}
