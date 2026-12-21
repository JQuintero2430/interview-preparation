package dev.interview.concurrency.m11.ex2;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// Exercise 11.2: every criterion runs against the solution (BoundedBuffer) and the alternative
// (ConditionBoundedBuffer), except the source check of criterion 6, which is about the solution's construction.
class BoundedBufferTest {

    private static final Duration GIVE_UP = Duration.ofMillis(200);
    private static final Duration BOUND = Duration.ofSeconds(2);
    private static final int THREADS_EACH = 4;
    private static final int ITEMS_EACH = 2_500; // 4 producers x 2,500 = 10,000 items
    private static final int REPETITIONS = 20;
    private static final ThreadMXBean THREAD_BEAN = ManagementFactory.getThreadMXBean();

    // One implementation under test: how to build it, and how to wake every waiter without changing the buffer,
    // which is what a spurious wake-up or a notifyAll meant for other threads does.
    record Implementation(
            String name, IntFunction<BlockingBuffer<String>> factory, Consumer<BlockingBuffer<?>> wakeAllWaiters) {

        BlockingBuffer<String> withCapacity(int capacity) {
            return factory.apply(capacity);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Implementation> implementations() {
        return Stream.of(
                new Implementation("BoundedBuffer", BoundedBuffer::new, BoundedBufferTest::notifyAllOnTheMonitor),
                new Implementation(
                        "ConditionBoundedBuffer",
                        ConditionBoundedBuffer::new,
                        BoundedBufferTest::signalAllOnBothConditions));
    }

    static Stream<Arguments> repeatedImplementations() {
        return implementations()
                .flatMap(impl -> IntStream.rangeClosed(1, REPETITIONS).mapToObj(run -> Arguments.of(impl, run)));
    }

    // (1) put and take wait on their conditions

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (1) put waits (WAITING) while the buffer is full and adds its item after a take")
    void putWaitsWhileFull(Implementation impl) throws Exception {
        BlockingBuffer<String> buffer = full(impl, "a", "b");

        Attempt<Void> producer = Attempt.start("ex2-producer", () -> put(buffer, "c"));
        ThreadStates.awaitState(producer.thread(), Thread.State.WAITING);
        assertThat(producer.isDone()).isFalse();
        assertThat(buffer.size()).isEqualTo(2);

        assertThat(buffer.take()).isEqualTo("a");
        producer.await();
        assertThat(drain(buffer)).containsExactly("b", "c");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (1) take waits (WAITING) while the buffer is empty and returns the next item put")
    void takeWaitsWhileEmpty(Implementation impl) throws Exception {
        BlockingBuffer<String> buffer = impl.withCapacity(2);

        Attempt<String> consumer = Attempt.start("ex2-consumer", buffer::take);
        ThreadStates.awaitState(consumer.thread(), Thread.State.WAITING);
        assertThat(consumer.isDone()).isFalse();

        buffer.put("x");
        assertThat(consumer.await()).isEqualTo("x");
        assertThat(buffer.isEmpty()).isTrue();
    }

    // (2) no item lost or duplicated

    @ParameterizedTest(name = "[{index}] {0}, run {1}")
    @MethodSource("repeatedImplementations")
    @DisplayName("Ex11.2 · (2) 4 producers and 4 consumers move 10,000 items: every item is taken exactly once")
    void everyItemIsTakenExactlyOnce(Implementation impl, int run) throws Exception {
        BlockingBuffer<String> buffer = impl.withCapacity(4);
        CountDownLatch go = new CountDownLatch(1);
        List<Attempt<?>> producers = startProducers(buffer, go);
        List<Attempt<List<String>>> consumers = new ArrayList<>();
        for (int c = 0; c < THREADS_EACH; c++) {
            consumers.add(Attempt.start("ex2-consumer-" + c, () -> takeMany(buffer, go, ITEMS_EACH)));
        }

        go.countDown();
        List<String> received = new ArrayList<>();
        for (Attempt<List<String>> consumer : consumers) {
            received.addAll(consumer.await());
        }
        awaitAll(producers);

        assertThat(received).containsExactlyInAnyOrderElementsOf(allProduced());
        assertThat(buffer.isEmpty()).isTrue();
    }

    // (3) timed offer and poll

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (3) offer gives up with false after its timeout, and a producer blocked in put still"
            + " waits and is served later")
    void timedOfferGivesUpWithoutDisturbingABlockedProducer(Implementation impl) throws Exception {
        BlockingBuffer<String> buffer = full(impl, "a");
        Attempt<Void> producer = Attempt.start("ex2-producer", () -> put(buffer, "b"));
        ThreadStates.awaitState(producer.thread(), Thread.State.WAITING);

        long start = System.nanoTime();
        boolean offered = buffer.offer("c", GIVE_UP);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(offered).isFalse();
        assertThat(elapsed).isGreaterThanOrEqualTo(GIVE_UP).isLessThan(BOUND);
        assertThat(producer.thread().getState()).isEqualTo(Thread.State.WAITING);
        assertThat(buffer.size()).isEqualTo(1);
        assertThat(buffer.take()).isEqualTo("a");
        producer.await();
        assertThat(drain(buffer)).containsExactly("b");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (3) poll gives up empty after its timeout, and a consumer blocked in take still waits"
            + " and gets the next item")
    void timedPollGivesUpWithoutDisturbingABlockedConsumer(Implementation impl) throws Exception {
        BlockingBuffer<String> buffer = impl.withCapacity(1);
        Attempt<String> consumer = Attempt.start("ex2-consumer", buffer::take);
        ThreadStates.awaitState(consumer.thread(), Thread.State.WAITING);

        long start = System.nanoTime();
        Optional<String> polled = buffer.poll(GIVE_UP);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(polled).isEmpty();
        assertThat(elapsed).isGreaterThanOrEqualTo(GIVE_UP).isLessThan(BOUND);
        assertThat(consumer.thread().getState()).isEqualTo(Thread.State.WAITING);
        buffer.put("x");
        assertThat(consumer.await()).isEqualTo("x");
        assertThat(buffer.isEmpty()).isTrue();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (3) offer and poll succeed at once when they can, and as soon as space or an item"
            + " arrives while they wait (TIMED_WAITING)")
    void timedCallsSucceedAsSoonAsTheyCan(Implementation impl) throws Exception {
        BlockingBuffer<String> buffer = impl.withCapacity(1);
        assertThat(buffer.offer("a", Duration.ZERO)).isTrue();
        assertThat(buffer.offer("b", Duration.ZERO)).isFalse();

        Attempt<Boolean> offer = Attempt.start("ex2-offer", () -> buffer.offer("b", Duration.ofMinutes(1)));
        ThreadStates.awaitState(offer.thread(), Thread.State.TIMED_WAITING);
        assertThat(buffer.take()).isEqualTo("a");
        assertThat(offer.await()).isTrue();

        assertThat(buffer.poll(Duration.ZERO)).contains("b");
        assertThat(buffer.poll(Duration.ZERO)).isEmpty();
        Attempt<Optional<String>> poll = Attempt.start("ex2-poll", () -> buffer.poll(Duration.ofMinutes(1)));
        ThreadStates.awaitState(poll.thread(), Thread.State.TIMED_WAITING);
        buffer.put("c");
        assertThat(poll.await()).contains("c");
    }

    // (4) interruption

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (4) an interrupted put throws InterruptedException and its item never enters the buffer")
    void interruptedPutLeavesTheBufferUnchanged(Implementation impl) throws Exception {
        BlockingBuffer<String> buffer = full(impl, "a");
        Attempt<Void> producer = Attempt.start("ex2-producer", () -> put(buffer, "b"));
        ThreadStates.awaitState(producer.thread(), Thread.State.WAITING);

        producer.thread().interrupt();

        assertThatThrownBy(producer::await).isInstanceOf(InterruptedException.class);
        assertThat(drain(buffer)).containsExactly("a");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (4) an interrupted take or timed poll throws InterruptedException and the next item"
            + " stays in the buffer")
    void interruptedTakeLeavesTheBufferUnchanged(Implementation impl) throws Exception {
        BlockingBuffer<String> buffer = impl.withCapacity(1);
        Attempt<String> consumer = Attempt.start("ex2-consumer", buffer::take);
        Attempt<Optional<String>> poller = Attempt.start("ex2-poller", () -> buffer.poll(Duration.ofMinutes(1)));
        ThreadStates.awaitState(consumer.thread(), Thread.State.WAITING);
        ThreadStates.awaitState(poller.thread(), Thread.State.TIMED_WAITING);

        consumer.thread().interrupt();
        poller.thread().interrupt();

        assertThatThrownBy(consumer::await).isInstanceOf(InterruptedException.class);
        assertThatThrownBy(poller::await).isInstanceOf(InterruptedException.class);
        buffer.put("x");
        assertThat(drain(buffer)).containsExactly("x");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (4) a caller already interrupted is refused by every waiting method, even one that would"
            + " not wait, and the status is cleared")
    void alreadyInterruptedCallerChangesNothing(Implementation impl) {
        BlockingBuffer<String> buffer = impl.withCapacity(2);
        assertRefusedWhenInterrupted(() -> buffer.put("a"));
        assertRefusedWhenInterrupted(() -> buffer.offer("a", Duration.ZERO));
        assertThat(buffer.isEmpty()).isTrue();

        assertThat(offerNow(buffer, "x")).isTrue();
        assertRefusedWhenInterrupted(buffer::take);
        assertRefusedWhenInterrupted(() -> buffer.poll(Duration.ZERO));
        assertThat(drain(buffer)).containsExactly("x");
    }

    // (5) size and isEmpty under concurrent use

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (5) under 4 producers and 4 consumers, size() stays between 0 and the capacity")
    void sizeStaysWithinBounds(Implementation impl) throws Exception {
        BlockingBuffer<String> buffer = impl.withCapacity(4);
        CountDownLatch go = new CountDownLatch(1);
        List<Attempt<?>> workers = new ArrayList<>(startProducers(buffer, go));
        for (int c = 0; c < THREADS_EACH; c++) {
            workers.add(Attempt.start("ex2-consumer-" + c, () -> takeMany(buffer, go, ITEMS_EACH)));
        }

        go.countDown();
        List<Integer> sizes = sampleSizesWhileRunning(buffer, workers);
        awaitAll(workers);

        assertThat(sizes).isNotEmpty().allSatisfy(size -> assertThat(size).isBetween(0, 4));
        assertThat(buffer.size()).isZero();
        assertThat(buffer.isEmpty()).isTrue();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (5) with only producers size() never decreases and isEmpty() never returns to true;"
            + " with only consumers the reverse")
    void sizeAndIsEmptyMoveOneWayWithOneKindOfThread(Implementation impl) throws Exception {
        int capacity = 64;
        BlockingBuffer<String> buffer = impl.withCapacity(capacity);
        List<Attempt<?>> producers = new ArrayList<>();
        for (int p = 0; p < THREADS_EACH; p++) {
            String prefix = "p" + p + "-";
            producers.add(Attempt.start("ex2-producer-" + p, () -> putMany(buffer, prefix, capacity / THREADS_EACH)));
        }
        List<Sample> filling = sampleWhileRunning(buffer, producers);
        awaitAll(producers);
        assertThat(buffer.size()).isEqualTo(capacity);

        List<Attempt<?>> consumers = new ArrayList<>();
        for (int c = 0; c < THREADS_EACH; c++) {
            consumers.add(Attempt.start("ex2-consumer-" + c, () -> takeMany(buffer, null, capacity / THREADS_EACH)));
        }
        List<Sample> draining = sampleWhileRunning(buffer, consumers);
        awaitAll(consumers);

        assertOneWay(filling, true);
        assertOneWay(draining, false);
        assertThat(buffer.isEmpty()).isTrue();
    }

    // (6) a wake-up that changes nothing, and the solution's construction

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (6) a consumer woken while the buffer is still empty re-tests, waits again, and takes"
            + " the next item")
    void wokenConsumerWaitsAgainWhileEmpty(Implementation impl) throws Exception {
        BlockingBuffer<String> buffer = impl.withCapacity(1);
        Attempt<String> consumer = Attempt.start("ex2-consumer", buffer::take);
        ThreadStates.awaitState(consumer.thread(), Thread.State.WAITING);
        long waitsBefore = waitedCount(consumer.thread());

        impl.wakeAllWaiters().accept(buffer);
        awaitWaitingAgain(consumer, waitsBefore);

        assertThat(consumer.isDone())
                .as("the woken consumer went back to waiting")
                .isFalse();
        buffer.put("x");
        assertThat(consumer.await()).isEqualTo("x");
        assertThat(buffer.isEmpty()).isTrue();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (6) a producer woken while the buffer is still full re-tests, waits again, and never"
            + " over-fills it")
    void wokenProducerWaitsAgainWhileFull(Implementation impl) throws Exception {
        BlockingBuffer<String> buffer = full(impl, "a");
        Attempt<Void> producer = Attempt.start("ex2-producer", () -> put(buffer, "b"));
        ThreadStates.awaitState(producer.thread(), Thread.State.WAITING);
        long waitsBefore = waitedCount(producer.thread());

        impl.wakeAllWaiters().accept(buffer);
        awaitWaitingAgain(producer, waitsBefore);

        assertThat(producer.isDone())
                .as("the woken producer went back to waiting")
                .isFalse();
        assertThat(buffer.size()).isEqualTo(1);
        assertThat(buffer.take()).isEqualTo("a");
        producer.await();
        assertThat(drain(buffer)).containsExactly("b");
    }

    @Test
    @DisplayName("Ex11.2 · (6) the solution is built on one private monitor: no java.util.concurrent type, no"
            + " synchronized method, notifyAll and never notify")
    void solutionUsesOnlyOnePrivateMonitor() throws Exception {
        String source = Files.readString(Path.of("src/main/java/dev/interview/concurrency/m11/ex2/BoundedBuffer.java"));
        assertThat(source)
                .doesNotContain("java.util.concurrent")
                .doesNotContain("synchronized (this)")
                .doesNotContainPattern("\\bnotify\\(")
                .contains("lock.notifyAll()", "lock.wait(");

        Field lock = BoundedBuffer.class.getDeclaredField("lock");
        assertThat(lock.getType()).isEqualTo(Object.class);
        assertThat(Modifier.isPrivate(lock.getModifiers()) && Modifier.isFinal(lock.getModifiers()))
                .isTrue();
        assertThat(Arrays.stream(BoundedBuffer.class.getDeclaredFields())
                        .map(f -> f.getType().getPackageName()))
                .doesNotContain("java.util.concurrent", "java.util.concurrent.locks", "java.util.concurrent.atomic");
        assertThat(Arrays.stream(BoundedBuffer.class.getDeclaredMethods()).map(Method::getModifiers))
                .noneMatch(Modifier::isSynchronized);
    }

    // helpers

    private record Sample(int size, boolean empty) {}

    @FunctionalInterface
    private interface BufferCall {
        void call() throws InterruptedException;
    }

    private static BlockingBuffer<String> full(Implementation impl, String... items) throws InterruptedException {
        BlockingBuffer<String> buffer = impl.withCapacity(items.length);
        for (String item : items) {
            buffer.put(item);
        }
        return buffer;
    }

    private static Void put(BlockingBuffer<String> buffer, String item) throws InterruptedException {
        buffer.put(item);
        return null;
    }

    private static boolean offerNow(BlockingBuffer<String> buffer, String item) {
        try {
            return buffer.offer(item, Duration.ZERO);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    private static List<String> drain(BlockingBuffer<String> buffer) {
        List<String> items = new ArrayList<>();
        try {
            for (Optional<String> next = buffer.poll(Duration.ZERO);
                    next.isPresent();
                    next = buffer.poll(Duration.ZERO)) {
                items.add(next.get());
            }
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        return items;
    }

    private static void assertRefusedWhenInterrupted(BufferCall call) {
        Thread.currentThread().interrupt();
        assertThatThrownBy(call::call).isInstanceOf(InterruptedException.class);
        assertThat(Thread.interrupted()).as("status cleared by the throw").isFalse();
    }

    private static List<Attempt<?>> startProducers(BlockingBuffer<String> buffer, CountDownLatch go) {
        List<Attempt<?>> producers = new ArrayList<>();
        for (int p = 0; p < THREADS_EACH; p++) {
            String prefix = "p" + p + "-";
            producers.add(Attempt.start("ex2-producer-" + p, () -> {
                go.await();
                return putMany(buffer, prefix, ITEMS_EACH);
            }));
        }
        return producers;
    }

    private static Void putMany(BlockingBuffer<String> buffer, String prefix, int count) throws InterruptedException {
        for (int i = 0; i < count; i++) {
            buffer.put(prefix + i);
        }
        return null;
    }

    private static List<String> takeMany(BlockingBuffer<String> buffer, CountDownLatch go, int count)
            throws InterruptedException {
        if (go != null) {
            go.await();
        }
        List<String> taken = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            taken.add(buffer.take());
        }
        return taken;
    }

    private static List<String> allProduced() {
        List<String> expected = new ArrayList<>();
        for (int p = 0; p < THREADS_EACH; p++) {
            for (int i = 0; i < ITEMS_EACH; i++) {
                expected.add("p" + p + "-" + i);
            }
        }
        return expected;
    }

    private static void awaitAll(List<? extends Attempt<?>> attempts) throws Exception {
        for (Attempt<?> attempt : attempts) {
            attempt.await();
        }
    }

    private static boolean anyRunning(List<? extends Attempt<?>> attempts) {
        return attempts.stream().anyMatch(attempt -> !attempt.isDone());
    }

    private static List<Integer> sampleSizesWhileRunning(BlockingBuffer<String> buffer, List<Attempt<?>> workers) {
        return sampleWhileRunning(buffer, workers).stream().map(Sample::size).toList();
    }

    // One reader, many samples: each call takes the buffer's lock, so successive samples are in the buffer's order.
    private static List<Sample> sampleWhileRunning(BlockingBuffer<String> buffer, List<Attempt<?>> workers) {
        List<Sample> samples = new ArrayList<>();
        long deadline = System.nanoTime() + Attempt.BOUND.toNanos();
        while (anyRunning(workers) && System.nanoTime() - deadline < 0) {
            samples.add(new Sample(buffer.size(), buffer.isEmpty()));
        }
        samples.add(new Sample(buffer.size(), buffer.isEmpty()));
        return samples;
    }

    private static void assertOneWay(List<Sample> samples, boolean filling) {
        for (int i = 1; i < samples.size(); i++) {
            Sample before = samples.get(i - 1);
            Sample after = samples.get(i);
            if (filling) {
                assertThat(after.size()).isGreaterThanOrEqualTo(before.size());
                assertThat(!before.empty() && after.empty())
                        .as("isEmpty() back to true")
                        .isFalse();
            } else {
                assertThat(after.size()).isLessThanOrEqualTo(before.size());
                assertThat(before.empty() && !after.empty())
                        .as("isEmpty() back to false")
                        .isFalse();
            }
        }
    }

    private static long waitedCount(Thread thread) {
        return THREAD_BEAN.getThreadInfo(thread.threadId()).getWaitedCount();
    }

    // The thread left its wait (or ended) and is waiting again: its waited count grew and its state is WAITING.
    private static void awaitWaitingAgain(Attempt<?> attempt, long waitsBefore) {
        Thread thread = attempt.thread();
        long deadline = System.nanoTime() + Attempt.BOUND.toNanos();
        while (!attempt.isDone() && !(waitedCount(thread) > waitsBefore && thread.getState() == Thread.State.WAITING)) {
            if (System.nanoTime() - deadline > 0) {
                throw new IllegalStateException(thread.getName() + " did not wait again: " + thread.getState());
            }
            LockSupport.parkNanos(Duration.ofMillis(1).toNanos());
        }
    }

    private static void notifyAllOnTheMonitor(BlockingBuffer<?> buffer) {
        Object lock = field(buffer, "lock");
        synchronized (lock) {
            lock.notifyAll();
        }
    }

    private static void signalAllOnBothConditions(BlockingBuffer<?> buffer) {
        ReentrantLock lock = (ReentrantLock) field(buffer, "lock");
        lock.lock();
        try {
            ((Condition) field(buffer, "notEmpty")).signalAll();
            ((Condition) field(buffer, "notFull")).signalAll();
        } finally {
            lock.unlock();
        }
    }

    private static Object field(Object target, String name) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
