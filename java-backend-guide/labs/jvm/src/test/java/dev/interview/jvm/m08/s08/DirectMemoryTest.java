package dev.interview.jvm.m08.s08;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DirectMemoryTest {

    @Test
    @DisplayName("M08 §8 · direct buffers fail past MaxDirectMemorySize, while an FFM arena allocation is not counted")
    void directBuffers_areCapped_arenaIsNot() throws Exception {
        var result = ChildJvm.run(
                DirectMemoryProbe.class.getName(),
                List.of("-XX:MaxDirectMemorySize=1m", "--enable-native-access=ALL-UNNAMED"),
                List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "first direct buffer: 600000",
                        "java.lang.OutOfMemoryError: Cannot reserve 600000 bytes of direct buffer memory"
                                + " (allocated: 600000, limit: 1048576)",
                        "arena segment: 2000000");
    }
}
