package dev.interview.jvm.m10.s11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.jvm.m10.s11.HotThreads.ThreadCpu;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// R1: the in-process equivalent of `top -H -p <pid>` followed by matching the thread in a dump. One named platform
// thread burns a fixed amount of CPU between two readings while other named threads wait; the ranking must put the
// burner first. The burner measures its own CPU time, so the window is defined by work done, not by wall-clock sleeps.
class HotThreadsTest {

    private static final long BURN_NANOS = TimeUnit.MILLISECONDS.toNanos(200);
    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private final ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();

    @BeforeEach
    void cpuTimeIsMeasured() {
        assumeTrue(mxBean.isThreadCpuTimeSupported() && mxBean.isThreadCpuTimeEnabled(), "no per-thread CPU time");
    }

    @RepeatedTest(3)
    @DisplayName("M10 §11 · the busiest thread found from per-thread CPU time is the one running the hot loop")
    void hotLoopRanksFirst() throws Exception {
        var go = new CountDownLatch(1);
        var burned = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        List<Thread> idle = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            idle.add(Thread.ofPlatform().name("idle-worker-" + i).start(() -> await(release)));
        }
        Thread hot = Thread.ofPlatform().name("pricing-hot-loop").start(() -> {
            await(go);
            burn(mxBean::getCurrentThreadCpuTime);
            burned.countDown();
            await(release);
        });
        HotThreads hotThreads = HotThreads.ofThisJvm();
        try {
            Map<Long, ThreadCpu> before = hotThreads.sample();
            go.countDown();
            assertThat(burned.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            Map<Long, ThreadCpu> after = hotThreads.sample();

            List<ThreadCpu> top = HotThreads.busiest(before, after, 5);

            assertThat(top.getFirst().name()).isEqualTo("pricing-hot-loop");
            assertThat(top.getFirst().threadId()).isEqualTo(hot.threadId());
            assertThat(top.getFirst().cpuNanos()).isGreaterThanOrEqualTo(BURN_NANOS);
            long idleCpu = HotThreads.busiest(before, after, Integer.MAX_VALUE).stream()
                    .filter(thread -> thread.name().startsWith("idle-worker-"))
                    .mapToLong(ThreadCpu::cpuNanos)
                    .sum();
            assertThat(idleCpu).isLessThan(top.getFirst().cpuNanos());
        } finally {
            release.countDown();
            hot.join(TIMEOUT);
            for (Thread thread : idle) {
                thread.join(TIMEOUT);
            }
        }
    }

    @Test
    @DisplayName("M10 §11 · a busy virtual thread is invisible to per-thread CPU time; its carrier thread is charged")
    void virtualThreadCpuShowsOnItsCarrier() throws Exception {
        var go = new CountDownLatch(1);
        var burned = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Thread virtual = Thread.ofVirtual().name("virtual-hot-loop").start(() -> {
            await(go);
            burn(System::nanoTime); // a virtual thread has no CPU time of its own (-1), so the wall clock bounds it
            burned.countDown();
            await(release);
        });
        HotThreads hotThreads = HotThreads.ofThisJvm();
        try {
            Map<Long, ThreadCpu> before = hotThreads.sample();
            go.countDown();
            assertThat(burned.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            Map<Long, ThreadCpu> after = hotThreads.sample();

            assertThat(mxBean.getThreadCpuTime(virtual.threadId())).isEqualTo(-1);
            assertThat(after).doesNotContainKey(virtual.threadId());
            ThreadCpu first = HotThreads.busiest(before, after, 1).getFirst();
            assertThat(first.name()).startsWith("ForkJoinPool-");
            assertThat(first.cpuNanos()).isPositive();
        } finally {
            release.countDown();
            virtual.join(TIMEOUT);
        }
    }

    @Test
    @DisplayName(
            "M10 §11 · JIT compiler and GC threads are missing from ThreadMXBean but listed by the kernel (top -H)")
    void jvmInternalThreadsAreOnlyVisibleToTheKernel() throws Exception {
        assumeTrue(System.getProperty("os.name").equals("Linux"), "/proc is Linux-only");
        List<String> kernelNames = kernelThreadNames();
        List<String> javaNames = HotThreads.ofThisJvm().sample().values().stream()
                .map(ThreadCpu::name)
                .toList();

        assertThat(kernelNames)
                .contains("VM Thread")
                .anySatisfy(name -> assertThat(name).startsWith("C2 CompilerThre"));
        assertThat(javaNames).noneMatch(name -> name.contains("CompilerThread") || name.equals("VM Thread"));
    }

    @Test
    @DisplayName("M10 §11 · busiest ranks by CPU used between the readings, not by total CPU since start")
    void ranksByDifference() {
        Map<Long, ThreadCpu> before = Map.of(
                1L, new ThreadCpu(1, "old-busy", 9_000),
                2L, new ThreadCpu(2, "busy-now", 100));
        Map<Long, ThreadCpu> after = Map.of(
                1L, new ThreadCpu(1, "old-busy", 9_050),
                2L, new ThreadCpu(2, "busy-now", 2_100),
                3L, new ThreadCpu(3, "started-in-between", 700));

        List<ThreadCpu> top = HotThreads.busiest(before, after, 2);

        assertThat(top)
                .containsExactly(new ThreadCpu(2, "busy-now", 2_000), new ThreadCpu(3, "started-in-between", 700));
    }

    // Spins until the clock has advanced by BURN_NANOS: with the thread's own CPU time as the clock, a hot loop with a
    // known cost.
    private static void burn(LongSupplier clock) {
        long start = clock.getAsLong();
        AtomicLong sink = new AtomicLong();
        while (clock.getAsLong() - start < BURN_NANOS) {
            for (int i = 0; i < 10_000; i++) {
                sink.addAndGet(i * 31L);
            }
        }
    }

    // What `top -H -p <pid>` lists: every kernel task of the process, with its name cut to 15 characters.
    private static List<String> kernelThreadNames() throws IOException {
        try (Stream<Path> tasks = Files.list(Path.of("/proc/self/task"))) {
            return tasks.map(task -> task.resolve("comm"))
                    .map(HotThreadsTest::read)
                    .toList();
        }
    }

    private static String read(Path comm) {
        try {
            return Files.readString(comm).strip();
        } catch (IOException e) {
            return ""; // the thread ended while the directory was listed
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
