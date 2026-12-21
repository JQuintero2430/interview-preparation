package dev.interview.concurrency.m11.ex4;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

// Exercise 11.4, criteria 1 and 5: a context installed for one call is seen by that call only, and the context object
// itself is immutable. Criterion 1 runs against both holders.
class RequestContextTest {

    private static final RequestContext ACME = new RequestContext("acme", "alice");
    private static final RequestContext GLOBEX = new RequestContext("globex", "bob");

    static Stream<Implementation> implementations() {
        return Implementation.both();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.4 · (1) code inside runWith sees the context, and afterwards the thread has none")
    void actionSeesTheContextAndTheThreadIsClearAfterwards(Implementation impl) {
        List<Optional<RequestContext>> seen = new ArrayList<>();

        assertThat(impl.current().get()).isEmpty();
        impl.runWith(ACME, () -> seen.add(impl.current().get()));

        assertThat(seen).singleElement().satisfies(inside -> assertThat(inside).containsSame(ACME));
        assertThat(impl.current().get()).isEmpty();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.4 · (1) the context is gone after the action throws, and the exception is the action's own")
    void contextIsRemovedWhenTheActionThrows(Implementation impl) {
        IllegalStateException unchecked = new IllegalStateException("report store down");
        IOException checked = new IOException("disk full");

        assertThatThrownBy(() -> impl.runWith(ACME, () -> {
                    throw unchecked;
                }))
                .isSameAs(unchecked);
        assertThat(impl.current().get()).isEmpty();
        assertThatThrownBy(() -> impl.callWith(ACME, () -> {
                    throw checked;
                }))
                .isSameAs(checked);
        assertThat(impl.current().get()).isEmpty();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.4 · (1) callWith returns the action's result, computed with the context installed")
    void callWithReturnsTheActionsResult(Implementation impl) throws Exception {
        String result =
                impl.callWith(ACME, () -> impl.current().get().orElseThrow().tenantId());

        assertThat(result).isEqualTo("acme");
        assertThat(impl.current().get()).isEmpty();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.4 · (1) a nested call sees its own context and gives the outer one back when it returns")
    void nestedCallRestoresTheOuterContext(Implementation impl) {
        List<Optional<RequestContext>> seen = new ArrayList<>();

        impl.runWith(ACME, () -> {
            impl.runWith(GLOBEX, () -> seen.add(impl.current().get()));
            seen.add(impl.current().get());
        });

        assertThat(seen).containsExactly(Optional.of(GLOBEX), Optional.of(ACME));
        assertThat(impl.current().get()).isEmpty();
    }

    @Test
    @DisplayName("Ex11.4 · (5) the context is an immutable record, and the holder offers no way to set it for good")
    void contextIsAnImmutableRecord() {
        Field[] instanceFields = Arrays.stream(RequestContext.class.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()))
                .toArray(Field[]::new);
        List<String> publicStatics = Arrays.stream(RequestContext.class.getDeclaredMethods())
                .filter(method -> Modifier.isStatic(method.getModifiers()))
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .map(Method::getName)
                .toList();

        assertThat(RequestContext.class.isRecord()).isTrue();
        assertThat(instanceFields)
                .hasSize(2)
                .allSatisfy(field -> assertThat(Modifier.isFinal(field.getModifiers()))
                        .as(field.getName())
                        .isTrue());
        assertThat(publicStatics).containsExactlyInAnyOrder("current", "runWith", "callWith", "wrap");
        assertThatThrownBy(() -> new RequestContext(" ", "alice")).isInstanceOf(IllegalArgumentException.class);
    }
}
