package dev.interview.concurrency.m13.ex2;

import java.time.Duration;
import java.util.Optional;

// The outcome of one optional part (Ex13.2): the live value, or the fallback together with the reason for it.
record PartResult<T>(T value, Optional<Degradation> degradation) {

    static <T> PartResult<T> live(T value) {
        return new PartResult<>(value, Optional.empty());
    }

    static <T> PartResult<T> failed(PagePart part, T fallback, Throwable cause) {
        return new PartResult<>(fallback, Optional.of(Degradation.failed(part, cause)));
    }

    static <T> PartResult<T> timedOut(PagePart part, T fallback, Duration timeout) {
        return new PartResult<>(fallback, Optional.of(Degradation.timedOut(part, timeout)));
    }
}
