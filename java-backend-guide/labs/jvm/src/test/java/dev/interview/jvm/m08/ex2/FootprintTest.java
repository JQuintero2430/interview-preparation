package dev.interview.jvm.m08.ex2;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m08.ex2.Footprint.Part;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// The walk itself, in-process, with a fake sizer that charges 10 bytes per object (the root 100), so the counts are
// easy to read. The graphs hold no JDK objects whose fields the walk would read: the test JVM has no --add-opens.
// The real sizes, from Instrumentation in child JVMs, are in CacheEntrySizeTest.
class FootprintTest {

    private static final String SHARED = "shared-constant";

    record Leaf(long value) {}

    record Node(Leaf first, Leaf second, String label, Class<?> type, Object[] more) {}

    private static long fakeSize(Object object) {
        return object instanceof Node ? 100 : 10;
    }

    @Test
    @DisplayName("Ex08.2 · (1) Footprint counts each reachable object once and reports shallow and retained size")
    void countsEachObjectOnce() {
        Leaf leaf = new Leaf(7);
        Node root = new Node(leaf, leaf, null, null, new Object[] {leaf, new Leaf(8), null});

        Footprint footprint = Footprint.of(root, object -> false, FootprintTest::fakeSize);

        // Node 100 + one Leaf for both fields and the array slot 10 + the Object[] 10 + the second Leaf 10; null
        // fields and slots cost nothing.
        assertThat(footprint.shallowBytes()).isEqualTo(100);
        assertThat(footprint.retainedBytes()).isEqualTo(130);
        assertThat(footprint.parts())
                .extracting(Part::type)
                .filteredOn(Leaf.class::equals)
                .hasSize(2);
        assertThat(footprint.parts())
                .filteredOn(part -> part.type() == Object[].class)
                .extracting(Part::arrayLength)
                .containsExactly(3);
    }

    @Test
    @DisplayName("Ex08.2 · (1) Footprint stops at shared constants and at Class objects")
    void stopsAtSharedConstantsAndClasses() {
        Node root = new Node(new Leaf(1), null, SHARED, String.class, new Object[0]);

        Footprint footprint = Footprint.of(root, object -> object == SHARED, FootprintTest::fakeSize);

        assertThat(footprint.parts())
                .extracting(Part::type)
                .containsExactlyInAnyOrderElementsOf(List.of(Node.class, Leaf.class, Object[].class));
        assertThat(footprint.retainedBytes()).isEqualTo(120);
    }
}
