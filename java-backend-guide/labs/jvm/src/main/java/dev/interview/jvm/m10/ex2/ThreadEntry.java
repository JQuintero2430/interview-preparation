package dev.interview.jvm.m10.ex2;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;

// One thread of a dump. Java threads carry a Java id ("#30"), a Thread.State and a stack; the JVM's own threads
// ("VM Thread", "GC Thread#0") carry only a name, a nid and a CPU time.
// held: the monitors the thread holds (its "- locked" lines, minus a monitor it released inside Object.wait()) and,
// in a dump taken with -l, its "Locked ownable synchronizers".
// blockedOn: the lock the thread is trying to acquire ("waiting to lock", "waiting to re-lock in wait()",
// "parking to wait for"); a thread inside Object.wait() waits for a notification, not for a lock, so it has none.
public record ThreadEntry(
        String name,
        OptionalLong javaId,
        long nid,
        OptionalDouble cpuMillis,
        Optional<Thread.State> state,
        List<Frame> frames,
        List<LockRef> held,
        Optional<LockRef> blockedOn) {

    public ThreadEntry {
        frames = List.copyOf(frames);
        held = List.copyOf(held);
    }

    public boolean isJavaThread() {
        return javaId.isPresent();
    }

    public Optional<Frame> topFrame() {
        return frames.stream().findFirst();
    }
}
