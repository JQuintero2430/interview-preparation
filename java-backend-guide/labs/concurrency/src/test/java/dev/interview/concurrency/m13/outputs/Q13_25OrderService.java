package dev.interview.concurrency.m13.outputs;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.core.task.TaskRejectedException;

// Q13.25, after: the order is placed whether or not the mail executor has room. A full executor rejects at the call
// (TaskRejectedException), and the invoice is recorded for a retry job instead of failing the order or queueing
// without limit. placeOrderAndWait is the anti-pattern kept for the test: join right after the call.
public class Q13_25OrderService {

    private final Q13_25Mailer mailer;
    private final List<String> deferredInvoices = new CopyOnWriteArrayList<>();

    public Q13_25OrderService(Q13_25Mailer mailer) {
        this.mailer = mailer;
    }

    public String placeOrder(String orderId) throws InterruptedException {
        try {
            mailer.sendInvoice(orderId);
            return "placed " + orderId;
        } catch (TaskRejectedException mailExecutorFull) {
            deferredInvoices.add(orderId);
            return "placed " + orderId + ", invoice deferred";
        }
    }

    public String placeOrderAndWait(String orderId) throws InterruptedException {
        mailer.sendInvoice(orderId).join();
        return "placed " + orderId;
    }

    public List<String> deferredInvoices() {
        return List.copyOf(deferredInvoices);
    }
}
