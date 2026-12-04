package dev.interview.jvm.m08.s06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.jvm.m08.s05.InMemoryClassLoader;
import dev.interview.jvm.support.InMemoryCompiler;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// JLS ch. 13: a caller is linked against the descriptor it was compiled with. Each test compiles a caller against
// one version of a library, then runs it in a fresh loader with another version, as a deployment that upgraded only
// one JAR would.
class BinaryCompatibilityTest {

    private static final String PRICES_V1 = """
            public class Prices {
                public static int total() { return 10; }
            }
            """;
    private static final String PRICES_V2 = """
            public class Prices {
                public static long total() { return 10L; }
            }
            """;
    private static final String CHECKOUT = """
            public class Checkout {
                public static long run() { return Prices.total(); }
            }
            """;
    private static final String PLUGIN_V1 = """
            public interface Plugin {
                String name();
            }
            """;
    private static final String PLUGIN_V2_ABSTRACT = """
            public interface Plugin {
                String name();
                String version();
            }
            """;
    private static final String PLUGIN_V2_DEFAULT = """
            public interface Plugin {
                String name();
                default String version() { return "unknown"; }
            }
            """;
    private static final String LEGACY = """
            public class Legacy implements Plugin {
                public String name() { return "legacy"; }
            }
            """;
    private static final String HOST = """
            public class Host {
                public static String version(Plugin plugin) { return plugin.version(); }
            }
            """;

    @Test
    @DisplayName("M08 §6 · changing a return type changes the descriptor callers link against")
    void returnType_isPartOfTheDescriptor() {
        assertThat(calledDescriptors(compile(PRICES_V1, CHECKOUT).get("Checkout")))
                .contains("Prices.total:()I");
        assertThat(calledDescriptors(compile(PRICES_V2, CHECKOUT).get("Checkout")))
                .contains("Prices.total:()J");
    }

    @Test
    @DisplayName("M08 §6 · calling a method whose return type changed throws NoSuchMethodError")
    void changedReturnType_throwsNoSuchMethodError() throws Exception {
        Map<String, byte[]> deployed = merge(compile(PRICES_V1, CHECKOUT), "Checkout", compile(PRICES_V2), "Prices");
        Class<?> checkout = load(deployed, "Checkout");

        assertThatThrownBy(() -> checkout.getMethod("run").invoke(null))
                .cause()
                .isInstanceOf(NoSuchMethodError.class)
                .hasMessage("'int Prices.total()'");
    }

    @Test
    @DisplayName(
            "M08 §6 · a class compiled before an abstract interface method was added throws AbstractMethodError when it is called")
    void newAbstractMethod_throwsAbstractMethodError() throws Exception {
        Map<String, byte[]> deployed =
                merge(compile(PLUGIN_V1, LEGACY), "Legacy", compile(PLUGIN_V2_ABSTRACT, HOST), "Plugin", "Host");
        ClassLoader loader = loader(deployed);

        assertThatThrownBy(() -> callVersion(loader))
                .cause()
                .isInstanceOf(AbstractMethodError.class)
                .hasMessage("Receiver class Legacy does not define or inherit an implementation of the resolved method"
                        + " 'abstract java.lang.String version()' of interface Plugin.");
    }

    @Test
    @DisplayName("M08 §6 · the same old class works when the new interface method is a default method")
    void newDefaultMethod_keepsOldImplementationsWorking() throws Exception {
        Map<String, byte[]> deployed =
                merge(compile(PLUGIN_V1, LEGACY), "Legacy", compile(PLUGIN_V2_DEFAULT, HOST), "Plugin", "Host");
        assertThat(callVersion(loader(deployed))).isEqualTo("unknown");
    }

    private static Map<String, byte[]> compile(String... sources) {
        Map<String, String> units = new HashMap<>();
        for (String source : sources) {
            String name = source.lines().findFirst().orElseThrow().replaceAll(".* (class|interface) (\\w+).*", "$2");
            units.put(name, source);
        }
        var result = InMemoryCompiler.compile(units);
        assertThat(result.success()).as("%s", result.diagnostics()).isTrue();
        return result.classes();
    }

    // Takes the named classes from the first build and the named classes from the second, like a deployment that
    // mixes JARs built at different times.
    private static Map<String, byte[]> merge(
            Map<String, byte[]> oldBuild, String oldClass, Map<String, byte[]> newBuild, String... newClasses) {
        Map<String, byte[]> deployed = new HashMap<>();
        deployed.put(oldClass, oldBuild.get(oldClass));
        for (String name : newClasses) {
            deployed.put(name, newBuild.get(name));
        }
        return deployed;
    }

    private static Class<?> load(Map<String, byte[]> classes, String name) throws ClassNotFoundException {
        return loader(classes).loadClass(name);
    }

    private static ClassLoader loader(Map<String, byte[]> classes) {
        return new InMemoryClassLoader("deployed", classes, BinaryCompatibilityTest.class.getClassLoader());
    }

    // Host.version(new Legacy()), called through reflection because both classes exist only in the fresh loader.
    private static Object callVersion(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> plugin = loader.loadClass("Plugin");
        Object legacy = loader.loadClass("Legacy").getDeclaredConstructor().newInstance();
        return loader.loadClass("Host").getMethod("version", plugin).invoke(null, legacy);
    }

    private static List<String> calledDescriptors(byte[] classFile) {
        return StreamSupport.stream(Bytecode.of(classFile).constantPool().spliterator(), false)
                .filter(MethodRefEntry.class::isInstance)
                .map(MethodRefEntry.class::cast)
                .map(ref -> ref.owner().asInternalName() + "." + ref.name().stringValue() + ":"
                        + ref.type().stringValue())
                .toList();
    }
}
