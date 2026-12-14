package dev.interview.jvm.m10.s10;

import dev.interview.jvm.m10.support.RunningJvm;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

// Child main: registers a shutdown hook that prints a line, says it is ready, then waits to be signalled. The test
// sends SIGKILL (what the kernel's OOM killer sends) or SIGTERM (what an orchestrator sends first on a normal stop)
// and checks the exit code and whether the hook ran.
public final class ShutdownHookProbe {

    static final String HOOK_LINE = "shutdown hook ran";

    private ShutdownHookProbe() {}

    public static void main(String[] args) {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println(HOOK_LINE)));
        System.out.println(RunningJvm.READY);
        LockSupport.parkNanos(TimeUnit.MINUTES.toNanos(5));
    }
}
