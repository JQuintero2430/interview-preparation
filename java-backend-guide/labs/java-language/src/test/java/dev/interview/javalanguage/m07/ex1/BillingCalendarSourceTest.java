package dev.interview.javalanguage.m07.ex1;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Reads the exercise's source files. Surefire runs with the module folder as working directory.
// This class names the forbidden calls in its patterns, so it leaves itself out of the scan of (6).
class BillingCalendarSourceTest {

    private static final Path MAIN = Path.of("src/main/java/dev/interview/javalanguage/m07/ex1");
    private static final Path TEST = Path.of("src/test/java/dev/interview/javalanguage/m07/ex1");
    private static final String ADAPTER = "LegacyDateAdapter.java";
    private static final String SELF = "BillingCalendarSourceTest.java";

    private static final Pattern LEGACY_TYPES =
            Pattern.compile("\\b(java\\.util\\.Date|Date|Calendar|GregorianCalendar|SimpleDateFormat)\\b");
    private static final Pattern DEFAULTS =
            Pattern.compile("Clock\\.system|systemDefault|TimeZone|\\.now\\(\\)|new Date\\(\\)|Calendar\\.getInstance");
    private static final Pattern COMMENTS = Pattern.compile("//[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL);

    @Test
    @DisplayName("Ex07.1 · (5) Date, Calendar and SimpleDateFormat appear only in the adapter class")
    void legacyTypesOnlyInTheAdapter() {
        Map<String, String> solution = codeOf(MAIN);

        assertThat(solution).containsOnlyKeys("BillingCalendar.java", ADAPTER);
        assertThat(solution)
                .allSatisfy((file, code) ->
                        assertThat(LEGACY_TYPES.matcher(code).find()).as(file).isEqualTo(file.equals(ADAPTER)));
        assertThat(Files.isDirectory(MAIN.resolve("legacy"))).isTrue();
    }

    @Test
    @DisplayName(
            "Ex07.1 · (6) every test builds its calendar on Clock.fixed, and nothing reads the system clock or zone")
    void fixedClocksOnly() {
        Map<String, String> tests = codeOf(TEST);
        tests.remove(SELF);
        Map<String, String> solution = codeOf(MAIN);

        assertThat(tests).containsOnlyKeys("BillingCalendarTest.java", "LegacyDateAdapterTest.java");
        assertThat(tests.get("BillingCalendarTest.java")).contains("Clock.fixed(");
        assertThat(Stream.concat(tests.entrySet().stream(), solution.entrySet().stream()))
                .allSatisfy(
                        entry -> assertThat(DEFAULTS.matcher(entry.getValue()).find())
                                .as(entry.getKey())
                                .isFalse());
        assertThat(count(tests.get("BillingCalendarTest.java"), "new BillingCalendar("))
                .isEqualTo(count(tests.get("BillingCalendarTest.java"), "new BillingCalendar(Clock.fixed("));
    }

    // File name -> code without comments, for the .java files directly in the folder (not in sub-folders).
    private static Map<String, String> codeOf(Path folder) {
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(file -> file.toString().endsWith(".java"))
                    .collect(Collectors.toMap(file -> file.getFileName().toString(), read()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Function<Path, String> read() {
        return file -> {
            try {
                return COMMENTS.matcher(Files.readString(file)).replaceAll("");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    private static long count(String code, String text) {
        return List.of(code.split(Pattern.quote(text), -1)).size() - 1L;
    }
}
