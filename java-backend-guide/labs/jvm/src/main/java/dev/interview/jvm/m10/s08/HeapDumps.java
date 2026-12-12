package dev.interview.jvm.m10.s08;

import com.sun.management.HotSpotDiagnosticMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;

// Takes a heap dump of the running JVM from inside it, the way an admin endpoint or a watchdog would. The file name
// is unique (pid and timestamp) because dumpHeap refuses an existing file, and it ends in ".hprof" because dumpHeap
// refuses any other suffix. live=true runs a full collection first and writes only reachable objects; live=false
// writes everything still in the heap, garbage included. The dump is written by the JVM itself, into its own file
// system, and every application thread waits while it runs.
public final class HeapDumps {

    private static final HotSpotDiagnosticMXBean DIAGNOSTIC =
            ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);

    private HeapDumps() {}

    public static Path dump(Path directory, String prefix, boolean live) throws IOException {
        long pid = ProcessHandle.current().pid();
        Path file = directory.resolve("%s-%d-%d.hprof".formatted(prefix, pid, System.currentTimeMillis()));
        DIAGNOSTIC.dumpHeap(file.toString(), live);
        return file;
    }
}
