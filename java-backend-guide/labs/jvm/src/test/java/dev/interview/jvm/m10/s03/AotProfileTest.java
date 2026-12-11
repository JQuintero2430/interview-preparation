package dev.interview.jvm.m10.s03;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.s01.CompilationLine;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Method profiles in the AOT cache (JEP 515): a long training run of WarmupApp stores checksum's profile, and in a
// short production run the compilation policy uses it instead of profiling the method again at tier 3.
class AotProfileTest {

    private static final String APP = WarmupApp.class.getName();
    private static final String CHECKSUM = APP + "::checksum";

    @TempDir
    Path dir;

    @BeforeEach
    void trainWithManyCalls() throws Exception {
        AppJar.write(dir.resolve("app.jar"), WarmupApp.class);
        JavaProcess.Result training =
                JavaProcess.run(dir, List.of("-XX:AOTCacheOutput=app.aot", "-cp", "app.jar", APP, "200000"));
        assertThat(training.exitCode()).isZero();
    }

    @Test
    @DisplayName("M10 §3 · with cached profiles a hot method is compiled at tier 2, not tier 3: it needs no full"
            + " profiling")
    void cachedProfile_skipsTier3() throws Exception {
        List<Integer> cold = standardTiers(List.of());
        List<Integer> cached = standardTiers(List.of("-XX:AOTCache=app.aot"));

        assertThat(cold).first().isEqualTo(3);
        assertThat(cached).first().isEqualTo(2);
        assertThat(cached).doesNotContain(3);
    }

    @Test
    @DisplayName("M10 §3 · the JVM records training data in the training run and replays it with the cache")
    void trainingFlags_areSetErgonomically() throws Exception {
        assertThat(flagLine(List.of("-XX:AOTCache=app.aot"), "AOTReplayTraining"))
                .contains("= true")
                .contains("{ergonomic}");
        assertThat(flagLine(List.of(), "AOTReplayTraining")).contains("= false");
        assertThat(flagLine(List.of("-XX:AOTMode=record", "-XX:AOTConfiguration=again.aotconf"), "AOTRecordTraining"))
                .contains("= true");
    }

    // Tiers of the standard (not OSR) compilations that installed code for checksum, in order.
    private List<Integer> standardTiers(List<String> options) throws Exception {
        JavaProcess.Result run = JavaProcess.run(dir, command(options, "-XX:+PrintCompilation"));
        assertThat(run.exitCode()).isZero();
        return CompilationLine.forMethod(run.output(), CHECKSUM).stream()
                .filter(CompilationLine::installedCode)
                .filter(line -> !line.isOsr())
                .map(CompilationLine::tier)
                .toList();
    }

    private String flagLine(List<String> options, String flag) throws Exception {
        JavaProcess.Result run =
                JavaProcess.run(dir, command(options, "-XX:+UnlockDiagnosticVMOptions", "-XX:+PrintFlagsFinal"));
        assertThat(run.exitCode()).isZero();
        return run.output().stream()
                .filter(line -> line.matches("\\s*bool " + flag + " .*"))
                .findFirst()
                .orElseThrow();
    }

    private static List<String> command(List<String> options, String... more) {
        List<String> command = new ArrayList<>(options);
        command.addAll(List.of(more));
        command.addAll(List.of("-cp", "app.jar", APP, "20000"));
        return command;
    }
}
