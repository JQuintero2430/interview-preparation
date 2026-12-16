package dev.interview.concurrency.m11.smoke;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.support.ChildJvm;
import dev.interview.concurrency.support.InMemoryCompiler;
import dev.interview.concurrency.support.OutputCapture;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Proves the lab and its copied helpers work (M11 plan §1). Section claims are asserted by the section tests.
class M11LabSmokeTest {

    @Test
    @DisplayName("M11 smoke · a started thread runs its task on another thread, and join waits for it")
    void startedThreadRunsElsewhere() throws InterruptedException {
        AtomicReference<String> ranOn = new AtomicReference<>();
        Thread worker = Thread.ofPlatform()
                .name("smoke-worker")
                .unstarted(() -> ranOn.set(Thread.currentThread().getName()));

        worker.start();
        worker.join();

        assertThat(ranOn.get()).isEqualTo("smoke-worker");
        assertThat(worker.getState()).isEqualTo(Thread.State.TERMINATED);
    }

    @Test
    @DisplayName("M11 smoke · a child JVM exits while a daemon thread is still running")
    void childJvmExitsWithDaemonRunning() throws Exception {
        ChildJvm.Result result = ChildJvm.run(DaemonProbe.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).containsExactly("forever daemon=true alive=true", "main returns");
    }

    @Test
    @DisplayName("M11 smoke · output capture and the in-memory compiler work in this lab")
    void helpersWork() {
        List<String> lines = OutputCapture.linesOf(
                () -> System.out.println(Thread.currentThread().getName()));
        InMemoryCompiler.Result compiled = InMemoryCompiler.compile(Map.of("Lock", """
                class Lock {
                    void run() {
                        int counter = 0;
                        synchronized (counter) {
                            counter++;
                        }
                    }
                }
                """));

        assertThat(lines).hasSize(1);
        assertThat(compiled.success()).isFalse();
        assertThat(compiled.errorCodes()).isNotEmpty();
    }
}
