package dev.interview.concurrency.m13.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Composition methods on futures completed by hand, so every ordering is chosen by the test (M13 §8).
class CompositionTest {

    private static CompletableFuture<Integer> lookUpScore(String user) {
        return CompletableFuture.completedFuture(user.length() * 10);
    }

    @Test
    @DisplayName(
            "M13 §8 · thenApply transforms, thenCompose flattens a stage-returning function, thenApply of the same function nests")
    void applyVsCompose() {
        CompletableFuture<String> user = CompletableFuture.completedFuture("ada");
        Function<String, CompletableFuture<Integer>> scoreOf = CompositionTest::lookUpScore;

        CompletableFuture<Integer> length = user.thenApply(String::length);
        CompletableFuture<Integer> flat = user.thenCompose(scoreOf);
        CompletableFuture<CompletableFuture<Integer>> nested = user.thenApply(scoreOf);

        assertThat(length.join()).isEqualTo(3);
        assertThat(flat.join()).isEqualTo(30);
        assertThat(nested.join()).isInstanceOf(CompletableFuture.class);
        assertThat(nested.join().join()).isEqualTo(30);
    }

    @Test
    @DisplayName("M13 §8 · every stage method returns a new future and leaves its source unchanged")
    void eachStageIsANewFuture() {
        CompletableFuture<String> source = new CompletableFuture<>();
        CompletableFuture<Integer> length = source.thenApply(String::length);
        CompletableFuture<String> upper = source.thenApply(String::toUpperCase);

        assertThat(length).isNotSameAs(source);
        assertThat(source.getNumberOfDependents()).isEqualTo(2);

        source.complete("ada");

        assertThat(source.join()).isEqualTo("ada");
        assertThat(length.join()).isEqualTo(3);
        assertThat(upper.join()).isEqualTo("ADA");
    }

    @Test
    @DisplayName("M13 §8 · thenAccept and thenRun complete with null after their action has run")
    void acceptAndRunCompleteWithNull() {
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        CompletableFuture<String> source = new CompletableFuture<>();

        CompletableFuture<Void> accepted = source.thenAccept(seen::add);
        CompletableFuture<Void> ran = accepted.thenRun(() -> seen.add("done"));
        assertThat(seen).isEmpty();

        source.complete("value");

        assertThat(accepted.join()).isNull();
        assertThat(ran.join()).isNull();
        assertThat(seen).containsExactly("value", "done");
    }

    @Test
    @DisplayName("M13 §8 · thenCombine waits for both and combines their results")
    void combineWaitsForBoth() {
        CompletableFuture<Integer> price = new CompletableFuture<>();
        CompletableFuture<Integer> quantity = new CompletableFuture<>();
        CompletableFuture<Integer> total = price.thenCombine(quantity, (p, q) -> p * q);

        price.complete(250);
        assertThat(total).isNotDone();

        quantity.complete(4);
        assertThat(total.join()).isEqualTo(1_000);
    }

    @Test
    @DisplayName("M13 §8 · thenAcceptBoth and runAfterBoth also wait for both inputs")
    void acceptBothAndRunAfterBoth() {
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        CompletableFuture<String> left = new CompletableFuture<>();
        CompletableFuture<String> right = new CompletableFuture<>();
        CompletableFuture<Void> both = left.thenAcceptBoth(right, (l, r) -> seen.add(l + "+" + r));
        CompletableFuture<Void> after = left.runAfterBoth(right, () -> seen.add("after"));

        left.complete("l");
        assertThat(both).isNotDone();
        assertThat(after).isNotDone();

        right.complete("r");
        assertThat(both.join()).isNull();
        assertThat(after.join()).isNull();
        assertThat(seen).containsExactlyInAnyOrder("l+r", "after");
    }

    @Test
    @DisplayName("M13 §8 · applyToEither and acceptEither use the input that completes first")
    void eitherUsesTheFirstCompleted() {
        CompletableFuture<String> primary = new CompletableFuture<>();
        CompletableFuture<String> replica = new CompletableFuture<>();
        CompletableFuture<String> answer = primary.applyToEither(replica, String::toUpperCase);
        List<String> accepted = Collections.synchronizedList(new ArrayList<>());
        CompletableFuture<Void> logged = primary.acceptEither(replica, accepted::add);

        replica.complete("from replica");
        primary.complete("from primary");

        assertThat(answer.join()).isEqualTo("FROM REPLICA");
        assertThat(logged.join()).isNull();
        assertThat(accepted).containsExactly("from replica");
    }

    @Test
    @DisplayName("M13 §8 · thenCompose with a function that returns null fails the stage with a NullPointerException")
    void composeWithNullStageFails() {
        CompletableFuture<String> user = CompletableFuture.completedFuture("ada");

        CompletableFuture<Integer> broken = user.thenCompose(u -> null);

        assertThat(broken).isCompletedExceptionally();
        assertThatThrownBy(broken::join)
                .isInstanceOf(CompletionException.class)
                .cause()
                .isInstanceOf(NullPointerException.class);
    }
}
