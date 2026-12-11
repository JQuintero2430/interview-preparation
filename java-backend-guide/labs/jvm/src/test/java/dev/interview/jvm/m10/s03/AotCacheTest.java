package dev.interview.jvm.m10.s03;

import static dev.interview.jvm.m10.s03.CdsArchiveTest.originOf;
import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.s03.ClassLoadLine.Origin;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// The AOT cache (JEPs 483 and 514): a training run on a JAR makes app.aot, a production run with -XX:AOTCache gets
// the classes already loaded and linked; then each way the cache is refused, and what the JVM does about it.
class AotCacheTest {

    private static final String APP = StartupApp.class.getName();
    private static final List<String> PRODUCTION = List.of("-XX:AOTCache=app.aot", "-cp", "app.jar", APP);

    @TempDir
    Path dir;

    @BeforeEach
    void packApplication() throws Exception {
        AppJar.write(dir.resolve("app.jar"), StartupApp.class);
    }

    @Test
    @DisplayName("M10 §3 · one training run with -XX:AOTCacheOutput makes a cache that serves the application's"
            + " classes and lambdas from a JAR")
    void oneStepCache_servesApplicationClasses() throws Exception {
        JavaProcess.Result training = train();
        JavaProcess.Result cold = JavaProcess.runLoggingClassLoads(dir, List.of("-cp", "app.jar", APP));
        JavaProcess.Result cached = JavaProcess.runLoggingClassLoads(dir, PRODUCTION);

        assertThat(training.output()).anySatisfy(line -> assertThat(line).startsWith("AOTCache creation is complete"));
        assertThat(originOf(cached, APP)).isEqualTo(Origin.ARCHIVE);
        assertThat(originOf(cached, APP + "$Order")).isEqualTo(Origin.ARCHIVE);
        assertThat(ClassLoadLine.parseAll(cached.classLoads()))
                .filteredOn(line -> line.className().startsWith(APP + "$$Lambda"))
                .isNotEmpty()
                .allSatisfy(lambda -> assertThat(lambda.origin()).isEqualTo(Origin.ARCHIVE));
        assertThat(ClassLoadLine.countByOrigin(cold.classLoads())).containsKeys(Origin.JAR_FILE, Origin.GENERATED);
        assertThat(ClassLoadLine.countByOrigin(cached.classLoads()))
                .doesNotContainKeys(Origin.JAR_FILE, Origin.GENERATED);
        assertThat(cached.output()).isEqualTo(cold.output());
    }

    @Test
    @DisplayName("M10 §3 · the two-step workflow: AOTMode=record writes a configuration, AOTMode=create assembles the"
            + " cache without running the application")
    void twoStepCache_recordThenCreate() throws Exception {
        JavaProcess.Result record = JavaProcess.run(
                dir, List.of("-XX:AOTMode=record", "-XX:AOTConfiguration=app.aotconf", "-cp", "app.jar", APP));
        JavaProcess.Result create = JavaProcess.run(
                dir,
                List.of(
                        "-XX:AOTMode=create",
                        "-XX:AOTConfiguration=app.aotconf",
                        "-XX:AOTCache=app.aot",
                        "-cp",
                        "app.jar"));
        JavaProcess.Result cached = JavaProcess.runLoggingClassLoads(dir, PRODUCTION);

        assertThat(record.output()).anySatisfy(line -> assertThat(line).startsWith("even="));
        assertThat(create.exitCode()).isZero();
        assertThat(create.output()).noneSatisfy(line -> assertThat(line).startsWith("even="));
        assertThat(originOf(cached, APP)).isEqualTo(Origin.ARCHIVE);
    }

    @Test
    @DisplayName("M10 §3 · a class path that does not match the training run: an error line, and the JVM starts"
            + " without the cache and without the default CDS archive")
    void classPathMismatch_runsWithoutAnyArchive() throws Exception {
        train();
        Files.copy(dir.resolve("app.jar"), dir.resolve("other.jar"));

        JavaProcess.Result run =
                JavaProcess.runLoggingClassLoads(dir, List.of("-XX:AOTCache=app.aot", "-cp", "other.jar:app.jar", APP));

        assertThat(run.text()).contains("shared class paths mismatch");
        assertThat(originOf(run, APP)).isEqualTo(Origin.JAR_FILE);
        assertThat(ClassLoadLine.countByOrigin(run.classLoads())).doesNotContainKey(Origin.ARCHIVE);
    }

    @Test
    @DisplayName("M10 §3 · a JAR whose timestamp changed after training invalidates the cache")
    void rewrittenJar_invalidatesTheCache() throws Exception {
        train();
        Path jar = dir.resolve("app.jar");
        Files.setLastModifiedTime(
                jar, FileTime.from(Files.getLastModifiedTime(jar).toInstant().plus(Duration.ofMinutes(1))));

        JavaProcess.Result run = JavaProcess.runLoggingClassLoads(dir, PRODUCTION);

        assertThat(run.text()).contains("timestamp has changed");
        assertThat(originOf(run, APP)).isEqualTo(Origin.JAR_FILE);
    }

    @Test
    @DisplayName("M10 §3 · -XX:AOTMode=on turns an unusable cache into a start-up failure")
    void aotModeOn_failsFast() throws Exception {
        train();
        Files.copy(dir.resolve("app.jar"), dir.resolve("other.jar"));

        JavaProcess.Result run = JavaProcess.run(
                dir, List.of("-XX:AOTCache=app.aot", "-XX:AOTMode=on", "-cp", "other.jar:app.jar", APP));

        assertThat(run.exitCode()).isNotZero();
        assertThat(run.text()).contains("Unable to use AOT cache.");
        assertThat(run.output()).noneSatisfy(line -> assertThat(line).startsWith("even="));
    }

    @Test
    @DisplayName("M10 §3 · a training run on a class-path directory makes no cache: only JAR files are supported")
    void directoryClassPath_makesNoCache() throws Exception {
        String testClasses = Path.of(StartupApp.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .toString();

        JavaProcess.Result training =
                JavaProcess.run(dir, List.of("-XX:AOTCacheOutput=dir.aot", "-cp", testClasses, APP));

        assertThat(training.exitCode()).isNotZero();
        assertThat(training.text()).contains("non-empty directory");
        assertThat(dir.resolve("dir.aot")).doesNotExist();
    }

    @Test
    @DisplayName("M10 §3 · a heap of 32 GB turns compressed oops off, and a cache trained with them is not used")
    void compressedOopsChange_disablesTheCache() throws Exception {
        train();

        JavaProcess.Result run = JavaProcess.runLoggingClassLoads(
                dir, List.of("-Xmx32g", "-XX:AOTCache=app.aot", "-cp", "app.jar", APP));

        assertThat(run.text()).contains("UseCompressedOops and UseCompressedClassPointers is different from runtime");
        assertThat(originOf(run, APP)).isEqualTo(Origin.JAR_FILE);
    }

    private JavaProcess.Result train() throws Exception {
        JavaProcess.Result training =
                JavaProcess.run(dir, List.of("-XX:AOTCacheOutput=app.aot", "-cp", "app.jar", APP));
        assertThat(training.exitCode()).isZero();
        assertThat(dir.resolve("app.aot")).exists();
        return training;
    }
}
