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

As *n* grows, *p* / *n* goes to zero and the speed-up approaches 1 / (1 − *p*), however many processors you add. The lab computes the formula and the table below [Lab: SpeedupTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/SpeedupTest.java):

| Parallel fraction *p* | 8 processors | 32 processors | Ceiling 1 / (1 − *p*) |
|---|---|---|---|
| 0.50 | 1.78 | 1.94 | 2 |
| 0.90 | 4.71 | 7.80 | 10 |
| 0.95 | 5.93 | 12.55 | 20 |
| 0.99 | 7.48 | 24.43 | 100 |

The statement job of the opening story is the 0.90 row: 32 threads give 7.80, so 8 s becomes about 1.03 s. Even a 1% serial part caps the speed-up at 100. In a backend, the serial part is rarely an explicit "single-threaded step": it is a global lock that every thread takes ([§6](#6-synchronized-monitors-intrinsic-locks-and-reentrancy)), one hot database row that every transaction updates ([17](17-spring-transactions.md)), a connection pool smaller than the thread pool ([22](22-jdbc-and-connection-pooling.md)), or a single consumer per message partition ([30](30-kafka-fundamentals.md)). The formula is also optimistic: it assumes the parallel part divides perfectly and that coordination is free. Real systems add contention and coordination as *n* grows, so measured throughput can stop rising before the curve says, or fall ([Q11.29](#q11-29)).

**Gustafson's Law: when the work grows with the machine.** Amdahl's Law fixes the work and asks how much faster it finishes. Often the question is the other one: with *n* processors, how much more work can be done in the same time? Let *p* now be the fraction of the run time on the *n*-processor machine spent in the parallel part. The same work on one processor would take (1 − *p*) + *p* · *n*, so the scaled speed-up is

S(*n*) = (1 − *p*) + *p* · *n*

which grows linearly with *n*: with *p* = 0.9, 32 processors do 28.9 times the work of one in the same time [Lab: SpeedupTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s01/SpeedupTest.java). The two laws do not contradict each other; they answer different questions. The latency of one request is an Amdahl question. The throughput of a server handling many independent requests is closer to a Gustafson question, as long as the requests do not share a serial resource.

**Bounds of thread scaling and horizontal scaling.** For CPU-bound work, more runnable threads than available processors cannot add parallelism, only switching. For I/O-bound work, threads mostly wait, so many more threads than cores can help, until the limit moves somewhere else: the downstream service, the connection pool, memory for thread stacks, or the number of platform threads the system can create; executors and pool sizing are [13](13-concurrency-executors-and-completablefuture.md)'s subject and virtual threads, which remove the thread-count limit for waiting tasks, are [14](14-concurrency-virtual-threads.md)'s. Horizontal scaling (more instances instead of more threads) has the same shape: it scales the work each instance does alone, and the shared database, distributed locks and coordination become the serial part ([40](40-distributed-systems-fundamentals.md), [41](41-microservices-architecture.md)).

### Code

The first example shows what threads share and what they keep to themselves. The approach: give each worker its own slot in one shared array, let it count in a local variable, and read the array after every worker has finished.

1. Allocate one `int[]` on the heap; every worker's lambda captures a reference to it.
2. Start one platform thread per worker with `Thread.ofPlatform().name(...).start(...)` ([§2](#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)); each counts in a local variable on its own stack.
3. Each worker writes its local result into its own slot of the shared array, so no two threads write the same element.
4. `join()` waits for every worker to end; it also guarantees that the joining thread sees what the worker wrote ([§3](#3-thread-states-and-scheduling-sleep-join-and-yield), [§8](#8-the-java-memory-model-visibility-reordering-and-happens-before)).

```java
package dev.interview.concurrency.m11.s01;

// Threads share the heap and keep their locals on their own stacks (M11 §1).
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

// Amdahl's and Gustafson's laws as plain functions (M11 §1). p is the fraction of the run time that can run in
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

- **Oversubscription.** A CPU-bound pool larger than the available processors does not run faster: the extra threads wait in the operating system's run queue, and the switches between them cost time and CPU cache contents. Under load this shows as CPU at the container's limit (or throttled, [49](49-containers-kubernetes-and-aws.md)) with latency rising and throughput flat. Size CPU-bound parallelism from `Runtime.availableProcessors()`, which follows the container's CPU limit ([10 §10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)).
- **A thread per request or per task, without a bound.** Each platform thread reserves a stack and kernel resources, so creating them in proportion to traffic ends in native memory pressure, the container's memory limit, or `OutOfMemoryError: unable to create native thread: possibly out of memory or process/resource limits reached` ([10 §9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means), [10 §10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)). Watch the live platform thread count (`ThreadMXBean.getThreadCount()`, and its peak, `getPeakThreadCount()`) over time [Doc: `ThreadMXBean` Javadoc 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html); a count that grows with traffic and never comes back down is a missing bound. Bounded pools are [13](13-concurrency-executors-and-completablefuture.md)'s subject.
- **More threads against a serial bottleneck.** When throughput stops rising as threads are added and CPU is far from busy, the work is waiting on a serial part: a lock, a pool, a row. Thread dumps show many threads `BLOCKED` on the same monitor or waiting in the same pool ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), and JDK Flight Recorder records monitor contention events ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)). Adding threads past that point only lengthens the queue. [Q11.29](#q11-29) works through this incident.
- **Counting threads in the wrong place.** Java-level counts (`ThreadMXBean`, a thread dump's Java threads) miss the JVM's own threads, which the operating system still counts as tasks of the process [Lab: HotThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m10/s11/HotThreadsTest.java).

### Best practices and anti-patterns

- **Estimate the serial fraction before adding threads**, because Amdahl's Law caps the gain at 1 / (1 − *p*): with 10% serial work no pool size gives more than 10 times, and the last threads add almost nothing.
- **Size CPU-bound parallelism from `Runtime.availableProcessors()`, read where it applies**, because more runnable CPU-bound threads than processors only add switching, and the value follows the container's CPU limit.
- **Run tasks on a bounded pool instead of creating a thread per task**, because platform threads "may be a limited resource" and an unbounded count fails under load; executors are [13](13-concurrency-executors-and-completablefuture.md)'s.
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
<!-- TASK: SEC-M11-02 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M11-02 -->

## 3. Thread states and scheduling: `sleep`, `join` and `yield`
<!-- TASK: SEC-M11-03 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M11-03 -->

## 4. Interruption: cooperative cancellation and `InterruptedException`
<!-- TASK: SEC-M11-04 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M11-04 -->

## 5. Race conditions and atomicity: check-then-act and read-modify-write
<!-- TASK: SEC-M11-05 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M11-05 -->

## 6. `synchronized`: monitors, intrinsic locks and reentrancy
<!-- TASK: SEC-M11-06 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M11-06 -->

## 7. `wait`, `notify` and `notifyAll`: guarded blocks and spurious wake-ups
<!-- TASK: SEC-M11-07 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M11-07 -->

## 8. The Java Memory Model: visibility, reordering and happens-before
<!-- TASK: SEC-M11-08 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M11-08 -->

## 9. `volatile`: visibility and ordering without atomicity
<!-- TASK: SEC-M11-09 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M11-09 -->

## 10. Safe publication, `final` fields and double-checked locking
<!-- TASK: SEC-M11-10 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M11-10 -->

## 11. `ThreadLocal`: per-thread state, leaks in pools and `InheritableThreadLocal`
<!-- TASK: SEC-M11-11 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M11-11 -->

## 12. Thread-safety strategies: confinement, immutability and synchronization
<!-- TASK: SEC-M11-12 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M11-12 -->

## Summary
<!-- TASK: CLOSE-M11 -->
<!-- /TASK: CLOSE-M11 -->

## Question bank

<!-- TASK: QB-M11-01 -->
<a id="q11-01"></a>
### Q11.01 · Concept · Processes vs threads: what threads share, what each one owns, and what a context switch costs

<a id="q11-02"></a>
### Q11.02 · Difference · Concurrency vs parallelism, and what Amdahl's Law and Gustafson's Law say about adding threads

<a id="q11-03"></a>
### Q11.03 · Output · `start()` vs `run()`: which thread runs the task, and what happens when you call `start()` twice

<a id="q11-04"></a>
### Q11.04 · Difference · Subclassing `Thread` vs passing a `Runnable` vs submitting a `Callable`: what each can return or throw, and which to use

<a id="q11-05"></a>
### Q11.05 · Output · Daemon and user threads: when does the JVM exit, can `main` be a daemon, and when must `setDaemon` be called?

<a id="q11-06"></a>
### Q11.06 · Concept · Thread priorities and the scheduler: what a priority guarantees, and preemption vs time slicing

<a id="q11-07"></a>
### Q11.07 · Output · Which `Thread.State` does a thread report while sleeping, waiting for a monitor, in `wait()`, blocked in socket I/O, and after it ends?

<a id="q11-08"></a>
### Q11.08 · Difference · `sleep` vs `wait` vs `join` vs `yield`: who waits for what, which releases the monitor, and which respond to interruption

<!-- /TASK: QB-M11-01 -->

<!-- TASK: QB-M11-02 -->
<a id="q11-09"></a>
### Q11.09 · Concept · The interruption protocol: what `interrupt()` does to a running, sleeping, waiting and I/O-blocked thread

<a id="q11-10"></a>
### Q11.10 · Production scenario · Bug hunt · The Cancel button does nothing: a worker catches `InterruptedException`, logs it and keeps going

<a id="q11-11"></a>
### Q11.11 · Concept · `stop`, `suspend`, `resume` and `ThreadGroup`: why they were unsafe, what they do in Java 25, and what replaced them

<a id="q11-12"></a>
### Q11.12 · Output · Two threads increment a shared `int` 10,000 times each: what can it print, and why?

<a id="q11-13"></a>
### Q11.13 · Difference · Race condition vs data race: why a program can have either one without the other

<a id="q11-14"></a>
### Q11.14 · Concept · How `synchronized` works: monitors, instance vs class locks, reentrancy, and what other threads can run meanwhile

<a id="q11-15"></a>
### Q11.15 · Output · Which of these `synchronized` blocks compile, and which one does not protect the counter?

<a id="q11-16"></a>
### Q11.16 · Bug hunt · Locking on the wrong object: a static field guarded by an instance lock, a string literal and a reassigned lock field

<!-- /TASK: QB-M11-02 -->

<!-- TASK: QB-M11-03 -->
<a id="q11-17"></a>
### Q11.17 · Concept · `wait`, `notify` and `notifyAll`: the guarded-block pattern, why `wait` sits in a loop, and `IllegalMonitorStateException`

<a id="q11-18"></a>
### Q11.18 · Bug hunt · A hand-written bounded buffer uses `if` instead of `while` around `wait`: find the consumer that takes from an empty buffer

<a id="q11-19"></a>
### Q11.19 · Concept · Why the Java Memory Model exists: caches, store buffers and compiler reordering, and what a data race allows

<a id="q11-20"></a>
### Q11.20 · Concept · Happens-before: the rules, transitivity, and how to prove that a read sees a write

<a id="q11-21"></a>
### Q11.21 · Output · A worker spins on a plain `boolean` stop flag that `main` sets: does it stop, and what changes with `volatile`?

<a id="q11-22"></a>
### Q11.22 · Difference · `volatile` vs `synchronized` vs atomics: visibility, ordering and atomicity, and why `volatile count++` still loses updates

<a id="q11-23"></a>
### Q11.23 · Concept · Can a `long` be torn? Non-atomic 64-bit writes, word tearing, and what `volatile` adds

<a id="q11-24"></a>
### Q11.24 · Concept · Safe publication: the idioms that make an object's state visible, and what an unsafely published object can show

<!-- /TASK: QB-M11-03 -->

<!-- TASK: QB-M11-04 -->
<a id="q11-25"></a>
### Q11.25 · Bug hunt · Double-checked locking without `volatile`: what a second thread can observe, and the correct versions

<a id="q11-26"></a>
### Q11.26 · Output · `this` escapes the constructor: a listener registered before a `final` field is assigned reads it. What does it see?

<a id="q11-27"></a>
### Q11.27 · Concept · `ThreadLocal` internals: `ThreadLocalMap`, weak keys and strong values, stale entries, and `InheritableThreadLocal`

<a id="q11-28"></a>
### Q11.28 · Production scenario · After a deploy, some users intermittently see another tenant's data: a `ThreadLocal` request context on pooled threads

<a id="q11-29"></a>
### Q11.29 · Production scenario · Throughput stops rising after 8 threads on a 32-core machine and CPU sits at 30%: one lock and Amdahl's Law

<a id="q11-30"></a>
### Q11.30 · Trade-off · Confinement vs immutability vs locking vs a thread-safe library class: choosing a thread-safety strategy

<!-- /TASK: QB-M11-04 -->

## Hands-on exercises

<!-- TASK: EX-M11-01 -->
<a id="ex11-1"></a>
### Exercise 11.1 · A cancellable worker
<!-- /TASK: EX-M11-01 -->

<!-- TASK: EX-M11-02 -->
<a id="ex11-2"></a>
### Exercise 11.2 · A bounded buffer with `wait` and `notifyAll`
<!-- /TASK: EX-M11-02 -->

<!-- TASK: EX-M11-03 -->
<a id="ex11-3"></a>
### Exercise 11.3 · Safe lazy initialization and configuration reload
<!-- /TASK: EX-M11-03 -->

<!-- TASK: EX-M11-04 -->
<a id="ex11-4"></a>
### Exercise 11.4 · A request context that does not leak across pooled threads
<!-- /TASK: EX-M11-04 -->

## Check your understanding
<!-- TASK: CLOSE-M11 -->
<!-- /TASK: CLOSE-M11 -->

## Connections
<!-- TASK: CLOSE-M11 -->
<!-- /TASK: CLOSE-M11 -->
