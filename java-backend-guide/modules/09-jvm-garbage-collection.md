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

- **Thread roots.** For every thread, the references in its stack frames, plus its JNI local references (the handles native code gets for the duration of a native call), its pending exception and the VM's internal handles for that thread [Src: HotSpot jdk-25-ga, javaThread.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/javaThread.cpp) [Src: HotSpot jdk-25-ga, thread.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/thread.cpp). Compiled frames are included: for each point where a collection may happen, the JIT (just-in-time) compiler, which turns hot bytecode into machine code ([10 § 1](10-jvm-performance-and-troubleshooting.md#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)), records an *oop map* saying which registers and stack slots hold a reference, "a GC root for current frame" [Src: HotSpot jdk-25-ga, oopMap.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/compiler/oopMap.hpp). Virtual threads are the exception: their stacks live in the heap as stack chunk objects ([08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), [14](14-concurrency-virtual-threads.md)), and "unlike platform thread stacks, virtual thread stacks are not GC roots", so a collector that scans the heap concurrently does not have to traverse them in a stop-the-world pause [Doc: JEP 444](https://openjdk.org/jeps/444).
- **The class loader data graph (CLDG).** HotSpot keeps one record per class loader with the classes it defined. Through it the collector reaches each class's `java.lang.Class` object, which holds the class's static fields in HotSpot ([08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)). The JLS states the same rule from the language side: an object written to a static field of a class "loaded by a reachable classloader" is definitely reachable [Doc: JLS 25 §12.6.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.2). Classes of an unreachable loader are not kept alive, which is how class unloading works ([08 §5](08-jvm-memory-and-class-loading.md#5-class-loaders-delegation-identity-custom-loaders-and-leaks)).
- **Strong handle storages.** Tables of references the VM itself holds, among them `JNI Global` (references native code creates with `NewGlobalRef`), `VM Global`, and stores used by JVMTI agents and the thread service [Src: HotSpot jdk-25-ga, jniHandles.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/jniHandles.cpp) [Src: HotSpot jdk-25-ga, universe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/universe.cpp). Their *weak* counterparts are not roots: the interned-string table is a weak storage, `StringTable Weak` [Src: HotSpot jdk-25-ga, stringTable.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/stringTable.cpp), so an interned string nothing else refers to can be collected.
- **The code cache.** Compiled methods can embed references to objects in their code, and the collector visits those embedded references as roots too [Src: HotSpot jdk-25-ga, g1RootProcessor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1RootProcessor.cpp).

The lab sees this list in G1's own timers: a child JVM run with `-Xlog:gc+phases=trace` logs, under `Ext Root Scanning`, one line each for `Thread Roots`, `CLDG Roots`, `VM Global Roots` and `JNI Global Roots`, and a separate `Code Root Scan` [Lab: GcRootsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/GcRootsTest.java). In a G1 young collection this scanning happens inside the pause, because frames change while threads run; ZGC moved thread-stack processing "from safepoints to a concurrent phase" [Doc: JEP 376](https://openjdk.org/jeps/376) ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)). How long it takes to stop every thread is [§9](#9-safepoints-and-time-to-safepoint)'s subject, and how a young collection avoids tracing the old generation is [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections) and [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects).

**Reachability can end before the variable's scope does.** The JLS allows "optimizing transformations of a program ... that reduce the number of objects that are reachable to be less than those which would naively be considered reachable": a compiler "may choose to set a variable or parameter that will no longer be used to null", and this is "only allowed if references are on the stack, not stored in the heap" [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). So writing `order = null;` before a method returns, or before a long loop that never reads `order` again, gives the JIT nothing it did not already have. The opposite case matters more: an object can become unreachable while one of its methods is still running, which breaks code that frees a native resource when its owner is collected; `Reference.reachabilityFence` exists for that, and [§7](#7-reference-types-cleaner-and-the-end-of-finalization) shows it.

**Where nulling a reference does help.** A reference stored in the heap is never dropped by the compiler, so a long-lived object that manages its own array must clear the slots it no longer uses. `ArrayList` does it when it removes an element: `es[size = newSize] = null` [Src: JDK 25, java.util.ArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/ArrayList.java). The lab's `LeakyArrayStack` pops by moving the size index only; the popped element stays in the array, still reachable from the stack, and is not collected while the stack is in use. `ArrayStack`, which clears the slot, lets it go [Lab: ReachabilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java). The rule is narrow: clear references in heap structures that outlive their contents (arrays you manage, caches, registries, listener lists); never bother with locals.

**`System.gc()` is a request.** The Javadoc of `Runtime.gc()` (and `System.gc()`, "effectively equivalent") says that calling it "suggests that the Java Virtual Machine expend effort toward recycling unused objects", that on return the JVM "has made a best effort", and that "there is no guarantee that this effort will recycle any particular number of unused objects, reclaim any particular amount of space, or complete at any particular time, if at all" [Doc: Java 25 API, Runtime.gc](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Runtime.html#gc()) [Doc: Java 25 API, System.gc](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/System.html#gc()). HotSpot turns the request into a collection unless told otherwise. `-XX:+DisableExplicitGC` "disables processing of calls to the `System.gc()` method", is off by default, and the JVM "still performs GC when necessary"; `-XX:+ExplicitGCInvokesConcurrent` makes the request start a concurrent cycle instead, is off by default, and "can be enabled only with the `-XX:+UseG1GC` option" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). That last sentence is incomplete: Shenandoah turns the flag on by itself when the command line leaves it unset ("Heuristics ergonomically sets -XX:+ExplicitGCInvokesConcurrent"), and in the lab `-XX:+PrintFlagsFinal` reports it `true` under Shenandoah and `false` under Serial, Parallel, G1 and ZGC [Src: HotSpot jdk-25-ga, shenandoahSATBMode.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/mode/shenandoahSATBMode.cpp) [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java). In the lab, one `System.gc()` raises the collection count reported by the `GarbageCollectorMXBean`s under Serial, Parallel and G1, and leaves it unchanged with `-XX:+DisableExplicitGC`. Under G1 the default request logs `Pause Full (System.gc())`, a stop-the-world collection (every application thread stays stopped until it ends) of the whole heap; with `-XX:+ExplicitGCInvokesConcurrent` it logs `Pause Young (Concurrent Start) (System.gc())` followed by a concurrent mark cycle, and no full pause [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java).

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

- **`OutOfMemoryError: Java heap space`: the live set no longer fits.** The **live set** is the total size of the reachable objects. When an allocation cannot be satisfied even after a collection, HotSpot throws `OutOfMemoryError` with the message `Java heap space` [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp). The collector cannot help, because by definition everything left is reachable [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1): either the heap is too small for the real working set, or a leak keeps growing it. A leak shows as heap occupancy *after* each collection rising from hour to hour while traffic is flat; the error kinds are listed in [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors), and finding the path from a root to the leaked objects in a heap dump is [10 § 8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s.
- **`OutOfMemoryError: GC overhead limit exceeded`: the collector gives up early.** With `-XX:+UseGCOverheadLimit`, enabled by default, "the parallel GC will throw an `OutOfMemoryError` if more than 98% of the total time is spent on garbage collection and less than 2% of the heap is recovered" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). In JDK 25 only the Parallel collector implements the check: its allocation path sets the overhead flag, while G1's ignores it [Src: HotSpot jdk-25-ga, parallelScavengeHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/parallel/parallelScavengeHeap.cpp) [Src: HotSpot jdk-25-ga, g1CollectedHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1CollectedHeap.cpp). Under G1 there is no such early exit: the JVM keeps collecting until an allocation fails with `Java heap space`. The message names the same disease as a leak, a live set close to the heap size; it only arrives sooner.
- **Explicit collections from code you did not write.** Under load, a library that calls `System.gc()` adds a collection per call under Serial, Parallel and G1, which G1 logs as `Pause Full (System.gc())` [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java): a stop-the-world collection of the whole heap, whose cost [§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers) explains, so a call that was cheap on a test heap is not cheap on a production one. The evidence is the cause in the GC log, `(System.gc())`; the caller is in the JDK Flight Recorder event `jdk.SystemGC`, which the default recording settings enable with a stack trace [Src: JDK 25, lib/jfr/default.jfc] (recording and reading JFR files is [10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)'s). `-XX:+DisableExplicitGC` removes the pauses, `-XX:+ExplicitGCInvokesConcurrent` turns them into a concurrent cycle under G1 (Shenandoah has it on by default [Src: HotSpot jdk-25-ga, shenandoahSATBMode.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/mode/shenandoahSATBMode.cpp) [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java)) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java).
- **What `DisableExplicitGC` breaks.** Code that calls `System.gc()` because it needs reference processing stops working: direct buffers then fail with `Cannot reserve … bytes of direct buffer memory` as soon as the heap is quiet enough that no collection happens on its own [Src: JDK 25, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/Bits.java) [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java). The failure depends on load in a counter-intuitive way: a busy service collects often and frees its buffers in passing, while a lightly loaded one with large buffers is the one that fails.
- **Configuration and deployment.** None of these flags changes what is reachable; they change only when collections run. They are start-up options, so a change ships with a restart, and the values of a running JVM can be read with `jcmd <pid> VM.flags` [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) ([10 § 5](10-jvm-performance-and-troubleshooting.md#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo) covers the tool) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java).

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
- *"Garbage collection means Java has no memory leaks."* The collector frees unreachable objects only; an object that is reachable but never used again, such as a closed session in a static map, stays forever [Lab: ReachabilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java). The classic cases are listeners never removed ([Q01.26](01-java-oop-fundamentals.md#q01-26)), class-loader leaks ([Q08.18](08-jvm-memory-and-class-loading.md#q08-18)) and `ThreadLocal` values on pooled threads ([11 § 11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)). The myth comes from the contrast with C, where a leak means forgetting `free`; in Java the leak is remembering too much.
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
| Major | the old generation; in the GC Tuning Guide, "the entire heap" | depends on who says it | tools and blog posts; in HotSpot's logs only generational ZGC's `Major Collection`, both generations and mostly concurrent ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)) [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java) |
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
### The problem it solves

Two services run the same code on the same 8 GB heap. The first, on an old Java 8 start script with `-XX:+UseConcMarkSweepGC`, ran for days with pauses of a few milliseconds and then, once a week, stopped for several seconds while its log said the old generation still had gigabytes free. The second runs a low-pause collector: it never pauses for long, yet it needs more CPU than the first for the same traffic, and when traffic spikes its threads slow down without any pause in the log. Neither behavior makes sense if "the GC" is one black box. The first collector freed memory without moving objects, so its free space broke into holes too small for the objects being promoted, and only a stop-the-world compaction could fix that. The second moves objects while the application runs, and pays for it with code that runs on every reference read or write in the application's own threads. This section explains the three ways of reclaiming memory (mark-sweep, mark-compact and copying), what each costs and where HotSpot uses each, then how a collector marks while the application keeps changing the object graph, and why that needs **barriers**: small pieces of code the JVM adds around reference loads and stores.

### Mental model

Think of a car park after a concert. **Mark-sweep** walks every row and puts a "free" sign on each empty space: quick to do, but the free spaces stay scattered, and a coach that needs four spaces in a row cannot park although a hundred single spaces are free. **Mark-compact** asks every remaining car to move forward until the rows are packed, and gives everyone the new space number; afterwards, the whole back of the car park is one empty block. **Copying** opens a second, empty car park and drives only the remaining cars across, one after another; the old car park is then empty in one go, and the work depended only on how many cars were left, not on how big the car park was.

Marking while the application runs is like counting the cars in the car park while people are still moving them around. A counter who has finished row A and moves on to row B can miss a car that a driver moves from row B, not yet counted, into row A, already counted. A barrier is the rule every driver follows while the count is running: "before you take a car out of a row, tell the counter", or "after you park in a counted row, tell the counter to count that row again".

```mermaid
stateDiagram-v2
    [*] --> White: marking starts (every object)
    White --> Grey: a root or a scanned object points to it
    Grey --> Black: the marker has scanned its fields
    Black --> Grey: incremental-update barrier (a white object stored into it)
    White --> Grey: SATB barrier (its reference is about to be overwritten)
    Black --> [*]: marking ends: live
    White --> [*]: marking ends: garbage
```

What to notice: marking ends when nothing is grey, and everything still white is freed. The two barrier arrows exist only because the application keeps storing references while the marker works; without them, a reference stored into a black object is never looked at again.

### How it actually works

**Every algorithm starts by marking.** A tracing collector first finds the live objects by following references from the roots ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)). The classic description uses three colors: **white** (not reached yet; still white at the end means garbage), **grey** (reached, but its fields not scanned yet) and **black** (reached and scanned). HotSpot's G1 uses the same vocabulary in its marking code, where marking an object and pushing it on the work queue is "grey the object" and the work queues hold "grey objects" [Src: HotSpot jdk-25-ga, g1ConcurrentMark.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1ConcurrentMark.hpp). The three algorithms differ in what they do once the live objects are known.

**Mark-sweep** leaves live objects where they are and turns the space between them into free blocks, which a later allocation finds in **free lists** (lists of free blocks by size). The sweep reads the whole heap, live or dead, and the free space is only as useful as its largest hole: in the lab's model heap of 64 slots filled with 2-slot objects, a sweep that frees every other object leaves 32 free slots, the largest hole is 2 slots, and a 4-slot allocation fails [Lab: SlotHeapTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/SlotHeapTest.java). That is **fragmentation**. HotSpot's last non-moving old generation was CMS's [Deprecated since Java 9 — use G1] · [Removed in Java 14]: it kept its free space in free lists (`CompactibleFreeListSpace`) and could start a collection early because of "excessive fragmentation in the generation" [Src: HotSpot jdk-11+28, compactibleFreeListSpace.hpp](https://github.com/openjdk/jdk/blob/jdk-11%2B28/src/hotspot/share/gc/cms/compactibleFreeListSpace.hpp) [Src: HotSpot jdk-11+28, concurrentMarkSweepGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-11%2B28/src/hotspot/share/gc/cms/concurrentMarkSweepGeneration.cpp). CMS was deprecated in Java 9 and removed in Java 14 [Doc: JEP 291](https://openjdk.org/jeps/291) [Doc: JEP 363](https://openjdk.org/jeps/363), so no collector in Java 25 has a sweep-only old generation.

**Mark-compact** moves the live objects together so the free space becomes one block, and allocation goes back to bumping a pointer ([08 §3](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement)). Moving an object means every reference to it must change, so compaction is a sequence of passes. Serial's full collection is HotSpot's plainest example, a "global mark-compact garbage collection … using a four-phase pointer forwarding algorithm" [Src: HotSpot jdk-25-ga, serialFullGC.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/serialFullGC.hpp), and its log names the four phases [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java):

1. **Mark live objects** from the roots.
2. **Compute new object addresses**: walk the heap in address order and give each live object its destination, recorded as a **forwarding pointer** in the object (the mark word has room for it, [08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers)).
3. **Adjust pointers**: rewrite every reference, in roots and in live objects, to the forwarded address.
4. **Move objects** to their new addresses.

The work grows with the size of the heap (the walks in phases 2 and 4) and with the number of references (phase 3), and everything happens while the application is stopped. In the lab's model, compaction of the same fragmented heap leaves one 32-slot free block, keeps the live objects in their original order, and the 4-slot allocation succeeds [Lab: SlotHeapTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/SlotHeapTest.java). Parallel's full collection is a parallel mark-compact (its log shows `Marking Phase`, `Summary Phase`, `Adjust Pointers` and `Compaction Phase`), and G1's full collection is too: the GC Tuning Guide calls it "an in-place stop-the-world full heap compaction", and its log shows `Phase 1: Mark live objects` to `Phase 4: Compact heap` [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java).

**Copying** marks and moves in one pass: each live object reached is copied into an empty **to-space** with a bump pointer, a forwarding pointer is left in the old copy, and when the pass ends the whole **from-space** is free. The cost is proportional to the live objects only, because dead objects are never read, and the price is the to-space that must be kept empty [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html). In the lab's model, evacuating the heap with 16 live 2-slot objects copies 32 slots, while the sweep of the same heap visited all 64 [Lab: SlotHeapTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/SlotHeapTest.java). This is the young collection of [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections), where the survivor spaces are the to-space [Src: HotSpot jdk-25-ga, defNewGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/defNewGeneration.cpp), and it is how G1 reclaims space: "G1 reclaims space mostly by using evacuation: live objects found within selected memory areas to collect are copied into new memory areas, compacting them in the process" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). G1 copies region by region, so it needs free regions as its to-space, not half the heap ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)).

| | Mark-sweep | Mark-compact | Copying (evacuation) |
|---|---|---|---|
| Work grows with | marking: live objects; sweep: the whole heap | live objects, then the heap (address-order walks) and references | live objects only |
| Free space after | scattered holes, free lists | one block, bump allocation | one block (the whole from-space), bump allocation |
| Moves objects | no | yes, references updated in a separate pass | yes, forwarding pointer left while copying |
| Extra space | none | none (in place) | an empty to-space or free regions |
| In HotSpot 25 | no collector (CMS, removed in Java 14) | Serial, Parallel and G1 full collections | Serial and Parallel young collections; G1 young and mixed collections; ZGC and Shenandoah, concurrently |

[Src: HotSpot jdk-25-ga, serialFullGC.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/serialFullGC.hpp) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Doc: JEP 363](https://openjdk.org/jeps/363) [Doc: JEP 333](https://openjdk.org/jeps/333) [Doc: JEP 189](https://openjdk.org/jeps/189) [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java) [Lab: SlotHeapTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/SlotHeapTest.java)

**Concurrent marking and the lost object.** Marking a large old generation inside a pause would make the pause as long as the live set is big, so G1, ZGC and Shenandoah mark while the application runs. The application's threads are called the **mutator** in collector literature, because they mutate the object graph the marker is reading. A concurrent marker can then miss a live object. Two things must both happen while marking runs:

1. The mutator stores a reference to a white object into a black object, which the marker will not scan again.
2. The mutator erases every path to that white object from grey objects, so the marker will not reach it some other way.

The white object is then still white when marking ends, and it is freed while the application holds a reference to it. In the lab's model, with root A → B → C: the marker scans A (A black, B grey), the mutator stores C into A and clears B's reference to C, and marking finishes with C white although C is reachable from A [Lab: TriColorMarkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/TriColorMarkingTest.java). A collector prevents this by breaking one of the two conditions, with code the JVM runs around every reference store while marking is active.

```mermaid
sequenceDiagram
    participant M as Marker
    participant A as Mutator
    M->>M: scan A: A black, B grey
    A->>A: A.z = C (store into black A)
    A->>A: B.y = null (last grey path to C erased)
    Note over A: SATB pre-write barrier: the old value C is queued for the marker
    M->>M: scan B (nothing to C), then the queued C
    Note over M: without the barrier, C ends white and is freed while A refers to it
```

What to notice: the race needs both stores, and SATB breaks it by remembering the *old* value of the erased reference, not by looking at the new one.

**Snapshot-at-the-beginning (SATB)** breaks condition 2. A **pre-write barrier** records the value a store is about to overwrite, so nothing reachable when marking started can disappear from the marker's view. G1's marking "uses an algorithm called Snapshot-At-The-Beginning (SATB). It takes a virtual snapshot of the heap at the time of the Concurrent Start pause. All objects that were live at the start of marking are considered live for the remainder of marking" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). In HotSpot, G1's `write_ref_field_pre` loads the old value of the field and, if it is not null and marking is active, puts it in the thread's SATB queue; "SATB is only active during marking", and outside marking the barrier returns at once [Src: HotSpot jdk-25-ga, g1BarrierSet.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1BarrierSet.inline.hpp) [Src: HotSpot jdk-25-ga, satbMarkQueue.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/satbMarkQueue.hpp). Shenandoah keeps the same kind of SATB queues for its concurrent marking [Src: HotSpot jdk-25-ga, shenandoahBarrierSet.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoahBarrierSet.hpp). The price is **floating garbage**: an object that dies during marking is still treated as live until the next cycle; the guide says so, "objects that become dead (unreachable) during marking are still considered live for the purpose of space reclamation", in exchange for "better latency during the Remark pause" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). The same applies to reading a `WeakReference` during marking: G1 queues the referent it returns, because "the object may not have been reachable (part of the snapshot) when marking started" [Src: HotSpot jdk-25-ga, g1BarrierSet.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1BarrierSet.inline.hpp) ([§7](#7-reference-types-cleaner-and-the-end-of-finalization)).

**Incremental update** breaks condition 1 instead: a **post-write barrier** notes the object a reference was stored into, and the marker scans it again before marking ends. CMS did this with its card table: a comment in its source describes the race exactly ("an only reference to an object A was placed in object B after the marker scanned B. Unless B is rescanned, A would be collected") and the fix, rescanning the cards dirtied since marking started during its stop-the-world remark pause [Src: HotSpot jdk-11+28, concurrentMarkSweepGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-11%2B28/src/hotspot/share/gc/cms/concurrentMarkSweepGeneration.cpp). It retains less floating garbage, but the remark pause must rescan whatever the mutator dirtied. In the lab's model, both barriers keep C marked; when the only reference to B is cleared during marking, SATB still marks B and incremental update does not [Lab: TriColorMarkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/TriColorMarkingTest.java). With CMS gone, no Java 25 collector uses incremental update; it matters as history and as the other answer to the interview question.

**Write barriers for generations and regions.** The card marking of [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections) is also a post-write barrier, and it runs whether or not marking is active, because every young collection needs the old-to-young references. Serial and Parallel mark the card of the updated object or array element [Src: HotSpot jdk-25-ga, cardTableBarrierSet.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/cardTableBarrierSet.hpp). G1 keeps a **remembered set** instead of one card table scan: "the set of locations outside the collection set that contain references into the collection set", recorded as 512-byte cards [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Every young region is in every collection set, so a store into a young object needs no record, and G1's `write_ref_field_post` filters it out first: it does nothing when the field's card is marked young; otherwise the slow path dirties the card and queues it on a per-thread dirty card queue, from which the remembered sets are updated [Src: HotSpot jdk-25-ga, g1BarrierSet.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1BarrierSet.inline.hpp) [Src: HotSpot jdk-25-ga, g1BarrierSet.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1BarrierSet.cpp) ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)). So a G1 reference store can run two barriers: the SATB pre-write barrier while marking, and the card post-write barrier always. Generational ZGC uses store barriers for the same purpose, "to efficiently keep track of references from objects in one generation to objects in another generation" [Doc: JEP 439](https://openjdk.org/jeps/439).

**Load barriers: moving objects while the application runs.** Copying in a pause is safe because no application thread can see the object between the copy and the reference update. ZGC and Shenandoah copy while the application runs, so a thread can load a reference to the old copy of an object that has just moved. They add a **load barrier**: code that runs when a reference is read from a field, checks whether it may point at a moved object, and if so returns the new address. ZGC's design is "load barriers in combination with colored object pointers", which "enables ZGC to do concurrent operations, such as object relocation, while Java application threads are running" [Doc: JEP 333](https://openjdk.org/jeps/333): metadata bits in each reference say whether the address is known to be correct, and in Java 25 the barrier's slow path finds the new address and **self-heals** the field with a compare-and-swap, so the next load of that field takes the fast path [Src: HotSpot jdk-25-ga, zBarrier.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/z/zBarrier.hpp) [Src: HotSpot jdk-25-ga, zBarrier.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/z/zBarrier.inline.hpp). Shenandoah's load-reference barrier checks whether the loaded object is in the collection set; if it has been copied, it returns the copy, and if it has not been copied yet, the application thread copies it itself, then updates the field it loaded from [Src: HotSpot jdk-25-ga, shenandoahBarrierSet.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoahBarrierSet.inline.hpp). (JEP 189's original design, from 2014, added "an indirection pointer to every Java object" for the same purpose [Doc: JEP 189](https://openjdk.org/jeps/189).) How each collector schedules its phases is [§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)'s subject; the lab shows both logging `Concurrent` mark and relocation or evacuation phases between short `Pause` phases [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java).

**Barriers are the price of short pauses.** Every barrier is extra work in the application's threads, on its hottest operations, reference loads and stores, interpreted or compiled. A collector that does more work concurrently needs more barriers and more CPU for its own threads: Shenandoah's JEP states it "trades concurrent cpu cycles and space for pause time improvements" [Doc: JEP 189](https://openjdk.org/jeps/189), and ZGC's experimental JEP set itself the goal of "no more than 15% application throughput reduction compared to using G1" [Doc: JEP 333](https://openjdk.org/jeps/333). Serial and Parallel, with only a card-marking store barrier and no concurrent phases, give the most throughput per CPU and the longest pauses. That trade-off, measured per collector, is [§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)'s table.

### Code

The approach: the algorithms run inside HotSpot and cannot be single-stepped from Java, so the lab does two things. It models them, with names and slots instead of memory, to show the properties the prose claims (fragmentation, compaction, copying cost, the lost object and each barrier); and it runs one workload under every collector to show that each collector's log names the algorithm it uses.

1. Build a tiny object graph (`link`), start marking from a root, and let the marker advance one grey object per `step()`.
2. Between two steps, perform the two mutator stores of the race through `store`, which applies the configured barrier.
3. Finish marking and compare the marked set with what is reachable now.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/s03/TriColorMarking.java
    // The application's reference store, with the barrier the collector asked the JIT to emit around it.
    public void store(String holder, String field, String target) {
        if (marking && barrier == Barrier.SATB) {
            shade(heap.get(holder).get(field)); // pre-write: keep the value about to be overwritten
        }
        object(holder).put(field, target);
        if (marking && barrier == Barrier.INCREMENTAL_UPDATE && colors.get(holder) == Color.BLACK) {
            regrey(holder); // post-write: the holder must be scanned again
        }
    }
```

The model is deterministic on purpose: the question is what each barrier does *given* the race, not whether a real JVM happens to produce the race in a test run.

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/s03/TriColorMarkingTest.java
    // root A → B → C; the marker scans A, then the application moves the only path to C from B into A.
    private static TriColorMarking lostObjectRace(Barrier barrier) {
        var marking = new TriColorMarking(barrier).link("A", "x", "B").link("B", "y", "C");
        marking.startMarking("A");
        marking.step(); // A is black, B grey, C white
        marking.store("A", "z", "C"); // a white object stored into a black one
        marking.store("B", "y", null); // the last grey path to C is erased
        return marking;
    }

    @Test
    @DisplayName("M09 §3 · without a barrier, concurrent marking misses an object the application still reaches")
    void noBarrier_losesAReachableObject() {
        var marking = lostObjectRace(Barrier.NONE);

        Set<String> marked = marking.finishMarking();

        assertThat(marking.reachableNow()).contains("C");
        assertThat(marked).doesNotContain("C"); // a sweep would now free a live object
        assertThat(marking.color("C")).isEqualTo(Color.WHITE);
    }
```

The real collectors, from one run of `AlgorithmWorkload` per collector (`-Xlog:gc,gc+phases=info`, 2026-12-07, JDK 25.0.5.1; time stamps removed, lines selected): Serial's full collection in its four mark-compact phases, G1's concurrent marking between a start pause and the Remark and Cleanup pauses, and one generational ZGC young collection whose expensive phases are `Concurrent` (the interleaved `O:` line belongs to an old collection running at the same time). `AlgorithmLogsTest` asserts these phase names, not the timings [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java).

```text
[gc,phases] GC(64) Phase 1: Mark live objects 2.073ms
[gc,phases] GC(64) Phase 2: Compute new object addresses 1.714ms
[gc,phases] GC(64) Phase 3: Adjust pointers 1.066ms
[gc,phases] GC(64) Phase 4: Move objects 0.992ms
[gc       ] GC(64) Pause Full (System.gc()) 24M->10M(61M) 6.048ms

[gc] GC(32) Pause Young (Concurrent Start) (System.gc()) 18M->10M(64M) 1.361ms
[gc] GC(33) Concurrent Mark Cycle
[gc] GC(33) Pause Remark 10M->10M(44M) 0.534ms
[gc] GC(33) Pause Cleanup 10M->10M(44M) 0.017ms
[gc] GC(33) Concurrent Mark Cycle 8.065ms

[gc,phases] GC(3) y: Pause Mark Start 0.008ms
[gc,phases] GC(3) y: Concurrent Mark 0.623ms
[gc,phases] GC(3) y: Pause Mark End 0.023ms
[gc,phases] GC(2) O: Concurrent Relocate 4.030ms
[gc,phases] GC(3) y: Concurrent Select Relocation Set 0.184ms
[gc,phases] GC(3) y: Pause Relocate Start 0.010ms
[gc,phases] GC(3) y: Concurrent Relocate 0.490ms
```

To see which algorithms a service's collector runs, and how long each phase takes:

```bash
java -Xlog:gc,gc+phases=info -jar app.jar   # pause kinds plus the phases of each collection
```

### Failure modes and operations

- **Fragmentation.** A non-moving old generation can fail to place an object while the total free space is large, which is the week-long CMS pattern of the opening: frequent short pauses, then a long compacting full collection [Src: HotSpot jdk-11+28, concurrentMarkSweepGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-11%2B28/src/hotspot/share/gc/cms/concurrentMarkSweepGeneration.cpp) [Lab: SlotHeapTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/SlotHeapTest.java). Java 25's collectors all move objects, so classic fragmentation is mostly gone; what remains is per-region waste in G1, such as large objects that occupy whole regions ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)), and Parallel's promotion buffers, where "dividing the available space into these 'promotion buffers' can cause a fragmentation effect" [Doc: GC Tuning Guide 25, Parallel Collector](https://docs.oracle.com/en/java/javase/25/gctuning/parallel-collector1.html).
- **Copying with nowhere to copy to.** A copying collector needs free space for what survives. In G1, "evacuation failure means that G1 could not move some objects during garbage collection", and if a collection frees nothing at all, G1 schedules a full collection, an in-place compaction that "might be very slow" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Serial's equivalent is the promotion failure of [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections). The evidence is in `-Xlog:gc*` before the `Pause Full` line.
- **Concurrent marking losing the race against allocation.** A concurrent collector must finish its cycle before the application fills the heap. CMS's name for losing that race was "concurrent mode failure", followed by a full stop-the-world collection [Src: HotSpot jdk-11+28, concurrentMarkSweepGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-11%2B28/src/hotspot/share/gc/cms/concurrentMarkSweepGeneration.cpp); in Java 25 the same pressure shows up as G1 full collections (§5) and as allocation stalls in ZGC and Shenandoah (§6). Under load this is the usual failure: a higher allocation rate fills the heap faster while the concurrent threads have the same CPU budget. The ZGC guide asks for "enough headroom in the heap to allow allocations to be serviced while the GC is running" [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html).
- **CPU taken from the application.** Concurrent phases run on collector threads that compete with request threads, and barriers run inside the request threads. `-XX:ConcGCThreads` "sets the number of threads used for concurrent GC", by default about a quarter of `-XX:ParallelGCThreads` (the stop-the-world workers), both derived from "the number of CPUs available to the JVM" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). In a container with a small CPU limit, those threads and the application share very little CPU; sizing them is [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)'s, and the pod side is [49](49-containers-kubernetes-and-aws.md)'s.
- **Observability and deployment.** `-Xlog:gc+phases=info` names each phase and its duration, and the concurrent phases are logged separately from the `Pause` ones, so a log shows which work stopped the application [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java). The algorithm comes with the collector, chosen by a start-up flag; switching it is a restart and a change in CPU and memory profile, to be load-tested like any other release ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)).

> [!NOTE]
> **Version notes.** Java 8: CMS, a concurrent mark-sweep old generation with incremental-update marking and free lists, is available with `-XX:+UseConcMarkSweepGC` [Src: HotSpot jdk-11+28, concurrentMarkSweepGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-11%2B28/src/hotspot/share/gc/cms/concurrentMarkSweepGeneration.cpp). Java 9: CMS is deprecated [Deprecated since Java 9 — use G1] [Doc: JEP 291](https://openjdk.org/jeps/291), and G1 becomes the default [Doc: JEP 248](https://openjdk.org/jeps/248). Java 14: CMS is removed [Removed in Java 14] [Doc: JEP 363](https://openjdk.org/jeps/363); the flag now stops the JVM at start-up with "Unrecognized VM option" [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java), [§4](#4-hotspot-collectors-and-how-the-jvm-picks-one). Java 15: ZGC and Shenandoah, both concurrently copying with load barriers, become product features [Doc: JEP 377](https://openjdk.org/jeps/377) [Doc: JEP 379](https://openjdk.org/jeps/379). Java 21: generational ZGC adds store barriers for its remembered sets [Doc: JEP 439](https://openjdk.org/jeps/439). In Java 25, every collector moves objects, and the concurrent ones mark with SATB or with ZGC's colored pointers.

### Best practices and anti-patterns

- Do read a collector's behavior from its phase log before tuning it, because "the GC is slow" can mean a long mark-compact pause, an evacuation failure or concurrent threads starved of CPU, and each has a different fix [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java).
- Do budget CPU for a concurrent collector, not only heap, because its marking and relocation threads and its barriers run on the same cores as the application [Doc: JEP 189](https://openjdk.org/jeps/189) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java).
- Do leave heap headroom above the live set for a concurrent collector, because the application keeps allocating while a cycle runs, and SATB counts objects that die during marking as live until the next cycle [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html).
- Do not compare collectors by pause times alone, because a collector with shorter pauses pays in barriers and concurrent CPU, which shows up as lower throughput and higher latency under CPU saturation, not in the pause log [Doc: JEP 333](https://openjdk.org/jeps/333).
- Do not carry CMS flags (`-XX:+UseConcMarkSweepGC`, `-XX:CMSInitiatingOccupancyFraction`) into a Java 25 start script, because CMS was removed in Java 14 and an unrecognized VM option stops the JVM at start-up [Doc: JEP 363](https://openjdk.org/jeps/363) [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java) ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)).

### Misconceptions and traps

- *"Copying collectors are slow because they copy the whole heap."* A copying collection copies only the live objects; the dead ones are never read, which is why a young generation full of garbage is collected quickly [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html) [Lab: SlotHeapTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/SlotHeapTest.java). The myth comes from picturing "copying" as copying memory, rather than copying objects that are still reachable.
- *"A concurrent collector has no pauses."* G1's concurrent marking sits between stop-the-world pauses (Concurrent Start, Remark, Cleanup), and ZGC and Shenandoah still pause briefly to start and end marking and relocation [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). "Concurrent" names the phases that do not stop the application; it does not promise that none does. The myth comes from the collectors' marketing summaries, which quote pause targets and not the pauses' existence.
- *"Barriers are work the GC threads do."* Barriers run in the application's own threads, inside the code for every reference load or store, interpreted or compiled; G1's SATB and card barriers enqueue into per-thread queues, and Shenandoah's load barrier may copy an object in the application thread [Src: HotSpot jdk-25-ga, g1BarrierSet.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1BarrierSet.inline.hpp) [Src: HotSpot jdk-25-ga, shenandoahBarrierSet.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoahBarrierSet.inline.hpp). The myth comes from treating the collector as a separate process; its cost is spread into the application's code.
- *"SATB marking is exact: whatever dies is freed in the same cycle."* SATB treats everything live at the start of marking as live for the whole cycle, so objects that die during marking float until the next one [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Lab: TriColorMarkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/TriColorMarkingTest.java). The belief comes from stop-the-world marking, which is exact because nothing changes during it.
- *"Mark-sweep-compact is how the JVM's GC works."* Once true for CMS's old generation, which swept without moving objects and kept its free space in free lists, until Java 14 [Src: HotSpot jdk-11+28, compactibleFreeListSpace.hpp](https://github.com/openjdk/jdk/blob/jdk-11%2B28/src/hotspot/share/gc/cms/compactibleFreeListSpace.hpp). Now: no Java 25 collector sweeps; young and mixed collections copy, full collections mark-compact, and ZGC and Shenandoah copy concurrently [Removed in Java 14] [Doc: JEP 363](https://openjdk.org/jeps/363) [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java). The phrase survives from Java 8-era tutorials.

Questions that drill this section: [Q09.07](#q09-07), [Q09.08](#q09-08), [Q09.09](#q09-09).

## 4. HotSpot collectors and how the JVM picks one
### The problem it solves

A team moves an order service from an 8-core VM to Kubernetes, with the same image, the same start script and the same 1 GB heap, and sets the pod's CPU limit to one core because the service is mostly idle. The next week, p99 latency (the time 99% of requests finish within, [44](44-observability-logging-metrics-slos.md)) doubles at the same traffic, and the GC log, which nobody had read since the move, has a different first line: `Using Serial` instead of `Using G1`. Nothing in the deployment chose a collector; the JVM chose one at start-up from the CPUs and memory it saw, and the new pod looked like a small machine. A second team upgrades a service from Java 8 to 17 and copies the old start script with it; the JVM does not start at all, because the script still says `-XX:+UseConcMarkSweepGC`. Both incidents come from the same gap: not knowing which collectors a Java 25 JVM has, which one it runs when nobody says, and what an old flag does today. This section covers the six collectors of HotSpot in Java 25 and their design goals, the ergonomic rule that picks one, the selection flags and the retired ones, and the trade-off table used to choose.

### Mental model

Think of the cleaning staff of a supermarket. **Serial** is one cleaner who closes the shop, cleans it alone and reopens: no coordination cost, fine for a corner shop. **Parallel** sends a whole team when the shop closes: the shop is closed for less time per clean, and the team cleans the most floor per hour, but the shop is still closed while they work. **G1** divides the floor into aisles and, with a promise about how long the doors stay shut, closes briefly to clean only the dirtiest aisles, while some of the inspection happens with customers inside. **ZGC** and **Shenandoah** clean with the customers inside almost all the time, closing the doors only for moments; the price is that every customer has to follow a few extra rules (the barriers of [§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)) and the cleaners take some of the till staff's time. **Epsilon** is no cleaner at all: the shop closes for good when the floor is full. The manager hires one crew per shop and keeps it until the shop restarts.

```mermaid
flowchart TD
    A["No collector flag: G1 (server-class machine)"] --> B{"Measured p99 pause above the latency budget, after heap sizing?"}
    B -- yes --> C["ZGC (or Shenandoah, if the build ships it)"]
    B -- no --> D{"One CPU or a small heap, footprint first?"}
    D -- yes --> E[Serial]
    D -- no --> F{"Batch job: total throughput only, long pauses acceptable?"}
    F -- yes --> G[Parallel]
    F -- no --> H[Stay on G1]
```

What to notice: the default is the first answer, and every arrow away from it starts from a measurement or a hard constraint (one CPU, a batch job), not from a collector's reputation.

### How it actually works

**One collector per JVM, fixed at start-up.** HotSpot keeps a list of the collectors compiled into the build, each switched on by one boolean flag: `-XX:+UseSerialGC`, `-XX:+UseParallelGC`, `-XX:+UseG1GC`, `-XX:+UseZGC`, `-XX:+UseShenandoahGC` and `-XX:+UseEpsilonGC`. At start-up it checks that exactly one is set; with none set it picks one (ergonomics, below), and with two set it stops with "Multiple garbage collectors selected" [Src: HotSpot jdk-25-ga, gcConfig.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcConfig.cpp) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java). There is no switching later: a different collector is a restart, and each flag in the lab overrides the pick, even on one processor [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java).

**The collectors in Java 25 and what each is designed for.**

- **Serial** "uses a single thread to perform all garbage collection work, which makes it relatively efficient because there is no communication overhead between threads"; the GC Tuning Guide places it on single-processor machines and on "applications with small data sets (up to approximately 100 MB)" [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html). Young collections copy, full collections mark-compact, all stop-the-world ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)).
- **Parallel**, "also known as throughput collector", is "a generational collector similar to the serial collector" whose difference is that "the parallel collector has multiple threads that are used to speed up garbage collection" [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html). Every collection still stops the application; Parallel only makes each stop shorter by using more threads, and it has no concurrent phase.
- **G1** "is a mostly concurrent collector", designed "to meet a pause-time goal with high probability, while achieving high throughput", and is "selected by default on most hardware and operating system configurations" [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html). Its pause goal, `-XX:MaxGCPauseMillis`, defaults to 200 milliseconds and is "a soft goal"; "the other generational collectors do not use a pause time goal by default" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). Regions, remembered sets and mixed collections are [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)'s.
- **ZGC** "provides max pause times under a millisecond, but at the cost of some throughput", with "pause times … independent of heap size", for heaps "from a few hundred megabytes to 16TB" [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html). It became a product feature in Java 15 [Doc: JEP 377](https://openjdk.org/jeps/377), generational in Java 21 [Doc: JEP 439](https://openjdk.org/jeps/439), and generational is its only mode since Java 24 [Removed in Java 24: non-generational ZGC] [Doc: JEP 490](https://openjdk.org/jeps/490).
- **Shenandoah** "reduces GC pause times by doing evacuation work concurrently with the running Java threads", so that pause times "are independent of heap size" [Doc: JEP 189](https://openjdk.org/jeps/189); it became a product feature in Java 15 [Doc: JEP 379](https://openjdk.org/jeps/379). Its generational mode (`-XX:ShenandoahGCMode=generational`) is a product option in Java 25, and the default mode is still single-generation: "By default, Shenandoah will continue to use a single generation" [Final since Java 25, JEP 521] [Doc: JEP 521](https://openjdk.org/jeps/521). Whether a JDK has Shenandoah is decided when the JDK is built: a build without it rejects the flag with "Option -XX:+UseShenandoahGC not supported" [Src: HotSpot jdk-25-ga, gcConfig.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcConfig.cpp). Oracle's GC Tuning Guide and `java` man page for 25 do not document it [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html); the Temurin 25.0.5.1 build the lab runs on has it [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java).
- **Epsilon** [Experimental in Java 11: -XX:+UnlockExperimentalVMOptions] "handles memory allocation but does not implement any actual memory reclamation mechanism. Once the available Java heap is exhausted, the JVM will shut down"; its JEP aims it at performance and memory-pressure testing [Doc: JEP 318](https://openjdk.org/jeps/318). Without the unlock flag the JVM does not start [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java). It is a test tool, not a production collector.

**How the JVM picks one: ergonomics.** With no selection flag, the rule is "Garbage-First (G1) Collector on server-class machines, Serial Collector otherwise", and "the VM considers machines as server-class if the VM detects two or more processors and physical memory larger than or equal to 1792 MB" [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html). In HotSpot the check is `os::is_server_class_machine()`: at least 2 active processors and at least 2 GB of physical memory minus 256 MB allowed to be "missing" (hence 1792 MB); on CPUs that report several logical processors per package it also divides the processor count by that number and requires at least two packages; and the flags `-XX:+AlwaysActAsServerClassMachine` and `-XX:+NeverActAsServerClassMachine` override the test [Src: HotSpot jdk-25-ga, os.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/os.cpp) [Src: HotSpot jdk-25-ga, gcConfig.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcConfig.cpp). On Linux, container support (on by default) makes the JVM determine "the amount of memory and number of processors that are available to a Java process running in docker containers" from the container, and `-XX:ActiveProcessorCount` overrides the processor count [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). So a pod limited to one CPU, or to less than 1792 MB, gets Serial. In the lab, `-XX:ActiveProcessorCount=1` gives `Using Serial` and `=4` gives `Using G1`; and `-XX:MaxRAM=1g`, which caps the memory the heap is sized from, does not change the pick, because the test reads physical memory, not `MaxRAM` [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java). `-XX:+PrintFlagsFinal` shows who decided: the collector's flag is `{ergonomic}` when the JVM picked it and `{command line}` when someone chose it [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java).

**Retired flags: an error or a warning.** The `java` man page sorts retired options into two groups: obsolete options "are still accepted but ignored, and a warning is issued when they're used", while removed options result in "an error of: Unrecognized VM option" [Doc: java 25 man page, obsolete options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#obsolete-java-options) [Doc: java 25 man page, removed options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#removed-java-options). An unrecognized option stops the JVM before `main`. In Java 25:

| Flag | What it did | Java 25 behavior |
|---|---|---|
| `-XX:+UseConcMarkSweepGC` | selected CMS; deprecated in 9, removed in 14 | "Unrecognized VM option": the JVM does not start |
| `-XX:-UseParallelOldGC` | paired Parallel's young collector with Serial's old one; deprecated in 14 | "Unrecognized VM option": the JVM does not start |
| `-XX:±ZGenerational` | chose ZGC's mode; deprecated in 23, obsolete in 24 | "Ignoring option ZGenerational; support was removed in 24.0", and ZGC runs generational |
| `-XX:+UseEpsilonGC` without `-XX:+UnlockExperimentalVMOptions` | (experimental since 11) | the JVM does not start: the option "is experimental and must be enabled via -XX:+UnlockExperimentalVMOptions" |

[Doc: JEP 291](https://openjdk.org/jeps/291) [Doc: JEP 363](https://openjdk.org/jeps/363) [Doc: JEP 366](https://openjdk.org/jeps/366) [Doc: JEP 474](https://openjdk.org/jeps/474) [Doc: JEP 490](https://openjdk.org/jeps/490) [Src: HotSpot jdk-25-ga, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/arguments.cpp) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java) [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java)

The CMS flag went through both stages. In Java 14, JEP 363 made it print a warning ("Ignoring option UseConcMarkSweepGC; support was removed in <version>") and "the VM will continue execution using the default collector" [Doc: JEP 363](https://openjdk.org/jeps/363); by Java 25 it is unrecognized and the JVM exits [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java). `ZGenerational` is in the first stage today: HotSpot's table of special flags lists it as deprecated in 23 and obsolete in 24, with no expiry release yet [Src: HotSpot jdk-25-ga, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/arguments.cpp).

**Throughput, latency, footprint: the trade-off.** The GC Tuning Guide frames tuning as two goals, a maximum pause time and an application throughput goal (`-XX:GCTimeRatio`, "the ratio of garbage collection time to application time is 1/(1+nnn)"), with footprint as the third pressure that shrinks the heap once both are met [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html). Each collector picks a point among the three. The cells are qualitative on purpose: the only numbers are the ones the sources state.

| Collector | Pauses | Throughput and CPU | Memory footprint | Fits |
|---|---|---|---|---|
| Serial | every collection stops the application, single-threaded | one GC thread, "relatively efficient because there is no communication overhead between threads" | the smallest | one CPU, heaps up to about 100 MB |
| Parallel | every collection stops the application, multi-threaded; "pauses of one second or longer" acceptable | the highest on multiprocessors: "peak application performance is the first priority" | no concurrent-cycle headroom needed | batch and offline jobs |
| G1 | mostly short young and mixed pauses aimed at a soft 200 ms goal; marking concurrent | high, minus SATB and remembered-set barrier work | remembered sets per region, headroom for concurrent marking | the default for services |
| ZGC | "under a millisecond", independent of heap size | "at the cost of some throughput": load and store barriers, concurrent threads | needs heap headroom so allocation continues during a cycle | strict latency, large heaps |
| Shenandoah | short, independent of heap size | "trades concurrent cpu cycles and space for pause time improvements" | extra space, as its JEP says | strict latency, on builds that ship it |

[Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html) [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) [Doc: JEP 189](https://openjdk.org/jeps/189)

The guide's own advice for choosing starts from the default: "Unless your application has rather strict pause-time requirements, first run your application and allow the VM to select a collector", then adjust the heap size, and only then change collector: Serial for small data sets or a single processor without pause requirements, Parallel when "peak application performance is the first priority" and "pauses of one second or longer are acceptable", G1 when "response time is more important than overall throughput", ZGC when "response time is a high priority" [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html). Measuring before and after a switch is [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)'s and [10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)'s.

**Class unloading, by collector.** A class is unloaded when its class loader becomes unreachable ([08 §5](08-jvm-memory-and-class-loading.md#5-class-loaders-delegation-identity-custom-loaders-and-leaks)), and only a collection that traces the whole heap can prove that. In the lab, every Java 25 collector unloaded the class of a dropped `URLClassLoader` within a few `System.gc()` requests [Lab: ClassUnloadingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/ClassUnloadingTest.java). G1 also unloads at the end of a concurrent marking cycle, controlled by `ClassUnloadingWithConcurrentMark` ("Do unloading of classes with a concurrent marking cycle", on by default) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp): with only concurrent cycles running (`-XX:+ExplicitGCInvokesConcurrent`), the class was unloaded with the flag on and never with it off [Lab: ClassUnloadingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/ClassUnloadingTest.java). That ability is why JEP 248 called G1, after concurrent class unloading arrived in 8u40, "a fully-featured garbage collector, ready to be the default" [Doc: JEP 248](https://openjdk.org/jeps/248).

### Code

The approach: a service should know, and log, which collector it runs, because the JVM may have picked it. The `GarbageCollectorMXBean` names are fixed per collector in HotSpot, so a small enum can name the collector from them; the lab then runs one child JVM per configuration and checks both the `-Xlog:gc` start-up line and the enum.

1. Read the names of the `GarbageCollectorMXBean`s.
2. Return the first collector whose expected bean names are all present (order does not matter: Parallel lists its old-generation bean first).
3. Fail loudly on unknown names rather than guess, so a new JDK or a different build shows up in a test.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/s04/RunningCollector.java
public enum RunningCollector {
    SERIAL("Copy", "MarkSweepCompact"),
    PARALLEL("PS Scavenge", "PS MarkSweep"),
    G1("G1 Young Generation", "G1 Old Generation"),
    ZGC("ZGC Minor Cycles", "ZGC Major Cycles"),
    SHENANDOAH("Shenandoah Cycles", "Shenandoah Pauses"),
    EPSILON("Epsilon Heap");

    // Log this once at start-up: the JVM may have picked the collector, and the pick depends on the machine.
    public static RunningCollector current() {
        return fromBeanNames(ManagementFactory.getGarbageCollectorMXBeans().stream()
                .map(GarbageCollectorMXBean::getName)
                .toList());
    }

    public static RunningCollector fromBeanNames(List<String> names) {
        return Arrays.stream(values())
                .filter(collector -> names.containsAll(collector.beanNames))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown collector beans: " + names));
    }
}
```

The test that reproduces the opening incident: the same program, started once with one active processor and once with four.

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java
    @Test
    @DisplayName("M09 §4 · with one active processor the JVM picks Serial, with four it picks G1")
    void ergonomicChoice_followsTheProcessorCount() throws Exception {
        var one = probe(List.of("-XX:ActiveProcessorCount=1", "-Xlog:gc"));
        var four = probe(List.of("-XX:ActiveProcessorCount=4", "-Xlog:gc"));

        assertThat(one.lines()).first().satisfies(line -> assertThat(line).endsWith("[gc] Using Serial"));
        assertThat(one.lines()).contains("running: SERIAL");
        assertThat(four.lines()).first().satisfies(line -> assertThat(line).endsWith("[gc] Using G1"));
        assertThat(four.lines()).contains("running: G1");
    }
```

The bean names behind the enum, as `SelectionProbe` printed them (2026-12-07, JDK 25.0.5.1 Temurin; one line per collector, joined here). G1 has a third bean for its concurrent cycle, and ZGC and Shenandoah report cycles and pauses separately, which matters when a dashboard sums "GC time" across beans ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java):

```text
Serial      Copy, MarkSweepCompact
Parallel    PS MarkSweep, PS Scavenge
G1          G1 Young Generation, G1 Concurrent GC, G1 Old Generation
ZGC         ZGC Minor Cycles, ZGC Minor Pauses, ZGC Major Cycles, ZGC Major Pauses
Shenandoah  Shenandoah Pauses, Shenandoah Cycles
Epsilon     Epsilon Heap
```

To check a JVM without changing code:

```bash
java -Xlog:gc -version                                       # first line: [gc] Using G1 (or Serial, Parallel, ...)
java -XX:+PrintFlagsFinal -version | grep -E 'Use\w+GC '     # {ergonomic} = picked by the JVM, {command line} = chosen
jcmd <pid> VM.flags                                          # the flags in force in a running JVM
```

### Failure modes and operations

- **A silent switch to Serial.** A JVM without a collector flag in a container with one CPU, or less than 1792 MB, runs Serial; every collection stops all application threads, and old-generation collections are full collections ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)) [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java). Nothing fails; latency changes. The evidence is the `Using …` line at the top of the GC log and the `{ergonomic}` origin in `-XX:+PrintFlagsFinal`. Under load it gets worse: more allocation means more collections, and during each one nothing but the single GC thread runs.
- **A retired flag stops the JVM.** An upgrade that carries old flags fails at start-up with "Unrecognized VM option" for CMS and `UseParallelOldGC`, before any health check can run; on Java 14 the CMS flag was instead ignored and the JVM fell back to the default collector without failing [Doc: JEP 363](https://openjdk.org/jeps/363) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java). Flags from several places (a base image, a start script, a platform's environment variable) are the usual source; [07 §10](07-java-modern-language-features.md#10-migration-paths-from-java-8-to-25) covers the rest of the Java 8 → 25 upgrade.
- **Two selection flags.** A base image that sets one collector and a start script that sets another stop the JVM with "Multiple garbage collectors selected" [Src: HotSpot jdk-25-ga, gcConfig.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcConfig.cpp) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java).
- **A low-latency collector on a throughput job.** ZGC and Shenandoah buy short pauses with barriers in the application's threads and with concurrent GC threads ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)); a nightly batch job, which only cares when it finishes, then takes longer for pauses nobody would have noticed. The GC Tuning Guide's own rule points such jobs at Parallel [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html) [Doc: JEP 189](https://openjdk.org/jeps/189).
- **A collector missing from the build.** A start script with `-XX:+UseShenandoahGC` that works on one vendor's JDK fails on a build compiled without Shenandoah, with "Option -XX:+UseShenandoahGC not supported" [Src: HotSpot jdk-25-ga, gcConfig.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcConfig.cpp). Changing the base image's JDK vendor is a change to test like a release.
- **Observability and deployment.** The collector is visible in three places: the `Using …` log line, the MXBean names (which is what metrics libraries export, so a dashboard built for G1's bean names shows nothing for ZGC), and `jcmd <pid> VM.flags` [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java). GC thread counts also follow the CPUs the JVM sees: `-XX:ParallelGCThreads` "depends on the number of CPUs available to the JVM and the garbage collector selected" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java); sizing for containers is [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)'s and the pod side is [49](49-containers-kubernetes-and-aws.md)'s.

> [!IMPORTANT]
> **Production scenario: the pod that became a small machine.** *As the interviewer frames it:* "We moved a payments API from VMs with 8 vCPUs to Kubernetes. To pack more pods per node we set `resources.limits.cpu: 1` and `memory: 2Gi`, kept `-Xmx1g`, and changed nothing else. Average latency is the same, but p99 went from 80 ms to 400 ms, and the spikes line up with GC pauses of 300 to 600 ms. On the VMs the longest pause was about 40 ms."
> **Reasoning.** The start script never chose a collector, so the JVM chose one from what it saw. With container support on, the JVM takes the processor count from the pod's CPU limit, and one processor fails the server-class test, so the pods run Serial instead of G1 [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java) [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java). Serial collects the old generation only with full, single-threaded, stop-the-world collections of the whole 1 GB heap, which explains spikes an order of magnitude above G1's mixed pauses; G1 had a 200 ms pause goal and concurrent marking, Serial has neither [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). Evidence: the first line of the GC log says `Using Serial`; `-XX:+PrintFlagsFinal` with the same options shows `UseSerialGC` with the origin `{ergonomic}`; the GC metrics' bean names change from `G1 …` to `Copy` and `MarkSweepCompact`. Fix: either give the pod at least 2 CPUs, which keeps the ergonomic choice on G1, or state the collector explicitly (`-XX:+UseG1GC`) so the choice no longer depends on the pod size; with one CPU, G1's concurrent work competes with the request threads on that core, so a second CPU is the better fix for a latency-sensitive API. Prevention: set the collector in the image's start script, log `RunningCollector.current()` or the `Using …` line at start-up, and alert on collector changes between releases. Every LTS release up to Java 25 has this trap; the Version notes below say which later release changes the default.

> [!NOTE]
> **Version notes.** Java 8: Parallel is the default on server-class machines ("a throughput-oriented collector such as the Parallel GC, which is currently the default"), and CMS is available [Doc: JEP 248](https://openjdk.org/jeps/248). Java 9: G1 becomes the default on server configurations [Doc: JEP 248](https://openjdk.org/jeps/248); CMS is deprecated [Deprecated since Java 9 — use G1] [Doc: JEP 291](https://openjdk.org/jeps/291). Java 11: Epsilon and ZGC arrive as experimental [Doc: JEP 318](https://openjdk.org/jeps/318) [Doc: JEP 333](https://openjdk.org/jeps/333). Java 14: CMS is removed (its flag ignored with a warning at first, unrecognized by Java 25) [Removed in Java 14] [Doc: JEP 363](https://openjdk.org/jeps/363); `-XX:-UseParallelOldGC` is deprecated [Doc: JEP 366](https://openjdk.org/jeps/366). Java 15: ZGC and Shenandoah become product features [Doc: JEP 377](https://openjdk.org/jeps/377) [Doc: JEP 379](https://openjdk.org/jeps/379). Java 21: generational ZGC [Final since Java 21, JEP 439] [Doc: JEP 439](https://openjdk.org/jeps/439); Java 23 makes it ZGC's default mode [Doc: JEP 474](https://openjdk.org/jeps/474) and Java 24 removes the other mode, so `ZGenerational` is ignored with a warning [Doc: JEP 490](https://openjdk.org/jeps/490). Java 25 (default): generational Shenandoah is a product option, not the default mode [Final since Java 25, JEP 521] [Doc: JEP 521](https://openjdk.org/jeps/521). Not in an LTS release: Java 26 reduces G1's synchronization to raise its throughput [Doc: JEP 522](https://openjdk.org/jeps/522), and Java 27 makes G1 the default in all environments, so a 1-CPU container no longer gets Serial [Doc: JEP 523](https://openjdk.org/jeps/523).

### Best practices and anti-patterns

- Do state the collector explicitly in production start scripts, because the ergonomic choice depends on the CPUs and memory of whatever machine or pod the JVM lands on, and the same image can run Serial in one environment and G1 in another [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java).
- Do start from G1 and move only with a measured reason, because the GC Tuning Guide's own procedure is to let the JVM select, size the heap, and only then change collector [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html).
- Do log the running collector at start-up and export it with the GC metrics, because a dashboard keyed to one collector's MXBean names goes blank, not red, when the collector changes [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java).
- Do audit JVM flags on every Java upgrade with `-XX:+PrintFlagsFinal` and a start-up smoke test, because removed GC flags stop the JVM and obsolete ones are silently ignored [Doc: java 25 man page, removed options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#removed-java-options) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java).
- Do choose Parallel for batch jobs that only care about total run time, because it is the throughput collector and long pauses cost them nothing [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html).
- Do not run Epsilon in production, because it never reclaims memory and the JVM shuts down when the heap is full; use it to measure a workload's allocation or the cost of another collector's barriers [Doc: JEP 318](https://openjdk.org/jeps/318).
- Do not copy a CMS-era tuning block into a modern start script, because those flags either stop the JVM or tune a collector that no longer exists ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)) [Doc: JEP 363](https://openjdk.org/jeps/363).

### Misconceptions and traps

- *"ZGC is always better than G1."* ZGC's pauses are shorter, "but at the cost of some throughput", and it needs CPU for concurrent threads and heap headroom for allocation during a cycle [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html) [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html). For a service whose p99 already meets its budget on G1, switching buys nothing and costs CPU. The myth comes from benchmarks that report pause times only.
- *"Parallel is obsolete."* It is still a product collector in Java 25, and the GC Tuning Guide still recommends it when "peak application performance is the first priority" and long pauses are acceptable [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java). What was deprecated in Java 14 was one pairing, Parallel's young collector with Serial's old one [Doc: JEP 366](https://openjdk.org/jeps/366). The myth comes from Java 9, when Parallel stopped being the default.
- *"G1 is the default everywhere since Java 9."* It is the default on server-class machines; a JVM that sees one processor or less than 1792 MB runs Serial in every LTS release up to 25 [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java). The Version notes above give the release after 25 that changes it. The myth comes from JEP 248's title, which leaves out the "server configurations" of its summary.
- *"An old GC flag is just ignored."* Once true for CMS: in Java 14 the JVM warned and ran the default collector [Doc: JEP 363](https://openjdk.org/jeps/363). Now: the CMS and `UseParallelOldGC` flags are unrecognized and the JVM does not start, while `ZGenerational` is still ignored with a warning [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java) [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java). Which of the two a flag gets depends on how far through its retirement it is [Doc: java 25 man page, obsolete options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#obsolete-java-options).
- *"`-XX:MaxRAM` (or `-Xmx`) decides whether the JVM is server-class."* The server-class test reads the processor count and the physical memory the JVM detects; in the lab `-XX:MaxRAM=1g` on a 16 GB machine still selected G1 [Src: HotSpot jdk-25-ga, os.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/os.cpp) [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java). The confusion comes from `MaxRAM`'s role in heap sizing, which is [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)'s.

Questions that drill this section: [Q09.10](#q09-10), [Q09.11](#q09-11), [Q09.12](#q09-12).

## 5. G1 in depth: regions, remembered sets, mixed collections and humongous objects
### The problem it solves

A catalog service keeps 20 GB of product data in memory and runs on Parallel, the throughput collector of [§4](#4-hotspot-collectors-and-how-the-jvm-picks-one). Young collections are short, because they copy only the few live young objects ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). But when the old generation fills, Parallel can only collect it in one piece: it stops every application thread, marks the whole old generation and compacts it, and the cost of that stop grows with the live data, all 20 GB of it ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)). The GC Tuning Guide states the limit plainly: "Parallel GC can compact and reclaim space in the old generation only as a whole" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Every few hours the service stops for the length of that whole-heap collection, and every request in flight waits. Adding CPUs shortens the stop but does not remove it.

G1's answer is to stop collecting the heap as one unit. It cuts the heap into equal regions, finds out concurrently which old regions are mostly garbage, and then, in a series of short pauses, collects only as many regions as fit into a pause-time goal, the emptiest first. This section explains how: regions, the pause-time goal and the collection set, remembered sets, the concurrent marking cycle and mixed collections, humongous objects, and what happens when the plan fails (evacuation failure and the full GC behind it), plus the smaller features interviewers attach to G1: region pinning, string deduplication and returning memory to the operating system.

### Mental model

Think of a warehouse divided into numbered bays of equal size. Each bay has a label: incoming goods (eden), sorting (survivor), long-term storage (old), oversized pallets (humongous), or empty. New goods always go into incoming bays. A cleaning crew has a fixed time slot per visit. On every visit it empties all the incoming and sorting bays, moving what is still needed into other bays; that is a young collection. While the warehouse works, an inspector walks the long-term bays and writes down how much rubbish each one holds (concurrent marking). On the next visits the crew also takes a few of the dirtiest long-term bays, as many as the time slot allows, moving the few useful items out and freeing the bay whole: garbage first. To move an item without searching the whole warehouse for slips that mention it, every bay keeps a ledger of which other bays hold slips pointing into it (the remembered set). An oversized pallet takes several adjacent bays, and nobody moves it; when it is no longer needed, its bays are freed at once. If the crew runs out of empty bays in the middle of a move, the warehouse closes and everything is restacked in place: the full GC.

```mermaid
flowchart LR
    subgraph heap["G1 heap: equal regions, roles assigned on demand"]
        direction LR
        E1[E] --- E2[E] --- S1[S] --- O1["O 90% garbage"] --- O2["O 20% garbage"]
        O3["O 70% garbage"] --- H1[H] --- H2["H (continued)"] --- F1[free] --- F2[free]
    end
    subgraph cset["Collection set of one mixed pause"]
        direction LR
        C1["all eden and survivor regions"] --- C2["old regions with the most garbage (90%, 70%)"]
    end
    E1 -.-> C1
    O1 -.-> C2
    O3 -.-> C2
    C1 ==> D["live objects copied into free regions"]
    C2 ==> D
```

What to notice: young regions are always in the collection set; old regions are chosen, and the 20%-garbage region is left for later because copying its live data would cost the most pause time for the least space; the humongous regions are not copied at all.

```mermaid
stateDiagram-v2
    [*] --> YoungOnly
    YoungOnly --> YoungOnly: Pause Young (Normal)
    YoungOnly --> ConcurrentStart: old occupancy reaches IHOP
    ConcurrentStart --> Marking: Pause Young (Concurrent Start)
    ConcurrentStart --> YoungOnly: Concurrent Undo Cycle (marking not needed)
    Marking --> Marking: Pause Young (Normal) while marking runs
    Marking --> Remark: Pause Remark
    Remark --> Cleanup: Pause Cleanup
    Cleanup --> YoungOnly: no old regions worth collecting
    Cleanup --> SpaceReclamation: Pause Young (Prepare Mixed)
    SpaceReclamation --> SpaceReclamation: Pause Young (Mixed)
    SpaceReclamation --> YoungOnly: candidates used up
    YoungOnly --> FullGC: evacuation fails, nothing freed
    SpaceReclamation --> FullGC: evacuation fails, nothing freed
    FullGC --> YoungOnly: Pause Full (G1 Compaction Pause)
```

What to notice: every arrow but the concurrent marking is a stop-the-world pause with a name you will find in the log, and the full GC is a fallback outside the normal cycle, not a stage of it.

### How it actually works

**Regions.** G1 "partitions the heap into a set of equally sized heap regions, each a contiguous range of virtual memory"; "a region is the unit of memory allocation and memory reclamation". A free region is assigned a role when it is handed out: eden, survivor, old, or humongous (an old region holding a large object), and the young regions "are typically laid out in a noncontiguous pattern in memory" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). So, unlike Serial and Parallel ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)), G1's generations are sets of regions, not fixed address ranges, and their sizes can change after every pause.

**Region size.** Without `-XX:G1HeapRegionSize`, HotSpot divides the maximum heap size by 2048 (the target region count), clamps the result between 1 MB and 32 MB, and rounds it up to a power of two; a size given on the command line is also rounded up to a power of two and must lie between 1 MB and 512 MB [Src: HotSpot jdk-25-ga, g1HeapRegion.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1HeapRegion.cpp) [Src: HotSpot jdk-25-ga, g1HeapRegionBounds.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1HeapRegionBounds.hpp) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). The size is set once, at start-up, and printed at the start of the log [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html). In the lab, `-XX:+PrintFlagsFinal` reports these sizes, with the origin `{ergonomic}`; `-XX:G1HeapRegionSize=3m` becomes 4 MB, `512k` becomes 1 MB, and `1g` stops the JVM ("outside the allowed range") [Lab: G1RegionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1RegionsTest.java):

| `-Xmx` | 128m | 2g | 4g | 8g | 16g | 64g | 128g |
|---|---|---|---|---|---|---|---|
| Region size | 1 MB | 1 MB | 2 MB | 4 MB | 8 MB | 32 MB | 32 MB |

[Lab: G1RegionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1RegionsTest.java)

**The pause-time goal and the young generation.** `-XX:MaxGCPauseMillis` (default 200) is "the goal for the maximum pause time", and G1 "tries to meet set pause-time targets with high probability over a longer time, but not always with absolute certainty for a given pause" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). The main lever it pulls is the size of the young generation: after each young collection it predicts, from how long earlier collections of a similar size took and how many objects they copied, how many eden regions it can collect within the goal, within the bounds `-XX:G1NewSizePercent` (5) and `-XX:G1MaxNewSizePercent` (60) of the heap [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Both bounds are experimental options [Experimental in Java 25: -XX:+UnlockExperimentalVMOptions]: without the unlock flag first, the JVM refuses them [Src: HotSpot jdk-25-ga, g1_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1_globals.hpp) [Lab: G1OptionNamesTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1OptionNamesTest.java). A second option, `-XX:GCPauseIntervalMillis`, turns the goal into a minimum mutator utilization: at most `MaxGCPauseMillis` of pauses in any interval of that length; its default is "just slightly higher" than the pause goal, which allows back-to-back collections [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html). The G1 chapter of the same guide spells these two options `-XX:MaxGCPauseTimeMillis` and `-XX:GCPauseTimeInterval` in places; JDK 25 rejects both names as unrecognized options [Lab: G1OptionNamesTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1OptionNamesTest.java). In the lab, setting it alone stops the JVM with "GCPauseIntervalMillis cannot be set without setting MaxGCPauseMillis" [Lab: G1OptionNamesTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1OptionNamesTest.java). Fixing the young size with `-Xmn` or `-XX:NewRatio` "overrides and practically disables pause-time control" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html). The goal has a cost: in the lab, the same workload in a 256 MB heap ran 5 young pauses with the default goal and 52 to 57 with `-XX:MaxGCPauseMillis=1` (three runs, 2026-12-08), because G1 shrank eden to the 5% floor to keep each pause short; the test asserts at least three times as many [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java).

**The collection set and one pause.** The collection set is "the set of source regions to reclaim space during garbage collection": always every young region, possibly humongous regions (below), and old "collection set candidate regions" chosen for "high collection efficiency", meaning little live data and few references from other regions [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Live objects are copied out of it: young objects into survivor or old regions by age, old objects into other old regions, so every collection also compacts the regions it empties ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)). A pause runs four phases: Pre Evacuate Collection Set (detach TLABs, choose the collection set), Merge Heap Roots (build one remembered set for the whole collection set), Evacuate Collection Set (copy everything reachable from the roots: external roots, code roots, and heap roots taken from the remembered set) and Post Evacuate Collection Set (reference processing and clean-up); `-Xlog:gc+phases=info` prints them [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). The roots of the first phase are [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)'s; the lab there shows them under `Ext Root Scanning` [Lab: GcRootsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/GcRootsTest.java).

**Remembered sets.** To move an object, G1 must update every reference to it, and the ones inside the collection set are found by the copy itself. The others are what the remembered set is for: "the set of locations outside the collection set that contain references into the collection set". Its entries are 512-byte cards, not exact fields, "often references close together reference objects close together", and one remembered set covers a group of regions that are worth collecting together [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). The entries come from the post-write barrier of [§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers): a reference store between regions dirties a card and queues it, and concurrent refinement threads turn queued cards into remembered-set entries while the application runs; what is still queued when a pause starts is processed in the pause, and `-XX:G1RSetUpdatingPauseTimePercent` (10) sets how much of the pause goal that may take [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html). G1 does not keep complete remembered sets for every region all the time: it "always maintains remembered sets for young generation regions", and rebuilds those of the old candidate regions "between the Remark and Cleanup pause" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). That is the memory and CPU G1 spends that Parallel does not, the "remembered sets per region" cell of [§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)'s table.

**The cycle: young-only, concurrent marking, space reclamation.** G1 alternates between two phases [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html):

1. **Young-only phase.** Normal young collections promote survivors into old regions. When old-generation occupancy reaches the **Initiating Heap Occupancy Percent (IHOP)**, G1 schedules a **Concurrent Start** young collection instead of a normal one: an ordinary young pause that also starts concurrent marking. If that pause finds that marking is not needed after all, a short **Concurrent Mark Undo** phase follows and nothing else happens.
2. **Concurrent marking** traces the whole heap while the application runs, using the SATB barrier of [§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers); normal young pauses may happen meanwhile. It ends with two pauses. **Remark** "finalizes the marking itself, performs reference processing and class unloading, reclaims completely empty regions"; **Cleanup** "determines whether a Space-Reclamation phase will actually follow".
3. **Space-reclamation phase.** One **Prepare Mixed** young collection, then **mixed collections**: young collections that also evacuate a set of old candidate regions. The phase ends when "evacuating more old generation regions wouldn't yield enough free space worth the effort", and the young-only phase starts again.

In the lab, a cache refreshed half at a time in a 128 MB heap logs these pauses in that order: `Pause Young (Normal)`, `Pause Young (Concurrent Start)`, `Pause Remark`, `Pause Cleanup`, `Pause Young (Prepare Mixed)`, `Pause Young (Mixed)` [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java). Reading these labels in a real log is [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)'s and [Q09.15](#q09-15)'s.

**When marking starts: adaptive IHOP.** IHOP is "a percentage of the old generation size". By default G1 computes it itself ("Adaptive IHOP", `-XX:+G1UseAdaptiveIHOP`), from how long marking has taken and how much the application promoted during it, so that the first mixed collection starts when old occupancy reaches the current maximum old-generation size minus a reserve; `-XX:InitiatingHeapOccupancyPercent` (45) is only the starting value until G1 has enough observations, and becomes a fixed threshold with `-XX:-G1UseAdaptiveIHOP` [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). The reserve is `-XX:G1ReservePercent`, 10 by default, "the minimum reserve we should have in the heap to minimize the probability of promotion failure" [Src: HotSpot jdk-25-ga, g1_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1_globals.hpp). The G1 chapter of the Tuning Guide calls it `-XX:G1HeapReservePercent`; that name is unrecognized by JDK 25 and stops the JVM, while the tuning chapter uses the right one [Lab: G1OptionNamesTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1OptionNamesTest.java) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).

**Mixed collections: how many old regions per pause.** After marking, the candidate old regions are ranked by efficiency, and regions more than 85% live (`-XX:G1MixedGCLiveThresholdPercent`, experimental) are left out. Each mixed collection then takes, on top of the young regions: a minimum number of old regions, the candidate count divided by `-XX:G1MixedGCCountTarget` (8), so that the phase finishes in about eight collections; more candidates while the prediction says they fit, "until 80% of the remaining time is predicted to be used"; and an **optional** part evacuated only if time is left in the pause. G1 stops adding regions to the candidates once the space they would still free falls below `-XX:G1HeapWastePercent` (5) of the heap, and the phase ends when the candidates are used up [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Src: HotSpot jdk-25-ga, g1_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1_globals.hpp). The optional part is JEP 344's fix for mixed pauses that overshot the goal: when the predictions are wrong, "split the collection set into two parts, a mandatory and an optional part", and collect the optional part "at most down to one region at a time", stopping when time runs out [Doc: JEP 344](https://openjdk.org/jeps/344). That is the "garbage first" of the name: the guide says G1 "reclaims space in the most efficient areas first (that is the areas that are mostly filled with garbage, therefore the name)" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html).

**Humongous objects.** An object that does not fit comfortably in a region is **humongous**: it "gets allocated as a sequence of contiguous regions in the old generation", starting at the first region's start, and "any leftover space in the last region of the sequence will be lost for allocation until the entire object is reclaimed" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). The guide puts the threshold at "larger or equal the size of half a region"; HotSpot's test is strictly larger than half a region, because TLABs are capped at that size and an object of exactly half a region must still be allocatable normally [Src: HotSpot jdk-25-ga, g1CollectedHeap.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1CollectedHeap.hpp). In the lab, with 1 MB regions, a `byte[524272]` (exactly 512 KB with its 16-byte header, [08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers)) is not humongous and a `byte[524273]` is; a 600 KB array is humongous with 1 MB regions and not with 2 MB regions; a 400 KB array never is [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java). The evidence is the `gc+heap=info` line `Humongous regions: X->Y` that G1 prints for every pause [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).

Three consequences follow. First, waste: a 600 KB object occupies a whole 1 MB region, so 424 KB of it is unusable while the object lives [Lab: G1RegionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1RegionsTest.java). Second, early collections: G1 "checks the Initiating Heap Occupancy threshold at every humongous object allocation and may force a Concurrent Start young collection immediately" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html); in the lab, the 600 KB run logs pauses whose cause is `(G1 Humongous Allocation)` [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java). Third, reclamation depends on the object's type. Humongous objects are never copied by young or mixed collections, only reclaimed when dead, and generally only at Remark or in a full GC; the exception is **eager reclaim** at any young pause [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). In HotSpot 25 the eager-reclaim candidates are only arrays of primitives (`is_typeArray()`), with a complete remembered set of few entries (`G1EagerReclaimRemSetThreshold`, experimental and ergonomic) and no pinned objects, because "a humongous object containing references induces remembered set entries on other regions" that would have to be cleaned up [Src: HotSpot jdk-25-ga, g1YoungCollector.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1YoungCollector.cpp). In the lab, dead 600 KB `byte[]`s are freed at young pauses (one run logged `Humongous regions: 27->1`, 2026-12-08), while dead 560 KB `Object[]`s keep their regions through every young pause until marking or a full GC frees them [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java). The guide's switch for eager reclaim, `-XX:-G1EagerReclaimHumongousObjects`, no longer exists: JDK 25 rejects it as an unrecognized option [Lab: G1OptionNamesTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1OptionNamesTest.java). Humongous objects move only "in a last-resort collection effort after a first Full GC failed to free enough contiguous memory" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html).

**Evacuation failure and the full GC.** Copying needs free regions to copy into. When G1 cannot move some objects, the pause reports `Evacuation Failure: <reason>`, where the reason is `Allocation` ("could not find enough space in the destination area") or `Pinned` (below); the objects stay where they are, their regions become old and unavailable for allocation, and G1 schedules them as candidates for the next collections [Src: HotSpot jdk-25-ga, g1HeapRegion.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1HeapRegion.cpp). "In the worst case, if garbage collection does not manage to free any space at all during a garbage collection, G1 will schedule a Full GC", an "in-place compaction of the entire heap" that "might be very slow" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Src: HotSpot jdk-25-ga, g1YoungCollector.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1YoungCollector.cpp). Since Java 10 that full GC uses the same number of threads as young collections; before, it was "a single threaded mark-sweep-compact algorithm" [Doc: JEP 307](https://openjdk.org/jeps/307). It is the mark-compact of [§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers), whose phases the lab there logs [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java). In this section's lab, the same cache workload with twice the live data (80 MB in a 128 MB heap) logs `(Evacuation Failure: Allocation)` and then `Pause Full (G1 Compaction Pause)` [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java). The tuning guide reads that sequence the same way: full GCs "caused by too high heap occupancy in the old generation" show `Pause Full (G1 Compaction Pause)` and "are typically preceded by garbage collections that encounter an evacuation failure with Allocation reason", and the usual cause is that "concurrent marking has not been able to complete in time" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).

**Region pinning for JNI critical regions.** JNI's `GetPrimitiveArrayCritical` hands native code a direct pointer to a Java array until the matching release call ([08 §8](08-jvm-memory-and-class-loading.md#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)), so the collector must not move that array meanwhile. Before Java 22, G1 disabled garbage collection during every critical region, so a thread that needed a collection waited for every other thread to leave its critical region; JEP 423 instead counts critical objects per region and treats a region with a non-zero count as pinned: a full GC does not evacuate it, and a young collection treats it as an evacuation failure and promotes the region to old [Doc: JEP 423](https://openjdk.org/jeps/423). That is the `Pinned` reason in the log line above [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html).

**String deduplication.** `-XX:+UseStringDeduplication` (off by default) makes equal `String` objects share one backing array: JEP 192 arranged it in G1 in Java 8u20 as `aString.value = anotherString.value`, done by a background thread for strings that reach an age threshold, and the `String` objects themselves stay distinct; only their arrays are shared [Doc: JEP 192](https://openjdk.org/jeps/192) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). The `java` man page for 25 still says "you must enable the garbage-first (G1) garbage collector" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java), but in the lab every JDK 25 collector (Serial, Parallel, G1, ZGC, Shenandoah) made two separately built equal strings share their array, and none did without the flag [Lab: StringDeduplicationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/StringDeduplicationTest.java). It is a footprint fix for heaps full of repeated text ([06 §6](06-java-exceptions-strings-io.md#6-strings-the-pool-compact-strings-concatenation-and-the-string-api)), not a substitute for not keeping the duplicates.

**Giving memory back.** G1 resizes the heap within `-Xms`/`-Xmx` "during the Remark and Full GC pauses only", guided by `-XX:MinHeapFreeRatio` and `-XX:MaxHeapFreeRatio`, and releases memory concurrently after the pause [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). An idle service runs neither, so it can keep its committed heap indefinitely; JEP 346 (Java 12) added periodic collections for idle phases: when more than `-XX:G1PeriodicGCInterval` milliseconds have passed since the last pause (0, the default, disables it), and optionally when the load average is below `-XX:G1PeriodicGCSystemLoadThreshold`, G1 starts a concurrent cycle, or a full GC with `-XX:-G1PeriodicGCInvokesConcurrent` [Doc: JEP 346](https://openjdk.org/jeps/346) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). The interval is a manageable flag, so it can be changed in a running JVM [Src: HotSpot jdk-25-ga, g1_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1_globals.hpp). With `-Xms` equal to `-Xmx` none of this applies: the heap never shrinks.

### Code

The approach: the region rules are arithmetic, so they can be written down as a small model and checked against what real JVMs report; a service can then size its buffers from the region size the running JVM actually uses (the idea behind [Exercise 09.3](#ex09-3)).

1. Compute the ergonomic region size from the maximum heap: divide by 2048, clamp to 1–32 MB, round up to a power of two.
2. Decide whether an object is humongous: strictly more than half a region.
3. Count the whole regions a humongous object takes, and the tail it wastes.
4. Read the running JVM's region size from `HotSpotDiagnosticMXBean`, which reports 0 when G1 does not run.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/s05/G1Regions.java
public final class G1Regions {

    private static final long MB = 1024 * 1024;
    private static final long MIN_REGION = MB;
    private static final long MAX_ERGONOMIC_REGION = 32 * MB;
    private static final long MAX_REGION = 512 * MB;
    private static final long TARGET_REGION_COUNT = 2048;

    // No -XX:G1HeapRegionSize: aim at about 2048 regions, between 1 MB and 32 MB, rounded up to a power of two.
    public static long ergonomicRegionSize(long maxHeapBytes) {
        return roundUpToPowerOfTwo(Math.clamp(maxHeapBytes / TARGET_REGION_COUNT, MIN_REGION, MAX_ERGONOMIC_REGION));
    }

    // Strictly more than half a region: TLABs are capped at half a region, so an object of exactly that size is not.
    public static boolean isHumongous(long objectBytes, long regionBytes) {
        return objectBytes > regionBytes / 2;
    }

    // A humongous object takes whole contiguous regions.
    public static long regionsFor(long objectBytes, long regionBytes) {
        return Math.ceilDiv(objectBytes, regionBytes);
    }

    // The tail of the last region, unusable by anything else until the object dies.
    public static long wastedBytes(long objectBytes, long regionBytes) {
        return regionsFor(objectBytes, regionBytes) * regionBytes - objectBytes;
    }

    // The region size of this JVM; 0 when it does not run G1.
    public static long currentRegionSize() {
        var diagnostics = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        return Long.parseLong(diagnostics.getVMOption("G1HeapRegionSize").getValue());
    }
}
```

The model is checked against child JVMs started with `-XX:+PrintFlagsFinal` at seven heap sizes, and `currentRegionSize()` reads 4194304 under `-XX:G1HeapRegionSize=4m` and 0 under Serial [Lab: G1RegionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1RegionsTest.java).

The test that shows eager reclaim working for one kind of array and not the other runs `HumongousProbe` (which allocates arrays and drops each one at once) in a 64 MB heap with 1 MB regions and parses every `Humongous regions: X->Y` line, tagged with whether its pause was a young one:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java
    @Test
    @DisplayName("M09 §5 · dead humongous primitive arrays are reclaimed at young pauses; object arrays are not")
    void eagerReclaim_onlyForPrimitiveArrays() throws Exception {
        // 140,000 compressed references: about 560 KB, humongous at 1 MB regions, like the 600 KB byte[].
        var primitive = run("1m", "bytes", 600 * 1024, 500);
        var references = run("1m", "objects", 140_000, 500);

        assertThat(primitive.stream().filter(Transition::youngPause))
                .anySatisfy(t -> assertThat(t.after()).isLessThan(t.before()));
        assertThat(sawHumongous(references)).isTrue();
        assertThat(references.stream().filter(Transition::youngPause))
                .isNotEmpty()
                .allSatisfy(t -> assertThat(t.after()).isEqualTo(t.before()));
    }
```

The log lines to look for, from the lab runs (2026-12-08, JDK 25.0.5.1; uptime and sizes vary by run) [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java) [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java):

```text
[gc,heap] GC(0) Humongous regions: 27->1
[gc     ] GC(0) Pause Young (Concurrent Start) (G1 Humongous Allocation) 50M->4M(64M) 8.142ms
[gc     ] GC(1) Concurrent Undo Cycle
[gc     ] GC(2) Pause Young (Normal) (G1 Humongous Allocation) (Evacuation Failure: Allocation) 63M->63M(64M) 4.080ms
[gc     ] GC(3) Pause Full (G1 Compaction Pause) 63M->3M(64M) 12.413ms
```

The first two lines are one 600 KB `byte[]` run: a humongous allocation crossed IHOP, the pause found marking unnecessary (Undo), and eager reclaim freed 26 regions. The last two are the `Object[]` run: nothing could be reclaimed at the young pause, there was no free region to copy into, and a full GC followed.

To see the same in any G1 service:

```bash
java -Xlog:gc,gc+heap=info -jar app.jar          # pause kinds and causes, plus "Humongous regions: X->Y" per pause
java -Xlog:gc+humongous=debug -jar app.jar       # one line per humongous region: size, remembered set, eager-reclaim candidate
java -Xlog:gc+ergo+cset=debug -jar app.jar       # how many young and old regions each collection set took, and the predicted times
```

[Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html) [Src: HotSpot jdk-25-ga, g1YoungCollector.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1YoungCollector.cpp)

### Failure modes and operations

- **Humongous churn.** A service that builds large arrays per request (report buffers, big `StringBuilder`s, JSON documents serialized into one `byte[]`) allocates them directly in old regions, wastes the tail of each last region, and triggers early concurrent starts with the cause `G1 Humongous Allocation`; if the arrays hold references, they wait for marking or a full GC to be freed [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java). Under load the effect multiplies with the request rate. Evidence: `Humongous regions: X->Y` "high compared to the number of old regions"; fixes, in the tuning guide's order: fewer humongous objects (chunk or stream the data), a larger `-XX:G1HeapRegionSize`, a larger heap [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html). The incident is [Q09.14](#q09-14) and the hands-on fix is [Exercise 09.3](#ex09-3).
- **Humongous fragmentation.** A humongous object needs contiguous free regions, so a full GC can happen "before all Java heap memory has been exhausted", and in extreme cases the JVM exits with an out-of-memory error even though the free total looks sufficient [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
- **Evacuation failure, then a full GC.** Marking that starts too late, a live set close to the heap size, or a burst of promotion leaves no free regions to copy into; young pauses log `Evacuation Failure: Allocation`, and if they free nothing, `Pause Full (G1 Compaction Pause)` compacts the whole heap in one stop [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java). The tuning guide's options: a larger heap, more concurrent marking threads (`-XX:ConcGCThreads`, by default a quarter of `ParallelGCThreads`), an earlier marking start through a larger `-XX:G1ReservePercent`, or a fixed IHOP with `-XX:-G1UseAdaptiveIHOP -XX:InitiatingHeapOccupancyPercent=<n>`; and, often better, less old-generation allocation [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). The callout below walks through it.
- **Mixed collections that take too long or cannot keep up.** A mixed pause over the goal shows in `gc+ergo+cset=debug` as a large "predicted initial time" for old regions; the levers are a larger `G1MixedGCCountTarget` (spread the old regions over more pauses), a lower `G1MixedGCLiveThresholdPercent` (skip expensive regions) and a higher `G1HeapWastePercent` (stop earlier). The last two leave more garbage behind, so the old generation may not shrink enough for sustained operation [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
- **A pause goal set too low.** G1 meets a tiny goal by shrinking eden to its minimum, so collections come much more often and more objects are copied before they die; total GC time rises and throughput falls. In the lab, a 1 ms goal produced roughly ten times as many young pauses as the default for the same work [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java). If collections run back to back, the tuning guide's answer is a larger `-XX:GCPauseIntervalMillis` [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
- **A fixed young size.** `-Xmn`, `-XX:NewRatio` or a single `NewSize`, often carried over from a Parallel or CMS start script, "practically disables pause-time control"; the tuning guide's migration advice is to remove all GC options and set only the pause goal and the heap size [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
- **Concurrent work needs CPU.** Concurrent marking and remembered-set refinement run on their own threads while the application runs, so a container with little CPU makes marking slower and evacuation failures likelier [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html); thread counts in containers are [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)'s and [49](49-containers-kubernetes-and-aws.md)'s.
- **Observability and deployment.** `-Xlog:gc*` for pause kinds and causes, `gc+heap=info` for region counts, `gc+phases=debug` for the phases of a pause, `gc+ergo+cset=debug` for collection-set choices [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html); `jcmd <pid> GC.heap_info` prints the heap of a running JVM [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) ([10 § 5](10-jvm-performance-and-troubleshooting.md#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo) covers the tools). At deployment, `-Xms` equal to `-Xmx` and `-XX:+AlwaysPreTouch` move heap growth and page faults to start-up, which the tuning guide recommends when pauses show high system time [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html). A region size change is a restart.

> [!IMPORTANT]
> **Production scenario: the traffic peak that ended in a full GC.** *As the interviewer frames it:* "An order service runs G1 with `-Xmx8g` and the default settings. Every weekday at 09:00 traffic triples for twenty minutes. Most days p99 rises from 60 ms to 150 ms, which is acceptable, but on some days a single 4-second stop hits, the load balancer marks the pods unhealthy, and the retries make the peak worse. Nothing in the code changed."
> **Reasoning.** A multi-second stop under G1 is almost always the full GC, and the log tells the story: young pauses with `(Evacuation Failure: Allocation)`, then `Pause Full (G1 Compaction Pause)`. Java 17 logged the same event as `To-space exhausted` [Src: HotSpot jdk-17-ga, g1CollectedHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-17-ga/src/hotspot/share/gc/g1/g1CollectedHeap.cpp) [Src: HotSpot jdk-25-ga, g1YoungCollector.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1YoungCollector.cpp). G1 ran out of free regions to copy into, could free none, and fell back to compacting all 8 GB in place [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). The usual cause is that concurrent marking did not finish in time: adaptive IHOP learned its threshold from the quiet hours, the peak promoted far faster (session state and in-flight orders survive several young collections), and the old generation filled before a space-reclamation phase could start; the guide warns that "if the application behavior changes, these predictions might be wrong" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html). Confirm it in the log: is there a `Pause Young (Concurrent Start)` shortly before the failures, and did its `Pause Remark` arrive after them? Are there humongous regions in `gc+heap=info`, which would point at [Q09.14](#q09-14)'s cause instead? Fix in order of preference: reduce what the peak promotes (shorter-lived session data, smaller in-flight batches); give marking room with a larger heap or a larger `-XX:G1ReservePercent`, or a fixed, lower IHOP (`-XX:-G1UseAdaptiveIHOP -XX:InitiatingHeapOccupancyPercent=35`) so marking starts before the peak's promotion; give marking threads CPU (`-XX:ConcGCThreads`, and a CPU limit that leaves room) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html). Prevention: alert on any `Pause Full` and any `Evacuation Failure` line, not only on pause percentiles, and replay the peak in a load test with GC logging on. The full GC is parallel since Java 10, so adding cores shortens it, but it remains a whole-heap stop [Doc: JEP 307](https://openjdk.org/jeps/307).

> [!NOTE]
> **Version notes.** Java 8: G1 is available but not the default; Java 8u20 adds string deduplication for G1 [Doc: JEP 192](https://openjdk.org/jeps/192). Java 9: G1 is the default on server-class machines [Doc: JEP 248](https://openjdk.org/jeps/248). Java 10: G1's full GC becomes parallel instead of single-threaded [Doc: JEP 307](https://openjdk.org/jeps/307). Java 12: mixed collections become abortable through an optional part of the collection set [Doc: JEP 344](https://openjdk.org/jeps/344), and G1 returns memory when idle with `G1PeriodicGCInterval` [Doc: JEP 346](https://openjdk.org/jeps/346). Java 17: an evacuation failure is logged as `To-space exhausted` [Src: HotSpot jdk-17-ga, g1CollectedHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-17-ga/src/hotspot/share/gc/g1/g1CollectedHeap.cpp); Java 21: as a `(Evacuation Failure)` suffix on the pause line [Src: HotSpot jdk-21-ga, g1YoungCollector.cpp](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/share/gc/g1/g1YoungCollector.cpp). Java 22: region pinning replaces disabling GC during JNI critical regions [Final since Java 22, JEP 423] [Doc: JEP 423](https://openjdk.org/jeps/423). Java 25 (default): the suffix names its reason, `Allocation` or `Pinned` [Src: HotSpot jdk-25-ga, g1YoungCollector.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1YoungCollector.cpp); `-XX:+UseStringDeduplication` works with every collector [Lab: StringDeduplicationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/StringDeduplicationTest.java); `-XX:-G1EagerReclaimHumongousObjects` is unrecognized [Lab: G1OptionNamesTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1OptionNamesTest.java). Not in an LTS release: Java 26 reduces G1's synchronization to raise its throughput [Doc: JEP 522](https://openjdk.org/jeps/522), and Java 27 makes G1 the default in all environments [Doc: JEP 523](https://openjdk.org/jeps/523).

### Best practices and anti-patterns

- Do set only the heap size and, if needed, `-XX:MaxGCPauseMillis` when starting with G1, because G1 sizes the young generation and the collection sets itself and most other options either do nothing or fight its pause control [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
- Do set a realistic pause goal, not the smallest number that sounds good, because G1 meets a tiny goal by collecting tiny young generations far more often, which costs throughput [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java).
- Do not fix the young generation with `-Xmn` or `-XX:NewRatio` under G1, because that "practically disables pause-time control" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
- Do keep large buffers below half a region (chunk them, or stream to an `OutputStream`), because humongous arrays skip the young generation, waste the tail of their last region and can trigger early marking cycles [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java).
- Do derive any buffer limit from the region size the JVM reports (`HotSpotDiagnosticMXBean`), not from a hard-coded number, because the region size changes with `-Xmx` [Lab: G1RegionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1RegionsTest.java).
- Do alert on `Pause Full` and `Evacuation Failure` lines, because a full GC is the long tail that p99 dashboards average away [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
- Do test G1 options from tuning articles with `-XX:+PrintFlagsFinal` before deploying, because some names in circulation, including four in the Java 25 Tuning Guide's G1 chapter, are not JDK 25 options and stop the JVM, and several G1 options are experimental and need `-XX:+UnlockExperimentalVMOptions` first [Lab: G1OptionNamesTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1OptionNamesTest.java).
- Do use `-XX:+UseStringDeduplication` only after a heap histogram shows duplicate strings, because it adds a background thread and a hashtable of the arrays it has seen [Doc: JEP 192](https://openjdk.org/jeps/192), and fixing the code that creates the duplicates saves more ([06 §6](06-java-exceptions-strings-io.md#6-strings-the-pool-compact-strings-concatenation-and-the-string-api)).

### Misconceptions and traps

- *"`MaxGCPauseMillis` is a limit."* It is a goal: G1 "tries to meet set pause-time targets with high probability over a longer time, but not always with absolute certainty for a given pause", and its fallback full GC is a whole-heap compaction that "might be very slow" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). The myth comes from the flag's name, which sounds like a cap.
- *"G1 never does a full GC."* G1 is designed to avoid one, and keeps it as the fallback when an evacuation frees nothing; in the lab, a live set too large for the heap produced `Pause Full (G1 Compaction Pause)` [Doc: JEP 307](https://openjdk.org/jeps/307) [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java). The myth comes from G1's design goal, which its own JEP states: G1 "is designed to avoid full collections" [Doc: JEP 307](https://openjdk.org/jeps/307).
- *"Humongous objects live in the young generation like other new objects."* They are allocated directly in old regions, are not copied by young collections, and only primitive arrays among them are reclaimed at young pauses [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java). The myth comes from the rule "new objects go to eden", which has this one exception.
- *"Humongous means half a region or more."* The Tuning Guide says so, but HotSpot's test is strictly more than half: in the lab an array of exactly half a region is an ordinary allocation [Src: HotSpot jdk-25-ga, g1CollectedHeap.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1CollectedHeap.hpp) [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java). It matters only at the boundary, but the boundary is where a "just under half" buffer size is chosen.
- *"Larger regions are always better."* They turn some humongous objects into normal ones and reduce cross-region references, but "larger regions may mean more live objects to evacuate per region", and the source keeps an upper bound because cleanup finds fewer completely empty regions [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html) [Src: HotSpot jdk-25-ga, g1HeapRegionBounds.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1HeapRegionBounds.hpp). The myth comes from the humongous fix, applied without looking at its cost.
- *"String deduplication is a G1 feature."* Once true: JEP 192 delivered it for G1 only, in Java 8u20 [Doc: JEP 192](https://openjdk.org/jeps/192). Now: in Java 25 every collector deduplicates with the flag [Lab: StringDeduplicationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/StringDeduplicationTest.java). The `java` man page for 25 still says G1 is required, which keeps the myth alive [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java).
- *"The Tuning Guide's option names can be pasted as they are."* JDK 25 rejects `-XX:G1HeapReservePercent`, `-XX:MaxGCPauseTimeMillis`, `-XX:GCPauseTimeInterval` and `-XX:-G1EagerReclaimHumongousObjects`, all printed in the Java 25 G1 chapter; the real names are `G1ReservePercent`, `MaxGCPauseMillis` and `GCPauseIntervalMillis`, and eager reclaim has no switch [Lab: G1OptionNamesTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1OptionNamesTest.java) [Src: HotSpot jdk-25-ga, g1_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1_globals.hpp). The trap exists because documentation lags behind flag renames and removals, and an unrecognized option stops the JVM ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)).

Questions that drill this section: [Q09.06](#q09-06), [Q09.09](#q09-09), [Q09.12](#q09-12), [Q09.13](#q09-13), [Q09.14](#q09-14), [Q09.15](#q09-15); hands-on: [Exercise 09.3](#ex09-3).

## 6. ZGC and Shenandoah: concurrent compaction, load barriers and generational modes
### The problem it solves

An ad-bidding service has 10 ms to answer each request, and its heap holds 40 GB of campaign data. On G1 ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)) its young pauses are short, but each mixed pause copies old regions while every request thread waits, and the cost of a pause follows the live data it copies and the references it must fix. The team lowers `MaxGCPauseMillis`, and G1 answers with more, smaller collections and less throughput, while the long tail stays. The fallback full GC, rare as it is, compacts all 40 GB in one stop.

The root of the problem is that G1 moves objects only while the application is stopped. Compaction is what keeps a heap from fragmenting, so it cannot be skipped; to keep pauses in the low milliseconds or below whatever the heap size, objects must move *while the application uses them*. ZGC and Shenandoah do exactly that. Both mark and compact concurrently, and both pause only for short, bounded steps whose length does not depend on the heap size or the live set [Doc: JEP 333](https://openjdk.org/jeps/333) [Doc: JEP 189](https://openjdk.org/jeps/189). This section explains how: what each collector's cycle looks like, why both became generational, what they need from the deployment (headroom, CPU), what happens when they cannot keep up (allocation stalls, degenerated cycles), and what the short pauses cost. The barrier mechanics themselves (colored pointers, self-healing, Shenandoah's load-reference barrier) are introduced in [§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers); the overview, history and selection of collectors are [§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)'s.

### Mental model

Think of a library that reorganizes its shelves while it stays open. Movers carry books to new shelves at any time. Every catalogue card carries a stamp that says which reorganization it was last checked in. A reader who picks up a card with an old stamp goes to the desk, looks up where the book went in the forwarding list, writes the new shelf on the card, stamps it, and puts it back: the next reader of that card goes straight to the shelf. That is the load barrier and its self-healing; readers do a little of the movers' work, which is why nobody has to wait for the movers. The library closes its doors only for a moment, three times per reorganization: to note what readers are holding when the inventory starts, to confirm the inventory is complete, and to note again what readers hold before the moving starts. If readers bring in new books faster than the movers can free shelves, a reader arriving with a new book has to wait at the door until a shelf is free: the allocation stall.

```mermaid
sequenceDiagram
    participant T as Application thread
    participant F as Heap field
    participant B as Load barrier (inlined code)
    participant S as Slow path (in the JVM)
    T->>F: load reference
    F-->>B: colored pointer
    B->>B: color is the current good color?
    alt good color (almost always)
        B-->>T: address, no further work
    else stale color
        B->>S: call slow path
        S->>S: object relocated? find new address in forwarding table
        S->>F: compare-and-set healed pointer (good color)
        S-->>T: new address
    end
    Note over T,F: the next load of the same field takes the fast path
```

What to notice: the application thread itself does a small part of the collector's work, once per field per phase; that is why the pauses stay short and why the throughput drops.

### How it actually works

**ZGC's cycle and its three pauses.** ZGC is "a concurrent, single-generation, region-based, NUMA-aware, compacting collector" in its first JEP, whose "stop-the-world phases are limited to root scanning, so GC pause times do not increase with the size of the heap or the live set" [Doc: JEP 333](https://openjdk.org/jeps/333). Java 16 went further and moved thread-stack scanning out of the pauses: a pause now only invalidates every stack "by flipping a global variable", and each thread fixes its own frames lazily as it returns into them (a **stack watermark barrier**), while GC threads process the rest concurrently; the JEP's success metric was "less than one millisecond should be spent inside ZGC safepoints on typical machines" [Doc: JEP 376](https://openjdk.org/jeps/376). The Java 25 Tuning Guide states the result: ZGC "performs all expensive work concurrently, without stopping the execution of application threads for more than a millisecond" [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html). With `-Xlog:gc+phases=info`, one collection reads as six steps, three of them pauses:

1. `Pause Mark Start`: the start of marking, with the roots snapshot.
2. `Concurrent Mark`: tracing the object graph while the application runs.
3. `Pause Mark End`: the "time-bounded marking termination operation" that confirms marking is complete [Doc: JEP 376](https://openjdk.org/jeps/376).
4. `Concurrent Select Relocation Set`: choosing the regions (ZGC calls them pages) worth evacuating.
5. `Pause Relocate Start`: the start of relocation.
6. `Concurrent Relocate`: copying live objects out of the selected pages while the application runs; the load barriers fix references lazily.

In the lab, every `Pause` line ZGC logged in a 512 MB heap was one of those three (plus `Pause Mark Start (Major)` for the start of a whole-heap collection), and in one run (2026-12-08) every pause lasted between 0.003 ms and 0.53 ms [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java). Those are pauses for the collector only; a pause also includes the time to reach the safepoint, which depends on the application's code ([§9](#9-safepoints-and-time-to-safepoint)).

**Colored pointers in generational ZGC.** [§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers) introduced the idea: a reference stored in a heap field carries metadata bits that describe "whether the object is known to be alive, whether the address is correct, and so forth", and the load barrier reads them before the application uses the reference [Doc: JEP 439](https://openjdk.org/jeps/439). Java 21's generational ZGC changed the layout. References on the thread stacks and in CPU registers are **colorless**: plain addresses. Only references stored in heap fields are colored, with "the metadata in the low-order bits of the pointer and the object address in the high-order bits", so that "a single shift instruction (on x64) can both check whether the pointer requires processing and remove the metadata bits"; the barriers translate between the two forms on every load and store [Doc: JEP 439](https://openjdk.org/jeps/439). Two consequences matter in interviews:

- **No compressed oops.** "ZGC always uses 64-bit object pointers" [Doc: JEP 439](https://openjdk.org/jeps/439), and HotSpot switches compressed oops off when ZGC is selected ("CompressedOops not supported") [Src: HotSpot jdk-25-ga, zArguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/z/zArguments.cpp). In the lab, `-XX:+PrintFlagsFinal` with a 1 GB heap reports `UseCompressedOops` `false {ergonomic}` under ZGC and `true` under G1 and Shenandoah [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java). Every reference field takes 8 bytes instead of 4 ([08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers)), so the same object graph can need a noticeably larger heap after a switch from G1; measure the live set, do not copy the old `-Xmx`.
- **No multi-mapped memory.** The old, non-generational ZGC mapped the same heap memory at three virtual address ranges, "so the heap usage reported by tools such as ps is around triple the amount of memory actually used"; generational ZGC uses explicit code in its barriers instead [Doc: JEP 439](https://openjdk.org/jeps/439). A Java 17 dashboard that showed ZGC processes at three times their real memory was reading that artifact.

**Barriers in generational ZGC.** Non-generational ZGC used only load barriers, and they did two jobs: update stale pointers to relocated objects, and mark loaded objects alive. Generational ZGC adds **store barriers** and redistributes the work [Doc: JEP 439](https://openjdk.org/jeps/439):

| Barrier | Runs on | Responsibilities in generational ZGC |
|---|---|---|
| Load barrier | every load of a reference from a heap field | remove the metadata bits; update a stale pointer to a relocated object (and heal the field) |
| Store barrier | every store of a reference into a heap field | add the metadata bits; record the field in the remembered set (old-to-young pointers); report the overwritten value for marking (SATB, [§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)) |

Both have a **fast path** compiled into the application's code and a **slow path** in the JVM; after a slow path the pointer's color changes "so that subsequent accesses to the same pointer do not trigger the slow path again for a while", and the store barrier is "act-once": between two young marking phases, the slow path runs "just once per stored-to object field" [Doc: JEP 439](https://openjdk.org/jeps/439). Two further tricks keep the fast path cheap: a JIT-compiled **medium path** that appends to a per-thread store-barrier buffer instead of calling the slow path, and **barrier patching**, which encodes the current phase's colors as immediate values in the machine code and rewrites them when the phase changes [Doc: JEP 439](https://openjdk.org/jeps/439). The Code subsection below models the load barrier's fast path, slow path and healing.

**Generations in ZGC, and why it became generational.** Before Java 21, ZGC "stores all objects together, regardless of age, so it must collect all objects every time it runs", which works "as long as there are sufficient resources (i.e., memory and CPU) available to ensure that ZGC can reclaim memory faster than the concurrently-running application threads consume it" [Doc: JEP 439](https://openjdk.org/jeps/439). The weak generational hypothesis of [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections) says most of that work is wasted on objects that are still alive, so JEP 439 split the heap into a young and an old generation, "each generation is collected independently of the other", with the goals of "lower risks of allocation stalls, lower required heap memory overhead, and lower garbage collection CPU overhead", while keeping pauses under 1 ms and asking for no manual configuration of generation sizes, thread counts or tenuring [Doc: JEP 439](https://openjdk.org/jeps/439). The log calls a young-only collection a `Minor Collection` and a collection of both generations a `Major Collection`, each with its cause in parentheses [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java). The mechanism differs from G1's in five ways, all from JEP 439:

- **Precise, double-buffered remembered sets.** Instead of a card table with one byte per 512 bytes of heap ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)), each old region has two bitmaps with "each bit represents a single potential object field address": the application's store barriers fill one while the GC reads the other, and they swap at the start of each young collection.
- **Mark, then relocate.** Scavenging collectors, G1's young collections included, copy while they discover what is alive, so they must guess how much free space the survivors need, and a wrong guess ends in evacuation failure ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)). ZGC marks first and relocates afterwards, frees each page as soon as it is evacuated, and "even when there are no more free regions to relocate objects into", compacts objects into the pages it is relocating, so relocation needs no extra heap.
- **Dense regions aged in place.** Pages that are too full to be worth evacuating stay where they are, as survivor pages or promoted to old, so their objects "get a second chance to die".
- **Large objects can be young.** Because a page can be aged without copying, a large object is allocated in the young generation and promoted cheaply if it lives; there is no humongous detour into the old generation as in G1.
- **`System.gc()` promotes first.** A major collection does not apply reference processing or class unloading to objects still in the young generation, so an explicit `System.gc()` runs an extra young collection first, "to promote all surviving objects into the old generation", so code that drops its last reference, calls `System.gc()` and expects a `WeakReference` to be cleared ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)) is not surprised.

Since Java 23 the generational mode is the default, and since Java 24 it is the only mode: `-XX:±ZGenerational` is obsolete, printed as ignored, and generational ZGC runs [Doc: JEP 474](https://openjdk.org/jeps/474) [Doc: JEP 490](https://openjdk.org/jeps/490) (the flag's lab check is in [§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)).

**Headroom, triggers and the allocation stall.** A concurrent collector frees memory while the application keeps allocating, so the heap must hold the live set *plus* everything allocated during one cycle. The Tuning Guide's first rule for ZGC is therefore the maximum heap size: it must accommodate "the live-set of your application and there is enough headroom in the heap to allow allocations to be serviced while the GC is running", and "the main tuning knob is to increase the maximum heap size" [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html). ZGC decides when to start a collection by itself; the cause in each log line names the reason: `Warmup`, `Allocation Rate` (the predicted time to fill the heap approaches the time a collection takes), `Proactive` (a cheap collection when the application is quiet), `High Usage`, or `Allocation Stall` [Src: HotSpot jdk-25-ga, gcCause.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcCause.cpp) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). `-XX:ZAllocationSpikeTolerance` (default 2.0) tells the allocation-rate heuristic how sudden a spike to expect: 3.0 means "the current allocation rate can be expected to triple at any time" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java).

When the heap fills anyway, ZGC does not fall back to a stop-the-world compaction. The thread that cannot allocate waits until the running collection frees memory: an **allocation stall**, logged as `Allocation Stall (<thread name>) <time>` and recorded by the `ZAllocationStall` JFR event [Src: HotSpot jdk-25-ga, zPageAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/z/zPageAllocator.cpp) [Doc: JEP 377](https://openjdk.org/jeps/377). Only the allocating threads stop, but for them it is a pause like any other, and it does not show up as a GC pause. In the lab, one thread churning through a 40 MB live set stalled 19 and 43 times in two runs in a 128 MB heap, and not once in 256 MB (one run) or 1 GB (six runs) (2026-12-08); the test asserts at least one stall at 128 MB and none at 1 GB [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java).

`-XX:SoftMaxHeapSize` is the knob between those two sizes: "a soft limit on how large the Java heap can grow". With `-Xmx5g -XX:SoftMaxHeapSize=4g`, "ZGC will use 4GB as the limit for its heuristics", and goes above it, up to `-Xmx`, only "to prevent the Java application from stalling" [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html). In the lab its default is `-Xmx` (set ergonomically), and the flag is `manageable`, so it can be changed in a running JVM with `jcmd <pid> VM.set_flag` [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java) [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html).

**Size range and returning memory.** ZGC "supports heap sizes from 8MB to 16TB" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java), and the Tuning Guide says it "works well with heap sizes from a few hundred megabytes to 16TB" [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html); in the lab an 8 MB ZGC heap runs a small workload to the end [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java). ZGC uncommits memory that has been unused for `-XX:ZUncommitDelay` seconds (300 by default; `-XX:-ZUncommit` turns it off), never below `-Xms`, since Java 13 [Doc: JEP 351](https://openjdk.org/jeps/351) [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html). Committing and uncommitting cost latency, so for the lowest latency the guide suggests `-Xms` equal to `-Xmx` with `-XX:+AlwaysPreTouch`, and large pages, which "will generally yield better performance … and comes with no real disadvantage" except setup [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html).

**Shenandoah's design.** Shenandoah reaches the same goal by a different route. JEP 189 (Java 12) introduced it as a collector that "trades concurrent cpu cycles and space for pause time improvements", and its first design "added an indirection pointer to every Java object" so that GC threads could move an object while application threads reached it through the indirection [Doc: JEP 189](https://openjdk.org/jeps/189). HotSpot 25 no longer spends that extra word: the forwarding address lives in the object's mark word while the object is being moved (when the mark word is "marked", it holds the pointer to the new copy) [Src: HotSpot jdk-25-ga, shenandoahForwarding.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoahForwarding.inline.hpp), and the **load-reference barrier** of [§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers) returns the copy, or makes it. Unlike ZGC's colored pointers, Shenandoah's barrier "supports 32-bit builds and compressed 32-bit object pointers" [Doc: JEP 404](https://openjdk.org/jeps/404), so it keeps compressed oops; the lab confirms `UseCompressedOops` `true` under Shenandoah [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java).

A Shenandoah cycle, as `-Xlog:gc` prints it in the lab: `Pause Init Mark`, `Concurrent marking`, `Pause Final Mark`, then, when there is something to move, `Concurrent evacuation`, `Pause Init Update Refs`, `Concurrent update references` and `Pause Final Update Refs`, and finally `Concurrent cleanup` [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java). Evacuation copies the live objects out of the collection set; update-references then walks the heap and replaces every pointer to an old copy, which is why Shenandoah has four short pauses where ZGC has three: in ZGC, pointers to moved objects "are not eagerly updated. Instead the pointers are lazily updated, by load barriers" [Doc: JEP 439](https://openjdk.org/jeps/439). Its JEP puts the same limit on what the pauses still do: "pause the Java threads long enough to scan the thread stacks to find and update the roots" [Doc: JEP 189](https://openjdk.org/jeps/189).

Shenandoah has **modes**, chosen with `-XX:ShenandoahGCMode`: `satb` (the default: "snapshot-at-the-beginning concurrent GC (three pass mark-evac-update)"), `passive` ("stop the world GC only", for measurement) and `generational`; and **heuristics**, chosen with `-XX:ShenandoahGCHeuristics`, which decide when a cycle starts: `adaptive` (the default, "adapt to maintain the given amount of free heap at all times, even during the GC cycle"), `static`, `aggressive` and `compact` [Src: HotSpot jdk-25-ga, shenandoah_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoah_globals.hpp) [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java). The adaptive heuristic logs its reasoning: its first cycles start at a fixed threshold (`Trigger: Learning 1 of 5`), later ones when the average GC time is above the time the current allocation rate needs to "deplete free headroom" [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java).

**When Shenandoah cannot keep up: degenerated and full collections.** If allocation fails during a concurrent cycle, Shenandoah does not stall the thread as ZGC does; it finishes the work stop-the-world. A **degenerated GC** is "the graceful degradation step": it continues the interrupted cycle from where it stopped, with every application thread paused ("Degenerated GC is STW") [Src: HotSpot jdk-25-ga, shenandoah_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoah_globals.hpp) [Src: HotSpot jdk-25-ga, shenandoahDegeneratedGC.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoahDegeneratedGC.cpp). If it makes too little progress, it is upgraded to a **full GC**, a stop-the-world compaction of the whole heap: in single-generation mode right after a degenerated cycle "with bad progress", in generational mode after two in a row, and after `ShenandoahFullGCThreshold` (3) back-to-back degenerated cycles in any case [Src: HotSpot jdk-25-ga, shenandoahDegeneratedGC.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoahDegeneratedGC.cpp) [Src: HotSpot jdk-25-ga, shenandoah_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoah_globals.hpp). In the lab, the same 40 MB churn in a 128 MB Shenandoah heap logged `Trigger: Handle Allocation Failure` followed by `Pause Degenerated GC (…)` in every run, and one run in 256 MB also logged a `Pause Full` [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java).

**Generational Shenandoah.** JEP 404 (Java 24, experimental) gave Shenandoah a young and an old generation made of subsets of its regions, because single-generation Shenandoah "tends to require more heap headroom and work harder to recover space occupied by unreachable objects" than generational collectors [Doc: JEP 404](https://openjdk.org/jeps/404). It mirrors G1's young and mixed collections, and "the principal improvement over G1 is that Generational Shenandoah's young and mixed collections are concurrent with the mutator"; old-generation marking runs in the background and can be preempted by young collections; the remembered set reuses card marking, scanned concurrently [Doc: JEP 404](https://openjdk.org/jeps/404). JEP 521 made the mode a product feature in Java 25, so `-XX:ShenandoahGCMode=generational` no longer needs `-XX:+UnlockExperimentalVMOptions`, but "by default, Shenandoah will continue to use a single generation" [Final since Java 25, JEP 521] [Doc: JEP 521](https://openjdk.org/jeps/521). In the lab, the generational mode starts without the unlock flag and logs `Pause Init Mark (Young)` and `Concurrent remembered set scanning`, while the default mode's log has no `(Young)` phase [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java).

**What still stops the world.** "Concurrent" describes where the expensive work happens, not the absence of pauses. Both collectors keep short stop-the-world steps, and both have a slower path when allocation outruns them:

| | ZGC (generational, Java 25) | Shenandoah (Java 25) |
|---|---|---|
| Regular pauses per collection | `Pause Mark Start`, `Pause Mark End`, `Pause Relocate Start` | `Pause Init Mark`, `Pause Final Mark`, and when objects moved, `Pause Init Update Refs`, `Pause Final Update Refs` |
| What the pauses do | roots snapshot (stack scanning is concurrent since Java 16), bounded marking termination | root scanning and updating, phase transitions |
| When allocation outruns the cycle | the allocating thread stalls (`Allocation Stall`) | a stop-the-world degenerated cycle, then possibly a full GC |
| Compressed oops | no | yes |
| Generational | always (since 24) | with `-XX:ShenandoahGCMode=generational` (product since 25) |

Sources: [Doc: JEP 376](https://openjdk.org/jeps/376) [Doc: JEP 439](https://openjdk.org/jeps/439) [Doc: JEP 189](https://openjdk.org/jeps/189) [Doc: JEP 521](https://openjdk.org/jeps/521) [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java) [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java) [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java).

On top of the collector's own pauses, every pause includes the time all threads need to reach the safepoint, which Shenandoah's JEP explicitly leaves out of scope ("Time To Safe Point (TTSP) issues") [Doc: JEP 189](https://openjdk.org/jeps/189); that is [§9](#9-safepoints-and-time-to-safepoint)'s subject.

**What the short pauses cost.** Three things, each named by the JEPs themselves. CPU: concurrent GC threads compete with the application, and barriers run in the application's threads on every reference load (and, for generational ZGC, every reference store); ZGC's first goal was "no more than 15% application throughput reduction compared to using G1" [Doc: JEP 333](https://openjdk.org/jeps/333), and JEP 439 adds that generational ZGC "runs two garbage collectors concurrently" whose CPU use must be balanced [Doc: JEP 439](https://openjdk.org/jeps/439). Memory: headroom for allocation during the cycle, and for ZGC 8-byte references. Efficiency: Generational Shenandoah's JEP says plainly that if longer pauses are acceptable, "other collectors such as G1 may still provide more energy-efficient behavior", and Parallel "may still provide superior throughput" [Doc: JEP 404](https://openjdk.org/jeps/404). Monitoring must also adjust: ZGC's and Shenandoah's `Cycles` MXBeans report the duration of whole collections, mostly concurrent, while the `Pauses` beans count the stops. In the lab, one ZGC run in a 512 MB heap reported 16 ms and 23 ms for the minor and major `Cycles` beans and 0 ms for both `Pauses` beans, across 32 pauses (2026-12-08); the test asserts that cycle time exceeds pause time [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java). A dashboard that sums all beans as "GC pause time" reports concurrent work as pauses ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).

### Code

The approach: a load barrier is a few lines of logic, so it can be modeled in plain Java to see its two properties, the slow path runs once per field per phase, and threads that race on a stale field agree on the result. The model is a teaching device: HotSpot's colors are bits inside the 64-bit pointer, and its slow path is C++.

1. A reference is an address plus a color; the collector keeps one "good" color per phase.
2. On every load, compare the reference's color with the good color: equal means the fast path, return it.
3. Otherwise, take the slow path: look the address up in the forwarding table of the current relocation, build a reference with the new address and the good color, and compare-and-set it into the field, so concurrent healers cannot overwrite a newer value.
4. When the collector starts a relocation, it installs a new forwarding table and changes the good color, which makes every existing reference suspect at once.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/s06/LoadBarrierModel.java
public final class LoadBarrierModel {

    public record Ref(long address, int color) {}

    private volatile int goodColor;
    private volatile Map<Long, Long> forwarding = Map.of();
    private final AtomicLong slowPaths = new AtomicLong();

    // The barrier: what the JIT inserts after every load of a reference from a heap field.
    public Ref load(AtomicReferenceArray<Ref> fields, int index) {
        Ref ref = fields.get(index);
        if (ref == null || ref.color() == goodColor) {
            return ref; // fast path: one comparison
        }
        return heal(fields, index, ref);
    }

    // A collector phase change: objects in the relocation set move, and every existing reference becomes suspect.
    public void startRelocation(Map<Long, Long> movedFromTo) {
        forwarding = Map.copyOf(movedFromTo);
        goodColor = goodColor + 1; // single writer: the collector
    }

    private Ref heal(AtomicReferenceArray<Ref> fields, int index, Ref stale) {
        slowPaths.incrementAndGet();
        Ref healed = new Ref(forwarding.getOrDefault(stale.address(), stale.address()), goodColor);
        if (fields.compareAndSet(index, stale, healed)) {
            return healed;
        }
        return fields.get(index); // another thread healed it first, or the application stored a new reference
    }
}
```

The tests check the properties the prose relies on: no slow path before any relocation; after one, the first load of a field heals it and returns the new address; a thousand loads over two fields cost exactly two slow paths per phase; and four threads racing on the same stale field all return the new address, with between one and four slow paths (repeated 20 times) [Lab: LoadBarrierModelTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LoadBarrierModelTest.java):

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LoadBarrierModelTest.java
    @Test
    @DisplayName("M09 §6 · each field pays the slow path once per phase, however often it is loaded")
    void slowPath_oncePerFieldPerPhase() {
        var fields = new AtomicReferenceArray<Ref>(new Ref[] {barrier.allocate(100), barrier.allocate(200)});
        barrier.startRelocation(Map.of(100L, 900L));

        for (int i = 0; i < 1_000; i++) {
            barrier.load(fields, i % 2);
        }
        assertThat(barrier.slowPaths()).isEqualTo(2);

        barrier.startRelocation(Map.of(900L, 500L));
        for (int i = 0; i < 1_000; i++) {
            barrier.load(fields, i % 2);
        }
        assertThat(barrier.slowPaths()).isEqualTo(4);
        assertThat(fields.get(0).address()).isEqualTo(500);
        assertThat(fields.get(1).address()).isEqualTo(200);
    }
```

The real collectors, from `LiveSetChurn` (a 40 MB live set of 64 KB arrays, replaced as fast as one thread can) in a 128 MB heap, one run each (2026-12-08, JDK 25.0.5.1; time stamps removed, lines selected) [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java) [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java):

```text
[gc] GC(4) Major Collection (Allocation Rate) 86M(67%)->74M(58%) 0.010s
[gc] GC(15) Minor Collection (Allocation Stall) 128M(100%)->128M(100%) 0.002s
[gc] Allocation Stall (main) 3.399ms

[gc] Trigger: Learning 5 of 5. Free (70387K) is below initial threshold (91750K)
[gc] Trigger: Handle Allocation Failure
[gc] GC(5) Pause Degenerated GC (Outside of Cycle) 91M->41M(128M) 1.457ms
```

ZGC's lines show a collection started because of the allocation rate, then one started by a stall, and the stalled thread's wait: the `main` thread stopped for 3.4 ms while the collector, which had nothing left to free in time, ran. Shenandoah's lines show the adaptive heuristic still learning, then an allocation failure handled by a stop-the-world degenerated cycle.

To see the same in a service:

```bash
java -XX:+UseZGC -Xlog:gc -jar app.jar                 # Minor/Major Collection lines with their cause, and Allocation Stall lines
java -XX:+UseZGC -Xlog:gc+phases=info -jar app.jar     # the three pauses and the concurrent phases of every collection
java -XX:+UseShenandoahGC -Xlog:gc -jar app.jar        # Trigger lines, pauses, and any Degenerated GC or Pause Full
jcmd <pid> VM.set_flag SoftMaxHeapSize 4294967296     # ZGC: lower the heuristics' target in a running JVM
```

[Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html) [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java) [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java)

### Failure modes and operations

- **Allocation stalls (ZGC).** The heap fills before a collection frees memory, and the allocating threads wait. Request latency rises while the GC pause metrics stay flat, because the stall is not a GC pause. Evidence: `Allocation Stall (<thread>)` lines, collections whose cause is `(Allocation Stall)`, the `ZAllocationStall` JFR event [Src: HotSpot jdk-25-ga, zPageAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/z/zPageAllocator.cpp) [Doc: JEP 377](https://openjdk.org/jeps/377) [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java). Fixes: more heap (the Tuning Guide's "main tuning knob"), less allocation, a higher `ZAllocationSpikeTolerance` for bursty traffic so cycles start earlier, and CPU for the GC threads [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). Under load, a higher request rate means a higher allocation rate with the same GC CPU, so stalls appear first at the peak.
- **Degenerated and full collections (Shenandoah).** The same race, lost the other way: a degenerated cycle is a stop-the-world pause of the length of the remaining work, and a full GC compacts the whole heap [Src: HotSpot jdk-25-ga, shenandoahDegeneratedGC.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoahDegeneratedGC.cpp). Evidence: `Trigger: Handle Allocation Failure`, `Pause Degenerated GC (…)`, `Pause Full` [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java). Fixes: more heap, less allocation, or the generational mode, whose goals include to "decrease the risk of incurring degenerated and full collections during allocation spikes" [Doc: JEP 404](https://openjdk.org/jeps/404).
- **A heap sized for G1.** Moving a service from G1 to ZGC with the same `-Xmx` loses compressed oops (bigger objects) and adds a headroom requirement; the live set that fit comfortably may now leave too little room for allocation during a cycle [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java) [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html). Measure the live set after full collections under the new collector before choosing `-Xmx` ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).
- **CPU limits starving the concurrent threads.** A concurrent collector is only as fast as the CPU it gets; under a tight container CPU quota, the GC threads and the request threads share the same small budget, the cycle takes longer, and stalls or degenerated cycles follow. ZGC scales its thread count with the workload [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html), but cannot use CPU the quota does not grant; CPU counts in containers are [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)'s and [49](49-containers-kubernetes-and-aws.md)'s.
- **Transparent huge pages.** The Tuning Guide warns that transparent huge pages "tends to cause unwanted latency spikes" for latency-sensitive applications, and that ZGC uses shmem huge pages, so a distribution that enables THP for private pages only gives every collector but ZGC huge pages, which skews benchmarks between collectors [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html).
- **Memory going back and forth.** ZGC uncommits idle memory after five minutes and commits it again under load; that is good for footprint and can cost latency when traffic returns. For a latency-critical service, set `-Xms` equal to `-Xmx` (which disables uncommit) and consider `-XX:+AlwaysPreTouch` [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html).
- **Observability and deployment.** `-Xlog:gc` for collections with their causes and stalls, `-Xlog:gc+phases=info` for each pause, `-Xlog:gc*` for ZGC's per-collection tables (page counts, allocation stalls per phase, heap statistics); the `Pauses` MXBeans for pause metrics and the `Cycles` beans for collector activity, never their sum [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java). Whether a JDK build ships Shenandoah is a build-time choice ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)); check it in the image the service runs on.

> [!NOTE]
> **Version notes.** Java 11: ZGC arrives as an experimental collector, Linux/x64 only, with `-XX:+UnlockExperimentalVMOptions` [Doc: JEP 333](https://openjdk.org/jeps/333). Java 12: Shenandoah arrives as experimental [Doc: JEP 189](https://openjdk.org/jeps/189); Red Hat's 8u and 11u builds already shipped it as supported [Doc: JEP 379](https://openjdk.org/jeps/379). Java 13: ZGC returns unused memory to the operating system [Doc: JEP 351](https://openjdk.org/jeps/351). Java 15: both become product features, no unlock flag [Doc: JEP 377](https://openjdk.org/jeps/377) [Doc: JEP 379](https://openjdk.org/jeps/379). Java 16: ZGC processes thread stacks concurrently [Doc: JEP 376](https://openjdk.org/jeps/376). Java 21: generational ZGC, selected with `-XX:+UseZGC -XX:+ZGenerational` [Doc: JEP 439](https://openjdk.org/jeps/439). Java 23: generational is ZGC's default [Doc: JEP 474](https://openjdk.org/jeps/474). Java 24: non-generational ZGC is removed and `ZGenerational` is obsolete [Removed in Java 24: non-generational ZGC] [Doc: JEP 490](https://openjdk.org/jeps/490); generational Shenandoah arrives as experimental [Doc: JEP 404](https://openjdk.org/jeps/404). Java 25 (default): generational Shenandoah is a product option, single generation stays Shenandoah's default [Final since Java 25, JEP 521] [Doc: JEP 521](https://openjdk.org/jeps/521). A service on Java 17 or 21 with `-XX:+UseZGC` alone runs the non-generational ZGC; on 25 the same flag gives generational ZGC, with different log lines and management data ("workloads that switch to Generational ZGC may experience differences in log output and in the data available from the serviceability and management APIs") [Doc: JEP 474](https://openjdk.org/jeps/474).

### Best practices and anti-patterns

- Do choose ZGC or Shenandoah for a measured latency requirement (a p99 or p99.9 budget that G1's pauses break), not by default, because the short pauses cost CPU, heap headroom and throughput [Doc: JEP 333](https://openjdk.org/jeps/333) [Doc: JEP 404](https://openjdk.org/jeps/404); the decision itself is [Q09.18](#q09-18).
- Do size the heap for the live set plus allocation during a cycle, and treat `-Xmx` as ZGC's main tuning knob, because a concurrent collector without headroom stalls or degrades [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html) [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java).
- Do use `-XX:SoftMaxHeapSize` below `-Xmx` when the footprint matters, because ZGC then aims at the soft limit and keeps the space up to `-Xmx` as a reserve against stalls [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html).
- Do re-measure the heap when moving from G1 to ZGC, because ZGC gives up compressed oops [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java).
- Do alert on `Allocation Stall` (ZGC) and on `Degenerated GC` and `Pause Full` (Shenandoah), because these are where the latency goes when the collector loses the race, and pause percentiles do not show a stall [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java) [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java).
- Do try Shenandoah's generational mode before adding heap when degenerated cycles come from allocation spikes, because reducing them is one of its stated goals [Doc: JEP 404](https://openjdk.org/jeps/404).
- Do not drop Java 21 ZGC flags (`-XX:+ZGenerational`, `-XX:-ZGenerational`) into a Java 25 start script, because they are obsolete and only print a warning; remove them [Doc: JEP 490](https://openjdk.org/jeps/490).
- Do not pick a low-latency collector for batch jobs, because nobody waits on their pauses and they pay the barrier and CPU cost for nothing ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)).

### Misconceptions and traps

- *"ZGC has no pauses."* It has three per collection (`Pause Mark Start`, `Pause Mark End`, `Pause Relocate Start`), each short, plus the time to reach each safepoint, and its allocating threads can stall [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java) [Doc: JEP 376](https://openjdk.org/jeps/376). The myth comes from "concurrent" and from pause numbers so small that they look like zero, as in the `Pauses` MXBeans' 0 ms.
- *"ZGC is for terabyte heaps only."* It supports heaps from 8 MB to 16 TB, and the Tuning Guide says it works well from a few hundred megabytes [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html) [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java). The myth comes from ZGC's original pitch of "many terabytes" heaps [Doc: JEP 333](https://openjdk.org/jeps/333) and from the minimum of the experimental releases, lowered to 8 MB before Java 15 [Doc: JEP 377](https://openjdk.org/jeps/377).
- *"Low-latency collectors are free."* They buy short pauses with barrier work in the application's threads, concurrent GC threads and heap headroom; their own JEPs point at G1 or Parallel when longer pauses are acceptable [Doc: JEP 333](https://openjdk.org/jeps/333) [Doc: JEP 404](https://openjdk.org/jeps/404). The myth comes from benchmarks that report pause times only.
- *"Shenandoah adds a word to every object."* Once true: JEP 189's design "added an indirection pointer to every Java object" [Doc: JEP 189](https://openjdk.org/jeps/189). In HotSpot 25 the forwarding pointer lives in the mark word during evacuation, and Shenandoah also keeps compressed oops [Src: HotSpot jdk-25-ga, shenandoahForwarding.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoahForwarding.inline.hpp) [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java). The myth survives because the JEP page still describes the original design.
- *"A concurrent collector never compacts with the world stopped."* Shenandoah falls back to a stop-the-world degenerated cycle and, if that does not help, to a full GC [Src: HotSpot jdk-25-ga, shenandoahDegeneratedGC.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoahDegeneratedGC.cpp) [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java); ZGC instead stalls allocating threads and can compact in place within its concurrent relocation [Doc: JEP 439](https://openjdk.org/jeps/439). The myth generalizes from the normal cycle to the failure path.
- *"`-XX:-ZGenerational` gets the old ZGC back."* Not in Java 25: the option is obsolete and ignored, and ZGC is always generational [Doc: JEP 490](https://openjdk.org/jeps/490) ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one) shows the warning). The trap comes from Java 21 and 23 documentation, where the flag still chose the mode [Doc: JEP 474](https://openjdk.org/jeps/474).
- *"Generational Shenandoah is the default in Java 25."* JEP 521 made the mode a product option without changing the default, which stays single-generation [Doc: JEP 521](https://openjdk.org/jeps/521) [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java). The myth comes from JEP 404's stated intent to make it the default "in a future release" [Doc: JEP 404](https://openjdk.org/jeps/404).

Questions that drill this section: [Q09.16](#q09-16), [Q09.17](#q09-17), [Q09.18](#q09-18); the latency-spike incident is [Q09.25](#q09-25).

## 7. Reference types, `Cleaner` and the end of finalization
### The problem it solves

A document-conversion service wraps each native image handle in a `NativeImage` class whose `finalize` method [Deprecated for removal since Java 18 — use try-with-resources or java.lang.ref.Cleaner] [Doc: JEP 421](https://openjdk.org/jeps/421) frees the handle "in case the caller forgets". The callers do forget, often, and nobody notices for a year, because the finalizer cleans up. Then traffic doubles. The service starts failing with "too many open files" from the native library, while the heap is only half full and GC pauses look normal. A thread dump shows the `Finalizer` thread busy inside one slow `finalize`, and `jcmd <pid> GC.finalizer_info` shows thousands of `NativeImage` objects waiting in the finalization queue. The design had three faults. The release depended on the garbage collector running, which happens when the *heap* needs memory, not when the *operating system* runs out of handles. Every finalizer ran on one thread, so one slow release delayed all the others. And a missing `close()` stayed invisible until the load changed. Next door, a team caches thumbnails in a `HashMap<String, SoftReference<byte[]>>` "so the JVM frees them when memory is tight", and every old-generation collection gets longer as the heap fills with images the JVM is in no hurry to drop. This section explains the tools Java gives for code that must react when an object dies: the reference types, `ReferenceQueue`, `Cleaner` and `Reference.reachabilityFence`. It also explains why finalization, the oldest of them, is on its way out of the platform.

### Mental model

Go back to [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)'s inspector, who keeps every room reachable from the doors. The `java.lang.ref` classes let a program say, for one room, how hard it should be kept:

- A **strong** reference is an ordinary corridor: the room stays.
- A **soft** reference is a sign saying "keep if there is space". The inspector may reclaim the room when the building gets crowded, and must do so before declaring the building full.
- A **weak** reference is a sign saying "do not keep for my sake". The room is reclaimed on the next visit that finds no corridor to it.
- A **phantom** reference is a request for a notice slip after the room has been emptied. You never get the key back; you only learn that the room is gone, so you can do the paperwork, such as releasing the handle.
- A **finalizer** is an older, stranger arrangement: before emptying the room, the inspector lets the tenant back in for one last visit, and the tenant may decide to stay.

```mermaid
flowchart LR
    S["strongly reachable"] -->|"last strong path dropped"| SO["softly reachable"]
    SO -->|"soft refs cleared<br/>(collector's choice;<br/>always before OOM)"| W["weakly reachable"]
    S -->|"no soft path"| W
    W -->|"weak refs cleared,<br/>object finalizable"| F["finalizer-reachable<br/>(only with finalize)"]
    F -->|"finalize ran once"| P["phantom reachable"]
    W -->|"no finalizer"| P
    P -->|"phantom refs cleared<br/>and enqueued;<br/>Cleaner action runs"| U["unreachable:<br/>memory reclaimed"]
    F -.->|"finalize stores this:<br/>resurrection"| S
```

What to notice: each step down gives the program a later and more limited chance to act. A soft or weak reference can still hand the object back until it is cleared. A finalizer gets the object itself and can even bring it back. A phantom reference or a `Cleaner` learns only that the object is gone, and that limit is what makes them safe.

### How it actually works

**Reference objects and reachability levels.** A *reference object* is an instance of a subclass of `java.lang.ref.Reference` that holds one reference to another object, its *referent*, which the collector treats specially. The package defines three kinds, "each weaker than the last": soft, weak and phantom. "Soft references are for implementing memory-sensitive caches, weak references are for implementing canonicalizing mappings that do not prevent their keys (or values) from being reclaimed, and phantom references are for scheduling post-mortem cleanup actions" [Doc: Java 25 API, java.lang.ref](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/package-summary.html#reachability). Each kind defines a level of reachability:

- **strongly reachable**: reachable without traversing the referent of any reference object;
- **softly reachable**: not strongly reachable, but reachable through a soft reference;
- **weakly reachable**: neither strongly nor softly reachable, but reachable through a weak reference. "When the weak references to a weakly-reachable object are cleared, the object becomes eligible for finalization";
- **phantom reachable**: none of the above, "it has been finalized, and some phantom reference refers to it";
- **unreachable**: none of these, "and therefore eligible for reclamation" [Doc: Java 25 API, java.lang.ref](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/package-summary.html#reachability).

Reference objects have `get()` and `clear()` and no setter, so a reference object never changes referent; it can only be cleared [Doc: Java 25 API, java.lang.ref](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/package-summary.html#reachability). A strongly reachable referent is never cleared by the collector, whatever its kind of reference. In the lab, a weak reference and a soft reference to objects that a local still holds both survive explicit collections [Lab: ReferenceTypesTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/ReferenceTypesTest.java).

**Soft references: cleared "at the discretion of the garbage collector".** The contract is loose on purpose. The collector "may choose" to clear a softly reachable object's soft references at any collection. The one firm promise is: "All soft references to softly-reachable objects are guaranteed to have been cleared before the virtual machine throws an `OutOfMemoryError`." Otherwise no timing or order is promised, and implementations are "encouraged to bias against clearing recently-created or recently-used soft references" [Doc: Java 25 API, SoftReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/SoftReference.html). HotSpot implements that bias as a least-recently-used policy:

- Every `SoftReference` carries a timestamp. `get()` updates it, and each collection advances a clock [Src: JDK 25, java.lang.ref.SoftReference](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ref/SoftReference.java) [Src: HotSpot jdk-25-ga, referenceProcessor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/referenceProcessor.cpp).
- A softly reachable object is kept while the time since that timestamp is at most `free megabytes × SoftRefLRUPolicyMSPerMB`. The flag defaults to 1000, "one second of lifetime per free megabyte in the heap" [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java).
- With the C2 compiler on (the normal server JVM), "free" means `-Xmx` minus the heap used after the last collection (`LRUMaxHeapPolicy`); without C2 it is the free space of the current heap (`LRUCurrentHeapPolicy`). When the JVM is about to give up on an allocation, an "always clear" policy replaces both [Src: HotSpot jdk-25-ga, referencePolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/referencePolicy.cpp) [Src: HotSpot jdk-25-ga, referenceProcessor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/referenceProcessor.cpp).

So a JVM with 3 GB free keeps an untouched softly reachable object for about 3,000 seconds, nearly an hour, by this arithmetic. In the lab, with a 64 MB heap under Serial, Parallel and G1, a 1 MiB array reachable only through a soft reference survived five `System.gc()` requests. With `-XX:SoftRefLRUPolicyMSPerMB=0` it was cleared by the second one: the first collection finds the timestamp equal to the clock, and the clock advances after it. In a run that filled the heap with strongly held chunks, the soft reference was always cleared by the time `OutOfMemoryError` arrived [Lab: SoftReferencePolicyTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/SoftReferencePolicyTest.java).

**Weak references: cleared as soon as the collector sees them.** When the collector finds an object weakly reachable, "it will atomically clear all weak references to that object", and at the same time "declare all of the formerly weakly-reachable objects to be finalizable" [Doc: Java 25 API, WeakReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/WeakReference.html). No policy and no memory pressure is involved: the first collection that examines the object clears the reference. (In a generational collector, that can be a while for an object already promoted to the old generation, [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections).) `WeakHashMap` is built on this. Each entry is a `WeakReference` to its key, and the map removes cleared entries when it is next used; its values "are held by ordinary strong references" [Doc: Java 25 API, WeakHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/WeakHashMap.html). The map's semantics and its never-shrinking failure belong to [04 §4](04-java-collections-internals.md#4-ordered-and-special-purpose-maps), [Q04.17](04-java-collections-internals.md#q04-17) and [Q04.18](04-java-collections-internals.md#q04-18).

**Phantom references: a notice, never the object.** "The `get` method of a phantom reference always returns `null`", so that "a reclaimable object remains so". The collector clears phantom references when the referent becomes phantom reachable, then enqueues them [Doc: Java 25 API, PhantomReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/PhantomReference.html). Phantom reachability requires that the object "has been finalized" [Doc: Java 25 API, java.lang.ref](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/package-summary.html#reachability). An object with a finalizer therefore reaches its phantom references only after `finalize` has run, which takes at least two collections: one to find it finalizable, and one after `finalize` returns to find it unreachable again. The only constructor takes a queue (`null` is allowed, but such a reference "will never be enqueued", which makes it useless) [Doc: Java 25 API, PhantomReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/PhantomReference.html). The lab asserts both `get() == null` while the referent is alive and the ordering after `finalize` [Lab: ReferenceTypesTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/ReferenceTypesTest.java) [Lab: FinalizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/FinalizationTest.java).

**`ReferenceQueue`: how the program finds out.** A reference created with a queue is registered with it. "Some time after the garbage collector determines that the reachability of the referent has changed", it clears the reference and adds it to the queue, where `poll()` (non-blocking) or `remove()` (blocking, optionally with a timeout) hands it to the program. Two details catch people. The queue does not keep its references alive: "If a registered reference becomes unreachable itself, then it will never be enqueued", so the program must hold its reference objects somewhere. And no thread is required: `WeakHashMap` "could poll its reference queue each time the table is accessed", and it does [Doc: Java 25 API, java.lang.ref](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/package-summary.html#reachability). Subclass a reference to carry the state needed when it comes off the queue (a handle number, a cache key), never the referent itself.

**`get()` versus `refersTo`.** `get()` "returns a strong reference to the referent", which "may cause the garbage collector to treat it as strongly reachable until some later collection cycle". `refersTo(obj)` [Final since Java 16] tests identity without that side effect, and `refersTo(null)` tests whether the reference was cleared [Doc: Java 25 API, Reference.refersTo](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Reference.html#refersTo(T)). This module's test helpers poll with `refersTo(null)` for that reason ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)).

**`Cleaner`: phantom references packaged for cleanup.** `Cleaner` [Final since Java 9] does the queue-and-thread work for you.

1. `cleaner.register(obj, action)` returns a `Cleanable`. The action is a `Runnable` "invoked at most once when the object has become phantom reachable unless it has already been explicitly cleaned".
2. `Cleanable.clean()` runs it at once, and "the most efficient use is to explicitly invoke the `clean` method when the object is closed".
3. Each cleaner runs its actions on its own thread ("a daemon thread" for `Cleaner.create()`). Exceptions from actions are ignored. Whether actions run at `System.exit` is "implementation specific".
4. The rule everything depends on: "the cleaning action must not refer to the object being registered. If so, the object will not become phantom reachable and the cleaning action will not be invoked automatically". The Javadoc's example keeps the cleaning state in a static nested class and warns that a lambda "all too easily will capture the object reference" [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html).

In the lab, a `TrackedResource` closed twice releases its handle once. A resource nobody closes is released by its cleaner after a few `System.gc()` requests. A resource whose action is a lambda reading `this.handle` was still reachable, and its handle still open, after the same bounded polling [Lab: CleanerTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/CleanerTest.java). That is a demonstration of the leak, not a proof: no bounded test can prove that something never happens. The proof is the reference chain. The cleaner holds the action strongly until it runs, and the action holds the object, so the object is strongly reachable for as long as the cleaner is.

**`Reference.reachabilityFence`: keeping `this` alive while its resource is in use.** [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees) showed that the JIT may end an object's reachability at the last use of a reference on the stack [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). For an object with a cleaner, that is a race. The `Reference` Javadoc describes it: the VM can move "the loading of values from the object's fields to occur earlier", the object "becomes unreachable, and the method can continue running using the obtained values". Meanwhile "the cleanup thread could free a resource, followed by the program thread (still running the method) attempting to access the now-already-freed resource". `reachabilityFence(ref)` [Final since Java 9] ensures the object "is not reclaimable by garbage collection at least until after the invocation of this method". The Javadoc places the fence in a `finally` block after the last use of the resource, as in `new Resource().action()`, where the caller holds no other reference. It also notes that `synchronized (this)` on every access gives the same guarantee where locking is acceptable [Doc: Java 25 API, Reference.reachabilityFence](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Reference.html#reachabilityFence(java.lang.Object)). The fence costs nothing at run time: its body is empty, and it is force-inlined [Src: JDK 25, java.lang.ref.Reference](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ref/Reference.java). No test asserts the race, because whether the JIT ends reachability early depends on compilation; the rule rests on the specification.

**Finalization: what the JLS defines.** "Before the storage for an object is reclaimed by the garbage collector, the Java Virtual Machine will invoke the finalizer of that object", but the language "does not specify how soon a finalizer will be invoked", "which thread will invoke the finalizer", or any order: "Finalizers may be called in any order, or even concurrently". An uncaught exception in a finalizer "is ignored and finalization of that object terminates". Since Java SE 25 the specification also "allows finalization of class instances to be disabled in an implementation", in anticipation of its removal [Doc: JLS 25 §12.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6). §12.6.1 adds the *finalizer-reachable* state (reachable only from objects waiting to be finalized) and the *unfinalized*, *finalizable* and *finalized* attributes [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). `Object.finalize` adds the rule interviewers ask about: it "is never invoked more than once by a Java virtual machine for any given object". It may also make "this object available again to other threads". When that resurrected object later becomes unreachable a second time, it is simply discarded, with no second call [Doc: Java 25 API, Object.finalize](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Object.html#finalize()). In the lab, a `Phoenix` whose finalizer stores `this` in a static field is finalized once and resurrected. Dropped again, it becomes phantom reachable (finalized and reachable in no other way) with its finalizer call count still at 1 [Lab: FinalizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/FinalizationTest.java).

**Finalization in HotSpot.** The JDK starts one daemon thread named `Finalizer`, at priority `MAX_PRIORITY - 2`. It takes finalizable objects off an internal reference queue one at a time and runs their `finalize` methods. It is started only if finalization is enabled [Src: JDK 25, java.lang.ref.Finalizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ref/Finalizer.java). `--finalization=disabled` turns finalization off: "no finalizers are invoked" [Doc: java 25 man page, standard options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java). In the lab, a child JVM started with it never ran a dropped object's `finalize` and had no thread named `Finalizer`; the same program without the flag ran the finalizer and had the thread [Lab: FinalizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/FinalizationTest.java). The cost exists before any finalizer runs. The VM registers each new instance of a class that overrides `finalize` with `Finalizer.register` [Src: JDK 25, java.lang.ref.Finalizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ref/Finalizer.java), and a finalizable object, with everything it reaches, survives at least one more collection, because only a later one can find it unreachable after `finalize` returns. JEP 421 lists the consequences: "unpredictable latency" ("the GC provides no guarantee that any finalizer will ever be called"), resurrection, unspecified threading, security holes, and performance, "increased pause times for throughput-oriented collectors" [Doc: JEP 421](https://openjdk.org/jeps/421).

**Finalization is deprecated for removal.** `Object.finalize` has been `@Deprecated(since="9", forRemoval=true)` since JEP 421 in Java 18 [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java) [Doc: JEP 421](https://openjdk.org/jeps/421), and `Runtime.runFinalization` is deprecated for removal since 18 [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java). Finalization is still enabled by default in Java 25 [Doc: java 25 man page, standard options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java). JEP 421's plan is to disable it by default in a future release and remove it in a later one. It names the replacements: try-with-resources for anything opened and closed in one scope, and cleaners for long-lived resources, with the warning that cleaners, "like finalizers", are "scheduled by the GC, so they may suffer from unbounded delays" [Doc: JEP 421](https://openjdk.org/jeps/421).

**Off-heap memory.** The FFM API's arenas make the same choice explicit. A confined or shared `Arena` frees its memory on `close()`, while `Arena.ofAuto()` frees it when the collector finds its segments unreachable ([08 §8](08-jvm-memory-and-class-loading.md#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)). Direct `ByteBuffer`s are the JDK's own example of GC-driven release, with the failure mode [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees) showed.

### Code

The approach: make release explicit and deterministic with `AutoCloseable`, register a `Cleaner` only as a safety net, keep the cleaning state free of any reference to the owner, and fence `this` in methods that use the handle. Then contrast it with the capturing mistake and with what finalization does.

1. Open the handle in the constructor and register a `Release` action that holds only the handle number. "A nested record class is implicitly static" [Doc: JLS 25 §8.10](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.10), so it cannot capture the outer instance.
2. Make `close()` call `cleanable.clean()`. The action "is invoked at most once regardless of the number of calls to `clean`" [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html), whether `close()`, a second `close()` or the cleaner gets there first.
3. In every method that uses the handle, put `Reference.reachabilityFence(this)` in a `finally` block after the last use.
4. Never let the action read a field of the owner, since that captures `this`.

```java
package dev.interview.jvm.m09.s07;

import java.lang.ref.Cleaner;
import java.lang.ref.Reference;

// try-with-resources releases the handle deterministically; the Cleaner is only the safety net for a caller who
// forgets close().
public final class TrackedResource implements AutoCloseable {

    private static final Cleaner CLEANER = Cleaner.create();

    private final int handle;
    private final Cleaner.Cleanable cleanable;

    public TrackedResource() {
        this.handle = HandleTable.open();
        this.cleanable = CLEANER.register(this, new Release(handle));
    }

    public int handle() {
        return handle;
    }

    public void write(byte value) {
        try {
            HandleTable.write(handle, value);
        } finally {
            // Without the fence, this object could become unreachable after the field read above and the Cleaner
            // could release the handle while the write is still using it.
            Reference.reachabilityFence(this);
        }
    }

    @Override
    public void close() {
        cleanable.clean(); // runs Release at most once, whether close() or the Cleaner gets there first
    }

    // A record nested in a class is implicitly static: it holds the handle number only, never the TrackedResource,
    // so the resource can become phantom reachable.
    private record Release(int handle) implements Runnable {

        @Override
        public void run() {
            HandleTable.release(handle);
        }
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/s07/TrackedResource.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/s07/TrackedResource.java)</sub>

`HandleTable` stands in for the operating system's table of handles, so that tests can count releases. The mistake is one line. It compiles and works in every test that calls `close()`:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/s07/CapturingResource.java
    public CapturingResource() {
        this.handle = HandleTable.open();
        this.cleanable = CLEANER.register(this, () -> HandleTable.release(this.handle));
    }
```

Finalization, for contrast. The test drops a `Phoenix` whose `finalize` saves `this` in a static field, waits for the one call, takes the resurrected object back, and drops it again. A phantom reference proves it reached the end of the chain without a second call:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/s07/FinalizationTest.java
    @Test
    @DisplayName("M09 §7 · finalize runs at most once, even after resurrection")
    void finalize_runsAtMostOnce_evenAfterResurrection() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        dropPhoenix(calls);

        boolean firstCall = GcPolling.requestGcUntil(millis -> awaitCalls(calls, 1, millis), LIMIT);
        assertThat(firstCall).isTrue();

        // The finalizer stored the object in a static field: it is strongly reachable again.
        Phoenix resurrected = Phoenix.takeSaved();
        assertThat(resurrected).isNotNull();

        // Drop it a second time and wait until it is phantom reachable: finalized and reachable in no other way.
        ReferenceQueue<Phoenix> queue = new ReferenceQueue<>();
        PhantomReference<Phoenix> phantom = new PhantomReference<>(resurrected, queue);
        resurrected = null;
        boolean reclaimable = GcPolling.requestGcUntil(millis -> queue.remove(millis) == phantom, LIMIT);

        assertThat(reclaimable).isTrue();
        assertThat(calls.get()).isEqualTo(1);
        assertThat(Phoenix.takeSaved()).isNull();
    }
```

Every test in this section that waits for the collector asks for a collection at most 20 times within a time limit. It waits through a latch or `ReferenceQueue.remove(timeout)`, never a sleep, and each one passed in 3 of 3 runs before it was kept (2026-12-08, JDK 25.0.5.1) [Lab: CleanerTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/CleanerTest.java) [Lab: FinalizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/FinalizationTest.java).

To see reference processing and finalization in a running JVM:

```bash
java -Xlog:gc+phases+ref=debug -jar app.jar     # per collection: Reference Processing time, Soft/Weak/Final/PhantomReference Discovered, Dropped, Processed
jcmd <pid> GC.finalizer_info                     # the Java finalization queue: what is waiting for the Finalizer thread
java --finalization=disabled -jar app.jar        # test run without finalizers, before the platform removes them
```

[Lab: SoftReferencePolicyTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/SoftReferencePolicyTest.java) [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) [Doc: JEP 421](https://openjdk.org/jeps/421)

### Failure modes and operations

- **A finalizer backlog.** All finalizers share the one `Finalizer` thread [Src: JDK 25, java.lang.ref.Finalizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ref/Finalizer.java). One `finalize` that blocks (on I/O, a lock or a remote call) stalls the rest. Under load, objects become finalizable faster than they are finalized. The heap fills with objects waiting in the queue, and so do the native resources they hold. JEP 421 describes exactly this: "application threads might allocate resources more quickly than they can be released by finalizer threads" [Doc: JEP 421](https://openjdk.org/jeps/421). Evidence: `jcmd <pid> GC.finalizer_info` [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html), the `jdk.FinalizerStatistics` JFR event [Doc: JEP 421](https://openjdk.org/jeps/421), and the `Finalizer` thread's stack in a thread dump ([10 § 7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention) covers the tools).
- **Release that waits for a collection.** A cleaner or finalizer runs only after a collection finds the object unreachable, and collections happen when the heap needs memory. A service that allocates little can hold thousands of dead file handles or sockets for hours. JEP 421's verdict on cleaners is the same: "should not be used in situations where the timely release of a resource is required" [Doc: JEP 421](https://openjdk.org/jeps/421). An object promoted to the old generation waits for an old or mixed collection, which may be rarer still ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). The fix is `close()`, with the cleaner as a safety net that also logs.
- **A cleaner thread blocked by one action.** "If the cleaning action blocks, it may delay processing other cleaning actions registered to the same cleaner" [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html). Keep actions short, and give a library its own `Cleaner` if its actions can be slow.
- **Soft-reference caches under memory pressure.** By HotSpot's policy, a soft reference stays alive for one second per free megabyte, measured against `-Xmx` on a server JVM [Src: HotSpot jdk-25-ga, referencePolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/referencePolicy.cpp). A soft cache therefore grows until the heap is nearly full, and only then is it cleared, often all at once. Every old-generation collection has to trace a heap full of cache, and the clearing happens near the full-GC cliff ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections), [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)). Heap use after collection stays high while the cache holds nothing anyone needs. `-XX:SoftRefLRUPolicyMSPerMB` changes the rate but not the shape [Lab: SoftReferencePolicyTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/SoftReferencePolicyTest.java). [Q09.22](#q09-22) is this incident.
- **Many references make pauses longer.** Reference processing is part of a collection; G1 reports its time and the per-kind counts (`SoftReference Discovered: …, Dropped: …, Processed: …`) under `-Xlog:gc+phases+ref=debug` [Lab: SoftReferencePolicyTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/SoftReferencePolicyTest.java). Millions of short-lived weak or phantom references (a weak-keyed map per request, a cleaner registration per small object) show up there first.
- **Configuration and deployment.** `--finalization=disabled` is the test for "does anything still depend on finalizers?". JEP 421 suggests a load test with and without it, comparing the results, and warns to use it "only for testing and not in a production environment" [Doc: JEP 421](https://openjdk.org/jeps/421). `-XX:SoftRefLRUPolicyMSPerMB` is a `product` flag, not a `manageable` one, so it is set at start-up only [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). Changing it is a restart, and rarely the right fix for a soft cache.

> [!IMPORTANT]
> **Production scenario: the file handles the finalizer could not keep up with.** *As the interviewer frames it:* "After a traffic increase, our document service fails with 'too many open files'. Heap usage is 50%, GC pauses are normal, and `lsof` shows tens of thousands of descriptors for temporary files we always delete. Restarting fixes it for a day."
> **Reasoning.** Descriptors that are open while the heap looks healthy point at a resource whose release waits for something other than the code. The first check is a thread dump: the `Finalizer` thread is the single thread that runs every finalizer [Src: JDK 25, java.lang.ref.Finalizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ref/Finalizer.java). Here it sits inside a third-party class's `finalize` that waits on a network call. `jcmd <pid> GC.finalizer_info` then shows the finalization queue and its backlog [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). The temporary-file wrapper was never closed by our code. It relied on its own finalizer, which now waits behind the slow one, so its descriptors leak at the rate traffic creates them, exactly the "resource shortage" JEP 421 describes [Doc: JEP 421](https://openjdk.org/jeps/421). The fix is in two parts. First, close every wrapper with try-with-resources ([06 §3](06-java-exceptions-strings-io.md#3-try-with-resources-suppressed-exceptions-and-chaining)), so that release no longer depends on the collector. Second, upgrade or isolate the library whose finalizer blocks. Prevention: run the load tests with `--finalization=disabled` and watch the open-descriptor count. A leak that appears only then shows code that still depends on finalization [Doc: JEP 421](https://openjdk.org/jeps/421). Export the process's open file descriptors as a metric next to the heap.

> [!WARNING]
> **Legacy / deprecated.** `Object.finalize` [Deprecated for removal since Java 18 — use try-with-resources or java.lang.ref.Cleaner] and `Runtime.runFinalization` [Deprecated for removal since Java 18 — use try-with-resources or java.lang.ref.Cleaner] [Doc: JEP 421](https://openjdk.org/jeps/421) [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java). Finalization gave no guarantee of when, whether, or on which thread cleanup ran. It allowed resurrection, cost every instance extra work, and opened a security hole on partly constructed objects. Migration path: give the class a `close()` and use it with try-with-resources; if instances can outlive any single scope, add a `Cleaner` whose action holds only the resource handle; then remove `finalize` and test with `--finalization=disabled`. [01 §7](01-java-oop-fundamentals.md#7-inheritance-composition-and-object) lists `finalize` among `Object`'s methods and points here.

> [!NOTE]
> **Version notes.** Java 1.2: `SoftReference`, `WeakReference`, `PhantomReference` and `ReferenceQueue` [Src: JDK 25, java.lang.ref.SoftReference](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ref/SoftReference.java) (`@since 1.2`). Java 9: `Cleaner` and `Reference.reachabilityFence` [Final since Java 9] [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html), and `Object.finalize` deprecated [Deprecated since Java 9 — use try-with-resources or java.lang.ref.Cleaner] [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java). Java 16: `Reference.refersTo` [Final since Java 16], and `Reference.isEnqueued` deprecated [Deprecated since Java 16 — use refersTo(null) or a ReferenceQueue] [Src: JDK 25, java.lang.ref.Reference](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ref/Reference.java). Java 18: finalization deprecated for removal, with `--finalization=disabled` [Doc: JEP 421](https://openjdk.org/jeps/421). Java 25 (default): finalization still enabled by default [Doc: java 25 man page, standard options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java), and the JLS allows an implementation to disable it [Doc: JLS 25 §12.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6).

> [!NOTE]
> **Framework vs language.** Here, the JLS vs the Java SE API vs HotSpot. The **JLS** defines finalization: when a finalizer may run, finalizer-reachability, no thread or order guarantees, and since Java SE 25 permission to disable it [Doc: JLS 25 §12.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6). It deliberately "does not discuss weak references in any way" and refers to the API. The **`java.lang.ref` API** defines soft, weak and phantom reachability, what each reference kind promises, `ReferenceQueue`, `Cleaner` and `reachabilityFence` [Doc: Java 25 API, java.lang.ref](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/package-summary.html#reachability). **HotSpot** chooses the rest: the soft-reference LRU policy and `-XX:SoftRefLRUPolicyMSPerMB` [Src: HotSpot jdk-25-ga, referencePolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/referencePolicy.cpp), the single `Finalizer` thread [Src: JDK 25, java.lang.ref.Finalizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ref/Finalizer.java), and when collections run at all. Code that is correct only under HotSpot's soft-reference timing is not correct Java.

### Best practices and anti-patterns

- Do release resources with `close()` and try-with-resources, because only that runs at a time the program controls; cleaners and finalizers run "some time after" a collection that may not come for hours [Doc: JEP 421](https://openjdk.org/jeps/421) ([06 §3](06-java-exceptions-strings-io.md#3-try-with-resources-suppressed-exceptions-and-chaining)).
- Do add a `Cleaner` only as a safety net for long-lived objects that hold a native resource, and have `close()` call `Cleanable.clean()`, because the action then runs exactly once on either path [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html) [Lab: CleanerTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/CleanerTest.java). Make the safety net log the leak, because a release by the cleaner means a caller forgot `close()`; [Exercise 09.2](#ex09-2) builds that.
- Do keep cleaning state in a static nested class or a record that holds only the handle, never a lambda that touches the owner's fields, because an action that reaches the object keeps it reachable and never runs [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html) [Lab: CleanerTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/CleanerTest.java).
- Do put `Reference.reachabilityFence(this)` in a `finally` block of every method that uses a resource a cleaner can free, because the JIT may otherwise end `this`'s reachability before the method is done with the resource [Doc: Java 25 API, Reference.reachabilityFence](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Reference.html#reachabilityFence(java.lang.Object)).
- Do share one `Cleaner` per library rather than one per class or instance, because each cleaner owns a thread [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html). Keep actions fast and non-blocking, because a slow action delays the others on the same cleaner.
- Do not build caches on `SoftReference`, because HotSpot keeps soft referents by an age policy, not by value, until the heap is nearly full [Src: HotSpot jdk-25-ga, referencePolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/referencePolicy.cpp) [Lab: SoftReferencePolicyTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/SoftReferencePolicyTest.java). Use a cache with an explicit size or time bound; [Q09.22](#q09-22) walks through the replacement.
- Do use weak references for metadata about objects you do not own (a weak-keyed map keyed by identity), because the entry then lives exactly as long as its key; mind the strong values ([04 §4](04-java-collections-internals.md#4-ordered-and-special-purpose-maps), [Q04.18](04-java-collections-internals.md#q04-18)).
- Do use `refersTo(null)` to test whether a reference was cleared, because `get()` returns a strong reference that can delay clearing [Doc: Java 25 API, Reference.refersTo](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Reference.html#refersTo(T)).
- **Security:** never add a `finalize` method, and do not rely on a constructor exception to make a half-built object harmless in a class that has one, because "a new instance of that class is eligible for finalization as soon as its constructor begins to execute". Malicious code can use a finalizer to resurrect "ill-formed objects", and the same holds for objects created by deserialization [Doc: JEP 421](https://openjdk.org/jeps/421). Cleaning actions cannot reach the object, so "object resurrection is impossible" [Doc: JEP 421](https://openjdk.org/jeps/421).
- Do not call `System.runFinalization()` or `System.gc()` to "flush" cleanup in production code, because the first is deprecated for removal [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java) and the second is a request that may be ignored or cost a full pause ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)).

### Misconceptions and traps

- *"`finalize` is Java's destructor."* A C++ destructor runs at a known point, at the end of scope or on `delete`. A finalizer runs "after an indefinite delay", or never when finalization is disabled, on a thread the language does not specify [Doc: Java 25 API, Object.finalize](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Object.html#finalize()) [Doc: JLS 25 §12.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6), and the GC may never call it at all [Doc: JEP 421](https://openjdk.org/jeps/421). The myth comes from the C++ habit and from the method's name; the Java analogue of a destructor is `close()` with try-with-resources.
- *"Soft references make a good cache: the JVM frees them exactly when memory is needed."* The only promise is that they are cleared before `OutOfMemoryError` [Doc: Java 25 API, SoftReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/SoftReference.html). HotSpot keeps them by age, one second per free megabyte [Src: HotSpot jdk-25-ga, referencePolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/referencePolicy.cpp). The cache crowds the heap, then disappears at once, often during the collections that are already the longest. The myth comes straight from the Javadoc's first sentence ("most often used to implement memory-sensitive caches"), read without its second half.
- *"`WeakHashMap` values are weak."* Only the keys are; values "are held by ordinary strong references", so a value that refers to its key keeps the entry forever [Doc: Java 25 API, WeakHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/WeakHashMap.html) ([Q04.18](04-java-collections-internals.md#q04-18)). The myth comes from the package summary, which mentions mappings that free "their keys (or values)", and from the class name.
- *"A phantom reference lets you get the object back for cleanup."* `get()` always returns `null`, "in order to ensure that a reclaimable object remains so" [Doc: Java 25 API, PhantomReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/PhantomReference.html) [Lab: ReferenceTypesTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/ReferenceTypesTest.java). Cleanup state must be stored beside the reference, in a subclass or a cleaning action. Only finalizers could resurrect [Lab: FinalizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/FinalizationTest.java). The confusion comes from mixing phantom references up with finalizers, the one mechanism that does hand the dying object to cleanup code.
- *"A resurrected object will be finalized again when it dies a second time."* `finalize` is "never invoked more than once by a Java virtual machine for any given object" [Doc: Java 25 API, Object.finalize](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Object.html#finalize()) [Lab: FinalizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/FinalizationTest.java). A design that resurrects objects to reuse them gets no cleanup on their second death. The intuition comes from treating `finalize` as an event handler that fires every time the object becomes garbage.
- *"A `Cleaner` releases the resource soon after the object is no longer used."* It runs after a collection finds the object phantom reachable, so cleaners "may suffer from unbounded delays", like finalizers [Doc: JEP 421](https://openjdk.org/jeps/421); a lambda that captures the object makes the delay infinite [Lab: CleanerTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/CleanerTest.java). The myth comes from tests like this section's, where explicit `System.gc()` requests on a nearly empty heap make the cleaner run almost at once.

Questions that drill this section: [Q09.19](#q09-19), [Q09.20](#q09-20), [Q09.21](#q09-21), [Q09.22](#q09-22); [Exercise 09.2](#ex09-2) retires a finalizer.

## 8. Sizing and tuning: heap size, pause goals, containers and GC logs
### The problem it solves

A team moves an order service from a VM to a Kubernetes pod with a 2 GB memory limit and no JVM flags. The service now runs young collections several times a second and fails at the first traffic peak with `OutOfMemoryError: Java heap space`, while the pod's memory graph shows 1.5 GB unused. Nobody chose the heap size, so the JVM chose it: a quarter of the memory it sees, 512 MB [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) [Lab: HeapSizingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/HeapSizingTest.java). The obvious fix, `-Xmx2g`, makes it worse: a week later the pod is killed by the kernel at peak with exit code 137, with no Java error and no heap dump, because the heap now leaves no room for the thread stacks, Metaspace, code cache and direct buffers that also live in the pod's 2 GB.

A second team inherits a start script with twenty GC flags copied from a Java 8 blog post. On Java 25 the JVM refuses to start (`Unrecognized VM option 'PrintGCDateStamps'`; the flag was dropped in Java 9 [Removed in Java 9] [Src: HotSpot jdk-9+181, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-9+181/hotspot/src/share/vm/runtime/globals.hpp)) [Lab: LegacyGcFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/LegacyGcFlagsTest.java). Once the dead flags are deleted, no one can say what the remaining ones do. And when the first long pause hits production, there is no GC log to look at, because logging was "too expensive" to leave on.

Both teams are missing the same thing: a method. Decide the goal, size the memory from the container's limit with room for everything that is not heap, let the collector's own ergonomics work, and keep a GC log that can show whether a change helped.

### Mental model

Think of the container's memory limit as a flat with fixed walls. The heap is the largest room, and the JVM decides its size by default, at a quarter of the flat. The kitchen, corridors and storage (thread stacks, Metaspace, the code cache, direct buffers, the collector's own tables) are real rooms too. Making the living room as large as the whole flat does not remove them; it only means the walls give way at the worst moment, and the landlord (the kernel's out-of-memory killer) evicts the tenant without notice.

Tuning is a contract with three clauses, and a collector can honour two at most: **pause time** (how long one stop may last), **throughput** (what share of time goes to collection), and **footprint** (how much memory the process uses). The GC Tuning Guide describes the collectors as meeting "one of two goals: maximum pause-time and application throughput" and then shrinking the heap for footprint once both are met [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html). [§4](#4-hotspot-collectors-and-how-the-jvm-picks-one) compared the collectors on these three axes; this section turns them into flags and evidence.

The GC log is the flight recorder. At the default `info` level `-Xlog:gc` writes one line per collection and `-Xlog:gc*` about a dozen per pause [Doc: JEP 271](https://openjdk.org/jeps/271) [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java), and after an incident it is the only witness that saw every pause.

```mermaid
flowchart LR
    G["1. Goals<br/>p99 pause? throughput?<br/>memory budget?"] --> S["2. Size the memory<br/>heap from the limit,<br/>headroom for non-heap"]
    S --> C["3. Collector<br/>default first,<br/>change only for a goal"]
    C --> M["4. Measure<br/>GC log under<br/>production-like load"]
    M -->|"goal met"| D["Keep the flags<br/>you can explain"]
    M -->|"goal missed"| O["5. Change one thing:<br/>heap size, pause goal,<br/>or collector"]
    O --> M
```

What to notice: flags come last, one at a time, and every change goes through a measurement. The GC Tuning Guide gives the same order: use the default selections "before using the more detailed controls", do not choose a maximum heap "unless you know that you need a heap greater than the default", and set a pause goal only if the throughput goal is met but pauses are too long [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html). In a container, the second step is never optional, because the default heap is sized for a machine the process does not own.

### How it actually works

**The three goals as flags.** The pause-time goal is `-XX:MaxGCPauseMillis`, "a soft goal", by default 200 ms for G1, while "the other generational collectors do not use a pause time goal by default" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). The collector tracks a weighted average and variance of its pauses and treats the goal as missed when the average plus the variance exceeds it [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html). G1 meets the goal mainly by sizing the young generation, which is why fixing the young size with `-Xmn` or `-XX:NewRatio` "practically disables pause-time control" ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html). The throughput goal is `-XX:GCTimeRatio=<n>`, which sets the target share of time in collection to 1/(1+n); when the goal is missed, the collector grows the heap so that collections come less often [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html). Its default is 99 (1%) for Parallel [Doc: GC Tuning Guide 25, Parallel Collector](https://docs.oracle.com/en/java/javase/25/gctuning/parallel-collector1.html), and G1 lowers it to 12, "about 8%" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html), because "the heap might be expanded too aggressively" otherwise [Src: HotSpot jdk-25-ga, g1Arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1Arguments.cpp) [Lab: TuningDefaultsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/TuningDefaultsTest.java). Footprint is the third pressure: with both goals met, the collector shrinks the heap "until one of the goals (invariably the throughput goal) can't be met" [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html). ZGC has no pause goal at all; its one important knob is the maximum heap, which must hold the live set plus enough "headroom in the heap to allow allocations to be serviced while the GC is running" ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)) [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html).

**How the JVM sizes the heap when nobody tells it.** The starting point is the memory "available to the JVM process": "the minimum of the machine's physical memory and any constraints set by the environment (e.g. container)", capped at 128 GB by default, or the value of `-XX:MaxRAM` if set [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). On Linux the container limit comes from the cgroup: HotSpot's `os::physical_memory()` returns the container's memory limit when the process is containerized and one is set [Src: HotSpot jdk-25-ga, os_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/os_linux.cpp). That detection is `-XX:+UseContainerSupport`, on by default, and `-Xlog:os+container=trace` shows what the JVM read [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java) [Lab: HeapSizingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/HeapSizingTest.java). From that number, `Arguments::set_heap_size` computes the maximum heap in three bands [Src: HotSpot jdk-25-ga, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/arguments.cpp):

1. If half the memory (`-XX:MinRAMPercentage`, default 50) is less than a small heap, about 125 MB, the heap is that half.
2. Otherwise the heap is a quarter of the memory (`-XX:MaxRAMPercentage`, default 25), but never less than that small heap.
3. The initial heap is `-XX:InitialRAMPercentage` of the memory, default 1.5625%.

The man page states the three percentages and calls a small heap "approximately 125 MB" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). In the lab, with `-XX:MaxRAM` standing in for a container limit (this container is not resized, and the man page defines both as the memory available to the process), 2 GB gives a 512 MB maximum heap and a 32 MB initial heap, `-XX:MaxRAMPercentage=75` gives 1536 MB, 200 MB gives 100 MB, and 300 MB gives the 125 MB floor; the `HeapErgonomics` model below predicts all six sizes the test tries, within the JVM's alignment rounding [Lab: HeapSizingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/HeapSizingTest.java). `-Xmx` (an alias of `-XX:MaxHeapSize`) and `-Xms` replace the computed values; with `-Xmx300m` and `-XX:MaxRAMPercentage=75` both present, the heap is 300 MB, flagged `{command line}` [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java) [Lab: HeapSizingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/HeapSizingTest.java). Between `-Xms` and `-Xmx` the heap grows and shrinks at each collection to keep the free share between `-XX:MinHeapFreeRatio` (40%) and `-XX:MaxHeapFreeRatio` (70%), as the Tuning Guide describes it for Serial [Doc: GC Tuning Guide 25, Factors Affecting Garbage Collection Performance](https://docs.oracle.com/en/java/javase/25/gctuning/factors-affecting-garbage-collection-performance.html).

**The memory budget beyond the heap.** The heap is one of several areas the process commits ([08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory) maps them all). For a 2 GB container, the man page gives these limits and defaults; the rows without a number have none by default, which is exactly why they need headroom:

| Area | Flag | Default in Java 25 | In a 2 GB container |
|---|---|---|---|
| Java heap | `-XX:MaxRAMPercentage`, `-Xmx` | 25% of available memory [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) | 512 MB by default, 1536 MB at 75% [Lab: HeapSizingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/HeapSizingTest.java) |
| Thread stacks | `-Xss` | 1024 KB per thread on Linux/x64, 2048 KB on Linux/AArch64 [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java) | 200 platform threads reserve 200 MB on Linux/x64 |
| Metaspace | `-XX:MaxMetaspaceSize` | "the size isn't limited" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) | grows with loaded classes ([08 §5](08-jvm-memory-and-class-loading.md#5-class-loaders-delegation-identity-custom-loaders-and-leaks)) |
| Code cache | `-XX:ReservedCodeCacheSize` | 240 MB maximum (48 MB without tiered compilation) [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java) | up to 240 MB |
| Direct buffers | `-XX:MaxDirectMemorySize` | "the JVM chooses the size … automatically" [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java) | whatever NIO and network libraries allocate |
| GC data structures | (follow the heap and collector) | no flag | card tables and remembered sets ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers), [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)) |

A heap at 75% of a 2 GB limit leaves 512 MB for everything below the first row; a heap at 100% leaves nothing. The way to measure the non-heap side of a real service is Native Memory Tracking, which is [10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s; how a pod's limit and request are set is [49](49-containers-kubernetes-and-aws.md)'s.

**Committed is not resident.** The JVM reserves the whole `-Xmx` range at start-up, commits `-Xms` of it [Doc: GC Tuning Guide 25, Factors Affecting Garbage Collection Performance](https://docs.oracle.com/en/java/javase/25/gctuning/factors-affecting-garbage-collection-performance.html), and the operating system backs committed pages with physical memory only when they are first touched. `-XX:+AlwaysPreTouch`, off by default, touches "every page on the Java heap" before the application gets it [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). In the lab, a G1 JVM with `-Xms256m -Xmx256m` had a resident set under 128 MB at the start of `main`, and at least 256 MB with `-XX:+AlwaysPreTouch` [Lab: TuningDefaultsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/TuningDefaultsTest.java). That has two consequences. A heap that does not fit the container is discovered at start-up with pre-touch, and at the first peak without it. And the Tuning Guide recommends `-Xms` equal to `-Xmx` plus pre-touch for G1 and ZGC when committing and uncommitting memory shows up as pause time [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html) [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html), at the price of a slower start and a footprint that never shrinks.

**GC threads follow the CPUs the JVM sees.** Without `-XX:ParallelGCThreads`, HotSpot uses one stop-the-world worker per processor up to 8, then five eighths of each processor beyond 8; G1 sets `-XX:ConcGCThreads` to about a quarter of that, at least one [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Src: HotSpot jdk-25-ga, workerPolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/workerPolicy.cpp) [Src: HotSpot jdk-25-ga, g1Arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1Arguments.cpp). The processor count is the container's CPU limit when container support finds one, or `-XX:ActiveProcessorCount`, which the man page suggests for "partitioning CPU resources when running multiple Java processes in docker containers" [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). In the lab, 2, 4, 8, 16 and 32 processors gave 2, 4, 8, 13 and 23 parallel threads and 1, 1, 2, 3 and 6 concurrent ones, as the `GcThreadErgonomics` model predicts [Lab: GcThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcThreadsTest.java). G1 also caps the threads used in each pause by heap size, one per `-XX:HeapSizePerGCThread` of heap [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html).

**Unified logging: one syntax for every GC message.** Since Java 9, GC logging is written through the JVM's unified logging framework [Doc: JEP 158](https://openjdk.org/jeps/158) [Doc: JEP 271](https://openjdk.org/jeps/271). Every message carries a level and a set of tags, and `-Xlog` selects them with `[tag-selection][:[output][:[decorators][:output-options]]]` [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework):

- **Tag selection.** `gc` matches messages tagged exactly `gc`; `gc*` matches every tag set that contains `gc`; `gc+age=debug` matches the set `gc,age` at debug level. JEP 271's rule is that `-Xlog:gc` prints "one line per GC", like the old `-XX:+PrintGC` [Deprecated since Java 9 — use -Xlog:gc] [Doc: JEP 271](https://openjdk.org/jeps/271) [Src: HotSpot jdk-9+181, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-9+181/hotspot/src/share/vm/runtime/arguments.cpp). In the lab, `-Xlog:gc` printed only `[gc]` lines, while `-Xlog:gc*` added `gc,heap` (regions per space), `gc,phases` (each phase of the pause), `gc,metaspace` and `gc,cpu` (`User=… Sys=… Real=…`) lines to every pause [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java).
- **Output.** `stdout`, `stderr` or `file=<name>`, where `%p`, `%t` and `%hn` in the name expand to the process id, start time and host name [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework).
- **Decorators.** The prefix of each line; the default is `uptime,level,tags`, and `time` adds an ISO-8601 wall-clock time [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework) [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java). Uptime aligns the log with the JVM's life; wall-clock time aligns it with request logs and traces, so production configurations want both.
- **Output options: rotation.** File output rotates "by default with up to 5 rotated files of target size 20 MB"; `filecount` and `filesize` change that, and `filecount=0` turns rotation off [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework). In the lab, `filecount=3,filesize=64k` left exactly `gc.log` plus `gc.log.0` to `gc.log.2`, with the oldest lines gone. At start-up, an existing `gc.log` was kept as `gc.log.0`, while with `filecount=0` the second start overwrote the first run's log [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java) [Src: HotSpot jdk-25-ga, logFileOutput.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/logging/logFileOutput.cpp).
- **At run time.** `jcmd <pid> VM.log` accepts "everything that can be specified on the command line", so GC logging can be switched on in a running JVM without a restart; `-Xlog:async` moves file writes off the logging threads [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework).

The old flags map onto the new syntax; the man page's conversion table gives, among others, `PrintGCDetails` [Deprecated since Java 9 — use -Xlog:gc*] → `-Xlog:gc*`, `PrintTenuringDistribution` → `-Xlog:gc+age*=debug`, `PrintGCApplicationStoppedTime` → `-Xlog:safepoint`, and rotation "handled by the framework" [Doc: java 25 man page, Convert GC Logging Flags to Xlog](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#convert-gc-logging-flags-to-xlog). JDK 25 still accepts three of the old flags with a warning and translates them (`-XX:+PrintGC`, `-XX:+PrintGCDetails`, `-Xloggc:<file>`); the rest stop the JVM before `main` [Src: HotSpot jdk-25-ga, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/arguments.cpp) [Src: HotSpot jdk-9+181, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-9+181/hotspot/src/share/vm/runtime/arguments.cpp) [Lab: LegacyGcFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/LegacyGcFlagsTest.java).

**Reading a pause line.** HotSpot prints a pause line when the pause ends: the title, the cause in parentheses, the heap used before and after and the heap capacity in whole megabytes, and the duration in milliseconds [Src: HotSpot jdk-25-ga, gcTraceTime.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcTraceTime.cpp). One line from the lab run, with `-Xlog:gc:stdout:time,uptime,level,tags` (2026-12-08, JDK 25.0.5.1; times and sizes vary by run) [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java):

```text
[2026-12-08T23:06:24.611+0000][0.063s][info][gc] GC(1) Pause Young (Normal) (G1 Evacuation Pause) 57M->17M(128M) 4.833ms
 └── time ─────────────────┘ └uptime┘└level┘└tag┘ └id┘ └ title and kind ┘ └ cause ───────────┘ └before→after(capacity)┘ └duration┘
```

- **time / uptime**: when the line was written, that is, the end of the pause.
- **GC(1)**: the collection's id. Young pauses get a new id each; a concurrent cycle gets one id, and its `Pause Remark` and `Pause Cleanup` lines carry it, so ids are not in time order when young pauses interleave with marking ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)) [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java).
- **Pause Young (Normal)**: the kind of collection; `Concurrent Start`, `Prepare Mixed`, `Mixed`, `Remark`, `Cleanup` and `Full` are the others under G1 (§5).
- **(G1 Evacuation Pause)**: the cause: eden full. Others say `G1 Humongous Allocation`, `System.gc()`, `Metadata GC Threshold`.
- **57M->17M(128M)**: heap used before and after the pause, and the heap's capacity at that moment, which moves between `-Xms` and `-Xmx`. The values are truncated to whole megabytes [Src: HotSpot jdk-25-ga, gcTraceTime.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcTraceTime.cpp).
- **4.833ms**: how long the pause took, measured by the JVM from its start to its end. It does not include the time threads needed to reach the safepoint before it ([§9](#9-safepoints-and-time-to-safepoint)).

Four numbers come out of consecutive lines; [Exercise 09.1](#ex09-1) computes them for a whole log:

1. **Allocation rate**: the heap used before pause n+1 minus the heap used after pause n, divided by the time between them. In the same lab run, `GC(0)` ended at 0.042 s with 7 MB used and `GC(1)` started at about 0.058 s with 57 MB, so the toy workload allocated about 50 MB in 16 ms.
2. **Promotion and old-generation growth**: the heap used after successive young pauses. A floor that keeps rising (7, 17, 29, 40 MB in that run, where the cache was being built) is the live set plus promoted objects; [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections) explains why a rising floor leads to a full collection.
3. **GC overhead**: the sum of pause durations over the elapsed time, to compare with the `GCTimeRatio` goal.
4. **Pause percentiles**: p50, p99 and the maximum of the durations, to compare with the pause goal and the service's latency objective ([44](44-observability-logging-metrics-slos.md) covers percentiles).

Inside the process, the same totals are available as each `GarbageCollectorMXBean`'s collection count and time ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one) reads their names), which metrics libraries export, and as JDK Flight Recorder events such as `jdk.GarbageCollection` and `jdk.GCHeapSummary`, enabled in the JDK's default recording settings [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc). `jstat -gcutil <pid>` prints a summary of the heap spaces and collection times [Doc: jstat 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jstat.html), and `jcmd <pid> GC.heap_info` prints the heap of a running JVM [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html); [10 § 5](10-jvm-performance-and-troubleshooting.md#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo) teaches the tools.

### Code

The approach: the sizing rules are arithmetic, so the lab writes them down as two small models and checks them against what child JVMs print with `-XX:+PrintFlagsFinal`; a capacity plan or a container-sizing review can then compute the heap and thread counts a given limit will produce before anything is deployed.

1. Take the memory the JVM will see (the container limit) and compute half of it; if that is below a small heap, it is the answer.
2. Otherwise take a quarter of it, with the small heap as the floor.
3. For GC threads, keep every processor up to 8 and five eighths of each one beyond.
4. For G1's marking threads, take about a quarter of the parallel threads, at least one.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/s08/HeapErgonomics.java
public final class HeapErgonomics {

    private static final long MB = 1024 * 1024;

    // -XX:MaxRAMPercentage, -XX:MinRAMPercentage and -XX:InitialRAMPercentage defaults (java man page, JDK 25).
    public static final double MAX_RAM_PERCENTAGE = 25.0;
    public static final double MIN_RAM_PERCENTAGE = 50.0;
    public static final double INITIAL_RAM_PERCENTAGE = 1.5625;

    // The built-in MaxHeapSize default, "a small heap ... of approximately 125 MB" on a 64-bit JVM.
    public static final long SMALL_HEAP_BYTES = 125 * MB;

    // Small memory: MinRAMPercentage of it. Otherwise MaxRAMPercentage of it, but never less than a small heap.
    public static long defaultMaxHeap(long availableBytes, double maxRamPercentage, double minRamPercentage) {
        long smallMemoryHeap = percentOf(availableBytes, minRamPercentage);
        if (smallMemoryHeap < SMALL_HEAP_BYTES) {
            return smallMemoryHeap;
        }
        return Math.max(percentOf(availableBytes, maxRamPercentage), SMALL_HEAP_BYTES);
    }

    public static long defaultInitialHeap(long availableBytes) {
        return percentOf(availableBytes, INITIAL_RAM_PERCENTAGE);
    }
}
```

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/s08/GcThreadErgonomics.java
    // All processors up to 8, then five eighths of each processor beyond 8 (x86-64 and AArch64 Linux).
    public static int parallelGcThreads(int processors) {
        if (processors <= SWITCH_POINT) {
            return processors;
        }
        return SWITCH_POINT + (processors - SWITCH_POINT) * 5 / 8;
    }

    // G1's concurrent marking threads: about a quarter of the parallel threads, at least one.
    public static int g1ConcGcThreads(int parallelGcThreads) {
        return Math.max((parallelGcThreads + 2) / 4, 1);
    }
```

The checks start a child JVM per configuration, with `-XX:MaxRAM` or `-XX:ActiveProcessorCount` standing in for the container's limits, and read the flags back through the `PrintedFlags` helper; the model and the JVM agree for every case in [HeapSizingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/HeapSizingTest.java) and [GcThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcThreadsTest.java):

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/s08/HeapSizingTest.java
    @ParameterizedTest(name = "MaxRAM={0}m")
    @ValueSource(longs = {200, 300, 400, 1024, 2048, 8192})
    @DisplayName("M09 §8 · HeapErgonomics predicts the JVM's default maximum and initial heap")
    void model_matchesTheJvm(long maxRamMb) throws Exception {
        var printed = flags("-XX:+UseG1GC", "-XX:MaxRAM=" + maxRamMb + "m");
        long maxHeap = HeapErgonomics.defaultMaxHeap(maxRamMb * MB);
        long initialHeap = HeapErgonomics.defaultInitialHeap(maxRamMb * MB);

        assertThat(bytes(printed, "MaxHeapSize")).isBetween(maxHeap, maxHeap + ALIGNMENT_SLACK);
        // The initial heap is never below MinHeapSize (8 MB in these runs), however little memory there is.
        long expectedInitial = Math.max(initialHeap, bytes(printed, "MinHeapSize"));
        assertThat(bytes(printed, "InitialHeapSize")).isBetween(expectedInitial, expectedInitial + ALIGNMENT_SLACK);
    }
```

Later tests in this module read GC logs through one shared matcher for the pause line described above. Approach: anchor on the `GC(<id>) Pause` text and the `before->after(capacity) duration` tail, so the same pattern works with any decorators.

1. Find `GC(<id>) Pause <title>` followed by `<before>M-><after>M(<capacity>M) <duration>ms` at the end of the line.
2. Read the uptime decorator if the line has one.
3. Return nothing for every other line, so a whole log can be streamed through it.

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/support/GcLogLines.java
public final class GcLogLines {

    private static final Pattern PAUSE =
            Pattern.compile("GC\\((\\d+)\\) (Pause .+?) (\\d+)M->(\\d+)M\\((\\d+)M\\) (\\d+\\.\\d+)ms$");
    private static final Pattern UPTIME = Pattern.compile("\\[(\\d+\\.\\d+)s]");

    // uptimeSeconds is -1 when the line has no uptime decorator.
    public record Pause(
            double uptimeSeconds,
            int gcId,
            String title,
            long beforeMb,
            long afterMb,
            long capacityMb,
            double millis) {}

    public static Optional<Pause> parse(String line) {
        Matcher pause = PAUSE.matcher(line);
        if (!pause.find()) {
            return Optional.empty();
        }
        return Optional.of(new Pause(
                uptime(line),
                Integer.parseInt(pause.group(1)),
                pause.group(2),
                Long.parseLong(pause.group(3)),
                Long.parseLong(pause.group(4)),
                Long.parseLong(pause.group(5)),
                Double.parseDouble(pause.group(6))));
    }
}
```

In the lab, every line of a G1 run that contains ` Pause ` parses, every young pause frees memory, and no value exceeds the capacity [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java).

A production configuration that keeps a week of GC history on disk, in bounded space, with both clocks on every line (each flag is from the man page [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework); the percentages are this section's rule, not a default):

```bash
java -XX:MaxRAMPercentage=75 \
     -Xlog:gc*,safepoint:file=/var/log/app/gc-%p.log:time,uptime,level,tags:filecount=10,filesize=20m \
     -jar app.jar
# Inspect or change a running JVM without a restart:
jcmd <pid> VM.flags                                   # the flags in force, including ergonomic ones
jcmd <pid> VM.log output=/var/log/app/gc-extra.log what=gc+age=debug
java -XX:MaxRAM=2g -XX:+PrintFlagsFinal -version | grep -E ' (MaxHeapSize|ParallelGCThreads|ConcGCThreads) '
```

The last line is the cheap capacity check: it prints what a JVM would choose for a 2 GB limit without starting the service [Lab: HeapSizingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/HeapSizingTest.java) [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html).

### Failure modes and operations

- **`-Xmx` equal to the container limit.** Heap plus non-heap memory then exceeds the limit as soon as the heap grows to its maximum, and the kernel kills the process: Kubernetes reports `OOMKilled` with exit code 137 [Doc: Kubernetes docs, Assign Memory Resources](https://kubernetes.io/docs/tasks/configure-pod-container/assign-memory-resource/). No `OutOfMemoryError` is thrown, so `-XX:+HeapDumpOnOutOfMemoryError` writes nothing; it applies only to Java heap exhaustion [Doc: java 25 man page, advanced serviceability options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-serviceability-options-for-java). Because pages become resident only when touched, the kill comes at the first peak that grows the heap, not at start-up [Lab: TuningDefaultsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/TuningDefaultsTest.java). The callout below is this incident; [10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking) separates it from a Java `OutOfMemoryError` in diagnosis.
- **The default heap in a container.** Without flags the heap is a quarter of the limit, so a 2 GB pod runs a 512 MB heap and collects far more often than it needs to [Lab: HeapSizingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/HeapSizingTest.java). Under load the young collections multiply with the allocation rate, and a live set that would fit in 1.5 GB ends in `OutOfMemoryError` at 512 MB. Evidence: a log where the capacity in `before->after(capacity)` sits at the computed maximum and the heap used after each pause stays close to it.
- **GC threads beyond the CPU limit.** GC thread counts follow the processors the JVM sees. When container support cannot read a CPU limit, or `-XX:ParallelGCThreads` is copied from a large VM, a pod limited to two CPUs can start many more GC workers than it can run at once [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) [Lab: GcThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcThreadsTest.java). The CPU quota throttles them, and pause times stretch. Evidence: `Real=` well above `User=` divided by the worker count in the `gc,cpu` lines, and `jcmd <pid> VM.flags` showing the thread counts in force; the pod side (CPU limits and throttling) is [49](49-containers-kubernetes-and-aws.md)'s.
- **Flags copied from another JVM version.** Java 8 logging flags stop a Java 25 JVM at start-up (`Unrecognized VM option`); three still start with a deprecation warning that names their replacement [Lab: LegacyGcFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/LegacyGcFlagsTest.java). Flags that do start can be worse than ones that fail: a fixed young size from a Parallel or CMS script silently disables G1's pause control ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)). A base-image upgrade is a change to load-test like a release.
- **No GC log when the incident happens.** Without a log, a latency spike cannot be attributed to GC or ruled out; turning logging on afterwards captures only the next incident. Unified logging is designed to stay on: `-Xlog:gc` writes one line per collection [Doc: JEP 271](https://openjdk.org/jeps/271), rotation bounds the disk it uses, and `-Xlog:async` keeps file writes off the logging threads [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework). [Q09.25](#q09-25) shows what the log proves.
- **Logs lost on restart.** A file output with `filecount=0` is overwritten when the JVM starts again, which is exactly when the log of a crash or an OOM kill was needed [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java). In a container, a log file inside the container's own filesystem disappears with the container: write it to a mounted volume, or to stdout for the platform's log collector.
- **Configuration and deployment.** Heap size, collector, goals and thread counts are start-up flags; changing them is a restart, so roll them out like code, one change per release, with the GC log compared before and after. `jcmd <pid> VM.flags` shows the values a running JVM actually uses, including the ergonomic ones [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). Flags can also arrive from outside the start script: the launcher prepends `JDK_JAVA_OPTIONS` to the command line and, when it is set, "prints a message to stderr as a reminder" [Doc: java 25 man page, Using the JDK_JAVA_OPTIONS Launcher Environment Variable](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#using-the-jdk_java_options-launcher-environment-variable), so a base image can change GC settings without any change to the service.

> [!IMPORTANT]
> **Production scenario: the pod killed with a heap that "fits".** *As the interviewer frames it:* "Our search service runs in pods with a 4 GiB memory limit. After a round of `OutOfMemoryError`s, someone set `-Xmx4g` so the heap would match the pod. Since then the pods restart a few times a week, always at peak. `kubectl describe pod` shows `Last State: Terminated, Reason: OOMKilled, Exit Code: 137`. There is no `OutOfMemoryError` in the application log and no heap dump, although `-XX:+HeapDumpOnOutOfMemoryError` is set."
> **Reasoning.** Exit code 137 with reason `OOMKilled` means the container exceeded its memory limit and was terminated from outside the JVM [Doc: Kubernetes docs, Assign Memory Resources](https://kubernetes.io/docs/tasks/configure-pod-container/assign-memory-resource/). The JVM did not run out of heap, which is why there is no `OutOfMemoryError` and no heap dump: the dump flag applies only to Java heap exhaustion [Doc: java 25 man page, advanced serviceability options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-serviceability-options-for-java). The process as a whole outgrew the limit: a 4 GiB heap plus the stacks of a few hundred threads (1 MB each on Linux/x64), Metaspace (unlimited by default), up to 240 MB of code cache, direct buffers from the network library, and the collector's own tables [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java). It happens only at peak because heap pages become resident when they are first used, so the total crosses the limit only when the heap grows to its maximum [Lab: TuningDefaultsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/TuningDefaultsTest.java). The fix is a heap sized from the limit with headroom: remove `-Xmx`, set `-XX:MaxRAMPercentage=75` (or a fixed `-Xmx` near 3 GiB), and measure the non-heap areas under load with Native Memory Tracking ([10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)) before deciding the percentage. The original `OutOfMemoryError`s were a separate problem, a live set or a leak larger than the heap, and need a heap dump and [Q09.24](#q09-24)'s reasoning, not a bigger number. Prevention: add `-XX:+AlwaysPreTouch` in a staging run, so an oversized heap fails at start-up instead of at peak, and alert on container restarts with reason `OOMKilled` as well as on Java errors. A pause that outlasts a distributed lock's lease is a different GC incident, covered in [Q09.25](#q09-25).

> [!NOTE]
> **Version notes.** Java 8: GC logging uses `-XX:+PrintGC`, `-XX:+PrintGCDetails`, `-XX:+PrintGCDateStamps`, `-Xloggc:<file>` and the rotation flags `UseGCLogFileRotation`, `NumberOfGCLogFiles` and `GCLogFileSize` [Doc: java 25 man page, Convert GC Logging Flags to Xlog](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#convert-gc-logging-flags-to-xlog). Java 8u191: the container detection and the `-XX:*RAMPercentage` flags are backported from Java 10 [Doc: JDK 8u191 release notes](https://www.oracle.com/java/technologies/javase/8u191-relnotes.html). Java 9: unified logging and `-Xlog` [Final since Java 9, JEP 158] [Doc: JEP 158](https://openjdk.org/jeps/158), with GC logging reimplemented on it [Doc: JEP 271](https://openjdk.org/jeps/271); `-XX:+PrintGCDetails` and `-Xloggc` [Deprecated since Java 9 — use -Xlog:gc* and -Xlog:gc:<file>] [Src: HotSpot jdk-9+181, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-9+181/hotspot/src/share/vm/runtime/arguments.cpp). Java 10: the JVM detects the container's CPU and memory limits (JDK-8146115, `-XX:-UseContainerSupport` to disable it, `-XX:ActiveProcessorCount` to override), and `-XX:InitialRAMPercentage`, `-XX:MaxRAMPercentage` and `-XX:MinRAMPercentage` replace the `*RAMFraction` flags (JDK-8186248) [Doc: JDK 10 release notes](https://www.oracle.com/java/technologies/javase/10-relnote-issues.html). Java 25 (default): `-XX:+PrintGC`, `-XX:+PrintGCDetails` and `-Xloggc` start with a warning and are translated; `PrintGCDateStamps`, `PrintTenuringDistribution`, `UseGCLogFileRotation`, `MaxRAMFraction` and `UseCGroupMemoryLimitForHeap` are unrecognized and the JVM exits [Lab: LegacyGcFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/LegacyGcFlagsTest.java).

> [!WARNING]
> **Legacy / deprecated.** `-XX:+PrintGC` [Deprecated since Java 9 — use -Xlog:gc], `-XX:+PrintGCDetails` [Deprecated since Java 9 — use -Xlog:gc*] and `-Xloggc:<file>` [Deprecated since Java 9 — use -Xlog:gc:<file>] still work in Java 25, each with a warning such as `-XX:+PrintGCDetails is deprecated. Will use -Xlog:gc* instead.` [Src: HotSpot jdk-25-ga, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/arguments.cpp) [Src: HotSpot jdk-9+181, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-9+181/hotspot/src/share/vm/runtime/arguments.cpp) [Lab: LegacyGcFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/LegacyGcFlagsTest.java). The old format cannot be produced any more; JEP 271 did not aim to keep old log parsers working [Doc: JEP 271](https://openjdk.org/jeps/271). Migration path: replace each flag with its `-Xlog` form from the man page's conversion table, put rotation and decorators in the same `-Xlog` option, delete flags the table marks "Not Applicable", and update any log-parsing tool or dashboard to the unified format.

### Best practices and anti-patterns

- Do size the heap from the container limit with `-XX:MaxRAMPercentage` and leave headroom for non-heap memory, because the JVM reads the limit itself [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) and the same image then fits any pod size. Pick the percentage from measured non-heap usage (Native Memory Tracking, [10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)), not from a blog post.
- Do not set `-Xmx` to the container limit, because thread stacks, Metaspace, the code cache and direct buffers live outside the heap and the kernel kills the whole process when the sum crosses the limit [Doc: Kubernetes docs, Assign Memory Resources](https://kubernetes.io/docs/tasks/configure-pod-container/assign-memory-resource/).
- Do start from the collector's defaults and set only the heap size and, for G1, the pause goal, because the Tuning Guide's own recommendation for G1 is exactly that, and moving from another collector starts by "removing all options that affect garbage collection" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
- Do change one flag at a time and compare GC logs from the same load before and after, because the goals compete (a lower pause goal costs throughput, a smaller heap costs both) and two changes at once cannot be told apart [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html).
- Do run every production JVM with `-Xlog:gc*` to a rotated file (or stdout collected by the platform) with `time` and `uptime` decorators, because a log turned on after an incident cannot explain it, and both clocks are needed to line pauses up with request latencies [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework).
- Do set `-Xms` equal to `-Xmx` with `-XX:+AlwaysPreTouch` for latency-sensitive services that own their memory, because heap growth and first-touch page faults then happen at start-up, not in pauses [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html) [Lab: TuningDefaultsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/TuningDefaultsTest.java). Skip it where footprint matters more than tail latency, because the heap then never shrinks.
- Do check what the JVM will choose before deploying, with `-XX:MaxRAM=<limit> -XX:+PrintFlagsFinal -version` or `jcmd <pid> VM.flags` on a running pod, because ergonomic values depend on limits that differ between a laptop and a pod [Lab: HeapSizingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/HeapSizingTest.java) [Lab: GcThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcThreadsTest.java).
- **Security:** treat heap dumps as secrets: a heap dump is a copy of the Java heap [Doc: java 25 man page, advanced serviceability options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-serviceability-options-for-java), so it holds whatever the objects held (tokens, passwords, personal data in request objects). Write `-XX:HeapDumpPath` to a volume with restricted access, and never attach a dump to a ticket. Bound GC log files with `filecount` and `filesize`, because a log that can grow without limit can fill the disk the service needs [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework) [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java).
- Do not keep a flag nobody can explain, because flags outlive the JVM version they were written for: Java 8 logging flags stop a Java 25 JVM at start-up [Lab: LegacyGcFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/LegacyGcFlagsTest.java), and a leftover young-size flag disables G1's pause control.

### Misconceptions and traps

- *"More flags means a better-tuned JVM."* Each collector's ergonomics already adapt the young size, the heap and the thread counts to the goals, and several classic flags override exactly that adaptation; the Tuning Guide's advice for G1 is the defaults plus a pause goal and a heap size [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html). Once true, in part: until Java 8 the default server collector was Parallel, which has no pause goal by default, and the JVM did not read container limits, so start scripts set sizes by hand. Now: G1 is the default [Doc: JEP 248](https://openjdk.org/jeps/248), and the container limit drives the defaults [Doc: JDK 10 release notes](https://www.oracle.com/java/technologies/javase/10-relnote-issues.html). The myth lives on in start scripts copied between projects.
- *"Set `-Xmx` to the container's memory limit."* The limit applies to the whole process, and the heap is only part of it; the kernel kills the process with exit code 137 when the total crosses the limit [Doc: Kubernetes docs, Assign Memory Resources](https://kubernetes.io/docs/tasks/configure-pod-container/assign-memory-resource/). The myth comes from the VM era, when the heap was sized against a whole machine the process had to itself.
- *"The JVM ignores the container and sizes the heap from the host's memory."* Once true: until Java 10 (and 8u191), the JVM read the host's memory and CPU count. Now: container support is on by default and the heap is a percentage of the container limit [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java) [Doc: JDK 8u191 release notes](https://www.oracle.com/java/technologies/javase/8u191-relnotes.html) [Src: HotSpot jdk-25-ga, os_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/os_linux.cpp). The myth survives from incidents on Java 8 images older than 8u191.
- *"GC logging is too expensive for production."* `-Xlog:gc` writes one line per collection [Doc: JEP 271](https://openjdk.org/jeps/271), and even `-Xlog:gc*` adds about a dozen lines per pause [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java); file writes can be made asynchronous with `-Xlog:async` [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework). The myth comes from debug and trace levels, which are verbose (`gc*=debug` filled four 64 KB files in one short lab run), and from Java 8, where a log file without rotation grew until the disk was full.
- *"A lower `MaxGCPauseMillis` makes everything faster."* It is a soft goal that G1 meets by shrinking the young generation, so collections come more often, more objects are copied before they die, and total GC time rises; in the lab, a 1 ms goal multiplied young pauses ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)) [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java). The man page warns that the goal "doesn't adapt to your heap size" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). The myth comes from reading the flag as a guarantee rather than a trade against throughput.
- *"The pause in the GC log is how long the application stopped."* The duration on the pause line is measured from the pause's start, after every thread has reached the safepoint; the time spent getting there is not in it, and other operations stop the application too. `-Xlog:safepoint` (the replacement of `PrintGCApplicationStoppedTime`) shows the full stop [Doc: java 25 man page, Convert GC Logging Flags to Xlog](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#convert-gc-logging-flags-to-xlog); [§9](#9-safepoints-and-time-to-safepoint) explains the gap. The confusion comes from Java 8 logs, where "Total time for which application threads were stopped" lines sat next to the GC lines.

Questions that drill this section: [Q09.15](#q09-15), [Q09.23](#q09-23), [Q09.24](#q09-24), [Q09.25](#q09-25), [Q09.26](#q09-26); [Exercise 09.1](#ex09-1) builds the log summarizer.

## 9. Safepoints and time-to-safepoint
<!-- ledger: architect-md-04-05 -->
### The problem it solves

A pricing service runs on G1 with a GC log, and its dashboards show p99 latency jumping from 40 ms to over a second a few times an hour. The team lines the spikes up with the GC log and finds nothing to blame: the pauses at those moments are 3 to 5 ms. Yet every request in flight stalled at the same instant, as if the whole JVM had stopped. It had. The collector's pause was short; getting every thread to stop so that the pause could begin took almost two seconds, and the GC log does not record that part.

The lab reproduces it. One thread runs a tight `int`-indexed loop compiled without safepoint polls, and another calls `System.gc()`. G1 logs `Pause Full (System.gc()) 3M->1M(10M) 5.619ms`, while the safepoint log for the same pause says `Reaching safepoint: 2023289063 ns` and `Total: 2028976854 ns`, and `System.gc()` returned after 2,029 ms (one run, 2026-12-09) [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java). The pause users feel is the time to stop everyone plus the operation, and only the second half is in the GC log. Garbage collection is not even the only thing that stops the world: in the lab, `Thread.getAllStackTraces()` and `ThreadMXBean.findDeadlockedThreads()` each stop every thread too [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java), so a monitoring agent that collects thread dumps every few seconds adds pauses no GC log will ever show.

### Mental model

Think of a referee who needs to review a goal on video. The whistle goes, and every player must stop where they stand before the review can begin. Most players hear it within a step or two. One player wearing headphones keeps sprinting to the far end of the field, and the review cannot start until that player notices and stops. The crowd waits for the whole thing: the run of the player who did not hear, plus the review. The match report lists only how long the review took.

In the JVM, the review is a **VM operation** (a piece of work the JVM runs on behalf of the collector, a thread dump, a class redefinition and so on), the referee is the **VM thread** that runs it, and the moment every Java thread has stopped at a known point is a **safepoint**. The whistle is a flag each thread checks at **polls**, small checks the interpreter and the JIT compilers place at method returns and loop back-edges. The player with headphones is a thread in a loop the JIT compiled without a poll. **Time-to-safepoint (TTSP)** is the time from the whistle to the last player stopping.

```mermaid
sequenceDiagram
    participant VM as VM thread
    participant T1 as Thread A (polls often)
    participant T2 as Thread B (loop without a poll)
    VM->>VM: operation requested (e.g. a GC)
    VM->>T1: arm the poll
    VM->>T2: arm the poll
    T1-->>VM: next poll: blocks (stopped)
    Note over T2: keeps running until the loop ends
    T2-->>VM: first poll after the loop: blocks
    Note over VM: all stopped, time-to-safepoint ends
    VM->>VM: run the operation (At safepoint)
    VM->>T1: resume
    VM->>T2: resume
```

What to notice: Thread A is stopped and idle for the whole time Thread B takes to arrive, so one slow thread turns into a stop of the whole application. The GC log measures only the "run the operation" step; `-Xlog:safepoint` measures the whole sequence.

### How it actually works

**What a safepoint guarantees.** HotSpot's safepoint code describes the synchronized state as "All Java threads are running in native, blocked in OS or stopped at safepoint. VM thread and any NonJavaThread may be running" [Src: HotSpot jdk-25-ga, safepoint.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.hpp). In that state no Java code can change an object reference or a stack frame, and every compiled frame is stopped at a point whose oop map says where its references are ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)). That is what a stop-the-world collector needs to scan roots and move objects, and it is also what a thread dump needs to walk stacks that are not changing underneath it.

**What runs at a safepoint.** Each operation that needs one is a VM operation with a name, and the names are the ones `-Xlog:safepoint` prints. The JDK 25 list includes each collector's pauses (`SerialCollectForAllocation`, `ParallelGCCollect`, `G1CollectForAllocation`, `G1CollectFull`, `G1PauseRemark`, `G1PauseCleanup`, `ZMarkStartYoung`, `ZRelocateStartYoung`, `ShenandoahInitMark`, `ShenandoahFinalMarkStartEvac`), and operations that are not garbage collection at all: `ThreadDump`, `FindDeadlocks`, `HeapDumper`, `GC_HeapInspection` (a class histogram), `RedefineClasses`, `DeoptimizeAll` and `Exit` [Src: HotSpot jdk-25-ga, vmOperation.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vmOperation.hpp). In the lab, `System.gc()` logs one safepoint named `SerialGCCollect`, `ParallelGCCollect` or `G1CollectFull` depending on the collector, `Thread.getAllStackTraces()` and `ThreadMXBean.dumpAllThreads` each log a `ThreadDump` safepoint, and `ThreadMXBean.findDeadlockedThreads` logs `FindDeadlocks` [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java). The concurrent collectors ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)) still have safepoints; they keep the work done inside each one small.

**How threads reach it.** The VM thread *arms* the safepoint, and each thread stops in a way that depends on what it is doing at that moment. HotSpot lists five cases [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp):

1. **Interpreted code** checks the poll "when executing branching/returning byte codes" and blocks if it is armed.
2. **Compiled code** "reads the local polling page that is set to fault" when a safepoint is requested; the trap sends the thread into the VM, where it blocks.
3. **Native code** does not have to stop: the VM thread "does not wait for this thread", and the thread checks and blocks only when it returns from native code to Java. A thread in a long JNI or FFM call ([08 §8](08-jvm-memory-and-class-loading.md#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)) therefore does not delay the safepoint, as long as its stack is walkable.
4. **Blocked threads** (waiting on a lock, sleeping, parked) are already safe and cannot return from the blocking call until the operation is finished.
5. **Threads inside the VM or changing state** are watched until they block themselves at their next state transition.

The poll is per thread: since Java 10, each thread reads its own polling word and page, so the VM can arm one thread or all of them [Doc: JEP 312](https://openjdk.org/jeps/312) [Src: HotSpot jdk-25-ga, safepointMechanism.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepointMechanism.hpp). Compiled code has a poll immediately before each return, and C2 (the optimizing JIT compiler, which [10 § 1](10-jvm-performance-and-troubleshooting.md#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) covers) keeps one in each loop that is not a counted loop [Src: HotSpot jdk-25-ga, loopnode.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/loopnode.cpp).

**The counted-loop exception.** A **counted loop** is one C2 can prove runs a known number of times: an `int` index, a constant stride, a bound fixed before the loop starts (`for (int i = 0; i < n; i++)`). A poll on every back-edge would cost a load per iteration in exactly the loops that matter most for throughput, so C2 removes the safepoint from counted loops unless `-XX:+UseCountedLoopSafepoints` is set, in which case loop strip mining keeps one [Src: HotSpot jdk-25-ga, loopnode.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/loopnode.cpp). **Loop strip mining** "transforms counted loops into two level nested loops. Safepoints are kept in the outer loop while the inner loop can execute at full speed"; `-XX:LoopStripMiningIter` bounds the inner loop at 1,000 iterations by default, and `-XX:LoopStripMiningIterShortLoop` (a tenth of that) leaves short loops without a poll [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java). The man page says the default of `UseCountedLoopSafepoints` "depends on whether the selected garbage collector requires low latency safepoints" [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java), and the source is specific: G1 turns it on "to offer better pause time guarantees", ZGC and Shenandoah turn it on too, each with `LoopStripMiningIter` 1000, and Serial and Parallel leave it off [Src: HotSpot jdk-25-ga, g1Arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1Arguments.cpp) [Src: HotSpot jdk-25-ga, zArguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/z/zArguments.cpp) [Src: HotSpot jdk-25-ga, shenandoahArguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoahArguments.cpp). `-XX:+PrintFlagsFinal` shows the same split in the lab: `true`/`1000`/`100` for G1, ZGC and Shenandoah, `false`/`0`/`0` for Serial and Parallel [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java).

| Collector | Counted loops keep a poll by default | `LoopStripMiningIter` default |
|---|---|---|
| Serial | no | 0 |
| Parallel | no | 0 |
| G1 (default) | yes, every 1,000 iterations | 1000 |
| ZGC | yes, every 1,000 iterations | 1000 |
| Shenandoah | yes, every 1,000 iterations | 1000 |

All rows: [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java) [Src: HotSpot jdk-25-ga, g1Arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1Arguments.cpp).

The difference is large. In the lab, a thread runs `HotLoops.mix(Integer.MAX_VALUE)`, compiled by C2, while `main` calls `System.gc()` under Serial: reaching the safepoint took 2,003 ms without polls and 0.11 ms with `-XX:+UseCountedLoopSafepoints -XX:LoopStripMiningIter=1000` (one probe run each, 2026-12-09). The test asserts the shape with wide margins, over 300 ms without polls, more than 90% of the stop spent reaching it, and at least ten times less with polls, and passed 3 of 3 runs [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java). Setting `-XX:+UseCountedLoopSafepoints` alone under Serial makes the JVM print "LoopStripMiningIter must be at least 1 (a safepoint every 1 iteration): setting it to 1", a poll on every iteration; the two flags belong together [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java). What C2 does with a counted loop (unrolling, range-check elimination) is [10 § 2](10-jvm-performance-and-troubleshooting.md#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)'s.

**Handshakes: stopping one thread instead of all.** JEP 312 (Java 10) introduced thread-local handshakes, "a way to execute a callback on threads without performing a global VM safepoint". A handshake runs its callback on each target thread "as soon as possible", and each thread continues as soon as its own part is done; it can also target a single running thread. The JEP's motivation is latency: biased-lock revocation, stack-trace queries, and memory-barrier elision "will help the VM achieve lower latency by reducing the number of global safepoints" [Doc: JEP 312](https://openjdk.org/jeps/312). In JDK 25, suspending a thread is a handshake (`SuspendThread`) [Src: HotSpot jdk-25-ga, handshake.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/handshake.cpp), and ZGC processes thread stacks concurrently rather than at its safepoints ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)) [Doc: JEP 376](https://openjdk.org/jeps/376). The callback runs while its thread "is in a safepoint safe state" [Doc: JEP 312](https://openjdk.org/jeps/312), so a handshake still waits for the target to reach a poll, and a loop without polls delays it the same way. `-Xlog:handshake` logs each one as `Handshake "<name>", Targeted threads: …, Total completion time: … ns` [Src: HotSpot jdk-25-ga, handshake.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/handshake.cpp).

**Reading `-Xlog:safepoint`.** Each safepoint ends with one info-level line [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp):

```text
[0.288s][info][safepoint] Safepoint "G1CollectFull", Time since last: 272215995 ns, Reaching safepoint: 99967 ns, At safepoint: 4493895 ns, Leaving safepoint: 57365 ns, Total: 4651227 ns, Threads: 2 runnable, 11 total
```

- **`Safepoint "G1CollectFull"`**: the VM operation, which tells GC pauses apart from thread dumps, deoptimization or class redefinition.
- **`Time since last`**: how long the application ran since the previous safepoint ended; many short gaps in a row are a safepoint storm.
- **`Reaching safepoint`**: the time-to-safepoint, from arming until the last thread stopped.
- **`At safepoint`**: the operation itself, which for a GC is the pause the GC log reports.
- **`Leaving safepoint`**: restarting the threads.
- **`Total`**: the sum of the three, the time the application was stopped [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java).
- **`Threads: 2 runnable, 11 total`**: how many threads were still running at the first check after arming (the ones the VM thread had to wait for) out of the total.

The man page's conversion table maps both Java 8 flags `PrintGCApplicationStoppedTime` and `PrintGCApplicationConcurrentTime` onto this one tag [Doc: java 25 man page, Convert GC Logging Flags to Xlog](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#convert-gc-logging-flags-to-xlog). Two more sources go further. `-Xlog:safepoint+stats` adds a statistics line per safepoint and, when the JVM exits, how many times each operation ran and the maximum sync and operation times [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp). And `-XX:+SafepointTimeout` with `-XX:SafepointTimeoutDelay=<ms>` (off, and 10,000 ms, by default) makes the VM thread print, at warning level on the `safepoint` tag, every thread that has not reached the safepoint after the delay [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp) [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp). Neither flag is in the man page, so treat them as diagnostic tools for a test or staging run. In the lab, a 200 ms delay names the culprit: `# "hot-loop" #18 [3573] daemon … runnable` under `Threads which did not reach the safepoint:` [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java). In JDK Flight Recorder, `jdk.SafepointBegin` and `jdk.ExecuteVMOperation` are enabled in the default settings with a 10 ms threshold [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc); recording and reading them is [10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)'s.

### Code

The approach: make time-to-safepoint visible by running the worst case on purpose. One thread runs a counted loop that C2 has compiled, another requests a GC, and the safepoint log line is parsed so that a test, or a script over production logs, can compare the time spent reaching the safepoint with the time spent at it.

1. Write a loop C2 will treat as a counted loop and cannot remove: an `int` index and a dependent chain of arithmetic.
2. Warm it up so that C2 compiles it, then start a thread that runs it for a long time.
3. Wait until that thread is burning CPU inside the loop, then call `System.gc()` and time the call.
4. Parse the `-Xlog:safepoint` line for the GC operation and compare `Reaching safepoint` with `At safepoint`.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/s09/HotLoops.java
    // A dependent multiply-add chain, so the JIT cannot fold the loop away or replace it with a formula.
    public static long mix(int iterations) {
        long state = 1;
        for (int i = 0; i < iterations; i++) {
            state = state * 31 + i;
        }
        return state;
    }
```

The probe waits on the worker's CPU time, not on a timer, because reading another thread's CPU time does not itself need a safepoint:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TtspProbe.java
    public static void main(String[] args) throws Exception {
        for (int call = 0; call < WARM_UP_CALLS; call++) {
            sink = HotLoops.mix(10_000);
        }
        if (args[0].equals("loop")) {
            awaitLoopRunning(startHotLoop());
        }
        long start = System.nanoTime();
        System.gc();
        System.out.println("System.gc() returned after ms: " + (System.nanoTime() - start) / 1_000_000);
    }

    // Reading another thread's CPU time needs no safepoint, so polling it does not disturb what the test measures.
    private static void awaitLoopRunning(Thread thread) {
        var threads = ManagementFactory.getThreadMXBean();
        while (threads.getThreadCpuTime(thread.threadId()) < CPU_NANOS_IN_LOOP) {
            Thread.onSpinWait();
        }
    }
```

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/s09/SafepointLogLine.java
public record SafepointLogLine(
        String operation,
        long sinceLastNanos,
        long reachingNanos,
        long atSafepointNanos,
        long leavingNanos,
        long totalNanos,
        int runnableThreads,
        int totalThreads) {

    private static final Pattern LINE = Pattern.compile("Safepoint \"(\\w+)\", Time since last: (\\d+) ns, "
            + "Reaching safepoint: (\\d+) ns, At safepoint: (\\d+) ns, Leaving safepoint: (\\d+) ns, "
            + "Total: (\\d+) ns, Threads: (\\d+) runnable, (\\d+) total$");

    // Time-to-safepoint as a share of the whole stop: near 1.0 means the threads, not the operation, made it long.
    public double reachingShare() {
        return totalNanos == 0 ? 0.0 : (double) reachingNanos / totalNanos;
    }
}
```

The test that compares the two runs:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java
    @Test
    @DisplayName("M09 §9 · a counted loop without polls delays a safepoint")
    void loopWithoutPolls_delaysTheSafepoint() throws Exception {
        var withoutPolls = gcSafepoint(runLoop(List.of("-XX:+UseSerialGC")), "SerialGCCollect");
        var withPolls = gcSafepoint(
                runLoop(List.of("-XX:+UseSerialGC", "-XX:+UseCountedLoopSafepoints", "-XX:LoopStripMiningIter=1000")),
                "SerialGCCollect");

        assertThat(withoutPolls.reachingNanos()).isGreaterThan(300 * MS);
        assertThat(withoutPolls.reachingShare()).isGreaterThan(0.9);
        assertThat(withPolls.reachingNanos() * 10).isLessThan(withoutPolls.reachingNanos());
    }
```

In production, the same evidence comes from the log configuration of [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) (`-Xlog:gc*,safepoint:file=…`). A one-line filter lists the safepoints where reaching took longer than the operation (each flag and tag from the man page [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework); the flags of the second command are HotSpot's [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp)):

```bash
# Safepoints where reaching took longer than the operation itself (field 11 = reaching ns, field 15 = at-safepoint ns)
awk -F'[ ,]+' '/Safepoint "/ && $11 > $15 {print $1, $3, $11/1e6 " ms reaching", $15/1e6 " ms at"}' gc-1234.log
# In a staging run: name the threads that take longer than 100 ms to stop
java -XX:+SafepointTimeout -XX:SafepointTimeoutDelay=100 -Xlog:safepoint -jar app.jar
```

### Failure modes and operations

- **Long time-to-safepoint from a counted loop.** A loop over a large array or a long numeric computation, compiled without a poll, holds every other thread stopped until it ends; under Serial and Parallel that is the default, and under G1, ZGC and Shenandoah it happens when someone has set `-XX:-UseCountedLoopSafepoints` [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java). Under load it gets worse in two ways: more requests are caught in each stop, and young collections come more often as the allocation rate rises ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)), so the loop meets more safepoints. Evidence: `Reaching safepoint` far above `At safepoint` in `-Xlog:safepoint`, with `Threads: 1 runnable` or a small number; `-XX:+SafepointTimeout` names the thread.
- **Safepoint storms from diagnostics.** Every thread dump and deadlock check is a global safepoint [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java), and so are heap dumps and class histograms (`HeapDumper`, `GC_HeapInspection`) [Src: HotSpot jdk-25-ga, vmOperation.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vmOperation.hpp). A monitoring agent or health check that calls `ThreadMXBean.dumpAllThreads` every few seconds, or a script that runs `jcmd <pid> GC.class_histogram` in a loop during an incident, adds stops that each wait for the slowest thread. Evidence: many `ThreadDump` or `GC_HeapInspection` lines with short `Time since last` values.
- **Blaming GC for a stop it did not cause, or clearing it wrongly.** A GC log with short pauses does not rule out a long stop; a latency spike lined up with a short GC pause needs the safepoint line of the same moment ([Q09.25](#q09-25)). The opposite mistake is reading a long `Total` as "the GC was slow" when `At safepoint` is short [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java).
- **A collector change that changes TTSP.** Moving a service from G1 to Parallel for throughput also turns off counted-loop safepoints [Src: HotSpot jdk-25-ga, g1Arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1Arguments.cpp) [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java), so a loop that was harmless before can start stalling every pause. The callout below is this incident.
- **Configuration, observability and deployment.** The relevant flags are start-up flags: `-XX:+UseCountedLoopSafepoints` and `-XX:LoopStripMiningIter` (defaults by collector, above), and the logging tags `safepoint`, `safepoint+stats` and `handshake`. Keep `-Xlog:safepoint` in the production log configuration next to `gc*`, so a stall can be attributed after the fact; turning it on afterwards only covers the next one. A collector or JDK change is a restart and a change of TTSP behavior, so compare `Reaching safepoint` percentiles before and after, as for GC pauses ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).

> [!IMPORTANT]
> **Production scenario: the throughput collector that made p99 worse.** *As the interviewer frames it:* "Our risk-scoring service ran on G1. To cut CPU spent in GC, the team switched to `-XX:+UseParallelGC`. Throughput went up, but p99 latency went from 80 ms to over 1 s, while the GC log shows young pauses of 10 to 20 ms. CPU is not saturated. What happened, and how do you prove it?"
> **Reasoning.** A p99 that rises while GC pauses stay short points at the stop around the pause, not the pause itself. The evidence is `-Xlog:safepoint`: lines for `ParallelCollectForAllocation` whose `Reaching safepoint` is hundreds of milliseconds while `At safepoint` matches the GC log's 10 to 20 ms [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp). The cause is the switch itself: G1 enables counted-loop safepoints with strip mining, Parallel does not [Src: HotSpot jdk-25-ga, g1Arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1Arguments.cpp) [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java), so a scoring loop over a large `int`-indexed array, compiled by C2, now runs to its end before any thread can stop. A staging run with `-XX:+SafepointTimeout -XX:SafepointTimeoutDelay=100` names the late thread (a scoring worker), and a CPU profile of that thread ([10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)) names the method [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp). Two fixes, either of which works: go back to G1, whose throughput cost bought exactly this latency guarantee, or keep Parallel and add both `-XX:+UseCountedLoopSafepoints` and `-XX:LoopStripMiningIter=1000`, which in the lab brought reaching from about 2 s to under a millisecond [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java), then measure throughput again, because the poll is the cost Parallel was avoiding. Prevention: collector changes are load-tested on latency percentiles, not only on GC time, and the dashboards plot the `Reaching safepoint` time from the safepoint log next to the GC pauses. The hands-on version, finding the loop in given code, is [Q09.28](#q09-28).

> [!NOTE]
> **Version notes.** Java 8: stopped time is printed by `-XX:+PrintGCApplicationStoppedTime` [Doc: java 25 man page, Convert GC Logging Flags to Xlog](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#convert-gc-logging-flags-to-xlog) and per-safepoint statistics by `-XX:+PrintSafepointStatistics` [Src: HotSpot jdk-11+28, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-11+28/src/hotspot/share/runtime/arguments.cpp). Java 9: unified logging [Final since Java 9, JEP 158] [Doc: JEP 158](https://openjdk.org/jeps/158); both stopped-time flags map to `-Xlog:safepoint`. Java 10: thread-local handshakes [Final since Java 10, JEP 312] [Doc: JEP 312](https://openjdk.org/jeps/312); loop strip mining (`LoopStripMiningIter`) arrives in C2, and G1 turns on `UseCountedLoopSafepoints` with 1,000 iterations per strip, which Java 9 did not have [Src: HotSpot jdk-10+46, g1Arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-10+46/src/hotspot/share/gc/g1/g1Arguments.cpp) [Src: HotSpot jdk-9+181, c2_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-9+181/hotspot/src/share/vm/opto/c2_globals.hpp). Java 11: `PrintSafepointStatistics` [Deprecated since Java 11 — use -Xlog:safepoint+stats], obsolete in 12 and expired in 13 [Src: HotSpot jdk-11+28, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-11+28/src/hotspot/share/runtime/arguments.cpp); in Java 25 it stops the JVM with "Unrecognized VM option" [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java). Java 15: biased locking, whose revocations stopped all threads (one of JEP 312's motivations) [Doc: JEP 312](https://openjdk.org/jeps/312), is disabled and deprecated [Doc: JEP 374](https://openjdk.org/jeps/374) ([08](08-jvm-memory-and-class-loading.md)).

### Best practices and anti-patterns

- Do log safepoints in production with `-Xlog:gc*,safepoint` to a rotated file, because the GC log alone cannot show time-to-safepoint or stops caused by other operations, and a stall that happened before logging was on cannot be explained [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework) [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java).
- Do read `Reaching safepoint` and `At safepoint` separately, because they have different owners: a long `At safepoint` is the operation's cost (heap size, live set, collector), a long `Reaching safepoint` is the application's code [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp).
- Do not set `-XX:-UseCountedLoopSafepoints` on G1, ZGC or Shenandoah, because the collectors turn it on for their pause-time goals, and one long loop then defeats a sub-millisecond collector [Src: HotSpot jdk-25-ga, g1Arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1Arguments.cpp) [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java).
- Do add `-XX:+UseCountedLoopSafepoints -XX:LoopStripMiningIter=1000` when a latency-sensitive service must run Serial or Parallel, and set both, because the first flag alone sets a poll on every iteration [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java). Measure throughput afterwards, because the poll is a real cost.
- Do use `-XX:+SafepointTimeout -XX:SafepointTimeoutDelay=<ms>` in a staging run to name the thread that stops late, because the safepoint log says how long reaching took but not who was late [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java). Keep it out of the normal production configuration, because it is not a documented option [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).
- Do not poll thread dumps on a timer from agents or health checks, because each one is a global safepoint that waits for the slowest thread [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java); sample with JFR instead, which [10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control) covers.
- **Security:** restrict who can trigger thread dumps, heap dumps and class histograms remotely (JMX, diagnostic endpoints, `jcmd` access), because each one stops the whole application at a safepoint [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java) [Src: HotSpot jdk-25-ga, vmOperation.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vmOperation.hpp), so an open endpoint lets anyone pause the service repeatedly, and the dumps expose thread names, stack frames and heap contents ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).

### Misconceptions and traps

- *"Only the garbage collector stops the world."* Thread dumps, deadlock detection, heap dumps, class histograms, class redefinition, deoptimization and JVM exit are all VM operations that run at a global safepoint [Src: HotSpot jdk-25-ga, vmOperation.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vmOperation.hpp) [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java). The myth comes from GC being the most frequent and the only one with its own log by default.
- *"The pause in the GC log is how long the application stopped."* The GC log reports the operation; the time spent reaching the safepoint comes before it and is only in `-Xlog:safepoint`. In the lab, a 5.6 ms `Pause Full` sat inside a 2 s stop [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java). The myth survives migrations: on Java 8 the stopped time came from a GC logging flag, `PrintGCApplicationStoppedTime`, which now maps to the `safepoint` tag [Doc: java 25 man page, Convert GC Logging Flags to Xlog](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#convert-gc-logging-flags-to-xlog), and `-Xlog:gc*` does not select that tag, so a migrated configuration of `-Xlog:gc*` alone silently drops it [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java).
- *"Safepoints happen only during GC."* A safepoint is a mechanism, not a GC phase; `Thread.getAllStackTraces()` creates one in a JVM that has not collected anything [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java). The myth comes from the term's appearance in GC tuning articles.
- *"A thread stuck in a long native call holds up the safepoint."* A thread in native code is already safe if its stack is walkable; the VM thread does not wait for it, and it blocks only when it returns to Java [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp). The myth mixes up native code (safe) with compiled Java code in a loop without a poll (not safe until it polls).
- *"The JIT always keeps loops interruptible."* It does under the default G1, every 1,000 iterations, but Serial and Parallel let C2 remove the poll from counted loops [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java). Once true for no collector: before Java 10 there was no loop strip mining, and counted loops ran without polls unless `UseCountedLoopSafepoints` put one on every iteration [Src: HotSpot jdk-9+181, c2_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-9+181/hotspot/src/share/vm/opto/c2_globals.hpp). The myth comes from testing on the default collector.

Questions that drill this section: [Q09.25](#q09-25), [Q09.27](#q09-27), [Q09.28](#q09-28).

## Summary
An object is garbage when no chain of references from a GC root reaches it: the locals of live threads' frames, the static fields of loaded classes, and the handles that native code and the JVM hold. Reachability decides, never a count of references, so a cycle that no root reaches is collected, while a closed session left in a static map stays forever. That is a memory leak in Java: a reference the program keeps and never uses, which no collector can free. `System.gc()` only suggests a collection (`-XX:+DisableExplicitGC` makes HotSpot ignore it), and setting a local variable to `null` changes nothing ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)). HotSpot divides the heap by age because most objects die young. New objects go to eden; a young (minor) collection copies the few survivors into a survivor space and reuses eden at once; objects that keep surviving are promoted to the old generation. A young collection costs in proportion to what survives, not to the size of eden, and under Serial, Parallel and G1 it is still a stop-the-world pause. `MaxTenuringThreshold` is only a cap: the threshold in force drops when survivors fill half a survivor space, and survivor overflow promotes objects of any age. The rate of promotion, not the rate of allocation, decides how often the expensive collections run, and "major GC" means a different event in each collector ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). Every algorithm first marks what is live. Mark-sweep frees the gaps in place and fragments the heap, mark-compact slides the live objects together in several passes, and copying moves only the live objects into empty space. In Java 25 young and mixed collections copy, full collections mark-compact, ZGC and Shenandoah copy concurrently, and no collector sweeps since CMS was removed in Java 14. Marking while the application runs can lose an object whose reference is stored into one the marker has already scanned, so barriers in the application's own threads record either the overwritten reference (SATB, used by G1, Shenandoah and ZGC) or the updated object (incremental update, CMS's choice); SATB keeps the objects that die during marking until the next cycle ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)).

Java 25 ships five product collectors, Serial, Parallel, G1, ZGC and Shenandoah, plus the experimental Epsilon, which never reclaims anything. With no collector flag the JVM picks G1 on a server-class machine (at least two processors and 1792 MB of physical memory) and Serial otherwise, so a container with one CPU runs Serial. Throughput, latency and footprint trade against each other: Serial and Parallel sit at the throughput end, ZGC and Shenandoah at the latency end, G1 between them, and a change of collector starts from a measurement, not from a reputation. CMS and `UseParallelOldGC` flags now stop the JVM from starting, while `ZGenerational` is ignored with a warning ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)). G1 divides the heap into equal regions, aiming at about 2048 of them with the region size clamped to 1–32 MB. Each pause evacuates a collection set: every young region, plus, in the mixed collections that follow a concurrent marking cycle, the old regions with the most garbage; remembered sets let it move a region without scanning the rest of the heap. `MaxGCPauseMillis` (default 200) is a goal that G1 meets mainly by sizing eden, not a limit, and a full GC remains the fallback when an evacuation fails. An object larger than half a region (strictly more than half) is humongous: it is allocated directly in contiguous old regions and never copied, and a buffer that keeps doubling produces a chain of them, the classic cause of early marking cycles and full GCs ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)). ZGC and Shenandoah also move objects while the application runs. ZGC colors every reference stored in the heap and puts a load barrier after every reference load; its slow path finds a moved object's new address and heals the field, so ZGC stops the application only three short times per collection (Mark Start, Mark End, Relocate Start). It is generational by default since Java 23 and only generational since 24, so `-XX:-ZGenerational` changes nothing. The price is barrier work in the application's threads, CPU for the concurrent threads and heap headroom; when they fall behind, ZGC stalls the allocating threads and Shenandoah degenerates into a stop-the-world cycle or a full GC. Generational Shenandoah is a product option in Java 25 but not the default ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)).

A soft reference is cleared when the collector chooses, and always before an `OutOfMemoryError`; HotSpot keeps a soft referent for one second per free megabyte since its last use, so a soft-reference cache fills the heap and then empties all at once. A weak reference is cleared at the first collection that finds only weak paths (a `WeakHashMap` holds only its keys weakly), and a phantom reference never returns its object and is enqueued once the object is gone. `finalize` runs late or never, at most once per object, and can resurrect its object; finalization is deprecated for removal since Java 18. Its replacement is `AutoCloseable` with try-with-resources, plus a `Cleaner` as the safety net, whose action must not capture the object, or it never runs ([§7](#7-reference-types-cleaner-and-the-end-of-finalization)). With no heap flag, the maximum heap is a quarter of the container's memory limit (`MaxRAMPercentage`, default 25); setting `-Xmx` to the whole limit leaves no room for thread stacks, Metaspace, the code cache and direct buffers, and the kernel kills the process with exit code 137. Tuning goes in order: goals, memory size, the default collector, a measurement with the GC log under load, then one change at a time. `-Xlog:gc*` adds about a dozen lines per pause and `-Xlog:async` takes the file writes off the logging threads; a lower `MaxGCPauseMillis` shrinks the young generation and raises total GC time; and a bigger heap buys time between collections, not shorter pauses, because the live set and the allocation rate decide the pauses ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)). A collection is only one of many VM operations, with thread dumps, heap dumps, class redefinition and deoptimization, that stop every Java thread at a safepoint. Threads stop at polls on method returns and loop back-edges, threads in native code already count as stopped, and the time to reach the safepoint comes before the pause and is missing from the GC log. One thread in a counted loop that C2 compiled without a poll (under Serial or Parallel, or with `-XX:-UseCountedLoopSafepoints`) makes every other thread wait, while G1's default keeps a poll every 1,000 iterations; `-Xlog:safepoint` shows the reaching time ([§9](#9-safepoints-and-time-to-safepoint)).

## Question bank

<a id="q09-01"></a>
### Q09.01 · Concept · What makes an object garbage: reachability from GC roots, objects not references, and cycles
<!-- ledger: core-java-240-05-33, core-java-240-06-03, core-java-pdf-03-65, core-java-pdf-03-40, honeywell-optum-md-01-34 -->

What is garbage collection for, and when exactly does an object become eligible for it? Is it the object or the reference that gets collected, and what happens to two objects that refer only to each other?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Garbage collection reclaims heap memory automatically, so a Java program never frees an object itself. The collector reclaims **objects**, never references: a reference is a value in a variable or field and disappears with its frame or its owner. An object becomes eligible when no chain of references from a **GC root** (a running thread's stack, a static field of a loaded class, a handle held by native code or by the JVM) reaches it, whatever the number of references pointing at it. So two objects that refer only to each other are garbage. *When* an eligible object is actually reclaimed is not specified, and `System.gc()` is only a request.

**Full explanation.** The purpose comes from the JVM Specification: heap storage "is reclaimed by an automatic storage management system (known as a garbage collector); objects are never explicitly deallocated" [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3). Because the program cannot free anything, it cannot free an object that is still in use or free the same object twice; the price is that the program does not decide when memory comes back.

Eligibility is defined by the language. A **reachable** object "can be accessed in any potential continuing computation from any live thread"; an unreachable one cannot, and only unreachable objects may be reclaimed [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). HotSpot finds the reachable objects by **tracing**: start at the roots, follow every reference, mark what is reached; everything unmarked is garbage. The concrete roots in HotSpot (thread stacks with the JIT's oop maps, the class loader data graph that holds static fields, JNI and VM global handles, the code cache) are listed in [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees) [Src: HotSpot jdk-25-ga, g1RootProcessor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1RootProcessor.cpp).

Tracing settles the cycle question. A reference-counting collector frees an object when its count drops to zero, so a cycle keeps each member's count at one forever; a tracing collector never visits the cycle, because no path from a root leads to it. In the lab, two `Node`s linked to each other, created in a helper whose locals end when it returns, are collected after a bounded number of `System.gc()` requests [Lab: ReachabilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java), and [Q09.03](#q09-03) shows the same under all five HotSpot collectors. The opposite holds too: an object no code will ever use again, but that a static map still reaches, is live and stays [Lab: ReachabilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java).

What the specifications leave out matters as much. Neither says when an unreachable object is reclaimed, which algorithm finds it, or that it is reclaimed before the program exits [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3). `System.gc()` "suggests" a collection, and "there is no guarantee that this effort will recycle any particular number of unused objects, reclaim any particular amount of space, or complete at any particular time, if at all" [Doc: Java 25 API, Runtime.gc](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Runtime.html#gc()); with `-XX:+DisableExplicitGC`, HotSpot ignores it [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java).

**Follow-ups an interviewer will ask.**
- *Does setting a variable to `null` make its object eligible?* Only if that variable held the last path from a root. For a local it usually changes nothing: the JLS lets a compiler treat a stack reference that will not be read again as gone already [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). It does matter for references stored in the heap by a long-lived owner, such as the slots of an array-backed stack ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees), [Lab: ReachabilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java)).
- *Can an object become eligible while one of its methods is still running?* Yes. Reachability may end at the last use of a stack reference, before the variable's scope ends [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1); it matters when a cleanup action tied to the object frees a resource the method is still using, which is what `Reference.reachabilityFence` prevents ([§7](#7-reference-types-cleaner-and-the-end-of-finalization)).
- *Is an object reachable only through a `WeakReference` eligible?* Yes. Weak, soft and phantom references do not keep their referent strongly reachable; each kind is cleared at a different point ([§7](#7-reference-types-cleaner-and-the-end-of-finalization), [Q09.19](#q09-19)). That is how the lab observes collection at all.
- *Once eligible, when is the memory reused?* At the first collection that examines the space the object is in. A dead object in the young generation goes at the next young collection; a dead object already in the old generation waits for an old, mixed or full collection ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections), [Q09.06](#q09-06)).

**Trap to avoid.** Answering "when nothing references it any more". The rule is "when no root reaches it": a cycle has references and is garbage, a forgotten cache entry has one reference and is not.

</details>

<a id="q09-02"></a>
### Q09.02 · Concept · Does garbage collection prevent `OutOfMemoryError`? Leaks through live references, and what `System.gc()` really does
<!-- ledger: core-java-pdf-01-44 -->

A colleague says: "Java has a garbage collector, so a Java service cannot run out of memory unless the heap is simply too small. And if memory gets tight, calling `System.gc()` before a big allocation helps." What is right and wrong in that?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Garbage collection guarantees only that unreachable objects are reclaimed. It cannot free anything that is still reachable, so a program that keeps references it no longer needs (a static map never cleaned, a listener never removed, a class loader pinned by one stray reference, a `ThreadLocal` on a pooled thread) leaks memory and ends with `OutOfMemoryError` however good the collector is. `System.gc()` does not help either: it is a request the JVM may ignore, and the JVM already collects, soft references included, before it throws `OutOfMemoryError`.

**Full explanation.** The Javadoc defines the error by the collector's failure: it is thrown when the JVM "cannot allocate an object because it is out of memory, and no more memory could be made available by the garbage collector" [Doc: Java 25 API, OutOfMemoryError](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/OutOfMemoryError.html). In HotSpot, an allocation that still fails after a collection throws it with the message `Java heap space` [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp). By then everything left on the heap is reachable [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1), so there are only two causes: the real working set does not fit, or something keeps growing the **live set** (the total size of reachable objects). A leak in Java is that second case: not memory nobody points to, as in C, but objects something still points to and nobody will use. The lab's `SessionRegistry` keeps a closed session alive through its static map until `close` removes it [Lab: ReachabilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ReachabilityTest.java); the other classic paths are listeners that capture their creator ([Q01.26](01-java-oop-fundamentals.md#q01-26)), class loaders kept by a single reference ([Q08.18](08-jvm-memory-and-class-loading.md#q08-18)) and `ThreadLocal` values on pooled threads ([11 § 11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)).

The colleague's second claim fails for three reasons. First, `System.gc()` "suggests" a collection with no guarantee of any result [Doc: Java 25 API, Runtime.gc](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Runtime.html#gc()). Second, the JVM does not need the hint: the allocation path collects before it gives up, and "all soft references to softly-reachable objects are guaranteed to have been cleared before the virtual machine throws an `OutOfMemoryError`" [Doc: Java 25 API, SoftReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/SoftReference.html). Third, when HotSpot honors the request under Serial, Parallel or G1, it runs a full stop-the-world collection of the whole heap, logged under G1 as `Pause Full (System.gc())` [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java), so the call adds pauses without adding memory.

Two details complete the picture. The Parallel collector can give up earlier, with `GC overhead limit exceeded`, when more than 98% of the time goes to collection and less than 2% of the heap is recovered; in JDK 25 only Parallel implements that check, and G1 collects on until `Java heap space` [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) [Src: HotSpot jdk-25-ga, parallelScavengeHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/parallel/parallelScavengeHeap.cpp). And one JDK component does depend on `System.gc()`: direct buffers, whose native memory is freed only after a collection finds their `ByteBuffer` objects unreachable, so `java.nio.Bits` calls `System.gc()` before it throws `Cannot reserve … bytes of direct buffer memory` [Src: JDK 25, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/Bits.java); with `-XX:+DisableExplicitGC` the lab's quiet JVM fails on the ninth 1 MiB buffer under an 8 MB limit [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java). [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees) has the mechanism and the incident.

**Follow-ups an interviewer will ask.**
- *How do you tell a leak from a heap that is too small?* Watch heap occupancy *after* each collection over hours at steady traffic: flat means the working set fits or does not, rising means a leak [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp) ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees) Failure modes). Finding the path from a root to the leaked objects in a heap dump is [10 § 8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s.
- *Can an `OutOfMemoryError` have nothing to do with the heap?* Yes: Metaspace, direct buffer memory and native threads each fail with their own message, and the collector helps only where a collection frees the owning object, as with direct buffers. [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors) lists the kinds; [08 §1](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory) maps each to its memory area.
- *Should a service catch `OutOfMemoryError` and continue?* It is an `Error`, thrown in whichever thread happened to allocate, so the state of the data structures that thread was updating is unknown [Doc: Java 25 API, OutOfMemoryError](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/OutOfMemoryError.html); [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors) covers why the usual answer is to let the process die and restart, with a heap dump taken on the way ([10 § 8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)).
- *Is an unbounded cache keyed by request data a memory problem or a security problem?* Both: a client that controls the keys can grow the live set until the service fails, a denial of service no collector prevents [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). Bound it and expire its entries.

**Trap to avoid.** "Java cannot leak memory because of the GC." The collector frees what is unreachable; a leak in Java is something reachable that should not be.

</details>

<a id="q09-03"></a>
### Q09.03 · Output · After this method returns, which of these objects can be collected: a cycle, a listener, a static cache entry, a captured local?

`buildPage` creates four objects and watches each through a `WeakReference` (a reference that does not keep its object alive and reads as cleared once the object is collected, [§7](#7-reference-types-cleaner-and-the-end-of-finalization)). After it returns, `main` asks for ten collections and prints which objects are gone. The program is run with `-Xms64m -Xmx64m` and, in turn, each of `-XX:+UseSerialGC`, `-XX:+UseParallelGC`, `-XX:+UseG1GC`, `-XX:+UseZGC` and `-XX:+UseShenandoahGC`. `Node` is a class with one mutable `next` field (`linkTo` sets it). What does each run print?

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/outputs/Q09_03.java
    static final Map<String, byte[]> REPORT_CACHE = new HashMap<>();
    static final List<Runnable> LISTENERS = new ArrayList<>();

    static final class Screen {
        private final byte[] pixels = new byte[1024];

        void open() {
            LISTENERS.add(() -> repaint()); // the lambda calls an instance method, so it captures this Screen
        }

        void repaint() {
            pixels[0]++;
        }
    }

    static Map<String, WeakReference<Object>> buildPage() {
        Node first = new Node("first");
        Node second = new Node("second");
        first.linkTo(second);
        second.linkTo(first);

        Screen screen = new Screen();
        screen.open();

        byte[] entry = new byte[1024];
        REPORT_CACHE.put("report-1", entry);

        byte[] draft = new byte[1024];
        IntSupplier draftSize = () -> draft.length; // captures the local draft
        draftSize.getAsInt();

        Map<String, WeakReference<Object>> watched = new LinkedHashMap<>();
        watched.put("cycle", new WeakReference<>(first));
        watched.put("screen", new WeakReference<>(screen));
        watched.put("cache entry", new WeakReference<>(entry));
        watched.put("captured local", new WeakReference<>(draft));
        return watched;
    }

    public static void main(String[] args) {
        Map<String, WeakReference<Object>> watched = buildPage();
        for (int i = 0; i < 10; i++) {
            System.gc(); // a request: the JVM may ignore it
        }
        watched.forEach((name, reference) ->
                System.out.println(name + ": " + (reference.refersTo(null) ? "collected" : "reachable")));
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The same four lines under every collector:

```text
cycle: collected
screen: reachable
cache entry: reachable
captured local: collected
```

The cycle and the captured local were reachable only from `buildPage`'s frame, which is gone. The screen is reachable from a static list through the listener lambda that captured it, and the cache entry from a static map, so neither can be collected however many times the collector runs.

**Full explanation.** Walk each object back to a root ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)):

| Object | Path from a root after `buildPage` returns | Result |
|---|---|---|
| `first` ⇄ `second` | none: each refers to the other, but no frame, static field or handle refers to either | collected |
| `screen` | class `Q09_03` → static `LISTENERS` → the lambda → its captured `this` → `screen` | reachable |
| `entry` | class `Q09_03` → static `REPORT_CACHE` → the map's entry → `entry` | reachable |
| `draft` | only the `draftSize` lambda captured it, and the lambda was itself a local of `buildPage` | collected |

The two "reachable" lines are certain: a strongly reachable object is never reclaimed [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1), and the static fields stay reachable as long as their class's loader does [Doc: JLS 25 §12.6.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.2). The two "collected" lines depend on the JVM honoring at least one of the ten `System.gc()` requests, which the API does not promise [Doc: Java 25 API, Runtime.gc](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Runtime.html#gc()); HotSpot honors them by default under all five collectors. The lab runs the program in a child JVM under each collector and asserts the four lines exactly [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java); outside the test it printed the same lines in 3 of 3 runs per collector (2026-12-09, JDK 25.0.5.1).

The listener is the instructive case. Nothing in `buildPage` stores `screen` anywhere, yet it survives, because the lambda `() -> repaint()` calls an instance method and so carries a reference to the `Screen` it was created in. A listener registered and never removed keeps its creator alive, with everything the creator holds: [Q01.26](01-java-oop-fundamentals.md#q01-26) is that incident with anonymous classes. The captured local is the opposite: a lambda copies the value of an effectively final local, but the lambda object is reachable only while something holds it, and here only a local did.

**Follow-ups an interviewer will ask.**
- *What changes with `-XX:+DisableExplicitGC`?* The ten requests are ignored, so the cycle and the captured local are collected only if some collection happens on its own; in this tiny program none does, and the lab's runs printed `reachable` for all four. The test asserts only the permitted set: the screen and the cache entry are `reachable`, and the other two may be either [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java). Eligible is not the same as collected.
- *How would you let the screen go?* Remove its listener when the screen closes (an explicit `close` that calls `LISTENERS.remove`), or register a listener that does not capture the screen. A weakly referenced listener list also works, but then a listener held by nothing else disappears silently ([§7](#7-reference-types-cleaner-and-the-end-of-finalization), [Q09.19](#q09-19)).
- *Why does the program print with `refersTo(null)` and not `get() == null`?* `get()` would return a strong reference to the object under watch; `refersTo` tests the referent without creating one [Doc: Java 25 API, Reference.refersTo](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Reference.html#refersTo(T)). The lab's `Collectable` helper uses it for the same reason ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)).

**Trap to avoid.** Answering from reference counts ("the cycle has references, so it stays") or from scope ("all four were locals, so all four go"). Follow each object back to a root instead.

</details>

<a id="q09-04"></a>
### Q09.04 · Concept · The generational hypothesis: eden, survivors and the old generation, and why young collections are cheap

Why do HotSpot's collectors split the heap into a young and an old generation? Describe eden, the survivor spaces and the old generation, and explain why a young collection of a full eden can take about a millisecond.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The split rests on the **weak generational hypothesis**: most objects die soon after they are allocated. New objects go into **eden**; a **young (minor) collection** copies the few that are still live into an empty **survivor space** and reuses all of eden at once; objects that keep surviving are moved to the **old generation**, which is collected far less often. A young collection costs roughly in proportion to what *survives*, not to how much was allocated, so an eden full of dead objects is emptied very quickly.

**Full explanation.** The GC Tuning Guide states the hypothesis ("most objects survive for only a short period of time") and the consequence: a young collection's cost is "to the first order, proportional to the number of live objects being collected; a young generation full of dead objects is collected very quickly" [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html). The reason is the copying algorithm ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers), [Q09.07](#q09-07)): the collector follows references from the roots, copies each live young object it reaches, and never reads the dead ones. Two more pieces make it cheap. Old objects that point into the young generation are found through the **card table** (a byte per 512-byte card, dirtied by a write barrier on reference stores), so the young collection reads only the dirty parts of the old generation instead of all of it [Src: HotSpot jdk-25-ga, cardTable.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/cardTable.cpp). And allocation itself stays a pointer bump in eden, inside each thread's TLAB ([08 §3](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement)).

The spaces, in Serial and Parallel: eden plus two survivor spaces form the young generation, "one survivor space is empty at any time", and after each young collection "eden and the source survivor space are empty" and the survivors swap roles [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html). By default each survivor is a tenth of the young generation (`-XX:SurvivorRatio=8`) and the young generation a third of the heap (`-XX:NewRatio=2`) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). G1 keeps the same roles on fixed-size regions and sizes the young generation itself to meet its pause goal ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)); generational ZGC has a young and an old generation since Java 21 [Doc: JEP 439](https://openjdk.org/jeps/439). The lab shows the hypothesis paying off: hundreds of megabytes of short-lived arrays in a 64 MB heap give only young pauses under Serial, Parallel and G1, no full collection, and less than 1 MB of old-generation growth [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java). In one Serial run, a young pause with almost nothing alive (`27M->1M`) took about 1 ms, and one in which 25 MB survived (`26M->25M`) about 15 ms: same eden, same collector, different survivors ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)).

The bet has a price when it is wrong. Objects that live through several young collections are copied each time and then promoted, and the old generation is reclaimed only by the expensive collections ([Q09.05](#q09-05), [Q09.06](#q09-06)).

**Follow-ups an interviewer will ask.**
- *Why two survivor spaces and not one?* Copying needs an empty destination. With two, the live objects of eden and of the current survivor are copied into the empty one, and both sources are then free in one piece; an object can age across several collections without ever being copied into a space that still holds garbage [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html).
- *Does every new object start in eden?* "Most objects are initially allocated in eden" [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html). The best-known exception is G1's humongous objects, larger than half a region, which are allocated as "a sequence of contiguous regions in the old generation" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java) ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects), [Q09.14](#q09-14)).
- *What workloads break the hypothesis?* Medium-lived data: caches rebuilt periodically, batches held in memory, requests that wait on slow downstream calls. Their objects survive a few young collections and are promoted, and the old generation fills with garbage ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections) Production scenario, [Q09.26](#q09-26)).
- *Is the hypothesis part of Java?* No. Neither the JLS nor the JVMS mentions generations; they are HotSpot's design choice [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3).

**Trap to avoid.** "A bigger eden means longer young pauses." The pause follows what survives; a bigger eden often lowers survival, because objects get more time to die between collections ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)).

</details>

<a id="q09-05"></a>
### Q09.05 · Concept · Tenuring and promotion: object age, `MaxTenuringThreshold`, survivor overflow and premature promotion

How does HotSpot decide when an object moves from the young generation to the old one? What does `-XX:MaxTenuringThreshold` control, and what is premature promotion?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Each young collection that copies an object into a survivor space increments its **age**, kept in 4 bits of the object header. An object whose age has reached the current **tenuring threshold** is copied into the old generation instead: that move is **promotion** (or tenuring). `MaxTenuringThreshold` (15 by default) is only the cap; Serial and G1 recompute the threshold in force after every young collection and lower it when survivors fill more than half a survivor space, and objects that do not fit in the survivor space are promoted at once, whatever their age. **Premature promotion** is objects reaching the old generation before they die, where only the expensive collections can reclaim them.

**Full explanation.** The decision is a single comparison in the copying loop. Serial's young collector copies an object into the to-survivor space if its age is below the tenuring threshold; if the age is not below it, or the survivor space has no room, it allocates the copy in the old generation; and it increments the age only of copies that stayed young [Src: HotSpot jdk-25-ga, defNewGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/defNewGeneration.cpp). The age field in the mark word is 4 bits wide, so the largest age is 15 [Src: HotSpot jdk-25-ga, markWord.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/markWord.hpp) ([08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers)).

The threshold in force comes from the **age table**, the bytes that survived at each age. After each young collection, Serial and G1 add up the ages from 1 upwards and stop at the first age whose running total exceeds the desired survivor size, `TargetSurvivorRatio` (50 by default) percent of a survivor space; the new threshold is that age, capped at `MaxTenuringThreshold` [Src: HotSpot jdk-25-ga, ageTable.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/ageTable.cpp) [Src: HotSpot jdk-25-ga, g1Policy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1Policy.cpp). `MaxTenuringThreshold` accepts 0 to 16 [Src: HotSpot jdk-25-ga, gc_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gc_globals.hpp), and the man page calls it "the maximum tenuring threshold for use in adaptive GC sizing" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). Parallel, with its default adaptive sizing, starts from `InitialTenuringThreshold` (7) and moves the threshold with its own policy [Src: HotSpot jdk-25-ga, psScavenge.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/parallel/psScavenge.cpp).

The lab shows both promotion routes under Serial ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). By age: 512 retained 1,000-byte arrays stay in the survivor spaces through five young collections at the default cap, and are in the old generation after five collections with `-XX:MaxTenuringThreshold=2`, where `gc+age` shows them at ages 1 and 2 and never 3. By overflow: about 6 MB of live young objects meeting 3.2 MB survivor spaces promote more than 2 MB in the first young collection, and the log reports `new threshold 1 (max threshold 15)` [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java).

Why premature promotion hurts: an object promoted a few collections before it dies costs a copy into the old generation and then sits there as garbage until an old, mixed or full collection; enough of it and those collections run more often, up to the full-collection cliff ([Q09.06](#q09-06), [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections) Failure modes). Its signature in `-Xlog:gc+age=trace` is a threshold stuck at 1 or 2 and old-generation occupancy after young collections that climbs with each one.

**Code.** The two log selections that show promotion on any JVM:

```bash
java -Xlog:gc,gc+age=trace:file=gc-age.log -jar app.jar   # age table and "new threshold N (max threshold M)" per young GC
java -Xlog:gc+heap=debug -jar app.jar                     # occupancy of each space before and after every collection
```

**Follow-ups an interviewer will ask.**
- *What does `-XX:MaxTenuringThreshold=0` do?* The computed threshold is capped at 0, a new object's age is 0, and "age below threshold" is never true, so every object that survives its first young collection goes straight to the old generation [Src: HotSpot jdk-25-ga, ageTable.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/ageTable.cpp) [Src: HotSpot jdk-25-ga, defNewGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/defNewGeneration.cpp). The survivor spaces go unused.
- *And 16?* It is one more than the largest age the header can hold, so age alone never promotes; survivor overflow still does [Src: HotSpot jdk-25-ga, gc_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gc_globals.hpp) [Src: HotSpot jdk-25-ga, defNewGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/defNewGeneration.cpp).
- *The log shows `new threshold 1`. Should you raise `MaxTenuringThreshold`?* No: the threshold is already below the cap because survivors overflow the target size, and raising the cap changes nothing [Src: HotSpot jdk-25-ga, ageTable.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/ageTable.cpp). On Serial or Parallel, give the survivor spaces room (a larger young generation or a smaller `SurvivorRatio`); on G1, find out what keeps so much alive per collection, because G1 sizes its own young generation ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).
- *Does tenuring exist in ZGC?* Yes, by region rather than one object at a time: generational ZGC evacuates young survivors, and regions not selected for evacuation "are aged in place", kept young as survivor regions or "promoted into the old generation" [Doc: JEP 439](https://openjdk.org/jeps/439) ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)).

**Trap to avoid.** "Objects are promoted after 15 young collections." Fifteen is the maximum; the threshold in force is often 1 to 3 under load, and overflow promotes at any age.

</details>

<a id="q09-06"></a>
### Q09.06 · Difference · Minor vs major vs mixed vs full collections: what each collects, what stops, and why "major" is ambiguous

An incident report says "the service had a major GC at 14:02". What could that mean? Compare minor, major, mixed and full collections: what each collects, whether it stops the application, and how each appears in a log or a monitoring bean.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A **minor** (young) collection collects eden and the survivor spaces only. A **mixed** collection, G1 only, is a young pause that also evacuates a chosen set of old regions. A **full** collection collects and compacts the whole heap with the application stopped. "**Major**" has no single meaning: in the GC Tuning Guide it is a collection of the entire heap, in Serial and Parallel days it meant the old-generation (full) collection, in generational ZGC it is a mostly concurrent collection of both generations, and in G1 the old generation is usually reclaimed by mixed collections that log as young pauses. So "a major GC at 14:02" must be translated into the collector's own log line before anyone draws a conclusion.

**Full explanation.** What each kind collects and what it stops, per collector in Java 25:

| Collector | Young only | Young + part of old | Whole heap |
|---|---|---|---|
| Serial, Parallel | `Pause Young`: stop-the-world copying | — | `Pause Full`: stop-the-world mark-compact |
| G1 | `Pause Young (Normal)`, also `(Concurrent Start)` when it begins a concurrent mark | `Pause Young (Mixed)`: stop-the-world, sized to the pause goal | concurrent mark cycle with short `Remark` (which also reclaims completely empty regions) and `Cleanup` pauses; `Pause Full` only as a fallback |
| ZGC (generational) | `Minor Collection`: mostly concurrent | — | `Major Collection`: mostly concurrent, both generations |
| Shenandoah | young cycles in its generational mode | old cycles in its generational mode | concurrent cycle (`Pause Init Mark`, `Pause Final Mark` around concurrent phases); `Pause Degenerated GC` or `Pause Full` when it falls behind |

[Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java) [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java) [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java) [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java) [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html)

The ambiguity of "major" has a history. The GC Tuning Guide defines a major collection as one "in which the entire heap is collected", lasting "much longer than minor collections" [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html). Under Serial and Parallel, the only way to reclaim the old generation was such a collection, so "major", "old" and "full" meant the same pause. G1 broke the equation: it reclaims old regions in mixed collections, which are young pauses that "also evacuate live objects of sets of old generation regions", and uses a full GC only "as backup" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Generational ZGC reuses the word in its log for a collection of both generations that runs mostly concurrently and pauses only briefly ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)) [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java). A ZGC "major collection" and a Serial "major collection" are therefore opposite experiences for the application.

Monitoring beans add one more trap. G1's bean named `G1 Old Generation` counts only full collections, while mixed collections run under the young collector's scope and are counted by `G1 Young Generation` [Src: HotSpot jdk-25-ga, g1MonitoringSupport.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1MonitoringSupport.cpp); G1 in Java 25 also registers `G1 Concurrent GC` for its concurrent cycle, and ZGC registers separate `Cycles` and `Pauses` beans for minor and major collections ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)) [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java). A dashboard that plots "old GC count" from `G1 Old Generation` shows zero on a healthy G1 service that reclaims its old generation every few minutes, and one that sums ZGC's `Cycles` beans as "pause time" reports concurrent work as stopped time.

**Follow-ups an interviewer will ask.**
- *Which of these should page someone?* Any `Pause Full` line: under G1 it means the concurrent cycle and mixed collections could not keep up, and under any collector it is the longest pause the JVM takes ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections), [Q09.15](#q09-15)). In ZGC the equivalent alarm is an `Allocation Stall` line, and in Shenandoah a degenerated or full cycle ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)) [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java) [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java).
- *Is a minor collection free because it is "minor"?* No. Under Serial, Parallel and G1 it stops every application thread; it is short only when little survives [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java) ([Q09.04](#q09-04)).
- *What triggers a full collection under Serial without any explicit call?* The old generation's free space no longer covers the expected promotion of the next young collection, so Serial runs a full collection instead; the lab's 30 MB live set in a 64 MB heap logs `Pause Full (Allocation Failure)` again and again [Src: HotSpot jdk-25-ga, serialHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/serialHeap.cpp) [Lab: GenerationsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s02/GenerationsTest.java).
- *Does `System.gc()` count as major?* Under Serial, Parallel and G1 it is a full collection by default, logged with the cause `System.gc()`; with `-XX:+ExplicitGCInvokesConcurrent` on G1 it becomes `Pause Young (Concurrent Start) (System.gc())` and a concurrent cycle [Lab: ExplicitGcTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s01/ExplicitGcTest.java).

**Trap to avoid.** Treating "major", "old" and "full" as synonyms. Name the collector and quote the pause kind from its log: `Pause Young (Mixed)`, `Pause Full (G1 Compaction Pause)` and ZGC's `Major Collection` are three different events.

</details>

<a id="q09-07"></a>
### Q09.07 · Difference · Mark-sweep vs mark-compact vs copying: fragmentation, what each costs, and where HotSpot uses each

Compare the three classic ways a tracing collector reclaims memory. What does each cost, which one fragments the heap, and which of them do HotSpot's collectors use in Java 25?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** All three first mark the live objects. **Mark-sweep** then turns the gaps between live objects into free lists without moving anything: cheap per collection, but it reads the whole heap and leaves the free space in holes, which is **fragmentation**. **Mark-compact** slides the live objects together so free space is one block again, at the cost of several passes over the heap and a rewrite of every reference, all in a pause. **Copying** moves the live objects into an empty space as it finds them: its cost follows the live objects only, but it needs that empty space. In Java 25, young and mixed collections copy, Serial, Parallel and G1 full collections mark-compact, ZGC and Shenandoah copy concurrently, and no collector sweeps: the last one that did, CMS, was removed in Java 14.

**Full explanation.** The comparison on the criteria that decide where each one fits:

| | Mark-sweep | Mark-compact | Copying |
|---|---|---|---|
| Work grows with | live objects (mark), then the whole heap (sweep) | live objects, references and the heap (address-order walks) | live objects only |
| Free space afterwards | holes, found through free lists | one block, pointer-bump allocation | the whole source space, pointer-bump allocation |
| Extra space needed | none | none | an empty to-space or free regions |
| Best when | moving is impossible or too costly | most of the space is live and must be defragmented | most of the space is dead (young objects) |

[Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html) [Src: HotSpot jdk-25-ga, serialFullGC.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/serialFullGC.hpp) [Lab: SlotHeapTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/SlotHeapTest.java)

The lab's slot model makes the costs concrete ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)): in a 64-slot heap of 2-slot objects, a sweep that frees every other object leaves 32 free slots whose largest hole is 2, so a 4-slot request fails; compacting the same heap leaves one 32-slot block and the request fits; evacuating a heap with 16 live objects copies 32 slots while the sweep visited all 64 [Lab: SlotHeapTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/SlotHeapTest.java).

Where HotSpot uses each follows from the generational bet ([Q09.04](#q09-04)). Young objects are mostly dead, so copying them is cheap, and the survivor spaces are the to-space [Src: HotSpot jdk-25-ga, defNewGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/defNewGeneration.cpp). G1 copies old regions too, but only the ones it picks for being mostly garbage, region by region, so it needs free regions rather than half the heap: "G1 reclaims space mostly by using evacuation" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). A full collection must handle a heap that is mostly live with no spare space, so it compacts in place: Serial's is "a four-phase pointer forwarding algorithm" (mark, compute new addresses, adjust pointers, move) [Src: HotSpot jdk-25-ga, serialFullGC.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/serial/serialFullGC.hpp), and G1's full GC is "an in-place stop-the-world full heap compaction" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html); the lab sees the four phases in Serial's log and G1's `Phase 1: Mark live objects` to `Phase 4: Compact heap` [Lab: AlgorithmLogsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/AlgorithmLogsTest.java). CMS was HotSpot's mark-sweep old generation, with free lists and a long compacting fallback when fragmentation got too bad; it was deprecated in Java 9 and removed in Java 14 [Doc: JEP 291](https://openjdk.org/jeps/291) [Doc: JEP 363](https://openjdk.org/jeps/363) ([Q09.12](#q09-12)).

**Code.** The slot model's three operations on the same fragmented heap, as the lab asserts them:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/s03/SlotHeapTest.java
    @Test
    @DisplayName("M09 §3 · mark-sweep frees half the heap in holes too small for a four-slot object")
    void sweep_leavesFragmentedFreeSpace() {
        int visited = heap.sweep(LIVE);

        assertThat(visited).isEqualTo(64); // the sweep reads the whole heap, live or dead
        assertThat(heap.freeSlots()).isEqualTo(32);
        assertThat(heap.largestFreeRun()).isEqualTo(2);
        assertThat(heap.allocate("big", 4)).isFalse(); // enough free space, no hole big enough
    }

    @Test
    @DisplayName("M09 §3 · mark-compact slides live objects together, so the same request fits")
    void compact_removesTheHoles() {
        var forwarding = heap.compact(LIVE);

        assertThat(forwarding)
                .hasSize(16)
                .containsEntry("o0", 0)
                .containsEntry("o2", 2)
                .containsEntry("o30", 30);
        assertThat(heap.largestFreeRun()).isEqualTo(32);
        assertThat(heap.bumpPointer()).isEqualTo(32); // allocation can bump from here
        assertThat(heap.allocate("big", 4)).isTrue();
    }
```

The model counts slots, not nanoseconds: the point is which operation reads what, and that compaction, unlike the sweep, leaves room for an object larger than any hole.

**Follow-ups an interviewer will ask.**
- *Why not copy the old generation too?* Copying costs what is live, and an old generation is mostly live; a copying old generation would also need an empty space as large as its live data. G1 copies only old "collection set candidate regions" chosen for "high collection efficiency" (little live data), a few per mixed collection [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)).
- *Does fragmentation still exist in Java 25?* The classic kind, free space in unusable holes, went with CMS. What remains is per-region waste: a humongous object leaves the rest of its last region unusable "until the entire object is reclaimed" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html), and Parallel's per-thread promotion buffers "can cause a fragmentation effect" [Doc: GC Tuning Guide 25, Parallel Collector](https://docs.oracle.com/en/java/javase/25/gctuning/parallel-collector1.html).
- *How do ZGC and Shenandoah copy without long pauses?* They copy while the application runs and use a load barrier so that a thread reading a reference to a moved object gets the new address ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers), [Q09.16](#q09-16)).
- *What does moving objects cost the application besides the pause?* Every reference to a moved object must be updated, which a full collection does in its own pass, and every reference store in the application runs a write barrier so a young collection can find old-to-young references without reading the old generation ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections), [Q09.09](#q09-09)).

**Trap to avoid.** "Copying is slow because it copies the whole heap." It copies only the live objects and never reads the dead ones, which is why it is the young generation's algorithm.

</details>

<a id="q09-08"></a>
### Q09.08 · Concept · Concurrent marking and the tri-color invariant: the lost-object race, SATB and incremental update barriers

A collector that marks live objects while the application keeps running can free an object the application still uses. Explain how, with the three marking colors, and how the two classic barriers, snapshot-at-the-beginning (SATB) and incremental update, prevent it. Which one does each HotSpot collector use?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Marking colors every object **white** (not reached), **grey** (reached, fields not scanned) or **black** (reached and scanned), and frees what is still white at the end. While marking runs concurrently, an object is lost only if the application does two things: it stores a reference to a white object into a black one, which the marker will not scan again, *and* it erases every path to that object from grey objects. A barrier breaks one of the two conditions. **SATB** records the old value of every overwritten reference (a pre-write barrier), so everything reachable when marking started stays visible; **incremental update** records the object a reference was stored into (a post-write barrier) so the marker scans it again. G1, Shenandoah and generational ZGC use SATB; CMS used incremental update, and CMS was removed in Java 14.

**Full explanation.** The race needs both stores, which is why one barrier is enough ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)). In the lab's model, with root A → B → C: the marker scans A (A black, B grey), the application stores C into A and clears B's reference to C, and marking ends with C white although A still points at it; with either barrier, C ends marked [Lab: TriColorMarkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/TriColorMarkingTest.java).

| | SATB | Incremental update |
|---|---|---|
| Condition it breaks | the erased path: the overwritten value is queued for the marker | the store into a black object: the holder is scanned again |
| Barrier | pre-write, reads the field's old value | post-write, notes the holder (CMS: dirties its card) |
| Active when | only while marking runs; outside marking it returns at once | CMS: its card marks on every store, rescanned for marking |
| Cost at the end of marking | small: nothing to rescan except queued values | the remark pause rescans everything dirtied since marking started |
| Precision | objects that die during marking stay marked until the next cycle (**floating garbage**) | less floating garbage |
| Java 25 | G1, Shenandoah, generational ZGC | none (CMS, removed in Java 14) |

[Src: HotSpot jdk-25-ga, g1BarrierSet.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1BarrierSet.inline.hpp) [Src: HotSpot jdk-25-ga, shenandoahBarrierSet.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shenandoah/shenandoahBarrierSet.hpp) [Src: HotSpot jdk-11+28, concurrentMarkSweepGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-11%2B28/src/hotspot/share/gc/cms/concurrentMarkSweepGeneration.cpp) [Doc: JEP 439](https://openjdk.org/jeps/439) [Doc: JEP 363](https://openjdk.org/jeps/363)

G1 states its choice: marking "takes a virtual snapshot of the heap at the time of the Concurrent Start pause", and objects that die during marking "are still considered live for the purpose of space reclamation", which buys "better latency during the Remark pause" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). That is the trade: SATB keeps the final stop-the-world step short and predictable, and pays in memory that is reclaimed one cycle late. Incremental update reclaims more per cycle but makes the remark pause grow with how much the application wrote during marking, which is the pause a latency-oriented collector most wants to bound.

**Code.** The lab's model runs the same race with each barrier, then a second race in which B dies during marking:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m09/s03/TriColorMarkingTest.java
    @ParameterizedTest
    @EnumSource(
            value = Barrier.class,
            names = {"SATB", "INCREMENTAL_UPDATE"})
    @DisplayName("M09 §3 · an SATB or incremental-update barrier keeps the moved object marked")
    void eitherBarrier_keepsTheObject(Barrier barrier) {
        var marking = lostObjectRace(barrier);

        Set<String> marked = marking.finishMarking();

        assertThat(marked).containsAll(marking.reachableNow()).contains("C");
    }

    @Test
    @DisplayName(
            "M09 §3 · SATB keeps an object that died during marking (floating garbage); incremental update does not")
    void satb_retainsFloatingGarbage() {
        Set<String> withSatb = unlinkDuringMarking(Barrier.SATB);
        Set<String> withIncrementalUpdate = unlinkDuringMarking(Barrier.INCREMENTAL_UPDATE);

        assertThat(withSatb).contains("B"); // unreachable since the store, still marked live this cycle
        assertThat(withIncrementalUpdate).doesNotContain("B");
    }
```

The model is deterministic on purpose: the question is what each barrier does given the race, not whether a real JVM happens to produce the race during a test.

**Follow-ups an interviewer will ask.**
- *Why must both conditions hold?* If a grey object still has a path to the white one, the marker reaches it when it scans that grey object; if the white object was never stored into a black one, the application cannot be using it through a scanned object. Only both together hide a reachable object ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)) [Lab: TriColorMarkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s03/TriColorMarkingTest.java).
- *Does generational ZGC mark with load barriers?* Not any more. JEP 439 moved marking from load barriers to store barriers: "Unlike non-generational ZGC, Generational ZGC uses a snap shot at the beginning (SATB) marking algorithm", and its store barriers "report to-be-overwritten field values to the GC", only the first time a field is written within a marking cycle [Doc: JEP 439](https://openjdk.org/jeps/439). Its load barriers now only fix up relocated addresses ([Q09.16](#q09-16)).
- *What does reading a `WeakReference` during marking have to do with SATB?* `get()` can hand the application an object that was not in the snapshot, so G1 queues the returned referent as if it were an overwritten value [Src: HotSpot jdk-25-ga, g1BarrierSet.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1BarrierSet.inline.hpp) ([§7](#7-reference-types-cleaner-and-the-end-of-finalization)).
- *Do barriers run in GC threads?* No: in the application's own threads, inside every reference store the interpreter or the JIT executes; G1's SATB barrier only checks a flag while marking is off, and fills a per-thread queue while it is on [Src: HotSpot jdk-25-ga, satbMarkQueue.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/satbMarkQueue.hpp).

**Trap to avoid.** "Concurrent marking takes a snapshot, so it is exact." The snapshot is the reason it is *not* exact: SATB guarantees that nothing live is freed, and accepts that some garbage survives one more cycle.

</details>

<a id="q09-09"></a>
### Q09.09 · Concept · Card tables and remembered sets: how a young collection avoids scanning the whole old generation

A young collection must find every reference into the young generation, including references from old objects. Scanning a multi-gigabyte old generation on every young pause would defeat the purpose. How do Serial, Parallel and G1 avoid it, and what does that cost the application?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** They make the application record where cross-generation references might be, at the moment it writes them. The heap is divided into **cards** of 512 bytes, each with one byte in a **card table**; a **post-write barrier** on every reference store marks the card of the updated field dirty. A Serial or Parallel young collection then treats only the objects on dirty old cards as extra roots. G1 goes one step further: it turns dirty cards into a **remembered set** for the regions it may collect, "the set of locations outside the collection set that contain references into the collection set". The cost is a barrier on every reference store, plus, in G1, refinement threads and the memory of the remembered sets.

**Full explanation.** The card table is a byte array, one `uint8_t` per card, in which 0 means dirty; the plain barrier that Serial and Parallel use is a single store, `*byte = CardTable::dirty_card_val()`, into the byte for the field's address [Src: HotSpot jdk-25-ga, cardTable.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/cardTable.hpp) [Src: HotSpot jdk-25-ga, cardTableBarrierSet.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/cardTableBarrierSet.inline.hpp). The barrier does not look at what was stored, so it costs the same for every store, and a young collection reads only the dirty cards of the old generation instead of all of it ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections), [Q09.04](#q09-04)). The card size is the flag `GCCardSizeInBytes`, 512 by default and limited to 128 to 1024 on 64-bit platforms [Src: HotSpot jdk-25-ga, gc_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gc_globals.hpp); the JVM logs it at start-up as `CardTable entry size: 512` under Serial, Parallel, G1 and Shenandoah, and ZGC logs no card table at all [Src: HotSpot jdk-25-ga, cardTable.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/cardTable.cpp) [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java).

G1 needs more than "this card may point somewhere young", because it collects old regions too, a few at a time. Its remembered set records, per region or group of regions, the cards elsewhere that hold references into it; the guide gives the reason for cards rather than exact fields: "often references close together reference objects close together" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Recording works in three steps:

1. **Filter in the barrier.** G1's post-write barrier does nothing when the field's card is young, because every young region is in every collection set and needs no record; otherwise its slow path dirties the card and puts it on a per-thread dirty card queue [Src: HotSpot jdk-25-ga, g1BarrierSet.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1BarrierSet.inline.hpp) ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)).
2. **Refine concurrently.** Refinement threads scan queued cards and add remembered-set entries while the application runs; cards still queued when a pause starts are processed in the pause, within `-XX:G1RSetUpdatingPauseTimePercent` (10) of the pause goal [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
3. **Merge at the pause.** The Merge Heap Roots phase combines the remembered sets of the whole collection set into one, and Evacuate Collection Set treats those cards as roots [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html).

G1 keeps remembered sets "always" for young regions and rebuilds those of old candidate regions only "between the Remark and Cleanup pause" of a marking cycle, which limits their memory to the regions it may actually collect ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Generational ZGC solves the same problem with its own store barriers: "The set of old-to-young generation pointers is called the remembered set", entries are added by the store barrier's slow path, and that path is taken "just once per stored-to object field" between two young marking phases [Doc: JEP 439](https://openjdk.org/jeps/439).

**Follow-ups an interviewer will ask.**
- *Why one byte per card and not one bit?* A byte can be written with one plain store; setting a bit needs a read-modify-write, which is slower and races between threads writing neighbouring cards. The HotSpot type is `typedef uint8_t CardValue` [Src: HotSpot jdk-25-ga, cardTable.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/cardTable.hpp).
- *Can the card size be changed, and why would you?* `-XX:GCCardSizeInBytes=1024` doubles it (the lab's G1 run logs `CardTable entry size: 1024`), and 2048 stops the JVM with "outside the allowed range [ 128 ... 1024 ]" [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java). Larger cards make the table smaller and each dirty card more expensive to scan; it is a knob for measured cases, not a default to change.
- *What does a reference-heavy old generation cost G1?* Many cross-region references mean big remembered sets, more refinement work competing with request threads, and longer Merge Heap Roots phases; `-Xlog:gc+phases=debug` shows that time per pause ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
- *Is the card-marking barrier the same as the SATB barrier?* No. Card marking is a post-write barrier that runs all the time, for generations and regions; SATB is a pre-write barrier that runs only during concurrent marking. A G1 reference store during marking runs both ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers), [Q09.08](#q09-08)).

**Trap to avoid.** "A young collection scans the old generation for references into the young one." It scans only the dirty cards (or, in G1, the remembered set), which is the whole reason the application pays for a write barrier.

</details>

<a id="q09-10"></a>
### Q09.10 · Output · Which collector does each JVM run: one CPU, four CPUs, `-XX:+UseZGC -XX:-ZGenerational`, `-XX:+UseConcMarkSweepGC`?

`Q09_10` prints the processor count and the running collector, named by `RunningCollector.current()` from the `GarbageCollectorMXBean` names ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)). It is started four times with JDK 25 on a Linux machine with 16 GB of memory, with these options and no others: (a) `-XX:ActiveProcessorCount=1`; (b) `-XX:ActiveProcessorCount=4`; (c) `-XX:ActiveProcessorCount=4 -XX:+UseZGC -XX:-ZGenerational`; (d) `-XX:ActiveProcessorCount=4 -XX:+UseConcMarkSweepGC`. What does each run print, and with what exit code?

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/outputs/Q09_10.java
    public static void main(String[] args) {
        System.out.println("processors: " + Runtime.getRuntime().availableProcessors());
        System.out.println("collector: " + RunningCollector.current());
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).**

```text
(a) exit 0
processors: 1
collector: SERIAL

(b) exit 0
processors: 4
collector: G1

(c) exit 0
OpenJDK 64-Bit Server VM warning: Ignoring option ZGenerational; support was removed in 24.0
processors: 4
collector: ZGC

(d) exit 1
Unrecognized VM option 'UseConcMarkSweepGC'
Error: Could not create the Java Virtual Machine.
Error: A fatal exception has occurred. Program will exit.
```

With no collector flag, the JVM picks G1 only on a server-class machine (at least two processors and 1792 MB), so one processor gives Serial. `ZGenerational` is obsolete in Java 25, so it is ignored with a warning and ZGC runs in its only mode, generational. The CMS flag was removed, so the JVM refuses to start and `main` never runs. (The warning is the vendor's VM name; an Oracle JDK prints `Java HotSpot(TM)` instead of `OpenJDK`.)

**Full explanation.** The lab runs `Q09_10` in a child JVM for each case and asserts these lines and exit codes exactly [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java). One rule per run:

- **(a) and (b): ergonomics.** "Garbage-First (G1) Collector on server-class machines, Serial Collector otherwise", where server-class means "two or more processors and physical memory larger than or equal to 1792 MB" [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html). `-XX:ActiveProcessorCount` overrides the processor count the JVM detects [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java), and `availableProcessors()` reports the overridden count, as the first line of each run shows. In a container, the CPU limit plays the same role, which is [§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)'s Production scenario.
- **(c): an obsolete flag.** JEP 474 made generational the default mode in Java 23 and deprecated the option; JEP 490 removed the non-generational mode in Java 24 "by obsoleting the ZGenerational option", and an obsolete option is "accepted but ignored" with a warning [Doc: JEP 474](https://openjdk.org/jeps/474) [Doc: JEP 490](https://openjdk.org/jeps/490) [Doc: java 25 man page, obsolete options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#obsolete-java-options). The JEP also warns what comes next: the option "will expire in a future release, at which point it will not be recognized by the HotSpot JVM, which will refuse to start" [Doc: JEP 490](https://openjdk.org/jeps/490).
- **(d): a removed flag.** CMS was removed in Java 14 [Doc: JEP 363](https://openjdk.org/jeps/363), and in Java 25 its flag is among the removed options, which result in "an error of: Unrecognized VM option" [Doc: java 25 man page, removed options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#removed-java-options). The JVM exits with status 1 before loading the main class, so a health check never gets a process to probe.

The processor count in (c) and (d) is fixed by the option, so the output does not depend on the machine; the machine's memory matters only for (b), and the test skips that run on a machine with less than 1792 MB [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java).

**Follow-ups an interviewer will ask.**
- *What would (c) do on Java 21?* There, `-XX:+UseZGC` selected the non-generational mode and `-XX:+ZGenerational` was needed for the generational one [Doc: JEP 439](https://openjdk.org/jeps/439), so `-XX:-ZGenerational` simply confirmed the default. The same start script therefore means non-generational ZGC on 21, non-generational ZGC with deprecation warnings on 23 [Doc: JEP 474](https://openjdk.org/jeps/474), and generational ZGC with an "Ignoring option" warning on 24 and 25.
- *And (d) on Java 14?* JEP 363 specified a warning, "Ignoring option UseConcMarkSweepGC; support was removed in <version>", after which "the VM will continue execution using the default collector" [Doc: JEP 363](https://openjdk.org/jeps/363). A flag that once degraded silently now stops the JVM ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one) has both stages).
- *How do you confirm who chose the collector in a running service?* `-XX:+PrintFlagsFinal` shows the selection flag with the origin `{ergonomic}` when the JVM picked it and `{command line}` when it was given; `jcmd <pid> VM.flags` lists the flags in force; the first `-Xlog:gc` line says `Using G1` or `Using Serial` [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java).
- *What if (b) were run with `-XX:+UseG1GC -XX:+UseParallelGC`?* The JVM stops with "Multiple garbage collectors selected": one collector per JVM, fixed at start-up [Lab: CollectorSelectionTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s04/CollectorSelectionTest.java).

**Trap to avoid.** "G1 is the default since Java 9", so (a) prints G1. It is the default on server-class machines only, and a one-CPU JVM runs Serial in every LTS release up to 25 ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)).

</details>

<a id="q09-11"></a>
### Q09.11 · Trade-off · Throughput vs latency vs footprint: Serial, Parallel, G1, ZGC and Shenandoah, and when to change collector
<!-- ledger: system-design-pdf-03-12 -->

What do throughput, latency and footprint mean for a garbage collector, why can no collector win on all three, and how do you decide whether a service should move away from the collector it runs today?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** **Throughput** is the share of CPU time left to the application rather than spent on collection; **latency** is how long the application is stopped or slowed by the collector, per pause and in the tail; **footprint** is the memory the heap and the collector's own structures take. Doing collection work while the application runs shortens pauses but needs barriers in the application's code, collector threads on the same CPUs, and headroom in the heap, so it lowers throughput and raises footprint; doing it all in pauses gives the best throughput and the longest stops. Serial and Parallel sit at the throughput end, ZGC and Shenandoah at the latency end, and G1 in between. Change collector only when a measurement shows the current one misses a goal after the heap has been sized.

**Full explanation.** The GC Tuning Guide expresses the two goals as flags: a pause goal, `-XX:MaxGCPauseMillis`, and a throughput goal, `-XX:GCTimeRatio=<n>`, which targets a GC share of 1/(1+n) of the time; footprint is the third pressure, the heap shrinking once both goals are met [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html). The defaults show where each collector sits: Parallel aims at 1% of time in GC (`GCTimeRatio=99`) and uses no pause goal by default, while G1 accepts about 8% (`GCTimeRatio=12`) and aims at 200 ms pauses ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) [Doc: GC Tuning Guide 25, Parallel Collector](https://docs.oracle.com/en/java/javase/25/gctuning/parallel-collector1.html) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html) [Lab: TuningDefaultsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/TuningDefaultsTest.java).

Each side of the trade, argued:

- **For stop-the-world collection (Serial, Parallel).** All the work happens while nothing else runs, so there is no barrier beyond card marking, no concurrent thread, and no headroom for a cycle in progress. A batch job that only cares when it finishes gets the most work per CPU: the guide recommends Parallel when "peak application performance is the first priority" and "pauses of one second or longer are acceptable" [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html). The cost is a pause that grows with the live set, because the old generation is reclaimed only by full collections ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)).
- **For concurrent collection (ZGC, Shenandoah).** Marking and compaction run while the application runs, so pauses stay short whatever the heap size: ZGC "provides max pause times under a millisecond, but at the cost of some throughput" [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html), and Shenandoah "trades concurrent cpu cycles and space for pause time improvements" [Doc: JEP 189](https://openjdk.org/jeps/189). The costs are load and store barriers in every request thread, collector threads competing for the same cores, and heap headroom "to allow allocations to be serviced while the GC is running" [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html). If the application allocates faster than the cycle reclaims, threads stall for memory instead of pausing, which is latency all the same ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)).
- **G1, the compromise.** Young and mixed collections are pauses sized to a soft goal, marking is concurrent, and the barriers are cheaper than a concurrently compacting collector's: the guide's rule is G1 when "response time is more important than overall throughput" ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)) [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html).

Footprint pulls against both. A larger heap makes collections rarer, which helps throughput, and gives a concurrent collector the headroom it needs, which helps latency; the price is memory, which in a container is a hard limit shared with everything outside the heap ([Q09.24](#q09-24), [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)). Serial has the smallest footprint, which is why it suits a JVM with one CPU and a small heap.

**When to change collector.** The guide's order is: let the JVM choose, then size the heap, and only then change collector [Doc: GC Tuning Guide 25, Available Collectors](https://docs.oracle.com/en/java/javase/25/gctuning/available-collectors.html). In practice:

1. State the goal as a number: the latency objective at p99 or p99.9, or the batch's deadline.
2. Measure the current collector against it with a GC log at production load: pause percentiles and maximum, GC overhead, `Pause Full` and `Evacuation Failure` lines ([Q09.15](#q09-15)).
3. Fix the heap size and the allocation first; many "GC problems" disappear with the right heap or less garbage ([Q09.24](#q09-24), [Q09.26](#q09-26)).
4. Switch only when a goal is still missed for a reason the other collector addresses: G1 pauses over the budget with a large live set → ZGC; a batch job losing time to concurrent work → Parallel; a single-CPU, small-heap process → Serial. Then load-test the switch, watching CPU and memory as well as pauses ([Q09.18](#q09-18) works through a G1-to-ZGC decision).

**Follow-ups an interviewer will ask.**
- *Is lower GC overhead always better latency?* No. Parallel can spend 1% of the time in GC as one multi-second pause every hour, which a latency objective counts as a failure; G1 can spend 8% in many short pauses that a p99 never sees. Overhead and pause distribution are separate measurements ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).
- *Why does a low-latency collector sometimes make p99 worse?* Under CPU saturation, its concurrent threads and barriers take CPU from request threads, and allocation stalls appear when the cycle cannot keep up; neither shows as a long pause, both show as slow requests ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers), [Q09.17](#q09-17)).
- *How does this relate to latency and throughput in system design?* It is the same tension at a smaller scale: work batched into one stop maximizes work per unit of resource and lengthens the worst wait, while work spread out keeps waits short at the price of overhead. The service-level version, with queues and batching, belongs to the system-design modules; here the collector is one of the queues.
- *Should every service pick its collector explicitly?* Yes in production: the ergonomic choice depends on the machine or pod, so the same image can run Serial in one environment and G1 in another ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one), [Q09.10](#q09-10)).

**Trap to avoid.** Ranking collectors as better or worse. Each one is a point on the same three axes, and the right one depends on the goal you can measure, not on the collector's newest release note.

</details>

<a id="q09-12"></a>
### Q09.12 · Difference · G1 vs CMS: what G1 replaced, why CMS was deprecated and removed, and what that means for old start scripts
<!-- ledger: honeywell-optum-md-01-35 -->

An older study guide asks: "How does G1 work, and why is it said to beat CMS for large heaps?" Correct the premise for Java 25, compare the two collectors, and say what happens to a service whose start script still carries CMS flags.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The premise is out of date: CMS was deprecated in Java 9 and removed in Java 14, so in Java 25 there is nothing to compare G1 with, and a CMS flag stops the JVM at start-up. Historically, CMS (Concurrent Mark Sweep) collected the old generation by marking concurrently and then **sweeping** without moving objects, which kept pauses short until fragmentation forced a long compacting full collection. G1 divides the heap into regions and reclaims old space by **evacuating** the regions with the most garbage in short pauses aimed at a pause-time goal, so it compacts as it goes. G1 was designed as CMS's successor, but "beats CMS" was never universal: the JEP that deprecated CMS conceded that for some applications CMS "might always outperform G1".

**Full explanation.** The two designs, side by side:

| | CMS (Java 8, removed in 14) | G1 (default on server-class machines since 9) |
|---|---|---|
| Heap layout | contiguous young and old generations | equal-size regions with roles (eden, survivor, old, humongous) |
| Young collections | ParNew: parallel, stop-the-world copying | young evacuation pauses, sized to the pause goal |
| Old reclamation | concurrent mark, then concurrent sweep into free lists; no compaction | concurrent mark, then mixed collections that evacuate the emptiest old regions |
| Marking barrier | incremental update; remark rescans dirtied cards | SATB; short Remark |
| Fragmentation | yes: free space in holes, until a compacting full collection | only per-region waste (humongous tails) |
| When it falls behind | "concurrent mode failure", then a full stop-the-world collection | evacuation failure, then a full GC, parallel since Java 10 |

[Src: HotSpot jdk-11+28, cmsHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-11%2B28/src/hotspot/share/gc/cms/cmsHeap.cpp) [Src: HotSpot jdk-11+28, compactibleFreeListSpace.hpp](https://github.com/openjdk/jdk/blob/jdk-11%2B28/src/hotspot/share/gc/cms/compactibleFreeListSpace.hpp) [Src: HotSpot jdk-11+28, concurrentMarkSweepGeneration.cpp](https://github.com/openjdk/jdk/blob/jdk-11%2B28/src/hotspot/share/gc/cms/concurrentMarkSweepGeneration.cpp) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Doc: JEP 307](https://openjdk.org/jeps/307)

The large-heap argument comes from the fragmentation row ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)). CMS never moved old objects, so on a big heap that ran for days its free space broke into holes, and when a promotion found no hole large enough, the fallback was a stop-the-world compaction of the whole old generation, whose length grew with the heap. G1 copies live objects out of the regions it collects, so it compacts a few regions at a time and rarely needs the whole-heap fallback ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects), [Q09.13](#q09-13)).

The removal was about engineering cost, not a benchmark. JEP 291 deprecated CMS in Java 9 to "reduce the maintenance burden of the GC code base and accelerate new development", noting that "the G1 garbage collector is intended, in the long term, to be a replacement for most uses of CMS", and listing as a risk that "for some applications CMS is a very good fit and might always outperform G1" [Doc: JEP 291](https://openjdk.org/jeps/291). JEP 363 removed it in Java 14 because "no credible contributors stepped up to take on the maintenance of CMS", and because the remaining collectors, "if they do not surpass CMS's performance, have a small enough overhead that it is now safe to remove CMS"; it also calls G1 "the intended successor to CMS since JDK 6" [Doc: JEP 363](https://openjdk.org/jeps/363). The fair modern comparison for a latency-sensitive service is G1 against ZGC ([Q09.18](#q09-18)).

**What happens to an old start script.** In Java 25, `-XX:+UseConcMarkSweepGC` is a removed option and the JVM exits with "Unrecognized VM option" before `main` ([Q09.10](#q09-10)). The tuning flags that came with it fail the same way: the lab's JDK 25 rejects `-XX:+UseParNewGC`, `-XX:CMSInitiatingOccupancyFraction=70`, `-XX:+UseCMSInitiatingOccupancyOnly`, `-XX:+CMSParallelRemarkEnabled` and `-XX:+CMSClassUnloadingEnabled`, each with "Unrecognized VM option" [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java). The migration the tuning guide gives for G1 is to remove the old GC options and set only the heap size and, if needed, the pause goal, because a fixed young size "practically disables pause-time control" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).

**Follow-ups an interviewer will ask.**
- *What is G1's counterpart of `CMSInitiatingOccupancyFraction`?* The Initiating Heap Occupancy Percent: G1 computes it adaptively by default, and `-XX:InitiatingHeapOccupancyPercent` is only its starting value unless `-XX:-G1UseAdaptiveIHOP` makes it fixed ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Start without it, and fix it only when logs show marking starting too late.
- *Was the Java 14 upgrade dangerous in the same way?* Differently: JEP 363 specified that the CMS flag would print a warning and "the VM will continue execution using the default collector" [Doc: JEP 363](https://openjdk.org/jeps/363), so a service could run G1 with CMS-era tuning flags it no longer obeyed. Today the failure is loud instead of silent.
- *Does G1 never fragment?* It can still fail to place a humongous object, which needs contiguous free regions, and the tuning guide notes a full GC can then happen "before all Java heap memory has been exhausted" ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects), [Q09.14](#q09-14)) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
- *Which young collector did CMS use?* ParNew: in Java 11's sources the CMS heap pairs a `ParNewGeneration` with the CMS old generation and registers memory managers named `ParNew` and `ConcurrentMarkSweep` [Src: HotSpot jdk-11+28, cmsHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-11%2B28/src/hotspot/share/gc/cms/cmsHeap.cpp), the two names Java 8 GC dashboards show.

**Trap to avoid.** Answering the question as asked, with a G1-versus-CMS benchmark story. In Java 25, CMS is not an option, and a CMS flag is a start-up failure; say so first, then explain the history.

</details>

<a id="q09-13"></a>
### Q09.13 · Concept · How G1 works: regions, the collection set, the pause-time goal, concurrent marking and mixed collections

Walk through how G1 manages a heap from start-up to steady state: how the heap is laid out, what one pause collects, how it tries to meet `-XX:MaxGCPauseMillis`, and how old-generation space comes back without a full collection.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** G1 splits the heap into equal **regions**, aiming at about 2048 of them with the size clamped to 1–32 MB by default, and gives each a role: eden, survivor, old or humongous. Every pause evacuates a **collection set**: all young regions, plus, in **mixed** collections, the old regions with the most garbage, copying their live objects into free regions. It meets its soft pause goal mainly by choosing how many eden regions to allow. Old space is found by **concurrent marking**, started when old occupancy reaches the Initiating Heap Occupancy Percent and ended by short Remark and Cleanup pauses; the mixed collections that follow reclaim the emptiest old regions first, hence "Garbage-First". A full, whole-heap compaction is only the fallback when evacuation fails.

**Full explanation.** One G1 life cycle, in the order the log shows it ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects) has each mechanism in full):

1. **Regions.** Region size is the maximum heap divided by 2048, clamped to 1–32 MB and rounded up to a power of two, fixed at start-up: 1 MB for a 2 GB heap, 4 MB for 8 GB, 32 MB from 64 GB [Src: HotSpot jdk-25-ga, g1HeapRegion.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1HeapRegion.cpp) [Lab: G1RegionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1RegionsTest.java). Roles are assigned when a free region is handed out, so the generations are sets of regions whose sizes change after every pause [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html).
2. **Young-only phase.** Allocation fills eden regions; when they are used up, a `Pause Young (Normal)` copies live objects into survivor or old regions by age. After each pause G1 predicts, from earlier pauses, how many eden regions the next one can collect within `MaxGCPauseMillis` (200 ms by default), between 5% and 60% of the heap [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html).
3. **Remembered sets.** To copy objects out of a region without scanning the rest of the heap, G1 keeps, from the write barrier and refinement threads, the cards outside the collection set that point into it ([Q09.09](#q09-09)).
4. **Concurrent marking.** When old occupancy reaches IHOP (adaptive by default), the next young pause is a `Concurrent Start`, and marking traces the whole heap concurrently with the SATB barrier ([Q09.08](#q09-08)). `Pause Remark` finishes marking, processes references, unloads classes and "reclaims completely empty regions"; `Pause Cleanup` decides whether space reclamation follows [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html).
5. **Space reclamation.** One `Prepare Mixed` young pause, then `Pause Young (Mixed)` collections, each adding old candidate regions ranked by efficiency (little live data, few incoming references): at least a share sized by `G1MixedGCCountTarget` (8), more while the prediction fits the goal, and an optional part if time is left. The phase ends when what is left would free less than `G1HeapWastePercent` (5) of the heap ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)).
6. **Fallback.** If a pause cannot find free regions to copy into, it logs `Evacuation Failure: Allocation`; if collection frees nothing, G1 runs `Pause Full (G1 Compaction Pause)`, a parallel in-place compaction of the whole heap [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Doc: JEP 307](https://openjdk.org/jeps/307).

In the lab, a cache refreshed half at a time in a 128 MB heap logs the pauses in exactly this order, from `Pause Young (Normal)` through `Pause Young (Mixed)`, and the same workload with twice the live data ends in an evacuation failure and a full GC [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java). [Q09.15](#q09-15) reads such a log line by line.

Large objects follow their own path: an object larger than half a region is **humongous**, allocated directly in contiguous old regions, never copied by young or mixed pauses, and reclaimed when dead at Remark, at a full GC or, for primitive arrays only, at a young pause ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects), [Q09.14](#q09-14)).

**Follow-ups an interviewer will ask.**
- *Why "Garbage-First"?* Because mixed collections take the old regions with the most garbage first: they free the most space for the least copying, so the pause buys the most memory. The guide: G1 "reclaims space in the most efficient areas first (that is the areas that are mostly filled with garbage, therefore the name)" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html).
- *Can you set `MaxGCPauseMillis=10` and get 10 ms pauses?* Often, at a price: G1 shrinks eden to meet the goal, so collections come far more often and objects are copied before they die. In the lab, a 1 ms goal turned 5 young pauses into 52 to 57 for the same work [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java). The goal is also soft: G1 meets it "with high probability", never with certainty, and the full GC ignores it.
- *What does G1 cost compared with Parallel?* The SATB and card barriers in application threads, refinement and marking threads, and remembered-set memory; in exchange, the old generation is reclaimed in bounded pieces instead of whole-heap pauses ([Q09.11](#q09-11)). A later, non-LTS release lowers part of that cost ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one), Version notes).
- *Which options should a G1 service set?* The heap size and, if the default does not fit, the pause goal; fixing the young size with `-Xmn` or `-XX:NewRatio` "practically disables pause-time control" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).

**Trap to avoid.** Describing G1 as "a concurrent collector". Its marking is concurrent; its copying, young and mixed, happens in stop-the-world pauses. That is the difference between G1 and ZGC ([Q09.16](#q09-16)).

</details>

<a id="q09-14"></a>
### Q09.14 · Production scenario · p99 latency jumps whenever a report endpoint runs; the G1 log shows humongous allocations and a full GC

*As the interviewer frames it:* "A reporting service runs Java 25 with G1, `-Xmx4g` and no other GC options. Normal p99 across endpoints is 90 ms. Whenever someone runs the monthly export (it loads about 500,000 rows into an `ArrayList`, writes them as CSV into a `ByteArrayOutputStream`, and returns `toByteArray()` as the response body), p99 of *every* endpoint rises above 1 second for several minutes. The GC log for those minutes has many pauses with the cause `G1 Humongous Allocation` and one `Pause Full (G1 Compaction Pause)` of 1.4 s. Nothing else changed." What is happening, how do you prove it, and what do you change?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The export allocates arrays larger than half a G1 region. With `-Xmx4g`, regions are 2 MB, so every array over 1 MB is **humongous**: allocated directly in contiguous old regions, each allocation checked against the marking threshold, and, for the `ArrayList`'s `Object[]`, not reclaimable at young pauses. A `ByteArrayOutputStream` that grows by doubling, plus the final `toByteArray()` copy, produces a chain of ever larger humongous arrays. They fill old regions, trigger early concurrent cycles (the `G1 Humongous Allocation` causes) and, when no contiguous free regions are left, an evacuation failure and a full GC that stops every endpoint. Prove it with `Humongous regions` counts and the allocation site; fix it by streaming the CSV in chunks smaller than half a region.

**Full explanation.**

*Symptoms.* Latency rises on all endpoints, not only on the export, which points at something that stops the whole JVM. The timing follows one request type, and the GC log's causes name humongous allocations, ending in a full GC.

*Ranked hypotheses.*
1. **Humongous allocation churn from the export** (most likely, the log already names it). Region size for a 4 GB heap is 2 MB [Lab: G1RegionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1RegionsTest.java), and an object strictly larger than half a region is humongous [Src: HotSpot jdk-25-ga, g1CollectedHeap.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1CollectedHeap.hpp). Two sources in this endpoint: `ByteArrayOutputStream` starts at 32 bytes and, when full, copies its buffer into one with the old capacity as preferred growth, that is, about double [Src: JDK 25, java.io.ByteArrayOutputStream](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/io/ByteArrayOutputStream.java), so a 60 MB CSV passes through buffers of about 1, 2, 4, 8, 16, 32 and 64 MB, every one of them above 1 MB once its 16-byte header is counted, then `toByteArray()` copies the content once more [Src: JDK 25, java.io.ByteArrayOutputStream](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/io/ByteArrayOutputStream.java); and the `ArrayList` grows its `Object[]` by half each time [Src: JDK 25, java.util.ArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/ArrayList.java), which passes 1 MB at about 260,000 compressed references. Every humongous allocation checks IHOP and may force a Concurrent Start pause [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html); dead `byte[]`s can be reclaimed eagerly at young pauses, but dead `Object[]`s keep their regions until Remark or a full GC [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java). A humongous object also needs *contiguous* free regions, so a full GC can come "before all Java heap memory has been exhausted" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
2. **Ordinary old-generation exhaustion** (marking too late for a promotion burst, [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)'s Production scenario). It ends in the same full GC, but its log shows `Old regions` growing, not `Humongous regions`, and `G1 Evacuation Pause` causes.
3. **Not GC at all**: the export saturating CPU, a connection pool or a lock. Then pause times would not account for the latency, which the comparison in the next step settles ([Q09.25](#q09-25)).

*Confirming evidence.*
- `-Xlog:gc,gc+heap=info` (switchable at run time with `jcmd <pid> VM.log`): the `Humongous regions: X->Y` line of each pause climbing while the export runs and high compared with `Old regions`; pause causes `(G1 Humongous Allocation)`; and before the full GC, a young pause with `(Evacuation Failure: Allocation)` [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html) [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java).
- `-Xlog:gc+humongous=debug`: one line per humongous region with its size and whether it is an eager-reclaim candidate ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)).
- The allocation site: a JFR recording with the default settings samples allocations with stack traces (`jdk.ObjectAllocationSample`), which should point at the export's `ByteArrayOutputStream.ensureCapacity` and `ArrayList.grow` frames. `jdk.ObjectAllocationOutsideTLAB` records every allocation made outside a TLAB, which includes every humongous one because TLABs are capped at half a region, but it is off in both shipped settings files (`default.jfc`, `profile.jfc`) and must be enabled for the recording [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc) [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp) [Src: HotSpot jdk-25-ga, g1CollectedHeap.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1CollectedHeap.hpp). [10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control) covers the recording.
- The timeline: the full GC's 1.4 s and the cluster of humongous pauses line up with the latency spike and with the export's request log.

*Fix.* In order of preference:
1. **Stop building the report in one array.** Write rows to the response's `OutputStream` as they are produced, or keep the content in chunks each smaller than half a region, and page the query instead of loading 500,000 rows into one list. No object above 1 MB means no humongous allocation at all; [Exercise 09.3](#ex09-3) does exactly this and derives the chunk size from the region size the JVM reports, not from a constant.
2. If the code cannot change soon: a larger `-XX:G1HeapRegionSize` raises the threshold (with 16 MB regions, only objects over 8 MB are humongous), at the cost of "more live objects to evacuate per region" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html), and it does not help with the 64 MB buffer; a larger heap buys free regions. Both treat the symptom.
3. Not a fix: raising `MaxGCPauseMillis`, or moving the export to a different time. The first changes nothing about humongous allocation; the second moves the incident.

*Prevention and monitoring.* Alert on any `Pause Full` and on `Humongous regions` above a share of the heap; add the export to a load test with GC logging on; review code for whole-response buffers (`ByteArrayOutputStream`, `StringBuilder`, `toByteArray()`, `readAllBytes()`) on endpoints whose output size depends on the data; for exports that grow with the business, generate the file asynchronously and stream it, so its size never meets the heap.

**Follow-ups an interviewer will ask.**
- *Would pre-sizing the `ByteArrayOutputStream` be enough?* It removes the doubling chain, but the buffer and the `toByteArray()` copy are each still a 60 MB humongous object, so the export still lands in old regions and can still trigger marking. Streaming removes the problem; pre-sizing makes it smaller.
- *Why did other endpoints slow down before the full GC?* The early Concurrent Start pauses and the extra marking cycles take pause time and CPU from every request, and humongous regions are space the young generation cannot use, so young pauses come more often ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)).
- *Would ZGC avoid this?* ZGC has its own large-object handling and no half-region rule, but a 64 MB transient buffer per request still costs allocation rate and headroom; switching collectors to hide an allocation pattern trades a known fix for an unmeasured change ([Q09.18](#q09-18)).
- *How is this different from the traffic-peak full GC?* There, normal objects were promoted faster than marking could reclaim them; here, a single request type allocates objects that bypass the young generation altogether. The log separates them by the `Humongous regions` line and the pause causes ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)).

**Trap to avoid.** "Increase the heap." A bigger heap also gets bigger regions, which helps only by accident, and leaves the per-request allocation pattern in place; find the allocation site first.

</details>

<a id="q09-15"></a>
### Q09.15 · Concept · Reading a G1 GC log: pause kinds, causes, heap before and after, and the numbers to compute from it

Below is the start of a real G1 log from a small service-like workload (`-XX:+UseG1GC -Xms128m -Xmx128m -Xlog:gc:stdout:uptime,level,tags`, JDK 25). Explain what each part of a line means, what this log says about the application, and which numbers you would compute from a production log like it.

```text
[0.004s][info][gc] Using G1
[0.044s][info][gc     ] GC(0) Pause Young (Normal) (G1 Evacuation Pause) 29M->7M(128M) 5.425ms
[0.065s][info][gc     ] GC(1) Pause Young (Normal) (G1 Evacuation Pause) 57M->17M(128M) 4.687ms
[0.080s][info][gc     ] GC(2) Pause Young (Normal) (G1 Evacuation Pause) 71M->28M(128M) 5.009ms
[0.095s][info][gc     ] GC(3) Pause Young (Normal) (G1 Evacuation Pause) 83M->40M(128M) 5.125ms
[0.108s][info][gc     ] GC(4) Pause Young (Normal) (G1 Evacuation Pause) 92M->52M(128M) 4.246ms
[0.120s][info][gc     ] GC(5) Pause Young (Normal) (G1 Evacuation Pause) 99M->62M(128M) 3.793ms
[0.128s][info][gc     ] GC(6) Pause Young (Normal) (G1 Evacuation Pause) 104M->71M(128M) 2.108ms
[0.136s][info][gc     ] GC(7) Pause Young (Concurrent Start) (G1 Evacuation Pause) 107M->78M(128M) 2.258ms
[0.136s][info][gc     ] GC(8) Concurrent Mark Cycle
[0.142s][info][gc     ] GC(9) Pause Young (Normal) (G1 Evacuation Pause) 109M->85M(128M) 1.605ms
[0.147s][info][gc     ] GC(10) Pause Young (Normal) (G1 Evacuation Pause) 112M->91M(128M) 1.380ms
[0.147s][info][gc     ] GC(8) Pause Remark 91M->67M(128M) 0.329ms
[0.150s][info][gc     ] GC(11) Pause Young (Normal) (G1 Evacuation Pause) 91M->72M(128M) 1.208ms
[0.155s][info][gc     ] GC(12) Pause Young (Normal) (G1 Evacuation Pause) 109M->80M(128M) 1.664ms
[0.155s][info][gc     ] GC(8) Pause Cleanup 80M->80M(128M) 0.016ms
[0.161s][info][gc     ] GC(13) Pause Young (Prepare Mixed) (G1 Evacuation Pause) 111M->86M(128M) 2.248ms
[0.161s][info][gc     ] GC(8) Concurrent Mark Cycle 24.794ms
[0.165s][info][gc     ] GC(14) Pause Young (Mixed) (G1 Evacuation Pause) 113M->82M(128M) 2.150ms
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Each pause line gives, in order: when it ended (uptime), the collection id, the pause kind, the cause, the heap used before and after and the heap's capacity, and the pause duration. This log shows a G1 cycle from start to finish: young pauses whose floor (heap after) rises as the application builds long-lived data, a Concurrent Start when the old generation crossed the marking threshold, a concurrent mark that runs between young pauses, Remark and Cleanup pauses that carry the cycle's id, and then Prepare Mixed and Mixed pauses reclaiming old regions. From a production log you compute four numbers: allocation rate, the trend of the heap after young pauses, GC overhead, and pause percentiles with the maximum.

**Full explanation.** The log above is the lab's `CacheChurnWorkload` (a 40 MB cache built, then refreshed half at a time) from one run on 2026-12-09 with JDK 25.0.5.1; times and sizes vary between runs [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java). The fields of one line are [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)'s: the line is printed when the pause ends, the sizes are truncated to whole megabytes, and the duration does not include the time threads needed to reach the safepoint ([§9](#9-safepoints-and-time-to-safepoint)) [Src: HotSpot jdk-25-ga, gcTraceTime.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcTraceTime.cpp). Read top to bottom, the log tells this story:

1. **`Using G1`**: the collector, here chosen on the command line. If a service's log says `Using Serial`, stop and read [§4](#4-hotspot-collectors-and-how-the-jvm-picks-one) first.
2. **GC(0)–GC(6), `Pause Young (Normal) (G1 Evacuation Pause)`**: eden was full. The heap after each pause rises, 7, 17, 28, 40, 52, 62, 71 MB: the cache's entries survive and are promoted, so the old generation grows by about 10 MB per pause. In a service at steady state, that floor should be flat; a floor that keeps rising for hours is a growing live set or a leak ([Q09.02](#q09-02)).
3. **GC(7), `Pause Young (Concurrent Start)`**: an ordinary young pause that also starts marking, because old occupancy reached the IHOP. **GC(8) `Concurrent Mark Cycle`** is the cycle's id; that line and its closing line (`Concurrent Mark Cycle 24.794ms`) are concurrent work, not a pause.
4. **GC(9), GC(10)**: young pauses *during* marking, with their own ids. Then **`GC(8) Pause Remark 91M->67M`**: the cycle's id again, so ids are not in time order; Remark freed 24 MB, the part of its job that "reclaims completely empty regions" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). **`GC(8) Pause Cleanup`** decided that space reclamation should follow.
5. **GC(13) `Prepare Mixed`, GC(14) `Mixed`**: the mixed pause took old candidate regions as well as eden, and left the heap at 82 MB, below the Prepare Mixed pause's 86 MB, although the heap before it was higher.

The lab asserts the structural facts this reading relies on: every Remark and Cleanup line carries the id of its `Concurrent Mark Cycle`, the cycle's lines do not parse as pauses, every young pause leaves at most what it found, and the capacity stays 128 MB with `-Xms` equal to `-Xmx` [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java); the order of the pause kinds is asserted in §5 [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java).

The four numbers, computed on this excerpt:

| Number | How | Here |
|---|---|---|
| Allocation rate | heap before pause n+1 minus heap after pause n, over the time between the end of n and the start of n+1 (end minus duration) | GC(0) ended at 0.044 s with 7 MB; GC(1) started at about 0.060 s with 57 MB: about 50 MB in 16 ms, roughly 3 GB/s |
| Heap after young pauses | the sequence of "after" values, ideally at the same point in the cycle | 7 → 78 MB in eight pauses: long-lived data accumulating |
| GC overhead | sum of pause durations over elapsed time | 16 pauses, 43.3 ms in 0.165 s: about 26% |
| Pause percentiles | p50, p99 and maximum of the durations | maximum 5.4 ms, every pause far below the 200 ms goal |

A 26% overhead would be alarming in a service; here it is the price of a toy that does nothing but allocate into a heap only three times its cache. The same arithmetic over hours of production log is what [Exercise 09.1](#ex09-1) automates. The numbers to compare them with: the pause goal (200 ms by default) and the service's latency objective for the pauses, and G1's `GCTimeRatio` of 12, about 8%, for overhead ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).

**Code.** The logging options that make this analysis possible in production, both clocks on every line, a size-bounded rotation, and region counts per pause:

```bash
java -Xlog:gc,gc+heap=info:file=gc-%p.log:time,uptime,level,tags:filecount=10,filesize=20m -jar app.jar
```

**Follow-ups an interviewer will ask.**
- *What does `gc+heap=info` add?* For every pause, the regions per role before and after, for example `Eden regions: 50->0(54)`, `Old regions: 4->12`, `Humongous regions: 0->0` for GC(1) of this run; a rising old count between marking cycles is promotion, a rising humongous count is [Q09.14](#q09-14)'s pattern ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)) [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java).
- *Which lines should page someone?* `Pause Full`, `Evacuation Failure`, and pauses with the cause `G1 Humongous Allocation` in volume ([Q09.06](#q09-06), [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)).
- *The pause log says 5 ms but the request waited 300 ms. How?* The duration covers the pause only; time-to-safepoint before it and non-GC safepoint operations are in `-Xlog:safepoint`, which belongs in the same production configuration ([§9](#9-safepoints-and-time-to-safepoint), [Q09.27](#q09-27)).
- *Why not read the same numbers from the MXBeans?* You can, for totals: each `GarbageCollectorMXBean` exports a count and an accumulated time. But G1's `G1 Old Generation` bean counts only full collections, mixed pauses are counted under `G1 Young Generation`, and totals hide the percentiles, so the log stays the source for pause distributions ([Q09.06](#q09-06)).

**Trap to avoid.** Reading `57M->17M` as "the old generation is 17 MB" or "40 MB was garbage collected from the old generation". The numbers are the whole heap; a young pause frees young garbage only, and the after-value mixes survivors, promoted objects and the old generation.

</details>

<a id="q09-16"></a>
### Q09.16 · Concept · How ZGC keeps pauses short: colored pointers, load barriers, concurrent relocation, and why it became generational

ZGC promises pauses under a millisecond whether the heap is 1 GB or 1 TB, yet it compacts the heap, which means moving objects that application threads are using at that moment. How is that possible, what do "colored pointers" and "load barriers" have to do with it, and why did Java 21 make ZGC generational?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** ZGC does all expensive work (marking, relocation, fixing references) **concurrently**, and stops the application only for three short pauses per collection whose work does not grow with the heap or the live set. Concurrent relocation works because every reference stored in a heap field carries a few metadata bits, its **color**, and the JIT puts a **load barrier** after every load of a reference from the heap. When the color is stale, the barrier's slow path finds the object's new address, writes the healed reference back into the field and continues, so application threads fix the pointers they touch and the collector never needs a stop to update all of them. Before Java 21, ZGC collected the whole heap every cycle; JEP 439 split it into young and old generations because most objects die young, which lowers the risk of allocation stalls, the heap headroom and the CPU cost. Generational is the default since 23 and the only mode since 24.

**Full explanation.** [§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes) has each mechanism in full; the answer an interviewer wants has four parts.

1. **What the pauses still do.** ZGC's first JEP limited its stop-the-world phases "to root scanning, so GC pause times do not increase with the size of the heap or the live set" [Doc: JEP 333](https://openjdk.org/jeps/333), and Java 16 moved thread-stack scanning out of the pauses too, so a pause only flips a global variable and each thread fixes its own frames lazily [Doc: JEP 376](https://openjdk.org/jeps/376). In the lab, every pause line of a 512 MB ZGC heap was `Pause Mark Start`, `Pause Mark End` or `Pause Relocate Start`, and one run's pauses lasted 0.003 ms to 0.53 ms [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java). The Java 25 Tuning Guide's claim is that ZGC does not stop application threads "for more than a millisecond" [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html).
2. **Colored pointers.** "In addition to an object address, a colored object pointer contains information used by the load barrier to determine if some action needs to be taken", for example because "the object might have been relocated" [Doc: JEP 333](https://openjdk.org/jeps/333). In generational ZGC only references stored in heap fields are colored, with "the metadata in the low-order bits of the pointer and the object address in the high-order bits"; references in registers and on stacks are plain addresses [Doc: JEP 439](https://openjdk.org/jeps/439).
3. **Load barriers and self-healing.** The barrier's fast path is one check of the color. On a stale color, the slow path finds the object's new address and stores the corrected, good-colored reference back into the field with a compare-and-swap [Src: HotSpot jdk-25-ga, zBarrier.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/z/zBarrier.inline.hpp), so "subsequent accesses to the same pointer do not trigger the slow path again for a while" [Doc: JEP 439](https://openjdk.org/jeps/439). The lab's model shows the two properties that matter: a field pays the slow path once per phase however often it is loaded, and threads racing on the same stale field all get the new address [Lab: LoadBarrierModelTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LoadBarrierModelTest.java). Because pointers are fixed lazily, ZGC can "reclaim and reuse memory during the relocation/compaction phase, before pointers pointing into the reclaimed/reused regions have been fixed" [Doc: JEP 333](https://openjdk.org/jeps/333); this is why it has three pauses where Shenandoah, which updates references in a separate phase, has four ([Q09.17](#q09-17)).
4. **Why generational.** Single-generation ZGC "must collect all objects every time it runs", which works only "as long as there are sufficient resources (i.e., memory and CPU) available to ensure that ZGC can reclaim memory faster than the concurrently-running application threads consume it" [Doc: JEP 439](https://openjdk.org/jeps/439). Most of that work is wasted on long-lived objects, which is [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)'s generational hypothesis, so JEP 439 added a young generation collected on its own, with goals of "lower risks of allocation stalls, lower required heap memory overhead, and lower garbage collection CPU overhead", at the price of **store barriers** that maintain a remembered set of old-to-young fields [Doc: JEP 439](https://openjdk.org/jeps/439). The log then shows `Minor Collection` and `Major Collection` lines [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java). Java 23 made it the default and Java 24 removed the old mode [Doc: JEP 474](https://openjdk.org/jeps/474) [Doc: JEP 490](https://openjdk.org/jeps/490).

**Follow-ups an interviewer will ask.**
- *Why can ZGC not use compressed oops?* The metadata bits live inside the 64-bit reference, and "ZGC always uses 64-bit object pointers" [Doc: JEP 439](https://openjdk.org/jeps/439); in the lab, `UseCompressedOops` is `false` under ZGC and `true` under G1 and Shenandoah [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java). Every reference field takes 8 bytes instead of 4, so a heap sized for G1 can be too small after a switch ([Q09.18](#q09-18)).
- *What if the application allocates faster than ZGC frees?* There is no stop-the-world fallback: the allocating thread waits, logged as `Allocation Stall (<thread>)`, and the collection that starts then has the cause `(Allocation Stall)` [Src: HotSpot jdk-25-ga, zPageAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/z/zPageAllocator.cpp) [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java). That wait is latency, but it is not in the pause statistics ([Q09.17](#q09-17)).
- *Does generational ZGC have G1's humongous problem?* No: a page can be aged in place without copying, so a large object is allocated young and promoted cheaply if it lives [Doc: JEP 439](https://openjdk.org/jeps/439); compare G1's half-region rule in [Q09.14](#q09-14).
- *Why do old ZGC processes show three times their memory in `ps`?* Non-generational ZGC mapped the heap at three virtual address ranges, so `ps` reported "around triple the amount of memory actually used"; generational ZGC does not multi-map [Doc: JEP 439](https://openjdk.org/jeps/439).

**Trap to avoid.** "ZGC has no pauses" or "ZGC does not compact". It has three short pauses per collection, plus the time to reach each safepoint ([§9](#9-safepoints-and-time-to-safepoint)), and it compacts all the time; what it avoids is doing either in proportion to the heap while the application is stopped.

</details>

<a id="q09-17"></a>
### Q09.17 · Concept · Do concurrent collectors still stop the world? Their remaining pauses, allocation stalls and CPU cost
<!-- ledger: architect-md-04-03 -->

A colleague says: "We run a concurrent collector, so GC cannot be behind our latency spikes." G1 marks concurrently, and ZGC and Shenandoah also compact concurrently. What does each still do with the application stopped, what other ways can it slow requests down, and how do you line those events up with request latency?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Yes, all three stop the world. **G1** marks concurrently but copies objects in stop-the-world young and mixed pauses, and also stops for Remark and Cleanup. **ZGC** stops three times per collection (Mark Start, Mark End, Relocate Start), and **Shenandoah** two to four times (Init Mark, Final Mark, and Init and Final Update Refs when it moved objects), each short. On top of those, every pause includes the time to reach the safepoint; when a concurrent collector falls behind, ZGC makes allocating threads **stall** and Shenandoah runs a stop-the-world **degenerated** cycle or a full GC; and the concurrent work itself takes CPU and adds barriers to the application's code. Correlate by putting GC, safepoint and request logs on one timeline.

**Full explanation.** "Concurrent" says where the *expensive* work runs, not that the application never stops. What remains, per collector:

| | G1 | ZGC (generational) | Shenandoah |
|---|---|---|---|
| Regular pauses | `Pause Young` (normal, concurrent start, prepare mixed, mixed): evacuation; `Pause Remark`, `Pause Cleanup` | `Pause Mark Start`, `Pause Mark End`, `Pause Relocate Start` | `Pause Init Mark`, `Pause Final Mark`; `Pause Init Update Refs`, `Pause Final Update Refs` when objects moved |
| What grows a pause | live data copied, roots and remembered sets scanned | roots only; stacks processed concurrently since Java 16 | roots scanned and updated |
| When the cycle falls behind | evacuation failure, then `Pause Full` | the allocating thread waits: `Allocation Stall` | `Pause Degenerated GC`, then possibly `Pause Full` |

Sources: [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html) [Doc: JEP 376](https://openjdk.org/jeps/376) [Doc: JEP 189](https://openjdk.org/jeps/189) [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java) [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java) [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java).

Four more ways a concurrent collector reaches request latency:

1. **Time to safepoint.** Each pause starts with every Java thread reaching a safepoint, and that wait is not part of the GC log's pause time. In the lab, a `Pause Full` that G1 logged as 5.6 ms stopped the application for about 2 s, because one thread ran a loop without safepoint polls ([§9](#9-safepoints-and-time-to-safepoint)) [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java). Shenandoah's JEP lists time-to-safepoint issues as out of its scope [Doc: JEP 189](https://openjdk.org/jeps/189).
2. **Allocation stalls and degenerated cycles.** If allocation outruns the cycle, ZGC's allocating threads wait, which shows up as slow requests and not as a pause; Shenandoah instead stops everybody to finish the cycle ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)). In the lab, one thread churning a 40 MB live set in a 128 MB heap stalled under ZGC and degenerated under Shenandoah in every run [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java) [Lab: ShenandoahCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ShenandoahCycleTest.java).
3. **CPU.** Concurrent GC threads share the cores with request threads; ZGC's original target was "no more than 15% application throughput reduction compared to using G1" [Doc: JEP 333](https://openjdk.org/jeps/333), and generational ZGC "runs two garbage collectors concurrently" [Doc: JEP 439](https://openjdk.org/jeps/439). Under a tight container CPU quota, that competition turns into request queueing ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)).
4. **Barriers.** Reference stores run barrier code under all three collectors (card marking and SATB for G1, store barriers for generational ZGC), and ZGC and Shenandoah also put a barrier on every reference load, all in the application's own threads ([§3](#3-collection-algorithms-mark-sweep-mark-compact-copying-concurrent-marking-and-barriers)) [Src: HotSpot jdk-25-ga, g1BarrierSet.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1BarrierSet.inline.hpp) [Doc: JEP 439](https://openjdk.org/jeps/439). That is a throughput cost spread over all requests, not a spike.

**Correlating with latency.** Log with wall-clock decorators so the lines can be matched to request timestamps: `-Xlog:gc*,safepoint:file=gc.log:time,uptime,level,tags` ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)). Then, for the slow requests: (a) find a pause, stall or degenerated cycle whose time range overlaps them; (b) compare `Reaching safepoint` with the GC pause time for the same moment ([§9](#9-safepoints-and-time-to-safepoint)); (c) check that the slow requests started before or during the event, not long after it. Watch the metrics too: for ZGC and Shenandoah, the MXBeans named `… Cycles` report mostly concurrent time and the `… Pauses` beans report the stops, so a dashboard that adds them up reports concurrent work as pauses; in one lab run, ZGC's minor and major `Cycles` beans reported 16 ms and 23 ms while both `Pauses` beans reported 0 ms [Lab: ZgcCycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/ZgcCycleTest.java). [Q09.25](#q09-25) walks through the full diagnosis.

**Follow-ups an interviewer will ask.**
- *Is G1 a concurrent collector, then?* It is a mostly stop-the-world copying collector with concurrent marking; that distinction is the trap of [Q09.13](#q09-13). Generational Shenandoah's JEP puts it the other way round: its "principal improvement over G1" is that its young and mixed collections "are concurrent with the mutator" [Doc: JEP 404](https://openjdk.org/jeps/404).
- *Which of these shows in `GarbageCollectorMXBean` pause metrics?* The pauses, for G1 and for the `Pauses` beans of ZGC and Shenandoah. ZGC's allocation stalls do not appear there; read the `Allocation Stall` log lines or the `ZAllocationStall` JFR event [Doc: JEP 377](https://openjdk.org/jeps/377) [Src: HotSpot jdk-25-ga, zPageAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/z/zPageAllocator.cpp).
- *Can a concurrent collector make p99 worse than G1?* Yes, under CPU saturation: barrier and GC-thread CPU comes out of the request threads' share, and stalls appear first at the traffic peak ([Q09.11](#q09-11), [Q09.18](#q09-18)).
- *What stops the world that is not GC at all?* Other VM operations: thread dumps, deadlock detection, heap dumps, class redefinition; in the lab `Thread.getAllStackTraces()` logs a `ThreadDump` safepoint [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java) ([Q09.27](#q09-27)).

**Trap to avoid.** Comparing collectors by their logged pause times alone. A ZGC log full of 0.1 ms pauses can coexist with seconds of allocation stalls and a time-to-safepoint problem; measure what the requests experience.

</details>

<a id="q09-18"></a>
### Q09.18 · Trade-off · p50 20 ms, p99 2 s: G1 or ZGC for a latency-sensitive service, and what to measure before switching
<!-- ledger: architect-md-04-08 (data-storage-md-01-20) -->

*As the interviewer frames it:* "A pricing API on Java 25 runs G1 with `-Xmx8g` on 4 cores. Median latency is 20 ms, p99 is 2 s. Someone proposes switching to ZGC because 'ZGC has sub-millisecond pauses'." Is this a GC problem at all, how do you decide between staying on G1 and moving to ZGC, and what do you measure before switching?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** First prove that GC explains the tail: a p99 of 2 s means at least 1% of requests take 2 s, and GC pauses explain that only if the log shows pauses of seconds often enough to delay 1% of requests. Line up pauses, safepoint times and slow requests on one timeline. If G1 is the cause, look at *why* the pauses are long (full GCs, evacuation failures, humongous allocations, a wrong heap size) and fix that first, because those are G1 fixes, not reasons to switch. Move to ZGC when the remaining G1 pauses still break the latency budget because of the live set G1 must copy, and when the service can pay ZGC's price: more CPU for concurrent work and barriers, heap headroom for allocation during a cycle, and 8-byte references. Then switch in a canary and measure stalls, CPU and memory as well as latency.

**Full explanation.**

*Is it GC?* Arithmetic first. For a pause to make a request take 2 s, the request must arrive within the first P − 2 s of a pause of length P (ignoring the queue the pause leaves behind). With 3 s pauses, each pause delays about 1 s worth of arrivals past 2 s, so reaching 1% of requests needs about 36 such pauses per hour, a multi-second pause every 100 s, which a GC log would make obvious. A queue that drains after each pause spreads the damage to more requests, so the real threshold is lower, but the shape stays: a 2 s p99 caused by GC leaves long pauses in the log. If the log shows nothing near 2 s, the tail is elsewhere: time-to-safepoint ([§9](#9-safepoints-and-time-to-safepoint), [Q09.27](#q09-27)), a connection pool or lock, a downstream call, CPU throttling ([Q09.25](#q09-25)). Neither collector fixes those.

*If G1 is the cause, why are its pauses long?* Each log signature has a G1 fix:

- `Pause Full (G1 Compaction Pause)` after `Evacuation Failure`: old space ran out; size the heap from the live set and check marking starts in time ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects), [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).
- `(G1 Humongous Allocation)` causes: large arrays; chunk or stream them ([Q09.14](#q09-14)).
- Young pauses long and frequent with a fixed `-Xmn` or `NewRatio`: those "practically disable pause-time control"; remove them [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
- Mixed pauses that track a large, busy old generation, with no full GCs and the heap sized right: this is the case G1's design cannot remove, because it copies live old objects with the application stopped ([Q09.13](#q09-13)).

Both sides, argued:

- **For staying on G1.** It is the default the JVM picks on such a machine ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)), it keeps compressed oops, it needs less headroom, and its barriers and concurrent work cost less CPU than a concurrently compacting collector's ([Q09.11](#q09-11)). Its pause goal (`MaxGCPauseMillis`, 200 ms by default) is soft, met "with high probability" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). If the fixes above bring the worst pauses inside the budget, switching only adds cost.
- **For ZGC.** It does relocation concurrently, and its pauses do not grow with the heap or live set [Doc: JEP 333](https://openjdk.org/jeps/333); the Tuning Guide says it does not stop application threads "for more than a millisecond" [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html). In Java 25 it is generational, the only mode since 24 [Doc: JEP 490](https://openjdk.org/jeps/490). It wins when the latency budget is tighter than G1 can reliably keep with this live set. The costs: CPU (ZGC's original goal allowed up to 15% less throughput than G1 [Doc: JEP 333](https://openjdk.org/jeps/333)), heap headroom "to allow allocations to be serviced while the GC is running" [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html), no compressed oops [Lab: LowLatencyFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s06/LowLatencyFlagsTest.java), and allocation stalls when the heap or CPU is short ([Q09.17](#q09-17)).

*What to measure before switching.*

1. The latency budget as a number (p99 or p99.9), and the request-latency distribution over time.
2. From a G1 log under production load: pause percentiles and maximum per pause kind, every `Pause Full` and `Evacuation Failure`, GC overhead ([Q09.15](#q09-15)).
3. Safepoint times (`-Xlog:safepoint`): if `Reaching safepoint` dominates, the collector is not the problem ([§9](#9-safepoints-and-time-to-safepoint)).
4. The live set (heap after full or Remark pauses) and the allocation rate; together they size ZGC's heap ([Q09.24](#q09-24)).
5. CPU headroom and throttling at peak: a concurrent collector needs spare cores ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)).

Then run ZGC in a canary with `-Xlog:gc` and compare p99, CPU, RSS and the count of `Allocation Stall` lines against G1 on the same traffic.

**Follow-ups an interviewer will ask.**
- *Can I keep `-Xmx8g` when switching?* Not without measuring: references grow from 4 to 8 bytes, and ZGC needs headroom on top of the live set; the guide's main tuning knob is a bigger maximum heap [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html). Measure the live set under ZGC, then size; `-XX:SoftMaxHeapSize` lets ZGC aim lower while keeping `-Xmx` as a reserve ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)).
- *Old notes say "use ZGC with `-XX:+ZGenerational`" or quote ZGC pause figures of 10 ms. Still right?* No. In Java 25, `-XX:±ZGenerational` is obsolete and ignored, and the pause bound in the current Tuning Guide is about a millisecond [Doc: JEP 490](https://openjdk.org/jeps/490) [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html). Quote only numbers you can source or measure.
- *What about Shenandoah?* Same family, different trade: it keeps compressed oops, and when it falls behind it degenerates into stop-the-world work instead of stalling threads; its generational mode is a product option in 25, not the default [Doc: JEP 521](https://openjdk.org/jeps/521) ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)). Whether your JDK build ships it is a build choice ([§4](#4-hotspot-collectors-and-how-the-jvm-picks-one)).
- *Could lowering `MaxGCPauseMillis` be enough?* Sometimes, at a throughput cost: G1 shrinks the young generation and collects more often; in the lab a 1 ms goal turned 5 young pauses into 52 to 57 for the same work [Lab: G1CycleTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/G1CycleTest.java). It does not touch full GCs or time-to-safepoint.

**Trap to avoid.** Switching collectors on the strength of a pause-time headline before showing that pauses explain the tail. A p99 that comes from a lock, a pool or a safepoint delay moves with you to ZGC, now on more memory and CPU.

</details>

<a id="q09-19"></a>
### Q09.19 · Difference · Strong, soft, weak and phantom references: when each is cleared, reference queues, and what each is for
<!-- ledger: honeywell-optum-md-01-22 -->

Java has four strengths of reference. For each of strong, soft, weak and phantom: when may the collector clear it, what does `get()` return, how does the program find out, and what is it for? Where does `WeakHashMap` fit?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A **strong** reference (an ordinary field or variable) keeps its object alive. A **soft** reference may be cleared whenever the collector chooses, and is guaranteed to be cleared before an `OutOfMemoryError`; HotSpot keeps soft referents by age, one second per free megabyte. A **weak** reference is cleared at the first collection that finds its referent reachable only weakly. A **phantom** reference never returns its referent (`get()` is always `null`) and is enqueued after the object is finalized and otherwise unreachable, so it only says "this object is gone". Any of the three reference objects can be registered with a `ReferenceQueue` to learn when it was cleared. Use soft for caches only with great care, weak for metadata about objects you do not own (as `WeakHashMap` does for its keys), and phantom, usually through `Cleaner`, for post-mortem cleanup.

**Full explanation.** The levels and promises come from the `java.lang.ref` package and its classes; [§7](#7-reference-types-cleaner-and-the-end-of-finalization) has the mechanism and the lab evidence.

| | Strong | Soft | Weak | Phantom |
|---|---|---|---|---|
| Reachability it defines | strongly reachable: no reference object on the path | softly reachable | weakly reachable | phantom reachable: finalized, and reachable only through a phantom reference |
| When the collector clears it | never, while the path exists | at the collector's discretion; all cleared before `OutOfMemoryError` | as soon as the referent is weakly reachable, atomically with all other weak references to it | when the referent becomes phantom reachable |
| `get()` | (the reference itself) | the referent until cleared | the referent until cleared | always `null` |
| Queue | none | optional | optional | needed (a `null` queue means it is "never enqueued") |
| Intended use | everything else | "memory-sensitive caches" | "canonicalizing mappings" that do not keep keys alive | "scheduling post-mortem cleanup actions" |

Sources: [Doc: Java 25 API, java.lang.ref](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/package-summary.html#reachability) [Doc: Java 25 API, SoftReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/SoftReference.html) [Doc: Java 25 API, WeakReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/WeakReference.html) [Doc: Java 25 API, PhantomReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/PhantomReference.html).

Three points separate an answer that has used them from one that has only read about them:

- **Soft is a policy, not a promise.** The only rule is the one before `OutOfMemoryError`. HotSpot keeps a softly reachable object while its last `get()` is at most `free MB × SoftRefLRUPolicyMSPerMB` milliseconds old (1000 by default), with "free" measured against `-Xmx` on a server JVM [Src: HotSpot jdk-25-ga, referencePolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/referencePolicy.cpp) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). In the lab, a 1 MiB soft referent survived five explicit collections under Serial, Parallel and G1, and with the flag at 0 it was cleared by the second [Lab: SoftReferencePolicyTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/SoftReferencePolicyTest.java). [Q09.22](#q09-22) is what that does to a cache.
- **Weak has no policy.** The first collection that examines a weakly reachable referent clears it, which in a generational heap may be a while for an object already in the old generation ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). `WeakHashMap` holds each key through a weak reference and its values "by ordinary strong references" [Doc: Java 25 API, WeakHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/WeakHashMap.html); when to use it, and why a value that refers to its key keeps the entry forever, are [Q04.17](04-java-collections-internals.md#q04-17) and [Q04.18](04-java-collections-internals.md#q04-18).
- **The queue is how cleanup learns about it, and it does not keep references alive.** "If a registered reference becomes unreachable itself, then it will never be enqueued" [Doc: Java 25 API, java.lang.ref](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/package-summary.html#reachability), so the program must hold its reference objects in a set or list until they come off the queue. Put the cleanup state (a handle, a key) in a subclass of the reference, never the referent. `Cleaner` does exactly that bookkeeping for phantom references and adds a thread to run the actions ([Q09.21](#q09-21)).

In the lab, a weak reference to an object only it reaches is cleared and enqueued after a bounded number of collection requests, and `PhantomReference.get()` returns `null` even while the referent is strongly reachable [Lab: ReferenceTypesTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/ReferenceTypesTest.java).

**Follow-ups an interviewer will ask.**
- *Why does a phantom reference never return its object?* So that "a reclaimable object remains so" [Doc: Java 25 API, PhantomReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/PhantomReference.html): cleanup code that could reach the object could store it somewhere and resurrect it, which is exactly what made finalizers dangerous ([Q09.20](#q09-20)).
- *How do I check whether a reference was cleared without keeping the object alive?* `refersTo(null)` [Final since Java 16]: `get()` returns a strong reference, which "may cause the garbage collector to treat it as strongly reachable until some later collection cycle" [Doc: Java 25 API, Reference.refersTo](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Reference.html#refersTo(T)).
- *Are soft references cleared in least-recently-used order?* The specification promises no order and only "encourages" a bias against recently used ones [Doc: Java 25 API, SoftReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/SoftReference.html). HotSpot's policy is per reference by age, and when the JVM is about to fail an allocation it switches to an "always clear" policy that drops all of them at once [Src: HotSpot jdk-25-ga, referenceProcessor.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/referenceProcessor.cpp) ([Q09.22](#q09-22)).
- *Does the JLS define these?* No; the JLS "does not discuss weak references in any way" and leaves them to the API, while it does define finalization ([§7](#7-reference-types-cleaner-and-the-end-of-finalization)) [Doc: JLS 25 §12.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6).

**Trap to avoid.** Ranking the four as "how soon the object is collected". Each is a different contract: soft is a memory policy, weak is identity-scoped bookkeeping, phantom is a death notice; picking by "strength" is how soft-reference caches and leaking `WeakHashMap`s get written.

</details>

<a id="q09-20"></a>
### Q09.20 · Concept · Finalization: when `finalize` ran, why at most once, resurrection, and why it is deprecated for removal
<!-- ledger: core-java-pdf-02-12 (core-java-240-05-34), core-java-pdf-02-06, core-java-pdf-03-16, core-java-pdf-03-27 (core-java-pdf-03-64), core-java-pdf-01-46 (core-java-pdf-02-40) -->

Older interview lists ask several questions about `Object.finalize`: what finalization is for, when the garbage collector calls `finalize`, how many times it can be called, whether an object that was collected can become reachable again, and whether `finalize` can run while the object is still reachable. Answer them for Java 25, and say why the mechanism is on its way out.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Finalization was a last-chance cleanup hook: before reclaiming an object whose class overrides `finalize`, the JVM calls that method once. It runs at an unspecified time after a collection finds the object unreachable, on a thread the JLS does not specify (in HotSpot, the single `Finalizer` thread), and possibly never. It runs **at most once** per object. A finalizer can store `this` somewhere and make the object reachable again (**resurrection**), but when it later dies a second time, `finalize` is not called again; once memory is actually reclaimed, nothing comes back. And "while still reachable": not in the JLS sense, but optimizations may end an object's reachability earlier than the source suggests, even while one of its methods is running. Finalization is deprecated for removal since Java 18 (JEP 421) because it is unpredictable, slow, unsafe and unnecessary; use try-with-resources, and `Cleaner` as a safety net.

**Full explanation.** Each of the old questions, corrected:

- **What it is for.** Releasing non-heap resources (native memory, file descriptors) held by an object that its user forgot to close. The JLS's rule: "Before the storage for an object is reclaimed by the garbage collector, the Java Virtual Machine will invoke the finalizer of that object" [Doc: JLS 25 §12.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6). That purpose is better served by `close()`, which the program controls.
- **When, and who calls it.** Not "the garbage collector calls `finalize`". The collector finds the object unreachable and marks it *finalizable*; the language "does not specify how soon a finalizer will be invoked", nor "which thread will invoke the finalizer", and finalizers "may be called in any order, or even concurrently" [Doc: JLS 25 §12.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6). In HotSpot the JDK's `Finalizer` daemon thread takes finalizable objects from an internal queue and calls their `finalize` methods one at a time [Src: JDK 25, java.lang.ref.Finalizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ref/Finalizer.java). There is no guarantee it runs at all: JEP 421 notes "the GC provides no guarantee that any finalizer will ever be called" [Doc: JEP 421](https://openjdk.org/jeps/421), and with `--finalization=disabled` "no finalizers are invoked" [Doc: java 25 man page, standard options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java).
- **How many times.** "The `finalize` method is never invoked more than once by a Java virtual machine for any given object" [Doc: Java 25 API, Object.finalize](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Object.html#finalize()). The JLS tracks this with the attributes *unfinalized*, *finalizable* and *finalized* [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1).
- **Resurrection.** The two old answers contradict each other because they mean different moments. Between "found unreachable" and "memory reclaimed", the finalizer runs with `this` in hand and may make the object "available again to other threads" [Doc: Java 25 API, Object.finalize](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Object.html#finalize()); once the memory has been reclaimed, there is no object left to reach. In the lab, a `Phoenix` whose `finalize` saves `this` in a static field is finalized and resurrected; dropped again, it becomes phantom reachable with its finalizer call count still at 1 [Lab: FinalizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/FinalizationTest.java).
- **Can it run while the object is reachable?** Not while it is *reachable* as the JLS defines it: "any object that can be accessed in any potential continuing computation from any live thread". But that definition is about future use, not about scope: "optimizing transformations of a program can be designed that reduce the number of objects that are reachable to be less than those which would naively be considered reachable", for example when a field's value lives in a register and the program "never access[es] the object again" [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). So a finalizer, or a `Cleaner`, can run while a method of the object is still executing on another thread, after its last use of `this`. Only references on the stack may be optimized this way, not references stored in the heap [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). `Reference.reachabilityFence(this)` [Final since Java 9] is the fix, keeping the object reachable "at least until after the invocation of this method" [Doc: Java 25 API, Reference.reachabilityFence](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Reference.html#reachabilityFence(java.lang.Object)) ([§7](#7-reference-types-cleaner-and-the-end-of-finalization)). And the different question "can a reachable object be garbage collected?" has the plain answer no ([§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)).

**Why it is deprecated for removal.** `Object.finalize` [Deprecated for removal since Java 18 — use try-with-resources or java.lang.ref.Cleaner] [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java). JEP 421 lists the flaws: "unpredictable latency", unconstrained behavior including resurrection, finalization that is "Always enabled" for every instance of a class with a finalizer, unspecified threading and ordering, security holes, and performance cost, including "increased pause times for throughput-oriented collectors" [Doc: JEP 421](https://openjdk.org/jeps/421). The cost starts at allocation: each new instance of a class with a finalizer is registered with `Finalizer.register` [Src: JDK 25, java.lang.ref.Finalizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ref/Finalizer.java), and its memory, with everything it reaches, survives at least one extra collection ([§7](#7-reference-types-cleaner-and-the-end-of-finalization)). Finalization is still enabled by default in Java 25, and the JLS for Java SE 25 "allows finalization of class instances to be disabled in an implementation" [Doc: JLS 25 §12.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6); JEP 421's plan is to disable it by default, then remove it [Doc: JEP 421](https://openjdk.org/jeps/421).

**Follow-ups an interviewer will ask.**
- *What happens to an exception thrown from `finalize`?* It "is ignored and finalization of that object terminates" [Doc: JLS 25 §12.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6); nothing is logged, so the resource silently stays open.
- *How do I find out whether my service still depends on finalizers?* Run its load tests with `--finalization=disabled` and compare, as JEP 421 suggests, watching resources such as open file descriptors; in the lab, a child JVM started with the flag never ran a dropped object's finalizer and had no `Finalizer` thread [Doc: JEP 421](https://openjdk.org/jeps/421) [Lab: FinalizationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/FinalizationTest.java). `jcmd <pid> GC.finalizer_info` shows what is waiting in a running JVM [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html).
- *Why is a finalizer a security problem?* "A new instance of that class is eligible for finalization as soon as its constructor begins to execute", so a subclass's finalizer can capture an object whose constructor threw, a half-built object the class meant to reject [Doc: JEP 421](https://openjdk.org/jeps/421). The JLS adds that an object "is not finalizable until its constructor has invoked the constructor for `Object`" [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1), which is early in the constructor chain.
- *Is a finalizer like a C++ destructor?* No: a destructor runs at a known point; a finalizer runs "after an indefinite delay" or never [Doc: Java 25 API, Object.finalize](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Object.html#finalize()). Java's deterministic equivalent is `close()` with try-with-resources ([06 §3](06-java-exceptions-strings-io.md#3-try-with-resources-suppressed-exceptions-and-chaining)).

**Trap to avoid.** Answering the old questions as trivia ("called once, by the GC, can resurrect") without saying that finalization is deprecated for removal and that no new code should use it; the replacement is the part of the answer the interviewer is listening for ([Q09.21](#q09-21)).

</details>

<a id="q09-21"></a>
### Q09.21 · Design · Replace a finalizer: `AutoCloseable` plus a `Cleaner` safety net, and why the cleaning action must not capture the object
<!-- ledger: core-java-pdf-03-27 -->

A library class `NativeImage` wraps a native handle and frees it in `finalize`, "in case callers forget". Finalization is deprecated for removal, and callers do forget. Design the replacement: its API, how release happens on the normal path and on the forgotten path, what the cleaning action may and may not reference, and how you prove the forgotten path works.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Make the class `AutoCloseable` and make `close()` the normal release path, used with try-with-resources. Register the object with a shared `Cleaner` in the constructor, with a cleaning action that holds only the native handle (a static nested class or record, never a lambda that touches the object). `close()` calls `cleanable.clean()`, so the action runs exactly once whether `close()` or the cleaner gets there first. Fence `this` with `Reference.reachabilityFence` in methods that use the handle. The action must not reference the object because the cleaner holds the action strongly: an action that reaches the object keeps it reachable forever, so it never becomes phantom reachable and the action never runs. Finally, make the safety net log the leak, and test with `--finalization=disabled`.

**Full explanation.** The design, piece by piece ([§7](#7-reference-types-cleaner-and-the-end-of-finalization) shows `TrackedResource`, a complete class built this way, with its tests):

1. **Deterministic release first.** `close()` with try-with-resources releases the handle at a point the program controls ([06 §3](06-java-exceptions-strings-io.md#3-try-with-resources-suppressed-exceptions-and-chaining)). JEP 421 names try-with-resources as the replacement for anything opened and closed in one scope, and warns that cleaners, "like finalizers", "may suffer from unbounded delays" [Doc: JEP 421](https://openjdk.org/jeps/421). The cleaner is the net, not the plan.
2. **One shared `Cleaner`.** Each cleaner owns a thread ("a daemon thread" for `Cleaner.create()`), and a slow action delays the others on the same cleaner [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html). A library keeps one in a `static final` field.
3. **Cleaning state without the object.** The action is a static nested class or a record holding the handle number; a record nested in a class is implicitly static [Doc: JLS 25 §8.10](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.10), so it cannot capture the outer instance.
4. **Exactly once.** `close()` calls `cleanable.clean()`, which runs the action "at most once regardless of the number of calls to `clean`" [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html); in the lab, a resource closed twice releases its handle once [Lab: CleanerTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/CleanerTest.java).
5. **No early release while in use.** Every method that uses the handle ends with `Reference.reachabilityFence(this)` in a `finally` block, because the JIT may end `this`'s reachability after the last field read, and the cleaner could free the handle while the method still uses it [Doc: Java 25 API, Reference.reachabilityFence](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Reference.html#reachabilityFence(java.lang.Object)) ([Q09.20](#q09-20)).
6. **Make forgetting visible.** The action knows whether it ran from `close()` or from the cleaner: log a "leaked, released by Cleaner" warning with the resource id on the second path only. Forgotten closes then become a bug report instead of a silent cost. Using a closed object throws `IllegalStateException`. [Exercise 09.2](#ex09-2) builds and tests this version.
7. **Retire the finalizer.** Remove `finalize`, then run the load tests with `--finalization=disabled` and watch the native resource count; anything that leaks only then still depended on finalization [Doc: JEP 421](https://openjdk.org/jeps/421).

**Why the action must not capture the object.** Follow the references. The `Cleaner`'s implementation keeps every registration in a list of `PhantomCleanable` objects, and each registration holds its action in a field [Src: JDK 25, jdk.internal.ref.CleanerImpl](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/ref/CleanerImpl.java) [Src: JDK 25, jdk.internal.ref.PhantomCleanable](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/ref/PhantomCleanable.java). So the chain cleaner → registration → action is strong for as long as the cleaner lives. If the action refers to the object (a lambda that reads `this.handle`, an inner class, a method reference bound to `this`), the chain continues to the object, which therefore stays strongly reachable, never becomes phantom reachable, and is never cleaned. The Javadoc states it: "the cleaning action must not refer to the object being registered. If so, the object will not become phantom reachable and the cleaning action will not be invoked automatically", and it warns that a lambda "all too easily will capture the object reference" [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html). In the lab, `CapturingResource`, whose action is a lambda reading `this.handle`, was still reachable with its handle open after the same bounded collection requests that released an uncaptured `TrackedResource` [Lab: CleanerTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/CleanerTest.java). That is a demonstration, not a proof; the proof is the reference chain above.

**Proving the forgotten path.** A test creates an instance, drops it without `close()`, requests collections a bounded number of times, and waits on a latch or a counter in the stand-in for the native table, never on a sleep; the lab's test passed 3 of 3 runs that way [Lab: CleanerTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/CleanerTest.java). A second test checks the capture rule structurally, by reflection on the action class's fields, because "never runs" cannot be proven by waiting ([Exercise 09.2](#ex09-2)).

**Follow-ups an interviewer will ask.**
- *Why not a phantom reference and my own queue thread?* That is what `Cleaner` already is: phantom references, a queue, a thread, and a list that keeps the references alive until processed [Src: JDK 25, jdk.internal.ref.CleanerImpl](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/ref/CleanerImpl.java). Writing it again buys nothing unless the cleanup must be batched or run on a specific thread.
- *Can resurrection happen with a `Cleaner`?* No: the action never receives the object, so "object resurrection is impossible" [Doc: JEP 421](https://openjdk.org/jeps/421); that is the design's safety advantage over `finalize` ([Q09.20](#q09-20)).
- *What if the cleaning action throws?* Exceptions from cleaning actions are ignored [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html), so the action must catch and log its own failures.
- *Is the safety net needed for off-heap memory from the FFM API?* Usually not: a confined or shared `Arena` frees its memory on `close()`, and `Arena.ofAuto()` already ties release to reachability ([08 §8](08-jvm-memory-and-class-loading.md#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)).

**Trap to avoid.** Treating the `Cleaner` as the release mechanism. It runs only after a collection finds the object phantom reachable, which can be hours on a quiet heap; a design whose normal path depends on it has kept the finalizer's main flaw under a new name.

</details>

<a id="q09-22"></a>
### Q09.22 · Bug hunt · A `SoftReference` image cache keeps the heap full and turns every old collection into a long one

A thumbnail service runs on G1 with `-Xmx4g`. Since this cache was added, heap use after collection never drops below 90%, old-generation collections are frequent and slow, and twice a day the GC log shows two `Pause Full` lines back to back, after which the cache's hit rate falls to zero and the service gets slower for minutes. The author's comment: "the JVM frees the thumbnails when memory is tight". Find the bugs.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/outputs/Q09_22.java
    public static final class SoftThumbnailCache implements ThumbnailCache {

        private final Map<String, SoftReference<byte[]>> cache = new HashMap<>();
        private final Function<String, byte[]> loader;

        public SoftThumbnailCache(Function<String, byte[]> loader) {
            this.loader = loader;
        }

        @Override
        public byte[] get(String key) {
            SoftReference<byte[]> ref = cache.get(key);
            byte[] thumbnail = ref == null ? null : ref.get();
            if (thumbnail == null) {
                thumbnail = loader.apply(key);
                cache.put(key, new SoftReference<>(thumbnail));
            }
            return thumbnail;
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Four bugs. (1) The cache has no bound, and a soft reference is not one: HotSpot keeps a soft referent for one second per free megabyte of the maximum heap since its last use, so every thumbnail ever loaded stays until the heap is nearly full, and every old-generation collection must mark and move it. (2) When an allocation finally fails, G1 runs a full GC that keeps the soft referents, then a second full GC that clears **all** of them at once: two long pauses, then an empty cache and a burst of reloads. (3) Entries whose reference was cleared are never removed, so the map grows by one key and one `SoftReference` per thumbnail forever. (4) A `HashMap` shared by request threads without synchronization is a data race. The fix: a bounded cache with an explicit size (and expiry), safe for concurrent use, whose hit rate you measure.

**Full explanation.**

*Bug 1: no bound, and soft references do not provide one.* The `SoftReference` contract promises only that soft referents are cleared before an `OutOfMemoryError`, at the collector's discretion otherwise [Doc: Java 25 API, SoftReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/SoftReference.html). HotSpot's server policy keeps a softly reachable object while the time since its last `get()` is at most `(-Xmx − heap used after the last GC) in MB × SoftRefLRUPolicyMSPerMB` ms, 1000 ms per MB by default [Src: HotSpot jdk-25-ga, referencePolicy.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/referencePolicy.cpp) ([§7](#7-reference-types-cleaner-and-the-end-of-finalization)). With 3 GB free, a thumbnail nobody requests again is kept for about 3,000 seconds; as the cache fills the heap, the free space and the lifetime shrink together, so the heap settles near full. A thumbnail kept by the policy is live for the collector: marking traces it and compaction moves it, so every old-generation collection does work proportional to the cache ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections), [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)). In the lab, 300 different 256 KiB thumbnails, each requested once in a 128 MB heap, were all still held after an explicit collection, with at least 75 MB of heap in use, under Serial, Parallel and G1; the bounded cache below held 32 and used under 20 MB [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java).

*Bug 2: they go all at once, at the worst moment.* When G1 cannot satisfy an allocation, it first runs a full collection under the normal policy, and if that frees too little, a second "maximal" full collection that clears all soft references ("Attempting maximal full compaction clearing soft references" in the `gc+ergo` log) [Src: HotSpot jdk-25-ga, g1CollectedHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1CollectedHeap.cpp). In the lab, after the 300 thumbnails a 64 MB allocation produced exactly that pair, in 3 of 3 runs: `Pause Full (G1 Compaction Pause) 76M->76M(128M)` (everything kept), then `Pause Full (G1 Compaction Pause) 76M->1M(128M)` (everything cleared), and the cache held 0 of its 300 thumbnails afterwards [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java). That is the twice-a-day incident: two full pauses, then a cold cache whose reloads allocate as fast as the service can, which fills the heap again.

*Bug 3: the map never shrinks.* Clearing a soft reference does not remove the entry; the code replaces a cleared reference only when the same key is requested again. In the lab, the map still had 300 entries holding 0 thumbnails after the clearing [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java). With unbounded keys (one per image id), the keys and empty `SoftReference` objects are a slow leak of their own; removing them would need a `ReferenceQueue` that the cache polls ([Q09.19](#q09-19)).

*Bug 4: unsynchronized `HashMap`.* `HashMap` "is not synchronized", and concurrent structural modification must be synchronized externally [Doc: Java 25 API, HashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/HashMap.html). Request threads calling `get` concurrently race on `put`: a data race, with no guarantee about what any thread sees, whatever a test happens to show ([04 §3](04-java-collections-internals.md#3-hashmap-internals)).

The fix: decide the bound in the code, in entries or bytes, evict by recency, and make the map safe for the threads that use it. The approach for a single-JVM cache without a library:

1. Use an access-ordered `LinkedHashMap`, which keeps entries "from least-recently accessed to most-recently" and is "well-suited to building LRU caches" [Doc: Java 25 API, LinkedHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/LinkedHashMap.html) ([04 §4](04-java-collections-internals.md#4-ordered-and-special-purpose-maps)).
2. Override `removeEldestEntry` to return `true` once the map is over its capacity, so each insertion past the bound evicts the least recently used entry.
3. Load through `computeIfAbsent`, so a miss loads and inserts in one call.
4. Because `LinkedHashMap` "is not synchronized" and, in access order, even `get` changes the order [Doc: Java 25 API, LinkedHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/LinkedHashMap.html), guard every call with one lock in a multi-threaded service, or use a concurrent cache library with size- and time-based eviction.
5. Export the hit rate and the cache's size as metrics, so the bound is tuned from data.

**Code.**

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/outputs/Q09_22.java
    public static final class BoundedThumbnailCache implements ThumbnailCache {

        private final Map<String, byte[]> cache;
        private final Function<String, byte[]> loader;

        public BoundedThumbnailCache(int capacity, Function<String, byte[]> loader) {
            this.loader = loader;
            this.cache = new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
                    return size() > capacity;
                }
            };
        }

        @Override
        public byte[] get(String key) {
            return cache.computeIfAbsent(key, loader);
        }
    }
```

The lab's version is single-threaded on purpose, to measure memory; step 4 is what a service adds. With 32 entries of 256 KiB, the cache's share of the heap is fixed at 8 MiB, whatever the traffic.

**Follow-ups an interviewer will ask.**
- *Would `-XX:SoftRefLRUPolicyMSPerMB=0` fix it?* It changes the rate, not the shape: soft referents are then cleared at almost every collection that sees them (in the lab, by the second explicit collection) [Lab: SoftReferencePolicyTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/SoftReferencePolicyTest.java), so the cache becomes nearly useless, and the flag applies to every soft reference in the JVM, libraries included. It is also a start-up flag, not manageable at run time ([§7](#7-reference-types-cleaner-and-the-end-of-finalization)).
- *Would `WeakReference` values be better?* No: a thumbnail held only by the cache would be cleared at the next collection that sees it, so the cache would hit almost never. Weak references suit metadata keyed by objects someone else keeps alive ([Q09.19](#q09-19), [Q04.18](04-java-collections-internals.md#q04-18)).
- *How would you have found this from the logs alone?* Heap after collection that climbs and stays near the maximum while traffic is flat, mixed or full collections that get longer as it climbs, and `-Xlog:gc+phases+ref=debug` showing large `SoftReference Discovered` counts; then a heap histogram (`jcmd <pid> GC.class_histogram`) dominated by `byte[]` and `SoftReference` [Lab: SoftReferencePolicyTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s07/SoftReferencePolicyTest.java) [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). The heap-dump workflow is [10 § 8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s.
- *Is there ever a good use for soft references?* A cache whose entries are expensive to rebuild, in a JVM whose other memory use is small and steady, where clearing everything at once is acceptable; even then an explicit bound is easier to reason about. The Javadoc's "memory-sensitive caches" describes the mechanism's intent, not a guarantee of good behavior [Doc: Java 25 API, SoftReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/SoftReference.html).

**Trap to avoid.** Fixing only bug 3 with a `ReferenceQueue`. The map then shrinks correctly, but the heap still fills with thumbnails nobody asked for twice, and the double full GC still empties the cache at once; the bound is the fix.

</details>

<a id="q09-23"></a>
### Q09.23 · Concept · Heap sizing in containers: `-Xmx` vs `MaxRAMPercentage`, the 25% default, and the non-heap headroom
<!-- ledger: architect-md-04-24, architect-md-08-05 -->

A service moves into Kubernetes pods with a 2 GiB memory limit. How does the JVM decide the heap size if nobody sets one, how do `-Xmx` and `-XX:MaxRAMPercentage` differ, and how much of the 2 GiB should the heap get?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** With no heap flag, the JVM takes the memory it can see, which in a container is the cgroup's memory limit, and makes the maximum heap a quarter of it (`MaxRAMPercentage`, default 25), so a 2 GiB pod gets a 512 MB heap; very small limits (under about 250 MB) get half instead, and the initial heap is 1.5625%. `-Xmx` sets an absolute size and overrides the percentages; `MaxRAMPercentage` scales with whatever limit the pod has, so one image fits every pod size. The heap must never take the whole limit, because thread stacks, Metaspace, the code cache, direct buffers and the collector's own tables live outside it and count against the same limit. Start around 50 to 75% and settle the number by measuring the non-heap memory under load.

**Full explanation.** The rules come from [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs); this answer puts them in the order an interviewer expects.

1. **What the JVM sees.** The man page defines the available memory as "the minimum of the machine's physical memory and any constraints set by the environment (e.g. container)" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). On Linux, HotSpot reads the container's limit from the cgroup when one is set [Src: HotSpot jdk-25-ga, os_linux.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/linux/os_linux.cpp), and Kubernetes turns the container's memory limit into exactly that: "The memory limit defines a memory limit for that cgroup" [Doc: Kubernetes docs, Resource Management for Pods and Containers](https://kubernetes.io/docs/concepts/configuration/manage-resources-containers/). Container detection is `-XX:+UseContainerSupport`, on by default [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).
2. **The default computation.** A quarter of that memory (`-XX:MaxRAMPercentage=25`), never below a small heap of about 125 MB; if half the memory (`-XX:MinRAMPercentage=50`) is itself below that small heap, the heap is the half; the initial heap is `-XX:InitialRAMPercentage`, 1.5625% [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) [Src: HotSpot jdk-25-ga, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/arguments.cpp). In the lab, with `-XX:MaxRAM` standing in for the limit: 2 GB gives a 512 MB maximum and a 32 MB initial heap, 300 MB gives the 125 MB floor, 200 MB gives 100 MB [Lab: HeapSizingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/HeapSizingTest.java).
3. **`-Xmx` versus the percentage.** `-Xmx` (an alias of `-XX:MaxHeapSize`) is an absolute number and wins over any percentage; with `-Xmx300m` and `-XX:MaxRAMPercentage=75` together, the heap is 300 MB [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java) [Lab: HeapSizingTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/HeapSizingTest.java). That is the difference that matters in operations: with `-Xmx` baked into the image, raising the pod's limit from 2 to 4 GiB changes nothing in the JVM; with `-XX:MaxRAMPercentage=75`, the same image gets 1.5 GB in the first pod and 3 GB in the second.
4. **The headroom.** The limit covers the whole process. On Linux/x64 each platform thread reserves a 1 MB stack, the code cache can reach 240 MB, Metaspace has no limit by default, and direct buffers are sized by the JVM unless `-XX:MaxDirectMemorySize` says otherwise ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)'s budget table) [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java) [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java). Kubernetes adds one more: files in a memory-backed `emptyDir` volume count as the container's memory use [Doc: Kubernetes docs, Resource Management for Pods and Containers](https://kubernetes.io/docs/concepts/configuration/manage-resources-containers/). At 75% of 2 GiB, 512 MB remains for all of that, which 200 threads and a full code cache would nearly use up; at 75% of 8 GiB, 2 GB remains, because most non-heap costs do not grow with the limit. So the right percentage rises with the pod size, and "25 to 30% headroom" is a rule of thumb to start from, not a JVM fact. The number comes from Native Memory Tracking on the real service under load ([10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)).

When the heap is too big for the limit, the process is killed from outside with exit code 137, with no `OutOfMemoryError` and no heap dump; [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)'s Production scenario walks through that incident.

**Code.** Checking what a JVM will choose for a given limit, without deploying it, and what a running pod actually uses:

```bash
# What the JVM would pick for a 2 GiB limit (MaxRAM stands in for the cgroup limit here):
java -XX:MaxRAM=2g -XX:+PrintFlagsFinal -version | grep -E ' (MaxHeapSize|InitialHeapSize|MaxRAMPercentage) '
# The same with the recommended flag:
java -XX:MaxRAM=2g -XX:MaxRAMPercentage=75 -XX:+PrintFlagsFinal -version | grep ' MaxHeapSize '
# Inside the pod: what the JVM read from the cgroup, and the flags in force
java -Xlog:os+container=trace -version
jcmd <pid> VM.flags
```

**Follow-ups an interviewer will ask.**
- *Does the JVM size from the pod's memory request or its limit?* The limit. The request "is mainly used during (Kubernetes) Pod scheduling", while the limit becomes the cgroup's limit [Doc: Kubernetes docs, Resource Management for Pods and Containers](https://kubernetes.io/docs/concepts/configuration/manage-resources-containers/), which is what the JVM reads. A pod with no memory limit therefore sizes its heap from the node's memory, a quarter of a machine shared with every other pod on it.
- *Is this new?* Container detection and the `*RAMPercentage` flags arrived in Java 10 and were backported to 8u191; older Java 8 builds sized the heap from the host's memory, which is where the "the JVM ignores containers" folklore comes from ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) Version notes) [Doc: JDK 10 release notes](https://www.oracle.com/java/technologies/javase/10-relnote-issues.html) [Doc: JDK 8u191 release notes](https://www.oracle.com/java/technologies/javase/8u191-relnotes.html). `-XX:MaxRAMFraction` from those days is unrecognized in 25 and stops the JVM [Lab: LegacyGcFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/LegacyGcFlagsTest.java).
- *Should `-Xms` equal the maximum?* For a latency-sensitive service that owns its memory, yes, with `-XX:+AlwaysPreTouch`: growth and first-touch page faults then happen at start-up, and a heap that does not fit fails at start-up rather than at the first peak [Lab: TuningDefaultsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/TuningDefaultsTest.java). Where footprint matters more, leave the initial size low ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).
- *Does the CPU limit matter for memory?* Indirectly: GC thread counts follow the processors the JVM sees, and each thread has a stack; the bigger effect is on pause times ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) [Lab: GcThreadsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcThreadsTest.java). How pods get their limits is [49](49-containers-kubernetes-and-aws.md)'s.

**Trap to avoid.** "Set `-Xmx` to the container limit so the JVM uses all of it." The limit is for the process, the heap is part of the process, and the kernel, not the JVM, enforces it.

</details>

<a id="q09-24"></a>
### Q09.24 · Trade-off · "Give it a bigger heap": when it helps, when it makes pauses longer, and what live set and allocation rate decide
<!-- ledger: architect-md-04-04, architect-md-04-07 -->

A service on Java 25 has GC trouble: collections are frequent, and once in a while a long pause. Someone proposes doubling the heap. When does a bigger heap help, when does it make pauses longer or change nothing, and which two numbers should decide it?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A bigger heap buys *time between collections*: eden fills less often, so young collections are rarer, request data has more time to die before it is collected, fewer objects are promoted, and the old generation fills more slowly. It does not shorten a pause, because a pause's cost tracks what is live, not how big the heap is. It helps when the heap is small for the **live set** (the data that is reachable at any moment) plus the **allocation rate**. It does not help when the live set keeps growing (a leak only fails later), and it can make the rare pauses longer: a Serial or Parallel full collection has more heap to process, and above about 32 GB references stop being compressed. Under G1 the pause length follows the live data and the pause goal more than the heap size; under ZGC pauses do not grow with the heap at all. Measure the live set and the allocation rate from the GC log first.

**Full explanation.** Three quantities decide what a heap size does ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections) has the mechanism):

| Quantity | Read it from | What it decides |
|---|---|---|
| Allocation rate | heap before pause n+1 minus heap after pause n, over the time between ([Q09.15](#q09-15)) | how often eden fills, so how often young collections run |
| Live set | heap after a full collection, or after a G1 Remark ([Q09.15](#q09-15)) | the minimum the heap must hold, and what every old-generation collection has to mark and move |
| Survival and promotion | heap after successive young pauses; `-Xlog:gc+age` | how fast the old generation fills, so how often old, mixed or full collections come |

A young pause costs, to a first approximation, what it copies: "the costs of such collections are, to the first order, proportional to the number of live objects being collected" [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html). A bigger eden does not add live objects at collection time, because data that dies young is dead either way; it only spaces the collections out, and the extra time lets more medium-lived data die before anyone copies it.

*When it helps.* The heap is small for the traffic: collections are frequent, and objects that would die are promoted because a collection catches them alive. In the lab, the same request traffic (1,000 requests in flight, each keeping 8 KiB until it ends) ran 59 young and 2 full collections in a 128 MB Serial heap with a 32 MB young generation, and 11 young and no full collection with a 512 MB heap whose default young generation is a third of it [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java). Under ZGC, a bigger heap is the main tuning knob, because it gives concurrent collection time to finish before allocation runs out of room ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)) [Doc: GC Tuning Guide 25, The Z Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/z-garbage-collector1.html).

*When it makes the rare pauses longer.* If promoted garbage still reaches the old generation, a bigger heap lets more of it pile up before the full collection that clears it. In the lab, with 3,000 requests in flight (more than the 32 MB young generation's survivors could hold), a 128 MB Serial heap ran 41 full collections of about 16 ms on average, each compacting `122M->24M`; a 1 GB heap with the same young generation ran 3, of about 63 ms each, each compacting `1016M->64M` (three runs, 2026-12-10) [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java). Total full-GC time fell; the worst pause quadrupled. For a batch job that is a win; for a service with a p99 objective it may be the wrong trade. The guide's general statement is that "a very large young generation may maximize throughput, but does so at the expense of footprint, promptness, and pause times" [Doc: GC Tuning Guide 25, Garbage Collector Implementation](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-collector-implementation.html).

*Where the source's simple version is wrong.* "Bigger heap, longer pauses" is a statement about stop-the-world old collections. G1 does not size its young pauses from the heap: it sizes the young generation to meet the pause goal (`MaxGCPauseMillis`, 200 ms by default) and reclaims old regions a few at a time in mixed collections, so its pauses track the live objects it copies and the goal ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects), [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). ZGC's pauses do not increase with the heap or live-set size [Doc: JEP 333](https://openjdk.org/jeps/333). The heap size still matters to G1 when it falls back to a full GC, which is a whole-heap stop ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)).

*When it changes nothing, or hurts elsewhere.*
- **A growing live set.** A leak in a bigger heap fails later, with a bigger heap dump; the heap after each full collection keeps climbing either way ([Q09.02](#q09-02)).
- **Pauses that are not GC.** Time-to-safepoint and non-GC safepoints are unaffected by the heap ([§9](#9-safepoints-and-time-to-safepoint), [Q09.25](#q09-25)).
- **The container.** Heap comes out of the same limit as everything else ([Q09.23](#q09-23)).
- **The 32 GB line.** Past `4GB * ObjectAlignmentInBytes`, HotSpot stops compressing references, so a heap just above 32 GB can hold less than one just below it ([Q08.07](08-jvm-memory-and-class-loading.md#q08-07)).

The decision, then: compute live set and allocation rate from the log. If the heap after full collections is a small fraction of the maximum and collections are infrequent, the heap is not the problem. If it is close to the maximum, or promotion is driven by frequent young collections, a bigger heap is the cheapest fix, provided the worst single pause it produces still fits the latency objective.

**Follow-ups an interviewer will ask.**
- *How big, then?* The Tuning Guide's order is goals first, then a maximum heap "unless you know that you need a heap greater than the default", then let ergonomics adapt ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) [Doc: GC Tuning Guide 25, Ergonomics](https://docs.oracle.com/en/java/javase/25/gctuning/ergonomics.html). In practice: the live set, plus room for the allocation between old-generation cycles (G1) or during a concurrent cycle (ZGC), then confirm with a GC log under production load.
- *Would a bigger young generation alone do the same?* For Serial and Parallel, often, and the man page recommends 25 to 50% of the heap for them; for G1, do not fix it, because a fixed young size "practically disables pause-time control" ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java) [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html).
- *And a smaller heap?* Footprint goes down and collections come more often. The collectors' ergonomics already shrink the heap once the pause and throughput goals are met ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)); forcing it lower trades CPU for memory.
- *What is the cheapest way to cut allocation rate instead?* Find the allocation sites with a JFR recording and fix the biggest one (a per-request buffer, a boxed stream); [10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control) covers the profiling.

**Trap to avoid.** Answering "a bigger heap means longer pauses" or "a bigger heap fixes GC" without naming the collector and the numbers. The honest answer is conditional: it trades frequency for the size of the occasional full collection, and only the live set and allocation rate tell you which side of the trade you are on.

</details>

<a id="q09-25"></a>
### Q09.25 · Production scenario · API latency spikes with low CPU: proving or ruling out GC with logs, percentiles and safepoint data
<!-- ledger: architect-md-04-02, architect-md-04-06; architect-md-05-30, architect-md-01-22 -->

*As the interviewer frames it:* "Our order API on Java 25 (G1, 4 GiB heap, pods with 2 CPUs) has p99 spikes from 120 ms to 900 ms several times an hour. Average latency barely moves, and the CPU graph stays around 30%. One engineer says 'it can't be GC, CPU is low'; another wants to switch to ZGC. How do you prove or rule out GC, and what do you do in each case?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Low average CPU proves nothing: a stop-the-world pause of a few hundred milliseconds is invisible in a CPU graph averaged over a minute, and while it lasts the application threads are not using CPU at all. Line up three timelines on the same clock: request latency percentiles, the GC log, and the safepoint log. If the slow requests coincide with long `Pause` lines, it is the collector; if they coincide with safepoints whose `Reaching safepoint` is long while the GC pause is short, it is time-to-safepoint; if neither shows a stop at those moments, it is not the JVM, and the usual suspects are CPU throttling, a pool or lock, or a downstream call. Fix the cause the evidence names; a collector switch fixes only the first case.

**Full explanation.**

*Symptoms.* Tail spikes with a flat average mean a few requests are delayed a lot, which is what a stop-the-world event does: every request in flight at that moment waits for it. Averages and CPU graphs hide such events, so only percentiles over short windows show them ([44](44-observability-logging-metrics-slos.md) covers why). The CPU graph is misleading in both directions. GC worker threads do use CPU during a pause, but a 400 ms pause on 2 CPUs is at most 0.8 CPU-seconds, about 0.7% of one minute of a 2-CPU pod, so the sampled average barely moves (arithmetic). And a pod that hit its CPU limit is paused by the kernel ("the kernel waits before allowing that cgroup to resume execution") [Doc: Kubernetes docs, Resource Management for Pods and Containers](https://kubernetes.io/docs/concepts/configuration/manage-resources-containers/), which also looks like low CPU on an averaged graph.

*Ranked hypotheses.*
1. **A long GC pause.** A full collection, an evacuation failure, a humongous-allocation burst ([Q09.14](#q09-14)) or long mixed pauses. Most likely on a G1 service with 4 GiB and no logs read yet.
2. **Time-to-safepoint or a non-GC safepoint.** A short GC pause preceded by a long wait for one thread, or a thread dump or heap inspection that stops everything ([§9](#9-safepoints-and-time-to-safepoint)). Likely if the GC log alone has already been checked and "looked fine".
3. **CPU throttling.** GC worker threads and request threads both stall when the pod has used its CPU quota for the period; GC thread counts follow the processors the JVM sees ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).
4. **Not the JVM.** Connection-pool exhaustion, a lock, a slow downstream; these delay only the requests that use the resource, not every request in flight.

*Confirming evidence.*
- **The GC log with wall-clock time** (`-Xlog:gc*,safepoint:file=…:time,uptime,level,tags`, [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)'s configuration, switchable at run time with `jcmd <pid> VM.log`). For each spike, the pause lines within a second of it: kind, cause, duration. A `Pause Full` or a pause close to 800 ms at the spike's timestamp is hypothesis 1 confirmed [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework). The duration on a pause line leaves out the time to reach the safepoint [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java).
- **The safepoint lines at the same timestamps.** `Total` is how long the application was stopped; a large `Reaching safepoint` with a small `At safepoint` is hypothesis 2; a `ThreadDump`, `FindDeadlocks` or `GC_HeapInspection` operation names a non-GC stop [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp) [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java). [Q09.27](#q09-27) reads the line field by field.
- **The `gc,cpu` line of the pause** (`User=… Sys=… Real=…`, part of `-Xlog:gc*`) [Lab: GcLogFormatTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s08/GcLogFormatTest.java). With 2 workers, `Real` far above `User` divided by 2 says the workers were waiting rather than working: throttling or a busy node (hypothesis 3), confirmed by the pod's throttling metrics ([49](49-containers-kubernetes-and-aws.md)).
- **Pause arithmetic.** Sum of stopped time per minute and the pause percentiles ([Q09.15](#q09-15)); if stopped time cannot account for the number of slow requests, part of the tail is elsewhere ([Q09.18](#q09-18) does this arithmetic for a p99).
- **Inside the process,** JDK Flight Recorder's default settings already record `jdk.GarbageCollection`, and `jdk.SafepointBegin` above 10 ms, so a recording started during an incident shows the same stops with stack context ([10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)) [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc). Third-party log viewers such as GCViewer or GCeasy plot the same log; they read what the JVM wrote and add nothing the log does not have.

*Fix, by what the evidence says.*
- GC pauses: fix the pause kind, not the collector. Full GCs after evacuation failures need a heap sized for the live set and the allocation rate ([Q09.24](#q09-24), [Q09.26](#q09-26)); humongous causes need chunked allocations ([Q09.14](#q09-14)); long young pauses with a fixed `-Xmn` need that flag removed ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)). Only when G1's remaining mixed or young pauses still break the objective is ZGC the next step ([Q09.18](#q09-18)).
- Time-to-safepoint: find the late thread and its loop ([Q09.28](#q09-28)); stop agents from taking thread dumps on a timer ([§9](#9-safepoints-and-time-to-safepoint)).
- Throttling: raise the CPU limit or lower the GC threads to what the quota can run ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs), [49](49-containers-kubernetes-and-aws.md)).
- Not the JVM: the evidence moves to traces and pool metrics ([45](45-opentelemetry.md)).

*Prevention and monitoring.* Keep `-Xlog:gc*,safepoint` with both clocks on in every environment ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)); export stopped time per minute and the maximum pause as metrics next to p99 latency; alert on `Pause Full` and on `Reaching safepoint` above a threshold; and load-test any change of collector or heap on percentiles, not only on averages.

**Follow-ups an interviewer will ask.**
- *A trace shows a 500 ms span whose child spans add up to 100 ms. Could the other 400 ms be GC?* Yes, among other causes (work that is not instrumented, queueing, serialization). A stop-the-world pause shows up as the *same* gap in every span that was open at that moment, across unrelated requests, and it lines up with a pause or safepoint line in the log; a slow downstream or a queue shows in some requests only. Correlate on timestamps; instrumentation gaps are [45](45-opentelemetry.md)'s.
- *Can a GC pause break a distributed lock?* Yes: a thread that holds a lock with a 500 ms lease and is stopped for 900 ms resumes believing it still holds the lock, while another process has taken it. The JVM cannot prevent that; the protocol must, with fencing tokens that the protected resource checks ([27](27-redis.md), [40](40-distributed-systems-fundamentals.md)). This is why lease lengths are compared with the worst pause in the log, not the typical one.
- *Would ZGC have avoided the spikes?* Only if they were GC pauses whose length comes from copying live data; it does nothing for time-to-safepoint or throttling, and adds CPU cost and its own stall mode ([Q09.17](#q09-17), [Q09.18](#q09-18)).
- *The GC log was off when it happened. What now?* Turn it on in the running JVM with `jcmd <pid> VM.log` [Doc: java 25 man page, unified logging](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#enable-logging-with-the-jvm-unified-logging-framework) and wait for the next spike; the past incident stays unexplained, which is the argument for logging by default.

**Trap to avoid.** Treating low average CPU as proof that GC is innocent, or a short GC pause in the log as proof that the JVM did not stop. Only the safepoint log measures the whole stop, and only timestamps tie it to the slow requests.

</details>

<a id="q09-26"></a>
### Q09.26 · Production scenario · At 10x traffic the old generation fills and pauses stack up: an allocation storm traced through the GC log
<!-- ledger: architect-md-02-15 -->

*As the interviewer frames it:* "A checkout service handles 300 requests per second with GC pauses nobody notices. During a sale, traffic goes to 3,000 per second. Within minutes, young pauses get longer, the heap after each young pause keeps climbing, and then full collections start, each one stalling every request. Code and heap size are unchanged. Explain the mechanism from the GC log, and what you would change."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Ten times the traffic means ten times the allocation rate, so young collections run ten times as often, and ten times as many requests in flight at any moment, so each young collection finds ten times as much request data still alive. When that live data no longer fits in the survivor space, the excess is promoted at once, the tenuring threshold drops to 1, and the old generation fills with request data that dies a moment later. The heap after each young pause climbs, young pauses get longer because they copy more, and when the old generation is full a full collection (or, under G1, an evacuation failure and then a full GC) stops everything. The log shows each step. The fixes reduce the live data per collection: a heap and young generation sized for peak, less allocation per request, and shorter request lifetimes.

**Full explanation.**

*Symptoms.* Pauses that worsen with load, with no change in code, point at the relation between allocation, object lifetime and heap size, not at a bug. A climbing "after" value across young pauses is the signature of promotion ([Q09.15](#q09-15)).

*Ranked hypotheses.*
1. **Survivor overflow at peak** (premature promotion, [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). Requests in flight are the arrival rate multiplied by how long each request takes: 300 per second at 100 ms is about 30 open requests; 3,000 per second at the same latency is about 300, and more if latency itself rises (arithmetic). Each open request's data is live at a collection, so the bytes a young collection must copy grow with traffic.
2. **A leak or a growing cache exposed by traffic.** Also a climbing floor, but the heap after *full* collections climbs too, and it does not come back down after the sale.
3. **The peak changes something else**: a per-request buffer that becomes humongous ([Q09.14](#q09-14)), or time-to-safepoint behind longer pauses ([Q09.25](#q09-25)).

*Confirming evidence.* `-Xlog:gc,gc+age=debug` (or `-Xlog:gc*`) before and during the peak. The lab reproduces the mechanism with a fixed young generation so that the numbers are easy to read: Serial, a 128 MB heap with a 32 MB young generation (3.2 MB per survivor space), and requests that each keep 8 KiB until they finish and allocate 32 KiB of temporary garbage. At 100 requests in flight every young pause looked like this:

```text
[debug][gc,age] GC(0) Desired survivor size 1671168 bytes, new threshold 15 (max threshold 15)
[info ][gc    ] GC(0) Pause Young (Allocation Failure) 26M->2M(124M) 1.380ms
[debug][gc,age] GC(1) Desired survivor size 1671168 bytes, new threshold 15 (max threshold 15)
[info ][gc    ] GC(1) Pause Young (Allocation Failure) 27M->2M(124M) 1.061ms
```

At 1,000 in flight, the same work per request:

```text
[debug][gc,age] GC(0) Desired survivor size 1671168 bytes, new threshold 1 (max threshold 15)
[info ][gc    ] GC(0) Pause Young (Allocation Failure) 26M->6M(124M) 4.276ms
[debug][gc,age] GC(1) Desired survivor size 1671168 bytes, new threshold 1 (max threshold 15)
[info ][gc    ] GC(1) Pause Young (Allocation Failure) 31M->9M(124M) 4.809ms
…
[info ][gc    ] GC(27) Pause Young (Allocation Failure) 118M->97M(124M) 3.509ms
[info ][gc    ] GC(28) Pause Full (Allocation Failure) 122M->13M(124M) 14.636ms
```

(one run each, 2026-12-10, JDK 25.0.5.1, uptime decorators removed). Reading it: the threshold is 1 at every young pause, because 8 MiB of live request data cannot fit the 1.6 MB the survivor space aims for (`TargetSurvivorRatio`, [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)); the heap after each young pause climbs by about 3 MB, which is promoted request data; each young pause costs several times as much, because it copies more; and when the old generation is full, a full collection reclaims almost all of it (`122M->13M`), because the promoted requests had long since finished. Over the run, the 100-in-flight version used 23 ms of young-pause time and no full collection; the 1,000-in-flight version 166 ms and 2 full collections for about the same number of young pauses. The test asserts the shape: threshold 15 everywhere at low load, 1 everywhere at peak, no full collection at low load and at least one at peak, and more than three times the young-pause time, green in 3 of 3 runs [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java).

Under G1, the same pressure takes G1's path: it sizes the young generation and its survivor regions itself, so the numbers differ, but when promotion outruns marking and mixed collections, the log shows `Evacuation Failure` and then `Pause Full (G1 Compaction Pause)` ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects), [Q09.06](#q09-06)). The questions to ask the log are the same: is the floor after young pauses rising, how much survives each young pause, and does the old generation empty at the full collection (promoted garbage) or not (a leak)?

*Fix.*
1. **Size for the peak, not the average.** A heap and young generation that hold the peak's in-flight data keep it in the young generation; in the lab, the same 1,000-in-flight traffic in a 512 MB heap ran no full collection ([Q09.24](#q09-24)) [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java). Under G1, give it the heap and leave young sizing to it ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)).
2. **Allocate less per request.** Allocation rate sets how often collections run, so per-request garbage (copies of payloads, boxed streams, string building for logs nobody reads) is the lever that scales with traffic; a JFR allocation profile finds the sites ([10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)).
3. **Shorten request lifetimes, and cap them.** Data held while waiting on a slow downstream is live at every collection; timeouts and bounded concurrency (admission control, bulkheads) cap the in-flight count, and therefore the live young data ([40](40-distributed-systems-fundamentals.md)).
4. **Scale out before the heap is the bottleneck.** More instances divide the in-flight data; that is the capacity plan, not a GC flag.

*Prevention and monitoring.* Load-test at peak traffic with the GC log on and compare the heap after young pauses, the threshold and promotion per pause with normal load; alert on `Pause Full` and on a heap-after-young-pause trend; plot allocation rate (from the log or JFR) per request alongside the request rate, so a code change that doubles allocation per request is visible before the next sale.

**Follow-ups an interviewer will ask.**
- *Why does latency make it worse?* Requests in flight are rate times duration, so a slow downstream at the same traffic raises the live data per collection, which lengthens the pauses, which raises latency: a feedback loop. [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections) calls it out in its failure modes.
- *Would raising `MaxTenuringThreshold` help?* No: the threshold in force is computed from what fits in the survivor space, and the log already shows 1; the maximum is not the limit here ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)).
- *How is this different from the start-up cache that filled the old generation?* That incident ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)'s Production scenario) is one burst of medium-lived data at a refresh, unrelated to traffic; this one is steady promotion that scales with traffic and stops when the peak ends.
- *How do you tell promoted garbage from a leak in one log?* Look at the heap after each full collection: promoted request data is reclaimed (`122M->13M` here), a leak is not, and its floor rises from one full collection to the next ([Q09.02](#q09-02)).

**Trap to avoid.** Blaming the collector, or tuning `MaxGCPauseMillis` or the tenuring threshold, before computing allocation rate and promotion per young pause at peak. The log tells you how much survives each collection; that number, not a flag, is what the fix has to change.

</details>

<a id="q09-27"></a>
### Q09.27 · Concept · Safepoints and time-to-safepoint: what stops the world besides GC, how threads reach a safepoint, and `-Xlog:safepoint`
<!-- ledger: architect-md-04-05 -->

What is a safepoint, which operations need one besides garbage collection, how do running threads get to it, what is time-to-safepoint, and how do you see all of it in a Java 25 log?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A safepoint is a state in which every Java thread is stopped at a point where the JVM knows exactly where its references are, so the VM thread can run an operation that must not race with Java code. Stop-the-world GC phases need one, and so do thread dumps, deadlock detection, heap dumps and class histograms, class redefinition and deoptimization. The VM thread arms a poll; interpreted and compiled code check it at method returns and loop back-edges, threads in native code or blocked already count as stopped. **Time-to-safepoint** is the time from arming until the last thread stops; one thread in a loop without a poll makes everyone wait. `-Xlog:safepoint` prints one line per safepoint with the operation's name, the reaching time, the time at the safepoint and the total; the old `-XX:+PrintSafepointStatistics` no longer exists.

**Full explanation.** [§9](#9-safepoints-and-time-to-safepoint) has the mechanism and the lab; the parts an interviewer probes:

- **The guarantee.** In HotSpot's words, at a safepoint "All Java threads are running in native, blocked in OS or stopped at safepoint" [Src: HotSpot jdk-25-ga, safepoint.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.hpp). No Java code can change a reference or a frame, so a collector can scan roots and move objects, and a thread dump can walk stacks that hold still.
- **What runs at one.** Each such job is a named VM operation. JDK 25's list holds every collector's pauses and non-GC work such as `ThreadDump`, `FindDeadlocks`, `HeapDumper`, `GC_HeapInspection`, `RedefineClasses` and `DeoptimizeAll` [Src: HotSpot jdk-25-ga, vmOperation.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vmOperation.hpp). In the lab, `Thread.getAllStackTraces()` logged a `ThreadDump` safepoint and `ThreadMXBean.findDeadlockedThreads()` a `FindDeadlocks` one, in a JVM that collected nothing [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java).
- **How threads get there.** Interpreted code checks the poll at branches and returns; compiled code reads a polling page that faults when armed; a thread in native code is not waited for and blocks only when it returns to Java; blocked threads are already safe [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp). C2 removes the poll from *counted* loops (an `int` index with a known bound) unless `-XX:+UseCountedLoopSafepoints` is on, and the default depends on the collector: G1, ZGC and Shenandoah keep a poll every 1,000 iterations through loop strip mining, Serial and Parallel do not [Src: HotSpot jdk-25-ga, loopnode.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/loopnode.cpp) [Src: HotSpot jdk-25-ga, g1Arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1Arguments.cpp) [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java).
- **Time-to-safepoint.** The threads that stopped first sit idle while the VM waits for the last one, so the application's stop is TTSP plus the operation plus restarting. In the lab, a C2-compiled counted loop under Serial held a `System.gc()` safepoint for about 2 s against 0.11 ms with strip mining on [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java).
- **Handshakes.** Since Java 10, many operations that used to stop every thread stop one at a time: a thread-local handshake runs a callback on each target thread "without performing a global VM safepoint" [Doc: JEP 312](https://openjdk.org/jeps/312). They still wait for the target to reach a poll, and `-Xlog:handshake` logs them ([§9](#9-safepoints-and-time-to-safepoint)).

**Reading the log.** One line per safepoint, at info level on the `safepoint` tag [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp):

```text
[0.288s][info][safepoint] Safepoint "G1CollectFull", Time since last: 272215995 ns, Reaching safepoint: 99967 ns, At safepoint: 4493895 ns, Leaving safepoint: 57365 ns, Total: 4651227 ns, Threads: 2 runnable, 11 total
```

The operation name says what stopped the world; `Reaching safepoint` is TTSP; `At safepoint` is the operation, which for a GC is the pause the GC log shows; `Total` is the whole stop; `Threads: 2 runnable` counts the threads still running at the first check, the ones the VM had to wait for; many short `Time since last` values in a row are a safepoint storm [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java). The Java 8 flags `PrintGCApplicationStoppedTime` and `PrintGCApplicationConcurrentTime` both map to this tag [Doc: java 25 man page, Convert GC Logging Flags to Xlog](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#convert-gc-logging-flags-to-xlog); `-XX:+PrintSafepointStatistics`, which the old answer recommends, was deprecated in 11, expired in 13, and stops a Java 25 JVM as an unrecognized option; its replacement is `-Xlog:safepoint+stats` [Src: HotSpot jdk-11+28, arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-11+28/src/hotspot/share/runtime/arguments.cpp) [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java).

**Code.** The production configuration that keeps both logs, and the diagnostic flags for a staging run that name the late thread ([§9](#9-safepoints-and-time-to-safepoint) explains each):

```bash
java -Xlog:gc*,safepoint:file=/var/log/app/gc-%p.log:time,uptime,level,tags:filecount=10,filesize=20m -jar app.jar
# Staging only (not in the man page): print the threads that have not stopped after 100 ms, and per-operation statistics
java -XX:+SafepointTimeout -XX:SafepointTimeoutDelay=100 -Xlog:safepoint,safepoint+stats -jar app.jar
```

**Follow-ups an interviewer will ask.**
- *Does `-Xlog:gc*` include the safepoint lines?* No: `gc*` selects tag sets that contain `gc`, and `safepoint` is a separate tag, so a Java 8 configuration migrated to `-Xlog:gc*` alone silently loses the stopped-time lines; name both [Lab: SafepointLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/SafepointLogTest.java).
- *Does a thread blocked in a long JNI or database driver call delay the safepoint?* Not while it is in native code: the VM does not wait for it, and it stops when it returns to Java [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp). The thread that delays a safepoint is running compiled Java code without a poll.
- *Do ZGC and Shenandoah need safepoints?* Yes, for their short pauses (`ZMarkStartYoung`, `ShenandoahInitMark` and others in the operation list); they keep the work inside each one small, and process thread stacks concurrently ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes), [Q09.17](#q09-17)). Their safepoints wait for slow threads like any other.
- *Is it safe to call `ThreadMXBean.dumpAllThreads` from a health check?* It is a global safepoint every time, so a check every few seconds adds stops that each wait for the slowest thread; use JFR's sampling instead ([§9](#9-safepoints-and-time-to-safepoint), [10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)).

**Trap to avoid.** Saying "safepoints are GC pauses". A safepoint is the mechanism that stops threads; GC is one of its users, the stop includes the time to get there, and only `-Xlog:safepoint` measures it.

</details>

<a id="q09-28"></a>
### Q09.28 · Bug hunt · The GC pause was 3 ms but the application stopped for 600 ms: find the loop that delays the safepoint
<!-- ledger: architect-md-04-05 -->

A quote service runs on G1. To "squeeze out throughput", its start script was copied from a tuning post:

```bash
JAVA_OPTS="-XX:+UseG1GC -Xmx2g -XX:-UseCountedLoopSafepoints -Xlog:gc,safepoint:file=gc.log:time,uptime"
```

Since then, every few minutes all request threads freeze at once for about 600 ms. The GC log shows young pauses of 3 ms at those moments, and the safepoint line next to each says `Reaching safepoint: 598000000 ns, At safepoint: 3100000 ns … Threads: 1 runnable`. Besides the request threads, the service runs these three background threads (the lab's version of them):

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m09/outputs/Q09_28.java
    // Monte Carlo estimate: the share of simulated paths whose loss falls in the worst 5%.
    public static double lossProbability(int paths, long seed) {
        long state = seed;
        long losses = 0;
        for (int path = 0; path < paths; path++) {
            state = state * 6364136223846793005L + 1442695040888963407L; // next pseudo-random step
            if ((state >>> 33) % 100 < 5) {
                losses++;
            }
        }
        return (double) losses / paths;
    }

    private static void refreshCaches() {
        try {
            while (true) {
                Thread.sleep(60_000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void writeAudit() {
        synchronized (AUDIT_LOCK) {
            try {
                AUDIT_LOCK.wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
```

A scheduler thread named `risk-job` calls `lossProbability(1_500_000_000, seed)`; `cache-refresher` runs `refreshCaches()`; `audit-writer` runs `writeAudit()`. Which thread delays the safepoint, why, and what is the fix?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The `risk-job` thread, inside the `for (int path = 0; path < paths; path++)` loop. It is a counted loop (an `int` index, a stride of one, a bound fixed before the loop starts), so C2 compiles it without a safepoint poll unless `UseCountedLoopSafepoints` is on, and the start script turned it off. When a young collection is requested, every other thread stops within microseconds and then waits until the risk job's 1.5-billion-iteration loop ends or the method returns: that wait is the 598 ms of `Reaching safepoint`, and the 3 ms GC pause comes after it. The sleeping and waiting threads are not the problem, because blocked threads already count as stopped. The fix: delete `-XX:-UseCountedLoopSafepoints`, which restores G1's default of a poll every 1,000 iterations.

**Full explanation.** Work from the log line to the code:

1. **The stop is not the collector's.** `At safepoint` (3.1 ms) is the pause the GC log reports; `Reaching safepoint` (598 ms) is the time-to-safepoint, almost the whole `Total` ([Q09.27](#q09-27)). The collector is fast; something kept the VM from starting it.
2. **One thread was late.** `Threads: 1 runnable` means one thread was still running when the VM first checked; every other Java thread was already stopped or safe [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp).
3. **Which thread could keep running?** Not `cache-refresher`: a sleeping thread is blocked, and "blocked threads" are safe and cannot leave the blocking call until the operation ends. Not `audit-writer`: waiting on a monitor is the same case [Src: HotSpot jdk-25-ga, safepoint.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/safepoint.cpp). Only `risk-job` is running Java code.
4. **Why that loop has no poll.** C2 keeps a safepoint in loops that are not counted loops and removes it from counted loops unless `UseCountedLoopSafepoints` is set [Src: HotSpot jdk-25-ga, loopnode.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/loopnode.cpp). `lossProbability`'s loop is the textbook counted loop, and its body has no call that could carry a poll. G1 turns the flag on with `LoopStripMiningIter=1000` "to offer better pause time guarantees" [Src: HotSpot jdk-25-ga, g1Arguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1Arguments.cpp); `-XX:-UseCountedLoopSafepoints` on the command line takes that away.
5. **Why "every few minutes".** The stop happens only when a safepoint is requested while the risk job is inside the loop; how long it lasts depends on how much of the loop is left, which is why the stops vary in length and cluster around the job's schedule.

The lab runs exactly these threads in a child JVM under G1, waits until `risk-job` has used 50 ms of CPU, and calls `System.gc()`. It starts `risk-job` only after `Compiler.codelist` shows `lossProbability` as C2 code with no C1 version still in use, because `UseCountedLoopSafepoints` is a C2 flag (`PrintFlagsFinal` lists it as `{C2 product}`) and interpreted or C1 code still polls: with the flag off, the same lab program run with `-Xint` or with `-XX:TieredStopAtLevel=1` reached the safepoint in 0.1 ms (2026-12-13). On a loaded machine whose compile queue lags, the job would otherwise start on code that polls. With the copied flag: `Pause Full (System.gc()) 4M->1M(10M) 8.623ms` in the GC log, and `Safepoint "G1CollectFull", … Reaching safepoint: 2864777904 ns, At safepoint: 8819448 ns, … Total: 2873621422 ns, Threads: 1 runnable, 14 total` in the safepoint log, with `System.gc()` returning after 2,874 ms; without the flag, reaching took 0.1 ms (one run each, 2026-12-10; the lab's loop is longer than the scenario's, so its stop is longer). The test asserts more than 300 ms of reaching time and over 90% of the stop with the flag, one runnable thread, a GC pause under a tenth of the stop, and at least ten times less reaching time without the flag, and prints the safepoint and pause lines when an assertion fails; and with `-XX:+SafepointTimeout -XX:SafepointTimeoutDelay=200` the JVM names `"risk-job"` as the thread that did not reach the safepoint and names neither of the other two; green in 3 of 3 runs [Lab: Q09OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/outputs/Q09OutputsTest.java).

The fix: remove `-XX:-UseCountedLoopSafepoints` from `JAVA_OPTS`. G1's default then strip-mines the loop: "Safepoints are kept in the outer loop while the inner loop can execute at full speed", with 1,000 iterations per inner loop [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java). Then confirm with the same log: `Reaching safepoint` back in microseconds at the risk job's run times.

**Follow-ups an interviewer will ask.**
- *How would you find the thread if the code were not in front of you?* Run a staging copy with `-XX:+SafepointTimeout -XX:SafepointTimeoutDelay=100`: the JVM prints the threads that have not reached the safepoint after the delay, by name and state ([§9](#9-safepoints-and-time-to-safepoint)); then a CPU profile of that thread names the method ([10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)). Naming threads is what makes this output useful.
- *What if the service must run Parallel for throughput?* Then the default is no poll in counted loops, and the same stall appears without any flag; add both `-XX:+UseCountedLoopSafepoints` and `-XX:LoopStripMiningIter=1000`, because the first alone polls on every iteration, and measure the throughput you gave back ([§9](#9-safepoints-and-time-to-safepoint)'s Production scenario) [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java).
- *Why did the GC log look healthy?* Its pause duration is measured from the start of the operation, after every thread has stopped, so the 598 ms of waiting is in no GC line; only the safepoint log has it ([§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) [Lab: TimeToSafepointTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s09/TimeToSafepointTest.java).
- *Would ZGC avoid the stall?* No: ZGC's pauses are safepoints too, and it enables the same counted-loop polls; with the flag turned off it would wait for the loop the same way ([Q09.27](#q09-27)) [Src: HotSpot jdk-25-ga, zArguments.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/z/zArguments.cpp).

**Trap to avoid.** Blaming the thread that sleeps for a minute, or the one blocked on a lock, because they "never respond". Blocked threads are the easiest for a safepoint; the dangerous thread is the busiest one, running compiled code with no poll.

</details>

## Hands-on exercises

<a id="ex09-1"></a>
### Exercise 09.1 · A GC-log summarizer

**Problem.** After every incident review, someone on your team opens a G1 log by hand, scrolls through a few thousand lines and computes the same numbers [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) lists: how many pauses, how long, what the 99th percentile is, how fast the application allocates, and whether anything alarming happened (a full GC, an evacuation failure, humongous allocations). Write `GcLogSummary.parse(Stream<String>)`, which reads the output of `-Xlog:gc` from a JDK 25 G1 JVM and returns a summary that answers those questions, so a script or a CI job can run it on every load-test log. One line of input looks like this (from the lab, 2026-12-10, JDK 25.0.5.1):

```text
[0.183s][info][gc] GC(11) Pause Young (Prepare Mixed) (G1 Evacuation Pause) 107M->77M(128M) 1.747ms
```

**Constraints.** JDK only: regular expressions and records, no log-analysis library. The input is `-Xlog:gc` with the default decorators `uptime,level,tags`; a `time` decorator in front may be present, and lines without an uptime cannot be timed, so they are not read as pauses. The parser reads each line once and never throws because of a line's content: a log cut off mid-line, a line from another tag set (`gc,start`, `gc,heap`) or a JVM warning is counted and skipped. The pause kinds are a closed set, so they are an enum, and each kind of alarm is one rule that a new rule can join without touching the others. The tests use real logs from child JVMs with `-XX:+UseG1GC -Xms128m -Xmx128m` (or 64 MB) and the workloads of [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects), plus fixtures copied from lab runs.

**Acceptance criteria.**
- [ ] (1) It reports the collector from the `Using …` line and every pause with its GC id, kind (Young Normal, Young Concurrent Start, Young Prepare Mixed, Young Mixed, Remark, Cleanup, Full), cause, heap before, after and capacity, end uptime and duration; lines it does not recognize are counted, never fatal.
- [ ] (2) It reports the pause count, the total and maximum pause time, and the nearest-rank p99 of the pause durations.
- [ ] (3) It reports the allocation rate, from each pause's heap after to the next pause's heap before over the running time between them, and the GC overhead, the share of the elapsed time spent in pauses.
- [ ] (4) On the log of a real child JVM running a fixed G1 workload with `-Xmx128m`, the number of pauses it parses equals the number of pause lines a plain regular expression counts, and no pause ends with more heap used than it began with.
- [ ] (5) It flags pauses caused by a humongous allocation, evacuation failures (with the reason G1 printed) and full collections as findings with their GC ids.

<details><summary>Hint 1</summary>

Look at the seven pause kinds side by side in [Q09.15](#q09-15)'s log: what is between `Pause` and the heap sizes? For young pauses, a kind in parentheses and then a cause in parentheses; for Remark and Cleanup, nothing; for Full, only a cause. And a young pause that failed to evacuate adds one more parenthesis at the end. Match the fixed outer shape first (`GC(id) Pause <title> … <before>M-><after>M(<capacity>M) <ms>ms`), then parse the middle part separately. Watch the cause `System.gc()`: it contains parentheses itself.

</details>

<details><summary>Hint 2</summary>

For the allocation rate, the heap only grows between pauses because the application allocates, and it shrinks only inside pauses. So the allocation between two consecutive pauses is "before of the next" minus "after of the previous", over the time from the end of the previous pause to the *start* of the next one, which the log gives you as its end uptime minus its duration. Should "consecutive" mean consecutive young pauses? Look at what a Remark line between them does to the heap.

</details>

<details><summary>Worked solution</summary>

**Approach.** Split the job in two: reading one line, which is all regular expressions and no state, and summarizing, which is arithmetic over the list of pauses. Then every number in criteria (2), (3) and (5) is a small method over that list, and each can be tested with hand-made lines whose expected values are computed on paper.

1. **The shape of a pause line.** HotSpot builds a young pause's title as `Pause Young (<kind>) (<cause>)`, followed by ` (Evacuation Failure: <reason>)` when evacuation failed, where the reason is `Allocation`, `Pinned` or both joined by ` / ` [Src: HotSpot jdk-25-ga, g1YoungCollector.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1YoungCollector.cpp). The kinds G1 prints for young pauses are `Normal`, `Prepare Mixed`, `Concurrent Start` and `Mixed` [Src: HotSpot jdk-25-ga, g1GCPauseType.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1GCPauseType.hpp). `Pause Remark` and `Pause Cleanup` are logged with no cause [Src: HotSpot jdk-25-ga, g1VMOperations.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1VMOperations.hpp) [Src: HotSpot jdk-25-ga, g1VMOperations.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1VMOperations.cpp), because the line writer prints ` (<cause>)` only when there is one, then the sizes in whole megabytes and the duration with three decimals [Src: HotSpot jdk-25-ga, gcTraceTime.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcTraceTime.cpp). `Pause Full` carries its cause, for example `G1 Compaction Pause` or `System.gc()` [Src: HotSpot jdk-25-ga, g1CollectedHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1CollectedHeap.cpp) [Src: HotSpot jdk-25-ga, gcCause.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcCause.cpp).
2. **Two patterns, not one.** The outer pattern anchors on what every pause line ends with (sizes and duration) and captures the title and the rest between them. A second pattern reads that rest: empty, or `(cause)` optionally followed by `(Evacuation Failure: reason)`. Its cause group is lazy and the whole pattern is anchored at both ends, so `(System.gc())` is read as the cause `System.gc()` rather than stopping at the first `)`.
3. **Kinds as an enum.** `PauseKind` maps each exact title to a constant. A title the enum does not know, such as the `Pause Young (Allocation Failure)` that Serial and Parallel print (observed 2026-12-10, JDK 25.0.5.1), makes the line unrecognized instead of guessing.
4. **One pass, counted lines.** A private `Reader` takes each line: it keeps the largest uptime seen (the stretch of the JVM's life the log covers), then tries pause, collector and concurrent-phase in that order, and counts everything else. `Concurrent Mark Cycle` and `Concurrent Undo Cycle` lines are recognized but are not pauses ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)).
5. **The numbers.** Count, total and maximum are stream reductions. The nearest-rank p99 sorts the durations and takes the one at rank ⌈0.99 × n⌉, so it is always a pause that happened, never an interpolated value. The GC overhead is the total pause time over the elapsed time. The allocation rate sums, over every pair of consecutive pauses, the growth from one pause's "after" to the next pause's "before", and divides by the running time between them: the next pause's start (its end uptime minus its duration, because the line is printed when the pause ends, [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)) minus the previous pause's end.
6. **Findings as rules.** `FindingRule` is a Strategy written as an enum: each constant inspects one pause and returns a detail or nothing, and `findings()` applies every rule to every pause in log order.

```java
package dev.interview.jvm.m09.ex1;

import java.util.Arrays;
import java.util.Optional;

// The pause titles G1 prints in JDK 25, after "Pause ": four young kinds, the two pauses of a concurrent
// cycle, and the full collection.
public enum PauseKind {
    YOUNG_NORMAL("Young (Normal)"),
    YOUNG_CONCURRENT_START("Young (Concurrent Start)"),
    YOUNG_PREPARE_MIXED("Young (Prepare Mixed)"),
    YOUNG_MIXED("Young (Mixed)"),
    REMARK("Remark"),
    CLEANUP("Cleanup"),
    FULL("Full");

    private final String title;

    PauseKind(String title) {
        this.title = title;
    }

    public String title() {
        return title;
    }

    public boolean isYoung() {
        return title.startsWith("Young");
    }

    static Optional<PauseKind> fromTitle(String title) {
        return Arrays.stream(values()).filter(kind -> kind.title.equals(title)).findFirst();
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/ex1/PauseKind.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex1/PauseKind.java)</sub>

```java
package dev.interview.jvm.m09.ex1;

import java.util.Optional;

// One pause line. HotSpot prints it when the pause ends, so uptimeSeconds is the end of the pause.
// cause is empty for Remark and Cleanup, which print none; evacuationFailure holds the reason G1 printed
// ("Allocation", "Pinned" or both) when a young pause could not evacuate everything.
public record Pause(
        int gcId,
        PauseKind kind,
        String cause,
        Optional<String> evacuationFailure,
        double uptimeSeconds,
        long beforeMb,
        long afterMb,
        long capacityMb,
        double millis) {

    public double startSeconds() {
        return uptimeSeconds - millis / 1000;
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/ex1/Pause.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex1/Pause.java)</sub>

```java
package dev.interview.jvm.m09.ex1;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Reads single lines of -Xlog:gc output with the uptime decorator, for example
// "[0.183s][info][gc] GC(11) Pause Young (Prepare Mixed) (G1 Evacuation Pause) 107M->77M(128M) 1.747ms".
final class GcLogLine {

    private static final Pattern UPTIME = Pattern.compile("\\[(\\d+(?:\\.\\d+)?)s]");
    private static final Pattern COLLECTOR = Pattern.compile("(?:^|] )Using (\\S+)$");
    private static final Pattern CONCURRENT = Pattern.compile("GC\\(\\d+\\) Concurrent ");
    private static final Pattern PAUSE = Pattern.compile(
            "GC\\((\\d+)\\) Pause (Young \\([^)]+\\)|Remark|Cleanup|Full)(.*?) (\\d+)M->(\\d+)M\\((\\d+)M\\) (\\d+\\.\\d+)ms$");
    // What follows the title: nothing, or "(cause)", optionally followed by "(Evacuation Failure: reason)".
    // The lazy cause group lets a cause that itself contains parentheses, "System.gc()", match whole.
    private static final Pattern CAUSE = Pattern.compile("^ \\((.*?)\\)(?: \\(Evacuation Failure: (.+)\\))?$");

    private GcLogLine() {}

    static OptionalDouble uptime(String line) {
        Matcher m = UPTIME.matcher(line);
        return m.find() ? OptionalDouble.of(Double.parseDouble(m.group(1))) : OptionalDouble.empty();
    }

    static Optional<String> collector(String line) {
        Matcher m = COLLECTOR.matcher(line);
        return m.find() ? Optional.of(m.group(1)) : Optional.empty();
    }

    static boolean isConcurrentPhase(String line) {
        return CONCURRENT.matcher(line).find();
    }

    // Empty when the line is not a complete pause line: no uptime, an unknown title, or a cause part that
    // does not have the expected shape.
    static Optional<Pause> pause(String line) {
        Matcher m = PAUSE.matcher(line);
        OptionalDouble uptime = uptime(line);
        if (!m.find() || uptime.isEmpty()) {
            return Optional.empty();
        }
        Optional<PauseKind> kind = PauseKind.fromTitle(m.group(2));
        Optional<Matcher> cause = causeOf(m.group(3));
        if (kind.isEmpty() || cause.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Pause(
                Integer.parseInt(m.group(1)),
                kind.get(),
                cause.get().group(1),
                Optional.ofNullable(cause.get().group(2)),
                uptime.getAsDouble(),
                Long.parseLong(m.group(4)),
                Long.parseLong(m.group(5)),
                Long.parseLong(m.group(6)),
                Double.parseDouble(m.group(7))));
    }

    // Remark and Cleanup print no cause; the empty matcher then reports an empty cause and no failure.
    private static Optional<Matcher> causeOf(String rest) {
        Matcher m = CAUSE.matcher(rest.isEmpty() ? " ()" : rest);
        return m.matches() ? Optional.of(m) : Optional.empty();
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/ex1/GcLogLine.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex1/GcLogLine.java)</sub>

```java
package dev.interview.jvm.m09.ex1;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

// A summary of a G1 log written with -Xlog:gc and the default decorators (uptime,level,tags).
// elapsedSeconds is the largest uptime seen on any line: the stretch of the JVM's life the log covers.
public record GcLogSummary(
        Optional<String> collector,
        List<Pause> pauses,
        int concurrentLines,
        int unrecognizedLines,
        double elapsedSeconds) {

    public GcLogSummary {
        pauses = List.copyOf(pauses);
    }

    public static GcLogSummary parse(Stream<String> lines) {
        Reader reader = new Reader();
        lines.forEach(reader::accept);
        return reader.summary();
    }

    public int pauseCount() {
        return pauses.size();
    }

    public double totalPauseMillis() {
        return pauses.stream().mapToDouble(Pause::millis).sum();
    }

    public double maxPauseMillis() {
        return pauses.stream().mapToDouble(Pause::millis).max().orElse(0);
    }

    // Nearest-rank percentile: the smallest duration with at least 99% of the pauses at or below it.
    public double p99PauseMillis() {
        double[] sorted = pauses.stream().mapToDouble(Pause::millis).sorted().toArray();
        if (sorted.length == 0) {
            return 0;
        }
        int rank = (int) Math.ceil(0.99 * sorted.length);
        return sorted[rank - 1];
    }

    // Share of the elapsed time the application was stopped for these pauses (safepoint reach time excluded).
    public double gcOverhead() {
        return elapsedSeconds == 0 ? 0 : totalPauseMillis() / 1000 / elapsedSeconds;
    }

    // MB allocated per second of running time, from each pause's "after" to the next pause's "before".
    // Every pause counts, not only young ones: Remark and Cleanup also change the heap's used size.
    public double allocationRateMbPerSecond() {
        double allocatedMb = 0;
        double runningSeconds = 0;
        for (int i = 1; i < pauses.size(); i++) {
            Pause previous = pauses.get(i - 1);
            Pause next = pauses.get(i);
            allocatedMb += Math.max(0, next.beforeMb() - previous.afterMb());
            runningSeconds += Math.max(0, next.startSeconds() - previous.uptimeSeconds());
        }
        return runningSeconds == 0 ? 0 : allocatedMb / runningSeconds;
    }

    public List<Finding> findings() {
        return pauses.stream()
                .flatMap(pause -> Arrays.stream(FindingRule.values()).flatMap(rule -> rule.check(pause).stream()))
                .toList();
    }

    // Accumulates one line at a time; a line it cannot read is counted, never thrown.
    private static final class Reader {
        private Optional<String> collector = Optional.empty();
        private final List<Pause> pauses = new ArrayList<>();
        private int concurrentLines;
        private int unrecognizedLines;
        private double elapsedSeconds;

        void accept(String line) {
            GcLogLine.uptime(line).ifPresent(uptime -> elapsedSeconds = Math.max(elapsedSeconds, uptime));
            Optional<Pause> pause = GcLogLine.pause(line);
            if (pause.isPresent()) {
                pauses.add(pause.get());
            } else if (collector.isEmpty() && GcLogLine.collector(line).isPresent()) {
                collector = GcLogLine.collector(line);
            } else if (GcLogLine.isConcurrentPhase(line)) {
                concurrentLines++;
            } else {
                unrecognizedLines++;
            }
        }

        GcLogSummary summary() {
            return new GcLogSummary(collector, pauses, concurrentLines, unrecognizedLines, elapsedSeconds);
        }
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/ex1/GcLogSummary.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex1/GcLogSummary.java)</sub>

```java
package dev.interview.jvm.m09.ex1;

import java.util.Optional;

// Strategy: each rule looks at one pause and either reports it or not. Adding a rule is adding a constant.
public enum FindingRule {
    HUMONGOUS_ALLOCATION {
        @Override
        Optional<String> detail(Pause pause) {
            return Optional.of(pause.cause()).filter("G1 Humongous Allocation"::equals);
        }
    },
    EVACUATION_FAILURE {
        @Override
        Optional<String> detail(Pause pause) {
            return pause.evacuationFailure();
        }
    },
    FULL_COLLECTION {
        @Override
        Optional<String> detail(Pause pause) {
            return Optional.of(pause.cause()).filter(cause -> pause.kind() == PauseKind.FULL);
        }
    };

    abstract Optional<String> detail(Pause pause);

    Optional<Finding> check(Pause pause) {
        return detail(pause).map(detail -> new Finding(this, pause.gcId(), detail));
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/ex1/FindingRule.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex1/FindingRule.java)</sub>

A `Finding` is a record of the rule, the GC id and the detail ([Finding.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex1/Finding.java)). `GcLogLine` is package-private: the public surface is `GcLogSummary`, `Pause`, `PauseKind`, `Finding` and `FindingRule`, so the patterns can change without breaking a caller.

Why every pause and not only young pauses for the allocation rate: in [Q09.15](#q09-15)'s log, `GC(8) Pause Remark 91M->67M` sits between two young pauses and frees 24 MB. Between `GC(10)` (after: 91 MB) and `GC(11)` (before: 91 MB), a young-only calculation sees no allocation at all, while the application allocated 24 MB after Remark (67 → 91 MB). The fixture of criterion (3) is built so that the two methods give different answers.

**How each criterion is met** [Lab: GcLogSummaryTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/ex1/GcLogSummaryTest.java) [Lab: GcLogSummaryRealLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/ex1/GcLogSummaryRealLogTest.java). The fixture lines are copied from lab runs on JDK 25.0.5.1 (2026-12-08 and 2026-12-10); the real-log tests run M09 §5's `CacheChurnWorkload` and `HumongousProbe` in child JVMs and assert invariants of any run, never a pause count or a duration (STYLE-GUIDE §7.5).
- (1) `Ex09.1 · (1) the collector and every G1 pause kind, with id, cause, heap sizes and duration`: a ten-line excerpt of a 40 MB `CacheChurnWorkload` run gives the collector `G1`, the kinds Concurrent Start, Normal, Remark, Normal, Cleanup, Prepare Mixed, Mixed in log order, the first pause as `Pause[gcId=7, kind=YOUNG_CONCURRENT_START, cause=G1 Evacuation Pause, evacuationFailure=Optional.empty, uptimeSeconds=0.159, beforeMb=107, afterMb=79, capacityMb=128, millis=2.258]`, two concurrent lines and no unrecognized line. `Ex09.1 · (1) Remark has no cause, a System.gc() cause keeps its parentheses, Full is read`: `Pause Remark` gives an empty cause, `Pause Full (System.gc())` the cause `System.gc()`, and a line with the `time` decorator in front still yields uptime 0.063. `Ex09.1 · (1) lines it cannot read are counted, never fatal`: seven lines (an empty line, the program's own output, a `gc,start` line, a `gc,task` line that starts with "Using 3 workers", a line cut off mid-size, a Serial-style `Pause Young (Allocation Failure)` and a pause line without uptime) give no pause, no collector and an unrecognized count of 7, with no exception.
- (2) `Ex09.1 · (2) count, total, maximum and nearest-rank p99 of the pause durations`: 100 pauses of 1 to 100 ms in shuffled order give a count of 100, a total of 5,050 ms, a maximum of 100 ms and a p99 of 99 ms (rank ⌈99⌉ = 99); for ten pauses, rank ⌈9.9⌉ = 10, so the p99 is the maximum; an empty log gives 0.
- (3) `Ex09.1 · (3) allocation rate between consecutive pauses and the share of time spent paused`: four 10 ms pauses with running gaps of 0.5, 0.25 and 0.25 s and growth of 50, 25 and 25 MB give 100 MB/s; the third pause is a Remark that frees 7 MB. A final `gc,heap,exit` line at 4.000 s makes the elapsed time 4 s, so 40 ms of pauses is an overhead of 0.01.
- (4) `Ex09.1 · (4) on a real G1 log it reads every pause line, and no pause ends with more heap than it began`: in three repetitions, a 40 MB `CacheChurnWorkload` with `-XX:+UseG1GC -Xms128m -Xmx128m -Xlog:gc` gives `Using G1`, as many pauses as lines matching `Pause .* \d+M->\d+M\(\d+M\) \d+\.\d+ms$`, at least one, each with after ≤ before, exactly one unrecognized line (the workload's own `entries=40000`), a positive allocation rate and an overhead between 0 and 1.
- (5) `Ex09.1 · (5) humongous-caused pauses, evacuation failures and full collections are findings`: [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)'s five lab lines give, in order, humongous findings for GC(0) and GC(2), an evacuation failure `Allocation` for GC(2) and a full collection `G1 Compaction Pause` for GC(3), while the healthy cycle of criterion (1) gives none. `Ex09.1 · (5) an evacuation failure keeps the reason G1 printed, pinned regions included`: a line with `(Evacuation Failure: Allocation / Pinned)`, the combined form the source prints, keeps `G1 Evacuation Pause` as the cause and `Allocation / Pinned` as the finding's detail. `Ex09.1 · (5) a real evacuation failure and the full GC after it are findings, in that order`: an 80 MB `CacheChurnWorkload` in 128 MB, which [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)'s `G1CycleTest` already shows ending in evacuation failure, gives an `Allocation` failure whose GC id is lower than that of the `G1 Compaction Pause` full collection. `Ex09.1 · (5) a real humongous allocation that starts a pause is a finding`: `HumongousProbe` allocating 600 KB arrays with 1 MB regions in a 64 MB heap gives at least one humongous finding.

All twelve tests passed in each of three runs in this task.

**Alternative approach:** read the same data inside the process instead of from text. A `NotificationListener` on each `GarbageCollectorMXBean` receives a `GarbageCollectionNotificationInfo` per collection, with the collector's name, the action, the cause and a `GcInfo` that holds the duration and the memory usage before and after, per pool [Doc: GarbageCollectionNotificationInfo, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.management/com/sun/management/GarbageCollectionNotificationInfo.html) [Doc: GcInfo, JDK 25](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.management/com/sun/management/GcInfo.html). Or record with JDK Flight Recorder and read `jdk.GarbageCollection` events, whose fields are the GC id, the collector's name, the cause, `sumOfPauses` and `longestPause` [Src: JDK 25, JFR metadata.xml](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/jfr/metadata/metadata.xml). **Trade-offs:** the log parser works on any log, after the fact, from any JVM, including one that crashed, and needs no code in the service; its price is that it depends on text HotSpot may reword (the evacuation-failure wording changed twice between Java 17 and 25, see the first follow-up) and that it sees whole megabytes. The MXBean listener and JFR give typed values in bytes and nanoseconds and survive rewording, but only for a process you can change or record. In practice: logs for incident review and load-test gates, MXBeans for the live metrics a dashboard shows ([10 § 5](10-jvm-performance-and-troubleshooting.md#5-the-diagnostic-command-line-tools-jcmd-jstack-jmap-jstat-and-jinfo) teaches JFR and the tools).

**Interviewer follow-ups.**
- *The logs come from Java 17 and Java 21 services. What breaks?* The evacuation-failure rule. Java 17 printed a separate line, `GC(n) To-space exhausted`, inside the pause and so before the pause line itself [Src: HotSpot jdk-17-ga, g1CollectedHeap.cpp](https://github.com/openjdk/jdk/blob/jdk-17-ga/src/hotspot/share/gc/g1/g1CollectedHeap.cpp); this parser counts it as unrecognized. Java 21 appends ` (Evacuation Failure)` to the pause title with no reason [Src: HotSpot jdk-21-ga, g1YoungCollector.cpp](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/hotspot/share/gc/g1/g1YoungCollector.cpp); the cause pattern here requires `Evacuation Failure: <reason>`, so such a line would be read with the failure folded into its cause and no finding. Make the reason optional in the cause pattern, add a line matcher that remembers the GC ids of `To-space exhausted` lines and attaches them to the pause with the same id when it arrives, and add fixtures of real Java 17 and 21 lines to the tests, because guessing a log format is how parsers go wrong.
- *How would you make it work for Serial and Parallel?* Their young pauses are titled `Pause Young` followed directly by the cause, for example `Pause Young (Allocation Failure) 18M->1M(61M) 0.927ms` (observed 2026-12-10, JDK 25.0.5.1), so "Young (Allocation Failure)" is not a kind. Read the `Using …` line first and pick a per-collector title table (one more Strategy), instead of growing one regular expression for every collector; ZGC and Shenandoah need their own model anyway, because most of their work is concurrent and their pauses are not the interesting numbers ([§6](#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)).
- *The p99 says 3 ms, but users saw a 400 ms stop.* A pause line measures the pause, from the moment all threads are stopped; the time threads needed to reach the safepoint is not in it ([§9](#9-safepoints-and-time-to-safepoint)), and non-GC safepoint operations do not appear in `-Xlog:gc` at all. Add `-Xlog:safepoint` and summarize the "Reaching safepoint" and "At safepoint" times the same way; [Q09.25](#q09-25) walks through proving or ruling out GC as the cause of a spike.
- *Can this run as a gate in CI?* Yes, and that is the point of the findings: run the load test with `-Xlog:gc:file=gc.log` (no rotation, [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs)), parse it, and fail the build on any full collection or evacuation failure and on a p99 above the service's pause budget. Compare the allocation rate with the previous build's: a jump with the same traffic is a code change that allocates more, found before production.

**Tests:** [GcLogSummaryTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/ex1/GcLogSummaryTest.java), [GcLogSummaryRealLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/ex1/GcLogSummaryRealLogTest.java).

</details>

<a id="ex09-2"></a>
### Exercise 09.2 · Retire a finalizer: `AutoCloseable` plus a `Cleaner` safety net

**Problem.** A library you maintain wraps off-heap memory in `NativeBuffer`. It frees its block in `finalize`, "in case the caller forgets". [§7](#7-reference-types-cleaner-and-the-end-of-finalization) explains why that has to go: `Object.finalize` is deprecated for removal, the free waits for a collection, every finalizer shares one thread, and nobody learns that a caller forgot. Replace it with `SafeNativeBuffer`, which a caller closes with try-with-resources. A `Cleaner` still frees the block if the caller forgets, and when it does, it logs the leak so the forgotten `close()` gets fixed. [Q09.21](#q09-21) is the interview version of this design; here you build it and prove each property with a test. This is the class you are given:

```java
package dev.interview.jvm.m09.ex2;

// The legacy class the exercise retires. It frees its block in finalize "in case the caller forgets": the free
// waits for a collection, runs on the single Finalizer thread, and never tells anyone that a caller forgot.
public class NativeBuffer {

    private final ResourceRegistry registry;
    private final long id;

    public NativeBuffer(ResourceRegistry registry, int capacity) {
        this.registry = registry;
        this.id = registry.allocate(capacity);
    }

    public long id() {
        return id;
    }

    public void put(int index, byte value) {
        registry.put(id, index, value);
    }

    public byte get(int index) {
        return registry.get(id, index);
    }

    @Override
    @SuppressWarnings("removal")
    protected void finalize() {
        registry.free(id);
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/ex2/NativeBuffer.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex2/NativeBuffer.java)</sub>

`ResourceRegistry` (given) stands in for the native allocator, the way `HandleTable` does in [§7](#7-reference-types-cleaner-and-the-end-of-finalization). `allocate(capacity)` returns a block id, `put` and `get` read and write the block, and `free(id)` counts the frees, so a test can see a leak (0 frees) or a double free (2). `awaitFree(id, limit)` waits for the first free, and `put` or `get` on a freed block throws, the way native memory would crash or, worse, not crash [Lab: ResourceRegistry](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex2/ResourceRegistry.java).

**Constraints.** JDK only: `java.lang.ref.Cleaner`, `Reference.reachabilityFence` and `System.Logger`, no logging library and no `finalize`. One `Cleaner` for the whole class, because each cleaner owns a thread [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html). The public API stays `id()`, `put(index, value)` and `get(index)`, plus `close()`. Tests never sleep: a test that needs the collector requests a collection at most 20 times and waits on `awaitFree` after each request, the bounded polling of [§7](#7-reference-types-cleaner-and-the-end-of-finalization).

**Acceptance criteria.**
- [ ] (1) `SafeNativeBuffer` implements `AutoCloseable`, and `close()` frees the block exactly once, even when it is called twice or from two threads at the same moment (both calls return, one free).
- [ ] (2) It registers a `Cleaner` action whose state is a static nested class holding only what the free needs: a test inspects the action class by reflection and finds it static, with no field of type `SafeNativeBuffer` (or of a type that could hold one).
- [ ] (3) A buffer that is never closed is freed by the `Cleaner`, exactly once, after it becomes unreachable (bounded `System.gc()` requests, the registry's free count).
- [ ] (4) The safety net logs a warning, `buffer <id> leaked, released by Cleaner`, that names the buffer id, and the `close()` paths (once, twice, try-with-resources, two threads) never log it.
- [ ] (5) Using a closed buffer throws `IllegalStateException`; the solution explains why `Reference.reachabilityFence(this)` is needed in the methods that use the block, in the shape of the `Reference` Javadoc's example.

<details><summary>Hint 1</summary>

`Cleanable.clean()` already gives you "exactly once": the action "is invoked at most once regardless of the number of calls to `clean`" [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html). So `close()` does not free anything itself; it calls `clean()`. Then the only question for criterion (4) is how the action knows who called it. Give the action object a flag that `close()` sets before calling `clean()`.

</details>

<details><summary>Hint 2</summary>

Read the field types of the action class, not its source. An inner class gets a hidden field for its enclosing buffer, and so does a lambda that reads a buffer field: on JDK 25.0.5.1 they showed up as `final Probe Probe$Inner.this$0` and `private final Probe Probe$$Lambda/0x….arg$1` in a throwaway probe (observed 2026-12-10). That field is exactly the reference that keeps the buffer reachable. For criterion (3), allocate the buffer in a separate helper method that returns only the id, so no local of the test method holds the buffer. For criterion (4), `System.getLogger` is backed by `java.util.logging` when no other `LoggerFinder` is installed [Doc: Java 25 API, System.LoggerFinder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/System.LoggerFinder.html), so a test can add a `Handler` to the `java.util.logging.Logger` of the same name.

</details>

<details><summary>Worked solution</summary>

**Approach.** Make release an explicit operation with a single implementation, the `Release` action, and give it two callers: `close()` on the normal path and the `Cleaner` on the forgotten one. `Cleanable.clean()` decides which caller runs it, so the exactly-once logic is the JDK's and not yours. The action carries two flags, one saying the owner closed the buffer, the other saying the block is gone, and it reads nothing from the buffer itself.

1. **The action is a static nested class.** `Release` holds the registry, the block id and two `volatile` flags. Being static, it has no hidden reference to the enclosing instance, so the buffer can become phantom reachable. It cannot be a record here, because its flags change after construction. The rule it obeys is the Javadoc's: "the cleaning action must not refer to the object being registered. If so, the object will not become phantom reachable and the cleaning action will not be invoked automatically" [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html).
2. **Register in the constructor.** The constructor allocates the block, builds the `Release`, keeps a reference to it (the buffer may reference its action; only the reverse is forbidden), and registers `this` with the shared `CLEANER`.
3. **`close()` marks, then cleans.** It sets `closedByOwner`, then calls `cleanable.clean()`. In the JDK, `clean()` runs the action only if it is the call that removes the registration from the cleaner's list (`if (list.remove(this)) { … performCleanup(); }`) [Src: JDK 25, jdk.internal.ref.PhantomCleanable](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/ref/PhantomCleanable.java). So a second `close()`, a concurrent `close()` and a late `Cleaner` all find nothing to do.
4. **The action logs only for the forgotten path.** `run()` sets `released`, logs a warning when `closedByOwner` is false, then frees the block. Logging before the free means that a test waiting for the free also sees the log record.
5. **Use checks the flag and fences `this`.** `put` and `get` throw `IllegalStateException` when `released` is set, and end with `Reference.reachabilityFence(this)` in a `finally` block. `close()` also ends with a fence, for the reason after the code.

```java
package dev.interview.jvm.m09.ex2;

import java.lang.ref.Cleaner;
import java.lang.ref.Reference;

// The replacement for NativeBuffer. close() frees the block deterministically, exactly once; the Cleaner is only a
// safety net for a caller who forgets close(), and when it fires it logs the leak.
public final class SafeNativeBuffer implements AutoCloseable {

    // One Cleaner, so one thread, for every buffer of the library.
    private static final Cleaner CLEANER = Cleaner.create();
    private static final System.Logger LOG = System.getLogger(SafeNativeBuffer.class.getName());

    private final ResourceRegistry registry;
    private final long id;
    private final Release release;
    private final Cleaner.Cleanable cleanable;

    public SafeNativeBuffer(ResourceRegistry registry, int capacity) {
        this.registry = registry;
        this.id = registry.allocate(capacity);
        this.release = new Release(registry, id);
        this.cleanable = CLEANER.register(this, release);
    }

    public long id() {
        return id;
    }

    public void put(int index, byte value) {
        try {
            release.checkOpen();
            registry.put(id, index, value);
        } finally {
            // The fields are read before the call; without the fence this object could become unreachable there,
            // and the Cleaner could free the block while put() is still writing to it.
            Reference.reachabilityFence(this);
        }
    }

    public byte get(int index) {
        try {
            release.checkOpen();
            return registry.get(id, index);
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    @Override
    public void close() {
        try {
            release.closedByOwner();
            cleanable.clean(); // runs Release at most once, whoever gets there first and however many times
        } finally {
            // Keeps this reachable until clean() has unregistered the action, so the Cleaner can never run it in
            // the middle of close() and log a leak that is not one.
            Reference.reachabilityFence(this);
        }
    }

    // Static nested: it has no hidden reference to the SafeNativeBuffer, which therefore can become phantom
    // reachable. It holds only what the free needs, the registry and the block id.
    static final class Release implements Runnable {

        private final ResourceRegistry registry;
        private final long id;
        private volatile boolean closedByOwner;
        private volatile boolean released;

        Release(ResourceRegistry registry, long id) {
            this.registry = registry;
            this.id = id;
        }

        void closedByOwner() {
            closedByOwner = true;
        }

        void checkOpen() {
            if (released) {
                throw new IllegalStateException("buffer " + id + " is closed");
            }
        }

        @Override
        public void run() {
            released = true;
            if (!closedByOwner) {
                LOG.log(
                        System.Logger.Level.WARNING,
                        "buffer {0} leaked, released by Cleaner: close() was never called",
                        Long.toString(id));
            }
            registry.free(id);
        }
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/ex2/SafeNativeBuffer.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex2/SafeNativeBuffer.java)</sub>

**Why the fences.** The `Reference` Javadoc shows the race with a class `Resource` whose bookkeeping lives in a static `externalResourceArray`, indexed by an `int myIndex` field. Its `action()` reads `int i = this.myIndex;`, commented as the "last use of 'this' Resource in action()", then calls `Resource.update(externalResourceArray[i])`, and calls `Reference.reachabilityFence(this)` in a `finally` block. The Javadoc explains that the VM "can move the loading of values from the object's fields to occur earlier", after which the object "becomes unreachable, and the method can continue running using the obtained values". A caller such as `new Resource().action()` holds no other reference, so a cleanup thread could free the external resource while `update` is still using it [Doc: Java 25 API, Reference.reachabilityFence](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Reference.html#reachabilityFence(java.lang.Object)). `put` has the same shape: it reads `this.registry` and `this.id`, and the rest of the work uses only those values. Without the fence, `new SafeNativeBuffer(registry, 16).put(0, x)` could end the buffer's reachability inside `registry.put`, and the `Cleaner` thread could free the block the write is using. The fence in `close()` covers a quieter race. `close()` reads `this.release` and `this.cleanable`, and nothing after that needs `this`. Without the fence the `Cleaner` could find the buffer phantom reachable during `close()` and run the action on its own thread. The free would still happen once, but the action might not see `closedByOwner` and could log a leak that is not one. The fence keeps the buffer reachable until `clean()` has removed the registration. The `Reference` Javadoc also gives it a memory guarantee: "Actions in a thread prior to calling `reachabilityFence(x)` *happen-before* the garbage collector clears any reference to `x`" [Doc: Java 25 API, Reference.reachabilityFence](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Reference.html#reachabilityFence(java.lang.Object)). No test asserts either race, because whether the JIT ends reachability early depends on compilation ([§7](#7-reference-types-cleaner-and-the-end-of-finalization)); the fences rest on the specification. The Javadoc's alternative, `synchronized (this)` around every access, also works [Doc: Java 25 API, Reference.reachabilityFence](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Reference.html#reachabilityFence(java.lang.Object)), but it would make every `put` take a lock.

**How each criterion is met** [Lab: SafeNativeBufferTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/ex2/SafeNativeBufferTest.java). Each test uses its own `ResourceRegistry`, and the logging tests listen on the `java.util.logging` logger named after `SafeNativeBuffer` through a recording `Handler`. They filter records by buffer id, because a buffer leaked by another test can be logged at any later time.
- (1) `Ex09.2 · (1) close() frees the block exactly once, however many times it is called`: a buffer used inside try-with-resources and closed once more inside the block is freed once. `Ex09.2 · (1) two threads closing at once both return, and the block is freed once`: two platform threads wait on one latch and then both call `close()`. Both joins finish within 5 seconds and the free count is 1, in each of 20 repetitions (`@RepeatedTest(20)`).
- (2) `Ex09.2 · (2) the cleaning action is a static nested class with no field that can reach the buffer`: exactly one nested class of `SafeNativeBuffer` implements `Runnable`. It is static, and its declared field types are only `ResourceRegistry`, `long` and `boolean`: no `SafeNativeBuffer`, no `Object`, no `Runnable`.
- (3) `Ex09.2 · (3) a buffer nobody closes is freed once by the Cleaner after it becomes unreachable`: a helper allocates a buffer, writes to it and returns only its id. Within at most 20 collection requests the registry reports the free, and the count is 1.
- (4) `Ex09.2 · (4) the safety net logs a leak warning that names the buffer id`: after the `Cleaner` frees a forgotten buffer, exactly one record mentions that buffer. Its level is `WARNING` and its message is `buffer <id> leaked, released by Cleaner: close() was never called`. `Ex09.2 · (4) close() never logs the warning: single, repeated, try-with-resources or concurrent`: four buffers closed in those four ways, followed by a collection request, leave no leak record.
- (5) `Ex09.2 · (5) a closed buffer refuses put and get with IllegalStateException`: after `close()`, both `put` and `get` throw `IllegalStateException` with the message `buffer <id> is closed`, and the block was freed once. The fence half of the criterion is the explanation above.

All six test methods (26 runs with the repetitions) passed in each of three runs in this task (2026-12-10, JDK 25.0.5.1).

**Alternative approach:** if the resource is off-heap memory, let the FFM API own it ([08 §8](08-jvm-memory-and-class-loading.md#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)). Back each buffer with a `MemorySegment` from its own `Arena.ofShared()`, and make `close()` close the arena. After a successful close, "all the memory segments associated with it can no longer be accessed", and the backing memory is released; an access to a segment of a closed arena throws `IllegalStateException` [Doc: Java 25 API, Arena](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html) [Doc: Java 25 API, Arena.close](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html#close()). `Arena.ofAuto()` instead frees the memory when the garbage collector finds its segments unreachable, a built-in `Cleaner`-style release with no `close()` [Doc: Java 25 API, Arena](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html). **Trade-offs:** the arena gives you the liveness checks and the release for free, and it also refuses to close while a segment "is being accessed concurrently, e.g. by a downcall method handle", which this exercise's buffer does not handle (see the second follow-up). But `Arena.close()` is deliberately "not idempotent": a second close always throws `IllegalStateException` [Doc: Java 25 API, Arena.close](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html#close()). A wrapper whose callers may close twice still needs its own once-only guard, and no arena kind reports a forgotten close. The `Cleaner` design fits any resource (file descriptors, sockets, native handles from JNI) and adds the leak report. For plain off-heap memory, wrap a shared arena in a class like this one: `close()` calls `clean()`, and the action closes the arena.

**Interviewer follow-ups.**
- *The leak log says which buffer leaked, but not who forgot to close it.* Record the allocation site. Create a `Throwable` in the constructor, store it in `Release` (never in the buffer's other state), and pass it as the log record's throwable, so the warning prints the stack of the code that allocated the buffer. Filling in a stack trace on every allocation costs time and memory, so enable it with a system property in tests and staging, or sample one allocation in N in production. Store it in `Release`, not in a field of the buffer, because only the action is still alive when the leak is reported.
- *One thread calls `close()` while another is inside `put()`.* The `released` check and the write are two steps, so the write can pass the check and then hit a freed block. In this lab that is the registry's "use after free" `IllegalStateException`; in native code it is a crash or silent corruption. Either make use and close mutually exclusive (a read-write lock: `put` and `get` take the read lock, `close()` the write lock), or count users and let `close()` fail while the count is non-zero, which is what a shared arena does when a segment is being accessed concurrently [Doc: Java 25 API, Arena.close](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html#close()). Which one fits depends on whether `close()` may wait for users or must fail fast.
- *How do you make sure nothing in the codebase still leaks?* Turn the warning into a test failure. Install the same kind of recording handler from a JUnit extension, request a collection at the end of each test class, wait for the `Cleaner` with a bounded poll, and fail the class if any leak record appeared. Run the load tests with `--finalization=disabled` while the legacy `NativeBuffer` still exists ([§7](#7-reference-types-cleaner-and-the-end-of-finalization)), so that any caller still relying on its finalizer shows up as a growing block count.
- *Why not free in `close()` directly and keep the `Cleaner` only for leaks?* Then two code paths free the same block, and you have to coordinate them yourself: an `AtomicBoolean` to stop a double free, and a way to unregister the action after a normal close so that it does not fire later. `clean()` already does both: it removes the registration and runs the action once, on the calling thread [Src: JDK 25, jdk.internal.ref.PhantomCleanable](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/ref/PhantomCleanable.java). "The most efficient use is to explicitly invoke the `clean` method when the object is closed or no longer needed" [Doc: Java 25 API, Cleaner](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ref/Cleaner.html).

**Tests:** [SafeNativeBufferTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/ex2/SafeNativeBufferTest.java).

</details>

<a id="ex09-3"></a>
### Exercise 09.3 · Find and remove humongous allocations

**Problem.** A billing service runs G1 with a 128 MB heap, so its regions are 1 MB ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)). Its export endpoint returns a CSV report of about 600 KB, built by the class below on every request. [Q09.14](#q09-14) is what this pattern does to a large service under load. Here you reproduce it in a lab: prove from the GC log that the endpoint allocates humongous arrays, then redesign the builder so that it allocates none, and prove that from the same log. This is the class you are given:

```java
package dev.interview.jvm.m09.ex3;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

// The given code: the whole report in one byte[] per request. ByteArrayOutputStream at least doubles its buffer when
// it is full, and toByteArray() copies the content into one more array of the exact size.
public class ReportBuilder {

    public byte[] build(Report report) {
        var buffer = new ByteArrayOutputStream();
        try {
            CsvReportWriter.write(report, buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return buffer.toByteArray();
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/ex3/ReportBuilder.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex3/ReportBuilder.java)</sub>

The other given classes stay as they are. `Report` holds the rows, and `Report.sample(rows)` builds deterministic test data in which every line is 307 bytes, so 2,000 rows plus the header make 614,030 bytes. `CsvReportWriter.write(report, out)` renders a report into any `OutputStream` [Lab: Report](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex3/Report.java) [Lab: CsvReportWriter](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex3/CsvReportWriter.java).

**Constraints.** JDK only. `CsvReportWriter` does not change: the redesign changes how the bytes are stored, not what they are. The caller still gets the whole report in memory, with its size known before the first byte is sent, because the endpoint sets `Content-Length`. No array the redesign allocates may be humongous at the region size of the JVM it runs in, and that limit is read from the JVM, not hard-coded for one heap size. The tests read the logs of child JVMs started with `-XX:+UseG1GC -Xms128m -Xmx128m -XX:G1HeapRegionSize=1m -Xlog:gc,gc+heap=info,gc+humongous=debug`, written to a file. Each child serves the 2,000-row report 300 times and sends every result to a checksum instead of a socket [Lab: ReportWorkload](../labs/jvm/src/test/java/dev/interview/jvm/m09/ex3/ReportWorkload.java).

**Acceptance criteria.**
- [ ] (1) With `ReportBuilder`, the child JVM's log shows humongous allocations: pauses that start with humongous regions, and humongous objects the size of the report and of the stream's internal buffer.
- [ ] (2) `ChunkedReportBuilder` stores the same bytes in a list of chunks, each of which, with its array header, stays within half a region, and its output is byte-identical to `ReportBuilder`'s for the same report (in-process, for 0 to 10,000 rows).
- [ ] (3) The same child-JVM run with `ChunkedReportBuilder` logs no humongous allocation: every pause starts with 0 humongous regions, there is no humongous-object line, and no pause has the cause `G1 Humongous Allocation`.
- [ ] (4) The chunk limit is derived from the region size the running JVM reports (`HotSpotDiagnosticMXBean.getVMOption("G1HeapRegionSize")`), not hard-coded: tested at 1 MB and 4 MB regions, plus the case where G1 is not running.
- [ ] (5) The solution explains, with [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)'s rules, why a 600 KB array is humongous at 1 MB regions and not at 2 MB, and what else would have worked (a larger region size, pooling) and what each costs. A test shows 2 MB regions absorbing the 600 KB report but not one twice as large.

<details><summary>Hint 1</summary>

`toByteArray()` is not the only large array here. Open `ByteArrayOutputStream` in the JDK's `src.zip` and follow `ensureCapacity`: how long is the internal buffer once the 614,030 bytes are written? Then apply [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)'s rule to each array, header included. `-Xlog:gc+humongous=debug` prints every humongous region with the size of the object in it, so the log can confirm your arithmetic.

</details>

<details><summary>Hint 2</summary>

What makes an array humongous is its own size, not the total: 614,030 bytes in three arrays of 256 KB are three ordinary allocations. So write an `OutputStream` that never grows an array: when the current chunk is full, it starts a new one. Start small, so that a one-row report does not allocate a 256 KB chunk, and double up to a limit. For the limit, §5's `G1Regions.currentRegionSize()` reads the region size from the running JVM and returns 0 when G1 is not running; decide what 0 should mean.

</details>

<details><summary>Worked solution</summary>

**Approach.** Two facts decide the design. First, the humongous arrays are buffers, not data the service needs in one piece: whoever consumes the report reads it front to back. Second, G1's rule applies to each object, not to the total. So keep the content in memory but split its storage: an `OutputStream` that writes into a list of chunks, each well below half a region, and a builder that hands it to the unchanged `CsvReportWriter`.

1. **Find the humongous arrays first.** Run the given builder with the options of the constraints. Each `gc+humongous=debug` line names a humongous region and the size of the object that starts in it, computed as the object's size in words times the word size [Src: HotSpot jdk-25-ga, g1YoungCollector.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1YoungCollector.cpp). In the lab the humongous regions held objects of exactly two sizes (2026-12-10, JDK 25.0.5.1): 614,048 bytes and 690,192 bytes [Lab: HumongousReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/ex3/HumongousReportTest.java). The first is the `toByteArray()` copy: 614,030 bytes plus the 16-byte array header ([08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers)), rounded up to 8 bytes. The second is the stream's own buffer. It starts at 32 bytes and, when a write does not fit, grows to `oldLength + max(minGrowth, prefGrowth)` with the old length as the preferred growth [Src: JDK 25, java.io.ByteArrayOutputStream](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/io/ByteArrayOutputStream.java) [Src: JDK 25, jdk.internal.util.ArraysSupport](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/util/ArraysSupport.java). The header and the first row need 337 bytes, more than double 32, so the buffer becomes exactly 337 bytes, and doubling from there ends at 337 × 2¹¹ = 690,176 bytes. Both arrays are over half of a 1 MB region; the buffers before them in the chain (345,088 bytes and smaller) are ordinary allocations.
2. **Cap each chunk at a quarter of a region.** Why not half? The threshold is "strictly more than half a region" for the whole object [Src: HotSpot jdk-25-ga, g1CollectedHeap.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1CollectedHeap.hpp), so a `byte[]` whose *length* is half a region is humongous because of its header; in §5's lab the longest ordinary `byte[]` is 16 bytes shorter than half a region [Lab: HumongousAllocationTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/s05/HumongousAllocationTest.java). A quarter leaves room for any header, and since region sizes are powers of two ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)), so is the limit: 256 KB at 1 MB regions.
3. **Grow chunks without copying.** The first chunk is 8 KB and each next one doubles up to the limit, so a small report allocates little and a large one reaches the limit after six chunks (8 + 16 + … + 256 KB). Unlike `ByteArrayOutputStream`, a full chunk is never copied: the stream starts a new one.
4. **Read the limit from the JVM.** `ChunkSizing.fromRunningJvm()` passes `G1Regions.currentRegionSize()`, which reads `G1HeapRegionSize` from `HotSpotDiagnosticMXBean`, to `forRegion` ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)). Zero means G1 is not running and no region rule applies; the fallback is 256 KB, a quarter of G1's smallest region, so the same code stays safe if the service later moves to G1 with any region size.
5. **Hand the content out without joining it.** `ChunkedBytes` gives `size()` for the `Content-Length` header and `writeTo(OutputStream)` for the body, writing the chunks in order and only the filled part of the last one. It deliberately has no `toByteArray()`: that one method would bring the humongous array back.

```java
package dev.interview.jvm.m09.ex3;

import dev.interview.jvm.m09.s05.G1Regions;

// How large the chunks of a ChunkedOutputStream may grow. The first chunk is small, each next one doubles, and none
// exceeds maxChunkLength: a quarter of the G1 region, far below the half-region threshold even with the array header.
public record ChunkSizing(int firstChunkLength, int maxChunkLength) {

    static final int FIRST_CHUNK_LENGTH = 8 * 1024;
    // A quarter of G1's smallest region (1 MB): never humongous, whatever region size G1 would pick.
    static final int WITHOUT_G1 = 256 * 1024;

    public ChunkSizing {
        if (firstChunkLength <= 0 || maxChunkLength < firstChunkLength) {
            throw new IllegalArgumentException(
                    "need 0 < first <= max, got " + firstChunkLength + ", " + maxChunkLength);
        }
    }

    // The region size this JVM reports; 0 means G1 is not running, so no region size applies.
    public static ChunkSizing fromRunningJvm() {
        return forRegion(G1Regions.currentRegionSize());
    }

    public static ChunkSizing forRegion(long regionBytes) {
        if (regionBytes <= 0) {
            return new ChunkSizing(FIRST_CHUNK_LENGTH, WITHOUT_G1);
        }
        int quarter = Math.toIntExact(regionBytes / 4);
        return new ChunkSizing(Math.min(FIRST_CHUNK_LENGTH, quarter), quarter);
    }

    int nextLength(int previousLength) {
        return (int) Math.min(2L * previousLength, maxChunkLength);
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/ex3/ChunkSizing.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex3/ChunkSizing.java)</sub>

```java
package dev.interview.jvm.m09.ex3;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

// An in-memory OutputStream that never copies and never allocates an array longer than the sizing's maximum: when a
// chunk is full it starts a new one, twice as long as the last, up to the maximum.
public final class ChunkedOutputStream extends OutputStream {

    private final ChunkSizing sizing;
    private final List<byte[]> chunks = new ArrayList<>();
    private byte[] current;
    private int position;
    private long size;

    public ChunkedOutputStream(ChunkSizing sizing) {
        this.sizing = sizing;
        this.current = new byte[sizing.firstChunkLength()];
        chunks.add(current);
    }

    @Override
    public void write(int b) {
        ensureRoom();
        current[position++] = (byte) b;
        size++;
    }

    @Override
    public void write(byte[] bytes, int offset, int length) {
        Objects.checkFromIndexSize(offset, length, bytes.length);
        int copied = 0;
        while (copied < length) {
            ensureRoom();
            int step = Math.min(length - copied, current.length - position);
            System.arraycopy(bytes, offset + copied, current, position, step);
            position += step;
            copied += step;
        }
        size += length;
    }

    // A snapshot of what was written so far; write nothing more after taking it.
    public ChunkedBytes toChunkedBytes() {
        return new ChunkedBytes(chunks, size);
    }

    private void ensureRoom() {
        if (position == current.length) {
            current = new byte[sizing.nextLength(current.length)];
            chunks.add(current);
            position = 0;
        }
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/ex3/ChunkedOutputStream.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex3/ChunkedOutputStream.java)</sub>

```java
package dev.interview.jvm.m09.ex3;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

// The content of a ChunkedOutputStream: its chunks in order and the number of bytes written. Only the last chunk can
// be partly filled.
public final class ChunkedBytes {

    private final List<byte[]> chunks;
    private final long size;

    ChunkedBytes(List<byte[]> chunks, long size) {
        this.chunks = List.copyOf(chunks);
        this.size = size;
    }

    public long size() {
        return size;
    }

    // The length of every array allocated, which is what decides whether G1 sees a humongous object.
    public List<Integer> chunkCapacities() {
        return chunks.stream().map(chunk -> chunk.length).toList();
    }

    public void writeTo(OutputStream out) throws IOException {
        long remaining = size;
        for (byte[] chunk : chunks) {
            int length = (int) Math.min(chunk.length, remaining);
            out.write(chunk, 0, length);
            remaining -= length;
        }
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/ex3/ChunkedBytes.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex3/ChunkedBytes.java)</sub>

```java
package dev.interview.jvm.m09.ex3;

import java.io.IOException;
import java.io.UncheckedIOException;

// The redesign: the same CSV, kept in chunks that each stay below half a G1 region.
public final class ChunkedReportBuilder {

    private final ChunkSizing sizing;

    public ChunkedReportBuilder(ChunkSizing sizing) {
        this.sizing = sizing;
    }

    public ChunkedBytes build(Report report) {
        var out = new ChunkedOutputStream(sizing);
        try {
            CsvReportWriter.write(report, out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toChunkedBytes();
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m09/ex3/ChunkedReportBuilder.java](../labs/jvm/src/main/java/dev/interview/jvm/m09/ex3/ChunkedReportBuilder.java)</sub>

**Why 600 KB is humongous at 1 MB regions and not at 2 MB.** G1's threshold is half a region, compared with the object's whole size [Src: HotSpot jdk-25-ga, g1CollectedHeap.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/g1/g1CollectedHeap.hpp). With 1 MB regions the threshold is 524,288 bytes, and the report's array (614,048 bytes with its header) is over it. So it is allocated directly in an old region of its own, and the remaining 434,528 bytes of that region are unusable until it dies ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)). G1 also checks the marking threshold at every humongous allocation and "may force a Concurrent Start young collection immediately" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html). Because it is a primitive array, eager reclaim can free it at the next young pause ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)), which is why this lab's pauses end with 0 or 1 humongous regions. With 2 MB regions the threshold is 1,048,576 bytes. Both the 614,048-byte result and the 690,192-byte buffer are under it, so they are ordinary young allocations that die young like the rest of the request's garbage ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). In the lab, the same 300 requests at 2 MB regions logged no humongous region at all [Lab: HumongousReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/ex3/HumongousReportTest.java).

**What else would have worked, and what it costs.**
- *A larger region size* (`-XX:G1HeapRegionSize=2m`) fixes this report without a code change, as the test shows. But it moves the threshold rather than removing it: in the lab a 4,000-row report (1,228,030 bytes, with a 1,380,352-byte internal buffer) is humongous again at 2 MB regions [Lab: HumongousReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/ex3/HumongousReportTest.java). The flag also changes every region in the heap: the 128 MB heap has 64 regions instead of 128, and the tuning guide warns that "larger regions may mean more live objects to evacuate per region" [Doc: GC Tuning Guide 25, Garbage-First Garbage Collector Tuning](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-garbage-collector-tuning.html). A JVM-wide setting is a heavy tool for one endpoint's allocation pattern.
- *Pooling*: keep a few large buffers and reuse them across requests. The humongous allocations then happen once, when the pool fills, and the buffers stay in old regions for the life of the JVM: no churn and no marking-threshold checks per request. The costs are design costs. The memory is held even when no export runs, including each buffer's unusable region tail. A bounded pool makes a request wait, or allocate anyway, when every buffer is in use. A report larger than the buffer needs a fallback. And a buffer returned twice, or used after it was returned, can send one customer's data in another customer's response: the use-after-free bug that a garbage collector exists to prevent. A pool fits when buffer sizes have a fixed maximum and concurrency is bounded; this report grows with the data.
- *Pre-sizing the `ByteArrayOutputStream`* removes the growth chain but not the problem: the buffer and its `toByteArray()` copy are each still as large as the report ([Q09.14](#q09-14)).

**How each criterion is met** [Lab: HumongousReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/ex3/HumongousReportTest.java). The child-JVM tests write the log to a file in a `@TempDir` and parse two kinds of line: `Humongous regions: X->Y` (X is the count when the pause starts) and the `gc+humongous` debug line with the object size.
- (1) `Ex09.3 · (1) the given ReportBuilder allocates humongous arrays under G1 with 1 MB regions`: at least one pause starts with humongous regions, and the debug lines include an object of 614,030 bytes plus header (the result) and one of 690,176 bytes plus header (the buffer). In the lab run that this account was written from, every pause started with between 8 and 27 humongous regions.
- (2) `Ex09.3 · (2) ChunkedReportBuilder writes exactly the bytes ReportBuilder returns`: for 0, 1, 2,000, 4,000 and 10,000 rows, `size()` equals the length of `ReportBuilder`'s array and `writeTo` produces the same bytes. `Ex09.3 · (2) every chunk, with its array header, stays below half a region`: for a 10,000-row report (about 3 MB) at 1, 2, 4 and 32 MB regions, the builder allocates more than one chunk, and §5's `G1Regions.isHumongous(capacity + 16, region)` is false for every chunk.
- (3) `Ex09.3 · (3) the same run with ChunkedReportBuilder logs no humongous allocation`: every `Humongous regions` line starts at 0, there is no humongous-object line, and no line contains `G1 Humongous Allocation`.
- (4) `Ex09.3 · (4) the chunk limit follows the region size the JVM reports: 1 MB and 4 MB regions`: a child JVM (`ChunkSizeProbe`, 10,000 rows) prints `region=1048576`, `maxChunk=262144`, `largestChunk=262144` with 1 MB regions, and `region=4194304`, `maxChunk=1048576`, `largestChunk=1048576` with 4 MB regions. `Ex09.3 · (4) without G1 the limit falls back to a quarter of G1's smallest region`: under `-XX:+UseSerialGC` it prints `region=0` and a limit of 262144.
- (5) `Ex09.3 · (5) 2 MB regions absorb the 600 KB report, but not a report twice as large`: §5's model says 614,046 bytes is humongous at 1 MB and not at 2 MB, and the child JVM with 2 MB regions logs no humongous allocation for 2,000 rows and logs them for 4,000. The explanation is the paragraph above.

All seven test methods (14 runs with the parameters) passed in each of three runs in this task (2026-12-10, JDK 25.0.5.1).

**Alternative approach:** stream the report. Pass the response's `OutputStream` straight to `CsvReportWriter`, and nothing is buffered at all: the memory a request uses no longer depends on the report's size. With the JDK's `HttpServer`, a response length of 0 in `sendResponseHeaders` means "chunked transfer encoding is used and an arbitrary amount of data may be sent" [Doc: Java 25 API, HttpExchange.sendResponseHeaders](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.httpserver/com/sun/net/httpserver/HttpExchange.html#sendResponseHeaders(int,long)). **Trade-offs:** the size is not known before the body starts, so there is no `Content-Length`, which this exercise's constraints require. A failure halfway through can no longer change the status code that was already sent, so the client receives a truncated body and must detect it. And the request holds its connection and thread while rows are rendered at the speed the client reads. Streaming is the better default for exports whose size grows with the business ([Q09.14](#q09-14)); the chunked buffer fits when the size must be known first or the response must be retryable as a whole.

**Interviewer follow-ups.**
- *Why not a constant 256 KB chunk?* It would pass every criterion except (4): G1's smallest region is 1 MB ([§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)), so 256 KB is never humongous. Deriving the limit buys fewer, larger chunks on large heaps (8 MB chunks at 32 MB regions) and keeps the rule visible in the code. If a reviewer prefers the constant, it is a defensible choice; what matters is that the reason is written next to it.
- *The downstream API only accepts a `byte[]`.* Then the humongous array comes back at that boundary, so move the boundary instead. Many APIs also accept an `InputStream`, and a `SequenceInputStream` over one `ByteArrayInputStream` per chunk "represents the logical concatenation" of them without copying [Doc: Java 25 API, SequenceInputStream](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/io/SequenceInputStream.html). If the API truly needs one array, size the regions for it and accept the cost described above.
- *How do you keep it from coming back?* Make criterion (3) a regression test for the endpoint: run its load test with `-Xlog:gc+heap` and fail the build if any pause starts with humongous regions. In production, alert on the same line ([Q09.14](#q09-14)).
- *What does chunking cost?* A 16-byte header per chunk, and the unused tail of the last chunk: at most 256 KB with 1 MB regions, garbage in the young generation that the next young pause discards with the rest of the request ([§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). A write that crosses a chunk boundary becomes two copies. `ByteArrayOutputStream` copies more: every growth copies the whole buffer, and `toByteArray()` copies everything once more [Src: JDK 25, java.io.ByteArrayOutputStream](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/io/ByteArrayOutputStream.java).

**Tests:** [HumongousReportTest](../labs/jvm/src/test/java/dev/interview/jvm/m09/ex3/HumongousReportTest.java).

</details>

## Check your understanding
**Explain it back.**
1. To a teammate whose code-review checklist says "set references to `null` to help the GC" and who believes Java cannot leak memory: what a GC root is, why the collector traces instead of counting references, why a cycle is collected while a closed session in a static map is not, and what `System.gc()` actually promises.
2. To a developer who sees `Pause Young (Normal) … 15ms` in the log and asks why a "minor" collection stops the application: eden, survivor spaces and promotion, why a young collection costs what survives rather than what was allocated, how the tenuring threshold in force differs from `MaxTenuringThreshold`, and why "major GC" needs translating into the collector's own log line.
3. To an architect choosing between G1 and ZGC for a service with a 2-second p99: which collector the JVM picks without a flag and why, how G1's regions, collection sets, mixed collections and pause goal work, what ZGC's colored pointers and load barriers buy and what they cost, and what to measure before switching.
4. To a library author who still overrides `finalize` to release native handles and keeps decoded images in a `SoftReference` map: when a finalizer runs, why only once, what resurrection does, why finalization is deprecated for removal, how `AutoCloseable` plus a `Cleaner` replaces it, why the cleaning action must not capture the object, and why soft references are not a cache policy.
5. To an SRE whose pod is OOM-killed with exit code 137 while the heap graph looks healthy: how the JVM sizes the heap from the container limit, what else lives in the process outside the heap, how to choose `MaxRAMPercentage`, and which GC log numbers (allocation rate, heap after young pauses, GC overhead, pause percentiles) show whether the heap is right.
6. To an on-call engineer whose request traces show a 600 ms stop while the GC log reports a 3 ms pause: what a safepoint is, which operations besides GC need one, how threads reach it, why a counted loop can hold everyone up and why the collector in use matters, and what `-Xlog:safepoint` adds to the GC log.

**Flashcards.**

<details><summary>Two objects refer only to each other, and nothing else refers to either. Can they be collected?</summary>

Yes: HotSpot traces from GC roots instead of counting references, and a cycle that no root reaches is garbage ([Q09.01](#q09-01)).

</details>

<details><summary>Does a larger eden make each young collection take longer?</summary>

Not by itself: a young collection costs in proportion to what survives, and a larger eden often lowers survival because objects get more time to die ([Q09.04](#q09-04)).

</details>

<details><summary>With <code>-XX:MaxTenuringThreshold=15</code>, is an object promoted after exactly 15 young collections?</summary>

No: 15 is the cap. The threshold in force drops when survivors fill more than half a survivor space, and objects that do not fit in the survivor space are promoted at any age ([Q09.05](#q09-05)).

</details>

<details><summary>Java 25, no collector flag, a container that sees one CPU. Which collector runs?</summary>

Serial: the JVM picks G1 only on a server-class machine, at least two processors and 1792 MB of physical memory ([Q09.10](#q09-10)).

</details>

<details><summary>G1 with 2 MB regions allocates a 1.5 MB <code>byte[]</code>. Does it go to eden?</summary>

No: anything larger than half a region is humongous, allocated directly in contiguous old regions and never copied ([Q09.14](#q09-14)).

</details>

<details><summary>Does ZGC ever stop the world?</summary>

Yes: three short pauses per collection (Mark Start, Mark End, Relocate Start), each preceded by the time to reach the safepoint, and allocating threads stall when the collector falls behind ([Q09.17](#q09-17)).

</details>

<details><summary>What does <code>PhantomReference.get()</code> return?</summary>

Always `null`, so that a reclaimable object stays reclaimable; cleanup state is kept beside the reference, as `Cleaner` does ([Q09.19](#q09-19)).

</details>

<details><summary>Why must a <code>Cleaner</code> action never capture the object it cleans up after?</summary>

The cleaner holds the action strongly, so an action that reaches the object keeps it reachable forever, and the action never runs ([Q09.21](#q09-21)).

</details>

<details><summary>A pod has a 2 GiB memory limit and the JVM has no heap flag. What is the maximum heap?</summary>

512 MB: a quarter of the limit (`MaxRAMPercentage`, default 25) ([Q09.23](#q09-23)).

</details>

<details><summary>The GC log shows a 3 ms pause, but the application stopped for 600 ms. Where did the rest go?</summary>

To time-to-safepoint: one thread in a loop without a poll kept the others waiting before the pause began; `-Xlog:safepoint` shows it as the reaching time ([Q09.28](#q09-28)).

</details>

## Connections
- **Builds on:** [08. JVM memory and class loading § 1. Runtime data areas](08-jvm-memory-and-class-loading.md#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), whose GC-root paragraph [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees) turns into tracing, and whose non-heap areas are the headroom of [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs); [§ 2. Object layout](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers), the mark word whose age bits drive [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)'s promotion and the compressed oops that [Q09.24](#q09-24) loses above 32 GB; [§ 3. Allocation](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement), the TLAB bump allocation whose rate [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections) turns into collections and whose outside-TLAB path G1 turns into [§5](#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)'s humongous objects; [§ 5. Class loaders](08-jvm-memory-and-class-loading.md#5-class-loaders-delegation-identity-custom-loaders-and-leaks) and [Q08.18](08-jvm-memory-and-class-loading.md#q08-18), the loader leak that [Q09.02](#q09-02) counts among the live-reference leaks; [01. OOP fundamentals § 7. Inheritance, composition and `Object`](01-java-oop-fundamentals.md#7-inheritance-composition-and-object), where `finalize` is one of `Object`'s methods and [§7](#7-reference-types-cleaner-and-the-end-of-finalization) explains why it is going; [04. Collections internals § 4. Ordered and special-purpose maps](04-java-collections-internals.md#4-ordered-and-special-purpose-maps) and [Q04.18](04-java-collections-internals.md#q04-18), the `WeakHashMap` whose weak keys [§7](#7-reference-types-cleaner-and-the-end-of-finalization)'s reference machinery explains; [06. Exceptions, strings and I/O § 3. try-with-resources](06-java-exceptions-strings-io.md#3-try-with-resources-suppressed-exceptions-and-chaining), the normal release path that [Q09.21](#q09-21)'s `Cleaner` only backs up; [§ 4. The JVM's errors](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors), the `OutOfMemoryError` kinds that [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees) traces to what the collector tried first; [07. Modern language features § 10. Migration paths from Java 8 to 25](07-java-modern-language-features.md#10-migration-paths-from-java-8-to-25), whose start-script cleanup includes the collector and logging flags that [§4](#4-hotspot-collectors-and-how-the-jvm-picks-one) and [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) show removed or renamed.
- **Read next:** [10. JVM performance and troubleshooting](10-jvm-performance-and-troubleshooting.md), because it finds what this module explains: the heap dump and dominator tree that locate [Q09.02](#q09-02)'s leaking reference, `jcmd`, `jstat` and JFR next to the GC log of [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs), native memory tracking for the non-heap headroom, and the JIT's loop optimizations behind [§9](#9-safepoints-and-time-to-safepoint)'s missing polls.
- **Uses these ideas later:** [11. Threads and the JMM](11-concurrency-threads-and-jmm.md) (the `ThreadLocal` values on pooled threads that [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees) lists as a live-reference leak, and the unsynchronized `HashMap` of [Q09.22](#q09-22)); [14. Virtual threads](14-concurrency-virtual-threads.md) (virtual-thread stacks kept as heap objects, which [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees) says are not GC roots); [27. Redis](27-redis.md) and [40. Distributed systems fundamentals](40-distributed-systems-fundamentals.md) (a GC pause longer than a lock's lease, the follow-up of [Q09.25](#q09-25), and the fencing tokens that make it safe); [44. Observability: logging, metrics and SLOs](44-observability-logging-metrics-slos.md) (the p50 and p99 that [Q09.18](#q09-18) and [Q09.25](#q09-25) reason with, and GC metrics on a dashboard); [45. OpenTelemetry](45-opentelemetry.md) (the traces that show where a slow request spent its time once the GC and safepoint logs of [Q09.25](#q09-25) rule the JVM out); [49. Containers, Kubernetes and AWS](49-containers-kubernetes-and-aws.md) (the pod memory and CPU limits from which [§8](#8-sizing-and-tuning-heap-size-pause-goals-containers-and-gc-logs) derives the heap and the GC thread counts).
- **Comparisons:** [Angular guide, 05. Modules, memory and modern features § 4. Garbage collection and memory leaks](../../angular-fullstack-guide/modules/05-js-modules-memory-modern-features.md#4-garbage-collection-and-memory-leaks), where JavaScript engines also trace from roots and V8 splits the heap the way [§2](#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections) does, with a young generation whose survivors are copied and an old one that is mark-compacted; a forgotten interval there plays the part of [§1](#1-reachability-gc-roots-and-what-a-collector-guarantees)'s static map. [§ 5. Weak references](../../angular-fullstack-guide/modules/05-js-modules-memory-modern-features.md#5-weak-references-weakmap-weakset-weakref-and-finalizationregistry), whose `WeakRef` and `FinalizationRegistry` match `WeakReference` and `Cleaner` in [§7](#7-reference-types-cleaner-and-the-end-of-finalization): in both languages the callback runs some time after a collection or never, so explicit disposal (`using` there, try-with-resources here) stays the real release path, and JavaScript has no counterpart of the finalizer that could resurrect its object.
