package dev.interview.concurrency.m11.s11;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.MessageDigest;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M11 §11: what a ThreadLocal gives each thread. Every test runs its other thread to completion with join, so the
// assertions read values the other thread wrote before it ended (Thread.join happens-before, JLS §17.4.5).
class ThreadLocalBasicsTest {

    private static final Duration BOUND = Duration.ofSeconds(5);

    @AfterEach
    void clearTheTestThread() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("M11 §11 · each thread sees its own value")
    void eachThreadSeesItsOwnValue() throws InterruptedException {
        TenantContext.set("acme");
        AtomicReference<Optional<String>> seenByOther = new AtomicReference<>();
        AtomicReference<Optional<String>> otherAfterItsSet = new AtomicReference<>();

        Thread other = Thread.ofPlatform().name("m11-s11-other").daemon().start(() -> {
            seenByOther.set(TenantContext.current()); // this thread never set a value
            TenantContext.set("globex");
            otherAfterItsSet.set(TenantContext.current());
        });

        assertThat(other.join(BOUND)).as("other thread ended").isTrue();
        assertThat(seenByOther.get()).isEmpty();
        assertThat(otherAfterItsSet.get()).contains("globex");
        assertThat(TenantContext.current()).contains("acme"); // the other thread's set did not touch this thread
    }

    @Test
    @DisplayName("M11 §11 · withInitial creates one instance per thread, on that thread's first get")
    void withInitial_oneInstancePerThread() throws InterruptedException {
        MessageDigest mine = PerThreadDigest.current();
        AtomicReference<MessageDigest> others = new AtomicReference<>();

        Thread other =
                Thread.ofPlatform().name("m11-s11-digest").daemon().start(() -> others.set(PerThreadDigest.current()));

        assertThat(other.join(BOUND)).as("other thread ended").isTrue();
        assertThat(PerThreadDigest.current()).isSameAs(mine);
        assertThat(others.get()).isNotNull().isNotSameAs(mine);
        assertThat(PerThreadDigest.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    @DisplayName("M11 §11 · after remove, the next get runs the initial value again")
    void remove_thenGet_reinitializes() {
        AtomicInteger created = new AtomicInteger();
        ThreadLocal<Integer> local = ThreadLocal.withInitial(created::incrementAndGet);

        int first = local.get();
        int again = local.get();
        local.remove();
        int afterRemove = local.get();

        assertThat(first).isEqualTo(1);
        assertThat(again).isEqualTo(1);
        assertThat(afterRemove).isEqualTo(2);
        local.remove();
    }
}
