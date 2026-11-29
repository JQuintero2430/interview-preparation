package dev.interview.javalanguage.m07.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.javalanguage.m06.support.ChildJvm;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Launcher options of the java command (java man page, JDK 25): they shape the boot layer, so each case
// needs a fresh JVM.
class LauncherFlagsTest {

    @Test
    @DisplayName("M07 §7 · --add-opens opens a JDK package to class-path code; without it setAccessible fails")
    void addOpens_grantsDeepReflection() throws Exception {
        var closed = ChildJvm.run(JdkInternalsProbe.class);
        var opened = ChildJvm.run(
                JdkInternalsProbe.class, Map.of(), List.of("--add-opens", "java.base/java.lang=ALL-UNNAMED"));

        assertThat(closed.lines())
                .singleElement()
                .asString()
                .startsWith(
                        "InaccessibleObjectException: Unable to make field private final byte[] java.lang.String.value accessible")
                .contains("module java.base does not \"opens java.lang\" to unnamed module");
        assertThat(opened.lines()).containsExactly("opened");
    }

    @Test
    @DisplayName("M07 §7 · a module outside the boot layer cannot be loaded by name (--limit-modules)")
    void limitModules_removesModuleFromGraph() throws Exception {
        var full = ChildJvm.run(ModuleGraphProbe.class);
        var limited = ChildJvm.run(ModuleGraphProbe.class, Map.of(), List.of("--limit-modules", "java.base"));

        assertThat(full.lines()).containsExactly("java.sql in boot layer: true", "loaded java.sql.Connection");
        assertThat(limited.lines())
                .containsExactly("java.sql in boot layer: false", "ClassNotFoundException: java.sql.Connection");
    }
}
