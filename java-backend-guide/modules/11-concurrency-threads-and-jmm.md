# 11. Threads and the Java Memory Model

> **What this covers:** what a thread is and how Java creates, schedules, pauses and stops one, then the two problems every shared variable raises: atomicity (two threads interleaving inside a compound action) and visibility (one thread never seeing another's write). It teaches `synchronized`, `wait`/`notify`, the interruption protocol, the Java Memory Model's happens-before rules, `volatile`, safe publication and `final` fields, `ThreadLocal`, and how to choose a thread-safety strategy, from the first `new Thread` to the reasoning a senior interview expects.
> **Prerequisites:** [01. Java OOP fundamentals § 4. Classes, objects, references and pass-by-value](01-java-oop-fundamentals.md#4-classes-objects-references-and-pass-by-value), [08. JVM memory and class loading § 1. Runtime data areas: heap, stacks, Metaspace, code cache and native memory](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), [08. JVM memory and class loading § 2. Object layout: headers, compressed pointers and compact object headers](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers)
> **Leads to:** [12. Locks, atomics and concurrent collections](12-concurrency-locks-atomics-collections.md), [13. Executors and `CompletableFuture`](13-concurrency-executors-and-completablefuture.md), [14. Virtual threads](14-concurrency-virtual-threads.md), [15. Spring IoC and bean lifecycle](15-spring-ioc-and-bean-lifecycle.md)
> **Applies to:** Java 25 (JLS 25 chapter 17), HotSpot where a statement says so
> **Study time:** ~7 hours reading + ~4 hours exercises
> **Short on time:** [4. Interruption: cooperative cancellation and `InterruptedException`](#4-interruption-cooperative-cancellation-and-interruptedexception), [6. `synchronized`: monitors, intrinsic locks and reentrancy](#6-synchronized-monitors-intrinsic-locks-and-reentrancy), [8. The Java Memory Model: visibility, reordering and happens-before](#8-the-java-memory-model-visibility-reordering-and-happens-before), [10. Safe publication, `final` fields and double-checked locking](#10-safe-publication-final-fields-and-double-checked-locking), then [Q11.07](#q11-07), [Q11.09](#q11-09), [Q11.20](#q11-20), [Q11.22](#q11-22), [Q11.25](#q11-25) and the [Summary](#summary).
> **Labs:** [`labs/concurrency/`](../labs/concurrency/), package `dev.interview.concurrency.m11`. Run: `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn -q -f java-backend-guide/labs/pom.xml -pl concurrency -am verify`. Needs Docker: no.

## Contents

1. [Processes and threads, concurrency vs parallelism, and Amdahl's Law](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)
2. [Creating and starting threads: `Thread`, `Runnable`, `Callable`, daemons and priorities](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)
3. [Thread states and scheduling: `sleep`, `join` and `yield`](#3-thread-states-and-scheduling-sleep-join-and-yield)
4. [Interruption: cooperative cancellation and `InterruptedException`](#4-interruption-cooperative-cancellation-and-interruptedexception)
5. [Race conditions and atomicity: check-then-act and read-modify-write](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)
6. [`synchronized`: monitors, intrinsic locks and reentrancy](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)
7. [`wait`, `notify` and `notifyAll`: guarded blocks and spurious wake-ups](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)
8. [The Java Memory Model: visibility, reordering and happens-before](#8-the-java-memory-model-visibility-reordering-and-happens-before)
9. [`volatile`: visibility and ordering without atomicity](#9-volatile-visibility-and-ordering-without-atomicity)
10. [Safe publication, `final` fields and double-checked locking](#10-safe-publication-final-fields-and-double-checked-locking)
11. [`ThreadLocal`: per-thread state, leaks in pools and `InheritableThreadLocal`](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)
12. [Thread-safety strategies: confinement, immutability and synchronization](#12-thread-safety-strategies-confinement-immutability-and-synchronization)
- [Summary](#summary)
- [Question bank](#question-bank)
- [Hands-on exercises](#hands-on-exercises)
- [Check your understanding](#check-your-understanding)
- [Connections](#connections)

## 1. Processes and threads, concurrency vs parallelism, and Amdahl's Law
<!-- ledger: core-java-240-04-01, core-java-240-04-02, core-java-240-04-03, core-java-240-04-04, core-java-240-04-05, core-java-240-04-06, core-java-240-04-07, core-java-pdf-02-69, honeywell-optum-md-01-23, data-storage-md-01-18 -->
### The problem it solves

A reporting endpoint builds a monthly statement in 8 seconds on one thread. Most of that time goes into pricing 50,000 independent line items; the rest goes into loading the customer, merging the priced lines and writing the PDF. A developer splits the pricing across 32 threads on a 32-core machine and expects 8 / 32 = 0.25 s. The endpoint now takes just over a second. Nothing is broken: if 10% of the original run time cannot be split, no number of threads brings the run below that 10%, and with 32 threads the best possible speed-up is about 7.8, not 32 (computed below).

A second team has the opposite problem. Their service is slow under load, so they raise the request thread pool from 200 to 2,000 platform threads. Latency gets worse. Every one of those threads is an operating-system thread with its own stack, all of them compete for the same few cores, and all of them end up waiting for the same 20 database connections. More threads did not add any capacity; they added waiting.

Both stories come from not knowing what a thread is, what it shares with other threads, and what more threads can and cannot buy. This section gives the model the rest of the module builds on: what a process and a thread are, the difference between concurrency and parallelism, and the two laws that bound what adding threads can achieve.

### Mental model

Think of a restaurant. The **process** is the restaurant: one building, one pantry, one set of tools and one front door, separate from the restaurant next door. The **threads** are the cooks. Each cook has their own cutting board and their own place in the recipe they are following, but they all take ingredients from the same pantry and put plates on the same pass. Two cooks can work on the same order, and two cooks can reach for the same jar at the same moment: everything later in this module is about that moment.

One cook who starts the sauce, chops vegetables while it simmers, and comes back to stir is working **concurrently**: several dishes are in progress, but only one pair of hands moves at a time. Three cooks each finishing a dish at the same moment are working in **parallel**. Concurrency is about structure (several tasks in progress), parallelism is about execution (several tasks running at the same instant), and parallelism needs more than one pair of hands.

Finally, the pass: every plate leaves through one counter where the head chef checks it. Hiring more cooks makes the chopping faster, but the pass still handles one plate at a time. That single counter is the **serial part** of the work, and it sets the limit that Amdahl's Law computes.

```mermaid
flowchart TB
    subgraph P["JVM process: one address space, one PID"]
        subgraph Shared["Shared by every thread"]
            H[("heap: objects and arrays")]
            M[("Metaspace: classes")]
        end
        subgraph T1["thread main"]
            S1["own stack: frames, locals"]
            PC1["own program counter"]
        end
        subgraph T2["thread worker-0"]
            S2["own stack"]
            PC2["own program counter"]
        end
        subgraph T3["thread worker-1"]
            S3["own stack"]
            PC3["own program counter"]
        end
    end
    S1 -- "references" --> H
    S2 -- "references" --> H
    S3 -- "references" --> H
```

What to notice: the locals on each stack are private, but every object they refer to lives in the shared heap, so every arrow into the heap is a place where two threads can meet.

### How it actually works

**Process and thread.** A process is a running program with its own address space and its own operating-system resources (open files, sockets, a process id). A thread is one sequence of execution inside a process; a process has at least one. The Java Language Specification describes Java's threads in exactly these terms: the JVM "can support many threads of execution at once", and these threads "independently execute code that operates on values and objects residing in a shared main memory" [Doc: JLS 25 ch. 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html). The JVM is itself one operating-system process, and every Java thread in it shares that process's memory.

**What a thread owns and what it shares.** The Java Virtual Machine Specification splits the run-time data areas into two kinds: some are created at start-up and live until the JVM terminates, and "other data areas are per thread", created when a thread is created and destroyed when it terminates [Doc: JVMS 25 §2.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5). Each thread has its own program counter (the instruction it is executing) and its own JVM stack of frames, which hold local variables and intermediate results; the heap, "from which memory for all class instances and arrays is allocated", is "shared among all Java Virtual Machine threads", and so is the method area where class metadata lives (Metaspace in HotSpot) [Doc: JVMS 25 §2.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5). [08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory) covers each area, its size flags and the errors it throws. The consequence for this module is short: a local variable can never be seen by another thread, but a local *reference* points at a heap object that any thread holding the same reference can read and write.

**A Java thread is an object and, usually, an operating-system thread.** Each thread is represented by a `java.lang.Thread` object: "the only way for a user to create a thread is to create an object of this class", and the thread starts when its `start()` method is called [Doc: JLS 25 ch. 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html) ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities) shows how). The `Thread` Javadoc distinguishes two kinds. *Platform threads* "are typically mapped 1:1 to kernel threads scheduled by the operating system", "will usually have a large stack and other resources that are maintained by the operating system", and "may be a limited resource". *Virtual threads* [Final since Java 21, JEP 444] are "typically user-mode threads scheduled by the Java runtime rather than the operating system", cheap enough that "a single Java virtual machine may support millions" of them [Doc: `Thread` Javadoc 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.html) [Doc: JEP 444](https://openjdk.org/jeps/444). This module is about platform threads and about rules that hold for both kinds; virtual threads are [14](14-concurrency-virtual-threads.md)'s subject.

**The JVM starts threads of its own.** A program that never creates a thread is still multithreaded. In the lab, a child JVM whose `main` only lists the live threads sees `main` (non-daemon) and, among others, `Reference Handler`, `Finalizer` and `Signal Dispatcher`, every one of them a daemon thread (a thread that does not keep the JVM alive, [§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)) [Lab: ThreadMemoryTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/ThreadMemoryTest.java). The operating system sees even more threads than Java reports: HotSpot's own threads, such as the `VM Thread` and the C2 compiler threads, appear in `/proc/<pid>/task` on Linux but never in `ThreadMXBean` [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java), which matters when you count threads in a container ([10 §11](10-jvm-performance-and-troubleshooting.md#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)). `ThreadMXBean.getThreadCount()` "returns the current number of live platform threads including both daemon and non-daemon threads" and "does not include virtual threads" [Doc: `ThreadMXBean` Javadoc 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html).

**Concurrency vs parallelism.** The JLS states both possibilities in one sentence: "threads may be supported by having many hardware processors, by time-slicing a single hardware processor, or by time-slicing many hardware processors" [Doc: JLS 25 ch. 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html). On one core, two runnable threads take turns: the program is concurrent (both are in progress) but not parallel (they never run at the same instant). On several cores they can also run in parallel. The number of threads that can run at the same instant is bounded by the processors the JVM may use, which `Runtime.availableProcessors()` reports; the value "may change during a particular invocation of the virtual machine", and it is "never smaller than one" [Doc: `Runtime` Javadoc 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Runtime.html#availableProcessors()). In a container it follows the CPU limit, which is how a pool sized from it changes with the pod specification ([10 §10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)). Concurrency is what a server needs to serve many clients at once even on one core, because most of each request is spent waiting for I/O; parallelism is what makes one CPU-heavy job finish sooner. The JDK uses parallelism for you in a few places, the best known being parallel streams on the common `ForkJoinPool` ([05 §8](05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool)).

**What threads buy, and what they cost.** Threads buy two things: overlap (while one request waits for the database, another thread uses the CPU) and parallel computation on several cores. They cost memory (each platform thread reserves a stack, 1024 KB by default on Linux/x64, [08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)), scheduling (when there are more runnable threads than cores, the operating system switches cores between them, and every switch is time spent on no one's work), and correctness: every object two threads can reach needs the rules of [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write) to [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization).

**Amdahl's Law: the limit for a fixed amount of work.** Take a job that runs in time 1 on one processor, of which a fraction *p* can be split across processors and 1 − *p* cannot (it is serial). On *n* processors the serial part still takes 1 − *p* and the parallel part, at best, *p* / *n*. The speed-up is the ratio of the two run times:

S(*n*) = 1 / ((1 − *p*) + *p* / *n*)

As *n* grows, *p* / *n* goes to zero and the speed-up approaches 1 / (1 − *p*), however many processors you add. Gene Amdahl made this argument in 1967 ("Validity of the single processor approach to achieving large scale computing capabilities", AFIPS Spring Joint Computer Conference, [doi:10.1145/1465482.1465560](https://doi.org/10.1145/1465482.1465560)); John Gustafson's summary of it is that even when the serial fraction *s* is small, "the maximum speedup obtainable from even an infinite number of parallel processors is only 1/s", and he writes the formula as 1 / (*s* + *p* / *N*) with the total time set to 1, the same formula with *s* = 1 − *p* [Doc: Gustafson, "Reevaluating Amdahl's Law", Communications of the ACM 31(5), 1988](https://doi.org/10.1145/42411.42415). The lab computes the formula and the table below [Lab: SpeedupTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/SpeedupTest.java):

| Parallel fraction *p* | 8 processors | 32 processors | Ceiling 1 / (1 − *p*) |
|---|---|---|---|
| 0.50 | 1.78 | 1.94 | 2 |
| 0.90 | 4.71 | 7.80 | 10 |
| 0.95 | 5.93 | 12.55 | 20 |
| 0.99 | 7.48 | 24.43 | 100 |

The statement job of the opening story is the 0.90 row: 32 threads give 7.80, so 8 s becomes about 1.03 s. Even a 1% serial part caps the speed-up at 100. In a backend, the serial part is rarely an explicit "single-threaded step": it is a global lock that every thread takes ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)), one hot database row that every transaction updates ([17](17-spring-transactions.md)), a connection pool smaller than the thread pool ([22](22-jdbc-and-connection-pooling.md)), or a single consumer per message partition ([30](30-kafka-fundamentals.md)). The formula is also optimistic: it assumes the parallel part divides perfectly and that coordination is free. Real systems add contention and coordination as *n* grows, so measured throughput can stop rising before the curve says, or fall ([Q11.29](#q11-29)).

**Gustafson's Law: when the work grows with the machine.** Amdahl's Law fixes the work and asks how much faster it finishes. Often the question is the other one: with *n* processors, how much more work can be done in the same time? Let *p* now be the fraction of the run time on the *n*-processor machine spent in the parallel part. The same work on one processor would take (1 − *p*) + *p* · *n*, so the scaled speed-up is

S(*n*) = (1 − *p*) + *p* · *n*

which grows linearly with *n*: with *p* = 0.9, 32 processors do 28.9 times the work of one in the same time [Lab: SpeedupTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/SpeedupTest.java). Gustafson's 1988 paper, written from Sandia National Laboratories, argues that the doubts about massively parallel machines came from "a misuse of Amdahl's speedup formula": the formula carries "the implicit assumption that p is independent of N, which is virtually never the case", because "in practice, the problem size scales with the number of processors", so "it may be most realistic to assume run time, not problem size, is constant". The paper writes the scaled speed-up as *N* + (1 − *N*) · *s*, reusing *s* for the serial share of the time on the parallel system (called *s'* here to keep it apart from Amdahl's *s*; it is the line above with *s'* = 1 − *p*), and credits the formula to "E. Barsis at Sandia". Its evidence: three applications whose serial part *s*, measured the way Amdahl defines it, was "0.4-0.8 percent" reached speed-ups of 1021, 1020 and 1016 on a 1024-processor hypercube, and the paper asks "How can this be, when Amdahl's argument would predict otherwise?" [Doc: Gustafson, "Reevaluating Amdahl's Law", Communications of the ACM 31(5), 1988](https://doi.org/10.1145/42411.42415). Amdahl's formula with those values caps the speed-up at about 201 (0.4 %) and 112 (0.8 %) on 1,024 processors; the scaled formula with *s'* in the same range gives about 1,020 and 1,016, the size of the measured results [Lab: SpeedupTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/SpeedupTest.java). The two laws do not contradict each other; they answer different questions. The latency of one request is an Amdahl question. The throughput of a server handling many independent requests is closer to a Gustafson question, as long as the requests do not share a serial resource.

**Bounds of thread scaling and horizontal scaling.** For CPU-bound work, more runnable threads than available processors cannot add parallelism, only switching: the processors are the *n* of Amdahl's formula [Lab: SpeedupTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/SpeedupTest.java), and the scheduler keeps the extra runnable threads in its "list of runnable threads" until a processor is free [Doc: sched(7)](https://github.com/mkerrisk/man-pages/blob/master/man7/sched.7). For I/O-bound work, threads mostly wait, so many more threads than cores can help, until the limit moves somewhere else: the downstream service, the connection pool, memory for thread stacks, or the number of platform threads the system can create; executors and pool sizing are [13 § 5](13-concurrency-executors-and-completablefuture.md#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)'s subject and virtual threads, which remove the thread-count limit for waiting tasks, are [14](14-concurrency-virtual-threads.md)'s. Horizontal scaling (more instances instead of more threads) has the same shape: it scales the work each instance does alone, and the shared database, distributed locks and coordination become the serial part ([40](40-distributed-systems-fundamentals.md), [41](41-microservices-architecture.md)).

### Code

The first example shows what threads share and what they keep to themselves. The approach: give each worker its own slot in one shared array, let it count in a local variable, and read the array after every worker has finished.

1. Allocate one `int[]` on the heap; every worker's lambda captures a reference to it.
2. Start one platform thread per worker with `Thread.ofPlatform().name(...).start(...)` ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)); each counts in a local variable on its own stack.
3. Each worker writes its local result into its own slot of the shared array, so no two threads write the same element.
4. `join()` waits for every worker to end; it also guarantees that the joining thread sees what the worker wrote ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield), [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)).

```java
package dev.interview.concurrency.m11.s01;

// Threads share the heap and keep their locals on their own stacks (§1).
public final class SharedAndPrivate {

    private SharedAndPrivate() {}

    public static int[] countInWorkers(int workers, int iterationsEach) throws InterruptedException {
        int[] results = new int[workers]; // one heap object, reachable from every worker
        Thread[] threads = new Thread[workers];
        for (int i = 0; i < workers; i++) {
            int slot = i; // each worker gets its own slot
            threads[i] = Thread.ofPlatform().name("worker-" + i).start(() -> {
                int local = 0; // lives in this worker's own stack frame
                for (int k = 0; k < iterationsEach; k++) {
                    local++;
                }
                results[slot] = local; // a write to the shared heap object
            });
        }
        for (Thread thread : threads) {
            thread.join(); // waits for the worker and makes its writes visible here (§3, §8)
        }
        return results;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s01/SharedAndPrivate.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s01/SharedAndPrivate.java)</sub>

With four workers counting to 100,000 each, every slot holds exactly 100,000 in 20 of 20 repetitions of the test, because each element has a single writer and is read only after `join` [Lab: ThreadMemoryTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/ThreadMemoryTest.java). Replace the four slots with one shared counter that every worker increments and the result is no longer guaranteed; that is [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)'s problem.

The second example turns the two laws into functions, so the numbers in this section can be recomputed rather than trusted. Each method checks its inputs and applies one formula.

```java
package dev.interview.concurrency.m11.s01;

// Amdahl's and Gustafson's laws as plain functions (§1). p is the fraction of the run time that can run in
// parallel and n the number of processors (threads that really run at the same time). Amdahl measures p on one
// processor; Gustafson measures it on the n-processor run.
public final class Speedup {

    private Speedup() {}

    // Fixed workload: the serial part (1 - p) takes the same time, the parallel part p is divided by n.
    public static double amdahl(double p, int n) {
        requireValid(p, n);
        return 1 / ((1 - p) + p / n);
    }

    // The limit of amdahl(p, n) as n grows: the serial part alone.
    public static double amdahlCeiling(double p) {
        requireValid(p, 1);
        return 1 / (1 - p);
    }

    // Scaled workload: the run time stays fixed and the parallel part grows with n.
    public static double gustafson(double p, int n) {
        requireValid(p, n);
        return (1 - p) + p * n;
    }

    private static void requireValid(double p, int n) {
        if (p < 0 || p > 1) {
            throw new IllegalArgumentException("parallel fraction must be in [0, 1]: " + p);
        }
        if (n < 1) {
            throw new IllegalArgumentException("processors must be at least 1: " + n);
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s01/Speedup.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s01/Speedup.java)</sub>

### Failure modes and operations

- **Oversubscription.** A CPU-bound pool larger than the available processors does not run faster: the extra threads wait in the operating system's run queue [Doc: sched(7)](https://github.com/mkerrisk/man-pages/blob/master/man7/sched.7), and the switches between them cost time and CPU cache contents. Under load this shows as CPU at the container's limit (or throttled, [49](49-containers-kubernetes-and-aws.md)) with latency rising and throughput flat. Size CPU-bound parallelism from `Runtime.availableProcessors()`, which follows the container's CPU limit ([10 §10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)).
- **A thread per request or per task, without a bound.** Each platform thread reserves a stack and kernel resources, so creating them in proportion to traffic ends in native memory pressure, the container's memory limit, or `OutOfMemoryError: unable to create native thread: possibly out of memory or process/resource limits reached` ([10 §9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means), [10 §10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)). Watch the live platform thread count (`ThreadMXBean.getThreadCount()`, and its peak, `getPeakThreadCount()`) over time [Doc: `ThreadMXBean` Javadoc 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html); a count that grows with traffic and never comes back down is a missing bound. Bounded pools are [Q13.11](13-concurrency-executors-and-completablefuture.md#q13-11)'s subject.
- **More threads against a serial bottleneck.** When throughput stops rising as threads are added and CPU is far from busy, the work is waiting on a serial part: a lock, a pool, a row. Thread dumps show many threads `BLOCKED` on the same monitor or waiting in the same pool ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), and JDK Flight Recorder records monitor contention events ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)). Adding threads past that point only lengthens the queue: a monitor has one owner at a time and the rest stay `BLOCKED` [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java). [Q11.29](#q11-29) works through this incident.
- **Counting threads in the wrong place.** Java-level counts (`ThreadMXBean`, a thread dump's Java threads) miss the JVM's own threads, which the operating system still counts as tasks of the process [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java).

### Best practices and anti-patterns

- **Estimate the serial fraction before adding threads**, because Amdahl's Law caps the gain at 1 / (1 − *p*): with 10% serial work no pool size gives more than 10 times, and the last threads add almost nothing.
- **Size CPU-bound parallelism from `Runtime.availableProcessors()`, read where it applies**, because more runnable CPU-bound threads than processors only add switching, and the value follows the container's CPU limit.
- **Run tasks on a bounded pool instead of creating a thread per task**, because platform threads "may be a limited resource" and an unbounded count fails under load; executors are [13 § 1](13-concurrency-executors-and-completablefuture.md#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)'s.
- **Use virtual threads for large numbers of tasks that mostly wait**, because they remove the platform-thread limit for blocking I/O (not for CPU-bound work); see [14](14-concurrency-virtual-threads.md).
- **Keep shared mutable state small and explicit**, because every object reachable by two threads needs one of the strategies of [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization), and locals need none.
- **Security:** never let a request choose how many threads the server creates (a `parallelism` or `workers` parameter, a fan-out size taken from the payload), because platform threads are bounded only by memory and operating-system limits, so a client could exhaust them and stop the whole service ([10 §9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means)); cap such values on the server.

### Misconceptions and traps

- **"More threads is always faster."** Correction: for a fixed job the speed-up is capped by the serial fraction (1 / (1 − *p*)), CPU-bound work cannot use more threads than processors, and past those points extra threads only add switching and contention. Why the myth exists: demonstrations use perfectly parallel work with no shared state, where the curve really is close to linear for a while.
- **"Concurrency and parallelism are the same thing."** Correction: concurrency means several tasks are in progress, parallelism means several run at the same instant; the JLS explicitly allows threads on one time-sliced processor [Doc: JLS 25 ch. 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html). Why it exists: on multi-core machines the two usually happen together, so the words get used interchangeably.
- **"Amdahl's Law says parallel hardware is not worth it."** Correction: it bounds how much faster a *fixed* job finishes; when the workload grows with the machine (more requests, bigger data in the same time), Gustafson's scaled speed-up grows linearly. Why it exists: the law is usually quoted with its ceiling table and without the question it answers.
- **"Threads are lightweight processes with their own memory."** Correction: only the program counter and the stack are per thread; the heap and class metadata are shared [Doc: JVMS 25 §2.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5), so any object two threads can reach is shared state. Why it exists: operating-system texts call threads "lightweight processes", and locals really are private, which makes the rest look private too.
- **"Every Java thread is an operating-system thread."** Correction: platform threads are typically mapped 1:1 to kernel threads; virtual threads are user-mode threads scheduled by the Java runtime [Doc: `Thread` Javadoc 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.html). Why it exists: before Java 21 every `Thread` an application could create was a platform thread.

Drilled in [Q11.01](#q11-01), [Q11.02](#q11-02) and [Q11.29](#q11-29).

## 2. Creating and starting threads: `Thread`, `Runnable`, `Callable`, daemons and priorities
<!-- ledger: core-java-pdf-02-07, core-java-pdf-02-20, core-java-240-04-16, core-java-240-04-18, core-java-pdf-03-44, core-java-240-04-19, core-java-240-04-20, core-java-240-04-08, core-java-240-04-10, core-java-240-04-11, core-java-240-04-12, core-java-240-04-13, core-java-pdf-03-66, core-java-pdf-03-70, core-java-240-05-09, core-java-240-05-10, core-java-240-05-11, core-java-240-04-09, core-java-pdf-01-27, core-java-240-05-07 -->
### The problem it solves

A nightly export is moved "off the request thread" with `new Thread(exportTask).run()`. Nothing changes: the HTTP request still takes four minutes and times out at the load balancer, because `run()` is an ordinary method call and the task runs on the request thread that called it. The fix is one word, `start()`, but only someone who knows what `start()` does sees it.

A second team runs the same export as a Kubernetes Job: a container that should run `main`, finish and exit 0. The logs show "export finished" every night, yet the Job never completes; the pod stays `Running` until the Job's deadline kills it, and the next run is blocked. A library call made during the export created a thread pool and nobody shut it down. Its worker threads are ordinary (non-daemon) threads, and the JVM does not start shutting down while one of those is alive, however long ago `main` returned.

Both teams needed the same model: a task is not a thread, `start()` is what creates the thread, and every thread has properties (name, daemon status, priority, exception handler) that decide how it shows up in a dump, whether it keeps the JVM alive, and what happens when it fails.

### Mental model

Think of a **task** as a written job sheet and a **thread** as a worker who carries one out. A `Runnable` is a job sheet with no result box ("restock shelf 4"); a `Callable` is a job sheet with a box for the answer, or for the reason the job could not be done ("count the stock in aisle 7"). A `Thread` object is a hired worker who has not yet started: calling `start()` sends that worker off to do the job while you carry on with your own work. Calling `run()` yourself is reading the job sheet and doing the job with your own hands; nobody new was hired, and you are busy until it is done.

Each worker wears a badge with a name (what a thread dump shows), a flag saying whether the shop may close while they are still working (**daemon**: the shop closes without waiting for them; **user** or non-daemon: the shop waits), and a priority that the floor manager may or may not look at. A new worker gets the flag and the priority of whoever hired them unless told otherwise. A worker who hits a problem they cannot solve does not shout it to the person who hired them, who is long gone; they hand it to whoever the shop appointed to deal with such problems (the uncaught-exception handler) and go home.

### How it actually works

**`Runnable` and `Callable`: the task.** `Runnable` "represents an operation that does not return a result"; its only method is `void run()` [Src: JDK 25, java.lang.Runnable](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runnable.java). `Callable<V>` is "a task that returns a result and may throw an exception": its method `V call() throws Exception` exists because "a `Runnable`, however, does not return a result and cannot throw a checked exception" [Src: JDK 25, java.util.concurrent.Callable](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Callable.java). Both are functional interfaces, so a lambda is the usual task. A task says nothing about which thread runs it: the same lambda can run on a new thread, a pool thread ([13 § 1](13-concurrency-executors-and-completablefuture.md#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)), a virtual thread ([14](14-concurrency-virtual-threads.md)) or the caller.

**`Thread`: the worker, and the only way to create one.** "The only way for a user to create a thread is to create an object of this class" [Doc: JLS 25 ch. 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html). Java 25 offers two ways to build a platform thread. The constructors, such as `new Thread(Runnable task, String name)`, are what most existing code and most interview snippets use. `Thread.ofPlatform()` [Final since Java 21, JEP 444] returns a `Thread.Builder.OfPlatform` on which the name, daemon status, priority and uncaught-exception handler are set before the thread exists; `start(task)` creates and starts it, `unstarted(task)` creates it in the `NEW` state, and `factory()` returns a `ThreadFactory` that creates threads with those properties, naming them `prefix0`, `prefix1`, … when `name(prefix, 0)` was used [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) [Doc: JEP 444](https://openjdk.org/jeps/444). The `Thread` Javadoc adds that `Thread` "may be extended for customization and other advanced reasons although most applications should have little need to do this" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java): the task belongs in a `Runnable`, not in a subclass.

**What `start()` does, and what `run()` does.** `start()` "schedules this thread to begin execution", and the new thread "will execute independently of the current thread". Its body is short: inside `synchronized (this)` it checks `holder.threadStatus != 0` ("zero status corresponds to state `NEW`") and throws `IllegalThreadStateException` otherwise, then calls the native method `start0()` [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). The new thread then calls `run()`. The default `run()` executes "the `Runnable` task that the `Thread` was created with. If the thread was created without a task then this method does nothing" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Three consequences follow, each checked in the lab [Lab: StartAndRunTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/StartAndRunTest.java):

- Calling `run()` directly is a plain method call: the task runs on the caller's thread, and the `Thread` object stays `NEW`.
- `start()` works once. "A thread can be started at most once. In particular, a thread can not be restarted after it has terminated" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); a second call throws `IllegalThreadStateException`, an unchecked exception, both while the thread runs and after it has ended.
- A `Thread` with no task and no overridden `run()` starts, does nothing and terminates.

The thread always calls the no-argument `run()`. A subclass that declares `run(String)` has written an overload, an ordinary method that no thread calls by itself.

**`Callable` on a thread: `FutureTask`.** A `Thread` accepts only a `Runnable`, so a `Callable` needs an adapter. `FutureTask<V>` "can be used to wrap a `Callable` or `Runnable` object" and implements both `Runnable` (the thread calls its `run()`, which calls `call()`) and `Future<V>` (the caller's `get()` blocks until the result is there) [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java). If `call()` throws, even a checked exception, `get()` throws `ExecutionException` with that exception as its cause [Lab: StartAndRunTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/StartAndRunTest.java). In application code you rarely build a `FutureTask` by hand: `ExecutorService.submit(callable)` does it for you, and the `Future` lifecycle, cancellation and `CompletableFuture` are [13](13-concurrency-executors-and-completablefuture.md)'s subject.

**Names and identifiers.** A platform thread created without a name is called `Thread-N` (the source builds it as `"Thread-" + ThreadNumbering.next()`) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) [Lab: StartAndRunTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/StartAndRunTest.java); a pool from `Executors.defaultThreadFactory()` names its threads `pool-N-thread-M` [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). Neither tells you anything in a thread dump ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), a log line or a profiler, which is why production threads get names that say what they do. The identifier is a different thing: `threadId()` returns a positive `long` that "is unique and remains unchanged during its lifetime"; the older `getId()` [Deprecated since Java 19 — use `threadId()`] is deprecated because it "is not final and may be overridden to return a value that is not the thread ID" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java).

**Daemon and user threads, and when the JVM exits.** The JLS says a program exits when "all of its non-daemon threads have terminated" and the shutdown hooks started as a consequence have terminated, or when a thread calls `System.exit` or `Runtime.halt`, or when an external event such as a signal from the operating system requests termination [Doc: JLS 25 §12.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.8). The `Thread` Javadoc gives the same rule from the thread's side: "The shutdown sequence begins when all started non-daemon threads have terminated. Unstarted non-daemon threads do not prevent the shutdown sequence from beginning" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). So `main` is not special: it is one non-daemon thread among possibly several. In the lab, a child JVM whose `main` returns while a daemon thread is blocked forever exits with status 0, and a child whose `main` returns while a user thread still has work prints "main returns" first; the user thread then prints, after `main` is no longer alive, and only then does the JVM exit [Lab: JvmExitTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/JvmExitTest.java). When the JVM does terminate, every thread still running, daemon or not, simply stops: "threads' current methods do not complete normally or abruptly" [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java), which is why a daemon thread's `finally` block may never run ([Q06.04](06-java-exceptions-strings-io.md#q06-04)). The rule cuts both ways for a signal: a `SIGTERM` starts the shutdown sequence whether or not non-daemon threads are alive, so a forgotten user thread blocks a program that ends by returning from `main`, not a service that is stopped by its orchestrator ([Q11.05](#q11-05) drills both).

**Setting and inheriting daemon status and priority.** `setDaemon(boolean)` "must be invoked before the thread is started"; on a live thread it throws `IllegalThreadStateException`, and its behavior on a terminated thread "is not specified" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) [Lab: DaemonAndPriorityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/DaemonAndPriorityTest.java). The main thread is already started and is a user thread, so it cannot be turned into a daemon. A new thread "inherits the daemon status and thread priority from the parent thread at the time that the child `Thread` is created", whether it is built with a constructor or with a builder on which those properties were not set [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). In the lab, a daemon thread with priority 7 creates children with `new Thread(…)` and with `Thread.ofPlatform()`; both are daemons with priority 7, and a builder that sets `daemon(false)` and `priority(5)` overrides both [Lab: DaemonAndPriorityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/DaemonAndPriorityTest.java). That inheritance is why `Executors.defaultThreadFactory()` explicitly sets every thread it creates to non-daemon and `NORM_PRIORITY`, whatever thread created the pool [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java).

**Priorities.** A priority is an `int` from `MIN_PRIORITY` (1) through `NORM_PRIORITY` (5) to `MAX_PRIORITY` (10); `setPriority` sets "the smaller of the specified `newPriority` and the maximum permitted priority of the thread's thread group", and throws `IllegalArgumentException` outside 1 to 10 [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). What the number does to scheduling is the scheduler's business, covered in [§3](#3-thread-states-and-scheduling-sleep-join-and-yield) and [Q11.06](#q11-06); correct code never depends on it. Virtual threads are always daemon threads with a fixed `NORM_PRIORITY`: `setDaemon(false)` on one throws `IllegalArgumentException` and `setPriority` is ignored [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) [Lab: DaemonAndPriorityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/DaemonAndPriorityTest.java).

**An exception that escapes `run()`.** A thread terminates when `run` completes normally, "or if its `run` method completes abruptly and the appropriate uncaught exception handler completes normally or abruptly" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) [Doc: JLS 25 §12.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.8). The exception does not travel to the thread that called `start()`: that thread is on another stack, doing something else. The JVM calls `dispatchUncaughtException`, which hands the thread and the exception to the thread's own handler if it has one, otherwise to its `ThreadGroup`; the root group calls the default handler set with `Thread.setDefaultUncaughtExceptionHandler`, and with none it prints `Exception in thread "<name>" ` followed by the stack trace on `System.err` [Src: JDK 25, java.lang.ThreadGroup](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadGroup.java). In the lab, a child JVM's `importer` thread throws `IllegalStateException("bad row 42")`; the first line of output is `Exception in thread "importer" java.lang.IllegalStateException: bad row 42`, `main` then sees the importer dead and carries on, and the JVM exits with status 0, because the exception never escaped `main` [Lab: JvmExitTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/JvmExitTest.java). A default handler receives the thread and the exception, and a thread's own handler takes precedence over it [Lab: UncaughtHandlerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/UncaughtHandlerTest.java). The full handler chain, the launcher's exit code and the different fate of exceptions in pool tasks (`execute` vs `submit`) are taught in [06 §5](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions) and [Q06.13](06-java-exceptions-strings-io.md#q06-13).

**`ThreadGroup`: the legacy grouping.** Every platform thread belongs to a `ThreadGroup`, a tree of groups with a name and a maximum priority. The Javadoc's own summary: thread groups "provided a way in early Java releases to group threads and provide a form of *job control* for threads", "supported the isolation of applets", and "it should be rare for new applications to create ThreadGroups and interact with this API" [Src: JDK 25, java.lang.ThreadGroup](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadGroup.java). The job control was the problem: stopping or suspending a whole group inherited every flaw of `Thread.stop` [Deprecated for removal since Java 18 — use interrupt()] and `Thread.suspend` [Removed in Java 23] ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception) explains why those were unsafe), and the access checks depended on the Security Manager, which is gone. Java 19 degraded the class: a group can no longer be destroyed, the daemon status of a group "is not used for anything", and the group `suspend`, `resume` and `stop` methods threw `UnsupportedOperationException` [Doc: JDK 19 release notes](https://www.oracle.com/java/technologies/javase/19-relnote-issues.html); Java 23 removed `ThreadGroup.suspend`, `resume` and `stop` [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html). Virtual threads all share one special group and are not counted or enumerated by it [Src: JDK 25, java.lang.ThreadGroup](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadGroup.java). What replaced it: an `ExecutorService` owns a set of threads and can shut them down together ([13 § 2](13-concurrency-executors-and-completablefuture.md#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)), and structured concurrency [Preview in Java 25, JEP 505] treats the subtasks of one operation as a unit that is cancelled and awaited together ([14](14-concurrency-virtual-threads.md)) [Doc: JEP 505](https://openjdk.org/jeps/505). The timeline of the removals is in [07 §10](07-java-modern-language-features.md#10-migration-paths-from-java-8-to-25).

### Code

The first example contrasts the two calls. The approach: give the same task to two `Thread` objects named `worker`, let the task record the name of the thread that executes it, and call `run()` on one and `start()` on the other.

1. The task reads `Thread.currentThread().getName()`, the name of whichever thread is executing it, and stores it in an `AtomicReference` (a thread-safe holder, [12 § 5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)).
2. `nameSeenByRun` calls `worker.run()`: an ordinary method call, so the caller's thread executes the task.
3. `nameSeenByStart` calls `worker.start()` and then `join()`, which waits for the new thread to end and makes its write visible to the caller ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield), [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)).

```java
package dev.interview.concurrency.m11.s02;

import java.util.concurrent.atomic.AtomicReference;

// start() creates a new thread that calls run(); calling run() yourself is an ordinary method call (§2).
public final class StartVsRun {

    private StartVsRun() {}

    // Returns the name of the thread that executed the task when run() is called directly.
    public static String nameSeenByRun() {
        AtomicReference<String> seen = new AtomicReference<>();
        Thread worker = new Thread(() -> seen.set(Thread.currentThread().getName()), "worker");
        worker.run(); // no new thread: the task runs on the caller, and worker stays NEW
        return seen.get();
    }

    // Returns the name of the thread that executed the task when start() is called.
    public static String nameSeenByStart() throws InterruptedException {
        AtomicReference<String> seen = new AtomicReference<>();
        Thread worker = new Thread(() -> seen.set(Thread.currentThread().getName()), "worker");
        worker.start(); // a new thread named "worker" calls run()
        worker.join(); // waits for it, and makes its write visible here (§3, §8)
        return seen.get();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s02/StartVsRun.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s02/StartVsRun.java)</sub>

Called from a JUnit test, `nameSeenByRun()` returns the test runner's own thread name and `nameSeenByStart()` returns `worker` [Lab: StartAndRunTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/StartAndRunTest.java).

The second example runs a `Callable` on a thread of its own and hands the caller a way to collect the outcome. The approach: wrap the `Callable` in a `FutureTask`, which the thread sees as a `Runnable` and the caller sees as a `Future`.

1. `new FutureTask<>(callable)` builds the adapter.
2. `Thread.ofPlatform().name(threadName).start(task)` starts a named platform thread whose `run()` calls `task.run()`, which calls `callable.call()` and stores the result or the exception.
3. The caller keeps the `FutureTask` and calls `get` (with a timeout) when it needs the value.

```java
package dev.interview.concurrency.m11.s02;

import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

// A Thread runs a Runnable, which returns nothing and throws no checked exception. FutureTask adapts a Callable:
// it is a Runnable for the thread and a Future for the caller, which receives the value or the exception (§2).
public final class CallableOnThread {

    private CallableOnThread() {}

    public static <V> FutureTask<V> startOnNewThread(String threadName, Callable<V> callable) {
        FutureTask<V> task = new FutureTask<>(callable);
        Thread.ofPlatform().name(threadName).start(task); // the thread calls task.run(), which calls call()
        return task; // the caller blocks in get() until call() returns or throws
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s02/CallableOnThread.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s02/CallableOnThread.java)</sub>

A `Callable` returning `"priced on " + Thread.currentThread().getName()` yields `priced on pricing`; one that throws `IOException("rate service down")` makes `get` throw `ExecutionException` whose cause is that `IOException` [Lab: StartAndRunTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/StartAndRunTest.java). With an executor the same thing is one call, `executor.submit(callable)`, and that is the form to use in application code ([13 § 1](13-concurrency-executors-and-completablefuture.md#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)).

The third example puts the thread's properties where a reader can see them. The approach: choose the name and the daemon status explicitly with `Thread.Builder` instead of inheriting them by accident.

1. `startUserThread` builds a named user thread: the JVM will wait for it, so it is for work that must finish.
2. `daemonFactory` returns a `ThreadFactory` (the interface executors use to create their threads) whose threads are daemons named `prefix0`, `prefix1`, …, for background work the JVM may abandon at exit.

```java
package dev.interview.concurrency.m11.s02;

import java.util.concurrent.ThreadFactory;

// Thread.Builder (final since Java 21): every property is chosen in one place before the thread exists (§2).
public final class NamedThreads {

    private NamedThreads() {}

    // A user (non-daemon) thread: the JVM waits for it before the shutdown sequence begins.
    public static Thread startUserThread(String name, Runnable task) {
        return Thread.ofPlatform().name(name).daemon(false).start(task);
    }

    // A factory for daemon threads named prefix0, prefix1, ...: for background work the JVM may abandon at exit.
    public static ThreadFactory daemonFactory(String prefix) {
        return Thread.ofPlatform().name(prefix, 0).daemon(true).factory();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s02/NamedThreads.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s02/NamedThreads.java)</sub>

The factory's first two threads are `audit-0` and `audit-1`, both daemons, both still `NEW` until someone starts them [Lab: DaemonAndPriorityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/DaemonAndPriorityTest.java). The child-JVM probe below shows the exit rule in three steps:

1. `main` keeps a reference to its own `Thread` object.
2. It starts a user thread, `exporter`, through `startUserThread`, and returns; `exporter` joins `main`, so it waits until `main` has returned.
3. `exporter` then prints. The JVM is still running when it does, because `exporter` is a non-daemon thread.

```java
package dev.interview.concurrency.m11.s02;

// Child-JVM main: a user (non-daemon) thread waits until main has returned, then does its work. The JVM is
// still running when it prints, because the shutdown sequence waits for every started non-daemon thread.
public final class UserThreadProbe {

    private UserThreadProbe() {}

    public static void main(String[] args) {
        Thread mainThread = Thread.currentThread();
        NamedThreads.startUserThread("exporter", () -> {
            try {
                mainThread.join(); // returns once main has returned
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            System.out.println("exporter: main alive=" + mainThread.isAlive());
            System.out.println("exporter ends");
        });
        System.out.println("main returns");
    }
}
```
<sub>Source: [labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/UserThreadProbe.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/UserThreadProbe.java)</sub>

```text
main returns
exporter: main alive=false
exporter ends
```

Those are the exact lines, and the exit status is 0 [Lab: JvmExitTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/JvmExitTest.java). The order is not luck: `exporter` cannot print before `main.join()` returns, and `join` returns only after `main` has terminated.

#### Legacy

Much existing code, and many interview snippets, put the task inside a `Thread` subclass. It works: the subclass overrides `run()`, and `start()` runs it on the new thread [Lab: StartAndRunTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/StartAndRunTest.java).

```java
package dev.interview.concurrency.m11.s02;

import java.util.concurrent.atomic.AtomicReference;

// Legacy style: the task is written inside a Thread subclass. The task cannot be handed to an executor, a
// virtual thread or a test without its thread, and the class can extend nothing else (§2).
public final class LegacyReportThread extends Thread {

    private final AtomicReference<String> ranOn = new AtomicReference<>();

    public LegacyReportThread(String name) {
        super(name);
    }

    @Override
    public void run() {
        ranOn.set(Thread.currentThread().getName());
    }

    public String ranOn() {
        return ranOn.get();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s02/LegacyReportThread.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s02/LegacyReportThread.java)</sub>

The cost is coupling: the report logic can only run on a thread of its own, created for it, so it cannot be submitted to a pool, run on a virtual thread or called directly in a unit test without starting a thread, and the class has used up its one superclass. Move the body of `run()` into a `Runnable` or a `Callable` and pass it to whatever runs it.

### Failure modes and operations

- **A forgotten user thread blocks a program that should end.** A batch job, a CLI or a Kubernetes Job ends when its last non-daemon thread ends [Doc: JLS 25 §12.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.8). Pools built by the `Executors` factory methods with the default thread factory use non-daemon threads [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java), and a pool keeps its core threads waiting for work unless it is shut down or configured to let them time out [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java), so one pool nobody shuts down keeps the process alive after `main` returns. The symptom is a process whose last log line says "done" and that never exits; a thread dump taken then ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) lists the non-daemon threads still alive (in HotSpot's format a daemon thread's line carries the word `daemon`, [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), and their names point at the owner if someone named them.
- **Unnamed threads.** `Thread-17` or `pool-3-thread-2` in a dump, a log pattern's `%thread` field or a CPU profile does not say which component created the thread [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); during an incident that is the difference between reading a dump and guessing. Name every thread and every pool's threads with a prefix that names the owner.
- **Silent thread death.** An exception that escapes a thread's `run` ends that thread only; the rest of the application continues as if nothing happened, and without a handler the trace goes to `System.err`, not to the logging system [Lab: JvmExitTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/JvmExitTest.java) [Src: JDK 25, java.lang.ThreadGroup](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadGroup.java). The visible symptom is work that stops (a consumer that no longer consumes, a refresher that no longer refreshes) with no error in the application log. Install a default handler that logs at startup, and see [06 §5](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions) for pools.
- **A thread per task.** `new Thread(task).start()` per request or per message creates platform threads in proportion to traffic, each with its own stack, with no bound and no queue; under a spike this ends in `OutOfMemoryError: unable to create native thread` ([§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law), [10 §9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means)). Use a bounded pool ([Q13.11](13-concurrency-executors-and-completablefuture.md#q13-11)) or, for blocking work, virtual threads ([14](14-concurrency-virtual-threads.md)).
- **Daemon work cut off at exit.** A daemon thread that writes a file, flushes a buffer or sends the last batch of metrics is stopped mid-way when the JVM terminates, without running its `finally` blocks [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java). Work that must complete belongs on a user thread that the application ends explicitly, or in a shutdown hook with a time limit.

> [!IMPORTANT]
> **Production scenario: the Kubernetes Job that never completes.** *As the interviewer frames it:* "A nightly reconciliation runs as a Kubernetes Job. Since last week's release the logs end with 'reconciliation finished, 48,210 rows', but the pod stays `Running` until the Job's `activeDeadlineSeconds` kills it and the Job is marked failed. Nothing errors. What happened?"
> **Reasoning.** A Job's pod completes when its process exits, and a Java process with a returned `main` exits only when no started non-daemon thread is alive [Doc: JLS 25 §12.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.8) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). So something started a user thread that is still alive. Take a thread dump of the running pod (`jcmd <pid> Thread.print`, [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) and list the threads without the `daemon` marker: typically `pool-2-thread-1` to `pool-2-thread-8`, all `WAITING` in the pool's queue. The release added a parallel step that called `Executors.newFixedThreadPool(8)`, whose default factory makes non-daemon threads [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java), and never shut it down; idle core threads wait for work forever [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). The same JAR deployed as a long-running service shows nothing wrong, because there the orchestrator's `SIGTERM` starts the shutdown sequence whatever threads are alive [Doc: JLS 25 §12.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.8). Fix: own the pool's lifecycle (create it in try-with-resources, since `ExecutorService` has been `AutoCloseable` since Java 19 [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java), or shut it down in a `finally`; [13 § 2](13-concurrency-executors-and-completablefuture.md#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)), and name its threads so the next dump says who owns them. Prevention: a test that runs the job's `main` in a child JVM and asserts that it exits, which is how this section's lab checks the same rule [Lab: JvmExitTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/JvmExitTest.java); the Job and pod side is [49](49-containers-kubernetes-and-aws.md)'s.

> [!NOTE]
> **Version notes.** Java 8 to 18: threads are created with constructors or by subclassing `Thread`; `getId()` returns the identifier. Java 19: `threadId()` added and `getId()` deprecated [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); `Thread.Builder`, `Thread.ofPlatform()` and `Thread.ofVirtual()` first appear as preview APIs with virtual threads [Doc: JEP 425](https://openjdk.org/jeps/425); `ThreadGroup` degraded (no destroy, daemon status unused, group `suspend`/`resume`/`stop` throw `UnsupportedOperationException`) [Doc: JDK 19 release notes](https://www.oracle.com/java/technologies/javase/19-relnote-issues.html). Java 20: `Thread.stop()` throws `UnsupportedOperationException` [Doc: JDK 20 release notes](https://www.oracle.com/java/technologies/javase/20-relnote-issues.html). Java 21: `Thread.Builder` and virtual threads final [Final since Java 21, JEP 444]; `ThreadGroup.allowThreadSuspension` removed [Doc: JDK 21 release notes](https://www.oracle.com/java/technologies/javase/21-relnote-issues.html). Java 23: `Thread.suspend()`/`resume()` and `ThreadGroup.suspend()`/`resume()`/`stop()` removed [Removed in Java 23] [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html). Java 25 (default): `Thread.ofPlatform()` is the clearest way to create a configured platform thread; structured concurrency is still a preview [Preview in Java 25, JEP 505].

> [!WARNING]
> **Legacy / deprecated.** *Subclassing `Thread` to hold the task:* it ties the task to one dedicated thread and uses up the class's superclass; the `Thread` Javadoc itself says most applications "should have little need" to extend it [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Migration: move the body of `run()` into a `Runnable` or `Callable` and pass it to a thread, an executor or a virtual thread. *`ThreadGroup`:* its job control was unsafe and is gone, and the rest is degraded [Doc: JDK 19 release notes](https://www.oracle.com/java/technologies/javase/19-relnote-issues.html) [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html). Migration: manage groups of threads through an `ExecutorService` (shutdown, `awaitTermination`), and use structured concurrency once it is final ([14](14-concurrency-virtual-threads.md)). *`getId()`* [Deprecated since Java 19 — use `threadId()`].

### Best practices and anti-patterns

- **Write the task as a `Runnable` or `Callable` and decide separately what runs it**, because the same task can then run on a new thread, a pool, a virtual thread or directly in a test; subclassing `Thread` welds the two together.
- **Prefer an executor to a raw `Thread` for application work**, because an executor bounds the number of threads, queues the excess, reuses threads and shuts them all down in one call ([13 § 1](13-concurrency-executors-and-completablefuture.md#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)); keep raw threads for a few long-lived components whose lifecycle you own.
- **Name every thread, and every pool's threads with a prefix**, because the name is what a thread dump, a log line and a profiler show; `Thread.ofPlatform().name("prefix-", 0).factory()` does it in one line.
- **Choose daemon status on purpose**: a user thread for work that must finish, a daemon thread for background work the JVM may abandon, because the default is inherited from whichever thread created it, and a pool's default is non-daemon.
- **Own the lifecycle of every thread and pool you start**: shut pools down (or close them) and end long-running threads at shutdown, because a forgotten user thread keeps a program that ends by returning from `main` alive.
- **Install a default uncaught-exception handler that logs, early in startup**, because without one a dying thread prints to `System.err` and nothing reaches your log aggregation ([06 §5](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions)).
- **Never rely on priorities for correctness**, because their effect is platform-specific ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield)); use a coordination mechanism instead.
- **Security:** do not start a thread per incoming request or message, and never let input decide how many threads are created, because platform threads are a limited resource and a client that can create them can exhaust them ([§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)); route such work through a bounded pool.

### Misconceptions and traps

- **"Calling `run()` starts a thread."** Correction: `run()` is an ordinary method; only `start()` creates a new thread, which then calls `run()` [Lab: StartAndRunTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/StartAndRunTest.java). Why it exists: `run()` is the method you write, so it looks like the entry point, and calling it "works" in a quick test because the task does run, just on the wrong thread.
- **"A finished thread can be started again."** Correction: a thread can be started at most once; a second `start()` throws `IllegalThreadStateException` whether the thread is running or finished [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Why it exists: thread pools reuse threads for many tasks, which looks like restarting; they actually keep one thread alive in a loop that takes tasks from a queue.
- **"`main` always finishes last" or "the program ends when `main` ends."** Correction: the program ends when the last non-daemon thread ends (or on `System.exit`, `halt` or a signal) [Doc: JLS 25 §12.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.8); `main` is one user thread among possibly several [Lab: JvmExitTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/JvmExitTest.java). Why it exists: single-threaded programs, where the two are the same, are the first ones everybody writes.
- **"A daemon thread's `finally` always runs."** Correction: when the JVM terminates, running threads stop without completing their methods, so a daemon's `finally` may never run [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java) ([Q06.04](06-java-exceptions-strings-io.md#q06-04)). Why it exists: `finally` is taught as "always runs", and the exceptions to that rule (exit, halt, a crash, JVM termination) are taught much later, if at all.
- **"Extending `Thread` is the normal way to create a thread."** Correction: the `Thread` Javadoc says most applications "should have little need" to extend it; pass a `Runnable`, or use an executor [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Why it exists: many early tutorials and textbooks started with `class MyThread extends Thread`, and `Callable` and executors only arrived with `java.util.concurrent` in Java 5 (`@since 1.5`) [Src: JDK 25, java.util.concurrent.Callable](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Callable.java).
- **"An exception in a thread propagates to the thread that started it."** Correction: it ends only the thread it escaped from and goes to that thread's uncaught-exception handler; the starting thread notices nothing unless it checks [Lab: JvmExitTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/JvmExitTest.java). To get the exception back, run a `Callable` through a `FutureTask` or an executor and call `get()`, which wraps it in `ExecutionException` [Lab: StartAndRunTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/StartAndRunTest.java). Why it exists: within one thread, exceptions do propagate up the call stack, and `start()` looks like just another call.
- **"`setDaemon(true)` can be called any time."** Correction: only before `start()`; on a live thread it throws `IllegalThreadStateException` [Lab: DaemonAndPriorityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/DaemonAndPriorityTest.java). Why it exists: other setters on `Thread`, such as `setName` and `setPriority`, also work on a running thread [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java).

Drilled in [Q11.03](#q11-03), [Q11.04](#q11-04), [Q11.05](#q11-05) and [Q11.11](#q11-11).

## 3. Thread states and scheduling: `sleep`, `join` and `yield`
<!-- ledger: core-java-240-04-14, core-java-pdf-01-57, core-java-240-04-32, core-java-240-04-33, core-java-240-04-34, core-java-240-04-35, core-java-pdf-01-48, core-java-pdf-01-30, core-java-240-04-15, core-java-pdf-02-01, core-java-pdf-02-27, core-java-pdf-03-23, core-java-pdf-01-23, core-java-pdf-01-53, core-java-pdf-03-48, core-java-240-04-17, core-java-pdf-02-43, honeywell-optum-md-01-28, core-java-240-04-36, core-java-pdf-01-41, core-java-240-04-37, core-java-240-04-38, core-java-240-04-39, core-java-240-04-40, core-java-240-04-41, core-java-240-04-42, core-java-240-05-05, core-java-240-05-06 -->
### The problem it solves

A dashboard built on the JVM's thread metrics shows 200 request threads, all `RUNNABLE`, and the on-call engineer reads that as "200 threads busy on the CPU": the service needs more cores. The host's CPU is at 4%. The threads are not computing; every one of them is inside a socket read, waiting for a downstream service that stopped answering. `RUNNABLE` never meant "running on a CPU", and adding cores changes nothing.

A second team "fixes" a flaky test by adding `Thread.sleep(500)` before an assertion, then raises it to 2,000 when the build server is busy. The test is slower and still flaky, because a sleep only makes a race less likely; it does not order anything. A third team gives its payment thread `MAX_PRIORITY` so that it "goes first", and nothing changes on their Linux servers, because there the JVM does not pass Java priorities to the operating system at all.

All three needed the same model: what each of the six thread states actually means, who decides which runnable thread gets a CPU, and what `sleep`, `join` and `yield` do and, more importantly, do not promise.

### Mental model

Go back to the workers from [§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities). A worker who has been hired but not sent out is **new**. A worker who is out on the floor and able to work is **runnable**: maybe at a machine right now, maybe waiting for a free machine, maybe standing at a counter where a supplier (the operating system) is handling their request. The floor manager does not know which of those, and does not care: from the shop's point of view all three are "out working". A worker queueing at a locked door that another worker is behind is **blocked**. A worker sitting by a phone until someone calls (`wait`, `join`, `park`) is **waiting**; one who set an alarm clock as well (`sleep`, or a wait with a timeout) is **timed waiting**. A worker who went home is **terminated**, and never comes back.

Who gets a machine is not the shop's decision at all. The building's facilities team (the operating system) hands out machines to every runnable worker of every company in the building. A Java priority is a note a worker pins to their shirt; the facilities team may read it, or may have a rule never to read notes. `yield` is the worker saying "I can step aside for a moment if anyone is queueing"; `sleep` is "do not give me a machine for at least this long", and they keep any keys they hold while they sleep.

```mermaid
stateDiagram-v2
    [*] --> NEW: constructor or unstarted
    NEW --> RUNNABLE: start
    RUNNABLE --> BLOCKED: enter synchronized, monitor held by another thread
    BLOCKED --> RUNNABLE: monitor acquired
    RUNNABLE --> WAITING: wait, join or park with no time limit
    WAITING --> RUNNABLE: join or park ends - thread ended, unpark, interrupt
    WAITING --> BLOCKED: wait notified or interrupted, must re-enter the monitor
    RUNNABLE --> TIMED_WAITING: sleep, wait, join or parkNanos with a time limit
    TIMED_WAITING --> RUNNABLE: sleep, join or park ends - time elapses, woken, interrupt
    TIMED_WAITING --> BLOCKED: wait(long) notified, timed out or interrupted
    RUNNABLE --> TERMINATED: run returns or throws
    TERMINATED --> [*]
    note right of RUNNABLE
        on a CPU, ready for one, or blocked
        in the OS - socket read, accept, file I/O
    end note
```

What to notice: `BLOCKED` is reserved for one thing, waiting to enter (or, after `wait`, re-enter) a `synchronized` monitor (the lock built into every Java object, [§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)); a thread leaving `wait` must re-acquire the monitor, so it is `BLOCKED` while another thread holds it, whereas `sleep`, `join` and parking return straight to `RUNNABLE`; every other way of waiting is `WAITING` or `TIMED_WAITING`, depending only on whether a time limit was given. And a thread blocked in the operating system, such as one waiting for bytes on a socket, stays `RUNNABLE`: the JVM's states describe what the thread is doing in Java, not what the kernel is doing with it.

### How it actually works

**Six states, and what each one means.** `Thread.State` has exactly six values, and "a thread can be in only one state at a given point in time. These states are virtual machine states which do not reflect any operating system thread states" [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html). The Javadoc defines each one by the calls that cause it:

| State | The Javadoc's definition | Caused by | Checked in the lab |
|---|---|---|---|
| `NEW` | "a thread which has not yet started" | a constructor, `Thread.Builder.unstarted` | before `start()` |
| `RUNNABLE` | "executing in the Java virtual machine but it may be waiting for other resources from the operating system such as processor" | `start()`; returning from any wait | a spinning thread; a thread in `ServerSocket.accept()`; a thread in a socket `read` |
| `BLOCKED` | "blocked waiting for a monitor lock … to enter a synchronized block/method or reenter a synchronized block/method after calling `Object.wait`" | `synchronized` on a monitor another thread holds | a contender while the test holds the lock |
| `WAITING` | waiting "for another thread to perform a particular action" | `Object.wait()`, `Thread.join()` and `LockSupport.park()`, each without a timeout | `wait()`, `join()`, `park()` |
| `TIMED_WAITING` | waiting "for up to a specified waiting time" | `Thread.sleep`, `wait(long)`, `join(long)`, `LockSupport.parkNanos`, `parkUntil` | `sleep`, `join(long)`, `parkNanos` |
| `TERMINATED` | "The thread has completed execution." | `run()` returning or throwing | after `join()` |

Every row was checked in the lab by putting a thread into that situation and reading `getState()` [Lab: ThreadStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/ThreadStatesTest.java) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). There is no `RUNNING`, `READY`, `SLEEPING` or `DEAD` state; those words come from operating-system textbooks and older Java books, and they show up in interview answers as if they were Java's.

Three details matter more than the list. First, `BLOCKED` is only for monitors: a thread waiting for a `ReentrantLock`, a `Semaphore`, a `BlockingQueue` or a `Future` is parked inside `java.util.concurrent`, so it is `WAITING` or `TIMED_WAITING`: `ReentrantLock` and `Semaphore` are built on `AbstractQueuedSynchronizer`, which waits with `LockSupport.park`, and `FutureTask.get` parks too [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java) [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java). The lab shows `park()` as `WAITING`, and [12 § 2](12-concurrency-locks-atomics-collections.md#2-condition-locksupport-and-the-abstractqueuedsynchronizer) teaches those classes. Second, `RUNNABLE` covers a thread blocked in the operating system: in the lab, a thread waiting in `ServerSocket.accept()` on loopback and a thread waiting in a socket `read` both report `RUNNABLE`, their top stack frame is a native method (`Net.accept`, `SocketDispatcher.read0`), and the accepting thread used less than 100 ms of CPU over a 300 ms window (0 ns over 500 ms in a manual probe) [Lab: ThreadStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/ThreadStatesTest.java). Third, a thread only ever enters a waiting state through its own call: another thread can cause it, by holding the monitor it wants or by being the thread it joins, but the waiting thread's own `synchronized`, `wait`, `join`, `sleep` or `park` is what changes its state.

**`getState()` is for monitoring, not for coordination.** The method's Javadoc says it "is designed for use in monitoring of the system state, not for synchronization control" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). The value is a snapshot that can be wrong by the time you act on it: in the lab, a worker reads as `WAITING`, the test releases it, and a moment later the same thread is `TERMINATED` while the variable still says `WAITING` [Lab: ThreadStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/ThreadStatesTest.java). Code that does `if (worker.getState() == WAITING) { … }` to decide what to do next has a check-then-act race ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)). Coordinate with `join`, latches or queues ([12](12-concurrency-locks-atomics-collections.md)); use states for dumps, metrics and tests that wait for a thread to get somewhere. Reading the same states in a thread dump, with their lock lines, is [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention).

**Who picks the next thread: the scheduler.** A platform thread is "typically mapped 1:1 to kernel threads scheduled by the operating system" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). The JVM does not run a scheduler of its own for platform threads; when there are more runnable threads than cores, the operating system decides which ones run and for how long. The JLS chapter on threads defines what threads may see of each other's memory, and never mentions priorities or a scheduling policy [Doc: JLS 25 ch. 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html), so no order among runnable threads is guaranteed, and correct code never depends on one. Virtual threads are the exception: they are "scheduled by the Java runtime rather than the operating system" on a few carrier platform threads [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java), and `sleep`, `join` and `yield` on a virtual thread are handled by that scheduler (the source branches to `VirtualThread` for each) rather than by a system call; that is [14](14-concurrency-virtual-threads.md)'s subject.

**Priorities: a hint the JVM may not even pass on.** `MIN_PRIORITY` is 1, `NORM_PRIORITY` 5 and `MAX_PRIORITY` 10 ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities) covers setting and inheriting them). The JDK 25 `Thread` Javadoc says what the value is (a number, capped by the thread group, fixed at 5 for virtual threads) and nothing about what it does to scheduling [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). What it does is the JVM's and the operating system's business. In HotSpot the flag `ThreadPriorityPolicy` decides: its default, 0, is described as "On Linux thread priorities are ignored because the OS does not support static priority in SCHED_OTHER scheduling class which is the only choice for non-root, non-realtime applications", and 1 ("Aggressive") maps Java priorities over the whole native range and "on Linux/BSD/macOS … requires root privilege or an extended capability" [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). The Linux code matches the description: `os::set_native_priority` returns at once when the policy is 0, and with policy 1 it calls `setpriority` with a nice value from a table that maps Java 1 to nice 4, 5 to nice 0 and 10 to nice −5 [Src: HotSpot jdk-25-ga, os_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/os_linux.cpp). The lab reads each thread's nice value from `/proc` in a child JVM: by default the `MIN_PRIORITY` and `MAX_PRIORITY` threads have the same nice value as the process, and with `-XX:ThreadPriorityPolicy=1` the `MIN_PRIORITY` thread has nice 4 [Lab: PriorityPolicyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/PriorityPolicyTest.java). Other operating systems map priorities differently, so the portable answer stays the same: a priority is a hint, and a program that is only correct with the right priorities is not correct.

**`sleep`: pause the calling thread, keep the locks.** `sleep` is a static method that always acts on the current thread: `worker.sleep(1000)` compiles and puts the *caller* to sleep, not `worker`. It "causes the currently executing thread to sleep (temporarily cease execution) for the specified number of milliseconds, subject to the precision and accuracy of system timers and schedulers. The thread does not lose ownership of any monitors" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). In the lab a thread sleeps inside `synchronized (lock)`: `Thread.holdsLock(lock)` is true in the sleeper, and a second thread that tries to enter stays `BLOCKED` for as long as the sleeper is `TIMED_WAITING` [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java). When the time is up the thread becomes runnable again; when it actually runs depends on "scheduling and the availability of processors" [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3), so a sleep is never an exact delay. The overloads differ at the edges: `sleep(long)` with a negative value throws `IllegalArgumentException("timeout value is negative")`, while `sleep(Duration)` (Java 19) with a negative duration "is a no-op" and returns at once [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java). `sleep` throws `InterruptedException` if the thread is interrupted, and "the interrupted status of the current thread is cleared when this exception is thrown"; in the lab, a thread that interrupts itself and then calls `sleep` throws at once with the flag already false. What to do with that exception is [§4](#4-interruption-cooperative-cancellation-and-interruptedexception)'s subject.

**`sleep` and `yield` carry no memory guarantees.** The JLS is explicit: "neither `Thread.sleep` nor `Thread.yield` have any synchronization semantics". The compiler does not have to write register-cached values back to memory before either call or reload them after, and its own example is the loop `while (!this.done) Thread.sleep(1000);` over a non-`volatile` field: "the compiler is free to read the field `this.done` just once, and reuse the cached value in each execution of the loop. This would mean that the loop would never terminate, even if another thread changed the value of `this.done`" [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3). A sleep in a polling loop therefore does not make the loop see another thread's write; `volatile` ([§9](#9-volatile-visibility-and-ordering-without-atomicity)) or a lock does. Why this is allowed is the memory model's story ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)).

**`join`: wait for another thread to end, and see what it did.** `join(millis)` "waits at most `millis` milliseconds for this thread to terminate. A timeout of `0` means to wait forever", and `join()` behaves exactly like `join(0)` [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). For platform threads the implementation note says how: "a loop of `this.wait` calls conditioned on `this.isAlive`. As a thread terminates the `this.notifyAll` method is invoked", and it adds that applications should not call `wait`, `notify` or `notifyAll` on `Thread` objects themselves, because they would interfere with that loop. That is why a thread in `join()` is `WAITING` and one in `join(millis)` is `TIMED_WAITING` [Lab: ThreadStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/ThreadStatesTest.java). Two edge cases differ between overloads, both checked in the lab: `join()` on a thread that was never started returns at once (the thread is not alive), while `join(Duration)` (Java 19) throws `IllegalThreadStateException("Thread not started")`; `join(Duration)` also returns a `boolean`, `false` when the time ran out and the thread is still alive [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java). Like `sleep`, `join` throws `InterruptedException` and clears the flag.

`join` also has memory semantics, unlike `sleep`: "The final action in a thread T1 synchronizes-with any action in another thread T2 that detects that T1 has terminated. T2 may accomplish this by calling `T1.isAlive()` or `T1.join()`" [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4). Everything the joined thread wrote is visible to the joining thread after `join` returns, with no `volatile` and no lock. [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before) builds the happens-before rules this edge belongs to; the Code below uses it.

**`yield`: a hint that the thread could step aside.** `yield` is "a hint to the scheduler that the current thread is willing to yield its current use of a processor. The scheduler is free to ignore this hint", and "it is rarely appropriate to use this method" (the Javadoc names debugging, testing and building concurrency control constructs) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). The thread stays `RUNNABLE`, keeps its monitors, and `yield` does not throw `InterruptedException`: in the lab a thread yields in a loop inside `synchronized`, stays `RUNNABLE`, and a contender stays `BLOCKED`; an interrupted thread that yields still has its flag set afterwards [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java). In HotSpot a platform thread's `yield` goes through the native `JVM_Yield` to `os::naked_yield`, which on Linux and the other POSIX systems is a plain `sched_yield()` call [Src: JDK 25, Thread.c](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/native/libjava/Thread.c) [Src: HotSpot jdk-25-ga, jvm.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/prims/jvm.cpp) [Src: HotSpot jdk-25-ga, os_posix.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/posix/os_posix.cpp); what the kernel does with it depends on who else is runnable on that core.

**`Thread.onSpinWait()`: a hint for busy-wait loops.** Since Java 9 ([JEP 285](https://openjdk.org/jeps/285)), a loop that spins until another thread sets a flag can call `Thread.onSpinWait()` in each iteration. It tells the runtime "that it is busy-waiting", and "the code above would remain correct even if the `onSpinWait` method was not called at all. However on some architectures the Java Virtual Machine may issue the processor instructions to address such code patterns in a more beneficial way" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); JEP 285 calls it "a pure hint" for which "a no-op is a valid implementation" [Doc: JEP 285](https://openjdk.org/jeps/285). The Javadoc's own example spins on a `volatile` field: the hint does nothing for visibility. Spinning is for waits measured in microseconds inside concurrency libraries; application code waits by blocking ([12](12-concurrency-locks-atomics-collections.md)).

> [!NOTE]
> **Framework vs language.** JLS vs HotSpot: *the JLS* defines what threads may see of each other's writes ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)) and that `sleep` and `yield` have no synchronization semantics, and says nothing about which runnable thread runs next or what a priority does [Doc: JLS 25 ch. 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html). *The `Thread` API* defines the six states, the priority range and the contracts of `sleep`, `join`, `yield` and `onSpinWait`, which are hints wherever scheduling is involved [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). *HotSpot* decides how those hints reach the operating system: on Linux it does not pass priorities on at all under the default `ThreadPriorityPolicy=0`, and `yield` is `sched_yield()` [Src: HotSpot jdk-25-ga, os_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/os_linux.cpp) [Src: HotSpot jdk-25-ga, os_posix.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/posix/os_posix.cpp). *The operating system* picks which threads run. An answer that says "the JVM schedules higher-priority threads first" mixes up all four layers.

### Code

The first example builds one thread per state, so that a test (or a reader with a debugger) can see each state on demand. The approach: one factory method per situation, each returning an unstarted daemon thread whose task puts it in that state and ends cleanly when it is interrupted or its socket is closed.

1. `spinner` loops on a flag with `Thread.onSpinWait()`: `RUNNABLE` on a CPU.
2. `sleeper` sleeps for an hour: `TIMED_WAITING`; `waiter` calls `wait()` in a loop: `WAITING` (and the monitor is free while it waits); `joiner` joins another thread: `WAITING`.
3. `contender` tries to enter a `synchronized` block: `BLOCKED` while someone else holds the monitor.
4. `acceptor` and `reader` block in the operating system on a socket: `RUNNABLE`, though they use no CPU.

```java
package dev.interview.concurrency.m11.s03;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

// Unstarted daemon threads, each built to sit in one Thread.State once started (§3). Every scene ends when the
// thread is interrupted, when its socket is closed, or when the thing it waits for happens.
public final class StateScenes {

    private StateScenes() {}

    // RUNNABLE: busy on a CPU (or ready to be), checking a flag in a loop.
    public static Thread spinner(String name, AtomicBoolean stop) {
        return daemon(name, () -> {
            while (!stop.get()) {
                Thread.onSpinWait();
            }
        });
    }

    // TIMED_WAITING: inside Thread.sleep.
    public static Thread sleeper(String name) {
        return daemon(name, () -> {
            try {
                Thread.sleep(Duration.ofHours(1));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    // WAITING: inside lock.wait(), which released the monitor of lock.
    public static Thread waiter(String name, Object lock) {
        return daemon(name, () -> {
            synchronized (lock) {
                try {
                    while (true) {
                        lock.wait();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
    }

    // BLOCKED: trying to enter a synchronized block whose monitor another thread holds.
    public static Thread contender(String name, Object lock) {
        return daemon(name, () -> {
            synchronized (lock) {
                // entered: the scene is over as soon as the monitor is free
            }
        });
    }

    // WAITING: inside target.join(), until target terminates.
    public static Thread joiner(String name, Thread target) {
        return daemon(name, () -> {
            try {
                target.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    // RUNNABLE, although it uses no CPU: blocked in the operating system, waiting for a connection.
    public static Thread acceptor(String name, ServerSocket server) {
        return daemon(name, () -> {
            try (Socket accepted = server.accept()) {
                accepted.getInputStream().close();
            } catch (IOException e) {
                // the server socket was closed: the scene is over
            }
        });
    }

    // RUNNABLE, although it uses no CPU: blocked in the operating system, waiting for bytes.
    public static Thread reader(String name, Socket socket) {
        return daemon(name, () -> {
            try {
                socket.getInputStream().read();
            } catch (IOException e) {
                // the socket was closed: the scene is over
            }
        });
    }

    private static Thread daemon(String name, Runnable scene) {
        return Thread.ofPlatform().name(name).daemon(true).unstarted(scene);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s03/StateScenes.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s03/StateScenes.java)</sub>

Each scene reports the state its comment names, and the two socket scenes report `RUNNABLE` with a native method on top of the stack [Lab: ThreadStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/ThreadStatesTest.java).

A test that needs a thread to *be* somewhere before it acts cannot sleep and hope ([Failure modes](#failure-modes-and-operations-2)), and there is no event for "this thread is now blocked". The approach: poll with a deadline, and fail with a message that names the thread and its actual state.

1. `awaitState` reads `getState()` until it matches, parking for a millisecond between reads, and throws once the deadline (5 s by default) has passed.
2. `awaitWaiting` accepts either waiting state, for code that may or may not use a timeout.
3. `awaitInNative` covers the case the states cannot show: a thread blocked in the operating system is `RUNNABLE` before and during the call, so it waits until the top stack frame is a native method.

```java
package dev.interview.concurrency.m11.support;

import java.time.Duration;
import java.util.concurrent.locks.LockSupport;

// Waits, with a deadline, until another thread is where a test needs it. No API signals "this thread is now
// blocked", so the only option is to poll getState() (or the stack) with short timed parks (§3). §4, §6, §7
// and the exercises use it instead of sleeping.
public final class ThreadStates {

    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);

    private static final long POLL_NANOS = Duration.ofMillis(1).toNanos();

    private ThreadStates() {}

    public static void awaitState(Thread thread, Thread.State expected) {
        awaitState(thread, expected, DEFAULT_TIMEOUT);
    }

    public static void awaitState(Thread thread, Thread.State expected, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (thread.getState() != expected) {
            failIfLate(deadline, thread, "state " + expected);
            LockSupport.parkNanos(POLL_NANOS);
        }
    }

    // WAITING or TIMED_WAITING: the thread called wait, join, sleep or park, with or without a timeout.
    public static void awaitWaiting(Thread thread) {
        long deadline = System.nanoTime() + DEFAULT_TIMEOUT.toNanos();
        while (!isWaiting(thread.getState())) {
            failIfLate(deadline, thread, "WAITING or TIMED_WAITING");
            LockSupport.parkNanos(POLL_NANOS);
        }
    }

    // The thread is executing a native method, for example blocked in the operating system on a socket. Its state
    // stays RUNNABLE before and during the call, so only the stack shows that it got there.
    public static void awaitInNative(Thread thread) {
        long deadline = System.nanoTime() + DEFAULT_TIMEOUT.toNanos();
        while (!inNative(thread)) {
            failIfLate(deadline, thread, "a native method");
            LockSupport.parkNanos(POLL_NANOS);
        }
    }

    private static boolean isWaiting(Thread.State state) {
        return state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING;
    }

    private static boolean inNative(Thread thread) {
        StackTraceElement[] stack = thread.getStackTrace();
        return stack.length > 0 && stack[0].isNativeMethod();
    }

    private static void failIfLate(long deadline, Thread thread, String target) {
        if (System.nanoTime() - deadline > 0) {
            throw new IllegalStateException(
                    thread.getName() + " did not reach " + target + "; it is " + thread.getState());
        }
    }
}
```
<sub>Source: [labs/concurrency/src/test/java/dev/interview/concurrency/m11/support/ThreadStates.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/support/ThreadStates.java)</sub>

This is a test helper and uses `getState()` exactly as the Javadoc intends, to observe; the threads under test are still coordinated with latches, `join` and monitors. The rest of this module's lab uses it instead of sleeping.

The third example uses `join` as a hand-off. The approach: split an array in two, sum the left half on a worker thread and the right half on the caller, and combine after `join`.

1. The worker writes its result into a one-element array, a plain write with no `volatile` and no lock.
2. The caller sums its own half in the meantime, so both halves are computed at once.
3. `worker.join()` waits for the worker to terminate; the JLS §17.4.4 edge guarantees that the caller then sees the worker's write.

```java
package dev.interview.concurrency.m11.s03;

// join() as a hand-off: the worker writes its result to a plain array slot, with no volatile and no lock, and the
// caller reads it only after join() returns. Everything the worker did happens-before join() returns (JLS §17.4.4).
public final class SplitSum {

    private SplitSum() {}

    public static long sum(long[] values) throws InterruptedException {
        int middle = values.length / 2;
        long[] leftResult = new long[1]; // written by the worker, read by the caller after join()
        Thread worker = Thread.ofPlatform().name("sum-left").start(() -> leftResult[0] = sumRange(values, 0, middle));
        long right = sumRange(values, middle, values.length); // the caller works on the other half meanwhile
        worker.join(); // waits for termination; without it, leftResult[0] may still be 0 or not yet visible
        return leftResult[0] + right;
    }

    private static long sumRange(long[] values, int from, int to) {
        long total = 0;
        for (int i = from; i < to; i++) {
            total += values[i];
        }
        return total;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s03/SplitSum.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s03/SplitSum.java)</sub>

`SplitSum.sum` over 1 to 100,000 returns 5,000,050,000 in 20 of 20 repetitions [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java). The repetitions do not prove the guarantee (a missing edge can go unnoticed for millions of runs, [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)); the JLS rule does. Remove the `join()` and the caller may add a `0` that the worker has not written yet. For real work, an executor and a `Future` ([13 § 1](13-concurrency-executors-and-completablefuture.md#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)) give the same hand-off with a pool and error handling.

### Failure modes and operations

- **Counting `RUNNABLE` threads as CPU load.** A thread blocked in a socket read, an `accept`, a JDBC call waiting for the database or a file read is `RUNNABLE` [Lab: ThreadStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/ThreadStatesTest.java), so a metric of "runnable threads" (from `ThreadMXBean`, a JMX exporter or a dump) mixes threads that compute with threads that wait for the network. Measure CPU per thread instead: the `cpu=` field of two dumps a few seconds apart ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), or per-thread CPU time ([10 §11](10-jvm-performance-and-troubleshooting.md#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)), and look at the top frames: a native socket or file method on top means waiting.
- **`sleep`-based polling.** A loop that checks a condition and sleeps between checks adds up to one full interval of latency to every event, wakes up for nothing when there is no event, and, over a non-`volatile` field, may never see the change at all [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3). Block on something that is signalled instead: `join`, `wait`/`notifyAll` ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)), a `BlockingQueue` or a latch ([12](12-concurrency-locks-atomics-collections.md)), a scheduled executor for periodic work ([13 § 6](13-concurrency-executors-and-completablefuture.md#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)).
- **`sleep` to "fix" a race in a test.** A sleep makes one interleaving more likely on the machine where it was tuned; a busier build server picks another, and the test fails again, only slower. Wait for the condition itself, with a bound: a latch, `join` with a timeout, or a polling helper with a deadline such as `ThreadStates` above.
- **Sleeping while holding a lock.** `sleep` keeps every monitor the thread holds [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java), so a retry back-off or a rate-limit pause inside `synchronized` turns into every other caller `BLOCKED` for the whole pause. In a dump that is one `TIMED_WAITING (sleeping)` thread holding a lock and a queue of `BLOCKED` threads waiting for it ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). Move the pause outside the lock.
- **Priorities used for correctness.** Code that is only right when one thread runs before another, with priorities to arrange it, behaves differently per operating system and JVM flag, and on Linux with HotSpot's default policy the priorities do nothing [Lab: PriorityPolicyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/PriorityPolicyTest.java). Make the order explicit with `join`, a latch or a queue.
- **Unbounded waits.** `join()`, `wait()` and `park()` wait forever, so one thread that never ends or never signals leaves its waiter `WAITING` indefinitely. Prefer the timed forms where a bound makes sense (`join(Duration)` returns `false` on timeout instead of hanging) and decide what to do when the time runs out.

> [!IMPORTANT]
> **Production scenario: 200 `RUNNABLE` threads and an idle CPU.** *As the interviewer frames it:* "Our checkout service alerts on 'request threads saturated: 200 of 200 RUNNABLE'. The on-call doubled the pod's CPU limit; nothing improved. Host CPU is 4%, p99 latency went from 150 ms to 30 s, and the error rate is rising. What is going on, and what would you do?"
> **Reasoning.** 200 runnable threads with an idle CPU is a contradiction only if `RUNNABLE` means "on a CPU", and it does not: it also covers threads blocked in the operating system [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html) [Lab: ThreadStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/ThreadStatesTest.java). Hypotheses, in order: (1) the threads wait on a slow or dead dependency over the network; (2) they wait on disk; (3) they really compute, and the CPU metric is wrong or throttled. Evidence: take two or three thread dumps a few seconds apart (`jcmd <pid> Thread.print`, [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). If the request threads' `cpu=` values do not grow and their top frames are a native socket read under the HTTP client of the fraud-check call, hypothesis 1 is confirmed; per-thread CPU ([10 §11](10-jvm-performance-and-troubleshooting.md#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)) and the client's latency metric tell the same story. Hypothesis 3 would show growing `cpu=` and application frames on top. Fix: set connect and read timeouts on the client (`HttpURLConnection`, for one, waits forever unless you set them, [07 §8](07-java-modern-language-features.md#8-httpclient-and-the-library-changes-worth-knowing)), and stop one dependency from taking every request thread (a separate bounded pool or a concurrency limit for that call, [13 § 5](13-concurrency-executors-and-completablefuture.md#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)). More CPU could never help, because no thread was waiting for a CPU. Prevention: alert on per-thread CPU and on the dependency's latency, not on the count of `RUNNABLE` threads, and treat "all request threads busy" as a symptom to diagnose with a dump.

> [!NOTE]
> **Version notes.** Java 5: `Thread.State` and `getState()` added (`@since 1.5`) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Java 9: `Thread.onSpinWait()` [Doc: JEP 285](https://openjdk.org/jeps/285). Java 19: `sleep(Duration)` and `join(Duration)` added (`@since 19`) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Java 21: virtual threads final [Final since Java 21, JEP 444]; on a virtual thread, `sleep`, `join` and `yield` are handled by the JDK's virtual-thread scheduler (in the JDK 25 source each method branches to `VirtualThread`, [14](14-concurrency-virtual-threads.md)). Java 25 (default): the `long` overloads are unchanged, so code from Java 8 behaves the same; prefer the `Duration` overloads in new code for their units and, for `join`, the `boolean` result.

### Best practices and anti-patterns

- **Read thread states as observations, never as signals**, because `getState()` is "designed for use in monitoring … not for synchronization control" and its value can be stale before you act on it; coordinate with `join`, latches or queues.
- **Diagnose "busy" threads by CPU time and top frames, not by state**, because `RUNNABLE` includes every thread blocked in the operating system.
- **Never `sleep` to order threads or to wait for a condition**, because a sleep guarantees no ordering and no visibility [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3); block on the condition itself.
- **Do not sleep, block on I/O or wait on another lock while holding a monitor**, because every other thread that needs that monitor is `BLOCKED` for the whole time.
- **Use `join` (or a `Future`) to hand results from a thread you own**, because its happens-before edge makes the writes visible without extra synchronization; prefer `join(Duration)` with a bound and check its result.
- **Prefer the `Duration` overloads of `sleep` and `join`**, because the unit is in the type and `join(Duration)` reports whether the thread ended.
- **Leave `yield` and `onSpinWait` to concurrency libraries**, because both are hints whose effect depends on the JVM, the operating system and the hardware; application code blocks instead of spinning.
- **Do not call `wait`, `notify` or `notifyAll` on `Thread` objects, and do not lock them for your own purposes**, because `join` is built on `wait`/`notifyAll` on the same object and the Javadoc recommends against it.
- **Security:** never let a request choose a sleep or wait duration (a "retry after" or "delay" parameter) without a cap, because each sleeping request holds a thread, and a client that sets long delays can occupy every request thread with only as many calls as there are request threads, sent once.

### Misconceptions and traps

- **"There is a `RUNNING` state."** Correction: Java has six states and running and ready are both `RUNNABLE`; the Javadoc says the states "do not reflect any operating system thread states" [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html). Why it exists: operating-system courses draw a ready/running/blocked diagram, and many Java tutorials copied it.
- **"A thread waiting for I/O is `BLOCKED`."** Correction: it is `RUNNABLE`; `BLOCKED` is only for waiting on a monitor [Lab: ThreadStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/ThreadStatesTest.java). Why it exists: "blocking I/O" uses the same word, and the operating system does consider the thread blocked.
- **"A thread waiting for a `ReentrantLock` is `BLOCKED`."** Correction: it is parked, so `WAITING` or `TIMED_WAITING` [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html); the lab shows `park()` as `WAITING`. Why it exists: in everyday language any thread that cannot get a lock is "blocked".
- **"`sleep` releases the lock."** Correction: "the thread does not lose ownership of any monitors" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java); only `wait` releases the monitor it is called on ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)). Why it exists: `sleep` and `wait` both pause a thread and both throw `InterruptedException`, so they get described together.
- **"`t.sleep(1000)` makes thread `t` sleep."** Correction: `sleep` is static and always pauses the calling thread [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Why it exists: Java allows a static method to be called through an instance expression, so the call looks like it targets `t`.
- **"`yield` gives the CPU to another thread."** Correction: it is a hint that "the scheduler is free to ignore" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); with no other runnable thread on that core the caller simply continues, and the thread stays `RUNNABLE` and keeps its monitors. Why it exists: the name promises more than the method, and on a single-core machine it often did look like a hand-over.
- **"A higher priority thread runs first."** Correction: the JLS specifies no scheduling order, and in HotSpot on Linux priorities are not passed to the operating system by default [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp) [Lab: PriorityPolicyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/PriorityPolicyTest.java). Why it exists: the Java 8 `Thread` Javadoc said "threads with higher priority are executed in preference to threads with lower priority" [Doc: Java 8 API, Thread](https://docs.oracle.com/javase/8/docs/api/java/lang/Thread.html); the JDK 25 Javadoc no longer says it.
- **"`join(0)` returns at once" or "`sleep(0)` and `join(0)` are the same kind of zero."** Correction: for `join`, a timeout of 0 "means to wait forever" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Why it exists: `sleep(0)` means no pause at all, and the two methods look alike.

Drilled in [Q11.06](#q11-06), [Q11.07](#q11-07) and [Q11.08](#q11-08).

## 4. Interruption: cooperative cancellation and `InterruptedException`
<!-- ledger: core-java-240-04-43, core-java-pdf-03-08, core-java-pdf-01-27, core-java-240-05-07 -->
### The problem it solves

A user starts an export of two years of orders, sees it will take twenty minutes, and presses Cancel. The UI says "cancelled". On the server, the export thread keeps reading rows, building the file and calling the storage service until it finishes, because the cancel endpoint called `interrupt()` on the thread and the export loop never looked. Ten users who change their minds leave ten threads and ten database connections busy with work nobody will download.

A second service is redeployed. The orchestrator sends the stop signal, Spring closes its executors, `shutdownNow()` returns, and the pod still takes the full 30-second grace period to stop, because one worker catches `InterruptedException` around its `sleep`, logs it, and goes back to polling. The orchestrator then kills the process in the middle of a batch.

Both teams expected a way to *make* a thread stop. Java has none that is safe. What it has is a protocol: one thread asks, and the other thread checks, cleans up and stops at a point it chooses. This section teaches that protocol: the interrupt status, which calls respond to it and how, the two correct ways to handle `InterruptedException`, and what to do with the calls that ignore interruption altogether.

### Mental model

Interruption is a note slipped under a worker's door: "please stop what you are doing". Slipping the note does not touch the worker. If the worker is asleep at their desk (`sleep`), waiting by the phone (`wait`, `join`) or standing in a queue (`BlockingQueue.take`), the note wakes them up and they find it at once, as an `InterruptedException`. If the worker is busy computing, the note sits on the floor until they glance at it, and a worker who never glances never stops. If the worker is on the phone with a supplier who is not answering (a classic socket read), the note does not reach them at all; the only way to free them is to cut the line (close the socket).

What the worker does with the note is their decision. A good worker who cannot finish the job tells their manager that they were asked to stop (propagates the exception), or puts the note back on the desk where the manager will see it (restores the status) before leaving. A bad worker reads the note, throws it in the bin and carries on: the request is lost, and nobody else can see it was ever made.

```mermaid
sequenceDiagram
    participant C as Controller (cancel endpoint, shutdownNow)
    participant W as Worker thread
    W->>W: Thread.sleep(pause) inside the work loop
    C->>W: worker.interrupt() sets the interrupt status
    Note over W: sleep wakes, clears the status,<br/>throws InterruptedException
    alt the method can declare it
        W->>W: propagate InterruptedException to the caller
    else run() or an interface that cannot declare it
        W->>W: Thread.currentThread().interrupt() restores the status
    end
    W->>W: finally: release resources, record CANCELLED
    W-->>C: run() returns, the thread terminates
    C->>W: join(timeout) returns true
```

What to notice: the controller's only action is `interrupt()`, which returns at once; every decision after that (where to stop, what to clean up, what to report) is made by the worker, at a point where its own data is consistent. That is what makes interruption safe where `Thread.stop` was not.

### How it actually works

**The interrupt status, and the three methods that touch it.** Every thread has one boolean, its *interrupt status* (also called the interrupt flag). `t.interrupt()` sets it; `t.isInterrupted()` reads it without changing it; the static `Thread.interrupted()` reads the *current* thread's status and clears it, so "if this method were to be called twice in succession, the second call would return false" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). In the lab, a thread that interrupts itself reads `true`, `true` from two `isInterrupted()` calls and then `true`, `false` from two `Thread.interrupted()` calls [Lab: InterruptStatusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/InterruptStatusTest.java). The JLS defines the same action: `interrupt` sets the status to true and, if the thread is in some object's wait set, removes it from that set; `isInterrupted` observes the status, and "the static method `Thread.interrupted` may be invoked by a thread to observe and clear its own interruption status" [Doc: JLS 25 §17.2.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.3). Two details of the JDK 25 source are worth knowing. `interrupt()` writes the Java field first and then calls into the VM, "Setting the interrupt status must be done before reading nioBlocker" (the channel hook below). And interrupting a thread that is not alive "need not have any effect", but "in the JDK Reference Implementation, interruption of a thread that is not alive still records that the interrupt request was made" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java): in the lab, a thread interrupted before `start()` sees its status already set when its `run` begins [Lab: InterruptStatusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/InterruptStatusTest.java).

**What wakes up, and why.** In HotSpot, the VM side of `interrupt()` is `JavaThread::interrupt`, which unparks three per-thread events: the one `Thread.sleep` waits on, the one `LockSupport.park` waits on ("For JSR166 LockSupport.park"), and the one monitor waits use ("For ObjectMonitor") [Src: HotSpot jdk-25-ga, javaThread.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/javaThread.cpp). A thread blocked anywhere else, such as inside a `read` system call on a socket, is not waiting on any of those events, so nothing wakes it. That one fact explains the whole table below: every call that responds to interruption is either built on sleep, park or monitor wait, or registers its own hook for the interrupt (the NIO channels).

| The thread is blocked in | What `interrupt()` does | Status afterwards | Checked in the lab |
|---|---|---|---|
| `Thread.sleep` | wakes it; `InterruptedException` ("sleep interrupted") | cleared | yes |
| `Object.wait` | removes it from the wait set; it re-acquires the monitor, then `InterruptedException` | cleared | yes, including the re-acquire |
| `Thread.join` | wakes it (`join` is a `wait` loop, [§3](#3-thread-states-and-scheduling-sleep-join-and-yield)); `InterruptedException` | cleared | yes |
| `BlockingQueue.take` and `put` (the other `java.util.concurrent` waits: [12 § 10](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)) | wakes it; `InterruptedException` | cleared | `take` |
| `LockSupport.park` | returns normally, no exception | still set | yes |
| I/O on an `InterruptibleChannel` (`SocketChannel`, `FileChannel`, `Pipe`) | closes the channel; `ClosedByInterruptException` | still set | yes (a `Pipe` read) |
| `Selector.select` | returns at once, as if `wakeup` were called | still set | yes |
| a read or `accept` on a classic `java.net.Socket`, on a platform thread | nothing | set, unread | yes |
| entering a `synchronized` block (`BLOCKED`) | nothing; it keeps waiting for the monitor | set, unread | yes |
| a CPU-bound loop | nothing, unless the loop checks | set, until read | yes |

The rows come from the `Thread.interrupt` Javadoc ("its interrupt status will be cleared and it will receive an `InterruptedException`" for `wait`, `join` and `sleep`; the channel is closed and the status set for an `InterruptibleChannel`; a `Selector` returns "just as if the selector's `wakeup` method were invoked"; otherwise the status is just set) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java), the `LockSupport.park` Javadoc (it returns when "some other thread interrupts the current thread", or spuriously, and callers must re-check the condition) [Src: JDK 25, java.util.concurrent.locks.LockSupport](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/LockSupport.java), and the `BlockingQueue` methods' `@throws InterruptedException if interrupted while waiting` [Src: JDK 25, java.util.concurrent.BlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/BlockingQueue.java). The rows were checked in the lab by putting a thread into that situation, interrupting it, and recording the exception and the status the thread saw [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java) [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/CancellationTest.java). Every call the table says responds ended within 2 s of the interrupt; the classic socket read, the monitor entry and the loop that never polls did not. An interrupt that arrives *before* the call has the same effect as one that arrives during it, because these calls check the status before they block (for `wait`, the JLS lists that check before the thread joins the wait set) [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1). In the lab `sleep(Duration.ofHours(1))` on an already interrupted thread throws "sleep interrupted" at once, and a channel read on an interrupted thread closes the channel and throws immediately, as the `InterruptibleChannel` Javadoc promises [Lab: InterruptStatusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/InterruptStatusTest.java) [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java).

**`wait` throws only after it gets the monitor back.** The JLS is precise: the interrupt removes the thread from the wait set, and "this wait will, after re-locking m's monitor, throw `InterruptedException`" [Doc: JLS 25 §17.2.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.3). In the lab, the test holds the monitor while it interrupts a waiting thread: the waiter moves from `WAITING` to `BLOCKED` and has not thrown yet; once the test leaves its `synchronized` block, the waiter throws, and inside its `catch` it holds the monitor and its status is `false` [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java). So a waiter's `catch` block runs with the lock held, and an interrupt is never a way around a lock. When an interrupt and a `notify` race, the JLS allows the thread either to return normally with the interrupt still pending or to throw, never to lose both: if it throws, "some other thread in the wait set must be notified" [Doc: JLS 25 §17.2.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.4). [§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups) builds on this.

**Channels register a hook; classic sockets on platform threads do not.** An `InterruptibleChannel` is interruptible by contract: if a thread blocked in its I/O is interrupted, "the channel [is] closed, the blocked thread [receives] a `ClosedByInterruptException`, and the blocked thread's interrupt status [is] set" [Src: JDK 25, java.nio.channels.InterruptibleChannel](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/channels/InterruptibleChannel.java). The mechanism is the hook that `interrupt()` reads: before blocking, `AbstractInterruptibleChannel.begin()` registers an `Interruptible` as the thread's `nioBlocker`, and `interrupt()` calls it, which closes the channel and so unblocks the system call [Src: JDK 25, java.nio.channels.spi.AbstractInterruptibleChannel](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/channels/spi/AbstractInterruptibleChannel.java) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Note the price: the channel is closed, not just the operation, so the interrupted thread cannot "retry the read"; the channel is gone for every thread that uses it. A classic `java.net.Socket` has no such hook for a platform thread: its Javadoc lists only two cases in which a read is interruptible, a socket that belongs to a `SocketChannel`, and a virtual thread on the default implementation, where the interrupt closes the socket and the read throws `SocketException` with the status set [Src: JDK 25, java.net.Socket](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/Socket.java). In the lab, a platform thread blocked in a loopback socket `read` is still blocked 300 ms after `interrupt()`, with its status set and unread; closing the socket from another thread ends the read with an `IOException` within 2 s [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java). The old deprecation page already gave that advice: "if a thread is waiting on a known socket, you can close the socket to cause the thread to return immediately" [Doc: Java Thread Primitive Deprecation, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/doc-files/threadPrimitiveDeprecation.html). Any library that reads from a classic `Socket` on a platform thread inherits this behavior, which is why its read timeout matters more than any interrupt ([Failure modes](#failure-modes-and-operations-3)). How virtual threads change it is [14](14-concurrency-virtual-threads.md)'s subject.

**Code that computes must ask.** Nothing interrupts a thread that is running Java code: the status is set and stays set until someone reads it [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). In the lab, a counting loop that never reads the status runs a million more iterations after `interrupt()`, and the thread is still alive with `isInterrupted()` true; a prime-counting loop that polls the status stops within 2 s [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/CancellationTest.java). Poll often enough for the cancel latency you need, but not on every tiny step; the Code below polls every 1,024 iterations.

**The two correct responses to `InterruptedException`.** `InterruptedException` is a checked exception, and by the time code catches it the status has already been cleared, so the catch block holds the only remaining evidence of the request [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). There are two correct things to do with it:
1. *Propagate it.* Declare `throws InterruptedException` and let it pass (or catch, clean up and rethrow). The method then tells every caller, in its signature, that it blocks and can be cancelled. This is right for library and service code that blocks: `Retry.withPause` below does it.
2. *Restore the status and return.* Where the method cannot declare it (`Runnable.run`, a callback, an interface you do not own), call `Thread.currentThread().interrupt()` and end the work, so the code that owns the thread (a pool's worker loop, a framework) can see the request. The deprecation page calls it reasserting the exception: a method "not declared to throw this (checked) exception … should 'reinterrupt itself'" [Doc: Java Thread Primitive Deprecation, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/doc-files/threadPrimitiveDeprecation.html).

Swallowing it (an empty `catch`, or a `catch` that logs and continues) is the bug: the status is false, the next blocking call blocks normally, and the request has vanished [Lab: InterruptStatusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/InterruptStatusTest.java). Wrapping it into an unchecked exception is acceptable only if the status is restored first, as the adapter in [05 §9](05-java-lambdas-streams-optional.md#9-checked-exceptions-and-resources-in-lambdas-and-streams) does; how a service layer should treat it is [06 §5](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions) and [Q06.14](06-java-exceptions-strings-io.md#q06-14). The mirror image is code that decides to *throw* `InterruptedException` itself after polling: it should clear the status as it throws, so that it behaves like the JDK's own blocking methods. The JDK does exactly that, `if (Thread.interrupted() … ) throw new InterruptedException();` in `AbstractQueuedSynchronizer.acquireInterruptibly` [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java). That is the one place `Thread.interrupted()` belongs; everywhere else, `isInterrupted()` reads without destroying the evidence.

**Interruption is also a memory edge.** "If thread T1 interrupts thread T2, the interrupt by T1 synchronizes-with any point where any other thread (including T2) determines that T2 has been interrupted (by having an `InterruptedException` thrown or by invoking `Thread.interrupted` or `Thread.isInterrupted`)" [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4). So a reason the controller writes to a plain field *before* calling `interrupt()` (for example "cancelled by user 42") is visible to the worker once it sees the interrupt. [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before) builds the happens-before rules this edge belongs to.

**Why there is no forced stop.** `Thread.stop` made the target throw `ThreadDeath` wherever it happened to be, and "stopping a thread caused it to unlock all the monitors that it had locked … If any of the objects previously protected by these monitors were in an inconsistent state, other threads may have viewed these objects in an inconsistent state"; the damage "could manifest itself at any time after the actual damage occurs, even hours or days in the future" [Doc: Java Thread Primitive Deprecation, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/doc-files/threadPrimitiveDeprecation.html). Picture a transfer that debited one account and was stopped before crediting the other: the lock is released, and every other thread sees the money gone. Catching `ThreadDeath` to repair the damage was impractical, because it could be thrown almost anywhere, including inside the repair. `Thread.suspend` had the opposite flaw: it froze the target with its locks held, so "if the thread that would resume the target thread attempts to lock this monitor prior to calling resume, deadlock results" [Doc: Java Thread Primitive Deprecation, Java SE 8](https://docs.oracle.com/javase/8/docs/technotes/guides/concurrency/threadPrimitiveDeprecation.html). Interruption avoids both problems by giving the decision to the target, which stops only at points where its own state is consistent. Today `stop()` throws `UnsupportedOperationException` and `suspend()`/`resume()` no longer exist (callout below; [07 §10](07-java-modern-language-features.md#10-migration-paths-from-java-8-to-25) has the timeline). Pools and frameworks cancel the same way: `Future.cancel(true)` asks that "the thread executing this task should be interrupted" [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java), and `ExecutorService.shutdownNow()` makes "best-effort attempts" that "typical implementations" carry out with `Thread.interrupt` [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java); both rely on the tasks to respond ([13 § 2](13-concurrency-executors-and-completablefuture.md#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)).

### Code

The first example is cancellable computation. The approach: a CPU-bound loop has no blocking call that could throw, so it reads the status itself at a regular interval, and when it finds a request it throws `InterruptedException` exactly as a JDK blocking method would.

1. Every 1,024 candidates, the loop calls `Thread.interrupted()`, which reads and clears the status.
2. If it was set, the loop throws `InterruptedException` with a message saying how far it got. Clearing while throwing keeps the JDK convention: a caller that catches the exception finds the status cleared, as it would after `sleep`.
3. The method declares `throws InterruptedException`, so every caller must decide what cancellation means for it.

```java
package dev.interview.concurrency.m11.s04;

// A CPU-bound task that can be cancelled (§4). Nothing interrupts a thread that is computing: the loop must ask.
// It polls every 1,024 candidates and, when asked to stop, throws InterruptedException after Thread.interrupted()
// has cleared the status, the same convention as the JDK's own blocking methods.
public final class PrimeCounter {

    private static final int POLL_MASK = 1023;

    private PrimeCounter() {}

    public static long countPrimesBelow(long limit) throws InterruptedException {
        long count = 0;
        for (long candidate = 2; candidate < limit; candidate++) {
            if ((candidate & POLL_MASK) == 0 && Thread.interrupted()) {
                throw new InterruptedException("prime count cancelled at " + candidate);
            }
            if (isPrime(candidate)) {
                count++;
            }
        }
        return count;
    }

    static boolean isPrime(long n) {
        for (long divisor = 2; divisor * divisor <= n; divisor++) {
            if (n % divisor == 0) {
                return false;
            }
        }
        return n >= 2;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s04/PrimeCounter.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s04/PrimeCounter.java)</sub>

Interrupted at any point, `countPrimesBelow(Long.MAX_VALUE)` throws within 2 s with the status cleared, and `countPrimesBelow(100_000)` returns 9,592 when left alone [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/CancellationTest.java).

The second example shows the two responses side by side. The approach: a retry helper that blocks between attempts *propagates* `InterruptedException`, and the `Runnable` that uses it, which cannot declare the exception, *restores* the status.

1. `Retry.withPause` catches only `IOException`. An `InterruptedException` from the attempt or from `Thread.sleep(pause)` passes through, so a cancelled caller never starts another attempt.
2. `StockSyncTask.run` catches `InterruptedException`, calls `Thread.currentThread().interrupt()` and returns. It does not report a failure, because a cancellation is not one.
3. A real `IOException` after the last attempt goes to the failure callback.

```java
package dev.interview.concurrency.m11.s04;

import java.io.IOException;
import java.time.Duration;

// Retries an I/O call with a pause between attempts (§4). It catches only IOException, so an
// InterruptedException, from the call or from the pause, propagates: a caller that is being cancelled must not keep
// retrying, and the declared exception tells every caller that this method can be cancelled.
public final class Retry {

    @FunctionalInterface
    public interface Attempt<T> {
        T call() throws IOException, InterruptedException;
    }

    private Retry() {}

    public static <T> T withPause(Attempt<T> attempt, int maxAttempts, Duration pause)
            throws IOException, InterruptedException {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        IOException last = null;
        for (int i = 1; i <= maxAttempts; i++) {
            try {
                return attempt.call();
            } catch (IOException e) {
                last = e;
            }
            if (i < maxAttempts) {
                Thread.sleep(pause); // throws InterruptedException at once if the thread is interrupted
            }
        }
        throw last;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s04/Retry.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s04/Retry.java)</sub>

```java
package dev.interview.concurrency.m11.s04;

import java.io.IOException;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

// A Runnable boundary (§4): run() cannot declare InterruptedException, so it catches it, restores the interrupt
// status for the code that owns the thread, and returns. A cancellation is not a failure, so it is not reported as one.
public final class StockSyncTask implements Runnable {

    private static final int MAX_ATTEMPTS = 5;
    private static final Duration PAUSE = Duration.ofSeconds(1);

    private final Retry.Attempt<Integer> fetchStock;
    private final IntConsumer onStock;
    private final Consumer<IOException> onFailure;

    public StockSyncTask(Retry.Attempt<Integer> fetchStock, IntConsumer onStock, Consumer<IOException> onFailure) {
        this.fetchStock = fetchStock;
        this.onStock = onStock;
        this.onFailure = onFailure;
    }

    @Override
    public void run() {
        try {
            onStock.accept(Retry.withPause(fetchStock, MAX_ATTEMPTS, PAUSE));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // cannot rethrow from run(): keep the request visible to the owner
        } catch (IOException e) {
            onFailure.accept(e);
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s04/StockSyncTask.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s04/StockSyncTask.java)</sub>

In the lab, a `StockSyncTask` whose inventory call always fails is interrupted during its first one-second pause: it ends within 2 s, after one attempt, without calling the failure callback, and the thread's status is `true` after `run()` returns; a `Runnable` that swallows the exception leaves it `false` [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/CancellationTest.java) [Lab: InterruptStatusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/InterruptStatusTest.java). Catching `Exception` instead of `IOException` in `Retry` would catch the `InterruptedException` too, and the loop would retry a cancelled call; the narrow `catch` is what makes the helper cancellable.

The third example handles a call that ignores interruption. The approach: own the resource the thread is blocked on, and cancel by closing it.

1. The reader runs on its own platform thread and reads lines from a classic `Socket` until the stream ends.
2. `cancel()` interrupts the thread, which covers any code that checks the status, and then closes the socket, which is what actually unblocks the read.
3. The read then fails with an `IOException`, the `try`-with-resources closes the reader, and the thread ends.

```java
package dev.interview.concurrency.m11.s04;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

// Reads lines from a classic java.net.Socket on its own platform thread (§4). Thread.interrupt() does not unblock
// a platform thread that is blocked in a read on such a socket, so cancel() also closes the socket: the blocked read
// then fails with an IOException and the thread ends.
public final class SocketLineReader {

    private final Socket socket;
    private final Consumer<String> onLine;
    private final Thread thread;

    public SocketLineReader(String name, Socket socket, Consumer<String> onLine) {
        this.socket = socket;
        this.onLine = onLine;
        this.thread = Thread.ofPlatform().name(name).daemon(true).unstarted(this::readLines);
    }

    public Thread start() {
        thread.start();
        return thread;
    }

    public void cancel() {
        thread.interrupt(); // enough for code that checks the status, not for the blocked read
        try {
            socket.close(); // this is what unblocks the read
        } catch (IOException e) {
            // already closed: nothing left to unblock
        }
    }

    private void readLines() {
        try (BufferedReader in =
                new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                onLine.accept(line);
            }
        } catch (IOException e) {
            // the socket was closed by cancel() or by the peer: the reader ends
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s04/SocketLineReader.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s04/SocketLineReader.java)</sub>

In the lab, the reader delivers two lines, then sits in a native read; a bare `interrupt()` leaves it blocked for the 300 ms the test waits, and `cancel()` ends it within 2 s [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/CancellationTest.java). [Exercise 11.1](#ex11-1) combines all three techniques in one cancellable worker.

### Failure modes and operations

- **A swallowed `InterruptedException`.** A `catch` that logs and continues, or an empty one, clears the only record of the request [Lab: InterruptStatusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/InterruptStatusTest.java). The thread goes back to its next `sleep` or `take` and blocks normally. Under load nothing looks wrong; at shutdown, `shutdownNow()` returns and `awaitTermination` times out, and at deployment the old instance runs until the orchestrator's grace period ends and kills it, possibly mid-batch ([06 §5](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions) has the executor side). The evidence is a thread dump of the stuck process: the worker is back in `TIMED_WAITING (sleeping)` or parked in `take` ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), and the log shows "interrupted" lines followed by more work. [Q11.10](#q11-10) works through this incident.
- **`catch (Exception e)` around blocking code.** It catches `InterruptedException` with everything else, so a retry or error-handling loop treats a cancellation as a transient failure and tries again. Catch the specific exceptions you can handle, and let `InterruptedException` propagate or handle it first.
- **The wrong method for reading the status.** `Thread.interrupted()` clears the status, so calling it "just to check" destroys the request for every component further up the stack [Lab: InterruptStatusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/InterruptStatusTest.java). Use `Thread.currentThread().isInterrupted()` to check, and `Thread.interrupted()` only right before throwing `InterruptedException`.
- **Blocking reads with no timeout.** A platform thread in a classic socket read ignores interruption [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java), so a peer that stops sending holds the thread until the connection is closed. Cancelling a `Future` or shutting down its pool does not help. Set a read timeout: `Socket.setSoTimeout` makes "a `read()` call on the `InputStream` associated with this `Socket` … block for only this amount of time", then throw `SocketTimeoutException`, and "a timeout of zero is interpreted as an infinite timeout" [Src: JDK 25, java.net.Socket](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/Socket.java). Set the equivalent read timeout on every client library that offers one.
- **An interrupt that closes a shared channel.** Interrupting a thread during I/O on an `InterruptibleChannel` closes the channel for everyone [Src: JDK 25, java.nio.channels.InterruptibleChannel](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/channels/InterruptibleChannel.java) [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java). A `FileChannel` shared by several request threads breaks for all of them when one request is cancelled. Give each cancellable task its own channel, or reopen on `ClosedByInterruptException`.
- **Cancel latency of computing code.** A loop that polls the status every N iterations stops within N iterations of the request; a loop that calls a long library routine between polls stops only when the routine returns. Size N for the cancel latency you need, and remember that a call into code that never polls cannot be stopped by an interrupt until it returns.

> [!WARNING]
> **Legacy / deprecated.** *`Thread.stop()`* [Deprecated for removal since Java 18 — use interrupt()]: it now always throws `UnsupportedOperationException`, and `ThreadDeath` is deprecated for removal [Doc: JDK 20 release notes](https://www.oracle.com/java/technologies/javase/20-relnote-issues.html). *`Thread.suspend()` and `resume()`* [Removed in Java 23]: old bytecode that calls them fails with `NoSuchMethodError` [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html). The `ThreadGroup` versions went the same way ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)); the dates are in the Version notes below. Migration: replace `stop` with an interrupt (plus a `volatile` flag if the loop also needs a reason, [§9](#9-volatile-visibility-and-ordering-without-atomicity)) that the target checks at safe points, close the resource for a thread blocked in classic I/O, and replace `suspend`/`resume` with a state the target waits on (`wait`/`notifyAll`, [§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups), or a lock and condition, [12 § 2](12-concurrency-locks-atomics-collections.md#2-condition-locksupport-and-the-abstractqueuedsynchronizer)).

> [!NOTE]
> **Version notes.** Java 1.2: `stop`, `suspend` and `resume` deprecated ("since Java 1.2 (1998)", "since JDK 1.2 (1998)") [Doc: JDK 18 release notes](https://www.oracle.com/java/technologies/javase/18-relnote-issues.html) [Doc: JDK 20 release notes](https://www.oracle.com/java/technologies/javase/20-relnote-issues.html). Java 1.4: NIO channels with `InterruptibleChannel` (`@since 1.4`) [Src: JDK 25, java.nio.channels.InterruptibleChannel](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/channels/InterruptibleChannel.java). Java 13: `Socket` and `ServerSocket` reimplemented on an NIO-based implementation that is "easy to adapt to work with user-mode threads" [Final since Java 13, JEP 353](https://openjdk.org/jeps/353); a platform thread blocked in a classic socket read still ignores interruption in Java 25 [Src: JDK 25, java.net.Socket](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/Socket.java). Java 18: `Thread.stop` "terminally deprecated in this release so that it can be degraded in a future release and eventually removed" [Doc: JDK 18 release notes](https://www.oracle.com/java/technologies/javase/18-relnote-issues.html). Java 20: `Thread.stop` throws `UnsupportedOperationException`; `suspend` and `resume` degraded the same way [Doc: JDK 20 release notes](https://www.oracle.com/java/technologies/javase/20-relnote-issues.html). Java 21: virtual threads [Final since Java 21, JEP 444]; on a virtual thread, an interrupt wakes a classic socket read and closes the socket [Src: JDK 25, java.net.Socket](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/Socket.java) ([14](14-concurrency-virtual-threads.md)). Java 23: `suspend` and `resume` removed [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html).

### Best practices and anti-patterns

- **Treat `interrupt()` as a request and design every long task to honor it**, because Java has no safe way to force a thread to stop and `Thread.stop` no longer works [Doc: JDK 20 release notes](https://www.oracle.com/java/technologies/javase/20-relnote-issues.html).
- **Propagate `InterruptedException` from methods that block, by declaring it**, because the signature then tells every caller that the method can be cancelled and lets the owner of the thread decide.
- **Where you cannot declare it, restore the status with `Thread.currentThread().interrupt()` and return**, because catching the exception cleared the status and the owner of the thread can no longer see the request.
- **Never swallow it, and never report a cancellation as an error**, because a swallowed interrupt makes shutdown hang, and an error log for every cancelled task trains people to ignore error logs.
- **Check with `isInterrupted()`, and use `Thread.interrupted()` only when you are about to throw `InterruptedException`**, because `Thread.interrupted()` clears the status as it reads it.
- **Do cleanup in `finally`, not in the `catch` for `InterruptedException`**, because cancellation is only one of the ways the work can end, and the cleanup must run for all of them.
- **Close the resource to cancel a thread blocked in non-interruptible I/O, and set a timeout on every blocking read**, because a classic socket read on a platform thread ignores `interrupt()`.
- **Interrupt only threads you own** (your worker, a `Future` you submitted), because the status of a pool thread or a framework thread belongs to the code that runs it; cancel someone else's work through its API (`Future.cancel`, `shutdownNow`, [13 § 2](13-concurrency-executors-and-completablefuture.md#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)).
- **Security:** set read timeouts on every socket that talks to a peer you do not control, because a thread blocked in a classic read cannot be interrupted, and a client that opens connections and sends nothing or trickles its request (a Slowloris-style attack) can hold one platform thread per connection until the pool is exhausted; the deprecation page names "deliberate denial-of-service attacks" among the cases interruption cannot handle [Doc: Java Thread Primitive Deprecation, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/doc-files/threadPrimitiveDeprecation.html).

### Misconceptions and traps

- **"`interrupt()` stops the thread."** Correction: it sets a status and wakes a few kinds of blocking call; a thread that computes, or that is blocked in classic socket I/O, keeps going [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/CancellationTest.java) [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java). Why it exists: the method name sounds like an action on the thread, and `Thread.stop` once was one.
- **"Catching `InterruptedException` and logging it is handling it."** Correction: the status was cleared when the exception was thrown, so after the log line nobody can tell the thread was asked to stop [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); propagate it or restore the status. Why it exists: it is a checked exception that appears around every `sleep`, IDEs generate a `catch` that prints the stack trace, and "handle checked exceptions" is read as "catch them".
- **"Every blocking call responds to interrupt."** Correction: `sleep`, `wait`, `join`, parking and interruptible channels do; a classic `Socket` read on a platform thread does not, and neither does a `synchronized` block that is waiting for a monitor (`BLOCKED`): in the lab, the interrupted thread keeps waiting for the lock and enters it later with the status still set [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java). Why it exists: most of the blocking calls people use daily in tests (`sleep`, `join`, queues) do respond.
- **"`Thread.interrupted()` and `isInterrupted()` are the same check."** Correction: the static `interrupted()` tests the current thread and clears the status; `isInterrupted()` tests any thread and leaves it unchanged [Lab: InterruptStatusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/InterruptStatusTest.java). Why it exists: the names differ by two letters, and both return the same `true` the first time.
- **"After an interrupt, the waiting thread jumps out of `wait()` at once."** Correction: it must re-acquire the monitor first, so it stays `BLOCKED` while another thread holds it, and its `catch` runs with the lock held [Doc: JLS 25 §17.2.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.3) [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java). Why it exists: for `sleep` and `join`, which hold no monitor of their own, the exception does arrive at once.
- **"An interrupted thread goes to the ready state and gets the exception later."** Correction: a thread interrupted in `sleep`, `wait` or `join` wakes up and throws `InterruptedException` from that call with the status cleared; there is no separate "ready" state, and a runnable thread gets no exception at all [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Why it exists: operating-system state diagrams with a "ready" state were copied into Java tutorials ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield)).

Drilled in [Q11.09](#q11-09), [Q11.10](#q11-10) and [Q11.11](#q11-11).

## 5. Race conditions and atomicity: check-then-act and read-modify-write
<!-- ledger: honeywell-optum-md-01-25 (secondary: honeywell-optum-md-01-74) -->
### The problem it solves

A shop's flash sale has one lamp left. Two customers press Buy within the same millisecond. Each request thread reads the stock, sees 1, decides the sale can go ahead, and writes 0. Both orders are confirmed, both customers are charged, and the warehouse has one lamp to ship. Nothing failed: no exception, no error log, and the stock ends at 0 exactly as it should.

On the same service, a hit counter on the product page shows 13,000 views when the access log has 20,000. The code is a field in a singleton bean (one instance shared by every request thread, [15](15-spring-ioc-and-bean-lifecycle.md)) and one line, `count++`. It passed every unit test, because the unit tests ran on one thread.

Both bugs have the same shape: several threads share mutable state (data that more than one thread can reach and change), and an action that looks like one step is really several steps that other threads can run in between. This section teaches why that happens, the two shapes the bug takes (read-modify-write and check-then-act), the difference between a *race condition* and a *data race*, and the ways to fix it, which the rest of the module and [12](12-concurrency-locks-atomics-collections.md) then build in detail.

### Mental model

Picture a shared whiteboard with a tally on it and two clerks who each add one sale. Each clerk walks to the board, reads the number, walks back to the desk to work out the number plus one, and walks back to write it. If both read 5 before either writes, both write 6, and one sale vanishes. Each clerk did their own job correctly; the loss comes from the order in which their steps happened to mix.

The fix is not "clerks should be more careful". It is to make the three steps one indivisible action: a key to the room that only one clerk holds at a time (a lock), a board that does the addition itself (an atomic operation), or separate boards that are added up at the end (no sharing).

```mermaid
sequenceDiagram
    participant A as Thread A
    participant C as count (heap field)
    participant B as Thread B
    A->>C: read count (5)
    B->>C: read count (5)
    A->>A: add 1 in its own register (6)
    B->>B: add 1 in its own register (6)
    A->>C: write 6
    B->>C: write 6
    Note over C: two increments ran, count went up by one
```

What to notice: each thread's three steps are correct in isolation, and the final write of each is a correct write of the value it computed; the bug is only in the interleaving, which is why it depends on timing and load.

### How it actually works

**What threads can share.** In the JLS's words, "all instance fields, static fields, and array elements are stored in heap memory" and can be shared between threads, while "local variables …, formal method parameters …, and exception handler parameters … are never shared between threads and are unaffected by the memory model" [Doc: JLS 25 §17.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.1). A local variable that holds a *reference* is private, but the object it points at is on the heap and is shared as soon as another thread gets the same reference ([§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law), [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)). Every bug in this section lives in a field or an array element that two threads reach.

**Atomicity.** An action is *atomic* when every other thread sees it either not started or finished, never half done. Reading or writing an `int` field is atomic in that sense (only a non-`volatile` `long` or `double` write may be split, "treated as two separate writes: one to each 32-bit half" [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7), [Q11.23](#q11-23)); `count++` is not. The JLS defines the postfix increment as a read and a store: "the value 1 is added to the value of the variable and the sum is stored back into the variable" [Doc: JLS 25 §15.14.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.14.2). The compiled code shows the steps one by one. For `RacyCounter.increment()` below, `javap -c` prints:

```text
  public void increment();
    Code:
         0: aload_0
         1: dup
         2: getfield      #7                  // Field count:I
         5: iconst_1
         6: iadd
         7: putfield      #7                  // Field count:I
        10: return
```

`getfield` fetches the field's value onto the thread's own operand stack, `iadd` pops two `int`s and pushes their sum, and `putfield` stores the top of the stack into the field [Doc: JVMS 25 §6.5 getfield](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.getfield) [Doc: JVMS 25 §6.5 iadd](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.iadd) [Doc: JVMS 25 §6.5 putfield](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.putfield) [Lab: ReadModifyWriteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/ReadModifyWriteTest.java). Between the read at offset 2 and the write at offset 7, the value lives only in that thread's frame ([08 §6](08-jvm-memory-and-class-loading.md#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions) teaches reading this output). Another thread that reads the field in that window reads the old value, and its write later overwrites this one. That is a **lost update**: two read-modify-writes on the same variable, the second overwriting the first without having seen it. The JIT compiler may turn these bytecodes into different machine code, but nothing makes the three steps indivisible unless the program asks for it (a lock, an atomic class), so the bytecode is the honest picture of what can interleave.

**The two shapes of a compound action.** Almost every atomicity bug is one of two shapes:
- *Read-modify-write*: read a value, compute a new one from it, write it back. `count++`, `total += amount`, `list = append(list, x)`, `balance = balance - price`. The bug is a lost update.
- *Check-then-act*: test a condition, then act on the assumption that it still holds. "If stock is above zero, sell one", "if the key is absent, create and put", "if the file does not exist, create it", lazy initialization of a field. The bug is acting on a stale check: two threads both pass the check, and both act. The security name for the same bug is TOCTOU, time of check to time of use.

Both shapes are fixed the same way: the whole compound action has to become atomic with respect to every other action on the same state, not just each step on its own. The lab has one of each: `RacyCounter` is a read-modify-write, and `RacyInventory` and `ClientCache.getCheckThenAct` are check-then-acts [Lab: ReadModifyWriteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/ReadModifyWriteTest.java) [Lab: CheckThenActTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/CheckThenActTest.java).

**A thread-safe class does not make a compound action atomic.** `RacyInventory` below keeps its stock in a `ConcurrentHashMap`. Every `get` and `put` is thread-safe; the class Javadoc even guarantees that an update "bears a *happens-before* relation with any (non-null) retrieval for that key reporting the updated value" [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). Yet `reserve` checks with one call and acts with another, and two buyers can both read 1. Thread safety of the parts says nothing about the whole, which is why "use a concurrent collection" is not by itself a fix ([04](04-java-collections-internals.md#q04-08) makes the same point about `Vector`'s per-method locks). What a concurrent map *does* offer is compound operations that it performs as one atomic step: for `computeIfAbsent`, "the entire method invocation is performed atomically. The supplied function is invoked exactly once per invocation of this method if the key is absent, else not at all"; `compute` and `merge` carry the same "performed atomically" guarantee [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). Moving the check and the act *into* one such call fixes the cache below; how those operations work inside is [12 § 8](12-concurrency-locks-atomics-collections.md#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)'s.

**Race condition vs data race.** The two terms are often used as synonyms. They are not, and interviews probe the difference ([Q11.13](#q11-13)).
- A **race condition** is a correctness bug: the result depends on the timing or interleaving of threads. It is a property of the program's logic, and the JLS does not define the term.
- A **data race** is a term the JLS defines. Two accesses to the same variable are "conflicting if at least one of the accesses is a write" [Doc: JLS 25 §17.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.1), and "when a program contains two conflicting accesses (§17.4.1) that are not ordered by a happens-before relationship, it is said to contain a data race" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). *Happens-before* is the ordering that locks, `volatile`, `start`, `join` and the concurrent classes create between threads; [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before) builds it.

`RacyCounter` has both: two threads write `count` with nothing ordering them (a data race), and the total depends on timing (a race condition). The other two combinations both exist:
- *A race condition without a data race.* `RacyInventory` touches its state only through `ConcurrentHashMap`, so every read is ordered after the write it sees: no data race. It still oversells, because the check and the act are separate. The JLS says so itself: "sequential consistency and/or freedom from data races still allows errors arising from groups of operations that need to be perceived atomically and are not" [Doc: JLS 25 §17.4.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.3). Removing data races is necessary, not sufficient.
- *A data race without a wrong result.* A plain `boolean warned` field that many threads set to `true` after logging a deprecation warning once has a data race: conflicting writes with no happens-before between them. If two threads both log, nothing is harmed, so the result looks correct. It is still a bug in Java, for two reasons. The JLS's strongest guarantee, "if a program is correctly synchronized, then all executions of the program will appear to be sequentially consistent", applies only to programs free of data races [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5), so the moment a racy field carries meaning (a stop flag, a reference to a freshly built object) the reasoning "it only matters a little" stops being valid. And a compiler may read a non-`volatile` field once and reuse the value, which can turn "eventually sees `true`" into "never sees it" ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield) quoted the JLS example; [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before) and [§9](#9-volatile-visibility-and-ordering-without-atomicity) explain it). The JLS limits the damage in one direction only: "a data race cannot cause incorrect behavior such as returning the wrong length for an array" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5); it says nothing comforting about the field's value.

**What the lab can and cannot show.** A test can prove that a correct program is correct for the runs it makes, and that a broken program stays inside the outcomes the language permits. It cannot prove that a race happens, because whether two threads overlap depends on the machine, the load and the JIT. So the §5 tests assert only what holds for every interleaving. For the counter, every write stores one more than a value the field held, and the first value is 0, so the total is at least 1 and at most 20,000; the test asserts exactly that range over 20 repetitions, and the `synchronized` version is asserted to be exactly 20,000 in all 20 [Lab: ReadModifyWriteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/ReadModifyWriteTest.java). As an observation, not a guarantee: in three manual runs of the same scenario on 2026-12-17 (JDK 25.0.5.1, a 4-CPU Linux container, 20 rounds each, the threads released by one latch as in the test), the racy total was below 20,000 in 6 or 7 of the first 8 rounds of each run, as low as 10,681, and exactly 20,000 in every later round of the same JVM; in one run with the JIT compiler disabled (`-Xint`), all 20 rounds lost updates. The bug did not go away when the JVM warmed up; it only stopped showing. That is the strongest argument for fixing it by construction rather than by testing.

**The fixes, and where each is taught.** There are three ways to make a compound action safe, and every thread-safety technique in Java is one of them:
1. *Make it atomic.* Hold one lock across the whole check-then-act or read-modify-write (`synchronized`, [§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy); `ReentrantLock`, [12 § 1](12-concurrency-locks-atomics-collections.md#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)), or use one operation that is atomic by contract (`AtomicInteger.incrementAndGet`, `ConcurrentHashMap.compute`, `computeIfAbsent`, `merge`, [12](12-concurrency-locks-atomics-collections.md)). `volatile` is *not* one of them: it fixes visibility, not atomicity ([§9](#9-volatile-visibility-and-ordering-without-atomicity)).
2. *Do not share it.* Keep the state on one thread: a local variable, a per-thread value ([§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)), or per-thread partial results combined at the end ([§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)'s example).
3. *Do not mutate it.* An immutable object can be shared freely once safely published ([§10](#10-safe-publication-final-fields-and-double-checked-locking), [02 §5](02-java-equality-immutability-records.md#5-immutability)).
In the lab, the lock fixes the counter and the inventory, and `computeIfAbsent` fixes the cache [Lab: ReadModifyWriteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/ReadModifyWriteTest.java) [Lab: CheckThenActTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/CheckThenActTest.java); [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization) compares the three as design choices.

**When the shared state is in the database.** A JVM lock protects state inside one JVM. Most production lost updates are the same read-modify-write shape across processes: two service instances read a row, both compute, both write. A `synchronized` method cannot help, because the other instance has its own lock. That is the database's problem to solve, with row locks, optimistic versions or atomic `UPDATE … SET quantity = quantity - 1` statements ([17 §10](17-spring-transactions.md#10-optimistic-and-pessimistic-locking-retries-and-deadlocks), [24](24-jpa-performance-and-locking.md)). In 17's lab, two transactions each read a quantity of 10 and wrote 9, and the row ended at 9 instead of 8 [Lab: LockingJdbcTest](../labs/spring-transactions/src/test/java/dev/interview/springtransactions/m17/s10/LockingJdbcTest.java); and a client that retries a payment after a timeout needs idempotency, not a lock ([54](54-architect-production-scenarios.md)).

### Code

The first example is the read-modify-write bug in its smallest form, and its fix. The approach: show the field and the `count++` that loses updates, then the same class with both methods `synchronized`, so that each increment runs whole and the final read sees every finished increment.

1. `RacyCounter.increment()` is the `getfield`, `iadd`, `putfield` sequence shown above, with no lock.
2. `SynchronizedCounter` puts `increment()` and `get()` under the same monitor (the object's own lock, [§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)). Both methods need it: the writer for atomicity, the reader for visibility ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)).

```java
package dev.interview.concurrency.m11.s05;

// A hit counter with a lost-update bug (§5). count++ is three steps, a read, an add and a write, and nothing
// stops two threads from interleaving them, so two increments can store the same value and one of them is lost.
public final class RacyCounter {

    private int count;

    public void increment() {
        count++; // getfield, iconst_1, iadd, putfield: another thread can run between the read and the write
    }

    public int get() {
        return count;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s05/RacyCounter.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s05/RacyCounter.java)</sub>

```java
package dev.interview.concurrency.m11.s05;

// The same counter with the read-modify-write made atomic (§5): both methods lock this object's monitor, so an
// increment runs whole before or after any other, and get() sees every increment that finished before it (§6, §8).
public final class SynchronizedCounter {

    private int count;

    public synchronized void increment() {
        count++;
    }

    public synchronized int get() {
        return count;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s05/SynchronizedCounter.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s05/SynchronizedCounter.java)</sub>

In the lab, two threads released together each call `increment()` 10,000 times: the racy total stays between 1 and 20,000, and the synchronized total is exactly 20,000 in 20 of 20 repetitions [Lab: ReadModifyWriteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/ReadModifyWriteTest.java). [Q11.12](#q11-12) asks what the racy version can print.

The second example is check-then-act, the flash-sale bug. The approach: keep the stock in a `ConcurrentHashMap` and check, then act, in two calls; then fix it by running the check and the act under one lock, which no longer needs a concurrent map at all.

1. `RacyInventory.reserve` reads the units with `getOrDefault` (the check) and writes `units - 1` with `put` (the act). Between the two calls, another buyer can run the same check against the same value.
2. `Inventory.reserve` has the same body, but the method is `synchronized`, so no other `reserve` or `unitsLeft` on that inventory runs between the check and the act.
3. Because every access to `Inventory`'s map holds the lock, a plain `HashMap` is enough; the lock, not the map, makes the class thread-safe.

```java
package dev.interview.concurrency.m11.s05;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Stock reservation with a check-then-act bug (§5). Each map call is thread-safe, but the check (get) and the
// act (put) are two calls: two buyers can both see one unit left and both reserve it. There is no data race here,
// because every access goes through ConcurrentHashMap; the bug is a race condition in the compound action.
public final class RacyInventory {

    private final Map<String, Integer> unitsBySku;

    public RacyInventory(Map<String, Integer> initialUnits) {
        this.unitsBySku = new ConcurrentHashMap<>(initialUnits);
    }

    public boolean reserve(String sku) {
        int units = unitsBySku.getOrDefault(sku, 0);
        if (units == 0) { // check
            return false;
        }
        unitsBySku.put(sku, units - 1); // act, on a value another buyer may have changed since the check
        return true;
    }

    public int unitsLeft(String sku) {
        return unitsBySku.getOrDefault(sku, 0);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s05/RacyInventory.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s05/RacyInventory.java)</sub>

```java
package dev.interview.concurrency.m11.s05;

import java.util.HashMap;
import java.util.Map;

// The fix for RacyInventory (§5): the check and the act run under one lock, so no other reserve can run between
// them. The map itself is a plain HashMap: every access to it holds this object's monitor, so the lock, not the map,
// makes the class thread-safe.
public final class Inventory {

    private final Map<String, Integer> unitsBySku;

    public Inventory(Map<String, Integer> initialUnits) {
        this.unitsBySku = new HashMap<>(initialUnits);
    }

    public synchronized boolean reserve(String sku) {
        int units = unitsBySku.getOrDefault(sku, 0);
        if (units == 0) {
            return false;
        }
        unitsBySku.put(sku, units - 1);
        return true;
    }

    public synchronized int unitsLeft(String sku) {
        return unitsBySku.getOrDefault(sku, 0);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s05/Inventory.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s05/Inventory.java)</sub>

In the lab, eight buyers released together try to reserve the last unit. With `RacyInventory`, at least one and at most eight succeed and the stock ends at 0, which is all the test asserts; with `Inventory`, exactly one succeeds in 20 of 20 repetitions [Lab: CheckThenActTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/CheckThenActTest.java). As an observation: in the three manual runs described above, two or three buyers got the single unit in 1 to 4 of each run's 20 rounds.

The third example is check-then-act in lazy creation, where the fix is one atomic map operation instead of a lock. The approach: cache one expensive client (a connection pool, an HTTP client) per endpoint; show the get-then-put version that can create several, then the `computeIfAbsent` version that creates one.

1. `getCheckThenAct` looks the endpoint up; if it is absent, it calls the factory and puts the result. Several threads can find it absent at once, and each creates a client. The last `put` wins, and the other clients were handed to their callers but are no longer in the cache: they are never reused and never closed.
2. `get` passes the factory to `computeIfAbsent`, which performs the lookup, the creation and the insertion as one atomic operation, so the factory runs once and every caller receives the same client.
3. The factory runs while the map holds a lock on that key's bin (in the JDK 25 source, a `synchronized` block on the bin's first node), so it must be short, and "the mapping function must not modify this map during computation"; the Javadoc also warns that "some attempted update operations on this map by other threads may be blocked while computation is in progress" [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java).

```java
package dev.interview.concurrency.m11.s05;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

// A lazily filled cache of expensive clients, one per endpoint (§5). getCheckThenAct shows the bug: several
// threads can find the key absent and each create a client; the last put wins and the other clients are leaked.
// get() makes the check and the creation one atomic map operation.
public final class ClientCache<C> {

    private final ConcurrentMap<String, C> clients = new ConcurrentHashMap<>();
    private final Function<String, C> factory;

    public ClientCache(Function<String, C> factory) {
        this.factory = factory;
    }

    public C getCheckThenAct(String endpoint) {
        C client = clients.get(endpoint);
        if (client == null) { // check
            client = factory.apply(endpoint); // act: other threads may be creating their own client right now
            clients.put(endpoint, client);
        }
        return client;
    }

    public C get(String endpoint) {
        // One atomic map operation: the factory runs once for an absent key, and every caller gets that client.
        return clients.computeIfAbsent(endpoint, factory);
    }

    public int size() {
        return clients.size();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s05/ClientCache.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s05/ClientCache.java)</sub>

In the lab, eight threads released together ask for the same endpoint. With `getCheckThenAct`, the factory runs between one and eight times, the map ends with one entry, and the callers never hold more distinct clients than were created; with `get`, the factory runs exactly once and all eight callers receive the same instance, in 20 of 20 repetitions [Lab: CheckThenActTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/CheckThenActTest.java). As an observation: in the three manual runs, the check-then-act version created two or three clients in 5 or 6 of each run's 20 rounds.

### Failure modes and operations

- **Lost updates that appear only under load.** A read-modify-write loses updates only when two threads overlap inside it, so the loss grows with concurrency: invisible with one user, a few per thousand at moderate load, more on a machine with more cores or during a spike. The symptom is a number that is too low (counts, totals, balances) or a limit that is exceeded (stock, quotas, seats), never an exception [Lab: ReadModifyWriteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/ReadModifyWriteTest.java). The evidence is a reconciliation against an independent record: the access log against the counter, the payment provider against the orders table. Where it lives in the JVM, the fix is to make the action atomic; where it lives in the database, see [17 §10](17-spring-transactions.md#10-optimistic-and-pessimistic-locking-retries-and-deadlocks).
- **Races that tests never catch.** A unit test usually runs on one thread, and a concurrent test can run thousands of times without the threads overlapping at the critical instruction. In the manual runs above, the same racy counter lost updates in every round with the JIT compiler disabled and only in early rounds with it enabled; the lab test asserts only the permitted range, because no test can require a lost update. Review shared mutable state by reading the code: list every field a singleton or a shared object holds, and name the lock, the atomic operation or the confinement that protects each one. A concurrent test is still worth writing to check the *fix* (an invariant over many runs), not to prove the bug.
- **Compound actions over individually thread-safe calls.** `if (!map.containsKey(k)) map.put(k, v)`, `if (list.isEmpty()) list.add(x)`, `map.put(k, map.get(k) + 1)` on a `ConcurrentHashMap`, a `Collections.synchronizedList` or a `Vector`: each call is safe, the sequence is not ([04](04-java-collections-internals.md#q04-08)) [Lab: CheckThenActTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/CheckThenActTest.java). Replace the sequence with one atomic call (`putIfAbsent`, `computeIfAbsent`, `merge`) or hold one lock across it.
- **Leaked resources from duplicate creation.** A check-then-act cache of clients, connection pools or thread pools creates extras under a cold-start burst; the extras are never closed. They show up as more open connections or more threads than the configuration allows, right after a deployment or a cache eviction, when many requests miss at once. `computeIfAbsent` creates one [Lab: CheckThenActTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/CheckThenActTest.java); a long creation inside it can block other updates to the map while it runs [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java), so keep the factory fast or create the client outside the map at startup.
- **Contention after the fix.** One lock around a hot counter serializes every thread that touches it, and the serial part caps the speed-up ([§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law), [Q11.29](#q11-29)). In a thread dump the symptom is many threads `BLOCKED` on the same monitor ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). Short critical sections, atomics and striped counters are the remedies: `LongAdder`'s Javadoc recommends it over `AtomicLong` for statistics such as counters, because "under high contention, expected throughput of this class is significantly higher" [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java) ([12 § 7](12-concurrency-locks-atomics-collections.md#7-contention-longadder-striping-and-false-sharing-contended)).

> [!IMPORTANT]
> **Production scenario: the API quota that lets customers through at three times the limit.** *As the interviewer frames it:* "Each API key may make 100 calls a minute. The check is an in-memory `ConcurrentHashMap` of counts per key: read the count, reject if it is 100, otherwise put count + 1. In load tests and in production on quiet days it works. During a partner's batch import, their key made 290 calls in one minute on a single instance, and nothing was logged as an error. What happened, and how do you fix it?"
> **Reasoning.** The quota is a check-then-act and a read-modify-write on the same entry: dozens of the partner's requests arrive on different threads, read the same count, all pass the check and all write count + 1, so both the decision and the count are wrong. The concurrent map does not help, because each `get` and `put` is atomic but the pair is not, exactly as in `RacyInventory` [Lab: CheckThenActTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/CheckThenActTest.java). Evidence: the access log shows 290 accepted calls for one key in one minute against a counter that never passed 100; the overshoot appears only when one key sends many concurrent requests, which a load test with many keys and one request each never does. Fix: make the check and the increment one atomic step, either one lock per key around both or a single `ConcurrentHashMap.compute` call whose function does both, since `compute` is "performed atomically" [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java) ([12 § 8](12-concurrency-locks-atomics-collections.md#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes) shows the code). If the service runs on several instances, a per-instance counter is the wrong design altogether: the quota needs one atomic counter in a shared store, a cross-instance design that belongs to [54](54-architect-production-scenarios.md). Prevention: a concurrent test that releases many requests for one key together and asserts the invariant "accepted ≤ limit", run many times.

### Best practices and anti-patterns

- **Find every piece of shared mutable state first, and give each one a named protection**, because a race needs shared, mutable state, and removing either property removes the bug class ([§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)).
- **Make the whole compound action atomic, not each step**, because thread-safe parts do not compose: `get` then `put` on a concurrent map is still a race [Lab: CheckThenActTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/CheckThenActTest.java).
- **Prefer one atomic library operation (`computeIfAbsent`, `merge`, `compute`, `incrementAndGet`) to a hand-written check-then-act**, because the library documents its atomicity and you cannot get the interleaving wrong.
- **Guard reads of shared mutable state with the same lock as the writes**, because the reader needs the lock for visibility even though a single read is atomic ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)).
- **Do not write a test whose assertion is that a race happens**, because whether threads overlap depends on the machine and the JIT, and such a test is flaky; assert the invariant of the fixed code, or the permitted range of the broken code.
- **Avoid "it is just a counter, a few lost counts do not matter"**, because the same unprotected field that loses counts also has a data race, which removes the JLS's sequential-consistency guarantee for the program ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)), and metrics that are silently wrong under load mislead exactly when you need them.
- **Security:** treat every check that guards money, stock or access (a balance before a withdrawal, a coupon's remaining uses, a rate limit, "the file does not exist yet") as a time-of-check-to-time-of-use hazard and make the check and the use one atomic step, because attackers can send many concurrent requests on purpose to pass one check several times (redeem the same coupon twice, withdraw the same balance twice), which a server that is correct for sequential requests does not resist.

### Misconceptions and traps

- **"`count++` is one operation."** Correction: it is a read, an add and a write, `getfield`, `iadd`, `putfield` in the bytecode, and another thread can run between them [Lab: ReadModifyWriteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/ReadModifyWriteTest.java). Why it exists: in source it is one token on one line, and on one thread it behaves as a single step.
- **"A thread-safe collection makes my code thread-safe."** Correction: it makes each call safe; a sequence of calls (check then put, get then put) is still a race condition, as `RacyInventory` shows [Lab: CheckThenActTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/CheckThenActTest.java). Why it exists: the class names promise "concurrent" or "synchronized", and the documentation of individual methods is read as a promise about the whole program.
- **"Race condition and data race are the same thing."** Correction: a data race is the JLS's term for two conflicting accesses not ordered by happens-before [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5); a race condition is a timing-dependent wrong result. A program can have a race condition with no data race (`RacyInventory`) or a data race with no visible wrong result. Why it exists: in everyday speech "race" covers both, and most textbook examples (`count++`) have both at once.
- **"It passed 1,000 test runs, so it is safe."** Correction: a test run shows that one set of interleavings worked on one machine with one JIT state; in the manual runs above the same racy counter lost updates in every round under `-Xint` and stopped showing it once compiled. Why it exists: for sequential code, a passing test is good evidence, and that habit is carried over to concurrent code, where it is not.
- **"Making the field `volatile` fixes `count++`."** Correction: `volatile` makes each read and write visible to other threads, but the read and the write are still two actions, so updates are still lost ([§9](#9-volatile-visibility-and-ordering-without-atomicity), [Q11.22](#q11-22)). Why it exists: `volatile` is the keyword people learn for "variables shared between threads", and it does fix the visibility half of the problem.

Drilled in [Q11.12](#q11-12) and [Q11.13](#q11-13).

## 6. `synchronized`: monitors, intrinsic locks and reentrancy
<!-- ledger: core-java-pdf-01-10, core-java-240-04-23, core-java-240-04-24, core-java-pdf-03-69, core-java-240-04-22, core-java-240-04-25, core-java-240-04-26, core-java-240-04-27, core-java-240-04-28, core-java-pdf-01-26, core-java-240-04-29, core-java-240-04-30, core-java-pdf-02-33, core-java-240-04-21, core-java-pdf-01-25, core-java-240-04-31 -->
### The problem it solves

[§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write) ended with two broken classes and a one-word fix: the hit counter lost a third of its increments until both methods were marked `synchronized`, and the flash sale stopped overselling once `reserve` was. That word is the most used, and most misused, concurrency tool in Java, and interviews probe exactly where people's picture of it is wrong.

Here is the misuse that reaches production. A currency service caches exchange rates in a `HashMap`, and the first developer, knowing `HashMap` is not thread-safe, marks the lookup method `synchronized`. On a miss, the method calls a remote rate provider. On a normal day the provider answers in 20 ms and nobody notices anything. One morning the provider slows to 3 seconds. Now every request to the service, including the 99% whose rate is already cached, waits behind whichever thread is talking to the provider: the method holds one lock for the whole remote call, so the service handles one request at a time. Latency jumps from milliseconds to seconds, CPU sits near idle, and the thread pool fills up with threads that are doing nothing but waiting.

Both stories turn on the same questions: *which* lock does `synchronized` take, *what* does holding it stop, and *for how long* is it held? This section answers them from the language rules down to what HotSpot does with the object header, and shows how to pick the lock and keep its scope small.

### Mental model

Every Java object comes with a lock attached, like a meeting room that has exactly one key hanging by the door. `synchronized` means "take this room's key before running this code, and hang it back when you leave". Whoever holds the key is the *owner*; anyone else who wants the same key waits in the corridor, doing nothing, until it comes back. Three details make the analogy accurate:

- The key belongs to the **room (the object)**, not to the code that asks for it. Two different `synchronized` methods of one object ask for the same key, so they exclude each other; the same method called on two different objects asks for two keys, so the calls run together. Code that does not ask for a key walks straight in: holding the key does not lock the room's contents against people who never knock.
- The owner can **walk through the door again** without waiting for itself. The key has a tally of how many times its owner has entered, and it goes back on the hook only when the tally returns to zero. This is *reentrancy*.
- When the owner leaves, **however it leaves**, normally or because something was thrown, the key goes back on the hook.

```mermaid
flowchart LR
    T(["thread reaches synchronized"]) --> Q{"free, or already mine?"}
    Q -- "yes: count + 1" --> O["owner runs the code"]
    Q -- "no" --> E["entry set: BLOCKED"]
    E -- "owner's count reaches 0" --> Q
    O -- "wait() (§7)" --> W["wait set: WAITING"]
    W -- "notify, timeout, interrupt" --> E
    O -- "exit, normal or by exception: count - 1" --> X(["released when count is 0"])
```

What to notice: a thread that cannot get the monitor is `BLOCKED` in the *entry set* and is waiting to *enter*; a thread in the *wait set* gave the monitor up on purpose with `wait()` and is waiting to be *notified* ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)); and a notified thread does not continue at once, it goes back to competing for entry like everyone else.

### How it actually works

**Every object has a monitor.** The JLS builds all of Java's lock-based synchronization on one construct: "Each object in Java is associated with a monitor, which a thread can lock or unlock. Only one thread at a time may hold a lock on a monitor. Any other threads attempting to lock that monitor are blocked until they can obtain a lock on that monitor" [Doc: JLS 25 §17.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.1). A *monitor* is that per-object lock (plus the wait set of [§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)); it is also called the object's *intrinsic lock*, to tell it apart from the explicit `Lock` objects of `java.util.concurrent.locks` ([12 § 1](12-concurrency-locks-atomics-collections.md#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)). There is no "method lock" and no "class lock" as separate things: there are only objects' monitors, and the two forms of `synchronized` differ in which object they pick.

**The two forms, and which monitor each one locks.**
- A **`synchronized` statement** (a "synchronized block") names the object: `synchronized (expression) { … }`. The expression "must be a reference type, or a compile-time error occurs"; it is evaluated first, "if the value of the Expression is null, a NullPointerException is thrown", and otherwise the thread locks the monitor of that object, runs the block, and unlocks it "if execution of the Block completes normally" and also "if execution of the Block completes abruptly for any reason" [Doc: JLS 25 §14.19](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.19). In the lab, `synchronized` on an `int` field fails to compile with `unexpected type` / `required: reference` / `found: int`, and `synchronized` on a `null` reference throws `NullPointerException` [Lab: SynchronizedBytecodeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/SynchronizedBytecodeTest.java) [Lab: ReentrancyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/ReentrancyTest.java).
- A **`synchronized` method** picks the object for you. "For a class (`static`) method, the monitor associated with the `Class` object for the method's class is used. For an instance method, the monitor associated with `this` (the object for which the method was invoked) is used." The JLS spells out the equivalence: a `synchronized` instance method behaves exactly like a method whose body is wrapped in `synchronized (this) { … }`, and these "are the same monitors that can be used by the `synchronized` statement" [Doc: JLS 25 §8.4.3.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.4.3.6).

So a `synchronized` instance method and a `synchronized (this)` block in another class contend for the same monitor. In the lab, a helper thread enters `synchronized (counter)` and holds it; another thread that calls `counter.book()`, a `synchronized` method, is then reported `BLOCKED` until the helper leaves [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java). `BLOCKED` is the `Thread.State` "for a thread blocked waiting for a monitor lock" ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield)) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java).

**What holding a monitor does not stop.** A lock excludes only code that asks for the *same* lock. The JLS says it outright: "Acquiring the lock associated with an object does not in itself prevent other threads from accessing fields of the object or invoking un-synchronized methods on the object" [Doc: JLS 25 §14.19](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.19). While one thread holds an instance's monitor, other threads can still run that instance's unsynchronized methods, `synchronized` methods of *other* instances (other monitors), and `static synchronized` methods of the class (the `Class` object's monitor). In the lab, all three ran to completion while a helper held the instance's monitor; and in reverse, holding the `SeatCounter.class` monitor blocked the `static synchronized` method but not the instance method `book()` [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java). Two consequences follow. First, every access to a piece of shared state must go through the *same* lock, reads included, or the lock protects nothing: the protection is a convention that the code keeps, not a property of the object. Second, a `static` field guarded by an instance lock is not guarded at all, because two instances hold two different monitors while they touch one field ([Q11.16](#q11-16)). Instance and class monitors are independent; and since a class loaded by two class loaders has two `Class` objects ([08 §5](08-jvm-memory-and-class-loading.md#5-class-loaders-delegation-identity-custom-loaders-and-leaks)), "the class lock" is really one lock per loaded copy of the class.

**Mutual exclusion and visibility.** A monitor gives two guarantees, and interviews expect both. Mutual exclusion is the one above: one owner at a time, so a compound action inside the lock runs whole with respect to every other holder of that lock ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)). Visibility comes from the memory model: "An unlock on a monitor *happens-before* every subsequent lock on that monitor" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Everything a thread wrote before it released the monitor is visible to the next thread that acquires the same monitor. That is why `SeatCounter.booked()` is `synchronized` even though reading one `int` is already atomic: without the lock, nothing orders the reader after the writer, and the reader may see a stale value ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before) builds the happens-before rules this one belongs to).

**Reentrancy.** "A thread *t* may lock a particular monitor multiple times; each unlock reverses the effect of one lock operation" [Doc: JLS 25 §17.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.1), and "a single thread may acquire a lock more than once" [Doc: JLS 25 §14.19](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.19). The JVM keeps an *entry count*: `monitorenter` on a monitor the thread already owns "reenters the monitor, incrementing its entry count", and `monitorexit` decrements it; "if as a result the value of the entry count is zero, the thread exits the monitor and is no longer its owner" [Doc: JVMS 25 §6.5 monitorenter](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.monitorenter) [Doc: JVMS 25 §6.5 monitorexit](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.monitorexit). Without reentrancy, ordinary object-oriented code would deadlock on itself: a `synchronized` method that calls another `synchronized` method of the same object, or a `synchronized` override that calls `super`, which locks the same `this`. In the lab, a thread holding an `AuditedAccount`'s monitor calls its `deposit` override, which calls `super.deposit`: three entries on one monitor, and `Thread.holdsLock` reports `true` inside and `false` after the outer block ends [Lab: ReentrancyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/ReentrancyTest.java). `Thread.holdsLock(obj)` "returns `true` if and only if the current thread holds the monitor lock on the specified object" and is "designed to allow a program to assert that the current thread already holds a specified lock" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java).

**Exceptions release the monitor.** Both forms unlock on abrupt completion (the JLS text above). The JVM implements it differently for each form, and the bytecode shows how. A `synchronized` method carries the `ACC_SYNCHRONIZED` flag, which "is checked by the method invocation instructions": the thread "enters a monitor, invokes the method itself, and exits the monitor whether the method invocation completes normally or abruptly" [Doc: JVMS 25 §2.11.10](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.11.10). A `synchronized` statement compiles to `monitorenter` and `monitorexit` instructions, plus an exception handler that runs `monitorexit` and rethrows, because "exit from the monitor entered prior to the execution of the `synchronized` statement is achieved using the Java Virtual Machine's exception handling mechanism" [Doc: JVMS 25 §6.5 monitorexit](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.monitorexit). The Code below shows both in `javap` output. In the lab, after `withdraw` throws inside its `synchronized` method, the caller no longer holds the monitor and another thread acquires it at once [Lab: ReentrancyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/ReentrancyTest.java). Releasing the lock is not the same as leaving the object consistent: if the exception is thrown halfway through an update, the next owner sees the half-done state, so check before you mutate (as `withdraw` does) or restore state before throwing.

**What a waiting thread cannot do.** A thread `BLOCKED` on a monitor waits without a timeout, and interrupting it does not end the wait: `interrupt()` only sets its flag, and the thread enters the monitor when it is free, with the flag still set. In the lab, a thread interrupted while `BLOCKED` stayed `BLOCKED`, entered `book()` when the holder left, and found its interrupt flag set afterwards [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java). `synchronized` also has no way to try the lock and give up. `ReentrantLock` adds exactly these: a timed `tryLock(long, TimeUnit)`, `lockInterruptibly()`, an optional fairness policy (`new ReentrantLock(true)`) and several condition queues per lock (`newCondition()`) [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java); [12 § 1](12-concurrency-locks-atomics-collections.md#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized) teaches it, and deadlock and lock ordering with it.

**Choosing the lock object.** Since the lock is whatever object the code names, the choice decides who else can take it:
- `this` (a `synchronized` method or `synchronized (this)`) is shared with every caller that holds a reference to the object. Any of them can write `synchronized (yourObject)` and hold your lock for as long as it likes, by design or by accident.
- A **`private final Object lock = new Object()`** is reachable only by the class's own code, so the class alone decides who holds it and for how long. `final` matters: if the field could be reassigned, two threads could read two different objects from it and lock two different monitors (the bytecode below copies the reference into a local before `monitorenter`, so a thread always exits the monitor it entered, but nothing makes two threads enter the same one).
- A **string literal** is a bad lock: "a string literal always refers to the same instance of class `String`", because literals are interned [Doc: JLS 25 §3.10.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-3.html#jls-3.10.5), so `synchronized ("LOCK")` in two unrelated classes is one shared lock. A **boxed value** (`Integer`, `Long`) is worse, for the same reason plus caching and identity rules: [Q02.22](02-java-equality-immutability-records.md#q02-22) covers it.
- **`getClass()`** as a lock for `static` state differs between a class and its subclasses (each has its own `Class` object), so base and subclass instances do not exclude each other; name the class literal (`Inventory.class`) or use a private static lock object.

**Inside HotSpot.** The JLS defines what a monitor guarantees; how it is built is the JVM's choice. The JVMS says so: "the association of a monitor with an object may be managed in various ways that are beyond the scope of this specification" [Doc: JVMS 25 §6.5 monitorenter](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.monitorenter). In HotSpot 25, the default locking mode is *lightweight locking*: an uncontended `monitorenter` swings the object's mark word into a "fast-locked" state with one compare-and-swap (CAS: an atomic instruction that writes a new value only if the location still holds the expected old one; [12 § 5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem) uses it directly) and pushes the object onto a small per-thread *lock stack*; reentry by the same thread is recorded on that stack too [Src: HotSpot jdk-25-ga, lightweightSynchronizer.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/lightweightSynchronizer.cpp) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). When another thread contends, or the owner calls `wait`, the lock is *inflated* into an `ObjectMonitor`, a separate structure with an owner, a recursion count, an entry list of "threads blocked on entry or reentry" and the wait set, and the mark word's two lock bits then say "monitor" [Src: HotSpot jdk-25-ga, synchronizer.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/synchronizer.cpp) [Src: HotSpot jdk-25-ga, objectMonitor.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/objectMonitor.hpp) [Src: HotSpot jdk-25-ga, markWord.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/markWord.hpp). The header bits themselves are [08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers)'s subject. The practical reading: an uncontended `synchronized` costs one compare-and-swap on entry; what makes `synchronized` slow is *contention*, threads queuing for a monitor that someone holds too long. The older schemes, biased locking and stack locking, are in the Version notes below.

**Virtual threads.** A virtual thread ([14](14-concurrency-virtual-threads.md)) that blocks inside `synchronized` used to *pin* its carrier platform thread, keeping it from running other virtual threads. Since Java 24, JEP 491 arranges "for virtual threads that block in such constructs to release their underlying platform threads for use by other virtual threads" [Doc: JEP 491](https://openjdk.org/jeps/491), so in Java 25 `synchronized` no longer has that cost; [14](14-concurrency-virtual-threads.md) covers the cases that still pin.

### Code

The first example shows which monitor each kind of method takes. The approach: one class with `synchronized` instance methods, an unsynchronized method and `static synchronized` methods, so that a test can hold one monitor and check what still runs.

1. `book()` and `booked()` are `synchronized` instance methods: both lock `this`, so they exclude each other on one `SeatCounter`, and the reader sees every finished `book()`.
2. `venue()` reads a `final` field and takes no lock; it is never blocked by the instance's monitor.
3. `countersOpened()` and `opened()` are `static synchronized`: they lock `SeatCounter.class`, a different monitor, which guards the `static` field. The constructor calls `opened()`, so the static count is updated under the class lock, not under the new instance's lock.

```java
package dev.interview.concurrency.m11.s06;

// Which monitor each kind of method locks (§6). The instance methods marked synchronized lock this object; the
// static ones lock SeatCounter.class; venue() locks nothing. Holding one of those monitors blocks only the code that
// asks for the same monitor.
public final class SeatCounter {

    private static int countersOpened;

    private final String venue;
    private int booked;

    public SeatCounter(String venue) {
        this.venue = venue;
        opened();
    }

    public synchronized void book() { // locks this
        booked++;
    }

    public synchronized int booked() { // locks this too: the read needs the lock for visibility (§8)
        return booked;
    }

    public String venue() { // no lock: a final field, safe to read without one (§10)
        return venue;
    }

    public static synchronized int countersOpened() { // locks SeatCounter.class
        return countersOpened;
    }

    private static synchronized void opened() { // locks SeatCounter.class
        countersOpened++;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/SeatCounter.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/SeatCounter.java)</sub>

In the lab, a helper thread holds `synchronized (counter)`: a thread calling `counter.book()` is `BLOCKED`, while `counter.venue()`, `book()` on another `SeatCounter` and `SeatCounter.countersOpened()` all finish; when the helper holds `SeatCounter.class` instead, `countersOpened()` is `BLOCKED` and `book()` finishes [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java). [Q11.14](#q11-14) asks for this from memory.

The second example is reentrancy and exceptions. The approach: an account whose `synchronized` methods call each other, plus a subclass whose `synchronized` override calls `super`; every call lands on the monitor of the same object.

1. `transferTo` holds this account's monitor and calls `withdraw`, which asks for the same monitor: the entry count goes to 2 and back, and the thread never waits for itself.
2. `transferTo` then calls `target.deposit`, which takes a *second* monitor while holding the first. That is legal, and it is how deadlocks start: two threads transferring in opposite directions can each hold one monitor and wait for the other. Lock ordering is [12 § 4](12-concurrency-locks-atomics-collections.md#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s; the lab's test transfers in one direction only.
3. `withdraw` validates before it mutates, so when it throws, the balance is untouched, and the monitor is released by the JVM on the way out.
4. `AuditedAccount.deposit` overrides a `synchronized` method with a `synchronized` method and calls `super.deposit`: one more entry on the same `this`.

```java
package dev.interview.concurrency.m11.s06;

// Reentrancy and exceptions under one monitor (§6). transfer() holds this object's lock and calls deposit(),
// which asks for the same lock again: the thread already owns it, so it re-enters instead of waiting for itself.
// withdraw() throws inside the synchronized method, and the JVM releases the lock on the way out.
public class Account {

    private long balance;

    public synchronized void deposit(long amount) {
        balance += amount;
    }

    public synchronized void withdraw(long amount) {
        if (amount > balance) {
            throw new IllegalArgumentException("insufficient funds: balance " + balance + ", requested " + amount);
        }
        balance -= amount;
    }

    public synchronized void transferTo(Account target, long amount) {
        withdraw(amount); // re-enters this object's monitor
        target.deposit(amount); // takes target's monitor while holding this one (lock ordering: §6, 12)
    }

    public synchronized long balance() {
        return balance;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/Account.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/Account.java)</sub>

```java
package dev.interview.concurrency.m11.s06;

import java.util.ArrayList;
import java.util.List;

// The classic reentrancy case (§6): a synchronized override calls the synchronized super method. Both lock the
// same object, this, so the call re-enters the monitor the thread already holds. Without reentrancy it would wait
// for itself forever.
public final class AuditedAccount extends Account {

    private final List<String> audit = new ArrayList<>();

    @Override
    public synchronized void deposit(long amount) {
        audit.add("deposit " + amount);
        super.deposit(amount); // same monitor, entered a second time
    }

    public synchronized List<String> audit() {
        return List.copyOf(audit);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/AuditedAccount.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/AuditedAccount.java)</sub>

In the lab, `Thread.holdsLock(account)` reads `false`, `true`, `true`, `false` before, inside, after the nested `deposit` and after the outer block; the failed `withdraw` leaves the balance at 50 and the monitor free; and four threads making 5,000 transfers each always leave 980,000 and 20,000, in 20 of 20 repetitions [Lab: ReentrancyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/ReentrancyTest.java).

The `synchronized` keyword on `deposit` does not appear in its bytecode as an instruction, only as a flag. `javap -v` prints, for `Account.deposit`:

```text
  public synchronized void deposit(long);
    descriptor: (J)V
    flags: (0x0021) ACC_PUBLIC, ACC_SYNCHRONIZED
    Code:
      stack=5, locals=3, args_size=2
         0: aload_0
         1: dup
         2: getfield      #7                  // Field balance:J
         5: lload_1
         6: ladd
         7: putfield      #7                  // Field balance:J
        10: return
```

The third example is a `synchronized` statement on a private lock object, the form to prefer when a class guards its own state. The approach: a `private final Object` used only for locking, and blocks around the map accesses only.

1. `lock` is `private`, so no other code can take it, and `final`, so every thread locks the same object.
2. `put` and `price` each hold the lock for one map call. The `Optional` is built inside the block from the value read there; nothing slow runs while the lock is held.

```java
package dev.interview.concurrency.m11.s06;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

// A synchronized statement on a private lock object (§6). No code outside this class can reach the lock, so no
// caller can hold it by accident, and the critical sections are only the map accesses.
public final class PriceBook {

    private final Object lock = new Object();
    private final Map<String, Long> centsBySku = new HashMap<>();

    public void put(String sku, long cents) {
        synchronized (lock) {
            centsBySku.put(sku, cents);
        }
    }

    public Optional<Long> price(String sku) {
        synchronized (lock) {
            return Optional.ofNullable(centsBySku.get(sku));
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/PriceBook.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/PriceBook.java)</sub>

Its `put` method compiles to an explicit enter, two exits and a handler. `javap -c -v` prints:

```text
  public void put(java.lang.String, long);
    descriptor: (Ljava/lang/String;J)V
    flags: (0x0001) ACC_PUBLIC
    Code:
      stack=4, locals=6, args_size=3
         0: aload_0
         1: getfield      #7                  // Field lock:Ljava/lang/Object;
         4: dup
         5: astore        4
         7: monitorenter
         8: aload_0
         9: getfield      #16                 // Field centsBySku:Ljava/util/Map;
        12: aload_1
        13: lload_2
        14: invokestatic  #20                 // Method java/lang/Long.valueOf:(J)Ljava/lang/Long;
        17: invokeinterface #26,  3           // InterfaceMethod java/util/Map.put:(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
        22: pop
        23: aload         4
        25: monitorexit
        26: goto          37
        29: astore        5
        31: aload         4
        33: monitorexit
        34: aload         5
        36: athrow
        37: return
      Exception table:
         from    to  target type
             8    26    29   any
            29    34    29   any
```

Read it in three parts. Offsets 0 to 7 read the `lock` field once, keep a copy in local slot 4 and enter its monitor. Offsets 23 to 26 are the normal exit: `monitorexit` on the saved copy, then jump to the end. Offsets 29 to 36 are the handler the exception table installs for `any` throwable between 8 and 26: it saves the exception, exits the same monitor and rethrows; the second table row covers the handler itself, so the exit is retried if something is thrown while it runs. In the lab, the test asserts one `monitorenter`, two `monitorexit`s and an `any` handler for the block, and the `ACC_SYNCHRONIZED` flag with no monitor instructions for the method [Lab: SynchronizedBytecodeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/SynchronizedBytecodeTest.java). [08 §6](08-jvm-memory-and-class-loading.md#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions) teaches reading `javap` output in general.

The last example is the incident from the opening: a lock held across a remote call, and the fix. The approach: two caches over the same slow `RateSource`, one that holds its lock for the whole lookup and one that holds it only around the map.

1. `LockedRateCache.rate` is `synchronized`, so a miss calls the source while holding the cache's monitor; every other caller waits, whatever pair it wants.
2. `RateCache.rate` looks the pair up under the lock, releases it, calls the source with no lock held, then takes the lock again to store the result.
3. The fix has a cost the comment names: two threads that miss the same pair at the same moment both call the source. For an idempotent read like a rate that is acceptable; when the call must run once per key, `ConcurrentHashMap.computeIfAbsent` does that per key ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write), [12 § 8](12-concurrency-locks-atomics-collections.md#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)).

```java
package dev.interview.concurrency.m11.s06;

// The slow dependency behind the rate caches of M11 §6: a remote call that can take seconds under load.
@FunctionalInterface
public interface RateSource {

    long fetchMicros(String currencyPair);
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/RateSource.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/RateSource.java)</sub>

```java
package dev.interview.concurrency.m11.s06;

import java.util.HashMap;
import java.util.Map;

// The anti-pattern of the §6 Production scenario: the whole method is synchronized, so the lock is held during the
// remote call. While one thread waits for the source, every other caller, for any currency pair, even one already
// cached, is BLOCKED on this object's monitor.
public final class LockedRateCache {

    private final Map<String, Long> microsByPair = new HashMap<>();
    private final RateSource source;

    public LockedRateCache(RateSource source) {
        this.source = source;
    }

    public synchronized long rate(String pair) {
        Long cached = microsByPair.get(pair);
        if (cached != null) {
            return cached;
        }
        long fetched = source.fetchMicros(pair); // remote call while holding the lock
        microsByPair.put(pair, fetched);
        return fetched;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/LockedRateCache.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/LockedRateCache.java)</sub>

```java
package dev.interview.concurrency.m11.s06;

import java.util.HashMap;
import java.util.Map;

// The fix (§6): the lock guards only the map, and the remote call runs with no lock held. Two threads that miss
// the same pair at once may both fetch it (the last write wins, harmless for a rate that both fetched), which is
// the price of never making a cached read wait for a remote call. Fetching once per key is computeIfAbsent's job
// (§5, 12).
public final class RateCache {

    private final Object lock = new Object();
    private final Map<String, Long> microsByPair = new HashMap<>();
    private final RateSource source;

    public RateCache(RateSource source) {
        this.source = source;
    }

    public long rate(String pair) {
        synchronized (lock) {
            Long cached = microsByPair.get(pair);
            if (cached != null) {
                return cached;
            }
        }
        long fetched = source.fetchMicros(pair); // no lock held here
        synchronized (lock) {
            microsByPair.put(pair, fetched);
        }
        return fetched;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/RateCache.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s06/RateCache.java)</sub>

In the lab, the source blocks a fetch of GBP/USD until the test releases it. Meanwhile, a caller asking `LockedRateCache` for the already cached EUR/USD is `BLOCKED`; the same caller against `RateCache` gets its cached rate while the fetch is still in progress [Lab: LockScopeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/LockScopeTest.java).

### Failure modes and operations

- **A lock held across I/O.** Every thread that needs the monitor waits as long as the slowest call made inside it: a remote call, a database query, a file write, a log appender that blocks. Under load, the queue in front of the monitor grows with the arrival rate, request threads pile up `BLOCKED`, and the thread pool or the connection pool upstream saturates, while CPU stays low because nobody is computing [Lab: LockScopeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/LockScopeTest.java). Nothing times out on the lock itself: monitor entry has no timeout and ignores interruption [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java), so the only bound is the timeout of the call made inside the lock. Observe it in a thread dump (many threads `BLOCKED` on one monitor, one owner in a socket read, [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) and in JDK Flight Recorder's `jdk.JavaMonitorEnter` events, which record waits to enter a monitor with the monitor's class and the previous owner ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)).
- **One global lock as the serial part.** A single monitor that every request takes (a `synchronized` static method, a lock on a shared singleton) turns that part of the work into a queue of one. Adding threads stops adding throughput, which is [§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)'s Amdahl limit applied to a lock; [Q11.29](#q11-29) works through the incident. Shrink the critical section, split the lock by key, or replace it with an atomic operation or a concurrent class ([12 § 7](12-concurrency-locks-atomics-collections.md#7-contention-longadder-striping-and-false-sharing-contended)).
- **Locking a publicly reachable object.** A class that locks `this` shares its lock with every caller. A caller that writes `synchronized (cache) { … }` around its own slow work, to "make two calls atomic", blocks every other user of the cache for that long, and the class cannot prevent it. A `private final` lock object makes that impossible.
- **The wrong monitor.** A `static` field guarded by instance methods, a lock field that is reassigned, `getClass()` used from a subclass, or a lock on a string literal shared with another class: each compiles and runs, and either fails to exclude (two monitors for one piece of state) or excludes too much (one monitor shared by unrelated code). [Q11.16](#q11-16) hunts these bugs.
- **Nested monitors and deadlock.** Taking a second monitor while holding a first (as `Account.transferTo` does) is safe only when every thread takes them in the same order; otherwise two threads can each hold one and wait forever. A thread dump reports a Java-level deadlock ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)); prevention by lock ordering and timed `tryLock` is [12 § 4](12-concurrency-locks-atomics-collections.md#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s.

> [!IMPORTANT]
> **Production scenario: one `synchronized` method around a remote call.** *As the interviewer frames it:* "A currency service answers in 5 ms at the 99th percentile. One morning a downstream rate provider slows from 20 ms to 3 s. Within minutes, the service's own p99 is above 10 s for *every* endpoint, including the ones that only read cached rates. CPU is at 8%, the Tomcat thread pool is exhausted, and the provider's dashboard shows fewer than one call per second from you. Restarting helps for a minute. What is going on, and what do you change?"
> **Reasoning.** Low CPU with a full thread pool means threads are waiting, not working, so take a thread dump instead of a CPU profile. It shows dozens of request threads `BLOCKED` on the same monitor, owned by one thread that is `RUNNABLE` in a socket read inside the rate client ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention) reads those lines; JFR's `jdk.JavaMonitorEnter` events show the same monitor, [10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)). The cache method is `synchronized` and calls the provider on a miss, so the service runs one provider call at a time and every cached read queues behind it: that is why the provider sees at most one call every 3 s and a full pool at home. In the lab, a cached read against `LockedRateCache` is `BLOCKED` while a fetch is in progress, and the same read against `RateCache` returns at once [Lab: LockScopeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/LockScopeTest.java). Fix: hold the lock only around the map and make the remote call with no lock held (`RateCache`), or load each key once with `ConcurrentHashMap.computeIfAbsent` if duplicate calls must be avoided, keeping in mind that its function also runs while that key's bin is locked ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write), [12 § 8](12-concurrency-locks-atomics-collections.md#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)); and give the client a timeout, because neither the monitor nor its waiters will ever give up on their own [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java). Prevention: a review rule that nothing does I/O or calls code it does not own while holding a lock, and an alert on monitor-wait time from JFR or a thread-dump sampler.

> [!NOTE]
> **Framework vs language.** JLS vs HotSpot: *the JLS and JVMS* define the monitor: which object each form of `synchronized` locks, mutual exclusion, reentrancy, unlock on abrupt completion, and the happens-before edge from an unlock to the next lock of the same monitor [Doc: JLS 25 §17.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.1) [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5); they leave the monitor's representation to the implementation [Doc: JVMS 25 §6.5 monitorenter](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.monitorenter). *HotSpot* decides how: lightweight locking in the mark word, a per-thread lock stack, inflation into an `ObjectMonitor` under contention or `wait`, and the order in which blocked threads get the monitor, which the JLS does not specify and code must not depend on [Src: HotSpot jdk-25-ga, lightweightSynchronizer.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/lightweightSynchronizer.cpp) ([08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers) for the header bits). *Spring* adds no locking of its own here: a singleton bean is one object shared by every request thread, so its `synchronized` methods all contend for that one monitor ([15](15-spring-ioc-and-bean-lifecycle.md)).

> [!NOTE]
> **Version notes.** Java 8 to 14: HotSpot enabled *biased locking* by default, which let a monitor stay "owned" by the first thread that locked it so that its later locks skipped the atomic instruction. Java 15: biased locking disabled by default and its options deprecated, because "the performance gains seen in the past are far less evident today" [Doc: JEP 374](https://openjdk.org/jeps/374). Java 18: `-XX:+UseBiasedLocking` obsolete (accepted with a warning and ignored); Java 19: expired, so the JVM refuses to start with it [Src: HotSpot jdk-18-ga, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-18-ga/src/hotspot/share/runtime/arguments.cpp) ([Q08.05](08-jvm-memory-and-class-loading.md#q08-05) shows the Java 25 error). Java 21: lightweight locking available as `-XX:LockingMode=2`, an experimental option, with the older *stack locking* (`LM_LEGACY`, a pointer to a lock record on the owner's stack in the mark word) the default [Src: HotSpot jdk-25-ga, markWord.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/markWord.hpp) [Src: HotSpot jdk-21-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/share/runtime/globals.hpp). Java 23: lightweight locking is the default [Src: HotSpot jdk-23-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-23-ga/src/hotspot/share/runtime/globals.hpp). Java 24: `LockingMode` itself [Deprecated since Java 24 — use the default lightweight locking], listed in Java 25's table to become obsolete in JDK 26 [Src: HotSpot jdk-25-ga, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/arguments.cpp); and virtual threads no longer pin their carrier when they block in `synchronized` [Changed in Java 24: JEP 491] [Doc: JEP 491](https://openjdk.org/jeps/491). Java 25 (default): lightweight locking, no biased locking, no pinning in `synchronized`. None of this changed what `synchronized` *means*; only its cost profile changed.

### Best practices and anti-patterns

- **Guard each piece of shared mutable state with exactly one lock, and take that lock for every read and every write of it**, because the lock excludes only code that asks for the same monitor, and the reader needs the unlock-to-lock happens-before edge to see the writer's values [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Write down which lock guards which field (a comment such as "guarded by `lock`"), because nothing in the language records it.
- **Prefer a `private final Object lock` to `this` for classes other code can reach**, because no caller can then hold your lock, and `final` guarantees every thread locks the same object.
- **Keep critical sections short: compute outside, lock only around the shared reads and writes**, because every nanosecond inside the lock is serial time that caps throughput ([§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)).
- **Never do I/O or call code you do not own (listeners, callbacks, overridable methods, remote clients) while holding a lock**, because their duration and the locks they take are outside your control, which is how one slow dependency stalls a whole service and how lock-order deadlocks appear [Lab: LockScopeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/LockScopeTest.java).
- **Lock `static` state with a `static` lock (a `static synchronized` method, the class literal or a `private static final` lock object)**, because instance monitors are per object and do not exclude each other ([Q11.16](#q11-16)).
- **Validate before you mutate inside a lock**, because the monitor is released on an exception but the half-done update is not undone, and the next owner sees it.
- **Use `ReentrantLock` when you need a timeout, interruptible waiting, fairness or several conditions, and `synchronized` otherwise**, because `synchronized` has none of those four but is shorter and cannot be left locked by a forgotten `unlock()` ([Q12.01](12-concurrency-locks-atomics-collections.md#q12-01)).
- **Security:** never lock an object that untrusted or third-party code can reach (`this` of a public, shared object, an interned string, a boxed value, a `Class` object of a public class), because any code that can name the object can hold its monitor indefinitely and stall every thread that needs it, a denial of service that needs no bug in your class; use a private lock object.

### Misconceptions and traps

- **"A `synchronized` method locks the method."** Correction: it locks an object, `this` for an instance method and the `Class` object for a `static` one [Doc: JLS 25 §8.4.3.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.4.3.6). Two different `synchronized` methods of one object exclude each other, and one method on two objects does not [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java). Why it exists: the keyword is written on the method, and with one shared object per service the behavior looks the same.
- **"Locking an object protects its fields."** Correction: "acquiring the lock associated with an object does not in itself prevent other threads from accessing fields of the object or invoking un-synchronized methods on the object" [Doc: JLS 25 §14.19](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.19); protection exists only where every access takes the same lock. Why it exists: in other environments (database row locks, file locks) a lock does stop other access, so the monitor is imagined to work the same way.
- **"`synchronized` only matters for writes."** Correction: an unsynchronized read of a field another thread writes under a lock is a data race; the reader may see a stale value because nothing orders it after the writer's unlock [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)). Why it exists: mutual exclusion is the half of `synchronized` everyone learns first, and a single read cannot be "interrupted halfway", so it seems to need no protection.
- **"`static synchronized` and `synchronized` methods exclude each other."** Correction: they lock different monitors, the `Class` object's and the instance's, and run together [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java). Why it exists: "the class is locked" sounds as if it should cover the class's instances.
- **"A thread calling another `synchronized` method of the same object deadlocks with itself."** Correction: monitors are reentrant; the JVM counts the entries and releases the monitor when the count returns to zero [Doc: JVMS 25 §6.5 monitorenter](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.monitorenter) [Lab: ReentrancyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/ReentrancyTest.java). Why it exists: the word "lock" suggests a door that stays shut to everyone, the holder included, and the reentry happens silently, so nobody sees it in the code.
- **"`synchronized` is slow; always use `ReentrantLock`."** Correction: in HotSpot 25 an uncontended `synchronized` is one compare-and-swap on the object header [Src: HotSpot jdk-25-ga, lightweightSynchronizer.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/lightweightSynchronizer.cpp), and a contended `ReentrantLock` queues and parks threads just as a contended monitor makes them wait [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java); what is slow is contention, whichever lock is used. Choose `ReentrantLock` for its features (timeout, interruptibility, fairness, conditions, [12 § 1](12-concurrency-locks-atomics-collections.md#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)), not for speed. Why it exists: contention is slow, and the cost gets blamed on the keyword; and `ReentrantLock`'s extra features make it look like the advanced, faster choice.
- **"Interrupting a thread that is stuck on a lock frees it."** Correction: a thread `BLOCKED` on a monitor keeps waiting after `interrupt()`; it enters when the monitor is free, with its interrupt flag set [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java). Only `lockInterruptibly` or a timed `tryLock` on an explicit lock can be abandoned ([12 § 1](12-concurrency-locks-atomics-collections.md#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)). Why it exists: interruption does wake threads in `sleep`, `wait` and `join` ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)), and `BLOCKED` sounds like the same kind of waiting.

Drilled in [Q11.14](#q11-14), [Q11.15](#q11-15), [Q11.16](#q11-16) and [Q11.29](#q11-29).

## 7. `wait`, `notify` and `notifyAll`: guarded blocks and spurious wake-ups
<!-- ledger: core-java-240-05-01, core-java-240-05-02, core-java-240-05-03, core-java-240-05-04, core-java-pdf-02-24 -->
### The problem it solves

[§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy) made shared state safe to touch, one thread at a time. It did not give threads a way to *wait for each other*. A payment service hands work from request threads to a few background workers through a shared queue. The first version of the worker loop asks the queue for an item and, when it is empty, asks again at once: every idle worker spins at 100% of a core, the service's CPU graph stays flat at the top all night, and the autoscaler adds pods to a system that is doing nothing. The second version adds `Thread.sleep(500)` between attempts. The CPU drops, and now every payment that arrives just after a worker went to sleep waits up to half a second before anyone looks at it, which is the whole latency budget of the endpoint ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield) has the same anti-pattern from the polling side).

What the worker needs is to *sleep until the queue is not empty*, and to be woken by the thread that made it not empty. That is a *condition*: a fact about shared state that one thread waits for and another makes true. Java's built-in answer, available on every object, is the trio `wait`, `notify` and `notifyAll`, used inside a pattern called the *guarded block*. Interviewers ask about it constantly, because it is short to write and easy to get wrong in four different ways: calling it without the lock, using `if` instead of `while`, using `notify` where `notifyAll` is needed, and believing that a wake-up means the condition is now true.

### Mental model

Go back to [§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)'s meeting room with one key. A guest who holds the key, walks in, and finds the room not ready (no coffee yet) cannot just stand inside holding the key: then nobody could ever come in to bring the coffee. So the room has a **waiting lounge** next to it (the *wait set*). `wait()` means: "hang the key back on the hook, go and sit in the lounge, and do nothing until someone calls you". Someone else takes the key, brings the coffee, and on the way out calls into the lounge: `notify()` calls one guest out (nobody promises which), `notifyAll()` calls everybody out. A guest who is called out does not get the room straight away: they queue for the key with everyone else, and the caller still holds it until they leave.

The rule that makes the pattern correct is what the guest does when they finally get the key back: **look again**. Being called out of the lounge is a *hint* that something changed, not a promise that the room is ready. Another guest may have taken the coffee first; the caller may have called for a different reason; and Java even allows a guest to wander out of the lounge without anyone calling. So the guest checks the room, and if it is still not ready, goes back to the lounge. That "check, wait, check again" loop is the guarded block.

```mermaid
sequenceDiagram
    participant C as consumer
    participant M as lock's monitor
    participant P as producer
    C->>M: synchronized (lock): enter
    Note over C: while (items.isEmpty())
    C->>M: wait(): release the monitor, join the wait set (WAITING)
    P->>M: synchronized (lock): enter
    Note over P: items.add(x)
    P->>M: notifyAll(): move waiters out of the wait set
    Note over C: woken, but BLOCKED: the producer still holds the monitor
    P->>M: leave the block: release
    C->>M: re-acquire the monitor, wait() returns
    Note over C: re-check: items not empty, so take x
    C->>M: leave the block: release
```

What to notice: the consumer re-checks the condition after `wait()` returns because the wake-up carries no promise, only a hint; and between being woken and returning, it is `BLOCKED`, because `notifyAll()` does not hand over the monitor.

### How it actually works

**Every object has a wait set, and three methods manage it.** "Every object, in addition to having an associated monitor, has an associated *wait set*. A wait set is a set of threads." It starts empty, and "wait sets are manipulated solely through the methods `Object.wait`, `Object.notify`, and `Object.notifyAll`" (interruption can also remove a thread, below) [Doc: JLS 25 §17.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2). That is why the methods live on `Object` and not on `Thread`: they act on *an object's* monitor and wait set, the same per-object monitor that `synchronized` locks, and the thread they affect is always the current one (for `wait`) or an unnamed member of that object's wait set (for `notify`). Putting them on `Thread` would make no sense: a thread does not wait "on itself", it waits for a condition guarded by some shared object. The one-word summary interviewers accept: *inter-thread communication* in Java is a shared object's monitor plus its wait set; `BlockingQueue` and `Condition` ([12](12-concurrency-locks-atomics-collections.md)) are the higher-level forms.

**You must own the monitor, of that very object.** For `wait`, let *n* be the number of times the calling thread has locked the object's monitor without unlocking it: "If *n* is zero (i.e., thread *t* does not already possess the lock for target *m*), then an `IllegalMonitorStateException` is thrown" [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1); `notify` and `notifyAll` have the same rule [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2). The `notify` Javadoc lists the three ways to own a monitor: a `synchronized` instance method of that object, a `synchronized` statement on it, or, for a `Class` object, a `static synchronized` method of that class [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java). Owning *a* monitor is not enough. In the lab, `lock.wait()` called inside `synchronized (other)` throws `IllegalMonitorStateException` with the HotSpot message `current thread is not owner`, and so do `wait`, `notify` and `notifyAll` called with no lock at all [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java). The rule is not bureaucracy: the condition a thread waits for is shared state, and the only way to check it and start waiting without a gap in which another thread could change it and notify (a *lost wake-up*) is to do both while holding the lock that guards the state. The compiler cannot check it, because any expression of any type can be the receiver; it is a run-time check.

**What `wait()` does, step by step.** The JLS gives the sequence for a thread *t* calling `wait` on *m* with *n* lock entries [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1):
1. If *t* is already interrupted, `InterruptedException` is thrown at once and the interrupt status is cleared.
2. *t* "is added to the wait set of object *m*, and performs *n* unlock actions on *m*": it releases the monitor *completely*, every reentrant entry included.
3. *t* runs nothing until it is removed from the wait set, by a `notify` that selects it, a `notifyAll`, an interrupt, the timeout of a timed wait, or "an internal action by the implementation" (a spurious wake-up, below).
4. *t* "performs *n* lock actions on *m*": it re-acquires the monitor and restores the entry count, competing with every other thread for it. While it waits for the monitor here, its state is `BLOCKED`, which the `Thread.State` Javadoc defines as waiting "to enter a synchronized block/method or reenter a synchronized block/method after calling `Object.wait`" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java).
5. If it was removed by an interrupt, `wait` then throws `InterruptedException`, after re-locking ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception) shows it in the lab).

The Javadoc's summary: "on return from the `wait` method, the synchronization state of the object and of thread `T` is exactly as it was when the `wait` method was invoked" [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java). In the lab, a thread that entered the monitor twice and then called `wait()` let the test thread enter the same monitor while it waited; after being notified it held the monitor again inside the inner block, still after leaving it (one entry left), and not after the outer block [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java).

**Only that object's monitor is released.** "Note that only the locks on this object are relinquished; any other objects on which the current thread may be synchronized remain locked while the thread waits" [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java). In the lab, a thread inside `synchronized (other) { synchronized (lock) { lock.wait(); } }` kept `other` while it waited, and a second thread trying to enter `other` stayed `BLOCKED` until the waiter was notified and left both blocks [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java). If the thread that would call `notify` on `lock` first needs `other`, neither thread ever proceeds: the *nested monitor lockout*, a deadlock that the waiting thread causes without looking like it holds anything.

**`notify` picks one, `notifyAll` takes everyone, and neither releases the monitor.** For `notify`, "if *m*'s wait set is not empty, a thread *u* that is a member of *m*'s current wait set is selected and removed from the wait set. There is no guarantee about which thread in the wait set is selected." Then: "*u*'s lock actions upon resumption cannot succeed until some time after *t* fully unlocks the monitor for *m*". For `notifyAll`, "all threads are removed from *m*'s wait set, and thus resume", but "only one of them at a time will lock the monitor required during the resumption of wait" [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2). The Javadoc adds that the awakened thread "enjoys no reliable privilege or disadvantage in being the next thread to lock this object" [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java). Three things follow:
- A notification is not stored. If the wait set is empty, `notify` does nothing, so a thread that starts waiting *after* the notification waits for the next one. The condition, not the notification, carries the information; that is why the waiter checks a field before it ever calls `wait`.
- The notifier keeps the monitor until it leaves its `synchronized` block, so it can call `notifyAll` first and change the state after; what matters is that the state is right when it unlocks. In the lab, with three threads waiting for a flag, the test thread set the flag and called `notify()` while holding the monitor: exactly one waiter moved to `BLOCKED` and two stayed `WAITING`; when the test left the block, the `BLOCKED` one finished, and the other two stayed `WAITING` although their condition was now true. With `notifyAll()` instead, all three moved to `BLOCKED` and then finished one after another [Lab: NotifyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/NotifyTest.java).
- Being woken is not the same as the condition being true for *you*. In the lab, three threads waited for a token, the test put in one token and called `notifyAll()`: all three returned from `wait()`, exactly one took the token, and the other two found zero tokens and went back to `WAITING` [Lab: NotifyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/NotifyTest.java).

**Spurious wake-ups, and why the loop is not optional.** The list of things that can remove a thread from a wait set ends with: "An internal action by the implementation. Implementations are permitted, although not encouraged, to perform 'spurious wake-ups', that is, to remove threads from wait sets and thus enable resumption without explicit instructions to do so. Notice that this provision necessitates the Java coding practice of using `wait` only within loops that terminate only when some logical condition that the thread is waiting for holds" [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1). The Javadoc says such a wake-up "will rarely occur in practice" but "applications must guard against it", and its `@apiNote` recommends "a `while` loop around the call to `wait`" [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java). Spurious wake-ups are the least common reason for the loop, though. The common ones are the two above: `notifyAll` wakes threads whose condition is still false, and between the notification and the moment a woken thread gets the monitor back, another thread (a newcomer that was never waiting) can enter and consume what was produced. With `if`, the woken thread runs its action on a condition nobody re-checked: a consumer takes from an empty buffer ([Q11.18](#q11-18) walks through it).

**Timed waits.** `wait(timeoutMillis)` also ends when "the specified amount of real time has elapsed, more or less"; `wait(0)` means no timeout, and a negative timeout throws `IllegalArgumentException` [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java) (in the lab, with the message `timeout value is negative` [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java)). `wait` returns `void`, so it does not say *why* it returned: notified, timed out or woken spuriously look the same. The caller re-checks the condition and the clock, which is why the Javadoc's idiom recomputes the remaining time inside the loop; a thread waiting with a timeout reports `TIMED_WAITING` ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield)).

**Interruption meets notification.** If a waiting thread is both notified and interrupted, it may either return normally with the interrupt still pending, or throw `InterruptedException`; but "notifications cannot be lost due to interrupts": if a thread that was picked by `notify` leaves by throwing, "then some other thread in the wait set must be notified" [Doc: JLS 25 §17.2.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.4). How a waiting thread handles `InterruptedException` (restore the status or propagate) is [§4](#4-interruption-cooperative-cancellation-and-interruptedexception)'s subject.

**Inside HotSpot.** In HotSpot 25, the first `wait` on an object inflates its lock into an `ObjectMonitor` ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)); `notify` or `notifyAll` on a lock that is still fast-locked returns at once, because "Not inflated so there can't be any waiters to notify" [Src: HotSpot jdk-25-ga, synchronizer.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/synchronizer.cpp). The `ObjectMonitor` keeps the wait set as a circular doubly linked list: `wait` appends the thread at the tail, saves its recursion count and exits the monitor, then parks. `notify` dequeues "the very first waiter" and moves it to the monitor's entry list, the queue of threads waiting to (re)enter; it does not unpark it, so the thread runs only once the notifier releases the monitor. `notifyAll` repeats that for every waiter [Src: HotSpot jdk-25-ga, objectMonitor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/objectMonitor.cpp). So today's HotSpot happens to notify the longest-waiting thread first. That is an implementation detail with no guarantee behind it (the JLS above says so), and the entry-list order after that is HotSpot's too; code that depends on either is wrong on the next JVM, or the next HotSpot release. The same source file carries a comment worth quoting in an interview: "a not-uncommon synchronization bug is to use `notify()` when `notifyAll()` is more appropriate, potentially resulting in stranded threads; this is one example of a lost wakeup".

**When `notify` is enough.** `notify` wakes exactly one thread, which is cheaper than waking all of them only to send most back to sleep. It is safe only when all three of these hold: every waiter waits for the *same* condition (one kind of waiter), each notification enables *at most one* waiter to proceed (one item, one permit), and a woken thread that cannot use it does not swallow the signal. A bounded buffer breaks the first rule: producers wait for "not full" and consumers for "not empty" on the same monitor, so a `notify` from a consumer can wake another consumer instead of a producer, and once every thread is waiting nobody is left to notify anyone. The one-object monitor has one wait set; `Condition` objects from `java.util.concurrent.locks` "factor out the `Object` monitor methods (`wait`, `notify` and `notifyAll`) into distinct objects to give the effect of having multiple wait-sets per object" [Src: JDK 25, java.util.concurrent.locks.Condition](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/Condition.java), which is how `ArrayBlockingQueue` keeps separate `notEmpty` and `notFull` queues and can signal exactly the right kind of waiter [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java). [12](12-concurrency-locks-atomics-collections.md) teaches both; in application code they replace hand-written `wait`/`notify`, which survives mainly inside libraries, in legacy code, and in interviews.

### Code

The first example is the smallest useful guarded block: a one-shot gate that threads wait at until another thread opens it. The approach: one `boolean` guarded by a private lock, a `while` loop around `wait`, and `notifyAll` because every waiter is waiting for the same event and all of them may pass.

1. `open()` takes the lock, sets the flag, and calls `notifyAll()`. The order inside the block does not matter, because the waiters cannot run until `open()` releases the lock.
2. `await()` takes the lock and waits while the gate is closed. Each return from `wait()` re-checks the flag.
3. `await(Duration)` computes a deadline once, and on every pass through the loop recomputes the time left: a wake-up that finds the gate still closed must not restart the full timeout. It returns `false` when the time is up. It passes at least 1 ms to `wait`, because `wait(0)` means "wait forever".

```java
package dev.interview.concurrency.m11.s07;

import java.time.Duration;

// A one-shot gate built on a guarded block (§7): threads wait until some thread opens it, then all of them pass.
// The condition lives in a field guarded by a private lock; every wait sits in a loop that re-checks it, and open()
// uses notifyAll because every waiter is waiting for the same event and all of them may proceed.
public final class Gate {

    private final Object lock = new Object();
    private boolean open; // guarded by lock

    public void open() {
        synchronized (lock) {
            open = true;
            lock.notifyAll(); // wakes every waiter; each re-checks open after it gets the lock back
        }
    }

    public void await() throws InterruptedException {
        synchronized (lock) {
            while (!open) { // a loop, not an if: a wake-up is a hint to re-check, not a promise
                lock.wait();
            }
        }
    }

    // The timed form of the Javadoc idiom: recompute the time left after every wake-up, because a wake-up that finds
    // the gate still closed (a spurious one, or a notify for something else) must not restart the full timeout.
    public boolean await(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (lock) {
            while (!open) {
                long leftNanos = deadline - System.nanoTime();
                if (leftNanos <= 0) {
                    return false;
                }
                lock.wait(Math.max(1, leftNanos / 1_000_000)); // wait(0) would mean "forever"
            }
            return true;
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s07/Gate.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s07/Gate.java)</sub>

In the lab, three threads waiting at a closed gate are all `WAITING`, and one `open()` lets all three through; a timed `await` reports `TIMED_WAITING` and returns `true` when the gate opens, and returns `false`, never before its timeout, when it stays closed [Lab: GateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/GateTest.java). The JDK's `CountDownLatch` with a count of 1 is this class done properly ([12 § 11](12-concurrency-locks-atomics-collections.md#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)); writing it by hand is for understanding, not for production.

The second example is the classic producer–consumer bounded buffer, the textbook guarded block with two conditions. The approach: an `ArrayDeque` guarded by a private lock; producers wait while it is full, consumers while it is empty, and both kinds wait on the same monitor.

1. `put` waits in a loop while the deque holds `capacity` items, then adds at the tail and calls `notifyAll()`, because the buffer is no longer empty and some consumer may be waiting.
2. `take` waits in a loop while the deque is empty, then removes from the head and calls `notifyAll()`, because the buffer is no longer full and some producer may be waiting.
3. Both use `notifyAll`, not `notify`: producers and consumers share one wait set, and a `notify` could wake a thread of the wrong kind (the "When `notify` is enough" rules above).
4. `size()` takes the lock too, so a reader sees every finished `put` and `take` ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)'s visibility rule).

```java
package dev.interview.concurrency.m11.s07;

import java.util.ArrayDeque;
import java.util.Objects;

// The classic producer-consumer bounded buffer, built only on one object's monitor (§7). put waits while the
// buffer is full and take while it is empty. Producers and consumers wait on the same monitor for two different
// conditions, so every state change uses notifyAll: a notify could wake a thread of the wrong kind and leave the
// one that could proceed asleep. Production code uses a BlockingQueue instead (12).
public final class GuardedBuffer<T> {

    private final Object lock = new Object();
    private final ArrayDeque<T> items; // guarded by lock
    private final int capacity;

    public GuardedBuffer(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1: " + capacity);
        }
        this.capacity = capacity;
        this.items = new ArrayDeque<>(capacity);
    }

    public void put(T item) throws InterruptedException {
        Objects.requireNonNull(item, "item");
        synchronized (lock) {
            while (items.size() == capacity) { // full: wait for a take
                lock.wait();
            }
            items.addLast(item);
            lock.notifyAll(); // the buffer is no longer empty
        }
    }

    public T take() throws InterruptedException {
        synchronized (lock) {
            while (items.isEmpty()) { // empty: wait for a put
                lock.wait();
            }
            T item = items.removeFirst();
            lock.notifyAll(); // the buffer is no longer full
            return item;
        }
    }

    public int size() {
        synchronized (lock) {
            return items.size();
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s07/GuardedBuffer.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s07/GuardedBuffer.java)</sub>

In the lab, `take` on an empty buffer leaves the consumer `WAITING` until a `put`, and a `put` on a full one leaves the producer `WAITING` until a `take`. With three producers and three consumers moving 6,000 distinct items through a buffer of capacity 4, the consumers received exactly the items produced, none lost and none twice, in 20 of 20 repetitions in each run [Lab: GuardedBufferTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/GuardedBufferTest.java). [Exercise 11.2](#ex11-2) extends this buffer with timed `offer` and `poll`, interruption guarantees and a written argument for `while` and `notifyAll`; its alternative solution uses a `ReentrantLock` with two `Condition`s.

### Failure modes and operations

- **`if` instead of `while`.** The thread acts on a condition it checked before it slept. It works in every test with one consumer and fails in production with several, or after a `notifyAll`, or when a newcomer takes the item between the notification and the re-acquire: the consumer removes from an empty deque (`NoSuchElementException`) or a producer overfills the buffer. [Q11.18](#q11-18) reproduces it. The fix is the loop, every time, with no exceptions for "there is only one consumer".
- **`notify` with more than one kind of waiter.** Producers and consumers on one monitor, or waiters for different conditions on one shared lock: a `notify` wakes the wrong kind, which re-checks, waits again, and the notification is gone. Under the right timing every thread ends up `WAITING` and nobody is left to notify, a hang with no deadlock cycle to report and no CPU in use. HotSpot's own source calls it "stranded threads" and "a lost wakeup" [Src: HotSpot jdk-25-ga, objectMonitor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/objectMonitor.cpp). Use `notifyAll`, or separate `Condition`s ([12 § 2](12-concurrency-locks-atomics-collections.md#2-condition-locksupport-and-the-abstractqueuedsynchronizer)).
- **Waiting on, or notifying, the wrong object.** Waiting on `lock` while notifying `this` (or a different instance) wakes nobody; calling `notify()` without holding that object's monitor throws `IllegalMonitorStateException` [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java). The exception usually appears the first time a notification is sent from an unsynchronized path, often far from where the waiting code was written.
- **A signal sent before anyone waits.** A notification that finds an empty wait set is discarded [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2). Code that "waits for the notify" without a condition field waits forever when the notifier happens to run first. Always wait for state, never for an event.
- **Waiting forever, and nested monitor lockout.** An untimed `wait` on a condition that never becomes true (the producer died, the notifier threw before notifying) leaves the thread `WAITING` indefinitely; and a thread that waits while holding a second monitor keeps it [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java), so a notifier that needs that monitor never arrives. Bound waits that depend on another component with a timed `wait` and decide what a timeout means; never call `wait` while holding another lock.
- **Under load: the herd and the queue behind the monitor.** `notifyAll` with many waiters wakes all of them, and they re-acquire the monitor "one at a time" [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2), so each event costs one wake-up and one monitor hand-off per waiter even when only one can proceed. With dozens of threads on one buffer, this shows up as threads cycling between `BLOCKED` and `WAITING` and as contention on the monitor; the remedy is fewer waiters per monitor or separate conditions, not `notify`.
- **What to observe.** A thread dump shows waiters as `WAITING (on object monitor)` with `- waiting on <0x…>`, and a woken thread that cannot get the monitor back as `BLOCKED` with `- waiting to re-lock in wait() <0x…>` ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention) reads both). A whole pool `WAITING` on the same object with nothing `RUNNABLE` is the signature of a stranded-waiter hang. JDK Flight Recorder records `jdk.JavaMonitorWait` events (the monitor's class, the notifier thread, the timeout, and whether it timed out), enabled in the default configuration with a 20 ms threshold; Java 25 adds `jdk.JavaMonitorNotify` (the number of threads notified), disabled by default [Src: HotSpot jdk-25-ga, metadata.xml](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/jfr/metadata/metadata.xml) [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc) ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control) for recordings).

> [!NOTE]
> **Version notes.** Java 5: `BlockingQueue`, `Condition` and `CountDownLatch` arrived (`@since 1.5`), the higher-level replacements for hand-written guarded blocks [Src: JDK 25, java.util.concurrent.locks.Condition](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/Condition.java) ([12 § 2](12-concurrency-locks-atomics-collections.md#2-condition-locksupport-and-the-abstractqueuedsynchronizer)). Java 21 to 23: a virtual thread ([14](14-concurrency-virtual-threads.md)) that called `Object.wait()` stayed pinned to its carrier platform thread; the scheduler compensated "by ensuring that a spare platform thread is available while a virtual thread is waiting" [Doc: JEP 491](https://openjdk.org/jeps/491). Java 24: "the `Object.wait()` method, and its timed-wait variants, will similarly unmount a virtual thread when waiting and blocking to re-acquire a monitor" [Changed in Java 24: JEP 491] [Doc: JEP 491](https://openjdk.org/jeps/491). Java 25 (default): `wait` no longer pins a virtual thread, and JFR has a `jdk.JavaMonitorNotify` event, which the JDK 24 event metadata does not have [Src: HotSpot jdk-25-ga, metadata.xml](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/jfr/metadata/metadata.xml) [Src: HotSpot jdk-24-ga, metadata.xml](https://github.com/openjdk/jdk/blob/jdk-24-ga/src/hotspot/share/jfr/metadata/metadata.xml).

### Best practices and anti-patterns

- **Always call `wait` in a `while` loop that re-tests the condition**, because a return from `wait` can come from a `notifyAll` meant for others, from a spurious wake-up, or after another thread already consumed what was produced [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1) [Lab: NotifyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/NotifyTest.java).
- **Wait for a condition on guarded state, never for "a notification"**, because notifications are not stored and one sent before the wait is lost; the field is what tells a late waiter that the event already happened.
- **Check the condition, wait, and change the state that others wait for, all under the same lock, and notify on that same object**, because that is what rules out the lost wake-up, and anything else throws `IllegalMonitorStateException` or wakes nobody.
- **Prefer `notifyAll`; use `notify` only when every waiter waits for the same condition and one notification lets at most one of them proceed**, because a `notify` that picks the wrong kind of waiter can strand every thread.
- **Wait and notify on a private lock object, not on `this` or a `Thread`**, because outside code that can lock the object can also `notifyAll` on it or hold it, and `Thread` objects are already used by `join` for exactly this ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield)).
- **Never call `wait` while holding another monitor**, because `wait` releases only its own object's monitor, and the notifier may need the other one.
- **Use a timed wait, with the remaining time recomputed in the loop, when the condition depends on something that can fail**, because an untimed wait on a dead producer never ends, and recomputing keeps wake-ups from stretching the deadline.
- **In new code, use `BlockingQueue`, `CountDownLatch`, `Semaphore` or `Condition` instead of hand-written `wait`/`notify`**, because they encode the loop, the separate conditions and the timeouts correctly and are tested by the JDK ([12](12-concurrency-locks-atomics-collections.md)).
- **Security:** never wait on a lock that untrusted or third-party code can reach (a public object, an interned string, a `Class` object), because any code that can name it can hold its monitor so that your woken threads can never re-acquire it, which stalls every waiter as a denial of service; a private lock object closes that door.

### Misconceptions and traps

- **"`notify` wakes the thread that waited longest" (or "the one with the highest priority").** Correction: "There is no guarantee about which thread in the wait set is selected" [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2); the Javadoc calls the choice "arbitrary" [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java), and priority is not mentioned at all. Why it exists: HotSpot 25 does dequeue the first waiter [Src: HotSpot jdk-25-ga, objectMonitor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/objectMonitor.cpp), so experiments look FIFO; and older tutorials paraphrased "one of the waiting threads" as "the waiting thread".
- **"`notify` releases the lock" (or "the woken thread runs immediately").** Correction: the woken thread's "lock actions upon resumption cannot succeed until some time after *t* fully unlocks the monitor" [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2); in the lab it stayed `BLOCKED` until the notifier left its block [Lab: NotifyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/NotifyTest.java). Only `wait` releases the monitor. Why it exists: "notify" sounds like a hand-off, and some summary tables list `wait`, `notify` and `notifyAll` together under "releases the lock".
- **"Spurious wake-ups never happen in practice, so `if` is fine."** Correction: the loop is needed even on a JVM that never wakes a thread spuriously, because `notifyAll` wakes threads whose condition is false and another thread can consume the item before the woken one re-acquires the monitor [Lab: NotifyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/NotifyTest.java); and the JLS permits spurious wake-ups anyway [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1). Why it exists: spurious wake-ups are the reason the Javadoc names, they are indeed rare, and so the whole loop gets dismissed with them.
- **"`wait` and `notify` are `Thread` methods."** Correction: they are `final` methods of `Object`, because they operate on an object's monitor and wait set [Doc: JLS 25 §17.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2). Why it exists: they are about threads, they are taught next to `sleep` and `join` (which are `Thread` methods), and `Thread` is itself an `Object`, so `someThread.wait()` compiles.
- **"Being inside some `synchronized` block is enough to call `wait`."** Correction: the caller must own the monitor of the object it calls `wait` on; inside `synchronized (other)`, `lock.wait()` throws `IllegalMonitorStateException` [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java). Why it exists: the rule is usually stated as "call `wait` from synchronized code", which leaves out *whose* monitor.
- **"`wait` releases all the locks the thread holds."** Correction: only the monitor of the object it was called on, every reentrant entry of it, is released; other monitors stay held [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java) [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java). Why it exists: "wait releases the lock" is true in the one-lock examples every tutorial uses.
- **"`notify`, `notifyAll` and `wait` all throw `InterruptedException`."** Correction: only `wait` does; `notify` and `notifyAll` never block, so there is nothing to interrupt, and their Javadoc lists only `IllegalMonitorStateException` [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java). Why it exists: the three are always listed together, and the checked exception of one is attributed to all.

Drilled in [Q11.08](#q11-08), [Q11.17](#q11-17) and [Q11.18](#q11-18), and in [Exercise 11.2](#ex11-2).

## 8. The Java Memory Model: visibility, reordering and happens-before
<!-- ledger: honeywell-optum-md-01-24 -->
### The problem it solves

A pricing service keeps its discount rules in memory. A loader thread rebuilds them every few minutes: it fills a fresh table, then sets a plain `boolean loaded = true` so that request threads know they can read it. Request threads check `loaded` and, when it is set, read the table. Every test passes, on every laptop, for months. Then the service moves to a larger machine with a different processor, and a handful of requests a day price orders with no discount at all: they saw `loaded == true` and an empty table. In the same release, a shutdown hook sets a plain `stopping` flag, and one background worker keeps running until the orchestrator kills the pod. Nobody can reproduce either bug under a debugger.

Neither bug is the atomicity problem of [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write): each read and each write is a single action that no other thread can interleave with. The problem is that one thread wrote and another thread read, and nothing in the program said that the read must come *after* the write in any sense the platform has to respect. Java's answer is a specification, the **Java Memory Model** (JMM, JLS chapter 17), which says exactly which writes a read is allowed to see. It does not describe caches or CPUs. It gives one rule set, *happens-before*, which every JVM on every processor must honor, and it promises that a program that follows the rules behaves as if its threads simply took turns. Interviewers use this section to separate people who have memorized "use `volatile`" from people who can explain *why* the loader above is broken and prove that a fix is correct.

### Mental model

Picture each thread as an employee working from a private notebook in a shared office. They copy figures from the office whiteboard into the notebook, work from the notebook, and copy results back to the whiteboard when it suits them, in whatever order is convenient. Two employees can work on the same figures for hours and never see each other's latest numbers. The office has exactly one kind of reliable communication: a **hand-off** that both people take part in. Employee A finishes writing, then *releases* something (puts the key back on the hook, drops a note in the mailbox, ends their shift); employee B later *acquires* that same thing (takes the key from the hook, opens the mailbox, sees A has gone home). Everything A wrote before the release is guaranteed to be in front of B after the acquire. Without such a hand-off, B may see any mix of old and new figures, in any order, or the old ones forever.

The notebook is a picture, not the mechanism: real reorderings come from the JIT compiler and from the processor as much as from caches, and the JMM deliberately says nothing about any of them. What the picture gets right is the rule: **visibility is not about time, it is about hand-offs.** A write that happened "a second ago" on the wall clock is not guaranteed to be seen; a write that is linked to the read by a chain of hand-offs is.

```mermaid
flowchart LR
    subgraph A["thread A (writer)"]
        A1["data = 42"] -->|program order| A2["ready = true"]
        A2 -->|program order| A3["unlock m"]
    end
    subgraph B["thread B (reader)"]
        B1["lock m"] -->|program order| B2["read ready: true"]
        B2 -->|program order| B3["read data: 42"]
    end
    A3 -->|"synchronizes-with (same monitor m)"| B1
```

What to notice: the only arrow between the threads is the unlock of `m` to the later lock of `m`, and it is enough, because happens-before is transitive: `data = 42` → `unlock m` → `lock m` → `read data`. Remove that one arrow (no lock, as in `RacyHandoff` below) and no chain connects the write of `data` to its read, so the read may see `0`.

### How it actually works

**Why programs get reordered.** The JLS opens its memory-model section with a two-thread example. Initially `A == B == 0`; thread 1 runs `r2 = A; B = 1;` and thread 2 runs `r1 = B; A = 2;`. The result `r2 == 2` and `r1 == 1` looks impossible, since each thread would have to read a value the other writes later. It is allowed: "compilers are allowed to reorder the instructions in either thread, when this does not affect the execution of that thread in isolation", and once thread 1's two statements are swapped the result is easy to produce. The JLS names the sources: "A Just-In-Time compiler in a Java Virtual Machine implementation may rearrange code, or the processor. In addition, the memory hierarchy of the architecture on which a Java Virtual Machine implementation is run may make it appear as if code is being reordered. In this chapter, we shall refer to anything that can reorder code as a compiler" [Doc: JLS 25 §17.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4). Its second example shows a compiler reusing a value it already read (forward substitution), so that from another thread's point of view `p.x` "has changed from 0 to 3 and then changed back". The model does not forbid these optimizations; it restricts which *results* a program may show: "An implementation is free to produce any code it likes, as long as all resulting executions of a program produce a result that can be predicted by the memory model" [Doc: JLS 25 §17.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4). A loop that re-reads a plain flag is the classic victim: the compiler may read it once and keep the value, so the loop never ends ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield) quotes the JLS's own `while (!this.done)` example [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3)).

**Store buffers, in one paragraph.** HotSpot's own source describes the hardware side for the most common server processors. A *total store order* (TSO) machine, the model x86 follows, can be seen "as an abstract machine where loads are executed immediately when encountered (hence loadload reordering not happening) but enqueues stores in a FIFO queue for asynchronous serialization (neither storestore or loadstore reordering happening). The only reordering happening is storeload due to the queue asynchronously serializing stores" [Src: HotSpot jdk-25-ga, orderAccess.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/orderAccess.hpp). That one reordering is enough to produce the JLS's next surprise: with `B = 1; r2 = A;` in one thread and `A = 2; r1 = B;` in the other, both reads can return 0, because each thread's store is still in its queue when it loads the other variable; the JLS lists that outcome as "allowed by happens-before consistency, but not sequential consistency" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Weaker processors reorder more, and compilers reorder on every processor. The JMM is written so that a programmer never has to know which.

**Layer 1: actions, program order, and the synchronization order.** The model is about *shared variables*: "All instance fields, static fields, and array elements are stored in heap memory"; local variables and parameters "are never shared between threads and are unaffected by the memory model", and two accesses to the same variable are *conflicting* "if at least one of the accesses is a write" [Doc: JLS 25 §17.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.1). Threads perform *inter-thread actions*: plain reads and writes, and *synchronization actions*: volatile reads and writes, locks and unlocks of monitors, the first and last action of a thread, and actions that start a thread or detect that it ended [Doc: JLS 25 §17.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.2). Each thread's actions have a *program order*, the order its own code says. All synchronization actions of an execution form one *synchronization order*, a total order consistent with each thread's program order [Doc: JLS 25 §17.4.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.3) [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4). Plain reads and writes are deliberately left out of that total order: that freedom is what lets compilers and processors optimize them.

**The edges between threads: *synchronizes-with*.** Synchronization actions create the only links between threads. The JLS lists them [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4):
- "An unlock action on monitor *m* synchronizes-with all subsequent lock actions on *m*" ("subsequent" in the synchronization order), the edge [§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy) relies on.
- "A write to a volatile variable *v* synchronizes-with all subsequent reads of *v* by any thread" ([§9](#9-volatile-visibility-and-ordering-without-atomicity)).
- "An action that starts a thread synchronizes-with the first action in the thread it starts."
- "The write of the default value (zero, false, or null) to each variable synchronizes-with the first action in every thread", which is why no thread can see a field from "before" its object existed: conceptually, "every object is created at the start of the program with its default initialized values".
- "The final action in a thread T1 synchronizes-with any action in another thread T2 that detects that T1 has terminated", by `T1.isAlive()` or `T1.join()` ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield)).
- An interrupt "synchronizes-with any point where any other thread (including T2) determines that T2 has been interrupted" ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)).

"The source of a synchronizes-with edge is called a *release*, and the destination is called an *acquire*" [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4): the two words the notebook picture used, and the vocabulary of `VarHandle` and of C++ that interviewers borrow.

**Layer 2: happens-before.** "If one action *happens-before* another, then the first is visible to and ordered before the second." The relation is built from three rules: actions of one thread in program order; every synchronizes-with edge; and transitivity ("if hb(x, y) and hb(y, z), then hb(x, z)"). There is one historical extra: "a happens-before edge from the end of a constructor of an object to the start of a finalizer" for that object, which matters only to finalization ([09 §7](09-jvm-garbage-collection.md#7-reference-types-cleaner-and-the-end-of-finalization) covers its removal path). The JLS then spells out the consequences every Java developer uses: an unlock happens-before every subsequent lock of that monitor; a `volatile` write happens-before every subsequent read of that field; "a call to `start()` on a thread happens-before any actions in the started thread"; "all actions in a thread happen-before any other thread successfully returns from a `join()` on that thread"; and "the default initialization of any object happens-before any other actions (other than default-writes) of a program" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). The `wait` methods behave through their lock and unlock actions ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)); `sleep` and `yield` have none ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield)).

**Happens-before is not "earlier in time".** The JLS is explicit: "the presence of a happens-before relationship between two actions does not necessarily imply that they have to take place in that order in an implementation. If the reordering produces results consistent with a legal execution, it is not illegal." And the other way round: "Writes in one thread that are in a data race with reads in another thread may, for example, appear to occur out of order to those reads" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). A write that ran a full second before a read on the wall clock, with no edge between them, gives no guarantee at all; a write and a read linked by an edge are ordered whatever the clock says. Happens-before is a promise about *what can be observed*, not a timeline.

**Which write may a read see?** A read *r* of variable *v* "is allowed to observe a write *w* to *v*" if *r* does not happen-before *w* and "there is no intervening write *w'* to *v*" with hb(*w*, *w'*) and hb(*w'*, *r*). "Informally, a read *r* is allowed to see the result of a write *w* if there is no happens-before ordering to prevent that read" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Two consequences decide most interview questions:
- If the only writes to *v* are the default write and *w*, and hb(*w*, *r*), then *r* must see *w*: the default write is hidden behind *w*, which is "intervening".
- If some write to *v* is not ordered with *r* either way (a data race), *r* may see it *or* the older value. That is the whole explanation of the stale read: not a cache that "has not refreshed yet", but a read that the rules allow to see an older write.

**How to prove that a read sees a write.** This is the method interviewers want to hear, and the one [Exercise 11.3](#ex11-3) asks for in writing:
1. Name the write *w* and the read *r*, and the threads they run in.
2. Find a chain from *w* to *r*: program order inside the writer up to a release (an unlock, a `volatile` write, `start`, the thread's end, a `java.util.concurrent` "release" such as `put` or `submit`), a synchronizes-with edge to the matching acquire in the reader (a lock of the *same* monitor, a read of the *same* `volatile`, the started thread's first action, `join`, `take`, `get`), then program order inside the reader up to *r*.
3. Check that every other write to the same variable is ordered before *w* or after *r*; if one is unordered, the program has a data race on that variable and *r* may see either value.

No chain, no guarantee, whatever the timing.

**Edges from `java.util.concurrent`.** The concurrency library adds edges of its own, stated in the package documentation: "Actions in a thread prior to placing an object into any concurrent collection happen-before actions subsequent to the access or removal of that element from the collection in another thread"; "Actions in a thread prior to the submission of a `Runnable` to an `Executor` happen-before its execution begins. Similarly for `Callable`s submitted to an `ExecutorService`"; "Actions taken by the asynchronous computation represented by a `Future` happen-before actions subsequent to the retrieval of the result via `Future.get()` in another thread"; releasing synchronizer methods (`Lock.unlock`, `Semaphore.release`, `CountDownLatch.countDown`) happen-before a successful acquiring method on the same object (`Lock.lock`, `Semaphore.acquire`, `Condition.await`, `CountDownLatch.await`); and similar rules for `Exchanger`, `CyclicBarrier` and `Phaser` [Doc: java.util.concurrent package summary, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility). That is why handing an object to a pool, or through a `BlockingQueue`, needs no `volatile` on its fields. The classes themselves are [12](12-concurrency-locks-atomics-collections.md)'s and [13 § 1](13-concurrency-executors-and-completablefuture.md#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)'s; the edges are this section's.

**Layer 3: the guarantee for correct programs.** With happens-before, the JLS defines the term [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write) introduced: "When a program contains two conflicting accesses (§17.4.1) that are not ordered by a happens-before relationship, it is said to contain a *data race*." A program is *correctly synchronized* "if and only if all sequentially consistent executions are free of data races", and then comes the sentence the whole model exists for: "If a program is correctly synchronized, then all executions of the program will appear to be sequentially consistent" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). *Sequential consistency* is the intuitive model: all actions in one total order consistent with each thread's program order, "each individual action is atomic and is immediately visible to every thread" [Doc: JLS 25 §17.4.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.3). The JLS calls the guarantee "extremely strong": "Programmers do not need to reason about reorderings to determine that their code contains data races". In practice: make every conflicting access ordered by happens-before, and you may reason as if the threads took turns. This is often called the *data-race-free* (DRF) guarantee. It is not a guarantee of correctness: "Sequential consistency and/or freedom from data races still allows errors arising from groups of operations that need to be perceived atomically and are not" [Doc: JLS 25 §17.4.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.3); [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)'s check-then-act is still wrong in a program without a single data race.

**What a racy program may do, and what it may not.** Once a program has a data race, its reads may see stale values and its writes may appear out of order to other threads, as above. The model still has floors:
- *No values out of thin air.* The JLS shows that happens-before consistency alone would let `r1 = x; if (r1 != 0) y = 1;` and `r2 = y; if (r2 != 0) x = 1;` justify each other's writes, a value with "no first cause"; the causality rules of §17.4.8 exist to forbid that [Doc: JLS 25 §17.4.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.8). Every value a racy read returns was written by some write to that variable (or is its default). The formal commit procedure behind this is not interview material.
- *No broken JVM invariants.* "The semantics of operations other than inter-thread actions, such as reads of array lengths …, executions of checked casts …, and invocations of virtual methods …, are not directly affected by data races. Therefore, a data race cannot cause incorrect behavior such as returning the wrong length for an array" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). A race corrupts your data, never the type system.
- *No word tearing.* "Every field and array element is considered distinct; updates to one field or element must not interact with reads or updates of any other field or element. In particular, two threads that update adjacent elements of a byte array separately must not interfere" [Doc: JLS 25 §17.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.6).
- *One exception to "a read sees some whole write": 64-bit primitives.* "A single write to a non-volatile `long` or `double` value is treated as two separate writes: one to each 32-bit half", so a racy reader may combine halves of two writes. "Writes and reads of volatile `long` and `double` values are always atomic", and "writes to and reads of references are always atomic, regardless of whether they are implemented as 32-bit or 64-bit values". Splitting is "implementation-specific", and the JLS asks programmers "to declare shared 64-bit values as volatile or synchronize their programs correctly" [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7) ([Q11.23](#q11-23)).

**Three questions, not one.** Every shared variable raises three separate questions, and a tool can answer one without the others:

| Mechanism | Atomicity of one read or write | Atomicity of a compound action (`x++`, check-then-act) | Visibility and ordering across threads |
|---|---|---|---|
| Plain field | yes, except non-`volatile` `long` and `double` [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7) | no | none without an edge from elsewhere [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) |
| `volatile` field | yes, `long` and `double` included [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7) | no ([§9](#9-volatile-visibility-and-ordering-without-atomicity)) | write → every later read of that field [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) |
| `synchronized` on one monitor | yes | yes, for code that takes the same monitor ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)) | unlock → every later lock of that monitor [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) |
| `Thread.start` / `join` | not applicable | not applicable | `start()` → the new thread; the thread's actions → return from `join()` [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) |
| `java.util.concurrent` hand-off | per class | per method (12) | release method → matching acquire method [Doc: java.util.concurrent, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility) |

`final` fields have their own rule for objects shared without any edge ([§10](#10-safe-publication-final-fields-and-double-checked-locking), JLS §17.5), and atomics and `VarHandle` give single-variable atomic updates ([12](12-concurrency-locks-atomics-collections.md)).

**Below `volatile`: `VarHandle` access modes and fences.** Since Java 9, `java.lang.invoke.VarHandle` gives finer control over one variable. Its Javadoc defines four strengths: "*Plain* read (`get`) and write (`set`) accesses are guaranteed to be bitwise atomic only for references and for primitive values of at most 32 bits, and impose no observable ordering constraints with respect to threads other than the executing thread. *Opaque* operations are bitwise atomic and coherently ordered with respect to accesses to the same variable. In addition to obeying Opaque properties, *Acquire* mode reads and their subsequent accesses are ordered after matching *Release* mode writes and their previous accesses. In addition to obeying Acquire and Release properties, all *Volatile* operations are totally ordered with respect to each other" [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). It also has static fences (`fullFence`, `acquireFence`, `releaseFence`, `loadLoadFence`, `storeStoreFence`), and it describes `getAcquire` and `setRelease` as having effects "compatible with `memory_order_acquire`" and "`memory_order_release`" in C and C++ terms [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). These modes are for library authors who have proved that a weaker ordering is enough; application code uses locks, `volatile` and the concurrent classes. [12 § 6](12-concurrency-locks-atomics-collections.md#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes) teaches the API.

### Code

The first example puts the JLS's reordering example into an object, twice: once with a data race and once with a lock. The approach: one interface, two implementations with the same two fields, so the only difference is the happens-before edge.

1. `Handoff` declares `publish(int)` for the writer and `poll()` for the reader. It refuses `0`, because `0` is the default value every thread may see and would hide the difference.
2. `RacyHandoff` writes `data` and then `ready` as plain fields. A reader that sees `ready == true` has no edge to the write of `data`.
3. `LockedHandoff` makes the same writes and reads while holding one private monitor. The writer's unlock synchronizes-with the reader's later lock, which gives the chain the diagram above shows.

```java
package dev.interview.concurrency.m11.s08;

import java.util.OptionalInt;

// One value handed from a writer thread to a reader thread (§8): the writer calls publish once, readers poll until
// a value is present. RacyHandoff and LockedHandoff implement it with the same two fields, without and with a
// happens-before edge between the writer and the reader.
public interface Handoff {

    // Publishes value. 0 is refused because it is the default value every thread may see (JLS §17.4.4), so a reader
    // that got 0 could not tell "the default" from "the value".
    void publish(int value);

    // The published value, or empty while this thread does not see the ready flag set.
    OptionalInt poll();

    static int requireNonDefault(int value) {
        if (value == 0) {
            throw new IllegalArgumentException("0 is the default value of an int field; publish a non-zero value");
        }
        return value;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s08/Handoff.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s08/Handoff.java)</sub>

```java
package dev.interview.concurrency.m11.s08;

import java.util.OptionalInt;

// BROKEN on purpose (§8): two plain fields written by one thread and read by another, with no happens-before edge
// between the write and the read. That is a data race (JLS §17.4.5). A reader that sees ready == true may still see
// data == 0, because nothing orders the two writes as another thread sees them; and a reader that keeps polling may
// never see ready change at all (JLS §17.3). LockedHandoff is the fix; §9 shows the volatile fix.
public final class RacyHandoff implements Handoff {

    private int data; // plain: no lock, no volatile
    private boolean ready; // plain: no lock, no volatile

    @Override
    public void publish(int value) {
        int checked = Handoff.requireNonDefault(value);
        data = checked;
        ready = true;
    }

    @Override
    public OptionalInt poll() {
        return ready ? OptionalInt.of(data) : OptionalInt.empty();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s08/RacyHandoff.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s08/RacyHandoff.java)</sub>

What may `RacyHandoff.poll()` return to a reader thread while another thread calls `publish(42)`? The writes of `data` and `ready` are each in a data race with the reads, so each read may see the default write or the writer's write [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5): empty (`ready` seen as `false`), `0` (`ready` seen as `true`, `data` still the default) or `42`. Nothing else: no value comes out of thin air [Doc: JLS 25 §17.4.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.8), and an `int` is never torn [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7). A reader that polls in a loop may also see empty forever [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3). The lab asserts exactly that permitted set, with a reader that gives up after 200 ms: in every repetition the result was one of the three, and the test does not claim that `0` ever shows up [Lab: HandoffTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s08/HandoffTest.java). A test that asserted the bad outcome would be flaky by design: the JMM permits it, no JVM is obliged to produce it, so a test can assert only what every permitted outcome shares.

```java
package dev.interview.concurrency.m11.s08;

import java.util.OptionalInt;

// The fix for RacyHandoff (§8): the same two plain fields, now written and read only while holding one private
// monitor. The writer's unlock happens-before every later lock of the same monitor (JLS §17.4.5), so a reader whose
// lock comes after that unlock sees ready == true and, through program order and transitivity, data as well.
public final class LockedHandoff implements Handoff {

    private final Object lock = new Object();
    private int data; // guarded by lock
    private boolean ready; // guarded by lock

    @Override
    public void publish(int value) {
        int checked = Handoff.requireNonDefault(value);
        synchronized (lock) {
            data = checked;
            ready = true;
        } // unlock: the release end of the edge
    }

    @Override
    public OptionalInt poll() {
        synchronized (lock) { // lock: the acquire end of the edge
            return ready ? OptionalInt.of(data) : OptionalInt.empty();
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s08/LockedHandoff.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s08/LockedHandoff.java)</sub>

The proof, in the three steps above: the write `data = 42` comes before the unlock in the writer's program order; the unlock synchronizes-with every later lock of `lock`; in the reader, the lock comes before the reads in program order; the only other write to `data` is the default write, which happens-before everything. So a reader whose lock follows the writer's unlock sees `ready == true` and must see `data == 42`; a reader whose lock comes first sees `ready == false` and returns empty. `0` is impossible. In the lab, a writer and a reader released together by a barrier ran 50 times; the reader polled until it saw a value, and the value was `42` every time [Lab: HandoffTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s08/HandoffTest.java). The repetitions show the invariant holding on one machine; the guarantee comes from the JLS, not from the count.

The second example uses the edges that need no lock and no `volatile` at all. The approach: move plain arrays between threads using only `start`, `join`, and an executor, so each assertion depends on one named edge.

1. `sumOnNewThread` receives an array the caller filled, starts a thread that sums it into a one-element array, and joins it. The `start` edge makes the input visible to the new thread; the `join` edge makes the result visible to the caller.
2. `filledOnNewThread` lets the new thread allocate and fill the array; the caller reads even the reference only after `join` returns.
3. `doubledOnPool` submits a task that reads the caller's input and writes an output array, then waits on `Future.get()`. The task returns nothing: the output reaches the caller only through the `submit` and `get` edges of the `java.util.concurrent` documentation.

```java
package dev.interview.concurrency.m11.s08;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

// Plain arrays moved between threads by the happens-before edges of Thread.start, Thread.join, and an executor's
// submit and Future.get (§8). No field or array here is volatile and no code locks: each read sees the write it
// needs only because a JLS rule (§17.4.5) or a java.util.concurrent guarantee orders the write before it.
public final class Edges {

    private Edges() {}

    // start edge: the caller wrote input before start(), so the new thread sees every element.
    // join edge: the new thread wrote result[0] before it ended, so the caller sees it once join() returns.
    public static long sumOnNewThread(int[] input) throws InterruptedException {
        long[] result = new long[1];
        Thread worker = Thread.ofPlatform().name("m11-s08-sum").start(() -> result[0] = sum(input));
        worker.join();
        return result[0];
    }

    // join edge alone: the array is created and filled by the new thread; the caller reads even the reference to it
    // only after join() returns.
    public static int[] filledOnNewThread(int length) throws InterruptedException {
        int[][] holder = new int[1][];
        Thread worker = Thread.ofPlatform().name("m11-s08-fill").start(() -> holder[0] = countingUpTo(length));
        worker.join();
        return holder[0];
    }

    // submit edge: input was written before submit(), so the task sees it. Future.get edge: everything the task did
    // happens-before get() returns, so the caller sees output although the task returns nothing.
    public static int[] doubledOnPool(ExecutorService pool, int[] input)
            throws InterruptedException, ExecutionException {
        int[] output = new int[input.length];
        Future<?> done = pool.submit(() -> {
            for (int i = 0; i < input.length; i++) {
                output[i] = input[i] * 2;
            }
        });
        done.get();
        return output;
    }

    private static long sum(int[] values) {
        long total = 0;
        for (int value : values) {
            total += value;
        }
        return total;
    }

    private static int[] countingUpTo(int length) {
        int[] values = new int[length];
        for (int i = 0; i < length; i++) {
            values[i] = i + 1;
        }
        return values;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s08/Edges.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s08/Edges.java)</sub>

In the lab, the started thread summed 100,000 elements written before `start()` and the caller read the exact expected total after `join()`; an array allocated and filled by another thread was complete when read after `join()`; and an output array written by a pool task was complete after `Future.get()`, in 20 of 20 repetitions each [Lab: EdgesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s08/EdgesTest.java). Notice that even the tests need an edge to *see* a result: `HandoffTest` brings the reader's answer back through `join`. There is no way to observe another thread's work without one, which is the clearest argument that the edges are not optional.

### Failure modes and operations

- **Bugs that appear on another processor.** HotSpot's own runtime code implements the four classic barrier kinds differently per platform: on Linux x86, `loadload`, `storestore` and `loadstore` are only compiler barriers and `storeload` is a real fence [Src: HotSpot jdk-25-ga, orderAccess_linux_x86.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os_cpu/linux_x86/orderAccess_linux_x86.hpp), while on Linux AArch64 they are acquire, release and full memory fences [Src: HotSpot jdk-25-ga, orderAccess_linux_aarch64.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os_cpu/linux_aarch64/orderAccess_linux_aarch64.hpp). The difference is the hardware: x86 already keeps those orders (the TSO description above), AArch64 does not. So a data race that never misbehaved on x86 servers can start to after a move to ARM instances. The program was wrong on both; only the odds changed. A migration between CPU architectures deserves a review of hand-rolled synchronization, not only a performance test.
- **Bugs that appear after warm-up, or after an unrelated change.** The JIT compiles hot code differently from the interpreter ([10 §2](10-jvm-performance-and-troubleshooting.md#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)): a plain flag read can be hoisted out of a loop once the loop is compiled, as the JLS's own example allows [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3). The same bug can appear or vanish when inlining decisions change because someone edited a neighbouring method, or after a JDK upgrade.
- **Tests that pass by luck, and "it works in the debugger".** A test cannot show the absence of a data race: an execution that happened to see the right values says nothing about the executions the JMM also allows. A debugger, a breakpoint, a `println` or a log line changes timing and usually adds synchronization of its own, so the symptom disappears exactly when someone looks. Prove the edges by reading the code (the three steps above); use a stress harness such as OpenJDK's jcstress, "an experimental harness and a suite of tests to aid the research in the correctness of concurrency support in the JVM, class libraries, and hardware" [Doc: OpenJDK jcstress](https://openjdk.org/projects/code-tools/jcstress/), when you write the low-level code itself (this guide's labs do not: they assert only what every permitted outcome shares).
- **Under load.** More cores and more threads touching the same data make racy interleavings more frequent, so a race that cost one wrong price a month in staging costs dozens a day at peak. The opposite trap: "fixing" the race with a lock around everything moves the problem to contention ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)), so choose the narrowest edge that proves the read: an immutable snapshot published once ([§9](#9-volatile-visibility-and-ordering-without-atomicity), [§10](#10-safe-publication-final-fields-and-double-checked-locking)), a concurrent collection, or a hand-off through a queue.
- **What to observe.** A data race leaves no exception, no log line and no metric of its own. The evidence is indirect: impossible states in business data (a total that does not equal the sum of its lines, a price of zero), a thread dump showing a worker `RUNNABLE` in a loop it should have left ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), and failures that correlate with a deploy to new hardware or a JDK upgrade rather than with traffic content. Nothing in the JVM's configuration repairs a racy program; the fix is an edge in the code.

> [!NOTE]
> **Framework vs language.** JLS vs HotSpot: *the JLS* (chapter 17) defines which values a read may return: actions, synchronizes-with, happens-before, and the guarantee that correctly synchronized programs appear sequentially consistent [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). It never mentions caches, fences or CPUs: "anything that can reorder code" is "a compiler" [Doc: JLS 25 §17.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4). *The `java.util.concurrent` documentation* adds library edges on top [Doc: java.util.concurrent, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility). *HotSpot* decides how to deliver the guarantees on each processor, with compiler restrictions and barrier instructions chosen per platform; its runtime's barrier interface "is based on the JSR-133 Cookbook for Compiler Writers" [Src: HotSpot jdk-25-ga, orderAccess.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/orderAccess.hpp). Reason from the JLS, never from "x86 is strongly ordered": the JIT reorders on x86 too, and the same bytecode runs on ARM.

> [!NOTE]
> **Version notes.** Java 1.4 and earlier: the original chapter 17 "has been found to be hard to understand and has subtle, often unintended, implications"; it did not discuss "the interaction between synchronization and final fields", and under it "immutable objects (such as String instances) might be observed to change" [Doc: JSR 133](https://jcp.org/en/jsr/detail?id=133). Java 5: JSR 133, the "Java Memory Model and Thread Specification Revision" (final release 30 September 2004), was planned for delivery with the J2SE "Tiger" release [Doc: JSR 133](https://jcp.org/en/jsr/detail?id=133), which is J2SE 5.0 [Doc: JSR 176](https://jcp.org/en/jsr/detail?id=176). Its proposed areas of revision were volatile variables, final variables and immutable objects, and of double-checked locking and similar idioms it says "almost all such idioms are invalid under the existing semantics, and are expected to remain invalid under the proposed semantics" [Doc: JSR 133](https://jcp.org/en/jsr/detail?id=133), which means the plain forms; under the revised model, double-checked locking on a `volatile` field is correct ([§9](#9-volatile-visibility-and-ordering-without-atomicity), [§10](#10-safe-publication-final-fields-and-double-checked-locking) give the details). Java 9: `VarHandle` added the plain, opaque, acquire/release and volatile access modes and the fence methods [Final since Java 9, JEP 193] [Doc: JEP 193](https://openjdk.org/jeps/193) [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java).

### Best practices and anti-patterns

- **For every field that more than one thread touches, name the happens-before edge that orders each write before each read**, because without one the read may see any write the JLS allows, including stale values, and no amount of testing proves otherwise [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5).
- **Aim for correctly synchronized code and then reason as if threads took turns**, because the JLS guarantees sequential consistency only to programs without data races; one racy field removes that guarantee for the reasoning about it.
- **Prefer edges you get for free from the library: hand data to a thread before `start`, read results after `join` or `Future.get`, pass objects through a `BlockingQueue` or a concurrent map**, because these edges are documented and need no hand-written `volatile` or lock [Doc: java.util.concurrent, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility).
- **Make the reader take the same lock as the writer, or read the same `volatile` the writer wrote**, because an edge exists only between a release and an acquire of the *same* monitor or variable; a lock on a different object orders nothing.
- **Keep data that crosses threads immutable where you can**, because an object that is never written after it is safely published needs no further edges ([§10](#10-safe-publication-final-fields-and-double-checked-locking), [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)).
- **Declare shared `long` and `double` fields `volatile` or guard them with a lock**, because the JLS allows a plain 64-bit write to be split into two 32-bit halves [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7).
- **Do not "fix" a visibility bug with `Thread.sleep`, a `println` or a retry**, because none of them creates an edge (`sleep` and `yield` "have no synchronization semantics" [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3)); they only change the odds until the next hardware or JIT change.
- **Leave `VarHandle` access modes weaker than volatile, and explicit fences, to library code with a written proof**, because the cost saved is small next to the cost of a wrong ordering argument; [12 § 6](12-concurrency-locks-atomics-collections.md#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes) shows where they belong.
- **Security:** never let security-relevant state (a validated path, a permission set, a token's claims) reach another thread through a data race, because a racy reader may see stale or partial state; JSR 133 was motivated in part by the old model letting an immutable `String` "first appear to have the value '/tmp', and on later observation appear to have the value '/usr'", which its proposal says "has clear and serious implications for security" [Doc: JSR 133](https://jcp.org/en/jsr/detail?id=133). Publish such objects through an edge, and make them immutable with `final` fields ([§10](#10-safe-publication-final-fields-and-double-checked-locking)).

### Misconceptions and traps

- **"Visibility problems are about CPU caches, so on x86 they cannot happen."** Correction: the JLS counts the JIT compiler, the processor and the memory hierarchy as sources of reordering, and calls them all "a compiler" [Doc: JLS 25 §17.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4); a JIT may read a plain flag once and never again on any processor [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3), and even x86 reorders a store with a later load through its store queue [Src: HotSpot jdk-25-ga, orderAccess.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/orderAccess.hpp). Why it exists: caches are the most familiar hardware picture, x86 caches are coherent, and most developers have only seen visibility bugs explained with a cache diagram.
- **"`synchronized` only gives mutual exclusion."** Correction: an unlock also happens-before every later lock of the same monitor, so the lock publishes everything written before the unlock [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) [Lab: HandoffTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s08/HandoffTest.java). Why it exists: the keyword is introduced with counters and critical sections, where exclusion is the visible effect, and the visibility half is taught later if at all.
- **"An empty `synchronized (new Object()) {}` block works as a memory barrier."** Correction: the JLS orders an unlock only before later locks of the *same* monitor ("An unlock action on monitor m synchronizes-with all subsequent lock actions on m") [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4), and no other thread can ever lock a fresh object, so the block creates no edge; the JSR-133 FAQ calls it "actually a no-op": "your compiler can remove it entirely, because the compiler knows that no other thread will synchronize on the same monitor" [Doc: JSR-133 FAQ, Manson and Goetz, 2004](https://www.cs.umd.edu/~pugh/java/memoryModel/jsr-133-faq.html). Why it exists: the old picture of a lock as "flush the cache on exit, reload on entry" makes any lock look like a fence.
- **"Happens-before means happens earlier in time."** Correction: "the presence of a happens-before relationship between two actions does not necessarily imply that they have to take place in that order in an implementation", and two actions with no such relationship may appear in any order to a third thread, however far apart they were on the clock [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Why it exists: the name. "Happens-before" describes what may be observed, and the everyday meaning of the words describes time.
- **"A data race only matters for `long` and `double`."** Correction: torn 64-bit values are one effect of a data race [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7); stale reads, writes seen out of order, and loops that never see a flag change affect every type, `boolean` and references included [Doc: JLS 25 §17.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4) [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3). Why it exists: "reads and writes of `int` are atomic" is true, and atomicity of one access is mistaken for visibility and ordering.
- **"If a write happened long enough ago, every thread sees it eventually."** Correction: the JMM has no notion of "eventually" for plain fields: a read may see any write it is allowed to observe, and with a data race that includes the old value, indefinitely; the JLS's own polling example "would never terminate" [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3). Why it exists: on most hardware stores do drain to memory quickly, so short experiments look like eventual visibility; the compiler's hoisted read is what makes the long-running version hang.
- **"A program without data races is correct."** Correction: the JLS says freedom from data races "still allows errors arising from groups of operations that need to be perceived atomically and are not" [Doc: JLS 25 §17.4.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.3); a check-then-act on a `ConcurrentHashMap` has no data race and still oversells ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)). Why it exists: "data race" and "race condition" are used as synonyms, so fixing one is assumed to fix the other ([Q11.13](#q11-13)).

Drilled in [Q11.13](#q11-13), [Q11.19](#q11-19), [Q11.20](#q11-20), [Q11.21](#q11-21) and [Q11.23](#q11-23), and in [Exercise 11.3](#ex11-3) and [Exercise 11.4](#ex11-4).

## 9. `volatile`: visibility and ordering without atomicity
<!-- ledger: honeywell-optum-md-01-24 -->
### The problem it solves

The pricing service from [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before) has two more bugs, both written by people who knew the word `volatile` but not what it promises. The first team replaced the `loaded` flag with a plain field `rules` that a reload job overwrites with a freshly built rules object every five minutes. Request threads read `rules` and price with whatever they find. After a deploy, some pods keep pricing with the rules from their first minute for the rest of the day, while others pick up every reload. Restarting a pod "fixes" it until the next deploy. The second team read that `volatile` makes a field "thread-safe", so they put it on the request counter that feeds the rate limiter: `private volatile int requests;` and `requests++` on every call. Under peak load the limiter lets more traffic through than its limit, and the dashboard's request count is lower than the load balancer's.

The first bug is a missing guarantee of *visibility*: nothing obliges a request thread to ever read the new reference. The second is a missing guarantee of *atomicity*: [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)'s lost update, which `volatile` does not prevent. `volatile` fixes the first and not the second. It is the cheapest tool in the JDK for publishing a value from one thread to others, and the one most often used for a job it cannot do. Interviewers ask about it to hear both halves: what it guarantees (visibility and ordering, through one happens-before rule), and what it does not (atomicity of anything bigger than one read or one write).

### Mental model

In [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)'s office, every employee works from a private notebook and a hand-off is the only reliable way to pass figures. A `volatile` field is a hand-off built into one figure: it lives on a **public noticeboard** instead of in anyone's notebook. Everyone who looks at the board sees the latest note posted, and the notes on it change in one order that everybody agrees on. Posting has a rule: before you pin a note, you finish and file everything on your desk, so whoever reads your note and then opens the files finds your work in them. That is the *release* and *acquire* pair of [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before), with the noticeboard as the shared object.

The board does not do one thing: it does not stop two people from reading "41 requests", each walking back to their desk, adding one, and each pinning "42". Both notes were posted correctly and seen by everyone, and one request is lost. A `volatile` field makes each single read and each single write visible and ordered; it gives no one exclusive use of the field between a read and a write.

```mermaid
sequenceDiagram
    participant A as request thread A
    participant F as volatile int requests
    participant B as request thread B
    A->>F: volatile read: 41
    B->>F: volatile read: 41
    A->>F: volatile write: 42
    B->>F: volatile write: 42
    Note over F: two increments, one effect: the count ends at 42, not 43
```

What to notice: every arrow is a single volatile access, and each one sees the latest write before it, exactly as the JMM promises. The update is still lost, because the read and the write of each increment are two separate actions and the other thread's write lands between them. Making the update atomic needs a lock ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)) or an atomic read-modify-write ([12 § 5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)).

### How it actually works

**The declaration and its one rule.** The JLS introduces `volatile` fields as "a second mechanism … that is more convenient than locking for some purposes": "A field may be declared `volatile`, in which case the Java Memory Model ensures that all threads see a consistent value for the variable (§17.4)", and "It is a compile-time error if a `final` variable is also declared `volatile`" [Doc: JLS 25 §8.3.1.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.3.1.4); in the lab, javac rejects `private final volatile boolean enabled` with "illegal combination of modifiers: final and volatile" [Lab: VolatileCounterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s09/VolatileCounterTest.java). A `final` field never changes after construction and has its own visibility rule ([§10](#10-safe-publication-final-fields-and-double-checked-locking)), so the two modifiers would contradict each other. `volatile` is a field modifier, and fields are what threads share: local variables and parameters "are never shared between threads and are unaffected by the memory model" [Doc: JLS 25 §17.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.1). Everything `volatile` does comes from chapter 17. Reads and writes of a `volatile` variable are *synchronization actions* [Doc: JLS 25 §17.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.2), so they take part in the single total *synchronization order*, and "A write to a volatile variable *v* … synchronizes-with all subsequent reads of *v* by any thread (where 'subsequent' is defined according to the synchronization order)" [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4). From that rule follow the three guarantees below.

**Guarantee 1: each read sees the latest write.** A legal execution must obey *synchronization-order consistency*: for every volatile read *r*, the write it sees is not ordered after *r*, and no other write to the same variable comes between them in the synchronization order [Doc: JLS 25 §17.4.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.7). So a volatile read returns the last write to that field before it in the one order all threads agree on. A compiler may therefore not read the field once and reuse the value for the rest of a loop, which is exactly what it may do with a plain field ("the compiler is free to read the field `this.done` just once" [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3)): every volatile read is its own synchronization action. Once the stop request is ordered before one of the worker's reads, that read and every later one return `true`. This is the guarantee the stop flag and the reload reference need.

**Guarantee 2: a volatile write publishes everything written before it.** Because the synchronizes-with edge is also a happens-before edge, "A write to a volatile field (§8.3.1.4) happens-before every subsequent read of that field" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5), and by program order and transitivity every write the writer made *before* the volatile write happens-before everything the reader does *after* the volatile read that sees it. One volatile flag can therefore publish any number of plain fields: `VolatileHandoff` below is §8's racy handoff with only the `ready` flag made `volatile`. The guarantee runs in one direction only. Plain writes placed *after* the volatile write in the writer, and plain reads placed *before* the volatile read in the reader, are outside the chain; swapping two lines (`ready = true; data = value;`) brings the data race back. The JLS's own example shows how far ordering goes and where it stops: with `static volatile int i = 0, j = 0;`, one thread calling `one() { i++; j++; }` and another printing `i` and then `j`, "the shared value for `j` is never greater than that for `i`", because the accesses "occur exactly as many times, and in exactly the same order, as they appear to occur during execution of the program text by each thread"; yet the printer "might observe a value for `j` that is much greater than the value observed for `i`", because `one` may run many times between its two reads [Doc: JLS 25 §8.3.1.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.3.1.4). Each access is ordered; two of them together are not a snapshot.

**Guarantee 3: 64-bit values are written whole.** A plain `long` or `double` write may be split into two 32-bit halves; "Writes and reads of volatile `long` and `double` values are always atomic" [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7) ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before), [Q11.23](#q11-23)).

**What `volatile` does not do.** Each item below is a question interviewers ask in disguise:
- *No atomicity of compound actions.* `count++` on a `volatile int` compiles to the same `getfield`, `iconst_1`, `iadd`, `putfield` as on a plain one; the only difference in the class file is the field's `ACC_VOLATILE` flag [Lab: VolatileCounterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s09/VolatileCounterTest.java). The read and the write are two synchronization actions, and another thread's write can fall between them in the synchronization order, as in the diagram above. The same holds for check-then-act on a volatile (`if (!started) { started = true; start(); }`). The JLS says it in general: freedom from data races "still allows errors arising from groups of operations that need to be perceived atomically and are not" [Doc: JLS 25 §17.4.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.3).
- *No mutual exclusion.* Nothing about a `volatile` field makes another thread wait. Code that must run alone needs a lock ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)).
- *Nothing about the object behind a `volatile` reference after it is published.* The edge covers the writes made before the reference was written. A later `map.put` on the published object, by any thread, is a plain write in a data race with every reader, and a `HashMap` changed while others read it can be seen half-updated. That is why the reload example publishes a new immutable object for every change instead of editing the current one.
- *Nothing about array elements.* `volatile int[] slots` makes the reference `volatile`; `slots[3] = 1` is a plain write. The `java.util.concurrent.atomic` package says its `AtomicIntegerArray`, `AtomicLongArray` and `AtomicReferenceArray` classes "are also notable in providing volatile access semantics for their array elements" [Doc: java.util.concurrent.atomic package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/package-summary.html); they, `VarHandle` array views and the atomics for single fields are [12](12-concurrency-locks-atomics-collections.md)'s.

**What it costs, in HotSpot.** The JMM states only the guarantee; each JVM chooses the instructions. In HotSpot's x86 template interpreter, a store to a `volatile` field is followed by a `StoreLoad | StoreStore` barrier, while the matching barrier after a `volatile` load is commented out as "not needed currently" [Src: HotSpot jdk-25-ga, templateTable_x86.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/templateTable_x86.cpp); the x86 assembler implements `StoreLoad` with a locked `add` to a stack slot, because "All usable chips support 'locked' instructions which suffice as barriers" [Src: HotSpot jdk-25-ga, assembler_x86.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/assembler_x86.cpp). That matches [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)'s store-buffer picture: x86 reorders only a store with a later load, so only the write side needs a fence. Qualitatively, then: on x86 a volatile read costs mostly the optimizations the compilers may no longer apply to it (no reuse of the value, no moving accesses across it), a volatile write costs a fence, and processors that reorder more need barriers on both sides, as HotSpot's AArch64 acquire and release barriers show [Src: HotSpot jdk-25-ga, orderAccess_linux_aarch64.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os_cpu/linux_aarch64/orderAccess_linux_aarch64.hpp). No lock is taken and no thread ever waits on a `volatile` field. Whether that cost matters is a question for a profiler ([10](10-jvm-performance-and-troubleshooting.md)), not for intuition.

**Where `volatile` is the right tool.** Each case has a single writer at a time, or writes that do not depend on the current value:
- a status or stop flag that one thread sets and others read (with interruption as the usual alternative for stopping a thread, [§4](#4-interruption-cooperative-cancellation-and-interruptedexception));
- a reference to an immutable snapshot that a single writer replaces whole (copy-on-write), as in `RulesRegistry` below;
- the field of double-checked locking, where the lock handles the writers and the `volatile` handles the readers that skip the lock ([§10](#10-safe-publication-final-fields-and-double-checked-locking), [Q11.25](#q11-25));
- a read-mostly value, such as a configuration number or a "last heartbeat" timestamp, written by one thread.

It is the wrong tool for counters, sums, "set if not yet set" and any other read-modify-write: those need a lock or an atomic class ([12 § 5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)), and `LongAdder` exists for counters that many threads update, being "usually preferable to `AtomicLong` when multiple threads update a common sum that is used for purposes such as collecting statistics" [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java).

### Code

The first example is the stop flag, the case `volatile` was made for. The approach: one field written by a requesting thread and read on every iteration of a worker's loop, with nothing else shared while the worker runs.

1. `SpinningWorker.run` loops while `stopRequested` is `false`, counting rounds in a plain field that only the worker writes.
2. `requestStop` is called from another thread and performs one volatile write.
3. Other threads read `rounds()` only after `join()`, whose edge ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)) makes the plain count visible.

```java
package dev.interview.concurrency.m11.s09;

// A background worker that spins until another thread asks it to stop (§9). The stop flag is volatile: the
// requester's write happens-before every later read of the flag (JLS §17.4.5), and a compiler may not read a volatile
// field once and reuse the value, so the loop sees the request. Without volatile the loop is allowed to run forever
// (JLS §17.3).
public final class SpinningWorker implements Runnable {

    private volatile boolean stopRequested;
    private long rounds; // written only by the worker thread; other threads read it only after join()

    @Override
    public void run() {
        while (!stopRequested) {
            rounds++;
        }
    }

    // Called by any other thread. One volatile write, no lock: a single writer and a flag nobody reads-and-modifies.
    public void requestStop() {
        stopRequested = true;
    }

    public long rounds() {
        return rounds;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s09/SpinningWorker.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s09/SpinningWorker.java)</sub>

In the lab, the worker was left to spin on its own for 100 ms and was still running at that point (it has no other way to stop), and ended within 5 s of `requestStop()` in 20 of 20 repetitions [Lab: StopFlagTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s09/StopFlagTest.java). The lab has no plain-flag version, because a test of it could hang and could never assert anything the JMM requires: with a plain field the loop "would never terminate" is an allowed outcome [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3), and so is stopping. As an observation, not a guarantee: in three manual runs on 2026-12-18 (JDK 25.0.5.1, a 4-CPU Linux container) of a throwaway program with the same loop over a plain `static boolean`, a 1 s head start and a 3 s `join` bound, the worker was still `RUNNABLE` after the bound in 3 of 3 runs; with the JIT compiler disabled (`-Xint`) it stopped in 3 of 3, and with the field `volatile` it stopped in 3 of 3. The bug lives in the compiled code, which is why it shows up after warm-up and vanishes under a debugger.

The second example is the counter from the problem. The approach: take [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)'s `RacyCounter`, add `volatile`, and look at both the bytecode and the result.

1. Declare `count` as `volatile int` and keep `increment()` as `count++`.
2. Let two threads, released by one latch, call `increment()` 10,000 times each.
3. Assert only the permitted range, and read the class file with `javap`.

```java
package dev.interview.concurrency.m11.s09;

// BROKEN on purpose (§9): the §5 hit counter with its field declared volatile. Every read and write of count is
// now ordered and visible, but count++ is still a read, an add and a write, and nothing stops two threads from
// interleaving them, so increments are still lost. volatile gives visibility and ordering, not atomicity.
public final class VolatileCounter {

    private volatile int count;

    public void increment() {
        count++; // a volatile read, an add, a volatile write: another thread can write between the read and the write
    }

    public int get() {
        return count;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s09/VolatileCounter.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s09/VolatileCounter.java)</sub>

What may it end at? Every write stores one more than a value some volatile read returned, and the reads return 0 or a value written by an earlier increment, so the total is at least 1 and at most 20,000; nothing in the JMM makes it exactly 20,000. In the lab, the test asserts that range over 20 repetitions, and `javap -v` shows the field as `private volatile int count;` with `flags: (0x0042) ACC_PRIVATE, ACC_VOLATILE` and the same four-instruction increment as the plain counter [Lab: VolatileCounterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s09/VolatileCounterTest.java). As an observation, not a guarantee: in three manual runs of the same scenario on 2026-12-18 (JDK 25.0.5.1, 4 CPUs, 20 rounds each), 18, 15 and 0 of the 20 rounds ended below 20,000, the lowest total being 13,724; one run with `-Xint` lost updates in 20 of 20 rounds (lowest 11,768). The third run is the dangerous one: a test that happened to run like it would have "proved" the counter correct.

The third example closes [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)'s handoff. The approach: keep `data` plain and make only `ready` volatile, so the volatile write is the release and the volatile read is the acquire.

1. `publish` writes `data`, then `ready`; the order of those two lines is the whole point.
2. `poll` reads `ready` first and reads `data` only after seeing `true`.

```java
package dev.interview.concurrency.m11.s09;

import dev.interview.concurrency.m11.s08.Handoff;
import java.util.OptionalInt;

// The volatile fix for §8's RacyHandoff (§9): data stays a plain field and only the ready flag is volatile. The
// writer writes data, then the flag (a release); a reader that reads the flag as true (an acquire) sees data too,
// because the volatile write happens-before that read and program order links each side (JLS §17.4.5).
public final class VolatileHandoff implements Handoff {

    private int data; // plain: published by the volatile write that follows it
    private volatile boolean ready;

    @Override
    public void publish(int value) {
        data = Handoff.requireNonDefault(value);
        ready = true; // volatile write: everything this thread wrote before it travels with it
    }

    @Override
    public OptionalInt poll() {
        if (!ready) { // volatile read: the acquire end of the edge; it must come before the read of data
            return OptionalInt.empty();
        }
        return OptionalInt.of(data);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s09/VolatileHandoff.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s09/VolatileHandoff.java)</sub>

The proof, with [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)'s three steps: `data = 42` comes before `ready = true` in the writer's program order; the volatile write synchronizes-with every later read of `ready` [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4); in the reader, the read of `ready` comes before the read of `data`; the only other write to `data` is the default write. A reader that sees `ready == true` must therefore see `42`, and `0` is impossible. In the lab, a writer and a reader released by one barrier ran 50 times, and the reader that saw the flag saw `42` every time [Lab: VolatileHandoffTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s09/VolatileHandoffTest.java). Compared with §8's `LockedHandoff`, readers here take no lock and never wait for one another; the price is that only one writer may publish, once.

The fourth example fixes the reload bug: copy-on-write publication of an immutable snapshot. The approach: never change the published object; build a complete new one and swap one volatile reference.

1. `PriceRules` is a record whose map is copied with `Map.copyOf` in the compact constructor, so nobody can change a snapshot after it is built.
2. `RulesRegistry.replace` is called by the single reload job and writes the volatile field once.
3. A request thread calls `current()` once per request and keeps the returned snapshot, so one request never mixes two reloads.

```java
package dev.interview.concurrency.m11.s09;

import java.util.Map;

// One complete, immutable set of discount rules (§9): the result of one reload. A reload builds a new PriceRules
// and swaps it in; nobody ever changes one after it is built, so a reader holding one can use it without a lock.
public record PriceRules(long version, Map<String, Integer> discountPercentByCategory) {

    public PriceRules {
        discountPercentByCategory = Map.copyOf(discountPercentByCategory);
    }

    public int discountPercent(String category) {
        return discountPercentByCategory.getOrDefault(category, 0);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s09/PriceRules.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s09/PriceRules.java)</sub>

```java
package dev.interview.concurrency.m11.s09;

import java.util.Objects;

// Copy-on-write publication of an immutable snapshot through one volatile reference (§9). The single reload thread
// builds a complete PriceRules and assigns it; request threads read the reference once and use that snapshot for the
// whole request. The volatile write happens-before every later read of the field (JLS §17.4.5), so a reader sees
// each new snapshot, and the versions it sees never go backwards.
public final class RulesRegistry {

    private volatile PriceRules current;

    public RulesRegistry(PriceRules initial) {
        current = Objects.requireNonNull(initial);
    }

    // Read once per request and keep the result: two calls may return two different snapshots.
    public PriceRules current() {
        return current;
    }

    // Called by one reload thread only. Two writers that each read current, derive a new snapshot and write it back
    // would be a read-modify-write and could lose a reload; that case needs AtomicReference (module 12).
    public void replace(PriceRules next) {
        current = Objects.requireNonNull(next);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s09/RulesRegistry.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s09/RulesRegistry.java)</sub>

Two mechanisms protect a reader here, and it is worth naming each. The record's fields are `final`, so a thread that obtains a reference to a fully constructed `PriceRules` sees its fields as the constructor set them even without an edge ([§10](#10-safe-publication-final-fields-and-double-checked-locking) teaches that rule). The `volatile` reference supplies what `final` cannot: that readers see each *new* snapshot at all, in the order the reload job wrote them (guarantee 1), and that anything the reload job built before the swap, `final` or not, is visible with it (guarantee 2). In the lab, one reload thread swapped in 500 snapshots while three request threads read the registry in a loop; every snapshot a reader got had all five categories at one reload's percentage, the versions each reader saw never went backwards, and every reader saw the 500th reload, in 20 of 20 repetitions [Lab: SnapshotTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s09/SnapshotTest.java). The design has one writer by construction. With two reload jobs, "read the current rules, derive new ones, write them back" is a read-modify-write and one reload can overwrite the other; that case needs a compare-and-set on an `AtomicReference` ([12 § 5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)).

### Failure modes and operations

- **Counters and sums under load.** A `volatile` counter loses updates whenever increments overlap, and how many is luck: under identical conditions, the observation above lost none in one run and up to 6,276 of 20,000 increments in a single round of another. In production the symptom is a metric that undercounts against an independent source (the load balancer, the database), or a limit (rate limiter, quota, inventory) that lets through more than it should at peak and behaves in staging. The fix is an atomic update; for a hot statistics counter, `LongAdder`, whose Javadoc states that under high contention its "expected throughput … is significantly higher, at the expense of higher space consumption" than `AtomicLong` [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java) ([12 § 7](12-concurrency-locks-atomics-collections.md#7-contention-longadder-striping-and-false-sharing-contended)).
- **Read-check-write on a volatile.** `if (!initialized) { initialize(); initialized = true; }` with a `volatile` flag lets two threads both see `false` and both initialize: each read is fresh, and that is exactly why both pass the check ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)'s check-then-act, untouched by visibility) [Doc: JLS 25 §17.4.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.3). Use a lock, a compare-and-set, or a holder that the JVM initializes once ([Q08.12](08-jvm-memory-and-class-loading.md#q08-12)).
- **A `volatile` reference to an object that is then changed.** Editing the published object in place (`rules.clear(); rules.putAll(fresh);` behind a `volatile` field) puts every reader in a data race with the editor: the edge covered only writes made before the reference was stored [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Readers can see an empty or half-filled map, and the `HashMap` Javadoc is blunt about the map itself: "If multiple threads access a hash map concurrently, and at least one of the threads modifies the map structurally, it *must* be synchronized externally" [Src: JDK 25, java.util.HashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/HashMap.java) ([04](04-java-collections-internals.md)). Publish a new immutable object for every change, as `RulesRegistry` does.
- **Order of the writes.** Writing the flag before the data (`ready = true; data = value;`) or reading the data before the flag leaves those accesses outside the happens-before chain, and the program compiles and passes tests on x86 just the same. Code review is the control: the volatile write is the last thing the writer does, the volatile read the first thing the reader does.
- **What to observe.** A flag that is never seen shows up in a thread dump as a worker still `RUNNABLE` at the same line of a loop it should have left, with a CPU core busy ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)); a stale published reference shows up as some instances serving old configuration, visible if the service exposes the version of the rules it is using (log or metric the snapshot's `version` on every reload *and* in each instance's health output). Lost updates show up only in comparisons against an independent count.
- **Configuration and deployment.** No JVM flag makes a racy field safe, and none is needed for a correct one: `volatile` behaves the same in every JVM that implements the JLS. What changes with a deployment is how a missing `volatile` shows: a JIT that compiles the loop sooner, an inlining change in a neighbouring method, or a move to a processor that reorders more ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)) can turn a latent bug into an outage.

> [!IMPORTANT]
> **Production scenario: the flag that only works in the debugger.** *As the interviewer frames it:* "A scheduler service runs a background polling loop `while (running) { pollQueue(); }`, and the shutdown hook calls `shutdown()`, which sets `running = false` and then joins the poller so the current batch can finish. In development it stops instantly. In production, after the service has been up for a while, a rolling deploy hangs: the old pods never finish shutting down and are killed by the orchestrator after the grace period, dropping in-flight work. Attaching a debugger or adding a log line inside the loop makes the problem disappear."
> **Reasoning.** Evidence first: a thread dump of a stuck pod ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) shows the poller `RUNNABLE` inside the loop and the shutdown hook `WAITING` in `join`, and the process keeps a core busy. The field is a plain `boolean`, so its write by the hook has no happens-before edge to the poller's reads, and once the loop is compiled the read may be done once and never again; the JLS describes exactly this loop as allowed to "never terminate" [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3). The debugger and the log line change the compiled code and the timing, which is why the bug hides from them (the manual observation above: stuck when compiled, stopped under `-Xint`). The immediate fix is `private volatile boolean running`, which makes each iteration's read see the latest write [Doc: JLS 25 §17.4.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.7) [Lab: StopFlagTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s09/StopFlagTest.java). The better fix, if `pollQueue()` can block, is interruption: a volatile flag is only read between polls, while `interrupt()` also wakes a thread blocked in `sleep`, `wait` or an interruptible queue ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)), and the `ExecutorService.shutdownNow()` Javadoc warns that "typical implementations will cancel via `Thread.interrupt`, so any task that fails to respond to interrupts may never terminate" [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java) ([13 § 2](13-concurrency-executors-and-completablefuture.md#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)). Prevention: never stop a loop with a plain field; give every background loop a stop mechanism that is either `volatile` or interruption, plus a shutdown test that asserts the worker ends within a bound.

> [!NOTE]
> **Version notes.** Java 1.4 and earlier: `volatile` was specified by the original chapter 17 of the JLS, which JSR 133 found "hard to understand", with "subtle, often unintended, implications" [Doc: JSR 133](https://jcp.org/en/jsr/detail?id=133). Java 5: JSR 133 revised the memory model; "Volatile variables" were the first of its "proposed areas of specification revision or clarification", and it warned that "Some of the proposed revisions, particularly to the semantics of volatile and final variables, may require that JVM implementations be changed" [Doc: JSR 133](https://jcp.org/en/jsr/detail?id=133). The guarantees in this section (a volatile write happens-before every later read, and so publishes the writes before it) are the JLS chapter 17 of today [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). The old rule was weaker: "accesses to volatile variables could not be reordered with each other, but they could be reordered with nonvolatile variable accesses", which "undermined the usefulness of volatile fields as a means of signaling conditions from one thread to another"; under JSR 133, "the semantics of volatile have been strengthened substantially, almost to the level of synchronization" [Doc: JSR-133 FAQ, Manson and Goetz, 2004](https://www.cs.umd.edu/~pugh/java/memoryModel/jsr-133-faq.html). So an article from before Java 5 that says a `volatile` flag cannot publish the writes before it is describing that old rule, not today's ([§10](#10-safe-publication-final-fields-and-double-checked-locking) shows the consequence for double-checked locking). Java 9: `VarHandle` added volatile access and weaker modes (opaque, acquire/release) for instance fields, static fields and array elements, so an array element can be read and written with volatile semantics without an atomic class [Final since Java 9, JEP 193] [Doc: JEP 193](https://openjdk.org/jeps/193) ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before), [12 § 6](12-concurrency-locks-atomics-collections.md#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes)).

### Best practices and anti-patterns

- **Use `volatile` for a value with one writer at a time, or whose new value does not depend on the old one** (a stop flag, a published snapshot reference, a configuration number), because each read then sees the latest write [Doc: JLS 25 §17.4.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.7) and no update can be lost.
- **Never use `volatile` for counters, sums or check-then-act**, because `count++` stays three steps that another thread can interleave [Lab: VolatileCounterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s09/VolatileCounterTest.java); use an atomic class or `LongAdder` ([Q12.17](12-concurrency-locks-atomics-collections.md#q12-17)), or a lock.
- **Publish immutable snapshots through a `volatile` reference and replace them whole (copy-on-write)**, because readers then need no lock and can never see a half-applied change, while the reference's edge makes each new snapshot visible [Lab: SnapshotTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s09/SnapshotTest.java).
- **Read a `volatile` reference once into a local variable and use the local**, because two reads may return two different snapshots, and a request that mixes them prices half with old rules and half with new.
- **Make the volatile write the last action of the writer and the volatile read the first action of the reader**, because only writes before the volatile write and reads after the volatile read are ordered by its edge [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5).
- **Prefer interruption to a `volatile` flag for stopping a thread that can block**, because a flag is only checked between blocking calls, while `interrupt()` also wakes `sleep`, `wait` and interruptible I/O ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)).
- **Do not make every field `volatile` "to be safe"**, because it hides which fields actually cross threads, costs a fence on every write in HotSpot on x86 [Src: HotSpot jdk-25-ga, templateTable_x86.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/templateTable_x86.cpp), and still fixes no compound action; decide per field which edge protects it ([§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)).
- **Security:** reload security-relevant state (a revoked-token list, an IP block list, a "maintenance mode" kill switch) through a `volatile` reference to an immutable snapshot, never a plain field or an object edited in place, because a plain field allows some threads to keep enforcing the old state indefinitely [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3), and an in-place edit lets a request see a list with entries removed but not yet re-added.

### Misconceptions and traps

- **"`volatile` makes `++` atomic."** Correction: `volatile` changes the field's flag, not the three-instruction increment, and the read and the write remain separate actions that another thread's write can fall between [Lab: VolatileCounterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s09/VolatileCounterTest.java) [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4). Why it exists: "reads and writes of volatile `long` and `double` are atomic" is true [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7), and "atomic" in that sentence is heard as "atomic updates".
- **"`volatile` means the value is read from and written to main memory, bypassing the CPU cache."** Correction: the JLS defines `volatile` only through synchronization order and happens-before [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4) and never mentions caches; HotSpot on x86 implements it with an ordinary load and an ordinary store followed by a locked instruction that orders the store buffer [Src: HotSpot jdk-25-ga, templateTable_x86.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/templateTable_x86.cpp) [Src: HotSpot jdk-25-ga, assembler_x86.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/assembler_x86.cpp), and the caches themselves stay coherent. Why it exists: many explanations describe threads as working on private copies of a shared value (the JLS §8.3.1.4 example still speaks of "the shared value"), and "flush to main memory" is the easiest picture of a release; even the JSR-133 FAQ explains `volatile` as values "flushed out of the cache to main memory", while warning that "When we say that acquires and releases act on caches, we are using shorthand for a number of possible effects" [Doc: JSR-133 FAQ, Manson and Goetz, 2004](https://www.cs.umd.edu/~pugh/java/memoryModel/jsr-133-faq.html).
- **"`volatile` and `transient` are similar modifiers."** Correction: `transient` only excludes a field from default serialization ([06 §9](06-java-exceptions-strings-io.md#9-java-serialization-and-its-risks)) and has no effect on threads; `volatile` is a memory-model modifier with no effect on serialization [Doc: JLS 25 §8.3.1.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.3.1.4). Why it exists: both are rarely used field modifiers that appear side by side in the JLS's list of field modifiers (`static final transient volatile`) [Doc: JLS 25 §8.3.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.3.1) and in interview lists of "Java keywords".
- **"With `volatile` I never need locks."** Correction: `volatile` replaces a lock only when the shared state is one variable and no update depends on its old value; invariants across two fields, read-modify-write and check-then-act still need a lock or an atomic class, as the JLS's own `i`/`j` example shows [Doc: JLS 25 §8.3.1.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.3.1.4). Why it exists: the JLS presents `volatile` as "more convenient than locking for some purposes", and the "some" gets lost.
- **"A `volatile` reference makes the object it points to thread-safe."** Correction: only the reference is `volatile`; writes to the object's fields after publication are plain writes in a data race with every reader [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Why it exists: publication through a `volatile` *does* make the object's state written before the publication visible, and that true half is generalized to all later changes.
- **"Any `volatile` write publishes everything before it to any thread that reads any `volatile`."** Correction: the edge exists only between a write and later reads of the *same* variable ("A write to a volatile variable v synchronizes-with all subsequent reads of v by any thread") [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4); the JSR-133 FAQ puts it as "It is not the case that everything visible to thread A when it writes volatile field f becomes visible to thread B after it reads volatile field g" [Doc: JSR-133 FAQ, Manson and Goetz, 2004](https://www.cs.umd.edu/~pugh/java/memoryModel/jsr-133-faq.html). A writer that sets `configReady` and a reader that checks `cacheReady` have a data race on the data between them. Why it exists: `volatile` is taught as a fence, and a fence sounds global.
- **"A `volatile` array has volatile elements."** Correction: the elements are ordinary array elements; volatile access to elements needs `AtomicIntegerArray` and its siblings, which the atomic package describes as "providing volatile access semantics for their array elements", or a `VarHandle` [Doc: java.util.concurrent.atomic package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/package-summary.html). Why it exists: the declaration `volatile int[] a` reads as "a volatile array of ints".

Drilled in [Q11.21](#q11-21), [Q11.22](#q11-22) and [Q11.23](#q11-23), and used again by double-checked locking in [§10](#10-safe-publication-final-fields-and-double-checked-locking) and [Q11.25](#q11-25).

## 10. Safe publication, `final` fields and double-checked locking
### The problem it solves

The pricing service from [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before) and [§9](#9-volatile-visibility-and-ordering-without-atomicity) has a third generation of rules code. A reload job builds a `PricingRules` object in two steps, `new PricingRules()` and then `load(version, discounts)`, and stores it in a plain `static` field that request threads read. It ran for a year on x86 servers. After the fleet moved to ARM instances, a handful of requests a day fail with a `NullPointerException` inside `discountPercent`, on an object whose `load` the reload log shows as finished; a heap dump taken a minute later shows that very object fully loaded. A second team, worried that every pod built the rules at startup whether it needed them or not, made the field lazy with the "double-checked locking" idiom from an old blog post: check the field without a lock, lock, check again, create. Code review found nothing, and a test with eight threads showed the rules created exactly once.

Both teams assumed that an object is complete for everybody once its constructor (or its `load`) has returned. That is true only for the thread that built it. Another thread sees the writes that built the object only if something orders them before its reads: a happens-before edge ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)), or the special rule the Java Memory Model (JMM, the rules of JLS chapter 17 that say which writes a read may see) has for `final` fields. Making a reference reachable by another thread is *publication*; doing it so that the other thread is guaranteed to see the object as it was built is *safe publication*. This section is the list of safe ways to publish, the one rule that works without any edge (`final` fields), the way a constructor breaks that rule by letting `this` escape, and double-checked locking, the idiom interviewers use to test all of it in one question.

### Mental model

Think of publishing an object as shipping a packed box: the reference is the label, the fields are the contents. In [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)'s office, sticking the label on the shared shelf (a plain field) does not mean the contents went with it: a colleague can pick up the label and open a box that still looks empty. *Safe publication* means the label only travels through a channel that guarantees the box went first: a courier hand-off (a `BlockingQueue`, a task submitted to a pool), the noticeboard of [§9](#9-volatile-visibility-and-ordering-without-atomicity) (a `volatile` field), a locked cabinet both sides use (a lock), or the building's reception desk, which hands out each class's static state only after it is set up (class initialization). `final` fields are the exception that needs no channel: they are written on the box in ink the JVM guarantees dry before the box leaves the packing room, so whoever gets the label after the constructor finished reads them correctly, however the label reached them. The one condition is that the box never leaves the packing room half-packed: the constructor must not hand out `this`.

Double-checked locking is the one idiom where both halves meet, and its paths are easiest to see as a flow:

```mermaid
flowchart TD
    G["get(): read the volatile field into a local"] --> N{"non-null?"}
    N -- yes --> F["return it, no lock taken"]
    N -- no --> L["take the lock"]
    L --> R{"re-read the field: non-null?"}
    R -- yes --> U1["release the lock, return it"]
    R -- no --> C["run the factory: build the object"]
    C --> W["volatile write of the field"]
    W --> U2["release the lock, return it"]
    W -. "happens-before every later read" .-> G
```

What to notice: a thread that finds the field already set takes the fast path on the left and never touches the lock, so the dotted edge, from the `volatile` write to its later `volatile` read, is the only thing that orders the factory's writes before that thread's use of the object. Drop `volatile` and the fast path has no edge at all; the lock on the right protects only the threads that take it.

### How it actually works

**What unsafe publication allows.** Publishing means storing a reference where another thread can read it: a `static` field, a field of a shared object, a collection, a list of callbacks. If the store and the load of that reference are plain accesses with no happens-before edge between them, they form a data race ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)), and so does every later read of the object's plain fields: the reader's reads of `version` and `discountPercentByCategory` are not ordered after the writes in `load`. The JMM then lets each of those reads see any write that does not happen-after it, and "the default initialization of any object happens-before any other actions (other than default-writes) of a program", so `version` may read `0` and the map may read `null` even though the reference itself is not `null` [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Each racy read is judged on its own, so one read may see the loaded map and a later read in the same thread the default; that is why the heap dump in the problem looked perfect. The JLS shows the outcome with its own example: a class with `final int x` and plain `int y`, both set in the constructor, written to a static field `f` by one thread and read by another; for the reader, `int i = f.x; // guaranteed to see 3` but `int j = f.y; // could see 0` [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5). Where the outcome comes from is [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)'s story: compilers may move the store of the reference ahead of the stores into the object, and processors that reorder stores with stores make the same thing visible from outside; x86's store order hides the hardware half, which is why such code can run clean for a year and fail after a move to a processor that reorders more.

**The safe-publication idioms.** Each one works because it puts a happens-before edge between the writes that built the object and every read of it by another thread:

| Idiom | Example | The edge that makes it safe |
|---|---|---|
| Static initializer | `static final PricingRules RULES = loadRules();` | Class initialization runs under a per-class initialization lock that every thread using the class goes through; once initialized, the JVM may skip the lock only "provided that, in terms of the memory model, all happens-before orderings that would exist if the lock were acquired, still exist" [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2) ([08 §4](08-jvm-memory-and-class-loading.md#4-class-loading-linking-and-initialization)) |
| `volatile` field or `AtomicReference` | `private volatile PricingRules current;` | A volatile write happens-before every subsequent read of that field [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) ([§9](#9-volatile-visibility-and-ordering-without-atomicity)); `AtomicReference.get` and `set` have "memory effects as specified by" `VarHandle.getVolatile` and `setVolatile` [Src: JDK 25, java.util.concurrent.atomic.AtomicReference](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicReference.java) |
| `final` field of a properly constructed object | `this.rules = Map.copyOf(discounts);` in a constructor | No edge needed: the `final` field semantics below [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5) |
| Field guarded by a lock | write and read both inside `synchronized (lock)` | An unlock happens-before every subsequent lock of the same monitor [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)) |
| Thread-safe collection, `BlockingQueue`, executor, `Future` | `queue.put(rules)`, `pool.submit(task)` | Placing into a concurrent collection happens-before the access or removal in another thread; submitting a task happens-before its execution; the task's work happens-before `Future.get` returns [Doc: java.util.concurrent, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility) |
| Before `Thread.start` | build, then `new Thread(task).start()` | "A call to `start()` on a thread happens-before any actions in the started thread" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)) |

What the idiom covers depends on what the object does after it is published. An *effectively immutable* object, like `PricingRules` once loaded, is never changed after publication, so one safe publication is all it ever needs. A mutable object needs safe publication *and* synchronization of every later change, because the edge covers only the writes made before the publication ([§9](#9-volatile-visibility-and-ordering-without-atomicity), [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)). An immutable object with `final` fields needs neither.

**`final` field semantics.** The JLS states the rule and its condition in two sentences: "An object is considered to be completely initialized when its constructor finishes. A thread that can only see a reference to an object after that object has been completely initialized is guaranteed to see the correctly initialized values for that object's `final` fields." The usage model is "Set the `final` fields for an object in that object's constructor; and do not write a reference to the object being constructed in a place where another thread can see it before the object's constructor is finished." The guarantee reaches past the field itself: the reader "will also see versions of any object or array referenced by those `final` fields that are at least as up-to-date as the `final` fields are", and it holds "even if a data race is used to pass references to the immutable object between threads" [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5). Formally, a *freeze* action on each `final` field "takes place when [the constructor] exits, either normally or abruptly" (at the end of the constructor that sets it, when one constructor calls another), and a read through the frozen field gets a happens-before from the writes before the freeze that, unusually, "does not transitively close with other happens-before orderings" [Doc: JLS 25 §17.5.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5.1). Three consequences interviewers probe:
- *Only `final` fields and what is reachable through them are covered.* In `FinalFieldExample`, `y` is set in the same constructor as `x` and is still not guaranteed. In `FrozenPricingRules` below, the map built by `Map.copyOf` inside the constructor is reachable only through the `final` field, so its contents are covered too.
- *The guarantee is a snapshot at the freeze.* A change made to a reachable object *after* the constructor (a `put` into a mutable map held in a `final` field) is an ordinary write with no guarantee, which is why the immutable versions copy their inputs and never change them. `final` freezes the field, not the object behind it ([02 §5](02-java-equality-immutability-records.md#5-immutability)).
- *It is why `String` is safe to share.* The JLS's second example: if `String`'s fields were not `final`, a thread handed `"/tmp/usr".substring(4)` through a data race could "initially see the default value of 0 for the offset of the string object, allowing it to compare as equal to `"/tmp"`", and see `"/usr"` later; "Many security features of the Java programming language depend upon `String` objects being perceived as truly immutable, even if malicious code is using data races to pass `String` references between threads" [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5). Records get the same protection, because their component fields are `final`.

The JLS also lets compilers treat `final` fields as constants: they may "keep the value of a `final` field cached in a register and not reload it" [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5), and changes made later by reflection or deserialization have "reasonable semantics" only if nobody reads the object until the changes are complete; a `final` field initialized with a constant expression may never show such a change at all [Doc: JLS 25 §17.5.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5.3).

**How HotSpot keeps the promise.** In HotSpot's C2 compiler, a constructor that wrote a `final` (or JDK-internal `@Stable`) field gets a memory barrier at its exit, so that "All these initializations must be ordered before any code after the constructor publishes the reference"; by default it is a `StoreStore` barrier (the diagnostic flag `UseStoreStoreForCtor`, default `true`, "Use StoreStore barrier instead of Release barrier at the end of constructors"). The same comment states the limit: "'All bets are off' unless the first publication occurs after a normal return from the constructor. We do not attempt to detect such unusual early publications" [Src: HotSpot jdk-25-ga, parse1.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/parse1.cpp) [Src: HotSpot jdk-25-ga, c2_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/c2_globals.hpp). A constructor that writes only plain fields gets no such barrier unless the experimental flag `AlwaysSafeConstructors` ("Force safe construction, as if all fields are final", default `false`) is set [Experimental in Java 25: -XX:+UnlockExperimentalVMOptions] [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). The JMM states only the guarantee; this is one JVM's way of meeting it.

**`this` escaping the constructor.** The `final` field guarantee has one condition, and code breaks it more often than it breaks anything else in this section. *`this` escapes* when the constructor makes the object reachable by other code before it returns: registering `this` as a listener, starting a thread whose task refers to `this`, storing `this` in a static registry, or calling a method that a subclass overrides. Two cases differ:
- *The escape is used on the constructing thread.* The JLS rule for that thread is ordinary program order: "If the read occurs after the field is set in the constructor, it sees the value the `final` field is assigned, otherwise it sees the default value" [Doc: JLS 25 §17.5.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5.2). `LeakyPriceAlert` below subscribes itself to a feed that replays the latest price synchronously, so its `onPrice` runs before the `final` threshold is assigned and reads `0`, every time: no race, a deterministic bug.
- *The escape reaches another thread.* Then the reader saw a reference before the constructor finished, the condition of §17.5 fails, and that thread has no guarantee about any field, `final` or not. A thread started in the constructor is a special case: `Thread.start` happens-before the new thread's actions, so it sees the writes made before `start()`, but nothing written after `start()` in the rest of the constructor [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5).

javac can warn about part of this. Its `this-escape` lint [Changed in Java 21: javac adds the `-Xlint:this-escape` warning] was added in JDK 21 "to warn about calls to overridable methods in the constructor body which might result in access to a partially constructed object from subclasses" [Doc: JDK 21 Release Notes](https://www.oracle.com/java/technologies/javase/21-relnote-issues.html). The javac manual describes its scope: "A 'this' escape warning is generated when a constructor does something that might result in a subclass method being invoked before the constructor returns", and "Warnings are only generated if a subclass could exist that is outside of the current module (or package, if no module) being compiled. So, for example, constructors in final and non-public classes do not generate warnings" [Doc: javac, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javac.html#option-Xlint). In the lab, a public non-`final` class whose constructor calls `feed.subscribe(this)` before assigning its `final` field gets `warning: [this-escape] possible 'this' escape before subclass is fully initialized` (diagnostic code `compiler.warn.possible.this.escape`) on that line with `-Xlint:this-escape`, none without the option, and none for the same constructor in a `final` class [Lab: ThisEscapeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/ThisEscapeTest.java). It is a lint for subclass safety: it is silent on `LeakyPriceAlert`, which is `final`, and it says nothing about threads.

**Double-checked locking.** The idiom tries to make lazy initialization cost no lock once the value exists: test the field without the lock, and only if it is `null` lock, test again, and create. The broken form uses a plain field, as `BrokenLazyValue` below does. The lock half works: the factory runs once, because every thread that creates or re-checks does so under the lock, and the unlock of the creating thread happens-before the lock of every later one ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)); a test that counts creations passes [Lab: DoubleCheckedLockingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/DoubleCheckedLockingTest.java). The unlocked first check is the bug. A thread that finds the field non-null never takes the lock, so nothing orders the factory's writes before its reads: it may see a non-null reference to an object whose plain fields still read as their defaults, the unsafe publication described above. The old form has a second defect: it reads the field again in `return value;`, and two racy reads are judged separately, so the second may see `null` even after the first saw the object [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). JSR 133, which wrote today's memory model, named the idiom as an example of "common but dubious coding idioms … that are proposed to allow threads to communicate without synchronization", which "are invalid under the existing semantics, and are expected to remain invalid under the proposed semantics" [Doc: JSR 133](https://jcp.org/en/jsr/detail?id=133).

The fix is one modifier and one local variable, as in `LazyValue` below. With the field `volatile`, the factory's writes come before the `volatile` write in the creating thread's program order; that write happens-before every later read of the field ([§9](#9-volatile-visibility-and-ordering-without-atomicity)); and in a fast-path thread the `volatile` read comes before every use of the object. By transitivity, a thread that sees the reference sees the object as the factory built it [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Reading the field once into a local makes the fast path one `volatile` read instead of two and returns exactly the reference that was checked. If every field of the created object is `final`, §17.5 alone protects its contents even without `volatile`, but then the code must read the field exactly once into a local, and nothing the factory wrote outside those `final` fields is covered; the `volatile` version is the one a reviewer can check at a glance.

The alternatives are usually simpler. The holder idiom (a nested class with a `static final` field) and an `enum` get one initialization and the waiting for free from class initialization, and a plain `static final` field is right when laziness is not needed; [Q08.12](08-jvm-memory-and-class-loading.md#q08-12) compares the three. A `synchronized` getter is correct and is the easiest to review; double-checked locking is for an instance-level lazy value read on a hot path, where a holder class cannot be used. Java 25 also has a preview API for exactly this, stable values, "objects that hold immutable data" that are "initialized at most once, even in multi-threaded programs" [Preview in Java 25, JEP 502] [Doc: JEP 502](https://openjdk.org/jeps/502). It is a preview feature, so this module does not teach it.

### Code

The first example is the problem's rules object in its two shapes. The approach: keep the two-step `PricingRules` as an object that is only *effectively* immutable and therefore must be published safely, and write a second version whose fields are all `final`, which needs no edge.

1. `PricingRules` has plain fields that `load` fills after construction; until then the map is `null`, the default any racing reader may see.
2. `FrozenPricingRules` sets both fields in its constructor and copies the caller's map with `Map.copyOf`, so the map reachable through the `final` field is fixed at the freeze and can never change.
3. Neither class lets `this` escape.

```java
package dev.interview.concurrency.m11.s10;

import java.util.HashMap;
import java.util.Map;

// Discount rules built in two steps, the way much real code builds them (§10): construct, then load. Its fields
// are plain, so it is effectively immutable at best: nobody changes it after load, but nothing in the class makes a
// loaded instance visible to other threads. Publish it safely (a BlockingQueue, an executor, a volatile field, a lock)
// or another thread may see it at its defaults: version 0 and a null map (JLS §17.4.5).
public final class PricingRules {

    private long version;
    private Map<String, Integer> discountPercentByCategory; // null until load: the default every thread may see

    public PricingRules load(long version, Map<String, Integer> discounts) {
        this.version = version;
        this.discountPercentByCategory = new HashMap<>(discounts);
        return this;
    }

    public long version() {
        return version;
    }

    // Throws NullPointerException on an instance seen in its default state, the symptom of unsafe publication.
    public int discountPercent(String category) {
        return discountPercentByCategory.getOrDefault(category, 0);
    }

    public int categoryCount() {
        return discountPercentByCategory.size();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/PricingRules.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/PricingRules.java)</sub>

```java
package dev.interview.concurrency.m11.s10;

import java.util.Map;

// The same rules with every field final and set in the constructor (§10). JLS §17.5: a thread that sees a
// reference to this object only after its constructor finished sees version and the map as the constructor set
// them, and the map's contents at least as up to date, even if the reference reached it through a data race. The
// condition is that the constructor never lets this escape, and that nobody changes the map afterwards: Map.copyOf
// makes an unmodifiable copy, so the caller's map can change later without touching this object.
public final class FrozenPricingRules {

    private final long version;
    private final Map<String, Integer> discountPercentByCategory;

    public FrozenPricingRules(long version, Map<String, Integer> discounts) {
        this.version = version;
        this.discountPercentByCategory = Map.copyOf(discounts);
    }

    public long version() {
        return version;
    }

    public int discountPercent(String category) {
        return discountPercentByCategory.getOrDefault(category, 0);
    }

    public int categoryCount() {
        return discountPercentByCategory.size();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/FrozenPricingRules.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/FrozenPricingRules.java)</sub>

In the lab, `PricingRules` in its default state has version `0` and its `discountPercent` throws `NullPointerException`, the symptom from the problem, while every field of `FrozenPricingRules` is `final`, its map is unmodifiable, and changing the caller's map after construction does not reach it [Lab: FinalFieldsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/FinalFieldsTest.java). No test shows a racing reader seeing the defaults: that outcome is allowed by the JLS, not required, and a test cannot require an outcome the JMM only permits. What the lab asserts are the guarantees of the safe idioms: a loaded `PricingRules` handed from a producer thread to a consumer thread through an `ArrayBlockingQueue`, and one submitted to a single-thread executor whose worker was started before the object was built, were read on the receiving thread with version `42` and all five categories, in 50 of 50 repetitions each [Lab: HandoffPublicationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/HandoffPublicationTest.java). The executor test starts its worker first on purpose, so that the edge under test is the submission, not `Thread.start`.

The second example is a constructor that lets `this` escape. The approach: a feed that, like many event buses, replays its latest price to each new subscriber inside `subscribe`, and two alerts, one that subscribes itself from its constructor and one created by a factory.

1. `PriceFeed.subscribe` adds the listener and calls `onPrice` with the latest price, on the caller's thread, before returning.
2. `LeakyPriceAlert`'s constructor calls `feed.subscribe(this)` and only then assigns `thresholdInCents`, so the replay compares the price with `0`.
3. `PriceAlert` has a private constructor that only assigns fields, and a static factory that constructs the alert first and subscribes the finished object.

```java
package dev.interview.concurrency.m11.s10;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// A price feed that, like many event buses, replays the latest price to a new subscriber at once, on the caller's
// thread, inside subscribe (§10). That replay is what turns a constructor that subscribes "this" into a call on an
// object whose constructor has not finished.
public final class PriceFeed {

    private final List<PriceListener> listeners = new CopyOnWriteArrayList<>();
    private volatile long latestPriceInCents;

    public PriceFeed(long initialPriceInCents) {
        latestPriceInCents = initialPriceInCents;
    }

    public void subscribe(PriceListener listener) {
        listeners.add(listener);
        listener.onPrice(latestPriceInCents); // synchronous replay, before subscribe returns
    }

    // Called by one feed thread.
    public void publish(long priceInCents) {
        latestPriceInCents = priceInCents;
        listeners.forEach(listener -> listener.onPrice(priceInCents));
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/PriceFeed.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/PriceFeed.java)</sub>

```java
package dev.interview.concurrency.m11.s10;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// BROKEN on purpose (§10): the constructor lets "this" escape before the final field is assigned. The feed calls
// onPrice during subscribe, so onPrice reads thresholdInCents before the constructor writes it and sees the default 0
// (JLS §17.5.2), and the alert fires for a price that is below the real threshold. The final field guarantee of
// JLS §17.5 does not apply, because another party saw the object before its constructor finished.
public final class LeakyPriceAlert implements PriceListener {

    private final List<Long> triggeredPrices = new CopyOnWriteArrayList<>(); // field initializers run first
    private final long thresholdInCents;

    public LeakyPriceAlert(PriceFeed feed, long thresholdInCents) {
        feed.subscribe(this); // "this" escapes here, and the feed calls onPrice at once
        this.thresholdInCents = thresholdInCents;
    }

    @Override
    public void onPrice(long priceInCents) {
        if (priceInCents > thresholdInCents) {
            triggeredPrices.add(priceInCents);
        }
    }

    public long thresholdInCents() {
        return thresholdInCents;
    }

    public List<Long> triggeredPrices() {
        return List.copyOf(triggeredPrices);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/LeakyPriceAlert.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/LeakyPriceAlert.java)</sub>

```java
package dev.interview.concurrency.m11.s10;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// The fix for LeakyPriceAlert (§10): the constructor only assigns fields, and a static factory subscribes the
// finished object. Nobody can see the alert before its constructor ends, so onPrice always reads the real threshold.
public final class PriceAlert implements PriceListener {

    private final List<Long> triggeredPrices = new CopyOnWriteArrayList<>();
    private final long thresholdInCents;

    private PriceAlert(long thresholdInCents) {
        this.thresholdInCents = thresholdInCents;
    }

    public static PriceAlert subscribe(PriceFeed feed, long thresholdInCents) {
        PriceAlert alert = new PriceAlert(thresholdInCents); // constructor finished: the object is complete
        feed.subscribe(alert); // only now does anyone else get a reference
        return alert;
    }

    @Override
    public void onPrice(long priceInCents) {
        if (priceInCents > thresholdInCents) {
            triggeredPrices.add(priceInCents);
        }
    }

    public List<Long> triggeredPrices() {
        return List.copyOf(triggeredPrices);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/PriceAlert.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/PriceAlert.java)</sub>

In the lab, a `LeakyPriceAlert` with a threshold of 11,000 cents on a feed at 10,500 records 10,500 as triggered during its own construction, and afterwards reports its threshold as 11,000; a `PriceAlert` with the same threshold triggers only on a later price of 11,200 [Lab: ThisEscapeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/ThisEscapeTest.java). The leak needs no second thread, which is what makes it dangerous: if the feed delivered prices on its own thread instead, the same constructor would hand a half-built object to that thread, and §17.5 would promise nothing about any of its fields. `-Xlint:this-escape` does not flag `LeakyPriceAlert`, because the class is `final` (the lint's scope above); the static factory is the fix that works whatever the lint says. [Q11.26](#q11-26) drills this case.

The third example is double-checked locking, broken and correct. The approach: the same lazy holder twice, differing in one modifier and in how many times the fast path reads the field.

1. `BrokenLazyValue.get` reads the plain field, and if it is `null` locks, re-checks and creates; it then reads the field a second time to return it.
2. `LazyValue.get` reads the `volatile` field once into a local and returns the local if it is non-null; otherwise `initialize` locks a private lock object, re-reads, creates if still `null`, and writes the field once.
3. Both use a private lock object, not `this`, so outside code cannot hold the lock ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)).

```java
package dev.interview.concurrency.m11.s10;

import java.util.Objects;
import java.util.function.Supplier;

// BROKEN on purpose (§10): double-checked locking as old articles wrote it, with a plain field. The lock still
// makes the factory run once, so a test that counts creations passes. The bug is on the fast path: the unsynchronized
// read has no happens-before edge to the writes inside the factory, so a thread can see a non-null reference to an
// object whose plain fields still read as their defaults; and the second read of the field in the return statement
// may even see null after the first saw the object (JLS §17.4.5). No test can show either reliably.
public final class BrokenLazyValue<T> {

    private final Object lock = new Object();
    private final Supplier<? extends T> factory;
    private T value; // missing volatile

    public BrokenLazyValue(Supplier<? extends T> factory) {
        this.factory = Objects.requireNonNull(factory);
    }

    public T get() {
        if (value == null) { // racy read 1
            synchronized (lock) {
                if (value == null) {
                    value = Objects.requireNonNull(factory.get(), "factory returned null");
                }
            }
        }
        return value; // racy read 2: a separate read that may see a different write than read 1
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/BrokenLazyValue.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/BrokenLazyValue.java)</sub>

```java
package dev.interview.concurrency.m11.s10;

import java.util.Objects;
import java.util.function.Supplier;

// Double-checked locking done right (§10). The fast path is one volatile read into a local: a thread that reads a
// non-null reference sees the object fully built, because the volatile write that stored it happens-before that read
// (JLS §17.4.5). The slow path re-checks under the lock, so the factory runs once. The local variable means the field
// is read once on the fast path and the method returns what it checked.
public final class LazyValue<T> {

    private final Object lock = new Object();
    private final Supplier<? extends T> factory;
    private volatile T value;

    public LazyValue(Supplier<? extends T> factory) {
        this.factory = Objects.requireNonNull(factory);
    }

    public T get() {
        T result = value; // the one volatile read of the fast path
        return result != null ? result : initialize();
    }

    private T initialize() {
        synchronized (lock) {
            T result = value; // re-check: another thread may have created it while this one waited for the lock
            if (result == null) {
                result = Objects.requireNonNull(factory.get(), "factory returned null");
                value = result; // volatile write: publishes everything the factory wrote
            }
            return result;
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/LazyValue.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s10/LazyValue.java)</sub>

In the lab, eight threads released at once by a `CyclicBarrier` called `get()` on a fresh holder; the factory ran once in 20 of 20 repetitions for `LazyValue` *and* for `BrokenLazyValue`, whose `value` fields differ only in the `volatile` modifier; all eight `LazyValue` callers got the same object, and for `BrokenLazyValue` the test asserts only that every non-null result is that one object, because its second racy read may legally return `null` [Lab: DoubleCheckedLockingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/DoubleCheckedLockingTest.java). That second result is the point of the example, not a defect of the test: the lock half of the broken idiom is correct, and what is wrong (a fast-path thread that may see a non-null reference to an object at its defaults) is an outcome the JLS permits but no test can force. This is how the second team's code passed review and testing. The proof that `LazyValue` is correct is the edge argument above, not the test.

### Failure modes and operations

- **Half-built objects that appear only under load, on many cores, or on new hardware.** Unsafe publication fails rarely and never on demand: it needs a reader to reach the object in the short window before the writes that built it become visible, which grows more likely with more cores, more request threads and more compiled code, and with a move from x86 to a processor that reorders stores ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)). The symptoms are values that "cannot happen": a `NullPointerException` on a field the constructor or `load` always sets, a version or count of `0`, an empty collection that was filled before publication [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). A heap dump or a debugger taken afterwards shows a correct object, so the evidence is the stack trace and the code path, not the object. The fix is to find the publication point (the field, collection or callback through which the reference left its thread) and put one of the idioms of the table above there.
- **Double-checked locking without `volatile`, or with a second read.** Copied from articles written for the old memory model, it passes every test that counts creations [Lab: DoubleCheckedLockingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/DoubleCheckedLockingTest.java) and fails, if ever, as a half-built object on the fast path. Search the code base for the shape (`if (x == null) { synchronized`) and check each field for `volatile` and each fast path for a single read; most can become a holder class or a `static final` field ([Q08.12](08-jvm-memory-and-class-loading.md#q08-12)).
- **Constructors that publish `this`.** Registering a listener, subscribing to a bus that replays events, starting a thread or scheduling a task, and putting `this` into a static registry all hand out an unfinished object. On the same thread the bug is deterministic, as `LeakyPriceAlert` shows [Lab: ThisEscapeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/ThisEscapeTest.java); on another thread it is a race with no guarantee even for `final` fields [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5). Subclasses make it worse: a superclass constructor that publishes `this` publishes an object whose subclass fields have not been assigned yet.
- **Mutable objects in `static` caches.** A `static` `HashMap` filled lazily by whichever request thread misses first is both unsafely published and changed after publication: every reader is in a data race with every writer, and the `HashMap` Javadoc requires external synchronization when one thread changes the map structurally ([§9](#9-volatile-visibility-and-ordering-without-atomicity), [04](04-java-collections-internals.md)). Use a concurrent map or a `static final` immutable map built at initialization ([12 § 8](12-concurrency-locks-atomics-collections.md#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)).
- **Configuration.** No JVM flag fixes an unsafe publication in a supported way. HotSpot's `-XX:+AlwaysSafeConstructors` [Experimental in Java 25: -XX:+UnlockExperimentalVMOptions] makes C2 treat every constructor as if its fields were `final` [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp), but it is experimental, specific to one JVM, does nothing for objects filled after construction (`load`) and nothing for `this` escapes [Src: HotSpot jdk-25-ga, parse1.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/parse1.cpp). What a build can configure is `-Xlint:this-escape` (off unless enabled), with `-Werror` if warnings should fail the build; it covers only extensible classes [Lab: ThisEscapeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/ThisEscapeTest.java).
- **What to observe and what changes at deployment.** Count and alert on exceptions that "cannot happen" by type and location; a `NullPointerException` from a field of a shared configuration object, appearing after a hardware change, a JDK upgrade or a traffic increase, points to publication. A JDK upgrade can change inlining and so the order in which compiled code performs the stores, and a migration from x86 to ARM removes the hardware's store ordering; neither is a JVM bug, because a racy program never had the guarantee [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5).

> [!NOTE]
> **Version notes.** Java 1.4 and earlier ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before) has the rest of this history): JSR 133 found that the original model did not discuss "the interaction between synchronization and `final` fields", let a thread "observe a unsynchronized immutable object change", and made double-checked locking and similar idioms "invalid under the existing semantics" [Doc: JSR 133](https://jcp.org/en/jsr/detail?id=133). Java 5: JSR 133, delivered with the J2SE "Tiger" release, revised the model, proposing "changing the semantics to allow for efficient immutable objects, even in the presence of data races" [Doc: JSR 133](https://jcp.org/en/jsr/detail?id=133); the result is today's `final` field semantics and the `volatile` happens-before rule that makes the `volatile` form of double-checked locking correct [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5) [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Articles that call double-checked locking broken in any form describe the pre-Java 5 rules, under which "There is no way to fix it using the old Java memory model" and "In JVMs prior to 1.5, volatile would not ensure that it worked"; under the new model a `volatile` field gives "a happens-before relationship between the initialization of the Something by the constructing thread and the return of its value by the thread that reads it" [Doc: JSR-133 FAQ, Manson and Goetz, 2004](https://www.cs.umd.edu/~pugh/java/memoryModel/jsr-133-faq.html). Java 21: javac's `-Xlint:this-escape` warning [Changed in Java 21: javac adds the `-Xlint:this-escape` warning] [Doc: JDK 21 Release Notes](https://www.oracle.com/java/technologies/javase/21-relnote-issues.html). Java 25: stable values, an API for values initialized at most once, are a preview [Preview in Java 25, JEP 502] [Doc: JEP 502](https://openjdk.org/jeps/502).

### Best practices and anti-patterns

- **Make shared value objects immutable: every field `final`, set in the constructor, mutable inputs copied (`Map.copyOf`, `List.copyOf`)**, because such an object is seen correctly by every thread however its reference travels [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5), and records give you the `final` fields for free ([02 §5](02-java-equality-immutability-records.md#5-immutability)).
- **Publish every object that is not immutable through one of the idioms, and name the edge in a comment at the publication point** ("handed off through the queue", "volatile: written once by the reload job"), because the edge is invisible in the code and the next person to edit it will not know it was load-bearing.
- **Never let `this` escape a constructor: no listener registration, no thread start, no static registry, no overridable calls**; construct first, then register in a static factory or a `start()` method, because an object seen before its constructor ends has no `final` field guarantee [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5) [Lab: ThisEscapeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/ThisEscapeTest.java).
- **Turn on `-Xlint:this-escape` in the build, and do not read its silence as safety**, because it reports escapes that a subclass could observe in extensible classes and stays silent for `final` classes and for threads [Lab: ThisEscapeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/ThisEscapeTest.java).
- **For a lazy singleton, prefer a holder class, an `enum` or a `static final` field; use double-checked locking only for an instance-level lazy value on a hot path, and then only with a `volatile` field read once into a local**, because class initialization gives the guarantee without code to get wrong [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2), and the `volatile` field is what makes the fast path correct [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5).
- **Treat an effectively immutable object as "publish once, never change"**, because its safe publication covers only the writes made before it; a later change needs a lock or a new object ([§9](#9-volatile-visibility-and-ordering-without-atomicity)'s copy-on-write).
- **Do not "fix" a publication bug with `Thread.sleep`, a retry, or a null check on the field**, because the reader can see any mix of old and new field values, and a check on one field says nothing about the others [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5).
- **Security:** give security-relevant value objects (a validated permission set, a principal, a parsed and checked request) only `final` fields and no escaping constructor, because `final` fields are what the JLS designed "to provide safety guarantees against misuse of an immutable class by incorrect or malicious code" [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5); with plain fields, a thread that receives the object through a race can see it at its defaults, an empty or default permission state that a later read sees replaced, so a check and the use that follows can disagree.

### Misconceptions and traps

- **"An object is fully built before anyone can see it."** Correction: only the constructing thread is guaranteed to see the constructor's writes; another thread that gets the reference through a data race may see plain fields at their defaults, as in the JLS's `FinalFieldExample` (`f.y` "could see 0") [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5). Why it exists: in one thread, program order makes `new` look atomic, and x86's store order makes the cross-thread failure rare on the machines most developers test on ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)).
- **"`final` makes the object immutable."** Correction: `final` makes the *field* unassignable after construction and gives the visibility guarantee of §17.5; the object a `final` field refers to can still change, and changes after the freeze have no guarantee [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5). An immutable class needs `final` fields *plus* immutable or copied contents and no escaping `this` ([02 §5](02-java-equality-immutability-records.md#5-immutability)). Why it exists: for primitives and `String` fields, a `final` field and an unchanging value are the same thing, and `final` is the keyword every immutability checklist starts with.
- **"Double-checked locking is broken in Java."** Correction: the form with a plain field is broken; with a `volatile` field it is correct under the Java 5 memory model, because the `volatile` write happens-before the fast path's read [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) [Lab: DoubleCheckedLockingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/DoubleCheckedLockingTest.java). Once true: until Java 1.4, under the original memory model, which JSR 133 found made such idioms "invalid under the existing semantics". Now: the `volatile` form is correct [Changed in Java 5: the JSR 133 memory model, delivered with J2SE "Tiger"] [Doc: JSR 133](https://jcp.org/en/jsr/detail?id=133). Why it exists: the famous warnings were written for the old model and are still the first search results.
- **"Safe publication means `volatile`."** Correction: `volatile` is one of six idioms; a static initializer, a `final` field, a lock, a concurrent collection or executor hand-off, and `Thread.start` each give the edge too, and the hand-offs need no `volatile` on the object's fields at all [Doc: java.util.concurrent, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility) [Lab: HandoffPublicationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/HandoffPublicationTest.java). Why it exists: `volatile` is the only idiom with its own keyword, and double-checked locking, the most-asked example, uses it.
- **"The lock in double-checked locking makes the value visible to every caller."** Correction: an unlock happens-before only the *subsequent locks* of the same monitor [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5); fast-path callers never lock, so the lock gives them nothing. Why it exists: `synchronized` is described as "flushing memory", which sounds global, while the JLS edge is between two threads that use the same lock.
- **"`-Xlint:this-escape` catches `this` escapes."** Correction: it catches escapes that a subclass outside the package or module could observe; it is silent for `final` and non-public classes and knows nothing about threads [Doc: javac, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javac.html#option-Xlint) [Lab: ThisEscapeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/ThisEscapeTest.java). Why it exists: the lint's name describes the bug in general, and its scope is only in the manual.

Drilled in [Q11.24](#q11-24), [Q11.25](#q11-25) and [Q11.26](#q11-26), and practised in [Exercise 11.3](#ex11-3); [Q08.12](08-jvm-memory-and-class-loading.md#q08-12) compares the class-initialization alternatives.

## 11. `ThreadLocal`: per-thread state, leaks in pools and `InheritableThreadLocal`
### The problem it solves

A multi-tenant reporting service keeps the current tenant in a `ThreadLocal`, so that repositories deep in the call stack can add `WHERE tenant_id = ?` without every method taking a tenant parameter. A servlet filter sets it at the start of each request. After a release that added a nightly export job on the same executor as the web requests, a customer opens a support ticket: the export they received contains another company's invoices. Nobody can reproduce it, and the export code never touches the tenant. The filter set the value and never removed it; the job ran on a pooled thread that had served a request for another tenant a minute earlier, and read that tenant's id from the thread.

A second team on the same platform cached a `byte[]` per thread for serializing responses, grown to fit the largest response seen. Heap usage after each full GC climbed for days and settled at a level proportional to the number of request threads, not to the traffic.

Both bugs come from one fact: a `ThreadLocal` value belongs to a thread, and the thread decides how long it lives. In a thread pool ([13 § 3](13-concurrency-executors-and-completablefuture.md#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)) threads live as long as the application, so a value that was meant to last one request lasts for every request after it. This section shows what `ThreadLocal` is for, how the JDK stores the values, the two leak shapes and the one fix, why `InheritableThreadLocal` does not carry context into a pool, and what virtual threads and scoped values change.

### Mental model

A `ThreadLocal` is a name for a slot, and every thread carries its own set of slots. Think of a hotel where each guest room (a thread) has a safe, and a `ThreadLocal` is a label such as "tenant id" that every room's safe has a compartment for. Code that runs in a room and asks for "tenant id" opens *that room's* compartment; nobody can open another room's safe, so no locking is needed. The catch is the housekeeping: in a hotel whose guests are requests and whose rooms are pooled threads, nobody empties the safe between guests unless the code that filled it does. The next guest opens the compartment and finds the previous guest's papers.

The ownership is easiest to see as the objects involved:

```mermaid
flowchart LR
    T["Thread (a pooled worker)"] -- "threadLocals field" --> M["ThreadLocalMap (one per thread)"]
    M -- "table[i]" --> E["Entry"]
    E -. "weak: the key" .-> K["ThreadLocal object (TENANT)"]
    E -- "strong: the value" --> V["value (tenant id, buffer, context)"]
    S["static final field in TenantContext"] -- strong --> K
```

What to notice: the arrow into the value starts at the thread, not at the `ThreadLocal`. The `ThreadLocal` object is only the key used to find the entry, and the map holds even that weakly; the value is held strongly by the entry, the entry by the map, and the map by the thread. So a value lives as long as its thread unless someone removes it, and a thread that lives forever keeps it forever.

### How it actually works

**What it is for.** A `ThreadLocal<T>` gives each thread "its own, independently initialized copy of the variable", and the class Javadoc names the usual shape: instances "are typically private static fields in classes that wish to associate state with a thread (e.g., a user ID or Transaction ID)" [Doc: ThreadLocal, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ThreadLocal.html). The uses fall into two groups. *Context*: data that the code of one unit of work needs everywhere, set once at the boundary and read deep in the stack: the tenant, the authenticated user, the current transaction, the logging context ([44](44-observability-logging-metrics-slos.md)'s MDC). *Per-thread instances of non-thread-safe helpers*: an object that is costly to create and unsafe to share, given one per thread instead of one per call or one shared behind a lock. `SimpleDateFormat` is the textbook case ("Date formats are not synchronized. It is recommended to create separate format instances for each thread" [Src: JDK 25, java.text.SimpleDateFormat](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/text/SimpleDateFormat.java)); the modern fix for that one is the immutable `DateTimeFormatter` of `java.time`, which needs no `ThreadLocal` ([07 §9](07-java-modern-language-features.md#9-date-and-time-from-date-and-calendar-to-javatime)). A `MessageDigest`, which holds the state of the hash being computed between `update` and `digest`, is a case that remains, and is the example below. A `ThreadLocal` is not shared state with a lock: no thread ever sees another thread's value, so it avoids the questions of [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write) to [§10](#10-safe-publication-final-fields-and-double-checked-locking) by not sharing at all, a form of *thread confinement* that [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization) places among the thread-safety strategies.

**Where the values live.** The values are not stored in the `ThreadLocal`. Each `Thread` has a field `threadLocals` of type `ThreadLocal.ThreadLocalMap`, created on the thread's first `set` or first `get` (which stores the initial value), and a second field, `inheritableThreadLocals`, for `InheritableThreadLocal` values [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). `get` and `set` look up the current thread's map with the `ThreadLocal` object as the key. The map is a small open-addressing hash table written for this purpose alone: the table starts at 16 slots; reaching 2/3 full triggers a full sweep of stale entries, and the table doubles only if it is still at least about half full after that sweep; collisions are resolved by linear probing; each `ThreadLocal` gets its hash code at construction from a shared counter that grows by `0x61c88647`, which "turns implicit sequential thread-local IDs into near-optimally spread multiplicative hash values for power-of-two-sized tables" [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java). Because only the owning thread ever touches its map, none of this needs synchronization.

**Weak keys, strong values, and stale entries.** Each table entry is an `Entry extends WeakReference<ThreadLocal<?>>`: the key is the referent of a weak reference (one that does not keep its referent alive, [09 §7](09-jvm-garbage-collection.md#7-reference-types-cleaner-and-the-end-of-finalization)), and the value is an ordinary field, `Object value`. When nothing else references a `ThreadLocal` object, the collector clears the key and the entry becomes what the source calls a *stale entry*: a `null` key whose value is still strongly held. The map does not use a reference queue, so it learns about stale entries only when it happens to look at them: "since reference queues are not used, stale entries are guaranteed to be removed only when the table starts running out of space" [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java). Concretely, in JDK 25:
- `get` on a direct hit does no cleaning; on a miss, `getEntryAfterMiss` probes onwards and calls `expungeStaleEntry` on every stale slot it passes.
- `set` replaces a stale slot it meets while probing (`replaceStaleEntry`); after adding a new entry it calls `cleanSomeSlots`, which scans a logarithmic number of cells, "a balance between no scanning (fast but retains garbage) and a number of scans proportional to number of elements"; and when the size reaches the threshold, `rehash` first runs `expungeStaleEntries` over the whole table and doubles it only if that did not free enough.
- `remove` clears the entry's key and expunges that slot at once.
- When a thread terminates, `Thread.exit` calls `clearReferences`, which sets `threadLocals` and `inheritableThreadLocals` to `null`, so every value of a dead thread becomes collectable [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java).

In the lab, on a fresh thread, a 1 KB value was set in a `ThreadLocal` that was then dropped; after the collector cleared the `ThreadLocal`, twenty more collection requests left the value reachable, and it was freed only after the same thread set 32 other `ThreadLocal`s, which forced the cleaning above, in 3 of 3 runs [Lab: StaleEntryTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/StaleEntryTest.java). The weak key was designed for one case: a `ThreadLocal` that is itself garbage, such as one held in an instance field of a discarded object. It does not help the common case, a `private static final` field, whose `ThreadLocal` is reachable as long as its class is loaded and so never becomes a stale key at all. For that case the class Javadoc states the lifetime plainly: "Each thread holds an implicit reference to its copy of a thread-local variable as long as the thread is alive and the `ThreadLocal` instance is accessible" [Doc: ThreadLocal, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ThreadLocal.html).

**Initial values and `remove`.** `ThreadLocal.withInitial(supplier)` (since Java 8) creates a `ThreadLocal` whose `initialValue` calls the supplier, and `get` calls it the first time a thread reads without having set; "it may be invoked again in case of subsequent invocations of `remove` followed by `get`" [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java), which the lab confirms: the supplier ran once for two `get`s, and again after a `remove` [Lab: ThreadLocalBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/ThreadLocalBasicsTest.java). `remove` deletes the entry; `set(null)` keeps an entry whose value is `null`, so `remove` is the call that ends a value's life.

**The two leak shapes.**
- *A value left on a pooled thread.* A `ThreadPoolExecutor` keeps its core threads alive between tasks; only threads beyond the core size end after an idle keep-alive time, unless `allowCoreThreadTimeOut` is set [Doc: ThreadPoolExecutor, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html) ([13 § 3](13-concurrency-executors-and-completablefuture.md#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)), and a servlet container's request pool reuses its threads the same way. Whatever one task leaves in a `ThreadLocal` is there for the next task that runs on the same thread. That is a *correctness* bug when the value is context (the next task trusts the tenant or the user it finds, and acts for the wrong one) and a *memory* bug when the value is large (it stays for the life of the pool, once per thread). JEP 506 names both: "if a thread pool is used, the value of a thread-local variable set in one task could, if not properly cleared, accidentally leak into an unrelated task, potentially leading to dangerous security vulnerabilities" [Doc: JEP 506](https://openjdk.org/jeps/506). In the lab, on a one-thread pool, a task that did not set the tenant read the tenant left by the previous task through `LeakyTenantFilter` [Lab: PooledThreadLeakTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/PooledThreadLeakTest.java).
- *A value that pins a class loader.* If the value's class was loaded by a web application's class loader and the thread belongs to the container, which outlives redeploys, the value keeps its class alive, the class keeps its loader alive, and the loader keeps every class of the old deployment, so Metaspace grows with each redeploy. [08 §5](08-jvm-memory-and-class-loading.md#5-class-loaders-delegation-identity-custom-loaders-and-leaks) asserts the mechanism and [Q08.18](08-jvm-memory-and-class-loading.md#q08-18) drills the incident.

**The fix is a boundary, not a cleanup job.** The code that sets the value removes it, in a `finally` block, at the same boundary: the filter, interceptor or task decorator that starts the unit of work ends it, as `TenantFilter` below does. The value then lives exactly as long as the request, whether the handler returns or throws; in the lab the next task on the same thread saw no tenant in both cases [Lab: PooledThreadLeakTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/PooledThreadLeakTest.java). Scattering `remove()` calls through business code, or clearing "just in case" at the start of the next request, leaves every path that forgets as a leak.

**`InheritableThreadLocal`.** This subclass copies values from a parent thread to the threads it creates: "when a child thread is created, the child receives initial values for all inheritable thread-local variables for which the parent has values", and `childValue` can transform the copy; it "is called from within the parent thread before the child is started" [Doc: InheritableThreadLocal, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/InheritableThreadLocal.html). The copy happens once, in the `Thread` constructor, which builds the child's `inheritableThreadLocals` map from the parent's with `ThreadLocal.createInheritedMap` [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Three consequences:
- *Copied at creation, never at submission.* A pool thread is created by whichever thread happened to submit the task that made the pool grow: "By default, even core threads are initially created and started only when new tasks arrive" [Doc: ThreadPoolExecutor, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). It inherits that thread's values at that moment and keeps them for every later task, whoever submits it. In the lab, a one-thread pool created while the submitter's tenant was `acme` still saw `acme` after the submitter switched to `globex` [Lab: InheritableThreadLocalTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/InheritableThreadLocalTest.java). So `InheritableThreadLocal` turns a per-request value into a per-thread one that is wrong for every request but the first.
- *Two independent copies.* After creation, a `set` in the parent is not seen by the child, nor the reverse [Lab: InheritableThreadLocalTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/InheritableThreadLocalTest.java). If the value is a mutable object, both threads hold the same object, and changes through it are shared without any synchronization: the default `childValue` returns its argument [Src: JDK 25, java.lang.InheritableThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/InheritableThreadLocal.java).
- *Opting out.* A thread can be created without the copy: `Thread.Builder.inheritInheritableThreadLocals(false)` (the default is to inherit) [Doc: Thread.Builder, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.Builder.html#inheritInheritableThreadLocals(boolean)), or the five-argument `Thread` constructor with `inheritInheritableThreadLocals` set to `false` (since 9) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); in the lab such a child started with no value [Lab: InheritableThreadLocalTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/InheritableThreadLocalTest.java). The thread's context class loader is inherited the same way, as "a special inheritable thread local" [Doc: Thread, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.html).

Carrying a request's context onto a pool thread correctly means capturing it at *submission* and installing it around the task, with `remove` in `finally`: a task decorator. Executors and `CompletableFuture` are [13 § 11](13-concurrency-executors-and-completablefuture.md#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)'s topic and trace-context propagation is [45](45-opentelemetry.md)'s; [Exercise 11.4](#ex11-4) builds the decorator.

**Virtual threads and scoped values.** Virtual threads ([14](14-concurrency-virtual-threads.md)) support `ThreadLocal` and `InheritableThreadLocal` "just like platform threads", but "because virtual threads can be very numerous, use thread locals only after careful consideration. In particular, do not use thread locals to pool costly resources among multiple tasks sharing the same thread in a thread pool"; a virtual thread is one task, since virtual threads "should never be pooled since each is intended to run only a single task over its lifetime", a per-thread cache caches nothing, and a million threads each holding a copy add up [Doc: JEP 444](https://openjdk.org/jeps/444). The system property `jdk.traceVirtualThreadLocals` prints a stack trace whenever a virtual thread sets a thread-local value, to find them while migrating [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java) [Doc: JEP 444](https://openjdk.org/jeps/444). Scoped values [Final since Java 25, JEP 506] are the replacement designed for one-way context: a value bound for the duration of a call, immutable while bound, and gone when the call returns, with no `remove` to forget [Doc: JEP 506](https://openjdk.org/jeps/506); [14](14-concurrency-virtual-threads.md) teaches them.

### Code

The first example is the problem's tenant context. The approach: keep the `ThreadLocal` private inside a small holder class, so the only way to change it is through methods that name the rule, and put the set and the remove in one decorator at the request boundary.

1. `TenantContext` owns a `private static final ThreadLocal<String>` and exposes `set`, `current` and `clear`; `clear` calls `remove`, not `set(null)`.
2. `RequestHandler` is one step of request handling; filters wrap the next step, the Decorator pattern a servlet filter also uses.
3. `TenantFilter` sets the tenant, calls the next handler inside `try`, and clears in `finally`.
4. `LeakyTenantFilter`, the bug, is the same without the `try`/`finally`.

```java
package dev.interview.concurrency.m11.s11;

import java.util.Objects;
import java.util.Optional;

// The current request's tenant, kept per thread so that code deep in the call stack can read it without a parameter
// (§11). The ThreadLocal is a private static final field, the usual shape: one ThreadLocal object for the whole
// application, one value per thread. Whoever calls set must call clear on the same thread when the unit of work ends,
// or the value stays on that thread for the next piece of work it runs.
public final class TenantContext {

    private static final ThreadLocal<String> TENANT = new ThreadLocal<>();

    private TenantContext() {}

    public static void set(String tenantId) {
        TENANT.set(Objects.requireNonNull(tenantId, "tenantId"));
    }

    public static Optional<String> current() {
        return Optional.ofNullable(TENANT.get());
    }

    // remove(), not set(null): it deletes this thread's entry from its ThreadLocalMap instead of keeping an entry whose
    // value is null.
    public static void clear() {
        TENANT.remove();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s11/TenantContext.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s11/TenantContext.java)</sub>

```java
package dev.interview.concurrency.m11.s11;

import java.util.Objects;

// The fix (§11): the code that sets the ThreadLocal removes it, in a finally block, at the same boundary. The value
// lives exactly as long as the request, whether the handler returns or throws, and the thread goes back to its pool
// with no tenant on it.
public final class TenantFilter implements RequestHandler {

    private final RequestHandler next;

    public TenantFilter(RequestHandler next) {
        this.next = Objects.requireNonNull(next, "next");
    }

    @Override
    public String handle(Request request) {
        TenantContext.set(request.tenantId());
        try {
            return next.handle(request);
        } finally {
            TenantContext.clear();
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s11/TenantFilter.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s11/TenantFilter.java)</sub>

The test that reproduces the problem uses a one-thread pool, so both tasks run on the same worker in a fixed order and nothing depends on scheduling. The first task goes through the leaky filter for tenant `acme`; the second is a task that does not pass through the filter, as the nightly export did, and reads the tenant from the thread:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/PooledThreadLeakTest.java
    @Test
    @DisplayName("M11 §11 · a value left on a single pooled thread is seen by the next task")
    void leakyFilter_nextTaskOnTheSameThreadSeesThePreviousTenant() throws Exception {
        RequestHandler chain = new LeakyTenantFilter(REPORTS);
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            String first = run(pool, () -> chain.handle(new Request("acme", "/invoices")));
            // A task that does not go through the filter (a scheduled export, a health check) on the same thread:
            String second = run(pool, () -> REPORTS.handle(new Request("globex", "/export")));

            assertThat(first).isEqualTo("report /invoices for acme");
            assertThat(second).isEqualTo("report /export for acme"); // another tenant's id, left by the first task
        }
    }
```

With `TenantFilter` in place of `LeakyTenantFilter`, the second task reports `<no tenant>`, and so it does when the handler throws [Lab: PooledThreadLeakTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/PooledThreadLeakTest.java). A missing tenant is a failure the code can detect and reject; a wrong tenant is not.

The second example is the other legitimate use, a per-thread instance of a stateful helper. The approach: `withInitial` gives each thread its own `MessageDigest`, created on that thread's first `get`, and each call resets it before use because the instance outlives the call.

```java
package dev.interview.concurrency.m11.s11;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

// A per-thread instance of a stateful helper (§11). A MessageDigest holds the hash being computed between update
// and digest, so two threads must not share one; creating one per call costs a provider lookup. withInitial gives
// each thread its own instance, created on that thread's first get. Every Java implementation must support SHA-256
// (MessageDigest Javadoc), so the lookup cannot fail on a conforming JDK.
public final class PerThreadDigest {

    private static final ThreadLocal<MessageDigest> SHA_256 = ThreadLocal.withInitial(PerThreadDigest::newSha256);

    private PerThreadDigest() {}

    public static MessageDigest current() {
        return SHA_256.get();
    }

    public static String sha256Hex(String text) {
        MessageDigest digest = SHA_256.get();
        digest.reset(); // the instance outlives this call, so start from a clean state every time
        return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required on every Java platform", e);
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s11/PerThreadDigest.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s11/PerThreadDigest.java)</sub>

In the lab, two `get`s on one thread returned the same instance and another thread got a different one [Lab: ThreadLocalBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/ThreadLocalBasicsTest.java). This pattern is right for a bounded pool of long-lived platform threads; on virtual threads it creates one digest per task, which is what JEP 444 warns about.

The third example shows why `InheritableThreadLocal` does not carry a request's context into a pool. The approach: set a value, let the pool create its worker on the first submit, change the value, and read it from a second task.

1. `InheritedTenant` is `TenantContext` with an `InheritableThreadLocal`.
2. The first `submit` makes the pool create its only worker on the test thread, so the worker copies `acme`.
3. The test thread switches to `globex` and submits again; the worker still has its copy.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/InheritableThreadLocalTest.java
    @Test
    @DisplayName("M11 §11 · InheritableThreadLocal copies at thread creation, not at task submission")
    void pooledThread_keepsTheValueItInheritedWhenItWasCreated() throws Exception {
        InheritedTenant.set("acme");
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            // The pool creates its only worker on the first submit, on this thread, so the worker inherits "acme".
            Optional<String> firstTask = pool.submit(InheritedTenant::current).get(BOUND.toSeconds(), TimeUnit.SECONDS);
            InheritedTenant.set("globex"); // a later request on the submitting thread
            Optional<String> secondTask =
                    pool.submit(InheritedTenant::current).get(BOUND.toSeconds(), TimeUnit.SECONDS);

            assertThat(firstTask).contains("acme");
            assertThat(secondTask).contains("acme"); // not "globex": nothing is copied at submission
        }
    }
```

The last example makes the weak-key mechanism visible. The approach: on a fresh thread, set a value in a `ThreadLocal` created in a helper method, so nothing but the thread's map refers to either; watch both through `WeakReference`s while requesting collections a bounded number of times; then force the map to clean itself by setting enough other `ThreadLocal`s to reach its resize threshold.

1. `setAValueAndDropTheThreadLocal` sets a 1 KB value and returns only weak references to the `ThreadLocal` and the value.
2. The key is collected: the map holds it weakly and nothing else refers to it.
3. The value is not: the thread's map holds it strongly through the stale entry.
4. After 32 more `set`s on the same thread, `cleanSomeSlots` or `rehash` has expunged the stale entry, and the value is collected.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/StaleEntryTest.java
    private static Observed observe() {
        References refs = setAValueAndDropTheThreadLocal();
        boolean keyCollected = awaitCleared(refs.key());
        boolean valueStillReachable = !awaitCleared(refs.value()); // the thread's map still holds it strongly

        List<ThreadLocal<String>> others = new ArrayList<>();
        for (int i = 0; i < OTHER_LOCALS; i++) { // set() runs cleanSomeSlots, and rehash() expunges every stale entry
            ThreadLocal<String> other = new ThreadLocal<>();
            other.set("other-" + i);
            others.add(other);
        }
        boolean valueFreedAfterExpunge = awaitCleared(refs.value());
        others.forEach(ThreadLocal::remove);
        return new Observed(keyCollected, valueStillReachable, valueFreedAfterExpunge);
    }
```

The test asserts all three observations as `true` [Lab: StaleEntryTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/StaleEntryTest.java). Step 3 is the part to remember: dropping the `ThreadLocal` did not free the value, and with a `static final` `ThreadLocal` there is not even a stale key to find.

### Failure modes and operations

- **Data from one request in another.** A value set at the start of a request and not removed is read by the next work on that thread: another user's id, another tenant's filter, a security context with another principal. It appears only when a code path reads the context without setting it (a scheduled job, an async callback, an error path that skipped the filter, a second filter order), so it is intermittent and proportional to how often threads are reused, which is to say always under load [Lab: PooledThreadLeakTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/PooledThreadLeakTest.java) [Doc: JEP 506](https://openjdk.org/jeps/506). Evidence: log the thread name next to the context value, and compare the context with the authenticated request; a mismatch on a reused thread name is the signature. [Q11.28](#q11-28) works through such an incident.
- **Heap that grows with the thread count.** A per-thread cache is multiplied by the number of threads that ever ran the code: a 2 MB buffer on a pool of 400 threads is 800 MB that no GC can reclaim while the threads live, because a live thread is a GC root ([09 §1](09-jvm-garbage-collection.md#1-reachability-gc-roots-and-what-a-collector-guarantees)) and the path from it to the value is all strong references [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java). The footprint is set by how many threads the pool created at its busiest and by the largest value each of them ever held, and it stays there; raising the pool's maximum size raises it again. In a heap dump the retained size sits under `java.lang.Thread` objects, through the `threadLocals` field and `ThreadLocal$ThreadLocalMap$Entry` objects ([10 §8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size) reads dominator trees).
- **Metaspace that grows on every redeploy.** A value whose class belongs to the redeployed application, left on a container thread, keeps the whole old deployment's class loader alive ([08 §5](08-jvm-memory-and-class-loading.md#5-class-loaders-delegation-identity-custom-loaders-and-leaks)). A class can be unloaded only when its defining loader can be reclaimed [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7), so one value is enough. Restarting the process instead of redeploying in place, the usual container deployment, hides it; it reappears in application servers and in test suites that reload contexts.
- **Context missing on another thread.** The reverse failure: work moved to an executor, a `CompletableFuture` stage, a parallel stream or a reactive scheduler runs on a thread that never had the value, so the tenant is absent, the security context is anonymous, or the transaction is not there, because Spring binds it to the thread [Src: spring-tx 7.0.10, TransactionSynchronizationManager](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-tx/src/main/java/org/springframework/transaction/support/TransactionSynchronizationManager.java) ([17 §3](17-spring-transactions.md#3-transactional-through-the-proxy)). Fixing it with `InheritableThreadLocal` moves the bug to the wrong-value case above; the fix is capture at submission and restore around the task ([13 § 11](13-concurrency-executors-and-completablefuture.md#11-context-propagation-across-thread-pools-mdc-security-context-and-traces), [Exercise 11.4](#ex11-4)).
- **Virtual threads.** A per-thread cache that was bounded by the pool size becomes one instance per task, and context in `ThreadLocal`s is copied into each child created with inheritance. Run with `-Djdk.traceVirtualThreadLocals` during migration to find each `set` on a virtual thread [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java) [Doc: JEP 444](https://openjdk.org/jeps/444); [14](14-concurrency-virtual-threads.md) covers the migration.
- **Configuration and deployment.** The JDK has no setting that bounds or clears `ThreadLocal` values; the controls are in the application (the boundary that removes) and in the pool (its maximum size, and whether idle threads are retired, which frees their maps [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java)). Spring Security's context strategy is set JVM-wide with the system property `spring.security.strategy`, default `MODE_THREADLOCAL` [Src: spring-security-core 7.1.2, SecurityContextHolder](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/core/context/SecurityContextHolder.java); switching it to `MODE_INHERITABLETHREADLOCAL` has the pool problem described above.

> [!IMPORTANT]
> **Production scenario: heap grows on a busy server, one `byte[]` per worker thread.** *As the interviewer frames it:* "Our JSON gateway keeps a reusable output buffer per thread in a `ThreadLocal<byte[]>`, grown whenever a response does not fit. It runs with 400 request threads. Old-generation occupancy after each full GC has climbed from 600 MB to 3 GB over a week and is now close to the limit. Traffic is flat. There is no unbounded map in the code. What is going on and how do you fix it?"
> **Reasoning.** Live-set growth with flat traffic means something long-lived is accumulating; with no unbounded collection, look at the long-lived *holders*, and threads are the longest-lived objects in a server. A heap dump's dominator tree ([10 §8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)) shows the retained size under `java.lang.Thread` instances, each through `threadLocals` → `ThreadLocalMap` → `Entry.value` → one large `byte[]`: each thread's buffer was grown to the largest response *that thread* ever wrote, and as rare large responses reached more of the 400 threads, more buffers reached the maximum. Nothing frees them, because each value is strongly reachable from a live thread, and the `ThreadLocal` is a `static final` field, so weak keys never come into play [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java). Fix: bound the per-thread buffer (keep it only below a size cap and allocate large ones per request), or replace the per-thread cache with a bounded pool shared by all threads; if the buffer is per request anyway, allocate it per request and let the young generation reclaim it. Prevention: no per-thread cache without a size cap, and a review rule that multiplies every per-thread structure by the maximum thread count, including virtual threads, where there is no maximum.

> [!NOTE]
> **Framework vs language.** Java provides `ThreadLocal` and `InheritableThreadLocal`, with no notion of a request or a transaction. Spring builds its request-scoped state on them: `RequestContextHolder` keeps the current request's attributes in a `NamedThreadLocal` (or a `NamedInheritableThreadLocal` when asked to) [Src: spring-web 7.0.10, RequestContextHolder](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-web/src/main/java/org/springframework/web/context/request/RequestContextHolder.java), and its `RequestContextFilter` sets it and resets it in `finally`, defaulting to non-inheritable "to avoid side effects on spawned background threads", with a warning not to enable inheritance with "a JDK `ThreadPoolExecutor`" [Src: spring-web 7.0.10, RequestContextFilter](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-web/src/main/java/org/springframework/web/filter/RequestContextFilter.java). `TransactionSynchronizationManager` keeps the bound connections and the transaction's name, read-only flag, isolation level and active flag in `static final` `NamedThreadLocal`s [Src: spring-tx 7.0.10, TransactionSynchronizationManager](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-tx/src/main/java/org/springframework/transaction/support/TransactionSynchronizationManager.java), and Spring Security's default `ThreadLocalSecurityContextHolderStrategy` keeps the security context in a `ThreadLocal` [Src: spring-security-core 7.1.2, ThreadLocalSecurityContextHolderStrategy](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/core/context/ThreadLocalSecurityContextHolderStrategy.java). That is why a `@Transactional` method's transaction and the authenticated user do not follow work onto another thread ([17 §3](17-spring-transactions.md#3-transactional-through-the-proxy) for transactions, [13 § 11](13-concurrency-executors-and-completablefuture.md#11-context-propagation-across-thread-pools-mdc-security-context-and-traces) for propagation), and why Spring offers `TaskDecorator`, whose "primary use case is to set some execution context around the task's invocation" [Src: spring-core 7.0.10, TaskDecorator](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/TaskDecorator.java). The clean-up guarantee is Spring's filter code, not a property of `ThreadLocal`: context your own code sets is yours to remove.

> [!NOTE]
> **Version notes.** Java 1.2: `ThreadLocal` and `InheritableThreadLocal` [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java). Java 5: `remove()` added (`@since 1.5`); before it, the only way to end a value's life on a pooled thread was `set(null)`, which keeps the entry [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java). Java 8: `withInitial` (`@since 1.8`) replaces the anonymous subclass overriding `initialValue`. Java 9: the five-argument `Thread` constructor can opt out of inheritance [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Java 21: `Thread.Builder` with `inheritInheritableThreadLocals`, and virtual threads, which always support thread-local variables (the previews allowed threads without them) [Doc: JEP 444](https://openjdk.org/jeps/444); scoped values in preview [Doc: JEP 446](https://openjdk.org/jeps/446). Java 25: scoped values final [Final since Java 25, JEP 506] [Doc: JEP 506](https://openjdk.org/jeps/506).

### Best practices and anti-patterns

- **Keep each `ThreadLocal` `private static final` inside one small holder class with intention-revealing methods**, because the field is then one key for the whole application (no stale keys, no accidental second instance) and every `set` and `remove` goes through code you can search [Doc: ThreadLocal, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ThreadLocal.html).
- **Set and remove at the same boundary, with `remove()` in `finally`**: a filter, an interceptor, a task decorator, because the value then lives exactly as long as the unit of work on every path, including exceptions [Lab: PooledThreadLeakTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/PooledThreadLeakTest.java).
- **Use `remove()`, not `set(null)`**, because `set(null)` keeps the entry in the thread's map with a `null` value, so `get()` returns `null` from then on even for a `withInitial` local, while `remove()` deletes the entry and expunges its slot, and the next `get()` computes the initial value again [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java) [Lab: ThreadLocalClearingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/ThreadLocalClearingTest.java).
- **Pass data as parameters when the call chain is yours**, and reserve `ThreadLocal` for context that crosses code you do not control (framework callbacks, logging), because a parameter is visible, typed, and cannot leak to the next request.
- **Do not use `InheritableThreadLocal` for request context in code that uses pools**; capture the context at submission and install it around the task instead, because inheritance copies at thread creation, which in a pool is an arbitrary earlier moment [Lab: InheritableThreadLocalTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/InheritableThreadLocalTest.java) [Doc: ThreadPoolExecutor, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html).
- **Cap per-thread caches, and do not cache per thread on virtual threads**, because their total size is the per-thread size times every thread that ran the code, and JEP 444 advises against pooling costly resources in thread locals [Doc: JEP 444](https://openjdk.org/jeps/444).
- **Store immutable values (records, `String`s)** in context `ThreadLocal`s, because a copy that reaches another thread (by inheritance or a decorator) then shares nothing mutable ([§10](#10-safe-publication-final-fields-and-double-checked-locking), [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)).
- **Prefer scoped values for one-way context in new Java 25 code**, because the binding ends when the call returns and a callee cannot change it (there is no `set`), so there is nothing to forget; a callee can only rebind the value for its own callees, and the caller's binding is back when that nested call returns [Doc: JEP 506](https://openjdk.org/jeps/506) [Lab: ScopedValueRebindingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/ScopedValueRebindingTest.java) ([14](14-concurrency-virtual-threads.md)).
- **Security:** treat a context value found on a thread as untrusted unless the code that set it is in the same request's call path, and make security-relevant reads fail closed when the value is absent, because a leaked tenant or principal from a previous request is exactly the "dangerous security vulnerability" JEP 506 describes, and an absent value is detectable while a wrong one is not [Doc: JEP 506](https://openjdk.org/jeps/506).

### Misconceptions and traps

- **"Weak keys mean a `ThreadLocal` cannot leak."** Correction: only the key is weak; the value is strongly held by the thread's map until the entry is removed or expunged, and expunging happens only when a later `get` miss, `set` or `remove` on the same thread passes the stale slot or the table fills [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java) [Lab: StaleEntryTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/StaleEntryTest.java). And a `static final` `ThreadLocal` never becomes a stale key in the first place. Why it exists: "`ThreadLocalMap` uses weak references" is the one internal fact most people remember, and it sounds like the leak protection it is not.
- **"`InheritableThreadLocal` passes context to the tasks I submit to a pool."** Correction: it copies values once, when a thread is created; a pool thread keeps what it copied from whichever thread caused its creation, and nothing is copied at submission [Doc: InheritableThreadLocal, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/InheritableThreadLocal.html) [Lab: InheritableThreadLocalTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/InheritableThreadLocalTest.java). Why it exists: it works in a quick test, where the pool's first thread is created by the first request and the test sends only one.
- **"`ThreadLocal` is thread-safe storage for shared data."** Correction: it shares nothing; each thread has its own value, so a value one thread sets is invisible to the others, and it cannot be used to publish or coordinate anything [Lab: ThreadLocalBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/ThreadLocalBasicsTest.java). What it gives is confinement ([§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)). The exception is an object reachable from two threads' values (an inherited mutable object), which is shared and needs synchronization like any other. Why it exists: it appears in lists of "thread-safety tools" next to locks and atomics, and its name suggests a variable that threads use safely together.
- **"The value goes away when the request ends."** Correction: it goes away when the thread ends or when code removes it; in a pool the thread does not end [Doc: ThreadLocal, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ThreadLocal.html) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Why it exists: frameworks clear their own context in filters, so in a framework-only code base the value does disappear at the end of the request, and developers generalize from that.
- **"Virtual threads make `ThreadLocal` free."** Correction: virtual threads support thread-locals fully, but each of possibly millions of threads holds its own copies, a per-thread cache becomes a per-task allocation, and inheritance copies every inheritable value into each child [Doc: JEP 444](https://openjdk.org/jeps/444) [Doc: JEP 506](https://openjdk.org/jeps/506). Why it exists: virtual threads are cheap to create, which is read as "everything about a thread is cheap".

Drilled in [Q11.27](#q11-27) and [Q11.28](#q11-28), and practised in [Exercise 11.4](#ex11-4).

## 12. Thread-safety strategies: confinement, immutability and synchronization
### The problem it solves

A shop's checkout service is a Spring singleton bean. To avoid passing the order through five private methods, a developer stores it in a field, `currentOrder`, at the start of `checkout` and reads it in the helper methods. Every unit test passes, and so does the integration suite, which sends one request at a time. In production, a few customers a day receive a receipt for someone else's order, always during the lunch peak, never reproducibly. A month later the same team ships a report job that keeps a `static final SimpleDateFormat` to parse dates; once the job is moved onto an eight-thread pool, it starts failing with an occasional `NumberFormatException` on dates that are clearly valid, and a few reports carry dates that nobody typed.

Nothing in either class is a misuse of a lock, a `volatile` or a `ThreadLocal`: neither class uses any. Both bugs were decided earlier, when someone put mutable state where several threads could reach it and chose no strategy for it. The previous sections gave the mechanisms: atomicity ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)), monitors ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)), happens-before ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)), `volatile` ([§9](#9-volatile-visibility-and-ordering-without-atomicity)), safe publication ([§10](#10-safe-publication-final-fields-and-double-checked-locking)) and per-thread values ([§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)). This section is about choosing among them, per piece of state, *before* writing the code, and about the strategy most backend code should start from: state that is not shared or not mutable needs no mechanism at all.

### Mental model

Picture an office where several clerks work on the same files. There are four ways to stop them from spoiling each other's work, and they are listed in the order an office manager would try them:
1. **Give each clerk their own copy.** What only one clerk ever touches cannot be spoiled by another (confinement).
2. **Hand out printed documents nobody may edit.** Everyone may read them at once; a change is a new print run (immutability).
3. **Send the work to a counter that serves one request at a time.** The clerks do not coordinate; the counter does it for them (delegation to a thread-safe class).
4. **Put the shared ledger in a room with one key**, and require every clerk, even one who only wants to read, to take the key (synchronization).

The first two remove the problem; the last two manage it, and the fourth is the one where every forgotten rule is a bug. Choosing a strategy is a walk down this tree, one piece of state at a time:

```mermaid
flowchart TD
    S["A piece of state"] --> Q1{"Can more than one thread reach it?"}
    Q1 -- "no" --> C["Confine it: a local, one owner thread, a per-request object, a ThreadLocal"]
    Q1 -- "yes" --> Q2{"Does it change after it is published?"}
    Q2 -- "no" --> I["Make it immutable and publish it safely (§10)"]
    Q2 -- "yes" --> Q3{"Does one thread-safe class cover every action on it, as one call each?"}
    Q3 -- "yes" --> D["Delegate: ConcurrentHashMap, atomics, BlockingQueue (12)"]
    Q3 -- "no" --> L["Synchronize: one lock per invariant, held for every read and write"]
```

What to notice: locking is the last box, not the first. Each "no" higher in the tree removes a whole class of bugs, while a lock only works if every access, in every class that touches the state, remembers to take it.

### How it actually works

**What "thread-safe" means.** A class is thread-safe when it keeps its invariants (the conditions on its state that must hold whenever no operation is in progress, such as "spent never exceeds the limit") and does what its documentation says however the calls of several threads interleave, without the callers adding any synchronization of their own. Two properties have to be present for a class to need any strategy at all: the state is *shared* (two threads can reach it) and it is *mutable* (someone writes it after it is published). The JLS draws the first line for you: "all instance fields, static fields, and array elements are stored in heap memory" and can be shared, while "local variables …, formal method parameters …, and exception handler parameters … are never shared between threads and are unaffected by the memory model" [Doc: JLS 25 §17.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.1). A data race needs two conflicting accesses to the same shared variable, at least one of them a write, not ordered by happens-before [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5), so removing either property removes the race. That is why the first two strategies come first.

**Strategy 1: do not share (confinement).** An object that only one thread can reach is safe whatever it is, even a `HashMap` or a `StringBuilder`. There are four common forms:
- *Stack confinement.* Locals and parameters belong to one thread. The catch, and a frequent interview follow-up: a local *reference* to a heap object confines the reference, not the object. `List<Order> batch = repository.cache();` gives you a private pointer to a list that any other holder of the same reference can change, so it is not confined ([08](08-jvm-memory-and-class-loading.md) makes the same point about frames and the heap). An object created inside a method stays confined only while it does not *escape*: it is not stored in a field, not passed to code that keeps it or hands it to another thread, and not returned to a caller that shares it [Doc: JLS 25 §17.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.1).
- *Thread confinement.* One thread owns the object and every operation on it runs on that thread; other threads send it work instead of touching it. A single-thread executor is the simplest owner: "Tasks are guaranteed to execute sequentially, and no more than one task will be active at any given time" [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java), and "actions in a thread prior to the submission of a `Runnable` to an `Executor` *happen-before* its execution begins" [Doc: java.util.concurrent, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility), so the data a caller hands over is visible to the owner, and the owner's own tasks are ordered by program order on its thread. `ConfinedTally` below keeps a plain `HashMap` this way. A per-thread value ([§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)) is thread confinement with the JDK doing the bookkeeping.
- *Per-request objects.* An object created for one request and dropped when it ends is reached only by the thread that handles the request, as long as the request stays on one thread. Spring's request scope is this idea as a container feature: a new instance per HTTP request, whose internal state "other instances created from the same … bean definition do not see" [Doc: Spring Framework 7.0 reference, Bean Scopes](https://docs.spring.io/spring-framework/reference/core/beans/factory-scopes.html) ([15](15-spring-ioc-and-bean-lifecycle.md) teaches scopes).
- *Hand-off (serial confinement).* An object can move from one owner to the next if the handing thread stops touching it after the hand-off and the hand-off itself is a happens-before edge: "actions in a thread prior to placing an object into any concurrent collection *happen-before* actions subsequent to the access or removal of that element from the collection in another thread" [Doc: java.util.concurrent, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility). A producer that fills a buffer and puts it on a `BlockingQueue` ([12 § 10](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)) gives it away.

**Strategy 2: do not mutate (immutability).** An object whose state cannot change after construction can be read by any number of threads at once with no lock, because there is no write for a read to race with. Records with immutable components, `String`, `LocalDate` and unmodifiable copies such as `Map.copyOf` are the everyday tools; how to build such a class, and why `final` fields are necessary but not sufficient (a `final` reference to a mutable `List` is still mutable state), is [02 §5](02-java-equality-immutability-records.md#5-immutability)'s topic. The memory model adds the part that makes immutability a concurrency strategy: a thread that sees a reference to an object after its constructor finished is guaranteed to see the correct values of its `final` fields, even if the reference reached it through a data race [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5) ([§10](#10-safe-publication-final-fields-and-double-checked-locking)). An object that is only *effectively* immutable (never changed after publication, but without `final` fields) still needs a safe publication. State that must change is then modelled as a sequence of immutable values: build a new `PriceList` and publish it through a `volatile` field ([§9](#9-volatile-visibility-and-ordering-without-atomicity)) or an `AtomicReference` ([12 § 5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)), so that each reader sees one complete version, never a mix ([Exercise 11.3](#ex11-3) builds this).

**Strategy 3: delegate to a thread-safe class.** If all of a class's shared state lives in one thread-safe object and every operation is a single call on it, the class is thread-safe without any locking of its own; `ViewCounts` ([source](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s12/ViewCounts.java)) keeps its counts in a `ConcurrentHashMap` and updates them with `merge`, which the map performs atomically [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). Delegation stops working in two situations, and both are the usual review findings:
- *A compound action over several calls*: `containsKey` then `put`, `get` then `put`, which [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write) showed racing on a `ConcurrentHashMap`. The fix is an atomic operation of the class (`computeIfAbsent`, `merge`) or a lock around the sequence.
- *An invariant that spans two thread-safe objects*: a map of views per page and a separate `AtomicLong` total are each thread-safe, but "the total equals the sum of the map" is not protected by either, and a reader can see one updated without the other. Two thread-safe parts do not make a thread-safe whole.

The legacy synchronized collections show the same limit from the other side. `Vector`, `Hashtable` and the `Collections.synchronizedList`-style wrappers lock each method ([Q04.08](04-java-collections-internals.md#q04-08), [Q04.12](04-java-collections-internals.md#q04-12)), yet the wrapper's own Javadoc requires the caller to lock around iteration: "It is imperative that the user manually synchronize on the returned collection when traversing it" [Src: JDK 25, java.util.Collections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Collections.java). How `Hashtable`, a synchronized wrapper and `ConcurrentHashMap` differ inside is [Q12.20](12-concurrency-locks-atomics-collections.md#q12-20)'s question.

**Strategy 4: synchronize.** When state is shared, mutable, and its invariants span more than one call or more than one variable, guard it with a lock. The rules are few and strict:
- *One lock per invariant.* All the variables that take part in one invariant are guarded by the same lock, so the invariant is checked and restored inside one critical section. `SpendingLimit` below keeps `0 ≤ spent ≤ limit` with one lock around the check and the update.
- *Every access takes it, reads included.* A read outside the lock is a data race; besides seeing a half-done update, it may see a stale value, because only the unlock-to-lock edge orders it after the writer [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)). A getter, a `toString` used in a log line, or a metrics callback that reads the field without the lock breaks the strategy for the whole class.
- *Write down which lock guards which field.* The JDK ships no annotation for this; a comment next to the field (`// guarded by lock`) is the portable form, and it is what makes a later unlocked read visible in review.
- *Keep the lock private and the critical section short*: a private lock object so that no outside code can hold it ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)), and no I/O or remote call inside, because every waiting thread waits for the slowest holder ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)'s Production scenario). Taking two locks in different orders in different code paths leads to deadlock, which [12 § 4](12-concurrency-locks-atomics-collections.md#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection) covers.
A lock also turns its critical section into serial work: the more threads compete for it, the larger the share of time that cannot run in parallel, which is what Amdahl's Law bounds ([§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)).

**Stateless services: the backend default.** In a Spring application most beans are singletons: "Only one shared instance of a singleton bean is managed", and every request for it returns that one instance [Doc: Spring Framework 7.0 reference, Bean Scopes](https://docs.spring.io/spring-framework/reference/core/beans/factory-scopes.html), so every request thread calls the same object concurrently. The design that makes this safe without a single lock is the *stateless service*: per-request data travels in parameters, locals and return values (stack confinement), and the fields are `final` references to collaborators that are themselves safe to share (repositories, HTTP clients, immutable configuration). The Spring reference states the same rule in its own terms: "As a rule, you should use the prototype scope for all stateful beans and the singleton scope for stateless beans" [Doc: Spring Framework 7.0 reference, Bean Scopes](https://docs.spring.io/spring-framework/reference/core/beans/factory-scopes.html). A stateless service still has to think about threads in two places: the collaborators it shares (a cache it fills, a client it configures) and anything it hands to another thread.

**Documenting thread safety.** The JDK states its choice class by class, and that is the habit to copy: `HashMap` and `ArrayList` say "Note that this implementation is not synchronized" [Src: JDK 25, java.util.HashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/HashMap.java) [Src: JDK 25, java.util.ArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/ArrayList.java); `StringBuilder` says its instances "are not safe for use by multiple threads" [Src: JDK 25, java.lang.StringBuilder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/StringBuilder.java); `SimpleDateFormat` says "Date formats are not synchronized. It is recommended to create separate format instances for each thread. If multiple threads access a format concurrently, it must be synchronized externally", and points to `DateTimeFormatter` "as an immutable and thread-safe alternative" [Src: JDK 25, java.text.SimpleDateFormat](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/text/SimpleDateFormat.java), whose own specification reads "This class is immutable and thread-safe" [Src: JDK 25, java.time.format.DateTimeFormatter](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/time/format/DateTimeFormatter.java). The `SimpleDateFormat` failure of the problem paragraph follows from its design: parsing and formatting work through a `Calendar` stored in a field of the format, which "is used for both formatting and parsing" [Src: JDK 25, java.text.DateFormat](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/text/DateFormat.java), so two threads in `parse` at once overwrite each other's intermediate state. A class comment that says which of four cases applies (immutable; thread-safe; thread-safe only if callers lock around compound actions, like the synchronized wrappers; not thread-safe, so confine it) spares every caller from reading the code to find out.

### Code

The first example is the problem's checkout service. The approach: keep the same dependency, a `Pricing` collaborator, and change only where the order lives, so the difference between the two classes is exactly one field.
1. `StatefulCheckoutService` writes the order into the field `currentOrder`, prices it, and reads the field again to build the receipt.
2. `StatelessCheckoutService` keeps the order in its parameter; its only field is the `final` reference to `Pricing`.
3. Both are meant to be one shared instance, as a singleton bean is.

```java
package dev.interview.concurrency.m11.s12;

import java.util.Objects;

// The bug (§12): one instance serves every request thread, and it keeps "the current order" in a field. The
// field is shared mutable state with no protection, so a request that is slow in pricing can finish with the order
// id that another request wrote in the meantime. In a single-threaded test it is always right.
public final class StatefulCheckoutService implements CheckoutService {

    private final Pricing pricing;
    private Order currentOrder; // shared by every thread that calls checkout

    public StatefulCheckoutService(Pricing pricing) {
        this.pricing = Objects.requireNonNull(pricing, "pricing");
    }

    @Override
    public Receipt checkout(Order order) {
        currentOrder = order;
        long total = pricing.totalOf(currentOrder);
        return new Receipt(currentOrder.id(), total); // reads the field again: whose order is it now?
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s12/StatefulCheckoutService.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s12/StatefulCheckoutService.java)</sub>

```java
package dev.interview.concurrency.m11.s12;

import java.util.Objects;

// The fix (§12): the per-request data stays in parameters and locals, which each thread has on its own stack.
// The only field is a final reference to a collaborator that is itself safe to share, so the service has no shared
// mutable state of its own and needs no lock.
public final class StatelessCheckoutService implements CheckoutService {

    private final Pricing pricing;

    public StatelessCheckoutService(Pricing pricing) {
        this.pricing = Objects.requireNonNull(pricing, "pricing");
    }

    @Override
    public Receipt checkout(Order order) {
        long total = pricing.totalOf(order);
        return new Receipt(order.id(), total);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s12/StatelessCheckoutService.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s12/StatelessCheckoutService.java)</sub>

The `PriceList` both services receive is the immutable strategy at work: a record whose only component is a `Map.copyOf` copy, read by every thread with no lock [Lab: SharedServiceStateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedServiceStateTest.java).

To show the bug without depending on luck, the test forces the overlap instead of hoping for it. The approach: hold Alice's checkout inside pricing, run Bob's checkout to the end on another thread, then let Alice's finish.
1. `SlowFirstPricing` (a test double) blocks the first `totalOf` call on a latch, after computing Alice's total.
2. Once Alice's checkout is held inside pricing, Bob's checkout runs on the pool's second thread and returns.
3. The test releases the latch, and Alice's checkout reads `currentOrder` to build its receipt.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedServiceStateTest.java
    @Test
    @DisplayName("M11 §12 · a mutable field in a shared service mixes requests only through shared state:"
            + " the stateful service, overlapped, returns Bob's order id with Alice's total")
    void statefulService_overlappedCheckout_returnsAnotherRequestsOrderId() throws Exception {
        SlowFirstPricing pricing = new SlowFirstPricing(PRICES);
        Receipt alice = checkoutOverlapped(new StatefulCheckoutService(pricing), pricing);

        assertThat(alice).isEqualTo(new Receipt("order-bob", 3_000L));
    }

    private static Receipt checkoutOverlapped(CheckoutService service, SlowFirstPricing pricing) throws Exception {
        try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
            try {
                Future<Receipt> alice = requests.submit(() -> service.checkout(ALICE));
                pricing.awaitFirstCallInside(); // Alice's checkout is now held inside pricing
                Receipt bob = requests.submit(() -> service.checkout(BOB)).get(BOUND_SECONDS, TimeUnit.SECONDS);
                assertThat(bob).isEqualTo(new Receipt("order-bob", 200L));
                pricing.releaseFirstCall();
                return alice.get(BOUND_SECONDS, TimeUnit.SECONDS);
            } finally {
                pricing.releaseFirstCall(); // never leave a pool thread held, or closing the pool would wait
            }
        }
    }
```

The result is determined, not raced. Every access to `currentOrder` is ordered by happens-before edges: Alice's write comes before her `countDown` on the latch the test waits for, the test's `submit` comes before Bob's write [Doc: java.util.concurrent, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility), Bob's whole checkout comes before the test's `Future.get` returns [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java), and the test's release comes before Alice's `await` returns [Src: JDK 25, java.util.concurrent.CountDownLatch](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CountDownLatch.java). Bob's write is therefore the last write before Alice's read in happens-before order, and with no write racing with it, that is the only value Alice's read may see [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Alice is charged her own total, 3,000 cents, on a receipt that names Bob's order. The stateless service, overlapped the same way, returns Alice's own receipt [Lab: SharedServiceStateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedServiceStateTest.java). Without the forced overlap, the same test class runs eight threads of 500 checkouts each: the stateless service is asserted correct on every receipt in 20 repetitions, and the stateful one only against its permitted set (every receipt names some submitted order and carries some submitted total), because whether it mixes on a given run is up to the scheduler [Lab: SharedServiceStateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedServiceStateTest.java).

The second example is thread confinement. The approach: keep a plain `HashMap`, which is not thread-safe, and make sure only one thread ever touches it, by turning every public method into a task for a single-thread executor.
1. `record` submits a `merge` to the owner executor and returns at once.
2. `snapshot` submits a copy of the map and waits for it with a bound. The executor's queue is a `LinkedBlockingQueue` [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java), which "orders elements FIFO" [Src: JDK 25, java.util.concurrent.LinkedBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/LinkedBlockingQueue.java), so the snapshot runs after every `record` call that returned before it.
3. `close` shuts the owner down (`ExecutorService` is `AutoCloseable` since Java 19).

```java
package dev.interview.concurrency.m11.s12;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// "Don't share" by thread confinement (§12): a plain HashMap, which is not thread-safe, owned by one thread. Any
// thread may call record or snapshot; both only submit a task to a single-thread executor, and only those tasks touch
// the map. The executor runs its tasks one at a time, and submitting a task happens-before the task runs, so the map
// needs no lock. No task here can throw, so the owner thread is never replaced.
public final class ConfinedTally implements AutoCloseable {

    private final ExecutorService owner = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("tally-owner").daemon(true).factory());
    private final Map<String, Long> counts = new HashMap<>(); // touched only by tasks running on owner

    public void record(String key) {
        owner.execute(() -> counts.merge(key, 1L, Long::sum));
    }

    // Runs after every record call that returned before this call, because the executor runs tasks in order.
    public Map<String, Long> snapshot(Duration timeout)
            throws InterruptedException, ExecutionException, TimeoutException {
        return owner.submit(() -> Map.copyOf(counts)).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() {
        owner.close();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s12/ConfinedTally.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s12/ConfinedTally.java)</sub>

In the lab, eight threads recording 1,000 keys each always left exactly 4,000 `even` and 4,000 `odd` in 20 repetitions [Lab: ConfinementTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/ConfinementTest.java). The cost of this design is a queue: every call is a task, and the owner's speed caps the throughput.

The third example is the last box of the tree: shared, mutable state with an invariant. The approach: one private lock guards the only mutable field, the check and the update of `tryCharge` run inside one critical section, and the read takes the same lock.
1. Validate the argument outside the lock (it touches no shared state).
2. Inside the lock, refuse the charge if it would break `spent ≤ limit`, otherwise apply it.
3. `remainingCents` reads under the same lock, for visibility.

```java
package dev.interview.concurrency.m11.s12;

// "Synchronize" (§12): shared mutable state with an invariant, 0 <= spentCents <= limitCents, guarded by one
// private lock on every read and every write. The check and the update of tryCharge run under the same lock, so two
// threads can never both pass the check for the last cent.
public final class SpendingLimit {

    private final Object lock = new Object();
    private final long limitCents;
    private long spentCents; // guarded by lock

    public SpendingLimit(long limitCents) {
        if (limitCents < 0) {
            throw new IllegalArgumentException("limitCents must not be negative: " + limitCents);
        }
        this.limitCents = limitCents;
    }

    public boolean tryCharge(long cents) {
        if (cents <= 0) {
            throw new IllegalArgumentException("cents must be positive: " + cents);
        }
        synchronized (lock) {
            if (spentCents + cents > limitCents) {
                return false;
            }
            spentCents += cents;
            return true;
        }
    }

    public long remainingCents() {
        synchronized (lock) { // a read needs the lock too, for visibility (§6)
            return limitCents - spentCents;
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/s12/SpendingLimit.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s12/SpendingLimit.java)</sub>

In the lab, 8,000 one-cent charges from eight threads against a 5,000-cent limit approved exactly 5,000 and left 0 in 20 repetitions; `ViewCounts`, the delegation example, counted all 8,000 views recorded through `merge` [Lab: GuardedAndDelegatedStateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/GuardedAndDelegatedStateTest.java). The date parsers of the problem paragraph are in the same lab: `DayParser` ([source](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s12/DayParser.java), one shared `DateTimeFormatter`) and one `SimpleDateFormat` per thread parsed all 365 days of 2026 correctly on eight threads in every repetition, while `LegacyDayParser` ([source](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/s12/LegacyDayParser.java), one shared `SimpleDateFormat`) is asserted only against its permitted set: the right day, a wrong day or an exception [Lab: SharedFormatterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedFormatterTest.java).

### Failure modes and operations

- **Stateful singletons.** A field in a shared bean that holds request data mixes requests only when two requests overlap inside the window between the write and the last read, so the failure rate rises with load and is zero in single-threaded tests. In three manual runs of the lab classes on 2026-12-19 (JDK 25.0.5.1, 4 CPUs), eight threads of 500 checkouts through `StatefulCheckoutService` produced 1,663, 1,051 and 1,010 receipts out of 4,000 that did not match their order; the test suite asserts only the permitted set [Lab: SharedServiceStateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedServiceStateTest.java). Evidence in production: log a request id with the business identifiers the response carries, and alert on mismatches; a list of the fields of every singleton bean that are not `final`, or whose type is mutable, is the review check.
- **A shared non-thread-safe helper.** `SimpleDateFormat`, `StringBuilder`, `MessageDigest` or a `HashMap` cache stored in a `static` or singleton field fails under concurrency with exceptions that look like bad input or with silently wrong data. In the same three manual runs, eight threads parsing the 365 days of 2026 through one shared `SimpleDateFormat` returned 1,271, 1,166 and 442 wrong days and threw 407, 325 and 90 exceptions out of 2,920 parses (mostly `NumberFormatException`, a few `ArrayIndexOutOfBoundsException`); the tests assert only the permitted set [Lab: SharedFormatterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedFormatterTest.java). The wrong days are the worse half: they raise no error.
- **Delegation that does not cover the whole action.** Compound actions over a thread-safe collection ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)), an invariant split across two thread-safe objects, or iteration over a synchronized wrapper without holding its lock [Src: JDK 25, java.util.Collections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Collections.java). Each part is safe and the result is still wrong, which is why "we use `ConcurrentHashMap`" is not a review answer.
- **Inconsistent locking.** Most paths take the lock and one does not: a getter, a `toString` or `equals` used by logging, a JMX or metrics callback that runs on the monitoring thread. Those paths race with the writers [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) and may read stale or half-updated state, typically only in production, where the monitoring thread exists.
- **Confinement broken by escape.** A confined object passed to a callback, a `CompletableFuture` stage, a parallel stream or an asynchronous logger now has a second thread; a getter that returns an internal mutable collection hands it to every caller. A single-thread executor confines state to its tasks, not to one `Thread` object: if a task throws and kills the worker, "a new one will take its place" [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java), so per-thread values set by the old worker are gone.
- **Behavior under load.** Each strategy has its own saturation shape. A lock serializes its critical section, so throughput stops rising once the lock is busy, and waiting threads appear as `BLOCKED` in thread dumps ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) and as `jdk.JavaMonitorEnter` events in JFR ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)); [Q11.29](#q11-29) works through that ceiling. Thread confinement turns contention into queueing: `newSingleThreadExecutor` works "off an unbounded queue" [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java), so when callers submit faster than the owner runs, the queue, and the heap, grows; a bounded queue and a rejection policy are [13 § 4](13-concurrency-executors-and-completablefuture.md#4-rejection-policies-unbounded-queues-and-back-pressure)'s. Immutability trades locks for allocation: every change builds a new object, which is cheap for small values and costly for a large structure that changes often. Stateless code scales with threads until a shared collaborator (a connection pool, a cache) becomes the bottleneck.
- **Configuration and deployment.** The JDK has no switch that makes a class thread-safe; the choices are in the code and, in Spring, in the bean scope (`@RequestScope`, prototype) [Doc: Spring Framework 7.0 reference, Bean Scopes](https://docs.spring.io/spring-framework/reference/core/beans/factory-scopes.html). Every strategy here works inside one JVM: with two instances of the service behind a load balancer, state shared across instances lives in a database or cache and needs that system's guarantees ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write) for the database case, [27](27-redis.md) for distributed locks).

> [!NOTE]
> **Framework vs language.** Java defines what may be shared (fields and array elements, never locals) and what makes a write visible (happens-before, `final` field semantics) [Doc: JLS 25 §17.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.1) [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5); it makes no class thread-safe on its own. Spring decides *how many instances* exist: a singleton bean is one instance shared by every caller, a request-scoped bean one per HTTP request, a prototype one per injection or lookup [Doc: Spring Framework 7.0 reference, Bean Scopes](https://docs.spring.io/spring-framework/reference/core/beans/factory-scopes.html). Spring adds no synchronization to a bean's methods and no copying of its fields, so a singleton with a mutable field is exactly as unsafe as any shared object in plain Java. Scopes and the bean lifecycle are [15](15-spring-ioc-and-bean-lifecycle.md)'s; the state Spring itself keeps per thread (request attributes, transactions, the security context) is [§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)'s Framework vs language callout.

> [!NOTE]
> **Version notes.** Java 1.1: `SimpleDateFormat` (`@since 1.1`), the non-thread-safe formatter still found in older code bases [Src: JDK 25, java.text.SimpleDateFormat](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/text/SimpleDateFormat.java). Java 8: `java.time` with `DateTimeFormatter`, "immutable and thread-safe" (`@since 1.8`) [Src: JDK 25, java.time.format.DateTimeFormatter](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/time/format/DateTimeFormatter.java) ([07 §9](07-java-modern-language-features.md#9-date-and-time-from-date-and-calendar-to-javatime)). Java 10: `List.copyOf`, `Set.copyOf`, `Map.copyOf` make unmodifiable copies in one call (`@since 10`) [Src: JDK 25, java.util.Map](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Map.java). Java 16: records final [Doc: JEP 395](https://openjdk.org/jeps/395) ([02 §6](02-java-equality-immutability-records.md#6-records)), the shortest way to write an immutable value. Java 19: `ExecutorService` extends `AutoCloseable` (`close()`, `@since 19`), so an owner executor can live in try-with-resources [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java).

### Best practices and anti-patterns

- **Walk the tree for each piece of state before choosing a mechanism**: can another thread reach it, does it change, does one thread-safe class cover the whole action, because each earlier answer removes a class of bugs that a lock only manages.
- **Make services stateless: per-request data in parameters and locals, fields `final` and pointing at collaborators that are safe to share**, because a singleton bean is one instance called by every request thread and Spring adds no synchronization [Doc: Spring Framework 7.0 reference, Bean Scopes](https://docs.spring.io/spring-framework/reference/core/beans/factory-scopes.html) [Lab: SharedServiceStateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedServiceStateTest.java).
- **Prefer immutable values (records with immutable components, `List.copyOf`, `java.time` types) for anything that crosses threads**, because they need no lock and, with `final` fields, survive even an unsafe publication [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5).
- **Replace a shared `SimpleDateFormat` with a shared `DateTimeFormatter`**, not with a lock or a `ThreadLocal`, because the immutable formatter is correct with no coordination at all [Src: JDK 25, java.time.format.DateTimeFormatter](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/time/format/DateTimeFormatter.java) [Lab: SharedFormatterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedFormatterTest.java).
- **Delegate only when each operation is one call on one thread-safe object**, and use its atomic operations (`merge`, `computeIfAbsent`) instead of a get-then-put, because thread-safe parts do not compose into a thread-safe sequence ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)).
- **When you lock, use one private lock per invariant, take it on every read and write, and write `// guarded by <lock>` next to each field**, because one unlocked path is enough to break visibility and the invariant, and the comment is what lets a reviewer find that path.
- **Never let a confined object escape**: do not store it in a field, return it, or pass it to code that may run on another thread, because confinement is a property of every reference to the object, not of the variable you declared.
- **State the thread-safety of every class you write in its class comment** (immutable, thread-safe, thread-safe only with external locking, or not thread-safe), as the JDK does, because callers cannot infer it from the signature [Src: JDK 25, java.text.SimpleDateFormat](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/text/SimpleDateFormat.java).
- **Security:** keep user- and tenant-specific data out of the fields of shared beans and shared helpers, and make the code that builds a response take its identifiers from the request, because a mixed field returns one customer's data to another, which is a data-disclosure incident rather than a functional bug, and it appears only under production load [Lab: SharedServiceStateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedServiceStateTest.java).

### Misconceptions and traps

- **"If I only use thread-safe classes, my class is thread-safe."** Correction: thread safety does not compose. A check and an act on a `ConcurrentHashMap`, two thread-safe objects that must agree, or iteration over a synchronized wrapper all need an atomic operation or a lock around the whole action [Src: JDK 25, java.util.Collections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Collections.java) [Lab: CheckThenActTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/CheckThenActTest.java). Why it exists: the advice "use the concurrent collections" is correct as far as it goes, and code reviews check which types are used more easily than how they are combined.
- **"Immutable means every field is `final`."** Correction: `final` stops a field from being reassigned, not the object it points to from changing; a `final List` that the class exposes or that a caller still holds is mutable state, and immutability needs defensive copies and immutable component types ([02 §5](02-java-equality-immutability-records.md#5-immutability)). `final` does matter for publication: it is what lets other threads see the constructed state without synchronization [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5). Why it exists: records and many style guides pair the two words, and for fields of primitive or immutable types they coincide.
- **"Stateless services do not need to think about threads."** Correction: the service has no state of its own, but it shares its collaborators: a cache it fills, a non-thread-safe client it keeps in a field, a `static` helper, or an object it passes to another thread. Each of those needs a strategy of its own [Doc: JLS 25 §17.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.1). Why it exists: "stateless" is often checked by looking for non-`final` fields, which misses state behind `final` references.
- **"Spring makes beans thread-safe."** Correction: Spring decides how many instances exist and wires them; it does not synchronize their methods or copy their state, and a singleton is shared by every request thread [Doc: Spring Framework 7.0 reference, Bean Scopes](https://docs.spring.io/spring-framework/reference/core/beans/factory-scopes.html). Why it exists: Spring does manage per-thread state for its own infrastructure (the current transaction, the security context, [§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)), and that is easily read as a guarantee about application code.
- **"A local variable is always thread-safe."** Correction: the variable is; the object it refers to is not, if any other thread holds a reference to it [Doc: JLS 25 §17.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.1). Why it exists: the rule "locals are not shared" is true and is usually quoted without the word "variables".
- **"When in doubt, add `synchronized`."** Correction: a lock helps only if every access to the state takes the same lock, and an unneeded lock costs throughput under contention ([§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law), [Q11.29](#q11-29)); confinement or immutability usually removes the need. Why it exists: `synchronized` is the first concurrency tool most people learn, and adding it to one method visibly "fixes" a race in a quick test.

Drilled in [Q11.30](#q11-30) and [Q11.29](#q11-29), and practised in [Exercise 11.4](#ex11-4), which keeps a request context in an immutable record so that handing it to a pooled task needs no lock.

## Summary
A process owns its memory and resources; its threads share the heap and the class metadata, and each thread owns only its program counter and its stack, so any object two threads can reach is shared state. Concurrency means several tasks are in progress, parallelism means several run at the same instant, and parallelism needs more than one processor. For a fixed job, Amdahl's Law caps the speed-up at 1 / (1 − *p*) by the serial fraction; CPU-bound work cannot use more threads than processors, and only a workload that grows with the machine scales the way Gustafson's Law describes. "More threads is always faster" is the trap: past those limits extra threads add only switching and contention ([§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)). Only `start()` creates a thread, which then calls `run()`: calling `run()` yourself runs the task on the caller, and a second `start()` throws `IllegalThreadStateException` whether the thread is running or finished. The JVM exits when the last non-daemon thread ends, not when `main` returns, so a daemon's `finally` may never run, and `setDaemon` throws on a live thread, so it is called before `start()`. An exception that escapes `run()` ends only that thread and goes to its uncaught-exception handler; `run()` returns nothing, so a value or a checked exception comes back through a `Callable` and `Future.get()`, while a failure of a `Runnable` reaches the caller through shared state plus `join`, or through the `Future` that `submit` returns ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). `Thread.State` has six values and no "running": a thread on a CPU, one waiting for a CPU and one blocked in a classic socket read are all `RUNNABLE`. `BLOCKED` is only for a thread waiting to enter a monitor, while `wait`, `join`, parking and waiting for a `ReentrantLock` give `WAITING` or `TIMED_WAITING`. `sleep` is static, pauses the caller and keeps its monitors; `yield` and priorities are hints the scheduler may ignore, and in HotSpot on Linux priorities do not reach the operating system by default ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield)). Interruption is cooperative: `interrupt()` sets a status and wakes `sleep`, `wait` and `join` with an `InterruptedException` that clears it; `park` just returns and an interruptible channel is closed with `ClosedByInterruptException`, both leaving the status set. A computing thread, a classic socket read and a thread `BLOCKED` on a monitor carry on. Code that cannot rethrow the exception restores the status, because catching and logging it loses the request to stop ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)).

`count++` is a read, an add and a write, so two threads can interleave inside it and lose updates, and a check-then-act on a `ConcurrentHashMap` is still a race condition, because a thread-safe class makes each call safe, not a sequence of calls. A race condition is a wrong result that depends on timing; a data race is the JLS's term for two conflicting accesses that happens-before does not order. A program can have either one without the other, and a thousand green test runs prove neither absent ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)). `synchronized` locks an object's monitor, `this` for an instance method and the `Class` object for a `static` one, so the two kinds do not exclude each other. The lock protects state only if every access to it, reads included, takes the same lock. Monitors are reentrant, so a thread that calls another `synchronized` method of the same object does not deadlock with itself. In HotSpot 25 an uncontended `synchronized` is one compare-and-swap on the object header, and what costs is contention, whichever lock is used. A thread `BLOCKED` on a monitor ignores interruption ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)). `wait` must be called by the owner of the monitor it waits on, or it throws `IllegalMonitorStateException`, and it releases only that monitor. `notify` wakes an arbitrary waiter and keeps the lock until the notifier leaves its block. The woken thread competes for the monitor again, another thread may take the item first, and the JLS permits spurious wake-ups, so `wait` belongs in a `while` loop on its condition, never under an `if` ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)).

The Java Memory Model exists because the compiler, the JIT and the processor reorder and cache plain accesses, and it promises no "eventually": a read is guaranteed to see a write only through a happens-before chain of program order, an unlock before a later lock of the same monitor, a `volatile` write before a later read of the same field, `start`, `join` and the hand-offs of `java.util.concurrent`. Happens-before is not wall-clock order, x86 does not make data races safe, and a program free of data races can still be wrong ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)). `volatile` gives visibility and ordering to each read and each write of one variable, not atomicity, so `volatile count++` still loses updates. It replaces a lock only for one variable whose updates do not depend on its old value, and neither a `volatile` reference nor a `volatile` array makes what it points to volatile ([§9](#9-volatile-visibility-and-ordering-without-atomicity)). An object published through a data race may show its plain fields at their defaults. Safe publication goes through a static initializer, a `volatile` field, a lock, a concurrent collection or executor hand-off, or `Thread.start`, and `final` fields are seen correctly after construction without any of them, provided `this` does not escape the constructor. Double-checked locking is correct with a `volatile` field under the Java 5 memory model and broken without it, because the callers on the fast path never take the lock ([§10](#10-safe-publication-final-fields-and-double-checked-locking)). A `ThreadLocal` value lives in each thread's own `ThreadLocalMap` under a weak key but as a strong value, so on a pooled thread it outlives the request, keeping memory and the previous request's data, unless `remove()` runs in a `finally`. `InheritableThreadLocal` copies values once, when a thread is created, never when a task is submitted ([§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)). Thread safety does not compose. Choose per piece of state, in order: confine it to one thread, make it immutable and publish it once, delegate it to a thread-safe class whose single calls cover every action, and only then lock, with one lock per invariant held for every read and write. Spring wires singleton beans; it does not make them thread-safe ([§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)).

## Question bank

<a id="q11-01"></a>
### Q11.01 · Concept · Processes vs threads: what threads share, what each one owns, and what a context switch costs
<!-- ledger: core-java-240-04-01, core-java-240-04-02, core-java-240-04-03, core-java-240-04-04, core-java-240-04-05, core-java-240-04-07, honeywell-optum-md-01-23, core-java-pdf-02-69 -->

An interviewer asks: "What is the difference between a process and a thread? When your Spring Boot service runs 200 request threads, what do those threads share, what does each one have to itself, and why do people say switching between threads is cheaper than switching between processes?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A **process** is a running program with its own address space and its own operating-system resources (a process id, open files and sockets); a **thread** is one sequence of execution inside a process, and every process has at least one. A process contains threads, not the other way round. The threads of one process share its memory and resources: in a JVM, the heap (every object and array) and the loaded classes. Each thread owns its program counter and its stack of frames (its local variables), plus a few operating-system attributes such as its thread id. The thread, not the process, is what the operating system schedules onto a CPU. Switching between two threads of the same process keeps the memory mapping, because they share it; switching to a thread of another process also changes it. So a thread switch is cheaper, but not free.

**Full explanation.** The JLS describes Java's threads in exactly these terms: the threads of a JVM "independently execute code that operates on values and objects residing in a shared main memory" [Doc: JLS 25 ch. 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html). At the operating-system level, the Linux `pthreads(7)` page gives the same split: "A single process can contain multiple threads, all of which are executing the same program. These threads share the same global memory (data and heap segments), but each thread has its own stack". It lists what the threads of a process share (among others the process id, open file descriptors, signal dispositions, the current directory and resource limits) and what is distinct per thread (among others the thread id, the signal mask and `errno`) [Doc: Linux man-pages, pthreads(7)](https://github.com/mkerrisk/man-pages/blob/master/man7/pthreads.7). That corrects a common interview table that reads "one or more threads is called a process": a process *contains* one or more threads.

Inside the JVM, the specification draws the line between per-thread and shared run-time data areas: each thread has its own program counter and its own JVM stack, while the heap and the method area (class metadata, Metaspace in HotSpot) are shared [Doc: JVMS 25 §2.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5); [Q08.01](08-jvm-memory-and-class-loading.md#q08-01) walks through each area. A Java platform thread is an operating-system thread of the JVM process: the `Thread` Javadoc says platform threads "are typically mapped 1:1 to kernel threads scheduled by the operating system" [Doc: `Thread` Javadoc 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.html), and HotSpot on Linux creates each one with `pthread_create` [Src: HotSpot jdk-25-ga, os_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/os_linux.cpp). The practical consequence for the 200 request threads: a local variable in one request's stack frame is invisible to the others, but every object reachable from two threads, a singleton service's fields, a cache, a static collection, is shared state, and everything from [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write) onwards is about it. In the lab, four workers that each count in a local variable and write to their own slot of one shared array always produce exactly their own counts [Lab: ThreadMemoryTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/ThreadMemoryTest.java).

The thread is the unit of scheduling. On Linux, the scheduler "maintains a list of runnable threads" and picks threads, not processes, to run, and even the nice value that weights a thread's share of CPU is "a per-thread attribute" there [Doc: Linux man-pages, sched(7)](https://github.com/mkerrisk/man-pages/blob/master/man7/sched.7). So the common answer that "a process is the smallest unit" of execution has it backwards. The same split gives the two kinds of multitasking older interview lists ask about: **process-based** multitasking runs several programs at once, each isolated in its own address space and talking to the others only through the operating system (sockets, pipes, files); **thread-based** multitasking runs several tasks inside one program, which share memory directly. The trade is isolation against cheap sharing: one process cannot corrupt another's heap, but anything that ends a process, such as `System.exit` [Doc: JLS 25 §12.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.8), ends all of its threads at once, while an exception that escapes one thread's `run` ends only that thread [Lab: JvmExitTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/JvmExitTest.java).

**What a context switch costs.** When a core moves from one thread to another, the kernel stops running the first thread's code and resumes the second at the point where it last stopped, on its own stack, since each thread has its own place in the code and its own stack [Doc: JVMS 25 §2.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5). If both threads belong to the same process, the memory they see is the same, because "memory writes performed by the calling process or by the child process are also visible in the other process" when a thread is created with `CLONE_VM`; a thread of another process "runs in a separate copy of the memory space" [Doc: Linux man-pages, clone(2)](https://github.com/mkerrisk/man-pages/blob/master/man2/clone.2), so switching to it also means switching the address space. That is the whole content of "a thread switch is cheaper": cheaper, never free, since during every switch no request makes progress. This guide gives no number for it, because none is general: it depends on the CPU, the kernel and what the threads were doing. What matters for design is the shape of the cost: it is paid once per switch, so it grows with the number of runnable threads competing for each core ([§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law), "Oversubscription").

**One CPU, many threads.** On a single core the threads take turns: the JLS allows threads "by time-slicing a single hardware processor" [Doc: JLS 25 ch. 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html). The program is then concurrent but not parallel, which is [Q11.02](#q11-02)'s distinction.

**Follow-ups an interviewer will ask.**
- *How many threads does a "hello world" JVM run?* More than one. In the lab, a child JVM whose `main` only lists its threads sees `main` plus daemon threads such as `Reference Handler`, `Finalizer` and `Signal Dispatcher` [Lab: ThreadMemoryTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/ThreadMemoryTest.java); the operating system sees still more (HotSpot's `VM Thread`, garbage-collector and compiler threads), which appear under `/proc/<pid>/task` on Linux but not in `ThreadMXBean` [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java).
- *Can two JVMs share an object?* Not directly: each JVM is its own process with its own heap, so they exchange data through the operating system or the network (sockets, files, a database, a message broker), which means serializing it. That is the cost side of process isolation, and why scaling out to more instances ([41](41-microservices-architecture.md)) moves shared state into a shared store.
- *Is a virtual thread a lighter process, or an OS thread?* Neither: virtual threads are "typically user-mode threads scheduled by the Java runtime rather than the operating system", many of them taking turns on a few platform threads [Doc: `Thread` Javadoc 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.html); they share the heap like any thread, and [14](14-concurrency-virtual-threads.md) teaches them.
- *What does a platform thread cost besides switches?* Memory for its stack (1024 KB reserved by default on Linux/x64, [08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)) and kernel resources, which is why the `Thread` Javadoc warns that platform threads "may be a limited resource" [Doc: `Thread` Javadoc 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.html).

**Trap to avoid.** Saying that threads "have their own memory" or that a thread switch "costs nothing". Only the program counter and the stack are per thread; every object is in the shared heap, which is where every concurrency bug in this module lives, and a switch is cheaper than a process switch, not free.

</details>

<a id="q11-02"></a>
### Q11.02 · Difference · Concurrency vs parallelism, and what Amdahl's Law and Gustafson's Law say about adding threads
<!-- ledger: data-storage-md-01-18, core-java-240-04-06 -->

An interviewer asks: "What is the difference between concurrency and parallelism? An endpoint takes 200 ms, 150 ms of which are four downstream calls of 37.5 ms each, made one after the other. The team wants to make the four calls in parallel on four threads. What does Amdahl's Law predict, what would 100 threads give, and where does Gustafson's Law fit in? And in general, what does multithreading buy and what does it cost?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** **Concurrency** means several tasks are in progress at once, possibly taking turns on one core; **parallelism** means several tasks execute at the same instant, which needs several cores. Concurrency is about structure, parallelism about execution. **Amdahl's Law** bounds the speed-up of a *fixed* job whose parallel fraction is *p*: S(*n*) = 1 / ((1 − *p*) + *p* / *n*), never more than 1 / (1 − *p*). Here *p* = 150 / 200 = 0.75 and *n* = 4, so S = 2.29 and the endpoint drops to 87.5 ms; no number of threads gets it under 50 ms, the serial part, because the ceiling is 4. **Gustafson's Law** answers the other question, how much *more work* *n* processors do in the same time: S(*n*) = (1 − *p*) + *p* · *n*, which grows linearly. Threads buy overlap of waiting and parallel computation; they cost memory, context switches and correctness.

**Full explanation.** The JLS states both possibilities in one sentence: threads may run "by having many hardware processors, by time-slicing a single hardware processor, or by time-slicing many hardware processors" [Doc: JLS 25 ch. 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html). On one core, two runnable threads are concurrent but never parallel. How many threads can run in parallel is bounded by the processors the JVM may use, which `Runtime.availableProcessors()` reports and which, in a container, follows the CPU limit ([Q10.28](10-jvm-performance-and-troubleshooting.md#q10-28)). Concurrency is what lets a server on one core serve many clients, because each request spends most of its time waiting for I/O; parallelism is what makes one CPU-heavy job finish sooner ([§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)).

Amdahl's Law follows from splitting the run time. On one processor the job takes 1: the serial part 1 − *p*, the parallel part *p*. On *n* processors the serial part still takes 1 − *p* and the parallel part at best *p* / *n*. For the endpoint, 1 / (0.25 + 0.75 / 4) = 2.2857, and 200 ms / 2.2857 = 87.5 ms, which is just the 50 ms of serial work plus one 37.5 ms call; the ceiling 1 / 0.25 = 4 means even infinitely many threads leave 50 ms [Lab: Q11OutputsTest.q11_02](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). That is why 100 threads give nothing over 4 here: there are only four calls to overlap. Two assumptions hide in the formula. It assumes the parallel part divides evenly: if one of the four calls takes 90 ms, the parallel part takes 90 ms however the others behave, because the request waits for the slowest. And it assumes coordination is free; real contention grows with *n*, so measured gains stop earlier than the curve, or reverse ([Q11.29](#q11-29)). The table in [§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law) gives the curve for other values of *p* [Lab: SpeedupTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/SpeedupTest.java).

Gustafson's Law fixes the time instead of the work. Let *p* be the fraction of the *n*-processor run spent in the parallel part; the same work on one processor would take (1 − *p*) + *p* · *n*, so with *p* = 0.9, 32 processors do 28.9 times the work of one in the same time [Lab: SpeedupTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/SpeedupTest.java). The two laws do not contradict each other. The latency of one request is an Amdahl question; the throughput of a server that handles many independent requests is closer to a Gustafson question, until the requests meet a shared serial resource (a global lock, one hot database row, a connection pool smaller than the thread pool), which turns it back into Amdahl.

What multithreading buys, and what it costs, belong in the same answer. It buys **responsiveness** (a slow task does not freeze everything else), **overlap** (while one request waits for the database, another uses the CPU) and **parallel computation** on several cores. It costs **memory** (each platform thread reserves a stack, [08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)), **scheduling** (more runnable threads than cores means switches, [Q11.01](#q11-01)) and **correctness**: races ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)), visibility bugs ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)) and deadlocks ([12 § 4](12-concurrency-locks-atomics-collections.md#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)), all of which are harder to test than sequential bugs because they depend on timing.

**Follow-ups an interviewer will ask.**
- *Does concurrency help on a single core?* For I/O-bound work, yes: one thread computes while the others wait. For CPU-bound work, no: the threads only take turns, and every switch is time spent on no one's work.
- *How do you find the serial fraction of a real service?* Measure where requests wait rather than guess: thread dumps with many threads `BLOCKED` on one monitor or waiting for one pool ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), JDK Flight Recorder's monitor-contention events ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)), and the time spent waiting for a pooled connection ([22](22-jdbc-and-connection-pooling.md)). [Q11.29](#q11-29) works through an incident.
- *Is Amdahl's Law pessimistic?* For a fixed job it is optimistic: it assumes perfect division and free coordination. It looks pessimistic only when quoted for a workload that grows with the machine, which is Gustafson's case.
- *Which tool gives you parallelism without writing threads?* Parallel streams on the common `ForkJoinPool` ([05 §8](05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool), [Q05.24](05-java-lambdas-streams-optional.md#q05-24)) and executors ([13 § 1](13-concurrency-executors-and-completablefuture.md#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)); for many concurrent waits, virtual threads ([14](14-concurrency-virtual-threads.md)).

**Trap to avoid.** Using "concurrent" and "parallel" as synonyms, or predicting a linear speed-up from adding threads. The serial part caps a fixed job, and past that point extra threads only add switching and contention.

</details>

<a id="q11-03"></a>
### Q11.03 · Output · `start()` vs `run()`: which thread runs the task, and what happens when you call `start()` twice
<!-- ledger: core-java-pdf-02-07, core-java-pdf-02-20, core-java-240-04-16, core-java-240-04-18, core-java-pdf-03-44, core-java-240-04-19, core-java-240-04-20 -->

This `main` method runs in a fresh JVM. The task prints the name of the thread that executes it. What does the program print, line by line?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_03.java
    public static void main(String[] args) throws InterruptedException {
        Thread worker = new Thread(
                () -> System.out.println(
                        "task runs on " + Thread.currentThread().getName()),
                "worker");

        worker.run();
        System.out.println("after run(): " + worker.getState());

        worker.start();
        worker.join();
        System.out.println("after start() and join(): " + worker.getState());

        try {
            worker.start();
        } catch (IllegalThreadStateException e) {
            System.out.println("second start(): " + e);
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It prints these five lines, and the JVM exits with status 0:

```text
task runs on main
after run(): NEW
task runs on worker
after start() and join(): TERMINATED
second start(): java.lang.IllegalThreadStateException
```

`run()` is an ordinary method call, so the task runs on the caller, `main`, and no thread is created; `start()` creates the thread named `worker`, which then calls `run()`. A thread can be started at most once, so the second `start()` throws.

**Full explanation.** The lab runs this exact `main` in a child JVM and asserts the five lines and the exit status [Lab: Q11OutputsTest.q11_03](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). Line by line:

1. `worker.run()` executes `Thread.run()`, whose body runs "the `Runnable` task that the `Thread` was created with" on the current thread [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Nothing asked the JVM for a thread, so `Thread.currentThread()` is `main`.
2. For the same reason the `Thread` object is still `NEW`: it has never been started ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield) defines the states). `run()` can be called any number of times; it is just a method.
3. `start()` checks that the thread is `NEW` and calls the native `start0()`, which creates the operating-system thread; that new thread calls `run()` [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). `Thread.currentThread()` is now `worker`. The `join()` that follows is what makes the order of lines 3 and 4 certain: `main` waits until `worker` has terminated before it prints.
4. After `join()` returns, the thread has ended, so its state is `TERMINATED`.
5. "A thread can be started at most once. In particular, a thread can not be restarted after it has terminated" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). `start()` finds a non-zero thread status and throws `IllegalThreadStateException`, created without a message, so its `toString()` is only the class name. The exception is unchecked (it extends `IllegalArgumentException`) [Src: JDK 25, java.lang.IllegalThreadStateException](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/IllegalThreadStateException.java), so nothing forced the code to catch it. A second `start()` while the thread is still running throws the same exception [Lab: StartAndRunTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/StartAndRunTest.java).

The production version of line 1 is the export of [§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)'s opening story: `new Thread(exportTask).run()` "moves" the work off the request thread and the request still takes four minutes, because the request thread is the one running it.

**Follow-ups an interviewer will ask.**
- *If a thread cannot be restarted, how does a thread pool reuse its threads?* It never restarts them. Each pool thread runs one long loop, `while (task != null || (task = getTask()) != null)`, that takes the next task from the queue and calls its `run()` as an ordinary method [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java), which is exactly the `run()`-on-the-current-thread behavior of line 1, used on purpose ([13 § 3](13-concurrency-executors-and-completablefuture.md#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)).
- *What happens with `new Thread()` and no task, then `start()`?* The default `run()` does nothing when there is no task, so the thread starts and terminates at once [Lab: StartAndRunTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/StartAndRunTest.java).
- *A subclass declares `public void run(String file)`. Does `start()` call it?* No. `start()` always leads to the no-argument `run()`; `run(String)` is an overload, an ordinary method nobody calls ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). And a subclass that overrides `run()` without calling `super.run()` never runs a `Runnable` passed to its constructor, because the default `run()` is the only code that calls it [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java).
- *Why does `main` not need to catch `IllegalThreadStateException`?* It is a `RuntimeException`. Left uncaught, it ends `main`: the stack trace is printed, the launcher still waits for the other user threads, and its exit status is non-zero ([06 §5](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions)).

**Trap to avoid.** Answering "both run the task on a new thread" or "the second `start()` runs the task again". `run()` creates no thread, and `start()` works exactly once per `Thread` object.

</details>

<a id="q11-04"></a>
### Q11.04 · Difference · Subclassing `Thread` vs passing a `Runnable` vs submitting a `Callable`: what each can return or throw, and which to use
<!-- ledger: core-java-240-04-08, core-java-240-04-10, core-java-240-04-11, core-java-240-04-12, core-java-240-04-13, core-java-pdf-03-66, core-java-pdf-03-70 -->

An interviewer asks: "There are three ways to get code running on another thread: extend `Thread` and override `run()`, pass a `Runnable` to a `Thread`, or submit a `Callable` to an executor. How do they differ in what the task can return and throw, how do you get the result or the failure back, and which would you use today?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** All three put code in a `run()` or `call()` method; the difference is how the task is tied to the thread and what comes back. A `Thread` subclass welds the task to one dedicated thread and uses up the class's only superclass. A `Runnable` is a task with `void run()`: no result, no checked exceptions, and it can run on any thread or pool. A `Callable<V>` has `V call() throws Exception`: it returns a value and may throw any exception, and the caller receives both through a `Future`, whose `get()` returns the value or throws `ExecutionException` wrapping the failure. Today: write the task as a `Runnable` or `Callable`, submit it to an executor (or a virtual thread), and do not extend `Thread`.

**Full explanation.** `Runnable` "represents an operation that does not return a result", with the single method `void run()` [Src: JDK 25, java.lang.Runnable](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runnable.java). `Callable<V>` is "a task that returns a result and may throw an exception"; its Javadoc states the difference itself: "A `Runnable`, however, does not return a result and cannot throw a checked exception" [Src: JDK 25, java.util.concurrent.Callable](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Callable.java). The checked-exception rule is enforced by the compiler: in the lab, a `Runnable` lambda that calls a method declaring `throws IOException` fails with `unreported exception java.io.IOException; must be caught or declared to be thrown`, and the same lambda typed as `Callable<String>` compiles [Lab: Q11OutputsTest.q11_04_checkedExceptions](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java).

| | `Thread` subclass | `Runnable` | `Callable<V>` |
|---|---|---|---|
| Method | `void run()`, overridden | `void run()` | `V call() throws Exception` |
| Returns a value | no | no | yes |
| Throws checked exceptions | no | no | yes |
| What runs it | its own thread, as designed; because `Thread` implements `Runnable`, a pool or a virtual thread can also call its `run()`, and the `Thread` object itself stays `NEW` | a `Thread`, an executor (`execute`, `submit`), a virtual thread, or the caller | an executor (`submit`), or a `Thread` through a `FutureTask` |
| How the caller sees the result or failure | shared fields plus `join` | shared fields plus `join`, or the `Future` from `submit`, whose `get()` returns `null` | `Future.get()`: the value, or `ExecutionException` with the failure as its cause |
| Basis | [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) | [Lab: Q11OutputsTest.q11_04_submit](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java) | [Lab: StartAndRunTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/StartAndRunTest.java), [Lab: Q11OutputsTest.q11_04_submit](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java) |

Whichever form is used, only `start()` creates a thread ([Q11.03](#q11-03)); `Runnable` and `Callable` are just tasks, and "a task says nothing about which thread runs it" ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). A `Thread` accepts only a `Runnable`, so a `Callable` reaches a raw thread through `FutureTask`, which "can be used to wrap a `Callable` or `Runnable` object" and is both a `Runnable` (for the thread) and a `Future` (for the caller) [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java); `ExecutorService.submit` builds that adapter for you. In the lab, a `Runnable` submitted to a one-thread pool runs on `pool-N-thread-1` and its `Future.get()` returns `null`, as the `submit` Javadoc promises ("return `null` upon *successful* completion"), and a `Callable` that throws `IOException("rate service down")` makes `get()` throw `ExecutionException` with that `IOException` as its cause [Lab: Q11OutputsTest.q11_04_submit](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java) [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java).

Why not extend `Thread`: the `Thread` Javadoc says it "may be extended for customization and other advanced reasons although most applications should have little need to do this" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). A subclass mixes *what to do* with *how it runs*. `Thread` implements `Runnable`, so the object *can* be handed to a pool or a virtual thread, but then another thread runs its `run()` and the object's own name, daemon flag and state describe a thread that never started (it stays `NEW`), which misleads anyone reading a dump or the code [Lab: ThreadObjectSemanticsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/ThreadObjectSemanticsTest.java); and the class can extend nothing else ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities), Legacy). The modern defaults are executors for bounded pools and lifecycle ([13 § 1](13-concurrency-executors-and-completablefuture.md#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)), `CompletableFuture` for composing results without blocking ([13 § 8](13-concurrency-executors-and-completablefuture.md#8-completablefuture-building-and-composing-asynchronous-results)), and virtual threads for many blocking tasks ([14](14-concurrency-virtual-threads.md)); all three take `Runnable` or `Callable` tasks.

**Follow-ups an interviewer will ask.**
- *How do you run a `Runnable` where a `Callable` is required?* `Executors.callable(task, result)` "returns a `Callable` object that, when called, runs the given task and returns the given result" [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java); `submit(Runnable)` does the same with `null`.
- *What happens to an exception thrown by a task given to `execute` rather than `submit`?* With `execute` it escapes the worker's `run` and reaches the uncaught-exception handler; with `submit` it is stored in the `Future` and stays invisible until someone calls `get()`. [Q06.13](06-java-exceptions-strings-io.md#q06-13) is the incident this causes.
- *`Thread` implements `Runnable`. Can you pass a `Thread` to another `Thread` or to an executor?* It compiles, because `Thread` is declared `public class Thread implements Runnable` [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java), and the receiving thread then calls its `run()` as an ordinary method, so the passed `Thread` object itself is never started. It is a sign the task should have been a plain `Runnable`.
- *Can `Runnable.run()` signal failure at all?* Only with an unchecked exception or through shared state. Wrapping a checked exception in an unchecked one works, but if the caller needs the outcome, `Callable` is the honest type.

**Trap to avoid.** Saying that `Callable` "runs in a new thread" or that `Runnable` "is a thread". Both are tasks; what runs them, and whether a thread is created, is decided by whoever receives them.

</details>

<a id="q11-05"></a>
### Q11.05 · Output · Daemon and user threads: when does the JVM exit, can `main` be a daemon, and when must `setDaemon` be called?
<!-- ledger: core-java-240-05-09, core-java-240-05-10, core-java-240-05-11, core-java-240-04-09 -->

This class runs in a fresh JVM. `heartbeat` waits on a latch nobody ever counts down; `report` waits for `main` to return, then prints. What does the program print, does `heartbeat finally` ever appear, and does the JVM exit?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_05.java
    public static void main(String[] args) {
        Thread mainThread = Thread.currentThread();
        System.out.println("main is daemon: " + mainThread.isDaemon());
        try {
            mainThread.setDaemon(true);
        } catch (IllegalThreadStateException e) {
            System.out.println("main.setDaemon(true): " + e.getClass().getSimpleName());
        }

        Thread heartbeat = new Thread(Q11_05::beatForever, "heartbeat");
        System.out.println("heartbeat inherits daemon: " + heartbeat.isDaemon());
        heartbeat.setDaemon(true); // allowed: not started yet
        heartbeat.start();

        Thread report = new Thread(() -> writeReportAfter(mainThread), "report");
        report.start(); // a user thread, like its creator

        System.out.println("main returns");
    }

    private static void beatForever() {
        try {
            new CountDownLatch(1).await(); // nobody counts down: waits until the JVM ends
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            System.out.println("heartbeat finally");
        }
    }

    private static void writeReportAfter(Thread mainThread) {
        try {
            mainThread.join(); // returns once main has returned
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        System.out.println("report written, main alive: " + mainThread.isAlive());
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It prints these five lines, never `heartbeat finally`, and the JVM exits with status 0:

```text
main is daemon: false
main.setDaemon(true): IllegalThreadStateException
heartbeat inherits daemon: false
main returns
report written, main alive: false
```

`main` is an already started user (non-daemon) thread, so it cannot become a daemon; `heartbeat` inherits `false` from its creator and is made a daemon before `start()`, because `setDaemon` throws on a live thread. The JVM keeps running after `main` returns because `report` is a user thread; when `report` ends only the daemon `heartbeat` is left, so the JVM shuts down and stops it without running its `finally`.

**Full explanation.** The lab runs this class in a child JVM and asserts exactly these lines and the exit status [Lab: Q11OutputsTest.q11_05](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). Each line has one rule behind it:

- **`main` is a user thread, and already started.** The launcher runs `main` on a non-daemon thread, so line 1 is `false`. `setDaemon` "must be invoked before the thread is started"; on a live thread it throws `IllegalThreadStateException` [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java), so `main` can never be a daemon (line 2). The same exception comes from `setDaemon` on any thread that is still alive [Lab: DaemonAndPriorityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/DaemonAndPriorityTest.java); the check is `isAlive()`, so on a terminated thread the call returns quietly and changes a flag that no longer matters [Lab: ThreadObjectSemanticsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/ThreadObjectSemanticsTest.java).
- **Daemon status is inherited from the creator.** A new thread "inherits the daemon status and thread priority from the parent thread at the time that the child `Thread` is created" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java), so `heartbeat` starts as a user thread (line 3) until `setDaemon(true)` changes it before `start()`. `report` is never changed, so it is a user thread like `main`.
- **The JVM waits for user threads, never for daemons.** "The shutdown sequence begins when all started non-daemon threads have terminated" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); the JLS lists the other ways a program exits: `System.exit`, `Runtime.halt`, or an external request such as a signal [Doc: JLS 25 §12.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.8). After `main returns` (line 4), `report` is still alive, so the JVM keeps running; `report`'s `join()` returns because `main` has terminated, which is why line 5 says `main alive: false` and why line 5 always comes after line 4. `main` is not special: it is one user thread among several.
- **A daemon is stopped, not finished.** When `report` ends, only `heartbeat` is left, a daemon, so the shutdown sequence begins. When the JVM terminates, "threads' current methods do not complete normally or abruptly" [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java), so `heartbeat`'s `await` never returns and its `finally` never runs ([Q06.04](06-java-exceptions-strings-io.md#q06-04)).

Swap the roles and the program changes character: if `heartbeat` stayed a user thread, the JVM would never exit after `main` returns, which is how a forgotten thread pool keeps a batch job alive ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities), Production scenario). The lab checks that case too: a child whose `main` returns while a user thread still has work exits only after that thread prints [Lab: JvmExitTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/JvmExitTest.java).

**Follow-ups an interviewer will ask.**
- *How do you make a pool's threads daemons?* Give the pool a `ThreadFactory` that does it, for example `Thread.ofPlatform().name("audit-", 0).daemon(true).factory()` [Lab: DaemonAndPriorityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/DaemonAndPriorityTest.java); the default factory of `Executors` sets every thread to non-daemon whatever thread created the pool [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java).
- *When is a daemon thread the wrong choice?* For work that must complete (writing a file, flushing a batch, committing an offset): it can be cut off mid-way at exit. Use a user thread that the application ends explicitly, or a shutdown hook with a time limit.
- *Does a running user thread stop `SIGTERM` from shutting a service down?* No. A signal starts the shutdown sequence whatever threads are alive [Doc: JLS 25 §12.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.8); the "never exits" symptom belongs to programs that end by returning from `main`.
- *What are virtual threads?* Always daemons: `setDaemon(false)` on one throws `IllegalArgumentException` [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) [Lab: DaemonAndPriorityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s02/DaemonAndPriorityTest.java), so work on virtual threads must be awaited explicitly ([14](14-concurrency-virtual-threads.md)).

**Trap to avoid.** Saying "the program ends when `main` ends" or "`finally` always runs". The JVM waits for every started user thread, and it abandons daemon threads in the middle of whatever they are doing.

</details>

<a id="q11-06"></a>
### Q11.06 · Concept · Thread priorities and the scheduler: what a priority guarantees, and preemption vs time slicing
<!-- ledger: core-java-240-04-14, core-java-240-04-32, core-java-240-04-33, core-java-240-04-34, core-java-240-04-35, core-java-pdf-01-57, core-java-pdf-01-48 -->

An interviewer asks: "What is the thread scheduler in Java? If I give one thread `MAX_PRIORITY` and another `MIN_PRIORITY`, what is guaranteed? And what is the difference between preemptive scheduling and time slicing?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** For platform threads there is no Java scheduler: the operating system schedules them, because each one is a kernel thread. A priority is a number from 1 (`MIN_PRIORITY`) through 5 (`NORM_PRIORITY`) to 10 (`MAX_PRIORITY`), and it guarantees nothing about order or CPU share: the JLS specifies no scheduling policy, the `Thread` Javadoc says nothing about what the value does, and HotSpot on Linux ignores priorities by default. **Preemption** means the scheduler can take the CPU away from a running thread at any point to run another; **time slicing** is how one CPU is shared among runnable threads, each running for a while in turn. Both mean the same thing for your code: a thread can be paused between any two instructions, so correctness must never depend on priorities or timing.

**Full explanation.** *Who schedules.* A platform thread is "typically mapped 1:1 to kernel threads scheduled by the operating system" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java), and HotSpot on Linux creates it with `pthread_create` [Src: HotSpot jdk-25-ga, os_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/os_linux.cpp). The JLS chapter on threads defines what threads may see of each other's memory and never mentions priorities or an order among runnable threads [Doc: JLS 25 ch. 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html). "The thread scheduler" in old interview answers is therefore the operating system's scheduler, plus, since Java 21, the JDK's own scheduler for virtual threads, which runs them on a few carrier platform threads ([14](14-concurrency-virtual-threads.md)).

*What the Java API defines.* The value is an `int` from 1 to 10; `setPriority` throws `IllegalArgumentException` outside that range and, for platform threads, sets "the smaller of the specified `newPriority` and the maximum permitted priority of the thread's thread group"; a virtual thread's priority "is always `NORM_PRIORITY`" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). In the lab, a thread in a group whose maximum is 4 asks for 10 and gets 4, and 0 and 11 are rejected [Lab: Q11OutputsTest.q11_06](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). A new thread inherits its creator's priority ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). What the number does to scheduling is not in the JDK 25 Javadoc at all; the Java 8 Javadoc still said "threads with higher priority are executed in preference to threads with lower priority" [Doc: Java 8 API, Thread](https://docs.oracle.com/javase/8/docs/api/java/lang/Thread.html), which is where the textbook answer comes from.

*What HotSpot on Linux does with it.* The flag `ThreadPriorityPolicy` decides. Its default, 0, is documented as "On Linux thread priorities are ignored because the OS does not support static priority in SCHED_OTHER scheduling class which is the only choice for non-root, non-realtime applications"; 1 maps Java priorities to native ones and "on Linux/BSD/macOS … requires root privilege or an extended capability" [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). With policy 1 the Linux code sets a nice value from a table (Java 1 → nice 4, 5 → 0, 10 → −5) [Src: HotSpot jdk-25-ga, os_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/os_linux.cpp). The lab reads each thread's nice value from `/proc` in a child JVM: by default the `MIN_PRIORITY` and `MAX_PRIORITY` threads have the same nice value as the process, and with `-XX:ThreadPriorityPolicy=1` the `MIN_PRIORITY` thread has nice 4 [Lab: PriorityPolicyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/PriorityPolicyTest.java). Even then a nice value only weights CPU share among runnable threads, "a factor of 1.25" per unit of difference in the current Linux implementation [Doc: Linux man-pages, sched(7)](https://github.com/mkerrisk/man-pages/blob/master/man7/sched.7); it orders nothing. Other operating systems map priorities their own way, so the portable statement is the same everywhere: a priority is a hint.

*Preemption and time slicing.* Linux states the first plainly: "All scheduling is preemptive: if a thread with a higher static priority becomes ready to run, the currently running thread will be preempted"; ordinary threads all share static priority 0 under `SCHED_OTHER`, "the standard Linux time-sharing scheduler", where the next thread is chosen by a dynamic priority that "is increased for each time quantum the thread is ready to run, but denied to run by the scheduler", to ensure "fair progress" [Doc: Linux man-pages, sched(7)](https://github.com/mkerrisk/man-pages/blob/master/man7/sched.7). The kernel's CFS design document describes the slicing itself: the scheduler "runs a task a bit", accounts for the CPU time it used, and once another task is owed more, "the new leftmost task is picked and the current task is preempted" [Doc: Linux kernel docs, CFS scheduler](https://github.com/torvalds/linux/blob/master/Documentation/scheduler/sched-design-CFS.rst). So the two words describe one mechanism from two sides: time slicing is the policy that shares a core among runnable threads, preemption is the act of stopping the running thread without its cooperation. The JLS allows Java threads to run "by time-slicing a single hardware processor" [Doc: JLS 25 ch. 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html), which is why `count++` on a shared field can be interrupted halfway ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)).

**Follow-ups an interviewer will ask.**
- *Can a low-priority thread starve?* Under a scheduler that honors priorities, a thread with a much lower weight gets little CPU while higher-weight threads stay runnable. Under HotSpot's Linux default it cannot happen through Java priorities, because they are not passed on; the starvation you meet in Java comes from locks and pools instead (a thread that never wins an unfair lock, a queue that one kind of task fills, [12 § 4](12-concurrency-locks-atomics-collections.md#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection), [13 § 5](13-concurrency-executors-and-completablefuture.md#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)).
- *What do you use instead of priorities to make important work go first?* Separate, bounded pools per kind of work so that one kind cannot take every thread, a `PriorityBlockingQueue` in front of a pool when order matters ([12 § 10](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)), and explicit coordination (`join`, latches) when one task must happen before another.
- *Does `yield` let a lower-priority thread run?* It is only "a hint to the scheduler that the current thread is willing to yield its current use of a processor", which "the scheduler is free to ignore" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); in HotSpot on Linux it is a `sched_yield()` call ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield), [Q11.08](#q11-08)).
- *Should you ever turn priorities on?* Rarely, and as an operations decision rather than a coding one: `-XX:ThreadPriorityPolicy=1` changes how CPU is shared between the JVM's threads, needs privileges on Linux to raise any thread above the process, and still guarantees no order [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp).

**Trap to avoid.** Answering "the JVM's scheduler runs higher-priority threads first". The JVM does not schedule platform threads, Java 25 documents no effect for a priority, and HotSpot on Linux drops priorities by default.

</details>

<a id="q11-07"></a>
### Q11.07 · Output · Which `Thread.State` does a thread report while sleeping, waiting for a monitor, in `wait()`, blocked in socket I/O, and after it ends?
<!-- ledger: core-java-pdf-01-30, core-java-240-04-15, core-java-pdf-02-01, core-java-pdf-02-27, core-java-pdf-03-23, core-java-pdf-01-23, core-java-pdf-01-53, core-java-pdf-03-48, core-java-240-04-17, core-java-pdf-02-43 -->

This program runs in a fresh JVM. It starts five daemon threads, each placed in one situation: `sleeper` sleeps for a minute, `waiter` calls `lock.wait()`, `contender` tries to enter `synchronized (lock)` while `main` holds it, `reader` reads from a loopback socket whose other end never writes, and `finished` has an empty task and has been joined. Once a thread has settled (no longer `NEW` or `RUNNABLE`; for `reader`, its top stack frame is a native method, since its state cannot show it), `main` prints its state. What are the five lines?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_07.java
    public static void main(String[] args) throws Exception {
        Object lock = new Object();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                Socket client = new Socket(server.getInetAddress(), server.getLocalPort());
                Socket accepted = server.accept()) {

            Thread sleeper = start("sleeper", () -> Thread.sleep(60_000));
            print(sleeper, untilParked(sleeper));

            Thread waiter = start("waiter", () -> {
                synchronized (lock) {
                    while (true) {
                        lock.wait(); // releases lock while it waits
                    }
                }
            });
            print(waiter, untilParked(waiter));

            synchronized (lock) { // free again: waiter released it in wait()
                Thread contender = start("contender", () -> {
                    synchronized (lock) {
                    }
                });
                print(contender, untilParked(contender));
            }

            Thread reader = start("reader", () -> accepted.getInputStream().read()); // client never writes
            print(reader, untilInNativeCode(reader));

            Thread finished = start("finished", () -> {});
            finished.join();
            print(finished, finished.getState());
        }
    }

    private static Thread start(String name, Body body) {
        return Thread.ofPlatform().name(name).daemon(true).start(() -> {
            try {
                body.run();
            } catch (Exception e) {
                // interrupted or socket closed: the scene is over
            }
        });
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It prints these lines, and the JVM exits with status 0:

```text
sleeper: TIMED_WAITING
waiter: WAITING
contender: BLOCKED
reader: RUNNABLE
finished: TERMINATED
```

A sleep has a time limit, so `TIMED_WAITING`; `wait()` without a timeout is `WAITING`; waiting to *enter* a monitor is the one and only meaning of `BLOCKED`; a thread blocked in the operating system on a socket is still `RUNNABLE`, because Java's states describe what the thread does in Java, not in the kernel; and a thread whose `run` has returned is `TERMINATED`.

**Full explanation.** The lab runs the class in a child JVM and asserts the five lines and the exit status [Lab: Q11OutputsTest.q11_07](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). Its helpers poll `getState()` every millisecond for at most 5 s and throw if a thread does not get there, so a printed state is a state the thread actually reached, not a guess. The waiting is needed because `getState()` is a snapshot, "designed for use in monitoring of the system state, not for synchronization control" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java): read too early, every thread here would still be `RUNNABLE`.

The states come straight from the `Thread.State` Javadoc, which also warns that "these states are virtual machine states which do not reflect any operating system thread states" [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html):

- **`sleeper`, `TIMED_WAITING`.** The state for waiting "for up to a specified waiting time": `Thread.sleep`, `wait(long)`, `join(long)`, `parkNanos`. What decides between `WAITING` and `TIMED_WAITING` is only whether a time limit was given.
- **`waiter`, `WAITING`.** `Object.wait()`, `join()` and `LockSupport.park()` without a timeout. The waiter does not hold `lock` while it waits, which is why `main` can enter `synchronized (lock)` next ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)).
- **`contender`, `BLOCKED`.** "Blocked waiting for a monitor lock … to enter a synchronized block/method or reenter a synchronized block/method after calling `Object.wait`." Nothing else is `BLOCKED`: a thread waiting for a `ReentrantLock` or a `Future` is parked, so `WAITING` or `TIMED_WAITING` [Lab: ThreadStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/ThreadStatesTest.java).
- **`reader`, `RUNNABLE`.** "Executing in the Java virtual machine but it may be waiting for other resources from the operating system". The thread is inside a native socket read, using no CPU; in [§3](#3-thread-states-and-scheduling-sleep-join-and-yield)'s lab the same situation showed `SocketDispatcher.read0` on top of the stack, and a thread in `accept()` used under 100 ms of CPU in a 300 ms window [Lab: ThreadStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/ThreadStatesTest.java).
- **`finished`, `TERMINATED`.** "The thread has completed execution." After `join()` returns, the state can no longer change.

The answer corrects the usual mistakes in interview answer sheets: there is no `RUNNING`, `READY`, `SLEEPING` or `DEAD` state; a thread that cannot get a monitor is `BLOCKED`, not "waiting"; a thread in blocking I/O is not `BLOCKED`. Each thread enters its state through its *own* call (`sleep`, `wait`, entering `synchronized`, `read`); other threads only cause it, by holding the monitor or by not writing to the socket. The JVM exits at the end even though `sleeper` and `waiter` never finish, because every scene thread is a daemon ([Q11.05](#q11-05)). [Q10.16](10-jvm-performance-and-troubleshooting.md#q10-16) shows how the same states read in a thread dump, with the lock lines that say *which* monitor or condition a thread waits for.

**Follow-ups an interviewer will ask.**
- *A thread in `wait()` is notified. Which state does it report before it runs again?* `BLOCKED`: it has left the wait set but must re-acquire the monitor, and it cannot until the notifier leaves its `synchronized` block. In the lab, a notified waiter showed `BLOCKED` while the test thread still held the monitor [Lab: NotifyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/NotifyTest.java).
- *What does a thread in `join(1_000)` or `LockSupport.park()` report?* `TIMED_WAITING` and `WAITING` [Lab: ThreadStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/ThreadStatesTest.java).
- *Why does this matter in production?* A monitoring dashboard that counts `RUNNABLE` threads as "busy" mixes computing threads with threads stuck on a slow dependency; [§3](#3-thread-states-and-scheduling-sleep-join-and-yield)'s Production scenario and [Q10.18](10-jvm-performance-and-troubleshooting.md#q10-18) diagnose that case from per-thread CPU and top frames.
- *Can you use `getState()` to decide when to signal a thread?* No: the value can be stale before you act on it, a check-then-act race ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)); coordinate with `join`, latches or queues.

**Trap to avoid.** Saying that a thread waiting for I/O, or for any lock, is `BLOCKED`. `BLOCKED` is reserved for `synchronized` monitors, and I/O in the operating system is `RUNNABLE`.

</details>

<a id="q11-08"></a>
### Q11.08 · Difference · `sleep` vs `wait` vs `join` vs `yield`: who waits for what, which releases the monitor, and which respond to interruption
<!-- ledger: honeywell-optum-md-01-28, core-java-240-04-36, core-java-pdf-01-41, core-java-240-04-37, core-java-240-04-38, core-java-240-04-39, core-java-240-04-40, core-java-240-04-41, core-java-240-04-42, core-java-240-05-05, core-java-240-05-06 -->

An interviewer asks: "Compare `Thread.sleep`, `Object.wait`, `Thread.join` and `Thread.yield`. Which thread pauses, until when, which of them release the lock the thread holds, which state does the thread report, and which throw `InterruptedException`? And does `notify` release the lock?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** All four affect only the *calling* thread. `sleep` pauses it for a given time and keeps every monitor it holds. `wait` must be called while holding that object's monitor; it releases *that* monitor (and only that one) until another thread notifies, the timeout passes or the thread is interrupted, then re-acquires it. `join` waits until another thread terminates, and once it returns *because* that thread terminated, that thread's writes are visible (a timed `join` can return while it still runs). `yield` is a hint that may do nothing; the thread stays `RUNNABLE`. `sleep`, `wait` and `join` throw `InterruptedException` and clear the interrupt flag; `yield` does not. `notify` and `notifyAll` do not release anything: the notifier keeps the monitor until it leaves its `synchronized` block.

**Full explanation.** Each row of the table is established in [§3](#3-thread-states-and-scheduling-sleep-join-and-yield) and [§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups); this answer puts them side by side.

| | `Thread.sleep(…)` | `obj.wait(…)` | `t.join(…)` | `Thread.yield()` |
|---|---|---|---|---|
| Declared on | `Thread`, static | `Object`, instance | `Thread`, instance | `Thread`, static |
| The caller waits for | the time to pass | a `notify`/`notifyAll` on `obj`, the timeout, an interrupt, or a spurious wake-up | thread `t` to terminate (or the timeout) | nothing: it may continue at once |
| Must hold a monitor | no | yes, `obj`'s, else `IllegalMonitorStateException` | no | no |
| Monitors released | none | only `obj`'s, every re-entry, re-acquired before returning | none of the caller's, except `t`'s own monitor if the caller holds it: internally `join` runs `synchronized (this)` and `wait` on `t` [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) | none |
| State while paused | `TIMED_WAITING` | `WAITING`, or `TIMED_WAITING` with a timeout | `WAITING`, or `TIMED_WAITING` with a timeout | `RUNNABLE` |
| `InterruptedException` | yes, flag cleared | yes, flag cleared | yes, flag cleared | no, flag kept |
| Memory guarantee | none | through the monitor `obj` ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)) | everything `t` did is visible once `join` returns because `t` terminated; a timed `join` that returns on its timeout guarantees nothing ([Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4)) | none |
| Basis | [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java) | [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java) | [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java) | [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java) |

The rows that interviews probe:

- **Only `wait` releases a monitor.** `sleep` "does not lose ownership of any monitors" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); in the lab, a thread sleeping inside `synchronized (lock)` keeps a second thread `BLOCKED` for the whole sleep, and the same holds for a thread yielding in a loop [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java). `wait` "performs *n* unlock actions" on its object, every reentrant entry, and re-locks it before returning [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1); it releases *only* that object's monitor, so a waiter that also holds another lock keeps it, and the lab shows a second thread `BLOCKED` on that other lock for as long as the waiter waits [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java).
- **`notify` keeps the monitor.** The woken thread's "lock actions upon resumption cannot succeed until some time after" the notifier "fully unlocks the monitor" [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2); in the lab the notified waiter is `BLOCKED` until the notifier leaves its block [Lab: NotifyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/NotifyTest.java). A common interview table wrongly lists `notify` as releasing the lock.
- **`sleep` and `yield` are static and act on the caller.** `worker.sleep(1000)` compiles and puts the *calling* thread to sleep, not `worker`. Neither has "any synchronization semantics" [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3), so a polling loop with a sleep does not make a non-`volatile` field's change visible.
- **`join` is the one with a memory guarantee of its own.** "The final action in a thread T1 synchronizes-with any action in another thread T2 that detects that T1 has terminated", for example by `T1.join()` [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4). `join(0)` and `join()` wait forever [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); for platform threads `join` is implemented as "a loop of `this.wait` calls conditioned on `this.isAlive`", which is why its states are `WAITING`/`TIMED_WAITING` [Lab: ThreadStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/ThreadStatesTest.java).
- **Interruption.** `sleep`, `wait` and `join` throw `InterruptedException` and clear the flag; `yield` neither throws nor clears it [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java). What to do with the exception is [§4](#4-interruption-cooperative-cancellation-and-interruptedexception) and [Q11.09](#q11-09).

The fifth way to pause, `LockSupport.park`, sits under every lock and queue in `java.util.concurrent`; it reports `WAITING` or `TIMED_WAITING` like `wait`, needs no monitor, and is [12 § 2](12-concurrency-locks-atomics-collections.md#2-condition-locksupport-and-the-abstractqueuedsynchronizer)'s subject.

**Follow-ups an interviewer will ask.**
- *Why is `wait` on `Object` and `sleep` on `Thread`?* `wait` acts on an object's monitor and wait set, the same per-object monitor `synchronized` locks, so it belongs to the object that guards the condition; `sleep` involves no shared object, only the current thread ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)).
- *Why must `wait` sit in a `while` loop?* Being woken does not mean the condition holds: `notifyAll` wakes threads whose condition is still false, another thread can get in first, and spurious wake-ups are permitted [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1) ([Q11.17](#q11-17), [Q11.18](#q11-18)).
- *Which one do you use to wait for a worker's result?* None of them directly in modern code: `Future.get` with a timeout, or a `CountDownLatch` ([12 § 11](12-concurrency-locks-atomics-collections.md#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger), [13 § 2](13-concurrency-executors-and-completablefuture.md#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)); `join` if you own a raw thread, preferably `join(Duration)`, which returns `false` on timeout instead of hanging [Lab: SleepJoinYieldTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s03/SleepJoinYieldTest.java).
- *Is `sleep(1000)` exactly one second?* No. The thread sleeps "for the specified number of milliseconds, subject to the precision and accuracy of system timers and schedulers" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); when the thread actually runs again depends on "scheduling and the availability of processors" [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3).

**Trap to avoid.** Saying "`sleep` releases the lock" or "`notify` hands the lock to the waiting thread". Only `wait` releases a monitor, only the one it is called on, and the notifier keeps its monitor until its `synchronized` block ends.

</details>


<a id="q11-09"></a>
### Q11.09 · Concept · The interruption protocol: what `interrupt()` does to a running, sleeping, waiting and I/O-blocked thread
<!-- ledger: core-java-240-04-43, core-java-pdf-03-08 -->

An interviewer asks: "What actually happens when one thread calls `interrupt()` on another? Walk me through four cases: the target is computing, sleeping, waiting in `wait()`, or blocked reading a socket. And what should the target do when it notices?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `interrupt()` does not stop anything. It sets the target's *interrupt status* (a boolean flag) and wakes the target if it is in one of the calls built to respond. A thread that is computing keeps computing; the flag waits until the code reads it with `isInterrupted()`. A thread in `sleep`, `join` or `wait` wakes up and throws `InterruptedException` from that call, with the flag cleared; from `wait` it first has to re-acquire the monitor. A platform thread blocked in a read on a classic `java.net.Socket` does not wake at all; closing the socket does. Interruption is a request, and the target decides where to stop: it either propagates `InterruptedException` or restores the flag with `Thread.currentThread().interrupt()` and returns. Swallowing it loses the request.

**Full explanation.** The JLS defines the action in two parts: the target's interruption status is set to true, and if the target is in some object's wait set, it is removed from it so that it can resume [Doc: JLS 25 §17.2.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.3). Everything else follows from which calls watch that flag ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception) has the mechanism, including the three per-thread events HotSpot unparks):

| The target is | What it sees | Flag afterwards | Basis |
|---|---|---|---|
| computing (a loop, no blocking call) | nothing, until it calls `isInterrupted()` | set, until read | [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/CancellationTest.java) |
| in `Thread.sleep` | `InterruptedException` ("sleep interrupted") at once | cleared | [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java) |
| in `t.join()` | `InterruptedException` at once | cleared | [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java) |
| in `obj.wait()` | leaves the wait set, re-acquires `obj`'s monitor (`BLOCKED` while another thread holds it), then `InterruptedException` | cleared | [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java) |
| reading an `InterruptibleChannel` (`SocketChannel`, `FileChannel`, `Pipe`) | the channel is closed; `ClosedByInterruptException` | set | [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java) |
| reading a classic `Socket`, on a platform thread | nothing; still blocked | set, unread | [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java) |
| `BLOCKED` entering a `synchronized` block | nothing; it enters when the monitor is free | set, unread | [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java) |

The `Thread.interrupt` Javadoc lists the same cases: for `wait`, `join` and `sleep`, "its interrupt status will be cleared and it will receive an `InterruptedException`"; for an `InterruptibleChannel` the channel is closed and the status set; otherwise the status is simply set [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Three points correct the usual wrong answers to this question:

- **The exception comes from the blocking call, at once.** An interrupted sleeper does not "go to a ready state and get the exception later"; `sleep` itself returns by throwing, and Java has no "ready" state ([Q11.07](#q11-07)). In the lab, the sleeper, the joiner and the queue taker each ended within 2 s of the interrupt with `InterruptedException` and the flag `false` [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java). The only delay is `wait`'s re-acquisition of the monitor: "this wait will, after re-locking m's monitor, throw `InterruptedException`" [Doc: JLS 25 §17.2.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.3).
- **The flag works before the call too.** A thread interrupted *before* it calls `sleep` throws as soon as it does: in the lab `sleep(Duration.ofHours(1))` on an already interrupted thread throws at once [Lab: InterruptStatusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/InterruptStatusTest.java). So an interrupt is never lost just because it arrived between two blocking calls, as long as nobody clears the flag.
- **Classic socket I/O is the big exception.** In the lab a platform thread blocked in a loopback socket `read` was still blocked 300 ms after `interrupt()`, and closing the socket from another thread ended the read with an `IOException` within 2 s [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java). Code that talks to a peer over a classic socket needs a read timeout (`Socket.setSoTimeout`) or a cancel that closes the socket [Src: JDK 25, java.net.Socket](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/Socket.java); on a virtual thread the same read is interruptible ([14](14-concurrency-virtual-threads.md)).

What the target does next is the protocol. By the time a `catch (InterruptedException e)` runs, the flag is already cleared, so the exception is the only evidence left [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). The two correct responses are: declare `throws InterruptedException` and let it propagate, so every caller knows the method can be cancelled; or, where the signature cannot declare it (`Runnable.run`, a callback), call `Thread.currentThread().interrupt()` to restore the flag and return. In the lab, a `Runnable` that restores the flag leaves `isInterrupted()` true for the code that owns the thread, and one that swallows the exception leaves it false [Lab: InterruptStatusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/InterruptStatusTest.java). The interrupt also carries a memory guarantee: it "synchronizes-with any point where any other thread (including T2) determines that T2 has been interrupted" [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4), so a reason written to a plain field before `interrupt()` is visible to the target once it sees the interrupt ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)).

**Follow-ups an interviewer will ask.**
- *`isInterrupted()` or `Thread.interrupted()`?* `isInterrupted()` reads any thread's flag and leaves it alone; the static `Thread.interrupted()` reads the current thread's flag and clears it, so a second call returns `false` [Lab: InterruptStatusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/InterruptStatusTest.java). Use `Thread.interrupted()` only right before you throw `InterruptedException` yourself, as `AbstractQueuedSynchronizer.acquireInterruptibly` does ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)).
- *How often should a computing loop check?* Often enough for the cancel latency you need. [§4](#4-interruption-cooperative-cancellation-and-interruptedexception)'s `PrimeCounter` checks every 1,024 candidates and stops within 2 s of the interrupt; a loop that never checks ran a million more iterations after it [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/CancellationTest.java).
- *What does `Future.cancel(true)` or `shutdownNow()` do to a running task?* They interrupt the thread running it, nothing more: `cancel(true)` means "the thread executing this task should be interrupted" [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java). A task that ignores the flag runs on, which is [Q11.10](#q11-10)'s incident; pools are [13 § 2](13-concurrency-executors-and-completablefuture.md#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)'s subject.
- *Can you interrupt a thread that is `BLOCKED` on a `synchronized` block?* You can set its flag, but it keeps waiting for the monitor and enters later with the flag set [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java). `ReentrantLock.lockInterruptibly()` is the lock you can abandon ([12 § 1](12-concurrency-locks-atomics-collections.md#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)).

**Trap to avoid.** Saying "`interrupt()` stops the thread" or "the interrupted thread gets the exception when it next runs". The method sets a flag and wakes a few kinds of blocking call; a computing thread or a thread in classic socket I/O carries on until its own code reacts.

</details>

<a id="q11-10"></a>
### Q11.10 · Production scenario · Bug hunt · The Cancel button does nothing: a worker catches `InterruptedException`, logs it and keeps going

An interviewer frames it: "Our reporting service runs CSV exports on a pool of four threads. The Cancel button calls `future.cancel(true)` on the export's `Future`, gets `true`, and the UI says 'cancelled'. But the database team says cancelled exports keep running their queries to the end, the export pool is often full, and new exports wait minutes in the queue. The logs are full of `export interrupted at page …, continuing`. Here is the export loop. What is wrong, how do you prove it, and how do you fix it?"

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_10.java
    public static final class SwallowingExport implements Runnable {

        private final IntConsumer writePage;
        private final int pages;
        private final Duration throttle;
        private final Consumer<String> log;

        @Override
        public void run() {
            for (int page = 1; page <= pages; page++) {
                writePage.accept(page);
                try {
                    Thread.sleep(throttle);
                } catch (InterruptedException e) {
                    log.accept("export interrupted at page " + page + ", continuing");
                }
            }
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `cancel(true)` only interrupts the thread running the export. The interrupt arrives while the loop sleeps between pages, `sleep` throws `InterruptedException` and clears the interrupt flag, and the `catch` logs it and starts the next page. The request is gone: the `Future` reports cancelled, but the thread writes every remaining page. Confirm it with a thread dump (export threads still alive, between `sleep` and the JDBC read) and the log line. Fix: let `InterruptedException` end the loop and restore the flag at the `Runnable` boundary; give the query a timeout, because a blocked database read does not respond to interrupts; and alert on cancelled jobs that are still running.

**Full explanation.** Work through it as an incident.

1. **What the symptoms say.** `cancel(true)` returned `true`, so the `Future` changed state; the work did not stop, so the thread running it ignored the request. `cancel(true)` asks for nothing more than an interrupt: "the thread executing this task should be interrupted" [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java). The "continuing" log line names the place the request was lost.
2. **Hypotheses, most likely first.** (a) The export catches `InterruptedException` and carries on. (b) The thread is stuck in a call that ignores interrupts, such as a database read over a classic socket, and would stop only after it returns. (c) `cancel` is called on a different `Future` from the one running (a wrapper, or a retry that resubmitted the job). The log line already points at (a); (b) often hides behind it.
3. **Evidence.** A thread dump of a pod with cancelled exports ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)): the export threads are alive, alternating between `TIMED_WAITING (sleeping)` in `SwallowingExport.run` and `RUNNABLE` in the driver's socket read. Two dumps a few seconds apart show the same export threads still busy, and the export's progress log keeps advancing for a job the UI cancelled. The log shows one "interrupted, continuing" line per cancel, followed by more pages. In the lab, the export kept writing pages after `cancel(true)` returned `true` and `isCancelled()` reported `true`, and logged exactly that line [Lab: Q11OutputsTest.q11_10_swallowing](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java).
4. **Why the catch defeats it.** `sleep` throws `InterruptedException` and clears the interrupt status before the `catch` runs [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java), so after the log line nothing records that a stop was asked for. The next `sleep` blocks normally, and the pool's own `shutdownNow()` at deploy time is swallowed the same way ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception) has the protocol).
5. **Fix.** Make the pause propagate `InterruptedException` out of the page loop, and at `run()`, which cannot declare it, restore the flag and stop (Code below). Do not report the cancellation as a failure. In the lab, the fixed export stopped within 2 s of `cancel(true)`, at most one page after it, and logged `export cancelled: sleep interrupted` [Lab: Q11OutputsTest.q11_10_cancellable](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). Then close hypothesis (b): the database read does not respond to an interrupt on a platform thread ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)), so set a query timeout, which makes the driver give up and throw `SQLTimeoutException` when "the limit is exceeded", or call `Statement.cancel()`, which "can be used by one thread to cancel a statement that is being executed by another thread", if the driver supports it [Src: JDK 25, java.sql.Statement](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.sql/share/classes/java/sql/Statement.java).
6. **Prevention and monitoring.** A review rule (and a static-analysis check) against `catch (InterruptedException e)` blocks that neither rethrow nor call `interrupt()`; a metric for "cancelled jobs still running N seconds after cancel" next to the pool's active-thread and queue-size metrics; and a test like the lab's for every long-running task: cancel it, and assert it ends within a bound.

**Code.** The fixed export. The approach: the loop's method declares `InterruptedException`, so the pause can end it, and only the `Runnable` boundary catches it.

1. `writeAll()` writes a page and pauses; it has no `catch`, so an interrupt during the pause, or one already pending when the pause starts, ends the loop.
2. `run()` catches `InterruptedException`, restores the flag for the pool, and logs a cancellation, not an error.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_10.java
    public static final class CancellableExport implements Runnable {

        private final IntConsumer writePage;
        private final int pages;
        private final Duration throttle;
        private final Consumer<String> log;

        @Override
        public void run() {
            try {
                writeAll();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); // run() cannot rethrow: keep the request visible to the pool
                log.accept("export cancelled: " + e.getMessage());
            }
        }

        private void writeAll() throws InterruptedException {
            for (int page = 1; page <= pages; page++) {
                writePage.accept(page);
                Thread.sleep(throttle); // throws at once if the status is already set
            }
        }
    }
```

If a page took long to write, the loop would also check `Thread.currentThread().isInterrupted()` inside the page, as [§4](#4-interruption-cooperative-cancellation-and-interruptedexception)'s `PrimeCounter` does. [Exercise 11.1](#ex11-1) builds a worker that combines both.

**Follow-ups an interviewer will ask.**
- *`cancel(true)` returned `true`. Doesn't that prove the job stopped?* No. The return value only says the `Future` moved to the cancelled state; the Javadoc warns that it "does not necessarily indicate whether the task is now cancelled" and that an in-progress task is only "interrupted in an attempt to stop the task" [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java). The lab's swallowing export shows `isCancelled()` true while it keeps writing [Lab: Q11OutputsTest.q11_10_swallowing](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java).
- *Why not catch `InterruptedException` and just `return`?* It stops this task, but the flag stays cleared, so the pool thread, or a caller further up that also blocks, never learns of the request. Restoring the flag costs one line and keeps the request visible ([Q11.09](#q11-09)).
- *The service layer wraps everything in `catch (Exception e)` and retries. What happens?* The same bug in a wider net: `InterruptedException` is an `Exception`, so a cancel is retried as a transient failure. Catch the specific exceptions you can handle; [Q06.14](06-java-exceptions-strings-io.md#q06-14) covers the service-layer version.
- *How would you make cancel instant for the export's database read?* Cancel the statement (`Statement.cancel()`) from the cancelling thread, or run the read with a query timeout; an interrupt alone does not reach a platform thread blocked in a classic socket read [Lab: BlockingCallsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s04/BlockingCallsTest.java).

**Trap to avoid.** Logging `InterruptedException` and carrying on, or "fixing" it with `catch (InterruptedException ignored) {}`. Either one throws away the cancellation, and the bug only shows at the worst times: on cancel, on shutdown and during deploys.

</details>

<a id="q11-11"></a>
### Q11.11 · Concept · `stop`, `suspend`, `resume` and `ThreadGroup`: why they were unsafe, what they do in Java 25, and what replaced them
<!-- ledger: core-java-pdf-01-27, core-java-240-05-07 -->

An interviewer asks: "Old code calls `Thread.stop()` to kill a stuck worker and `suspend()`/`resume()` to pause one, and some of it does that to a whole `ThreadGroup`. Why were these deprecated, what happens if you call them on Java 25, and what do you use instead?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `stop()` made the target throw `ThreadDeath` wherever it happened to be, and the exception released every monitor the thread held, so objects it was halfway through changing became visible to other threads in a broken state. `suspend()` froze a thread with its locks held, so any thread that needed one of those locks, including the one meant to call `resume()`, could deadlock. `ThreadGroup` offered the same operations for whole groups. In Java 25, `Thread.stop()` compiles with a removal warning and always throws `UnsupportedOperationException`; `suspend()`, `resume()` and `ThreadGroup.stop()`/`suspend()`/`resume()` no longer exist. The replacements are interruption (plus a flag the target checks), closing the resource a thread is blocked on, waiting on a condition instead of suspending, and an `ExecutorService` to own and shut down a set of threads.

**Full explanation.** Both methods failed for the same reason: one thread acted on another at an arbitrary point, without the target's cooperation.

- **`stop`.** "Stopping a thread caused it to unlock all the monitors that it had locked (as a natural consequence of the `ThreadDeath` exception propagating up the stack). If any of the objects previously protected by these monitors were in an inconsistent state, the damaged objects became visible to other threads, potentially resulting in arbitrary behavior" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). A transfer stopped between the debit and the credit leaves the money gone, and nothing reports it. Catching `ThreadDeath` to repair the damage did not work, because it could be thrown anywhere, including inside the repair ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception) quotes the deprecation page).
- **`suspend` and `resume`.** A suspended thread kept its monitors; "if the thread that would resume the target thread attempts to lock this monitor prior to calling resume, deadlock results" [Doc: Java Thread Primitive Deprecation, Java SE 8](https://docs.oracle.com/javase/8/docs/technotes/guides/concurrency/threadPrimitiveDeprecation.html).
- **`ThreadGroup`.** It "provided a way in early Java releases to group threads and provide a form of *job control* for threads" [Src: JDK 25, java.lang.ThreadGroup](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadGroup.java). The job control was `stop`, `suspend` and `resume` applied to every thread in the group, so it inherited both flaws, and its access checks relied on the Security Manager, which is gone ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)).

What each does on Java 25:

| API | Java 25 | Basis |
|---|---|---|
| `Thread.stop()` | [Deprecated for removal since Java 18 — use interrupt()]; compiles with a removal warning, always throws `UnsupportedOperationException`, and the target is untouched | [Lab: Q11OutputsTest.q11_11_stop](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java), [Doc: JDK 20 release notes](https://www.oracle.com/java/technologies/javase/20-relnote-issues.html) |
| `Thread.suspend()`, `resume()` | [Removed in Java 23]; source code fails with "cannot find symbol"; old bytecode throws `NoSuchMethodError` when the call runs | [Lab: Q11OutputsTest.q11_11_removed](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java), [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html) |
| `ThreadGroup.stop()`, `suspend()`, `resume()` | [Removed in Java 23]; "cannot find symbol" | [Lab: Q11OutputsTest.q11_11_removed](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java), [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html) |
| `ThreadGroup.destroy()`, `setDaemon()` | deprecated for removal since 16; `destroy()` "does nothing", and the group's daemon status "is not used for anything" | [Src: JDK 25, java.lang.ThreadGroup](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadGroup.java) |
| `ThreadGroup.interrupt()` | still works: interrupts every live platform thread in the group and its subgroups | [Lab: Q11OutputsTest.q11_11_groupInterrupt](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java) |

The last row is telling: the one group operation that survived is the cooperative one. The Javadoc of `stop()` still describes the replacement: "code that simply modifies some variable to indicate that the target thread should stop running. The target thread should check this variable regularly … If the target thread waits for long periods (on a condition variable, for example), the `interrupt` method should be used to interrupt the wait" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). In practice:

- *Instead of `stop`*: `interrupt()`, handled by the target at a point where its data is consistent ([Q11.09](#q11-09)), plus a `volatile` flag if the target must also learn why ([§9](#9-volatile-visibility-and-ordering-without-atomicity)); for a thread blocked in classic socket I/O, close the socket ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)).
- *Instead of `suspend`/`resume`*: a state the target checks and waits on while holding no other lock, with `wait`/`notifyAll` ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)) or a lock and condition ([12 § 2](12-concurrency-locks-atomics-collections.md#2-condition-locksupport-and-the-abstractqueuedsynchronizer)).
- *Instead of `ThreadGroup` job control*: an `ExecutorService` that owns its threads, with `shutdown`, `shutdownNow` and `awaitTermination` ([13 § 2](13-concurrency-executors-and-completablefuture.md#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)); structured concurrency [Preview in Java 25, JEP 505] will group the subtasks of one operation, and this guide teaches it once it is final ([14](14-concurrency-virtual-threads.md)) [Doc: JEP 505](https://openjdk.org/jeps/505).

The release-by-release timeline is in [07 §10](07-java-modern-language-features.md#10-migration-paths-from-java-8-to-25), with a lab that runs an old `Worker` compiled for Java 21 on Java 25.

**Follow-ups an interviewer will ask.**
- *A dependency compiled years ago calls `Thread.suspend()`. Does the application start on Java 25?* Yes: the class loads, and the call fails with `NoSuchMethodError` only when that code path runs [Doc: JDK 23 release notes](https://www.oracle.com/java/technologies/javase/23-relnote-issues.html); 07's lab shows it ([07 §10](07-java-modern-language-features.md#10-migration-paths-from-java-8-to-25)). Scan JARs with `jdeprscan --for-removal` on the old JDK before upgrading: on Java 21 `suspend` and `resume` are still present and deprecated for removal [Doc: Java SE 21 API, java.lang.Thread](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Thread.html), and the tool lists uses of such APIs [Doc: jdeprscan man page, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jdeprscan.html). Run on JDK 25, the scan reports `Thread::stop()` but says nothing about the removed `suspend` and `resume` (observed with JDK 25.0.5.1 on a class compiled with `--release 21`, 2026-12-22), so a clean JDK 25 scan does not clear the JAR ([07 §10](07-java-modern-language-features.md#10-migration-paths-from-java-8-to-25)).
- *What if a thread is truly stuck in code that never checks for interruption, such as a third-party library loop?* Inside one JVM there is no safe way to stop it. Run that work where it can be killed as a whole: a separate process, or a container the orchestrator restarts, and set timeouts on everything it waits for.
- *Why is `ThreadDeath` relevant to `catch (Throwable t)`?* Under the old `stop()`, a broad `catch (Throwable t)` could swallow `ThreadDeath` and keep the thread running half-broken. `ThreadDeath` is [Deprecated for removal since Java 20] together with the degrading of `stop()` [Doc: JDK 20 release notes](https://www.oracle.com/java/technologies/javase/20-relnote-issues.html), so new code never sees it.
- *What is left of `ThreadGroup` that matters?* Every platform thread still belongs to one, and a group caps the priority of its threads ([Q11.06](#q11-06)); an exception that escapes `run()` of a thread with no handler of its own goes to its group's `uncaughtException`, which passes it to the default handler or prints the trace ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). New code should not create groups.

**Trap to avoid.** Answering "`stop()` is deprecated, so it still works but is discouraged". On Java 25 it throws `UnsupportedOperationException` every time, and `suspend()`/`resume()` do not exist at all.

</details>

<a id="q11-12"></a>
### Q11.12 · Output · Two threads increment a shared `int` 10,000 times each: what can it print, and why?
<!-- ledger: honeywell-optum-md-01-25 (secondary: honeywell-optum-md-01-74) -->

This program runs in a fresh JVM. `twoThreads` starts two platform threads, releases them together with one latch, lets each run the given increment 10,000 times, and joins both. The three counters are a plain `int` field, an `int` changed only inside a `synchronized` method, and an `AtomicInteger`. What can the three lines show?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_12.java
    public static void main(String[] args) throws InterruptedException {
        Totals totals = countOnce();
        System.out.println("plain int: " + totals.plain());
        System.out.println("synchronized: " + totals.locked());
        System.out.println("AtomicInteger: " + totals.atomic());
    }

    public static Totals countOnce() throws InterruptedException {
        Counters counters = new Counters();
        twoThreads(() -> counters.plain++);
        twoThreads(counters::incrementLocked);
        twoThreads(counters.atomic::incrementAndGet);
        return new Totals(counters.plain, counters.lockedTotal(), counters.atomic.get());
    }

    public record Totals(int plain, int locked, int atomic) {}

    private static final class Counters {
        int plain;
        private int locked;
        final AtomicInteger atomic = new AtomicInteger();

        synchronized void incrementLocked() {
            locked++;
        }

        synchronized int lockedTotal() {
            return locked;
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The last two lines are always exact; the first is one value from a permitted range:

```text
plain int: N        (any run: 2 ≤ N ≤ 20000; often well below 20000)
synchronized: 20000
AtomicInteger: 20000
```

`counters.plain++` is a read, an add and a write, and two threads can interleave those steps so that both write the same value: each such collision loses an increment. No interleaving can add more than one per increment, so the total never exceeds 20,000. The `synchronized` method makes each increment run whole under one monitor, and `incrementAndGet` is a single atomic operation, so neither loses anything.

**Full explanation.** The lab runs the class in a child JVM and asserts the exact second and third lines and the range of the first; a repeated in-process test asserts the same over 20 more runs [Lab: Q11OutputsTest.q11_12](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java).

- **Why updates are lost.** The JLS defines `x++` as two steps on the variable: "the value 1 is added to the value of the variable and the sum is stored back into the variable" [Doc: JLS 25 §15.14.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.14.2); in bytecode it is `getfield`, `iadd`, `putfield`, with the value held in the thread's own frame in between [Lab: ReadModifyWriteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/ReadModifyWriteTest.java). If thread A reads 41 and thread B reads 41 before A writes, both write 42. That is a *lost update*, the read-modify-write shape of [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write).
- **Why the upper bound is 20,000.** Every write stores one more than a value that a read returned, and there are 20,000 writes in total, each building on at most all the increments before it; no interleaving manufactures an extra increment.
- **Why the lower bound is 2, not 0 or 1.** `main` reads the field after `join`, so every write of both threads happens-before that read. The JLS lets a read see a write only if there is "no intervening write w' to v (i.e. no write w' to v such that hb(w, w') and hb(w', r))" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Within one thread, program order is happens-before order ("if x and y are actions of the same thread and x comes before y in program order, then hb(x, y)"), so `main` can only see one of the two threads' *last* writes. A thread's last increment reads the field after that same thread's earlier writes, so it cannot read the initial 0 and reads at least 1; its write is at least 2. Values between are timing: a run that is never interrupted mid-increment gives 20,000.
- **What a real run shows.** As an observation, not a guarantee: five runs of the class on 2026-12-20 (JDK 25.0.5.1, a 4-CPU Linux container) printed `plain int:` values from 10,769 to 15,926, and the other two lines exactly. On another machine, or with the JIT compiler choosing to keep the field in a register for the whole loop, the number can be different, including exactly 20,000. That is why the lab asserts the range and never a loss ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write) reports the same pattern: losses in early rounds, none later in the same JVM).
- **Why the fixes are exact.** `incrementLocked` and `lockedTotal` take the `Counters` object's monitor, so the read-add-write of one thread cannot interleave with the other's, and each unlock happens-before the next lock of the same monitor, so each increment sees the previous one [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)). `AtomicInteger.incrementAndGet` "atomically increments the current value, with memory effects as specified by `VarHandle#getAndAdd`" [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java); how it does that without a lock (a compare-and-swap in a loop, or one hardware instruction) is [Q12.13](12-concurrency-locks-atomics-collections.md#q12-13)'s.

Making the field `volatile` would not help: `volatile` orders and publishes each read and write, but `count++` is still two accesses with a gap between them ([§9](#9-volatile-visibility-and-ordering-without-atomicity), [Q11.22](#q11-22)).

**Follow-ups an interviewer will ask.**
- *Your unit test of this counter passes every time. Is it correct?* A test on one thread never interleaves, and a test on two threads may not overlap on a given machine; passing proves nothing about a race. [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write) explains why the lab only asserts permitted sets for racy code, and fixes the design instead of testing for the bug.
- *The same thing happens with a payment: a retried request charges a customer twice. Is the fix `synchronized`?* No. The two attempts usually run on different instances, so no JVM lock sees both; a duplicate payment is fixed with an idempotency key stored with the payment, and a lost update in the database with row locks or an atomic `UPDATE` ([54](54-architect-production-scenarios.md), [17 §10](17-spring-transactions.md#10-optimistic-and-pessimistic-locking-retries-and-deadlocks)).
- *Which fix would you choose for a hot hit counter?* An atomic class: one operation, no monitor. For a statistics counter that many threads update, `LongAdder` keeps "one or more variables that together maintain an initially zero `long` sum", grows that set when updates are contended, and adds them up in `sum()` [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java) ([12 § 7](12-concurrency-locks-atomics-collections.md#7-contention-longadder-striping-and-false-sharing-contended)).
- *Is this a race condition or a data race?* Both: the result depends on timing, and the two threads' writes to `plain` are conflicting accesses with no happens-before between them. [Q11.13](#q11-13) shows that either can exist without the other.

**Trap to avoid.** Answering "it prints 20,000" or "it prints some number below 20,000". The correct answer is a range: never more than 20,000, often less, sometimes exactly 20,000, and the only safe statement about one run is the range.

</details>

<a id="q11-13"></a>
### Q11.13 · Difference · Race condition vs data race: why a program can have either one without the other
<!-- ledger: honeywell-optum-md-01-25 -->

An interviewer asks: "People use 'race condition' and 'data race' as if they meant the same thing. Do they? Give me an example of a race condition without a data race, and a data race that never produces a wrong result. If my code has no data races, is it thread-safe?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** They are different. A **race condition** is a logic bug: the program's result depends on the timing or interleaving of threads. A **data race** is a term the JLS defines: two accesses to the same variable, at least one a write, that are not ordered by happens-before. A check-then-act over a `ConcurrentHashMap` (`get`, then `put`) has a race condition but no data race, because every map operation is properly synchronized. A plain `boolean` that several threads set to `true` has a data race, even when every outcome looks fine. Being free of data races does not make code thread-safe: compound actions still need to be atomic.

**Full explanation.** The definitions first.

- *Data race.* Two accesses to the same variable are "conflicting if at least one of the accesses is a write" [Doc: JLS 25 §17.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.1), and "when a program contains two conflicting accesses (§17.4.1) that are not ordered by a happens-before relationship, it is said to contain a data race" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). It is a property of the memory accesses, checkable in principle from the program and the happens-before rules ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)).
- *Race condition.* The JLS does not define it. It is a property of the program's logic: the outcome is wrong for some interleavings and right for others ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)).

| | Data race | No data race |
|---|---|---|
| **Race condition** | `count++` on a plain field ([Q11.12](#q11-12)): conflicting writes with no ordering, and lost updates | check-then-act through a thread-safe map: `RacyInventory` reads stock with `get` and writes with `put`, each properly synchronized, and can still sell the last unit twice |
| **No race condition** | a plain `boolean warned` that many threads set to `true` after logging a warning: conflicting writes, but any interleaving gives the same useful result (two threads may both log it, which is harmless) | `SynchronizedCounter`: every access under one monitor, always 20,000 |
| Basis | [Lab: ReadModifyWriteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/ReadModifyWriteTest.java) (`count++`); the `boolean` cell is a JLS argument, not a test | [Lab: CheckThenActTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/CheckThenActTest.java) (inventory), [Lab: ReadModifyWriteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/ReadModifyWriteTest.java) (`SynchronizedCounter`) |

The JLS states the top-right cell itself: "sequential consistency and/or freedom from data races still allows errors arising from groups of operations that need to be perceived atomically and are not" [Doc: JLS 25 §17.4.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.3). In the lab, the check-then-act inventory is only asserted to stay inside its permitted set, while the version that checks and acts under one lock sells the last unit exactly once in every repetition [Lab: CheckThenActTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s05/CheckThenActTest.java). Each map call is atomic; the pair is not, and that pair is what the business rule needs.

The bottom-left cell is the dangerous one, because it looks harmless. It is still a bug in Java, for two reasons. The JLS's strongest guarantee, that "if a program is correctly synchronized, then all executions of the program will appear to be sequentially consistent", applies only to programs with no data races [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5); with one, the reasoning "each thread runs its statements in order and others see them" no longer holds. And the harmlessness lasts only while the racy value carries no meaning: the day the field becomes a stop flag, a reader may never see the write ([Q11.21](#q11-21)), and the day it holds a reference to a newly built object, a reader may see the object before its fields ([Q11.24](#q11-24)). The JLS bounds the damage only in a narrow sense: "a data race cannot cause incorrect behavior such as returning the wrong length for an array" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5).

So the two terms call for two checks in a review: *Is every shared variable accessed under one ordering mechanism* (a lock, `volatile`, a concurrent class)? That removes data races. *Is every compound action on shared state atomic* (one lock or one atomic operation across the whole check-then-act or read-modify-write)? That removes race conditions. [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization) turns both into design strategies.

**Follow-ups an interviewer will ask.**
- *Can a race condition exist with no shared memory at all?* Yes: two service instances that read a database row and write it back race through the database, and two processes that check a file and then create it race through the file system (TOCTOU). No Java variable is involved, so the JLS's data-race notion does not apply; the database's isolation and locking does ([17 §10](17-spring-transactions.md#10-optimistic-and-pessimistic-locking-retries-and-deadlocks)).
- *Does making the field `volatile` fix `count++`?* No. Each read then sees the latest write and nothing is reordered around it, but the read and the write are still two separate actions, so two threads can still read the same value and both write the next one: the race condition stays ([§9](#9-volatile-visibility-and-ordering-without-atomicity), [Q11.22](#q11-22)).
- *How do you fix the top-right example?* Make the check and the act one atomic operation: `compute` or `merge` on the map, which the `ConcurrentHashMap` Javadoc says are "performed atomically" [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java), or one lock around both ([12 § 8](12-concurrency-locks-atomics-collections.md#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)).
- *Can tools find them?* Data races are mechanical and can in principle be detected from the accesses; race conditions depend on what the program is supposed to do, so only reasoning about invariants, or tests of those invariants under load, find them.

**Trap to avoid.** Saying "I use only thread-safe collections, so there are no race conditions". Thread-safe parts remove data races; they do not make a sequence of calls atomic.

</details>

<a id="q11-14"></a>
### Q11.14 · Concept · How `synchronized` works: monitors, instance vs class locks, reentrancy, and what other threads can run meanwhile
<!-- ledger: core-java-pdf-01-10, core-java-240-04-23, core-java-240-04-24, core-java-pdf-03-69, core-java-240-04-22, core-java-240-04-25, core-java-240-04-26, core-java-240-04-27, core-java-240-04-28, core-java-pdf-01-26, core-java-240-04-29, core-java-240-04-30, core-java-pdf-02-33, core-java-240-04-21, core-java-pdf-01-25 -->

An interviewer asks: "Explain `synchronized`. What exactly gets locked by a `synchronized` instance method, a `static synchronized` method and a `synchronized` block? While one thread is inside a `synchronized` method of an object, what can other threads do with that object and with the class? What happens if the thread calls another `synchronized` method of the same object? And why should the reading methods be `synchronized` too?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `synchronized` always locks an object's *monitor*, never a method. An instance method locks `this`; a `static` method locks the class's `Class` object; a block locks whatever object its expression names. Only one thread can own a monitor at a time, and other threads that ask for the *same* monitor wait in `BLOCKED`. Everything else keeps running: unsynchronized methods, `synchronized` methods of other instances, and `static synchronized` methods (a different monitor). Monitors are reentrant, so the owner can call other `synchronized` methods of the same object. The monitor is released when the method or block exits, normally or by an exception. And `synchronized` gives visibility as well as exclusion: an unlock happens-before the next lock of the same monitor, which is why readers need the lock too.

**Full explanation.** One construct underlies all of it: "Each object in Java is associated with a monitor, which a thread can lock or unlock. Only one thread at a time may hold a lock on a monitor" [Doc: JLS 25 §17.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.1). [§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy) builds each point; here they are in the order interviewers ask.

- **What is locked.** "For a class (`static`) method, the monitor associated with the `Class` object for the method's class is used. For an instance method, the monitor associated with `this` … is used" [Doc: JLS 25 §8.4.3.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.4.3.6). A `synchronized (expr)` block locks the monitor of the object `expr` evaluates to [Doc: JLS 25 §14.19](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.19). So "the method is locked" is wrong: two different `synchronized` methods of one object exclude each other, and one method called on two objects does not.
- **What others can still do.** "Acquiring the lock associated with an object does not in itself prevent other threads from accessing fields of the object or invoking un-synchronized methods on the object" [Doc: JLS 25 §14.19](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.19). In the lab, while a helper held an instance's monitor, a second thread calling another `synchronized` method of it was `BLOCKED`, while an unsynchronized method of it, a `synchronized` method of another instance and a `static synchronized` method all completed; holding the `Class` object's monitor blocked only the `static synchronized` method [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java). Instance and class locks are independent, and there is one `Class` object, so one class lock, per class per class loader ([08 §5](08-jvm-memory-and-class-loading.md#5-class-loaders-delegation-identity-custom-loaders-and-leaks)).
- **Reentrancy.** "A thread *t* may lock a particular monitor multiple times; each unlock reverses the effect of one lock operation" [Doc: JLS 25 §17.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.1); the JVM keeps an entry count per monitor and releases it when the count returns to zero [Doc: JVMS 25 §6.5 monitorenter](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.monitorenter). In the lab a `synchronized` override calling `super.deposit` inside a `synchronized` block entered one monitor three times, and `Thread.holdsLock` was `true` inside and `false` after the outer block [Lab: ReentrancyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/ReentrancyTest.java). Without reentrancy a thread would deadlock on itself.
- **Release on exceptions.** The lock is released "if execution of the Block completes abruptly for any reason" [Doc: JLS 25 §14.19](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.19); a `synchronized` method does it through the `ACC_SYNCHRONIZED` flag, a block through `monitorenter`/`monitorexit` plus an exception handler [Lab: SynchronizedBytecodeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/SynchronizedBytecodeTest.java). The half-done update is not undone, so validate before you mutate.
- **Visibility.** "An unlock on a monitor *happens-before* every subsequent lock on that monitor" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). A reader that takes the same lock sees everything the last writer did before unlocking; a reader that skips the lock has a data race and may see a stale value, even of a single `int` ([Q11.13](#q11-13), [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)). Synchronization is about visibility as much as about mutual exclusion.
- **Choosing the lock.** Every object has a monitor, so the choice of object decides who else can take it. A `private final Object lock` is reachable only by the class's own code; `this` is shared with every caller that holds the reference; a string literal or a boxed value may be shared with unrelated code ([Q11.16](#q11-16), [Q02.22](02-java-equality-immutability-records.md#q02-22)).

How HotSpot implements a monitor (lightweight locking with a compare-and-swap on the object header, inflation to an `ObjectMonitor` under contention) is in [§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy) and [08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers); it changes the cost, never the meaning.

**Follow-ups an interviewer will ask.**
- *Is a `synchronized` method the same as `synchronized (this)` around its body?* Yes in behavior: the JLS gives that equivalence for instance methods, and `synchronized (Foo.class)` for `static` ones [Doc: JLS 25 §8.4.3.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.4.3.6). The bytecode differs (a method flag instead of `monitorenter`/`monitorexit`) [Lab: SynchronizedBytecodeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/SynchronizedBytecodeTest.java), and a block lets you lock less code and a private object.
- *Can a thread waiting to enter a `synchronized` method be interrupted or time out?* No. It stays `BLOCKED` until the monitor is free, and an interrupt only sets its flag [Lab: MonitorOwnershipTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/MonitorOwnershipTest.java). `ReentrantLock` adds `tryLock` with a timeout, `lockInterruptibly`, fairness and several conditions ([12 § 1](12-concurrency-locks-atomics-collections.md#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)).
- *Is the order in which `BLOCKED` threads get the monitor first-come, first-served?* The JLS does not promise any order; it is HotSpot's choice and code must not depend on it ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy), Framework vs language). Use a fair `ReentrantLock` if you need an ordering policy.
- *A Spring `@Service` has a `synchronized` method. How many threads can run it at once?* One in total, because the singleton bean is one object shared by every request thread ([15](15-spring-ioc-and-bean-lifecycle.md)); if it does I/O, that one lock becomes the service's bottleneck ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)'s Production scenario, [Q11.29](#q11-29)).

**Trap to avoid.** Saying "`synchronized` locks the method" or "`static synchronized` also locks every instance". It locks one object's monitor; anything that does not ask for that same monitor runs freely.

</details>

<a id="q11-15"></a>
### Q11.15 · Output · Which of these `synchronized` blocks compile, and which one does not protect the counter?
<!-- ledger: core-java-240-04-31 -->

Three candidates do not compile in the lab's class `Hits`, which has a field `private int hits`: a constructor declared `synchronized Hits() {}`, a method body `synchronized (hits) { hits++; }`, and a method body `synchronized (null) { hits++; }`. Which compiler errors do they give? The two methods below do compile. This program runs in a fresh JVM: two threads each call `recordWithFieldLock` 10,000 times, then two threads each call `recordWithFinalLock` 10,000 times (started together and joined, as in [Q11.12](#q11-12)). What can the two lines show?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_15.java
    public static void main(String[] args) throws InterruptedException {
        Visits visits = new Visits();
        twoThreads(visits::recordWithFieldLock);
        twoThreads(visits::recordWithFinalLock);
        System.out.println("locked on the tally field: " + visits.tallyCount());
        System.out.println("locked on a final object: " + visits.guardedCount());
    }

    public record Tally(int count) {
        Tally plusOne() {
            return new Tally(count + 1);
        }
    }

    public static final class Visits {
        private Tally tally = new Tally(0);
        private final Object lock = new Object();
        private int guarded;

        public void recordWithFieldLock() {
            synchronized (tally) {
                tally = tally.plusOne();
            }
        }

        public void recordWithFinalLock() {
            synchronized (lock) {
                guarded++;
            }
        }

        public int tallyCount() { // read after the writers were joined
            return tally.count();
        }

        public int guardedCount() {
            synchronized (lock) {
                return guarded;
            }
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The three candidates fail with `modifier synchronized not allowed here` (constructor), and `unexpected type, required: reference` with `found: int` and with the null type. The program prints:

```text
locked on the tally field: N    (any run: 2 ≤ N ≤ 20000)
locked on a final object: 20000
```

`recordWithFieldLock` locks whatever object `tally` holds and then replaces it, so the next thread locks the *new* object while the first may still be inside: the two threads do not exclude each other, and increments can be lost. `recordWithFinalLock` locks one object that never changes, so it always ends at 20,000.

**Full explanation.** The lab compiles the three candidates in memory and asserts the error codes and messages, then runs the class in a child JVM and asserts the second line and the range of the first; a repeated test checks both over 20 more runs [Lab: Q11OutputsTest.q11_15_compile](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java) [Lab: Q11OutputsTest.q11_15](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java).

*The compile errors.*
- `synchronized (hits)` with an `int`: the expression of a `synchronized` statement "must be a reference type, or a compile-time error occurs" [Doc: JLS 25 §14.19](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.19). A primitive has no monitor, and Java does not box it here; javac reports `unexpected type`, `required: reference`, `found: int` (`compiler.err.type.found.req`).
- `synchronized (null)`: the literal `null` has the null type, which is not a reference type either, so javac reports the same error with the null type as "found" (javac prints `<null>`; the in-memory compiler's message renders it `<nulltype>`). A *variable* that holds `null` compiles, and then throws `NullPointerException` when the block runs [Lab: ReentrancyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s06/ReentrancyTest.java).
- `synchronized Hits()`: "unlike methods, a constructor cannot be abstract, static, final, native, strictfp, or synchronized"; the JLS explains why there is no need: "it would lock the object under construction, which is normally not made available to other threads until all constructors for the object have completed their work" [Doc: JLS 25 §8.8.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.8.3). javac: `modifier synchronized not allowed here`.

*The field lock.* `synchronized (tally)` evaluates the field once, locks that object, and the compiled code keeps the reference in a local so that it exits the monitor it entered ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)). Inside, `tally = tally.plusOne()` stores a new `Tally`. A second thread that reaches the block now reads the field, gets the new object, finds its monitor free and enters, even though the first thread has not left. From then on, each thread may hold a different monitor while both do the read-modify-write on the same field, which is the lost update of [Q11.12](#q11-12). The bounds are the same as there, for the same reasons: no interleaving adds more than one per call, and each thread's last write builds on a value its own earlier write already made at least 1. As an observation, not a guarantee: five runs on 2026-12-20 (JDK 25.0.5.1, 4 CPUs) printed 16,839 to 19,160 for the first line.

*The final lock.* `lock` is assigned once in the constructor and, being `final`, can never refer to another object, so every call locks the same monitor; `guardedCount()` takes it too, so the final read is ordered after every increment [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Always 20,000.

The rule behind the bug: the lock must be an object that does not change while the state it guards does. Lock a `final` field, and if the guarded state is a replaceable value (an immutable `Tally`, a copied list), keep that value in a separate field guarded by the lock, or replace the field atomically with an `AtomicReference` ([12 § 5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)).

**Follow-ups an interviewer will ask.**
- *Would `private Integer hits` with `synchronized (hits) { hits++; }` work?* It compiles, and it has the same bug: `hits++` on an `Integer` unboxes, adds and boxes a *different* object into the field, so the lock changes on every call; and small boxed values are shared objects (`Integer.valueOf` "will always cache values in the range -128 to 127, inclusive" [Src: JDK 25, java.lang.Integer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Integer.java)), so unrelated code may lock the same one. [Q02.22](02-java-equality-immutability-records.md#q02-22) covers boxed-value locks.
- *Does the compiler warn about it?* For `Integer` and the other value-based classes, yes: javac 25 reports `warning: [identity] attempt to synchronize on an instance of a value-based class` on `synchronized (hits)`, with no extra flags (observed with JDK 25.0.5.1, 2026-12-22). For a non-`final` field of an ordinary class, such as `Tally`'s, no: the JLS requires only that the expression has a reference type [Doc: JLS 25 §14.19](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.19), so locking it is legal and javac has nothing to report. Treat any `synchronized (field)` on a non-`final` field as a bug in review.
- *Why are the threads started by a latch?* So that their loops overlap as much as the scheduler allows. It makes a collision likely, never certain, which is why the lab asserts only the range for the broken version ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)).
- *Where else does "the lock is the data" go wrong?* A `synchronized (list)` around `list = new ArrayList<>(list)` (copy-on-write by hand) has exactly this bug; `CopyOnWriteArrayList` does it correctly: every change makes "a fresh copy of the underlying array" while holding one `final` internal lock object [Src: JDK 25, java.util.concurrent.CopyOnWriteArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java) ([12 § 9](12-concurrency-locks-atomics-collections.md#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues)).

**Trap to avoid.** Thinking that "the block is `synchronized`, so the counter is protected". A lock protects only while every thread locks the *same* object; a lock field that the critical section reassigns hands each thread its own monitor.

</details>

<a id="q11-16"></a>
### Q11.16 · Bug hunt · Locking on the wrong object: a static field guarded by an instance lock, a string literal and a reassigned lock field

A reviewer finds these two classes in a billing service. Request threads create a new `TicketCounter` per request and call `issue()`; `InvoiceNumbers` is a singleton. Both are "thread-safe because they use `synchronized`". Find the bugs, say what goes wrong in production, and fix them.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_16.java
    public static final class TicketCounter {
        private static int issued;

        public synchronized int issue() {
            return ++issued;
        }

        public static synchronized int issuedSoFar() {
            return issued;
        }
    }

    public static final class InvoiceNumbers {
        private int next = 1;

        public int take() {
            synchronized ("LOCK") {
                return next++;
            }
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Both lock the wrong object. `TicketCounter.issue()` is an instance method, so it locks `this`, but `issued` is `static` and shared by every instance: two requests with two counters hold two different monitors and update one field at the same time, so tickets get duplicate numbers and the count ends low. `InvoiceNumbers` locks the string literal `"LOCK"`, and every `"LOCK"` literal in the JVM is the same interned object, so any other class that also locks `"LOCK"` (a library, another team's code) shares this lock: unrelated code blocks invoice numbering. Fix: guard static state with one static lock, and lock a private final object.

**Full explanation.** Each bug compiles, runs and passes single-threaded tests.

*Bug 1: a static field under an instance lock.* "For an instance method, the monitor associated with `this` … is used" [Doc: JLS 25 §8.4.3.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.4.3.6), and a lock excludes only threads that ask for the same monitor ([Q11.14](#q11-14)). The lab shows it without relying on timing: while the test holds the monitor of one `TicketCounter`, a call to `issue()` on a *second* instance completes, and a call on the same instance waits `BLOCKED` [Lab: Q11OutputsTest.q11_16_staticField](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). So two requests can run `++issued` together, which is [Q11.12](#q11-12)'s lost update: two tickets with the same number, and a total below the number of calls. Two threads with their own counters issuing 10,000 tickets each stay within the permitted range of at most 20,000, while the fixed class gives exactly 20,000 in every one of 20 repetitions [Lab: Q11OutputsTest.q11_16_counts](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). `issuedSoFar()` makes it subtler: it is `static synchronized`, so it locks `TicketCounter.class`, a third monitor that `issue()` never takes. The read is "synchronized" but not with the writers.

*Bug 2: a string literal as the lock.* "A string literal always refers to the same instance of class `String`", because literals are interned [Doc: JLS 25 §3.10.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-3.html#jls-3.10.5). In the lab, the test class holds `synchronized ("LOCK")` with its own literal, and a call to `InvoiceNumbers.take()` from another thread stays `BLOCKED` until the test releases it; the fixed class is not affected [Lab: Q11OutputsTest.q11_16_stringLiteral](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). In production that shows up as a stall nobody can explain from this class: a thread dump shows invoice threads `BLOCKED` on a `java.lang.String` monitor owned by a thread somewhere else entirely ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), or as a deadlock between two components that never call each other. Also, being a singleton, `InvoiceNumbers` locks a monitor that is global for no reason; the instance's own state needs only an instance lock.

*The third shape, a reassigned lock field,* is [Q11.15](#q11-15): `synchronized (field)` where the block replaces the field, so each thread can lock a different object.

The three bugs break the same rule from [§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy): every access to a piece of shared state must take the same lock, and nobody else should be able to take it. A static field needs a lock that is itself static; state that belongs to one object needs a lock only that object's code can reach.

**Code.** The fixes. The approach: give each piece of state exactly one lock with the same scope as the state, and make the lock unreachable from outside.

1. `FixedTicketCounter` guards the static `issued` with a `private static final` lock object, taken by both the writer and the reader (a `static synchronized issue()` would also work, but would expose the lock as `FixedTicketCounter.class`, which any code can lock).
2. `FixedInvoiceNumbers` guards its own `next` with a `private final` lock object.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_16.java
    public static final class FixedTicketCounter {
        private static final Object LOCK = new Object();
        private static int issued;

        public int issue() {
            synchronized (LOCK) {
                return ++issued;
            }
        }

        public static int issuedSoFar() {
            synchronized (LOCK) {
                return issued;
            }
        }
    }

    public static final class FixedInvoiceNumbers {
        private final Object lock = new Object();
        private int next = 1;

        public int take() {
            synchronized (lock) {
                return next++;
            }
        }
    }
```

For a plain counter, an `AtomicInteger` (static for the shared sequence) needs no lock at all ([12 § 5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)). Ticket or invoice numbers that must be unique across several service instances need a database sequence or a unique constraint, because no JVM lock spans instances ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)).

**Follow-ups an interviewer will ask.**
- *Would `synchronized (getClass())` in `issue()` fix bug 1?* Only until someone subclasses the class: each subclass has its own `Class` object, so base and subclass instances would lock different monitors. Name the lock explicitly ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)).
- *Is `new String("LOCK")` safe as a lock?* It is a distinct object, so it is not shared with other literals, but nothing stops a later change from "simplifying" it to the literal; a `new Object()` says what it is for.
- *What about locking on `this` in a public class?* Any caller can `synchronized (yourObject)` and hold your lock as long as it likes; a private lock object prevents it. Security-sensitive code should never lock an object that untrusted code can reach ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy), Best practices).
- *How would you find these in a large codebase?* Search for `synchronized ("` and `synchronized (getClass())`, static fields written from non-static `synchronized` methods, and non-`final` lock fields; in production, a thread dump that shows threads `BLOCKED` on a `java.lang.String` or `java.lang.Integer` monitor points straight at one ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).

**Trap to avoid.** Concluding "it says `synchronized`, so it is thread-safe". Always ask *which object* is locked, and whether every reader and writer of the state locks that same object.

</details>


<a id="q11-17"></a>
### Q11.17 · Concept · `wait`, `notify` and `notifyAll`: the guarded-block pattern, why `wait` sits in a loop, and `IllegalMonitorStateException`
<!-- ledger: core-java-240-05-01, core-java-240-05-03, core-java-240-05-04, core-java-pdf-02-24, core-java-240-05-02 -->

An interviewer asks: "How do two Java threads communicate without a `BlockingQueue`? Show me the pattern with `wait` and `notify`, tell me why `wait` has to sit in a loop, why these methods are on `Object` and not on `Thread`, and when `IllegalMonitorStateException` is thrown."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Threads communicate through shared state guarded by one object's monitor. The waiting thread takes the lock, tests a condition on that state in a `while` loop, and calls `lock.wait()` while the condition is false. `wait` releases the monitor and parks the thread in the object's *wait set* (the set of threads waiting on that object). The thread that changes the state does so under the same lock and calls `notifyAll()` (or `notify()`) on the same object. `wait` sits in a loop because a wake-up is only a hint: `notifyAll` wakes threads whose condition is still false, another thread can take what was produced before the woken thread gets the lock back, and the JLS allows spurious wake-ups. The methods are on `Object` because they act on an object's monitor and wait set, and any object can be the lock. `IllegalMonitorStateException` is thrown when the calling thread does not own the monitor of *that* object, even if it holds some other lock.

**Full explanation.** Each part of the pattern answers one way the code can go wrong ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups) has the mechanism step by step):

| Rule | What breaks without it | Basis |
|---|---|---|
| Hold the monitor of the object you call `wait`, `notify` or `notifyAll` on | the call throws `IllegalMonitorStateException`; HotSpot's message is `current thread is not owner` | [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1), [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java) |
| Wait for a condition on shared state, never for "a notification" | a notification sent when nobody waits is discarded, so a thread that starts waiting afterwards waits forever (a *lost wake-up*) | [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2) |
| Test the condition in a `while` loop around `wait` | the thread acts on a condition it checked before it slept: a consumer takes from an empty buffer ([Q11.18](#q11-18)) | [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1), [Lab: NotifyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/NotifyTest.java) |
| Change the state and notify under the same lock | the waiter can test the condition, be preempted, and miss the change and its notification | [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2) |
| Prefer `notifyAll` unless every waiter waits for the same condition and one notification lets at most one proceed | `notify` can wake a thread of the wrong kind, and every thread can end up waiting with nobody left to notify | [Src: HotSpot jdk-25-ga, objectMonitor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/objectMonitor.cpp) |

*What each method does.* `wait()` adds the current thread to the object's wait set and releases that monitor completely, every reentrant entry included; when the thread is removed from the wait set (by `notify`, `notifyAll`, an interrupt, a timeout or a spurious wake-up), it competes for the monitor again and returns only once it has it, with its entry count restored [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1). `notify()` removes one thread from the wait set, and "there is no guarantee about which thread in the wait set is selected"; `notifyAll()` removes all of them, and they re-acquire the monitor one at a time [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2). Neither releases the monitor: the woken thread stays `BLOCKED` until the notifier leaves its `synchronized` block. In the lab, with three waiters, `notify()` moved exactly one to `BLOCKED` and left two `WAITING`; `notifyAll()` moved all three [Lab: NotifyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/NotifyTest.java).

*Why the loop, concretely.* In the lab, three threads waited for a token; one token and one `notifyAll()` woke all three, exactly one took the token, and the other two found none and went back to `WAITING` [Lab: NotifyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/NotifyTest.java). That happens on every JVM, with no spurious wake-up involved. Spurious wake-ups are the third reason, permitted by the JLS: "Implementations are permitted, although not encouraged, to perform 'spurious wake-ups'", and it concludes that this "necessitates the Java coding practice of using `wait` only within loops that terminate only when some logical condition that the thread is waiting for holds" [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1).

*Why `Object`, not `Thread`.* "Every object, in addition to having an associated monitor, has an associated wait set" [Doc: JLS 25 §17.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2). A thread does not wait "on itself"; it waits for a condition guarded by some shared object, and the methods have to reach that object's monitor and wait set. `wait` always affects the calling thread, and `notify` an unnamed member of the wait set, so naming a `Thread` would add nothing.

*`IllegalMonitorStateException`, precisely.* The rule is per object: in the lab, `lock.wait()` inside `synchronized (other)` throws, and so do `wait`, `notify` and `notifyAll` with no lock at all [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java). The compiler cannot check it, because any expression can be the receiver, so it is a run-time exception. The three ways to own an object's monitor are a `synchronized` instance method of that object, a `synchronized` statement on it, and, for a `Class` object, a `static synchronized` method of that class [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java).

**Code.** The guarded block in its smallest form: a one-shot gate. The approach: one `boolean` guarded by a private lock; the waiters loop on it, and the opener sets it and wakes everybody, because every waiter is waiting for the same event and all of them may pass.

1. `await()` takes the lock and calls `wait()` for as long as the gate is closed; each return from `wait()` tests the flag again.
2. `open()` takes the same lock, sets the flag and calls `notifyAll()` on the same object.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/s07/Gate.java
    private final Object lock = new Object();
    private boolean open; // guarded by lock

    public void open() {
        synchronized (lock) {
            open = true;
            lock.notifyAll(); // wakes every waiter; each re-checks open after it gets the lock back
        }
    }

    public void await() throws InterruptedException {
        synchronized (lock) {
            while (!open) { // a loop, not an if: a wake-up is a hint to re-check, not a promise
                lock.wait();
            }
        }
    }
```

In the lab, three threads waiting at a closed gate are all `WAITING`, and one `open()` lets all three through [Lab: GateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/GateTest.java). In new code, `CountDownLatch`, `BlockingQueue` and `Condition` replace hand-written guarded blocks ([12](12-concurrency-locks-atomics-collections.md)).

**Follow-ups an interviewer will ask.**
- *Does `notify` wake the thread that waited longest, or the one with the highest priority?* Neither is promised: the JLS gives "no guarantee about which thread in the wait set is selected" [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2), and priority is not mentioned. HotSpot 25 happens to dequeue the first waiter [Src: HotSpot jdk-25-ga, objectMonitor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/objectMonitor.cpp), which is an implementation detail, not something to rely on.
- *Which of the three throw `InterruptedException`?* Only `wait`. `notify` and `notifyAll` never block, so there is nothing to interrupt; their Javadoc lists only `IllegalMonitorStateException` [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java). An interrupted `wait` re-acquires the monitor before it throws ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)).
- *Does `wait` release every lock the thread holds?* Only the monitor of the object it is called on; a thread waiting inside `synchronized (other) { synchronized (lock) { lock.wait(); } }` keeps `other`, and a notifier that needs `other` never arrives [Lab: WaitNotifyRulesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/WaitNotifyRulesTest.java).
- *How does `wait` differ from `sleep`?* `sleep` is a static `Thread` method that pauses the caller and keeps every monitor; `wait` needs the monitor, releases it, and ends on a notification as well as a timeout ([Q11.08](#q11-08)).
- *Does a wait or a notify create a happens-before edge?* Not by itself: the edges come from the unlock and lock actions around it. The notifier's unlock happens-before the waiter's re-lock of the same monitor, which is why state changed before `notifyAll` is visible after `wait` returns [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) ([Q11.20](#q11-20)).

**Trap to avoid.** Saying "`notify` wakes the waiting thread, which then runs". It wakes an arbitrary one of possibly many, that thread cannot run until the notifier releases the monitor, and when it does run, the condition may already be false again: hence the loop.

</details>

<a id="q11-18"></a>
### Q11.18 · Bug hunt · A hand-written bounded buffer uses `if` instead of `while` around `wait`: find the consumer that takes from an empty buffer

A team replaced a `BlockingQueue` with this hand-written buffer "to avoid the dependency on `java.util.concurrent`". It passes its unit tests, which use one producer and one consumer. In production, with four producer and four consumer threads, the service logs an occasional `NoSuchElementException` from `take()`, and once a capacity alarm fired on a buffer of capacity 100 that held 101 items. Find the bug, describe the exact interleaving that produces each symptom, and fix it.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_18.java
        public void put(T item) throws InterruptedException {
            Objects.requireNonNull(item, "item");
            synchronized (lock) {
                if (items.size() == capacity) { // BUG: checked once, before waiting
                    lock.wait();
                }
                items.addLast(item);
                lock.notifyAll();
            }
        }

        public T take() throws InterruptedException {
            synchronized (lock) {
                if (items.isEmpty()) { // BUG: checked once, before waiting
                    lock.wait();
                }
                T item = items.removeFirst(); // NoSuchElementException when another consumer got there first
                lock.notifyAll();
                return item;
            }
        }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Both guards use `if`, so a thread that returns from `wait()` does not test its condition again. When two consumers wait on an empty buffer and one `put` calls `notifyAll()`, both wake; the first to get the monitor takes the item, and the second, which tested `isEmpty()` before it slept, calls `removeFirst()` on an empty deque and gets `NoSuchElementException`. The producer side is symmetric: two producers waiting on a full buffer are both woken by one `take`, both add, and the buffer exceeds its capacity. The fix is `while` instead of `if`, in both methods.

**Full explanation.** The `if` assumes that being woken means the condition is now true. With `notifyAll` it means only "something changed; look again" ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)).

*The consumer interleaving, step by step.*
1. Consumers A and B call `take()` on an empty buffer. Each enters the monitor, finds `items.isEmpty()` true, and calls `wait()`, which releases the monitor. Both are `WAITING`.
2. A producer calls `put("order-1")`: it adds the item and calls `notifyAll()`, which moves both A and B out of the wait set [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2). Neither can run until the producer leaves its block.
3. The monitor goes to one of them, say A. Its `wait()` returns, it skips straight to `removeFirst()` (an `if` has no second test), takes `order-1`, and leaves.
4. B gets the monitor. Its `wait()` returns, and it also goes straight to `removeFirst()`, on an empty deque, which throws `NoSuchElementException` "if this deque is empty" [Src: JDK 25, java.util.Deque](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Deque.java).

The lab makes this deterministic, not lucky: the test waits until both consumers are `WAITING`, puts one item, and asserts that one consumer took `order-1` and the other threw `NoSuchElementException` [Lab: Q11OutputsTest.q11_18_ifConsumers](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). Which consumer fails is not fixed, because the order in which woken threads get the monitor is not specified, so the test checks the pair of outcomes in any order. A spurious wake-up does not change the result: a consumer woken early with the `if` fails at that moment, and the other one later receives the item.

*The producer interleaving* is the mirror image: capacity 1, one item inside, two producers `WAITING` because the buffer is full. One `take()` removes the item and calls `notifyAll()`; both producers wake, neither tests `size() == capacity` again, and both add. In the lab the buffer of capacity 1 ends up holding 2 items [Lab: Q11OutputsTest.q11_18_ifProducers](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). Nothing throws; the bounded buffer has stopped being bounded, which is the capacity alarm from the prompt, and under sustained load the backpressure it was built for is gone.

*Why the unit tests passed.* With one producer and one consumer, the only thread a `notifyAll` can wake is the one whose condition just became true, and no other thread can take the item first. The bug needs two waiters of the same kind, or a thread that arrives and takes the item between the notification and the woken thread's re-acquire of the monitor ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups) shows that third path). Four producers and four consumers in production supply exactly that: two consumers waiting on an empty buffer give the exception, two producers waiting on a full one give the 101st item.

*Why `notify` instead of `notifyAll` is not the fix.* With `notify`, only one consumer wakes per `put`, so the consumer case looks fixed, but the buffer now has producers and consumers waiting on one monitor for two different conditions: a `notify` from a `take` can wake another consumer instead of a waiting producer, and the threads can strand each other with nobody left to notify ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups), "When `notify` is enough"). And a spurious wake-up would still reach `removeFirst()` on an empty deque. The loop is needed whichever notification method is used.

The fix: change both `if` statements to `while`, which is exactly [§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)'s `GuardedBuffer`.

**Code.** The approach: after every return from `wait()`, test the condition again, and wait again if it is still false. Nothing else changes.

1. `put` loops while the deque holds `capacity` items.
2. `take` loops while the deque is empty.
3. Both keep `notifyAll`, because producers and consumers share one wait set.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/s07/GuardedBuffer.java
    public void put(T item) throws InterruptedException {
        Objects.requireNonNull(item, "item");
        synchronized (lock) {
            while (items.size() == capacity) { // full: wait for a take
                lock.wait();
            }
            items.addLast(item);
            lock.notifyAll(); // the buffer is no longer empty
        }
    }

    public T take() throws InterruptedException {
        synchronized (lock) {
            while (items.isEmpty()) { // empty: wait for a put
                lock.wait();
            }
            T item = items.removeFirst();
            lock.notifyAll(); // the buffer is no longer full
            return item;
        }
    }
```

With the same two waiting consumers and one `put`, one takes `order-1`, and the other finds the buffer empty, goes back to `WAITING`, and leaves only when the test interrupts it [Lab: Q11OutputsTest.q11_18_whileConsumers](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). Under load, with three producers and three consumers moving 6,000 items through a buffer of capacity 4, nothing is lost or duplicated in 20 of 20 repetitions [Lab: GuardedBufferTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s07/GuardedBufferTest.java). The better fix for this team is to go back to `ArrayBlockingQueue`, which keeps separate `notEmpty` and `notFull` conditions [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java) and has shipped with the JDK since Java 5 (`@since 1.5`) ([12 § 10](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)).

**Follow-ups an interviewer will ask.**
- *Would a test with two consumers have caught it?* Only if it puts both consumers into `wait()` before the `put`; a test that starts threads and sleeps usually does not. The lab's test polls the thread state until both are `WAITING` (`ThreadStates`), which turns a race into a fixed sequence. Writing that test is [Exercise 11.2](#ex11-2)'s job.
- *Can a `while` loop ever spin and burn CPU?* No: each pass that finds the condition false calls `wait()` again, which parks the thread. It costs one extra monitor acquisition per wake-up, not a busy loop.
- *What if `take` used `pollFirst()` instead of `removeFirst()`?* Then the second consumer would return `null` instead of throwing (`pollFirst` returns "`null` if this deque is empty" [Src: JDK 25, java.util.Deque](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Deque.java)), and the bug would travel further before anyone noticed: a `null` order in a worker that never expected one. A silent wrong value is worse than an exception.
- *How do you recognize this hang or crash in production?* The consumer case shows up as `NoSuchElementException` (or `null`) from code that "cannot" see an empty buffer; the overfill case only as a size metric above capacity. A thread dump of a stranded `notify` variant shows every thread `WAITING (on object monitor)` on the same object and none `RUNNABLE` ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).

**Trap to avoid.** Arguing "spurious wake-ups are so rare that `if` is fine". The failure in this question involves no spurious wake-up at all: it comes from `notifyAll` waking two threads for one item, which happens every time two consumers wait.

</details>

<a id="q11-19"></a>
### Q11.19 · Concept · Why the Java Memory Model exists: caches, store buffers and compiler reordering, and what a data race allows
<!-- ledger: data-storage-md-01-02 -->

An interviewer asks: "One thread writes `x = 1` and then `flag = true`. Another thread sees `flag == true` and then reads `x` as `0`. How is that possible in a language where statements run in order? Why does Java need a memory model at all, and if my program has a data race, how bad can it get?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Statements run in order only as far as their own thread can tell. The JIT compiler, the processor and the memory hierarchy (store buffers, caches) all reorder and delay memory accesses to go faster, and each is allowed to as long as a single thread cannot notice. Another thread *can* notice: it may see `flag` before `x`, or never see `flag` change. The Java Memory Model (JMM, JLS chapter 17) is the contract that keeps those optimizations legal while giving programmers one portable rule: if every conflicting access is ordered by happens-before, the program behaves as if threads took turns. A program with a data race loses that promise: its reads may see stale values and writes out of order, but it still never sees a value out of thin air, never breaks type safety, and never tears an `int` or a reference (only non-`volatile` `long` and `double` may tear).

**Full explanation.** *Three sources of reordering, one word for all of them.* The JLS's opening example has thread 1 run `r2 = A; B = 1;` and thread 2 run `r1 = B; A = 2;`, starting from zero, and shows that `r2 == 2, r1 == 1` is allowed: "compilers are allowed to reorder the instructions in either thread, when this does not affect the execution of that thread in isolation". It then names the culprits: "A Just-In-Time compiler in a Java Virtual Machine implementation may rearrange code, or the processor. In addition, the memory hierarchy of the architecture on which a Java Virtual Machine implementation is run may make it appear as if code is being reordered" [Doc: JLS 25 §17.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4). The `x`/`flag` question is that example in disguise ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before) walks through it):
- *the JIT compiler* may swap two independent stores, or read a plain field once and keep it in a register for a whole loop ([Q11.21](#q11-21));
- *the processor* may execute independent instructions out of order;
- *the store buffer* holds a thread's writes before they reach the cache; even x86, whose model HotSpot describes as reordering only "storeload due to the queue asynchronously serializing stores" [Src: HotSpot jdk-25-ga, orderAccess.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/orderAccess.hpp), lets a later load overtake an earlier store, and weaker processors such as AArch64 reorder more.

*Why a specification and not "flush the cache".* Without a contract, Java would have two bad choices: forbid these optimizations everywhere (every store followed by a barrier like the one HotSpot emits after a `volatile` store, [§9](#9-volatile-visibility-and-ordering-without-atomicity)), or let each JVM and processor decide what threads see, so that code correct on an x86 laptop breaks on an ARM server. The JMM avoids both by describing *results*, not hardware: "An implementation is free to produce any code it likes, as long as all resulting executions of a program produce a result that can be predicted by the memory model" [Doc: JLS 25 §17.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4). It never mentions caches; it defines which write a read may see, through happens-before ([Q11.20](#q11-20)).

*The deal for correct programs.* A data race is "two conflicting accesses … that are not ordered by a happens-before relationship"; and "if a program is correctly synchronized, then all executions of the program will appear to be sequentially consistent", which the JLS calls "an extremely strong guarantee for programmers" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). This is the *data-race-free* guarantee: remove every data race and you may reason as if the threads' actions were interleaved one at a time, without thinking about reordering at all.

*What a data race allows, and what it does not.*

| A racy read may … | A racy read may never … |
|---|---|
| see the default value or any older write instead of the latest one [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) | see a value no write produced: no "out-of-thin-air" values [Doc: JLS 25 §17.4.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.8) |
| see another thread's writes in a different order than that thread made them: such writes "may, for example, appear to occur out of order to those reads" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) | return a wrong array length, pass a cast it should fail, or call the wrong method: "a data race cannot cause incorrect behavior such as returning the wrong length for an array" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) |
| keep seeing the old value forever, as in a loop that "would never terminate" [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3) | see a byte array element clobbered by a write to its neighbour (no word tearing) [Doc: JLS 25 §17.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.6) |
| combine the halves of two writes to a non-`volatile` `long` or `double` [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7) ([Q11.23](#q11-23)) | tear an `int`, a `boolean` or a reference: those are written whole [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7) |

So a race corrupts your data, never the JVM. In the lab, a racy hand-off returned only results from the left column's permitted set (empty, the default `0`, or the value), and the locked version only the value [Lab: HandoffTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s08/HandoffTest.java); no test asserts that a reordering happens, because the JMM allows it without requiring it.

**Follow-ups an interviewer will ask.**
- *Caches on x86 are coherent. Can I ignore all this on Intel and AMD servers?* No. The JIT compiler reorders and caches values in registers on every processor, and the x86 store buffer reorders a store with a later load [Src: HotSpot jdk-25-ga, orderAccess.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/orderAccess.hpp). A racy program that "works" on x86 is relying on luck that a move to ARM instances can take away ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before), Failure modes).
- *How would you test for a data race?* You cannot prove its absence by running the code: an execution that saw the right values says nothing about the executions the JMM also allows. You prove the edges by reading the code ([Q11.20](#q11-20)); library authors who write lock-free code use a stress harness such as OpenJDK's jcstress [Doc: OpenJDK jcstress](https://openjdk.org/projects/code-tools/jcstress/).
- *When did Java get this model?* The current chapter 17 comes from JSR 133, delivered with Java 5; the original model was found "hard to understand" and let immutable objects such as `String` appear to change [Doc: JSR 133](https://jcp.org/en/jsr/detail?id=133) ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before), Version notes).
- *Is a program without data races correct?* Not necessarily: "Sequential consistency and/or freedom from data races still allows errors arising from groups of operations that need to be perceived atomically and are not" [Doc: JLS 25 §17.4.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.3); a check-then-act on a `ConcurrentHashMap` has no data race and still oversells ([Q11.13](#q11-13)).

**Trap to avoid.** Explaining the JMM as "each thread has its own copy of variables in the CPU cache, and `volatile` flushes it to main memory". Caches are only one source of reordering, the compiler is the one that makes loops hang, and the JMM never talks about caches or flushing. Explain it as which writes a read is allowed to see.

</details>

<a id="q11-20"></a>
### Q11.20 · Concept · Happens-before: the rules, transitivity, and how to prove that a read sees a write
<!-- ledger: honeywell-optum-md-01-24, data-storage-md-01-04 -->

An interviewer shows you this cache. One warm-up thread calls `warm` once at start-up; request threads call `price` and `size` from the first request on. There is no `volatile`, no `synchronized` and no concurrent map. "Is it thread-safe? Prove it, using happens-before. Then tell me which happens-before rules you know."

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_20.java
    public static final class WarmCache {

        private final CountDownLatch warmed = new CountDownLatch(1);
        // Written only before countDown(), read only after await().
        private final Map<String, Integer> prices = new HashMap<>();

        public void warm(Map<String, Integer> source) {
            prices.putAll(source);
            warmed.countDown(); // the release: every write above happens-before a reader's return from await()
        }

        public Integer price(String sku) throws InterruptedException {
            warmed.await(); // the acquire
            return prices.get(sku);
        }

        public int size() throws InterruptedException {
            warmed.await();
            return prices.size();
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Yes, as long as `warm` runs once and nothing writes the map afterwards. Happens-before is the JMM's ordering between actions: if a write happens-before a read of the same variable, and no other write comes between them in that order, the read must see the write. Here the chain is: the `putAll` writes come before `countDown()` in the warm-up thread's program order; the `CountDownLatch` Javadoc says actions before `countDown()` happen-before actions after a successful return from `await()` in another thread; and in the request thread, `get` comes after `await()` in program order. By transitivity, every write of the warm-up happens-before every read after the latch. The rules: program order, monitor unlock → later lock, `volatile` write → later read, `Thread.start` → the started thread, a thread's actions → `join`, interrupt → its detection, default values → everything, plus the `java.util.concurrent` edges; all combined by transitivity.

**Full explanation.** *The rules.* The JLS builds happens-before from program order inside each thread, from *synchronizes-with* edges between threads, and from transitivity: "If hb(x, y) and hb(y, z), then hb(x, z)" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). The edges between threads come only from synchronization actions [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4), and the library adds its own [Doc: java.util.concurrent package summary, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility):

| Release (in the writer) | Acquire (in the reader) | Where it comes from |
|---|---|---|
| unlock of monitor *m* (end of a `synchronized` block or method, or `wait`) | every later lock of the *same* *m* | JLS §17.4.4, §17.4.5 |
| write of a `volatile` field | every later read of the *same* field | JLS §17.4.4, §17.4.5 |
| `t.start()` | the first action of `t` | JLS §17.4.5 |
| the last action of `t` | return from `t.join()`, or `t.isAlive()` returning `false` | JLS §17.4.4, §17.4.5 |
| `t.interrupt()` | any point that sees `t` is interrupted | JLS §17.4.4 |
| default write of every field | every other action | JLS §17.4.4, §17.4.5 |
| `put` into a concurrent collection, `submit` to an executor, `countDown`, `release`, `unlock` | the matching `take`/`get`, the task's start, `await`, `acquire`, `lock` | `java.util.concurrent` package summary |

The JLS adds one historical edge, from the end of a constructor to the start of that object's finalizer [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5), which matters only to finalization.

*The proof method, applied to `WarmCache`.* [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before) gives three steps:
1. *Name the write and the read.* The writes are the `HashMap` stores inside `putAll` (table, entries, `size`), in the warm-up thread. The reads are `get` and `size()` in a request thread.
2. *Find the chain.* Write → `countDown()`: program order in the warm-up thread. `countDown()` → return from `await()`: "Until the count reaches zero, actions in a thread prior to calling `countDown()` happen-before actions following a successful return from a corresponding `await()` in another thread" [Src: JDK 25, java.util.concurrent.CountDownLatch](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CountDownLatch.java). Return from `await()` → `get`: program order in the request thread. Transitivity closes the chain.
3. *Check for other writes.* The only other writes to those fields are the `HashMap` constructor's. They happen in the thread that creates `WarmCache`, and the edge that hands the cache to the warm-up thread (here `Thread.start`) orders them before `putAll`, so none can come between the warm-up's writes and the reads. Nothing writes after `countDown()`. So there is no data race, and every read sees the warmed map.

In the lab, four request threads parked in `await()` before the warm-up started; after `warm` with 1,000 entries, all four saw `1000 entries, sku-999 = 999`, in 20 of 20 repetitions [Lab: Q11OutputsTest.q11_20_latchEdge](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). The repetitions show the invariant holding on one machine; the proof is what guarantees it. The same method proves §8's locked hand-off and its `start`, `join` and `Future.get` examples [Lab: HandoffTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s08/HandoffTest.java) [Lab: EdgesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s08/EdgesTest.java).

*Where the proof breaks*, which is what the interviewer is really testing:
- *A second `warm` call* (a "reload") writes the map after the count already reached zero. Those writes have no edge to readers that already passed `await()`, and they race with every `get`; a `HashMap` changed while others read it can be seen half-updated. A reload needs a new immutable map published through a `volatile` field ([§9](#9-volatile-visibility-and-ordering-without-atomicity)).
- *A reader that skips `await()`* (a "fast path" for when the cache is "surely warm by now") has no edge at all; wall-clock time is not an edge.
- *Two different latches, or two different locks.* An edge exists only between a release and an acquire of the *same* object.

**Follow-ups an interviewer will ask.**
- *Does happens-before mean "earlier in time"?* No. "The presence of a happens-before relationship between two actions does not necessarily imply that they have to take place in that order in an implementation"; it constrains what can be observed [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). And a write that ran a second before a read, with no edge, guarantees nothing.
- *Does `Thread.sleep` create an edge?* No: "neither `Thread.sleep` nor `Thread.yield` have any synchronization semantics" [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3). Sleeping until the cache is "probably warm" is a race.
- *What is "synchronizes-with" compared with happens-before?* Synchronizes-with is the edge between two threads (a release and its acquire); happens-before is the whole partial order built from those edges, program order and transitivity. "The source of a synchronizes-with edge is called a *release*, and the destination is called an *acquire*" [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4).
- *Is the `final` field rule a happens-before edge?* No, it is a separate guarantee for the fields of a properly constructed object, which holds even without an edge ([Q11.24](#q11-24), JLS §17.5).

**Trap to avoid.** Answering "it is safe because the warm-up finishes before the first request arrives". That is timing, which the JMM ignores. The cache is safe only because of the latch's documented edge; replace the latch with a plain `boolean warmed` and the same timing proves nothing.

</details>

<a id="q11-21"></a>
### Q11.21 · Output · A worker spins on a plain `boolean` stop flag that `main` sets: does it stop, and what changes with `volatile`?

This program runs in a fresh JVM. The argument picks which flag the worker spins on. `main` gives the loop a one-second head start, sets the flag, and waits at most three seconds for the worker to end. What does `java Q11_21 plain` print, and what does `java Q11_21 volatile` print?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_21.java
    static boolean plainStop;
    static volatile boolean volatileStop;

    public static void main(String[] args) throws InterruptedException {
        boolean useVolatile = args.length > 0 && args[0].equals("volatile");
        Thread worker = Thread.ofPlatform()
                .name("worker")
                .daemon(true)
                .start(useVolatile ? Q11_21::spinOnVolatile : Q11_21::spinOnPlain);

        Thread.sleep(1_000); // head start: the loop runs hot long enough to be compiled
        if (useVolatile) {
            volatileStop = true;
        } else {
            plainStop = true;
        }
        boolean stopped = worker.join(Duration.ofSeconds(3));

        String flag = useVolatile ? "volatile" : "plain";
        System.out.println(flag + " flag: " + (stopped ? "worker stopped" : "worker still running"));
    }

    static void spinOnPlain() {
        while (!plainStop) {
            // spin: nothing in the body creates a happens-before edge
        }
    }

    static void spinOnVolatile() {
        while (!volatileStop) {
            // spin: each iteration is a fresh volatile read
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** With `volatile`, exactly one line:

```text
volatile flag: worker stopped
```

With the plain flag, one line from a permitted set, and the JVM exits either way:

```text
plain flag: worker stopped          (permitted)
plain flag: worker still running    (permitted)
```

The plain write by `main` and the worker's reads are a data race, so the JLS lets the compiler read `plainStop` once and spin on the cached value forever. A `volatile` write happens-before every later read of the field, and a volatile read cannot be cached across iterations, so the worker sees the flag. Because the worker is a daemon, a loop that never ends cannot keep the JVM alive after `main` prints.

**Full explanation.** The lab runs both modes in child JVMs: the `volatile` run must print exactly `volatile flag: worker stopped`, and the plain run must exit with status 0 and print one of the two permitted lines [Lab: Q11OutputsTest.q11_21_volatile](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java) [Lab: Q11OutputsTest.q11_21_plain](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). No test asserts that the plain worker keeps running: the JMM allows it, it does not require it.

- *Why the plain loop may never stop.* `main`'s write `plainStop = true` and the worker's reads of `plainStop` are conflicting accesses with no happens-before between them, a data race ([Q11.19](#q11-19)). Each read may see either the default `false` or the write. The JLS describes this loop almost word for word, with a `sleep` inside: "The compiler is free to read the field `this.done` just once, and reuse the cached value in each execution of the loop. This would mean that the loop would never terminate, even if another thread changed the value of `this.done`" [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3). The one-second head start makes that likely in HotSpot, because by then the loop has been compiled; it changes the odds, not the rules.
- *What a real run shows.* As an observation, not a guarantee: three runs of the class on 2026-12-20 (JDK 25.0.5.1, a 4-CPU Linux container) printed `plain flag: worker still running` in 3 of 3, and the `volatile` mode printed `volatile flag: worker stopped` in 3 of 3. [§9](#9-volatile-visibility-and-ordering-without-atomicity) reports the same with a different program, and that the plain worker stopped in 3 of 3 runs with the JIT compiler disabled (`-Xint`): the stale read lives in the compiled code.
- *Why `volatile` fixes it.* "A write to a volatile field … happens-before every subsequent read of that field" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5), and every volatile read must see the last write before it in the synchronization order, the single order of synchronization actions that all threads agree on [Doc: JLS 25 §17.4.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.7). So each iteration is a real read, and the first one after `main`'s write returns `true`. The three-second bound in the program is the lab's allowance for scheduling, not a number from the JMM.
- *Why the program always ends.* "The shutdown sequence begins when all started non-daemon threads have terminated" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java), and the worker is a daemon ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). Make it a user thread and the plain run can hang the JVM forever, which is [§9](#9-volatile-visibility-and-ordering-without-atomicity)'s production scenario: a rolling deploy whose old pods never shut down.

**Follow-ups an interviewer will ask.**
- *What if the loop body calls `Thread.sleep(10)` or `Thread.onSpinWait()`?* Neither creates an edge: `sleep` and `yield` "have no synchronization semantics", and "the compiler does not have to … reload values cached in registers after a call to `Thread.sleep` or `Thread.yield`" [Doc: JLS 25 §17.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.3). `onSpinWait` only tells the runtime "that it is busy-waiting", and the example in its own Javadoc spins on a `volatile` field [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). The plain loop is still allowed to run forever.
- *And if the loop body logs something?* A call to a logger or `println` changes what the compiler can keep in a register and usually takes a lock inside the library, which can make the symptom disappear. `main` never takes that lock before its write, so there is still no edge from the write to the read, and the code is still wrong; it now works by accident ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before), "it works in the debugger").
- *Is `volatile` the best way to stop a thread?* For a pure spin loop it is enough. For a worker that also blocks in `sleep`, `wait` or a queue, use interruption: an interrupt synchronizes-with the point where the thread detects it [Doc: JLS 25 §17.4.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.4), and it also wakes the blocked call ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)), while a `volatile` flag is only read when the loop comes round. An `AtomicBoolean` works as well as `volatile` here; its `get` returns the value "with memory effects as specified by `VarHandle#getVolatile`" [Src: JDK 25, java.util.concurrent.atomic.AtomicBoolean](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicBoolean.java) ([12 § 5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)).
- *Would `synchronized` getter and setter methods for the flag work?* Yes: the setter's unlock happens-before the getter's later lock of the same monitor. It is correct and costs a lock acquisition per iteration; `volatile` gives the same visibility for a single flag without one.

**Trap to avoid.** Answering "the plain version never stops" as a certainty. The correct answer is the permitted set: it may stop or may spin forever, and on HotSpot after warm-up it usually spins. Claiming either outcome as guaranteed is wrong; only the `volatile` version has one answer.

</details>

<a id="q11-22"></a>
### Q11.22 · Difference · `volatile` vs `synchronized` vs atomics: visibility, ordering and atomicity, and why `volatile count++` still loses updates
<!-- ledger: honeywell-optum-md-01-24, data-storage-md-01-05 -->

An interviewer asks: "What is the difference between `volatile`, `synchronized` and `AtomicInteger`? A colleague made a request counter `volatile` and the numbers are still too low: why? When would you pick each one?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** All three give visibility and ordering through a happens-before edge; they differ in atomicity and in what they can protect. `volatile` makes each single read and write of one field visible and ordered, but gives no atomicity to a read-modify-write such as `count++` and never makes a thread wait. `synchronized` gives mutual exclusion plus visibility for any block of code and any number of fields, at the price of blocking. An atomic class such as `AtomicInteger` makes one read-modify-write on one variable atomic (`incrementAndGet`, `compareAndSet`) with volatile visibility, without a lock. The `volatile` counter loses updates because `count++` is still a read, an add and a write: two threads can read the same value and both write value + 1.

**Full explanation.** Interviewers expect the comparison as three separate questions (visibility, ordering, atomicity), because each tool answers them differently ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before), "Three questions, not one"):

| Property | `volatile` field | `synchronized` (one monitor) | `AtomicInteger` and friends |
|---|---|---|---|
| Visibility and ordering | a write happens-before every later read of that field [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) | an unlock happens-before every later lock of that monitor [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) | `get` and `set` have the memory effects of a volatile read and write [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java) |
| One read or one write is atomic | yes, `long` and `double` included [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7) | yes, for code inside the lock | yes |
| A read-modify-write is atomic (`count++`, check-then-act) | no ([§9](#9-volatile-visibility-and-ordering-without-atomicity)) | yes, for every thread that takes the same monitor ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)) | yes, for one variable: `incrementAndGet`, `compareAndSet`, `updateAndGet` |
| An invariant across several fields | no | yes: everything inside the block | no: each atomic is independent |
| Makes another thread wait | never | yes, `BLOCKED` while another thread holds the monitor | never (a failed `compareAndSet` returns `false`) |
| Can wait for a condition | no | yes, with `wait`/`notifyAll` ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)) | no |

*Why `volatile count++` loses updates.* `volatile` changes the field's flags in the class file and nothing else: in the lab, `javap -v` shows `flags: (0x0042) ACC_PRIVATE, ACC_VOLATILE` on the field and the same `getfield`, `iconst_1`, `iadd`, `putfield` increment as on a plain field [Lab: VolatileCounterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s09/VolatileCounterTest.java). The read and the write are two separate synchronization actions, and another thread's write can fall between them in the synchronization order. Both reads were "fresh" and both writes were visible to everyone; one increment is still lost. The JLS says this in general: freedom from data races "still allows errors arising from groups of operations that need to be perceived atomically and are not" [Doc: JLS 25 §17.4.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.3). So the lab asserts only the permitted range for the `volatile` counter (at most 20,000 for 20,000 increments), and the exact 20,000 only for the fixes: in [Q11.12](#q11-12), the `synchronized` and `AtomicInteger` counters reached 20,000 in every run [Lab: Q11OutputsTest.q11_12](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java).

*How the atomic does it without a lock.* `AtomicInteger.incrementAndGet` "atomically increments the current value, with memory effects as specified by `VarHandle#getAndAdd`", and `compareAndSet` "atomically sets the value to `newValue` if the current value `== expectedValue`, with memory effects as specified by `VarHandle#compareAndSet`" [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java): the read, the add and the write become one indivisible operation on the variable. How that maps to hardware instructions, retry loops and `LongAdder` is [12 § 5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)'s subject.

*Choosing.*
- **`volatile`** for a value with one writer at a time, or whose new value does not depend on the old one: a stop flag ([Q11.21](#q11-21)), a reference to an immutable snapshot replaced whole, a "last heartbeat" timestamp.
- **An atomic class** for a single counter, sequence or "set once" (`compareAndSet(null, value)`), and `LongAdder` for a statistics counter that many threads update, which its Javadoc calls "usually preferable to `AtomicLong` when multiple threads update a common sum that is used for purposes such as collecting statistics" [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java).
- **`synchronized`** (or a `Lock`, [12 § 1](12-concurrency-locks-atomics-collections.md#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)) when an invariant spans several fields, when a compound action touches more than one variable, or when threads must wait for a condition.

**Follow-ups an interviewer will ask.**
- *Two `AtomicInteger` fields `min` and `max` with the rule `min <= max`: is a setter that updates each atomically thread-safe?* No. Each update is atomic, but the pair is not: a thread can set `min` above the current `max` while another thread lowers `max`, and both checks pass. An invariant over two variables needs one lock around both, or one atomic reference to an immutable object holding both.
- *Can you combine `volatile` and `synchronized`?* Yes, and it is a known pattern: writes under a lock (so read-modify-writes are atomic), reads of a `volatile` field without the lock (so readers never block). Double-checked locking is the best-known case ([Q11.25](#q11-25)); it is correct only because every write goes through the lock.
- *Is `synchronized` always slower than an atomic?* No number answers that in general: it depends on contention, on how long the lock is held and on the JVM. Measure under realistic load ([10](10-jvm-performance-and-troubleshooting.md)); the choice is first about correctness (what must be atomic together), then about cost.
- *Does `volatile` on an array make its elements volatile?* No, only the reference; `AtomicIntegerArray` and its siblings are "notable in providing volatile access semantics for their array elements" [Doc: java.util.concurrent.atomic package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/package-summary.html).

**Trap to avoid.** Saying "`volatile` makes a field thread-safe" or "`volatile` is a lightweight `synchronized`". It is neither: it gives visibility and ordering for single reads and writes, and no atomicity for anything that reads and then writes.

</details>

<a id="q11-23"></a>
### Q11.23 · Concept · Can a `long` be torn? Non-atomic 64-bit writes, word tearing, and what `volatile` adds

An interviewer asks: "Reads and writes of `int` are atomic in Java. Are reads and writes of `long` and `double`? What is a torn value, what is word tearing, and what does `volatile` change for a 64-bit field?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Not necessarily. The JLS lets a JVM split a write to a non-`volatile` `long` or `double` into two 32-bit writes, so a thread that reads it in a data race can see the high half of one write and the low half of another: a *torn* value that no thread ever wrote. Declaring the field `volatile` makes its reads and writes atomic (and visible and ordered); so does guarding it with a lock or using `AtomicLong`. References, `int` and smaller types are never torn. *Word tearing* is a different, forbidden effect: a write to one field or array element disturbing its neighbour, which no JVM may do.

**Full explanation.** *The rule.* "For the purposes of the Java programming language memory model, a single write to a non-volatile `long` or `double` value is treated as two separate writes: one to each 32-bit half. This can result in a situation where a thread sees the first 32 bits of a 64-bit value from one write, and the second 32 bits from another write." Then: "Writes and reads of volatile `long` and `double` values are always atomic. Writes to and reads of references are always atomic, regardless of whether they are implemented as 32-bit or 64-bit values" [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7).

*What a torn value looks like.* Suppose one thread keeps writing `0L` and another `-1L` (all 64 bits set) to a shared plain `long`. A racy reader may combine halves into `0x00000000_FFFFFFFF` (4,294,967,295) or `0xFFFFFFFF_00000000` (−4,294,967,296), values neither writer produced. For a balance, a timestamp or a sequence number, that is garbage that passes every type check.

*Why the JLS allows it.* "Some implementations may find it convenient to divide a single write action on a 64-bit `long` or `double` value into two write actions on adjacent 32-bit values. For efficiency's sake, this behavior is implementation-specific; an implementation of the Java Virtual Machine is free to perform writes to `long` and `double` values atomically or in two parts" [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7). The rule dates from 32-bit processors, where a 64-bit store could take two instructions. Whether tearing can happen on a given JVM and processor is therefore a property of that platform, not of Java: HotSpot even has an experimental flag, `-XX:+AlwaysAtomicAccesses` [Experimental in Java 25: -XX:+UnlockExperimentalVMOptions], described as "Accesses to all variables should always be atomic" and off by default [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). As an observation, not a guarantee: a throwaway probe of exactly the `0L`/`-1L` example on 2026-12-20 (JDK 25.0.5.1 on a 64-bit x86 Linux container, 4 CPUs) checked between 57 and 82 million racy reads per run and found no torn value in 3 of 3 runs. That says something about one platform; code written to the JLS cannot rely on it, and no lab test asserts tearing or its absence.

*What `volatile` adds, and what it does not.* For a 64-bit field it adds the atomicity above, plus everything `volatile` gives any field: each read sees the latest write in the synchronization order, and the write publishes the writer's earlier writes ([§9](#9-volatile-visibility-and-ordering-without-atomicity)). It does not make `balance += amount` atomic: that is still a read and a write ([Q11.22](#q11-22)). A lock, or `AtomicLong` (`addAndGet`, `compareAndSet`), gives both. The JLS's own advice: "Programmers are encouraged to declare shared 64-bit values as volatile or synchronize their programs correctly to avoid possible complications" [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7).

*Word tearing is the opposite guarantee.* "Every field and array element is considered distinct; updates to one field or element must not interact with reads or updates of any other field or element. In particular, two threads that update adjacent elements of a byte array separately must not interfere or interact and do not need synchronization to ensure sequential consistency." A processor that cannot store a single byte may not emulate it by reading a whole word, changing one byte and writing the word back: "This problem is sometimes known as word tearing" [Doc: JLS 25 §17.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.6). So two threads may each own half of a `byte[]` and write their halves without a lock, as long as each reads its results through an edge such as `join` ([Q11.20](#q11-20)). Neighbouring elements can still slow each other down by sharing a cache line (*false sharing*), which is a performance effect, not a correctness one ([12 § 7](12-concurrency-locks-atomics-collections.md#7-contention-longadder-striping-and-false-sharing-contended)).

**Follow-ups an interviewer will ask.**
- *Is a `long` array element protected by `volatile`?* No. `volatile long[] a` makes the reference volatile; `a[i] = x` is a plain 64-bit write and may tear. `AtomicLongArray` gives volatile semantics per element [Doc: java.util.concurrent.atomic package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/package-summary.html).
- *Is a 64-bit reference on a 64-bit JVM ever torn?* No, whatever its size: "Writes to and reads of references are always atomic" [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7).
- *If my `long` is only written by one thread, do I still need `volatile`?* Yes, if other threads read it: without an edge they may see a torn value (on a JVM that splits writes) and, on every JVM, a stale one. One writer removes lost updates, not visibility problems.
- *Does a torn read break type safety?* No: the result is still a `long`, just a wrong one. A data race "cannot cause incorrect behavior such as returning the wrong length for an array" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) ([Q11.19](#q11-19)).

**Trap to avoid.** Answering "64-bit JVMs write `long` atomically, so this is history". The JLS still permits the split, and a program that needs the guarantee must ask for it with `volatile`, a lock or an atomic; and even where a platform never tears, the unsynchronized read can still be stale.

</details>

<a id="q11-24"></a>
### Q11.24 · Concept · Safe publication: the idioms that make an object's state visible, and what an unsafely published object can show
<!-- ledger: data-storage-md-01-15 -->

An interviewer asks: "A reload job builds a configuration object and stores it in a field that request threads read. What does 'safe publication' mean, which ways of publishing are safe, and what can a request thread see if the publication is not safe? Does it matter whether the object is immutable?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Publishing an object means making a reference to it reachable by another thread. It is *safe* when a happens-before edge orders the writes that built the object before every read of it by the other thread, or when the object's state is held in `final` fields of a properly constructed object. The safe idioms: initialize it in a `static` initializer; store it in a `volatile` field or an `AtomicReference`; store it in a field guarded by a lock that readers also take; hand it over through a concurrent collection, a `BlockingQueue`, an executor or a `Future`; build it before `Thread.start`; or make its state `final` fields set in a constructor that does not leak `this`. Published unsafely, a reader may see the reference but not the contents: non-`final` fields at their defaults (`0`, `null`, `false`) or a mix of old and new values, which surfaces as a `NullPointerException` or a zero on a field the code "always" sets. Immutability matters: an object whose fields are all `final` is seen correctly however its reference travels.

**Full explanation.** *Why publication is its own problem.* Storing a reference in a shared field is one write; building the object was many writes. A reader that sees the reference through a data race has no edge to the building writes, so each of its reads of the object's fields may see the field's default or the constructor's value independently ([Q11.19](#q11-19)). The object looks half-built to that thread even though the building thread finished long ago.

*The idioms, each with the edge or rule behind it* ([§10](#10-safe-publication-final-fields-and-double-checked-locking) has the table with every source):
1. *Static initializer* (`static final Config CONFIG = load();`): class initialization goes through a per-class lock, and a JVM that skips the lock later must keep "all happens-before orderings that would exist if the lock were acquired" [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2).
2. *`volatile` field or `AtomicReference`*: the write happens-before every later read [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) ([§9](#9-volatile-visibility-and-ordering-without-atomicity)).
3. *A lock taken by both sides*: an unlock happens-before every later lock of the same monitor ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)).
4. *A `java.util.concurrent` hand-off*: placing an object in a concurrent collection happens-before its access or removal in another thread, and submitting a task happens-before it runs [Doc: java.util.concurrent package summary, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility). In the lab, an object handed through a `BlockingQueue`, and one built before an executor `submit`, were always seen fully built [Lab: HandoffPublicationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/HandoffPublicationTest.java).
5. *Before `Thread.start`, or read after `join`*: the JLS edges for starting and ending threads [Lab: EdgesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s08/EdgesTest.java).
6. *`final` fields*: not an edge but a separate guarantee. "A thread that can only see a reference to an object after that object has been completely initialized is guaranteed to see the correctly initialized values for that object's `final` fields" [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5), and such a thread "will also see versions of any object or array referenced by those `final` fields that are at least as up-to-date as the `final` fields are" [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5).

*What an unsafely published object can show.* The JLS's `FinalFieldExample` is the shortest proof: a constructor sets `final int x = 3` and plain `int y = 4`, a writer stores the new object in a plain static field, and a reader that finds the field non-null is "guaranteed to see 3" for `x` but `y` "could see 0" [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5). For [§10](#10-safe-publication-final-fields-and-double-checked-locking)'s two-step `PricingRules` (`new`, then `load`), the plain fields in their default state mean version `0` and a `null` map, and in the lab such an instance fails with `NullPointerException`, the symptom a racing reader would hit; the `final`-field version `FrozenPricingRules` has every field `final` and an unmodifiable copy of the map, so it needs no edge [Lab: FinalFieldsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/FinalFieldsTest.java). The reader may also see the *reference* itself late, or never: a racy read of the field may return the old configuration or `null` for as long as the JMM allows ([Q11.21](#q11-21)). No test asserts that a racing reader sees the defaults; the JLS allows it without requiring it.

*Does immutability matter?* It decides how much safe publication you need:
- *Immutable* (all fields `final`, inputs copied, no `this` escape): safe however the reference travels; publication only decides *when* readers see the new object.
- *Effectively immutable* (plain fields, never changed after publication, like `PricingRules` once loaded): one safe publication is enough, and then it can be read without locks.
- *Mutable*: safe publication covers only the writes made before it; every later change needs synchronization too ([§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)).

That is why the standard reload design builds a new immutable snapshot and swaps one `volatile` reference, as [§9](#9-volatile-visibility-and-ordering-without-atomicity)'s `RulesRegistry` does: `final` fields make each snapshot correct, and the `volatile` field makes each new snapshot visible.

**Follow-ups an interviewer will ask.**
- *Is double-checked locking a safe-publication idiom?* Only with a `volatile` field (idiom 2); without it, a thread on the lock-free fast path can see the reference before the object's fields. [Q11.25](#q11-25) walks through it, and [Q08.12](08-jvm-memory-and-class-loading.md#q08-12) compares the holder class and the `enum` alternatives.
- *Can a constructor break the `final` guarantee?* Yes, by letting `this` escape before it returns (registering a listener, starting a thread, storing `this` in a registry): the guarantee holds only for a reference seen after the constructor finished. [Q11.26](#q11-26) shows a listener reading a `final` field's default.
- *Is a record safe to publish through a data race?* Its fields are `final`, so its own state is, provided the constructor does not leak `this`. A record holding a mutable `ArrayList` is not deeply immutable: changes made to the list after construction are ordinary racy writes. Copy components with `List.copyOf` in the compact constructor ([02 §5](02-java-equality-immutability-records.md#5-immutability)).
- *Is `Collections.unmodifiableMap(map)` enough to share a map between threads?* Only if nobody ever changes `map` again. The wrapper is a view: "Query operations on the returned map 'read through' to the specified map" [Src: JDK 25, java.util.Collections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Collections.java), so the owner's later changes reach readers as ordinary racy writes. "Unmodifiable" is about who may call `put`, not about visibility. `Map.copyOf` makes an independent unmodifiable copy; keep it in a `final` field, or publish it through a `volatile` one.

**Trap to avoid.** Saying "the object is fully constructed because the constructor returned before I stored the reference". That is true for the thread that built it. Another thread sees the construction only through an edge or through `final` fields; program order in one thread promises nothing to the others.

</details>


<a id="q11-25"></a>
### Q11.25 · Bug hunt · Double-checked locking without `volatile`: what a second thread can observe, and the correct versions
<!-- ledger: (secondary: security-jpa-md-03-02, core-java-pdf-01-11) -->

A code review reaches this lazily created exchange-rate table, which every request thread uses to convert prices. Its author says it is thread-safe "because of the double check", and a load test with eight threads created it exactly once. Is it correct? What can a second thread observe, why did the test pass, and what would you write instead?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_25.java
    public static final class BrokenRateTable {

        private static BrokenRateTable instance; // BUG: missing volatile

        private Map<String, Long> centsPerUnit; // plain field: a racing reader may see null

        private BrokenRateTable() {
            centsPerUnit = RATES;
            CONSTRUCTIONS.incrementAndGet();
        }

        public static BrokenRateTable getInstance() {
            if (instance == null) { // racy read 1, outside the lock
                synchronized (BrokenRateTable.class) {
                    if (instance == null) {
                        instance = new BrokenRateTable();
                    }
                }
            }
            return instance; // racy read 2: may see a different write than read 1
        }

        public long centsPer(String currency) {
            return centsPerUnit.get(currency);
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It is not correct. The locked half is fine: the constructor runs once, which is all the load test checked. The bug is the first check, which reads `instance` without the lock. A thread that finds it non-null never takes the lock, so nothing orders the constructor's write of `centsPerUnit` before that thread's read: it may get a non-null table whose `centsPerUnit` is still `null` and fail with a `NullPointerException` in `centsPer`. And because `return instance` reads the field a second time, it may even return `null` after the first read saw the table. The fix is a `volatile` field read once into a local; when the value is static, the holder idiom, an `enum` or a plain `static final` field is simpler still.

**Full explanation.** Follow two threads through the code. Thread A arrives first: it finds `instance` null, takes the lock, runs the constructor (which writes `centsPerUnit`), writes `instance` and releases the lock. Thread B arrives later, reads `instance`, finds it non-null and returns it without ever touching the lock. Two pairs of accesses now matter:

1. *A's write of `centsPerUnit` and B's read of it.* A's unlock happens-before only the *later locks* of the same monitor [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5); B takes none, so there is no happens-before edge from the constructor to B. The two accesses form a data race, and B's read may see either the constructor's value or the field's default, `null` ([Q11.19](#q11-19)). The compiler may store the reference before the field once it has inlined the constructor, and a processor that reorders stores can make the same order visible to B ([§10](#10-safe-publication-final-fields-and-double-checked-locking)). B then calls `centsPer` and throws a `NullPointerException` on an object that, in a heap dump taken a second later, looks perfect.
2. *B's two reads of `instance`.* Each racy read is judged on its own [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5), so read 1 can see A's write and read 2 the default `null`. B returns `null` from a method that "cannot" return `null`.

*Why the test passed.* It counted constructions, and the lock guarantees one: in the lab, with eight threads released together by a `CyclicBarrier`, the constructor ran once, exactly as for the two correct versions, and every non-null `BrokenRateTable` returned was that one instance (the test permits `null`, which the second racy read may return) [Lab: Q11OutputsTest.q11_25_constructOnce](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). The failure is an outcome the JLS permits and no test can force, so the proof of the fix is the happens-before argument, not a green test.

*The correct versions, and when each fits:*

| Version | Why it is correct | Use it when |
|---|---|---|
| `volatile` field, read once into a local, re-checked under the lock | the factory's writes come before the `volatile` write, which happens-before every later `volatile` read of the field [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) | the value is per instance (a lazy field of a service), or a static value read on a hot path |
| Holder idiom: a nested class with a `static final` field | class initialization runs under the JVM's initialization lock, and a JVM that later skips the lock must keep its happens-before orderings [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2) | the value is static and should be created on first use |
| `enum` with one constant, or an eager `static final` field | the same class-initialization guarantee, with no laziness to get wrong | laziness is not needed ([Q08.12](08-jvm-memory-and-class-loading.md#q08-12) compares the three) |
| `synchronized` getter | every caller takes the lock, so every caller gets the unlock-to-lock edge ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)) | the getter is not on a hot path; it is the easiest version to review |

In the lab the holder version had built nothing before the first `getInstance()` call and built its table once for eight concurrent callers [Lab: Q11OutputsTest.q11_25_constructOnce](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). What the Singleton pattern costs in a design (global state, harder tests) and how it compares with a Spring singleton bean, one instance per container, is [51](51-design-principles-and-patterns.md)'s question; this one is only about why the field must be `volatile`.

**Code.** The fixed static version. The approach: keep the double check, make the field `volatile`, and read it exactly once on each path.

1. Read the `volatile` field into a local; if it is non-null, return the local. That one `volatile` read is the whole fast path.
2. Otherwise lock, read the field again (another thread may have created the table while this one waited), and create it only if it is still `null`.
3. Write the field once, after the constructor has finished, and return the local.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_25.java
        private static volatile VolatileRateTable instance;

        public static VolatileRateTable getInstance() {
            VolatileRateTable result = instance; // one volatile read on the fast path
            if (result != null) {
                return result;
            }
            synchronized (VolatileRateTable.class) {
                result = instance; // re-check under the lock
                if (result == null) {
                    result = new VolatileRateTable();
                    instance = result; // volatile write: publishes the constructor's writes
                }
                return result;
            }
        }
```

For an instance-level lazy value, [§10](#10-safe-publication-final-fields-and-double-checked-locking)'s generic `LazyValue` is the same code with a `Supplier`.

**Follow-ups an interviewer will ask.**
- *Is `volatile` alone enough, without the second check?* No. Two threads can both see `null` on the fast path, and without the re-check under the lock both create a table; the `volatile` makes each creation visible, it does not make the check-then-act atomic ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)).
- *If `centsPerUnit` were `final`, would the plain field be safe?* The table's contents would be: a thread that sees the reference after the constructor finished is guaranteed the `final` field's value even through a data race [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5). The second racy read of `instance` would still be able to return `null`, so the method would still need a single read into a local, and everything the constructor wrote outside `final` fields would still be unprotected. The `volatile` version is the one a reviewer can check at a glance ([§10](#10-safe-publication-final-fields-and-double-checked-locking)).
- *Is the holder idiom really lazy?* Yes: the nested class is initialized on the first access to its field, which happens inside the first `getInstance()` call [Doc: JLS 25 §12.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.1). The lab checks that no table exists before that call [Lab: Q11OutputsTest.q11_25_constructOnce](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java).
- *Is there a JVM flag that makes the broken version safe?* Not a supported one. HotSpot's experimental `AlwaysSafeConstructors` [Experimental in Java 25: -XX:+UnlockExperimentalVMOptions] treats every constructor as if its fields were `final` [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp), which does nothing for the second read of `instance` and ties correctness to one JVM's switch ([§10](#10-safe-publication-final-fields-and-double-checked-locking)).

**Trap to avoid.** Answering "double-checked locking is broken in Java, never use it". The plain-field form is broken; the `volatile` form has been correct since the Java 5 memory model [Doc: JSR 133](https://jcp.org/en/jsr/detail?id=133). Saying "it's broken" without the reason fails the question as surely as missing the bug.

</details>

<a id="q11-26"></a>
### Q11.26 · Output · `this` escapes the constructor: a listener registered before a `final` field is assigned reads it. What does it see?

`Sensor` replays its latest reading to each new listener inside `addListener`, on the caller's thread, as many event buses do. `TemperatureAlarm` registers itself in its constructor before it assigns its two `final` fields. What does this program print?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_26.java
    public static void main(String[] args) {
        Sensor sensor = new Sensor(75);
        TemperatureAlarm alarm = new TemperatureAlarm(sensor, 80, "celsius");
        System.out.println("after constructor: limit=" + alarm.limit + ", unit=" + alarm.unit);
        sensor.publish(85);
    }

    public static final class Sensor {

        private final List<IntConsumer> listeners = new ArrayList<>();
        private int latest;

        public Sensor(int initialReading) {
            latest = initialReading;
        }

        public void addListener(IntConsumer listener) {
            listeners.add(listener);
            listener.accept(latest); // replay at once, before addListener returns
        }

        public void publish(int reading) {
            latest = reading;
            listeners.forEach(listener -> listener.accept(reading));
        }
    }

    static final class TemperatureAlarm {

        private final int limit;
        private final String unit;

        TemperatureAlarm(Sensor sensor, int limit, String unit) {
            sensor.addListener(this::onReading); // "this" escapes: the sensor calls onReading right now
            this.limit = limit;
            this.unit = unit;
        }

        private void onReading(int reading) {
            System.out.println("onReading(" + reading + "): limit=" + limit + ", unit=" + unit);
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Exactly these three lines, every time:

```text
onReading(75): limit=0, unit=null
after constructor: limit=80, unit=celsius
onReading(85): limit=80, unit=celsius
```

The method reference `this::onReading` hands the half-built alarm to the sensor, which calls it at once, on the same thread, before the constructor has assigned `limit` and `unit`, so the first call reads their default values `0` and `null`. Everything runs on `main`, so there is no race: the order of the statements decides the output. Once the constructor has finished, the alarm sees its real values.

**Full explanation.** The lab runs the class in a fresh JVM and asserts the three lines [Lab: Q11OutputsTest.q11_26](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). Step by step:

1. `new TemperatureAlarm(...)` creates the object with every field at its default: `0` for the `int`, `null` for the `String` [Doc: JLS 25 §12.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.5). The constructor body then starts with `sensor.addListener(this::onReading)`: the method reference is bound to `this`, so it carries a reference to an object whose constructor has not finished. That is the escape.
2. `addListener` stores the listener and calls it with the latest reading, 75. `onReading` reads `limit` and `unit` before the constructor has assigned them. For the constructing thread the JLS rule is plain program order: "If the read occurs after the field is set in the constructor, it sees the value the `final` field is assigned, otherwise it sees the default value" [Doc: JLS 25 §17.5.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5.2). So it prints `limit=0, unit=null`. In a real alarm, the check `75 > 0` would have fired during construction, although 75 is below the limit of 80.
3. The constructor assigns both fields and returns; `main` prints them.
4. `publish(85)` calls the listener again, now on a finished object: `limit=80, unit=celsius`.

`final` does not stop this, and javac accepts the class (the lab compiles and runs it): `final` promises that a field is assigned once, not that nobody can read it before. The visibility guarantee of `final` fields is conditional too: it covers a thread that "can only see a reference to an object after that object has been completely initialized" [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5). An escaped `this` breaks that condition. Here the reader is the constructing thread, so the result is a deterministic wrong value; if the sensor delivered readings on its own thread, that thread could see each field as its default or its value with no rule to say which, the unsafe publication of [Q11.24](#q11-24).

The fix: never hand out `this` before the constructor returns. Assign the fields only, and register the finished object from a static factory or a `start()` method, which is [§10](#10-safe-publication-final-fields-and-double-checked-locking)'s `PriceAlert`; in the lab the factory version never sees its threshold at the default [Lab: ThisEscapeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/ThisEscapeTest.java).

**Follow-ups an interviewer will ask.**
- *Would `-Xlint:this-escape` have warned?* No. The lint looks for escapes a subclass outside the package or module could observe, and "constructors in final and non-public classes do not generate warnings" [Doc: javac, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javac.html#option-Xlint); `TemperatureAlarm` is both. The lab shows the same silence for a `final` class and the warning for a public extensible one [Lab: ThisEscapeTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/ThisEscapeTest.java).
- *What if the constructor assigned the fields first and registered last?* The replay would print `limit=80, unit=celsius`, but the reference still leaves before the constructor ends. If the sensor's own thread can call the listener, §17.5's condition is not met for that thread, and a subclass's fields are still unassigned when the superclass constructor registers. The factory removes the question instead of narrowing the window.
- *A superclass constructor calls a method that the subclass overrides, and the override reads a subclass field. What does it see?* The superclass constructor runs before the subclass's field initializers [Doc: JLS 25 §12.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.5), so the field reads as its default; [Q01.13](01-java-oop-fundamentals.md#q01-13) works through that bug and Java 25's fix, assigning the field before `super()`. One twist: a `final String label = "gauge";` field is a *constant variable* ("a `final` variable of primitive type or type `String` that is initialized with a constant expression" [Doc: JLS 25 §4.12.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-4.html#jls-4.12.4)), and a reference to it "must be resolved at compile time to the value" [Doc: JLS 25 §13.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.1), so the override sees `gauge` even then. In the lab the same override read `label=null` for `final String label = String.valueOf("gauge")` and `label=gauge` for the constant [Lab: Q11OutputsTest.q11_26_superclassConstructor](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). A bug that disappears when someone replaces a literal with a method call is this one.
- *Is starting a thread in a constructor the same mistake?* Yes, with one difference: `Thread.start` happens-before everything the new thread does, so it sees the fields assigned before `start()`, and nothing assigned after it ([§10](#10-safe-publication-final-fields-and-double-checked-locking)). Start threads from a `start()` method called after construction.

**Trap to avoid.** Saying "a `final` field can never be seen with its default value". It can: by code that runs before the constructor assigns it, which an escaped `this` makes possible on the very same thread.

</details>

<a id="q11-27"></a>
### Q11.27 · Concept · `ThreadLocal` internals: `ThreadLocalMap`, weak keys and strong values, stale entries, and `InheritableThreadLocal`
<!-- ledger: core-java-240-05-08, honeywell-optum-md-01-30 -->

An interviewer asks: "What is a thread-local variable, and how does `ThreadLocal` work inside? Where are the values stored, why does it use weak references, what is a stale entry, and do the weak references prevent memory leaks? How is `InheritableThreadLocal` different?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A `ThreadLocal` gives each thread its own value for one variable. The values are not stored in the `ThreadLocal`: every `Thread` has a field holding a small hash map, `ThreadLocalMap`, and the `ThreadLocal` object is only the key that `get` and `set` look up in the *current* thread's map. Each entry holds its key through a weak reference and its value through an ordinary, strong one. If the `ThreadLocal` object becomes unreachable, the collector clears the key and the entry turns *stale*: no key, value still held. The map removes stale entries only when later operations on the same thread happen to reach them, or when the thread dies. So the weak keys do not prevent leaks: a value lives as long as its thread unless code calls `remove()`, and a pooled thread lives as long as the pool. `InheritableThreadLocal` adds a second map that a new thread copies from its parent once, when the `Thread` is created.

**Full explanation.** *What a lookup does.* `get()` takes `Thread.currentThread()`, reads its `threadLocals` field, and looks up the entry whose key is this `ThreadLocal`; if the thread has no map or no entry, it calls `initialValue()` (the supplier of `withInitial`), stores the result and returns it [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java). Only the owning thread ever reads or writes its own map, so no lock is needed, and no thread can see another's value [Lab: ThreadLocalBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/ThreadLocalBasicsTest.java). The precise wording matters: each thread has its own *slot*, not necessarily its own *object*. Nothing is copied; `withInitial(() -> shared)` would give every thread the same shared object, because `initialValue()` simply returns what the supplier returns [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java). Per-thread instances exist only if the supplier creates a new one each time.

*The map.* `ThreadLocalMap` is "a customized hash map suitable only for maintaining thread local values", with a table of 16 slots to start, a resize threshold of two thirds of the table, and linear probing on collisions. Each `ThreadLocal` gets its hash code when it is constructed, by adding `0x61c88647` to a shared counter, a sequence that spreads consecutive thread-locals evenly over power-of-two tables [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java). [§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal) has the diagram of who holds what.

*Weak keys, strong values, stale entries.* Each `Entry` extends `WeakReference<ThreadLocal<?>>` and keeps the value in a plain field `Object value`. The source states the design and its limit together: "To help deal with very large and long-lived usages, the hash table entries use WeakReferences for keys. However, since reference queues are not used, stale entries are guaranteed to be removed only when the table starts running out of space" [Src: JDK 25, java.lang.ThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadLocal.java). In practice a stale entry is expunged when, on the same thread, a `get` that misses probes past it, a `set` meets it or scans a few slots after adding an entry, `remove` is called, or a resize-time `rehash` sweeps the whole table first and doubles it only if that freed too little ([§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal) lists the methods). When the thread terminates, both of its maps are dropped and every value becomes collectable [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). In the lab, a 1 KB value whose `ThreadLocal` had been collected stayed reachable through twenty collection requests and was freed only after the same thread set 32 other thread-locals [Lab: StaleEntryTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/StaleEntryTest.java).

*Why the weak key does not stop the usual leak.* It helps only when the `ThreadLocal` object itself becomes garbage, for example one held in an instance field of a discarded object. The common declaration is a `private static final` field, which stays reachable as long as its class is loaded, so its key is never cleared and its entry never becomes stale. The Javadoc states the lifetime that applies: each thread holds its copy "as long as the thread is alive and the `ThreadLocal` instance is accessible" [Doc: ThreadLocal, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ThreadLocal.html). A request thread in a pool is alive for the life of the application, so whatever one request leaves there stays: wrong data for the next request on that thread ([Q11.28](#q11-28)), retained memory for a large value, or, if the value's class came from a redeployed web application, the whole old class loader ([Q08.18](08-jvm-memory-and-class-loading.md#q08-18)). The cure is not the garbage collector but `remove()` in a `finally` block at the boundary that called `set` [Lab: PooledThreadLeakTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/PooledThreadLeakTest.java).

*`InheritableThreadLocal`.* It keeps its values in the thread's second map, `inheritableThreadLocals`. The `Thread` constructor copies the parent's map into the child's, calling `childValue(parentValue)` for each entry, which by default returns the parent's value unchanged [Src: JDK 25, java.lang.InheritableThreadLocal](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/InheritableThreadLocal.java) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). The copy happens once: afterwards parent and child have separate slots (sharing the value object if it is mutable), and a pool thread keeps what it copied from whichever thread created it, whoever submits tasks later. In the lab, a one-thread pool created while the tenant was `acme` still saw `acme` after the submitter switched to `globex` [Lab: InheritableThreadLocalTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/InheritableThreadLocalTest.java).

**Follow-ups an interviewer will ask.**
- *Why does the JDK store the values in the thread instead of keeping a `Map<Thread, T>` inside each `ThreadLocal`?* A shared map would need synchronization on every `get` and `set`, and its strong `Thread` keys would keep dead threads' values alive. Storing a map in each thread makes every access thread-confined and lets a thread's values die with it [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java).
- *What is the difference between `set(null)` and `remove()`?* `set(null)` keeps an entry whose value is `null`; `remove()` deletes the entry and expunges its slot, and a later `get` calls `initialValue()` again [Lab: ThreadLocalBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/ThreadLocalBasicsTest.java).
- *Do virtual threads change this?* The mechanism is the same, but there may be millions of threads, each with its own copies, and a virtual thread runs one task, so a per-thread cache caches nothing; JEP 444 advises not to use thread-locals "to pool costly resources among multiple tasks sharing the same thread in a thread pool" [Doc: JEP 444](https://openjdk.org/jeps/444). Scoped values [Final since Java 25, JEP 506] are the bounded replacement for one-way context [Doc: JEP 506](https://openjdk.org/jeps/506); [14](14-concurrency-virtual-threads.md) teaches both.
- *How do you find a leaking thread-local in a heap dump?* The retained size sits under `java.lang.Thread` objects, through `threadLocals` and `ThreadLocal$ThreadLocalMap$Entry` objects to the values ([§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal) has the incident, [10 §8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size) the dominator tree).

**Trap to avoid.** Saying "`ThreadLocalMap` uses weak references, so thread-locals cannot leak". Only the key is weak, the usual `static final` key is never collected, and the value stays strongly reachable from a live thread until someone calls `remove()`.

</details>

<a id="q11-28"></a>
### Q11.28 · Production scenario · After a deploy, some users intermittently see another tenant's data: a `ThreadLocal` request context on pooled threads
<!-- ledger: honeywell-optum-md-01-30 -->

An interviewer frames it: "We run a multi-tenant invoicing service on a servlet container with a pool of 200 request threads. Tuesday's release added shareable report links: anyone with the link can open a report without logging in, so those requests carry no tenant header. Since then support has three tickets: a customer opened a shared link and saw another company's invoices. Staging cannot reproduce it, and the report code has not changed in a year. It reads the tenant from `TenantContext`, a `ThreadLocal` that this filter fills. What happened, how do you prove it, and how do you fix it?"

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_28.java
    public static final class HeaderTenantFilter implements RequestHandler {

        private final RequestHandler next;

        public HeaderTenantFilter(RequestHandler next) {
            this.next = Objects.requireNonNull(next, "next");
        }

        @Override
        public String handle(Request request) {
            if (request.tenantId() != null) {
                TenantContext.set(request.tenantId());
            }
            return next.handle(request); // a tenantless request runs with the thread's leftover tenant
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The filter never removes the tenant it sets, so every request thread keeps the tenant of the last authenticated request it served. Before the release every request carried a tenant and overwrote the leftover, so nobody noticed. A shared-link request skips `set`, and the report code reads the leftover tenant of whatever request that pooled thread served before: another company's. Prove it by logging the thread name with the context tenant: the wrong tenant on a shared-link request equals the tenant of the previous request on the same thread. Fix: set and remove at the same boundary, with `remove()` in `finally`; resolve a shared link's tenant from the link itself; and make the report code reject a request that has no tenant instead of trusting what it finds.

**Full explanation.** Work through it as an incident.

1. **What the symptoms say.** The data is *wrong*, not missing: some code supplied a tenant id that the request never carried. It started with the only change that added requests without a tenant, it affects only those requests, and it is intermittent. A value that comes from somewhere other than the request, on a path that does not set it, points at per-thread state left behind.
2. **Hypotheses, most likely first.** (a) A `ThreadLocal` context left on a pooled thread and read by a path that does not set it: thread pools reuse threads, so "if not properly cleared", a value "could … accidentally leak into an unrelated task, potentially leading to dangerous security vulnerabilities" [Doc: JEP 506](https://openjdk.org/jeps/506). (b) A cache keyed without the tenant, such as rendered reports cached by report id only. (c) Request data in a field of a singleton bean, mixed by concurrent requests ([§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)). (c) would also hit logged-in users and would need two requests to overlap, so it fits the symptoms worst; (b) would return the same cached report for the same id whoever asks, which the logs can check.
3. **Evidence.** Add, or read from the access log if it is there, one line per request with the request id, the thread name, the tenant from the request (header, or the shared link's owner), and the tenant `TenantContext` returned. The signature of (a): every bad shared-link request ran on a thread, such as `http-nio-8080-exec-37`, whose previous request was an authenticated one for the tenant that leaked. Staging hides it because testers use one or two test tenants, so the leftover tenant is usually their own and the report looks right. The lab reproduces the mechanism without luck: on a two-thread pool, two authenticated requests for `acme` and `globex` are forced onto different threads, then two shared-link requests are forced onto the same two threads, and they report for `acme` and `globex` [Lab: Q11OutputsTest.q11_28_headerFilterLeaks](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). A barrier inside the handler makes each pair run on both threads at once, so the result does not depend on the scheduler.
4. **Fix.** Three changes, in order of urgency. The filter removes in `finally` what it set (Code below): with it, the same shared-link requests in the lab see no tenant at all [Lab: Q11OutputsTest.q11_28_scopedFilter](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). The report code fails closed: no tenant means a rejected request, never a default, because a missing tenant can be detected and a wrong one cannot. And the shared-link path resolves its tenant from the link's own record and sets it through the same filter, instead of running without one. Then check every other place that calls `set` on a context `ThreadLocal`, because each one without a matching `remove()` is the same bug waiting for a path that skips it ([§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)).
5. **Prevention and monitoring.** A review rule: every `ThreadLocal.set` has its `remove()` in a `finally` at the same boundary, and context holders expose no other way to set a value. A test like the lab's for each filter, including the path that skips `set`. At run time, compare the context tenant with the tenant of the authenticated principal or the link on every data access, and alert on any mismatch: it should never happen, so one event is an incident. Treat it as a data-disclosure incident, not a functional bug: the affected tenants may need to be notified.

**Code.** The fixed filter. The approach: make the code that sets the tenant also the code that removes it, so no thread ever goes back to the pool carrying one.

1. A request without a tenant passes through untouched; because every `set` below is paired with a `remove`, there is no leftover for it to find.
2. A request with a tenant sets it, calls the next handler inside `try`, and clears it in `finally`, whether the handler returns or throws.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m11/outputs/Q11_28.java
    public static final class ScopedTenantFilter implements RequestHandler {

        private final RequestHandler next;

        public ScopedTenantFilter(RequestHandler next) {
            this.next = Objects.requireNonNull(next, "next");
        }

        @Override
        public String handle(Request request) {
            if (request.tenantId() == null) {
                return next.handle(request); // nothing set here, and no earlier request left anything behind
            }
            TenantContext.set(request.tenantId());
            try {
                return next.handle(request);
            } finally {
                TenantContext.clear();
            }
        }
    }
```

`TenantContext.clear()` calls `remove()`, not `set(null)` ([§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)). Code that bypasses the filter entirely, such as a scheduled export, finds no tenant either, which the fail-closed check then rejects.

**Follow-ups an interviewer will ask.**
- *Why not clear the tenant at the start of every request instead?* It fixes requests that pass through that filter and nothing else: a scheduled job, an async callback or an error path that runs on the same thread still sees the leftover, and the value (and anything large it references) stays on the thread between requests. The boundary that sets is the one that must remove [Lab: PooledThreadLeakTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/PooledThreadLeakTest.java).
- *Would restarting the pods or a full GC have cleared it?* A restart clears it until the next authenticated request on each thread, so the bug returns within seconds. A GC never does: a live thread is a GC root and the path from it to the value is all strong references ([Q11.27](#q11-27)).
- *Would an `InheritableThreadLocal` help the parts of the report that run on an executor?* No: it copies values when a thread is created, so a pool thread keeps the tenant of whoever caused its creation, the same bug in another place [Lab: InheritableThreadLocalTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/InheritableThreadLocalTest.java). Capture the context at submission and install it around the task with `remove()` in `finally`; [Exercise 11.4](#ex11-4) builds that decorator.
- *Does a virtual thread per request remove the problem?* It removes the reuse: a new virtual thread starts with no thread-local values, and virtual threads "should never be pooled since each is intended to run only a single task over its lifetime" [Doc: JEP 444](https://openjdk.org/jeps/444). The code that reads a tenant it did not set is still wrong, and scoped values, which end with the call that bound them, are the design that makes the mistake impossible ([14](14-concurrency-virtual-threads.md)).

**Trap to avoid.** Concluding "it cannot be our `ThreadLocal`, each request sets its own tenant". The bug is exactly the request that does not: in a pool, a context value is per *thread*, and a thread outlives every request it serves.

</details>

<a id="q11-29"></a>
### Q11.29 · Production scenario · Throughput stops rising after 8 threads on a 32-core machine and CPU sits at 30%: one lock and Amdahl's Law

An interviewer frames it: "Our quote API runs on a 32-core machine. Before Black Friday we load-tested it with the request pool at 1, 8, 16, 32 and 64 threads. One thread does 100 requests per second, about 10 ms of CPU each. At 8 threads we get about 800 per second, and then nothing more: 16, 32 and 64 threads all give about 800, while the average latency climbs to 80 ms at 64 threads. CPU never goes above 30%, there are no errors, and GC pauses are short. The team wants a bigger machine. What is going on, how do you prove it, and what do you do?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Throughput that stops at a fixed number while CPUs sit idle means the work queues for something that serves one request at a time, most often one lock that every request takes. If each request holds it for 1.25 ms of its 10 ms, the lock can complete at most 800 requests per second, 8 times one thread, whatever the thread count: that is Amdahl's ceiling 1 / (1 − *p*) with a serial fraction of 12.5%. Eight threads already keep the lock busy; extra threads only wait in front of it, which is the latency growth. 800 requests of 10 ms keep about 8 of 32 cores busy, the 25–30% on the dashboard. Prove it with thread dumps (many threads `BLOCKED` on the same monitor) and JFR `jdk.JavaMonitorEnter` events. Fix the code, not the machine: shrink the critical section or remove the shared state; a bigger machine changes nothing.

**Full explanation.** Work through it as an incident.

1. **What the symptoms say.** A plateau with idle CPU rules out "not enough hardware": if threads were running, adding them would use the idle cores. They are waiting instead, and the latency curve says for what kind of thing: with throughput fixed, every extra thread adds queueing time. If 64 threads keep sending requests and together complete 800 per second, each completes 12.5 per second, 80 ms per request instead of 10 [Lab: Q11OutputsTest.q11_29](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java).
2. **Hypotheses, most likely first.** (a) One lock on the request path: a `synchronized` method on a shared bean, or a lock around a non-thread-safe helper. (b) A bounded resource of size 8: a connection pool, a semaphore, a client connection pool of 8. (c) The test itself: the load generator or an upstream proxy cannot send more than 800 per second, and the server threads sit idle. (d) The JVM sees fewer processors than the machine has (a container limit); `Runtime.availableProcessors()` in the startup log answers that [Doc: Runtime, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Runtime.html#availableProcessors()).
3. **Evidence.** Take three thread dumps a few seconds apart under load ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). For (a), most request threads are `BLOCKED (on object monitor)` with `- waiting to lock <0x…>` on the same address and class, and one thread is `RUNNABLE` inside the method that holds it. For (b), threads are `WAITING (parking)` or `TIMED_WAITING (parking)` inside the pool's or semaphore's acquire method. For (c), request threads are idle in the container's queue and the generator's own CPU or connection count is the limit. A JFR recording with the default settings records `jdk.JavaMonitorEnter` for every monitor wait of 20 ms or more, with the monitor's class, the previous owner and the waiting stack ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)): at 64 threads a request waits around 70 ms on average, so most waits pass that threshold, and the events name one monitor class. A CPU profile alone looks unremarkable, because waiting threads are not sampled ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)).
4. **The arithmetic that ties it together.** The lock is a single server: at most one request is inside it at a time, so if each holds it for 1.25 ms, at most 1,000 / 1.25 = 800 requests per second get through, and it takes 10 / 1.25 = 8 threads to keep it busy. That is Amdahl's ceiling: with *p*, the parallel fraction, equal to 1 − 1.25 / 10 = 0.875, the speed-up can never exceed 1 / (1 − *p*) = 8 [Lab: Q11OutputsTest.q11_29](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java) [Lab: SpeedupTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/SpeedupTest.java). ([§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)'s formula assumes the serial part runs alone; in a server, other threads keep doing their parallel work while one holds the lock, so throughput climbs almost linearly up to the cap instead of bending early. The ceiling is the same.) The CPU check agrees: 800 requests per second × 10 ms is 8 CPU-seconds per second, a quarter of 32 cores. These are the model's numbers, not a measurement; the load test's own figures are what to compare them with.
5. **Fix.** Find what the lock protects and pick a strategy for that state ([Q11.30](#q11-30)). If the lock guards a non-thread-safe helper, remove the sharing: an immutable replacement (`DateTimeFormatter` for `SimpleDateFormat`), one instance per call, or one per thread ([§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)). If it guards real shared state, keep only the shared reads and writes inside it and do the computation, formatting and any I/O outside ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)), or delegate to a concurrent class whose operations do not serialize every caller ([12](12-concurrency-locks-atomics-collections.md)). With 0.1 ms inside the lock the ceiling moves to 100 times one thread, so the 32 cores, about 3,200 requests per second at 10 ms each, become the limit [Lab: Q11OutputsTest.q11_29](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/outputs/Q11OutputsTest.java). Then load-test again: the model says where the ceiling moved, only the measurement says where the next one is.
6. **Prevention and monitoring.** A load test that plots throughput against thread count, run before each peak season, makes a plateau visible at once. In production, keep JFR running with the default settings and alert on `jdk.JavaMonitorEnter` events per minute, or sample thread dumps and count `BLOCKED` threads by monitor class. In review: no I/O, remote calls or heavy computation inside `synchronized`, and every lock on the request path has a comment saying what it guards.

**Follow-ups an interviewer will ask.**
- *Would replacing `synchronized` with a `ReentrantLock` raise the ceiling?* No. Any lock that admits one thread at a time caps throughput at one critical section per hold time; the implementation changes how waiting threads park, not how many can be inside ([12 § 1](12-concurrency-locks-atomics-collections.md#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)). A read-write lock helps only if most holders only read.
- *Would virtual threads help?* No: they make waiting cheaper, not the lock wider. A million virtual threads waiting for one monitor still get 800 requests per second through it ([14](14-concurrency-virtual-threads.md)).
- *So is 8 the right pool size?* For this code, every thread beyond 8 only adds waiting and latency. After the fix the right size is whatever the next bottleneck allows, which the next load test has to find; there is no formula that replaces it ([13 § 5](13-concurrency-executors-and-completablefuture.md#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure) sizes pools).
- *Where does Gustafson's Law fit?* It answers a different question: how much more work fits in the same time when the work grows with the machine. A fixed per-request lock defeats that too, because the serial time grows with every request ([Q11.02](#q11-02)).

**Trap to avoid.** Ordering a bigger machine, or raising the thread count, when CPU is idle. Idle cores with a flat throughput curve mean the threads are waiting; more threads or more cores only make the queue longer.

</details>

<a id="q11-30"></a>
### Q11.30 · Trade-off · Confinement vs immutability vs locking vs a thread-safe library class: choosing a thread-safety strategy
<!-- ledger: (secondary: core-java-240-08-10) -->

An interviewer asks: "A shop service has four kinds of state: the shopping cart of the request being processed, the product catalog reloaded every hour, a view counter per product page, and a customer's monthly spending limit that charges must never exceed. For each one, would you confine it, make it immutable, delegate it to a thread-safe class, or guard it with a lock? What does each strategy cost, and when does each one fail?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Choose per piece of state, in this order: do not share it (confinement), do not change it (immutability), let one thread-safe class do every action as one call (delegation), and only then lock. The cart belongs to one request: keep it in locals and parameters, confined. The catalog is read by everyone and replaced hourly: an immutable snapshot swapped through one `volatile` reference. The view counter is a single map update: a `ConcurrentHashMap` with `merge`. The spending limit is an invariant between a check and an update: one private lock around both. The first two strategies remove the problem and cost almost nothing to get right; delegation fails as soon as an action needs two calls; locking works for anything but every access must remember it, and it serializes the work.

**Full explanation.** A class needs a strategy only for state that is both *shared* and *mutable*; locals and parameters "are never shared between threads" [Doc: JLS 25 §17.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.1), and an immutable object has no write for a read to race with ([§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization) walks the decision tree). The strategies compare like this:

| | Confinement | Immutability | Delegation to a thread-safe class | Locking |
|---|---|---|---|---|
| What makes it safe | only one thread can reach the state | no write after publication; `final` fields are seen correctly even through a data race [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5) | the class makes each of its operations atomic | one lock held for every read and write of the invariant's variables |
| What it costs | data must travel in parameters, or be handed off; a single owner thread becomes a queue | a new object per change (allocation and copying); readers may see the previous version until they re-read | nothing extra while each action is one call | blocking, and a serial section that caps throughput ([Q11.29](#q11-29)) |
| How it breaks | the object escapes: stored in a field, passed to a callback or another thread | a mutable component (a `final` reference to a mutable list), or an unsafe publication of an object without `final` fields | a compound action over two calls, or an invariant spanning two thread-safe objects | one unlocked path (a getter, `toString`, a metrics callback), a public lock, or two locks taken in different orders |
| Lab evidence | `ConfinedTally` counted 4,000 + 4,000 from eight threads, 20 of 20 [Lab: ConfinementTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/ConfinementTest.java); the stateless service returned each caller its own receipt [Lab: SharedServiceStateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedServiceStateTest.java) | one shared `DateTimeFormatter` parsed every date on eight threads [Lab: SharedFormatterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedFormatterTest.java) | `ViewCounts` counted all 8,000 views through `merge` [Lab: GuardedAndDelegatedStateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/GuardedAndDelegatedStateTest.java) | `SpendingLimit` approved exactly 5,000 one-cent charges against a 5,000-cent limit, 20 of 20 [Lab: GuardedAndDelegatedStateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/GuardedAndDelegatedStateTest.java) |

*The four pieces of state.*
- **The cart: confine it.** Only the request that builds it needs it. Keep it in parameters and locals of a stateless singleton service; storing it in a field of the shared bean is the bug in which one customer receives another's receipt [Lab: SharedServiceStateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedServiceStateTest.java). A `ThreadLocal` would also confine it, at the price of [Q11.28](#q11-28)'s clean-up rule.
- **The catalog: immutable snapshots.** Build each hourly version as an object with `final` fields and copied collections, and publish it by replacing one `volatile` reference: readers never lock and each sees one complete version ([§9](#9-volatile-visibility-and-ordering-without-atomicity)'s `RulesRegistry` does this; [Exercise 11.3](#ex11-3) builds it). A lock would make every catalog read wait for the reload; a concurrent map updated entry by entry would let a reader see half of the old catalog and half of the new.
- **The view counter: delegate.** One update per view, one key per page: `ConcurrentHashMap.merge` performs it atomically [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). The moment the counter must also keep a separate total equal to the sum of the map, delegation stops covering it: two thread-safe objects do not make an invariant between them ([§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)).
- **The spending limit: lock.** "Never exceed the limit" is a check and an update that must happen as one action; one private lock around both, and around every read, keeps it [Lab: GuardedAndDelegatedStateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/GuardedAndDelegatedStateTest.java). An `AtomicLong` with a compare-and-set loop also works for a single variable, which is [12 § 5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)'s topic. If the limit lives in a database and two service instances charge it, no JVM lock helps: the database's own guarantees must ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)).

How the delegation candidates differ inside, `Hashtable` and `Collections.synchronizedMap` (one lock for the whole map, caller locks around iteration) against `ConcurrentHashMap` (atomic per-key operations without a map-wide lock), is [Q04.12](04-java-collections-internals.md#q04-12)'s comparison, and [12 § 8](12-concurrency-locks-atomics-collections.md#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes) goes inside `ConcurrentHashMap`.

**Follow-ups an interviewer will ask.**
- *Why not put `synchronized` on every method and be done?* It is correct only if *every* access to the state goes through those methods, including getters, `toString` and callbacks, and it serializes work that did not need it, which caps throughput ([Q11.29](#q11-29)). Confinement and immutability remove the need instead of managing it.
- *Is "stateless service" enough?* It removes the service's own state, not the state of what it shares: a cache it fills, a non-thread-safe client in a `final` field, a `static` helper such as a shared `SimpleDateFormat`, which may return wrong days or throw when shared (in manual runs on eight threads it did both; the lab asserts only the permitted set) [Lab: SharedFormatterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s12/SharedFormatterTest.java). Each collaborator needs a strategy too.
- *When does immutability lose?* When the state is large and changes often: copying a big catalog for every single price change costs more than locking one entry. Then split it (immutable per-category snapshots) or delegate to a concurrent map and accept that readers see entries change one at a time.
- *How do you document the choice?* In the class comment, the way the JDK does: immutable, thread-safe, thread-safe only if callers lock around compound actions, or not thread-safe; and `// guarded by lock` next to each locked field ([§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)).

**Trap to avoid.** Answering "use `ConcurrentHashMap` and `AtomicInteger` everywhere". Thread-safe parts do not compose into a thread-safe whole: a check-then-act across two calls, or an invariant across two objects, still needs an atomic operation or a lock around the whole action.

</details>


## Hands-on exercises

<a id="ex11-1"></a>
### Exercise 11.1 · A cancellable worker

**Problem.** The reporting service builds monthly statements one after another on a background thread. Each statement is a *job*: some wait for the ledger service (simulated here by a `sleep`), some wait for their input on a `BlockingQueue`, and some compute a checksum over millions of rows. Operations need a Cancel button that really stops the run, a crash that never goes unnoticed, and a way to wait for the worker during shutdown without hanging the shutdown itself. Write `ReportWorker`, which runs a `List<Job>` in order on its own thread, with `start()`, `cancel()` and `awaitTermination(Duration)`, and report each job's outcome to a `JobListener`.

The contract the worker programs against is small: a job has an id, a body that may block or compute, and a clean-up step.

```java
package dev.interview.concurrency.m11.ex1;

// One unit of work for the ReportWorker of Exercise 11.1. execute() may block or compute; when the worker is
// cancelled it either throws InterruptedException or returns with the interrupt status restored, never both
// swallowing the exception and carrying on. cleanUp() releases what the job holds; the worker calls it exactly once
// for every job it started, however execute() ended, and reports a RuntimeException from it as that job's failure.
public interface Job {

    String id();

    void execute() throws Exception;

    default void cleanUp() {}
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/Job.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/Job.java)</sub>

```java
package dev.interview.concurrency.m11.ex1;

// How one job ended, as the ReportWorker records it. A cancellation is not a failure.
public enum JobOutcome {
    COMPLETED,
    FAILED,
    CANCELLED
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/JobOutcome.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/JobOutcome.java)</sub>

```java
package dev.interview.concurrency.m11.ex1;

// What the ReportWorker reports, on its own thread, as it runs the jobs. failed() carries the job id and the
// exception; finished() follows it with FAILED. An Error is not reported here: it ends the worker and goes to the
// thread's UncaughtExceptionHandler.
public interface JobListener {

    default void started(String jobId) {}

    void finished(String jobId, JobOutcome outcome);

    void failed(String jobId, Exception cause);
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/JobListener.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/JobListener.java)</sub>

**Constraints.** Java 25, no executor: the worker owns exactly one platform thread it creates itself ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). It is a user (non-daemon) thread, because a half-written statement must not be abandoned by a JVM that decides to exit ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). Cancellation is by interruption only ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)); no `Thread.stop`, no `volatile` "stop" flag polled instead of the status. Jobs written by other teams are expected to follow one of [§4](#4-interruption-cooperative-cancellation-and-interruptedexception)'s two correct responses to `InterruptedException`; the worker relies on nothing more from them. The tests may not sleep to wait for a thread: they wait for a state or an event with a deadline (`ThreadStates`, Awaitility), and every timing assertion is a bound.

**Acceptance criteria.**
- [ ] (1) `start()` creates exactly one thread, a non-daemon platform thread named `report-worker-<n>` (each worker its own `n`); a second `start()`, while the worker runs or after it ended, throws `IllegalStateException` with a clear message and creates no thread (not the thread's own `IllegalThreadStateException`).
- [ ] (2) `cancel()` interrupts the worker, and its thread ends within 2 s whatever the job is doing: sleeping, blocked in `take()`, or computing (the compute loop polls the status).
- [ ] (3) After cancellation the interrupt status is never swallowed: a job that catches `InterruptedException` restores the flag, and the worker records the job as `CANCELLED`, not `FAILED`, with the status still set, and starts no further job.
- [ ] (4) The clean-up runs exactly once for every job that started, cancelled or not, and never for a job that did not start.
- [ ] (5) An exception in one job, or in its clean-up, is reported to the listener with the job id, and the worker continues with the next job; an `Error` ends the worker and reaches the thread's `UncaughtExceptionHandler`.
- [ ] (6) `awaitTermination(Duration)` returns `true` within its bound after `cancel()`, and `false`, without hanging, while the worker is still busy.

<details><summary>Hint 1</summary>

Draw the worker's loop and mark every way a job can end: it returns, it throws `InterruptedException`, it throws another `Exception`, it throws an `Error`, or it returns (or throws) after restoring the status. For each one, write down the outcome you want and whether the loop should go on. Then ask which single construct runs the clean-up on all five paths, and which of them must *not* be caught. The interrupt status is the only record of a cancel request that survives a job that caught the exception ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)): read it, do not clear it.

</details>

<details><summary>Hint 2</summary>

`start()`, `cancel()` and `awaitTermination()` are called from other threads, so the field that holds the worker's thread is shared state, and "if not started yet, start" is a check-then-act ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)). For the waiting side, look at what `join(Duration)` returns and what it does on a thread that never started ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield)). For the thread's name and numbering, look at what `Thread.ofPlatform().name(prefix, start)` gives you and whether the builder can be shared between callers.

</details>

<details><summary>Worked solution</summary>

**Approach.** The worker's loop is the code that owns the thread, so it is the one place that interprets the interrupt status. Each job runs inside one `try`/`catch`/`finally` that maps every way out to an outcome; the outcome decides whether the loop goes on. The public methods only create, interrupt and join the thread.

1. **One thread, created once.** `start()` is `synchronized`: the null check on `thread` and the assignment are one atomic step, so two concurrent calls cannot both create a thread ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)). The thread comes from a static `ThreadFactory` built by `Thread.ofPlatform().name("report-worker-", 1).daemon(false).factory()`. A `Thread.Builder` "is not thread safe", but the factory it returns "is safe for use by multiple concurrent threads", and `name(prefix, start)` appends a counter that grows with each thread created [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); `newThread` "constructs a new unstarted `Thread`" [Src: JDK 25, java.util.concurrent.ThreadFactory](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadFactory.java), so the worker can attach its uncaught-exception handler before `start()`. A second call finds `thread` set and throws the worker's own `IllegalStateException`, which names the thread and says what to do instead; the JDK's `IllegalThreadStateException` would only say that some thread was already started ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)).
2. **Cancel is one call.** `cancel()` calls `interrupt()` on the worker's thread and returns. It does not wait and does not touch the job: what happens next is the job's and the loop's decision ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)).
3. **Every job end maps to an outcome.** In `execute(job)`:
   - a normal return is `COMPLETED`, unless the status is set: the job restored it and returned early, so it is `CANCELLED`;
   - `InterruptedException` is `CANCELLED`; catching it cleared the status, so the worker restores it *before* reporting anything ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception));
   - any other `Exception` is `CANCELLED` if the status is set (a job that restored the status and wrapped the exception, or a channel closed by the interrupt), and otherwise `FAILED`, reported with the job id;
   - an `Error` is not caught.
4. **Clean-up in `finally`.** The clean-up call sits in the `finally` of that `try`, so it runs once on each of those paths, the `Error` included, and the `Error` then continues on its way. The clean-up is guarded itself: a `RuntimeException` from `cleanUp()` is reported through `failed`, a job that had completed becomes `FAILED`, and the next job still runs, because an exception escaping a `finally` would replace the outcome and end the worker.
5. **The loop decides whether to go on.** Before each job, and after a `CANCELLED` outcome, the loop returns. It returns with the status still set: nothing after the loop may clear it, so any code that inspects the thread afterwards still sees the request. A `FAILED` job does not stop the loop.
6. **An `Error` ends the thread through the handler.** It leaves `run()`, and the JVM hands the thread and the throwable to the thread's own handler, which `start()` set ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities); [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java)). The worker does not catch `Error`: an `OutOfMemoryError` or a broken invariant is not one job's problem, and carrying on would run the next statement on a JVM or a data set that is no longer sound.
7. **Waiting with a bound.** `awaitTermination(timeout)` is `join(timeout)`, which "waits for this thread to terminate for up to the given waiting duration" and returns `true` if it terminated and `false` if not [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). Its `InterruptedException` propagates: the shutdown code that waits may itself be cancelled. Before `start()`, both `cancel()` and `awaitTermination()` throw `IllegalStateException`: `join(Duration)` on an unstarted thread would throw `IllegalThreadStateException` ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield)), and there is no thread to interrupt.

```java
package dev.interview.concurrency.m11.ex1;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadFactory;

// Exercise 11.1's solution: runs a list of jobs, in order, on one named platform thread that the worker owns, and
// stops them by interruption (§4). The worker's loop is the code that owns the thread, so it is the one place
// that reads the interrupt status and decides: an InterruptedException, or a job that returns or throws with the
// status set, is CANCELLED; the status is restored before anything is reported, and no further job starts.
public final class ReportWorker {

    // A Thread.Builder is not thread safe; the factory it returns is, and it numbers the threads it creates.
    private static final ThreadFactory THREADS =
            Thread.ofPlatform().name("report-worker-", 1).daemon(false).factory();

    private final List<Job> jobs;
    private final JobListener listener;
    private final Thread.UncaughtExceptionHandler crashHandler;
    private Thread thread; // guarded by this

    public ReportWorker(List<Job> jobs, JobListener listener, Thread.UncaughtExceptionHandler crashHandler) {
        this.jobs = List.copyOf(jobs);
        this.listener = listener;
        this.crashHandler = crashHandler;
    }

    public synchronized Thread start() {
        if (thread != null) {
            throw new IllegalStateException(thread.getName() + " was already started; create a new ReportWorker");
        }
        Thread created = THREADS.newThread(this::runJobs);
        created.setUncaughtExceptionHandler(crashHandler);
        created.start();
        thread = created;
        return created;
    }

    // Asks the worker to stop; returns at once. The job in progress ends at its next blocking call or status check.
    public void cancel() {
        started().interrupt();
    }

    // true if the worker's thread has ended within the timeout, false if it is still running when the time is up.
    public boolean awaitTermination(Duration timeout) throws InterruptedException {
        return started().join(timeout);
    }

    private synchronized Thread started() {
        if (thread == null) {
            throw new IllegalStateException("the report worker has not been started");
        }
        return thread;
    }

    private void runJobs() {
        for (Job job : jobs) {
            if (cancelRequested() || runOne(job) == JobOutcome.CANCELLED) {
                return; // the status stays set: nothing below this loop may clear it
            }
        }
    }

    private JobOutcome runOne(Job job) {
        listener.started(job.id());
        JobOutcome outcome = execute(job);
        listener.finished(job.id(), outcome);
        return outcome;
    }

    // Every way out of execute() passes through the finally block once. An Error is not caught: it leaves after the
    // clean-up and reaches the thread's UncaughtExceptionHandler.
    private JobOutcome execute(Job job) {
        JobOutcome outcome = null;
        try {
            outcome = attempt(job);
        } finally {
            outcome = cleanUp(job, outcome);
        }
        return outcome;
    }

    private JobOutcome attempt(Job job) {
        try {
            job.execute();
            return cancelRequested() ? JobOutcome.CANCELLED : JobOutcome.COMPLETED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // catching it cleared the status: put it back first
            return JobOutcome.CANCELLED;
        } catch (Exception e) {
            return cancelRequested() ? JobOutcome.CANCELLED : failed(job, e);
        }
    }

    // A clean-up that throws must not take the worker down with it: the failure is reported like a job's own, a job
    // that had completed becomes FAILED, and the next job still runs. The interrupt status is not touched.
    private JobOutcome cleanUp(Job job, JobOutcome outcome) {
        try {
            job.cleanUp();
            return outcome;
        } catch (RuntimeException e) {
            listener.failed(job.id(), e);
            return outcome == JobOutcome.COMPLETED ? JobOutcome.FAILED : outcome;
        }
    }

    // A job that restored the status (and returned, or wrapped the exception) was cancelled, not completed or failed.
    private static boolean cancelRequested() {
        return Thread.currentThread().isInterrupted();
    }

    private JobOutcome failed(Job job, Exception cause) {
        listener.failed(job.id(), cause);
        return JobOutcome.FAILED;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/ReportWorker.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/ReportWorker.java)</sub>

The lab's three kinds of job, one per way of being busy. The I/O job and the queue job let `InterruptedException` from `sleep` and `take` propagate; the compute job polls the status every 1,024 rounds and throws, exactly like `PrimeCounter` in [§4](#4-interruption-cooperative-cancellation-and-interruptedexception):

```java
package dev.interview.concurrency.m11.ex1;

import java.time.Duration;

// A job that waits on a slow dependency, simulated by sleep. It propagates InterruptedException: sleep wakes at once
// when the worker is cancelled, with the status cleared, and the worker restores it.
public record SimulatedIoJob(String id, Duration latency) implements Job {

    @Override
    public void execute() throws InterruptedException {
        Thread.sleep(latency);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/SimulatedIoJob.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/SimulatedIoJob.java)</sub>

```java
package dev.interview.concurrency.m11.ex1;

import java.util.concurrent.BlockingQueue;
import java.util.function.Consumer;

// A job that waits for its input on a BlockingQueue. take() responds to interruption like sleep: it throws
// InterruptedException with the status cleared, and this job lets it propagate.
public record QueueJob(String id, BlockingQueue<String> inbox, Consumer<String> sink) implements Job {

    @Override
    public void execute() throws InterruptedException {
        sink.accept(inbox.take());
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/QueueJob.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/QueueJob.java)</sub>

```java
package dev.interview.concurrency.m11.ex1;

import java.util.function.LongConsumer;

// A CPU-bound job. Nothing interrupts code that computes, so the loop asks every 1,024 rounds and, when asked to stop,
// throws InterruptedException after Thread.interrupted() has cleared the status (the convention of M11 §4).
public record ChecksumJob(String id, long rounds, LongConsumer result) implements Job {

    private static final long POLL_MASK = 1023;

    @Override
    public void execute() throws InterruptedException {
        long checksum = 17;
        for (long round = 0; round < rounds; round++) {
            if ((round & POLL_MASK) == 0 && Thread.interrupted()) {
                throw new InterruptedException(id + " cancelled after " + round + " rounds");
            }
            checksum = 31 * checksum + (round ^ (round >>> 7));
        }
        result.accept(checksum);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/ChecksumJob.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex1/ChecksumJob.java)</sub>

The test of criterion 3 runs three kinds of job that each meet the interrupt inside a one-hour `sleep`: the I/O job above, which propagates; one that restores the status and returns (code written against an interface that cannot declare the exception); and one that restores the status and wraps the exception in an `IllegalStateException`, like the adapter in [05 §9](05-java-lambdas-streams-optional.md#9-checked-exceptions-and-resources-in-lambdas-and-streams). The listener records the thread's interrupt status at the moment the worker reports the job finished:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/ReportWorkerTest.java
    @ParameterizedTest(name = "[{index}] job {0}")
    @MethodSource("cooperativeJobs")
    @DisplayName("Ex11.1 · (3) a cancelled job is recorded CANCELLED, never FAILED, with the status still set,"
            + " whether it propagates, restores and returns, or restores and wraps")
    void cancellationIsNeverSwallowed(Function<String, Job> cooperativeJob) throws InterruptedException {
        Thread thread = start(cooperativeJob.apply("job"), TestJobs.quick("next"));
        ThreadStates.awaitState(thread, Thread.State.TIMED_WAITING);

        worker.cancel();

        assertThat(worker.awaitTermination(BOUND)).isTrue();
        assertThat(listener.events()).containsExactly("started job", "job CANCELLED");
        assertThat(listener.failures()).isEmpty();
        assertThat(listener.interruptedWhenFinished("job")).isTrue();
    }
```

**How each criterion is met.**
- (1) `start()` checks and sets `thread` under the worker's lock and throws its own `IllegalStateException` on the second call. `startCreatesOneNamedThread` takes the set of live `report-worker-` threads before `start()` and asserts that exactly one new thread appears, named `report-worker-<digits>`, not a daemon, not virtual; a second `start()` throws `IllegalStateException` (exactly that class) with the message `report-worker-<n> was already started; create a new ReportWorker` and adds no thread; after the worker ended, `start()` still throws. `eachWorkerGetsItsOwnNumber` asserts that a second worker's number is larger [Lab: ReportWorkerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/ReportWorkerTest.java).
- (2) `cancelEndsTheWorkerWhateverTheJobDoes` runs once per kind of job (the one-hour `sleep`, `take()` on an empty queue, a checksum over `Long.MAX_VALUE` rounds): it waits until the listener reports the job started, cancels, and asserts that `awaitTermination(2 s)` returns `true`, that less than 2 s passed, and that the events are exactly `started busy`, `busy CANCELLED`. `blockingJobsAreBlockedWhenCancelled` makes sure the interrupt really meets a blocked thread, by waiting for `TIMED_WAITING` (the `sleep`) and `WAITING` (the `take`) before cancelling, and `computeJobFinishesWhenLeftAlone` shows the compute job completes when nobody cancels it [Lab: ReportWorkerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/ReportWorkerTest.java).
- (3) `cancellationIsNeverSwallowed` (above) asserts, for each of the three kinds of job, the events `started job`, `job CANCELLED`, no failure reported, the status `true` when the worker reported the job, and the next job never started. `swallowingJobHidesTheRequest` shows the limit of the criterion: a job that swallows the interrupt is recorded `COMPLETED` and the next job runs, because the worker can only act on a status the job left set [Lab: ReportWorkerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/ReportWorkerTest.java).
- (4) `cleanUpRunsOncePerStartedJob` (20 repetitions) runs a job that completes, one that fails, one blocked in `take()` that is cancelled, and one that never starts, each wrapped in `CountingJob`, a Decorator that counts `cleanUp()` calls; it asserts the counts 1, 1, 1, 0 and the exact event sequence. `cleanUpRunsOnceWhenCancelRaces` (20 repetitions) cancels four short compute jobs right after `start()`, so the interrupt lands before, during or between jobs, and asserts the permitted outcomes only: every job the listener saw start was cleaned up once, every other job zero times, and none is `FAILED` [Lab: ReportWorkerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/ReportWorkerTest.java).
- (5) `failureIsReportedAndTheWorkerContinues` asserts that the `IOException` of job `r-2` reaches `failed("r-2", cause)` (the same instance), that `r-3` runs and completes after it, and that the handler received nothing. `errorEndsTheWorker` asserts that an `AssertionError` thrown by `r-2` reaches the `UncaughtExceptionHandler` with the worker's own thread, that `r-2` was cleaned up once, that `r-3` never started, and that the listener reported no failure. `throwingCleanUpIsReportedAndTheWorkerContinues` asserts that an `IllegalStateException` from `r-1`'s `cleanUp()` reaches `failed("r-1", cause)`, that `r-1` is reported `FAILED`, and that `r-2` runs and completes [Lab: ReportWorkerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/ReportWorkerTest.java).
- (6) `awaitTerminationIsBounded` asserts that, with the worker in a one-hour `sleep`, `awaitTermination(200 ms)` returns `false` after at least 200 ms and less than 2 s, and that after `cancel()` `awaitTermination(2 s)` returns `true`. `notStartedWorkerRefusesToWait` asserts that both methods throw `IllegalStateException` before `start()` instead of waiting [Lab: ReportWorkerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/ReportWorkerTest.java).

Every test also stops its worker in an `@AfterEach` (cancel, then a bounded wait that must return `true`), so no test leaves a user thread behind for the next one. The whole class (56 test runs with the repetitions) was green in 3 of 3 runs (2026-12-20, JDK 25.0.5.1; the clean-up test added 2026-12-22, in 3 of 3 runs).

**Alternative approach:** submit the jobs to `Executors.newSingleThreadExecutor(factory)` with the same named, non-daemon factory, cancel with `shutdownNow()` (which interrupts the running task and returns the list of tasks "that were awaiting execution") and wait with `awaitTermination(timeout, unit)` [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java); a single job can be cancelled with `Future.cancel(true)`, which asks that "the thread executing this task should be interrupted" [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java). The job-level code (the `try`/`catch`/`finally` that maps outcomes) stays the same; it moves into a task wrapper. **Trade-offs:** the executor gives queueing, a list of unstarted work on cancel and reuse of the thread, and it is what production code should use ([13](13-concurrency-executors-and-completablefuture.md)). It also changes two behaviors this exercise is about: an `Error` thrown by a task submitted with `submit()` is caught by `FutureTask.run` (`catch (Throwable ex)` → `setException`) and stored in its `Future`, so it never reaches the thread's handler [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java), and a pool's worker clears a task's leftover interrupt status before it runs the next task unless the pool is stopping [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java), so the "status still set at the end" evidence of criterion 3 belongs to the task, not to the thread ([06 §5](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions) has the `execute` vs `submit` difference). The hand-written worker shows the mechanism the executor hides.

A second design choice is visible in criterion 3: a job that returns normally while the status is set counts as `CANCELLED`. The worker cannot tell "finished, and then the cancel arrived" from "stopped early and restored the status", because both leave a normal return and a set status. Recording `CANCELLED` errs on the safe side: an operator re-runs a statement that may have been complete, rather than trusting one that may be half-written. A job whose partial result is dangerous should say so explicitly, by throwing.

**Interviewer follow-ups.**
- *"Why not a `volatile boolean cancelled` that the jobs check?"* A flag reaches only code that reads it. A job asleep in `sleep` or parked in `take()` does not read anything until it wakes, so it would wait out its full sleep or block forever on an empty queue; `interrupt()` wakes both at once ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)). The flag is still useful *next to* the interrupt when the worker must pass a reason ("cancelled by operator 42"); the interrupt itself is a happens-before edge, so a reason written to a plain field before `interrupt()` is visible to the worker once it sees the interrupt ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception), [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)).
- *"Now one job reads from a classic `java.net.Socket`. Does `cancel()` still work?"* Not on a platform thread: an interrupt does not unblock a classic socket read ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)). Give such jobs a way to abort their resource, for example an optional `abort()` method on `Job` that `cancel()` calls after `interrupt()`, which closes the socket the way `SocketLineReader.cancel()` does in [§4](#4-interruption-cooperative-cancellation-and-interruptedexception); the read then fails with an `IOException`, which the worker sees with the status set and records as `CANCELLED`. `abort()` runs on the canceller's thread, so it must be safe to call concurrently with the job. Set a read timeout as well, so a silent peer cannot hold the worker even without a cancel.
- *"Why is the worker's thread not a daemon? It would never block JVM shutdown."* That is the problem: a JVM whose other user threads end would exit in the middle of a statement, and a daemon thread that is still running when the JVM terminates stops without running its `finally` blocks ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). Making it a user thread puts the decision where it belongs: shutdown code calls `cancel()` and then `awaitTermination` with a bound, and decides what to do if it returns `false`.
- *"`awaitTermination` returned `false` during shutdown. Now what?"* The worker ignored the interrupt (a job that swallowed it, or a non-interruptible call). Take a thread dump to see where `report-worker-<n>` is stuck ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), log it, and let the process exit if it must; the dump usually shows a `catch` that logs and goes back to sleep ([Q11.10](#q11-10)). Fix the job; do not reach for a forced stop, which Java no longer has ([§4](#4-interruption-cooperative-cancellation-and-interruptedexception)).

**Tests:** [ReportWorkerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/ReportWorkerTest.java) (criteria 1 to 6), with the test-side helpers [RecordingListener](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/RecordingListener.java), [CountingJob](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/CountingJob.java), [CapturingHandler](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/CapturingHandler.java) and [TestJobs](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex1/TestJobs.java).

</details>


<a id="ex11-2"></a>
### Exercise 11.2 · A bounded buffer with `wait` and `notifyAll`

**Problem.** The payment service of [§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups) hands payments from request threads to a few background workers. The hand-off needs a *bounded* buffer: when the workers fall behind, request threads must wait (or give up after a timeout and answer "try again later") instead of filling the heap, and idle workers must sleep until there is work, not spin and not poll with `sleep`. The team also has a shutdown sequence that interrupts every worker, so a thread blocked on the buffer must stop waiting when it is interrupted, without leaving the buffer half-changed. Write `BoundedBuffer<T>`, a fixed-capacity first-in, first-out buffer, against this contract:

```java
package dev.interview.concurrency.m11.ex2;

import java.time.Duration;
import java.util.Optional;

// The contract of Exercise 11.2: a fixed-capacity FIFO buffer between producer and consumer threads. put and take
// wait as long as they must; offer and poll wait at most the timeout. Every waiting method throws
// InterruptedException, and a call that throws it has not changed the buffer. Null items are refused.
public interface BlockingBuffer<T> {

    void put(T item) throws InterruptedException;

    // true if the item was added within the timeout, false if the buffer stayed full until the time was up.
    boolean offer(T item, Duration timeout) throws InterruptedException;

    T take() throws InterruptedException;

    // The head item if one arrived within the timeout, empty if the buffer stayed empty until the time was up.
    Optional<T> poll(Duration timeout) throws InterruptedException;

    int size();

    boolean isEmpty();

    int capacity();
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex2/BlockingBuffer.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex2/BlockingBuffer.java)</sub>

**Constraints.** Java 25. The class is built on one private lock object's monitor with `synchronized`, `wait` and `notifyAll` only ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy), [§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)): no type from `java.util.concurrent` or its subpackages (no `BlockingQueue`, `ReentrantLock`, `Condition`, `TimeUnit`, atomics), no `synchronized` methods (outside code must not be able to lock or notify the buffer's monitor), and no `Thread.sleep` or spinning. Storage from `java.util` (an `ArrayDeque` or an array used as a ring) is fine. The tests may not sleep to wait for a thread: they wait for a state with a deadline (`ThreadStates`), and every timing assertion is a bound.

**Acceptance criteria.**
- [ ] (1) `put` blocks while the buffer is full and `take` while it is empty: the blocked thread reports `WAITING`, and it completes as soon as a `take` (or a `put`) makes room (or an item).
- [ ] (2) With 4 producers and 4 consumers moving 10,000 distinct items through a buffer of capacity 4, every item is taken exactly once (the multiset of items taken equals the multiset put), in every one of 20 repetitions.
- [ ] (3) `offer(item, timeout)` returns `false`, and `poll(timeout)` returns an empty `Optional`, no earlier than the timeout and well within a bound when the buffer stays full (empty); a thread blocked in `put` (`take`) at the same time stays `WAITING` and is served by the next `take` (`put`). Both succeed at once when they can, and as soon as room or an item arrives while they wait.
- [ ] (4) A `put`, `take`, `offer` or `poll` that is blocked when its thread is interrupted throws `InterruptedException` and leaves the buffer unchanged: the producer's item never enters it, and the item a consumer would have taken stays for the next one. A caller whose interrupt status is already set is refused the same way, even when it would not have to wait.
- [ ] (5) `size()` and `isEmpty()` are consistent under concurrent use: under 4 producers and 4 consumers, `size()` never reads below 0 or above the capacity; with only producers running, successive reads of `size()` never decrease and `isEmpty()` never goes back to `true`, and with only consumers the reverse.
- [ ] (6) A waiter woken while its condition is still false (by a spurious wake-up, or by a `notifyAll` meant for other threads) re-tests it and waits again: the buffer is never taken from while empty or filled past its capacity. The class is built on one private monitor and uses `notifyAll`, never `notify` (a source and reflection check), and the written answer explains why `while` and `notifyAll` are required here and when `notify` would be enough.

<details><summary>Hint 1</summary>

Write the two conditions down: producers wait for "not full", consumers for "not empty". Both kinds of thread wait in the *same* wait set, because a monitor has exactly one ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)). Ask what that means for the thread a `notify` would pick, and what a thread must do when it returns from `wait` and finds that its own condition is still false. The section's `GuardedBuffer` is a good start for `put` and `take`; the work of this exercise is in the timed methods, the interrupt guarantees, and the argument.

</details>

<details><summary>Hint 2</summary>

`wait` returns `void`, so a timed wait cannot tell you whether it timed out. Compute a deadline once, and on every pass through the loop test the *condition* first and the clock second: room that appears just as the time runs out should still be used. The remaining time must never become `wait(0)`, which waits forever; look at how `wait(long, int)` handles a partial millisecond. For interruption, list every point at which the buffer changes and check that none of them can run in a call that ends with `InterruptedException`.

</details>

<details><summary>Worked solution</summary>

**Approach.** One private `Object` guards an `ArrayDeque` and an immutable capacity. Every public method that touches the deque holds that object's monitor for its whole duration, so a check and the change that depends on it form one atomic step ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write), [§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)). Each blocking method is a guarded block: a `while` loop that tests its own condition and waits while it is false; the change is made only after the loop, and every change wakes every waiter.

1. **Refuse an interrupted caller first.** Inside the `synchronized` block, before anything else, `refuseIfInterrupted()` calls `Thread.interrupted()` and throws `InterruptedException` if the status was set. This is the JDK's own convention: `ArrayBlockingQueue.put` starts with `lock.lockInterruptibly()` [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java), which throws if the thread "has its interrupted status set on entry to this method", clearing the status [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java). Without the check, a `put` on a buffer with room would succeed for a thread that shutdown already asked to stop, and `wait` would notice the interrupt only on calls that happen to block.
2. **Wait in a loop, change after it.** `put` waits `while (items.size() == capacity)` and `take` `while (items.isEmpty())`. `wait` releases the monitor while the thread waits and takes it back before returning ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)); the loop then re-tests, so the code after the loop runs only when the condition holds *and* the thread owns the monitor.
3. **Interruption cannot leave a half-change.** The only statements that change the deque, `insert` and `remove`, come after the loop. An `InterruptedException` from `wait` is thrown inside the loop, after the monitor has been re-acquired [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1), so it leaves the method before either runs, and `synchronized` releases the monitor on the way out.
4. **Timed waits: the condition first, then the clock.** `offer` and `poll` compute `deadline = System.nanoTime() + timeout.toNanos()` once, before taking the lock. In the loop, the condition is tested first, and only if it is still false does `waitUntil(deadline)` look at the clock: it returns `false`, without waiting, once the deadline has passed, and otherwise waits for the time left. A wake-up that finds the condition still false waits again for what is left, never the full timeout. `ArrayBlockingQueue.offer` and `poll` use the same order [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java). A zero or negative timeout means "do not wait", as in `ArrayBlockingQueue`.
5. **Never `wait(0)`.** The time left is passed as `wait(millis, nanos)`. In JDK 25 that method adds one millisecond when `nanos > 0` before it calls `wait(timeoutMillis)` [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java), so 0.4 ms left becomes a 1 ms wait, not `wait(0)`, which would wait until notified. It also uses only `java.lang` and `java.time`: `TimeUnit` is in `java.util.concurrent`.
6. **Every change calls `notifyAll`.** `insert` adds at the tail and `remove` takes from the head, and both call `lock.notifyAll()`. Producers and consumers share the monitor's one wait set, so the threads this change enables may not be the ones a `notify` would pick (the argument is below).
7. **Readers take the lock too.** `size()` and `isEmpty()` read under the same monitor, so each read sees every `put` and `take` that finished before it ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)), and `ArrayDeque`, which is not thread-safe, is never read while another thread is changing it. `capacity` is a `final` field set in the constructor and never changes, so it needs no lock.

```java
package dev.interview.concurrency.m11.ex2;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Optional;

// Exercise 11.2's solution: a bounded FIFO buffer built only on one private object's monitor (§6, §7). Producers
// wait for "not full" and consumers for "not empty" in the same wait set, so every wait sits in a while loop that
// re-tests its own condition, and every change of state calls notifyAll: a notify could wake a thread of the wrong
// kind and strand the one that could proceed. A caller whose interrupt status is set, or who is interrupted while it
// waits, gets InterruptedException and leaves the buffer as it was.
public final class BoundedBuffer<T> implements BlockingBuffer<T> {

    private static final long NANOS_PER_MILLI = 1_000_000;

    private final Object lock = new Object();
    private final ArrayDeque<T> items; // guarded by lock
    private final int capacity;

    public BoundedBuffer(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1: " + capacity);
        }
        this.capacity = capacity;
        this.items = new ArrayDeque<>(capacity);
    }

    @Override
    public void put(T item) throws InterruptedException {
        Objects.requireNonNull(item, "item");
        synchronized (lock) {
            refuseIfInterrupted();
            while (items.size() == capacity) { // full: wait for a take
                lock.wait();
            }
            insert(item);
        }
    }

    @Override
    public boolean offer(T item, Duration timeout) throws InterruptedException {
        Objects.requireNonNull(item, "item");
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (lock) {
            refuseIfInterrupted();
            while (items.size() == capacity) { // the condition first: space that arrived just in time is used
                if (!waitUntil(deadline)) {
                    return false;
                }
            }
            insert(item);
            return true;
        }
    }

    @Override
    public T take() throws InterruptedException {
        synchronized (lock) {
            refuseIfInterrupted();
            while (items.isEmpty()) { // empty: wait for a put
                lock.wait();
            }
            return remove();
        }
    }

    @Override
    public Optional<T> poll(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (lock) {
            refuseIfInterrupted();
            while (items.isEmpty()) {
                if (!waitUntil(deadline)) {
                    return Optional.empty();
                }
            }
            return Optional.of(remove());
        }
    }

    @Override
    public int size() {
        synchronized (lock) {
            return items.size();
        }
    }

    @Override
    public boolean isEmpty() {
        synchronized (lock) {
            return items.isEmpty();
        }
    }

    @Override
    public int capacity() {
        return capacity;
    }

    // Call only while holding lock. Waits until notified, woken for another reason, or the deadline; returns false,
    // without waiting, once the deadline has passed. The caller's loop re-tests its condition after every return.
    private boolean waitUntil(long deadline) throws InterruptedException {
        long leftNanos = deadline - System.nanoTime();
        if (leftNanos <= 0) {
            return false;
        }
        // wait(millis, nanos) rounds a partial millisecond up, so this never becomes wait(0), which means "forever".
        lock.wait(leftNanos / NANOS_PER_MILLI, (int) (leftNanos % NANOS_PER_MILLI));
        return true;
    }

    // Call only while holding lock.
    private void insert(T item) {
        items.addLast(item);
        lock.notifyAll(); // the buffer is no longer empty: wake every waiter, each re-tests its own condition
    }

    // Call only while holding lock.
    private T remove() {
        T item = items.removeFirst();
        lock.notifyAll(); // the buffer is no longer full
        return item;
    }

    // The convention of the JDK's blocking methods: a caller that is already interrupted is refused before anything
    // changes, even when it would not have to wait. Thread.interrupted() clears the status the exception now carries.
    private static void refuseIfInterrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("interrupted before the buffer operation");
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex2/BoundedBuffer.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex2/BoundedBuffer.java)</sub>

**Why `while` and `notifyAll`, and when `notify` would be enough (criterion 6).** The loop is needed for three reasons, and only the rarest is the spurious wake-up:
- **`notifyAll` wakes the wrong kind of thread.** A `put` wakes every waiter, producers included. A producer that wakes on a buffer that is still full has to wait again; with `if`, it would add its item and over-fill the buffer.
- **A newcomer can barge in.** Between the `notifyAll` and the moment a woken consumer gets the monitor back, another consumer that was never waiting can enter `take`, find the item and remove it; the woken consumer then finds the buffer empty. A woken thread "enjoys no reliable privilege" in the race for the monitor [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java). With `if`, it would call `removeFirst()` on an empty deque: [Q11.18](#q11-18) is that bug.
- **Spurious wake-ups are allowed.** The JLS permits a thread to leave a wait set "without explicit instructions to do so", and says this "necessitates the Java coding practice of using `wait` only within loops" [Doc: JLS 25 §17.2.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.1).

`notifyAll` is needed because a `notify` can strand a thread. Take a buffer of capacity 1 with two consumers, C1 and C2, waiting on it while it is empty. A producer P1 puts an item and its `notify` picks C1. Before C1 gets the monitor, a producer P2 calls `put`, finds the buffer full and waits. C1 takes the item, and its `notify` picks one thread from the wait set, which now holds C2 and P2. "There is no guarantee about which thread in the wait set is selected" [Doc: JLS 25 §17.2.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.2.2): if it is C2, C2 finds the buffer empty and waits again, and the notification is spent. C1 loops back to `take` and waits too. Now P2 waits for room in an empty buffer, C1 and C2 wait for an item that only P2 holds, and no thread is running that could notify any of them: a hang with every thread `WAITING`, no deadlock cycle and no CPU in use ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups) has HotSpot's own name for it, a lost wake-up). With `notifyAll`, C1's `take` wakes both C2 and P2, and P2 proceeds.

`notify` would be enough when every thread in the wait set can use the notification, and one notification enables at most one of them ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups) lists the conditions). For this buffer that holds in two cases:
- **Exactly one producer thread and one consumer thread.** A producer waits only while the buffer is full and a consumer only while it is empty, and with a capacity of at least 1 the buffer cannot be both. Every change happens under the monitor and notifies the only waiter, so at most one thread is ever in the wait set, and it is always the kind the change enables. The argument breaks the day someone adds a second consumer (a retry worker, a monitoring thread that drains the buffer), and nothing in the code shows that it depended on the thread count, which is why the solution does not rely on it.
- **One wait set per condition.** With separate wait sets for "not full" and "not empty", each holds one kind of thread, so waking exactly one of the right kind is correct, and cheaper than waking everyone. A monitor cannot do that; `Condition` objects can, which is the alternative below.

**How each criterion is met.** Every test except the source check runs against both `BoundedBuffer` and the alternative `ConditionBoundedBuffer`; the helper `Attempt` runs one buffer call on its own daemon thread and keeps its result or exception [Lab: Attempt](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex2/Attempt.java).
- (1) `putWaitsWhileFull` fills a buffer of capacity 2, starts a `put` that must report `WAITING` while the size stays 2, then takes one item: the `put` completes and the buffer holds the remaining item and the new one, in order. `takeWaitsWhileEmpty` waits for a `take` on an empty buffer to report `WAITING` and asserts it returns the next item put [Lab: BoundedBufferTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex2/BoundedBufferTest.java).
- (2) `everyItemIsTakenExactlyOnce` runs 20 times per implementation: 4 producers put 2,500 distinct strings each through a buffer of capacity 4, released together by a `CountDownLatch`, and 4 consumers take 2,500 each. The test asserts that the items taken equal the items put as a multiset (`containsExactlyInAnyOrderElementsOf`: none lost, none twice) and that the buffer ends empty [Lab: BoundedBufferTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex2/BoundedBufferTest.java).
- (3) `timedOfferGivesUpWithoutDisturbingABlockedProducer` blocks a producer in `put` on a full buffer, then calls `offer` with a 200 ms timeout: it returns `false` after at least 200 ms and less than 2 s, the producer is still `WAITING`, the size is still 1, and after one `take` the producer's item, not the offered one, is in the buffer. `timedPollGivesUpWithoutDisturbingABlockedConsumer` is the mirror image for `poll` and `take`. `timedCallsSucceedAsSoonAsTheyCan` checks the immediate cases with a zero timeout, then a one-minute `offer` and `poll` that report `TIMED_WAITING` and return as soon as a `take` or a `put` makes them possible [Lab: BoundedBufferTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex2/BoundedBufferTest.java).
- (4) `interruptedPutLeavesTheBufferUnchanged` interrupts a `put` blocked on a full buffer: it throws `InterruptedException` and the buffer holds only its original item. `interruptedTakeLeavesTheBufferUnchanged` interrupts a blocked `take` and a blocked one-minute `poll`: both throw, and the next item put is still there for the test to take. `alreadyInterruptedCallerChangesNothing` sets the test thread's own status before each of the four methods, on a buffer where none of them would wait: each throws `InterruptedException`, the status is clear afterwards, and the buffer is unchanged [Lab: BoundedBufferTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex2/BoundedBufferTest.java).
- (5) `sizeStaysWithinBounds` samples `size()` and `isEmpty()` from the test thread while 4 producers and 4 consumers move 10,000 items through a buffer of capacity 4, and asserts every sampled size lies between 0 and 4. `sizeAndIsEmptyMoveOneWayWithOneKindOfThread` lets 4 producers fill a buffer of capacity 64 and asserts that successive samples of `size()` never decrease and `isEmpty()` never returns to `true`; then 4 consumers empty it, with the reverse assertions. One sampling thread makes these invariants valid: each read takes the buffer's lock, so successive reads see the buffer's states in order ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)) [Lab: BoundedBufferTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex2/BoundedBufferTest.java).
- (6) `wokenConsumerWaitsAgainWhileEmpty` and `wokenProducerWaitsAgainWhileFull` produce a wake-up that changes nothing: the test reads the private `lock` field by reflection and calls `notifyAll()` on it (for the alternative, `signalAll()` on both conditions). It then waits until the waiter has been in a waiting state once more, which `ThreadInfo.getWaitedCount()` shows: it counts "the number of times that a thread has been in the `WAITING` or `TIMED_WAITING` state" [Src: JDK 25, java.lang.management.ThreadInfo](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.management/share/classes/java/lang/management/ThreadInfo.java). The waiter must still be waiting, the full buffer must still hold one item, and the next `take` or `put` must serve the waiter. In the lab, replacing the two untimed `while` loops of `BoundedBuffer` with `if` made both tests fail for `BoundedBuffer` and pass for the untouched alternative (observed 2026-12-21, one run, JDK 25.0.5.1). `solutionUsesOnlyOnePrivateMonitor` reads the solution's source and asserts that it never mentions `java.util.concurrent` or `synchronized (this)` and never calls `notify(`, and by reflection that `lock` is a `private final Object`, no field's type comes from `java.util.concurrent` and no method is `synchronized` [Lab: BoundedBufferTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex2/BoundedBufferTest.java).

The test of the consumer half of criterion 6:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex2/BoundedBufferTest.java
    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.2 · (6) a consumer woken while the buffer is still empty re-tests, waits again, and takes"
            + " the next item")
    void wokenConsumerWaitsAgainWhileEmpty(Implementation impl) throws Exception {
        BlockingBuffer<String> buffer = impl.withCapacity(1);
        Attempt<String> consumer = Attempt.start("ex2-consumer", buffer::take);
        ThreadStates.awaitState(consumer.thread(), Thread.State.WAITING);
        long waitsBefore = waitedCount(consumer.thread());

        impl.wakeAllWaiters().accept(buffer);
        awaitWaitingAgain(consumer, waitsBefore);

        assertThat(consumer.isDone())
                .as("the woken consumer went back to waiting")
                .isFalse();
        buffer.put("x");
        assertThat(consumer.await()).isEqualTo("x");
        assertThat(buffer.isEmpty()).isTrue();
    }

    private static void notifyAllOnTheMonitor(BlockingBuffer<?> buffer) {
        Object lock = field(buffer, "lock");
        synchronized (lock) {
            lock.notifyAll();
        }
    }
```

The whole class (65 test runs: 14 test methods, 13 of them once per implementation and criterion 2's twenty times each) was green in 3 of 3 runs (2026-12-21, JDK 25.0.5.1).

**Alternative approach:** a `ReentrantLock` with two `Condition`s, `notFull` and `notEmpty`, which is how `ArrayBlockingQueue` is built [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java). A `Condition` "factors out the `Object` monitor methods" into separate objects, "to give the effect of having multiple wait-sets per object" [Src: JDK 25, java.util.concurrent.locks.Condition](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/Condition.java), so producers wait in one set and consumers in the other, and `signal()` ("wakes up one waiting thread") wakes one of the kind the change enables. The loops stay: a `Condition` also permits spurious wake-ups and should "always be waited upon in a loop" [Src: JDK 25, java.util.concurrent.locks.Condition](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/Condition.java), and a barging thread can still take the item first. `awaitNanos` returns the time left, so the timed loop needs no clock of its own, and `lockInterruptibly()` gives the "already interrupted" refusal for free. The same tests pass against it [Lab: BoundedBufferTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex2/BoundedBufferTest.java).

```java
package dev.interview.concurrency.m11.ex2;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

// Exercise 11.2's alternative: the same buffer on a ReentrantLock with two Conditions, the design of
// ArrayBlockingQueue (module 12). Producers wait in notFull's wait set and consumers in notEmpty's, so one signal()
// wakes exactly one thread of the kind that can use the change. The loops stay: a Condition also permits spurious
// wake-ups, and a newcomer can take the slot or item before the signalled thread gets the lock back.
public final class ConditionBoundedBuffer<T> implements BlockingBuffer<T> {

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition notEmpty = lock.newCondition();
    private final Condition notFull = lock.newCondition();
    private final ArrayDeque<T> items; // guarded by lock
    private final int capacity;

    public ConditionBoundedBuffer(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1: " + capacity);
        }
        this.capacity = capacity;
        this.items = new ArrayDeque<>(capacity);
    }

    @Override
    public void put(T item) throws InterruptedException {
        Objects.requireNonNull(item, "item");
        lock.lockInterruptibly(); // throws, status cleared, if the caller is already interrupted
        try {
            while (items.size() == capacity) {
                notFull.await();
            }
            insert(item);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean offer(T item, Duration timeout) throws InterruptedException {
        Objects.requireNonNull(item, "item");
        long nanos = timeout.toNanos();
        lock.lockInterruptibly();
        try {
            while (items.size() == capacity) {
                if (nanos <= 0) {
                    return false;
                }
                nanos = notFull.awaitNanos(nanos); // returns the time left, so the loop needs no clock of its own
            }
            insert(item);
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public T take() throws InterruptedException {
        lock.lockInterruptibly();
        try {
            while (items.isEmpty()) {
                notEmpty.await();
            }
            return remove();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<T> poll(Duration timeout) throws InterruptedException {
        long nanos = timeout.toNanos();
        lock.lockInterruptibly();
        try {
            while (items.isEmpty()) {
                if (nanos <= 0) {
                    return Optional.empty();
                }
                nanos = notEmpty.awaitNanos(nanos);
            }
            return Optional.of(remove());
        } finally {
            lock.unlock();
        }
    }

    @Override
    public int size() {
        lock.lock();
        try {
            return items.size();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean isEmpty() {
        return size() == 0;
    }

    @Override
    public int capacity() {
        return capacity;
    }

    // Call only while holding lock. One item enables at most one consumer, and every notEmpty waiter is a consumer.
    private void insert(T item) {
        items.addLast(item);
        notEmpty.signal();
    }

    // Call only while holding lock. One free slot enables at most one producer.
    private T remove() {
        T item = items.removeFirst();
        notFull.signal();
        return item;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex2/ConditionBoundedBuffer.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex2/ConditionBoundedBuffer.java)</sub>

**Trade-offs:** the `Condition` version wakes one thread per change instead of all of them, which matters when dozens of threads wait on one buffer: with `notifyAll`, every `put` wakes every waiting producer only for it to go back to sleep, the herd of [§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)'s failure modes. It also gives timed and interruptible lock acquisition and an optional fair ordering ([12 § 1](12-concurrency-locks-atomics-collections.md#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)). The price is the `try`/`finally` around every `unlock()`, which `synchronized` writes for you, and a correctness argument that now leans on the library: `signal()` is safe here only because a `Condition` implementation that lets an interrupt win over a signal "must ensure that the signal is redirected to another waiting thread, if there is one" [Src: JDK 25, java.util.concurrent.locks.Condition](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/Condition.java). In application code, neither: use `ArrayBlockingQueue` or `LinkedBlockingQueue`, whose `put`, `offer`, `take` and `poll` are this exercise, written and tested by the JDK ([12 § 10](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)). The hand-written monitor version is for understanding what they do, and for interviews.

**Interviewer follow-ups.**
- *"Producers are done for the day. How do consumers blocked in `take()` find out?"* Add state, not a signal. A `closed` flag guarded by the same lock; `close()` sets it and calls `notifyAll()`; `take` waits `while (items.isEmpty() && !closed)` and, after the loop, returns the next item if there is one, otherwise reports "closed" (an empty `Optional`, or an exception). Because consumers wait for a condition on state, a consumer that arrives after `close()` sees the flag and never waits; one that waited for a notification would wait forever ([§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)). `put` after `close()` should throw. The alternative is a *poison pill*, one marker item per consumer, which needs no new state but requires knowing how many consumers there are.
- *"Why does `size()` take the lock? Reading an `int` is atomic."* Atomicity is not the problem; visibility and consistency are. Without the lock, no happens-before edge orders the reader after the last `put` or `take`, so it may see a stale value ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)); and `ArrayDeque.size()` reads fields that another thread is changing in the middle of an `addLast`, on a class that is not thread-safe. The criterion 5 tests rely on the lock: each read is ordered after the changes before it.
- *"The service now runs its workers on virtual threads. Does this buffer still work?"* Yes, and since Java 24 it no longer costs a carrier thread: `Object.wait()` unmounts a waiting virtual thread instead of pinning it [Changed in Java 24: JEP 491] [Doc: JEP 491](https://openjdk.org/jeps/491). On Java 21 to 23 each virtual thread waiting in `wait` held its carrier, and JEP 491 records that "the maintainers of many libraries have modified their code to use java.util.concurrent locks" for that reason; with pinning gone, it says, the choice between `synchronized` and those locks can be made "based solely upon which best solves the problem at hand" [Doc: JEP 491](https://openjdk.org/jeps/491). [14](14-concurrency-virtual-threads.md) has the details.
- *"Two consumers must take items in the order they asked."* Neither version guarantees it. Which woken thread gets the monitor first is not specified [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java), and a barging newcomer can beat both. The items leave in FIFO order; the threads are served in no promised order. Where fairness matters, a `ReentrantLock` created with `fair = true` (as `new ArrayBlockingQueue<>(capacity, true)` does) orders lock acquisition; the Javadoc warns that programs using fair locks under many threads "may display lower overall throughput" [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java) ([Q12.04](12-concurrency-locks-atomics-collections.md#q12-04)).

**Tests:** [BoundedBufferTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex2/BoundedBufferTest.java) (criteria 1 to 6, against both implementations), with the test-side helper [Attempt](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex2/Attempt.java).

</details>


<a id="ex11-3"></a>
### Exercise 11.3 · Safe lazy initialization and configuration reload

**Problem.** The pricing service of [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before) to [§10](#10-safe-publication-final-fields-and-double-checked-locking) has two more pieces of shared state, and both have caused incidents.
- **A tax table built on first use.** Loading it reads a large file, so it is built lazily, the first time a request needs it. The current code is the broken double-checked locking of [§10](#10-safe-publication-final-fields-and-double-checked-locking), copied into four services. The team wants one reusable `Lazy<T>` built from a `Supplier<T>`, with three rules that `LazyValue` in §10 does not meet: when the load fails (the file is missing during a deploy), the caller must see the failure and a later call must try again, not get a cached error or a `null`; the load must never run twice at the same time, because it holds a large buffer; and some suppliers legitimately return `null` ("no tax table for this region"), which must be cached like any other value instead of re-running the load on every call.
- **A configuration that is reloaded while it is read.** Today the configuration is one mutable object whose fields the reload job sets one by one (pool size, then timeout, then feature flags), while request threads read them. After a reload that raised the pool size and turned on a feature together, a request was seen using the new feature with the old pool size. The team wants each reload to replace the whole configuration at once, so that every request works with one consistent configuration, with no lock on the read path, and a reload that fails to parse must leave the previous configuration in force.

Write `Lazy<T> implements Supplier<T>`, an immutable `Config` record, and `ConfigHolder` with `Config current()` and `Config reload(Map<String, String> properties)`.

**Constraints.** Java 25. Use only what this module teaches: `synchronized`, `volatile`, `final` fields and immutable objects ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy), [§9](#9-volatile-visibility-and-ordering-without-atomicity), [§10](#10-safe-publication-final-fields-and-double-checked-locking)). No type from `java.util.concurrent` or its subpackages in the solution (no `AtomicReference`, `ReentrantLock`, `ConcurrentHashMap.computeIfAbsent`, `FutureTask`); those are module [12](12-concurrency-locks-atomics-collections.md)'s answers to the same problem. `Lazy` must not lock on its fast path once the value exists, and readers of `ConfigHolder` must never lock. No preview API ([§10](#10-safe-publication-final-fields-and-double-checked-locking) mentions stable values, a preview in Java 25). The tests coordinate threads with barriers and latches, never `sleep`.

**Acceptance criteria.**
- [ ] (1) `Lazy<T>` returns the same instance to every caller and calls the supplier exactly once when 16 threads call `get()` at the same moment (released by a `CyclicBarrier`), in every one of 20 repetitions.
- [ ] (2) If the supplier throws, the same exception reaches the caller, nothing is cached, and a later `get()` calls the supplier again; still, the supplier never runs in two threads at once: a caller that arrives while it runs waits for it.
- [ ] (3) A `null` result is cached as a value, not treated as "not initialized": the supplier runs once even when it returns `null`. The solution explains its choice between a sentinel and a flag.
- [ ] (4) `ConfigHolder` publishes an immutable `Config` record through a `volatile` field; `reload(Map)` swaps it atomically and readers never see a mix of old and new values: each `Config` carries a checksum of its fields that readers verify, as an invariant over repeated runs with a thread reloading while 4 others read. A reload that fails to parse throws and changes nothing, and concurrent reloads lose none.
- [ ] (5) The solution passes `javac -Xlint:this-escape -Werror`, checked by compiling its sources in memory in a test.
- [ ] (6) The written answer proves, with a happens-before chain, why a reader that sees the new `Config` reference sees all its fields, and names the facts in the code the proof depends on.

<details><summary>Hint 1</summary>

Start from `LazyValue` in [§10](#10-safe-publication-final-fields-and-double-checked-locking): a `volatile` field read once into a local, and a re-check under a private lock. It uses `null` to mean "not yet", which is exactly what criterion 3 forbids. You need a second way to say "not yet": either a value no supplier can ever return, or a separate field. For criterion 2, ask what the field holds after the supplier throws, and which line would have to run for a failure to be cached.

</details>

<details><summary>Hint 2</summary>

For the configuration, never change a published object; build a complete new one and replace one reference, as `RulesRegistry` does in [§9](#9-volatile-visibility-and-ordering-without-atomicity). Then list who writes the reference. A reload reads the current version to number the next one: with two reload sources (a timer and an admin endpoint), that read and the write form a check-then-act ([§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)). Readers need no lock, but do writers?

</details>

<details><summary>Worked solution</summary>

**Approach.** Both halves use the same publication idiom of [§10](#10-safe-publication-final-fields-and-double-checked-locking): an object is built completely in one thread, then published by a single `volatile` write, and every other thread reaches it only through a `volatile` read of that field. `Lazy` adds the double-checked locking around it; `ConfigHolder` adds a writers-only lock.

1. **A sentinel instead of `null`.** `Lazy` keeps its value in `volatile Object value`, which starts as `UNSET`, a private `static final Object` that no other code can reach, so no supplier can return it. Any other content, `null` included, is the value. The field's declared type is `Object` because the sentinel is not a `T`; `unwrap` casts back, and the cast cannot fail at run time because `UNSET` is never returned (criterion 3).
2. **The fast path is one `volatile` read.** `get()` reads `value` once into a local. If it is not `UNSET`, it returns the local; no lock is taken, and the method returns exactly what it checked ([§10](#10-safe-publication-final-fields-and-double-checked-locking) explains why a second read would be a bug).
3. **The slow path re-checks under the lock.** `initialize()` locks a private object, reads `value` again (another thread may have stored it while this one waited for the lock), and only if it is still `UNSET` calls the supplier, writes the result, and returns it. Every call to the supplier happens while holding the lock, so at most one runs at a time, and the re-check means at most one call ever succeeds (criteria 1 and 2).
4. **A failure is not cached.** If `supplier.get()` throws, the statement `value = result` never runs: the exception leaves the `synchronized` block, which releases the lock, and reaches the caller unchanged. `value` is still `UNSET`, so the next `get()` takes the slow path and calls the supplier again (criterion 2). Caching the failure instead is a design choice with its own cost; the follow-ups discuss it.
5. **Drop the supplier after success.** `supplier` is set to `null` once the value is stored, so whatever the lambda captured (a file path, a client, a large buffer) can be garbage collected. The field is read and written only under `lock`, so it needs no `volatile`, and after it is `null` no thread reaches the line that would call it, because `value` is no longer `UNSET`.
6. **An immutable snapshot that can check itself.** `Config` is a record, so the class is implicitly `final` [Doc: JLS 25 §8.10](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.10) and its five component fields are `private final` [Lab: ConfigHolderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/ConfigHolderTest.java). The compact constructor replaces the feature set with `Set.copyOf(features)`, which returns an unmodifiable set that does not "reflect" later changes to the given collection [Src: JDK 25, java.util.Set](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Set.java), and refuses a `checksum` that does not match the other fields. `isIntact()` recomputes the checksum from the fields as they read now.
7. **Parse first, then publish.** `ConfigHolder.reload` parses the properties into a new `Config` and only then writes the `volatile` field. A missing or malformed property throws during parsing, before the write, so readers keep the previous snapshot.
8. **Serialize writers, not readers.** `reload` reads `current.version()` to number the next snapshot; two reloads that interleave could both read version 7 and both publish version 8, losing one. A private `reloadLock` makes the read-parse-write one atomic step among writers. Readers never take it: `current()` is a single `volatile` read. This split, a lock for writers and `volatile` for readers, is enough because readers only read: every write of the field happens inside the lock, so no two writes can interleave, and the `volatile` field gives each reader the latest complete snapshot without excluding the writer.

```java
package dev.interview.concurrency.m11.ex3;

import java.util.Objects;
import java.util.function.Supplier;

// Exercise 11.3's solution: a lazily computed value, safe to share between threads (§8, §9, §10). Double-checked
// locking on a volatile field that holds a private sentinel until the value exists, so null is an ordinary value. The
// supplier runs under the lock: at most one call at a time, and exactly one successful call. If it throws, the
// exception reaches the caller, nothing is stored, and the next get() calls the supplier again.
public final class Lazy<T> implements Supplier<T> {

    private static final Object UNSET = new Object(); // never escapes this class, so no supplier can return it

    private final Object lock = new Object();
    private Supplier<? extends T> supplier; // guarded by lock; dropped once the value is stored
    private volatile Object value = UNSET; // UNSET, or the value (possibly null) that the supplier returned

    public Lazy(Supplier<? extends T> supplier) {
        this.supplier = Objects.requireNonNull(supplier, "supplier");
    }

    @Override
    public T get() {
        Object result = value; // the one volatile read of the fast path
        return unwrap(result != UNSET ? result : initialize());
    }

    private Object initialize() {
        synchronized (lock) {
            Object result = value; // re-check: another thread may have stored it while this one waited
            if (result == UNSET) {
                result = supplier.get(); // may throw: value stays UNSET and a later get() retries
                value = result; // volatile write: publishes everything the supplier wrote
                supplier = null; // let whatever the supplier captured be garbage collected
            }
            return result;
        }
    }

    @SuppressWarnings("unchecked") // value only ever holds UNSET, which get() never returns, or a T from supplier
    private static <T> T unwrap(Object result) {
        return (T) result;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex3/Lazy.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex3/Lazy.java)</sub>

```java
package dev.interview.concurrency.m11.ex3;

import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

// One immutable configuration snapshot (Exercise 11.3): the result of one reload. Every component is final (a record),
// the feature set is an unmodifiable copy, and the checksum is computed from the other components when the snapshot
// is built, so a reader can verify that every field it reads belongs to the same snapshot.
public record Config(long version, int poolMaxSize, Duration timeout, Set<String> features, long checksum) {

    public static final String POOL_MAX_SIZE = "pool.max-size";
    public static final String TIMEOUT_MS = "http.timeout-ms";
    public static final String FEATURES = "features";

    public Config {
        Objects.requireNonNull(timeout, "timeout");
        features = Set.copyOf(features);
        if (poolMaxSize < 1 || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("pool size and timeout must be positive");
        }
        if (checksum != checksumOf(version, poolMaxSize, timeout, features)) {
            throw new IllegalArgumentException("checksum does not match the fields");
        }
    }

    public static Config of(long version, int poolMaxSize, Duration timeout, Set<String> features) {
        Set<String> copy = Set.copyOf(features);
        return new Config(version, poolMaxSize, timeout, copy, checksumOf(version, poolMaxSize, timeout, copy));
    }

    // Parses the properties a reload reads; throws IllegalArgumentException (NumberFormatException included) if one is
    // missing or malformed, before any snapshot exists.
    public static Config parse(long version, Map<String, String> properties) {
        int poolMaxSize = Integer.parseInt(required(properties, POOL_MAX_SIZE));
        Duration timeout = Duration.ofMillis(Long.parseLong(required(properties, TIMEOUT_MS)));
        return of(version, poolMaxSize, timeout, featureSet(properties.getOrDefault(FEATURES, "")));
    }

    // True if the fields read now are the ones the checksum was computed from.
    public boolean isIntact() {
        return checksum == checksumOf(version, poolMaxSize, timeout, features);
    }

    private static long checksumOf(long version, int poolMaxSize, Duration timeout, Set<String> features) {
        long hash = version;
        hash = 31 * hash + poolMaxSize;
        hash = 31 * hash + timeout.toNanos();
        return 31 * hash + features.hashCode();
    }

    private static String required(Map<String, String> properties, String key) {
        String text = properties.get(key);
        if (text == null) {
            throw new IllegalArgumentException("missing property " + key);
        }
        return text.strip();
    }

    private static Set<String> featureSet(String text) {
        return Arrays.stream(text.split(","))
                .map(String::strip)
                .filter(name -> !name.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex3/Config.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex3/Config.java)</sub>

```java
package dev.interview.concurrency.m11.ex3;

import java.util.Map;

// Exercise 11.3's configuration reload: copy-on-write publication of an immutable Config through one volatile field
// (§9, §10). Readers never lock: one volatile read returns a complete snapshot. Reloads are serialized by a private
// lock, so the read of the current version and the write of the next one cannot interleave with another reload. A
// reload that fails to parse throws before the field is written, and readers keep the previous snapshot.
public final class ConfigHolder {

    private final Object reloadLock = new Object();
    private volatile Config current;

    public ConfigHolder(Map<String, String> initialProperties) {
        current = Config.parse(1, initialProperties);
    }

    // Read once per unit of work and keep the result: two calls may return two different snapshots.
    public Config current() {
        return current;
    }

    public Config reload(Map<String, String> properties) {
        synchronized (reloadLock) {
            Config next = Config.parse(current.version() + 1, properties); // throws on bad input: nothing changes
            current = next; // the volatile write that publishes the complete snapshot
            return next;
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex3/ConfigHolder.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex3/ConfigHolder.java)</sub>

**Why a reader that sees the new reference sees every field (criterion 6).** The proof follows the three steps of [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before): name the write and the read, find the chain, rule out every other write. The actions: In the reload thread: *w<sub>f</sub>*, the writes of `Config`'s fields in its constructor (including the reference to the copied feature set, whose own contents `Set.copyOf` wrote earlier in the same thread); *w<sub>v</sub>*, the `volatile` write `current = next`. In a reader: *r<sub>v</sub>*, the `volatile` read in `current()` that returns that `Config`; *r<sub>f</sub>*, its later reads of the fields (`config.poolMaxSize()`, `config.features().contains(…)`).
1. *hb(w<sub>f</sub>, w<sub>v</sub>)*: both are actions of the reload thread, and the constructor runs before the assignment. "If x and y are actions of the same thread and x comes before y in program order, then hb(x, y)" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5).
2. *hb(w<sub>v</sub>, r<sub>v</sub>)*: *r<sub>v</sub>* returned the reference that *w<sub>v</sub>* wrote, so it is a subsequent read of the same `volatile` field, and "a write to a `volatile` field … happens-before every subsequent read of that field" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5).
3. *hb(r<sub>v</sub>, r<sub>f</sub>)*: program order in the reader, which reads the fields after it read the reference.
4. By transitivity ("if hb(x, y) and hb(y, z), then hb(x, z)" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5)), *hb(w<sub>f</sub>, r<sub>f</sub>)*. The only other write to each field is its default value, and that write is ordered before *w<sub>f</sub>*. The JLS forbids a read to see a write *w′* when some other write *w* to the same variable lies between them, "hb(W(r), w) and hb(w, r)" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5), so *r<sub>f</sub>* cannot return the default: each read returns what the constructor stored. Nothing writes the fields afterwards, because they are `final` and the object is not shared before *w<sub>v</sub>*. The same chain covers the contents of the feature set, which were written before the constructor ran.

The proof depends on four facts in the code, and each is checked by `fieldsTheProofReliesOn`: `current` is `volatile` (without it, step 2 is gone); nothing writes a `Config`'s fields after construction (`final` record components, and a feature set that throws `UnsupportedOperationException` on `add`), because a write after *w<sub>v</sub>* would be ordered after nothing the reader did; the record copies the caller's set, because the caller could change its own set after *w<sub>v</sub>*; and the reader reads `current` once and uses the local, because two reads may return two snapshots ([§9](#9-volatile-visibility-and-ordering-without-atomicity)). The `final` fields give a second, independent guarantee: "A thread that can only see a reference to an object after that object has been completely initialized is guaranteed to see the correctly initialized values for that object's `final` fields", and objects reached through them "at least as up-to-date as the `final` fields are", even when the reference was passed through a data race [Doc: JLS 25 §17.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.5). That rule would protect the snapshot's contents even if someone removed `volatile`; it would not make a reader see a *new* snapshot at all, which is what `volatile` adds ([§9](#9-volatile-visibility-and-ordering-without-atomicity)). The `Lazy` argument is the same chain with the supplier's writes in place of the constructor's: they precede `value = result` in the initializing thread, and a fast-path reader's `volatile` read of `value` sees that write. A slow-path thread that finds the value under the lock is covered by the monitor rule instead: the initializing thread's unlock "happens-before every subsequent lock on that monitor" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5).

**Sentinel or flag (criterion 3).** Two ways exist to tell "not yet" from "the value is `null`": a sentinel stored in the value field itself, as `Lazy` does, or a separate `boolean`, as the alternative below does. The sentinel keeps the state in one `volatile` field, so "is it set?" and "what is it?" are answered by the same read, and the order of two writes cannot be got wrong. Its price is an `Object` field and an unchecked cast.

**How each criterion is met.** Criteria 1 to 3 run against both `Lazy` and the alternative `FlagLazy`; the helper `Together` runs one call on 16 platform threads released by a `CyclicBarrier` [Lab: Together](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/Together.java).
- (1) `everyCallerGetsTheSameInstance`, 20 runs per implementation: a supplier that counts its calls and returns a new `Object`; all 16 results are one instance by identity, a 17th `get()` returns it too, and the count is 1 [Lab: LazyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/LazyTest.java).
- (2) `failureReachesTheCallerAndIsRetried`: a supplier that throws on its first call; `get()` throws that very exception object (`isSameAs`), the next two calls return the value, and the supplier ran twice. `secondCallerWaitsForTheRunningSupplier` holds the first supplier call inside the lock on a latch, starts a second caller and waits until it reports `BLOCKED`, with the supplier still called once; then lets the first call fail: the first caller gets the exception and the second runs the supplier itself and gets its value. `failingSupplierNeverRunsConcurrently`, 20 runs per implementation: 16 threads call `get()` until it succeeds, on a supplier that fails 3 times; a counter of calls in progress never exceeds 1, the supplier ran exactly 4 times, and all 16 got one instance [Lab: LazyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/LazyTest.java). In the lab, removing `synchronized (lock)` from `Lazy.initialize` made `failingSupplierNeverRunsConcurrently` fail in 18 of its 20 runs and `secondCallerWaitsForTheRunningSupplier` fail, for `Lazy` only (observed 2026-12-21, one run, JDK 25.0.5.1); criterion 1's test still passed for that broken version, which is why criterion 2 has a test that does not depend on timing.
- (3) `nullIsCachedAsAValue`, 20 runs per implementation: a supplier that returns `null`; all 16 threads get `null`, a later `get()` too, and the supplier ran once. In the lab, treating `null` as "not set" in both checks of `Lazy` made all 20 runs fail for `Lazy`, with a `NullPointerException`: the second call tried to run the supplier that step 5 had already dropped (observed 2026-12-21, one run, JDK 25.0.5.1) [Lab: LazyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/LazyTest.java).
- (4) `readersNeverSeeAMixedSnapshot`, 20 repetitions: one thread reloads 2,000 times while 4 readers loop on `current()`. Every field of reload *n* is derived from *n* (pool size *n*, timeout *n* ms, features `gen-n` and `common`), so each reader checks, on every snapshot it reads, that `isIntact()` holds, that every field matches the snapshot's version, and that versions never go backwards in its own sequence of reads; the count of violations is 0 and the final version is 2,001. `failedReloadKeepsThePreviousSnapshot`: a missing property, a non-numeric one and a pool size of 0 each throw, and `current()` returns the very same snapshot as before. `concurrentReloadsLoseNothing`, 20 repetitions: 4 threads reload 250 times each; the 1,000 versions returned are distinct and the last is 1,001 [Lab: ConfigHolderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/ConfigHolderTest.java). These are invariants of a correct program; as [§10](#10-safe-publication-final-fields-and-double-checked-locking) explains for double-checked locking, a test cannot show that a version without `volatile` would fail, so the proof above, not the test, is the reason the code is correct.
- (5) `solutionCompilesWithTheLintAsAnError` reads the four solution sources and compiles them in memory with `-Xlint:this-escape -Werror`: the compilation succeeds with no warning, and every class is `final`. `sameOptionsRejectALeakingConstructor` is the control that shows the options are in effect: a public non-`final` class whose constructor passes `this` to a list fails with `compiler.warn.possible.this.escape` and `compiler.err.warnings.and.werror` [Lab: SafeInitializationLintTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/SafeInitializationLintTest.java). Be honest about what this proves: the lint reports only escapes that a subclass could observe, and is silent for `final` classes ([§10](#10-safe-publication-final-fields-and-double-checked-locking)), so for these classes the check is a guard against a future edit that removes `final`. What actually prevents an escape is that no constructor here hands `this` to anyone: `ConfigHolder`'s constructor stores a fully built `Config` and registers with nothing.
- (6) The written argument above; `fieldsTheProofReliesOn` checks its premises by reflection and behavior: `ConfigHolder.current` and `Lazy.value` are `volatile`, `Config` is a record whose five instance fields are `final`, a change to the caller's set after `Config.of` does not reach the snapshot, its feature set refuses `add`, and the snapshot is intact [Lab: ConfigHolderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/ConfigHolderTest.java).

The test that a second caller waits while the supplier runs, and retries after it fails:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/LazyTest.java
    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("implementations")
    @DisplayName("Ex11.3 · (2) a caller that arrives while the supplier runs waits (BLOCKED), then retries after it"
            + " fails")
    void secondCallerWaitsForTheRunningSupplier(Implementation impl) throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Supplier<Object> lazy = impl.of(() -> {
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                awaitQuietly(release);
                throw new IllegalStateException("first call fails");
            }
            return "second call's value";
        });

        CompletableFuture<Object> first = startOn("ex3-first", lazy);
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Object> second = new CompletableFuture<>();
        Thread secondThread =
                Thread.ofPlatform().name("ex3-second").daemon(true).start(() -> complete(second, lazy));
        ThreadStates.awaitState(secondThread, Thread.State.BLOCKED);
        assertThat(calls).as("the second caller has not called the supplier").hasValue(1);

        release.countDown();

        assertThatThrownBy(() -> first.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(IllegalStateException.class);
        assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo("second call's value");
        assertThat(calls).hasValue(2);
    }
```

All three test classes (168 test runs from 11 test methods: the 5 of `LazyTest` once per implementation, 3 of them 20 times each; the 4 of `ConfigHolderTest`, 2 of them repeated 20 times; and the 2 compile checks) were green in 3 of 3 runs of the lab build (2026-12-21, JDK 25.0.5.1).

**Alternative approach:** a `volatile boolean` flag beside a plain value field, `FlagLazy`. The value is written first, then the flag; a reader reads the flag, and only after seeing `true` reads the value. The value field needs no `volatile` of its own because its visibility rides on the flag's edge: the value write comes before the flag write in program order, the flag write happens-before the read that sees `true`, and that read comes before the value read [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). This is sometimes called *piggybacking* on synchronization. The same tests pass against it [Lab: LazyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/LazyTest.java).

```java
package dev.interview.concurrency.m11.ex3;

import java.util.Objects;
import java.util.function.Supplier;

// Exercise 11.3's alternative: the same contract as Lazy with a volatile flag instead of a sentinel. The value lives in
// a plain field and is safe to read only because it is written before the volatile write of the flag and read after a
// volatile read that saw true (JLS §17.4.5): the value's visibility piggybacks on the flag's edge. Swapping the two
// writes in initialize() would break it, and no test could show that.
public final class FlagLazy<T> implements Supplier<T> {

    private final Object lock = new Object();
    private final Supplier<? extends T> supplier;
    private T value; // written once, under lock, before initialized; read only after initialized was seen true
    private volatile boolean initialized;

    public FlagLazy(Supplier<? extends T> supplier) {
        this.supplier = Objects.requireNonNull(supplier, "supplier");
    }

    @Override
    public T get() {
        if (!initialized) { // volatile read
            initialize();
        }
        return value; // plain read, ordered after the volatile read that saw true, or after this thread's own lock
    }

    private void initialize() {
        synchronized (lock) {
            if (!initialized) {
                value = supplier.get(); // may throw: the flag stays false and a later get() retries
                initialized = true; // the volatile write must come after the value is stored
            }
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex3/FlagLazy.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex3/FlagLazy.java)</sub>

**Trade-offs:** `FlagLazy` keeps the value's static type `T` (no cast), costs two reads on its fast path instead of one, and holds on to its supplier. Its real cost is fragility: correctness depends on the *order* of two writes in `initialize()`. Swap them and a reader can see `initialized == true` and read the value field before the value write reaches it, a race the JLS permits and no test of this exercise would catch, as the class comment warns. `Lazy` has nothing to order: the one `volatile` field carries both "is it set?" and "what is it?". In application code, a holder class or a `static final` field is simpler still when the value is static ([Q08.12](08-jvm-memory-and-class-loading.md#q08-12)), and module [12](12-concurrency-locks-atomics-collections.md) has the `java.util.concurrent` versions (`AtomicReference` for the configuration, `ConcurrentHashMap.computeIfAbsent` or a `FutureTask` for keyed lazy values).

**Interviewer follow-ups.**
- *"Why not just make `get()` `synchronized`?"* It is correct, it is the easiest version to review, and it handles `null` and failures with the same code. The cost is that every call, forever, takes the monitor, and on a hot path read by many threads they then queue on it. Double-checked locking exists to make the fast path a single `volatile` read once the value exists; if `get()` is not hot, prefer the `synchronized` method ([§10](#10-safe-publication-final-fields-and-double-checked-locking) gives the same advice).
- *"The tax table takes 30 seconds to load. What do the other callers do meanwhile?"* They wait in `BLOCKED` on the monitor, as `secondCallerWaitsForTheRunningSupplier` shows, without a timeout and without responding to interruption: a thread blocked on entering `synchronized` cannot be interrupted out of it ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)). On virtual threads, since Java 24 blocking to acquire a monitor "will unmount a virtual thread and release its carrier" [Changed in Java 24: JEP 491] [Doc: JEP 491](https://openjdk.org/jeps/491), so waiting no longer holds a platform thread. If callers need a timeout, the lock is the wrong tool: a `FutureTask` or `CompletableFuture` that callers wait on with `get(timeout)` (module [13 § 2](13-concurrency-executors-and-completablefuture.md#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)) lets them give up.
- *"Should a failure be cached instead of retried?"* Retrying is right for transient failures, but if the file stays missing, every request pays the full load attempt again, serialized behind the lock: a retry storm. The usual middle ground is to cache the failure with an expiry: store the exception and a "retry after" time in one immutable object published the same way, rethrow it until the time passes, then let one caller retry. A failure that can never succeed (a malformed file) should fail the deployment at startup instead of on the first request: load eagerly in a readiness check.
- *"Now two sources trigger reloads and readers must be notified of each change."* The writer lock already makes concurrent reloads safe (`concurrentReloadsLoseNothing`). Notify listeners *after* the `volatile` write and *outside* `reloadLock`, with the new snapshot as the argument: calling unknown code while holding a lock invites deadlock, and passing the snapshot means each listener sees exactly the version it was told about. Without a lock, the writer side becomes a compare-and-set loop on an `AtomicReference` (module [12 § 5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)).

**Tests:** [LazyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/LazyTest.java) (criteria 1 to 3, against both implementations), [ConfigHolderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/ConfigHolderTest.java) (criteria 4 and 6), [SafeInitializationLintTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/SafeInitializationLintTest.java) (criterion 5), with the test-side helper [Together](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex3/Together.java).

</details>


<a id="ex11-4"></a>
### Exercise 11.4 · A request context that does not leak across pooled threads

**Problem.** The multi-tenant reporting service of [§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal) and [Q11.28](#q11-28) keeps "who is this request for" in a `ThreadLocal`, and it has failed in both directions. Requests whose filter skipped `set` read the previous request's tenant on a reused thread, and work handed to an executor (an export rendered in the background, a notification sent after commit) ran with no tenant at all, because the pool thread never had one. Someone proposed `InheritableThreadLocal` for the second problem; the first day in production it sent one tenant's export to another. The team wants one small, reviewed piece of infrastructure that every service uses:
- a `RequestContext` with the tenant id and the user id, readable anywhere in the call stack with `RequestContext.current()`;
- a way for the request boundary (a filter, a message listener) to install a context for exactly the length of one call: `RequestContext.runWith(context, action)`;
- a `ContextualExecutor` that decorates any `ExecutorService`, so that a task runs with the context of the code that *submitted* it, on whatever pooled thread it lands.

**Constraints.** Java 25. A plain `ThreadLocal` for the solution; no framework (Spring's `TaskDecorator` and Micrometer's context propagation are what this exercise rebuilds by hand). `ContextualExecutor` must work over any `ExecutorService`, including pools created before any request and thread-per-task executors, and must implement the whole `ExecutorService` interface, not only `execute`. No class keeps more than two collaborators. The tests coordinate threads with latches, futures and one-thread pools, never `sleep`.

**Acceptance criteria.**
- [ ] (1) Code running inside `RequestContext.runWith(ctx, action)` sees `ctx`, and after the call returns, normally or by an exception, the thread has the context it had before: none, at a request boundary. The exception that reaches the caller is the action's own. A nested call sees its own context and gives the outer one back.
- [ ] (2) A task submitted through `ContextualExecutor` sees the context its submitter had at submission, even when the pool thread was created earlier and last ran another tenant's task (one-thread pool, deterministic order); with 8 submitters and 4 workers, every task sees exactly its submitter's context, in every one of 20 rounds.
- [ ] (3) A task submitted without a context sees none, never a previous task's: the regression test of [Q11.28](#q11-28)'s bug. A task given straight to the undecorated pool afterwards finds the worker clean.
- [ ] (4) A contrast test shows `InheritableThreadLocal` failing criterion 2 on a pool: the worker keeps the value it copied when it was created.
- [ ] (5) The context is an immutable record, so the task and the submitter share one instance without a lock ([§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)); the decorator preserves the task's exception (`Future.get` throws `ExecutionException` with the original cause; an `execute`d `Runnable`'s exception reaches the worker's uncaught-exception handler) and its interruption (`cancel(true)` and `shutdownNow` reach the running task).
- [ ] (6) The written answer says what changes with virtual threads and scoped values, and its claims are checked by tests.

<details><summary>Hint 1</summary>

The capture has to happen on the submitting thread, so find the one method of the executor that always runs there. `AbstractExecutorService` implements `submit`, `invokeAll` and `invokeAny` by wrapping the task in a `FutureTask` and calling `execute` from the caller's thread; extend it, and `execute` is the only place you need to decorate. Then ask what the decorated task must do on the worker *after* the original task returns or throws.

</details>

<details><summary>Hint 2</summary>

Criterion 3 is not only about clearing after a task. Ask what the worker looks like to the *next* task if your wrapper only sets the context and never removes it, and what it looks like to a task that someone submits to the undecorated pool. Then look at your public API: if it has a `set` method, every caller can recreate Q11.28's bug. Can you make that bug impossible to write instead of merely possible to avoid?

</details>

<details><summary>Worked solution</summary>

**Approach.** Two rules from [§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal) drive the design: the code that installs a value removes it, in `finally`, at the same boundary; and context crosses to a pool by being *captured at submission and installed around the task*, never by inheritance. The design makes both rules structural rather than a matter of discipline.

1. **An immutable value.** `RequestContext` is a record with two `String` components, so its fields are `final` and the instance can be read by any number of threads without a lock ([§10](#10-safe-publication-final-fields-and-double-checked-locking), [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)). The compact constructor rejects blank ids, so "no context" is never encoded as an empty tenant.
2. **A private `ThreadLocal` and no `set`.** The record holds the `ThreadLocal` in a `private static final` field. Its public API is `current()`, `runWith`, `callWith` and `wrap`; none of them leaves a value behind, so the leak of [Q11.28](#q11-28), a `set` without a `remove`, cannot be written by callers at all. This is the [§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal) best practice of "one small holder class with intention-revealing methods" taken one step further.
3. **Install, run, restore.** `runWith` and `callWith` remember the thread's previous context, install the new one, run the action in `try`, and put the previous one back in `finally`. At a request boundary the previous value is "none", so the thread ends with no entry; inside another binding, the outer context returns. The private `install` uses `remove()` for "none", never `set(null)` ([§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)). An exception passes through `finally` unchanged.
4. **Capture at submission.** `wrap(task)` reads the current context *when it is called*, on the submitting thread, and returns a new `Runnable` that installs exactly that context (or removes any, if there was none) around the task on whichever thread runs it, then restores what that thread had. Restoring rather than blindly removing matters when the delegate runs the task on the caller's own thread (a direct executor, or `ThreadPoolExecutor.CallerRunsPolicy`, which "runs the rejected task directly in the calling thread of the `execute` method" [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java)): the caller's context survives.
5. **One decorated method.** `ContextualExecutor` extends `AbstractExecutorService`, whose `submit(Callable)` creates the `FutureTask` with `newTaskFor` and passes it to `execute` [Src: JDK 25, java.util.concurrent.AbstractExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/AbstractExecutorService.java), so `execute`, which runs on the submitting thread, is the single capture point for every submission method. The lifecycle methods (`shutdown`, `shutdownNow`, `awaitTermination` and the two status checks) go straight to the delegate; `close()` is the `ExecutorService` default, which calls them. The class is a Decorator; *how* to capture and install is a Strategy, a `UnaryOperator<Runnable>`, so the same class serves the alternative below. Two collaborators, no lock.
6. **Exceptions and interruption are the delegate's business.** The wrapper adds only a `try`/`finally`, so it neither catches nor translates anything: a `Callable`'s exception is captured by the `FutureTask` and reported by `get` as the cause of an `ExecutionException`, an `execute`d task's exception propagates to the worker thread, and `cancel(true)` interrupts the thread running the `FutureTask` [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java), which is the worker, inside the wrapper. While the task handles that interrupt, its context is still installed, because the `finally` has not run yet.
7. **Why the worker sees the captured object fully built.** The task reads the `captured` reference that the submitting thread stored in the lambda. "Actions in a thread prior to the submission of a `Runnable` to an `Executor` happen-before its execution begins" [Doc: java.util.concurrent package summary, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility) ([§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)), and the record's fields are `final` besides, so no `volatile` and no lock are needed.

```java
package dev.interview.concurrency.m11.ex4;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;

// Exercise 11.4's request context: who the current unit of work acts for (§11, §12). The record is immutable, so
// the same instance can be handed to another thread without a lock. The ThreadLocal is private: code reads the context
// with current() and can only install one for the length of a call (runWith, callWith), which puts the previous value
// back in a finally block. There is no public set, so no code path can leave a context on a pooled thread.
public record RequestContext(String tenantId, String userId) {

    private static final ThreadLocal<RequestContext> CURRENT = new ThreadLocal<>();

    public RequestContext {
        requireText(tenantId, "tenantId");
        requireText(userId, "userId");
    }

    public static Optional<RequestContext> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    // Runs the action with this context installed on the calling thread; afterwards, whether the action returned or
    // threw, the thread has exactly the context it had before (none, at a request boundary).
    public static void runWith(RequestContext context, Runnable action) {
        Objects.requireNonNull(action, "action");
        RequestContext previous = install(Objects.requireNonNull(context, "context"));
        try {
            action.run();
        } finally {
            install(previous);
        }
    }

    public static <T> T callWith(RequestContext context, Callable<T> action) throws Exception {
        Objects.requireNonNull(action, "action");
        RequestContext previous = install(Objects.requireNonNull(context, "context"));
        try {
            return action.call();
        } finally {
            install(previous);
        }
    }

    // Captures the calling thread's context now, at submission, and returns a task that runs with exactly that context
    // (or with none, if there was none) on whichever thread later runs it.
    public static Runnable wrap(Runnable task) {
        Objects.requireNonNull(task, "task");
        RequestContext captured = CURRENT.get();
        return () -> {
            RequestContext previous = install(captured);
            try {
                task.run();
            } finally {
                install(previous);
            }
        };
    }

    // Installs the given context (null means none) and returns the one it replaced. remove(), not set(null), so a
    // thread with no context has no entry in its ThreadLocalMap.
    private static RequestContext install(RequestContext context) {
        RequestContext previous = CURRENT.get();
        if (context == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(context);
        }
        return previous;
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex4/RequestContext.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex4/RequestContext.java)</sub>

```java
package dev.interview.concurrency.m11.ex4;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

// Exercise 11.4's executor: a Decorator over any ExecutorService that hands each task the context of the thread that
// submitted it (§11). AbstractExecutorService turns submit, invokeAll and invokeAny into calls to execute on the
// submitting thread, so execute is the single place where the context is captured. How it is captured and installed is
// a Strategy (the task decorator): RequestContext::wrap for the ThreadLocal version, ScopedRequestContext::wrap for
// the scoped-value one. Lifecycle methods go straight to the delegate.
public final class ContextualExecutor extends AbstractExecutorService {

    private final ExecutorService delegate;
    private final UnaryOperator<Runnable> taskDecorator;

    public ContextualExecutor(ExecutorService delegate, UnaryOperator<Runnable> taskDecorator) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.taskDecorator = Objects.requireNonNull(taskDecorator, "taskDecorator");
    }

    public static ContextualExecutor propagatingRequestContext(ExecutorService delegate) {
        return new ContextualExecutor(delegate, RequestContext::wrap);
    }

    // Runs on the submitting thread: the decorator captures that thread's context here, before the hand-off.
    @Override
    public void execute(Runnable command) {
        delegate.execute(taskDecorator.apply(Objects.requireNonNull(command, "command")));
    }

    @Override
    public void shutdown() {
        delegate.shutdown();
    }

    // The tasks returned are the decorated wrappers that the delegate was given, not the Futures that submit returned.
    @Override
    public List<Runnable> shutdownNow() {
        return delegate.shutdownNow();
    }

    @Override
    public boolean isShutdown() {
        return delegate.isShutdown();
    }

    @Override
    public boolean isTerminated() {
        return delegate.isTerminated();
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        return delegate.awaitTermination(timeout, unit);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex4/ContextualExecutor.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex4/ContextualExecutor.java)</sub>

**How each criterion is met.** Every test of criteria 1, 2, 3 and 5 except the reflection check runs against both holders, the `ThreadLocal` solution and the `ScopedValue` alternative below, through the test-side record `Implementation` [Lab: Implementation](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/Implementation.java).
- (1) `actionSeesTheContextAndTheThreadIsClearAfterwards`: empty before, the very `ACME` instance inside, empty after. `contextIsRemovedWhenTheActionThrows`: an `IllegalStateException` from `runWith` and a checked `IOException` from `callWith` reach the caller as the same objects (`isSameAs`), and the thread is empty after each. `callWithReturnsTheActionsResult` and `nestedCallRestoresTheOuterContext` (inner sees `GLOBEX`, then the outer sees `ACME` again) complete it [Lab: RequestContextTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/RequestContextTest.java).
- (2) `taskSeesTheContextCapturedAtSubmission`: on a one-thread pool, a task submitted under `ACME` and then one under `GLOBEX` see exactly those instances, and both report the same worker `Thread`. `everyTaskSeesItsSubmittersContext`: 8 submitter threads, each inside its own context and released together by a `CyclicBarrier`, submit 50 tasks each to a 4-thread pool; every task reports the context it found, and the number of tasks that found anything but their submitter's instance is 0 in each of 20 rounds. `invokeAllAndInvokeAnyCarryTheContext`: three tasks given to `invokeAll` under `ACME` and two given to `invokeAny` under `GLOBEX` all see their submitter's instance, because `AbstractExecutorService` sends both through `execute` [Lab: ContextualExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/ContextualExecutorTest.java).
- (3) `taskSubmittedWithoutAContextSeesNone`: after an `ACME` task on a one-thread pool, a task given straight to the *undecorated* pool sees nothing (the wrapper restored the worker), and so does a task submitted through the decorator with no context; all three ran on the same worker [Lab: ContextualExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/ContextualExecutorTest.java).
- (4) `inheritedContextIsFrozenAtThreadCreation` (below) and `workerCreatedWithoutAContextNeverGetsOne`: a pool warmed up at startup, before any request, has a worker that sees no context even while the submitter has `ACME` [Lab: InheritanceContrastTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/InheritanceContrastTest.java).
- (5) `contextIsAnImmutableRecord`: `RequestContext` is a record, both instance fields are `final`, its public static methods are exactly `current`, `runWith`, `callWith` and `wrap` (no `set`), and a blank tenant is rejected [Lab: RequestContextTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/RequestContextTest.java). Sharing without a lock is what criterion 2's tests exercise: the task receives the submitter's very instance (`containsSame`). `failureReachesTheCallerUnchanged`: `Future.get` throws `ExecutionException` whose cause is the task's own `IOException`, and the worker is then clean. `executedTaskFailureReachesTheUncaughtHandler`: the `IllegalStateException` of an `execute`d `Runnable` arrives at the pool thread's `UncaughtExceptionHandler` as the same object. `cancellationInterruptsTheRunningTask`: `cancel(true)` interrupts the task blocked in `await`, which still sees `ACME` in its `catch` block, and the worker is clean afterwards. `shutdownNowInterruptsAndReturnsTheQueuedWrappers`: the running task is interrupted, the one queued task comes back, and it is the wrapper `Runnable`, not a `Future` [Lab: ContextualExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/ContextualExecutorTest.java).
- (6) The answer below; its three premises are `virtualThreadsNeedTheCaptureToo`, `threadPerTaskCopiesInheritableValuesAtSubmission` and `scopedValueIsNotInheritedByAPool` [Lab: VirtualThreadsAndScopedValuesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/VirtualThreadsAndScopedValuesTest.java).

In the lab, two broken versions of `wrap` were tried (observed 2026-12-21, one run each, JDK 25.0.5.1; the file was restored after each). A wrapper that installs the captured context and never restores, the shape of most hand-written decorators, failed criterion 3's test and both "worker is clean" checks of criterion 5, for the `ThreadLocal` holder only. A wrapper that reads the context inside the returned lambda, so on the worker instead of at submission, failed six tests across criteria 2 to 6, including the 8-submitter test. The undecorated-pool check in criterion 3 is what catches the first one: a wrapper that removes before every task hides its own leftovers from tasks that go through it.

The contrast test of criterion 4, with the solution as its control:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/InheritanceContrastTest.java
    @Test
    @DisplayName("Ex11.4 · (4) InheritableThreadLocal: the pool worker keeps the context it copied when it was created")
    void inheritedContextIsFrozenAtThreadCreation() throws Exception {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Callable<Optional<RequestContext>> observe = () -> Optional.ofNullable(INHERITED.get());

            INHERITED.set(ACME); // request 1; its submit makes the pool create its only worker, on this thread
            Optional<RequestContext> first = pool.submit(observe).get(BOUND, TimeUnit.SECONDS);
            INHERITED.set(GLOBEX); // request 2 on the same submitting thread
            Optional<RequestContext> second = pool.submit(observe).get(BOUND, TimeUnit.SECONDS);
            INHERITED.remove(); // a submission with no request at all
            Optional<RequestContext> third = pool.submit(observe).get(BOUND, TimeUnit.SECONDS);

            assertThat(first).containsSame(ACME);
            assertThat(second).as("criterion 2 fails: expected globex").containsSame(ACME);
            assertThat(third).as("criterion 3 fails: expected none").containsSame(ACME);
        }
        assertThat(sameStepsThroughContextualExecutor())
                .containsExactly(Optional.of(ACME), Optional.of(GLOBEX), Optional.empty());
    }
```

The control at the end runs the same three submissions through `ContextualExecutor.propagatingRequestContext` on a fresh one-thread pool and gets `ACME`, `GLOBEX` and nothing. The test needs no timing: the one-thread pool creates its only worker during the first `submit`, on the test thread, so what the worker copies is fixed [Lab: InheritanceContrastTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/InheritanceContrastTest.java).

All four test classes (30 test runs from 18 test methods: 12 of them run once per holder, and the 8-submitter test loops 20 rounds inside each of its two runs) were green in 3 of 3 runs of the lab build (2026-12-21, JDK 25.0.5.1).

**What changes with virtual threads and scoped values (criterion 6).** Virtual threads remove one of the two failures and keep the other. `Executors.newVirtualThreadPerTaskExecutor()` creates a new virtual thread for each task (it is a thread-per-task executor over `Thread.ofVirtual().factory()` [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java)), and virtual threads "should never be pooled" [Doc: JEP 444](https://openjdk.org/jeps/444). A new thread starts with an empty `ThreadLocalMap`, so criterion 3's leftover cannot happen. Criterion 2's missing context still does: in the lab, a task submitted to that executor from inside `runWith(ACME, …)` saw no context, and the same task through `ContextualExecutor` over the same executor saw `ACME`; two tasks ran on two different virtual threads [Lab: VirtualThreadsAndScopedValuesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/VirtualThreadsAndScopedValuesTest.java). One thing does change: because a thread-per-task executor creates the thread inside `submit`, on the submitting thread, an `InheritableThreadLocal` is copied at submission after all; in the lab a task submitted under `ACME` saw `ACME` and one submitted after switching to `GLOBEX` saw `GLOBEX`, the opposite of criterion 4's pool [Lab: VirtualThreadsAndScopedValuesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/VirtualThreadsAndScopedValuesTest.java). It still is not a design to rely on: it copies the whole inheritable map into every one of possibly millions of threads ("Inheritance is expensive - the map of thread-locals to values must be copied when creating each child thread" [Src: JDK 25, java.lang.ScopedValue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ScopedValue.java)), and the same code breaks again the day someone puts a pool behind it. Scoped values [Final since Java 25, JEP 506] change the holder, not the hand-off. A binding exists only while `run` or `call` executes and the value "reverts to being unbound when the original method completes normally or with an exception", there is no `set` for a callee to misuse, and nothing outlives the call [Src: JDK 25, java.lang.ScopedValue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ScopedValue.java) [Doc: JEP 506](https://openjdk.org/jeps/506): criteria 1 and 3 hold by construction. But a binding crosses threads only in "structured cases where child threads are started and terminate within the bounded period of execution by a parent thread", that is, through `StructuredTaskScope.fork` [Preview in Java 25, JEP 505] [Src: JDK 25, java.lang.ScopedValue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ScopedValue.java) [Doc: JEP 505](https://openjdk.org/jeps/505); in the lab a task submitted to an ordinary pool from inside a binding saw none [Lab: VirtualThreadsAndScopedValuesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/VirtualThreadsAndScopedValuesTest.java). So an executor still needs the capture at submission, which is exactly the alternative below. [14](14-concurrency-virtual-threads.md) teaches virtual threads, scoped values and structured concurrency.

**Alternative approach:** the same context held in a `ScopedValue`, `ScopedRequestContext`, plugged into the *same* `ContextualExecutor` with a different strategy: `new ContextualExecutor(pool, ScopedRequestContext::wrap)`. Every test of criteria 1, 2, 3 and 5 passes against it [Lab: ContextualExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/ContextualExecutorTest.java) [Lab: RequestContextTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/RequestContextTest.java). Its `wrap` can return an unbound task unchanged, because a pool thread between tasks is outside every binding: each binding ended when the `run` that made it returned.

```java
package dev.interview.concurrency.m11.ex4;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;

// Exercise 11.4's alternative: the same request context held in a ScopedValue (final in Java 25, JEP 506) instead of
// a ThreadLocal. A binding exists only while run or call executes and is undone when it returns or throws, so there is
// no remove to forget and nothing to leave on a pooled thread. A binding is not inherited by threads an executor
// creates or reuses, so crossing to a pool still needs a capture at submission: wrap.
public final class ScopedRequestContext {

    private static final ScopedValue<RequestContext> CURRENT = ScopedValue.newInstance();

    private ScopedRequestContext() {}

    public static Optional<RequestContext> current() {
        return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
    }

    public static void runWith(RequestContext context, Runnable action) {
        ScopedValue.where(CURRENT, Objects.requireNonNull(context, "context")).run(action);
    }

    public static <T> T callWith(RequestContext context, Callable<T> action) throws Exception {
        return ScopedValue.where(CURRENT, Objects.requireNonNull(context, "context"))
                .call(action::call);
    }

    // Captures the submitting thread's binding; a task submitted without one runs as it is, because between tasks a
    // pool thread is outside every binding (bindings end when the call that made them returns).
    public static Runnable wrap(Runnable task) {
        Objects.requireNonNull(task, "task");
        if (!CURRENT.isBound()) {
            return task;
        }
        RequestContext captured = CURRENT.get();
        return () -> ScopedValue.where(CURRENT, captured).run(task);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex4/ScopedRequestContext.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m11/ex4/ScopedRequestContext.java)</sub>

**Trade-offs:** the `ScopedValue` holder needs less code and cannot leak, even through a bug inside the holder itself, since there is no `remove` to get wrong; it also matches what the `ScopedValue` Javadoc recommends for several values, one binding of a record rather than many scoped values [Src: JDK 25, java.lang.ScopedValue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ScopedValue.java). Its costs: it is final only from Java 25 (a preview in Java 21 [Doc: JEP 446](https://openjdk.org/jeps/446)), so services on 17 or 21 cannot use it; the binding is call-shaped, so a boundary that has separate "before" and "after" callbacks instead of one call around the work cannot bind across them, while a `ThreadLocal` can be set in one and removed in the other; and libraries that read their own `ThreadLocal`s are unaffected by it. The `ThreadLocal` version works on any Java version and with any callback shape, at the price of the discipline that its private API enforces.

**Interviewer follow-ups.**
- *"Spring already has this. Where would it plug in?"* `ThreadPoolTaskExecutor.setTaskDecorator` takes a `TaskDecorator` "to be applied to any `Runnable` about to be executed", whose "primary use case is to set some execution context around the task's invocation"; `RequestContext::wrap` has the right shape. Spring's Javadoc adds the same detail as `shutdownNowInterruptsAndReturnsTheQueuedWrappers`: for `submit` the decorated `Runnable` is a `FutureTask`, which "does not propagate any exceptions" [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java). Executors and their Spring configuration are [13 § 10](13-concurrency-executors-and-completablefuture.md#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)'s.
- *"A developer calls `CompletableFuture.supplyAsync(task)` without an executor. Does the tenant arrive?"* No. "All *async* methods without an explicit Executor argument … are performed using the `ForkJoinPool.commonPool()`", which nobody decorated; pass the contextual executor to every `…Async` call. Non-async stages such as `thenApply` "may be performed by the thread that completes the current `CompletableFuture`, or by any other caller of a completion method" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java), so they see the context of whichever thread that is. [13 § 9](13-concurrency-executors-and-completablefuture.md#9-completablefuture-exceptions-threads-timeouts-and-cancellation) covers the composition rules.
- *"Trace ids and the logging MDC must follow the work too."* They are the same problem with other holders: each is per-thread state that must be captured at submission and installed around the task. One decorator can capture several holders, or a context-propagation library does it for all registered ones; [45](45-opentelemetry.md) covers trace context and [44](44-observability-logging-metrics-slos.md) the MDC.
- *"A nightly job is triggered from inside a user's request, but must not run as that user."* Make it explicit instead of relying on absence: submit it to the undecorated delegate, or install a dedicated system context around it with `runWith`. Code that needs a tenant should fail closed when there is none ([§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)), so a job that forgot to choose fails visibly instead of acting for whoever came before.

**Tests:** [RequestContextTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/RequestContextTest.java) (criteria 1 and 5), [ContextualExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/ContextualExecutorTest.java) (criteria 2, 3 and 5), [InheritanceContrastTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/InheritanceContrastTest.java) (criterion 4), [VirtualThreadsAndScopedValuesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/VirtualThreadsAndScopedValuesTest.java) (criterion 6), with the test-side record [Implementation](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/ex4/Implementation.java).

</details>


## Check your understanding
**Explain it back.**
1. To a teammate whose CPU-bound batch job got slower when they raised its pool from 8 to 64 threads on an 8-core machine: what threads share and what each owns, concurrency vs parallelism, what Amdahl's serial fraction caps, when Gustafson's view applies instead, and what each extra thread costs.
2. To a developer whose Cancel button does nothing: what `interrupt()` does to a computing, sleeping, waiting, socket-reading and monitor-blocked thread, why the status is cleared when `InterruptedException` is thrown, what a `catch` block that cannot rethrow must do, and why `Thread.stop` was taken away instead of fixed.
3. To a code reviewer looking at a class whose `increment` is `synchronized` and whose `get` is not: why `count++` loses updates, the difference between a race condition and a data race, which monitor each kind of `synchronized` method takes, why the reader needs the same lock, and how `wait` and `notifyAll` in a `while` loop turn that lock into a bounded buffer.
4. To a colleague who says "on x86 visibility bugs cannot happen, and a write from a second ago is always visible": why the memory model exists, the happens-before rules, how to prove that a read sees a write, and what `volatile` adds and still does not give.
5. To a teammate writing a lazily created, reloadable configuration holder: the idioms that publish an object safely, what `final` fields guarantee and how a `this` escape breaks it, why double-checked locking needs its field to be `volatile`, and when the holder-class idiom of [Q08.12](08-jvm-memory-and-class-loading.md#q08-12) is simpler.
6. To an on-call engineer after some users saw another tenant's data: how `ThreadLocal` stores its values, why pooled threads keep them, where `remove()` belongs, what `InheritableThreadLocal` copies and when, and how to choose confinement, immutability, delegation or a lock for each piece of request state.

**Flashcards.**

<details><summary>You call <code>worker.run()</code> instead of <code>worker.start()</code>. Which thread runs the task?</summary>

The calling thread: `run()` is an ordinary method and no new thread is created. A second `start()` on one `Thread` throws `IllegalThreadStateException` ([Q11.03](#q11-03)).

</details>

<details><summary><code>main</code> returns while a non-daemon thread is still working. Does the JVM exit?</summary>

No: it exits when the last non-daemon thread ends. Had the worker been a daemon, the JVM would exit without it, and its `finally` might never run ([Q11.05](#q11-05)).

</details>

<details><summary>A thread is waiting to acquire a <code>ReentrantLock</code>. Which state does <code>getState()</code> report?</summary>

`WAITING` (or `TIMED_WAITING` for a timed `tryLock`): the thread is parked. `BLOCKED` is only for a thread waiting to enter a `synchronized` monitor ([Q11.07](#q11-07)).

</details>

<details><summary>You catch <code>InterruptedException</code> in a method that cannot rethrow it. What must the <code>catch</code> block do?</summary>

Call `Thread.currentThread().interrupt()` to restore the status, which was cleared when the exception was thrown; logging alone loses the request to stop ([Q11.10](#q11-10)).

</details>

<details><summary>Does a <code>static synchronized</code> method exclude a <code>synchronized</code> instance method of the same class?</summary>

No: one locks the `Class` object's monitor and the other the instance's, so they run at the same time ([Q11.14](#q11-14)).

</details>

<details><summary>Why does <code>wait()</code> belong in a <code>while</code> loop rather than under an <code>if</code>?</summary>

A woken thread must re-acquire the monitor, another thread may change the condition first, `notifyAll` wakes threads whose condition is still false, and the JLS permits spurious wake-ups ([Q11.18](#q11-18)).

</details>

<details><summary>Two threads run <code>count++</code> on a <code>volatile int</code>. Can updates be lost?</summary>

Yes: `volatile` makes each read and each write visible, but the read and the write stay two actions. Use an atomic class or a lock ([Q11.22](#q11-22)).

</details>

<details><summary>One thread writes a plain field; another reads it ten seconds later. Is the read guaranteed to see the write?</summary>

No: only a happens-before chain guarantees it, and elapsed time is not one. A spin loop on a plain flag may never end ([Q11.20](#q11-20), [Q11.21](#q11-21)).

</details>

<details><summary>In double-checked locking, which field must be <code>volatile</code>, and why?</summary>

The instance field: callers on the fast path read it without ever locking, so only a `volatile` write and read order the constructor's writes before their use ([Q11.25](#q11-25)).

</details>

<details><summary><code>ThreadLocal</code> keys are weak references. Can a <code>ThreadLocal</code> still leak on a pool thread?</summary>

Yes: the value is held strongly by the thread's map, and a pool thread does not end, so the value stays until `remove()` runs; call it in a `finally` ([Q11.27](#q11-27), [Q11.28](#q11-28)).

</details>

## Connections
- **Builds on:**
  - [01. OOP fundamentals § 4. Classes, objects, references and pass-by-value](01-java-oop-fundamentals.md#4-classes-objects-references-and-pass-by-value), the difference between a reference and the object it points at, which is why a local variable is confined but the object behind it may be shared ([§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)).
  - [08. JVM memory and class loading § 1. Runtime data areas](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), the per-thread stacks and shared heap behind [§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)'s "what threads share".
  - [08. JVM memory and class loading § 2. Object layout](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers), the mark word whose lock states implement [§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)'s monitors.
  - [08. JVM memory and class loading § 4. Class loading, linking and initialization](08-jvm-memory-and-class-loading.md#4-class-loading-linking-and-initialization) and [Q08.12](08-jvm-memory-and-class-loading.md#q08-12), the initialization lock that makes a static initializer one of [§10](#10-safe-publication-final-fields-and-double-checked-locking)'s publication idioms and the holder class an alternative to double-checked locking.
  - [02. Equality, immutability and records § 5. Immutability](02-java-equality-immutability-records.md#5-immutability), the design rules that [§10](#10-safe-publication-final-fields-and-double-checked-locking) gives memory-model guarantees and [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization) turns into a strategy, and [Q02.22](02-java-equality-immutability-records.md#q02-22), the boxed-value lock that [Q11.16](#q11-16) links instead of repeating.
  - [04. Collections internals, Q04.08](04-java-collections-internals.md#q04-08), `Vector`'s per-method locks, which leave [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)'s compound actions racing.
  - [06. Exceptions, strings and I/O § 5. Uncaught exceptions](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions) and [Q06.04](06-java-exceptions-strings-io.md#q06-04), the handler and the daemon `finally` that [§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities) builds on.
  - [05. Lambdas, streams and `Optional` § 8. Parallel streams](05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool), the JDK's own parallelism that [§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law) bounds with Amdahl's Law.
  - [07. Modern language features § 10. Migration paths](07-java-modern-language-features.md#10-migration-paths-from-java-8-to-25), the timeline of `Thread.stop` and `suspend` whose dangers [§4](#4-interruption-cooperative-cancellation-and-interruptedexception) and [Q11.11](#q11-11) explain.
  - [10. JVM performance and troubleshooting § 7. Thread dumps](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention), where [§3](#3-thread-states-and-scheduling-sleep-join-and-yield)'s states and [§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)'s monitors appear as dump lines.
- **Read next:** [12. Locks, atomics and concurrent collections](12-concurrency-locks-atomics-collections.md), because it supplies the tools this module names and stops short of: `ReentrantLock` and `Condition` for the timeouts, interruptible acquisition and separate wait sets that [§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy) and [§7](#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups) cannot give, atomics and CAS for the counter that [§9](#9-volatile-visibility-and-ordering-without-atomicity)'s `volatile` cannot make atomic, `ConcurrentHashMap`'s compound operations for [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)'s check-then-act, and deadlock and lock ordering.
- **Uses these ideas later:** [13. Executors and `CompletableFuture`](13-concurrency-executors-and-completablefuture.md) (pools that reuse [§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)'s threads, `Future` for the `Callable`'s result, `shutdownNow` built on [§4](#4-interruption-cooperative-cancellation-and-interruptedexception)'s interruption, and the pooled threads behind [§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)'s leaks); [14. Virtual threads](14-concurrency-virtual-threads.md) (always-daemon threads at `NORM_PRIORITY`, the cost of [§11](#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)'s thread-locals across millions of threads, scoped values and structured concurrency, the replacement [Q11.11](#q11-11) points to); [15. Spring IoC and bean lifecycle](15-spring-ioc-and-bean-lifecycle.md) (singleton beans shared by every request thread, the case [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)'s strategies are chosen for); [17. Spring transactions § 10. Optimistic and pessimistic locking](17-spring-transactions.md#10-optimistic-and-pessimistic-locking-retries-and-deadlocks) (the race condition of [§5](#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write) when the shared state is a database row and a JVM lock cannot reach the other instances); [40. Distributed systems fundamentals](40-distributed-systems-fundamentals.md) (horizontal scaling, where the shared database and coordination become [§1](#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)'s serial part); [54. Architect production scenarios](54-architect-production-scenarios.md) (the duplicate payment that [Q11.12](#q11-12)'s follow-up sends to idempotency rather than a lock).
- **Comparisons:** [React guide, 3.13 Workers and the main thread](../../react-full-stack-interview-guide/03-browser-and-web-platform.md#313-workers-and-the-main-thread), where a Web Worker has its own heap and talks to the main thread only by message passing, so the browser imposes [§12](#12-thread-safety-strategies-confinement-immutability-and-synchronization)'s confinement by construction; shared memory there is the opt-in `SharedArrayBuffer` with `Atomics`, which brings back exactly the visibility and atomicity questions of [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before) and [§9](#9-volatile-visibility-and-ordering-without-atomicity).
