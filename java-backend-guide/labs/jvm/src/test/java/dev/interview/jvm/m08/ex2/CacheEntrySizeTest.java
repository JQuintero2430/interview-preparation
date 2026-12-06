package dev.interview.jvm.m08.ex2;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m08.s02.FieldType;
import dev.interview.jvm.m08.s02.ObjectLayout;
import dev.interview.jvm.support.AgentJar;
import dev.interview.jvm.support.ChildJvm;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Sizes measured with Instrumentation.getObjectSize in child JVMs (HotSpot, 64-bit, JDK 25), one per header mode.
// They are HotSpot observations, not JVMS rules: the JVMS mandates no object layout.
class CacheEntrySizeTest {

    private static final List<String> OPENS = List.of(
            "--add-opens", "java.base/java.lang=ALL-UNNAMED",
            "--add-opens", "java.base/java.time=ALL-UNNAMED",
            "--add-opens", "java.base/java.util=ALL-UNNAMED");

    private static final Map<Class<?>, FieldType> PRIMITIVES = Map.of(
            boolean.class, FieldType.BOOLEAN,
            byte.class, FieldType.BYTE,
            char.class, FieldType.CHAR,
            short.class, FieldType.SHORT,
            int.class, FieldType.INT,
            float.class, FieldType.FLOAT,
            long.class, FieldType.LONG,
            double.class, FieldType.DOUBLE);

    private static Measured defaults;
    private static Measured compact;

    @BeforeAll
    static void measure(@TempDir Path directory) throws Exception {
        Path agent = AgentJar.write(directory);
        defaults = Measured.run(agent, List.of());
        compact = Measured.run(agent, List.of("-XX:+UseCompactObjectHeaders"));
    }

    @Test
    @DisplayName("Ex08.2 · (1) Footprint reports shallow and retained size of an entry graph in both header modes")
    void shallowAndRetainedInBothModes() {
        assertThat(defaults.value("PriceEntry.shallow")).isEqualTo(32);
        assertThat(defaults.value("PriceEntry.retained")).isEqualTo(256);
        assertThat(compact.value("PriceEntry.shallow")).isEqualTo(32);
        assertThat(compact.value("PriceEntry.retained")).isEqualTo(200);
        // Record, Long, Double, LocalDateTime, LocalDate, LocalTime, ListN, Object[3], three Integers; the interned
        // "EUR" is shared, so it is not part of the entry.
        assertThat(defaults.parts("PriceEntry")).hasSize(11).noneMatch(part -> part.startsWith("java.lang.String|"));
        assertThat(defaults.value("CompactPriceEntry.shallow")).isEqualTo(48);
        assertThat(defaults.value("CompactPriceEntry.retained")).isEqualTo(80);
        assertThat(compact.value("CompactPriceEntry.shallow")).isEqualTo(40);
        assertThat(compact.value("CompactPriceEntry.retained")).isEqualTo(64);
    }

    @Test
    @DisplayName("Ex08.2 · (3) CompactPriceEntry retains at most 40% of PriceEntry's bytes under both header modes")
    void compactEntryRetainsAtMostFortyPercent() {
        for (Measured mode : List.of(defaults, compact)) {
            long before = mode.value("PriceEntry.retained");
            long after = mode.value("CompactPriceEntry.retained");
            assertThat(after * 100).as("%d of %d bytes", after, before).isLessThanOrEqualTo(before * 40);
        }
    }

    @Test
    @DisplayName("Ex08.2 · (4) every object of both graphs has the size §2's rules predict: header, fields, padding")
    void everyByteIsExplainedByTheLayoutRules() {
        assertPredicted(defaults, ObjectLayout.DEFAULT);
        assertPredicted(compact, ObjectLayout.COMPACT_HEADERS);
    }

    @Test
    @DisplayName("Ex08.2 · (4) escape analysis removes the accessor's temporary LocalDateTime but never a stored entry")
    void escapeAnalysisRemovesTemporariesNotCachedEntries() throws Exception {
        // Wide bounds (STYLE-GUIDE §7.5): the task's runs measured exactly 0 and 72, and 80 per stored entry.
        assertThat(bytesPerIteration("READ_TIMESTAMP")).isLessThan(24);
        assertThat(bytesPerIteration("READ_TIMESTAMP", "-XX:-DoEscapeAnalysis")).isGreaterThanOrEqualTo(72);
        assertThat(bytesPerIteration("STORE_IN_CACHE"))
                .isGreaterThanOrEqualTo(defaults.value("CompactPriceEntry.retained"));
    }

    private static void assertPredicted(Measured mode, ObjectLayout layout) {
        Stream.of("PriceEntry", "CompactPriceEntry")
                .flatMap(label -> mode.parts(label).stream())
                .forEach(part -> {
                    String[] columns = part.split("\\|");
                    assertThat(Long.parseLong(columns[2]))
                            .as(part)
                            .isEqualTo(predicted(layout, type(columns[0]), Integer.parseInt(columns[1])));
                });
    }

    private static long predicted(ObjectLayout layout, Class<?> type, int arrayLength) {
        if (type.isArray()) {
            return layout.arraySize(fieldType(type.getComponentType()), arrayLength);
        }
        return layout.instanceSize(Footprint.instanceFields(type)
                .map(Field::getType)
                .map(CacheEntrySizeTest::fieldType)
                .toArray(FieldType[]::new));
    }

    private static FieldType fieldType(Class<?> type) {
        return PRIMITIVES.getOrDefault(type, FieldType.REFERENCE);
    }

    private static Class<?> type(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private static double bytesPerIteration(String loop, String... jvmOptions) throws Exception {
        ChildJvm.Result result = ChildJvm.run(EntryAllocationProbe.class.getName(), List.of(jvmOptions), List.of(loop));
        assertThat(result.exitCode()).as("probe output: %s", result.lines()).isZero();
        return result.lines().stream()
                .filter(line -> line.startsWith("bytesPerIteration="))
                .mapToDouble(line -> Double.parseDouble(line.substring("bytesPerIteration=".length())))
                .findFirst()
                .orElseThrow();
    }

    // The probe's output for one JVM: "name=value" lines and "<label>.part=<class>|<length>|<bytes>" lines.
    private record Measured(List<String> lines) {

        static Measured run(Path agent, List<String> options) throws Exception {
            List<String> jvmOptions = Stream.of(options, OPENS, List.of(AgentJar.javaagentOption(agent)))
                    .flatMap(List::stream)
                    .toList();
            ChildJvm.Result result = ChildJvm.run(FootprintProbe.class.getName(), jvmOptions, List.of());
            assertThat(result.exitCode()).as("probe output: %s", result.lines()).isZero();
            return new Measured(result.lines());
        }

        long value(String name) {
            return lines.stream()
                    .filter(line -> line.startsWith(name + "="))
                    .mapToLong(line -> Long.parseLong(line.substring(name.length() + 1)))
                    .findFirst()
                    .orElseThrow();
        }

        List<String> parts(String label) {
            String prefix = label + ".part=";
            return lines.stream()
                    .filter(line -> line.startsWith(prefix))
                    .map(line -> line.substring(prefix.length()))
                    .toList();
        }
    }
}
