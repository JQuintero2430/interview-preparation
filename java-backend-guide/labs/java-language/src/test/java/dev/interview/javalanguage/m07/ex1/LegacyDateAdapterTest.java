package dev.interview.javalanguage.m07.ex1;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LegacyDateAdapterTest {

    @Test
    @DisplayName("Ex07.1 · (4) Instant -> Date -> Instant keeps a millisecond instant unchanged")
    void instantRoundTrip() {
        Instant instant = Instant.parse("2026-10-25T00:30:00.123Z");

        Date date = LegacyDateAdapter.toDate(instant);

        assertThat(date.getTime()).isEqualTo(instant.toEpochMilli());
        assertThat(LegacyDateAdapter.toInstant(date)).isEqualTo(instant);
    }

    @Test
    @DisplayName("Ex07.1 · (4) Date -> Instant -> Date keeps the same milliseconds, before and after 1970")
    void dateRoundTrip() {
        for (long millis : new long[] {-86_400_001L, 0L, 1_792_369_800_123L}) {
            Date date = new Date(millis);

            Instant instant = LegacyDateAdapter.toInstant(date);

            assertThat(instant.toEpochMilli()).isEqualTo(millis);
            assertThat(LegacyDateAdapter.toDate(instant)).isEqualTo(date);
        }
    }

    @Test
    @DisplayName("Ex07.1 · (4) the adapter's limits: nanoseconds are truncated, and Instant.MAX does not fit in a Date")
    void precisionAndRange() {
        Instant withNanos = Instant.parse("2026-10-25T00:30:00.123456789Z");

        assertThat(LegacyDateAdapter.toInstant(LegacyDateAdapter.toDate(withNanos)))
                .isEqualTo(Instant.parse("2026-10-25T00:30:00.123Z"));
        assertThatThrownBy(() -> LegacyDateAdapter.toDate(Instant.MAX)).isInstanceOf(IllegalArgumentException.class);
    }
}
