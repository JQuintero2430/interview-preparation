package dev.interview.jvm.m09.s03;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

// A model heap of equal slots, not HotSpot code. Objects occupy contiguous runs of slots; each reclamation
// method returns the number of slots it had to visit or copy, the model's measure of collector work.
public final class SlotHeap {

    private final String[] slots;
    private final Map<String, Integer> sizes = new LinkedHashMap<>();
    private int top; // bump pointer: everything at and above it is free (valid after compact or evacuate)

    public SlotHeap(int capacity) {
        this.slots = new String[capacity];
    }

    // First-fit allocation into a free run, as a free-list allocator would do after a sweep.
    public boolean allocate(String id, int size) {
        int start = findFreeRun(size);
        if (start < 0) {
            return false;
        }
        Arrays.fill(slots, start, start + size, id);
        sizes.put(id, size);
        top = Math.max(top, start + size);
        return true;
    }

    // Mark-sweep: frees the slots of dead objects in place. Visits every slot of the heap.
    public int sweep(Set<String> live) {
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] != null && !live.contains(slots[i])) {
                sizes.remove(slots[i]);
                slots[i] = null;
            }
        }
        return slots.length;
    }

    // Mark-compact: slides live objects to the bottom in address order. Returns each object's new address
    // (the forwarding table a real collector would keep in headers or a side table).
    public Map<String, Integer> compact(Set<String> live) {
        Map<String, Integer> forwarding = new LinkedHashMap<>();
        int destination = 0;
        for (String id : idsInAddressOrder()) {
            if (live.contains(id)) {
                forwarding.put(id, destination);
                destination += sizes.get(id);
            } else {
                sizes.remove(id);
            }
        }
        rebuild(forwarding);
        return forwarding;
    }

    // Copying: copies only the live objects into an empty to-space with a bump pointer. Returns slots copied.
    public int evacuateTo(SlotHeap toSpace, Set<String> live) {
        int copied = 0;
        for (String id : idsInAddressOrder()) {
            if (live.contains(id)) {
                toSpace.bump(id, sizes.get(id));
                copied += sizes.get(id);
            }
        }
        Arrays.fill(slots, null);
        sizes.clear();
        top = 0;
        return copied;
    }

    public int freeSlots() {
        return (int) Arrays.stream(slots).filter(slot -> slot == null).count();
    }

    public int largestFreeRun() {
        int largest = 0;
        int run = 0;
        for (String slot : slots) {
            run = slot == null ? run + 1 : 0;
            largest = Math.max(largest, run);
        }
        return largest;
    }

    public int addressOf(String id) {
        return Arrays.asList(slots).indexOf(id);
    }

    public int bumpPointer() {
        return top;
    }

    private void bump(String id, int size) {
        Arrays.fill(slots, top, top + size, id);
        sizes.put(id, size);
        top += size;
    }

    private int findFreeRun(int size) {
        int run = 0;
        for (int i = 0; i < slots.length; i++) {
            run = slots[i] == null ? run + 1 : 0;
            if (run == size) {
                return i - size + 1;
            }
        }
        return -1;
    }

    private Iterable<String> idsInAddressOrder() {
        return Arrays.stream(slots).filter(slot -> slot != null).distinct().toList();
    }

    private void rebuild(Map<String, Integer> forwarding) {
        Arrays.fill(slots, null);
        top = 0;
        forwarding.forEach((id, address) -> {
            Arrays.fill(slots, address, address + sizes.get(id), id);
            top = address + sizes.get(id);
        });
    }
}
