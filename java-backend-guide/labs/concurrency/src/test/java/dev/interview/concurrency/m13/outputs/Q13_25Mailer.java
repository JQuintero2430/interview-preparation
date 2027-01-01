package dev.interview.concurrency.m13.outputs;

import dev.interview.concurrency.m13.s10.ThreadLog;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Async;

// Q13.25, after: the mail call lives in its own bean, on its own bounded executor. The latch stands for the mail
// server: each call holds its thread until the test opens it (bounded, so a failed test cannot hang).
public class Q13_25Mailer {

    private final ThreadLog mailThreads;
    private final CountDownLatch mailServer;

    public Q13_25Mailer(ThreadLog mailThreads, CountDownLatch mailServer) {
        this.mailThreads = mailThreads;
        this.mailServer = mailServer;
    }

    @Async(Q13_25MailConfig.EXECUTOR)
    public CompletableFuture<Void> sendInvoice(String orderId) throws InterruptedException {
        mailThreads.record();
        mailServer.await(10, TimeUnit.SECONDS);
        return CompletableFuture.completedFuture(null);
    }
}
