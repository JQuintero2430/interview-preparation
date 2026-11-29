package dev.interview.javalanguage.m07.support;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.module.Configuration;
import java.lang.module.ModuleFinder;
import java.lang.reflect.InvocationTargetException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

// Module sources on disk under a test's @TempDir: src/<module>/... is compiled with --module-source-path into
// <root>/<output>/<module>, and the result is loaded in a new ModuleLayer whose parent is the boot layer.
// The boot layer itself is never changed.
public final class ModuleWorkspace {

    private final Path root;

    public ModuleWorkspace(Path root) {
        this.root = root;
    }

    public record Compilation(boolean success, List<Diagnostic<? extends JavaFileObject>> diagnostics, Path output) {

        public List<String> errorCodes() {
            return diagnostics.stream()
                    .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                    .map(Diagnostic::getCode)
                    .toList();
        }

        public String messages() {
            return String.join(
                    "\n", diagnostics.stream().map(d -> d.getMessage(null)).toList());
        }
    }

    public Path sourceRoot() {
        return root.resolve("src");
    }

    // relativePath is "<module>/<path inside the module>", for example "m.lib/module-info.java".
    public ModuleWorkspace write(String relativePath, String text) {
        Path file = sourceRoot().resolve(relativePath);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return this;
    }

    // Copies a source tree from the test classpath (for example "m07/s07/shop") into src/.
    public ModuleWorkspace copyResources(String resourceDir) {
        Path from = resourcePath(resourceDir);
        try (Stream<Path> files = Files.walk(from)) {
            files.filter(Files::isRegularFile)
                    .forEach(file -> write(from.relativize(file).toString(), read(file)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return this;
    }

    // Compiles every module under src/ into <root>/<output>.
    public Compilation compileAll(String output, String... options) {
        return compile(output, sourceRoot(), List.of(options));
    }

    // Compiles one module (javac reads the others from --module-source-path when it needs them).
    public Compilation compileModule(String output, String module, String... options) {
        return compile(output, sourceRoot().resolve(module), List.of(options));
    }

    // Resolves the roots against the module directories (the first directory that has a module wins)
    // and defines every resolved module to one new class loader.
    public ModuleLayer layer(List<Path> moduleDirectories, String... roots) {
        ModuleLayer boot = ModuleLayer.boot();
        return boot.defineModulesWithOneLoader(
                configuration(moduleDirectories, roots), ClassLoader.getSystemClassLoader());
    }

    // Same as layer, but each module gets its own class loader.
    public ModuleLayer layerWithManyLoaders(List<Path> moduleDirectories, String... roots) {
        ModuleLayer boot = ModuleLayer.boot();
        return boot.defineModulesWithManyLoaders(
                configuration(moduleDirectories, roots), ClassLoader.getSystemClassLoader());
    }

    // Like layer, but resolveAndBind also resolves every observable module that provides a service
    // some resolved module uses (service binding); plain resolve does not.
    public ModuleLayer boundLayer(List<Path> moduleDirectories, String... roots) {
        ModuleFinder finder = ModuleFinder.of(moduleDirectories.toArray(Path[]::new));
        ModuleLayer boot = ModuleLayer.boot();
        Configuration bound = boot.configuration().resolveAndBind(finder, ModuleFinder.of(), Set.of(roots));
        return boot.defineModulesWithOneLoader(bound, ClassLoader.getSystemClassLoader());
    }

    public static Configuration configuration(List<Path> moduleDirectories, String... roots) {
        ModuleFinder finder = ModuleFinder.of(moduleDirectories.toArray(Path[]::new));
        return ModuleLayer.boot().configuration().resolve(finder, ModuleFinder.of(), Set.of(roots));
    }

    // Calls a public static no-argument method and rethrows what the method itself threw.
    public static Object call(ModuleLayer layer, String module, String className, String method) throws Throwable {
        try {
            Class<?> type = layer.findLoader(module).loadClass(className);
            return type.getMethod(method).invoke(null);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    // A plain JAR (no module-info) with the given manifest attributes and entries (path → bytes).
    public Path jar(String fileName, Map<String, String> manifestAttributes, Map<String, byte[]> entries) {
        Path jar = root.resolve("jars").resolve(fileName);
        try {
            Files.createDirectories(jar.getParent());
            try (OutputStream file = Files.newOutputStream(jar);
                    JarOutputStream out = new JarOutputStream(file, manifest(manifestAttributes))) {
                for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                    out.putNextEntry(new JarEntry(entry.getKey()));
                    out.write(entry.getValue());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return jar;
    }

    private Compilation compile(String output, Path sources, List<String> options) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        Path out = root.resolve(output);
        List<String> arguments =
                new ArrayList<>(List.of("--module-source-path", sourceRoot().toString()));
        arguments.addAll(List.of("-d", out.toString()));
        arguments.addAll(options);
        try (StandardJavaFileManager files =
                compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            var units = files.getJavaFileObjectsFromPaths(javaFiles(sources));
            boolean success = compiler.getTask(null, files, diagnostics, arguments, null, units)
                    .call();
            return new Compilation(success, List.copyOf(diagnostics.getDiagnostics()), out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Path> javaFiles(Path directory) throws IOException {
        try (Stream<Path> files = Files.walk(directory)) {
            return files.filter(file -> file.toString().endsWith(".java"))
                    .sorted()
                    .toList();
        }
    }

    private static Manifest manifest(Map<String, String> attributes) {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attributes.forEach((name, value) -> manifest.getMainAttributes().putValue(name, value));
        return manifest;
    }

    private static Path resourcePath(String resourceDir) {
        try {
            return Path.of(ModuleWorkspace.class
                    .getClassLoader()
                    .getResource(resourceDir)
                    .toURI());
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(resourceDir, e);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
