package dev.interview.jvm.m08.s06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.jvm.m08.s05.InMemoryClassLoader;
import java.lang.reflect.Method;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// JVMS §6.5 invokedynamic and §5.4.3: the JVM calls the bootstrap method once per call site, binds the returned
// CallSite to that instruction, and later executions call the CallSite's target directly.
class InvokeDynamicLinkageTest {

    @Test
    @DisplayName(
            "M08 §6 · an invokedynamic call site is linked once by its bootstrap method, then calls the target directly")
    void callSite_isLinkedOncePerSite() throws Exception {
        Class<?> generated = generate("bootstrap");
        Method first = generated.getMethod("first");
        Method second = generated.getMethod("second");
        int before = CountingBootstrap.links();

        for (int i = 0; i < 3; i++) {
            assertThat(first.invoke(null)).isEqualTo("linked");
        }
        int afterFirst = CountingBootstrap.links();
        assertThat(second.invoke(null)).isEqualTo("linked");

        assertThat(afterFirst - before).isEqualTo(1);
        assertThat(CountingBootstrap.links() - before).isEqualTo(2);
    }

    @Test
    @DisplayName("M08 §6 · the Class-File API writes an invokedynamic instruction that names its bootstrap method")
    void generatedClass_namesItsBootstrap() {
        var model = Bytecode.of(IndyClassWriter.write("IndyCaller", "bootstrap"));

        assertThat(Bytecode.invokes(model, "first"))
                .containsExactly("invokedynamic greeting via CountingBootstrap.bootstrap");
    }

    @Test
    @DisplayName(
            "M08 §6 · a failing bootstrap method throws BootstrapMethodError; the call site then rethrows it without re-running the bootstrap")
    void failingBootstrap_isRecordedAndRethrown() throws Exception {
        Method first = generate("broken").getMethod("first");
        int before = CountingBootstrap.failedLinks();

        assertThatThrownBy(() -> first.invoke(null))
                .cause()
                .isInstanceOf(BootstrapMethodError.class)
                .hasMessage("bootstrap method initialization exception")
                .cause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("no target for greeting");
        // HotSpot records the error's class and message for the call site; the rethrown copy has no cause.
        assertThatThrownBy(() -> first.invoke(null))
                .cause()
                .isInstanceOf(BootstrapMethodError.class)
                .hasMessage("bootstrap method initialization exception")
                .hasNoCause();

        assertThat(CountingBootstrap.failedLinks() - before).isEqualTo(1);
    }

    private Class<?> generate(String bootstrapName) throws ClassNotFoundException {
        Map<String, byte[]> classes = Map.of("IndyCaller", IndyClassWriter.write("IndyCaller", bootstrapName));
        return new InMemoryClassLoader("indy", classes, getClass().getClassLoader()).loadClass("IndyCaller");
    }
}
