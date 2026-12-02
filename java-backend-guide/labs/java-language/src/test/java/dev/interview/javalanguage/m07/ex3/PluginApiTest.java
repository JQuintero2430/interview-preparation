package dev.interview.javalanguage.m07.ex3;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.javalanguage.m07.support.ModuleWorkspace;
import java.io.File;
import java.lang.module.ModuleDescriptor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Criterion (5): app.api requires app.model transitively, so plugins use Order and Verdict without naming app.model.
class PluginApiTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("Ex07.3 · (5) the plugins require app.api only and still read app.model")
    void pluginsReadModelThroughApi() throws Throwable {
        PluginLab lab = new PluginLab(dir);
        Object checks = lab.loadChecks(lab.plugin("blocklist", "1.0"), lab.plugin("limit", "2.0"));
        Module model = lab.hostLayer().findModule("app.model").orElseThrow();

        for (Object plugin : (List<?>) PluginLab.invoke(checks, "plugins")) {
            Module module = PluginLab.invoke(plugin, "instance").getClass().getModule();
            assertThat(module.getDescriptor().requires())
                    .extracting(ModuleDescriptor.Requires::name)
                    .containsExactlyInAnyOrder("app.api", "text.format", "java.base");
            assertThat(module.canRead(model)).isTrue();
        }
    }

    @Test
    @DisplayName("Ex07.3 · (5) with a plain requires in app.api, neither plugin compiles against Order")
    void withoutTransitive_pluginsDoNotCompile() throws Exception {
        PluginLab lab = new PluginLab(dir);
        Path helpers = lab.plugin("blocklist", "1.0");
        ModuleWorkspace api = PluginLab.hostWorkspace(dir.resolve("plain"));
        String info = "app.api/module-info.java";
        api.write(info, Files.readString(api.sourceRoot().resolve(info)).replace("requires transitive", "requires"));
        var apiOnly = api.compileModule("api-out", "app.api");
        assertThat(apiOnly.success()).as(apiOnly.messages()).isTrue();
        String modulePath = apiOnly.output() + File.pathSeparator + helpers;

        var limit = new ModuleWorkspace(dir.resolve("limit-plain"))
                .copyResources("m07/ex3/plugins/limit")
                .compileAll("out", "-p", modulePath);
        var blocklist = new ModuleWorkspace(dir.resolve("blocklist-plain"))
                .copyResources("m07/ex3/plugins/blocklist")
                .compileAll("out", "-p", modulePath);

        assertThat(limit.success()).isFalse();
        assertThat(limit.errorCodes())
                .contains("compiler.err.cant.resolve.location")
                .allMatch(code -> code.equals("compiler.err.cant.resolve.location"));
        assertThat(blocklist.success()).isFalse();
        assertThat(blocklist.errorCodes()).contains("compiler.err.package.not.visible");
    }
}
