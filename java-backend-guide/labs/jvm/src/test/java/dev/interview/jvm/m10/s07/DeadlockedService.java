package dev.interview.jvm.m10.s07;

import dev.interview.jvm.m10.support.RunningJvm;
import java.util.concurrent.TimeUnit;

// Child main for the jcmd tests: builds one deadlock (-Dm10.deadlock=monitors or locks), waits until both threads
// are stuck, prints the ready line and waits to be killed (RunningJvm.close()). The cap only ends an orphan.
public final class DeadlockedService {

    static final String KIND = "m10.deadlock";

    private DeadlockedService() {}

    public static void main(String[] args) throws InterruptedException {
        boolean locks = "locks".equals(System.getProperty(KIND));
        Deadlocks.Pair pair = locks ? Deadlocks.onReentrantLocks() : Deadlocks.onMonitors();
        Thread.State stuck = locks ? Thread.State.WAITING : Thread.State.BLOCKED;
        ThreadStates.await(pair.first(), stuck);
        ThreadStates.await(pair.second(), stuck);
        System.out.println(RunningJvm.READY);
        TimeUnit.MINUTES.sleep(5);
    }
}
