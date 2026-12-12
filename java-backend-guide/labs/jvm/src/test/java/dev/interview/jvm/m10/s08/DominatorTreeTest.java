package dev.interview.jvm.m10.s08;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayDeque;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// R1 (model): dominators and retained sizes on §8's session-cache graph, and the tree checked against the definition
// itself (x dominates y iff y becomes unreachable when x is removed) on every pair of objects.
class DominatorTreeTest {

    private final SessionCacheHeap heap = SessionCacheHeap.build();
    private final DominatorTree tree = DominatorTree.of(heap.graph());

    @Test
    @DisplayName("M10 §8 · retained size: a small object that holds a large array dominates it")
    void smallObjectRetainsLargeArray() {
        assertThat(heap.graph().shallowSize(heap.session1())).isEqualTo(24);
        assertThat(tree.immediateDominator(heap.payload1())).isEqualTo(OptionalInt.of(heap.session1()));
        assertThat(tree.retainedSize(heap.session1())).isEqualTo(10_024);
    }

    @Test
    @DisplayName("M10 §8 · retained sizes of the cache chain add up the subtree each object dominates")
    void retainedSizesOfTheChain() {
        assertThat(tree.retainedSize(heap.node1())).isEqualTo(10_056);
        assertThat(tree.retainedSize(heap.table())).isEqualTo(10_168);
        assertThat(tree.retainedSize(heap.map())).isEqualTo(10_216);
        assertThat(tree.retainedSize(heap.registry())).isEqualTo(10_232);
        // Node #2 retains only itself: the thread also reaches Session #2
        assertThat(tree.retainedSize(heap.node2())).isEqualTo(32);
    }

    @Test
    @DisplayName("M10 §8 · an object reachable from two roots belongs to neither: it is top-level")
    void sharedObjectIsTopLevel() {
        assertThat(tree.immediateDominator(heap.session2())).isEmpty();
        assertThat(tree.topLevel()).containsExactly(heap.registry(), heap.session2(), heap.thread());
        assertThat(tree.retainedSize(heap.session2())).isEqualTo(10_024);
    }

    @Test
    @DisplayName("M10 §8 · the path to GC roots of a payload names the chain that keeps it alive")
    void pathToRoots() {
        assertThat(heap.graph().pathFromRoots(heap.payload1()))
                .contains(List.of(
                        heap.registry(), heap.map(), heap.table(), heap.node1(), heap.session1(), heap.payload1()));
    }

    @Test
    @DisplayName("M10 §8 · an object reached only through a weak reference has no path and retains nothing")
    void weakOnlyIsUnreachable() {
        var graph = new HeapGraph();
        int cache = graph.add("WeakHashMap", 48);
        int key = graph.add("Key", 16);
        graph.root(cache).weakRef(cache, key);

        var weakTree = DominatorTree.of(graph);

        assertThat(graph.pathFromRoots(key)).isEmpty();
        assertThat(weakTree.isReachable(key)).isFalse();
        assertThat(weakTree.retainedSize(cache)).isEqualTo(48);
    }

    @Test
    @DisplayName("M10 §8 · the tree matches the definition: x dominates y iff removing x cuts y off from the roots")
    void treeMatchesDefinition() {
        HeapGraph graph = heap.graph();
        for (int x = 0; x < graph.size(); x++) {
            for (int y = 0; y < graph.size(); y++) {
                if (x != y) {
                    assertThat(dominatesInTree(x, y))
                            .as("%s dominates %s", graph.label(x), graph.label(y))
                            .isEqualTo(!reachableWithout(graph, x, y));
                }
            }
        }
    }

    private boolean dominatesInTree(int x, int y) {
        OptionalInt up = tree.immediateDominator(y);
        while (up.isPresent()) {
            if (up.getAsInt() == x) {
                return true;
            }
            up = tree.immediateDominator(up.getAsInt());
        }
        return false;
    }

    private static boolean reachableWithout(HeapGraph graph, int removed, int target) {
        var seen = new boolean[graph.size()];
        var queue = new ArrayDeque<Integer>();
        graph.roots().stream().filter(r -> r != removed).forEach(r -> {
            seen[r] = true;
            queue.add(r);
        });
        while (!queue.isEmpty()) {
            for (int next : graph.strongReferents(queue.poll())) {
                if (next != removed && !seen[next]) {
                    seen[next] = true;
                    queue.add(next);
                }
            }
        }
        return seen[target];
    }
}
