package dev.interview.concurrency.m13.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// How each way of reading a CompletableFuture reports a value, a failure and "not yet" (M13 §8).
class JoinVsGetTest {

    private static final Duration BOUND = Duration.ofSeconds(10);

    @Test
    @DisplayName("M13 §8 · join throws CompletionException and get throws ExecutionException for the same failure")
    void joinVsGetOnAFailedSupplier() {
        IllegalStateException failure = new IllegalStateException("catalog down");
        CompletableFuture<String> future = CompletableFuture.supplyAsync(() -> {
            throw failure;
        });
        assertThat(future).failsWithin(BOUND);

        assertThatThrownBy(future::join)
                .isExactlyInstanceOf(CompletionException.class)
                .cause()
                .isSameAs(failure);
        assertThatThrownBy(future::get)
                .isExactlyInstanceOf(ExecutionException.class)
                .cause()
                .isSameAs(failure);
    }

    @Test
    @DisplayName(
            "M13 §8 · after completeExceptionally, join wraps the exception in CompletionException and get in ExecutionException")
    void joinVsGetAfterCompleteExceptionally() {
        IllegalStateException failure = new IllegalStateException("rejected");
        CompletableFuture<String> future = new CompletableFuture<>();
        future.completeExceptionally(failure);

        assertThatThrownBy(future::join)
                .isExactlyInstanceOf(CompletionException.class)
                .cause()
                .isSameAs(failure);
        assertThatThrownBy(future::get)
                .isExactlyInstanceOf(ExecutionException.class)
                .cause()
                .isSameAs(failure);
        assertThat(future.exceptionNow()).isSameAs(failure);
    }

    @Test
    @DisplayName(
            "M13 §8 · getNow returns the fallback while incomplete, the value once complete, and throws once failed")
    void getNow() {
        CompletableFuture<String> future = new CompletableFuture<>();
        assertThat(future.getNow("not yet")).isEqualTo("not yet");

        future.complete("value");
        assertThat(future.getNow("not yet")).isEqualTo("value");

        CompletableFuture<String> failed = CompletableFuture.failedFuture(new IllegalStateException("boom"));
        assertThatThrownBy(() -> failed.getNow("not yet")).isInstanceOf(CompletionException.class);
    }

    @Test
    @DisplayName("M13 §8 · resultNow and exceptionNow never wait: they throw IllegalStateException in the wrong state")
    void resultNowAndExceptionNow() {
        CompletableFuture<String> pending = new CompletableFuture<>();
        assertThat(pending.state()).isEqualTo(Future.State.RUNNING);
        assertThatThrownBy(pending::resultNow).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(pending::exceptionNow).isInstanceOf(IllegalStateException.class);

        pending.complete("value");
        assertThat(pending.resultNow()).isEqualTo("value");
        assertThatThrownBy(pending::exceptionNow).isInstanceOf(IllegalStateException.class);

        CompletableFuture<String> failed = CompletableFuture.failedFuture(new IllegalStateException("boom"));
        assertThatThrownBy(failed::resultNow).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("M13 §8 · get with a timeout throws TimeoutException and leaves the future incomplete")
    void timedGet() {
        CompletableFuture<String> pending = new CompletableFuture<>();

        assertThatThrownBy(() -> pending.get(50, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
        assertThat(pending).isNotDone();
    }
}
