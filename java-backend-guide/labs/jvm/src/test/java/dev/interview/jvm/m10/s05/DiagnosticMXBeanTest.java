package dev.interview.jvm.m10.s05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.management.HotSpotDiagnosticMXBean;
import com.sun.management.VMOption;
import java.lang.management.ManagementFactory;
import javax.management.ObjectName;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// R1: the in-process equivalents of jinfo and jcmd, through the platform MBeans of the test JVM.
class DiagnosticMXBeanTest {

    private static final String FLAG = "HeapDumpOnOutOfMemoryError";

    @Test
    @DisplayName("M10 §5 · HotSpotDiagnosticMXBean reports and changes a manageable flag in-process")
    void readsAndChangesAManageableFlag() {
        var diagnostic = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        String before = diagnostic.getVMOption(FLAG).getValue();
        try {
            diagnostic.setVMOption(FLAG, "true");

            VMOption after = diagnostic.getVMOption(FLAG);
            assertThat(after.getValue()).isEqualTo("true");
            assertThat(after.isWriteable()).isTrue();
            assertThat(after.getOrigin()).isEqualTo(VMOption.Origin.MANAGEMENT);
        } finally {
            diagnostic.setVMOption(FLAG, before);
        }
    }

    @Test
    @DisplayName("M10 §5 · HotSpotDiagnosticMXBean refuses a flag that is not writeable")
    void refusesANonWriteableFlag() {
        var diagnostic = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);

        assertThat(diagnostic.getVMOption("MaxHeapSize").isWriteable()).isFalse();
        assertThatThrownBy(() -> diagnostic.setVMOption("MaxHeapSize", "1073741824"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("M10 §5 · the DiagnosticCommand MBean runs jcmd commands in-process")
    void diagnosticCommandMBeanRunsJcmdCommands() throws Exception {
        var server = ManagementFactory.getPlatformMBeanServer();
        var name = new ObjectName("com.sun.management:type=DiagnosticCommand");

        Object version = server.invoke(name, "vmVersion", null, null);

        assertThat(version).asString().contains("JDK 25");
    }
}
