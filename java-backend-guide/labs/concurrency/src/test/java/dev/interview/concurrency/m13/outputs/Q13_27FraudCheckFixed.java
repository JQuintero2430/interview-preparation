package dev.interview.concurrency.m13.outputs;

import dev.interview.concurrency.m13.s11.Seen;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.springframework.scheduling.annotation.Async;

// Q13.27, fixed: the method already runs off the request thread, so the scoring step runs in it instead of hopping to
// the default async pool, which no TaskDecorator reaches. The decorators themselves are beans (see the test).
public class Q13_27FraudCheckFixed {

    @Async
    public CompletableFuture<List<Seen>> check(String paymentId) {
        Seen inCheck = Q13_27FraudCheck.here();
        return CompletableFuture.completedFuture(List.of(inCheck, Q13_27FraudCheck.score(paymentId)));
    }
}
