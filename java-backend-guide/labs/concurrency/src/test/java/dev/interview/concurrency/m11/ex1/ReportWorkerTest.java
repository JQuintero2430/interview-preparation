package dev.interview.concurrency.m11.ex1;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ReportWorkerTest {

    private static final Duration BOUND = Duration.ofSeconds(2);

    private final RecordingListener listener = new RecordingListener();
    private final CapturingHandler crashes = new CapturingHandler();
    private ReportWorker worker;

    @AfterEach
    void stopWorker() throws InterruptedException {
        if (worker != null) {
            worker.cancel(); // no effect on a thread that has ended
            assertThat(worker.awaitTermination(Duration.ofSeconds(5))).isTrue();
        }
    }

    private Thread start(Job... jobs) {
        worker = new ReportWorker(List.of(jobs), listener, crashes);
        return worker.start();
    }

    private static Job blockedOnQueue(String id) {
        return new QueueJob(id, new LinkedBlockingQueue<>(), message -> {});
    }

    @Test
    @DisplayName("Ex11.1 · (1) start() creates exactly one non-daemon platform thread named report-worker-<n>;"
            + " a second start() throws IllegalStateException")
    void startCreatesOneNamedThread() throws InterruptedException {
        Set<Thread> before = workerThreads();

        Thread thread = start(blockedOnQueue("wait"));

        assertThat(thread.getName()).matches("report-worker-\\d+");
        assertThat(thread.isDaemon()).isFalse();
        assertThat(thread.isVirtual()).isFalse();
        assertThat(difference(workerThreads(), before)).containsExactly(thread);

        assertThatThrownBy(worker::start)
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage(thread.getName() + " was already started; create a new ReportWorker");
        assertThat(difference(workerThreads(), before)).containsExactly(thread);

        worker.cancel();
        assertThat(worker.awaitTermination(BOUND)).isTrue();
        assertThatThrownBy(worker::start)
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessageContaining("was already started");
    }

    @Test
    @DisplayName("Ex11.1 · (1) each worker gets its own number")
    void eachWorkerGetsItsOwnNumber() throws InterruptedException {
        ReportWorker first = new ReportWorker(List.of(TestJobs.quick("a")), listener, crashes);
        ReportWorker second = new ReportWorker(List.of(TestJobs.quick("b")), listener, crashes);

        int firstNumber = number(first.start());
        int secondNumber = number(second.start());

        assertThat(secondNumber).isGreaterThan(firstNumber);
        assertThat(first.awaitTermination(BOUND)).isTrue();
        assertThat(second.awaitTermination(BOUND)).isTrue();
    }

    static Stream<Function<String, Job>> busyJobs() {
        return Stream.of(
                id -> new SimulatedIoJob(id, TestJobs.LONG),
                ReportWorkerTest::blockedOnQueue,
                id -> new ChecksumJob(id, Long.MAX_VALUE, checksum -> {}));
    }

    @ParameterizedTest(name = "[{index}] job {0}")
    @MethodSource("busyJobs")
    @DisplayName("Ex11.1 · (2) cancel() ends the worker within 2 s while the job sleeps, waits in take() or computes")
    void cancelEndsTheWorkerWhateverTheJobDoes(Function<String, Job> busyJob) throws InterruptedException {
        Thread thread = start(busyJob.apply("busy"), TestJobs.quick("next"));
        listener.awaitStarted("busy");
        assertThat(thread.isAlive()).isTrue();

        long cancelledAt = System.nanoTime();
        worker.cancel();

        assertThat(worker.awaitTermination(BOUND)).isTrue();
        assertThat(Duration.ofNanos(System.nanoTime() - cancelledAt)).isLessThan(BOUND);
        assertThat(listener.events()).containsExactly("started busy", "busy CANCELLED");
    }

    @Test
    @DisplayName("Ex11.1 · (2) the blocking jobs are really blocked when cancel() arrives")
    void blockingJobsAreBlockedWhenCancelled() throws InterruptedException {
        Thread sleeping = start(new SimulatedIoJob("sleep", TestJobs.LONG));
        ThreadStates.awaitState(sleeping, Thread.State.TIMED_WAITING);
        worker.cancel();
        assertThat(worker.awaitTermination(BOUND)).isTrue();

        Thread waiting = start(blockedOnQueue("take"));
        ThreadStates.awaitState(waiting, Thread.State.WAITING);
        worker.cancel();
        assertThat(worker.awaitTermination(BOUND)).isTrue();
        assertThat(listener.events())
                .containsExactly("started sleep", "sleep CANCELLED", "started take", "take CANCELLED");
    }

    @Test
    @DisplayName("Ex11.1 · (2) left alone, the compute job finishes and reports its checksum")
    void computeJobFinishesWhenLeftAlone() throws InterruptedException {
        AtomicLong checksum = new AtomicLong();
        start(new ChecksumJob("sum", 100_000, checksum::set));

        assertThat(worker.awaitTermination(BOUND)).isTrue();
        assertThat(listener.events()).containsExactly("started sum", "sum COMPLETED");
        assertThat(checksum.get()).isNotZero();
    }

    static Stream<Function<String, Job>> cooperativeJobs() {
        return Stream.of(
                id -> new SimulatedIoJob(id, TestJobs.LONG), // propagates
                TestJobs::restoresAndReturns,
                TestJobs::restoresAndWraps);
    }

    @ParameterizedTest(name = "[{index}] job {0}")
    @MethodSource("cooperativeJobs")
    @DisplayName("Ex11.1 · (3) a cancelled job is recorded CANCELLED, never FAILED, with the status still set,"
            + " whether it propagates, restores and returns, or restores and wraps")
    void cancellationIsNeverSwallowed(Function<String, Job> cooperativeJob) throws InterruptedException {
        Thread thread = start(cooperativeJob.apply("job"), TestJobs.quick("next"));
        ThreadStates.awaitState(thread, Thread.State.TIMED_WAITING);

        worker.cancel();

        assertThat(worker.awaitTermination(BOUND)).isTrue();
        assertThat(listener.events()).containsExactly("started job", "job CANCELLED");
        assertThat(listener.failures()).isEmpty();
        assertThat(listener.interruptedWhenFinished("job")).isTrue();
    }

    @Test
    @DisplayName("Ex11.1 · (3) contrast: a job that swallows the interrupt hides the request, and the worker"
            + " records COMPLETED and runs the next job")
    void swallowingJobHidesTheRequest() throws InterruptedException {
        Thread thread = start(TestJobs.swallows("job"), TestJobs.quick("next"));
        ThreadStates.awaitState(thread, Thread.State.TIMED_WAITING);

        worker.cancel();

        assertThat(worker.awaitTermination(BOUND)).isTrue();
        assertThat(listener.events()).containsExactly("started job", "job COMPLETED", "started next", "next COMPLETED");
        assertThat(listener.interruptedWhenFinished("job")).isFalse();
    }

    @RepeatedTest(20)
    @DisplayName("Ex11.1 · (4) clean-up runs exactly once for every started job, completed, failed or cancelled,"
            + " and never for a job that did not start")
    void cleanUpRunsOncePerStartedJob() throws InterruptedException {
        CountingJob done = new CountingJob(TestJobs.quick("done"));
        CountingJob failed = new CountingJob(TestJobs.failing("failed", new IOException("disk full")));
        CountingJob cancelled = new CountingJob(blockedOnQueue("cancelled"));
        CountingJob neverStarted = new CountingJob(TestJobs.quick("never"));
        Thread thread = start(done, failed, cancelled, neverStarted);
        listener.awaitStarted("cancelled");
        ThreadStates.awaitState(thread, Thread.State.WAITING);

        worker.cancel();

        assertThat(worker.awaitTermination(BOUND)).isTrue();
        assertThat(Stream.of(done, failed, cancelled, neverStarted).map(CountingJob::cleanUps))
                .containsExactly(1, 1, 1, 0);
        assertThat(listener.events())
                .containsExactly(
                        "started done",
                        "done COMPLETED",
                        "started failed",
                        "failed failed",
                        "failed FAILED",
                        "started cancelled",
                        "cancelled CANCELLED");
    }

    @RepeatedTest(20)
    @DisplayName("Ex11.1 · (4) a cancel() that races with the jobs still cleans up each started job exactly once")
    void cleanUpRunsOnceWhenCancelRaces() throws InterruptedException {
        List<CountingJob> jobs = Stream.of("a", "b", "c", "d")
                .map(id -> new CountingJob(new ChecksumJob(id, 200_000, checksum -> {})))
                .toList();
        worker = new ReportWorker(List.copyOf(jobs), listener, crashes);
        worker.start();

        worker.cancel(); // lands before, during or between the jobs

        assertThat(worker.awaitTermination(BOUND)).isTrue();
        List<String> events = listener.events();
        for (CountingJob job : jobs) {
            int expected = events.contains("started " + job.id()) ? 1 : 0;
            assertThat(job.cleanUps()).as(job.id()).isEqualTo(expected);
        }
        assertThat(events).doesNotContain("a FAILED", "b FAILED", "c FAILED", "d FAILED");
    }

    @Test
    @DisplayName("Ex11.1 · (5) an exception in one job reaches the listener with the job id, and the worker runs"
            + " the next job")
    void failureIsReportedAndTheWorkerContinues() throws InterruptedException {
        IOException cause = new IOException("storage refused report r-2");
        start(TestJobs.quick("r-1"), TestJobs.failing("r-2", cause), TestJobs.quick("r-3"));

        assertThat(worker.awaitTermination(BOUND)).isTrue();
        assertThat(listener.failures()).containsExactly(java.util.Map.entry("r-2", cause));
        assertThat(listener.events())
                .containsExactly(
                        "started r-1",
                        "r-1 COMPLETED",
                        "started r-2",
                        "failed r-2",
                        "r-2 FAILED",
                        "started r-3",
                        "r-3 COMPLETED");
        assertThat(crashes.uncaught()).isNull();
    }

    @Test
    @DisplayName("Ex11.1 · (4, 5) a clean-up that throws is reported as that job's failure, and the worker runs the"
            + " next job")
    void throwingCleanUpIsReportedAndTheWorkerContinues() throws InterruptedException {
        IllegalStateException cause = new IllegalStateException("temp file of r-1 is locked");
        start(TestJobs.failingCleanUp("r-1", cause), TestJobs.quick("r-2"));

        assertThat(worker.awaitTermination(BOUND)).isTrue();
        assertThat(listener.failures()).containsExactly(java.util.Map.entry("r-1", cause));
        assertThat(listener.events())
                .containsExactly("started r-1", "failed r-1", "r-1 FAILED", "started r-2", "r-2 COMPLETED");
        assertThat(crashes.uncaught()).isNull();
    }

    @Test
    @DisplayName("Ex11.1 · (5) an Error ends the worker and reaches the thread's UncaughtExceptionHandler")
    void errorEndsTheWorker() throws InterruptedException {
        AssertionError error = new AssertionError("ledger totals differ");
        CountingJob crashing = new CountingJob(TestJobs.crashing("r-2", error));
        Thread thread = start(TestJobs.quick("r-1"), crashing, TestJobs.quick("r-3"));

        assertThat(worker.awaitTermination(BOUND)).isTrue();
        assertThat(crashes.thread()).isSameAs(thread);
        assertThat(crashes.uncaught()).isSameAs(error);
        assertThat(crashing.cleanUps()).isEqualTo(1);
        assertThat(listener.events()).containsExactly("started r-1", "r-1 COMPLETED", "started r-2");
        assertThat(listener.failures()).isEmpty();
    }

    @Test
    @DisplayName("Ex11.1 · (6) awaitTermination returns false within its bound while the worker is busy, and true"
            + " within 2 s after cancel()")
    void awaitTerminationIsBounded() throws InterruptedException {
        start(new SimulatedIoJob("slow", TestJobs.LONG));
        listener.awaitStarted("slow");

        long waitedFrom = System.nanoTime();
        boolean endedEarly = worker.awaitTermination(Duration.ofMillis(200));
        Duration waited = Duration.ofNanos(System.nanoTime() - waitedFrom);

        assertThat(endedEarly).isFalse();
        assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(200)).isLessThan(BOUND);

        worker.cancel();
        assertThat(worker.awaitTermination(BOUND)).isTrue();
    }

    @Test
    @DisplayName("Ex11.1 · (6) cancel() and awaitTermination() before start() throw instead of waiting")
    void notStartedWorkerRefusesToWait() {
        ReportWorker idle = new ReportWorker(List.of(TestJobs.quick("a")), listener, crashes);

        assertThatThrownBy(() -> idle.awaitTermination(BOUND))
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("the report worker has not been started");
        assertThatThrownBy(idle::cancel).isExactlyInstanceOf(IllegalStateException.class);
    }

    private static Set<Thread> workerThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith("report-worker-"))
                .collect(Collectors.toSet());
    }

    private static Set<Thread> difference(Set<Thread> after, Set<Thread> before) {
        return after.stream().filter(thread -> !before.contains(thread)).collect(Collectors.toSet());
    }

    private static int number(Thread thread) {
        return Integer.parseInt(thread.getName().substring("report-worker-".length()));
    }
}
