package dev.interview.jvm.m09.ex2;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class SafeNativeBufferTest {

    private static final Duration LIMIT = Duration.ofSeconds(5);
    private static final int MAX_GC_REQUESTS = 20;
    private static final Duration STEP = Duration.ofMillis(100);
    private static final String LEAK = "leaked, released by Cleaner";

    // System.getLogger is backed by java.util.logging here (no other LoggerFinder on the class path), so the test
    // listens on the logger of the same name. Holding it in a static field keeps it the same instance.
    private static final Logger JUL = Logger.getLogger(SafeNativeBuffer.class.getName());

    private final ResourceRegistry registry = new ResourceRegistry();
    private final RecordingHandler log = new RecordingHandler();

    @BeforeEach
    void listen() {
        JUL.addHandler(log);
        JUL.setUseParentHandlers(false);
    }

    @AfterEach
    void stopListening() {
        JUL.removeHandler(log);
        JUL.setUseParentHandlers(true);
    }

    @Test
    @DisplayName("Ex09.2 · (1) close() frees the block exactly once, however many times it is called")
    void close_freesOnce_whenCalledRepeatedly() {
        long id;
        try (SafeNativeBuffer buffer = new SafeNativeBuffer(registry, 16)) {
            id = buffer.id();
            buffer.put(0, (byte) 7);
            assertThat(buffer.get(0)).isEqualTo((byte) 7);
            buffer.close(); // an early close, then the one try-with-resources adds
        }

        assertThat(registry.freeCount(id)).isEqualTo(1);
    }

    @RepeatedTest(20)
    @DisplayName("Ex09.2 · (1) two threads closing at once both return, and the block is freed once")
    void close_freesOnce_whenTwoThreadsRace() throws Exception {
        SafeNativeBuffer buffer = new SafeNativeBuffer(registry, 16);
        CountDownLatch start = new CountDownLatch(1);
        Thread first = Thread.ofPlatform().start(() -> closeAfter(start, buffer));
        Thread second = Thread.ofPlatform().start(() -> closeAfter(start, buffer));

        start.countDown();

        assertThat(first.join(LIMIT)).isTrue();
        assertThat(second.join(LIMIT)).isTrue();
        assertThat(registry.freeCount(buffer.id())).isEqualTo(1);
    }

    @Test
    @DisplayName("Ex09.2 · (2) the cleaning action is a static nested class with no field that can reach the buffer")
    void cleaningAction_cannotReachItsBuffer() {
        List<Class<?>> actions = Arrays.stream(SafeNativeBuffer.class.getDeclaredClasses())
                .filter(Runnable.class::isAssignableFrom)
                .toList();

        assertThat(actions).hasSize(1);
        Class<?> action = actions.getFirst();
        assertThat(Modifier.isStatic(action.getModifiers())).isTrue();
        assertThat(Arrays.stream(action.getDeclaredFields()).map(Field::getType))
                .doesNotContain(SafeNativeBuffer.class, Object.class, Runnable.class)
                .containsOnly(ResourceRegistry.class, long.class, boolean.class);
    }

    @Test
    @DisplayName("Ex09.2 · (3) a buffer nobody closes is freed once by the Cleaner after it becomes unreachable")
    void forgottenBuffer_isFreedByTheCleaner() throws Exception {
        long id = allocateAndForget();

        assertThat(requestGcUntilFreed(id)).isTrue();
        assertThat(registry.freeCount(id)).isEqualTo(1);
    }

    @Test
    @DisplayName("Ex09.2 · (4) the safety net logs a leak warning that names the buffer id")
    void forgottenBuffer_isLoggedAsALeak() throws Exception {
        long id = allocateAndForget();

        // Release logs before it frees, and awaitFree waits on the free, so the record is there when it returns.
        assertThat(requestGcUntilFreed(id)).isTrue();

        assertThat(log.records())
                .filteredOn(r -> log.message(r).startsWith("buffer " + id + " "))
                .singleElement()
                .satisfies(r -> assertThat(r.getLevel()).isEqualTo(Level.WARNING))
                .satisfies(r -> assertThat(log.message(r))
                        .isEqualTo("buffer " + id + " " + LEAK + ": close() was never called"));
    }

    @Test
    @DisplayName("Ex09.2 · (4) close() never logs the warning: single, repeated, try-with-resources or concurrent")
    void close_neverLogsALeak() throws Exception {
        SafeNativeBuffer once = new SafeNativeBuffer(registry, 16);
        once.close();
        SafeNativeBuffer twice = new SafeNativeBuffer(registry, 16);
        twice.close();
        twice.close();
        try (SafeNativeBuffer scoped = new SafeNativeBuffer(registry, 16)) {
            scoped.put(1, (byte) 1);
        }
        SafeNativeBuffer raced = new SafeNativeBuffer(registry, 16);
        CountDownLatch start = new CountDownLatch(1);
        Thread other = Thread.ofPlatform().start(() -> closeAfter(start, raced));
        start.countDown();
        raced.close();
        assertThat(other.join(LIMIT)).isTrue();

        // clean() runs the action on the closing thread, and never again, so a collection cannot add a record.
        System.gc();
        assertThat(log.records()).noneMatch(r -> log.message(r).contains(LEAK));
    }

    @Test
    @DisplayName("Ex09.2 · (5) a closed buffer refuses put and get with IllegalStateException")
    void closedBuffer_refusesUse() {
        SafeNativeBuffer buffer = new SafeNativeBuffer(registry, 16);
        buffer.close();

        assertThatThrownBy(() -> buffer.put(0, (byte) 1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("buffer " + buffer.id() + " is closed");
        assertThatThrownBy(() -> buffer.get(0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("buffer " + buffer.id() + " is closed");
        assertThat(registry.freeCount(buffer.id())).isEqualTo(1);
    }

    // In its own method, so no local of the test method keeps the buffer reachable.
    private long allocateAndForget() {
        SafeNativeBuffer forgotten = new SafeNativeBuffer(registry, 16);
        forgotten.put(0, (byte) 1);
        return forgotten.id(); // no close(): only the Cleaner can free it
    }

    // Bounded: at most 20 collection requests, each followed by a timed wait on the free, never a sleep.
    private boolean requestGcUntilFreed(long id) throws InterruptedException {
        long deadline = System.nanoTime() + LIMIT.toNanos();
        for (int i = 0; i < MAX_GC_REQUESTS && System.nanoTime() < deadline; i++) {
            System.gc();
            if (registry.awaitFree(id, STEP)) {
                return true;
            }
        }
        return false;
    }

    private static void closeAfter(CountDownLatch start, SafeNativeBuffer buffer) {
        try {
            start.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        buffer.close();
    }

    private static final class RecordingHandler extends Handler {
        private final List<LogRecord> records = new CopyOnWriteArrayList<>();
        private final SimpleFormatter formatter = new SimpleFormatter();

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}

        List<LogRecord> records() {
            return records;
        }

        String message(LogRecord record) {
            return formatter.formatMessage(record);
        }
    }
}
