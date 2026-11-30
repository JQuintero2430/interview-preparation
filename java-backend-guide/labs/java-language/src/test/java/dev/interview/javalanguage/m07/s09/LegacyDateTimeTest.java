package dev.interview.javalanguage.m07.s09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.zone.ZoneRulesException;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LegacyDateTimeTest {

    private TimeZone savedDefault;

    @BeforeEach
    void saveDefaultZone() {
        savedDefault = TimeZone.getDefault();
    }

    @AfterEach
    void restoreDefaultZone() {
        TimeZone.setDefault(savedDefault);
    }

    private static Calendar utcCalendar() {
        Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        calendar.clear();
        return calendar;
    }

    @Test
    @DisplayName("M07 §9 · Calendar months start at zero and Calendar is mutable")
    void calendarMonths_startAtZero_andCalendarIsMutable() {
        assertThat(Calendar.JANUARY).isZero();
        assertThat(Calendar.DECEMBER).isEqualTo(11);

        Calendar calendar = utcCalendar();
        calendar.set(2026, 11, 30); // December 30: month 11
        Date before = calendar.getTime();
        calendar.add(Calendar.DAY_OF_MONTH, 2); // changes the same object

        assertThat(calendar.get(Calendar.YEAR)).isEqualTo(2027);
        assertThat(calendar.get(Calendar.MONTH)).isEqualTo(Calendar.JANUARY);
        assertThat(calendar.getTime()).isNotEqualTo(before);
        assertThat(Calendar.getInstance()).isInstanceOf(java.util.GregorianCalendar.class);
    }

    @Test
    @DisplayName("M07 §9 · a lenient Calendar rolls February 30 into March; a non-lenient one throws")
    void lenientCalendar_rollsOver_nonLenientThrows() {
        Calendar lenient = utcCalendar();
        lenient.set(2026, Calendar.FEBRUARY, 30);
        assertThat(lenient.isLenient()).isTrue();
        assertThat(lenient.get(Calendar.MONTH)).isEqualTo(Calendar.MARCH);
        assertThat(lenient.get(Calendar.DAY_OF_MONTH)).isEqualTo(2);

        Calendar strict = utcCalendar();
        strict.setLenient(false);
        strict.set(2026, Calendar.FEBRUARY, 30);
        assertThatThrownBy(strict::getTime).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("M07 §9 · Date.toString uses the default zone, the instant does not change")
    void dateToString_usesDefaultZone_instantUnchanged() {
        Date epoch = new Date(0L);

        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        String inUtc = epoch.toString();
        TimeZone.setDefault(TimeZone.getTimeZone("America/Bogota"));
        String inBogota = epoch.toString();

        assertThat(inUtc).isEqualTo("Thu Jan 01 00:00:00 UTC 1970");
        assertThat(inBogota).startsWith("Wed Dec 31 19:00:00").endsWith("1969");
        assertThat(epoch.getTime()).isZero();
    }

    @Test
    @DisplayName("M07 §9 · SimpleDateFormat is lenient by default: 2026-02-30 parses as March 2")
    void simpleDateFormat_isLenientByDefault() throws ParseException {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd");
        format.setTimeZone(TimeZone.getTimeZone("UTC"));

        assertThat(format.isLenient()).isTrue();
        assertThat(format.parse("2026-02-30").toInstant()).isEqualTo(Instant.parse("2026-03-02T00:00:00Z"));

        format.setLenient(false);
        assertThatThrownBy(() -> format.parse("2026-02-30")).isInstanceOf(ParseException.class);
    }

    @Test
    @DisplayName("M07 §9 · a Date used as a HashMap key and then mutated cannot be found")
    void mutatedDateKey_isLostInHashMap() {
        Date key = new Date(1_000L);
        Map<Date, String> invoices = new HashMap<>();
        invoices.put(key, "INV-1");

        key.setTime(2_000L);

        assertThat(invoices.get(key)).isNull();
        assertThat(invoices.get(new Date(1_000L))).isNull();
        assertThat(invoices).hasSize(1).containsValue("INV-1");
    }

    @Test
    @DisplayName("M07 §9 · TimeZone.getTimeZone falls back to GMT for an unknown ID; ZoneId.of throws")
    void unknownZoneId_legacyFallsBackToGmt_javaTimeThrows() {
        assertThat(TimeZone.getTimeZone("Europe/Berln").getID()).isEqualTo("GMT");
        assertThatThrownBy(() -> ZoneId.of("Europe/Berln"))
                .isInstanceOf(ZoneRulesException.class)
                .hasMessage("Unknown time-zone ID: Europe/Berln");
    }
}
