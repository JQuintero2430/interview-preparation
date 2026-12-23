package dev.interview.concurrency.m12.s06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.invoke.VarHandle.AccessMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M12 §6: field VarHandles: atomic updates in place, what findVarHandle checks, and which access modes a field allows.
class FieldHandleTest {

    static final class Probe {
        volatile int count;
        int plain;
        String name;
        final String id = "order-1";
    }

    private static final VarHandle COUNT = handle("count", int.class);
    private static final VarHandle PLAIN = handle("plain", int.class);
    private static final VarHandle NAME = handle("name", String.class);
    private static final VarHandle ID = handle("id", String.class);

    private static VarHandle handle(String field, Class<?> type) {
        try {
            return MethodHandles.lookup().findVarHandle(Probe.class, field, type);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @RepeatedTest(20)
    @DisplayName("M12 §6 · a VarHandle compareAndSet on a volatile int field updates it atomically")
    void compareAndSetLoopCountsEveryIncrement() throws InterruptedException {
        Probe probe = new Probe();

        Threads.runConcurrently(4, () -> {
            for (int i = 0; i < 10_000; i++) {
                int current;
                do {
                    current = (int) COUNT.getVolatile(probe);
                } while (!COUNT.compareAndSet(probe, current, current + 1));
            }
        });

        assertThat(probe.count).isEqualTo(40_000);
    }

    @RepeatedTest(20)
    @DisplayName("M12 §6 · CacheEntry.recordHit from 4 threads counts every hit")
    void cacheEntryCountsEveryHit() throws InterruptedException {
        CacheEntry entry = new CacheEntry("sku-42", "{\"price\":10}");

        Threads.runConcurrently(4, () -> {
            for (int i = 0; i < 10_000; i++) {
                entry.recordHit();
            }
        });

        assertThat(entry.hits()).isEqualTo(40_000);
        assertThat(entry.recordHit()).isEqualTo(40_001);
    }

    @Test
    @DisplayName("M12 §6 · findVarHandle accepts a field that is not volatile, unlike a field updater")
    void acceptsANonVolatileField() {
        Probe probe = new Probe();

        assertThat(PLAIN.compareAndSet(probe, 0, 7)).isTrue();
        assertThat(probe.plain).isEqualTo(7);
    }

    @Test
    @DisplayName("M12 §6 · findVarHandle needs the field's exact type")
    void needsTheExactFieldType() {
        assertThatThrownBy(() -> MethodHandles.lookup().findVarHandle(Probe.class, "count", long.class))
                .isInstanceOf(NoSuchFieldException.class);
    }

    @Test
    @DisplayName("M12 §6 · findVarHandle on a final field gives read-only access")
    void finalFieldIsReadOnly() {
        Probe probe = new Probe();

        assertThat((String) ID.get(probe)).isEqualTo("order-1");
        assertThat(ID.isAccessModeSupported(AccessMode.SET)).isFalse();
        assertThatThrownBy(() -> ID.set(probe, "order-2"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("set");
        assertThatThrownBy(() -> {
                    boolean swapped = ID.compareAndSet(probe, "order-1", "order-2");
                })
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("compareAndSet");
    }

    @Test
    @DisplayName("M12 §6 · numeric access modes are unsupported on a reference field")
    void numericModesNeedANumericField() {
        Probe probe = new Probe();

        assertThat(NAME.isAccessModeSupported(AccessMode.GET_AND_ADD)).isFalse();
        assertThat(COUNT.isAccessModeSupported(AccessMode.GET_AND_ADD)).isTrue();
        assertThatThrownBy(() -> {
                    Object previous = NAME.getAndAdd(probe, "x");
                })
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("getAndAdd");
    }

    @Test
    @DisplayName("M12 §6 · access mode methods cannot be called through reflection")
    void accessModeMethodsAreNotReflectivelyCallable() throws NoSuchMethodException {
        var get = VarHandle.class.getMethod("get", Object[].class);

        assertThatThrownBy(() -> get.invoke(COUNT, (Object) new Object[] {new Probe()}))
                .cause()
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("VarHandle access mode methods cannot be invoked reflectively");
    }
}
