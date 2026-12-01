package dev.interview.javalanguage.m07.ex2;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Reads the solution's source files (Surefire's working directory is the module folder) and recompiles a copy.
class ExprSourceTest {

    private static final Path MAIN = Path.of("src/main/java/dev/interview/javalanguage/m07/ex2");
    private static final Pattern COMMENTS = Pattern.compile("//[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern CASE_LABEL = Pattern.compile("\\bcase\\b([^;{]*?)->");
    private static final Pattern DEFAULT = Pattern.compile("\\bdefault\\b");
    private static final Pattern SWITCH = Pattern.compile("\\bswitch\\s*\\(");

    private static final String PERMITS = "permits Expr.Num, Expr.Var, Expr.Add, Expr.Mul, Expr.Neg {";
    private static final String POW = "    record Pow(Expr base, Expr exponent) implements Expr {}\n}\n";

    @Test
    @DisplayName("Ex07.2 · (3) no switch has a default, and no case label is a catch-all for Expr")
    void noCatchAll() {
        Map<String, String> code = codeOf(MAIN);

        assertThat(code)
                .containsOnlyKeys(
                        "Expr.java", "EvaluationException.java", "Evaluator.java", "Simplifier.java", "Printer.java");
        assertThat(code).allSatisfy((file, text) -> {
            assertThat(DEFAULT.matcher(text).find()).as(file).isFalse();
            assertThat(labels(text)).as(file).noneMatch(label -> label.matches("(?s).*\\bExpr\\b.*"));
        });
        assertThat(code.values().stream().mapToLong(ExprSourceTest::switches).sum())
                .isEqualTo(5);
    }

    @Test
    @DisplayName("Ex07.2 · (3) a copy with one more permitted record fails with not.exhaustive at every switch")
    void newKindBreaksEverySwitch() {
        Map<String, String> sources = sourcesFor(codeOf(MAIN));
        assertThat(InMemoryCompiler.compile(sources, "--release", "25").success())
                .isTrue();

        Map<String, String> extended = new HashMap<>(sources);
        extended.put(
                "Expr",
                sources.get("Expr")
                        .replace(PERMITS, PERMITS.replace(" {", ", Expr.Pow {"))
                        .replaceFirst("}\\s*$", POW));
        assertThat(extended.get("Expr")).contains("Expr.Pow {", "record Pow(");
        // javac's default stops after the first class with an error (JavaCompiler: should-stop.ifError=INIT), so a
        // build shows the broken switches one class at a time; the internal -XD option lets flow analysis finish.
        var firstRound = InMemoryCompiler.compile(extended, "--release", "25");
        var everyClass = InMemoryCompiler.compile(extended, "--release", "25", "-XDshould-stop.ifError=FLOW");

        assertThat(firstRound.success()).isFalse();
        assertThat(firstRound.errorCodes()).isNotEmpty().containsOnly("compiler.err.not.exhaustive");
        assertThat(everyClass.errorCodes()).hasSize(5).containsOnly("compiler.err.not.exhaustive");
        Map<String, Long> perFile = everyClass.diagnostics().stream()
                .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                .collect(Collectors.groupingBy(
                        d -> Path.of(d.getSource().toUri().getPath())
                                .getFileName()
                                .toString(),
                        Collectors.counting()));
        assertThat(perFile).isEqualTo(Map.of("Evaluator.java", 1L, "Simplifier.java", 2L, "Printer.java", 2L));
    }

    private static List<String> labels(String code) {
        Matcher matcher = CASE_LABEL.matcher(code);
        return matcher.results().map(match -> match.group(1)).toList();
    }

    private static long switches(String code) {
        return SWITCH.matcher(code).results().count();
    }

    // InMemoryCompiler names each source by its simple class name, which javac checks against public types.
    private static Map<String, String> sourcesFor(Map<String, String> files) {
        Map<String, String> sources = new HashMap<>();
        files.keySet().forEach(file -> sources.put(file.replace(".java", ""), read(MAIN.resolve(file))));
        return sources;
    }

    private static Map<String, String> codeOf(Path folder) {
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(file -> file.toString().endsWith(".java"))
                    .collect(Collectors.toMap(
                            file -> file.getFileName().toString(),
                            file -> COMMENTS.matcher(read(file)).replaceAll("")));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
