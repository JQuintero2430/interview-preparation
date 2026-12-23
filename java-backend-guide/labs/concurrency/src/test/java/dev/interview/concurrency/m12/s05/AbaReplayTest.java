package dev.interview.concurrency.m12.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M12 §5: the ABA problem made deterministic. One thread plays both parts: it starts a pop as the "slow" thread
// (readTop), then pops and pushes as the "fast" thread, then finishes the slow pop (tryComplete). No race is needed,
// because the interleaving is written down step by step; the concurrent test only checks the stamped stack's
// invariant, never that ABA happens.
class AbaReplayTest {

    @Test
    @DisplayName("M12 §5 · a recycled node makes a plain CAS succeed after A to B to A")
    void plainTopIsFooledByARecycledNode() {
        RecyclingStack<String> stack = filledWithAbc(RecyclingStack.withPlainTop());

        RecyclingStack.PendingPop<String> slow = stack.readTop(); // slow thread: top is A, below it B

        assertThat(stack.pop()).isEqualTo("A"); // fast thread: A's node goes to the pool
        assertThat(stack.pop()).isEqualTo("B"); // B's node goes to the pool
        stack.push("D"); // reuses A's node: the top is the same node again, now holding D
        assertThat(stack.contents(5)).containsExactly("D", "C");

        assertThat(stack.tryComplete(slow)).isTrue(); // the CAS sees "same node on top" and succeeds
        assertThat(slow.value()).isEqualTo("A"); // A is handed out a second time
        assertThat(stack.contents(5)).containsExactly("B", "C"); // B, already popped, is back; D is lost

        stack.push("E"); // reuses B's node, which is also the current top: its next now points to itself
        assertThat(stack.contents(5)).containsExactly("E", "E", "E", "E", "E");
    }

    @Test
    @DisplayName("M12 §5 · AtomicStampedReference rejects the stale stamp")
    void stampedTopRejectsTheStaleView() {
        RecyclingStack<String> stack = filledWithAbc(RecyclingStack.withStampedTop());

        RecyclingStack.PendingPop<String> slow = stack.readTop(); // top is A at stamp 3 (three pushes)
        assertThat(slow.seen().stamp()).isEqualTo(3);

        stack.pop();
        stack.pop();
        stack.push("D"); // same node on top again, but at stamp 6
        assertThat(stack.readTop().seen().node()).isSameAs(slow.seen().node());
        assertThat(stack.readTop().seen().stamp()).isEqualTo(6);

        assertThat(stack.tryComplete(slow)).isFalse(); // node matches, stamp does not
        assertThat(stack.contents(5)).containsExactly("D", "C");
        assertThat(stack.pop()).isEqualTo("D"); // a fresh pop reads again and succeeds
        assertThat(stack.pop()).isEqualTo("C");
        assertThat(stack.pop()).isNull();
    }

    @RepeatedTest(20)
    @DisplayName("M12 §5 · a stamped stack with recycled nodes loses and duplicates nothing under 4 threads")
    void stampedStackKeepsEveryValueUnderContention() throws InterruptedException {
        int threads = 4;
        int perThread = 2_000;
        RecyclingStack<Integer> stack = RecyclingStack.withStampedTop();
        AtomicInteger nextValue = new AtomicInteger();
        Set<Integer> popped = ConcurrentHashMap.newKeySet();
        AtomicInteger duplicatesOrMisses = new AtomicInteger();

        // Each thread pushes before it pops, so the stack is never empty when a pop starts its linearization.
        Threads.runConcurrently(threads, () -> {
            for (int i = 0; i < perThread; i++) {
                stack.push(nextValue.getAndIncrement());
                Integer value = stack.pop();
                if (value == null || !popped.add(value)) {
                    duplicatesOrMisses.incrementAndGet();
                }
            }
        });

        assertThat(duplicatesOrMisses.get()).isZero();
        assertThat(popped).hasSize(threads * perThread);
        assertThat(stack.pop()).isNull();
    }

    private static RecyclingStack<String> filledWithAbc(RecyclingStack<String> stack) {
        for (String value : List.of("C", "B", "A")) {
            stack.push(value);
        }
        assertThat(stack.contents(5)).containsExactly("A", "B", "C");
        return stack;
    }
}
