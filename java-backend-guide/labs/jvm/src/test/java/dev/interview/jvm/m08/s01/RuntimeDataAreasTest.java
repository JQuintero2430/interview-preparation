package dev.interview.jvm.m08.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m08.s01.JvmMemoryAreas.Area;
import dev.interview.jvm.m08.s01.JvmMemoryAreas.Kind;
import dev.interview.jvm.support.InMemoryCompiler;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RuntimeDataAreasTest {

    private static final String UNASSIGNED_LOCAL = """
            class Counter {
                int count; // a field: default value 0

                int next() {
                    int step; // a local: no default value
                    return count + step;
                }
            }
            """;

    private static List<String> namesOf(List<Area> areas) {
        return areas.stream().map(Area::name).toList();
    }

    @Test
    @DisplayName("M08 §1 · the non-heap pools include Metaspace, Compressed Class Space and the code heap segments")
    void nonHeapPools_nameMetaspaceClassSpaceAndCodeHeaps() {
        List<Area> nonHeap = JvmMemoryAreas.ofKind(JvmMemoryAreas.snapshot(), Kind.NON_HEAP);

        assertThat(namesOf(nonHeap))
                .contains(
                        "Metaspace",
                        "Compressed Class Space",
                        "CodeHeap 'non-nmethods'",
                        "CodeHeap 'profiled nmethods'",
                        "CodeHeap 'non-profiled nmethods'");
        assertThat(nonHeap)
                .filteredOn(area -> area.name().equals("Metaspace"))
                .singleElement()
                .satisfies(metaspace -> assertThat(metaspace.maxBytes()).isEqualTo(-1));
    }

    @Test
    @DisplayName("M08 §1 · the heap pools and the direct and mapped buffer pools are reported apart")
    void heapAndBufferPools_areSeparateAreas() {
        List<Area> areas = JvmMemoryAreas.snapshot();

        assertThat(JvmMemoryAreas.ofKind(areas, Kind.HEAP)).isNotEmpty();
        assertThat(namesOf(JvmMemoryAreas.ofKind(areas, Kind.BUFFER_POOL))).contains("direct", "mapped");
    }

    @Test
    @DisplayName("M08 §1 · an object created in a method outlives the method's frame")
    void objectCreatedInMethod_outlivesItsFrame() {
        FrameAndHeap frames = new FrameAndHeap();
        assertThat(frames.calls()).isZero();

        List<String> first = frames.collect("a", "b");
        List<String> second = frames.collect("c", "d");

        assertThat(first).containsExactly("a", "b");
        assertThat(second).containsExactly("c", "d").isNotSameAs(first);
        assertThat(frames.calls()).isEqualTo(2);
    }

    @Test
    @DisplayName("M08 §1 · a local must be assigned before use, while a field has a default value")
    void unassignedLocal_doesNotCompile() {
        var result = InMemoryCompiler.compile(Map.of("Counter", UNASSIGNED_LOCAL), "--release", "25");

        assertThat(result.success()).isFalse();
        assertThat(result.errorCodes()).containsExactly("compiler.err.var.might.not.have.been.initialized");
    }
}
