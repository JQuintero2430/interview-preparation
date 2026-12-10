package dev.interview.jvm.m09.ex1;

import java.util.Optional;

// One pause line. HotSpot prints it when the pause ends, so uptimeSeconds is the end of the pause.
// cause is empty for Remark and Cleanup, which print none; evacuationFailure holds the reason G1 printed
// ("Allocation", "Pinned" or both) when a young pause could not evacuate everything.
public record Pause(
        int gcId,
        PauseKind kind,
        String cause,
        Optional<String> evacuationFailure,
        double uptimeSeconds,
        long beforeMb,
        long afterMb,
        long capacityMb,
        double millis) {

    public double startSeconds() {
        return uptimeSeconds - millis / 1000;
    }
}
