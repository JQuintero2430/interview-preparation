package dev.interview.jvm.m10.s10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ResidentMemoryTest {

    @Test
    @DisplayName("M10 §10 · ResidentMemory reads this process's resident size on Linux and is empty elsewhere")
    void readsVmRss() {
        boolean linux = Files.isReadable(Path.of("/proc/self/status"));

        assertThat(ResidentMemory.kb().isPresent()).isEqualTo(linux);
        assumeTrue(linux);
        // a running JVM holds at least its heap's touched pages, the code cache and the loaded classes
        assertThat(ResidentMemory.kb().getAsLong()).isGreaterThan(10_000);
    }
}
