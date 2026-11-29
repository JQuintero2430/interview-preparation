package dev.interview.javalanguage.m07.s04;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import dev.interview.javalanguage.m05.support.ClassFileView;
import java.lang.classfile.CodeModel;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Record patterns (JEP 440; JLS 25 §14.30), matched at run time and compiled in memory.
class RecordPatternTest {

    record Box<T>(T value) {}

    // Each accessor writes to the log, so the test sees which accessors matching calls, and in which order.
    record Traced(List<String> log, Object first, Object second) {
        @Override
        public Object first() {
            log.add("first");
            return first;
        }

        @Override
        public Object second() {
            log.add("second");
            return second;
        }
    }

    record Fragile(String value) {
        @Override
        public String value() {
            throw new IllegalStateException("accessor failed");
        }
    }

    private static InMemoryCompiler.Result compile(String release, String source) {
        return InMemoryCompiler.compile(Map.of("Use", source), "--release", release);
    }

    @Test
    @DisplayName("M07 §4 · a nested record pattern deconstructs in one step")
    void nestedRecordPattern_deconstructsInOneStep() {
        var order = new Order("o-1", new Customer("Ada", new Address("Bogotá", "CO")), 12_500);

        assertThat(OrderCountry.countryOf(order)).contains("CO");
        assertThat(OrderCountry.countryOf("not an order")).isEmpty();
        assertThat(OrderCountry.countryOf(null)).isEmpty();
    }

    @Test
    @DisplayName("M07 §4 · a nested record pattern does not match a null record component")
    void nestedRecordPattern_doesNotMatchNullRecordComponent() {
        assertThat(OrderCountry.countryOf(new Order("o-2", null, 100))).isEmpty();
        assertThat(OrderCountry.countryOf(new Order("o-3", new Customer("Ada", null), 100)))
                .isEmpty();
    }

    @Test
    @DisplayName("M07 §4 · a nested type pattern of a total type matches a null component")
    void nestedTotalTypePattern_matchesNullComponent() {
        Box<String> stringBox = new Box<>(null);
        Object objectBox = new Box<Object>(null);

        assertThat(stringBox instanceof Box<String>(String s) && s == null).isTrue();
        assertThat(stringBox instanceof Box(var s) && s == null).isTrue();
        assertThat(objectBox instanceof Box(Object o) && o == null).isTrue();
        assertThat(objectBox instanceof Box(String s))
                .as("String is not total for Object")
                .isFalse();
        assertThat(OrderCountry.countryOf(new Order("o-4", new Customer("Ada", new Address("Bogotá", null)), 1)))
                .as("String country matches a null country, so the method must not call Optional.of")
                .isEmpty();
    }

    @Test
    @DisplayName("M07 §4 · a record pattern never matches null")
    void recordPattern_neverMatchesNull() {
        Object nothing = null;

        assertThat(nothing instanceof Box(var v)).isFalse();
        assertThat(nothing instanceof Box(var _)).isFalse();
    }

    @Test
    @DisplayName("M07 §4 · the legacy cast chain gives the same answers")
    void legacyChain_givesTheSameAnswers() {
        List<Object> payloads = new ArrayList<>(List.of(
                new Order("o-1", new Customer("Ada", new Address("Bogotá", "CO")), 12_500),
                new Order("o-2", new Customer("Linus", new Address("Helsinki", "FI")), 1),
                new Order("o-3", null, 100),
                new Order("o-4", new Customer("Ada", null), 100),
                new Order("o-5", new Customer("Ada", new Address("Bogotá", null)), 1),
                "text"));
        payloads.add(null);

        for (Object payload : payloads) {
            assertThat(LegacyOrderCountry.countryOf(payload))
                    .as(String.valueOf(payload))
                    .isEqualTo(OrderCountry.countryOf(payload));
        }
    }

    @Test
    @DisplayName("M07 §4 · var in a record pattern infers the component type, generic arguments included")
    void varInRecordPattern_infersGenericArguments() {
        String box = "record Box<T>(T value) {} ";
        var inferred = compile(
                "25",
                box + "class Use { int m(Box<Box<String>> b) {"
                        + " if (b instanceof Box(Box(var s))) { return s.length(); } return 0; } }");
        var wrongType = compile(
                "25",
                box + "class Use { Integer m(Box<Box<String>> b) {"
                        + " if (b instanceof Box(Box(var s))) { return s; } return 0; } }");

        assertThat(inferred.success()).as("s is inferred as String").isTrue();
        assertThat(wrongType.errorCodes()).containsExactly("compiler.err.prob.found.req");
    }

    @Test
    @DisplayName("M07 §4 · matching calls the accessors left to right and stops at the first failing component")
    void matching_callsAccessorsInOrder() {
        List<String> log = new ArrayList<>();
        Object traced = new Traced(log, "a", "b");

        assertThat(traced instanceof Traced(var _, String a, String b) && a.equals("a") && b.equals("b"))
                .isTrue();
        assertThat(log).containsExactly("first", "second");

        log.clear();
        assertThat(traced instanceof Traced(var _, Integer a, String b)).isFalse();
        assertThat(log).containsExactly("first");

        log.clear();
        assertThat(traced instanceof Traced t).isTrue();
        assertThat(log).as("a type pattern calls no accessor").isEmpty();
    }

    @Test
    @DisplayName("M07 §4 · an accessor that throws makes the match throw MatchException, even for var _")
    void throwingAccessor_raisesMatchException() {
        Object fragile = new Fragile("x");

        assertThatThrownBy(() -> {
                    boolean matched = fragile instanceof Fragile(String v);
                })
                .isInstanceOf(MatchException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> {
                    boolean matched = fragile instanceof Fragile(var _);
                })
                .isInstanceOf(MatchException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        assertThat(fragile instanceof Fragile f).isTrue();
    }

    @Test
    @DisplayName("M07 §4 · record pattern compile errors: wrong arity, not a record, a repeated name")
    void recordPattern_compileErrors() {
        assertThat(compile(
                                "25",
                                "record B(int a, int b) {} class Use { boolean m(Object o) { return o instanceof B(int a); } }")
                        .errorCodes())
                .containsExactly("compiler.err.incorrect.number.of.nested.patterns");
        assertThat(compile("25", "class P {} class Use { boolean m(Object o) { return o instanceof P(var a); } }")
                        .errorCodes())
                .containsExactly("compiler.err.deconstruction.pattern.only.records");
        assertThat(compile(
                                "25",
                                "record B(Object a, Object b) {} class Use { boolean m(Object o) {"
                                        + " return o instanceof B(String x, String x); } }")
                        .errorCodes())
                .containsExactly("compiler.err.match.binding.exists");
    }

    @Test
    @DisplayName("M07 §4 · record patterns need Java 21")
    void recordPatterns_needJava21() {
        String source = "record B(int a) {} class Use { boolean m(Object o) { return o instanceof B(int a); } }";

        assertThat(compile("17", source).errorCodes())
                .containsExactly("compiler.err.feature.not.supported.in.source.plural");
        assertThat(compile("21", source).success()).isTrue();
    }

    @Test
    @DisplayName("M07 §4 · a primitive component pattern of another type needs --enable-preview on Java 25")
    void primitiveComponentPattern_isPreview() {
        String source = "record B(long a) {} class Use { boolean m(Object o) { return o instanceof B(int a); } }";

        assertThat(compile("25", source).errorCodes()).containsExactly("compiler.err.preview.feature.disabled.plural");
        assertThat(compile("25", source.replace("B(int a)", "B(long a)")).success())
                .as("the exact component type is not a primitive pattern")
                .isTrue();
    }

    @Test
    @DisplayName(
            "M07 §4 · a record pattern compiles to instanceof, checkcast and accessor calls guarded by MatchException")
    void recordPattern_compiledForm() {
        var result = compile(
                "25",
                "class Use { record P(Object x, Object y) {}"
                        + " static int m(Object o) { if (o instanceof P(String x, var y)) { return x.length(); } return -1; } }");
        var view = ClassFileView.of(result.classes().get("Use"));
        CodeModel code = view.model().methods().stream()
                .filter(m -> m.methodName().equalsString("m"))
                .findFirst()
                .orElseThrow()
                .code()
                .orElseThrow();

        assertThat(PatternScopeTest.instructions(view, "m"))
                .containsSubsequence(
                        "INSTANCEOF Use$P",
                        "CHECKCAST Use$P",
                        "INVOKEVIRTUAL x",
                        "INSTANCEOF java/lang/String",
                        "CHECKCAST java/lang/String",
                        "INVOKEVIRTUAL y")
                .noneMatch(name -> name.startsWith("INVOKEDYNAMIC"));
        assertThat(code.exceptionHandlers())
                .as("one handler per accessor call")
                .hasSize(2)
                .allSatisfy(handler -> assertThat(catchType(handler)).isEqualTo("java/lang/Throwable"));
        assertThat(code.elementStream()
                        .filter(NewObjectInstruction.class::isInstance)
                        .map(e -> ((NewObjectInstruction) e).className().asInternalName()))
                .containsExactly("java/lang/MatchException");
    }

    private static String catchType(ExceptionCatch handler) {
        return handler.catchType().map(c -> c.asInternalName()).orElse("any");
    }
}
