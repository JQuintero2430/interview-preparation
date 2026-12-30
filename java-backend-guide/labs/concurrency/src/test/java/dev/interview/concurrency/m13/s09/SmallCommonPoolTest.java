package dev.interview.concurrency.m13.s09;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.testsupport.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Java 25 on a 2-CPU container: the default async executor is a common pool of one worker (M13 §9).
class SmallCommonPoolTest {

    @Test
    @DisplayName("M13 §9 · with common-pool parallelism 1, a blocked supplyAsync makes the next one wait for it")
    void oneWorkerSerializesAsyncTasks() throws Exception {
        ChildJvm.Result result =
                ChildJvm.run(SmallCommonPoolProbe.class.getName(), List.of("-XX:ActiveProcessorCount=2"), List.of());

        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        String worker = result.lines().stream()
                .filter(line -> line.startsWith("first="))
                .findFirst()
                .orElseThrow()
                .substring("first=".length());
        assertThat(worker).matches("ForkJoinPool\\.commonPool-worker-\\d+");
        assertThat(result.lines()).contains("parallelism=1", "second=" + worker + " released=true");
    }
}
