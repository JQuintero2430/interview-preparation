package dev.interview.javalanguage.m07.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import dev.interview.javalanguage.m07.support.ModuleWorkspace;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.lang.module.ResolutionException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.ServiceConfigurationError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// The unnamed module, automatic modules, split packages and services (JEP 261; Java 25 API ModuleFinder,
// ModuleLayer, Configuration, ServiceLoader).
class ModuleGraphTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("M07 §7 · a class on the classpath is in the unnamed module")
    void classpathClass_isInUnnamedModule() {
        Module mine = ModuleGraphTest.class.getModule();

        assertThat(mine.isNamed()).isFalse();
        assertThat(mine.getName()).isNull();
        assertThat(String.class.getModule().getName()).isEqualTo("java.base");
        assertThat(mine.canRead(java.sql.Connection.class.getModule())).isTrue();
    }

    @Test
    @DisplayName("M07 §7 · a named module does not read the unnamed module")
    void namedModule_doesNotReadUnnamed() {
        var workspace = new ModuleWorkspace(dir)
                .write("m.lib/module-info.java", "module m.lib { }")
                .write("m.lib/m/lib/A.java", "package m.lib; class A { }");
        var compilation = workspace.compileAll("out");
        Module lib = workspace
                .layer(List.of(compilation.output()), "m.lib")
                .findModule("m.lib")
                .orElseThrow();

        assertThat(lib.canRead(ModuleGraphTest.class.getModule())).isFalse();
        assertThat(lib.canRead(Object.class.getModule())).isTrue();
    }

    @Test
    @DisplayName("M07 §7 · a plain JAR on the module path is an automatic module named after the file")
    void automaticModule_nameFromFileName() {
        Path jar = new ModuleWorkspace(dir)
                .jar("commons-text-1.13.0.jar", Map.of(), Map.of("org/x/text/Util.class", utilClass()));

        ModuleDescriptor descriptor =
                ModuleFinder.of(jar).findAll().iterator().next().descriptor();

        assertThat(descriptor.name()).isEqualTo("commons.text");
        assertThat(descriptor.isAutomatic()).isTrue();
        assertThat(descriptor.packages()).containsExactly("org.x.text");
        assertThat(descriptor.version()).hasValueSatisfying(v -> assertThat(v).hasToString("1.13.0"));
    }

    @Test
    @DisplayName("M07 §7 · Automatic-Module-Name in the manifest wins over the file name")
    void automaticModule_nameFromManifest() {
        Path jar = new ModuleWorkspace(dir)
                .jar(
                        "commons-text-1.13.0.jar",
                        Map.of("Automatic-Module-Name", "org.apache.commons.text"),
                        Map.of("org/x/text/Util.class", utilClass()));

        assertThat(ModuleFinder.of(jar).findAll().iterator().next().descriptor().name())
                .isEqualTo("org.apache.commons.text");
    }

    @Test
    @DisplayName("M07 §7 · an automatic module exports and opens every package and reads every module")
    void automaticModule_exportsEverythingAndReadsEverything() throws Exception {
        var workspace = new ModuleWorkspace(dir);
        Path jar = workspace.jar("util-2.0.jar", Map.of(), Map.of("org/x/text/Util.class", utilClass()));
        ModuleLayer layer = workspace.layer(List.of(jar), "util");
        Module util = layer.findModule("util").orElseThrow();

        assertThat(util.isExported("org.x.text")).isTrue();
        assertThat(util.isOpen("org.x.text")).isTrue();
        assertThat(util.canRead(ModuleGraphTest.class.getModule())).isTrue();
    }

    @Test
    @DisplayName("M07 §7 · two modules with the same package cannot be in one layer")
    void splitPackage_oneLoader_fails() {
        var workspace = splitPackageModules("");
        var compilation = workspace.compileAll("out");

        assertThatThrownBy(() -> workspace.layer(List.of(compilation.output()), "m.a", "m.b"))
                .isInstanceOf(LayerInstantiationException.class)
                .hasMessageContaining("Package shared.util in more than one module");
        assertThat(workspace
                        .layerWithManyLoaders(List.of(compilation.output()), "m.a", "m.b")
                        .modules())
                .hasSize(2);
    }

    @Test
    @DisplayName(
            "M07 §7 · a module that reads two modules exporting the same package fails at compile time and at resolution")
    void splitPackage_exported_failsResolution() {
        var workspace = splitPackageModules(" exports shared.util;")
                .write("m.app/module-info.java", "module m.app { requires m.a; requires m.b; }");
        assertThat(workspace.compileAll("rejected").errorCodes()).contains("compiler.err.package.clash.from.requires");

        // Compile m.app while only m.a exports the package, then swap in an m.b that exports it too.
        workspace.write("m.b/module-info.java", "module m.b { }");
        var accepted = workspace.compileAll("out");
        workspace.write("m.b/module-info.java", "module m.b { exports shared.util; }");
        var exportingB = workspace.compileModule("v2", "m.b");

        assertThatThrownBy(
                        () -> ModuleWorkspace.configuration(List.of(exportingB.output(), accepted.output()), "m.app"))
                .isInstanceOf(ResolutionException.class)
                // The two module names come in either order (observed both ways in the lab).
                .hasMessageMatching(
                        "Modules (m\\.a and m\\.b|m\\.b and m\\.a) export package shared\\.util to module m\\.app");
    }

    @Test
    @DisplayName("M07 §7 · a missing required module fails resolution with FindException")
    void missingRequiredModule_failsWithFindException() {
        var workspace = new ModuleWorkspace(dir)
                .write("m.lib/module-info.java", "module m.lib { }")
                .write("m.app/module-info.java", "module m.app { requires m.lib; }");
        workspace.compileAll("out");
        Path appOnly = dir.resolve("out").resolve("m.app");

        assertThatThrownBy(() -> ModuleWorkspace.configuration(List.of(appOnly), "m.app"))
                .isInstanceOf(java.lang.module.FindException.class)
                .hasMessage("Module m.lib not found, required by m.app");
    }

    @Test
    @DisplayName("M07 §7 · ServiceLoader finds a provider declared with provides … with")
    void serviceLoader_findsProvider() throws Throwable {
        var workspace = services("uses m.spi.Greeter;");
        var compilation = workspace.compileAll("out");

        ModuleLayer bound = workspace.boundLayer(List.of(compilation.output()), "m.host");
        ModuleLayer unbound = workspace.layer(List.of(compilation.output()), "m.host");

        assertThat(ModuleWorkspace.call(bound, "m.host", "m.host.Host", "greetings"))
                .isEqualTo(List.of("hello"));
        assertThat(ModuleWorkspace.call(unbound, "m.host", "m.host.Host", "greetings"))
                .isEqualTo(List.of());
        assertThat(bound.findModule("m.en").orElseThrow().getDescriptor().exports())
                .isEmpty();
    }

    @Test
    @DisplayName(
            "M07 §7 · ServiceLoader.load(Class) searches from the context class loader, which cannot see a child layer")
    void serviceLoader_contextLoader_missesChildLayer() throws Throwable {
        var workspace = services("uses m.spi.Greeter;");
        var compilation = workspace.compileAll("out");
        ModuleLayer bound = workspace.boundLayer(List.of(compilation.output()), "m.host");

        assertThat(Thread.currentThread().getContextClassLoader()).isSameAs(ClassLoader.getSystemClassLoader());
        assertThat(ModuleWorkspace.call(bound, "m.host", "m.host.Host", "greetingsViaContextLoader"))
                .isEqualTo(List.of());
    }

    @Test
    @DisplayName("M07 §7 · a module that calls ServiceLoader without uses gets ServiceConfigurationError")
    void serviceLoader_withoutUses_fails() {
        var workspace = services("");
        var compilation = workspace.compileAll("out");
        ModuleLayer bound = workspace.boundLayer(List.of(compilation.output()), "m.host", "m.en");

        assertThatThrownBy(() -> ModuleWorkspace.call(bound, "m.host", "m.host.Host", "greetings"))
                .isInstanceOf(ServiceConfigurationError.class)
                .hasMessageContaining("does not declare `uses`");
    }

    private ModuleWorkspace splitPackageModules(String exports) {
        return new ModuleWorkspace(dir)
                .write("m.a/module-info.java", "module m.a {" + exports + " }")
                .write("m.a/shared/util/A.java", "package shared.util; public class A { }")
                .write("m.b/module-info.java", "module m.b {" + exports + " }")
                .write("m.b/shared/util/B.java", "package shared.util; public class B { }");
    }

    private ModuleWorkspace services(String uses) {
        return new ModuleWorkspace(dir)
                .write("m.spi/module-info.java", "module m.spi { exports m.spi; }")
                .write("m.spi/m/spi/Greeter.java", "package m.spi; public interface Greeter { String greet(); }")
                .write(
                        "m.en/module-info.java",
                        "module m.en { requires m.spi; provides m.spi.Greeter with m.en.English; }")
                .write(
                        "m.en/m/en/English.java",
                        "package m.en; public class English implements m.spi.Greeter { public String greet() { return \"hello\"; } }")
                .write("m.host/module-info.java", "module m.host { requires m.spi; exports m.host; " + uses + " }")
                .write("m.host/m/host/Host.java", """
                        package m.host;
                        import java.util.List;
                        import java.util.ServiceLoader;
                        import m.spi.Greeter;
                        public class Host {
                            public static List<String> greetings() {
                                ModuleLayer layer = Host.class.getModule().getLayer();
                                return ServiceLoader.load(layer, Greeter.class).stream().map(p -> p.get().greet()).sorted().toList();
                            }
                            public static List<String> greetingsViaContextLoader() {
                                return ServiceLoader.load(Greeter.class).stream().map(p -> p.get().greet()).toList();
                            }
                        }
                        """);
    }

    private static byte[] utilClass() {
        return InMemoryCompiler.compile(Map.of("Util", "package org.x.text; public class Util { }"))
                .classes()
                .get("org.x.text.Util");
    }
}
