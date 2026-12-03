# 08. JVM memory and class loading

> **What this covers:** what a running JVM keeps in memory and how classes get into it. First the run-time data areas (heap, thread stacks and frames, Metaspace, the code cache and the rest of native memory, and what replaced PermGen), what an object looks like in memory (headers, compressed pointers, compact object headers) and how HotSpot allocates it (TLABs, escape analysis). Then how a class is loaded, linked and initialized, how class loaders delegate and why a class's identity includes its loader, and the class-loader leaks of containers and hot reload. Last, the bytecode the JVM runs (`javap`, the constant pool, the invoke instructions), reflection and method handles with their costs, and native code through JNI and the Foreign Function & Memory API.
> **Prerequisites:** [01. OOP fundamentals § 1. How Java runs](01-java-oop-fundamentals.md#1-how-java-runs), [01. OOP fundamentals § 4. Classes, objects, references and pass-by-value](01-java-oop-fundamentals.md#4-classes-objects-references-and-pass-by-value), [01. OOP fundamentals § 5. Constructors and initialization order](01-java-oop-fundamentals.md#5-constructors-and-initialization-order)
> **Leads to:** [09. JVM garbage collection](09-jvm-garbage-collection.md), [10. JVM performance and troubleshooting](10-jvm-performance-and-troubleshooting.md), [11. Threads and the JMM](11-concurrency-threads-and-jmm.md), [15. Spring IoC and bean lifecycle](15-spring-ioc-and-bean-lifecycle.md)
> **Applies to:** Java 25, HotSpot (the OpenJDK JVM)
> **Study time:** ~6 hours reading + ~3 hours exercises
> **Short on time:** [1. Runtime data areas: heap, stacks, Metaspace, code cache and native memory](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), [4. Class loading, linking and initialization](#4-class-loading-linking-and-initialization), [5. Class loaders: delegation, identity, custom loaders and leaks](#5-class-loaders-delegation-identity-custom-loaders-and-leaks), [7. Reflection, `MethodHandle`s and their cost](#7-reflection-methodhandles-and-their-cost); questions [Q08.02](#q08-02), [Q08.11](#q08-11), [Q08.16](#q08-16), [Q08.18](#q08-18), [Q08.21](#q08-21), [Q08.23](#q08-23); then [Summary](#summary).
> **Labs:** [`labs/jvm/`](../labs/jvm/), package `dev.interview.jvm.m08`. Run: `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn -q -f java-backend-guide/labs/pom.xml -pl jvm -am verify`. Needs Docker: no.

## Contents

1. [Runtime data areas: heap, stacks, Metaspace, code cache and native memory](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)
2. [Object layout: headers, compressed pointers and compact object headers](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)
3. [Allocation: TLABs, escape analysis and scalar replacement](#3-allocation-tlabs-escape-analysis-and-scalar-replacement)
4. [Class loading, linking and initialization](#4-class-loading-linking-and-initialization)
5. [Class loaders: delegation, identity, custom loaders and leaks](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)
6. [Bytecode basics: `javap`, the constant pool and the invoke instructions](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)
7. [Reflection, `MethodHandle`s and their cost](#7-reflection-methodhandles-and-their-cost)
8. [Native code and memory: JNI and the Foreign Function & Memory API](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)
- [Summary](#summary)
- [Question bank](#question-bank)
- [Hands-on exercises](#hands-on-exercises)
- [Check your understanding](#check-your-understanding)
- [Connections](#connections)

## 1. Runtime data areas: heap, stacks, Metaspace, code cache and native memory
### The problem it solves

A team moves a service into a container with a 2 GB memory limit and starts it with `-Xmx1536m`, because "the JVM needs 1.5 GB". Under load the container is killed by the kernel, with no `OutOfMemoryError` and no stack trace, while the heap graph shows 900 MB used. A second team upgrades from Java 8 to Java 17 and the service does not start at all: the start script still passes `-XX:MaxPermSize=256m`, a flag that Java 8 had quietly ignored for years. Both teams sized one memory area and forgot that a JVM process has several. This section names every area a running JVM uses, says which ones each thread gets and which ones all threads share, what lives in each, and which flag bounds it, so that a memory number can be read against the right box.

### Mental model

Picture a workshop. The **heap** is the shared warehouse where every object is stored, and a cleaner (the garbage collector, [09](09-jvm-garbage-collection.md)) removes what nobody can reach any more. Each worker (thread) has a private **stack** of notepads: one notepad (a **frame**) per method call in progress, holding that call's local variables and its scratch values, torn off and thrown away when the call returns. The notepad never holds an object, only a variable's value: a number, or a reference that points into the warehouse. The building also has an office for blueprints (class metadata, in HotSpot's **Metaspace**), a machine shop for compiled code (the **code cache**), and a back room of other native memory the JVM and libraries take for themselves. `-Xmx` sets the size of the warehouse, and nothing else.

```mermaid
flowchart LR
    subgraph PerThread["Per thread (one set per thread)"]
        PC["pc register"]
        JS["JVM stack: frames<br/>(locals, operand stack)"]
        NS["native method stack"]
    end
    subgraph Shared["Shared by all threads"]
        Heap["Heap: objects and arrays<br/>(bounded by -Xmx)"]
        Meta["Metaspace and class space:<br/>class metadata"]
        Code["Code cache:<br/>JIT-compiled code"]
        Other["Other native memory:<br/>direct buffers, GC and JVM structures"]
    end
    JS -- "references point into" --> Heap
```

What to notice: of the eight boxes, `-Xmx` bounds one. The process's memory is the heap plus every other box, and the per-thread boxes are repeated for every thread.

### How it actually works

**What the JVMS requires.** The Java Virtual Machine Specification defines the run-time data areas every JVM must provide. Some exist from start-up to shutdown and are shared; others are "per thread", "created when a thread is created and destroyed when the thread terminates" [Doc: JVMS 25 §2.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5). Per thread there are a **pc register**, holding the address of the JVM instruction being executed (undefined while a `native` method runs) [Doc: JVMS 25 §2.5.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.1); a **JVM stack** that "stores frames" and "holds local variables and partial results" [Doc: JVMS 25 §2.5.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.2); and, in implementations that run native code, a **native method stack**, the "C stack" that native methods use [Doc: JVMS 25 §2.5.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.6). Shared by all threads are the **heap**, "the run-time data area from which memory for all class instances and arrays is allocated", whose storage "is reclaimed by an automatic storage management system", so that "objects are never explicitly deallocated" [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3); and the **method area**, which "stores per-class structures such as the run-time constant pool, field and method data, and the code for methods and constructors" [Doc: JVMS 25 §2.5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.4). Each class's **run-time constant pool** is the run-time form of the constant pool in its class file, with the numeric literals and the symbolic method and field references that [§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions) reads with `javap` [Doc: JVMS 25 §2.5.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.5).

**Frames.** "A new frame is created each time a method is invoked", and it "is destroyed when its method invocation completes, whether that completion is normal or abrupt". A frame holds an array of local variables, an operand stack (the scratch space for the instructions that compute values, [§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)) and a reference to the run-time constant pool of its method's class. Their sizes are "determined at compile-time" and written into the class file, so a frame's size is known when the method is called. A frame "is local to that thread and cannot be referenced by any other thread" [Doc: JVMS 25 §2.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6). One local-variable slot holds an `int`, `float` or `reference`; a `long` or `double` takes two [Doc: JVMS 25 §2.6.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6.1). That gives the rule behind "stack or heap?": a frame holds the values of the method's parameters and local variables, whatever their type; a reference in a frame points at an object, and every object, with every one of its fields, primitive or not, lives on the heap. The lab's `FrameAndHeap.collect` creates a list in a local variable and returns it: the frame is gone when `collect` returns, the list is not, and a later call returns a different list while the first keeps its contents [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java). A primitive field such as `FrameAndHeap.calls` lives inside its object on the heap, not on any stack.

**Default values follow the area.** Fields and array components are set to a default value (zero, `false`, `null`) "when it is created", and parameters receive their arguments; a local variable "must be explicitly given a value before it is used", which the compiler checks [Doc: JLS 25 §4.12.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-4.html#jls-4.12.5). In the lab, a method that reads an unassigned local fails to compile with `compiler.err.var.might.not.have.been.initialized`, while a new object's `int` field reads 0 [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java). The heap is cleared memory handed out piece by piece ([§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement)); a frame's slots are reused from call to call, so the language makes you write before you read.

**How long things live, and the roots.** An object stays alive while it is reachable, which the JLS defines as able to "be accessed in any potential continuing computation from any live thread" [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). A collector therefore starts from the references it knows are live, the **GC roots**: the references in the frames of every live thread, the static fields of loaded classes (a class's statics live as long as the class, and a class "may be unloaded if and only if its defining class loader may be reclaimed" [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7), [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)), and the objects native code holds through JNI, which the JVM "must keep track of ... so that these objects are not freed by the garbage collector" [Doc: JNI specification 25, Global and Local References](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#global-and-local-references). Anything that no chain of references from a root reaches can be reclaimed. How collectors trace from the roots, and the reference types that weaken a link, are [09](09-jvm-garbage-collection.md)'s subject; reading the chain from a root to a leaked object in a heap dump is [10](10-jvm-performance-and-troubleshooting.md)'s.

**How HotSpot places the method area: Metaspace.** The JVMS says the method area is "logically part of the heap" but "does not mandate the location of the method area or the policies used to manage compiled code" [Doc: JVMS 25 §2.5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.4). Up to Java 7, HotSpot kept class metadata, interned strings and class static variables in the **permanent generation** (PermGen), a fixed-size part of the Java heap bounded by `-XX:MaxPermSize`. JEP 122 removed it in Java 8: class metadata moved to native memory, and "interned Strings and class statics" moved to the Java heap, so that metadata allocation "would be limited by the amount of available native memory rather than fixed by the value of `-XX:MaxPermSize`" [Doc: JEP 122](https://openjdk.org/jeps/122). The native area is called **Metaspace**. HotSpot allocates it in blocks, each associated with one class loader, and allocates and frees that native memory itself [Doc: JEP 122](https://openjdk.org/jeps/122); Java 16's Elastic Metaspace returns unused Metaspace to the operating system "more promptly" [Doc: JEP 387](https://openjdk.org/jeps/387). With compressed class pointers ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)), the class structures that objects point to live in a separate reserved region, the **compressed class space**, which JEP 387 keeps [Doc: JEP 387](https://openjdk.org/jeps/387); the lab's child JVM reports `CompressedClassSpaceSize` = 1073741824 (1 GiB) by default on JDK 25 [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java). When an allocation fails, HotSpot reports which of the two ran out: the `OutOfMemoryError` message names "Compressed class space" or "Metaspace" [Src: HotSpot jdk-25-ga, metaspace.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/metaspace.cpp). `-XX:MaxMetaspaceSize` sets "the maximum amount of native memory that can be allocated for class metadata. By default, the size isn't limited" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java); in the lab its default prints as 18446744073709551615, the largest unsigned 64-bit number [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java). Static fields now sit in the heap inside the class's `java.lang.Class` object: HotSpot's `InstanceMirrorKlass` describes `java.lang.Class` instances as special "because they contain the static fields of the class in addition to the normal fields of Class" [Src: HotSpot jdk-25-ga, instanceMirrorKlass.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceMirrorKlass.hpp). Where the string pool lives, and why interning changed after the move, is [06 §6](06-java-exceptions-strings-io.md#6-strings-the-pool-compact-strings-concatenation-and-the-string-api) and [Q06.16](06-java-exceptions-strings-io.md#q06-16).

**The code cache.** The JIT compilers ([10](10-jvm-performance-and-troubleshooting.md)) put compiled machine code in the code cache, in native memory. Since Java 9 it is divided into segments for "non-method, profiled, and non-profiled code" [Doc: JEP 197](https://openjdk.org/jeps/197). `-XX:ReservedCodeCacheSize` is "the maximum code cache size ... for JIT-compiled code": 240 MB by default, 48 MB with tiered compilation disabled, and segmentation is on by default when tiered compilation is on and the reservation is at least 240 MB [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java). The lab confirms both sizes, read in whole MiB, with segmentation on under tiered compilation and off without it [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java).

**What the JVM reports about itself.** The memory pools of `java.lang.management` name the areas directly. In the lab's test JVM the non-heap pools are `Metaspace` (with no maximum, reported as -1), `Compressed Class Space`, `CodeHeap 'non-nmethods'`, `CodeHeap 'profiled nmethods'` and `CodeHeap 'non-profiled nmethods'`; the heap pools depend on the collector; and the NIO buffer pools `direct` and `mapped` are reported apart from both [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java). `MemoryPoolMXBean.getUsage().getMax()` returns -1 "if the maximum memory size is undefined" [Doc: Java 25 API, MemoryUsage](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/MemoryUsage.html).

**Thread stacks and the rest of native memory.** Every platform thread reserves a JVM stack. `-Xss` and `-XX:ThreadStackSize` set its size; the default "depends on the platform", for example 1024 KB on Linux/x64 and macOS/x64 and 2048 KB on Linux/Aarch64 and macOS/Aarch64 [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java) [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). In the lab on Linux/x64, `ThreadStackSize` prints 1024 by default and 512 under `-Xss512k` [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java). If a thread needs more stack than permitted, the JVM throws `StackOverflowError`; if memory for a new thread's stack cannot be found, `OutOfMemoryError` [Doc: JVMS 25 §2.5.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.2) (the errors themselves are [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors)). Virtual threads are different: "the stacks of virtual threads are stored in Java's garbage-collected heap as stack chunk objects" [Doc: JEP 444](https://openjdk.org/jeps/444), which is part of why a JVM can run millions of them ([14](14-concurrency-virtual-threads.md)). Direct `ByteBuffer`s live outside the heap; `-XX:MaxDirectMemorySize` bounds them, and "if not set, ... the JVM chooses the size for NIO direct-buffer allocations automatically" [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). The garbage collector's own data structures, the JIT compilers' working memory, symbol tables and memory that native libraries allocate ([§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)) complete the picture; Native Memory Tracking (`-XX:NativeMemoryTracking`) breaks the total down by area and is [10](10-jvm-performance-and-troubleshooting.md)'s tool [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).

| Area | Per thread or shared | Holds | Bounded by (HotSpot, JDK 25) | When it runs out |
|---|---|---|---|---|
| pc register | per thread | address of the current instruction | (fixed) | never |
| JVM stack | per platform thread | frames: locals, operand stack | `-Xss` / `-XX:ThreadStackSize` (1024 KB on Linux/x64) | `StackOverflowError`; `OutOfMemoryError` creating a thread |
| Native method stack | per thread | C frames of native code | implementation-defined | `StackOverflowError`; `OutOfMemoryError` creating a thread |
| Heap | shared | all objects and arrays, static fields (in `Class` objects), interned strings | `-Xmx` | `OutOfMemoryError: Java heap space` ([06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors)) |
| Metaspace | shared | class metadata, per class loader | `-XX:MaxMetaspaceSize` (unlimited by default) | `OutOfMemoryError: Metaspace` |
| Compressed class space | shared | class structures referenced from object headers | `-XX:CompressedClassSpaceSize` (1 GiB by default) | `OutOfMemoryError: Compressed class space` |
| Code cache | shared | JIT-compiled code | `-XX:ReservedCodeCacheSize` (240 MB tiered, 48 MB without) | diagnosed in [10](10-jvm-performance-and-troubleshooting.md) |
| Direct buffers | shared | `ByteBuffer.allocateDirect` memory | `-XX:MaxDirectMemorySize` (chosen by the JVM when unset) | `OutOfMemoryError: Direct buffer memory` |

The table's flags and defaults come from the sources and lab tests cited in the paragraphs above [Doc: JVMS 25 §2.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5) [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java). The `OutOfMemoryError` messages are listed in [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors) and diagnosed in [10](10-jvm-performance-and-troubleshooting.md); the native-stack row stays qualitative because the JVMS leaves it to the implementation [Doc: JVMS 25 §2.5.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.6).

### Code

The approach: make every memory area visible in the service's own metrics, not only the heap, and stop a start script with removed PermGen flags before it reaches a Java 17+ host.

1. Ask `ManagementFactory` for the memory pools; each has a name, a type (heap or non-heap) and a usage with a maximum (-1 when undefined).
2. Ask for the buffer pools (`direct`, `mapped`), which are neither heap nor non-heap pools and are reported separately.
3. Return them as one list of plain records, so a metrics exporter or a health endpoint can publish them by kind.
4. Separately, check the JVM options of a start script for the PermGen flags and name the Metaspace flag that superseded each one.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/s01/JvmMemoryAreas.java
    public static List<Area> snapshot() {
        Stream<Area> pools = ManagementFactory.getMemoryPoolMXBeans().stream().map(JvmMemoryAreas::fromPool);
        Stream<Area> buffers = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
                .map(JvmMemoryAreas::fromBufferPool);
        return Stream.concat(pools, buffers).toList();
    }

    private static Area fromPool(MemoryPoolMXBean pool) {
        Kind kind = pool.getType() == MemoryType.HEAP ? Kind.HEAP : Kind.NON_HEAP;
        return new Area(
                pool.getName(), kind, pool.getUsage().getUsed(), pool.getUsage().getMax());
    }

    // A buffer pool reports what it uses, not a maximum: direct buffers are bounded by -XX:MaxDirectMemorySize.
    private static Area fromBufferPool(BufferPoolMXBean pool) {
        return new Area(pool.getName(), Kind.BUFFER_POOL, pool.getMemoryUsed(), -1);
    }
```

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/s01/JvmOptionsCheck.java
    // The java man page of JDK 17 names the option that superseded each one.
    private static final Map<String, String> PERM_GEN_REPLACEMENTS =
            Map.of("-XX:PermSize=", "-XX:MetaspaceSize=", "-XX:MaxPermSize=", "-XX:MaxMetaspaceSize=");

    public static List<Finding> check(List<String> jvmOptions) {
        return jvmOptions.stream()
                .map(JvmOptionsCheck::findingFor)
                .flatMap(Optional::stream)
                .toList();
    }

    private static Optional<Finding> findingFor(String option) {
        return PERM_GEN_REPLACEMENTS.entrySet().stream()
                .filter(entry -> option.startsWith(entry.getKey()))
                .map(entry -> new Finding(option, entry.getValue()))
                .findFirst();
    }
```

The tests read the pool names from the test JVM itself [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java), and start child JVMs to read HotSpot's final flag values from `-XX:+PrintFlagsFinal` and to show that `-XX:MaxPermSize=256m` stops a JDK 25 JVM while the Metaspace flags start one [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java) [Lab: JvmOptionsCheckTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/JvmOptionsCheckTest.java). The check names the replacement flag but not a value: a `MaxPermSize` sized for PermGen, which also held interned strings and statics, says little about how much Metaspace the application needs, so the value comes from the `Metaspace` pool's measured use.

To see the same numbers by hand on a running JVM:

```bash
java -XX:+PrintFlagsFinal -version | grep -E ' (ThreadStackSize|MaxMetaspaceSize|ReservedCodeCacheSize) '
```

### Failure modes and operations

- **The container is killed while the heap looks healthy.** The kernel counts the whole process: heap, Metaspace, code cache, one stack per platform thread, direct buffers, GC structures and native libraries. `-Xmx` set close to the container limit leaves no room for the rest. The evidence is an exit with no Java error and a heap graph far below the limit; the breakdown comes from Native Memory Tracking. Sizing heap against the container and reading NMT is [10](10-jvm-performance-and-troubleshooting.md)'s; this section supplies the list of areas [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).
- **`OutOfMemoryError: Metaspace`.** Metaspace is unlimited by default [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java), so it either fills native memory slowly or hits a `MaxMetaspaceSize` someone set. Steady growth after each redeploy is a class-loader leak ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks), [Q08.18](#q08-18)); steady growth under constant load is classes generated without bound (proxies, scripts, lambdas in generated code). The `Metaspace` pool's used value over time, or class counts from `-Xlog:class+load` and `-Xlog:class+unload`, tell the two apart.
- **`StackOverflowError` that appears only in one environment.** The stack limit is per platform and per flag: 1024 KB on Linux/x64, 2048 KB on Linux/Aarch64 by default [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java), so deep recursion that passes on an ARM laptop can overflow on an x64 server. Raising `-Xss` raises the reservation of every platform thread; removing unbounded recursion is the real fix ([06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors)).
- **Thousands of platform threads.** Each one reserves a stack (1024 KB on Linux/x64 by default), so a pool of 2,000 threads asks for about 2 GB of stacks before any request runs. When the operating system refuses a new thread, the JVM throws `OutOfMemoryError` [Doc: JVMS 25 §2.5.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.2). Bounded pools ([13](13-concurrency-executors-and-completablefuture.md)) and virtual threads, whose stacks are heap objects [Doc: JEP 444](https://openjdk.org/jeps/444), are the two ways out.
- **Under load,** the heap's used value rises and falls with allocation and collection [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3), while Metaspace grows with class loading and the code cache with compilation, not with each request [Doc: JEP 122](https://openjdk.org/jeps/122) [Doc: JEP 197](https://openjdk.org/jeps/197). A non-heap area that keeps growing at steady traffic is therefore the signal worth an alert; the pools listed by `JvmMemoryAreas` are the series to watch [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java).

> [!IMPORTANT]
> **Production scenario: the upgrade that would not start.** *As the interviewer frames it:* "We moved a service from Java 8 to Java 17. The build is green, the container image builds, but the pod crash-loops before the application logs a single line. The Java 8 version ran on the same start script for six years."
> **Reasoning.** A JVM that dies before `main` points at the command line, not the code: the container log shows `Unrecognized VM option 'MaxPermSize=256m'` and `Error: Could not create the Java Virtual Machine.` [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java). The flag's history explains the six quiet years: JDK 8 removed PermGen and ignored `-XX:PermSize` and `-XX:MaxPermSize` with a warning, "ignoring option MaxPermSize=...; support was removed in 8.0" [Doc: JDK 8 compatibility guide](https://www.oracle.com/java/technologies/javase/8-compatibility-guide.html); JDK 16 still accepted them as obsolete options, "accepted but ignored, and a warning is issued" [Doc: java 16 man page, obsolete options](https://docs.oracle.com/en/java/javase/16/docs/specs/man/java.html#obsolete-java-options); JDK 17 removed them, and "using them results in an error" [Doc: java 17 man page, removed options](https://docs.oracle.com/en/java/javase/17/docs/specs/man/java.html#removed-java-options). The fix is to delete the flags and, only if the team needs a cap, set `-XX:MaxMetaspaceSize` from the `Metaspace` pool's measured use, since the JDK 17 man page names `MaxMetaspaceSize` and `MetaspaceSize` as the options that superseded them. Prevention: run a check like `JvmOptionsCheck` over every start script and Helm values file in the upgrade pull request, and start the new JDK with the production flags in CI, because the warning Java 8 printed for years was in a log nobody read [Lab: JvmOptionsCheckTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/JvmOptionsCheckTest.java).

> [!NOTE]
> **Version notes.** Java 8: PermGen removed; class metadata in native Metaspace, interned strings and class statics on the heap; `-XX:PermSize`/`-XX:MaxPermSize` ignored with a warning [Doc: JEP 122](https://openjdk.org/jeps/122) [Doc: JDK 8 compatibility guide](https://www.oracle.com/java/technologies/javase/8-compatibility-guide.html). Java 9: segmented code cache [Final since Java 9, JEP 197] [Doc: JEP 197](https://openjdk.org/jeps/197). Java 16: Elastic Metaspace returns unused Metaspace sooner [Final since Java 16, JEP 387] [Doc: JEP 387](https://openjdk.org/jeps/387). Java 17: `-XX:PermSize` and `-XX:MaxPermSize` are removed options and stop the JVM [Doc: java 17 man page, removed options](https://docs.oracle.com/en/java/javase/17/docs/specs/man/java.html#removed-java-options). Java 21: virtual threads keep their stacks on the heap [Final since Java 21, JEP 444] [Doc: JEP 444](https://openjdk.org/jeps/444).

> [!NOTE]
> **Framework vs language** (here: the JVMS vs HotSpot). The JVMS fixes *which* areas exist and what each holds: per-thread pc register, JVM stack and native method stack; a shared heap, method area and per-class run-time constant pools [Doc: JVMS 25 §2.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5). It leaves *where* and *how* to the implementation: the method area is "logically part of the heap", but its location and management are not mandated [Doc: JVMS 25 §2.5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.4), and frames "may be heap allocated" [Doc: JVMS 25 §2.5.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.2). Metaspace, the compressed class space, the segmented code cache and every flag in this section's table are HotSpot's, the JVM of OpenJDK and of most vendor builds; another JVM may name and bound them differently.

### Best practices and anti-patterns

- Budget a container's memory as heap plus non-heap, and leave the non-heap share explicit, because Metaspace, the code cache, thread stacks and direct buffers are all outside `-Xmx` (this section's table; the sizing method is [10](10-jvm-performance-and-troubleshooting.md)'s).
- Export the non-heap pools and the buffer pools next to the heap in metrics, because a leak in Metaspace or direct memory never shows on a heap graph [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java).
- Set `-XX:MaxMetaspaceSize` only from measured use plus headroom, if at all, because the default is unlimited and a low cap turns ordinary class loading into `OutOfMemoryError: Metaspace` [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). A cap is still useful as a tripwire in services that generate classes, where unbounded growth is a bug you want to surface.
- Treat `-Xss` as a per-thread multiplier, not a fix for recursion: it changes the reservation of every platform thread [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java).
- Remove `-XX:PermSize` and `-XX:MaxPermSize` from every start script, and start CI with the production flags on the target JDK, because since JDK 17 the JVM refuses to start with them [Doc: java 17 man page, removed options](https://docs.oracle.com/en/java/javase/17/docs/specs/man/java.html#removed-java-options) [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java).
- Do not set flags because a blog post did: read the final value with `-XX:+PrintFlagsFinal` on the JDK you run, because defaults differ per platform and per release (this section's lab values are for JDK 25.0.5.1 on Linux/x64).
- **Security:** treat heap dumps and core files as secrets, because a heap dump is "a HPROF format dump of the Java heap" [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html), and the heap holds every live object: tokens, passwords in `String`s, personal data in caches. Store them where access is controlled and delete them after analysis ([10](10-jvm-performance-and-troubleshooting.md)).

### Misconceptions and traps

- *"Primitives live on the stack, objects on the heap."* A primitive local lives in a frame, but a primitive field lives inside its object on the heap; what decides the area is whether the variable is a local (or parameter) or a field, not its type [Doc: JVMS 25 §2.6.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6.1) [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3). The shortcut comes from introductory texts where every example is a method with `int` locals.
- *"An object created inside a method lives on that method's stack."* The JVMS allocates "all class instances and arrays" from the heap [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3); the frame holds only the reference, and the object outlives the frame when anything still refers to it [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java). HotSpot can avoid an allocation for an object that never escapes, but that is a JIT optimization with its own rules ([§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement)), and the belief comes from C++, where stack objects are part of the language.
- *"`static final` constants live in a special constant area, or in PermGen."* Static fields live in the class's `Class` object on the heap in HotSpot [Src: HotSpot jdk-25-ga, instanceMirrorKlass.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceMirrorKlass.hpp) and moved there from PermGen in Java 8 [Doc: JEP 122](https://openjdk.org/jeps/122); `final` changes whether a field can be reassigned, not where it is stored. Constant variables are additionally copied into the class files that use them at compile time ([§4](#4-class-loading-linking-and-initialization)), which is where the "special area" idea comes from.
- *"`-Xmx` is the JVM's memory limit."* It bounds the heap only; the other areas in this section's table come on top, and `MaxMetaspaceSize` is unlimited by default [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). The confusion is natural because for years the heap was the only area that ran out often enough to be noticed.
- *"Metaspace is PermGen with a new name."* PermGen was part of the Java heap with a fixed maximum, and held interned strings and statics; Metaspace is native memory, unlimited by default, organised per class loader, and holds class metadata only [Doc: JEP 122](https://openjdk.org/jeps/122). The rename idea comes from both being "where classes live" in tuning guides.
- *"Frames are garbage collected."* A frame is "destroyed when its method invocation completes" [Doc: JVMS 25 §2.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6): it is popped, and the collector never sees it except as a source of roots while it exists. The idea comes from treating "memory the JVM frees" and "garbage collection" as the same thing.

Questions that drill this section: [Q08.01](#q08-01), [Q08.02](#q08-02), [Q08.03](#q08-03), [Q08.04](#q08-04).

## 2. Object layout: headers, compressed pointers and compact object headers
### The problem it solves

A pricing service keeps ten million entries in memory. Each entry holds an id, a price, a currency code and a timestamp: about 30 bytes of data, so the team budgets 300 MB of heap. The heap histogram after warm-up shows several times that. Nobody leaked anything. Each entry is an object with a header, each boxed `Long` and `Double` inside it is another object with its own header, each reference costs bytes of its own, and every object is padded to a multiple of 8 bytes. A second team raises `-Xmx` from 30 GB to 34 GB to make room and finds the heap holds *fewer* objects than before, because past about 32 GB every reference doubles in size. Both teams estimated memory from the fields they wrote, not from the objects the JVM builds. This section shows what an object costs in HotSpot, byte by byte, so the arithmetic can be done before the histogram does it for you.

### Mental model

Think of every object as a parcel. Before any content goes in, the parcel gets a shipping label (the **header**): who the parcel belongs to (its class), and a few stamps the warehouse uses (a hash code once someone asks for one, lock state, how many collections it has survived). Then the contents (the **fields**), packed big items first so small ones fill the gaps. Then the box is rounded up to the next standard size (**alignment padding**, 8 bytes by default). A reference is not the parcel; it is a slip of paper with the parcel's address, and HotSpot can write that address in 4 bytes instead of 8 as long as the warehouse is small enough (**compressed oops**). **Compact object headers** shrink the label itself, by writing the class onto the same stamp strip.

```mermaid
flowchart LR
    subgraph Def["Default (JDK 25): new Object(), 16 bytes"]
        D1["mark word<br/>8 bytes"] --> D2["class pointer<br/>4 bytes"] --> D3["padding<br/>4 bytes"]
    end
    subgraph Cmp["Compact headers: new Object(), 8 bytes"]
        C1["mark word with class pointer inside<br/>8 bytes"]
    end
    subgraph Arr["Default: int[3], 32 bytes"]
        A1["mark word<br/>8"] --> A2["class pointer<br/>4"] --> A3["length<br/>4"] --> A4["3 × int<br/>12"] --> A5["padding<br/>4"]
    end
```

What to notice: the class pointer stops costing its own 4 bytes under compact headers, but an object only shrinks when the saving crosses an 8-byte boundary, which is why `new Object()` halves and many other objects do not change at all.

### How it actually works

**What the JVMS says: nothing.** "The Java Virtual Machine does not mandate any particular internal structure for objects" [Doc: JVMS 25 §2.7](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.7). Everything below is HotSpot on a 64-bit platform, the JVM of OpenJDK. The sizes come from `Instrumentation.getObjectSize`, which returns "an implementation-specific approximation of the amount of storage consumed by the specified object", useful "for comparison within an implementation but not between implementations" [Doc: Java 25 API, Instrumentation.getObjectSize](https://docs.oracle.com/en/java/javase/25/docs/api/java.instrument/java/lang/instrument/Instrumentation.html#getObjectSize(java.lang.Object)). It is a shallow size: the object itself, not the objects its fields refer to.

**The header: mark word and class word.** HotSpot stores per-object metadata in a header that serves four subsystems: garbage collection (forwarding pointers and the object's age), the type system (the object's class, used for method dispatch, casts and reflection), locking, and the identity hash code once it has been computed. The header is a **mark word** "the size of a machine address" (8 bytes on 64-bit) followed by a **class word**, 8 bytes, or 4 with compressed class pointers, which are on by default, so a 64-bit header takes 12 or 16 bytes [Doc: JEP 450](https://openjdk.org/jeps/450). The mark word's bit layout at `jdk-25-ga` is, from the most significant bit: 22 unused bits, a 31-bit identity hash, 4 unused bits, a 4-bit GC age, a self-forwarding bit and 2 lock bits; the lock bits tell whether the object is unlocked, locked or has an inflated monitor [Src: HotSpot jdk-25-ga, markWord.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/markWord.hpp). Locking and the monitor are [11](11-concurrency-threads-and-jmm.md)'s subject; how the age bits drive promotion is [09](09-jvm-garbage-collection.md)'s.

**Fields, packed by size.** After the header come the fields. HotSpot does not keep declaration order: its layout builder allocates primitive fields "from the biggest to the smallest", places each one in "the smallest empty slot able to fit the field (satisfying both size and alignment requirements)", and allocates reference fields together in one block [Src: HotSpot jdk-25-ga, fieldLayoutBuilder.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/fieldLayoutBuilder.cpp). A field takes its type's size: 1 byte for `byte` and `boolean`, 2 for `char` and `short`, 4 for `int` and `float`, 8 for `long` and `double` [Src: HotSpot jdk-25-ga, fieldLayoutBuilder.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/fieldLayoutBuilder.hpp), and a reference takes 4 or 8 bytes depending on compressed oops (below). In the lab, a class declaring `byte`, `long`, `byte` takes 24 bytes in both header modes; in declaration order, with the `long` aligned to 8, it would need 32 [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). Finally the object is padded to `ObjectAlignmentInBytes`, which is 8 by default [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).

**Arrays add a length.** An array's header is followed by a 4-byte length and then the elements, so `int[0]` takes 16 bytes and `int[3]` takes 12 + 4 + 12 = 28, padded to 32 [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). A `boolean` is not a bit: the JVMS compiles `boolean` expressions to `int` operations and, "in Oracle's Java Virtual Machine implementation", encodes `boolean` arrays as byte arrays, "using 8 bits per boolean element" [Doc: JVMS 25 §2.3.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.3.4). In the lab a `boolean[64]` takes 80 bytes (16 + 64) and an object with one `boolean` field takes 16 [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java); a `java.util.BitSet` is the type that stores one bit per flag ([04 §10](04-java-collections-internals.md#10-choosing-a-collection-complexity-memory-and-workload)).

**The arithmetic.** Put together, the shallow size of an object is the header plus its fields (or the array length plus its elements), rounded up to the alignment. The lab's `ObjectLayout` record does exactly that sum, and for every sample the lab measures (plain objects, wrappers, a record, classes with mixed fields, primitive and reference arrays) it predicts the size `getObjectSize` reports under all three settings below [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). It counts bytes, not positions; where each field sits is the layout builder's business.

**Compressed oops: 4-byte references.** An *oop* ("ordinary object pointer") is HotSpot's name for a managed pointer to an object. Because objects are aligned on 8-byte boundaries, HotSpot can store a reference as a 32-bit offset counted in 8-byte units from the heap's base: "oops can be used to address up to four billion objects (not bytes), or a heap size of up to about 32 gigabytes", and decoding means scaling by 8 and adding the heap base [Doc: Java 25 HotSpot VM Guide, Compressed Ordinary Object Pointer](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html). The `java` man page states that compressed oops are on by default, that the default range "is 32 GB", and that the limit is `4GB * ObjectAlignmentInBytes`, so a larger alignment buys a larger compressed heap at the cost of more padding between objects [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). In the lab, `UseCompressedOops` is true at `-Xmx31g` and false at `-Xmx32g`; at `-Xmx48g` it is false with the default alignment and true with `-XX:ObjectAlignmentInBytes=16` [Lab: CompressedPointerFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/CompressedPointerFlagsTest.java). Without compressed oops, every reference field and every element of an `Object[]` takes 8 bytes: an `Object[4]` grows from 32 to 48 bytes [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java).

**Compressed class pointers.** The class word is compressed the same way, as a 32-bit offset into the compressed class space that [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory) described [Doc: JEP 450](https://openjdk.org/jeps/450). Java 25 deprecated the switch: "The option UseCompressedClassPointers is deprecated in Java SE 25 and will be removed in a future Java version", because the uncompressed mode "causes the JVM to use more memory" and "serves very little purpose today"; the default 1 GB class space "can hold up to about 1.5 million classes" [Doc: JDK 25 release notes, JDK-8350753](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8350753). In the lab, `-XX:-UseCompressedClassPointers` prints "Option UseCompressedClassPointers was deprecated in version 25.0" [Lab: CompressedPointerFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/CompressedPointerFlagsTest.java).

**Compact object headers.** `-XX:+UseCompactObjectHeaders` removes the class word by moving the class pointer, shrunk from 32 to 22 bits, into the mark word, which makes the whole header 64 bits. The hash keeps its size, four bits are reserved for Project Valhalla, and locking no longer overwrites the header with a pointer, so the class is always readable [Doc: JEP 450](https://openjdk.org/jeps/450). The mark-word comment at `jdk-25-ga` shows the same layout: `klass:22 hash:31` above the age and lock bits [Src: HotSpot jdk-25-ga, markWord.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/markWord.hpp). The feature was experimental in Java 24 [Experimental in Java 24: -XX:+UnlockExperimentalVMOptions] [Doc: JEP 450](https://openjdk.org/jeps/450) and is a product feature in Java 25 that is still off by default: JEP 519's non-goal is "to make compact object headers be the default object-header layout" [Final since Java 25, JEP 519] [Doc: JEP 519](https://openjdk.org/jeps/519). The man page describes the gain as "4 bytes per object (on average)" [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). Per object the saving is never 4, though: padding to 8 means an object either shrinks by 8 or not at all. In the lab, `new Object()` goes from 16 to 8 bytes, a record of two `int`s from 24 to 16 and an `int[3]` from 32 to 24, while an `Integer` stays at 16 (12 + 4 is already 16; 8 + 4 pads back up to 16) [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). JEP 519 reports SPECjbb2015 using "22% less heap space and 8% less CPU time" in one setting [Doc: JEP 519](https://openjdk.org/jeps/519); that is a benchmark result on Oracle's setup, not a number to promise for a given service.

**What boxing costs.** A `long` field takes 8 bytes inside its object. A `Long` field takes a 4-byte reference plus a separate 24-byte `Long` object (12 header + 8 value, padded): in the lab a class with one `long` field takes 24 bytes, while a class with one `Long` field takes 16 plus the 24 of the `Long`, 40 in all [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). The same arithmetic is why a `List<Integer>` costs far more than an `int[]`, and why [04 §10](04-java-collections-internals.md#10-choosing-a-collection-complexity-memory-and-workload) prefers primitive arrays for large numeric data. Value classes, which would let such objects be stored without identity or header, are not in any Java release this guide teaches ([02 §8](02-java-equality-immutability-records.md#8-value-based-classes-and-identity)).

| Object (HotSpot, 64-bit, JDK 25.0.5.1) | Default | `-XX:+UseCompactObjectHeaders` | `-XX:-UseCompressedOops` |
|---|---|---|---|
| `new Object()` | 16 | 8 | 16 |
| `Integer` | 16 | 16 | 16 |
| `Long` | 24 | 16 | 24 |
| record of two `int`s | 24 | 16 | 24 |
| class with one `Long` field (shallow) | 16 | 16 | 24 |
| class with fields `byte`, `long`, `byte` | 24 | 24 | 24 |
| `int[0]` | 16 | 16 | 16 |
| `int[3]` | 32 | 24 | 32 |
| `byte[1]` | 24 | 16 | 24 |
| `boolean[64]` | 80 | 80 | 80 |
| `Object[4]` | 32 | 32 | 48 |

Every cell is a lab measurement in bytes, made with `Instrumentation.getObjectSize` in a child JVM per column, and equals `ObjectLayout`'s prediction [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). They hold for this JDK and platform; read your own with the probe below before relying on them.

### Code

The approach: estimate a class's shallow size from the rules above, then check the estimate against what the JVM itself reports, in a separate JVM per header and pointer setting so that one test run sees all three.

1. Model a layout as three numbers: header bytes (12 by default, 8 with compact headers), reference bytes (4 with compressed oops, 8 without) and the alignment (8).
2. An instance's size is the header plus the sum of its field sizes; an array's is the header plus a 4-byte length plus its elements; both are rounded up to the alignment.
3. To measure, build a `-javaagent` jar whose manifest names an agent class with a `premain(String, Instrumentation)` method; the JVM calls it before `main` and hands over the `Instrumentation` instance [Doc: Java 25 API, java.lang.instrument](https://docs.oracle.com/en/java/javase/25/docs/api/java.instrument/java/lang/instrument/package-summary.html).
4. Start one child JVM per setting with that agent and a probe class that prints `name=bytes` for each sample, and compare the printed sizes with the model.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/s02/ObjectLayout.java
public record ObjectLayout(int headerBytes, int referenceBytes, int alignmentBytes) {

    // Mark word (8 bytes) + compressed class pointer (4 bytes); compressed oops; ObjectAlignmentInBytes = 8.
    public static final ObjectLayout DEFAULT = new ObjectLayout(12, 4, 8);

    // -XX:+UseCompactObjectHeaders: the class pointer lives inside the 8-byte mark word.
    public static final ObjectLayout COMPACT_HEADERS = new ObjectLayout(8, 4, 8);

    // -XX:-UseCompressedOops, or a heap too large for them: every reference takes 8 bytes.
    public static final ObjectLayout UNCOMPRESSED_OOPS = new ObjectLayout(12, 8, 8);

    private static final int ARRAY_LENGTH_BYTES = 4;

    public long instanceSize(FieldType... fields) {
        long payload = Arrays.stream(fields).mapToLong(this::bytes).sum();
        return alignUp(headerBytes + payload);
    }

    public long arraySize(FieldType component, int length) {
        return alignUp(headerBytes + ARRAY_LENGTH_BYTES + (long) length * bytes(component));
    }

    private long bytes(FieldType type) {
        return type == FieldType.REFERENCE ? referenceBytes : type.bytes();
    }

    private long alignUp(long size) {
        return (size + alignmentBytes - 1) / alignmentBytes * alignmentBytes;
    }
}
```

The measuring side is test code. The agent jar holds nothing but its manifest: the JVM loads the agent class through the system class loader [Doc: Java 25 API, java.lang.instrument](https://docs.oracle.com/en/java/javase/25/docs/api/java.instrument/java/lang/instrument/package-summary.html), which finds it on the test class path, as the passing tests show.

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/support/AgentJar.java
    public static Path write(Path directory) throws IOException {
        Manifest manifest = new Manifest();
        Attributes attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attributes.put(new Attributes.Name("Premain-Class"), SizeAgent.class.getName());
        Path jar = directory.resolve("size-agent.jar");
        try (OutputStream file = Files.newOutputStream(jar);
                JarOutputStream ignored = new JarOutputStream(file, manifest)) {
            // The manifest, written by the constructor, is the whole jar.
        }
        return jar;
    }
```

`ObjectSizesTest` starts `ObjectSizeProbe` three times, with no flag, with `-XX:+UseCompactObjectHeaders` and with `-XX:-UseCompressedOops`, and checks every printed size against `ObjectLayout` [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java); `CompressedPointerFlagsTest` reads the flag values for the heap-size and deprecation claims [Lab: CompressedPointerFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/CompressedPointerFlagsTest.java). To see whether a running JVM uses compressed oops and compact headers:

```bash
java -Xmx32g -XX:+PrintFlagsFinal -version | grep -E ' (UseCompressedOops|UseCompressedClassPointers|UseCompactObjectHeaders|ObjectAlignmentInBytes) '
```

### Failure modes and operations

- **A heap just above the compressed-oops limit holds less.** Past `4GB * ObjectAlignmentInBytes` (32 GB by default) [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java), HotSpot turns compressed oops off and every reference doubles: in the lab `UseCompressedOops` flips from true at `-Xmx31g` to false at `-Xmx32g`, and an `Object[4]` grows from 32 to 48 bytes [Lab: CompressedPointerFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/CompressedPointerFlagsTest.java) [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). For a reference-heavy heap (maps, lists, object graphs), the extra 4 bytes per reference can eat the extra gigabytes, which is the second team's story above. The fix is to stay below the limit, scale out instead, or raise `ObjectAlignmentInBytes` and pay its padding, and to measure live data after the change rather than assume.
- **Compact headers that are quietly not on.** The JVM switches compact headers off when they cannot work instead of refusing to start: in the lab, `-XX:+UseCompactObjectHeaders` with `-XX:-UseCompressedClassPointers` prints "Compact object headers require compressed class pointers. Disabling compact object headers." and starts with the flag false [Lab: CompressedPointerFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/CompressedPointerFlagsTest.java). JEP 450 lists the other cases as delivered in Java 24: a heap larger than 8 TB with a collector other than ZGC, legacy stack locking, and JVMCI [Doc: JEP 450](https://openjdk.org/jeps/450). Check the final value with `-XX:+PrintFlagsFinal` or `HotSpotDiagnosticMXBean`, not the command line.
- **Too many classes for the class space.** With compressed class pointers, classes live in the class space, 1 GB by default, about 1.5 million classes; the release notes call an application that loads far more than 100,000 classes "very likely a pathological situation, such as a class loader leak" [Doc: JDK 25 release notes, JDK-8350753](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8350753). The symptom is `OutOfMemoryError: Compressed class space` ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)); the cause is usually [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s leak, not a need for `-XX:-UseCompressedClassPointers`, which Java 25 deprecated.
- **Under load,** per-object overhead turns into collector work: more bytes per entry means the heap fills sooner, so collections run more often and copy more ([09](09-jvm-garbage-collection.md)). It shows in a class histogram as large instance counts of small types such as `java.lang.Long` (`jcmd <pid> GC.class_histogram`, [04 §10](04-java-collections-internals.md#10-choosing-a-collection-complexity-memory-and-workload)); measuring live sets and heap dumps is [10](10-jvm-performance-and-troubleshooting.md)'s.
- **Deployment.** Turning compact headers on is a JVM flag, so it rolls out like any flag change, one instance group at a time, comparing the live heap after a full collection before and after. It changes no application behavior: the JVMS leaves layout to the implementation [Doc: JVMS 25 §2.7](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.7), and JEP 450 requires the old layout and sizes to be kept exactly when the feature is off [Doc: JEP 450](https://openjdk.org/jeps/450).

> [!NOTE]
> **Version notes.** Java 24: compact object headers [Experimental in Java 24: -XX:+UnlockExperimentalVMOptions] [Doc: JEP 450](https://openjdk.org/jeps/450). Java 25 (default): compact object headers are a product option, off by default [Final since Java 25, JEP 519] [Doc: JEP 519](https://openjdk.org/jeps/519); `UseCompressedClassPointers` is deprecated [Deprecated since Java 25 — use the default compressed class pointers, with -XX:CompressedClassSpaceSize if the class space is too small] [Doc: JDK 25 release notes, JDK-8350753](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8350753). Java 27: compact object headers become the default layout, with the old layout kept [Doc: JEP 534](https://openjdk.org/jeps/534).

> [!NOTE]
> **Framework vs language** (here: the JVMS vs HotSpot). The JVMS mandates no internal structure for objects [Doc: JVMS 25 §2.7](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.7) and only says how `boolean` arrays are encoded in Oracle's implementation [Doc: JVMS 25 §2.3.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.3.4). Headers, mark words, compressed oops and class pointers, field packing, `ObjectAlignmentInBytes` and compact headers are HotSpot's [Src: HotSpot jdk-25-ga, markWord.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/markWord.hpp), and `Instrumentation.getObjectSize` is "implementation-specific" [Doc: Java 25 API, Instrumentation.getObjectSize](https://docs.oracle.com/en/java/javase/25/docs/api/java.instrument/java/lang/instrument/Instrumentation.html#getObjectSize(java.lang.Object)). Code can rely on no size; capacity plans rely on measured sizes for the JVM and flags in production.

### Best practices and anti-patterns

- Estimate memory per object, not per field: header, fields, padding, and every boxed value as its own object, because the histogram counts objects, and the lab's measured `Long` field costs 40 bytes where a `long` field costs 8 inside a 24-byte object [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java).
- Use primitive fields and primitive arrays for large numeric data in hot caches, because each boxed element is an object with a header and a reference to it ([04 §10](04-java-collections-internals.md#10-choosing-a-collection-complexity-memory-and-workload); Ex08.2 redesigns such an entry).
- Keep `-Xmx` below 32 GB unless measurement shows a larger heap actually holds more, because above the limit every reference costs 8 bytes instead of 4 [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).
- Try `-XX:+UseCompactObjectHeaders` on Java 25 in a canary for heaps of many small objects, and keep it only if live data and CPU improve for your workload, because it is a product feature but off by default [Doc: JEP 519](https://openjdk.org/jeps/519) and its per-object saving is 0 or 8 bytes depending on the shape [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java).
- Remove `-XX:-UseCompressedClassPointers` and `-XX:+UseCompressedClassPointers` from start scripts, because the option is deprecated in Java 25, the `+` form is the default and the `-` form costs memory and disables compact headers [Doc: JDK 25 release notes, JDK-8350753](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8350753) [Lab: CompressedPointerFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/CompressedPointerFlagsTest.java).
- Do not reorder fields by hand to save bytes, because HotSpot already packs them by size whatever the declaration order [Src: HotSpot jdk-25-ga, fieldLayoutBuilder.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/fieldLayoutBuilder.cpp).
- **Security:** bound untrusted input by the object count it creates, not by its byte length, because a small payload can expand many times on the heap: a JSON array of numbers parsed into a `List<Long>` costs at least a 4-byte reference plus a 24-byte `Long` per element outside the small-value cache, in the lab's default layout [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java), while `1,` is two bytes of input.

### Misconceptions and traps

- *"An object's size is the sum of its fields."* It is the header, plus the fields, plus padding to 8 bytes, and a boxed field adds a whole object: `new Object()` with no fields takes 16 bytes by default [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). The myth comes from C structs, whose size is close to the sum of their members.
- *"A `boolean` takes one bit."* A `boolean` field or array element takes a byte in HotSpot; `boolean[]` is encoded as a byte array [Doc: JVMS 25 §2.3.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.3.4) [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). The idea comes from the value having two states; `BitSet` is the type that packs bits.
- *"Compressed oops limit the heap to 4 GB."* 32-bit offsets count 8-byte units, so they reach about 32 GB by default, and more with a larger `ObjectAlignmentInBytes` [Doc: Java 25 HotSpot VM Guide, Compressed Ordinary Object Pointer](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html) [Lab: CompressedPointerFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/CompressedPointerFlagsTest.java). The myth comes from 32-bit pointers on 32-bit JVMs, which do stop at 4 GB of address space.
- *"Compact object headers are on by default in Java 25."* They are a product feature in 25 but off by default; JEP 519 explicitly does not make them the default [Doc: JEP 519](https://openjdk.org/jeps/519), and the lab's child JVM reports `UseCompactObjectHeaders` false [Lab: CompressedPointerFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/CompressedPointerFlagsTest.java). The confusion comes from "no longer experimental" being read as "enabled", and from Java 27, where they are the default [Doc: JEP 534](https://openjdk.org/jeps/534).
- *"Compact headers save 4 bytes on every object."* They save 4 bytes of header, which the 8-byte padding turns into 8 bytes or nothing per object: an `Integer` stays at 16 [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). The "4 bytes per object" in the man page is an average over a heap [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).
- *"Fields are laid out in the order they are declared."* HotSpot sorts primitives from biggest to smallest and fills gaps [Src: HotSpot jdk-25-ga, fieldLayoutBuilder.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/fieldLayoutBuilder.cpp). Since the JVMS mandates no internal structure for objects [Doc: JVMS 25 §2.7](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.7), no program may depend on any order. The belief comes from C, where the standard keeps member order.

Questions that drill this section: [Q08.05](#q08-05), [Q08.06](#q08-06), [Q08.07](#q08-07); exercise [Ex08.2](#ex08-2).

## 3. Allocation: TLABs, escape analysis and scalar replacement
### The problem it solves

A team reviews a request handler that builds a few small objects per call: a `Point`, an `Optional`, a key record for a map lookup. A senior engineer asks for an object pool "because allocation is expensive in Java and every `new` takes a lock on the heap". The pool goes in, the code gets harder to read, and the latency does not move: it may even get worse, because pooled objects live long, get shared between threads and need their own synchronization. Two facts would have saved the work. In HotSpot, most `new` expressions are a pointer increment in memory that belongs to the calling thread alone. And when the JIT can prove a temporary object never leaves the compiled code, it does not allocate it at all. This section explains both, and why the second one is real but not something to build a design on.

### Mental model

Picture each thread with its own notepad torn off a shared pad. Writing a new note is just moving the pen down the page: no one else writes on this notepad, so no one has to wait. Only when the notepad is full does the thread go back to the shared pad, which others also use, for a fresh one. That notepad is a **thread-local allocation buffer (TLAB)**, and moving the pen is **bump-the-pointer** allocation.

The second idea happens before any note is written. If the JIT compiler can see that a note will be read only inside the code it is compiling, never handed to anyone else, never pinned to the wall, it keeps the values in its head (in registers or on the stack frame) and writes no note at all. That is **escape analysis** deciding the object does not escape, and **scalar replacement** replacing the object with its fields.

```mermaid
flowchart TD
    N["new Point(x, y)"] --> E{"C2-compiled code, and the object<br/>does not escape?"}
    E -- "yes" --> S["Scalar replacement:<br/>fields kept as values, no object"]
    E -- "no (interpreter, C1, or it escapes)" --> T{"Fits in the thread's TLAB?"}
    T -- "yes (common case)" --> B["Bump top by the object's size<br/>(no synchronization)"]
    T -- "no" --> W{"TLAB's free space small<br/>enough to discard?"}
    W -- "yes" --> R["Retire the TLAB, get a new one<br/>from the shared heap, allocate in it"]
    W -- "no" --> O["Allocate this object outside<br/>the TLAB, in the shared heap"]
    B --> Z["Zero the fields, write the header"]
    R --> Z
    O --> Z
```

What to notice: the expensive branches (anything that touches the shared heap) are the rare ones, and the cheapest branch of all, at the top, allocates nothing.

### How it actually works

**What the JVMS says: nothing.** The JVMS describes the heap as the area "from which memory for all class instances and arrays is allocated" and "assumes no particular type of automatic storage management system" [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3). TLABs, escape analysis and scalar replacement are HotSpot's answers to "how do we make that fast". Every statement below is HotSpot, JDK 25.

**The TLAB fast path.** A `ThreadLocalAllocBuffer` is "a descriptor for thread-local storage used by the threads for allocation", "thread-private at any time"; it holds a `_start`, a `_top` ("address after last allocation") and an `_end` [Src: HotSpot jdk-25-ga, threadLocalAllocBuffer.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/threadLocalAllocBuffer.hpp). Allocating in it is the whole of `ThreadLocalAllocBuffer::allocate`: if `end - top` is at least the object's size, set `top = top + size` and return the old `top`; otherwise return null [Src: HotSpot jdk-25-ga, threadLocalAllocBuffer.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/threadLocalAllocBuffer.inline.hpp). There is no lock and no atomic instruction, because no other thread allocates in that buffer. TLABs are on by default (`-XX:+UseTLAB`, "enabled by default") [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java), and in the lab a child JVM reports `UseTLAB` true with origin `default` [Lab: TlabFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/TlabFlagsTest.java).

**The slow path.** When the object does not fit, HotSpot's `MemAllocator::mem_allocate` goes through three steps in order [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp):

1. Try the TLAB (the fast path above).
2. If the TLAB's remaining free space is larger than its *refill waste limit*, keep the TLAB ("the amount free in the tlab is too large to discard") and fall through to step 3. Otherwise retire it, ask the collector for a new TLAB ("Any size between minimal and new_tlab_size is accepted") and allocate the object at its start.
3. Allocate the object outside any TLAB, directly in the shared heap through the collector's `mem_allocate`.

The waste limit starts at the TLAB's desired size divided by `TLABRefillWasteFraction` [Src: HotSpot jdk-25-ga, threadLocalAllocBuffer.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/threadLocalAllocBuffer.cpp), whose default is 64, described as "Maximum TLAB waste at a refill (internal fragmentation)" [Src: HotSpot jdk-25-ga, tlab_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/tlab_globals.hpp). So a large array that does not fit a mostly empty TLAB goes to the shared heap, while a small object that does not fit a nearly full one triggers a refill. TLAB sizes adapt per thread (`ResizeTLAB`, on by default; `TLABSize` 0 means "set ergonomically") [Src: HotSpot jdk-25-ga, tlab_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/tlab_globals.hpp), which is why tuning them by hand is rarely needed.

**Zeroing and the header.** Wherever the memory came from, HotSpot then clears the object's body and writes its header: `mem_clear` fills the words after the header with zeros, and `finish` writes the mark word and, with a release store, the class pointer (or, with compact object headers, the mark word that carries the class) so that a concurrent collector never sees a half-built object [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp). The zeroing is what gives fields their default values (JLS §4.12.5, [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)), and the header is the one [§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers) took apart. Allocation cost is therefore roughly proportional to the object's size, not a fixed toll per `new`.

**Escape analysis in C2.** HotSpot's optimizing JIT compiler, C2 (the "server compiler"), runs escape analysis on each method it compiles: it can "analyze the scope of a new object's uses and decide whether to allocate the object on the Java heap", and it has been enabled by default since Java SE 6u23 [Doc: Java 25 HotSpot VM Guide, Escape Analysis](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html). It classifies every allocation in the compiled code into one of three states [Src: HotSpot jdk-25-ga, escape.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/escape.hpp):

| State | Meaning (escape.hpp) | What C2 may do |
|---|---|---|
| `NoEscape` | "does not escape method or thread and it is not passed to call. It could be replaced with scalar." | remove the allocation (scalar replacement) and its locks |
| `ArgEscape` | "does not escape method or thread but it is passed as argument to call or referenced by argument" | keep the allocation, remove its locks |
| `GlobalEscape` | "escapes the method or thread" | nothing |

The Oracle guide gives the examples of `GlobalEscape`: an object "stored in a static field, stored in a field of an escaped object, or returned as the result of the current method". It also states the uses: after escape analysis, C2 "eliminates the scalar replaceable object allocations and the associated locks", "also eliminates locks for objects that do not globally escape", and "does not replace a heap allocation with a stack allocation for objects that do not globally escape" [Doc: Java 25 HotSpot VM Guide, Escape Analysis](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html). So HotSpot has two of the three classic uses of escape analysis, scalar replacement and lock elision, and not the third, stack allocation. The flags are C2 product flags, all true by default: `DoEscapeAnalysis` ("Perform escape analysis"), `EliminateAllocations` ("Use escape analysis to eliminate allocations") and `EliminateLocks` [Src: HotSpot jdk-25-ga, c2_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/c2_globals.hpp) [Lab: TlabFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/TlabFlagsTest.java).

**Scalar replacement, measured.** In the lab, a loop that creates a `Point(long x, long y)` per iteration and only reads its fields allocates 0 bytes per iteration once C2 has compiled it. The same loop allocates 32 bytes per iteration, one whole `Point` ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)'s 12-byte header plus 16 bytes of fields, padded), with `-XX:-DoEscapeAnalysis`, when the JVM runs only C1 (`-XX:TieredStopAtLevel=1`), which does not do this optimization, and in the interpreter alone (`-Xint`) [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). The measurement uses `com.sun.management.ThreadMXBean.getCurrentThreadAllocatedBytes`, which "returns an approximation of the total amount of memory, in bytes, allocated in heap memory for the current thread" [Doc: Java 25 API, com.sun.management.ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.management/com/sun/management/ThreadMXBean.html#getCurrentThreadAllocatedBytes()). The values were exactly 0 and 32 in 8 runs out of 8 on 2026-12-03 (JDK 25.0.5.1, Linux/x64, 4 CPUs); the test asserts the wider invariant "under 16" and "at least 28".

**What defeats it.** Escape analysis works on one compiled method *after inlining*, so whatever the compiler cannot see makes the object escape:

- **Storing it where others can read it.** A `Point` written to a static field before its fields are read is `GlobalEscape`: in the lab it costs 32 bytes per iteration with escape analysis on [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). Adding it to a collection, a field of a long-lived object or a log event that is queued does the same.
- **Passing it to a call that is not inlined.** When `sumOf(point)` is inlined, the object is local again and the lab loop allocates nothing; with `-XX:CompileCommand=dontinline,...::sumOf` the call stays a real call, the object is an argument (`ArgEscape`) and every `Point` is allocated [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). Inlining decisions (method size, call-site profile, megamorphic calls) are [10](10-jvm-performance-and-troubleshooting.md)'s subject; here it is enough that they decide escape.
- **Not being compiled by C2 yet.** The interpreter and C1 allocate every object [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java), so a cold or rarely run path allocates no matter how local its objects are.

**Deoptimization brings objects back.** Compiled code can be thrown away while it runs (deoptimized), for example when an assumption the JIT made stops holding. The interpreter then needs real objects, so HotSpot re-creates the eliminated ones: "the actual reallocation of previously eliminated objects occurs in realloc_objects" [Src: HotSpot jdk-25-ga, deoptimization.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/deoptimization.cpp). Program behavior is unchanged; only the cost moves. When and why code deoptimizes is [10](10-jvm-performance-and-troubleshooting.md)'s.

### Code

The approach: measure the bytes one thread allocates per loop iteration, in a child JVM per setting, after a warm-up long enough for C2 to compile the loop, and compare loops that differ only in where their temporary object goes.

1. Write three loops that each create one `Point` per iteration: one only reads its fields, one also stores it in a static field, one passes it to a small method.
2. Run each loop 50 times one million iterations to warm it up, then read `getCurrentThreadAllocatedBytes` before and after one more run and divide by the iteration count.
3. Return a checksum of the loop's results and print it, so the JIT cannot discard the loops as dead code.
4. Start a child JVM per case: default flags, `-XX:-DoEscapeAnalysis`, `-XX:TieredStopAtLevel=1`, `-Xint`, and a `dontinline` compile command for the callee.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/s03/LoopShape.java
    private static long nonEscaping(int iterations) {
        long total = 0;
        for (int i = 0; i < iterations; i++) {
            Point point = new Point(i, i + 1L);
            total += point.sum();
        }
        return total;
    }

    private static long storedInStaticField(int iterations) {
        long total = 0;
        for (int i = 0; i < iterations; i++) {
            Point point = new Point(i, i + 1L);
            lastPublished = point;
            total += point.sum();
        }
        return total;
    }
```

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/s03/AllocationMeter.java
    public static Measurement measure(LoopShape shape, int iterations, int warmUpRounds) {
        long checksum = 0;
        for (int round = 0; round < warmUpRounds; round++) {
            checksum += shape.run(iterations);
        }
        long before = THREADS.getCurrentThreadAllocatedBytes();
        checksum += shape.run(iterations);
        long after = THREADS.getCurrentThreadAllocatedBytes();
        return new Measurement((double) (after - before) / iterations, checksum);
    }
```

| Loop (JDK 25.0.5.1, Linux/x64) | Default | `-XX:-DoEscapeAnalysis` | `-XX:TieredStopAtLevel=1` | `-Xint` | callee not inlined |
|---|---|---|---|---|---|
| `Point` only read | 0 | 32 | 32 | 32 | n/a |
| `Point` stored in a static field | 32 | n/a | n/a | n/a | n/a |
| `Point` passed to `sumOf` | 0 | n/a | n/a | n/a | 32 |

Bytes per iteration, one measurement per child JVM after warm-up [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). These are observations of one JIT on one machine; the test asserts only that each allocating case costs at least 28 bytes and each optimized case less than 16.

To see the TLAB machinery of a running JVM, log its per-collection TLAB summary:

```bash
java -Xlog:gc+tlab=debug -jar app.jar
# [0.104s][debug][gc,tlab] GC(1) TLAB totals: thrds: 1  refills: 196 max: 196 slow allocs: 0 max 0 waste:  0.1% ...
```

In the lab, each line reports the threads, the TLAB refills, the slow (outside-TLAB) allocations and the waste since the last collection [Lab: TlabFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/TlabFlagsTest.java).

### Failure modes and operations

- **A benchmark that "proves" allocation is free.** A microbenchmark whose objects never escape measures scalar replacement, not allocation: the lab's non-escaping loop allocates 0 bytes per iteration after warm-up [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). In production the same object may be stored, logged or passed to a method that is not inlined, and then it is allocated. Measure allocation on the real call path, with allocated bytes per request, and benchmark with a harness that controls warm-up and dead-code elimination (JMH, [10](10-jvm-performance-and-troubleshooting.md)).
- **A small refactor that raises the allocation rate.** Storing a temporary in a field "for logging", publishing it to a queue, or splitting a method so the call is no longer inlined turns a removed allocation into a real one; in the lab the same loop goes from 0 to 32 bytes per iteration when the `Point` is stored in a static field or its callee is not inlined [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). Nothing fails; the young generation fills faster and collections run more often ([09](09-jvm-garbage-collection.md)). Watch allocated bytes per request (`getThreadAllocatedBytes`, or JFR allocation profiling in [10](10-jvm-performance-and-troubleshooting.md)) across releases, not only CPU and latency.
- **Under load,** allocation fast paths do not contend, because each thread bumps its own TLAB [Src: HotSpot jdk-25-ga, threadLocalAllocBuffer.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/threadLocalAllocBuffer.inline.hpp); what grows with load is the allocation rate, which the collector must keep up with. With `-Xlog:gc+tlab=debug` [Lab: TlabFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/TlabFlagsTest.java), `slow allocs` counts objects allocated outside the TLAB because they did not fit a TLAB with too much free space to discard (typically large arrays), and `waste` the TLAB space given up at refills [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp); a rising `slow allocs` count points at large allocations on a hot path.
- **Start-up and cold paths.** Escape analysis exists only in C2-compiled code, so the first seconds of a process and rarely executed paths allocate every object; with C1 only or with `-Xint`, the lab loop allocates every `Point` [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). Allocation measured during warm-up overstates the steady state, and the reverse holds for short-lived processes (batch jobs, functions, CLI tools).
- **Deployment.** Changing the JIT changes this behavior: a flag such as `-XX:TieredStopAtLevel=1` (sometimes added to speed up start-up) removes C2 and with it scalar replacement [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). Check the final flags of the production JVM with `-XX:+PrintFlagsFinal` ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)) before reasoning about its allocation.

> [!NOTE]
> **Framework vs language** (here: the JVMS vs HotSpot). The JLS and the JVMS say that `new` creates an object on the heap with default field values ([Doc: JLS §4.12.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-4.html#jls-4.12.5), [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3)) and nothing about how fast or where in the heap. TLABs, the refill policy, escape analysis, scalar replacement and lock elision are HotSpot implementation choices [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp) [Doc: Java 25 HotSpot VM Guide, Escape Analysis](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html), invisible to a correct program: an object that was scalar-replaced behaves exactly as if it had been allocated, and is re-created if the code deoptimizes. Another JVM, or HotSpot with other flags, may allocate more or less; code must never depend on either.

### Best practices and anti-patterns

- Write small, short-lived objects (value records, iterators, builders, `Optional`) where they make the code clearer, because their allocation is a thread-local pointer bump [Src: HotSpot jdk-25-ga, threadLocalAllocBuffer.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/threadLocalAllocBuffer.inline.hpp) and C2 may remove it entirely [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java).
- Do not pool cheap objects, because a pool turns short-lived objects into long-lived shared ones that need synchronization and defeat escape analysis by escaping into the pool; pool only what is expensive to create, such as connections ([22](22-jdbc-and-connection-pooling.md)) and threads.
- Do not design a hot path that is only fast if escape analysis succeeds, because it depends on C2, on warm-up and on inlining decisions [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java); where allocation truly matters, reuse a buffer you own or use primitive arrays ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)), and confirm with a measurement.
- Measure allocation in bytes per request or per operation with `getThreadAllocatedBytes` or a profiler, because the allocation rate, not the count of `new` in the source, is what the collector pays for [Doc: Java 25 API, com.sun.management.ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.management/com/sun/management/ThreadMXBean.html#getCurrentThreadAllocatedBytes()).
- Leave `UseTLAB`, `TLABSize`, `DoEscapeAnalysis` and `EliminateAllocations` at their defaults, because TLABs resize per thread ergonomically [Src: HotSpot jdk-25-ga, tlab_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/tlab_globals.hpp) and turning escape analysis off only adds allocation [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java); use `-XX:-DoEscapeAnalysis` only as a diagnostic, to see how much a path depends on it.
- **Security:** size limits on untrusted input must not count on escape analysis, because it is skipped in the interpreter and C1 and when objects escape: an attacker can drive cold code paths whose temporaries are all allocated [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java), so bound the work per request ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)'s object-count rule) rather than relying on the JIT to remove it.

### Misconceptions and traps

- *"Every `new` takes a global lock on the heap."* The common case is a bump of `top` inside the thread's own TLAB, with no lock and no atomic instruction; only a refill or an allocation outside the TLAB touches the shared heap [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp). The belief comes from picturing the heap as one shared structure that every thread updates directly.
- *"Java allocates objects on the stack, like C++, when they do not escape."* HotSpot "does not replace a heap allocation with a stack allocation"; it removes the object and keeps its fields as scalar values (scalar replacement) [Doc: Java 25 HotSpot VM Guide, Escape Analysis](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html). The myth comes from C++ locals that live in the frame, and from descriptions of escape analysis that call scalar replacement "stack allocation".
- *"Escape analysis means local objects are free."* Only in C2-compiled code, after warm-up, and only when the object stays inside the compiled code after inlining; the interpreter and C1 allocate it [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). It comes from microbenchmarks that measure the steady state of one tiny loop.
- *"Object pooling is faster than allocation."* For small objects, allocation is a pointer bump [Src: HotSpot jdk-25-ga, threadLocalAllocBuffer.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/threadLocalAllocBuffer.inline.hpp) and the object may not be allocated at all; a pool adds synchronization and keeps objects alive. Pools pay off for resources whose creation is expensive, like database connections ([22](22-jdbc-and-connection-pooling.md)); the myth generalizes that case to every object.
- *"Allocation costs the same whatever the size."* Each object's memory is zeroed and its header written [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp), so cost grows with size, and objects that do not fit the TLAB take the slow path. The idea comes from thinking only of the pointer bump.

Questions that drill this section: [Q08.08](#q08-08), [Q08.09](#q08-09); exercise [Ex08.2](#ex08-2).

## 4. Class loading, linking and initialization
<!-- TASK: SEC-M08-04 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M08-04 -->

## 5. Class loaders: delegation, identity, custom loaders and leaks
<!-- TASK: SEC-M08-05 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M08-05 -->

## 6. Bytecode basics: `javap`, the constant pool and the invoke instructions
<!-- TASK: SEC-M08-06 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M08-06 -->

## 7. Reflection, `MethodHandle`s and their cost
<!-- TASK: SEC-M08-07 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M08-07 -->

## 8. Native code and memory: JNI and the Foreign Function & Memory API
<!-- TASK: SEC-M08-08 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M08-08 -->

## Summary
<!-- TASK: CLOSE-M08 -->
<!-- /TASK: CLOSE-M08 -->

## Question bank

<!-- TASK: QB-M08-01 -->
<a id="q08-01"></a>
### Q08.01 · Concept · The JVM's run-time data areas: which are per thread, which are shared, and what lives in each

<a id="q08-02"></a>
### Q08.02 · Difference · Stack vs heap: where locals, parameters, objects, fields and static fields live, and how long each lives

<a id="q08-03"></a>
### Q08.03 · Difference · PermGen vs Metaspace: what moved where in Java 7 and 8, why, and what can still run out

<a id="q08-04"></a>
### Q08.04 · Concept · Beyond the heap: the native memory a JVM process uses, and the flag that bounds each area

<a id="q08-05"></a>
### Q08.05 · Concept · What is in an object header (mark word, class pointer), what it is used for, and what compact object headers change

<a id="q08-06"></a>
### Q08.06 · Output · How many bytes do `new Object()`, a `Long`, an `int[3]` and a record of two `int`s take, with and without compact object headers?

<a id="q08-07"></a>
### Q08.07 · Trade-off · Compressed oops and compact object headers: what each saves, what each costs, and the heap size where compressed oops switch off
<!-- /TASK: QB-M08-01 -->

<!-- TASK: QB-M08-02 -->
<a id="q08-08"></a>
### Q08.08 · Concept · How `new` allocates in HotSpot: TLABs, bump-the-pointer, and the slow path

<a id="q08-09"></a>
### Q08.09 · Concept · Escape analysis and scalar replacement: what the JIT can remove, what defeats it, and why you cannot design around it

<a id="q08-10"></a>
### Q08.10 · Concept · Loading, linking and initialization: what happens in each phase, and which error each phase throws

<a id="q08-11"></a>
### Q08.11 · Output · Which of these lines initializes `Config`: a constant, an array, a class literal, `Class.forName` with `false`, a subclass's inherited static field, a static method call?

<a id="q08-12"></a>
### Q08.12 · Design · A lazily created, thread-safe singleton: the holder idiom and why the JVM makes it safe, vs an enum and an eager field

<a id="q08-13"></a>
### Q08.13 · Production scenario · A service hangs at start-up on bigger machines; the thread dump shows two threads inside static initializers
<!-- /TASK: QB-M08-02 -->

<!-- TASK: QB-M08-03 -->
<a id="q08-14"></a>
### Q08.14 · Concept · Bootstrap, platform and application loaders: parent delegation, why `String.class.getClassLoader()` is `null`, and what Java 9 changed

<a id="q08-15"></a>
### Q08.15 · Concept · The classpath: what an entry is, `-cp` vs `CLASSPATH`, separators and wildcards, and how it relates to the module path

<a id="q08-16"></a>
### Q08.16 · Output · The same class bytes loaded by two loaders: what do `==` on the `Class` objects, `isInstance` and a cast do?

<a id="q08-17"></a>
### Q08.17 · Design · Write a plugin class loader: `findClass` vs `loadClass`, child-first with parent-first exceptions, and what `defineClass` refuses

<a id="q08-18"></a>
### Q08.18 · Production scenario · Metaspace grows after every hot redeploy until `OutOfMemoryError: Metaspace`

<a id="q08-19"></a>
### Q08.19 · Bug hunt · A plugin's `ServiceLoader` finds no implementations, but only when called from a framework thread
<!-- /TASK: QB-M08-03 -->

<!-- TASK: QB-M08-04 -->
<a id="q08-20"></a>
### Q08.20 · Concept · Reading `javap -c -v`: the constant pool, descriptors, the operand stack and local variable slots

<a id="q08-21"></a>
### Q08.21 · Difference · Output · `invokestatic`, `invokespecial`, `invokevirtual`, `invokeinterface` and `invokedynamic`: which instruction does each call in this class compile to?

<a id="q08-22"></a>
### Q08.22 · Concept · The `Class` object and reflection: what you can discover and do at run time, and what modules and access checks still forbid

<a id="q08-23"></a>
### Q08.23 · Trade-off · Reflection vs `MethodHandle` vs generated code: access model, typing, cost and when each fits

<a id="q08-24"></a>
### Q08.24 · Production scenario · A generic reflective mapper dominates CPU profiles after traffic grows

<a id="q08-25"></a>
### Q08.25 · Concept · JNI and `native` methods: how a native method is bound, what it costs, and what can go wrong

<a id="q08-26"></a>
### Q08.26 · Difference · JNI vs the Foreign Function & Memory API: `Linker`, `MemorySegment`, `Arena`, and restricted native access
<!-- /TASK: QB-M08-04 -->

## Hands-on exercises

<!-- TASK: EX-M08-01 -->
<a id="ex08-1"></a>
### Exercise 08.1 · A plugin host with isolated, unloadable plugin loaders
<!-- /TASK: EX-M08-01 -->

<!-- TASK: EX-M08-02 -->
<a id="ex08-2"></a>
### Exercise 08.2 · Shrink a hot cache entry
<!-- /TASK: EX-M08-02 -->

<!-- TASK: EX-M08-03 -->
<a id="ex08-3"></a>
### Exercise 08.3 · A property copier: reflection, then method handles
<!-- /TASK: EX-M08-03 -->

## Check your understanding
<!-- TASK: CLOSE-M08 -->
<!-- /TASK: CLOSE-M08 -->

## Connections
<!-- TASK: CLOSE-M08 -->
<!-- /TASK: CLOSE-M08 -->
