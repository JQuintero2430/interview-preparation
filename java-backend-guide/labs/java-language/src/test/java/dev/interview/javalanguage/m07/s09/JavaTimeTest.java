package dev.interview.javalanguage.m07.s09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRulesProvider;
import java.util.Date;
import java.util.GregorianCalendar;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JavaTimeTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final ZoneId BOGOTA = ZoneId.of("America/Bogota");

    @Test
    @DisplayName("M07 §9 · java.time types are immutable: plusDays returns a new object")
    void javaTimeTypes_areImmutable() {
        LocalDate issued = LocalDate.of(2026, 1, 31);
        LocalDate next = issued.plusDays(1);

        assertThat(issued).isEqualTo(LocalDate.of(2026, 1, 31));
        assertThat(next).isEqualTo(LocalDate.of(2026, 2, 1)).isNotSameAs(issued);
    }

    @Test
    @DisplayName("M07 §9 · plusMonths and plusYears clamp to the last valid day")
    void monthArithmetic_clampsToLastValidDay() {
        assertThat(LocalDate.of(2026, 1, 31).plusMonths(1)).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(LocalDate.of(2024, 2, 29).plusMonths(1)).isEqualTo(LocalDate.of(2024, 3, 29));
        assertThat(LocalDate.of(2024, 2, 29).plusYears(1)).isEqualTo(LocalDate.of(2025, 2, 28));
    }

    @Test
    @DisplayName("M07 §9 · Europe/Berlin changes clocks on 2026-03-29 (gap) and 2026-10-25 (overlap)")
    void berlinTransitions2026() {
        var rules = BERLIN.getRules();
        ZoneOffsetTransition spring = rules.nextTransition(Instant.parse("2026-01-01T00:00:00Z"));
        ZoneOffsetTransition autumn = rules.nextTransition(Instant.parse("2026-06-01T00:00:00Z"));

        assertThat(spring.isGap()).isTrue();
        assertThat(spring.getDateTimeBefore()).isEqualTo(LocalDateTime.of(2026, 3, 29, 2, 0));
        assertThat(spring.getDuration()).isEqualTo(Duration.ofHours(1));
        assertThat(autumn.isOverlap()).isTrue();
        assertThat(autumn.getDateTimeBefore()).isEqualTo(LocalDateTime.of(2026, 10, 25, 3, 0));
    }

    @Test
    @DisplayName("M07 §9 · a ZonedDateTime in a DST gap moves forward")
    void gap_movesForwardByTheGapLength() {
        ZonedDateTime inGap = ZonedDateTime.of(LocalDateTime.of(2026, 3, 29, 2, 30), BERLIN);

        assertThat(inGap.toLocalDateTime()).isEqualTo(LocalDateTime.of(2026, 3, 29, 3, 30));
        assertThat(inGap.getOffset()).isEqualTo(ZoneOffset.ofHours(2));
    }

    @Test
    @DisplayName("M07 §9 · ofStrict rejects a local time that falls in a gap")
    void ofStrict_rejectsGap() {
        assertThatThrownBy(() ->
                        ZonedDateTime.ofStrict(LocalDateTime.of(2026, 3, 29, 2, 30), ZoneOffset.ofHours(1), BERLIN))
                .isInstanceOf(DateTimeException.class)
                .hasMessageContaining("does not exist in zone 'Europe/Berlin' due to a gap");
    }

    @Test
    @DisplayName("M07 §9 · an overlap keeps the earlier offset unless asked")
    void overlap_keepsEarlierOffset_unlessAsked() {
        ZonedDateTime inOverlap = ZonedDateTime.of(LocalDateTime.of(2026, 10, 25, 2, 30), BERLIN);
        ZonedDateTime later = inOverlap.withLaterOffsetAtOverlap();

        assertThat(inOverlap.getOffset()).isEqualTo(ZoneOffset.ofHours(2));
        assertThat(later.getOffset()).isEqualTo(ZoneOffset.ofHours(1));
        assertThat(later.toLocalDateTime()).isEqualTo(inOverlap.toLocalDateTime());
        assertThat(Duration.between(inOverlap, later)).isEqualTo(Duration.ofHours(1));
        assertThat(later.withEarlierOffsetAtOverlap()).isEqualTo(inOverlap);
    }

    @Test
    @DisplayName("M07 §9 · Duration of a DST day is 23 hours, Period is one day")
    void dstDay_is23Hours_butOnePeriodDay() {
        ZonedDateTime midnight = LocalDate.of(2026, 3, 29).atStartOfDay(BERLIN);
        ZonedDateTime nextMidnight = midnight.plusDays(1);

        assertThat(Duration.between(midnight, nextMidnight)).isEqualTo(Duration.ofHours(23));
        assertThat(ChronoUnit.HOURS.between(midnight, nextMidnight)).isEqualTo(23);
        assertThat(Period.between(midnight.toLocalDate(), nextMidnight.toLocalDate()))
                .isEqualTo(Period.ofDays(1));
    }

    @Test
    @DisplayName("M07 §9 · across a gap, Period.ofDays(1) keeps the local time and Duration.ofDays(1) does not")
    void periodKeepsLocalTime_durationAdds24Hours() {
        ZonedDateTime eveningBefore = ZonedDateTime.of(LocalDateTime.of(2026, 3, 28, 18, 0), BERLIN);

        assertThat(eveningBefore.plus(Period.ofDays(1)).toLocalTime()).isEqualTo(LocalTime.of(18, 0));
        assertThat(eveningBefore.plus(Duration.ofDays(1)).toLocalTime()).isEqualTo(LocalTime.of(19, 0));
    }

    @Test
    @DisplayName("M07 §9 · DateTimeFormatter with uuuu and STRICT rejects February 30")
    void strictFormatter_rejectsFebruary30() {
        DateTimeFormatter strict = DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
        DateTimeFormatter smart = DateTimeFormatter.ofPattern("uuuu-MM-dd");

        assertThatThrownBy(() -> LocalDate.parse("2026-02-30", strict))
                .isInstanceOf(DateTimeParseException.class)
                .hasMessageContaining("Invalid date 'FEBRUARY 30'");
        assertThat(LocalDate.parse("2026-02-28", strict)).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(LocalDate.parse("2026-02-30", smart)).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThatThrownBy(() -> LocalDate.parse("2026-02-30")).isInstanceOf(DateTimeParseException.class);
    }

    @Test
    @DisplayName("M07 §9 · yyyy with STRICT cannot resolve a date without an era")
    void yyyyWithStrict_failsWithoutEra() {
        DateTimeFormatter yearOfEra = DateTimeFormatter.ofPattern("yyyy-MM-dd").withResolverStyle(ResolverStyle.STRICT);

        assertThatThrownBy(() -> LocalDate.parse("2026-02-28", yearOfEra))
                .isInstanceOf(DateTimeParseException.class)
                .hasMessageContaining("Unable to obtain LocalDate")
                .hasMessageContaining("YearOfEra=2026");
    }

    @Test
    @DisplayName("M07 §9 · LocalDate.now with a fixed Clock depends on the zone")
    void today_dependsOnTheZone() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-30T23:30:00Z"), ZoneOffset.UTC);

        assertThat(LocalDate.now(clock)).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(LocalDate.now(clock.withZone(ZoneId.of("Asia/Tokyo")))).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(LocalDate.now(clock.withZone(BOGOTA))).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(clock.instant()).isEqualTo(clock.withZone(BOGOTA).instant());
    }

    @Test
    @DisplayName("M07 §9 · an offset is not a zone: ZoneId.of(\"+02:00\") is a ZoneOffset with no DST rules")
    void offsetIsNotAZone() {
        assertThat(ZoneId.of("+02:00")).isInstanceOf(ZoneOffset.class);
        assertThat(ZoneId.of("+02:00").getRules().isFixedOffset()).isTrue();
        assertThat(BERLIN.getRules().isFixedOffset()).isFalse();

        OffsetDateTime summer = OffsetDateTime.of(LocalDateTime.of(2026, 7, 1, 9, 0), ZoneOffset.ofHours(2));
        assertThat(summer.plusMonths(6).getOffset()).isEqualTo(ZoneOffset.ofHours(2));
        assertThat(summer.atZoneSameInstant(BERLIN).plusMonths(6).getOffset()).isEqualTo(ZoneOffset.ofHours(1));
    }

    @Test
    @DisplayName("M07 §9 · conversion between Date and Instant keeps the instant, to the millisecond")
    void dateInstantConversion_keepsInstantToMillis() {
        Instant millis = Instant.parse("2026-11-30T05:02:03.123Z");
        Instant nanos = Instant.parse("2026-11-30T05:02:03.123456789Z");

        assertThat(Date.from(millis).toInstant()).isEqualTo(millis);
        assertThat(Date.from(millis).getTime()).isEqualTo(millis.toEpochMilli());
        assertThat(Date.from(nanos).toInstant()).isEqualTo(millis).isNotEqualTo(nanos);
    }

    @Test
    @DisplayName("M07 §9 · GregorianCalendar.from and toZonedDateTime round-trip with the zone")
    void gregorianCalendarRoundTrip() {
        ZonedDateTime meeting = ZonedDateTime.of(LocalDateTime.of(2026, 7, 1, 9, 0), BERLIN);

        GregorianCalendar calendar = GregorianCalendar.from(meeting);

        assertThat(calendar.getTimeZone().getID()).isEqualTo("Europe/Berlin");
        assertThat(calendar.toZonedDateTime()).isEqualTo(meeting);
    }

    @Test
    @DisplayName("M07 §9 · the JDK ships its own tz database, with a version")
    void tzdbVersion_isReadable() {
        String version = ZoneRulesProvider.getVersions("Europe/Berlin").lastKey();

        assertThat(version).matches("\\d{4}[a-z]");
    }
}
