package dev.interview.concurrency.m13.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.testsupport.ChildJvm;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ProcessorCountTest {

    @ParameterizedTest(name = "-XX:ActiveProcessorCount={0}")
    @CsvSource({"2, 20", "16, 160"})
    @DisplayName(
            "M13 §5 · availableProcessors follows -XX:ActiveProcessorCount in a child JVM, and so does every size derived from it")
    void sizesFollowTheProcessorCountTheJvmSees(int processors, int ioPool) throws IOException, InterruptedException {
        ChildJvm.Result result =
                ChildJvm.run(ProcessorCountProbe.class, Map.of(), List.of("-XX:ActiveProcessorCount=" + processors));

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).contains("processors=" + processors, "cpuPool=" + processors, "ioPool=" + ioPool);
    }
}
