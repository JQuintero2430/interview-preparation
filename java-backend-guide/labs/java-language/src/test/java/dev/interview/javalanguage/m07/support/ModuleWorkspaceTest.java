package dev.interview.javalanguage.m07.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.module.ModuleFinder;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModuleWorkspaceTest {

    @TempDir
    Path dir;

    private ModuleWorkspace workspace() {
        return new ModuleWorkspace(dir)
                .write("w.lib/module-info.java", "module w.lib { exports w.lib; }")
                .write(
                        "w.lib/w/lib/Lib.java",
                        "package w.lib; public class Lib { public static String hi() { return \"hi\"; } }");
    }

    @Test
    @DisplayName("M07 support · compiles a module source tree and loads it in a new layer")
    void compilesAndLoads() throws Throwable {
        var compilation = workspace().compileAll("out");
        ModuleLayer layer = workspace().layer(List.of(compilation.output()), "w.lib");

        assertThat(compilation.success()).isTrue();
        assertThat(ModuleWorkspace.call(layer, "w.lib", "w.lib.Lib", "hi")).isEqualTo("hi");
        assertThat(layer.findModule("w.lib")).isPresent();
    }

    @Test
    @DisplayName("M07 support · the new layer's parent is the boot layer, which stays unchanged")
    void bootLayerUnchanged() {
        int bootModules = ModuleLayer.boot().modules().size();
        var compilation = workspace().compileAll("out");
        ModuleLayer layer = workspace().layer(List.of(compilation.output()), "w.lib");

        assertThat(layer.parents()).containsExactly(ModuleLayer.boot());
        assertThat(ModuleLayer.boot().findModule("w.lib")).isEmpty();
        assertThat(ModuleLayer.boot().modules()).hasSize(bootModules);
    }

    @Test
    @DisplayName("M07 support · compile errors are reported as diagnostic keys")
    void reportsDiagnosticKeys() {
        var compilation = workspace()
                .write("w.lib/w/lib/Broken.java", "package w.lib; class Broken { Missing m; }")
                .compileAll("out");

        assertThat(compilation.success()).isFalse();
        assertThat(compilation.errorCodes()).containsExactly("compiler.err.cant.resolve.location");
    }

    @Test
    @DisplayName("M07 support · compileModule compiles one module and copyResources copies a source tree")
    void compileModuleAndCopyResources() {
        var workspace = new ModuleWorkspace(dir).copyResources("m07/s07/shop");
        var money = workspace.compileModule("out", "shop.money");

        assertThat(money.success()).isTrue();
        assertThat(money.output().resolve("shop.money/module-info.class")).exists();
        assertThat(money.output().resolve("shop.app")).doesNotExist();
    }

    @Test
    @DisplayName("M07 support · jar writes a manifest attribute that ModuleFinder reads")
    void jarWithManifest() {
        Path jar = new ModuleWorkspace(dir)
                .jar("plain.jar", Map.of("Automatic-Module-Name", "w.named"), Map.of("w/x/A.class", new byte[0]));

        assertThat(ModuleFinder.of(jar).findAll())
                .singleElement()
                .satisfies(ref -> assertThat(ref.descriptor().name()).isEqualTo("w.named"));
    }
}
