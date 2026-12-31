package dev.interview.concurrency.m13.s11;

import java.util.List;
import java.util.Objects;

// The values of several context slots, read on one thread and installed around a task on another.
public final class CapturedContext {

    private final List<Entry<?>> entries;

    private CapturedContext(List<Entry<?>> entries) {
        this.entries = entries;
    }

    // Runs on the submitting thread: every slot is read now, before the task is handed off.
    public static CapturedContext capture(List<? extends ContextSlot<?>> slots) {
        return new CapturedContext(slots.stream().<Entry<?>>map(Entry::of).toList());
    }

    // The wrapper installs the captured values, runs the task, then puts back what the running thread had before.
    public Runnable wrap(Runnable task) {
        Objects.requireNonNull(task, "task");
        return () -> {
            List<Entry<?>> previous =
                    entries.stream().<Entry<?>>map(Entry::install).toList();
            try {
                task.run();
            } finally {
                previous.forEach(Entry::reinstate);
            }
        };
    }

    private record Entry<T>(ContextSlot<T> slot, T value) {

        static <T> Entry<T> of(ContextSlot<T> slot) {
            return new Entry<>(slot, slot.get());
        }

        Entry<T> install() {
            Entry<T> previous = of(slot);
            slot.set(value);
            return previous;
        }

        void reinstate() {
            slot.set(value);
        }
    }
}
