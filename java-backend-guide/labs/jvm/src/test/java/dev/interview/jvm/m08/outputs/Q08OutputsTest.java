package dev.interview.jvm.m08.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.jvm.m08.s05.Greeter;
import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.InMemoryCompiler;
import dev.interview.jvm.support.PrintedFlags;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.Serializable;
import java.io.StringWriter;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Constructor;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.spi.ToolProvider;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Question-bank claims of M08 (QB-M08-01 onwards). Most checks run in a child JVM, because they depend on options
// fixed when a JVM starts (an agent, header layout, heap size, native memory tracking), on JIT warm-up, or on classes
// being initialized for the first time. Checks that define classes in a fresh loader, or use only an enum, run here.
class Q08OutputsTest {

    // JIT effects are not deterministic (STYLE-GUIDE §7.5): an allocated Point is 32 bytes, so "allocated" means at
    // least 28 bytes per iteration and "removed" less than 16, as in M08 §3's EscapeAnalysisTest.
    private static final double ALLOCATED = 28;
    private static final double REMOVED = 16;

    private static final String NO_OP_MAIN = PrintedFlags.NoOpMain.class.getName();

    @TempDir
    Path directory;

    @Test
    @DisplayName(
            "Q08.06 · new Object() 16, Long 24, int[3] 32, TwoInts 24 by default; 8, 16, 24, 16 with compact headers")
    void q08_06() throws Exception {
        Path agent = agentJar(Q08_06.class);

        assertThat(sizes(agent, List.of()))
                .containsExactly("new Object(): 16", "Long: 24", "int[3]: 32", "TwoInts: 24");
        assertThat(sizes(agent, List.of("-XX:+UseCompactObjectHeaders")))
                .containsExactly("new Object(): 8", "Long: 16", "int[3]: 24", "TwoInts: 16");
    }

    @Test
    @DisplayName("Q08.04 · Native Memory Tracking's summary lists the JVM's native areas next to the Java heap")
    void q08_04_nativeMemoryTrackingCategories() throws Exception {
        ChildJvm.Result result = ChildJvm.run(
                NO_OP_MAIN,
                List.of(
                        "-XX:NativeMemoryTracking=summary",
                        "-XX:+UnlockDiagnosticVMOptions",
                        "-XX:+PrintNMTStatistics"),
                List.of());

        assertThat(result.exitCode()).isZero();
        List<String> categories = result.lines().stream()
                .filter(line -> line.matches("^-\\s+.+\\(reserved=.*"))
                .map(line -> line.replaceFirst("^-\\s+", "").replaceFirst("\\s*\\(reserved=.*", ""))
                .toList();
        assertThat(categories)
                .contains("Java Heap", "Class", "Metaspace", "Thread", "Code", "GC", "Compiler", "Symbol", "Internal");
    }

    @Test
    @DisplayName("Q08.05 · JDK 25 does not recognize -XX:+UseBiasedLocking and refuses to start")
    void q08_05_biasedLockingIsGone() throws Exception {
        ChildJvm.Result result = ChildJvm.run(NO_OP_MAIN, List.of("-XX:+UseBiasedLocking"), List.of());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines()).contains("Unrecognized VM option 'UseBiasedLocking'");
    }

    @Test
    @DisplayName("Q08.07 · compressed oops mode by heap size: 32-bit at 1g, zero based at 8g, non-zero base at 31g,"
            + " none at 32g")
    void q08_07_compressedOopsModeFollowsHeapSize() throws Exception {
        assertThat(coopsMode("1g")).hasValueSatisfying(mode -> assertThat(mode).startsWith("32-bit"));
        assertThat(coopsMode("8g")).hasValueSatisfying(mode -> assertThat(mode).startsWith("Zero based"));
        assertThat(coopsMode("31g")).hasValueSatisfying(mode -> assertThat(mode).startsWith("Non-zero"));
        assertThat(coopsMode("32g")).isEmpty();
    }

    @Test
    @DisplayName("Q08.08 · TLAB defaults: UseTLAB and ResizeTLAB on, TLABSize 0 (ergonomic), MinTLABSize 2048,"
            + " TLABRefillWasteFraction 64, TLABWasteTargetPercent 1")
    void q08_08_tlabSizingDefaults() throws Exception {
        Map<String, PrintedFlags.Flag> flags = PrintedFlags.of(List.of());

        assertThat(flags.get("UseTLAB").value()).isEqualTo("true");
        assertThat(flags.get("ResizeTLAB").value()).isEqualTo("true");
        assertThat(flags.get("TLABSize").value()).isEqualTo("0");
        assertThat(flags.get("MinTLABSize").value()).isEqualTo("2048");
        assertThat(flags.get("TLABRefillWasteFraction").value()).isEqualTo("64");
        assertThat(flags.get("TLABWasteTargetPercent").value()).isEqualTo("1");
    }

    @Test
    @DisplayName("Q08.08 · JFR has events for allocations in a new TLAB, outside any TLAB, and a throttled sample")
    void q08_08_allocationEvents() {
        List<String> events = jdk.jfr.FlightRecorder.getFlightRecorder().getEventTypes().stream()
                .map(jdk.jfr.EventType::getName)
                .toList();

        assertThat(events)
                .contains(
                        "jdk.ObjectAllocationInNewTLAB",
                        "jdk.ObjectAllocationOutsideTLAB",
                        "jdk.ObjectAllocationSample");
    }

    @Test
    @DisplayName("Q08.09 · a Point published on 1 iteration in 1,024 is allocated on every iteration; published on a"
            + " branch never taken, it is removed")
    void q08_09_escapeOnAnyCompiledPathKeepsTheAllocation() throws Exception {
        assertThat(bytesPerIteration("rare")).isGreaterThanOrEqualTo(ALLOCATED);
        assertThat(bytesPerIteration("never")).isLessThan(REMOVED);
    }

    @Test
    @DisplayName("Q08.10 · loading errors: ClassFormatError for bytes that are not a class file,"
            + " UnsupportedClassVersionError for version 70, NoClassDefFoundError for a wrong name,"
            + " LinkageError for a duplicate definition")
    void q08_10_loadingPhaseErrors() {
        DefiningLoader loader = new DefiningLoader();
        byte[] valid = emptyClass("Gen", ClassFile.JAVA_25_VERSION);

        assertThatThrownBy(() -> loader.define("Junk", new byte[] {1, 2, 3, 4}))
                .isExactlyInstanceOf(ClassFormatError.class);
        assertThatThrownBy(() -> loader.define("Future", emptyClass("Future", ClassFile.JAVA_25_VERSION + 1)))
                .isExactlyInstanceOf(UnsupportedClassVersionError.class)
                .isInstanceOf(ClassFormatError.class)
                .hasMessageContaining("class file version 70.0")
                .hasMessageContaining("up to 69.0");
        assertThatThrownBy(() -> loader.define("Other", valid))
                .isExactlyInstanceOf(NoClassDefFoundError.class)
                .hasMessageContaining("wrong name");
        assertThat(loader.define("Gen", valid).getName()).isEqualTo("Gen");
        assertThatThrownBy(() -> loader.define("Gen", valid))
                .isExactlyInstanceOf(LinkageError.class)
                .hasMessageContaining("duplicate class definition");
    }

    @Test
    @DisplayName("Q08.10 · loadClass of a missing class throws the checked ClassNotFoundException")
    void q08_10_missingClassByName() {
        assertThatThrownBy(() -> new DefiningLoader().loadClass("com.acme.Missing"))
                .isExactlyInstanceOf(ClassNotFoundException.class);
    }

    @Test
    @DisplayName("Q08.13 · a superclass initializer that creates its subclass deadlocks with a thread that uses the"
            + " subclass first; each thread waits on the other class's initialization monitor, both RUNNABLE")
    void q08_13_superclassCreatingSubclassDeadlocks() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q08_13.class.getName(), List.of(), List.of());

        assertThat(result.exitCode()).as("child output: %s", result.lines()).isZero();
        assertThat(result.lines())
                .contains("init-shape alive=true state=RUNNABLE", "init-empty-shape alive=true state=RUNNABLE")
                .anySatisfy(line -> assertThat(line).contains("Q08_13$Shape.<clinit>"))
                .anySatisfy(line -> assertThat(line)
                        .endsWith("waiting on the Class initialization monitor for " + emptyShapeName()))
                .anySatisfy(line -> assertThat(line)
                        .endsWith("waiting on the Class initialization monitor for " + Q08_13.class.getName()
                                + "$Shape"));
    }

    private static String emptyShapeName() {
        return Q08_13.class.getName() + "$EmptyShape";
    }

    @Test
    @DisplayName("Q08.11 · constant, array, class literal and forName(false) do not initialize Config; the inherited"
            + " field does, SubConfig never")
    void q08_11() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q08_11.class.getName(), List.of(), List.of());

        assertThat(result.exitCode()).as("output: %s", result.lines()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "1 constant: 50",
                        "2 array: 3",
                        "3 class literal: Config",
                        "4 forName(false): Config",
                        "Config initialized",
                        "5 inherited field: 0",
                        "6 static method: 50");
    }

    @Test
    @DisplayName("Q08.12 · the holder idiom: Settings initializes without creating the instance; 32 racing threads"
            + " get one instance, constructed once")
    void q08_12_holderIdiom() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q08_12.class.getName(), List.of(), List.of());

        assertThat(result.exitCode()).as("output: %s", result.lines()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "Settings initialized",
                        "name: settings",
                        "Settings instance created",
                        "threads: 32",
                        "distinct instances: 1",
                        "constructor calls: 1");
    }

    @Test
    @DisplayName("Q08.12 · an enum singleton cannot be created reflectively and survives serialization as the same"
            + " object; a Serializable class singleton without readResolve does not")
    void q08_12_enumSingleton() throws Exception {
        Constructor<?> constructor = Registry.class.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        assertThatThrownBy(() -> constructor.newInstance("INSTANCE", 0))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("Cannot reflectively create enum objects");

        assertThat(roundTrip(Registry.INSTANCE)).isSameAs(Registry.INSTANCE);
        assertThat(roundTrip(PlainSingleton.INSTANCE)).isNotSameAs(PlainSingleton.INSTANCE);
    }

    enum Registry {
        INSTANCE
    }

    static final class PlainSingleton implements Serializable {
        static final PlainSingleton INSTANCE = new PlainSingleton();

        private PlainSingleton() {}
    }

    private static Object roundTrip(Object value) throws IOException, ClassNotFoundException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(value);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return in.readObject();
        }
    }

    // A class with no members, named name, in the given class-file major version.
    private static byte[] emptyClass(String name, int majorVersion) {
        return ClassFile.of()
                .build(
                        ClassDesc.of(name),
                        builder -> builder.withVersion(majorVersion, 0).withSuperclass(ConstantDescs.CD_Object));
    }

    // Exposes defineClass, so a test can hand the JVM any bytes under any name.
    private static final class DefiningLoader extends ClassLoader {
        DefiningLoader() {
            super(null);
        }

        Class<?> define(String name, byte[] bytes) {
            return defineClass(name, bytes, 0, bytes.length);
        }
    }

    private static double bytesPerIteration(String loop) throws IOException, InterruptedException {
        ChildJvm.Result result = ChildJvm.run(Q08_09.class.getName(), List.of(), List.of(loop));
        assertThat(result.exitCode()).as("child output: %s", result.lines()).isZero();
        String line = result.lines().stream()
                .filter(l -> l.startsWith("bytesPerIteration="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no measurement in " + result.lines()));
        return Double.parseDouble(line.substring("bytesPerIteration=".length()));
    }

    // The mode HotSpot logs at start-up, for example "Zero based, Oop shift amount: 3"; empty when compressed oops
    // are off, because nothing is logged then.
    private static Optional<String> coopsMode(String maxHeap) throws IOException, InterruptedException {
        ChildJvm.Result result =
                ChildJvm.run(NO_OP_MAIN, List.of("-Xmx" + maxHeap, "-Xlog:gc+heap+coops=debug"), List.of());
        assertThat(result.exitCode()).isZero();
        String marker = "Compressed Oops mode: ";
        return result.lines().stream()
                .filter(line -> line.contains(marker))
                .map(line -> line.substring(line.indexOf(marker) + marker.length()))
                .findFirst();
    }

    private List<String> sizes(Path agent, List<String> options) throws IOException, InterruptedException {
        List<String> jvmOptions = Stream.concat(options.stream(), Stream.of("-javaagent:" + agent))
                .toList();
        ChildJvm.Result result = ChildJvm.run(Q08_06.class.getName(), jvmOptions, List.of());
        assertThat(result.exitCode()).as("output: %s", result.lines()).isZero();
        return result.lines();
    }

    // A manifest-only agent jar: the agent class itself is found on the child's class path.
    private Path agentJar(Class<?> agentClass) throws IOException {
        Manifest manifest = new Manifest();
        Attributes attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attributes.put(new Attributes.Name("Premain-Class"), agentClass.getName());
        Path jar = directory.resolve("q08-agent.jar");
        try (OutputStream file = Files.newOutputStream(jar);
                JarOutputStream ignored = new JarOutputStream(file, manifest)) {
            // The manifest is the whole jar.
        }
        return jar;
    }

    @Test
    @DisplayName("Q08.15 · without -cp the launcher uses CLASSPATH; -cp replaces CLASSPATH entirely")
    void q08_15_cpOverridesClasspathVariable() throws Exception {
        Path jarA = jar("a.jar", acmeClasses().get("com.acme.a.A"), "com.acme.a.A");
        String classpath = probeLocation() + File.pathSeparator + jarA;

        assertThat(launch(List.of(), Map.of("CLASSPATH", classpath), "com.acme.a.A"))
                .containsExactly("class path: [classes, a.jar]", "com.acme.a.A: found in a.jar");
        assertThat(launch(List.of("-cp", probeLocation().toString()), Map.of("CLASSPATH", classpath), "com.acme.a.A"))
                .containsExactly("class path: [classes]", "com.acme.a.A: not found");
    }

    @Test
    @DisplayName("Q08.15 · dir/* expands to the JARs directly in dir, not to its class files or subdirectories")
    void q08_15_wildcardExpandsToJarsOnly() throws Exception {
        Map<String, byte[]> classes = acmeClasses();
        Path lib = Files.createDirectories(directory.resolve("lib"));
        jar("lib/a.jar", classes.get("com.acme.a.A"), "com.acme.a.A");
        jar("lib/nested/c.jar", classes.get("com.acme.c.C"), "com.acme.c.C");
        Files.createDirectories(lib.resolve("com/acme/b"));
        Files.write(lib.resolve("com/acme/b/B.class"), classes.get("com.acme.b.B"));
        String classpath = probeLocation() + File.pathSeparator + lib + File.separator + "*";

        assertThat(launch(List.of("-cp", classpath), Map.of(), "com.acme.a.A", "com.acme.b.B", "com.acme.c.C"))
                .containsExactly(
                        "class path: [classes, a.jar]",
                        "com.acme.a.A: found in a.jar",
                        "com.acme.b.B: not found",
                        "com.acme.c.C: not found");
    }

    @Test
    @DisplayName("Q08.15 · a directory entry is the root of a package tree: the package's own folder finds nothing")
    void q08_15_directoryEntryIsAPackageRoot() throws Exception {
        Path root = directory.resolve("tree");
        Files.createDirectories(root.resolve("com/acme/b"));
        Files.write(root.resolve("com/acme/b/B.class"), acmeClasses().get("com.acme.b.B"));
        String separator = File.pathSeparator;

        assertThat(launch(List.of("-cp", probeLocation() + separator + root), Map.of(), "com.acme.b.B"))
                .containsExactly("class path: [classes, tree]", "com.acme.b.B: found in tree");
        assertThat(launch(
                        List.of("-cp", probeLocation() + separator + root.resolve("com/acme/b")),
                        Map.of(),
                        "com.acme.b.B"))
                .containsExactly("class path: [classes, b]", "com.acme.b.B: not found");
    }

    @Test
    @DisplayName("Q08.16 · same name, two Class objects, neither is the app's Widget; isInstance false and both casts"
            + " fail, the checkcast message naming both loaders")
    void q08_16() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q08_16.class.getName(), List.of(), List.of());

        assertThat(result.exitCode()).as("output: %s", result.lines()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "1 same name: true",
                        "2 a == b: false",
                        "3 a == Widget.class: false",
                        "4 a.isInstance(widget): true",
                        "5 b.isInstance(widget): false",
                        "6 b.cast(widget): Cannot cast Widget to Widget",
                        "7 (Widget) widget: class Widget cannot be cast to class Widget (Widget is in unnamed module"
                                + " of loader 'loader-a'; Widget is in unnamed module of loader 'app')");
    }

    @Test
    @DisplayName("Q08.18 · keeping one object per redeploy pins every loader: OutOfMemoryError: Metaspace after a"
            + " last-ditch GC that clears soft references")
    void q08_18_leakedLoadersExhaustMetaspace() throws Exception {
        ChildJvm.Result result = ChildJvm.run(
                Q08_18.class.getName(),
                List.of("-XX:+UseG1GC", "-XX:MaxMetaspaceSize=32m", "-Xlog:gc"),
                List.of("leak", "20000"));

        assertThat(result.exitCode()).as("output: %s", result.lines()).isZero();
        assertThat(result.lines())
                .contains("after more than 1000 redeploys: java.lang.OutOfMemoryError: Metaspace")
                .anySatisfy(line -> assertThat(line).contains("(Metadata GC Threshold)"))
                .anySatisfy(line -> assertThat(line).contains("(Metadata GC Clear Soft References)"));
    }

    @Test
    @DisplayName("Q08.18 · the same 20,000 redeploys with nothing kept complete: Metaspace GCs unload the old classes")
    void q08_18_releasedLoadersAreUnloaded() throws Exception {
        ChildJvm.Result result = ChildJvm.run(
                Q08_18.class.getName(),
                List.of("-XX:+UseG1GC", "-XX:MaxMetaspaceSize=32m", "-Xlog:gc"),
                List.of("release", "20000"));

        assertThat(result.exitCode()).as("output: %s", result.lines()).isZero();
        assertThat(result.lines())
                .contains("completed 20000 redeploys, classes unloaded: true")
                .anySatisfy(line -> assertThat(line).contains("(Metadata GC Threshold)"))
                .noneSatisfy(line -> assertThat(line).contains("OutOfMemoryError"));
    }

    @Test
    @DisplayName("Q08.19 · the lookup finds the plugin's greeter on a thread whose context loader is the plugin's,"
            + " and nothing on a common-pool thread, whose context loader is the system loader")
    void q08_19_lookupDependsOnTheThread() throws Exception {
        try (URLClassLoader plugin = new URLClassLoader(new URL[] {greeterPluginJar()}, appLoader())) {
            List<String> onRequestThread = Q08_19.withContextLoader(plugin, () -> Q08_19.greetAll("Ana"))
                    .get();
            List<String> onPoolThread =
                    CompletableFuture.supplyAsync(() -> Q08_19.greetAll("Ana")).get(30, TimeUnit.SECONDS);
            ClassLoader poolContextLoader = CompletableFuture.supplyAsync(
                            () -> Thread.currentThread().getContextClassLoader())
                    .get(30, TimeUnit.SECONDS);

            assertThat(onRequestThread).containsExactly("hello Ana");
            assertThat(onPoolThread).isEmpty();
            assertThat(poolContextLoader).isSameAs(ClassLoader.getSystemClassLoader());
        }
    }

    @Test
    @DisplayName("Q08.19 · naming the plugin loader, or setting the context loader around the task, finds the greeter"
            + " on a common-pool thread")
    void q08_19_fixes() throws Exception {
        try (URLClassLoader plugin = new URLClassLoader(new URL[] {greeterPluginJar()}, appLoader())) {
            List<String> explicitLoader = CompletableFuture.supplyAsync(() -> Q08_19.greetAll("Ana", plugin))
                    .get(30, TimeUnit.SECONDS);
            List<String> wrappedTask = CompletableFuture.supplyAsync(
                            Q08_19.withContextLoader(plugin, () -> Q08_19.greetAll("Ana")))
                    .get(30, TimeUnit.SECONDS);

            assertThat(explicitLoader).containsExactly("hello Ana");
            assertThat(wrappedTask).containsExactly("hello Ana");
        }
    }

    @Test
    @DisplayName("Q08.19 · a new thread inherits the context loader of the thread that creates it")
    void q08_19_newThreadsInheritTheContextLoader() throws Exception {
        try (URLClassLoader plugin = new URLClassLoader(new URL[] {greeterPluginJar()}, appLoader())) {
            List<ClassLoader> seen = new ArrayList<>();
            Thread child = Q08_19.withContextLoader(
                            plugin,
                            () -> Thread.ofPlatform()
                                    .unstarted(() ->
                                            seen.add(Thread.currentThread().getContextClassLoader())))
                    .get();
            child.start();
            child.join();

            assertThat(seen).containsExactly(plugin);
        }
    }

    private static final String GREETER_IMPLEMENTATION = """
            package com.acme.plugin;

            import dev.interview.jvm.m08.s05.Greeter;

            public class HelloGreeter implements Greeter {
                @Override
                public String greet(String name) {
                    return "hello " + name;
                }
            }
            """;

    // A plugin JAR holding one Greeter provider and its META-INF/services entry.
    private URL greeterPluginJar() throws IOException {
        Map<String, byte[]> classes = InMemoryCompiler.compile(
                        Map.of("com/acme/plugin/HelloGreeter", GREETER_IMPLEMENTATION))
                .classes();
        Path jar = directory.resolve("greeter-plugin.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("com/acme/plugin/HelloGreeter.class"));
            out.write(classes.get("com.acme.plugin.HelloGreeter"));
            out.putNextEntry(new JarEntry("META-INF/services/" + Greeter.class.getName()));
            out.write("com.acme.plugin.HelloGreeter\n".getBytes(StandardCharsets.UTF_8));
        }
        return jar.toUri().toURL();
    }

    private static ClassLoader appLoader() {
        return Q08OutputsTest.class.getClassLoader();
    }

    // Three one-class packages, com.acme.a.A, com.acme.b.B and com.acme.c.C, compiled in memory.
    private static Map<String, byte[]> acmeClasses() {
        return InMemoryCompiler.compile(Map.of(
                        "com/acme/a/A", "package com.acme.a; public class A {}",
                        "com/acme/b/B", "package com.acme.b; public class B {}",
                        "com/acme/c/C", "package com.acme.c; public class C {}"))
                .classes();
    }

    private Path jar(String relativePath, byte[] classFile, String binaryName) throws IOException {
        Path jar = directory.resolve(relativePath);
        Files.createDirectories(jar.getParent());
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(binaryName.replace('.', '/') + ".class"));
            out.write(classFile);
        }
        return jar;
    }

    // The directory that holds the probe Q08_15 (target/classes), so every launch can find its main class.
    private static Path probeLocation() throws Exception {
        return Path.of(
                Q08_15.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    // Starts the Q08_15 probe with exactly the given options and environment; ChildJvm always passes -cp, and
    // these checks need launches without it.
    private static List<String> launch(List<String> options, Map<String, String> environment, String... classNames)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(options);
        command.add(Q08_15.class.getName());
        command.addAll(List.of(classNames));
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().keySet().removeAll(List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS"));
        builder.environment().remove("CLASSPATH");
        builder.environment().putAll(environment);
        Process process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("Q08_15 did not finish in 60 s");
        }
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.exitValue()).as("output: %s", output).isZero();
        return output.lines().toList();
    }

    @Test
    @DisplayName("Q08.20 · javap -c -v: total(int) is (I)J, stack=4, locals=4, args_size=2; a long constant takes two"
            + " pool entries")
    void q08_20_readingJavap() throws Exception {
        String output = javap("-c", "-v", "-p", "-cp", classesDirectory(), Q08_20.class.getName());

        assertThat(output)
                .contains("public long total(int);")
                .contains("descriptor: (I)J")
                .contains("stack=4, locals=4, args_size=2")
                .contains("public dev.interview.jvm.m08.outputs.Q08_20(long);")
                .contains("stack=3, locals=3, args_size=2")
                .containsPattern("getfield\\s+#\\d+\\s+// Field unitCents:J")
                .containsPattern("ldc2_w\\s+#\\d+\\s+// long 499l");
        Matcher longEntry = Pattern.compile("#(\\d+) = Long\\s+499l").matcher(output);
        assertThat(longEntry.find()).isTrue();
        int index = Integer.parseInt(longEntry.group(1));
        assertThat(output).doesNotContain("#" + (index + 1) + " = ").contains("#" + (index + 2) + " = ");
        assertThat(opcodes(classModel(Q08_20.class), "total"))
                .containsExactly(
                        "aload_0",
                        "getfield",
                        "iload_1",
                        "i2l",
                        "lmul",
                        "lstore_2",
                        "lload_2",
                        "ldc2_w",
                        "ladd",
                        "lreturn");
    }

    @Test
    @DisplayName("Q08.20 · javac without -g writes line numbers but no LocalVariableTable; the lab's build writes both")
    void q08_20_debugInformation() {
        ClassModel plain = ClassFile.of()
                .parse(InMemoryCompiler.compile(Map.of("Plain", "class Plain { long twice(int q) { return 2L * q; } }"))
                        .classes()
                        .get("Plain"));
        MethodModel twice = plain.methods().stream()
                .filter(method -> method.methodName().equalsString("twice"))
                .findFirst()
                .orElseThrow();
        var code = twice.code().orElseThrow();
        assertThat(code.findAttribute(java.lang.classfile.Attributes.lineNumberTable()))
                .isPresent();
        assertThat(code.findAttribute(java.lang.classfile.Attributes.localVariableTable()))
                .isEmpty();

        MethodModel total = method(classModel(Q08_20.class), "total");
        assertThat(total.code().orElseThrow().findAttribute(java.lang.classfile.Attributes.localVariableTable()))
                .isPresent();
    }

    @Test
    @DisplayName("Q08.21 · calls() compiles to invokespecial, invokevirtual, invokeinterface, invokevirtual (private),"
            + " invokestatic, invokedynamic, invokespecial (super), invokeinterface, invokevirtual, invokedynamic")
    void q08_21() {
        assertThat(invokes(classModel(Q08_21.class), "calls"))
                .containsExactly(
                        "invokespecial dev/interview/jvm/m08/outputs/Q08_21.<init>()V",
                        "invokevirtual java/util/ArrayList.size()I",
                        "invokeinterface java/util/List.size()I",
                        "invokevirtual dev/interview/jvm/m08/outputs/Q08_21.step()I",
                        "invokestatic java/lang/String.valueOf(I)Ljava/lang/String;",
                        "invokedynamic get via java.lang.invoke.LambdaMetafactory.metafactory",
                        "invokespecial java/lang/Object.toString()Ljava/lang/String;",
                        "invokeinterface java/util/function/Supplier.get()Ljava/lang/Object;",
                        "invokevirtual java/lang/Object.hashCode()I",
                        "invokedynamic makeConcatWithConstants via"
                                + " java.lang.invoke.StringConcatFactory.makeConcatWithConstants");

        ClassModel model = classModel(Q08_21.class);
        assertThat(model.methods())
                .noneMatch(method -> method.methodName().stringValue().startsWith("lambda$"));
        assertThat(opcodes(model, "calls")).contains("checkcast");
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Audited {}

    @interface ClassFileOnly {} // no @Retention: the default, RetentionPolicy.CLASS

    @Audited
    @ClassFileOnly
    static final class Annotated {}

    @Test
    @DisplayName("Q08.22 · reflection sees RUNTIME annotations only; instances carry no type arguments;"
            + " Class.newInstance is deprecated since 9")
    void q08_22_whatReflectionCanSee() throws Exception {
        assertThat(Annotated.class.getAnnotation(Audited.class)).isNotNull();
        assertThat(Annotated.class.getAnnotation(ClassFileOnly.class)).isNull();

        assertThat(new ArrayList<String>().getClass()).isSameAs(new ArrayList<Integer>().getClass());

        Deprecated deprecated = Class.class.getMethod("newInstance").getAnnotation(Deprecated.class);
        assertThat(deprecated).isNotNull();
        assertThat(deprecated.since()).isEqualTo("9");
        assertThat(deprecated.forRemoval()).isFalse();
    }

    public static final class BrokenBean {
        public String getName() {
            throw new IllegalStateException("name not loaded");
        }
    }

    @Test
    @DisplayName("Q08.24 · the naive exporter looks the getters up for every row; the cached one once per class,"
            + " with the same columns")
    void q08_24_lookupsPerRow() {
        Q08_24.Order order = new Q08_24.Order(7, "acme", 125_000);

        assertThat(Q08_24.naiveRow(order)).isEqualTo("acme,7,125000");
        assertThat(Q08_24.cachedRow(order)).isEqualTo("acme,7,125000");

        int before = Q08_24.lookups();
        for (int i = 0; i < 1_000; i++) {
            Q08_24.naiveRow(order);
        }
        int afterNaive = Q08_24.lookups();
        for (int i = 0; i < 1_000; i++) {
            Q08_24.cachedRow(order);
        }
        assertThat(afterNaive - before).isEqualTo(1_000);
        assertThat(Q08_24.lookups()).isEqualTo(afterNaive);
    }

    @Test
    @DisplayName("Q08.24 · after warm-up, a naive row allocates at least 500 bytes more than a cached row")
    void q08_24_allocationPerRow() {
        Q08_24.Order order = new Q08_24.Order(7, "acme", 125_000);

        double naive = bytesPerRow(() -> Q08_24.naiveRow(order));
        double cached = bytesPerRow(() -> Q08_24.cachedRow(order));

        assertThat(naive - cached)
                .as("naive %.0f, cached %.0f bytes per row", naive, cached)
                .isGreaterThan(500);
    }

    @Test
    @DisplayName("Q08.24 · a failing getter is reported with its name and the real exception as the cause")
    void q08_24_unwrapsTheGetterException() {
        assertThatThrownBy(() -> Q08_24.cachedRow(new BrokenBean()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("getter getName failed")
                .cause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("name not loaded");
    }

    @Test
    @DisplayName("Q08.25 · javac -h writes the JNI header: Java_<class>_<method>, and __<escaped descriptor> when"
            + " native methods are overloaded")
    void q08_25_javacWritesJniHeaders() throws Exception {
        Path source = directory.resolve("src/demo/Checksum.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, """
                package demo;

                public class Checksum {
                    static native int checksum(byte[] data);

                    static native int checksum(byte[] data, int offset);

                    native long digest(String text);
                }
                """);
        Path headers = directory.resolve("headers");

        String output = run(
                "javac",
                "-h",
                headers.toString(),
                "-d",
                directory.resolve("classes").toString(),
                source.toString());

        assertThat(output).isEmpty();
        assertThat(Files.readString(headers.resolve("demo_Checksum.h")))
                .contains("JNIEXPORT jint JNICALL Java_demo_Checksum_checksum___3B\n  (JNIEnv *, jclass, jbyteArray);")
                .contains("JNIEXPORT jint JNICALL Java_demo_Checksum_checksum___3BI\n"
                        + "  (JNIEnv *, jclass, jbyteArray, jint);")
                .contains("JNIEXPORT jlong JNICALL Java_demo_Checksum_digest\n  (JNIEnv *, jobject, jstring);");
    }

    @Test
    @DisplayName("Q08.26 · qsort through a downcall, with a Java comparator through an upcall stub, sorts a copy")
    void q08_26_qsortWithUpcall() throws Throwable {
        int[] values = {5, 3, 9, 1, 3};

        assertThat(Q08_26.sort(values)).containsExactly(1, 3, 3, 5, 9);
        assertThat(values).containsExactly(5, 3, 9, 1, 3);
    }

    private static double bytesPerRow(Runnable row) {
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        for (int i = 0; i < 200_000; i++) {
            row.run();
        }
        int rows = 10_000;
        long before = threads.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < rows; i++) {
            row.run();
        }
        return (double) (threads.getCurrentThreadAllocatedBytes() - before) / rows;
    }

    private static String javap(String... args) {
        return run("javap", args);
    }

    private static String run(String tool, String... args) {
        ToolProvider provider = ToolProvider.findFirst(tool).orElseThrow();
        StringWriter out = new StringWriter();
        int exit = provider.run(new PrintWriter(out), new PrintWriter(out), args);
        assertThat(exit).as(out.toString()).isZero();
        return out.toString();
    }

    private static String classesDirectory() throws Exception {
        return Path.of(Q08_20.class
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI())
                .toString();
    }

    private static ClassModel classModel(Class<?> type) {
        String file = type.getSimpleName() + ".class";
        try (var in = type.getResourceAsStream(file)) {
            return ClassFile.of().parse(in.readAllBytes());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static MethodModel method(ClassModel model, String name) {
        return model.methods().stream()
                .filter(method -> method.methodName().equalsString(name))
                .findFirst()
                .orElseThrow();
    }

    private static List<Instruction> instructions(ClassModel model, String methodName) {
        return method(model, methodName)
                .code()
                .orElseThrow()
                .elementStream()
                .filter(Instruction.class::isInstance)
                .map(Instruction.class::cast)
                .toList();
    }

    private static List<String> opcodes(ClassModel model, String methodName) {
        return instructions(model, methodName).stream()
                .map(instruction -> instruction.opcode().name().toLowerCase())
                .toList();
    }

    // Renders each invoke instruction the way M08 §6's tests do: opcode, owner, name and descriptor.
    private static List<String> invokes(ClassModel model, String methodName) {
        return instructions(model, methodName).stream()
                .flatMap(instruction -> switch (instruction) {
                    case InvokeInstruction invoke ->
                        Stream.of("%s %s.%s%s"
                                .formatted(
                                        invoke.opcode().name().toLowerCase(),
                                        invoke.owner().asInternalName(),
                                        invoke.name().stringValue(),
                                        invoke.type().stringValue()));
                    case InvokeDynamicInstruction indy ->
                        Stream.of("invokedynamic %s via %s.%s.%s"
                                .formatted(
                                        indy.name().stringValue(),
                                        indy.bootstrapMethod().owner().packageName(),
                                        indy.bootstrapMethod().owner().displayName(),
                                        indy.bootstrapMethod().methodName()));
                    default -> Stream.<String>empty();
                })
                .toList();
    }
}
