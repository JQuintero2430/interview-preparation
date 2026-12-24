package dev.interview.concurrency.m12.s07;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.annotation.Annotation;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JdkContendedUsageTest {

    private static final String CONTENDED = "jdk.internal.vm.annotation.Contended";

    @Test
    @DisplayName("M12 §7 · Striped64.Cell and ConcurrentHashMap.CounterCell carry the JDK-internal @Contended")
    void cellsAreAnnotated() throws ClassNotFoundException {
        assertThat(annotationNames(Class.forName("java.util.concurrent.atomic.Striped64$Cell")))
                .containsExactly(CONTENDED);
        assertThat(annotationNames(Class.forName("java.util.concurrent.ConcurrentHashMap$CounterCell")))
                .containsExactly(CONTENDED);
    }

    @Test
    @DisplayName("M12 §7 · Thread's ThreadLocalRandom fields carry no @Contended on Java 25")
    void threadRandomFieldsAreNotAnnotated() throws NoSuchFieldException {
        for (String field : List.of("threadLocalRandomSeed", "threadLocalRandomProbe")) {
            assertThat(Thread.class.getDeclaredField(field).getDeclaredAnnotations())
                    .isEmpty();
        }
    }

    @Test
    @DisplayName("M12 §7 · the annotation's package is not exported by java.base")
    void annotationIsInternal() throws ClassNotFoundException {
        Class<?> contended = Class.forName(CONTENDED);

        assertThat(contended.getModule().getName()).isEqualTo("java.base");
        assertThat(contended.getModule().isExported("jdk.internal.vm.annotation"))
                .isFalse();
    }

    private static List<String> annotationNames(Class<?> type) {
        return Arrays.stream(type.getDeclaredAnnotations())
                .map(Annotation::annotationType)
                .map(Class::getName)
                .toList();
    }
}
