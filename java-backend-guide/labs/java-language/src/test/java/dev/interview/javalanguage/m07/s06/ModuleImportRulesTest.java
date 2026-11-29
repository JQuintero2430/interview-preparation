package dev.interview.javalanguage.m07.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Module import declarations (JEP 511; JLS 25 §7.5.5, §6.4.1), compiled in memory as code on the class path
// (the unnamed module). One source per case, so one error cannot hide another.
class ModuleImportRulesTest {

    private static InMemoryCompiler.Result compile(String release, String source) {
        return InMemoryCompiler.compile(Map.of("X", source), "--release", release);
    }

    private static InMemoryCompiler.Result compile(String source) {
        return compile("25", source);
    }

    private static Class<?> fieldType(InMemoryCompiler.Result result, String field) throws Exception {
        return result.load("X").getDeclaredField(field).getType();
    }

    @Test
    @DisplayName("M07 §6 · import module java.base brings in List and Path")
    void moduleImport_bringsInListAndPath() {
        String body = "class X { List<Path> paths = List.of(Path.of(\"a\")); }";

        assertThat(compile("import module java.base;\n" + body).success()).isTrue();
        assertThat(compile(body).errorCodes()).contains("compiler.err.cant.resolve.location");
    }

    @Test
    @DisplayName("M07 §6 · a simple name exported by two imported modules is ambiguous")
    void twoModules_sameSimpleName_isAmbiguous() {
        var result = compile("import module java.base;\nimport module java.desktop;\nclass X { List<String> l; }");

        assertThat(result.errorCodes()).containsExactly("compiler.err.ref.ambiguous");
        assertThat(result.diagnostics().getFirst().getMessage(null)).contains("java.awt.List", "java.util.List");
    }

    @Test
    @DisplayName("M07 §6 · two type-imports-on-demand with the same simple name clash the same way")
    void twoWildcardImports_sameSimpleName_isAmbiguous() {
        assertThat(compile("import java.util.*;\nimport java.awt.*;\nclass X { List<String> l; }")
                        .errorCodes())
                .containsExactly("compiler.err.ref.ambiguous");
    }

    @Test
    @DisplayName("M07 §6 · an ambiguous name is an error only where it is used")
    void ambiguity_isReportedOnlyOnUse() {
        assertThat(compile("import module java.base;\nimport module java.desktop;\nclass X { Path p; }")
                        .success())
                .isTrue();
    }

    @Test
    @DisplayName("M07 §6 · one module import can be ambiguous on its own")
    void oneModule_canBeAmbiguousWithItself() {
        var result = compile("import module java.desktop;\nclass X { Element e; }");

        assertThat(result.errorCodes()).containsExactly("compiler.err.ref.ambiguous");
        assertThat(result.diagnostics().getFirst().getMessage(null))
                .contains("org.w3c.dom.Element", "javax.swing.text.html.parser.Element");
    }

    @Test
    @DisplayName("M07 §6 · a single-type import resolves the ambiguity")
    void singleTypeImport_resolvesTheAmbiguity() throws Exception {
        var result = compile("import module java.base;\nimport module java.desktop;\nimport java.util.List;\n"
                + "class X { List<String> l; Frame f; }");

        assertThat(result.success()).isTrue();
        assertThat(fieldType(result, "l")).isEqualTo(java.util.List.class);
        assertThat(fieldType(result, "f")).isEqualTo(java.awt.Frame.class);
    }

    @Test
    @DisplayName("M07 §6 · a type-import-on-demand shadows a module import")
    void typeImportOnDemand_shadowsModuleImport() throws Exception {
        var result = compile(
                "import module java.base;\nimport module java.desktop;\nimport java.util.*;\nclass X { List<String> l; }");

        assertThat(result.success()).isTrue();
        assertThat(fieldType(result, "l")).isEqualTo(java.util.List.class);
    }

    @Test
    @DisplayName("M07 §6 · the order of import declarations does not change which one wins")
    void importOrder_doesNotMatter() throws Exception {
        var result = compile(
                "import java.util.*;\nimport module java.desktop;\nimport module java.base;\nclass X { List<String> l; }");

        assertThat(result.success()).isTrue();
        assertThat(fieldType(result, "l")).isEqualTo(java.util.List.class);
    }

    @Test
    @DisplayName("M07 §6 · a type declared in the same package shadows a module import")
    void samePackageType_shadowsModuleImport() throws Exception {
        var result = compile("import module java.base;\nclass X { List l = new List(); }\nclass List {}");

        assertThat(result.success()).isTrue();
        assertThat(fieldType(result, "l").getName()).isEqualTo("List");
    }

    @Test
    @DisplayName("M07 §6 · a module import brings in what the module requires transitively, not what it requires")
    void moduleImport_followsRequiresTransitiveOnly() throws Exception {
        var withXml = compile("import module java.sql;\nclass X { Date d; Source s; }");

        assertThat(withXml.success()).isTrue();
        assertThat(fieldType(withXml, "d")).isEqualTo(java.sql.Date.class);
        assertThat(fieldType(withXml, "s")).isEqualTo(javax.xml.transform.Source.class);
        assertThat(compile("import module java.sql;\nclass X { List<String> l; }")
                        .errorCodes())
                .containsExactly("compiler.err.cant.resolve.location");
    }

    @Test
    @DisplayName("M07 §6 · java.base and java.sql both export a Date")
    void javaBaseAndJavaSql_clashOnDate() {
        assertThat(compile("import module java.base;\nimport module java.sql;\nclass X { Date d; }")
                        .errorCodes())
                .containsExactly("compiler.err.ref.ambiguous");
    }

    @Test
    @DisplayName("M07 §6 · a module import does not import nested types")
    void moduleImport_skipsNestedTypes() {
        assertThat(compile("import module java.base;\nclass X { Entry<String, String> e; }")
                        .errorCodes())
                .containsExactly("compiler.err.cant.resolve.location");
        assertThat(compile("import module java.base;\nclass X { Map.Entry<String, String> e; }")
                        .success())
                .isTrue();
    }

    @Test
    @DisplayName("M07 §6 · java.se cannot be imported from the unnamed module")
    void javaSe_isNotReadByTheUnnamedModule() {
        assertThat(compile("import module java.se;\nclass X {}").errorCodes())
                .containsExactly("compiler.err.import.module.does.not.read.unnamed");
    }

    @Test
    @DisplayName("M07 §6 · an unknown module name is a compile error")
    void unknownModule_isACompileError() {
        assertThat(compile("import module no.such.module;\nclass X {}").errorCodes())
                .containsExactly("compiler.err.import.module.not.found");
    }

    @Test
    @DisplayName("M07 §6 · importing the same module twice is allowed")
    void sameModuleTwice_isRedundantNotAnError() {
        assertThat(compile("import module java.base;\nimport module java.base;\nclass X { List<String> l; }")
                        .success())
                .isTrue();
    }

    @Test
    @DisplayName("M07 §6 · module imports need --release 25 or later")
    void moduleImports_needRelease25() {
        String source = "import module java.base;\nclass X { List<String> l; }";

        assertThat(compile("24", source).errorCodes())
                .containsExactly("compiler.err.feature.not.supported.in.source.plural");
        assertThat(compile("23", source).errorCodes())
                .containsExactly("compiler.err.feature.not.supported.in.source.plural");
        assertThat(compile("25", source).success()).isTrue();
    }
}
