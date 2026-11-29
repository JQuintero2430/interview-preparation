package dev.interview.javalanguage.m07.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Random;
import java.util.SplittableRandom;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import java.util.random.RandomGeneratorFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Library additions since Java 8 that no other module of the guide owns.
class LibraryAdditionsTest {

    @Test
    @DisplayName("M07 §8 · Math.absExact(Integer.MIN_VALUE) throws ArithmeticException; Math.abs returns MIN_VALUE")
    void absExact_throwsWhereAbsOverflows() {
        assertThat(Math.abs(Integer.MIN_VALUE)).isEqualTo(Integer.MIN_VALUE);
        assertThatThrownBy(() -> Math.absExact(Integer.MIN_VALUE))
                .isInstanceOf(ArithmeticException.class)
                .hasMessage("Overflow to represent absolute value of Integer.MIN_VALUE");
    }

    @Test
    @DisplayName("M07 §8 · Math.clamp saturates a long into int bounds and rejects min > max")
    void clamp_saturates() {
        assertThat(Math.clamp(150L, 0, 100)).isEqualTo(100);
        assertThat(Math.clamp(-5L, 0, 100)).isZero();
        assertThat(Math.clamp(Long.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE))
                .isEqualTo(Integer.MAX_VALUE);
        assertThatThrownBy(() -> Math.clamp(1L, 10, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("M07 §8 · HexFormat formats and parses hex without hand-written loops")
    void hexFormat_roundTrips() {
        byte[] bytes = {(byte) 0xCA, (byte) 0xFE, 0x01};

        assertThat(HexFormat.of().formatHex(bytes)).isEqualTo("cafe01");
        assertThat(HexFormat.ofDelimiter(":").withUpperCase().formatHex(bytes)).isEqualTo("CA:FE:01");
        assertThat(HexFormat.of().parseHex("cafe01")).containsExactly(bytes);
        assertThatThrownBy(() -> HexFormat.of().parseHex("caf")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("M07 §8 · RandomGenerator.of(\"L64X128MixRandom\") exists; the default is L32X64MixRandom")
    void randomGenerator_algorithmsByName() {
        assertThat(RandomGenerator.of("L64X128MixRandom")).isNotNull();
        assertThat(RandomGenerator.getDefault().getClass().getSimpleName()).isEqualTo("L32X64MixRandom");
        assertThatThrownBy(() -> RandomGenerator.of("NoSuchRandom")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("M07 §8 · a seeded generator from RandomGeneratorFactory repeats its sequence")
    void randomGeneratorFactory_seededIsRepeatable() {
        RandomGeneratorFactory<RandomGenerator> factory = RandomGeneratorFactory.of("L64X128MixRandom");

        int[] first = factory.create(42L).ints(5, 0, 1000).toArray();
        int[] second = factory.create(42L).ints(5, 0, 1000).toArray();

        assertThat(second).containsExactly(first);
    }

    @Test
    @DisplayName("M07 §8 · ProcessHandle.current() gives the JVM's own pid without parsing a JMX name")
    void processHandle_current() {
        ProcessHandle self = ProcessHandle.current();

        assertThat(self.pid()).isPositive();
        assertThat(self.isAlive()).isTrue();
        assertThat(self.info().command()).isPresent();
    }

    @Test
    @DisplayName("M07 §8 · Math.divideExact(MIN_VALUE, -1) throws; Math.ceilDiv rounds toward positive infinity")
    void divideExactAndCeilDiv() {
        assertThat(Integer.MIN_VALUE / -1).isEqualTo(Integer.MIN_VALUE);
        assertThatThrownBy(() -> Math.divideExact(Integer.MIN_VALUE, -1)).isInstanceOf(ArithmeticException.class);
        assertThat(Math.ceilDiv(7, 2)).isEqualTo(4);
        assertThat(Math.ceilDiv(-7, 2)).isEqualTo(-3);
    }

    @Test
    @DisplayName("M07 §8 · Random, SplittableRandom, ThreadLocalRandom and SecureRandom are RandomGenerators")
    void legacyGenerators_implementTheInterface() {
        assertThat(new Random()).isInstanceOf(RandomGenerator.class);
        assertThat(new SplittableRandom()).isInstanceOf(RandomGenerator.class);
        assertThat(ThreadLocalRandom.current()).isInstanceOf(RandomGenerator.class);
        assertThat(new SecureRandom()).isInstanceOf(RandomGenerator.class);
    }
}
