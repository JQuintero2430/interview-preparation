package dev.interview.javalanguage.m07.ex1;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BillingCalendarTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final LocalTime TWO_THIRTY = LocalTime.of(2, 30);

    private static BillingCalendar calendarAt(String instant) {
        return new BillingCalendar(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), BERLIN);
    }

    @Test
    @DisplayName("Ex07.1 · (1) nextPeriodEnd adds one month and clamps to the last day of a shorter month")
    void nextPeriodEndClamps() {
        BillingCalendar calendar = calendarAt("2026-01-15T12:00:00Z");

        assertThat(calendar.nextPeriodEnd(LocalDate.of(2026, 1, 31))).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(calendar.nextPeriodEnd(LocalDate.of(2024, 1, 31))).isEqualTo(LocalDate.of(2024, 2, 29));
        assertThat(calendar.nextPeriodEnd(LocalDate.of(2024, 2, 29))).isEqualTo(LocalDate.of(2024, 3, 29));
        assertThat(calendar.nextPeriodEnd(LocalDate.of(2026, 3, 15))).isEqualTo(LocalDate.of(2026, 4, 15));
        assertThat(calendar.nextPeriodEnd(LocalDate.of(2026, 12, 31))).isEqualTo(LocalDate.of(2027, 1, 31));
    }

    @Test
    @DisplayName("Ex07.1 · (1) periods counted from the anchor return to the 31st; chained periods stick at the 28th")
    void anchoredPeriodsDoNotDrift() {
        BillingCalendar calendar = calendarAt("2026-01-15T12:00:00Z");
        LocalDate anchor = LocalDate.of(2026, 1, 31);

        List<LocalDate> anchored =
                Stream.of(1, 2, 3, 4).map(n -> calendar.periodEnd(anchor, n)).toList();
        List<LocalDate> chained = Stream.iterate(calendar.nextPeriodEnd(anchor), calendar::nextPeriodEnd)
                .limit(4)
                .toList();

        assertThat(anchored)
                .containsExactly(
                        LocalDate.of(2026, 2, 28),
                        LocalDate.of(2026, 3, 31),
                        LocalDate.of(2026, 4, 30),
                        LocalDate.of(2026, 5, 31));
        assertThat(chained)
                .containsExactly(
                        LocalDate.of(2026, 2, 28),
                        LocalDate.of(2026, 3, 28),
                        LocalDate.of(2026, 4, 28),
                        LocalDate.of(2026, 5, 28));
    }

    @Test
    @DisplayName("Ex07.1 · (2) on an ordinary day the next run is today's local time, or tomorrow's once it has passed")
    void ordinaryDay() {
        // 2026-06-10: Berlin is at +02:00, so 02:30 local is 00:30Z.
        assertThat(calendarAt("2026-06-10T00:00:00Z").nextRun(TWO_THIRTY))
                .isEqualTo(Instant.parse("2026-06-10T00:30:00Z"));
        assertThat(calendarAt("2026-06-10T00:30:00Z").nextRun(TWO_THIRTY))
                .isEqualTo(Instant.parse("2026-06-11T00:30:00Z"));
    }

    @Test
    @DisplayName("Ex07.1 · (2) in the spring gap 02:30 does not exist: the run moves to 03:00, the first valid instant")
    void gapMovesToTheTransition() {
        Instant run = calendarAt("2026-03-28T12:00:00Z").nextRun(TWO_THIRTY);

        assertThat(run).isEqualTo(Instant.parse("2026-03-29T01:00:00Z"));
        assertThat(run.atZone(BERLIN).toLocalDateTime())
                .isEqualTo(LocalDate.of(2026, 3, 29).atTime(3, 0));
        // ZonedDateTime's own rule shifts by the gap length instead, to 03:30.
        assertThat(ZonedDateTime.of(LocalDate.of(2026, 3, 29), TWO_THIRTY, BERLIN)
                        .toLocalTime())
                .isEqualTo(LocalTime.of(3, 30));
    }

    @Test
    @DisplayName("Ex07.1 · (2) in the autumn overlap 02:30 happens twice: the job runs once, at the earlier offset")
    void overlapRunsOnceAtTheEarlierOffset() {
        Instant first = calendarAt("2026-10-24T12:00:00Z").nextRun(TWO_THIRTY);
        // Asked again at the second 02:30 (+01:00), the next run is already the next day.
        Instant afterSecondTwoThirty = calendarAt("2026-10-25T01:30:00Z").nextRun(TWO_THIRTY);

        assertThat(first).isEqualTo(Instant.parse("2026-10-25T00:30:00Z"));
        assertThat(first.atZone(BERLIN).getOffset()).isEqualTo(ZoneOffset.ofHours(2));
        assertThat(afterSecondTwoThirty).isEqualTo(Instant.parse("2026-10-26T01:30:00Z"));
    }

    @Test
    @DisplayName("Ex07.1 · (2) a scheduler that follows nextRun through 2026 runs exactly once on each of the 365 days")
    void oneRunPerDayForAWholeYear() {
        List<Instant> runs = new ArrayList<>();
        Instant now = Instant.parse("2025-12-31T12:00:00Z");
        Instant end = Instant.parse("2026-12-31T12:00:00Z");
        while (true) {
            Instant run = new BillingCalendar(Clock.fixed(now, ZoneOffset.UTC), BERLIN).nextRun(TWO_THIRTY);
            if (run.isAfter(end)) {
                break;
            }
            runs.add(run);
            now = run;
        }

        Map<LocalDate, Long> runsPerDay = runs.stream()
                .collect(Collectors.groupingBy(run -> LocalDate.ofInstant(run, BERLIN), Collectors.counting()));
        assertThat(runs).hasSize(365);
        assertThat(runsPerDay)
                .hasSize(365)
                .allSatisfy((day, count) -> assertThat(count).isOne());
        assertThat(runs)
                .filteredOn(run -> !run.atZone(BERLIN).toLocalTime().equals(TWO_THIRTY))
                .containsExactly(Instant.parse("2026-03-29T01:00:00Z"));
    }

    @Test
    @DisplayName("Ex07.1 · (3) format and parse use uuuu-MM-dd and reject an impossible date")
    void strictParseAndFormat() {
        assertThat(BillingCalendar.format(LocalDate.of(2026, 2, 8))).isEqualTo("2026-02-08");
        assertThat(BillingCalendar.parse("2024-02-29")).isEqualTo(LocalDate.of(2024, 2, 29));
        assertThatThrownBy(() -> BillingCalendar.parse("2026-02-30"))
                .isInstanceOf(DateTimeParseException.class)
                .hasMessageContaining("Invalid date 'FEBRUARY 30'");
        assertThatThrownBy(() -> BillingCalendar.parse("2026-02-29"))
                .isInstanceOf(DateTimeParseException.class)
                .hasMessageContaining("not a leap year");
        assertThatThrownBy(() -> BillingCalendar.parse("2026-2-8")).isInstanceOf(DateTimeParseException.class);
    }

    @Test
    @DisplayName("Ex07.1 · (3) eight threads sharing the formatter all get the single-threaded results")
    void sameResultsFromEightThreads() throws Exception {
        List<LocalDate> dates = Stream.iterate(LocalDate.of(2024, 1, 1), d -> d.plusDays(1))
                .limit(1_461)
                .toList();
        List<String> expected = dates.stream().map(BillingCalendar::format).toList();
        Function<List<LocalDate>, List<String>> roundTrip = list -> list.stream()
                .map(BillingCalendar::format)
                .map(BillingCalendar::parse)
                .map(BillingCalendar::format)
                .toList();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<String>>> results = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 8; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return roundTrip.apply(dates);
                }));
            }
            start.countDown();
            for (Future<List<String>> result : results) {
                assertThat(result.get()).isEqualTo(expected);
            }
        }
    }
}
