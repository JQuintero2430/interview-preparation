package dev.interview.concurrency.m13.ex3;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m13.ex3.FakeStorage.Attempt;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.LongStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Ex13.3: one test or more per acceptance criterion, named "Ex13.3 · (k) …". Every pipeline gets its own thread-name
// prefix, so "no thread alive" is checked by name. Waits have bounds, retry delays are lower bounds only, and no test
// sleeps. After each test every gate is opened and every pipeline is stopped.
class UploadPipelineTest {

    private static final Duration BOUND = Duration.ofSeconds(10);
    private static final Duration SHORT = Duration.ofMillis(100);
    private static final RetryPolicy QUICK_RETRY = new RetryPolicy(3, Duration.ofMillis(5));
    private static final AtomicInteger PIPELINES = new AtomicInteger();

    private final Gauge gauge = new Gauge();
    private final FakeStorage storage = new FakeStorage(gauge);
    private final List<Gate> gates = new CopyOnWriteArrayList<>();
    private final List<UploadPipeline> pipelines = new ArrayList<>();

    @AfterEach
    void stopEverything() throws InterruptedException {
        gates.forEach(Gate::open);
        for (UploadPipeline pipeline : pipelines) {
            pipeline.stop(SHORT, BOUND);
        }
    }

    // (1) ----------------------------------------------------------------------------------------------------------

    @RepeatedTest(20)
    @DisplayName("Ex13.3 · (1) every chunk is uploaded exactly once, with its own bytes")
    void everyChunkIsUploadedExactlyOnce() throws Exception {
        FakeFile file = new FakeFile(200, gauge);
        UploadPipeline pipeline = started(file, new MemoryProgressStore(storage), config(4, 4, QUICK_RETRY));

        assertThat(pipeline.awaitCompletion(BOUND)).isTrue();
        UploadReport report = pipeline.stop(BOUND, BOUND);

        assertThat(sorted(storage.uploaded())).isEqualTo(range(0, 200)); // a duplicate or a gap breaks the equality
        LongStream.range(0, 200)
                .forEach(i -> assertThat(storage.contentOf(i))
                        .isEqualTo(FakeFile.chunk(i).data()));
        assertThat(report.counts()).isEqualTo(new UploadCounts(200, 200, 0, 0, 0));
    }

    @RepeatedTest(10)
    @DisplayName("Ex13.3 · (1) a chunk that needed a retry is still uploaded exactly once")
    void retriedChunksAreStillUploadedOnce() throws Exception {
        LongStream.range(0, 100).filter(i -> i % 5 == 0).forEach(i -> storage.failFirst(i, 1));
        FakeFile file = new FakeFile(100, gauge);
        UploadPipeline pipeline = started(file, new MemoryProgressStore(storage), config(4, 4, QUICK_RETRY));

        assertThat(pipeline.awaitCompletion(BOUND)).isTrue();
        UploadReport report = pipeline.stop(BOUND, BOUND);

        assertThat(sorted(storage.uploaded())).isEqualTo(range(0, 100));
        assertThat(storage.attempts()).hasSize(120);
        assertThat(report.counts()).isEqualTo(new UploadCounts(100, 100, 20, 0, 0));
    }

    // (2) ----------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex13.3 · (2) with stalled uploads the reader waits for a permit once uploaders + buffered chunks"
            + " are in memory, and goes on when the uploads resume")
    void readerWaitsWhenTheHandOffIsFull() throws Exception {
        Gate stalled = gate();
        LongStream.range(0, 50).forEach(i -> storage.stallAt(i, stalled));
        FakeFile file = new FakeFile(50, gauge);
        UploadPipeline pipeline = started(file, new MemoryProgressStore(storage), config(2, 3, QUICK_RETRY));

        Awaitility.await().atMost(BOUND).until(() -> stalled.entered() == 2 && file.reader() != null);
        Thread reader = file.reader();
        ThreadStates.awaitWaiting(reader);
        assertThat(waitsIn(reader, Semaphore.class)).isTrue();
        assertThat(file.reads()).isEqualTo(range(0, 5)); // 2 uploading + 3 buffered, and no sixth read

        stalled.open();
        assertThat(pipeline.awaitCompletion(BOUND)).isTrue();
        assertThat(sorted(storage.uploaded())).isEqualTo(range(0, 50));
        assertThat(gauge.max()).isLessThanOrEqualTo(5);
    }

    @RepeatedTest(10)
    @DisplayName("Ex13.3 · (2) memory stays bounded by uploaders + buffered over a whole run")
    void memoryStaysBoundedOverAWholeRun() throws Exception {
        FakeFile file = new FakeFile(300, gauge);
        UploadPipeline pipeline = started(file, new MemoryProgressStore(storage), config(3, 2, QUICK_RETRY));

        assertThat(pipeline.awaitCompletion(BOUND)).isTrue();
        assertThat(gauge.max()).isBetween(1, 5);
    }

    @Test
    @DisplayName("Ex13.3 · (2) a chunk waiting for its retry keeps its permit, so failures cannot fill memory either")
    void chunksWaitingForARetryKeepTheirPermits() throws Exception {
        storage.failFirst(0, 1).failFirst(1, 1);
        FakeFile file = new FakeFile(50, gauge);
        UploadPipeline pipeline = started(
                file, new MemoryProgressStore(storage), config(1, 1, new RetryPolicy(3, Duration.ofMinutes(1))));

        Awaitility.await().atMost(BOUND).until(() -> storage.attempts().size() == 2);
        ThreadStates.awaitWaiting(file.reader());
        assertThat(file.reads()).isEqualTo(range(0, 2));
        assertThat(storage.running()).isZero(); // the upload thread is idle: the two chunks wait on the scheduler

        UploadReport report = pipeline.stop(SHORT, BOUND);
        assertThat(report.counts()).isEqualTo(new UploadCounts(2, 0, 2, 0, 2));
    }

    // (3) ----------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex13.3 · (3) a failed upload is retried after its delay on the scheduler, and the upload thread"
            + " serves other chunks meanwhile")
    void failedUploadIsRetriedOnTheScheduler() throws Exception {
        Duration delay = Duration.ofSeconds(1);
        storage.failFirst(0, 1);
        FakeFile file = new FakeFile(5, gauge);
        UploadPipeline pipeline =
                started(file, new MemoryProgressStore(storage), config(1, 4, new RetryPolicy(3, delay)));

        assertThat(pipeline.awaitCompletion(BOUND)).isTrue();
        List<Attempt> chunk0 = storage.attemptsOf(0);
        assertThat(chunk0).extracting(Attempt::succeeded).containsExactly(false, true);
        Attempt failed = chunk0.get(0);
        Attempt retry = chunk0.get(1);
        assertThat(retry.startNanos() - failed.endNanos()).isGreaterThanOrEqualTo(delay.toNanos());
        for (long i = 1; i < 5; i++) { // one upload thread, yet chunks 1..4 went up while chunk 0 waited
            assertThat(storage.attemptsOf(i).getFirst().endNanos()).isLessThan(retry.startNanos());
        }
        assertThat(storage.attempts()).extracting(Attempt::thread).allMatch(name -> name.contains("-upload-"));
        assertThat(pipeline.stop(BOUND, BOUND).counts()).isEqualTo(new UploadCounts(5, 5, 1, 0, 0));
    }

    @Test
    @DisplayName("Ex13.3 · (3) when the attempts run out the chunk is recorded as failed, after doubling delays")
    void retriesRunOutAndTheChunkIsRecordedAsFailed() throws Exception {
        Duration first = Duration.ofMillis(20);
        storage.alwaysFail(3);
        FakeFile file = new FakeFile(10, gauge);
        UploadPipeline pipeline =
                started(file, new MemoryProgressStore(storage), config(2, 2, new RetryPolicy(3, first)));

        assertThat(pipeline.awaitCompletion(BOUND)).isTrue();
        UploadReport report = pipeline.stop(BOUND, BOUND);

        List<Attempt> chunk3 = storage.attemptsOf(3);
        assertThat(chunk3).extracting(Attempt::number).containsExactly(1, 2, 3);
        assertThat(chunk3.get(1).startNanos() - chunk3.get(0).endNanos()).isGreaterThanOrEqualTo(first.toNanos());
        assertThat(chunk3.get(2).startNanos() - chunk3.get(1).endNanos())
                .isGreaterThanOrEqualTo(first.multipliedBy(2).toNanos());
        assertThat(report.failedChunks()).containsExactly(3L);
        assertThat(report.counts()).isEqualTo(new UploadCounts(10, 9, 2, 1, 0));
    }

    // (4) ----------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex13.3 · (4) progress never passes a chunk that is still uploading, whatever finished after it")
    void progressNeverPassesAChunkStillUploading() throws Exception {
        Gate stalled = gate();
        storage.stallAt(1, stalled);
        MemoryProgressStore store = new MemoryProgressStore(storage);
        UploadPipeline pipeline = started(new FakeFile(6, gauge), store, config(3, 3, QUICK_RETRY));

        Awaitility.await().atMost(BOUND).until(() -> sorted(storage.uploaded()).equals(List.of(0L, 2L, 3L, 4L, 5L)));
        assertThat(store.lastContiguous()).isZero();

        stalled.open();
        assertThat(pipeline.awaitCompletion(BOUND)).isTrue();
        assertThat(store.saves()).containsExactly(0L, 5L); // 1 closed the gap: one save for 1..5
        assertThat(store.violations()).isEmpty();
    }

    @RepeatedTest(20)
    @DisplayName("Ex13.3 · (4) every saved value is covered by uploaded chunks, whatever the completion order")
    void everySaveIsCoveredByUploadedChunks() throws Exception {
        MemoryProgressStore store = new MemoryProgressStore(storage);
        LongStream.range(0, 200).filter(i -> i % 9 == 0).forEach(i -> storage.failFirst(i, 1)); // more disorder
        UploadPipeline pipeline = started(new FakeFile(200, gauge), store, config(4, 4, QUICK_RETRY));

        assertThat(pipeline.awaitCompletion(BOUND)).isTrue();
        assertThat(store.violations()).isEmpty();
        assertThat(store.saves()).isSorted().doesNotHaveDuplicates().endsWith(199L);
    }

    @Test
    @DisplayName("Ex13.3 · (4) a restart resumes after the durable progress and uploads the unfinished chunk again")
    void restartResumesAfterTheRecordedProgress(@TempDir Path dir) throws Exception {
        Path progress = dir.resolve("upload.progress");
        Gate never = gate();
        storage.stallAt(1, never);
        UploadPipeline first =
                started(new FakeFile(6, gauge), new FileProgressStore(progress), config(3, 3, QUICK_RETRY));
        Awaitility.await().atMost(BOUND).until(() -> storage.uploaded().size() == 5);
        UploadReport crashed = first.stop(SHORT, BOUND);
        assertThat(crashed.lastContiguous()).isZero();
        assertThat(crashed.counts().cancelled()).isEqualTo(1);

        FakeStorage again = new FakeStorage(new Gauge());
        FakeFile file = new FakeFile(6, new Gauge());
        UploadPipeline second = started(file, again, new FileProgressStore(progress), config(3, 3, QUICK_RETRY));
        assertThat(second.awaitCompletion(BOUND)).isTrue();

        assertThat(file.reads()).isEqualTo(range(1, 7)); // starts at 1; the read of 6 finds the end of the file
        assertThat(sorted(again.uploaded())).isEqualTo(range(1, 6)); // 2..5 again: uploads must be idempotent
        assertThat(new FileProgressStore(progress).lastContiguous()).isEqualTo(5);
    }

    @Test
    @DisplayName("Ex13.3 · (4) a chunk that failed for good holds the progress back, so a restart tries it again")
    void aChunkThatFailedForGoodHoldsTheProgressBack(@TempDir Path dir) throws Exception {
        Path progress = dir.resolve("upload.progress");
        storage.alwaysFail(2);
        UploadPipeline first = started(
                new FakeFile(10, gauge),
                new FileProgressStore(progress),
                config(2, 2, new RetryPolicy(2, Duration.ofMillis(5))));
        assertThat(first.awaitCompletion(BOUND)).isTrue();
        UploadReport report = first.stop(BOUND, BOUND);
        assertThat(report.failedChunks()).containsExactly(2L);
        assertThat(report.lastContiguous()).isEqualTo(1);

        FakeFile file = new FakeFile(10, new Gauge());
        UploadPipeline second =
                started(file, new FakeStorage(new Gauge()), new FileProgressStore(progress), config(2, 2, QUICK_RETRY));
        assertThat(second.awaitCompletion(BOUND)).isTrue();
        assertThat(file.reads().getFirst()).isEqualTo(2);
        assertThat(new FileProgressStore(progress).lastContiguous()).isEqualTo(9);
    }

    @Test
    @DisplayName("Ex13.3 · (4) the file store starts empty, keeps the last value saved, and leaves no temporary file")
    void fileStoreKeepsTheLastSavedValue(@TempDir Path dir) throws IOException {
        Path progress = dir.resolve("upload.progress");
        assertThat(new FileProgressStore(progress).lastContiguous()).isEqualTo(ProgressStore.NOTHING);

        FileProgressStore store = new FileProgressStore(progress);
        store.save(3);
        store.save(7);

        assertThat(new FileProgressStore(progress).lastContiguous()).isEqualTo(7);
        try (var files = Files.list(dir)) {
            assertThat(files).containsExactly(progress);
        }
    }

    // (5) ----------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex13.3 · (5) stop() stops reading and lets in-flight uploads and scheduled retries finish")
    void stopLetsInFlightWorkFinish() throws Exception {
        Gate slow = gate();
        storage.failFirst(0, 1).stallAt(1, slow);
        FakeFile file = new FakeFile(1_000, gauge);
        String name = nextName();
        UploadPipeline pipeline = started(
                file,
                storage,
                new MemoryProgressStore(storage),
                new PipelineConfig(name, 2, 0, new RetryPolicy(3, Duration.ofSeconds(1))));
        Awaitility.await().atMost(BOUND).until(() -> !storage.attemptsOf(0).isEmpty() && slow.entered() == 1);
        ThreadStates.awaitWaiting(file.reader()); // 0 waits for its retry and 1 uploads: both permits are taken

        AtomicLong stopCalled = new AtomicLong(System.nanoTime());
        CompletableFuture<UploadReport> stopping = CompletableFuture.supplyAsync(() -> stop(pipeline, BOUND, BOUND));
        Awaitility.await().atMost(BOUND).until(() -> !file.reader().isAlive()); // reading has stopped
        int readsAtStop = file.reads().size();
        slow.open();
        UploadReport report = stopping.get(BOUND.toSeconds() * 3, java.util.concurrent.TimeUnit.SECONDS);

        assertThat(file.reads()).hasSize(readsAtStop).isEqualTo(range(0, 2));
        assertThat(storage.attemptsOf(0)).extracting(Attempt::succeeded).containsExactly(false, true);
        assertThat(storage.attemptsOf(0).get(1).startNanos()).isGreaterThan(stopCalled.get()); // ran during stop()
        assertThat(report.forced()).isFalse();
        assertThat(report.terminated()).isTrue();
        assertThat(report.counts().cancelled()).isZero();
        assertThat(report.counts().uploaded()).isEqualTo(report.counts().read());
        assertThat(report.lastContiguous()).isEqualTo(report.counts().read() - 1);
        assertThat(liveThreads(name)).isEmpty();
    }

    @Test
    @DisplayName("Ex13.3 · (5) past the deadline stop() interrupts uploads, drops queued work and pending retries,"
            + " and leaves no thread alive")
    void stopCancelsWhatIsLeftPastTheDeadline() throws Exception {
        Gate never = gate();
        storage.failFirst(0, 1).stallAt(1, never).stallAt(2, never);
        FakeFile file = new FakeFile(50, gauge);
        String name = nextName();
        UploadPipeline pipeline = started(
                file,
                storage,
                new MemoryProgressStore(storage),
                new PipelineConfig(name, 2, 2, new RetryPolicy(3, Duration.ofMinutes(1))));
        Awaitility.await()
                .atMost(BOUND)
                .until(() -> never.entered() == 2 && file.reads().size() == 4);
        ThreadStates.awaitWaiting(file.reader()); // 0 waits for its retry, 1 and 2 upload, 3 is queued

        UploadReport report = pipeline.stop(SHORT, BOUND);

        assertThat(report.forced()).isTrue();
        assertThat(report.terminated()).isTrue();
        assertThat(never.interrupted()).isEqualTo(2);
        assertThat(storage.attemptsOf(0)).hasSize(1); // the retry never ran
        assertThat(storage.attemptsOf(3)).isEmpty(); // the queued attempt never ran
        assertThat(report.counts()).isEqualTo(new UploadCounts(4, 0, 1, 0, 4));
        assertThat(liveThreads(name)).isEmpty();
    }

    @Test
    @DisplayName("Ex13.3 · (5) a read cut short by stop() is not reported as a read failure")
    void aReadCutShortByStopIsNotAFailure() throws Exception {
        Gate reading = gate();
        FakeFile file = new FakeFile(10, gauge).stallAt(0, reading);
        String name = nextName();
        UploadPipeline pipeline =
                started(file, storage, new MemoryProgressStore(storage), new PipelineConfig(name, 1, 1, QUICK_RETRY));
        Awaitility.await().atMost(BOUND).until(() -> reading.entered() == 1);

        UploadReport report = pipeline.stop(BOUND, BOUND);

        assertThat(reading.interrupted()).isEqualTo(1);
        assertThat(report.readFailure()).isEmpty();
        assertThat(report.forced()).isFalse();
        assertThat(report.counts()).isEqualTo(new UploadCounts(0, 0, 0, 0, 0));
        assertThat(liveThreads(name)).isEmpty();
    }

    @Test
    @DisplayName("Ex13.3 · (5) an interrupted stop() cancels at once and rethrows the interrupt")
    void anInterruptedStopCancelsAtOnce() throws Exception {
        Gate never = gate();
        storage.stallAt(0, never);
        String name = nextName();
        UploadPipeline pipeline = started(
                new FakeFile(5, gauge),
                storage,
                new MemoryProgressStore(storage),
                new PipelineConfig(name, 1, 1, QUICK_RETRY));
        Awaitility.await().atMost(BOUND).until(() -> never.entered() == 1);

        CompletableFuture<Throwable> outcome = new CompletableFuture<>();
        Thread caller = Thread.ofPlatform().start(() -> {
            try {
                pipeline.stop(Duration.ofMinutes(1), BOUND);
                outcome.complete(null);
            } catch (Throwable t) {
                outcome.complete(t);
            }
        });
        ThreadStates.awaitWaiting(caller);
        caller.interrupt();

        assertThat(outcome.get(BOUND.toSeconds(), java.util.concurrent.TimeUnit.SECONDS))
                .isInstanceOf(InterruptedException.class);
        assertThat(never.interrupted()).isEqualTo(1);
        Awaitility.await().atMost(BOUND).until(() -> liveThreads(name).isEmpty());
    }

    // (6) ----------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex13.3 · (6) after a mixed run the counts add up and match what the storage saw")
    void countsAddUpAfterAMixedRun() throws Exception {
        LongStream.range(0, 100).filter(i -> i % 10 == 0).forEach(i -> storage.failFirst(i, 1));
        storage.alwaysFail(55);
        UploadPipeline pipeline =
                started(new FakeFile(100, gauge), new MemoryProgressStore(storage), config(3, 3, QUICK_RETRY));

        assertThat(pipeline.awaitCompletion(BOUND)).isTrue();
        UploadReport report = pipeline.stop(BOUND, BOUND);
        UploadCounts counts = report.counts();

        assertThat(counts).isEqualTo(new UploadCounts(100, 99, 12, 1, 0));
        assertThat(counts.addsUp()).isTrue();
        assertThat(storage.attempts()).hasSize((int) (counts.uploaded() + counts.retried() + counts.failed()));
        assertThat(storage.uploaded()).hasSize((int) counts.uploaded());
        assertThat(report.lastContiguous()).isEqualTo(54);
    }

    @Test
    @DisplayName("Ex13.3 · (6) a read failure ends the run and is reported, and the chunks read before it add up")
    void aReadFailureEndsTheRunAndIsReported() throws Exception {
        IOException diskGone = new IOException("disk gone");
        FakeFile file = new FakeFile(20, gauge).failAt(7, diskGone);
        UploadPipeline pipeline = started(file, new MemoryProgressStore(storage), config(2, 2, QUICK_RETRY));

        assertThat(pipeline.awaitCompletion(BOUND)).isTrue();
        UploadReport report = pipeline.stop(BOUND, BOUND);

        assertThat(report.readFailure()).containsSame(diskGone);
        assertThat(report.counts()).isEqualTo(new UploadCounts(7, 7, 0, 0, 0));
        assertThat(report.counts().addsUp()).isTrue();
        assertThat(report.lastContiguous()).isEqualTo(6);
    }

    // helpers ------------------------------------------------------------------------------------------------------

    private UploadPipeline started(FakeFile file, ProgressStore store, PipelineConfig config) {
        return started(file, storage, store, config);
    }

    private UploadPipeline started(FakeFile file, FakeStorage to, ProgressStore store, PipelineConfig config) {
        UploadPipeline pipeline = new UploadPipeline(file, to, store, config);
        pipelines.add(pipeline);
        pipeline.start();
        return pipeline;
    }

    private static PipelineConfig config(int uploaders, int buffered, RetryPolicy retry) {
        return new PipelineConfig(nextName(), uploaders, buffered, retry);
    }

    private static String nextName() {
        return "ex3p" + PIPELINES.incrementAndGet();
    }

    private Gate gate() {
        Gate gate = new Gate();
        gates.add(gate);
        return gate;
    }

    private static UploadReport stop(UploadPipeline pipeline, Duration grace, Duration afterCancel) {
        try {
            return pipeline.stop(grace, afterCancel);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Long> sorted(List<Long> indexes) {
        return indexes.stream().sorted().toList();
    }

    private static List<Long> range(long from, long to) {
        return LongStream.range(from, to).boxed().toList();
    }

    private static boolean waitsIn(Thread thread, Class<?> type) {
        return Arrays.stream(thread.getStackTrace())
                .anyMatch(frame -> frame.getClassName().equals(type.getName()));
    }

    private static List<Thread> liveThreads(String pipelineName) {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith(pipelineName + "-"))
                .filter(Thread::isAlive)
                .toList();
    }
}
