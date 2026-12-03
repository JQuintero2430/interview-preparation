package dev.interview.jvm.m08.s04;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m08.support.InitLog;
import dev.interview.jvm.support.InMemoryCompiler;
import java.lang.invoke.MethodHandles;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Which actions initialize a class (JLS §12.4.1). Every load() creates a fresh class loader, so each test sees
// classes that have never been initialized, and InitLog shows which static initializers ran.
class InitializationTriggersTest {

    private static final String CONFIG = """
            import dev.interview.jvm.m08.support.InitLog;

            public class Config {
                public static final int MAX_ITEMS = 50;          // constant variable
                public static final String REGION = "eu-west-1"; // constant variable
                public static final Integer BOXED_LIMIT = 50;    // not a constant variable: Integer
                public static int requests;

                static {
                    InitLog.record("Config");
                }

                public static int limit() {
                    return MAX_ITEMS;
                }
            }
            """;
    private static final String SUB_CONFIG = """
            import dev.interview.jvm.m08.support.InitLog;

            public class SubConfig extends Config {
                static {
                    InitLog.record("SubConfig");
                }
            }
            """;
    private static final String USES = """
            public class Uses {
                public static int constant() { return Config.MAX_ITEMS; }
                public static String constantString() { return Config.REGION; }
                public static Integer boxed() { return Config.BOXED_LIMIT; }
                public static Object array() { return new Config[3]; }
                public static Object classLiteral() { return Config.class; }
                public static int inheritedField() { return SubConfig.requests; }
                public static int staticCall() { return Config.limit(); }
                public static Object instance() { return new SubConfig(); }
            }
            """;
    private static final String INTERFACES = """
            import dev.interview.jvm.m08.support.InitLog;

            interface Plain {
                int ID = InitLog.record("Plain"); // not a constant variable: a method call
            }

            interface WithDefault {
                int ID = InitLog.record("WithDefault");

                default String name() {
                    return "default";
                }
            }

            public class Impl implements Plain, WithDefault {
                static {
                    InitLog.record("Impl");
                }
            }
            """;

    private static InMemoryCompiler.Result compiled;
    private static InMemoryCompiler.Result interfaces;

    @BeforeAll
    static void compile() {
        compiled = InMemoryCompiler.compile(
                Map.of("Config", CONFIG, "SubConfig", SUB_CONFIG, "Uses", USES), InitLog.compilerOptions());
        interfaces = InMemoryCompiler.compile(Map.of("Impl", INTERFACES), InitLog.compilerOptions());
        assertThat(compiled.success()).as("%s", compiled.diagnostics()).isTrue();
        assertThat(interfaces.success()).as("%s", interfaces.diagnostics()).isTrue();
    }

    @BeforeEach
    void resetLog() {
        InitLog.reset();
    }

    private static Object call(String method) throws Exception {
        return compiled.load("Uses").getMethod(method).invoke(null);
    }

    @Test
    @DisplayName("M08 §4 · loadClass loads without initializing")
    void loadClass_loadsWithoutInitializing() throws Exception {
        Class<?> config = compiled.load("Config");

        assertThat(config.getName()).isEqualTo("Config");
        assertThat(InitLog.events()).isEmpty();
    }

    @Test
    @DisplayName("M08 §4 · Class.forName initializes unless told not to")
    void forName_initializesUnlessToldNotTo() throws Exception {
        ClassLoader loader = compiled.load("Uses").getClassLoader();

        Class.forName("Config", false, loader);
        assertThat(InitLog.events()).isEmpty();

        Class.forName("Config", true, loader);
        assertThat(InitLog.events()).containsExactly("Config");
    }

    @Test
    @DisplayName("M08 §4 · reading a constant variable does not initialize its class; a static final Integer does")
    void constantVariable_doesNotInitialize() throws Exception {
        assertThat(call("constant")).isEqualTo(50);
        assertThat(call("constantString")).isEqualTo("eu-west-1");
        assertThat(InitLog.events()).isEmpty();

        assertThat(call("boxed")).isEqualTo(50);
        assertThat(InitLog.events()).containsExactly("Config");
    }

    @Test
    @DisplayName("M08 §4 · creating an array of a class, or naming its class literal, does not initialize it")
    void arrayAndClassLiteral_doNotInitialize() throws Exception {
        assertThat(call("array")).isInstanceOf(Object[].class);
        assertThat(call("classLiteral")).isInstanceOf(Class.class);

        assertThat(InitLog.events()).isEmpty();
    }

    @Test
    @DisplayName("M08 §4 · a static field read through a subclass initializes only the declaring class")
    void staticFieldThroughSubclass_initializesOnlyTheDeclaringClass() throws Exception {
        call("inheritedField");

        assertThat(InitLog.events()).containsExactly("Config");
    }

    @Test
    @DisplayName("M08 §4 · a static method call initializes the class; new initializes the superclass first")
    void staticCallAndNew_initialize() throws Exception {
        call("staticCall");
        assertThat(InitLog.events()).containsExactly("Config");

        InitLog.reset();
        call("instance");
        assertThat(InitLog.events()).containsExactly("Config", "SubConfig");
    }

    @Test
    @DisplayName("M08 §4 · initializing a class initializes superinterfaces with default methods, not the others")
    void classInitialization_initializesOnlyInterfacesWithDefaultMethods() throws Exception {
        Class.forName("Impl", true, interfaces.load("Impl").getClassLoader());

        assertThat(InitLog.events()).containsExactly("WithDefault", "Impl");
    }

    @Test
    @DisplayName("M08 §4 · ensureInitialized runs the static initializer")
    void ensureInitialized_runsTheStaticInitializer() throws Exception {
        Class<?> config = compiled.load("Config");
        assertThat(InitLog.events()).isEmpty();

        MethodHandles.lookup().ensureInitialized(config);

        assertThat(InitLog.events()).containsExactly("Config");
    }
}
