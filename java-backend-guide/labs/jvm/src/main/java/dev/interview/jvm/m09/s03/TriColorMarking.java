package dev.interview.jvm.m09.s03;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

// A model of concurrent marking, not HotSpot code: objects are names, fields are named references, and the
// marker advances one grey object per step() so a test can interleave mutator stores between steps.
public final class TriColorMarking {

    public enum Color {
        WHITE,
        GREY,
        BLACK
    }

    public enum Barrier {
        NONE,
        SATB,
        INCREMENTAL_UPDATE
    }

    private final Map<String, Map<String, String>> heap = new LinkedHashMap<>();
    private final Map<String, Color> colors = new HashMap<>();
    private final Deque<String> greyObjects = new ArrayDeque<>();
    private final Set<String> roots = new HashSet<>();
    private final Barrier barrier;
    private boolean marking;

    public TriColorMarking(Barrier barrier) {
        this.barrier = barrier;
    }

    // Builds the heap before marking starts: no barrier runs.
    public TriColorMarking link(String holder, String field, String target) {
        object(holder).put(field, target);
        object(target);
        return this;
    }

    public void startMarking(String... rootNames) {
        roots.addAll(Set.of(rootNames));
        heap.keySet().forEach(name -> colors.put(name, Color.WHITE));
        roots.forEach(this::shade);
        marking = true;
    }

    // Scans one grey object: shades its white targets grey, then turns it black. False when nothing is grey.
    public boolean step() {
        String scanned = greyObjects.poll();
        if (scanned == null) {
            return false;
        }
        heap.get(scanned).values().forEach(this::shade);
        colors.put(scanned, Color.BLACK);
        return true;
    }

    // The application's reference store, with the barrier the collector asked the JIT to emit around it.
    public void store(String holder, String field, String target) {
        if (marking && barrier == Barrier.SATB) {
            shade(heap.get(holder).get(field)); // pre-write: keep the value about to be overwritten
        }
        object(holder).put(field, target);
        if (marking && barrier == Barrier.INCREMENTAL_UPDATE && colors.get(holder) == Color.BLACK) {
            regrey(holder); // post-write: the holder must be scanned again
        }
    }

    public Set<String> finishMarking() {
        while (step()) {
            // drain the grey set
        }
        marking = false;
        Set<String> marked = new HashSet<>();
        colors.forEach((name, color) -> {
            if (color == Color.BLACK) {
                marked.add(name);
            }
        });
        return marked;
    }

    public Color color(String name) {
        return colors.getOrDefault(name, Color.WHITE);
    }

    // The truth the marker must not miss: everything reachable from the roots in the heap as it is now.
    public Set<String> reachableNow() {
        Set<String> reached = new HashSet<>();
        Deque<String> pending = new ArrayDeque<>(roots);
        while (!pending.isEmpty()) {
            String name = pending.pop();
            if (reached.add(name)) {
                heap.get(name).values().stream().filter(Objects::nonNull).forEach(pending::push);
            }
        }
        return reached;
    }

    private Map<String, String> object(String name) {
        return heap.computeIfAbsent(name, ignored -> new LinkedHashMap<>());
    }

    private void shade(String name) {
        if (name != null && color(name) == Color.WHITE) {
            colors.put(name, Color.GREY);
            greyObjects.add(name);
        }
    }

    private void regrey(String name) {
        colors.put(name, Color.GREY);
        greyObjects.add(name);
    }
}
