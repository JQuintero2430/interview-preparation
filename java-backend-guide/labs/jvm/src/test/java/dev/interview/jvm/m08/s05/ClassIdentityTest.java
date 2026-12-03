package dev.interview.jvm.m08.s05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.jvm.support.InMemoryCompiler;
import java.lang.reflect.InvocationTargetException;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// A class is its binary name plus its defining loader (JVMS §5.3): the same bytes in two loaders are two classes.
class ClassIdentityTest {

    private static final String WIDGET = """
            public class Widget {
                public static Widget take(Object candidate) {
                    return (Widget) candidate; // a checkcast against this loader's Widget
                }
            }
            """;

    private static final Map<String, byte[]> CLASS_FILES =
            InMemoryCompiler.compile(Map.of("Widget", WIDGET)).classes();

    @Test
    @DisplayName("M08 §5 · the same bytes defined by two loaders are two classes")
    void sameBytes_twoLoaders_twoClasses() throws Exception {
        Class<?> first = new InMemoryClassLoader("plugin-a", CLASS_FILES, appLoader()).loadClass("Widget");
        Class<?> second = new InMemoryClassLoader("plugin-b", CLASS_FILES, appLoader()).loadClass("Widget");
        Object widget = first.getDeclaredConstructor().newInstance();

        assertThat(first.getName()).isEqualTo(second.getName());
        assertThat(first).isNotSameAs(second);
        assertThat(second.isInstance(widget)).isFalse();
        assertThatThrownBy(() -> second.cast(widget))
                .isInstanceOf(ClassCastException.class)
                .hasMessage("Cannot cast Widget to Widget");
    }

    @Test
    @DisplayName("M08 §5 · a checkcast across loaders throws ClassCastException naming both loaders")
    void checkcast_namesBothLoaders() throws Exception {
        Class<?> first = new InMemoryClassLoader("plugin-a", CLASS_FILES, appLoader()).loadClass("Widget");
        Class<?> second = new InMemoryClassLoader("plugin-b", CLASS_FILES, appLoader()).loadClass("Widget");
        Object widget = first.getDeclaredConstructor().newInstance();

        assertThatThrownBy(() -> second.getMethod("take", Object.class).invoke(null, widget))
                .isInstanceOf(InvocationTargetException.class)
                .cause()
                .isInstanceOf(ClassCastException.class)
                .hasMessageStartingWith("class Widget cannot be cast to class Widget (Widget is in unnamed module"
                        + " of loader 'plugin-a' @")
                .hasMessageContaining("; Widget is in unnamed module of loader 'plugin-b' @");
    }

    @Test
    @DisplayName("M08 §5 · one loader asked twice returns the same Class object")
    void oneLoader_sameClassObject() throws ClassNotFoundException {
        InMemoryClassLoader loader = new InMemoryClassLoader("plugin-a", CLASS_FILES, appLoader());

        assertThat(loader.loadClass("Widget")).isSameAs(loader.loadClass("Widget"));
    }

    private static ClassLoader appLoader() {
        return ClassIdentityTest.class.getClassLoader();
    }
}
