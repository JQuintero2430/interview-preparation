package dev.interview.jvm.m10.s08;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.IntStream;

// The dominator tree of a HeapGraph and the retained size of every object. Object x dominates y when every path from
// the GC roots to y passes through x; the retained set of x is everything x dominates, and its retained size is the
// sum of their shallow sizes: the memory a collection would free if x became unreachable. A virtual "super root"
// points at every GC root, so the graph has one start node. Immediate dominators are computed iteratively over strong
// references only: visit the nodes in reverse postorder, give each the nearest common dominator of its already
// processed predecessors, and repeat until nothing changes. DominatorTreeTest checks the result against the definition.
public final class DominatorTree {

    private static final int UNDEFINED = -1;

    private final HeapGraph graph;
    private final int superRoot;
    private final int[] order; // reachable nodes in reverse postorder, super root first
    private final int[] position; // index of each node in order, UNDEFINED if unreachable
    private final int[] idom;
    private final long[] retained;

    private DominatorTree(HeapGraph graph) {
        this.graph = graph;
        this.superRoot = graph.size();
        this.order = reversePostorder();
        this.position = positions();
        this.idom = immediateDominators(predecessors());
        this.retained = retainedSizes();
    }

    public static DominatorTree of(HeapGraph graph) {
        return new DominatorTree(graph);
    }

    public boolean isReachable(int object) {
        return position[object] != UNDEFINED;
    }

    // Empty for an unreachable object and for a top-level object (one that no single other object dominates).
    public OptionalInt immediateDominator(int object) {
        if (!isReachable(object) || idom[object] == superRoot) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(idom[object]);
    }

    public long retainedSize(int object) {
        return isReachable(object) ? retained[object] : 0;
    }

    // The children of the super root, biggest retained size first: where a leak-suspect report starts.
    public List<Integer> topLevel() {
        return IntStream.range(0, graph.size())
                .filter(this::isReachable)
                .filter(object -> idom[object] == superRoot)
                .boxed()
                .sorted(Comparator.comparingLong(this::retainedSize).reversed())
                .toList();
    }

    private List<Integer> successors(int node) {
        return node == superRoot ? List.copyOf(graph.roots()) : graph.strongReferents(node);
    }

    private int[] reversePostorder() {
        var postorder = new ArrayList<Integer>();
        var visited = new boolean[superRoot + 1];
        depthFirst(superRoot, visited, postorder);
        return postorder.reversed().stream().mapToInt(Integer::intValue).toArray();
    }

    // Iterative depth-first search, so a long reference chain cannot overflow the stack.
    private void depthFirst(int start, boolean[] visited, List<Integer> postorder) {
        var stack = new ArrayList<int[]>(); // {node, index of the next successor to visit}
        visited[start] = true;
        stack.add(new int[] {start, 0});
        while (!stack.isEmpty()) {
            int[] top = stack.getLast();
            List<Integer> next = successors(top[0]);
            if (top[1] == next.size()) {
                postorder.add(top[0]);
                stack.removeLast();
            } else {
                int child = next.get(top[1]++);
                if (!visited[child]) {
                    visited[child] = true;
                    stack.add(new int[] {child, 0});
                }
            }
        }
    }

    private int[] positions() {
        int[] result = new int[superRoot + 1];
        Arrays.fill(result, UNDEFINED);
        for (int i = 0; i < order.length; i++) {
            result[order[i]] = i;
        }
        return result;
    }

    private List<List<Integer>> predecessors() {
        var result = new ArrayList<List<Integer>>();
        for (int i = 0; i <= superRoot; i++) {
            result.add(new ArrayList<>());
        }
        for (int node : order) {
            for (int child : successors(node)) {
                result.get(child).add(node);
            }
        }
        return result;
    }

    private int[] immediateDominators(List<List<Integer>> predecessors) {
        int[] result = new int[superRoot + 1];
        Arrays.fill(result, UNDEFINED);
        result[superRoot] = superRoot;
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 1; i < order.length; i++) {
                int node = order[i];
                int candidate = meetOfProcessed(predecessors.get(node), result);
                if (result[node] != candidate) {
                    result[node] = candidate;
                    changed = true;
                }
            }
        }
        return result;
    }

    // The nearest common dominator of every predecessor that already has one.
    private int meetOfProcessed(List<Integer> predecessors, int[] dominators) {
        int meet = UNDEFINED;
        for (int predecessor : predecessors) {
            if (dominators[predecessor] != UNDEFINED) {
                meet = meet == UNDEFINED ? predecessor : intersect(predecessor, meet, dominators);
            }
        }
        return meet;
    }

    // Walks both fingers up the current tree until they meet; a later position in reverse postorder is deeper.
    private int intersect(int first, int second, int[] dominators) {
        int a = first;
        int b = second;
        while (a != b) {
            while (position[a] > position[b]) {
                a = dominators[a];
            }
            while (position[b] > position[a]) {
                b = dominators[b];
            }
        }
        return a;
    }

    // Children come after their immediate dominator in reverse postorder, so one backward pass adds each subtree up.
    private long[] retainedSizes() {
        long[] result = new long[superRoot + 1];
        for (int i = order.length - 1; i > 0; i--) {
            int node = order[i];
            result[node] += graph.shallowSize(node);
            result[idom[node]] += result[node];
        }
        return result;
    }
}
