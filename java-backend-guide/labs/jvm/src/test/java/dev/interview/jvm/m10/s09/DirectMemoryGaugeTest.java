package dev.interview.jvm.m10.s09;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// R1: the "direct" BufferPoolMXBean in the test JVM, before and after allocating 1 MB of direct buffers.
class DirectMemoryGaugeTest {

    private static final int MB = 1024 * 1024;

    @Test
    @DisplayName("M10 §9 · the direct buffer pool counts the buffers and bytes that direct-buffer errors are about")
    void directPoolGrowsWithDirectBuffers() {
        var before = DirectMemoryGauge.read();
        List<ByteBuffer> kept = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            kept.add(ByteBuffer.allocateDirect(MB / 4));
        }

        var after = DirectMemoryGauge.read();

        assertThat(after.count() - before.count()).isGreaterThanOrEqualTo(kept.size());
        assertThat(after.totalCapacity() - before.totalCapacity()).isGreaterThanOrEqualTo(MB);
        assertThat(after.memoryUsed()).isGreaterThanOrEqualTo(after.totalCapacity());
    }
}
