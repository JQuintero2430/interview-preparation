package dev.interview.javalanguage.m07.s02;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class SwitchExpressionTest {

    private static final String SIZE_V1 = "public enum Size { S, M, L }";
    private static final String SIZE_V2 = "public enum Size { S, M, L, XL }";

    // Compiled once against SIZE_V1, then run against SIZE_V2 without being recompiled.
    private static final String SHIPPING = """
            public class Shipping {
                public static int cost(Size size) {
                    return switch (size) {
                        case S -> 1;
                        case M -> 2;
                        case L -> 3;
                    };
                }

                public static String label(Size size) {
                    String label = "none";
                    switch (size) {
                        case S -> label = "small";
                        case M -> label = "medium";
                        case L -> label = "large";
                    }
                    return label;
                }
            }
            """;

    private static InMemoryCompiler.Result compile(String source) {
        return InMemoryCompiler.compile(Map.of("A", source), "--release", "25");
    }

    private static InMemoryCompiler.Result compileWithSize(String switchBody) {
        return InMemoryCompiler.compile(
                Map.of("Size", SIZE_V1, "A", "class A { " + switchBody + " }"), "--release", "25");
    }

    // Separate compilation: Shipping built against v1 of the enum, then only the enum rebuilt as v2.
    private static Class<?> shippingRunningAgainstSizeV2(String release) throws ClassNotFoundException {
        var original = InMemoryCompiler.compile(Map.of("Size", SIZE_V1, "Shipping", SHIPPING), "--release", release);
        var newEnum = InMemoryCompiler.compile(Map.of("Size", SIZE_V2), "--release", release);
        assertThat(original.success()).isTrue();
        assertThat(newEnum.success()).isTrue();

        Map<String, byte[]> deployed = new HashMap<>(original.classes());
        deployed.put("Size", newEnum.classes().get("Size"));
        return new InMemoryCompiler.Result(true, List.of(), Map.copyOf(deployed)).load("Shipping");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object size(Class<?> shipping, String name) throws ClassNotFoundException {
        Class<? extends Enum> size =
                (Class<? extends Enum>) shipping.getClassLoader().loadClass("Size");
        return Enum.valueOf(size, name);
    }

    private static Object call(Class<?> shipping, String method, Object size) throws ReflectiveOperationException {
        Method target = Arrays.stream(shipping.getMethods())
                .filter(m -> m.getName().equals(method))
                .findFirst()
                .orElseThrow();
        return target.invoke(null, size);
    }

    @Test
    @DisplayName("M07 §2 · a switch expression yields from a block")
    void switchExpression_yieldsFromABlock() {
        assertThat(ShippingQuote.priceCents(ParcelSize.SMALL, 500)).isEqualTo(450);
        assertThat(ShippingQuote.priceCents(ParcelSize.MEDIUM, 3_000)).isEqualTo(450);
        assertThat(ShippingQuote.priceCents(ParcelSize.LARGE, 8_000)).isEqualTo(900);
        assertThat(ShippingQuote.priceCents(ParcelSize.OVERSIZED, 9_000)).isEqualTo(2_000);
        assertThat(ShippingQuote.priceCents(ParcelSize.OVERSIZED, 12_500)).isEqualTo(2_450);
    }

    @Test
    @DisplayName("M07 §2 · the legacy switch statement gives the same prices")
    void legacyStatement_givesTheSamePrices() {
        for (ParcelSize size : ParcelSize.values()) {
            for (int grams : new int[] {0, 9_999, 10_000, 10_001, 12_500, 30_000}) {
                assertThat(LegacyShippingQuote.priceCents(size, grams))
                        .as("%s at %d g", size, grams)
                        .isEqualTo(ShippingQuote.priceCents(size, grams));
            }
        }
    }

    @Test
    @DisplayName("M07 §2 · the legacy statement needs a default for definite assignment")
    void legacyStatement_needsADefault() {
        var withoutDefault = compileWithSize(
                "static int f(Size s) { int c; switch (s) { case S: c = 1; break; case M: c = 2; break; case L: c = 3; break; } return c; }");

        assertThat(withoutDefault.errorCodes()).containsExactly("compiler.err.var.might.not.have.been.initialized");
    }

    @Test
    @DisplayName("M07 §2 · a switch expression over an enum that misses a constant does not compile")
    void switchExpression_mustBeExhaustive() {
        var missingEnumConstant =
                compileWithSize("static int f(Size s) { return switch (s) { case S -> 1; case M -> 2; }; }");
        var allEnumConstants = compileWithSize(
                "static int f(Size s) { return switch (s) { case S -> 1; case M -> 2; case L -> 3; }; }");
        var intWithoutDefault =
                compile("class A { static int f(int i) { return switch (i) { case 1 -> 1; case 2 -> 2; }; } }");

        assertThat(missingEnumConstant.errorCodes()).containsExactly("compiler.err.not.exhaustive");
        assertThat(allEnumConstants.success()).isTrue();
        assertThat(intWithoutDefault.errorCodes()).containsExactly("compiler.err.not.exhaustive");
    }

    @Test
    @DisplayName(
            "M07 §2 · an arrow switch statement over an enum may miss a constant, until case null makes it enhanced")
    void arrowStatement_isExhaustiveOnlyWhenEnhanced() {
        var plainStatement = compileWithSize(
                "static void f(Size s) { switch (s) { case S -> System.out.println(1); case M -> System.out.println(2); } }");
        var withCaseNull = compileWithSize(
                "static void f(Size s) { switch (s) { case null -> System.out.println(0); case S -> System.out.println(1); } }");
        var patternStatement = compile(
                "class A { static void f(Object o) { switch (o) { case String s -> System.out.println(s); } } }");

        assertThat(plainStatement.success()).isTrue();
        assertThat(withCaseNull.errorCodes()).containsExactly("compiler.err.not.exhaustive.statement");
        assertThat(patternStatement.errorCodes()).containsExactly("compiler.err.not.exhaustive.statement");
    }

    static Stream<Arguments> switchBlockErrors() {
        return Stream.of(
                Arguments.of(
                        "break out of a switch expression",
                        "case 1 -> { break; } default -> 0;",
                        "compiler.err.break.outside.switch.expression"),
                Arguments.of(
                        "return out of a switch expression",
                        "case 1 -> { return 5; } default -> 0;",
                        "compiler.err.return.outside.switch.expression"),
                Arguments.of(
                        "a rule block that completes normally",
                        "case 1 -> { System.out.println(); } default -> 0;",
                        "compiler.err.rule.completes.normally"),
                Arguments.of(
                        "a last statement group that completes normally",
                        "case 1: yield 1; default: System.out.println();",
                        "compiler.err.switch.expression.completes.normally"),
                Arguments.of(
                        "colon and arrow labels mixed",
                        "case 1: yield 1; default -> 0;",
                        "compiler.err.switch.mixing.case.types"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("switchBlockErrors")
    @DisplayName("M07 §2 · break, return and falling off the end of a switch expression do not compile")
    void switchExpressionBlock_mustYieldOrThrow(String label, String block, String expectedKey) {
        var result = compile("class A { static int f(int i) { return switch (i) { " + block + " }; } }");

        assertThat(result.errorCodes()).as(label).containsExactly(expectedKey);
    }

    @Test
    @DisplayName("M07 §2 · continue cannot leave a switch expression inside a loop")
    void continue_cannotLeaveASwitchExpression() {
        var result = compile(
                "class A { static void f(int i) { for (;;) { int x = switch (i) { case 1 -> { continue; } default -> 0; }; } } }");

        assertThat(result.errorCodes()).containsExactly("compiler.err.continue.outside.switch.expression");
    }

    @Test
    @DisplayName("M07 §2 · colon labels in a switch expression still fall through")
    void colonLabels_fallThroughInASwitchExpression() throws ReflectiveOperationException {
        var result = compile("""
                public class A {
                    public static String f(int i) {
                        StringBuilder trail = new StringBuilder();
                        String last = switch (i) {
                            case 1:
                                trail.append("one ");
                            case 2:
                                trail.append("two ");
                                yield "yielded at two";
                            default:
                                yield "other";
                        };
                        return trail + last;
                    }
                }
                """);

        assertThat(result.success()).isTrue();
        Method f = result.load("A").getMethod("f", int.class);
        assertThat(f.invoke(null, 1)).isEqualTo("one two yielded at two");
        assertThat(f.invoke(null, 2)).isEqualTo("two yielded at two");
    }

    @Test
    @DisplayName(
            "M07 §2 · yield is a contextual keyword: a class named yield and an unqualified yield(x) call do not compile")
    void yield_isAContextualKeyword() {
        var unqualified = compile("class A { static int yield(int x) { return x; } static void f() { yield(1); } }");
        var qualified = compile("class A { static int yield(int x) { return x; } static void f() { A.yield(1); } }");
        var className = compile("class yield {}");
        var yieldInStatement =
                compile("class A { static void f(int i) { switch (i) { case 1 -> { yield 3; } default -> {} } } }");

        assertThat(unqualified.errorCodes()).containsExactly("compiler.err.no.switch.expression.qualify");
        assertThat(qualified.success()).isTrue();
        assertThat(className.errorCodes()).containsExactly("compiler.err.restricted.type.not.allowed");
        assertThat(yieldInStatement.errorCodes()).containsExactly("compiler.err.no.switch.expression");
    }

    @Test
    @DisplayName("M07 §2 · an enum switch compiled before a constant was added throws MatchException")
    void separateCompilation_newConstantThrowsMatchException() throws ReflectiveOperationException {
        Class<?> shipping = shippingRunningAgainstSizeV2("25");

        assertThat(call(shipping, "cost", size(shipping, "L"))).isEqualTo(3);
        assertThatThrownBy(() -> call(shipping, "cost", size(shipping, "XL")))
                .isInstanceOf(InvocationTargetException.class)
                .cause()
                .isExactlyInstanceOf(MatchException.class)
                .satisfies(error -> assertThat(error.getMessage()).isNull());
        assertThat(call(shipping, "label", size(shipping, "XL"))).isEqualTo("none");
        assertThatThrownBy(() -> call(shipping, "cost", null))
                .isInstanceOf(InvocationTargetException.class)
                .cause()
                .isExactlyInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("M07 §2 · compiled with --release 17, the same switch throws IncompatibleClassChangeError")
    void separateCompilation_release17ThrowsIncompatibleClassChangeError() throws ReflectiveOperationException {
        Class<?> shipping = shippingRunningAgainstSizeV2("17");

        assertThatThrownBy(() -> call(shipping, "cost", size(shipping, "XL")))
                .isInstanceOf(InvocationTargetException.class)
                .cause()
                .isExactlyInstanceOf(IncompatibleClassChangeError.class);
    }

    @Test
    @DisplayName("M07 §2 · javac maps enum ordinals through a synthetic $SwitchMap$ array")
    void enumSwitch_usesASyntheticSwitchMap() throws ReflectiveOperationException {
        var result = InMemoryCompiler.compile(Map.of("Size", SIZE_V1, "Shipping", SHIPPING), "--release", "25");
        Class<?> switchMapHolder = result.load("Shipping$1");

        assertThat(switchMapHolder.isSynthetic()).isTrue();
        assertThat(switchMapHolder.getDeclaredField("$SwitchMap$Size").getType())
                .isEqualTo(int[].class);
    }

    @Test
    @DisplayName("M07 §2 · a constant added after compilation finds 0 in the switch map, which no case uses")
    void switchMap_hasZeroForAConstantAddedLater() throws ReflectiveOperationException {
        Class<?> shipping = shippingRunningAgainstSizeV2("25");
        Field map = shipping.getClassLoader().loadClass("Shipping$1").getDeclaredField("$SwitchMap$Size");
        map.setAccessible(true);
        int[] caseIndexByOrdinal = (int[]) map.get(null);

        assertThat(caseIndexByOrdinal).containsExactly(1, 2, 3, 0);
    }
}
