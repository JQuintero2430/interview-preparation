package dev.interview.concurrency.m12.s06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.invoke.VarHandle.AccessMode;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M12 §6: array-element VarHandles: the array and the index are the coordinates, and each element is updated
// atomically on its own.
class ArrayElementHandleTest {

    @RepeatedTest(20)
    @DisplayName("M12 §6 · an array-element VarHandle updates one element atomically")
    void eachBucketCountsEveryIncrement() throws InterruptedException {
        BucketCounts counts = new BucketCounts(8);

        Threads.runConcurrently(4, () -> {
            for (int i = 0; i < 16_000; i++) {
                counts.increment(i % 8);
            }
        });

        assertThat(IntStream.range(0, counts.buckets()).mapToLong(counts::get))
                .containsOnly(8_000L)
                .hasSize(8);
    }

    @Test
    @DisplayName("M12 §6 · the coordinates of an array-element VarHandle are the array and an int index")
    void coordinatesAreArrayAndIndex() {
        VarHandle elements = MethodHandles.arrayElementVarHandle(long[].class);

        assertThat(elements.coordinateTypes()).containsExactly(long[].class, int.class);
        assertThat(elements.accessModeType(AccessMode.GET_AND_ADD).toString()).isEqualTo("(long[],int,long)long");
    }

    @Test
    @DisplayName("M12 §6 · an array-element VarHandle checks the index")
    void checksTheIndex() {
        BucketCounts counts = new BucketCounts(4);

        assertThatThrownBy(() -> counts.increment(4))
                .isInstanceOf(ArrayIndexOutOfBoundsException.class)
                .hasMessage("Index 4 out of bounds for length 4");
    }
}
