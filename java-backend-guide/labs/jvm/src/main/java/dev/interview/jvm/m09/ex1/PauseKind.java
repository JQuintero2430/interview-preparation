package dev.interview.jvm.m09.ex1;

import java.util.Arrays;
import java.util.Optional;

// The pause titles G1 prints in JDK 25, after "Pause ": four young kinds, the two pauses of a concurrent
// cycle, and the full collection.
public enum PauseKind {
    YOUNG_NORMAL("Young (Normal)"),
    YOUNG_CONCURRENT_START("Young (Concurrent Start)"),
    YOUNG_PREPARE_MIXED("Young (Prepare Mixed)"),
    YOUNG_MIXED("Young (Mixed)"),
    REMARK("Remark"),
    CLEANUP("Cleanup"),
    FULL("Full");

    private final String title;

    PauseKind(String title) {
        this.title = title;
    }

    public String title() {
        return title;
    }

    public boolean isYoung() {
        return title.startsWith("Young");
    }

    static Optional<PauseKind> fromTitle(String title) {
        return Arrays.stream(values()).filter(kind -> kind.title.equals(title)).findFirst();
    }
}
