package dev.interview.javalanguage.m07.s10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m01.support.InMemoryCompiler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;
import javax.tools.Diagnostic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// What an upgrade removes: code compiled for an older release still compiles there, and fails only when
// it runs on JDK 25 (JEP 320; JDK 20 and 23 release notes for Thread).
class RemovedApisTest {

    private static final String HEX_CODEC = """
            package legacy;
            public class HexCodec {
                public static String hex(byte[] bytes) {
                    return javax.xml.bind.DatatypeConverter.printHexBinary(bytes);
                }
            }
            """;

    private static final String WORKER = """
            package legacy;
            public class Worker {
                public static void pause(Thread t) { t.suspend(); }
                public static void halt(Thread t) { t.stop(); }
            }
            """;

    @Test
    @DisplayName("M07 §10 · javax.xml.bind compiles with --release 8 and does not exist with --release 11")
    void jaxb_existsOnlyUpToJava10() {
        var java8 = InMemoryCompiler.compile(Map.of("legacy/HexCodec", HEX_CODEC), "--release", "8");
        var java11 = InMemoryCompiler.compile(Map.of("legacy/HexCodec", HEX_CODEC), "--release", "11");

        assertThat(java8.success()).isTrue();
        assertThat(java11.success()).isFalse();
        assertThat(java11.errorCodes()).containsExactly("compiler.err.doesnt.exist");
    }

    @Test
    @DisplayName("M07 §10 · a class compiled for Java 8 that uses JAXB fails on JDK 25 with NoClassDefFoundError")
    void jaxbClass_failsAtRunTime() throws Exception {
        var java8 = InMemoryCompiler.compile(Map.of("legacy/HexCodec", HEX_CODEC), "--release", "8");
        Method hex = java8.load("legacy.HexCodec").getMethod("hex", byte[].class);

        assertThatThrownBy(() -> hex.invoke(null, (Object) new byte[] {1}))
                .isInstanceOf(InvocationTargetException.class)
                .cause()
                .isInstanceOf(NoClassDefFoundError.class)
                .hasMessage("javax/xml/bind/DatatypeConverter");
    }

    @Test
    @DisplayName("M07 §10 · Thread.stop compiled for Java 21 throws UnsupportedOperationException on JDK 25")
    void threadStop_throwsUnsupportedOperation() throws Exception {
        var java21 = InMemoryCompiler.compile(Map.of("legacy/Worker", WORKER), "--release", "21");
        Method halt = java21.load("legacy.Worker").getMethod("halt", Thread.class);

        assertThat(java21.success()).isTrue();
        assertThat(java21.diagnostics())
                .extracting(Diagnostic::getCode)
                .contains("compiler.warn.has.been.deprecated.for.removal");
        assertThatThrownBy(() -> halt.invoke(null, new Thread(() -> {})))
                .cause()
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("M07 §10 · Thread.suspend compiled for Java 21 fails on JDK 25 with NoSuchMethodError")
    void threadSuspend_isGone() throws Exception {
        var java21 = InMemoryCompiler.compile(Map.of("legacy/Worker", WORKER), "--release", "21");
        Method pause = java21.load("legacy.Worker").getMethod("pause", Thread.class);

        assertThatThrownBy(() -> pause.invoke(null, new Thread(() -> {})))
                .cause()
                .isInstanceOf(NoSuchMethodError.class)
                .hasMessage("'void java.lang.Thread.suspend()'");
    }

    @Test
    @DisplayName("M07 §10 · stop, finalize and runFinalization are deprecated for removal in JDK 25")
    void deprecatedForRemoval_markers() throws Exception {
        Deprecated stop = Thread.class.getMethod("stop").getAnnotation(Deprecated.class);
        Deprecated finalize = Object.class.getDeclaredMethod("finalize").getAnnotation(Deprecated.class);
        Deprecated runFinalization = Runtime.class.getMethod("runFinalization").getAnnotation(Deprecated.class);

        assertThat(stop.since()).isEqualTo("1.2");
        assertThat(finalize.since()).isEqualTo("9");
        assertThat(runFinalization.since()).isEqualTo("18");
        assertThat(stop.forRemoval() && finalize.forRemoval() && runFinalization.forRemoval())
                .isTrue();
    }

    @Test
    @DisplayName("M07 §10 · the javax packages of Java SE are still in JDK 25; only the Java EE ones left")
    void javaSeJavaxPackages_remain() throws Exception {
        assertThat(Class.forName("javax.sql.DataSource").getModule().getName()).isEqualTo("java.sql");
        assertThat(Class.forName("javax.crypto.Cipher").getModule().getName()).isEqualTo("java.base");
        assertThat(ModuleLayer.boot().findModule("java.xml.bind")).isEmpty();
    }
}
