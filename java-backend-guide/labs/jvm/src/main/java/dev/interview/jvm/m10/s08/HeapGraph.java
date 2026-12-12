package dev.interview.jvm.m10.s08;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

// A model of what a heap dump contains: objects (a label and a shallow size each), the references between them, and
// the GC roots. It is a teaching model, like 09 §3's TriColorMarking, not an HPROF reader. Weak references are kept
// as edges but never followed, because a collector does not follow them to decide reachability (09 §7).
public final class HeapGraph {

    private final List<String> labels = new ArrayList<>();
    private final List<Long> shallowSizes = new ArrayList<>();
    private final List<List<Integer>> strongEdges = new ArrayList<>();
    private final List<List<Integer>> weakEdges = new ArrayList<>();
    private final Set<Integer> roots = new LinkedHashSet<>();

    // Adds an object and returns its id.
    public int add(String label, long shallowSize) {
        labels.add(label);
        shallowSizes.add(shallowSize);
        strongEdges.add(new ArrayList<>());
        weakEdges.add(new ArrayList<>());
        return labels.size() - 1;
    }

    public HeapGraph root(int object) {
        roots.add(object);
        return this;
    }

    public HeapGraph ref(int from, int to) {
        strongEdges.get(from).add(to);
        return this;
    }

    public HeapGraph weakRef(int from, int to) {
        weakEdges.get(from).add(to);
        return this;
    }

    public int size() {
        return labels.size();
    }

    public String label(int object) {
        return labels.get(object);
    }

    public long shallowSize(int object) {
        return shallowSizes.get(object);
    }

    public Set<Integer> roots() {
        return Collections.unmodifiableSet(roots);
    }

    public List<Integer> strongReferents(int object) {
        return Collections.unmodifiableList(strongEdges.get(object));
    }

    // The shortest chain of strong references from any GC root to the object, root first: what a heap analyser's
    // "path to GC roots, excluding weak references" shows. Empty when only weak references (or nothing) reach it.
    public Optional<List<Integer>> pathFromRoots(int target) {
        int[] parent = new int[size()];
        Arrays.fill(parent, -2);
        var queue = new ArrayDeque<Integer>();
        for (int root : roots) {
            parent[root] = -1;
            queue.add(root);
        }
        while (!queue.isEmpty()) {
            int object = queue.poll();
            if (object == target) {
                return Optional.of(chain(parent, target));
            }
            enqueueUnseen(object, parent, queue);
        }
        return Optional.empty();
    }

    private void enqueueUnseen(int object, int[] parent, ArrayDeque<Integer> queue) {
        for (int next : strongEdges.get(object)) {
            if (parent[next] == -2) {
                parent[next] = object;
                queue.add(next);
            }
        }
    }

    private static List<Integer> chain(int[] parent, int target) {
        var path = new ArrayList<Integer>();
        for (int at = target; at != -1; at = parent[at]) {
            path.addFirst(at);
        }
        return path;
    }
}
