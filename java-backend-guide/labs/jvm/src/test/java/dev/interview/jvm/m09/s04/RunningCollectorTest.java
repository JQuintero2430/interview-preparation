package dev.interview.jvm.m09.s04;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RunningCollectorTest {

    @Test
    @DisplayName("M09 §4 · the MXBean names identify the collector, whatever their order")
    void beanNames_identifyTheCollector() {
        assertThat(RunningCollector.fromBeanNames(List.of("PS MarkSweep", "PS Scavenge")))
                .isEqualTo(RunningCollector.PARALLEL);
        assertThat(RunningCollector.fromBeanNames(
                        List.of("G1 Young Generation", "G1 Concurrent GC", "G1 Old Generation")))
                .isEqualTo(RunningCollector.G1);
        assertThatIllegalArgumentException().isThrownBy(() -> RunningCollector.fromBeanNames(List.of("CMS")));
    }

    @Test
    @DisplayName("M09 §4 · the test JVM reports the collector it runs")
    void current_namesTheTestJvmCollector() {
        assertThat(RunningCollector.current()).isNotNull();
    }
}
