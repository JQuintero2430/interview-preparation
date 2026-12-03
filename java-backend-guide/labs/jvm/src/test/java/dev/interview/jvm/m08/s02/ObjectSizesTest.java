package dev.interview.jvm.m08.s02;

import static dev.interview.jvm.m08.s02.FieldType.BOOLEAN;
import static dev.interview.jvm.m08.s02.FieldType.BYTE;
import static dev.interview.jvm.m08.s02.FieldType.INT;
import static dev.interview.jvm.m08.s02.FieldType.LONG;
import static dev.interview.jvm.m08.s02.FieldType.REFERENCE;
import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.AgentJar;
import dev.interview.jvm.support.ChildJvm;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// Sizes measured with Instrumentation.getObjectSize in child JVMs (HotSpot, 64-bit, JDK 25), one per header and
// pointer setting. The values are HotSpot observations, not JVMS rules: the JVMS mandates no object layout.
class ObjectSizesTest {

    private static Map<String, Long> defaults;
    private static Map<String, Long> compact;
    private static Map<String, Long> uncompressedOops;

    @BeforeAll
    static void measure(@TempDir Path directory) throws Exception {
        Path jar = AgentJar.write(directory);
        defaults = sizes(jar, List.of());
        compact = sizes(jar, List.of("-XX:+UseCompactObjectHeaders"));
        uncompressedOops = sizes(jar, List.of("-XX:-UseCompressedOops"));
    }

    private static Map<String, Long> sizes(Path agentJar, List<String> options) throws Exception {
        List<String> jvmOptions = Stream.concat(options.stream(), Stream.of(AgentJar.javaagentOption(agentJar)))
                .toList();
        ChildJvm.Result result = ChildJvm.run(ObjectSizeProbe.class.getName(), jvmOptions, List.of());
        assertThat(result.exitCode()).as("probe output: %s", result.lines()).isZero();
        return result.lines().stream()
                .filter(line -> line.matches("\\S+=\\d+"))
                .map(line -> line.split("="))
                .collect(Collectors.toMap(parts -> parts[0], parts -> Long.parseLong(parts[1])));
    }

    @Test
    @DisplayName("M08 §2 · new Object() takes 16 bytes by default and 8 with compact object headers")
    void plainObject() {
        assertThat(defaults.get("Object")).isEqualTo(16);
        assertThat(compact.get("Object")).isEqualTo(8);
    }

    @Test
    @DisplayName("M08 §2 · an int[3] takes 32 bytes by default and 24 with compact object headers")
    void intArray() {
        assertThat(defaults.get("int[3]")).isEqualTo(32);
        assertThat(compact.get("int[3]")).isEqualTo(24);
        assertThat(defaults.get("int[0]")).isEqualTo(16);
    }

    @Test
    @DisplayName("M08 §2 · a Long is a 24-byte object behind a 4-byte reference; a long field is 8 bytes in its object")
    void boxedVersusPrimitiveField() {
        assertThat(defaults.get("Long")).isEqualTo(24);
        assertThat(defaults.get("LongField")).isEqualTo(24);
        assertThat(defaults.get("BoxedLongField") + defaults.get("Long")).isEqualTo(40);
        assertThat(compact.get("LongField")).isEqualTo(16);
        assertThat(compact.get("BoxedLongField") + compact.get("Long")).isEqualTo(32);
    }

    @Test
    @DisplayName("M08 §2 · fields are packed by size: byte, long, byte takes 24 bytes, not the 32 of declaration order")
    void fieldsArePackedBySize() {
        assertThat(defaults.get("ByteLongByte")).isEqualTo(24);
        assertThat(compact.get("ByteLongByte")).isEqualTo(24);
    }

    @Test
    @DisplayName("M08 §2 · a boolean takes a byte: a boolean[64] takes 80 bytes and a one-boolean object 16")
    void booleanTakesAByte() {
        assertThat(defaults.get("boolean[64]")).isEqualTo(16 + 64);
        assertThat(defaults.get("OneBoolean")).isEqualTo(16);
    }

    @Test
    @DisplayName("M08 §2 · without compressed oops a reference takes 8 bytes: an Object[4] grows from 32 to 48 bytes")
    void uncompressedReferences() {
        assertThat(defaults.get("Object[4]")).isEqualTo(32);
        assertThat(uncompressedOops.get("Object[4]")).isEqualTo(48);
        assertThat(uncompressedOops.get("BoxedLongField")).isEqualTo(24);
        assertThat(uncompressedOops.get("Object")).isEqualTo(16);
    }

    @Test
    @DisplayName("M08 §2 · compact headers save 0 or 8 bytes per object, never 4, because sizes are padded to 8")
    void compactHeadersSaveWholeAlignmentUnits() {
        assertThat(defaults.keySet())
                .allSatisfy(name ->
                        assertThat(defaults.get(name) - compact.get(name)).isIn(0L, 8L));
        assertThat(defaults.get("Integer") - compact.get("Integer")).isZero();
        assertThat(defaults.get("TwoInts") - compact.get("TwoInts")).isEqualTo(8);
    }

    static Stream<Arguments> modelOfEachSample() {
        return Stream.of(
                model("Object", layout -> layout.instanceSize()),
                model("Integer", layout -> layout.instanceSize(INT)),
                model("Long", layout -> layout.instanceSize(LONG)),
                model("TwoInts", layout -> layout.instanceSize(INT, INT)),
                model("LongField", layout -> layout.instanceSize(LONG)),
                model("BoxedLongField", layout -> layout.instanceSize(REFERENCE)),
                model("ByteLongByte", layout -> layout.instanceSize(BYTE, LONG, BYTE)),
                model("OneBoolean", layout -> layout.instanceSize(BOOLEAN)),
                model("int[0]", layout -> layout.arraySize(INT, 0)),
                model("int[3]", layout -> layout.arraySize(INT, 3)),
                model("byte[1]", layout -> layout.arraySize(BYTE, 1)),
                model("long[1]", layout -> layout.arraySize(LONG, 1)),
                model("boolean[64]", layout -> layout.arraySize(BOOLEAN, 64)),
                model("Object[4]", layout -> layout.arraySize(REFERENCE, 4)));
    }

    private static Arguments model(String sample, ToLongFunction<ObjectLayout> size) {
        return Arguments.of(sample, size);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modelOfEachSample")
    @DisplayName("M08 §2 · ObjectLayout predicts the measured size of every sample in all three settings")
    void modelMatchesMeasurement(String sample, ToLongFunction<ObjectLayout> size) {
        assertThat(size.applyAsLong(ObjectLayout.DEFAULT)).isEqualTo(defaults.get(sample));
        assertThat(size.applyAsLong(ObjectLayout.COMPACT_HEADERS)).isEqualTo(compact.get(sample));
        assertThat(size.applyAsLong(ObjectLayout.UNCOMPRESSED_OOPS)).isEqualTo(uncompressedOops.get(sample));
        assertThat(defaults).containsOnlyKeys(ObjectSizeProbe.samples().keySet());
    }
}
