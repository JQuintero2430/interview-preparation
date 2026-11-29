package dev.interview.javalanguage.m07.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import java.lang.module.ModuleDescriptor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// The lab's module-import sources live in src/test/resources/m07/s06 because the lab formatter
// (palantir-java-format 2.102.0) cannot parse "import module"; they are compiled in memory here.
class ModuleImportSourcesTest {

    private static final String PACKAGE = "dev.interview.javalanguage.m07.s06.";
    private static final List<Path> FILES =
            List.of(Path.of("notes.txt"), Path.of("docs", "a.md"), Path.of("b.txt"), Path.of("Makefile"));

    private static InMemoryCompiler.Result compileResource(String simpleName) throws Exception {
        String text = Files.readString(Path.of(ModuleImportSourcesTest.class
                .getResource("/m07/s06/" + simpleName + ".java")
                .toURI()));
        InMemoryCompiler.Result result = InMemoryCompiler.compile(Map.of(simpleName, text), "--release", "25");
        assertThat(result.success()).as(result.diagnostics().toString()).isTrue();
        return result;
    }

    @Test
    @DisplayName("M07 §6 · module imports compile in the unnamed module")
    void moduleImports_compileAndRunInTheUnnamedModule() throws Exception {
        Class<?> report = compileResource("ExtensionReport").load(PACKAGE + "ExtensionReport");

        Object counts = report.getMethod("countByExtension", List.class).invoke(null, FILES);

        assertThat(counts).isEqualTo(Map.of("", 1L, "md", 1L, "txt", 2L));
        assertThat(report.getModule().isNamed()).isFalse();
    }

    @Test
    @DisplayName("M07 §6 · the module-import report and the single-type-import report agree")
    void moduleImportReport_agreesWithLegacyReport() throws Exception {
        Class<?> report = compileResource("ExtensionReport").load(PACKAGE + "ExtensionReport");

        assertThat(report.getMethod("countByExtension", List.class).invoke(null, FILES))
                .isEqualTo(LegacyExtensionReport.countByExtension(FILES));
        assertThat(LegacyExtensionReport.class.getModule().isNamed()).isFalse();
    }

    @Test
    @DisplayName("M07 §6 · a single-type import settles Date between java.base and java.sql")
    void sqlDates_resolveDateToJavaSqlDate() throws Exception {
        Class<?> dates = compileResource("SqlDates").load(PACKAGE + "SqlDates");

        var toSqlDate = dates.getMethod("toSqlDate", LocalDate.class);

        assertThat(toSqlDate.getReturnType()).isEqualTo(java.sql.Date.class);
        assertThat(toSqlDate.invoke(null, LocalDate.of(2025, 9, 16))).hasToString("2025-09-16");
    }

    @Test
    @DisplayName("M07 §6 · a module import leaves no trace in the class file")
    void moduleImport_compilesToTheSameBytes() {
        String body = "class X { List<Path> l = List.of(Path.of(\"a\")); }";
        var withModuleImport = InMemoryCompiler.compile(Map.of("X", "import module java.base;\n" + body));
        var withTypeImports =
                InMemoryCompiler.compile(Map.of("X", "import java.util.List; import java.nio.file.Path;\n" + body));

        assertThat(withModuleImport.classes().get("X"))
                .isEqualTo(withTypeImports.classes().get("X"));
    }

    @Test
    @DisplayName("M07 §6 · java.base exports 58 packages without qualification on JDK 25")
    void javaBase_unqualifiedExports() {
        long unqualified = ModuleLayer.boot().findModule("java.base").orElseThrow().getDescriptor().exports().stream()
                .filter(export -> !export.isQualified())
                .map(ModuleDescriptor.Exports::source)
                .count();

        assertThat(unqualified).isEqualTo(58);
        assertThat(Runtime.version().feature()).isEqualTo(25);
    }

    @Test
    @DisplayName("M07 §6 · a compact source file imports java.base automatically")
    void compactSourceFile_importsJavaBase() {
        String code = "void main() { List<String> names = List.of(\"a\"); IO.println(names); }";

        assertThat(InMemoryCompiler.compile(Map.of("Main", code), "--release", "25")
                        .success())
                .isTrue();
        assertThat(InMemoryCompiler.compile(Map.of("Main", "class Main { " + code + " }"), "--release", "25")
                        .errorCodes())
                .containsOnly("compiler.err.cant.resolve.location");
    }
}
