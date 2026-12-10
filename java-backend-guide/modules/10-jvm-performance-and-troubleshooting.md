# 10. JVM performance and troubleshooting

> **What this covers:** how the JVM turns bytecode into fast machine code, and how to find out what a running JVM is doing when it is slow, stuck or out of memory. First the interpreter, the C1 and C2 compilers and tiered compilation, what the JIT does with a profile (inlining, devirtualization, deoptimization), and the start-up and warm-up work that class data sharing and the ahead-of-time cache remove. Then how to measure honestly with JMH, and the diagnostic toolbox: `jcmd` and its older siblings, JDK Flight Recorder, thread dumps and heap dumps. Last, what each `OutOfMemoryError` means, why a container kills a JVM whose heap looks fine, Native Memory Tracking, and a playbook for CPU spikes, slow leaks and peak-hour OOMs.
> **Prerequisites:** [08. JVM memory and class loading § 1. Runtime data areas: heap, stacks, Metaspace, code cache and native memory](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), [08. JVM memory and class loading § 3. Allocation: TLABs, escape analysis and scalar replacement](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement), [09. JVM garbage collection § 8. Sizing and tuning: heap size, pause goals, containers and GC logs](09-jvm-garbage-collection.md#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs), [09. JVM garbage collection § 9. Safepoints and time-to-safepoint](09-jvm-garbage-collection.md#9-safepoints-and-time-to-safepoint)
> **Leads to:** [11. Threads and the JMM](11-concurrency-threads-and-jmm.md), [12. Locks, atomics and concurrent collections](12-concurrency-locks-atomics-collections.md), [13. Executors and `CompletableFuture`](13-concurrency-executors-and-completablefuture.md), [21. Spring Boot Actuator and operations](21-spring-boot-actuator-and-operations.md), [44. Observability: logging, metrics and SLOs](44-observability-logging-metrics-slos.md), [49. Containers, Kubernetes and AWS](49-containers-kubernetes-and-aws.md), [54. Architect production scenarios](54-architect-production-scenarios.md)
> **Applies to:** Java 25, HotSpot (the OpenJDK JVM), JMH 1.37
> **Study time:** ~7 hours reading + ~4 hours exercises
> **Short on time:** [1. How the JVM runs your code: the interpreter, C1, C2 and tiered compilation](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation), [7. Thread dumps: states, deadlocks and contention](#7-thread-dumps-states-deadlocks-and-contention), [9. `OutOfMemoryError` kinds and what each one means](#9-outofmemoryerror-kinds-and-what-each-one-means), [11. A troubleshooting playbook: CPU spikes, slow leaks and peak-hour OOM](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom), then [Q10.01](#q10-01), [Q10.16](#q10-16), [Q10.23](#q10-23), [Q10.25](#q10-25), [Q10.30](#q10-30) and the [Summary](#summary).
> **Labs:** [`labs/jvm/`](../labs/jvm/), package `dev.interview.jvm.m10`. Run: `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn -q -f java-backend-guide/labs/pom.xml -pl jvm -am verify`. Needs Docker: no.

## Contents

1. [How the JVM runs your code: the interpreter, C1, C2 and tiered compilation](#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)
2. [What the JIT does: inlining, devirtualization, intrinsics and deoptimization](#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)
3. [Warm-up and start-up: class data sharing and the ahead-of-time cache](#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)
4. [Microbenchmarking with JMH, and why naive timing lies](#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)
5. [The diagnostic command-line tools: `jcmd`, `jstack`, `jmap`, `jstat` and `jinfo`](#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo)
6. [Profiling with JDK Flight Recorder and Mission Control](#6-profiling-with-jdk-flight-recorder-and-mission-control)
7. [Thread dumps: states, deadlocks and contention](#7-thread-dumps-states-deadlocks-and-contention)
8. [Heap dumps and memory leaks: capture, dominator trees and retained size](#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)
9. [`OutOfMemoryError` kinds and what each one means](#9-outofmemoryerror-kinds-and-what-each-one-means)
10. [Containers and native memory: OOMKilled vs Java OOM, and Native Memory Tracking](#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)
11. [A troubleshooting playbook: CPU spikes, slow leaks and peak-hour OOM](#11-a-troubleshooting-playbook-cpu-spikes-slow-leaks-and-peak-hour-oom)
- [Summary](#summary)
- [Question bank](#question-bank)
- [Hands-on exercises](#hands-on-exercises)
- [Check your understanding](#check-your-understanding)
- [Connections](#connections)

## 1. How the JVM runs your code: the interpreter, C1, C2 and tiered compilation
<!-- TASK: SEC-M10-01 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-01 -->

## 2. What the JIT does: inlining, devirtualization, intrinsics and deoptimization
<!-- TASK: SEC-M10-02 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-02 -->

## 3. Warm-up and start-up: class data sharing and the ahead-of-time cache
<!-- TASK: SEC-M10-03 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-03 -->

## 4. Microbenchmarking with JMH, and why naive timing lies
<!-- TASK: SEC-M10-04 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-04 -->

## 5. The diagnostic command-line tools: `jcmd`, `jstack`, `jmap`, `jstat` and `jinfo`
<!-- TASK: SEC-M10-05 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-05 -->

## 6. Profiling with JDK Flight Recorder and Mission Control
<!-- TASK: SEC-M10-06 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-06 -->

## 7. Thread dumps: states, deadlocks and contention
<!-- TASK: SEC-M10-07 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-07 -->

## 8. Heap dumps and memory leaks: capture, dominator trees and retained size
<!-- TASK: SEC-M10-08 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-08 -->

## 9. `OutOfMemoryError` kinds and what each one means
<!-- TASK: SEC-M10-09 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-09 -->

## 10. Containers and native memory: OOMKilled vs Java OOM, and Native Memory Tracking
<!-- TASK: SEC-M10-10 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-10 -->

## 11. A troubleshooting playbook: CPU spikes, slow leaks and peak-hour OOM
<!-- TASK: SEC-M10-11 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M10-11 -->

## Summary
<!-- TASK: CLOSE-M10 -->
<!-- /TASK: CLOSE-M10 -->

## Question bank

<!-- TASK: QB-M10-01 -->
<a id="q10-01"></a>
### Q10.01 · Concept · How does the JVM run your bytecode: the interpreter, C1, C2 and tiered compilation

<a id="q10-02"></a>
### Q10.02 · Output · What does `-XX:+PrintCompilation` print for this hot method and this long loop: tiers, `%` and "made not entrant"

<a id="q10-03"></a>
### Q10.03 · Concept · Inlining and devirtualization: monomorphic, bimorphic and megamorphic call sites, and why a third implementation can slow a hot path

<a id="q10-04"></a>
### Q10.04 · Bug hunt · A hot method gets slower every time a rare error path runs: find the deoptimization

<a id="q10-05"></a>
### Q10.05 · Concept · The code cache: what it holds, segmented code cache, and what happens when it fills

<a id="q10-06"></a>
### Q10.06 · Concept · Warm-up: why the first requests after a deploy are slow, and the options (warm-up traffic, readiness, AOT cache profiles)

<a id="q10-07"></a>
### Q10.07 · Difference · CDS vs AppCDS vs dynamic archives vs the AOT cache vs a GraalVM native image

<a id="q10-08"></a>
### Q10.08 · Production scenario · Start-up takes 40 s on 1-CPU pods and the probe restarts the pod in a loop: what the JVM side can fix

<!-- /TASK: QB-M10-01 -->

<!-- TASK: QB-M10-02 -->
<a id="q10-09"></a>
### Q10.09 · Bug hunt · This `System.nanoTime()` loop "proves" a 40× speed-up: find what it really measured

<a id="q10-10"></a>
### Q10.10 · Concept · How JMH makes a benchmark fair: forks, warm-up and measurement iterations, modes, state scopes and `Blackhole`

<a id="q10-11"></a>
### Q10.11 · Trade-off · Microbenchmark vs load test vs production profile: which question each one answers

<a id="q10-12"></a>
### Q10.12 · Concept · `jcmd`, `jstack`, `jmap`, `jstat` and `jinfo`: what each does, the attach mechanism, and which commands stop the application

<a id="q10-13"></a>
### Q10.13 · Concept · JDK Flight Recorder: events, settings, continuous recording, dumping on demand, and its overhead

<a id="q10-14"></a>
### Q10.14 · Difference · Sampling vs instrumenting profilers, safepoint bias, and where JFR and async-profiler fit

<a id="q10-15"></a>
### Q10.15 · Concept · Reading a CPU profile and an allocation profile: flame graphs, hot methods vs hot paths, and allocation sites

<!-- /TASK: QB-M10-02 -->

<!-- TASK: QB-M10-03 -->
<a id="q10-16"></a>
### Q10.16 · Concept · Thread states in a dump: RUNNABLE, BLOCKED, WAITING, TIMED_WAITING, and what each lock line means

<a id="q10-17"></a>
### Q10.17 · Output · Read this thread dump: which threads are deadlocked, on which locks, and which thread would you look at first?

<a id="q10-18"></a>
### Q10.18 · Production scenario · Every request thread is busy, CPU is idle and latency explodes: three thread dumps show pool starvation

<a id="q10-19"></a>
### Q10.19 · Design · A diagnostics policy for production: which flags, recordings and logs are on before the incident, and where artifacts go

<a id="q10-20"></a>
### Q10.20 · Concept · Shallow vs retained size, the dominator tree and paths to GC roots: how a heap analyser finds a leak

<a id="q10-21"></a>
### Q10.21 · Difference · A leak vs a large working set: post-GC occupancy trends, and why "memory is high" proves nothing

<a id="q10-22"></a>
### Q10.22 · Production scenario · Memory grows for four days, then `OutOfMemoryError`: the leak hunt from histograms to a heap-dump diff

<!-- /TASK: QB-M10-03 -->

<!-- TASK: QB-M10-04 -->
<a id="q10-23"></a>
### Q10.23 · Concept · `OutOfMemoryError` kinds: each message, which memory ran out, and the first evidence to collect

<a id="q10-24"></a>
### Q10.24 · Output · Which `OutOfMemoryError` message does each of these four programs end with?

<a id="q10-25"></a>
### Q10.25 · Difference · OOMKilled (exit 137) vs a Java `OutOfMemoryError`: who stops the process and what evidence each leaves

<a id="q10-26"></a>
### Q10.26 · Concept · Native Memory Tracking: summary, detail, baseline and diff, and what NMT cannot see

<a id="q10-27"></a>
### Q10.27 · Production scenario · The heap is flat but RSS grows until the pod is OOMKilled at peak hour: hunting off-heap growth

<a id="q10-28"></a>
### Q10.28 · Concept · What the JVM learns from the container: `Runtime.availableProcessors()`, `maxMemory()`, CPU limits and the pools sized from them

<a id="q10-29"></a>
### Q10.29 · Production scenario · One pod at 100% CPU: from `top -H` to a thread dump to the method, and the usual causes

<a id="q10-30"></a>
### Q10.30 · Trade-off · p50 is fine and p99 is bad: the order in which to rule out GC, safepoints, locks, pools and downstream calls

<!-- /TASK: QB-M10-04 -->

## Hands-on exercises

<!-- TASK: EX-M10-01 -->
<a id="ex10-1"></a>
### Exercise 10.1 · Benchmark it right
<!-- /TASK: EX-M10-01 -->

<!-- TASK: EX-M10-02 -->
<a id="ex10-2"></a>
### Exercise 10.2 · A thread-dump analyser
<!-- /TASK: EX-M10-02 -->

<!-- TASK: EX-M10-03 -->
<a id="ex10-3"></a>
### Exercise 10.3 · Find and fix a slow leak
<!-- /TASK: EX-M10-03 -->

## Check your understanding
<!-- TASK: CLOSE-M10 -->
<!-- /TASK: CLOSE-M10 -->

## Connections
<!-- TASK: CLOSE-M10 -->
<!-- /TASK: CLOSE-M10 -->
