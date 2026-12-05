package dev.interview.jvm.m08.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.io.Serializable;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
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
}
