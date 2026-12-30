package dev.interview.concurrency.m13.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// allOf and anyOf on inputs completed by hand in an order the test chooses (M13 §8).
class AllOfAnyOfTest {

    @Test
    @DisplayName("M13 §8 · allOf completes after every input and its join returns null")
    void allOfWaitsForEveryInput() {
        CompletableFuture<String> a = new CompletableFuture<>();
        CompletableFuture<String> b = new CompletableFuture<>();
        CompletableFuture<String> c = new CompletableFuture<>();
        CompletableFuture<Void> all = CompletableFuture.allOf(a, b, c);

        a.complete("a");
        c.complete("c");
        assertThat(all).isNotDone();

        b.complete("b");
        assertThat(all.join()).isNull();
        assertThat(List.of(a.join(), b.join(), c.join())).containsExactly("a", "b", "c");
    }

    @Test
    @DisplayName("M13 §8 · allOf does not fail fast: after one input fails it still waits for the others, then fails")
    void allOfWaitsEvenAfterAFailure() {
        CompletableFuture<String> a = new CompletableFuture<>();
        CompletableFuture<String> b = new CompletableFuture<>();
        CompletableFuture<Void> all = CompletableFuture.allOf(a, b);
        IllegalStateException failure = new IllegalStateException("pricing down");

        a.completeExceptionally(failure);
        assertThat(all).isNotDone();

        b.complete("b");
        assertThat(all).isCompletedExceptionally();
        assertThatThrownBy(all::join)
                .isInstanceOf(CompletionException.class)
                .cause()
                .isSameAs(failure);
    }

    @Test
    @DisplayName("M13 §8 · allOf of nothing is already complete; anyOf of nothing never completes")
    void emptyInputs() {
        assertThat(CompletableFuture.allOf().join()).isNull();
        assertThat(CompletableFuture.anyOf()).isNotDone();
    }

    @Test
    @DisplayName("M13 §8 · Futures.allAsList returns the results in input order")
    void allAsListKeepsInputOrder() {
        CompletableFuture<Integer> first = new CompletableFuture<>();
        CompletableFuture<Integer> second = new CompletableFuture<>();
        CompletableFuture<List<Integer>> both = Futures.allAsList(List.of(first, second));

        second.complete(2);
        assertThat(both).isNotDone();
        first.complete(1);

        assertThat(both.join()).containsExactly(1, 2);
    }

    @Test
    @DisplayName("M13 §8 · anyOf completes with the first completed input, typed as Object")
    void anyOfTakesTheFirstCompletion() {
        CompletableFuture<String> slow = new CompletableFuture<>();
        CompletableFuture<Integer> fast = new CompletableFuture<>();
        CompletableFuture<Object> any = CompletableFuture.anyOf(slow, fast);

        fast.complete(42);
        slow.complete("late");

        assertThat(any.join()).isEqualTo(42);
    }

    @Test
    @DisplayName("M13 §8 · anyOf completes with the first completed input, including a failure")
    void anyOfTakesTheFirstFailureToo() {
        CompletableFuture<String> healthy = new CompletableFuture<>();
        CompletableFuture<String> broken = new CompletableFuture<>();
        CompletableFuture<Object> any = CompletableFuture.anyOf(healthy, broken);
        IllegalStateException failure = new IllegalStateException("replica down");

        broken.completeExceptionally(failure);
        healthy.complete("ok");

        assertThatThrownBy(any::join)
                .isInstanceOf(CompletionException.class)
                .cause()
                .isSameAs(failure);
    }

    @Test
    @DisplayName("M13 §8 · anyOf with an input that is already complete returns a completed future at once")
    void anyOfWithACompletedInput() {
        CompletableFuture<String> pending = new CompletableFuture<>();
        CompletableFuture<Object> any = CompletableFuture.anyOf(pending, CompletableFuture.completedFuture("cached"));

        assertThat(any).isCompletedWithValue("cached");
        assertThat(pending).isNotDone();
    }
}
