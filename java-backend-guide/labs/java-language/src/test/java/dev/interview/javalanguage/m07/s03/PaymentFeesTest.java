package dev.interview.javalanguage.m07.s03;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentFeesTest {

    // Declared in another file and named in no permits clause: allowed, because Wallet is non-sealed.
    record PartnerWallet(String provider, long amountCents) implements Wallet {}

    @Test
    @DisplayName("M07 §3 · the exhaustive switch prices every permitted payment kind")
    void feeCents_pricesEveryKind() {
        assertThat(PaymentFees.feeCents(new Card("4242", 10_000))).isEqualTo(320);
        assertThat(PaymentFees.feeCents(new BankTransfer("DE89370400440532013000", 10_000)))
                .isEqualTo(50);
        assertThat(PaymentFees.feeCents(new PartnerWallet("acme-pay", 10_000))).isEqualTo(150);
    }

    @Test
    @DisplayName("M07 §3 · a wallet javac never saw in the hierarchy is matched by the non-sealed branch")
    void nonSealedBranch_matchesUnknownWallets() {
        Wallet local = new Wallet() {
            @Override
            public String provider() {
                return "local";
            }

            @Override
            public long amountCents() {
                return 2_000;
            }
        };

        assertThat(PaymentFees.feeCents(local)).isEqualTo(30);
        assertThat(Payment.class.getPermittedSubclasses()).doesNotContain(local.getClass(), PartnerWallet.class);
    }

    @Test
    @DisplayName("M07 §3 · the legacy instanceof chain gives the same fees")
    void legacyChain_givesTheSameFees() {
        List<Payment> payments = List.of(
                new Card("4242", 0),
                new Card("4242", 12_345),
                new BankTransfer("NL91ABNA0417164300", 99_999),
                new PartnerWallet("acme-pay", 7_777));

        assertThat(payments)
                .allSatisfy(p -> assertThat(LegacyPaymentFees.feeCents(p)).isEqualTo(PaymentFees.feeCents(p)));
    }
}
