package dev.interview.jvm.m09.s06;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;

// A teaching model of a load barrier with colored references and self-healing, the idea behind ZGC (not HotSpot's
// encoding: real colors are metadata bits inside the 64-bit pointer, and the slow path is C++ inside the JVM).
// A reference whose color is not the current "good" color may point at an object that has since moved; the
// barrier looks the address up in the forwarding table, writes the corrected reference back into the field with a
// compare-and-set, and returns it. The next load of the same field then sees the good color and takes the fast path.
public final class LoadBarrierModel {

    public record Ref(long address, int color) {}

    private volatile int goodColor;
    private volatile Map<Long, Long> forwarding = Map.of();
    private final AtomicLong slowPaths = new AtomicLong();

    // New objects get the current good color: loading them never needs the slow path in this phase.
    public Ref allocate(long address) {
        return new Ref(address, goodColor);
    }

    // The barrier: what the JIT inserts after every load of a reference from a heap field.
    public Ref load(AtomicReferenceArray<Ref> fields, int index) {
        Ref ref = fields.get(index);
        if (ref == null || ref.color() == goodColor) {
            return ref; // fast path: one comparison
        }
        return heal(fields, index, ref);
    }

    // A collector phase change: objects in the relocation set move, and every existing reference becomes suspect.
    public void startRelocation(Map<Long, Long> movedFromTo) {
        forwarding = Map.copyOf(movedFromTo);
        goodColor = goodColor + 1; // single writer: the collector
    }

    public long slowPaths() {
        return slowPaths.get();
    }

    private Ref heal(AtomicReferenceArray<Ref> fields, int index, Ref stale) {
        slowPaths.incrementAndGet();
        Ref healed = new Ref(forwarding.getOrDefault(stale.address(), stale.address()), goodColor);
        if (fields.compareAndSet(index, stale, healed)) {
            return healed;
        }
        return fields.get(index); // another thread healed it first, or the application stored a new reference
    }
}
