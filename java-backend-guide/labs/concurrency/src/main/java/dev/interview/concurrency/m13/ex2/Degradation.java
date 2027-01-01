package dev.interview.concurrency.m13.ex2;

import java.time.Duration;
import java.util.Objects;

// One optional part the page was served without (Ex13.2): which part, whether its call failed or ran out of time,
// and a detail for the log line.
public record Degradation(PagePart part, Kind kind, String detail) {

    public enum Kind {
        FAILED,
        TIMED_OUT
    }

    public Degradation {
        Objects.requireNonNull(part);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(detail);
    }

    static Degradation failed(PagePart part, Throwable cause) {
        return new Degradation(part, Kind.FAILED, cause.toString());
    }

    static Degradation timedOut(PagePart part, Duration timeout) {
        return new Degradation(part, Kind.TIMED_OUT, "no answer within " + timeout);
    }
}
