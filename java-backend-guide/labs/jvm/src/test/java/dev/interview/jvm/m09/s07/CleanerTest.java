package dev.interview.jvm.m09.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.ref.WeakReference;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CleanerTest {

    private static final Duration LIMIT = Duration.ofSeconds(5);
    private static final Duration SHORT_LIMIT = Duration.ofSeconds(1);

    @Test
    @DisplayName("M09 §7 · a Cleaner action runs once on clean(), however many times close() is called")
    void cleanerAction_runsOnceOnExplicitClose() throws Exception {
        int handle;
        try (TrackedResource resource = new TrackedResource()) {
            handle = resource.handle();
            resource.write((byte) 1);
            resource.close(); // an early close, then the one try-with-resources adds
        }

        assertThat(HandleTable.releaseCount(handle)).isEqualTo(1);
        System.gc();
        assertThat(HandleTable.awaitRelease(handle, SHORT_LIMIT)).isTrue();
        assertThat(HandleTable.releaseCount(handle)).isEqualTo(1);
    }

    @Test
    @DisplayName("M09 §7 · a Cleaner action runs once after the object becomes unreachable, if nobody closed it")
    void cleanerAction_runsAfterTheObjectBecomesUnreachable() throws Exception {
        int handle = openAndForget();

        boolean released = GcPolling.requestGcUntil(millis -> HandleTable.awaitRelease(handle, ms(millis)), LIMIT);

        assertThat(released).isTrue();
        assertThat(HandleTable.releaseCount(handle)).isEqualTo(1);
    }

    @Test
    @DisplayName("M09 §7 · a closed resource refuses further use")
    void closedResource_refusesWrites() {
        TrackedResource resource = new TrackedResource();
        resource.close();

        assertThatThrownBy(() -> resource.write((byte) 1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("handle " + resource.handle() + " is already released");
    }

    @Test
    @DisplayName("M09 §7 · a cleaning action that captures its object never runs (bounded demonstration of the leak)")
    void capturingAction_keepsItsObjectReachable() throws Exception {
        CapturingResource resource = new CapturingResource();
        int handle = resource.handle();
        WeakReference<CapturingResource> watch = new WeakReference<>(resource);
        resource = null;

        boolean released = GcPolling.requestGcUntil(millis -> HandleTable.awaitRelease(handle, ms(millis)), LIMIT);

        // Not run within the bound, and still reachable: the Cleaner reaches the lambda, the lambda reaches this.
        assertThat(released).isFalse();
        assertThat(watch.refersTo(null)).isFalse();
        assertThat(HandleTable.releaseCount(handle)).isZero();

        watch.get().close(); // explicit close still works, which is how such a leak hides in tests
        assertThat(HandleTable.releaseCount(handle)).isEqualTo(1);
    }

    private static int openAndForget() {
        TrackedResource forgotten = new TrackedResource();
        forgotten.write((byte) 1);
        return forgotten.handle(); // no close(): only the Cleaner can release it
    }

    private static Duration ms(long millis) {
        return Duration.ofMillis(millis);
    }
}
