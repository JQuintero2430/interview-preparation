package dev.interview.concurrency.m13.ex2;

import java.time.Duration;

// The time budget of a product page (Ex13.2): one timeout per downstream call, and a deadline for the whole page.
// Each call timeout should sit below the deadline; the deadline is the net for what the call timeouts do not cover
// (a misconfigured timeout, the hops through a busy executor, the assembly).
public record PageTimeouts(Duration price, Duration stock, Duration reviews, Duration page) {

    public PageTimeouts {
        requirePositive(price, "price");
        requirePositive(stock, "stock");
        requirePositive(reviews, "reviews");
        requirePositive(page, "page");
    }

    private static void requirePositive(Duration timeout, String name) {
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException(name + " timeout must be positive: " + timeout);
        }
    }
}
