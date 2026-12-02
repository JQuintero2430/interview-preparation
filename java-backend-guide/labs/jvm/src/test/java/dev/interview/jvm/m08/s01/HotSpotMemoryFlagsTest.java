package dev.interview.jvm.m08.s01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import dev.interview.jvm.support.PrintedFlags.Flag;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HotSpotMemoryFlagsTest {

    private static final long MIB = 1024 * 1024;

    @Test
    @DisplayName("M08 §1 · ThreadStackSize defaults to 1024 KB on Linux x64, and -Xss512k sets it to 512")
    void threadStackSize_defaultAndXss() throws Exception {
        assumeTrue(System.getProperty("os.name").startsWith("Linux")
                && System.getProperty("os.arch").equals("amd64"));

        assertThat(PrintedFlags.of(List.of()).get("ThreadStackSize").value()).isEqualTo("1024");
        assertThat(PrintedFlags.of(List.of("-Xss512k")).get("ThreadStackSize").value())
                .isEqualTo("512");
    }

    @Test
    @DisplayName("M08 §1 · MaxMetaspaceSize is unlimited and the compressed class space reserves 1 GiB by default")
    void maxMetaspaceSize_isUnlimitedByDefault() throws Exception {
        Map<String, Flag> flags = PrintedFlags.of(List.of());
        Flag maxMetaspace = flags.get("MaxMetaspaceSize");

        assertThat(maxMetaspace.value()).isEqualTo(Long.toUnsignedString(-1L));
        assertThat(maxMetaspace.origin()).isEqualTo("default");
        assertThat(Long.parseLong(flags.get("CompressedClassSpaceSize").value()))
                .isEqualTo(1024 * MIB);
    }

    @Test
    @DisplayName("M08 §1 · the code cache reserves 240 MB in three segments, 48 MB without tiered compilation")
    void codeCache_sizeFollowsTieredCompilation() throws Exception {
        Map<String, Flag> tiered = PrintedFlags.of(List.of());
        Map<String, Flag> notTiered = PrintedFlags.of(List.of("-XX:-TieredCompilation"));

        // Read in whole MiB: on JDK 25.0.5.1 the tiered reservation printed 251,662,336 bytes (240 MiB and 4 KiB).
        assertThat(Long.parseLong(tiered.get("ReservedCodeCacheSize").value()) / MIB)
                .isEqualTo(240);
        assertThat(tiered.get("SegmentedCodeCache").value()).isEqualTo("true");
        assertThat(Long.parseLong(notTiered.get("ReservedCodeCacheSize").value()) / MIB)
                .isEqualTo(48);
        assertThat(notTiered.get("SegmentedCodeCache").value()).isEqualTo("false");
    }

    @Test
    @DisplayName("M08 §1 · JDK 25 refuses to start with -XX:MaxPermSize")
    void maxPermSize_isUnrecognized() throws Exception {
        var result = ChildJvm.run(PrintedFlags.NoOpMain.class.getName(), List.of("-XX:MaxPermSize=256m"), List.of());

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.lines()).contains("Unrecognized VM option 'MaxPermSize=256m'");
    }
}
