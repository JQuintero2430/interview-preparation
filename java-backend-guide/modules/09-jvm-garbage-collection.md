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
### The problem it solves

A team runs out of memory after four days of uptime. Its code review checklist says "set references to `null` when you are done, to help the GC", and the request handlers obey: every local is nulled before `return`. The heap still grows by a few megabytes an hour until the JVM throws `OutOfMemoryError: Java heap space`, and the heap dump shows the reason in a minute: a `static` map of sessions that something adds to on login and nothing removes from on logout. Another team calls `System.gc()` after every batch of an import job "to keep the heap clean"; the job gets twice as slow, and its GC log is full of `Pause Full (System.gc())` lines. Both teams tried to steer the collector without knowing what it decides. This section answers the two questions behind both incidents: which objects the JVM may reclaim (the ones no chain of references from a *root* reaches, whatever the code nulls), and what the specifications and `System.gc()` actually promise (much less than the teams assumed).

### Mental model

Think of the heap as a building and the collector as an inspector who enters only through the building's doors and walks every corridor that leads on from them. The doors are the **GC roots**: references the JVM knows are in use without looking further, such as the local variables of running methods and the static fields of loaded classes. The corridors are references from one object to another. Every room the inspector reaches is **live** and stays; every room the inspector never reaches is garbage and is reused, however many corridors connect it to other unreached rooms. The inspector never asks whether anyone will *use* a room again. A storage room full of files nobody will ever read, reached from the lobby, stays forever: that is a memory leak in a garbage-collected language.

```mermaid
flowchart LR
    subgraph Roots["GC roots"]
        T["thread stack:<br/>local variable"]
        S["static field:<br/>SessionRegistry.SESSIONS"]
        J["JNI global handle"]
    end
    T --> O1["Order"] --> O2["LineItem"]
    S --> M["Map"] --> E1["session (closed,<br/>never removed)"]
    J --> N["native-owned object"]
    A["Node a"] --> B["Node b"]
    B --> A
```

What to notice: the cycle `a ⇄ b` has two references pointing at each of its objects and is still garbage, because no path from a root reaches it; the closed session has no user left and is still live, because the static map reaches it. Reachability decides, never a count of references, and never whether the program still needs the object.

### How it actually works

**What the specifications promise.** The JVM Specification says heap storage "is reclaimed by an automatic storage management system (known as a garbage collector); objects are never explicitly deallocated", and that the JVM "assumes no particular type of automatic storage management system, and the storage management technique may be chosen according to the implementor's system requirements" [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3). The language defines when an object may go: a **reachable** object "can be accessed in any potential continuing computation from any live thread", and an **unreachable** object "cannot be reached" by that or by a finalizer [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). (The middle state, *finalizer-reachable*, exists only for finalization, which [§7](#7-reference-types-cleaner-and-the-end-of-finalization) retires.) Neither specification says *when* an unreachable object is reclaimed, which algorithm finds it, or that it is reclaimed at all before the program exits. Everything else in this module, generations, pauses and collectors, is what HotSpot chose within that freedom. Two consequences follow. A collector reclaims **objects**, never variables or references: a reference is a value inside a frame or a field, and it disappears with its frame or object. And an object that is reachable is never reclaimed, however useless it is.

**Tracing, not counting.** HotSpot's collectors find the live objects by **tracing**: start from the roots, follow every reference, and mark what is reached; the rest is garbage. How marking, sweeping and copying are done, and how a collector does it while the application runs, is [§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers); the idea alone settles the classic question about cycles. A collector that counts references frees an object when its count drops to zero, so two objects that point at each other keep each other's count at one forever; CPython counts references, and its cycle-detecting collector exists because it "supplements the reference counting already used in Python" [Doc: Python 3 `gc` module](https://docs.python.org/3/library/gc.html). Tracing never sees the cycle at all. In the lab, two `Node`s that link to each other, created in a helper method whose locals end when it returns, are collected: a `WeakReference` to one of them is cleared after a few `System.gc()` requests [Lab: ReachabilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java). (A `WeakReference` refers to an object without keeping it alive, so its clearing is how a test observes collection; [§7](#7-reference-types-cleaner-and-the-end-of-finalization) explains the reference types.)

**The roots in HotSpot.** [08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory) named the roots the specifications imply: thread frames, static fields of loaded classes, and objects native code holds. HotSpot's root processing for G1, the default collector ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)), shows the full list in JDK 25 [Src: HotSpot jdk-25-ga, g1RootProcessor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1RootProcessor.cpp):

- **Thread roots.** For every thread, the references in its stack frames, plus its JNI local references (the handles native code gets for the duration of a native call), its pending exception and the VM's internal handles for that thread [Src: HotSpot jdk-25-ga, javaThread.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/javaThread.cpp) [Src: HotSpot jdk-25-ga, thread.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/thread.cpp). Compiled frames are included: for each point where a collection may happen, the JIT records an *oop map* saying which registers and stack slots hold a reference, "a GC root for current frame" [Src: HotSpot jdk-25-ga, oopMap.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/oopMap.hpp). Virtual threads are the exception: their stacks live in the heap as stack chunk objects ([08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), [14](14-concurrency-virtual-threads.md)), and "unlike platform thread stacks, virtual thread stacks are not GC roots", so a collector that scans the heap concurrently does not have to traverse them in a stop-the-world pause [Doc: JEP 444](https://openjdk.org/jeps/444).
- **The class loader data graph (CLDG).** HotSpot keeps one record per class loader with the classes it defined. Through it the collector reaches each class's `java.lang.Class` object, which holds the class's static fields in HotSpot ([08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)). The JLS states the same rule from the language side: an object written to a static field of a class "loaded by a reachable classloader" is definitely reachable [Doc: JLS 25 §12.6.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.2). Classes of an unreachable loader are not kept alive, which is how class unloading works ([08 §5](08-jvm-memory-and-class-loading.md#5-class-loaders-delegation-identity-custom-loaders-and-leaks)).
- **Strong handle storages.** Tables of references the VM itself holds, among them `JNI Global` (references native code creates with `NewGlobalRef`), `VM Global`, and stores used by JVMTI agents and the thread service [Src: HotSpot jdk-25-ga, jniHandles.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/jniHandles.cpp) [Src: HotSpot jdk-25-ga, universe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/universe.cpp). Their *weak* counterparts are not roots: the interned-string table is a weak storage, `StringTable Weak` [Src: HotSpot jdk-25-ga, stringTable.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/stringTable.cpp), so an interned string nothing else refers to can be collected.
- **The code cache.** Compiled methods can embed references to objects in their code, and the collector visits those embedded references as roots too [Src: HotSpot jdk-25-ga, g1RootProcessor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1RootProcessor.cpp).

The lab sees this list in G1's own timers: a child JVM run with `-Xlog:gc+phases=trace` logs, under `Ext Root Scanning`, one line each for `Thread Roots`, `CLDG Roots`, `VM Global Roots` and `JNI Global Roots`, and a separate `Code Root Scan` [Lab: GcRootsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/GcRootsTest.java). In a G1 young collection this scanning happens inside the pause, because frames change while threads run; ZGC moved thread-stack processing "from safepoints to a concurrent phase" [Doc: JEP 376](https://openjdk.org/jeps/376) ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)). How long it takes to stop every thread is [§9](#9-safepoints-and-time-to-safepoint)'s subject, and how a young collection avoids tracing the old generation is [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections) and [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects).

**Reachability can end before the variable's scope does.** The JLS allows "optimizing transformations of a program ... that reduce the number of objects that are reachable to be less than those which would naively be considered reachable": a compiler "may choose to set a variable or parameter that will no longer be used to null", and this is "only allowed if references are on the stack, not stored in the heap" [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). So writing `order = null;` before a method returns, or before a long loop that never reads `order` again, gives the JIT nothing it did not already have. The opposite case matters more: an object can become unreachable while one of its methods is still running, which breaks code that frees a native resource when its owner is collected; `Reference.reachabilityFence` exists for that, and [§7](#7-reference-types-cleaner-and-the-end-of-finalization) shows it.

**Where nulling a reference does help.** A reference stored in the heap is never dropped by the compiler, so a long-lived object that manages its own array must clear the slots it no longer uses. `ArrayList` does it when it removes an element: `es[size = newSize] = null` [Src: JDK 25, java.util.ArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/ArrayList.java). The lab's `LeakyArrayStack` pops by moving the size index only; the popped element stays in the array, still reachable from the stack, and is not collected while the stack is in use. `ArrayStack`, which clears the slot, lets it go [Lab: ReachabilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java). The rule is narrow: clear references in heap structures that outlive their contents (arrays you manage, caches, registries, listener lists); never bother with locals.

**`System.gc()` is a request.** The Javadoc of `Runtime.gc()` (and `System.gc()`, "effectively equivalent") says that calling it "suggests that the Java Virtual Machine expend effort toward recycling unused objects", that on return the JVM "has made a best effort", and that "there is no guarantee that this effort will recycle any particular number of unused objects, reclaim any particular amount of space, or complete at any particular time, if at all" [Doc: Java 25 API, Runtime.gc](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Runtime.html#gc()) [Doc: Java 25 API, System.gc](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/System.html#gc()). HotSpot turns the request into a collection unless told otherwise. `-XX:+DisableExplicitGC` "disables processing of calls to the `System.gc()` method", is off by default, and the JVM "still performs GC when necessary"; `-XX:+ExplicitGCInvokesConcurrent` makes the request start a concurrent cycle instead, is off by default, and "can be enabled only with the `-XX:+UseG1GC` option" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). In the lab, one `System.gc()` raises the collection count reported by the `GarbageCollectorMXBean`s under Serial, Parallel and G1, and leaves it unchanged with `-XX:+DisableExplicitGC`. Under G1 the default request logs `Pause Full (System.gc())`, a stop-the-world collection of the whole heap; with `-XX:+ExplicitGCInvokesConcurrent` it logs `Pause Young (Concurrent Start) (System.gc())` followed by a concurrent mark cycle, and no full pause [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java).

**The JDK itself relies on that request.** Native memory behind a direct `ByteBuffer` is freed by a cleaning action that runs only after a collection finds the buffer object unreachable ([§7](#7-reference-types-cleaner-and-the-end-of-finalization); off-heap memory is [08 §8](08-jvm-memory-and-class-loading.md#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)). When a new direct buffer would exceed `-XX:MaxDirectMemorySize`, `java.nio.Bits.reserveMemory` waits for pending reference processing, calls `System.gc()` ("trigger VM's Reference processing"), retries with back-off for about half a second (sleeps of 1, 2, … 256 ms), and only then throws `OutOfMemoryError` with the message "Cannot reserve … bytes of direct buffer memory" [Src: JDK 25, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/Bits.java). In the lab, a child JVM with a 256 MB heap and an 8 MB direct-memory limit allocates and drops 200 buffers of 1 MiB under Serial, Parallel and G1; with `-XX:+DisableExplicitGC` the same program fails on the ninth buffer with `Cannot reserve 1048576 bytes of direct buffer memory (allocated: 8388608, limit: 8388608)`, because the heap is too empty for a collection to happen on its own [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java).

### Code

The approach: show the one place where clearing a reference by hand is correct, the static map that turns reachability into a leak, and how a test observes collection when `System.gc()` promises nothing.

1. Pop from an array-backed stack and clear the slot, so the array stops reaching the element.
2. Keep sessions in a static map: whatever is in it is reachable from a class, so only `close` can release it.
3. In tests, hold the object under watch only through a `WeakReference`, create it in a helper so no local keeps it, and ask for collection a bounded number of times within a time limit.
4. Assert in both directions: the reference clears when the object is unreachable, and stays set while a root still reaches it.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/s01/ArrayStack.java
    @SuppressWarnings("unchecked")
    public E pop() {
        if (size == 0) {
            throw new NoSuchElementException("stack is empty");
        }
        E element = (E) elements[--size];
        elements[size] = null; // the array would otherwise keep the popped element reachable
        return element;
    }
```

```java
package dev.interview.jvm.m09.s01;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// A static map is a GC root's direct child: whatever it holds lives as long as the class, so an entry nobody removes
// is a leak even though the collector works perfectly.
public final class SessionRegistry {

    private static final Map<String, Object> SESSIONS = new ConcurrentHashMap<>();

    private SessionRegistry() {}

    public static void open(String id, Object session) {
        SESSIONS.put(id, session);
    }

    public static void close(String id) {
        SESSIONS.remove(id);
    }

    public static int openSessions() {
        return SESSIONS.size();
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/s01/SessionRegistry.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/s01/SessionRegistry.java)</sub>

The polling helper uses `refersTo(null)` rather than `get() == null`, because `get()` would hand the test a strong reference to the very object it is waiting to see collected:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/support/Collectable.java
    public static boolean awaitCleared(WeakReference<?> reference, Duration limit) {
        long deadline = System.nanoTime() + limit.toNanos();
        for (int i = 0; i < MAX_GC_REQUESTS && System.nanoTime() < deadline; i++) {
            if (reference.refersTo(null)) {
                return true;
            }
            System.gc();
        }
        return reference.refersTo(null);
    }
```

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java
    @Test
    @DisplayName("M09 §1 · an object held by a static field is never collected")
    void objectHeldByAStaticMap_staysUntilRemoved() {
        WeakReference<Object> session = openSession("checkout-42");

        assertThat(Collectable.awaitCleared(session, SHORT_LIMIT)).isFalse();
        assertThat(SessionRegistry.openSessions()).isEqualTo(1);

        SessionRegistry.close("checkout-42");

        assertThat(Collectable.awaitCleared(session, LIMIT)).isTrue();
    }

    // Locals of these helpers are gone when they return, so only the references the objects hold keep them alive.
    private static WeakReference<Node> cycleOfTwo() {
        Node a = new Node("a");
        Node b = new Node("b");
        a.linkTo(b);
        b.linkTo(a);
        return new WeakReference<>(a);
    }
```

The "stays set" assertion is deterministic: a strongly reachable object is never cleared [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). The "clears" assertion depends on the JVM honoring a request it may ignore, which is why it polls with a bound; it passed in 3 of 3 runs before it was kept (2026-12-07, JDK 25.0.5.1). The same tests cover the cycle and both stacks [Lab: ReachabilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java).

To see the roots and the explicit collections on any JVM:

```bash
java -XX:+UseG1GC -Xlog:gc+phases=trace:file=gc-phases.log -jar app.jar   # grep 'Roots (ms)' gc-phases.log
java -XX:+UseG1GC -Xlog:gc -jar app.jar | grep 'System.gc()'           # explicit collections and their pause kind
```

### Failure modes and operations

- **`OutOfMemoryError: Java heap space`: the live set no longer fits.** The **live set** is the total size of the reachable objects. When an allocation cannot be satisfied even after a collection, HotSpot throws `OutOfMemoryError` with the message `Java heap space` [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp). The collector cannot help, because by definition everything left is reachable [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1): either the heap is too small for the real working set, or a leak keeps growing it. A leak shows as heap occupancy *after* each collection rising from hour to hour while traffic is flat; the error kinds are listed in [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors), and finding the path from a root to the leaked objects in a heap dump is [10](10-jvm-performance-and-troubleshooting.md)'s.
- **`OutOfMemoryError: GC overhead limit exceeded`: the collector gives up early.** With `-XX:+UseGCOverheadLimit`, enabled by default, "the parallel GC will throw an `OutOfMemoryError` if more than 98% of the total time is spent on garbage collection and less than 2% of the heap is recovered" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). In JDK 25 only the Parallel collector implements the check: its allocation path sets the overhead flag, while G1's ignores it [Src: HotSpot jdk-25-ga, parallelScavengeHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/parallel/parallelScavengeHeap.cpp) [Src: HotSpot jdk-25-ga, g1CollectedHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1CollectedHeap.cpp). Under G1 there is no such early exit: the JVM keeps collecting until an allocation fails with `Java heap space`. The message names the same disease as a leak, a live set close to the heap size; it only arrives sooner.
- **Explicit collections from code you did not write.** Under load, a library that calls `System.gc()` adds a collection per call under Serial, Parallel and G1, which G1 logs as `Pause Full (System.gc())` [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java): a stop-the-world collection of the whole heap, whose cost [§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers) explains, so a call that was cheap on a test heap is not cheap on a production one. The evidence is the cause in the GC log, `(System.gc())`; the caller is in the JDK Flight Recorder event `jdk.SystemGC`, which the default recording settings enable with a stack trace [Src: JDK 25, lib/jfr/default.jfc] (recording and reading JFR files is [10](10-jvm-performance-and-troubleshooting.md)'s). `-XX:+DisableExplicitGC` removes the pauses, `-XX:+ExplicitGCInvokesConcurrent` (G1 only) turns them into a concurrent cycle [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java).
- **What `DisableExplicitGC` breaks.** Code that calls `System.gc()` because it needs reference processing stops working: direct buffers then fail with `Cannot reserve … bytes of direct buffer memory` as soon as the heap is quiet enough that no collection happens on its own [Src: JDK 25, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/Bits.java) [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java). The failure depends on load in a counter-intuitive way: a busy service collects often and frees its buffers in passing, while a lightly loaded one with large buffers is the one that fails.
- **Configuration and deployment.** None of these flags changes what is reachable; they change only when collections run. They are start-up options, so a change ships with a restart, and the values of a running JVM can be read with `jcmd <pid> VM.flags` [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) ([10](10-jvm-performance-and-troubleshooting.md) covers the tool) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java).

> [!IMPORTANT]
> **Production scenario: the flag that fixed the pauses and broke the buffers.** *As the interviewer frames it:* "Our gateway had a two-second full GC every hour, all with cause `System.gc()`. We added `-XX:+DisableExplicitGC` and the pauses went away. Two weeks later, at 3 a.m., with almost no traffic, the gateway started failing requests with `OutOfMemoryError: Cannot reserve 4194304 bytes of direct buffer memory`. The heap was 20% full."
> **Reasoning.** The two symptoms are one mechanism. Direct buffers (the network library's I/O buffers live outside the heap) are released only after a collection finds their small `ByteBuffer` objects unreachable, and when the direct-memory limit is reached the JDK asks for that collection with `System.gc()` before it gives up [Src: JDK 25, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/Bits.java). With the request disabled, a quiet night means no young collection for hours, the dead buffers keep their native memory, and the next allocation fails while the heap is nearly empty; the lab reproduces it under Serial, Parallel and G1 with an 8 MB limit [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java). The diagnosis evidence is the error message itself (it names direct buffer memory and its limit, not the heap), plus a GC log with no collection in the minutes before the failure. The fix is to put the explicit request back and make it cheap: on G1, replace `-XX:+DisableExplicitGC` with `-XX:+ExplicitGCInvokesConcurrent`, which turns `System.gc()` into a concurrent cycle instead of a full pause [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java). Then find who called `System.gc()` every hour (the `jdk.SystemGC` event's stack trace) and remove or reconfigure that caller, and size `-XX:MaxDirectMemorySize` from the buffer pool's measured use ([08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)). Prevention: export the `direct` buffer pool next to the heap in metrics, and treat any GC flag that changes *whether* collections run as a change to test at low load, not only at peak.

> [!NOTE]
> **Framework vs language.** Here, the JLS and JVMS vs HotSpot. The specifications define *what* may be reclaimed: an object no live thread can reach, never explicitly freed, with reachability allowed to end earlier than the source suggests for references held on the stack [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1) [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3). The Java SE API defines `System.gc()` as a best-effort suggestion with no guarantee [Doc: Java 25 API, Runtime.gc](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Runtime.html#gc()). *When* and *how* memory is reclaimed, the list of roots, the pause a `System.gc()` causes, `DisableExplicitGC`, `ExplicitGCInvokesConcurrent` and the overhead limit, belong to HotSpot [Src: HotSpot jdk-25-ga, g1RootProcessor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1RootProcessor.cpp) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java); another JVM may collect at different times with different flags and still be correct.

### Best practices and anti-patterns

- Do not null local variables or parameters before they go out of scope, because the JIT may already treat a reference it will not read again as dead, and the JLS allows exactly that for references on the stack [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1); the line is noise that reviewers then copy everywhere.
- Do clear the slots of arrays and buffers your own long-lived objects manage, as `ArrayList` does, because a reference stored in the heap is never dropped for you [Src: JDK 25, java.util.ArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/ArrayList.java) [Lab: ReachabilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java).
- Give every static or application-scoped collection an owner that removes entries (an explicit close, an expiry, a size bound), because everything a static field reaches lives as long as its class [Doc: JLS 25 §12.6.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.2). Weakly keyed maps and caches help in specific cases with specific traps ([04 §4](04-java-collections-internals.md#4-ordered-and-special-purpose-maps), [§7](#7-reference-types-cleaner-and-the-end-of-finalization)).
- **Security:** never let a client-controlled value (a session ID, a cache key, a tenant name taken from a request) add entries to an unbounded long-lived map, because an attacker can then grow the live set until the service fails with `OutOfMemoryError: Java heap space`, a denial of service no collector can prevent [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). Bound the map and expire its entries.
- Do not call `System.gc()` in application code, because it is only a suggestion [Doc: Java 25 API, Runtime.gc](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Runtime.html#gc()) and, when honored by Serial, Parallel or G1, a full stop-the-world collection [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java). In tests that must observe collection, poll a weak reference with a bound, as `Collectable` does, instead of calling it once and assuming.
- On G1, prefer `-XX:+ExplicitGCInvokesConcurrent` to `-XX:+DisableExplicitGC` when explicit calls hurt, because the JDK's direct-buffer allocator depends on the request being honored [Src: JDK 25, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/Bits.java) [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java).
- Keep the GC cause in the logs you ship (`-Xlog:gc` prints it on every pause line), because "which pauses were requested by code" is the first question when pauses appear [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java); [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) sets up logging for production.

### Misconceptions and traps

- *"Java uses reference counting, so two objects that point at each other are never freed."* HotSpot's collectors trace from roots, and a cycle no root reaches is collected [Lab: ReachabilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java); the JLS defines eligibility by reachability from live threads, not by counts [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). The myth comes from runtimes that do count references and need extra machinery for cycles, such as CPython [Doc: Python 3 `gc` module](https://docs.python.org/3/library/gc.html), and from smart pointers in C++.
- *"Setting a variable to `null` frees memory."* It removes one reference. The object goes only when no path from a root remains, and it is reclaimed at the next collection that looks at it, not at the assignment [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3). For locals it changes nothing at all [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). The habit comes from C and C++, where freeing is explicit, and from advice that is right for array-backed containers (this section's stack) and was generalized to every variable.
- *"`System.gc()` runs the garbage collector."* It "suggests" a collection with "no guarantee" [Doc: Java 25 API, Runtime.gc](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Runtime.html#gc()), and with `-XX:+DisableExplicitGC` HotSpot ignores it entirely [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java). The belief survives because HotSpot, by default, does honor it with a full collection, so it seems to work on every developer machine.
- *"Garbage collection means Java has no memory leaks."* The collector frees unreachable objects only; an object that is reachable but never used again, such as a closed session in a static map, stays forever [Lab: ReachabilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java). The classic cases are listeners never removed ([Q01.26](01-java-oop-fundamentals.md#q01-26)), class-loader leaks ([Q08.18](08-jvm-memory-and-class-loading.md#q08-18)) and `ThreadLocal` values on pooled threads ([11](11-concurrency-threads-and-jmm.md)). The myth comes from the contrast with C, where a leak means forgetting `free`; in Java the leak is remembering too much.
- *"An object stays alive at least until the end of the method that uses it."* Reachability may end at the last use of a stack reference, earlier than the variable's scope [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). This rarely matters, until a cleanup action tied to the object runs while one of its methods is still using a native resource it owns; [§7](#7-reference-types-cleaner-and-the-end-of-finalization) shows `Reference.reachabilityFence`. The intuition comes from C++ destructors, which run exactly at the end of scope.

Questions that drill this section: [Q09.01](#q09-01), [Q09.02](#q09-02), [Q09.03](#q09-03).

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
