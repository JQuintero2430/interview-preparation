package dev.interview.concurrency.m12.s06;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §6: which machinery the JDK 25 classes hold in their static fields. getDeclaredFields needs no --add-opens,
// because it only lists the fields; nothing here reads their values.
class JdkUsageTest {

    private static boolean holdsStatic(Class<?> owner, String typeName) {
        return Arrays.stream(owner.getDeclaredFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()))
                .map(Field::getType)
                .anyMatch(type -> type.getName().equals(typeName));
    }

    @Test
    @DisplayName("M12 §6 · AtomicReference, FutureTask and ConcurrentLinkedQueue hold VarHandles")
    void theseClassesUseVarHandles() {
        String varHandle = VarHandle.class.getName();

        assertThat(holdsStatic(AtomicReference.class, varHandle)).isTrue();
        assertThat(holdsStatic(FutureTask.class, varHandle)).isTrue();
        assertThat(holdsStatic(ConcurrentLinkedQueue.class, varHandle)).isTrue();
    }

    @Test
    @DisplayName("M12 §6 · AtomicInteger, AtomicLong and ConcurrentHashMap hold the JDK-internal Unsafe")
    void theseClassesUseTheInternalUnsafe() {
        String internalUnsafe = "jdk.internal.misc.Unsafe";

        assertThat(holdsStatic(AtomicInteger.class, internalUnsafe)).isTrue();
        assertThat(holdsStatic(AtomicLong.class, internalUnsafe)).isTrue();
        assertThat(holdsStatic(ConcurrentHashMap.class, internalUnsafe)).isTrue();
        assertThat(holdsStatic(AtomicInteger.class, "sun.misc.Unsafe")).isFalse();
    }
}
