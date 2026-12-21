package dev.interview.concurrency.m11.ex3;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.support.InMemoryCompiler;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.tools.Diagnostic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Exercise 11.3, criterion 5: the solution's sources compile with javac -Xlint:this-escape -Werror, in memory, and a
// control shows that the same options do fail a constructor that leaks this from an extensible class.
class SafeInitializationLintTest {

    private static final String PACKAGE_DIR = "dev/interview/concurrency/m11/ex3/";
    private static final List<String> SOLUTION = List.of("Lazy", "FlagLazy", "Config", "ConfigHolder");
    private static final String[] OPTIONS = {"-Xlint:this-escape", "-Werror"};

    @Test
    @DisplayName("Ex11.3 · (5) Lazy, FlagLazy, Config and ConfigHolder compile with -Xlint:this-escape -Werror,"
            + " with no warning")
    void solutionCompilesWithTheLintAsAnError() throws IOException {
        Map<String, String> sources = new HashMap<>();
        for (String name : SOLUTION) {
            sources.put(PACKAGE_DIR + name, Files.readString(Path.of("src/main/java/" + PACKAGE_DIR + name + ".java")));
        }

        InMemoryCompiler.Result compiled = InMemoryCompiler.compile(sources, OPTIONS);

        assertThat(compiled.success())
                .as("compiles: %s", compiled.diagnostics())
                .isTrue();
        assertThat(compiled.diagnostics()).extracting(Diagnostic::getKind).doesNotContain(Diagnostic.Kind.WARNING);
        assertThat(List.of(Lazy.class, FlagLazy.class, Config.class, ConfigHolder.class))
                .allMatch(type -> Modifier.isFinal(type.getModifiers()));
    }

    @Test
    @DisplayName("Ex11.3 · (5) control: the same options reject a public non-final class whose constructor passes"
            + " this to another object")
    void sameOptionsRejectALeakingConstructor() {
        String leaky = """
                package shop;

                public class Settings {
                    private final int size;
                    public Settings(java.util.List<Settings> registry, int size) {
                        registry.add(this);
                        this.size = size;
                    }
                }
                """;

        InMemoryCompiler.Result compiled = InMemoryCompiler.compile(Map.of("shop/Settings", leaky), OPTIONS);

        assertThat(compiled.success()).isFalse();
        assertThat(compiled.diagnostics())
                .extracting(Diagnostic::getCode)
                .contains("compiler.warn.possible.this.escape", "compiler.err.warnings.and.werror");
    }
}
