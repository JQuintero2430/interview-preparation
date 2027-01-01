package dev.interview.concurrency.m13.ex2;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

// The one way a product page fails (Ex13.2): the caller maps it to an error page or a 503 without digging through
// CompletionException wrappers; the reason says which budget was broken, the cause keeps the original exception.
public final class ProductPageUnavailableException extends RuntimeException {

    public enum Reason {
        PRICE_FAILED,
        PRICE_TIMED_OUT,
        DEADLINE_EXCEEDED,
        INTERNAL_ERROR
    }

    private final String productId;
    private final Reason reason;

    private ProductPageUnavailableException(String productId, Reason reason, String detail, Throwable cause) {
        super("product page " + productId + " unavailable: " + reason + " (" + detail + ")", cause);
        this.productId = productId;
        this.reason = reason;
    }

    static ProductPageUnavailableException priceFailed(String productId, Throwable cause) {
        Reason reason = cause instanceof TimeoutException ? Reason.PRICE_TIMED_OUT : Reason.PRICE_FAILED;
        return new ProductPageUnavailableException(productId, reason, cause.toString(), cause);
    }

    static ProductPageUnavailableException deadlineExceeded(String productId, Duration deadline, Throwable cause) {
        return new ProductPageUnavailableException(
                productId, Reason.DEADLINE_EXCEEDED, "no page within " + deadline, cause);
    }

    static ProductPageUnavailableException internal(String productId, Throwable cause) {
        return new ProductPageUnavailableException(productId, Reason.INTERNAL_ERROR, cause.toString(), cause);
    }

    public String productId() {
        return productId;
    }

    public Reason reason() {
        return reason;
    }
}
