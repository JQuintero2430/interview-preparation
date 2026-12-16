package dev.interview.jvm.m10.ex3;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.ex3.HistogramDiff.ClassGrowth;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Exercise 10.3 criterion 2 on small fixtures in the HotSpot 25 histogram format: the cases a real run does not
// produce on demand.
class HistogramDiffTest {

    private static final List<String> BEFORE = List.of(
            "4242:",
            " num     #instances         #bytes  class name (module)",
            "-------------------------------------------------------",
            "   1:          9000        2500000  [B (java.base@25.0.5.1)",
            "   2:           300           9600  java.util.HashMap$Node (java.base@25.0.5.1)",
            "   3:           100           2400  com.acme.Order",
            "   4:            50           1200  com.acme.plugin.Rule",
            "   5:            40            960  com.acme.Shrinking",
            "Total         9490        2514160");

    private static final List<String> AFTER = List.of(
            "4242:",
            " num     #instances         #bytes  class name (module)",
            "-------------------------------------------------------",
            "   1:         11000        6600000  [B (java.base@25.0.5.1)",
            "   2:          2300          73600  java.util.HashMap$Node (java.base@25.0.5.1)",
            "   3:          2100          50400  com.acme.Order",
            "   4:           500          12000  com.acme.Cart",
            "   5:            50           1200  com.acme.plugin.Rule",
            "   6:            50           1200  com.acme.plugin.Rule",
            "   7:            10            240  com.acme.Shrinking",
            "Total        16060        6738640");

    @Test
    @DisplayName("Ex10.3 · (2) the diff ranks classes by instance growth, then byte growth, and skips non-row lines")
    void ranksByInstanceGrowth() {
        var diff = HistogramDiff.parse(BEFORE, AFTER);

        assertThat(diff.growth())
                .containsExactly(
                        new ClassGrowth("[B", "java.base@25.0.5.1", 2000, 4100000),
                        new ClassGrowth("java.util.HashMap$Node", "java.base@25.0.5.1", 2000, 64000),
                        new ClassGrowth("com.acme.Order", "", 2000, 48000),
                        new ClassGrowth("com.acme.Cart", "", 500, 12000),
                        new ClassGrowth("com.acme.plugin.Rule", "", 50, 1200));
    }

    @Test
    @DisplayName("Ex10.3 · (2) class-path growth leaves out the JDK's classes, adds up a class loaded twice and drops"
            + " classes that shrank")
    void classPathGrowth() {
        var diff = HistogramDiff.parse(BEFORE, AFTER);

        assertThat(diff.classPathGrowth())
                .extracting(ClassGrowth::className)
                .containsExactly("com.acme.Order", "com.acme.Cart", "com.acme.plugin.Rule");
        assertThat(diff.growth()).extracting(ClassGrowth::className).doesNotContain("com.acme.Shrinking");
    }
}
