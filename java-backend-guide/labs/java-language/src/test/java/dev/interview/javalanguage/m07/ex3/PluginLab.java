package dev.interview.javalanguage.m07.ex3;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.javalanguage.m07.support.ModuleWorkspace;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

// Builds Exercise 07.3 on disk under a test's @TempDir. The host modules app.model, app.api and app.host are the
// solution's own sources from src/main (packages model, api, host) plus the module-info files in
// src/test/resources/m07/ex3/host; plugins and helper versions come from src/test/resources/m07/ex3. Each plugin
// is compiled into its own directory, next to the helper version it bundles. Calls into the host go through
// reflection, because the host's classes in the layer are not the ones on the test's class path.
final class PluginLab {

    static final String HOST_PACKAGE = "dev.interview.javalanguage.m07.ex3.host";
    private static final Path MAIN = Path.of("src/main/java/dev/interview/javalanguage/m07/ex3");
    private static final String PACKAGE_DIR = "dev/interview/javalanguage/m07/ex3/";

    private final Path root;
    private final ModuleWorkspace hostSources;
    private final Path hostOutput;
    private final ModuleLayer hostLayer;

    PluginLab(Path root) {
        this(root, hostWorkspace(root));
    }

    // For variants: the caller may edit the host's sources before the lab compiles them.
    PluginLab(Path root, ModuleWorkspace hostSources) {
        this.root = root;
        this.hostSources = hostSources;
        ModuleWorkspace.Compilation compilation = hostSources.compileAll("host-out");
        assertThat(compilation.success()).as(compilation.messages()).isTrue();
        this.hostOutput = compilation.output();
        this.hostLayer = hostSources.layer(List.of(hostOutput), "app.host");
    }

    static ModuleWorkspace hostWorkspace(Path root) {
        ModuleWorkspace workspace = new ModuleWorkspace(root.resolve("host")).copyResources("m07/ex3/host");
        copyMainPackage(workspace, "app.model", "model");
        copyMainPackage(workspace, "app.api", "api");
        copyMainPackage(workspace, "app.host", "host");
        return workspace;
    }

    ModuleWorkspace hostSources() {
        return hostSources;
    }

    Path hostOutput() {
        return hostOutput;
    }

    ModuleLayer hostLayer() {
        return hostLayer;
    }

    // Compiles the helper version (if any) and then the plugin into plugins/<name>, and returns that directory.
    Path plugin(String name, String helperVersion) {
        Path directory = root.resolve("plugins").resolve(name);
        if (helperVersion != null) {
            compileInto(directory, "m07/ex3/helpers/text.format-" + helperVersion, "--module-version", helperVersion);
        }
        compileInto(directory, "m07/ex3/plugins/" + name, "-p", hostOutput + File.pathSeparator + directory);
        return directory;
    }

    // A plugin source tree, copied but not yet compiled, for tests that change it first.
    ModuleWorkspace pluginSources(String name) {
        return new ModuleWorkspace(root.resolve("src-" + name)).copyResources("m07/ex3/plugins/" + name);
    }

    Object newOrder(String id, long amountCents) throws ReflectiveOperationException {
        Class<?> order = hostLayer.findLoader("app.model").loadClass("dev.interview.javalanguage.m07.ex3.model.Order");
        return order.getConstructor(String.class, long.class).newInstance(id, amountCents);
    }

    // OrderChecks.load(directories), run inside app.host.
    Object loadChecks(Path... directories) throws Throwable {
        Class<?> checks = hostLayer.findLoader("app.host").loadClass(HOST_PACKAGE + ".OrderChecks");
        return invokeStatic(checks, "load", List.of(directories));
    }

    // Calls the public method of that name (and argument count) on the target, and rethrows what it threw.
    static Object invoke(Object target, String name, Object... args) throws Throwable {
        Method method = Arrays.stream(target.getClass().getMethods())
                .filter(m -> m.getName().equals(name) && m.getParameterCount() == args.length)
                .findFirst()
                .orElseThrow();
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Object invokeStatic(Class<?> type, String name, Object arg) throws Throwable {
        try {
            return type.getMethod(name, List.class).invoke(null, arg);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private void compileInto(Path directory, String resources, String... options) {
        ModuleWorkspace workspace = new ModuleWorkspace(root.resolve(
                        "src-" + directory.getFileName() + "-" + resources.substring(resources.lastIndexOf('/') + 1)))
                .copyResources(resources);
        ModuleWorkspace.Compilation compilation = workspace.compileAll(directory.toString(), options);
        assertThat(compilation.success()).as(compilation.messages()).isTrue();
    }

    private static void copyMainPackage(ModuleWorkspace workspace, String module, String packageName) {
        try (Stream<Path> files = Files.list(MAIN.resolve(packageName))) {
            files.forEach(file ->
                    workspace.write(module + "/" + PACKAGE_DIR + packageName + "/" + file.getFileName(), read(file)));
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
