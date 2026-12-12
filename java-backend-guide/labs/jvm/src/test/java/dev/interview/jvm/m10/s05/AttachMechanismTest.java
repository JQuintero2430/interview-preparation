package dev.interview.jvm.m10.s05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.jvm.m10.support.JdkTool;
import dev.interview.jvm.m10.support.RunningJvm;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R6: how the tools find and reach a JVM. jcmd, jstack, jmap and jinfo use the attach mechanism (a Unix-domain
// socket the target creates on demand); jps and jstat read the target's performance-data file instead.
class AttachMechanismTest {

    @Test
    @DisplayName("M10 §5 · the attach socket and the Attach Listener thread appear only on the first attach")
    void attachStartsOnDemand(@TempDir Path workDir) throws Exception {
        assumeTrue(System.getProperty("os.name").equals("Linux"), "socket path checked on Linux only");
        try (var target = RunningJvm.start(DiagnosticTarget.class, List.of("-Xmx64m"), workDir)) {
            Path socket = Path.of("/tmp", ".java_pid" + target.pid());
            assertThat(socket).doesNotExist();

            var dump = JdkTool.jcmd(target.pid(), "Thread.print");

            assertThat(Files.readAttributes(socket, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS)
                            .isOther())
                    .isTrue(); // a socket: neither a regular file, a directory nor a link
            assertThat(Files.getPosixFilePermissions(socket, LinkOption.NOFOLLOW_LINKS))
                    .isEqualTo(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            assertThat(dump.text()).contains("\"Attach Listener\"");
        }
    }

    @Test
    @DisplayName("M10 §5 · a JVM started with -XX:+DisableAttachMechanism refuses jcmd")
    void disabledAttachRefusesJcmd(@TempDir Path workDir) throws Exception {
        List<String> options = List.of("-Xmx64m", "-XX:+DisableAttachMechanism");
        try (var target = RunningJvm.start(DiagnosticTarget.class, options, workDir)) {
            var refused = JdkTool.jcmd(target.pid(), "VM.version");

            assertThat(refused.exitCode()).isNotZero();
            assertThat(refused.text()).contains("The VM does not support the attach mechanism");
        }
    }

    @Test
    @DisplayName("M10 §5 · without perf data, jps and jstat lose the JVM but jcmd still attaches")
    void perfDataIsSeparateFromAttach(@TempDir Path workDir) throws Exception {
        List<String> options = List.of("-Xmx64m", "-XX:-UsePerfData");
        try (var target = RunningJvm.start(DiagnosticTarget.class, options, workDir)) {
            String pid = String.valueOf(target.pid());

            var jps = JdkTool.run("jps", "-q");
            var jstat = JdkTool.run("jstat", "-gcutil", pid);
            var jcmd = JdkTool.jcmd(target.pid(), "VM.version");

            assertThat(jps.lines()).doesNotContain(pid);
            assertThat(jstat.exitCode()).isNotZero();
            assertThat(jstat.text()).contains("Could not attach to " + pid);
            assertThat(jcmd.exitCode()).isZero();
            assertThat(jcmd.text()).contains("JDK 25");
        }
    }
}
