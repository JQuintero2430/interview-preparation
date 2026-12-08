package dev.interview.jvm.m09.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.lang.ref.PhantomReference;
import java.lang.ref.ReferenceQueue;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FinalizationTest {

    private static final Duration LIMIT = Duration.ofSeconds(5);

    @Test
    @DisplayName("M09 §7 · finalize runs at most once, even after resurrection")
    void finalize_runsAtMostOnce_evenAfterResurrection() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        dropPhoenix(calls);

        boolean firstCall = GcPolling.requestGcUntil(millis -> awaitCalls(calls, 1, millis), LIMIT);
        assertThat(firstCall).isTrue();

        // The finalizer stored the object in a static field: it is strongly reachable again.
        Phoenix resurrected = Phoenix.takeSaved();
        assertThat(resurrected).isNotNull();

        // Drop it a second time and wait until it is phantom reachable: finalized and reachable in no other way.
        ReferenceQueue<Phoenix> queue = new ReferenceQueue<>();
        PhantomReference<Phoenix> phantom = new PhantomReference<>(resurrected, queue);
        resurrected = null;
        boolean reclaimable = GcPolling.requestGcUntil(millis -> queue.remove(millis) == phantom, LIMIT);

        assertThat(reclaimable).isTrue();
        assertThat(calls.get()).isEqualTo(1);
        assertThat(Phoenix.takeSaved()).isNull();
    }

    @Test
    @DisplayName("M09 §7 · a phantom reference to an object with a finalizer is enqueued only after finalize has run")
    void phantomReference_isEnqueuedOnlyAfterFinalization() throws Exception {
        CountDownLatch finalized = new CountDownLatch(1);
        ReferenceQueue<CountingFinalizer> queue = new ReferenceQueue<>();
        PhantomReference<CountingFinalizer> phantom = new PhantomReference<>(new CountingFinalizer(finalized), queue);

        boolean enqueued = GcPolling.requestGcUntil(millis -> queue.remove(millis) == phantom, LIMIT);

        assertThat(enqueued).isTrue();
        assertThat(finalized.getCount()).isZero();
    }

    @Test
    @DisplayName("M09 §7 · with --finalization=disabled no finalizer runs and there is no Finalizer thread")
    void disabledFinalization_runsNoFinalizer() throws Exception {
        var enabled = ChildJvm.run(FinalizationProbe.class.getName(), List.of("-Xmx64m"), List.of());
        var disabled = ChildJvm.run(
                FinalizationProbe.class.getName(), List.of("-Xmx64m", "--finalization=disabled"), List.of());

        assertThat(enabled.lines()).containsExactly("finalized=true", "finalizer thread=true");
        assertThat(disabled.lines()).containsExactly("finalized=false", "finalizer thread=false");
    }

    private static void dropPhoenix(AtomicInteger calls) {
        new Phoenix(calls);
    }

    private static boolean awaitCalls(AtomicInteger calls, int expected, long millis) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (calls.get() < expected && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        return calls.get() >= expected;
    }
}
