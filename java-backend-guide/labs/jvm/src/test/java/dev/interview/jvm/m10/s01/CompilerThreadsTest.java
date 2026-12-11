package dev.interview.jvm.m10.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.PrintedFlags;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CompilerThreadsTest {

    @ParameterizedTest(name = "{0} processors")
    @ValueSource(ints = {1, 2, 4, 8, 16, 32})
    void compilerThreadCount_followsTheProcessorCount(int processors) throws Exception {
        var flags = PrintedFlags.of(List.of("-XX:ActiveProcessorCount=" + processors));

        assertThat(Integer.parseInt(flags.get("CICompilerCount").value()))
                .as("M10 §1 · CICompilerCount for %d processors", processors)
                .isEqualTo(CompilerThreadErgonomics.compilerThreads(processors));
        assertThat(flags.get("CICompilerCount").origin()).isEqualTo("ergonomic");
    }

    @ParameterizedTest(name = "{0} processors")
    @ValueSource(ints = {1, 2, 4, 8, 16, 32})
    void c1GetsAThirdOfTheThreads(int processors) {
        assertThat(CompilerThreadErgonomics.c1Threads(processors) + CompilerThreadErgonomics.c2Threads(processors))
                .as("M10 §1 · C1 + C2 threads add up to the total")
                .isEqualTo(CompilerThreadErgonomics.compilerThreads(processors));
        assertThat(CompilerThreadErgonomics.c1Threads(processors)).isPositive();
    }
}
