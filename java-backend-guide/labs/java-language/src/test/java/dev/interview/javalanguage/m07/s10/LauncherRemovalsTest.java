package dev.interview.javalanguage.m07.s10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.javalanguage.m06.support.ChildJvm;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Launcher options that an old start script may still pass: some stop the JVM, some are ignored.
class LauncherRemovalsTest {

    @Test
    @DisplayName("M07 §10 · -Djava.security.manager=allow stops the JVM before main on JDK 25")
    void securityManagerOption_stopsStartup() throws Exception {
        var plain = ChildJvm.run(StartupProbe.class);
        var withManager = ChildJvm.run(StartupProbe.class, Map.of(), List.of("-Djava.security.manager=allow"));

        assertThat(plain.lines()).containsExactly("started");
        assertThat(withManager.exitCode()).isNotZero();
        assertThat(withManager.lines())
                .doesNotContain("started")
                .anySatisfy(line -> assertThat(line)
                        .contains("A command line option has attempted to allow or enable the Security Manager"));
    }

    @Test
    @DisplayName("M07 §10 · System.setSecurityManager throws UnsupportedOperationException")
    void setSecurityManager_isUnsupported() throws Exception {
        var setter = System.class.getMethod("setSecurityManager", Class.forName("java.lang.SecurityManager"));

        assertThatThrownBy(() -> setter.invoke(null, (Object) null))
                .isInstanceOf(InvocationTargetException.class)
                .cause()
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("Setting a Security Manager is not supported");
    }

    @Test
    @DisplayName("M07 §10 · --illegal-access=permit is ignored with a warning and the JVM starts")
    void illegalAccessOption_isIgnored() throws Exception {
        var result = ChildJvm.run(StartupProbe.class, Map.of(), List.of("--illegal-access=permit"));

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .contains("started")
                .anySatisfy(line -> assertThat(line)
                        .contains("Ignoring option --illegal-access=permit; support was removed in 17.0"));
    }

    @Test
    @DisplayName("M07 §10 · a removed -XX option such as UseConcMarkSweepGC stops the JVM before main")
    void removedVmOption_stopsStartup() throws Exception {
        var result = ChildJvm.run(StartupProbe.class, Map.of(), List.of("-XX:+UseConcMarkSweepGC"));

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines()).doesNotContain("started").contains("Unrecognized VM option 'UseConcMarkSweepGC'");
    }
}
