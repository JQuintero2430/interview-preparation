package dev.interview.javalanguage.m07.s05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Run-time behavior of pattern switch (JLS 25 §14.11.1.2, §14.11.3, §15.28.2): null, label order, guards, errors.
class PatternSwitchRuntimeTest {

    record Fragile(String value) {
        @Override
        public String value() {
            throw new IllegalStateException("accessor failed");
        }
    }

    private static String withoutCaseNull(Object o) {
        return switch (o) {
            case String s -> "text " + s;
            default -> "other";
        };
    }

    private static String withCaseNullDefault(Object o) {
        return switch (o) {
            case String s -> "text " + s;
            case null, default -> "rest";
        };
    }

    private static String firstMatchWins(Object o) {
        return switch (o) {
            case String s -> "string";
            case CharSequence cs -> "char sequence";
            default -> "other";
        };
    }

    private static String guarded(Object o, List<String> guardLog) {
        return switch (o) {
            case String s when logged(guardLog, s.length() > 3) -> "long text";
            case String s -> "short text";
            case Integer i when i > 0 -> "positive";
            case Integer i -> "other integer";
            default -> "other";
        };
    }

    private static boolean logged(List<String> log, boolean result) {
        log.add("guard " + result);
        return result;
    }

    private static String throwingGuard(Object o) {
        return switch (o) {
            case String s when s.length() / 0 > 1 -> "never";
            default -> "other";
        };
    }

    private static String throwingAccessor(Object o) {
        return switch (o) {
            case Fragile(String v) -> v;
            default -> "other";
        };
    }

    @Test
    @DisplayName("M07 §5 · a pattern switch without case null throws NullPointerException")
    void noCaseNull_throwsNullPointerException() {
        assertThatThrownBy(() -> withoutCaseNull(null))
                .isExactlyInstanceOf(NullPointerException.class)
                .hasMessage(null)
                .satisfies(e -> assertThat(e.getStackTrace()[0].getClassName()).isEqualTo("java.util.Objects"))
                .satisfies(e -> assertThat(e.getStackTrace()[0].getMethodName()).isEqualTo("requireNonNull"));
        assertThat(withoutCaseNull(42)).as("default takes every non-null value").isEqualTo("other");
    }

    @Test
    @DisplayName("M07 §5 · case null, default handles null and everything else")
    void caseNullDefault_handlesNullAndTheRest() {
        assertThat(withCaseNullDefault(null)).isEqualTo("rest");
        assertThat(withCaseNullDefault(42)).isEqualTo("rest");
        assertThat(withCaseNullDefault("a")).isEqualTo("text a");
    }

    @Test
    @DisplayName("M07 §5 · the first label that applies wins, in source order")
    void firstMatchingLabelWins() {
        assertThat(firstMatchWins("s")).isEqualTo("string");
        assertThat(firstMatchWins(new StringBuilder("sb"))).isEqualTo("char sequence");
        assertThat(firstMatchWins(1)).isEqualTo("other");
    }

    @Test
    @DisplayName("M07 §5 · a failed guard falls through to the next matching label")
    void failedGuard_fallsToNextLabel() {
        List<String> log = new ArrayList<>();

        assertThat(guarded("hello", log)).isEqualTo("long text");
        assertThat(guarded("hi", log)).isEqualTo("short text");
        assertThat(guarded(7, log)).isEqualTo("positive");
        assertThat(guarded(-7, log)).isEqualTo("other integer");
        assertThat(guarded(1.5, log)).isEqualTo("other");
        assertThat(log)
                .as("the String guard runs once per String selector, and never for other types")
                .containsExactly("guard true", "guard false");
    }

    @Test
    @DisplayName("M07 §5 · a guard that throws ends the switch with its own exception, not MatchException")
    void throwingGuard_propagatesItsException() {
        assertThatThrownBy(() -> throwingGuard("text")).isExactlyInstanceOf(ArithmeticException.class);
        assertThat(throwingGuard(1)).isEqualTo("other");
    }

    @Test
    @DisplayName("M07 §5 · an accessor that throws during a case pattern ends the switch with MatchException")
    void throwingAccessor_throwsMatchException() {
        assertThatThrownBy(() -> throwingAccessor(new Fragile("x")))
                .isExactlyInstanceOf(MatchException.class)
                .cause()
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("accessor failed");
    }

    @Test
    @DisplayName("M07 §5 · the router sends each event kind to its queue")
    void router_routesEveryKind() {
        assertThat(EventRouter.route(new Placed("o-1", 5_000))).isEqualTo(Route.FULFILMENT);
        assertThat(EventRouter.route(new Placed("o-2", EventRouter.REVIEW_THRESHOLD_CENTS)))
                .isEqualTo(Route.MANUAL_REVIEW);
        assertThat(EventRouter.route(new Paid("o-1", 5_000))).isEqualTo(Route.LEDGER);
        assertThat(EventRouter.route(new Cancelled("o-1", "customer request"))).isEqualTo(Route.REFUNDS);
        assertThat(EventRouter.route(new Cancelled("o-1", " "))).isEqualTo(Route.MANUAL_REVIEW);
        assertThat(EventRouter.route(new Cancelled("o-1", null))).isEqualTo(Route.MANUAL_REVIEW);
        assertThat(EventRouter.route(Lifecycle.ARCHIVED)).isEqualTo(Route.SKIP);
        assertThat(EventRouter.route(Lifecycle.PURGED)).isEqualTo(Route.AUDIT);
        assertThat(EventRouter.route(null)).isEqualTo(Route.SKIP);
    }

    @Test
    @DisplayName("M07 §5 · the pattern switch and the legacy if/else chain agree, null included")
    void router_agreesWithLegacyChain() {
        List<OrderEvent> events = new ArrayList<>(List.of(
                new Placed("o-1", 5_000),
                new Placed("o-2", EventRouter.REVIEW_THRESHOLD_CENTS),
                new Paid("o-1", 5_000),
                new Cancelled("o-1", "customer request"),
                new Cancelled("o-1", ""),
                new Cancelled("o-1", null),
                Lifecycle.ARCHIVED,
                Lifecycle.PURGED));
        events.add(null);

        assertThat(events)
                .allSatisfy(event -> assertThat(EventRouter.route(event))
                        .as(String.valueOf(event))
                        .isEqualTo(LegacyEventRouter.route(event)));
    }
}
