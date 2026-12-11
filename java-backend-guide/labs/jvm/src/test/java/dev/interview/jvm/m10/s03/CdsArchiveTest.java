package dev.interview.jvm.m10.s03;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.s03.ClassLoadLine.Origin;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Class data sharing without an AOT cache: the JDK's default archive, and a dynamic archive of the application
// classes made at exit. Each run logs -Xlog:class+load to a file and the test reads the "source:" of named classes.
class CdsArchiveTest {

    private static final String APP = StartupApp.class.getName();

    @TempDir
    Path dir;

    @Test
    @DisplayName(
            "M10 §3 · the default CDS archive serves JDK classes; with -Xshare:off they come from the runtime image")
    void defaultArchive_servesJdkClasses() throws Exception {
        AppJar.write(dir.resolve("app.jar"), StartupApp.class);

        JavaProcess.Result shared = JavaProcess.runLoggingClassLoads(dir, List.of("-cp", "app.jar", APP));
        JavaProcess.Result unshared =
                JavaProcess.runLoggingClassLoads(dir, List.of("-Xshare:off", "-cp", "app.jar", APP));

        assertThat(originOf(shared, "java.lang.Object")).isEqualTo(Origin.ARCHIVE);
        assertThat(originOf(shared, APP)).isEqualTo(Origin.JAR_FILE);
        assertThat(originOf(unshared, "java.lang.Object")).isEqualTo(Origin.JDK_IMAGE);
        assertThat(ClassLoadLine.countByOrigin(unshared.classLoads())).doesNotContainKey(Origin.ARCHIVE);
        assertThat(unshared.output()).isEqualTo(shared.output());
    }

    @Test
    @DisplayName("M10 §3 · a dynamic archive made with -XX:ArchiveClassesAtExit serves the application's classes from"
            + " the top layer")
    void dynamicArchive_servesApplicationClasses() throws Exception {
        AppJar.write(dir.resolve("app.jar"), StartupApp.class);

        JavaProcess.Result dump =
                JavaProcess.run(dir, List.of("-XX:ArchiveClassesAtExit=app.jsa", "-cp", "app.jar", APP));
        JavaProcess.Result run =
                JavaProcess.runLoggingClassLoads(dir, List.of("-XX:SharedArchiveFile=app.jsa", "-cp", "app.jar", APP));

        assertThat(dump.exitCode()).isZero();
        assertThat(dir.resolve("app.jsa")).exists();
        assertThat(originOf(run, APP)).isEqualTo(Origin.ARCHIVE_TOP_LAYER);
        assertThat(originOf(run, APP + "$Order")).isEqualTo(Origin.ARCHIVE_TOP_LAYER);
        assertThat(originOf(run, "java.lang.Object")).isEqualTo(Origin.ARCHIVE);
    }

    static Origin originOf(JavaProcess.Result result, String className) {
        assertThat(result.exitCode()).isZero();
        return ClassLoadLine.find(result.classLoads(), className).orElseThrow().origin();
    }
}
