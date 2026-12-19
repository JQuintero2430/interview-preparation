package dev.interview.concurrency.m11.s12;

import static org.assertj.core.api.Assertions.assertThat;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.TestReporter;

// M11 §12: a shared non-thread-safe helper vs an immutable one. Eight threads parse every day of 2026 at once. The
// immutable DateTimeFormatter and one SimpleDateFormat per thread are asserted as invariants; the shared
// SimpleDateFormat only against its permitted set, because whether it fails on a given run is not guaranteed.
class SharedFormatterTest {

    private static final int THREADS = 8;
    private static final List<LocalDate> DAYS_OF_2026 = IntStream.range(0, 365)
            .mapToObj(i -> LocalDate.of(2026, 1, 1).plusDays(i))
            .toList();

    @RepeatedTest(20)
    @DisplayName("M11 §12 · DateTimeFormatter shared by threads always parses correctly")
    void sharedDateTimeFormatter_isAlwaysCorrect() throws InterruptedException {
        List<Outcome> outcomes = Concurrently.run(THREADS, thread -> parseAll(DayParser::parse));

        assertThat(outcomes).hasSize(THREADS * DAYS_OF_2026.size()).allMatch(Outcome::correct);
    }

    @RepeatedTest(20)
    @DisplayName("M11 §12 · one SimpleDateFormat per thread, as its Javadoc recommends, always parses correctly")
    void simpleDateFormatPerThread_isAlwaysCorrect() throws InterruptedException {
        ThreadLocal<SimpleDateFormat> perThread = ThreadLocal.withInitial(LegacyDayParser::utcDays);

        List<Outcome> outcomes = Concurrently.run(
                THREADS, thread -> parseAll(text -> toLocalDate(perThread.get().parse(text))));

        assertThat(outcomes).hasSize(THREADS * DAYS_OF_2026.size()).allMatch(Outcome::correct);
    }

    @RepeatedTest(20)
    @DisplayName("M11 §12 · a shared SimpleDateFormat used by several threads may fail: each parse returns the right"
            + " day, a wrong day or an exception (permitted set)")
    void sharedSimpleDateFormat_staysWithinThePermittedSet(TestReporter reporter) throws InterruptedException {
        List<Outcome> outcomes =
                Concurrently.run(THREADS, thread -> parseAll(text -> toLocalDate(LegacyDayParser.parse(text))));

        // Permitted set only: every call ends (no hang) with one of three outcomes. Whether any call fails on a given
        // run is not asserted.
        assertThat(outcomes)
                .hasSize(THREADS * DAYS_OF_2026.size())
                .allMatch(outcome -> outcome.correct() || outcome.wrongDay() || outcome.failure() != null);
        reporter.publishEntry(
                "shared SimpleDateFormat",
                "wrong days=%d, exceptions=%d of %d"
                        .formatted(
                                outcomes.stream().filter(Outcome::wrongDay).count(),
                                outcomes.stream()
                                        .filter(o -> o.failure() != null)
                                        .count(),
                                outcomes.size()));
    }

    private static List<Outcome> parseAll(DayParse parse) {
        List<Outcome> outcomes = new ArrayList<>();
        for (LocalDate day : DAYS_OF_2026) {
            outcomes.add(Outcome.of(day, parse, day.toString()));
        }
        return outcomes;
    }

    private static LocalDate toLocalDate(Date date) {
        return date.toInstant().atZone(ZoneOffset.UTC).toLocalDate();
    }

    @FunctionalInterface
    private interface DayParse {
        LocalDate parse(String text) throws ParseException;
    }

    private record Outcome(LocalDate expected, LocalDate actual, Exception failure) {

        static Outcome of(LocalDate expected, DayParse parse, String text) {
            try {
                return new Outcome(expected, parse.parse(text), null);
            } catch (ParseException | RuntimeException e) {
                return new Outcome(expected, null, e);
            }
        }

        boolean correct() {
            return expected.equals(actual);
        }

        boolean wrongDay() {
            return actual != null && !expected.equals(actual);
        }
    }
}
