package dev.interview.jvm.m08.s04;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// The deadlock happens in a child JVM that reports the two stuck threads and ends itself (M08 plan §1).
class ClassInitDeadlockTest {

    @Test
    @DisplayName("M08 §4 · two classes whose initializers use each other from two threads deadlock; the thread dump"
            + " names the class each waits for, both threads are RUNNABLE, and findDeadlockedThreads reports none")
    void crossInitializers_deadlockAcrossTwoThreads() throws Exception {
        ChildJvm.Result result = ChildJvm.run(ClassInitDeadlock.class.getName(), List.of(), List.of());

        assertThat(result.exitCode()).as("child output: %s", result.lines()).isZero();
        assertThat(result.lines())
                .anySatisfy(line -> assertThat(line).startsWith("init-left alive=true state=RUNNABLE"))
                .anySatisfy(line -> assertThat(line).startsWith("init-right alive=true state=RUNNABLE"))
                .noneMatch(line -> line.matches("-?\\d+")) // neither initializer finished, so nothing printed
                .contains("findDeadlockedThreads=0") // a class-initialization wait is not a monitor deadlock
                .contains("dump:    java.lang.Thread.State: RUNNABLE")
                .anySatisfy(line -> assertThat(line)
                        .contains("waiting on the Class initialization monitor for")
                        .contains("ClassInitDeadlock$Right"))
                .anySatisfy(line -> assertThat(line)
                        .contains("waiting on the Class initialization monitor for")
                        .contains("ClassInitDeadlock$Left"));
        result.lines().forEach(line -> System.out.println("M08 §4 observation: " + line));
    }
}
