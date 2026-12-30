package dev.interview.concurrency.m13.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Futures created incomplete and completed by code the test controls (M13 §8).
class ManualCompletionTest {

    private static final Duration BOUND = Duration.ofSeconds(10);

    @Test
    @DisplayName("M13 §8 · a manually completed future drives its dependent stages")
    void completionFromAnotherThreadRunsDependents() throws InterruptedException {
        CompletableFuture<String> reply = new CompletableFuture<>();
        CompletableFuture<Integer> length = reply.thenApply(String::length);
        CompletableFuture<String> shout = reply.thenApply(String::toUpperCase);

        Thread callbackThread = Thread.ofPlatform().name("callback-thread").start(() -> reply.complete("pong"));
        assertThat(callbackThread.join(BOUND)).isTrue();

        assertThat(length).isCompletedWithValue(4);
        assertThat(shout).isCompletedWithValue("PONG");
    }

    @Test
    @DisplayName(
            "M13 §8 · only the first completion wins; later complete, completeExceptionally and cancel return false")
    void firstCompletionWins() {
        CompletableFuture<String> future = new CompletableFuture<>();

        assertThat(future.complete("first")).isTrue();
        assertThat(future.complete("second")).isFalse();
        assertThat(future.completeExceptionally(new IllegalStateException("late")))
                .isFalse();
        assertThat(future.cancel(true)).isFalse();

        assertThat(future.join()).isEqualTo("first");
        assertThat(future.state()).isEqualTo(Future.State.SUCCESS);
    }

    @RepeatedTest(20)
    @DisplayName("M13 §8 · when eight threads race to complete one future, exactly one succeeds and its value is kept")
    void racingCompletions() throws InterruptedException {
        CompletableFuture<Integer> future = new CompletableFuture<>();
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger();
        AtomicInteger winningValue = new AtomicInteger(-1);
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            int value = i;
            threads.add(Thread.ofPlatform().start(() -> {
                awaitQuietly(go);
                if (future.complete(value)) {
                    winners.incrementAndGet();
                    winningValue.set(value);
                }
            }));
        }

        go.countDown();
        for (Thread thread : threads) {
            assertThat(thread.join(BOUND)).isTrue();
        }

        assertThat(winners.get()).isEqualTo(1);
        assertThat(future.join()).isBetween(0, 7).isEqualTo(winningValue.get());
    }

    @Test
    @DisplayName("M13 §8 · completedFuture and failedFuture start complete")
    void completedAndFailedFutures() {
        IllegalStateException failure = new IllegalStateException("no stock");
        CompletableFuture<String> done = CompletableFuture.completedFuture("cached");
        CompletableFuture<String> failed = CompletableFuture.failedFuture(failure);

        assertThat(done).isCompletedWithValue("cached");
        assertThat(failed.state()).isEqualTo(Future.State.FAILED);
        assertThat(failed.exceptionNow()).isSameAs(failure);
    }

    @Test
    @DisplayName("M13 §8 · obtrudeValue overwrites a value that dependents may already have used")
    void obtrudeOverwrites() {
        CompletableFuture<String> future = CompletableFuture.completedFuture("original");
        CompletableFuture<Integer> earlyDependent = future.thenApply(String::length);

        future.obtrudeValue("replaced");

        assertThat(future.join()).isEqualTo("replaced");
        assertThat(earlyDependent.join()).isEqualTo("original".length());
    }

    @Test
    @DisplayName("M13 §8 · AsyncQuotes turns a callback into a stage completed with the value or the error")
    void callbackBridge() {
        List<QuoteCallbackApi.Callback> pending = new ArrayList<>();
        AsyncQuotes quotes = new AsyncQuotes((symbol, callback) -> pending.add(callback));

        CompletableFuture<Long> acme = quotes.quote("ACME").toCompletableFuture();
        CompletableFuture<Long> broken = quotes.quote("BRKN").toCompletableFuture();
        assertThat(acme).isNotDone();

        pending.get(0).onQuote(12_050);
        pending.get(1).onError(new IllegalStateException("market closed"));

        assertThat(acme).isCompletedWithValue(12_050L);
        assertThatThrownBy(broken::join)
                .isInstanceOf(CompletionException.class)
                .cause()
                .hasMessage("market closed");
    }

    @Test
    @DisplayName("M13 §8 · minimalCompletionStage refuses complete; toCompletableFuture gives an independent copy")
    void minimalStageCannotBeCompletedByTheCaller() {
        List<QuoteCallbackApi.Callback> pending = new ArrayList<>();
        AsyncQuotes quotes = new AsyncQuotes((symbol, callback) -> pending.add(callback));
        var stage = quotes.quote("ACME");

        CompletableFuture<Long> asFuture = (CompletableFuture<Long>) stage;
        assertThatThrownBy(() -> asFuture.complete(1L)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(asFuture::join).isInstanceOf(UnsupportedOperationException.class);

        CompletableFuture<Long> callersCopy = stage.toCompletableFuture();
        assertThat(callersCopy.complete(1L)).isTrue();

        pending.get(0).onQuote(12_050);
        assertThat(callersCopy.join()).isEqualTo(1L);
        assertThat(stage.toCompletableFuture().join()).isEqualTo(12_050L);
    }

    @Test
    @DisplayName("M13 §8 · copy follows the original, but completing the copy does not touch the original")
    void copyIsDefensive() {
        CompletableFuture<String> original = new CompletableFuture<>();
        CompletableFuture<String> tampered = original.copy();
        CompletableFuture<String> follower = original.copy();
        IllegalStateException failure = new IllegalStateException("down");
        CompletableFuture<String> failingOriginal = new CompletableFuture<>();
        CompletableFuture<String> failingCopy = failingOriginal.copy();

        tampered.complete("forged");
        original.complete("real");
        failingOriginal.completeExceptionally(failure);

        assertThat(original.join()).isEqualTo("real");
        assertThat(follower.join()).isEqualTo("real");
        assertThat(tampered.join()).isEqualTo("forged");
        assertThatThrownBy(failingCopy::join)
                .isInstanceOf(CompletionException.class)
                .cause()
                .isSameAs(failure);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            if (!latch.await(BOUND.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new IllegalStateException("start signal not given within " + BOUND);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
