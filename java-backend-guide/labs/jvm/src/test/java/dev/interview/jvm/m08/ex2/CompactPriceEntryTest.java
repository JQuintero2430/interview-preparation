package dev.interview.jvm.m08.ex2;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CompactPriceEntryTest {

    private static final LocalDateTime TIME = LocalDateTime.of(2026, 12, 6, 10, 15, 30);
    private static final PriceEntry EUR = new PriceEntry(4_211_337L, 1234.5, "EUR", TIME, List.of(500, 1_000, 5_000));

    @Test
    @DisplayName("Ex08.2 · (2) the accessors return PriceEntry's values and the round trip is lossless")
    void accessorsAndRoundTrip() {
        CompactPriceEntry compact = CompactPriceEntry.from(EUR);

        assertThat(compact.id()).isEqualTo(4_211_337L);
        assertThat(compact.price()).isEqualTo(1234.5);
        assertThat(compact.priceMinor()).isEqualTo(123_450L);
        assertThat(compact.currency()).isSameAs("EUR");
        assertThat(compact.timestamp()).isEqualTo(TIME);
        assertThat(compact.tiers()).containsExactly(500, 1_000, 5_000);
        assertThat(compact.toPriceEntry()).isEqualTo(EUR);
    }

    @Test
    @DisplayName("Ex08.2 · (2) minor units follow the currency: 0 fraction digits for JPY, 3 for KWD")
    void minorUnitsFollowTheCurrency() {
        PriceEntry yen = new PriceEntry(1L, 1500.0, "JPY", TIME, List.of());
        PriceEntry dinar = new PriceEntry(2L, 12.345, "KWD", TIME, List.of(1));

        assertThat(CompactPriceEntry.from(yen).priceMinor()).isEqualTo(1_500L);
        assertThat(CompactPriceEntry.from(dinar).priceMinor()).isEqualTo(12_345L);
        assertThat(CompactPriceEntry.from(yen).toPriceEntry()).isEqualTo(yen);
        assertThat(CompactPriceEntry.from(dinar).toPriceEntry()).isEqualTo(dinar);
    }

    @Test
    @DisplayName("Ex08.2 · (2) equality and hash codes agree with PriceEntry's")
    void equalityAgreesWithPriceEntry() {
        PriceEntry same = new PriceEntry(4_211_337L, 1234.5, "EUR", TIME, List.of(500, 1_000, 5_000));
        PriceEntry otherTiers = new PriceEntry(4_211_337L, 1234.5, "EUR", TIME, List.of(500, 1_000));
        PriceEntry otherPrice = new PriceEntry(4_211_337L, 1234.25, "EUR", TIME, List.of(500, 1_000, 5_000));

        assertThat(CompactPriceEntry.from(same))
                .isEqualTo(CompactPriceEntry.from(EUR))
                .hasSameHashCodeAs(CompactPriceEntry.from(EUR));
        assertThat(CompactPriceEntry.from(otherTiers)).isNotEqualTo(CompactPriceEntry.from(EUR));
        assertThat(CompactPriceEntry.from(otherPrice)).isNotEqualTo(CompactPriceEntry.from(EUR));
    }

    @Test
    @DisplayName("Ex08.2 · (2) a caller cannot change a cached entry through tiers()")
    void tiersCannotChangeTheEntry() {
        CompactPriceEntry compact = CompactPriceEntry.from(EUR);

        assertThatThrownBy(() -> compact.tiers().set(0, 1)).isInstanceOf(UnsupportedOperationException.class);
        assertThat(compact.tiers()).containsExactly(500, 1_000, 5_000);
    }

    @Test
    @DisplayName("Ex08.2 · (2) values the compact form cannot hold exactly are rejected, not rounded")
    void rejectsWhatItCannotHoldExactly() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> CompactPriceEntry.from(new PriceEntry(1L, 12.345, "EUR", TIME, List.of())))
                .withMessage("price 12.345 has more fraction digits than EUR allows");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> CompactPriceEntry.from(new PriceEntry(1L, 1.0, "EUR", TIME.withNano(1), List.of())))
                .withMessage("timestamp 2026-12-06T10:15:30.000000001 is not a whole second");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> CompactPriceEntry.from(new PriceEntry(1L, 1.0, "ABC", TIME, List.of())))
                .withMessage("unknown currency ABC");
    }
}
