package dev.interview.concurrency.m11.s11;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M11 §11: ThreadLocalMap holds its keys (the ThreadLocal objects) weakly and its values strongly. A ThreadLocal that
// nobody references any more is collected, but its value stays reachable from the thread until the map expunges the
// stale entry, which it does only during a later operation on the same thread's map. Everything runs on one fresh
// thread, so the map under test is that thread's alone. System.gc() is a request the JVM may ignore, so each wait is
// bounded polling, never one call.
class StaleEntryTest {

    private static final Duration GC_BOUND = Duration.ofSeconds(10);
    private static final int MAX_GC_REQUESTS = 20;
    private static final int OTHER_LOCALS = 32; // more than the 2/3 resize threshold of the initial 16-slot table

    @Test
    @DisplayName("M11 §11 · the value of an unreachable ThreadLocal stays reachable from the thread until an expunge")
    void valueOfACollectedThreadLocal_isFreedOnlyAfterTheMapExpungesItsEntry() throws InterruptedException {
        AtomicReference<Observed> observed = new AtomicReference<>();
        Thread worker = Thread.ofPlatform().name("m11-s11-stale").daemon().start(() -> observed.set(observe()));

        assertThat(worker.join(GC_BOUND.multipliedBy(4))).as("worker ended").isTrue();
        assertThat(observed.get()).isEqualTo(new Observed(true, true, true));
    }

    private static Observed observe() {
        References refs = setAValueAndDropTheThreadLocal();
        boolean keyCollected = awaitCleared(refs.key());
        boolean valueStillReachable = !awaitCleared(refs.value()); // the thread's map still holds it strongly

        List<ThreadLocal<String>> others = new ArrayList<>();
        for (int i = 0; i < OTHER_LOCALS; i++) { // set() runs cleanSomeSlots, and rehash() expunges every stale entry
            ThreadLocal<String> other = new ThreadLocal<>();
            other.set("other-" + i);
            others.add(other);
        }
        boolean valueFreedAfterExpunge = awaitCleared(refs.value());
        others.forEach(ThreadLocal::remove);
        return new Observed(keyCollected, valueStillReachable, valueFreedAfterExpunge);
    }

    // In its own method, so no local variable of the caller keeps the ThreadLocal or the value reachable.
    private static References setAValueAndDropTheThreadLocal() {
        ThreadLocal<byte[]> local = new ThreadLocal<>();
        byte[] value = new byte[1024];
        local.set(value);
        return new References(new WeakReference<>(local), new WeakReference<>(value));
    }

    private static boolean awaitCleared(WeakReference<?> reference) {
        long deadline = System.nanoTime() + GC_BOUND.toNanos();
        for (int i = 0; i < MAX_GC_REQUESTS && System.nanoTime() < deadline; i++) {
            if (reference.refersTo(null)) {
                return true;
            }
            System.gc();
        }
        return reference.refersTo(null);
    }

    private record References(WeakReference<ThreadLocal<byte[]>> key, WeakReference<byte[]> value) {}

    private record Observed(boolean keyCollected, boolean valueStillReachable, boolean valueFreedAfterExpunge) {}
}
