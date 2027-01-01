package dev.interview.concurrency.m13.outputs;

import dev.interview.concurrency.m13.s10.ThreadLog;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Async;

// Q13.25, before: the invoice mail was made "asynchronous" by annotating a method of the same bean.
public class Q13_25InvoiceService {

    private final ThreadLog mailThreads;
    private final CountDownLatch mailServer;

    public Q13_25InvoiceService(ThreadLog mailThreads, CountDownLatch mailServer) {
        this.mailThreads = mailThreads;
        this.mailServer = mailServer;
    }

    public String placeOrder(String orderId) throws InterruptedException {
        sendInvoice(orderId);
        return "placed " + orderId;
    }

    @Async
    public void sendInvoice(String orderId) throws InterruptedException {
        mailThreads.record();
        mailServer.await(10, TimeUnit.SECONDS);
    }
}
