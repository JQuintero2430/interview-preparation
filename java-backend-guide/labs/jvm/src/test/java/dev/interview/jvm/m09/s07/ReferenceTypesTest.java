package dev.interview.jvm.m09.s07;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.ref.PhantomReference;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.SoftReference;
import java.lang.ref.WeakReference;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReferenceTypesTest {

    private static final Duration LIMIT = Duration.ofSeconds(5);

    @Test
    @DisplayName("M09 §7 · a weak reference is cleared and enqueued once its referent is only weakly reachable")
    void weakReference_isClearedAndEnqueued() throws Exception {
        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        Object referent = new Object();
        WeakReference<Object> weak = new WeakReference<>(referent, queue);

        System.gc();
        assertThat(weak.refersTo(referent)).isTrue(); // strongly reachable: never cleared
        assertThat(queue.poll()).isNull();

        referent = null; // now only the weak reference reaches it
        boolean enqueued = GcPolling.requestGcUntil(millis -> queue.remove(millis) == weak, LIMIT);

        assertThat(enqueued).isTrue();
        assertThat(weak.get()).isNull();
    }

    @Test
    @DisplayName("M09 §7 · PhantomReference.get always returns null, even while the referent is strongly reachable")
    void phantomReference_getAlwaysReturnsNull() {
        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        Object referent = new Object();
        PhantomReference<Object> phantom = new PhantomReference<>(referent, queue);

        assertThat(phantom.get()).isNull();
        assertThat(phantom.refersTo(referent)).isTrue();
        Reference.reachabilityFence(referent);
    }

    @Test
    @DisplayName("M09 §7 · a soft reference to a strongly reachable object is never cleared")
    void softReference_toAStronglyReachableObject_staysSet() {
        byte[] referent = new byte[1024];
        SoftReference<byte[]> soft = new SoftReference<>(referent);

        for (int i = 0; i < 3; i++) {
            System.gc();
        }

        assertThat(soft.refersTo(referent)).isTrue();
        Reference.reachabilityFence(referent);
    }
}
