package dev.interview.concurrency.m12.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.testsupport.ChildJvm;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §6: what Java 25 does when code calls the memory-access methods of sun.misc.Unsafe (JEP 471, JEP 498).
class UnsafeWarningTest {

    @Test
    @DisplayName("M12 §6 · on Java 25 the first sun.misc.Unsafe memory-access call prints a warning and still works")
    void warnsOnFirstUseByDefault() throws IOException, InterruptedException {
        ChildJvm.Result result = ChildJvm.run(UnsafeCasProbe.class.getName(), List.of(), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .contains(
                        "WARNING: A terminally deprecated method in sun.misc.Unsafe has been called",
                        "WARNING: sun.misc.Unsafe::objectFieldOffset will be removed in a future release",
                        "cas=true value=1")
                .filteredOn(line -> line.startsWith("WARNING: A terminally deprecated method"))
                .hasSize(1);
    }

    @Test
    @DisplayName("M12 §6 · --sun-misc-unsafe-memory-access=deny makes the same call throw")
    void denyThrowsUnsupportedOperationException() throws IOException, InterruptedException {
        ChildJvm.Result result = ChildJvm.run(
                UnsafeCasProbe.class.getName(), List.of("--sun-misc-unsafe-memory-access=deny"), List.of());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines())
                .contains("Exception in thread \"main\" java.lang.UnsupportedOperationException: objectFieldOffset");
        assertThat(result.lines()).noneMatch(line -> line.startsWith("cas="));
    }
}
