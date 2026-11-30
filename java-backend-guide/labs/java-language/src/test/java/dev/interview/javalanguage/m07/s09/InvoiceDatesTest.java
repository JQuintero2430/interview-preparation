package dev.interview.javalanguage.m07.s09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.text.ParseException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InvoiceDatesTest {

    private static final ZoneId BOGOTA = ZoneId.of("America/Bogota");
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    // 19:30 in Bogota (UTC-5) is 00:30 UTC on the next day.
    private static final Instant EVENING_IN_BOGOTA = Instant.parse("2026-12-01T00:30:00Z");

    private TimeZone savedDefault;

    @BeforeEach
    void saveDefaultZone() {
        savedDefault = TimeZone.getDefault();
    }

    @AfterEach
    void restoreDefaultZone() {
        TimeZone.setDefault(savedDefault);
    }

    @Test
    @DisplayName("M07 §9 · issueDate uses the customer's zone, whatever the JVM default zone is")
    void issueDate_usesCustomerZone() {
        InvoiceDates dates = new InvoiceDates(Clock.fixed(EVENING_IN_BOGOTA, ZoneOffset.UTC));

        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        LocalDate onUtcServer = dates.issueDate(BOGOTA);
        TimeZone.setDefault(TimeZone.getTimeZone("America/Bogota"));
        LocalDate onBogotaServer = dates.issueDate(BOGOTA);

        assertThat(onUtcServer).isEqualTo(LocalDate.of(2026, 11, 30)).isEqualTo(onBogotaServer);
        assertThat(dates.issueDate(ZoneId.of("Asia/Tokyo"))).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    @Test
    @DisplayName("M07 §9 · the legacy formatter takes the server's default zone: the date moves with the server")
    void legacyIssueDate_dependsOnServerZone() {
        Date now = Date.from(EVENING_IN_BOGOTA);

        TimeZone.setDefault(TimeZone.getTimeZone("America/Bogota"));
        String onBogotaServer = new LegacyInvoiceDates().issueDate(now);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        String onUtcServer = new LegacyInvoiceDates().issueDate(now);

        assertThat(onBogotaServer).isEqualTo("2026-11-30");
        assertThat(onUtcServer).isEqualTo("2026-12-01");
    }

    @Test
    @DisplayName("M07 §9 · the legacy parser accepts 2026-02-30; the java.time parser rejects it")
    void legacyParserIsLenient_javaTimeParserIsStrict() throws ParseException {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));

        assertThat(new LegacyInvoiceDates().parse("2026-02-30").toInstant())
                .isEqualTo(Instant.parse("2026-03-02T00:00:00Z"));
        assertThatThrownBy(() -> InvoiceDates.parse("2026-02-30")).isInstanceOf(DateTimeParseException.class);
        assertThat(InvoiceDates.parse("2026-02-28")).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(InvoiceDates.format(LocalDate.of(2026, 3, 1))).isEqualTo("2026-03-01");
    }

    @Test
    @DisplayName("M07 §9 · dueAt adds a date-based Period and keeps the cutoff time across a DST change")
    void dueAt_keepsCutoffAcrossDst() {
        InvoiceDates dates = new InvoiceDates(Clock.systemUTC());

        ZonedDateTime due = dates.dueAt(LocalDate.of(2026, 3, 15), Period.ofDays(30), LocalTime.of(23, 59), BERLIN);

        assertThat(due.toLocalDate()).isEqualTo(LocalDate.of(2026, 4, 14));
        assertThat(due.toLocalTime()).isEqualTo(LocalTime.of(23, 59));
        assertThat(due.getOffset()).isEqualTo(ZoneOffset.ofHours(2));
    }

    @Test
    @DisplayName("M07 §9 · one shared DateTimeFormatter gives the same results from 8 threads")
    void sharedFormatter_isThreadSafe() throws Exception {
        List<LocalDate> inputs = IntStream.range(0, 2_000)
                .mapToObj(i -> LocalDate.of(2026, 1, 1).plusDays(i))
                .toList();

        List<Future<Boolean>> results;
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            results = IntStream.range(0, 8)
                    .mapToObj(t -> pool.submit(() -> inputs.stream()
                            .allMatch(date -> InvoiceDates.parse(InvoiceDates.format(date))
                                    .equals(date))))
                    .toList();
        }

        for (Future<Boolean> result : results) {
            assertThat(result.get()).isTrue();
        }
    }
}
