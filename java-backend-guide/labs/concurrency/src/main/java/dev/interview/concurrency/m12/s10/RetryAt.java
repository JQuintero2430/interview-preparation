package dev.interview.concurrency.m12.s10;

import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

// M12 §10: a delivery retry that becomes due at a point in time, for a DelayQueue. getDelay is computed from the clock
// on every call, because the queue asks again each time it looks at the head; a fixed delay captured at creation would
// never reach zero. The clock is a parameter so tests can move time by hand (production passes System::nanoTime).
public record RetryAt(String messageId, long dueAtNanos, LongSupplier clock) implements Delayed {

    public static RetryAt after(String messageId, long delayNanos, LongSupplier clock) {
        return new RetryAt(messageId, clock.getAsLong() + delayNanos, clock);
    }

    @Override
    public long getDelay(TimeUnit unit) {
        return unit.convert(dueAtNanos - clock.getAsLong(), TimeUnit.NANOSECONDS);
    }

    // Earlier due time first; ties broken by id, so two retries due at the same instant are both kept in order.
    @Override
    public int compareTo(Delayed other) {
        if (other instanceof RetryAt retry) {
            int byTime = Long.compare(dueAtNanos, retry.dueAtNanos);
            return byTime != 0 ? byTime : messageId.compareTo(retry.messageId);
        }
        return Long.compare(getDelay(TimeUnit.NANOSECONDS), other.getDelay(TimeUnit.NANOSECONDS));
    }
}
