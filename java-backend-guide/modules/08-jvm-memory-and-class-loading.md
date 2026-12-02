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
<!-- TASK: SEC-M08-02 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M08-02 -->

## 3. Allocation: TLABs, escape analysis and scalar replacement
<!-- TASK: SEC-M08-03 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M08-03 -->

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
