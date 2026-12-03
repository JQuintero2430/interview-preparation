package dev.interview.jvm.m08.s05;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.module.Configuration;
import java.lang.module.ModuleFinder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// A ModuleLayer maps each module of a configuration to a class loader: one loader for all, or one per module.
class ModuleLayerLoadersTest {

    @TempDir
    static Path dir;

    private static Configuration configuration;

    @BeforeAll
    static void compileTwoModules() throws Exception {
        Path out = dir.resolve("mods");
        compile(out, "acme.api", "module acme.api { exports acme.api; }", "acme/api/Api.java", """
                package acme.api;

                public interface Api {}
                """);
        compile(out, "acme.impl", "module acme.impl { requires acme.api; }", "acme/impl/Impl.java", """
                package acme.impl;

                public class Impl implements acme.api.Api {}
                """);
        ModuleLayer boot = ModuleLayer.boot();
        configuration = boot.configuration().resolve(ModuleFinder.of(out), ModuleFinder.of(), Set.of("acme.impl"));
    }

    @Test
    @DisplayName("M08 §5 · defineModulesWithOneLoader puts every module of the layer in one loader")
    void oneLoader_forAllModules() {
        ModuleLayer layer = ModuleLayer.boot().defineModulesWithOneLoader(configuration, appLoader());

        assertThat(layer.findLoader("acme.api")).isSameAs(layer.findLoader("acme.impl"));
        assertThat(layer.findLoader("acme.api").getParent()).isSameAs(appLoader());
    }

    @Test
    @DisplayName("M08 §5 · defineModulesWithManyLoaders gives each module its own loader")
    void manyLoaders_onePerModule() throws ClassNotFoundException {
        ModuleLayer layer = ModuleLayer.boot().defineModulesWithManyLoaders(configuration, appLoader());
        ClassLoader implLoader = layer.findLoader("acme.impl");

        assertThat(implLoader).isNotSameAs(layer.findLoader("acme.api"));
        assertThat(implLoader.loadClass("acme.api.Api").getClassLoader()).isSameAs(layer.findLoader("acme.api"));
    }

    @Test
    @DisplayName("M08 §5 · two layers from one configuration define two copies of each class")
    void twoLayers_twoCopies() throws ClassNotFoundException {
        ModuleLayer first = ModuleLayer.boot().defineModulesWithOneLoader(configuration, appLoader());
        ModuleLayer second = ModuleLayer.boot().defineModulesWithOneLoader(configuration, appLoader());

        Class<?> firstImpl = first.findLoader("acme.impl").loadClass("acme.impl.Impl");
        Class<?> secondImpl = second.findLoader("acme.impl").loadClass("acme.impl.Impl");

        assertThat(firstImpl).isNotSameAs(secondImpl);
        assertThat(firstImpl.getModule().getName()).isEqualTo("acme.impl");
    }

    private static void compile(Path out, String module, String descriptor, String file, String source)
            throws Exception {
        Path src = dir.resolve("src").resolve(module);
        Files.createDirectories(src.resolve(file).getParent());
        Files.writeString(src.resolve("module-info.java"), descriptor);
        Files.writeString(src.resolve(file), source);
        int exit = ToolProvider.getSystemJavaCompiler()
                .run(
                        null,
                        null,
                        null,
                        "-p",
                        out.toString(),
                        "-d",
                        out.resolve(module).toString(),
                        src.resolve("module-info.java").toString(),
                        src.resolve(file).toString());
        assertThat(exit).isZero();
    }

    private static ClassLoader appLoader() {
        return ModuleLayerLoadersTest.class.getClassLoader();
    }
}
