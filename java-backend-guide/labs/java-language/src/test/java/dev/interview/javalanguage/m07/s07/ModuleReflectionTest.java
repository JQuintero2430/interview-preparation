package dev.interview.javalanguage.m07.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m07.support.ModuleWorkspace;
import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// exports vs opens for reflection (AccessibleObject.setAccessible Javadoc, Java 25). The test class is in the
// unnamed module, so it plays the role of a framework on the class path.
class ModuleReflectionTest {

    private static final String CONFIG = "package m.lib.conf; public class Config {"
            + " private String secret = \"s3cr3t\"; public String name() { return \"conf\"; } }";

    @TempDir
    Path dir;

    private Class<?> configClass(String moduleInfo) throws ClassNotFoundException {
        var workspace = new ModuleWorkspace(dir)
                .write("m.lib/module-info.java", moduleInfo)
                .write("m.lib/m/lib/conf/Config.java", CONFIG);
        var compilation = workspace.compileAll("out");
        assertThat(compilation.success()).as(compilation.messages()).isTrue();
        return workspace
                .layer(List.of(compilation.output()), "m.lib")
                .findLoader("m.lib")
                .loadClass("m.lib.conf.Config");
    }

    private static Object readSecret(Class<?> type) throws ReflectiveOperationException {
        Object instance = type.getConstructor().newInstance();
        Field secret = type.getDeclaredField("secret");
        secret.setAccessible(true);
        return secret.get(instance);
    }

    @Test
    @DisplayName("M07 §7 · setAccessible on a non-open package throws InaccessibleObjectException")
    void exportedNotOpen_setAccessible_throws() throws Exception {
        Class<?> type = configClass("module m.lib { exports m.lib.conf; }");

        assertThatThrownBy(() -> readSecret(type))
                .isInstanceOf(InaccessibleObjectException.class)
                .hasMessageContaining(
                        "Unable to make field private java.lang.String m.lib.conf.Config.secret accessible")
                .hasMessageContaining("module m.lib does not \"opens m.lib.conf\" to unnamed module");
    }

    @Test
    @DisplayName("M07 §7 · exports allows reflective access to public members only")
    void exported_publicMembersWork() throws Exception {
        Class<?> type = configClass("module m.lib { exports m.lib.conf; }");
        Object instance = type.getConstructor().newInstance();

        assertThat(type.getMethod("name").invoke(instance)).isEqualTo("conf");
    }

    @Test
    @DisplayName("M07 §7 · opens allows deep reflection but exports does not")
    void opened_setAccessible_works() throws Exception {
        Class<?> type = configClass("module m.lib { opens m.lib.conf; }");

        assertThat(readSecret(type)).isEqualTo("s3cr3t");
        assertThat(type.getModule().isOpen("m.lib.conf")).isTrue();
        assertThat(type.getModule().getDescriptor().exports()).isEmpty();
        // At run time an open package counts as exported (Module.isExported Javadoc).
        assertThat(type.getModule().isExported("m.lib.conf")).isTrue();
    }

    @Test
    @DisplayName("M07 §7 · an opened package that is not exported cannot be compiled against")
    void openedNotExported_isNotVisibleToJavac() {
        var compilation = new ModuleWorkspace(dir)
                .write("m.lib/module-info.java", "module m.lib { opens m.lib.conf; }")
                .write("m.lib/m/lib/conf/Config.java", CONFIG)
                .write("m.app/module-info.java", "module m.app { requires m.lib; }")
                .write("m.app/m/app/Use.java", "package m.app; class Use { m.lib.conf.Config c; }")
                .compileAll("out");

        assertThat(compilation.errorCodes()).containsExactly("compiler.err.package.not.visible");
    }

    @Test
    @DisplayName("M07 §7 · an open module opens every package to every module")
    void openModule_opensEverything() throws Exception {
        Class<?> type = configClass("open module m.lib { }");

        assertThat(readSecret(type)).isEqualTo("s3cr3t");
        assertThat(type.getModule().getDescriptor().isOpen()).isTrue();
    }

    @Test
    @DisplayName("M07 §7 · trySetAccessible returns false instead of throwing")
    void trySetAccessible_returnsFalse() throws Exception {
        Class<?> type = configClass("module m.lib { exports m.lib.conf; }");

        assertThat(type.getDeclaredField("secret").trySetAccessible()).isFalse();
    }

    @Test
    @DisplayName("M07 §7 · the JDK's own packages are strongly encapsulated against class-path code")
    void jdkInternals_areNotOpen() throws Exception {
        Field value = String.class.getDeclaredField("value");

        assertThatThrownBy(() -> value.setAccessible(true))
                .isInstanceOf(InaccessibleObjectException.class)
                .hasMessageContaining("module java.base does not \"opens java.lang\" to unnamed module");
    }
}
