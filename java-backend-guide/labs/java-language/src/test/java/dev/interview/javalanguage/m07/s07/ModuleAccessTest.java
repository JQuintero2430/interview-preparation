package dev.interview.javalanguage.m07.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m07.support.ModuleWorkspace;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Readability (requires) and accessibility (exports), checked by javac and again by the JVM (JLS 25 §7.7, JEP 261).
class ModuleAccessTest {

    private static final String SECRET =
            "package m.lib.internal; public class Secret { public static String s() { return \"s\"; } }";
    private static final String API =
            "package m.lib.api; public class Api { public static String hi() { return \"hi\"; } }";

    @TempDir
    Path dir;

    private ModuleWorkspace lib(String moduleInfo) {
        return new ModuleWorkspace(dir)
                .write("m.lib/module-info.java", moduleInfo)
                .write("m.lib/m/lib/api/Api.java", API)
                .write("m.lib/m/lib/internal/Secret.java", SECRET);
    }

    private static String app(String call) {
        return "package m.app; public class Main { public static String run() { return " + call + "; } }";
    }

    @Test
    @DisplayName("M07 §7 · a type in a non-exported package is not accessible from another module")
    void nonExportedPackage_isNotAccessible_atCompileTime() {
        var compilation = lib("module m.lib { exports m.lib.api; }")
                .write("m.app/module-info.java", "module m.app { requires m.lib; exports m.app; }")
                .write("m.app/m/app/Main.java", app("m.lib.internal.Secret.s()"))
                .compileAll("out");

        assertThat(compilation.errorCodes()).containsExactly("compiler.err.package.not.visible");
    }

    @Test
    @DisplayName("M07 §7 · the JVM checks exports again at run time: IllegalAccessError after separate compilation")
    void nonExportedPackage_failsAtRunTime_withIllegalAccessError() {
        var workspace = lib("module m.lib { exports m.lib.api; exports m.lib.internal; }")
                .write("m.app/module-info.java", "module m.app { requires m.lib; exports m.app; }")
                .write("m.app/m/app/Main.java", app("m.lib.internal.Secret.s()"));
        var compiledAgainstExport = workspace.compileAll("v1");
        workspace.write("m.lib/module-info.java", "module m.lib { exports m.lib.api; }");
        var libWithoutExport = workspace.compileModule("v2", "m.lib");

        ModuleLayer layer =
                workspace.layer(List.of(libWithoutExport.output(), compiledAgainstExport.output()), "m.app");

        assertThatThrownBy(() -> ModuleWorkspace.call(layer, "m.app", "m.app.Main", "run"))
                .isInstanceOf(IllegalAccessError.class)
                .hasMessageContaining("because module m.lib does not export m.lib.internal to module m.app");
    }

    @Test
    @DisplayName("M07 §7 · reflection on a public method of a non-exported package throws IllegalAccessException")
    void nonExportedPackage_reflection_throwsIllegalAccessException() throws Throwable {
        var compilation = lib("module m.lib { exports m.lib.api; }").compileAll("out");
        ModuleLayer layer = new ModuleWorkspace(dir).layer(List.of(compilation.output()), "m.lib");

        assertThatThrownBy(() -> ModuleWorkspace.call(layer, "m.lib", "m.lib.internal.Secret", "s"))
                .isInstanceOf(IllegalAccessException.class)
                .hasMessageContaining("module m.lib does not export m.lib.internal to unnamed module");
        assertThat(ModuleWorkspace.call(layer, "m.lib", "m.lib.api.Api", "hi")).isEqualTo("hi");
    }

    @Test
    @DisplayName("M07 §7 · a module that does not require another cannot use its exported types")
    void withoutRequires_exportedTypeIsNotReadable() {
        var compilation = lib("module m.lib { exports m.lib.api; }")
                .write("m.app/module-info.java", "module m.app { exports m.app; }")
                .write("m.app/m/app/Main.java", app("m.lib.api.Api.hi()"))
                .compileAll("out");

        assertThat(compilation.errorCodes()).containsExactly("compiler.err.package.not.visible");
    }

    @Test
    @DisplayName("M07 §7 · requires transitive lets a consumer use the transitive module's types")
    void requiresTransitive_isPassedOnToReaders() {
        var workspace = lib("module m.lib { exports m.lib.api; }")
                .write("m.mid/module-info.java", "module m.mid { requires transitive m.lib; }")
                .write("m.app/module-info.java", "module m.app { requires m.mid; exports m.app; }")
                .write("m.app/m/app/Main.java", app("m.lib.api.Api.hi()"));
        var transitive = workspace.compileAll("transitive");
        ModuleLayer layer = workspace.layer(List.of(transitive.output()), "m.app");

        workspace.write("m.mid/module-info.java", "module m.mid { requires m.lib; }");
        var plain = workspace.compileAll("plain");

        assertThat(transitive.success()).isTrue();
        assertThat(callQuietly(layer)).isEqualTo("hi");
        assertThat(plain.errorCodes()).containsExactly("compiler.err.package.not.visible");
    }

    @Test
    @DisplayName("M07 §7 · a qualified export (exports … to) opens the package to the named modules only")
    void qualifiedExport_onlyForNamedFriend() {
        var workspace = lib("module m.lib { exports m.lib.internal to m.friend; }")
                .write("m.friend/module-info.java", "module m.friend { requires m.lib; }")
                .write(
                        "m.friend/m/friend/Use.java",
                        "package m.friend; class Use { String s = m.lib.internal.Secret.s(); }")
                .write("m.app/module-info.java", "module m.app { requires m.lib; exports m.app; }")
                .write("m.app/m/app/Main.java", app("m.lib.internal.Secret.s()"));

        var compilation = workspace.compileAll("out");

        assertThat(compilation.errorCodes()).containsExactly("compiler.err.package.not.visible");
        assertThat(compilation.diagnostics().getFirst().getSource().getName()).contains("m.app");
    }

    @Test
    @DisplayName("M07 §7 · requires static is required at compile time and optional at run time")
    void requiresStatic_isOptionalAtRunTime() {
        var workspace = lib("module m.lib { exports m.lib.api; }")
                .write("m.app/module-info.java", "module m.app { requires static m.lib; exports m.app; }")
                .write("m.app/m/app/Main.java", app("m.lib.api.Api.hi()"));
        var compilation = workspace.compileAll("out");

        ModuleLayer withoutLib = workspace.layer(List.of(compilation.output()), "m.app");
        ModuleLayer withLib = workspace.layer(List.of(compilation.output()), "m.app", "m.lib");

        assertThat(withoutLib.findModule("m.lib")).isEmpty();
        assertThatThrownBy(() -> ModuleWorkspace.call(withoutLib, "m.app", "m.app.Main", "run"))
                .isInstanceOf(NoClassDefFoundError.class)
                .hasMessageContaining("m/lib/api/Api");
        assertThat(callQuietly(withLib)).isEqualTo("hi");
    }

    private static Object callQuietly(ModuleLayer layer) {
        try {
            return ModuleWorkspace.call(layer, "m.app", "m.app.Main", "run");
        } catch (Throwable e) {
            throw new AssertionError(e);
        }
    }
}
