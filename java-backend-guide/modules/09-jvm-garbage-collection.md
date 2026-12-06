# 09. JVM garbage collection

> **What this covers:** how the JVM decides which objects are garbage and reclaims them, and how to choose, size and read a collector in production. First reachability and GC roots, the generational hypothesis and the kinds of collection, and the algorithms underneath (mark-sweep, mark-compact, copying, concurrent marking and the barriers it needs). Then HotSpot's collectors in Java 25 (Serial, Parallel, G1, ZGC, Shenandoah) and how the JVM picks one, G1's regions, mixed collections and humongous objects, and how ZGC and Shenandoah compact while the application runs. Then the reference types, `Cleaner` and the end of finalization, and the operational side: heap sizing in containers, pause and throughput goals, reading a GC log, and the safepoints that can stop an application longer than any collection.
> **Prerequisites:** [08. JVM memory and class loading § 1. Runtime data areas: heap, stacks, Metaspace, code cache and native memory](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), [08. JVM memory and class loading § 2. Object layout: headers, compressed pointers and compact object headers](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers), [08. JVM memory and class loading § 3. Allocation: TLABs, escape analysis and scalar replacement](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement)
> **Leads to:** [10. JVM performance and troubleshooting](10-jvm-performance-and-troubleshooting.md), [11. Threads and the JMM](11-concurrency-threads-and-jmm.md), [14. Virtual threads](14-concurrency-virtual-threads.md), [44. Observability: logging, metrics and SLOs](44-observability-logging-metrics-slos.md)
> **Applies to:** Java 25, HotSpot (the OpenJDK JVM)
> **Study time:** ~6 hours reading + ~3 hours exercises
> **Short on time:** [1. Reachability, GC roots and what a collector guarantees](#1-reachability-gc-roots-and-what-a-collector-guarantees), [2. Generations: the generational hypothesis, young and old, minor, major and full collections](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections), [5. G1 in depth: regions, remembered sets, mixed collections and humongous objects](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects), [8. Sizing and tuning: heap size, pause goals, containers and GC logs](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs), then [Q09.13](#q09-13), [Q09.18](#q09-18), [Q09.23](#q09-23), [Q09.25](#q09-25) and the [Summary](#summary).
> **Labs:** [`labs/jvm/`](../labs/jvm/), package `dev.interview.jvm.m09`. Run: `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn -q -f java-backend-guide/labs/pom.xml -pl jvm -am verify`. Needs Docker: no.

## Contents

1. [Reachability, GC roots and what a collector guarantees](#1-reachability-gc-roots-and-what-a-collector-guarantees)
2. [Generations: the generational hypothesis, young and old, minor, major and full collections](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)
3. [Collection algorithms: mark-sweep, mark-compact, copying, concurrent marking and barriers](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)
4. [HotSpot collectors and how the JVM picks one](#4-hotspot-collectors-and-how-the-jvm-picks-one)
5. [G1 in depth: regions, remembered sets, mixed collections and humongous objects](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)
6. [ZGC and Shenandoah: concurrent compaction, load barriers and generational modes](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)
7. [Reference types, `Cleaner` and the end of finalization](#7-reference-types-cleaner-and-the-end-of-finalization)
8. [Sizing and tuning: heap size, pause goals, containers and GC logs](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)
9. [Safepoints and time-to-safepoint](#9-safepoints-and-time-to-safepoint)
- [Summary](#summary)
- [Question bank](#question-bank)
- [Hands-on exercises](#hands-on-exercises)
- [Check your understanding](#check-your-understanding)
- [Connections](#connections)

## 1. Reachability, GC roots and what a collector guarantees
<!-- TASK: SEC-M09-01 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M09-01 -->

## 2. Generations: the generational hypothesis, young and old, minor, major and full collections
<!-- TASK: SEC-M09-02 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M09-02 -->

## 3. Collection algorithms: mark-sweep, mark-compact, copying, concurrent marking and barriers
<!-- TASK: SEC-M09-03 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M09-03 -->

## 4. HotSpot collectors and how the JVM picks one
<!-- TASK: SEC-M09-04 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M09-04 -->

## 5. G1 in depth: regions, remembered sets, mixed collections and humongous objects
<!-- TASK: SEC-M09-05 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M09-05 -->

## 6. ZGC and Shenandoah: concurrent compaction, load barriers and generational modes
<!-- TASK: SEC-M09-06 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M09-06 -->

## 7. Reference types, `Cleaner` and the end of finalization
<!-- TASK: SEC-M09-07 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M09-07 -->

## 8. Sizing and tuning: heap size, pause goals, containers and GC logs
<!-- TASK: SEC-M09-08 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M09-08 -->

## 9. Safepoints and time-to-safepoint
<!-- TASK: SEC-M09-09 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M09-09 -->

## Summary
<!-- TASK: CLOSE-M09 -->
<!-- /TASK: CLOSE-M09 -->

## Question bank

<!-- TASK: QB-M09-01 -->
<a id="q09-01"></a>
### Q09.01 · Concept · What makes an object garbage: reachability from GC roots, objects not references, and cycles

<a id="q09-02"></a>
### Q09.02 · Concept · Does garbage collection prevent `OutOfMemoryError`? Leaks through live references, and what `System.gc()` really does

<a id="q09-03"></a>
### Q09.03 · Output · After this method returns, which of these objects can be collected: a cycle, a listener, a static cache entry, a captured local?

<a id="q09-04"></a>
### Q09.04 · Concept · The generational hypothesis: eden, survivors and the old generation, and why young collections are cheap

<a id="q09-05"></a>
### Q09.05 · Concept · Tenuring and promotion: object age, `MaxTenuringThreshold`, survivor overflow and premature promotion

<a id="q09-06"></a>
### Q09.06 · Difference · Minor vs major vs mixed vs full collections: what each collects, what stops, and why "major" is ambiguous

<a id="q09-07"></a>
### Q09.07 · Difference · Mark-sweep vs mark-compact vs copying: fragmentation, what each costs, and where HotSpot uses each

<!-- /TASK: QB-M09-01 -->

<!-- TASK: QB-M09-02 -->
<a id="q09-08"></a>
### Q09.08 · Concept · Concurrent marking and the tri-color invariant: the lost-object race, SATB and incremental update barriers

<a id="q09-09"></a>
### Q09.09 · Concept · Card tables and remembered sets: how a young collection avoids scanning the whole old generation

<a id="q09-10"></a>
### Q09.10 · Output · Which collector does each JVM run: one CPU, four CPUs, `-XX:+UseZGC -XX:-ZGenerational`, `-XX:+UseConcMarkSweepGC`?

<a id="q09-11"></a>
### Q09.11 · Trade-off · Throughput vs latency vs footprint: Serial, Parallel, G1, ZGC and Shenandoah, and when to change collector

<a id="q09-12"></a>
### Q09.12 · Difference · G1 vs CMS: what G1 replaced, why CMS was deprecated and removed, and what that means for old start scripts

<a id="q09-13"></a>
### Q09.13 · Concept · How G1 works: regions, the collection set, the pause-time goal, concurrent marking and mixed collections

<a id="q09-14"></a>
### Q09.14 · Production scenario · p99 latency jumps whenever a report endpoint runs; the G1 log shows humongous allocations and a full GC

<a id="q09-15"></a>
### Q09.15 · Concept · Reading a G1 GC log: pause kinds, causes, heap before and after, and the numbers to compute from it

<!-- /TASK: QB-M09-02 -->

<!-- TASK: QB-M09-03 -->
<a id="q09-16"></a>
### Q09.16 · Concept · How ZGC keeps pauses short: colored pointers, load barriers, concurrent relocation, and why it became generational

<a id="q09-17"></a>
### Q09.17 · Concept · Do concurrent collectors still stop the world? Their remaining pauses, allocation stalls and CPU cost

<a id="q09-18"></a>
### Q09.18 · Trade-off · p50 20 ms, p99 2 s: G1 or ZGC for a latency-sensitive service, and what to measure before switching

<a id="q09-19"></a>
### Q09.19 · Difference · Strong, soft, weak and phantom references: when each is cleared, reference queues, and what each is for

<a id="q09-20"></a>
### Q09.20 · Concept · Finalization: when `finalize` ran, why at most once, resurrection, and why it is deprecated for removal

<a id="q09-21"></a>
### Q09.21 · Design · Replace a finalizer: `AutoCloseable` plus a `Cleaner` safety net, and why the cleaning action must not capture the object

<a id="q09-22"></a>
### Q09.22 · Bug hunt · A `SoftReference` image cache keeps the heap full and turns every old collection into a long one

<!-- /TASK: QB-M09-03 -->

<!-- TASK: QB-M09-04 -->
<a id="q09-23"></a>
### Q09.23 · Concept · Heap sizing in containers: `-Xmx` vs `MaxRAMPercentage`, the 25% default, and the non-heap headroom

<a id="q09-24"></a>
### Q09.24 · Trade-off · "Give it a bigger heap": when it helps, when it makes pauses longer, and what live set and allocation rate decide

<a id="q09-25"></a>
### Q09.25 · Production scenario · API latency spikes with low CPU: proving or ruling out GC with logs, percentiles and safepoint data

<a id="q09-26"></a>
### Q09.26 · Production scenario · At 10x traffic the old generation fills and pauses stack up: an allocation storm traced through the GC log

<a id="q09-27"></a>
### Q09.27 · Concept · Safepoints and time-to-safepoint: what stops the world besides GC, how threads reach a safepoint, and `-Xlog:safepoint`

<a id="q09-28"></a>
### Q09.28 · Bug hunt · The GC pause was 3 ms but the application stopped for 600 ms: find the loop that delays the safepoint

<!-- /TASK: QB-M09-04 -->

## Hands-on exercises

<!-- TASK: EX-M09-01 -->
<a id="ex09-1"></a>
### Exercise 09.1 · A GC-log summarizer
<!-- /TASK: EX-M09-01 -->

<!-- TASK: EX-M09-02 -->
<a id="ex09-2"></a>
### Exercise 09.2 · Retire a finalizer: `AutoCloseable` plus a `Cleaner` safety net
<!-- /TASK: EX-M09-02 -->

<!-- TASK: EX-M09-03 -->
<a id="ex09-3"></a>
### Exercise 09.3 · Find and remove humongous allocations
<!-- /TASK: EX-M09-03 -->

## Check your understanding
<!-- TASK: CLOSE-M09 -->
<!-- /TASK: CLOSE-M09 -->

## Connections
<!-- TASK: CLOSE-M09 -->
<!-- /TASK: CLOSE-M09 -->
