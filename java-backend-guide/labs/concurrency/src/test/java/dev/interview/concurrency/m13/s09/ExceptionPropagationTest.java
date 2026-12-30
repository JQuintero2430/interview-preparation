package dev.interview.concurrency.m13.s09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// How a failure travels down a chain, and what each handler sees and returns (M13 §9).
class ExceptionPropagationTest {

    private static final Duration BOUND = Duration.ofSeconds(10);

    @Test
    @DisplayName("M13 §9 · a failure skips thenApply stages and exceptionally receives a CompletionException wrapping"
            + " the cause")
    void failureSkipsStages() {
        IllegalStateException failure = new IllegalStateException("pricing down");
        AtomicInteger stagesRun = new AtomicInteger();
        AtomicReference<Throwable> seen = new AtomicReference<>();

        CompletableFuture<Integer> result = CompletableFuture.<Integer>supplyAsync(() -> {
                    throw failure;
                })
                .thenApply(cents -> cents + stagesRun.incrementAndGet())
                .thenApply(cents -> cents * stagesRun.incrementAndGet())
                .exceptionally(error -> {
                    seen.set(error);
                    return -1;
                });

        assertThat(result).succeedsWithin(BOUND).isEqualTo(-1);
        assertThat(stagesRun).hasValue(0);
        assertThat(seen.get()).isExactlyInstanceOf(CompletionException.class);
        assertThat(seen.get().getCause()).isSameAs(failure);
    }

    @Test
    @DisplayName("M13 §9 · exceptionally attached to the failed future itself receives the exception unwrapped")
    void exceptionallyOnTheSourceSeesTheRawException() {
        IllegalStateException failure = new IllegalStateException("pricing down");
        CompletableFuture<Integer> source = new CompletableFuture<>();
        AtomicReference<Throwable> direct = new AtomicReference<>();
        AtomicReference<Throwable> afterAStage = new AtomicReference<>();
        source.exceptionally(error -> {
            direct.set(error);
            return 0;
        });
        source.thenApply(cents -> cents).exceptionally(error -> {
            afterAStage.set(error);
            return 0;
        });

        source.completeExceptionally(failure);

        assertThat(direct.get()).isSameAs(failure);
        assertThat(afterAStage.get())
                .isExactlyInstanceOf(CompletionException.class)
                .hasCause(failure);
        assertThat(Failures.unwrap(direct.get())).isSameAs(failure);
        assertThat(Failures.unwrap(afterAStage.get())).isSameAs(failure);
    }

    @Test
    @DisplayName("M13 §9 · a CompletionException thrown by a stage is stored as it is, not wrapped again")
    void completionExceptionIsNotWrappedTwice() {
        CompletionException thrown = new CompletionException(new IllegalArgumentException("bad sku"));
        CompletableFuture<String> future = CompletableFuture.supplyAsync(() -> {
            throw thrown;
        });

        AtomicReference<Throwable> stored = new AtomicReference<>();
        future.exceptionally(error -> {
            stored.set(error);
            return null;
        });

        assertThat(future).failsWithin(BOUND);
        assertThat(stored.get()).isSameAs(thrown);
        assertThatThrownBy(future::join).isSameAs(thrown);
        // exceptionNow() and get() both look through the CompletionException to its cause.
        assertThat(future.exceptionNow()).isSameAs(thrown.getCause());
        assertThatThrownBy(future::get)
                .isExactlyInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("bad sku");
    }

    @Test
    @DisplayName("M13 §9 · exceptionally later in the chain catches a failure from any earlier stage")
    void exceptionallyCatchesAnyEarlierStage() {
        CompletableFuture<String> result = CompletableFuture.completedFuture("sku-1")
                .thenApply(sku -> {
                    throw new IllegalArgumentException("unknown " + sku);
                })
                .thenApply(Object::toString)
                .thenApply(String::length)
                .thenApply(length -> "length " + length)
                .exceptionally(
                        error -> "fallback after " + Failures.unwrap(error).getMessage());

        assertThat(result.join()).isEqualTo("fallback after unknown sku-1");
    }

    @Test
    @DisplayName("M13 §9 · handle sees either the result or the exception and replaces both")
    void handleSeesBoth() {
        CompletableFuture<String> success = CompletableFuture.completedFuture(1_250)
                .handle((cents, error) -> error == null ? "price " + cents : "unavailable");
        CompletableFuture<String> failure = CompletableFuture.<Integer>failedFuture(new IllegalStateException("down"))
                .thenApply(cents -> cents * 2)
                .handle((cents, error) -> error == null
                        ? "price " + cents
                        : "unavailable: " + error.getClass().getSimpleName() + " caused by "
                                + error.getCause().getMessage());

        assertThat(success.join()).isEqualTo("price 1250");
        assertThat(failure.join()).isEqualTo("unavailable: CompletionException caused by down");
        assertThat(failure.isCompletedExceptionally()).isFalse();
    }

    @Test
    @DisplayName("M13 §9 · whenComplete passes the original outcome through")
    void whenCompletePassesThrough() {
        AtomicReference<String> log = new AtomicReference<>();
        IllegalStateException failure = new IllegalStateException("down");

        CompletableFuture<Integer> success = CompletableFuture.completedFuture(7)
                .whenComplete((value, error) -> log.set("value " + value + ", error " + error));
        CompletableFuture<Integer> failed = CompletableFuture.<Integer>failedFuture(failure)
                .whenComplete((value, error) -> log.set("value " + value + ", error " + error));

        assertThat(success.join()).isEqualTo(7);
        assertThat(failed).isCompletedExceptionally();
        assertThatThrownBy(failed::join)
                .isExactlyInstanceOf(CompletionException.class)
                .hasCause(failure);
        assertThat(log.get()).isEqualTo("value null, error java.lang.IllegalStateException: down");
    }

    @Test
    @DisplayName("M13 §9 · an exception thrown inside whenComplete replaces a success but is only suppressed on a"
            + " failure")
    void exceptionInsideWhenComplete() {
        IllegalStateException original = new IllegalStateException("down");
        IllegalArgumentException fromTheAction = new IllegalArgumentException("logging failed");

        CompletableFuture<Integer> afterSuccess = CompletableFuture.completedFuture(7)
                .whenComplete((value, error) -> {
                    throw fromTheAction;
                });
        CompletableFuture<Integer> afterFailure = CompletableFuture.<Integer>failedFuture(original)
                .whenComplete((value, error) -> {
                    throw fromTheAction;
                });

        assertThatThrownBy(afterSuccess::join).hasCause(fromTheAction);
        assertThatThrownBy(afterFailure::join).hasCause(original);
        assertThat(original.getSuppressed()).containsExactly(fromTheAction);
    }

    @Test
    @DisplayName("M13 §9 · exceptionallyCompose recovers with another asynchronous call")
    void exceptionallyCompose() {
        CompletableFuture<String> primary = CompletableFuture.failedFuture(new IllegalStateException("primary down"));

        CompletableFuture<String> answer = primary.exceptionallyCompose(
                error -> CompletableFuture.supplyAsync(() -> "from replica after " + error.getMessage()));

        assertThat(answer).succeedsWithin(BOUND).isEqualTo("from replica after primary down");
    }

    @Test
    @DisplayName("M13 §9 · Failures.unwrap looks through CompletionException and ExecutionException")
    void unwrap() {
        IllegalStateException cause = new IllegalStateException("down");

        assertThat(Failures.unwrap(new CompletionException(new ExecutionException(cause))))
                .isSameAs(cause);
        assertThat(Failures.unwrap(cause)).isSameAs(cause);
        CompletionException withoutCause = new CompletionException("no cause", null);
        assertThat(Failures.unwrap(withoutCause)).isSameAs(withoutCause);
    }
}
