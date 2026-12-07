package dev.interview.jvm.m09.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m09.support.Collectable;
import java.lang.ref.WeakReference;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReachabilityTest {

    private static final Duration LIMIT = Duration.ofSeconds(5);
    private static final Duration SHORT_LIMIT = Duration.ofSeconds(1);

    @AfterEach
    void closeSessions() {
        SessionRegistry.close("checkout-42");
    }

    @Test
    @DisplayName("M09 §1 · an object reachable only from a cycle is collected")
    void cycleWithNoPathFromARoot_isCollected() {
        WeakReference<Node> first = cycleOfTwo();

        assertThat(Collectable.awaitCleared(first, LIMIT)).isTrue();
    }

    @Test
    @DisplayName("M09 §1 · an object held by a static field is never collected")
    void objectHeldByAStaticMap_staysUntilRemoved() {
        WeakReference<Object> session = openSession("checkout-42");

        assertThat(Collectable.awaitCleared(session, SHORT_LIMIT)).isFalse();
        assertThat(SessionRegistry.openSessions()).isEqualTo(1);

        SessionRegistry.close("checkout-42");

        assertThat(Collectable.awaitCleared(session, LIMIT)).isTrue();
    }

    @Test
    @DisplayName("M09 §1 · a popped element stays reachable from a stack that does not clear its slot")
    void leakyStack_keepsPoppedElementReachable() {
        LeakyArrayStack<Object> stack = new LeakyArrayStack<>();
        WeakReference<Object> popped = pushThenPop(stack);

        assertThat(Collectable.awaitCleared(popped, SHORT_LIMIT)).isFalse();
        assertThat(stack.size()).isZero(); // the stack itself is still in use here
    }

    @Test
    @DisplayName("M09 §1 · a popped element is collected once the stack clears its slot")
    void clearingStack_releasesPoppedElement() {
        ArrayStack<Object> stack = new ArrayStack<>();
        WeakReference<Object> popped = pushThenPop(stack);

        assertThat(Collectable.awaitCleared(popped, LIMIT)).isTrue();
        assertThat(stack.size()).isZero();
    }

    // Locals of these helpers are gone when they return, so only the references the objects hold keep them alive.
    private static WeakReference<Node> cycleOfTwo() {
        Node a = new Node("a");
        Node b = new Node("b");
        a.linkTo(b);
        b.linkTo(a);
        return new WeakReference<>(a);
    }

    private static WeakReference<Object> openSession(String id) {
        Object session = new Object();
        SessionRegistry.open(id, session);
        return new WeakReference<>(session);
    }

    private static WeakReference<Object> pushThenPop(LeakyArrayStack<Object> stack) {
        stack.push(new Object());
        return new WeakReference<>(stack.pop());
    }

    private static WeakReference<Object> pushThenPop(ArrayStack<Object> stack) {
        stack.push(new Object());
        return new WeakReference<>(stack.pop());
    }
}
