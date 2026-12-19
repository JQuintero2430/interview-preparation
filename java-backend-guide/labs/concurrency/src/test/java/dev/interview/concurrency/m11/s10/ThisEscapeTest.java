package dev.interview.concurrency.m11.s10;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.support.InMemoryCompiler;
import java.util.List;
import java.util.Map;
import javax.tools.Diagnostic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M11 §10: a constructor that lets "this" escape. Deterministic: the feed calls the listener synchronously inside
// subscribe, before the constructor assigns the final field (JLS §17.5.2), so no thread timing is involved.
class ThisEscapeTest {

    private static final long PRICE = 10_500;
    private static final long THRESHOLD = 11_000;

    @Test
    @DisplayName("M11 §10 · a listener registered in the constructor sees the final field's default value")
    void leakyAlert_readsTheDefaultThreshold() {
        LeakyPriceAlert alert = new LeakyPriceAlert(new PriceFeed(PRICE), THRESHOLD);

        assertThat(alert.thresholdInCents()).isEqualTo(THRESHOLD); // assigned, but only after the replay ran
        assertThat(alert.triggeredPrices()).containsExactly(PRICE); // the replay compared 10,500 with 0
    }

    @Test
    @DisplayName("M11 §10 · an alert subscribed by a factory after construction sees its real threshold")
    void factoryAlert_readsTheRealThreshold() {
        PriceFeed feed = new PriceFeed(PRICE);
        PriceAlert alert = PriceAlert.subscribe(feed, THRESHOLD);

        feed.publish(11_200);

        assertThat(alert.triggeredPrices()).containsExactly(11_200L);
    }

    @Test
    @DisplayName("M11 §10 · javac -Xlint:this-escape warns when a constructor leaks this from an extensible class")
    void thisEscapeLint_warnsForAnExtensibleClass() {
        List<Diagnostic<?>> warnings = compileAlert("public class", "-Xlint:this-escape");

        assertThat(warnings).extracting(Diagnostic::getCode).containsExactly("compiler.warn.possible.this.escape");
        assertThat(warnings.getFirst().getLineNumber()).isEqualTo(LEAK_LINE);
    }

    @Test
    @DisplayName("M11 §10 · javac -Xlint:this-escape says nothing for the same leak in a final class")
    void thisEscapeLint_silentForAFinalClass() {
        assertThat(compileAlert("public final class", "-Xlint:this-escape")).isEmpty();
    }

    @Test
    @DisplayName("M11 §10 · javac without -Xlint:this-escape prints no this-escape warning")
    void thisEscapeLint_offByDefault() {
        assertThat(compileAlert("public class")).isEmpty();
    }

    private static final long LEAK_LINE = 6;

    // The leak of LeakyPriceAlert, reduced, in a named package so that the lint considers subclasses elsewhere.
    private static List<Diagnostic<?>> compileAlert(String classDeclaration, String... options) {
        String alert = """
                package shop;

                %s Alert implements Listener {
                    private final long threshold;
                    public Alert(Feed feed, long threshold) {
                        feed.subscribe(this);
                        this.threshold = threshold;
                    }
                    @Override public void onPrice(long price) {}
                }
                """.formatted(classDeclaration);
        InMemoryCompiler.Result compiled = InMemoryCompiler.compile(
                Map.of(
                        "shop/Alert",
                        alert,
                        "shop/Listener",
                        "package shop; public interface Listener { void onPrice(long price); }",
                        "shop/Feed",
                        "package shop; public class Feed { public void subscribe(Listener l) { l.onPrice(1); } }"),
                options);

        assertThat(compiled.success()).as("compiles").isTrue();
        return compiled.diagnostics().stream()
                .filter(d -> d.getKind() == Diagnostic.Kind.WARNING)
                .<Diagnostic<?>>map(d -> d)
                .toList();
    }
}
