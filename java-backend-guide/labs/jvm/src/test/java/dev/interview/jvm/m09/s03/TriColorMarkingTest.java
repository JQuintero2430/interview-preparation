package dev.interview.jvm.m09.s03;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m09.s03.TriColorMarking.Barrier;
import dev.interview.jvm.m09.s03.TriColorMarking.Color;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

// Model tests: the interleaving is fixed on purpose, because the point is what each barrier does given the race.
class TriColorMarkingTest {

    // root A → B → C; the marker scans A, then the application moves the only path to C from B into A.
    private static TriColorMarking lostObjectRace(Barrier barrier) {
        var marking = new TriColorMarking(barrier).link("A", "x", "B").link("B", "y", "C");
        marking.startMarking("A");
        marking.step(); // A is black, B grey, C white
        marking.store("A", "z", "C"); // a white object stored into a black one
        marking.store("B", "y", null); // the last grey path to C is erased
        return marking;
    }

    @Test
    @DisplayName("M09 §3 · without a barrier, concurrent marking misses an object the application still reaches")
    void noBarrier_losesAReachableObject() {
        var marking = lostObjectRace(Barrier.NONE);

        Set<String> marked = marking.finishMarking();

        assertThat(marking.reachableNow()).contains("C");
        assertThat(marked).doesNotContain("C"); // a sweep would now free a live object
        assertThat(marking.color("C")).isEqualTo(Color.WHITE);
    }

    @ParameterizedTest
    @EnumSource(
            value = Barrier.class,
            names = {"SATB", "INCREMENTAL_UPDATE"})
    @DisplayName("M09 §3 · an SATB or incremental-update barrier keeps the moved object marked")
    void eitherBarrier_keepsTheObject(Barrier barrier) {
        var marking = lostObjectRace(barrier);

        Set<String> marked = marking.finishMarking();

        assertThat(marked).containsAll(marking.reachableNow()).contains("C");
    }

    @Test
    @DisplayName(
            "M09 §3 · SATB keeps an object that died during marking (floating garbage); incremental update does not")
    void satb_retainsFloatingGarbage() {
        Set<String> withSatb = unlinkDuringMarking(Barrier.SATB);
        Set<String> withIncrementalUpdate = unlinkDuringMarking(Barrier.INCREMENTAL_UPDATE);

        assertThat(withSatb).contains("B"); // unreachable since the store, still marked live this cycle
        assertThat(withIncrementalUpdate).doesNotContain("B");
    }

    private static Set<String> unlinkDuringMarking(Barrier barrier) {
        var marking = new TriColorMarking(barrier).link("A", "x", "B");
        marking.startMarking("A");
        marking.store("A", "x", null); // B becomes garbage before the marker reaches it
        Set<String> marked = marking.finishMarking();
        assertThat(marking.reachableNow()).doesNotContain("B");
        return marked;
    }
}
