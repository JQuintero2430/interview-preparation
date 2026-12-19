package dev.interview.concurrency.m11.s11;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M11 §11: InheritableThreadLocal copies the creating thread's values once, in the Thread constructor. Each test orders
// the two threads with latches, futures or join, so the asserted values do not depend on scheduling.
class InheritableThreadLocalTest {

    private static final Duration BOUND = Duration.ofSeconds(5);

    @AfterEach
    void clearTheTestThread() {
        InheritedTenant.clear();
    }

    @Test
    @DisplayName("M11 §11 · InheritableThreadLocal copies at thread creation, not at task submission")
    void pooledThread_keepsTheValueItInheritedWhenItWasCreated() throws Exception {
        InheritedTenant.set("acme");
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            // The pool creates its only worker on the first submit, on this thread, so the worker inherits "acme".
            Optional<String> firstTask = pool.submit(InheritedTenant::current).get(BOUND.toSeconds(), TimeUnit.SECONDS);
            InheritedTenant.set("globex"); // a later request on the submitting thread
            Optional<String> secondTask =
                    pool.submit(InheritedTenant::current).get(BOUND.toSeconds(), TimeUnit.SECONDS);

            assertThat(firstTask).contains("acme");
            assertThat(secondTask).contains("acme"); // not "globex": nothing is copied at submission
        }
    }

    @Test
    @DisplayName("M11 §11 · after creation, parent and child changes are not shared")
    void childCopy_isIndependentOfTheParentAfterCreation() throws InterruptedException {
        InheritedTenant.set("acme");
        CountDownLatch parentChanged = new CountDownLatch(1);
        AtomicReference<Optional<String>> childSaw = new AtomicReference<>();

        Thread child = Thread.ofPlatform().name("m11-s11-child").daemon().start(() -> {
            try {
                if (parentChanged.await(BOUND.toSeconds(), TimeUnit.SECONDS)) {
                    childSaw.set(InheritedTenant.current());
                    InheritedTenant.set("child-only");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        InheritedTenant.set("globex"); // after the child was created
        parentChanged.countDown();

        assertThat(child.join(BOUND)).as("child ended").isTrue();
        assertThat(childSaw.get()).contains("acme");
        assertThat(InheritedTenant.current()).contains("globex");
    }

    @Test
    @DisplayName("M11 §11 · Thread.Builder.inheritInheritableThreadLocals(false) starts the thread without a copy")
    void builderOptOut_childStartsEmpty() throws InterruptedException {
        InheritedTenant.set("acme");
        AtomicReference<Optional<String>> childSaw = new AtomicReference<>();

        Thread child = Thread.ofPlatform()
                .name("m11-s11-no-inherit")
                .daemon()
                .inheritInheritableThreadLocals(false)
                .start(() -> childSaw.set(InheritedTenant.current()));

        assertThat(child.join(BOUND)).as("child ended").isTrue();
        assertThat(childSaw.get()).isEmpty();
    }
}
