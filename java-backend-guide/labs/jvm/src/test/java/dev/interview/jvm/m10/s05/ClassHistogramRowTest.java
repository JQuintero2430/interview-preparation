package dev.interview.jvm.m10.s05;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ClassHistogramRowTest {

    // Lines as jcmd <pid> GC.class_histogram printed them on JDK 25.0.5.1 (lab probe, 2026-12-12).
    private static final List<String> OUTPUT = List.of(
            "1108:",
            " num     #instances         #bytes  class name (module)",
            "-------------------------------------------------------",
            "   1:        100000        2400000  dev.interview.jvm.m10.s05.Parcel",
            "   2:          1438         579208  [Ljava.lang.Object; (java.base@25.0.5.1)",
            "   3:          8774         390880  [B (java.base@25.0.5.1)",
            "Total        110212        3370088");

    @Test
    @DisplayName("M10 §5 · a histogram row gives rank, instances, bytes, class and module")
    void parsesARowWithAModule() {
        var row = ClassHistogramRow.parse(OUTPUT.get(4)).orElseThrow();

        assertThat(row.rank()).isEqualTo(2);
        assertThat(row.instances()).isEqualTo(1438);
        assertThat(row.bytes()).isEqualTo(579208);
        assertThat(row.className()).isEqualTo("[Ljava.lang.Object;");
        assertThat(row.module()).isEqualTo("java.base@25.0.5.1");
    }

    @Test
    @DisplayName("M10 §5 · a class-path class has no module in its histogram row")
    void parsesARowWithoutAModule() {
        var row = ClassHistogramRow.parse(OUTPUT.get(3)).orElseThrow();

        assertThat(row.className()).isEqualTo("dev.interview.jvm.m10.s05.Parcel");
        assertThat(row.module()).isEmpty();
        assertThat(row.bytesPerInstance()).isEqualTo(24);
    }

    @Test
    @DisplayName("M10 §5 · the pid line, header, separator and total are not rows")
    void skipsEverythingThatIsNotARow() {
        assertThat(ClassHistogramRow.parseAll(OUTPUT)).hasSize(3);
        assertThat(ClassHistogramRow.find(OUTPUT, "[B"))
                .map(ClassHistogramRow::rank)
                .contains(3);
        assertThat(ClassHistogramRow.find(OUTPUT, "java.lang.String")).isEmpty();
    }
}
