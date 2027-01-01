package dev.interview.concurrency.m13.ex2;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// Test-side PageObserver (Ex13.2): records every stage with the name of the thread that ran it, and every
// degradation, in order.
final class RecordingObserver implements PageObserver {

    record StageRun(String stage, String thread) {}

    record Degraded(String productId, Degradation degradation) {}

    private final List<StageRun> stages = new CopyOnWriteArrayList<>();
    private final List<Degraded> degraded = new CopyOnWriteArrayList<>();

    @Override
    public void stageRan(String stage, Thread thread) {
        stages.add(new StageRun(stage, thread.getName()));
    }

    @Override
    public void degraded(String productId, Degradation degradation) {
        degraded.add(new Degraded(productId, degradation));
    }

    List<StageRun> stages() {
        return List.copyOf(stages);
    }

    List<Degraded> degraded() {
        return List.copyOf(degraded);
    }
}
