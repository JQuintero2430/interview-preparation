package dev.interview.jvm.m10.s03;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.s03.ClassLoadLine.Origin;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Sample lines copied from JDK 25.0.5.1 -Xlog:class+load output (StartupApp with and without an archive).
class ClassLoadLineTest {

    @Test
    @DisplayName("M10 §3 · a class+load line gives the class name and where its bytes came from")
    void parsesNameAndSource() {
        var line = ClassLoadLine.parse("[0.009s][info][class,load] java.lang.Object source: shared objects file")
                .orElseThrow();

        assertThat(line.className()).isEqualTo("java.lang.Object");
        assertThat(line.source()).isEqualTo("shared objects file");
        assertThat(line.origin()).isEqualTo(Origin.ARCHIVE);
        assertThat(line.fromArchive()).isTrue();
    }

    @Test
    @DisplayName("M10 §3 · each source kind maps to one origin")
    void classifiesEverySourceKind() {
        assertThat(originOf("app.StartupApp source: shared objects file (top)")).isEqualTo(Origin.ARCHIVE_TOP_LAYER);
        assertThat(originOf("app.StartupApp source: file:/tmp/p1/app.jar")).isEqualTo(Origin.JAR_FILE);
        assertThat(originOf("app.StartupApp source: file:/tmp/p1/classes/")).isEqualTo(Origin.DIRECTORY);
        assertThat(originOf("java.util.stream.IntStream source: jrt:/java.base"))
                .isEqualTo(Origin.JDK_IMAGE);
        assertThat(originOf("app.StartupApp$$Lambda/0x0000000099040428 source: app.StartupApp"))
                .isEqualTo(Origin.GENERATED);
        assertThat(originOf("java.lang.invoke.LambdaForm$MH/0x0000000099040800 source: __JVM_LookupDefineClass__"))
                .isEqualTo(Origin.GENERATED);
    }

    @Test
    @DisplayName("M10 §3 · lines that are not class loads are ignored, and counts are per origin")
    void countsByOriginAndSkipsOtherLines() {
        List<String> log = List.of(
                "[0.009s][info][class,load] java.lang.Object source: shared objects file",
                "[0.009s][info][class,load] java.lang.String source: shared objects file",
                "[0.010s][info][class,load] opened: /opt/jdk-25/lib/modules",
                "[0.026s][info][class,load] app.StartupApp source: file:/tmp/p1/app.jar");

        assertThat(ClassLoadLine.countByOrigin(log))
                .containsEntry(Origin.ARCHIVE, 2L)
                .containsEntry(Origin.JAR_FILE, 1L)
                .hasSize(2);
        assertThat(ClassLoadLine.find(log, "app.StartupApp"))
                .hasValueSatisfying(line -> assertThat(line.origin()).isEqualTo(Origin.JAR_FILE));
        assertThat(ClassLoadLine.find(log, "app.Missing")).isEmpty();
    }

    private static Origin originOf(String message) {
        return ClassLoadLine.parse("[0.030s][info][class,load] " + message)
                .orElseThrow()
                .origin();
    }
}
