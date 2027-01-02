package dev.interview.concurrency.m13.ex3;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// A ProgressStore that remembers every save (Ex13.3 tests) and checks each one at the moment it happens: a saved value
// v is a violation unless the storage already holds every chunk from 0 to v.
final class MemoryProgressStore implements ProgressStore {

    private final FakeStorage storage;
    private final List<Long> saves = new CopyOnWriteArrayList<>();
    private final List<Long> violations = new CopyOnWriteArrayList<>();

    MemoryProgressStore(FakeStorage storage) {
        this.storage = storage;
    }

    @Override
    public long lastContiguous() {
        return saves.isEmpty() ? NOTHING : saves.getLast();
    }

    @Override
    public void save(long lastContiguous) {
        if (!storage.hasAllUpTo(lastContiguous)) {
            violations.add(lastContiguous);
        }
        saves.add(lastContiguous);
    }

    List<Long> saves() {
        return List.copyOf(saves);
    }

    List<Long> violations() {
        return List.copyOf(violations);
    }
}
