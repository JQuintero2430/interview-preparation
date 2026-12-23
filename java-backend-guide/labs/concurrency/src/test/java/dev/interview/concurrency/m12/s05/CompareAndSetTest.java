package dev.interview.concurrency.m12.s05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §5: the single-threaded contract of compare-and-set. What CAS does under contention is the subject of
// AtomicCountersTest; here every result is deterministic.
class CompareAndSetTest {

    @Test
    @DisplayName("M12 §5 · compareAndSet succeeds only when the current value equals the expected one")
    void compareAndSetNeedsTheExpectedValue() {
        AtomicInteger stock = new AtomicInteger(10);

        assertThat(stock.compareAndSet(10, 9)).isTrue();
        assertThat(stock.get()).isEqualTo(9);

        assertThat(stock.compareAndSet(10, 8)).isFalse(); // expected 10, found 9: nothing is written
        assertThat(stock.get()).isEqualTo(9);
    }

    @Test
    @DisplayName("M12 §5 · compareAndExchange returns the witness value, whether or not it wrote")
    void compareAndExchangeReturnsTheWitness() {
        AtomicInteger stock = new AtomicInteger(10);

        assertThat(stock.compareAndExchange(10, 9)).isEqualTo(10); // success: the witness equals the expected value
        assertThat(stock.get()).isEqualTo(9);

        assertThat(stock.compareAndExchange(10, 8)).isEqualTo(9); // failure: the witness is what was there instead
        assertThat(stock.get()).isEqualTo(9);
    }

    @Test
    @DisplayName("M12 §5 · getAndIncrement returns the old value and incrementAndGet the new one")
    void getAndIncrementVersusIncrementAndGet() {
        AtomicInteger sequence = new AtomicInteger(41);

        assertThat(sequence.getAndIncrement()).isEqualTo(41);
        assertThat(sequence.incrementAndGet()).isEqualTo(43);
        assertThat(sequence.getAndAdd(10)).isEqualTo(43);
        assertThat(sequence.addAndGet(10)).isEqualTo(63);
    }

    @Test
    @DisplayName("M12 §5 · AtomicReference.compareAndSet compares identity (==), not equals")
    void referenceCompareAndSetUsesIdentity() {
        String current = new String("EUR");
        AtomicReference<String> currency = new AtomicReference<>(current);
        String equalButDistinct = new String("EUR");

        assertThat(equalButDistinct).isEqualTo(current).isNotSameAs(current);
        assertThat(currency.compareAndSet(equalButDistinct, "USD")).isFalse();
        assertThat(currency.compareAndSet(current, "USD")).isTrue();
    }

    @Test
    @DisplayName("M12 §5 · a boxed Integer CAS works for cached small values and fails for distinct boxes")
    void boxedIntegersCompareByIdentity() {
        AtomicReference<Integer> small = new AtomicReference<>(100);
        assertThat(small.compareAndSet(100, 101)).isTrue(); // -128..127 are boxed to cached instances (JLS 5.1.7)

        assumeTrue(Integer.valueOf(1000) != Integer.valueOf(1000), "this JVM caches boxes up to 1000");
        AtomicReference<Integer> large = new AtomicReference<>(1000);
        assertThat(large.compareAndSet(1000, 1001)).isFalse(); // each literal 1000 is boxed to a new Integer
        assertThat(large.get()).isEqualTo(1000);
    }
}
