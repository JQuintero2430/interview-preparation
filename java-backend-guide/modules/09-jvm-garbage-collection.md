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
### The problem it solves

A pricing service has run for months with a heap graph shaped like a saw: occupancy climbs for a few seconds, drops back to the same floor, climbs again. Each drop is a pause of a few milliseconds, nobody notices them, and the team concludes that garbage collection is a solved problem. Then a deployment adds a product-catalogue cache that is rebuilt at start-up, and from that day the service has, every few hours, a pause long enough to time out requests. The code that allocates on each request did not change, nor did the heap size. What changed is *how long* some objects live, and a generational collector is built around exactly that number: it makes the death of young objects almost free and the survival of objects expensive. This section explains the bet a generational collector makes, the spaces it keeps, what a young collection copies and when it moves an object to the old generation, and why the words "minor", "major", "mixed" and "full" describe different amounts of work, so that the saw-tooth and the long pause can both be read from a GC log.

### Mental model

Think of a mailroom. Almost every letter that arrives is junk and goes in the bin within minutes; a few are kept. Sorting the whole archive every time the inbox fills would be absurd, so the mailroom empties the **inbox** often, rescues the few letters worth keeping into a **holding tray**, and moves a letter to the **filing cabinet** only after it has survived a few rounds in the tray. Emptying the inbox costs time per letter *rescued*, not per letter thrown away: an inbox full of junk is emptied in a second. The filing cabinet is cleaned rarely, and that is the expensive job, because everything in it has to be looked at. The inbox is **eden**, the holding tray is the pair of **survivor spaces**, the cabinet is the **old generation**, and the two kinds of cleaning are the **young (minor)** and the **full** collection.

```mermaid
flowchart LR
    NEW["new objects"] --> EDEN["eden"]
    subgraph YOUNG["young generation: emptied by every minor collection"]
        EDEN
        S0["survivor 0"]
        S1["survivor 1"]
    end
    EDEN -- "live: copied, age 1" --> S0
    S0 -- "still live: copied, age + 1" --> S1
    S1 -- "still live: copied back, age + 1" --> S0
    S0 -- "age reached the threshold,<br/>or no room in survivor" --> OLD["old generation"]
    EDEN -- "survivor space full:<br/>promoted early" --> OLD
    subgraph FULLGC["full collection: young and old together"]
        YOUNG
        OLD
    end
```

What to notice: a minor collection reads only the young spaces and copies only what is still live in them; dead objects in eden cost nothing because nothing touches them. Every arrow into the old generation is an object that the cheap collection can no longer reclaim, which is why the rate of promotion, not the rate of allocation, decides how often the expensive collection runs.

### How it actually works

**The bet: most objects die young.** HotSpot's collectors are generational because of an observed property of programs, the **weak generational hypothesis**, "which states that most objects survive for only a short period of time" [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html). The guide's example is an iterator, "only alive for the duration of a single loop"; a request handler's DTOs, the `StringBuilder` behind a log message and the boxed values of a stream ([05 §6](05-java-lambdas-streams-optional.md#6-primitive-streams-flatmap-mapmulti-and-reduce-vs-collect)) are the same kind. Some objects live until the JVM exits, such as caches and Spring singletons, and some live for "the duration of some intermediate computation" [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html). Neither the JLS nor the JVMS mentions generations: they are a HotSpot design choice inside the freedom [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees) described.

**Why a young collection is cheap.** A tracing collector does work for what it *reaches*. When the young generation fills, a **minor collection** collects only that generation, and "the costs of such collections are, to the first order, proportional to the number of live objects being collected; a young generation full of dead objects is collected very quickly" [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html). In the lab, a child JVM with a 64 MB heap allocates short-lived 112-byte arrays until it has run 20 young collections, several hundred megabytes in all, under Serial, Parallel and G1: every collector logs `Pause Young` lines, none runs a full collection, and the old generation grows by less than 1 MB [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java). In one Serial run (2026-12-07, JDK 25.0.5.1) a young pause in which almost everything was dead (`27M->1M`) took about 1 ms, while one in which 25 MB survived (`26M->25M`) took about 15 ms: same eden, same collector, the difference is what had to be copied. The flip side is that a young collection does nothing for the old generation, so the old generation must eventually be collected too: in the guide's words, "a major collection, in which the entire heap is collected", which usually lasts "much longer than minor collections because a significantly larger number of objects are involved" [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html).

**The spaces.** In Serial and Parallel the young generation is one contiguous range made of **eden** and two **survivor spaces**. "Most objects are initially allocated in eden" (inside each thread's TLAB, [08 §3](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement)); "one survivor space is empty at any time, and serves as the destination of live objects in eden and the other survivor space during garbage collection", and after the collection "eden and the source survivor space are empty" and the two survivors swap roles [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html). The proportions are flags. `-XX:SurvivorRatio` is the ratio of eden to one survivor space, 8 by default, so each survivor is a tenth of the young generation; `-XX:NewRatio` is the old-to-young ratio, 2 by default, so the young generation is a third of the heap; `-Xmn` fixes the young size outright [Doc: java 25 man page, `-Xmn`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). The lab's Serial runs use `-Xmx64m -Xmn32m`: eden 25.6 MB and two survivors of 3.2 MB. G1 keeps the same three roles but assigns them to fixed-size heap **regions** and resizes the young generation itself to meet its pause goal, which is why the man page recommends "that you do not set the size for the young generation for the G1 collector" [Doc: java 25 man page, `-Xmn`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java) ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)). ZGC has had separate young and old generations since Java 21, so that it can "collect young objects — which tend to die young — more frequently" [Doc: JEP 439](https://openjdk.org/jeps/439), and Shenandoah's generational mode became a product option in Java 25 [Doc: JEP 521](https://openjdk.org/jeps/521) ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)).

**A minor collection, step by step.** Serial's young collector shows the algorithm without parallel-worker detail [Src: HotSpot jdk-25-ga, defNewGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/defNewGeneration.cpp):

1. Stop the application threads (the pause) and start from the roots of [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees), plus every old-generation object that points into the young generation (next paragraph but one).
2. For each young object reached, if its age is below the current **tenuring threshold**, copy it into the empty survivor space; otherwise, or if that survivor space has no room left, copy it into the old generation. That second move is **promotion** (also called tenuring). If the old generation has no room either, the collection records a *promotion failure* and the object stays where it is, to be dealt with by a full collection.
3. Leave a forwarding pointer in the old copy, so every other reference to the object is updated to the new address, and increment the age of the copy.
4. Follow the references inside each copied object and repeat until nothing new is reached. Everything not copied is garbage; eden and the source survivor space are now empty and are reused whole.

**Age and the tenuring threshold.** An object's age lives in its header: the mark word has a 4-bit GC age field ([08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers)), so the largest age is 15 [Src: HotSpot jdk-25-ga, markWord.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/markWord.hpp). `-XX:MaxTenuringThreshold` is 15 by default and accepts 0 to 16, the extra value meaning that age alone never promotes [Src: HotSpot jdk-25-ga, gc_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gc_globals.hpp); the man page calls it "the maximum tenuring threshold for use in adaptive GC sizing" with "the largest value" 15 [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). It is a maximum, not the threshold in force. After each young collection, Serial and G1 recompute the threshold from the **age table**, the bytes that survived at each age: they add up the ages from 1 upwards and stop at the first age whose running total exceeds `TargetSurvivorRatio` (50 by default) percent of a survivor space; the new threshold is that age, capped at `MaxTenuringThreshold` [Src: HotSpot jdk-25-ga, ageTable.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/ageTable.cpp) [Src: HotSpot jdk-25-ga, g1Policy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1Policy.cpp). So when survivors crowd their space, the collector promotes younger objects to make room. Parallel with its default adaptive sizing starts from `InitialTenuringThreshold` (7) and adjusts with its own policy [Src: HotSpot jdk-25-ga, psScavenge.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/parallel/psScavenge.cpp). `-Xlog:gc+age=trace` prints the table and the threshold after each young collection. In the lab, 512 retained 1,000-byte arrays stay in the survivor spaces through five Serial young collections at the default threshold, and are in the old generation after five collections with `-XX:MaxTenuringThreshold=2`, where the age table shows them at ages 1 and 2 and never at age 3 [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java).

**Survivor overflow promotes early.** When the live young objects do not fit in the destination survivor space, the ones that do not fit are promoted at once, whatever their age [Src: HotSpot jdk-25-ga, defNewGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/defNewGeneration.cpp). This is **premature promotion**: objects that would have died a few collections later now sit in the old generation, where only an old or full collection can reclaim them. In the lab, a workload holding about 6 MB of live young objects at its first collection, with 3.2 MB survivors, promotes more than 2 MB in that single young collection, and the log shows the threshold dropping to `new threshold 1 (max threshold 15)` [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java).

**Old-to-young references.** A young collection must not free a young object that only an old object refers to, yet scanning the whole old generation for such references would cost as much as a full collection. HotSpot's generational collectors keep a **card table** instead: the heap is divided into cards, 512 bytes each by default (`-XX:GCCardSizeInBytes`), with one byte per card in a side array [Src: HotSpot jdk-25-ga, cardTable.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/cardTable.cpp) [Src: HotSpot jdk-25-ga, gc_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gc_globals.hpp). The code the JVM runs for every reference store, interpreted or compiled, also marks a card as dirty (a *write barrier*): in HotSpot's card-table barrier, the card holding the start of the updated object, or, for an object array, the card holding the updated element [Src: HotSpot jdk-25-ga, cardTableBarrierSet.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/cardTableBarrierSet.hpp). A young collection then scans only the old objects on dirty cards, as extra roots. How the barrier is compiled is [§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)'s, and G1's per-region refinement of the idea, the remembered set, is [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)'s. It is also why a long-lived object that is constantly updated to point at new objects (a cache whose values are replaced) makes young collections more expensive than its size suggests.

**The names of the collections.** Four words appear in logs, tools and interviews, and they do not mean the same amount of work:

| Name | What it collects | Pause | Where the word appears |
|---|---|---|---|
| Minor (young) | eden and the survivor spaces only | Serial, Parallel and G1: stop-the-world; generational ZGC: mostly concurrent ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)) | `Pause Young` in `-Xlog:gc`; the `Copy`, `PS Scavenge` and `G1 Young Generation` MXBeans |
| Mixed | G1 only: the young regions plus a chosen set of old regions | stop-the-world, sized to the pause goal | `Pause Young (Mixed)`; counted by the `G1 Young Generation` MXBean |
| Major | the old generation; in the GC Tuning Guide, "the entire heap" | depends on who says it | tools and blog posts; no HotSpot log line is called "major" |
| Full | the whole heap, compacted | stop-the-world | `Pause Full (cause)`; the `MarkSweepCompact`, `PS MarkSweep` and `G1 Old Generation` MXBeans |

[Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Src: HotSpot jdk-25-ga, g1MonitoringSupport.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1MonitoringSupport.cpp) [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java)

"Major" is the ambiguous one. G1 reclaims old regions in **mixed collections**, which are young pauses that "also evacuate live objects of sets of old generation regions", and resorts to a full GC only "as backup, if the application runs out of memory while gathering liveness information" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Its MXBean named `G1 Old Generation` counts only full collections, while mixed collections run under the young collector's monitoring scope, "end of minor GC", and are counted by `G1 Young Generation` [Src: HotSpot jdk-25-ga, g1MonitoringSupport.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1MonitoringSupport.cpp). A dashboard that plots "old GC count" from that bean therefore shows zero on a G1 service that reclaims its old generation every few minutes. Ask which collection a person means, and read the pause kind in the log.

**The full collection and the cliff before it.** A full collection marks the whole heap and compacts it while the application is stopped. G1's full GC was single-threaded until Java 10, when JEP 307 made it parallel, using "the same number of threads as the Young and Mixed collections" [Doc: JEP 307](https://openjdk.org/jeps/307). Serial shows why a generational heap falls off a cliff when the old generation fills: before each young collection it checks that the old generation's free space covers the padded average of past promotions, and if it does not, it skips the young collection and runs a full one [Src: HotSpot jdk-25-ga, serialHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/serialHeap.cpp) [Src: HotSpot jdk-25-ga, tenuredGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/tenuredGeneration.cpp). In the lab, a workload that keeps 30 MB live in a 64 MB heap with a 32 MB young generation gets one young pause and then only `Pause Full (Allocation Failure)` lines, each, in a run on 2026-12-07, about ten times as long as the young pauses of the short-lived run [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java). The allocation code is the same as in the cheap run; only the live set changed.

**Two numbers drive all of it.** The **allocation rate** (bytes allocated per second, [08 §3](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement)) sets how often eden fills, so how often minor collections run. The **survival rate** (how much of each eden is still live when it is collected) sets how long each minor pause is and, through the threshold and the survivor size, how many bytes are promoted. Their product, the **promotion rate**, sets how fast the old generation fills and so how often the old, mixed or full collections run [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html). Per-object overhead ([08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers)) enters both: bigger objects fill eden sooner and cost more bytes to copy when they survive. [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) turns these numbers into sizing decisions.

### Code

The approach: build a workload whose object lifetimes are known (a retained set that never dies, a stream of arrays that die at once), run it in child JVMs with a fixed heap and a fixed collector, and read the collector's own counters and log lines instead of guessing.

1. Read the young and full collection counts and the old generation's occupancy from the standard management beans, matching the bean and pool names each HotSpot collector registers.
2. Retain a known number of 1,000-byte chunks, then allocate garbage until the JVM has run a given number of collections.
3. In tests, compare runs that differ in one flag (the tenuring threshold) or in one size (the retained set against the survivor space), and assert promotion with margins, never an exact byte count or pause time.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/s02/Generations.java
    private static final Set<String> YOUNG = Set.of("Copy", "PS Scavenge", "G1 Young Generation");
    private static final Set<String> FULL = Set.of("MarkSweepCompact", "PS MarkSweep", "G1 Old Generation");
    private static final Set<String> OLD_POOLS = Set.of("Tenured Gen", "PS Old Gen", "G1 Old Gen");
```

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/s02/GenerationalWorkload.java
    // Allocates garbage until the JVM has run the given number of collections of any kind (or a safety bound).
    public static void churnUntilCollections(int collections) {
        long target = totalCollections() + collections;
        for (long step = 0; step < MAX_STEPS && totalCollections() < target; step++) {
            for (int i = 0; i < GARBAGE_PER_STEP; i++) {
                sink = new byte[GARBAGE_BYTES];
            }
        }
    }
```

The `volatile` sink keeps the JIT from removing the allocations as dead code ([08 §3](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement) shows escape analysis doing exactly that), and each array is garbage as soon as the next one replaces it.

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java
    @Test
    @DisplayName(
            "M09 §2 · objects that survive MaxTenuringThreshold young collections are promoted to the old generation")
    void survivorsOlderThanTheThreshold_arePromoted() throws Exception {
        Probe byDefault = probe(SERIAL, 512, 5);
        Probe thresholdTwo = probe(with(SERIAL, "-XX:MaxTenuringThreshold=2"), 512, 5);

        assertThat(byDefault.promoted()).isLessThan(64 * KIB); // still aging in the survivor spaces
        assertThat(thresholdTwo.promoted()).isGreaterThan(512 * KIB); // the retained 512 chunks moved to old
        assertThat(byDefault.full()).isZero();
        assertThat(thresholdTwo.full()).isZero();
    }
```

The margins are wide on purpose: the JVM's own start-up objects are promoted too (in the short-lived run, a few hundred kilobytes), so a test that asserted an exact promoted size would fail on another JDK build [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java). The age table that explains the result, from the lab's threshold-2 run (2 of 2 runs identical, 2026-12-07, JDK 25.0.5.1; time stamps and the `Age table:` header lines removed): the retained chunks, about 0.7 MB with their list, are at age 1 after the first collection, at age 2 after the second, and gone from the table after the third, because they were promoted:

```text
[gc,age] GC(0) Desired survivor size 1671168 bytes, new threshold 2 (max threshold 2)
[gc,age] GC(0) - age   1:     748600 bytes,     748600 total
[gc,age] GC(1) - age   1:        128 bytes,        128 total
[gc,age] GC(1) - age   2:     748472 bytes,     748600 total
[gc,age] GC(2) - age   1:        128 bytes,        128 total
```

To see the same on any service:

```bash
java -Xlog:gc,gc+age=trace:file=gc-age.log -jar app.jar   # age table and threshold after each young collection
java -Xlog:gc -jar app.jar | grep -E 'Pause (Young|Full)'  # which kinds of collection run, and why
```

### Failure modes and operations

- **Premature promotion.** Survivor spaces too small for the objects alive at collection time, or a burst of medium-lived objects (a batch, a cache rebuild, slow requests holding their data longer), push objects into the old generation before they die. The old generation then fills with garbage only an old, mixed or full collection can reclaim, and those run more often [Src: HotSpot jdk-25-ga, defNewGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/defNewGeneration.cpp) [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java). The evidence is in `-Xlog:gc+age`: a threshold that keeps dropping to 1 or 2, and an old-generation occupancy *after* young collections that climbs with each one.
- **Under load the survivors grow, not only the allocation.** At higher traffic, eden fills faster, so minor collections run more often; and with more requests in flight at the moment of each collection, more request-scoped objects are live and must be copied, so each pause is longer and more is promoted. Slow downstream calls do the same thing at constant traffic, because each request keeps its objects alive longer [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html). That is why GC pauses often get worse during an unrelated latency incident, and why [Q09.26](#q09-26) starts from the allocation rate.
- **A young generation that is too small or too large.** Too small, and minor collections run constantly and objects are promoted before they die; too large, and "only full garbage collections are performed, which can take a long time to complete" [Doc: java 25 man page, `-Xmn`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java). The man page recommends a young generation between 25% and 50% of the heap for collectors other than G1, and not setting it at all for G1, whose young size is its main lever for meeting the pause goal [Doc: java 25 man page, `-Xmn`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). The guide states the general trade-off: "a very large young generation may maximize throughput, but does so at the expense of footprint, promptness, and pause times" [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html).
- **The full-GC cliff.** When the old generation cannot take the next promotion, Serial runs a full collection instead of the young one, and G1 falls back to one when its concurrent cycle and mixed collections cannot free space in time [Src: HotSpot jdk-25-ga, serialHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/serialHeap.cpp) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Pause times jump by an order of magnitude with no change in code [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java); any `Pause Full` line is the one to alert on, such as `Pause Full (Allocation Failure)` from Serial or `Pause Full (G1 Compaction Pause)` from G1, whose cause names are HotSpot's [Src: HotSpot jdk-25-ga, gcCause.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcCause.cpp). If the live set itself is too big, every full collection frees little, and the next stop is `OutOfMemoryError` ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)).
- **Configuration and deployment.** `-Xmn`, `-XX:NewRatio`, `-XX:SurvivorRatio`, `-XX:MaxTenuringThreshold` and `-XX:TargetSurvivorRatio` are start-up flags; changing them is a restart, and the values in force are readable with `jcmd <pid> VM.flags` [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). A flag copied from an old Serial or Parallel tuning guide into a G1 service fights G1's own sizing; [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) covers what to tune per collector.

> [!IMPORTANT]
> **Production scenario: the warm-up that filled the old generation.** *As the interviewer frames it:* "After we added a product-catalogue cache that loads at start-up, our G1 service has a Full GC every few hours, two to three seconds long. Before the change we never had one. Request traffic and code are unchanged, the heap is 4 GB, and the cache itself is about 600 MB."
> **Reasoning.** A cache that loads at start-up is the textbook medium-lived population: the old cache version stays reachable while the new one is built, and the whole build runs through the young generation in a few seconds. The survivor spaces cannot hold it, so most of it is promoted at once and the tenuring threshold collapses (survivor overflow, above; the lab shows a 6 MB burst promoted through 3.2 MB survivors in a single young collection [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java)). Every scheduled refresh repeats it, and the *previous* version, now garbage, sits in old regions that only G1's concurrent cycle and mixed collections can reclaim; when the next refresh promotes faster than mixed collections free, G1 falls back to a full collection [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Evidence: `-Xlog:gc,gc+age` around each refresh shows young pauses with large survivor counts, `new threshold 1`, old occupancy stepping up by roughly the cache size, and the `Pause Full` lines lining up with the refresh schedule, not with traffic. Fixes, in order: build the new cache version in place incrementally or reuse objects across versions, so a refresh does not double the cache's live set; schedule refreshes so two never overlap; give the old generation room for two versions (heap sizing, [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)); and only then consider G1's concurrent-cycle start threshold ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)). Prevention: alert on any `Pause Full` and on promotion volume per young collection, and load-test a cache refresh, not only steady traffic. (A steady-state allocation storm at 10x traffic is a different incident: [Q09.26](#q09-26).)

> [!NOTE]
> **Version notes.** Java 8: HotSpot's permanent generation, which held class metadata, is gone, so the generations are only young and old [Doc: JEP 122](https://openjdk.org/jeps/122). Java 9: G1 replaces Parallel as the default on server-class machines [Doc: JEP 248](https://openjdk.org/jeps/248), so a JVM started without a collector flag reclaims its old generation with mixed collections rather than with full ones. Java 10: G1's fallback full GC becomes parallel [Doc: JEP 307](https://openjdk.org/jeps/307). Java 21: ZGC gains a generational mode [Final since Java 21, JEP 439] [Doc: JEP 439](https://openjdk.org/jeps/439); Java 23 makes it the default [Doc: JEP 474](https://openjdk.org/jeps/474) and Java 24 removes the non-generational mode [Doc: JEP 490](https://openjdk.org/jeps/490). Java 25: generational Shenandoah becomes a product option [Final since Java 25, JEP 521] [Doc: JEP 521](https://openjdk.org/jeps/521). In Java 25, Serial, Parallel, G1 and ZGC are generational and Shenandoah can be ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)).

### Best practices and anti-patterns

- Keep request-scoped objects request-scoped: do not park them in fields, static maps or caches "for later", because an object that dies before the next minor collection costs nothing, and one that lives through a few collections is copied each time and then promoted [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html) [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java).
- Do not pool small, cheap objects to "spare the GC", because a pooled object is long-lived by construction: it is promoted, every store of a young object into its fields dirties a card the next young collection must scan, and it saves an allocation that was almost free [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html) [Src: HotSpot jdk-25-ga, cardTable.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/cardTable.cpp). Pool only what is expensive to create (connections, threads, large native buffers).
- Do not set `-Xmn`, `-XX:NewRatio` or `-XX:MaxTenuringThreshold` on G1 out of habit, because G1 sizes its young generation to meet the pause goal, and the man page advises against fixing it [Doc: java 25 man page, `-Xmn`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java). On Serial and Parallel, size the young generation from measured survivor volume, not from a ratio copied from elsewhere.
- Do log `gc+age` (or at least `gc`) in production, because promotion and the threshold are invisible otherwise, and the first sign of premature promotion is a threshold stuck at 1 [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java).
- Do build replacements of large long-lived structures (caches, indexes, lookup tables) so that two full copies are never live at once, because a doubled live set is promoted in a burst and leaves the old copy for an old or full collection [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java).
- **Security:** cap the size of request bodies, uploads and query results a service buffers in memory, because a few concurrent oversized requests keep megabytes live across young collections, overflow the survivor spaces and are promoted, so a client can drive the old generation toward full collections with a handful of calls [Src: HotSpot jdk-25-ga, defNewGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/defNewGeneration.cpp) [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java). Stream large payloads instead of materializing them.

### Misconceptions and traps

- *"A minor GC does not stop the application."* In Serial, Parallel and G1, a young collection is a stop-the-world pause; the log line says so, `Pause Young` [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). It is short because it copies little, not because it runs alongside the application. The myth comes from the word "minor" and from ZGC and Shenandoah, whose collections are mostly concurrent ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)).
- *"Major GC and full GC are the same thing."* In the GC Tuning Guide a major collection is one "in which the entire heap is collected" [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html), but G1 reclaims old regions in mixed collections, which are young pauses, and its `G1 Old Generation` MXBean counts only full collections [Src: HotSpot jdk-25-ga, g1MonitoringSupport.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1MonitoringSupport.cpp). The terms come from Serial and Parallel, where the old generation was only ever collected by a full collection; with G1 the three are different events.
- *"Every collection looks at old objects too."* A young collection traces only the young generation; old objects are read only where the card table says an old field was updated to point at a young object [Src: HotSpot jdk-25-ga, cardTable.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/cardTable.cpp). That is the whole point of generations. The belief comes from the textbook picture of tracing as "mark everything from the roots", which is what a full collection does.
- *"`MaxTenuringThreshold=15` means objects are promoted after 15 collections."* It is a maximum: Serial and G1 lower the actual threshold whenever survivors exceed half a survivor space, and survivor overflow promotes objects of any age [Src: HotSpot jdk-25-ga, ageTable.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/ageTable.cpp) [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java). The confusion comes from the flag's name and from the 4-bit age field, which caps the value but says nothing about the threshold in force.
- *"A bigger young generation means longer young pauses."* The pause tracks what survives, not the size of eden: the lab's 25.6 MB eden was collected in about 1 ms when nothing survived and about 15 ms when 25 MB did (one run, 2026-12-07). A bigger eden often *reduces* survival, because objects get more time to die between collections. It can lengthen pauses when the objects alive at each collection grow with it, which is why the man page still warns against an oversized young generation [Doc: java 25 man page, `-Xmn`](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java). The myth comes from treating GC cost as proportional to heap size, which is true of full collections only.

Questions that drill this section: [Q09.04](#q09-04), [Q09.05](#q09-05), [Q09.06](#q09-06).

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
