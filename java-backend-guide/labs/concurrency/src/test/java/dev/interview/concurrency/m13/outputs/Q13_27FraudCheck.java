package dev.interview.concurrency.m13.outputs;

import dev.interview.concurrency.m13.s11.RequestTenant;
import dev.interview.concurrency.m13.s11.Seen;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Async;

// Q13.27, under review: the fraud check moved into an @Async method, and its scoring step into a CompletableFuture.
// Each step records what it finds on its thread: the thread name, the MDC's request ID, the request's tenant.
public class Q13_27FraudCheck {

    @Async
    public CompletableFuture<List<Seen>> check(String paymentId) {
        Seen inCheck = here();
        return CompletableFuture.supplyAsync(() -> List.of(inCheck, score(paymentId)));
    }

    static Seen score(String paymentId) {
        return here();
    }

    static Seen here() {
        return new Seen(Thread.currentThread().getName(), MDC.get("requestId"), RequestTenant.current());
    }
}
