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

Picture a workshop. The **heap** is the shared warehouse where every object is stored, and a cleaner (the garbage collector, [09 § 1](09-jvm-garbage-collection.md#1-reachability-gc-roots-and-what-a-collector-guarantees)) removes what nobody can reach any more. Each worker (thread) has a private **stack** of notepads: one notepad (a **frame**) per method call in progress, holding that call's local variables and its scratch values, torn off and thrown away when the call returns. The notepad never holds an object, only a variable's value: a number, or a reference that points into the warehouse. The building also has an office for blueprints (class metadata, in HotSpot's **Metaspace**), a machine shop for compiled code (the **code cache**), and a back room of other native memory the JVM and libraries take for themselves. `-Xmx` sets the size of the warehouse, and nothing else.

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

**How long things live, and the roots.** An object stays alive while it is reachable, which the JLS defines as able to "be accessed in any potential continuing computation from any live thread" [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). A collector therefore starts from the references it knows are live, the **GC roots**: the references in the frames of every live thread, the static fields of loaded classes (a class's statics live as long as the class, and a class "may be unloaded if and only if its defining class loader may be reclaimed" [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7), [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)), and the objects native code holds through JNI, which the JVM "must keep track of ... so that these objects are not freed by the garbage collector" [Doc: JNI specification 25, Global and Local References](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#global-and-local-references). Anything that no chain of references from a root reaches can be reclaimed. How collectors trace from the roots, and the reference types that weaken a link, are the subject of [09 § 1](09-jvm-garbage-collection.md#1-reachability-gc-roots-and-what-a-collector-guarantees) and [09 § 7](09-jvm-garbage-collection.md#7-reference-types-cleaner-and-the-end-of-finalization); reading the chain from a root to a leaked object in a heap dump is [10 § 8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s.

**How HotSpot places the method area: Metaspace.** The JVMS says the method area is "logically part of the heap" but "does not mandate the location of the method area or the policies used to manage compiled code" [Doc: JVMS 25 §2.5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.4). Up to Java 7, HotSpot kept class metadata, interned strings and class static variables in the **permanent generation** (PermGen), a fixed-size part of the Java heap bounded by `-XX:MaxPermSize`. JEP 122 removed it in Java 8: class metadata moved to native memory, and "interned Strings and class statics" moved to the Java heap, so that metadata allocation "would be limited by the amount of available native memory rather than fixed by the value of `-XX:MaxPermSize`" [Doc: JEP 122](https://openjdk.org/jeps/122). The native area is called **Metaspace**. HotSpot allocates it in blocks, each associated with one class loader, and allocates and frees that native memory itself [Doc: JEP 122](https://openjdk.org/jeps/122); Java 16's Elastic Metaspace returns unused Metaspace to the operating system "more promptly" [Doc: JEP 387](https://openjdk.org/jeps/387). With compressed class pointers ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)), the class structures that objects point to live in a separate reserved region, the **compressed class space**, which JEP 387 keeps [Doc: JEP 387](https://openjdk.org/jeps/387); the lab's child JVM reports `CompressedClassSpaceSize` = 1073741824 (1 GiB) by default on JDK 25 [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java). When an allocation fails, HotSpot reports which of the two ran out: the `OutOfMemoryError` message names "Compressed class space" or "Metaspace" [Src: HotSpot jdk-25-ga, metaspace.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/metaspace.cpp). `-XX:MaxMetaspaceSize` sets "the maximum amount of native memory that can be allocated for class metadata. By default, the size isn't limited" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java); in the lab its default prints as 18446744073709551615, the largest unsigned 64-bit number [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java). Static fields now sit in the heap inside the class's `java.lang.Class` object: HotSpot's `InstanceMirrorKlass` describes `java.lang.Class` instances as special "because they contain the static fields of the class in addition to the normal fields of Class" [Src: HotSpot jdk-25-ga, instanceMirrorKlass.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceMirrorKlass.hpp). Where the string pool lives, and why interning changed after the move, is [06 §6](06-java-exceptions-strings-io.md#6-strings-the-pool-compact-strings-concatenation-and-the-string-api) and [Q06.16](06-java-exceptions-strings-io.md#q06-16).

**The code cache.** The JIT (just-in-time) compilers, which turn hot bytecode into machine code while the program runs ([10 § 1](10-jvm-performance-and-troubleshooting.md#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)) put compiled machine code in the code cache, in native memory. Since Java 9 it is divided into segments for "non-method, profiled, and non-profiled code" [Doc: JEP 197](https://openjdk.org/jeps/197). `-XX:ReservedCodeCacheSize` is "the maximum code cache size ... for JIT-compiled code": 240 MB by default, 48 MB with tiered compilation disabled, and segmentation is on by default when tiered compilation is on and the reservation is at least 240 MB [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java). The lab confirms both sizes, read in whole MiB, with segmentation on under tiered compilation and off without it [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java).

**What the JVM reports about itself.** The memory pools of `java.lang.management` name the areas directly. In the lab's test JVM the non-heap pools are `Metaspace` (with no maximum, reported as -1), `Compressed Class Space`, `CodeHeap 'non-nmethods'`, `CodeHeap 'profiled nmethods'` and `CodeHeap 'non-profiled nmethods'`; the heap pools depend on the collector; and the NIO buffer pools `direct` and `mapped` are reported apart from both [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java). `MemoryPoolMXBean.getUsage().getMax()` returns -1 "if the maximum memory size is undefined" [Doc: Java 25 API, MemoryUsage](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/MemoryUsage.html).

**Thread stacks and the rest of native memory.** Every platform thread reserves a JVM stack. `-Xss` and `-XX:ThreadStackSize` set its size; the default "depends on the platform", for example 1024 KB on Linux/x64 and macOS/x64 and 2048 KB on Linux/Aarch64 and macOS/Aarch64 [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java) [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). In the lab on Linux/x64, `ThreadStackSize` prints 1024 by default and 512 under `-Xss512k` [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java). If a thread needs more stack than permitted, the JVM throws `StackOverflowError`; if memory for a new thread's stack cannot be found, `OutOfMemoryError` [Doc: JVMS 25 §2.5.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.2) (the errors themselves are [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors)). Virtual threads are different: "the stacks of virtual threads are stored in Java's garbage-collected heap as stack chunk objects" [Doc: JEP 444](https://openjdk.org/jeps/444), which is part of why a JVM can run millions of them ([14](14-concurrency-virtual-threads.md)). Direct `ByteBuffer`s live outside the heap; `-XX:MaxDirectMemorySize` bounds them, and "if not set, ... the JVM chooses the size for NIO direct-buffer allocations automatically" [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). The garbage collector's own data structures, the JIT compilers' working memory, symbol tables and memory that native libraries allocate ([§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)) complete the picture; Native Memory Tracking (`-XX:NativeMemoryTracking`) breaks the total down by area and is [10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s tool [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).

| Area | Per thread or shared | Holds | Bounded by (HotSpot, JDK 25) | When it runs out |
|---|---|---|---|---|
| pc register | per thread | address of the current instruction | (fixed) | never |
| JVM stack | per platform thread | frames: locals, operand stack | `-Xss` / `-XX:ThreadStackSize` (1024 KB on Linux/x64) | `StackOverflowError`; `OutOfMemoryError` creating a thread |
| Native method stack | per thread | C frames of native code | implementation-defined | `StackOverflowError`; `OutOfMemoryError` creating a thread |
| Heap | shared | all objects and arrays, static fields (in `Class` objects), interned strings | `-Xmx` | `OutOfMemoryError: Java heap space` ([06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors)) |
| Metaspace | shared | class metadata, per class loader | `-XX:MaxMetaspaceSize` (unlimited by default) | `OutOfMemoryError: Metaspace` |
| Compressed class space | shared | class structures referenced from object headers | `-XX:CompressedClassSpaceSize` (1 GiB by default) | `OutOfMemoryError: Compressed class space` |
| Code cache | shared | JIT-compiled code | `-XX:ReservedCodeCacheSize` (240 MB tiered, 48 MB without) | diagnosed in [10 § 1](10-jvm-performance-and-troubleshooting.md#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation) |
| Direct buffers | shared | `ByteBuffer.allocateDirect` memory | `-XX:MaxDirectMemorySize` (chosen by the JVM when unset) | `OutOfMemoryError: Direct buffer memory` |

The table's flags and defaults come from the sources and lab tests cited in the paragraphs above [Doc: JVMS 25 §2.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5) [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java). The `OutOfMemoryError` messages are listed in [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors) and diagnosed in [10 § 9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means); the native-stack row stays qualitative because the JVMS leaves it to the implementation [Doc: JVMS 25 §2.5.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.6).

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

- **The container is killed while the heap looks healthy.** The kernel counts the whole process: heap, Metaspace, code cache, one stack per platform thread, direct buffers, GC structures and native libraries. `-Xmx` set close to the container limit leaves no room for the rest. The evidence is an exit with no Java error and a heap graph far below the limit; the breakdown comes from Native Memory Tracking. Sizing heap against the container and reading NMT is [10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s; this section supplies the list of areas [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).
- **`OutOfMemoryError: Metaspace`.** Metaspace is unlimited by default [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java), so it either fills native memory slowly or hits a `MaxMetaspaceSize` someone set. Steady growth after each redeploy is a class-loader leak ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks), [Q08.18](#q08-18)); steady growth under constant load is classes generated without bound (proxies, scripts, lambdas in generated code). The `Metaspace` pool's used value over time, or class counts from `-Xlog:class+load` and `-Xlog:class+unload`, tell the two apart.
- **`StackOverflowError` that appears only in one environment.** The stack limit is per platform and per flag: 1024 KB on Linux/x64, 2048 KB on Linux/Aarch64 by default [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java), so deep recursion that passes on an ARM laptop can overflow on an x64 server. Raising `-Xss` raises the reservation of every platform thread; removing unbounded recursion is the real fix ([06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors)).
- **Thousands of platform threads.** Each one reserves a stack (1024 KB on Linux/x64 by default), so a pool of 2,000 threads asks for about 2 GB of stacks before any request runs. When the operating system refuses a new thread, the JVM throws `OutOfMemoryError` [Doc: JVMS 25 §2.5.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.2). Bounded pools ([13 § 5](13-concurrency-executors-and-completablefuture.md#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)) and virtual threads, whose stacks are heap objects [Doc: JEP 444](https://openjdk.org/jeps/444), are the two ways out.
- **Under load,** the heap's used value rises and falls with allocation and collection [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3), while Metaspace grows with class loading and the code cache with compilation, not with each request [Doc: JEP 122](https://openjdk.org/jeps/122) [Doc: JEP 197](https://openjdk.org/jeps/197). A non-heap area that keeps growing at steady traffic is therefore the signal worth an alert; the pools listed by `JvmMemoryAreas` are the series to watch [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java).

> [!IMPORTANT]
> **Production scenario: the upgrade that would not start.** *As the interviewer frames it:* "We moved a service from Java 8 to Java 17. The build is green, the container image builds, but the pod crash-loops before the application logs a single line. The Java 8 version ran on the same start script for six years."
> **Reasoning.** A JVM that dies before `main` points at the command line, not the code: the container log shows `Unrecognized VM option 'MaxPermSize=256m'` and `Error: Could not create the Java Virtual Machine.` [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java). The flag's history explains the six quiet years: JDK 8 removed PermGen and ignored `-XX:PermSize` and `-XX:MaxPermSize` with a warning, "ignoring option MaxPermSize=...; support was removed in 8.0" [Doc: JDK 8 compatibility guide](https://www.oracle.com/java/technologies/javase/8-compatibility-guide.html); JDK 16 still accepted them as obsolete options, "accepted but ignored, and a warning is issued" [Doc: java 16 man page, obsolete options](https://docs.oracle.com/en/java/javase/16/docs/specs/man/java.html#obsolete-java-options); JDK 17 removed them, and "using them results in an error" [Doc: java 17 man page, removed options](https://docs.oracle.com/en/java/javase/17/docs/specs/man/java.html#removed-java-options). The fix is to delete the flags and, only if the team needs a cap, set `-XX:MaxMetaspaceSize` from the `Metaspace` pool's measured use, since the JDK 17 man page names `MaxMetaspaceSize` and `MetaspaceSize` as the options that superseded them. Prevention: run a check like `JvmOptionsCheck` over every start script and Helm values file in the upgrade pull request, and start the new JDK with the production flags in CI, because the warning Java 8 printed for years was in a log nobody read [Lab: JvmOptionsCheckTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/JvmOptionsCheckTest.java).

> [!NOTE]
> **Version notes.** Java 8: PermGen removed; class metadata in native Metaspace, interned strings and class statics on the heap; `-XX:PermSize`/`-XX:MaxPermSize` ignored with a warning [Doc: JEP 122](https://openjdk.org/jeps/122) [Doc: JDK 8 compatibility guide](https://www.oracle.com/java/technologies/javase/8-compatibility-guide.html). Java 9: segmented code cache [Final since Java 9, JEP 197] [Doc: JEP 197](https://openjdk.org/jeps/197). Java 16: Elastic Metaspace returns unused Metaspace sooner [Final since Java 16, JEP 387] [Doc: JEP 387](https://openjdk.org/jeps/387). Java 17: `-XX:PermSize` and `-XX:MaxPermSize` are removed options and stop the JVM [Doc: java 17 man page, removed options](https://docs.oracle.com/en/java/javase/17/docs/specs/man/java.html#removed-java-options). Java 21: virtual threads keep their stacks on the heap [Final since Java 21, JEP 444] [Doc: JEP 444](https://openjdk.org/jeps/444).

> [!NOTE]
> **Framework vs language.** Here, the JVMS vs HotSpot. The JVMS fixes *which* areas exist and what each holds: per-thread pc register, JVM stack and native method stack; a shared heap, method area and per-class run-time constant pools [Doc: JVMS 25 §2.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5). It leaves *where* and *how* to the implementation: the method area is "logically part of the heap", but its location and management are not mandated [Doc: JVMS 25 §2.5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.4), and frames "may be heap allocated" [Doc: JVMS 25 §2.5.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.2). Metaspace, the compressed class space, the segmented code cache and every flag in this section's table are HotSpot's, the JVM of OpenJDK and of most vendor builds; another JVM may name and bound them differently.

### Best practices and anti-patterns

- Budget a container's memory as heap plus non-heap, and leave the non-heap share explicit, because Metaspace, the code cache, thread stacks and direct buffers are all outside `-Xmx` (this section's table; the sizing method is [10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s).
- Export the non-heap pools and the buffer pools next to the heap in metrics, because a leak in Metaspace or direct memory never shows on a heap graph [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java).
- Set `-XX:MaxMetaspaceSize` only from measured use plus headroom, if at all, because the default is unlimited and a low cap turns ordinary class loading into `OutOfMemoryError: Metaspace` [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). A cap is still useful as a tripwire in services that generate classes, where unbounded growth is a bug you want to surface.
- Treat `-Xss` as a per-thread multiplier, not a fix for recursion, because it changes the reservation of every platform thread [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java).
- Remove `-XX:PermSize` and `-XX:MaxPermSize` from every start script, and start CI with the production flags on the target JDK, because since JDK 17 the JVM refuses to start with them [Doc: java 17 man page, removed options](https://docs.oracle.com/en/java/javase/17/docs/specs/man/java.html#removed-java-options) [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java).
- Do not set flags because a blog post did: read the final value with `-XX:+PrintFlagsFinal` on the JDK you run, because defaults differ per platform and per release (this section's lab values are for JDK 25.0.5.1 on Linux/x64).
- **Security:** treat heap dumps and core files as secrets, because a heap dump is "a HPROF format dump of the Java heap" [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html), and the heap holds every live object: tokens, passwords in `String`s, personal data in caches. Store them where access is controlled and delete them after analysis ([10 § 8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)).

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

**The header: mark word and class word.** HotSpot stores per-object metadata in a header that serves four subsystems: garbage collection (forwarding pointers and the object's age), the type system (the object's class, used for method dispatch, casts and reflection), locking, and the identity hash code once it has been computed. The header is a **mark word** "the size of a machine address" (8 bytes on 64-bit) followed by a **class word**, 8 bytes, or 4 with compressed class pointers, which are on by default, so a 64-bit header takes 12 or 16 bytes [Doc: JEP 450](https://openjdk.org/jeps/450). The mark word's bit layout at `jdk-25-ga` is, from the most significant bit: 22 unused bits, a 31-bit identity hash, 4 unused bits, a 4-bit GC age, a self-forwarding bit and 2 lock bits; the lock bits tell whether the object is unlocked, locked or has an inflated monitor [Src: HotSpot jdk-25-ga, markWord.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/markWord.hpp). Locking and the monitor are [11 § 6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy)'s subject; how the age bits drive promotion is [09 § 2](09-jvm-garbage-collection.md#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)'s.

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
- **Compact headers that are quietly not on.** The JVM switches compact headers off when they cannot work instead of refusing to start: in the lab, `-XX:+UseCompactObjectHeaders` with `-XX:-UseCompressedClassPointers` prints "Compact object headers require compressed class pointers. Disabling compact object headers." and starts with the flag false [Lab: CompressedPointerFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/CompressedPointerFlagsTest.java). JEP 450 lists the other cases as delivered in Java 24: a heap larger than 8 TB with a collector other than ZGC (HotSpot's "scalable low-latency" collector [Doc: JEP 377](https://openjdk.org/jeps/377), [09 § 6](09-jvm-garbage-collection.md#6-zgc-and-shenandoah-concurrent-compaction-load-barriers-and-generational-modes)), legacy stack locking, and JVMCI (the JVM compiler interface "enabling a compiler written in Java to be used by the JVM as a dynamic compiler", such as Graal [Doc: JEP 243](https://openjdk.org/jeps/243)) [Doc: JEP 450](https://openjdk.org/jeps/450). Check the final value with `-XX:+PrintFlagsFinal` or `HotSpotDiagnosticMXBean`, not the command line.
- **Too many classes for the class space.** With compressed class pointers, classes live in the class space, 1 GB by default, about 1.5 million classes; the release notes call an application that loads far more than 100,000 classes "very likely a pathological situation, such as a class loader leak" [Doc: JDK 25 release notes, JDK-8350753](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8350753). The symptom is `OutOfMemoryError: Compressed class space` ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)); the cause is usually [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s leak, not a need for `-XX:-UseCompressedClassPointers`, which Java 25 deprecated.
- **Under load,** per-object overhead turns into collector work: more bytes per entry means the heap fills sooner, so collections run more often and copy more ([09 § 2](09-jvm-garbage-collection.md#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). It shows in a class histogram as large instance counts of small types such as `java.lang.Long` (`jcmd <pid> GC.class_histogram`, [04 §10](04-java-collections-internals.md#10-choosing-a-collection-complexity-memory-and-workload)); measuring live sets and heap dumps is [10 § 8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s.
- **Deployment.** Turning compact headers on is a JVM flag, so it rolls out like any flag change, one instance group at a time, comparing the live heap after a full collection before and after. It changes no application behavior: the JVMS leaves layout to the implementation [Doc: JVMS 25 §2.7](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.7), and JEP 450 requires the old layout and sizes to be kept exactly when the feature is off [Doc: JEP 450](https://openjdk.org/jeps/450).

> [!NOTE]
> **Version notes.** Java 24: compact object headers [Experimental in Java 24: -XX:+UnlockExperimentalVMOptions] [Doc: JEP 450](https://openjdk.org/jeps/450). Java 25 (default): compact object headers are a product option, off by default [Final since Java 25, JEP 519] [Doc: JEP 519](https://openjdk.org/jeps/519); `UseCompressedClassPointers` is deprecated [Deprecated since Java 25 — use the default compressed class pointers, with -XX:CompressedClassSpaceSize if the class space is too small] [Doc: JDK 25 release notes, JDK-8350753](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8350753). Java 27: compact object headers become the default layout, with the old layout kept [Doc: JEP 534](https://openjdk.org/jeps/534).

> [!NOTE]
> **Framework vs language.** Here, the JVMS vs HotSpot. The JVMS mandates no internal structure for objects [Doc: JVMS 25 §2.7](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.7) and only says how `boolean` arrays are encoded in Oracle's implementation [Doc: JVMS 25 §2.3.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.3.4). Headers, mark words, compressed oops and class pointers, field packing, `ObjectAlignmentInBytes` and compact headers are HotSpot's [Src: HotSpot jdk-25-ga, markWord.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/markWord.hpp), and `Instrumentation.getObjectSize` is "implementation-specific" [Doc: Java 25 API, Instrumentation.getObjectSize](https://docs.oracle.com/en/java/javase/25/docs/api/java.instrument/java/lang/instrument/Instrumentation.html#getObjectSize(java.lang.Object)). Code can rely on no size; capacity plans rely on measured sizes for the JVM and flags in production.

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
- **Passing it to a call that is not inlined.** When `sumOf(point)` is inlined, the object is local again and the lab loop allocates nothing; with `-XX:CompileCommand=dontinline,...::sumOf` the call stays a real call, the object is an argument (`ArgEscape`) and every `Point` is allocated [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). Inlining decisions (method size, call-site profile, megamorphic calls) are [10 § 2](10-jvm-performance-and-troubleshooting.md#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)'s subject; here it is enough that they decide escape.
- **Not being compiled by C2 yet.** The interpreter and C1 allocate every object [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java), so a cold or rarely run path allocates no matter how local its objects are.

**Deoptimization brings objects back.** Compiled code can be thrown away while it runs (deoptimized), for example when an assumption the JIT made stops holding. The interpreter then needs real objects, so HotSpot re-creates the eliminated ones: "the actual reallocation of previously eliminated objects occurs in realloc_objects" [Src: HotSpot jdk-25-ga, deoptimization.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/deoptimization.cpp). Program behavior is unchanged; only the cost moves. When and why code deoptimizes is [10 § 2](10-jvm-performance-and-troubleshooting.md#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)'s.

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

- **A benchmark that "proves" allocation is free.** A microbenchmark whose objects never escape measures scalar replacement, not allocation: the lab's non-escaping loop allocates 0 bytes per iteration after warm-up [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). In production the same object may be stored, logged or passed to a method that is not inlined, and then it is allocated. Measure allocation on the real call path, with allocated bytes per request, and benchmark with a harness that controls warm-up and dead-code elimination (JMH, [10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)).
- **A small refactor that raises the allocation rate.** Storing a temporary in a field "for logging", publishing it to a queue, or splitting a method so the call is no longer inlined turns a removed allocation into a real one; in the lab the same loop goes from 0 to 32 bytes per iteration when the `Point` is stored in a static field or its callee is not inlined [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). Nothing fails; the young generation fills faster and collections run more often ([09 § 2](09-jvm-garbage-collection.md#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). Watch allocated bytes per request (`getThreadAllocatedBytes`, or JFR allocation profiling in [10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)) across releases, not only CPU and latency.
- **Under load,** allocation fast paths do not contend, because each thread bumps its own TLAB [Src: HotSpot jdk-25-ga, threadLocalAllocBuffer.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/threadLocalAllocBuffer.inline.hpp); what grows with load is the allocation rate, which the collector must keep up with. With `-Xlog:gc+tlab=debug` [Lab: TlabFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/TlabFlagsTest.java), `slow allocs` counts objects allocated outside the TLAB because they did not fit a TLAB with too much free space to discard (typically large arrays), and `waste` the TLAB space given up at refills [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp); a rising `slow allocs` count points at large allocations on a hot path.
- **Start-up and cold paths.** Escape analysis exists only in C2-compiled code, so the first seconds of a process and rarely executed paths allocate every object; with C1 only or with `-Xint`, the lab loop allocates every `Point` [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). Allocation measured during warm-up overstates the steady state, and the reverse holds for short-lived processes (batch jobs, functions, CLI tools).
- **Deployment.** Changing the JIT changes this behavior: a flag such as `-XX:TieredStopAtLevel=1` (sometimes added to speed up start-up) removes C2 and with it scalar replacement [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java). Check the final flags of the production JVM with `-XX:+PrintFlagsFinal` ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)) before reasoning about its allocation.

> [!NOTE]
> **Framework vs language.** Here, the JVMS vs HotSpot. The JLS and the JVMS say that `new` creates an object on the heap with default field values ([Doc: JLS §4.12.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-4.html#jls-4.12.5), [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3)) and nothing about how fast or where in the heap. TLABs, the refill policy, escape analysis, scalar replacement and lock elision are HotSpot implementation choices [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp) [Doc: Java 25 HotSpot VM Guide, Escape Analysis](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html), invisible to a correct program: an object that was scalar-replaced behaves exactly as if it had been allocated, and is re-created if the code deoptimizes. Another JVM, or HotSpot with other flags, may allocate more or less; code must never depend on either.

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
### The problem it solves

A team wants its exchange-rate table loaded "at start-up", so they put the remote call in a `static` block of `FxRates` and, to be sure, add `classLoader.loadClass("com.acme.FxRates")` to the boot sequence. The service starts in two seconds and passes its readiness check. Then the first wave of traffic arrives, every request that needs a rate stalls for the duration of the remote call, and the thread dump shows dozens of request threads in the `RUNNABLE` state, none of them doing anything. Nothing ran at start-up: loading a class does not run its static block. The block ran on the first request thread that used the class, and every other thread that needed `FxRates` waited for that one. Getting this right needs the three phases the JVM puts every class through, and the exact list of actions that start the last one.

### Mental model

Think of a new employee joining a company. **Loading** is receiving their file and creating a record for them: the company now knows the person exists, but they have not started. **Linking** is the paperwork before day one: checking that the file is genuine (*verification*), assigning a desk with empty drawers (*preparation*: every static field exists with its default value), and looking up colleagues' phone numbers, which the company may do all at once or only the first time each number is needed (*resolution*). **Initialization** is the first day's orientation: it happens once, the first time someone actually needs the employee, and it is the only step where the employee does anything. If two managers ask for the same new employee at once, one waits until orientation is finished.

```mermaid
stateDiagram-v2
    [*] --> Loaded: class loader finds the bytes,<br/>JVM creates the class
    Loaded --> Linked: verify, prepare<br/>(statics = defaults)
    Linked --> Initializing: first active use<br/>(new, static call, static field, reflection)
    Initializing --> Initialized: static initializers<br/>complete normally
    Initializing --> Erroneous: an initializer throws
    Initialized --> [*]
    Erroneous --> [*]: every later use throws<br/>NoClassDefFoundError
    note right of Linked: resolution of symbolic references<br/>may happen here or later, one by one
```

What to notice: initialization is the only phase that runs your code, and it happens at the first active use, not when the class is loaded.

### How it actually works

**Loading.** Loading is "the process of finding the binary representation of a class or interface type with a particular name and creating a class or interface from that binary representation" [Doc: JVMS 25 §5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3). A class loader supplies the bytes; the JVM parses them and creates the class, represented to Java code by its `java.lang.Class` object. Which loader finds which class, and why the loader is part of a class's identity, is [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks). `ClassLoader.loadClass(name)` stops here: it is "equivalent to invoking `loadClass(name, false)`", with `false` meaning "do not resolve" [Doc: Java 25 API, ClassLoader.loadClass](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ClassLoader.html#loadClass(java.lang.String)). In the lab, `loadClass("Config")` returns the class and its static block has not run [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java).

**Linking: verification, preparation, resolution.** "Linking a class or interface involves verifying and preparing that class or interface, its direct superclass, its direct superinterfaces, and its element type", and resolution of its symbolic references, "though not necessarily at the same time" [Doc: JVMS 25 §5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4).

- **Verification** checks that the bytecode is type-safe: every instruction finds operands of the right types on the operand stack, every method returns what its descriptor declares. It exists because the JVM "has no guarantee that any file it is asked to load was generated by that compiler or is properly formed", and because of version skew: a class compiled against one version of another class may run against a different one [Doc: JVMS 25 §4.10](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.10). In the lab, a class generated with the Class-File API whose method returns an `int` where its descriptor promises a `String` loads without error, and fails with `VerifyError` ("Bad type on operand stack") when it is initialized: HotSpot did not verify it when it loaded it, only when it linked it on the way to initialization [Lab: LinkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/LinkingTest.java).
- **Preparation** creates the static fields and sets them to their default values; it "does not require the execution of any Java Virtual Machine code" [Doc: JVMS 25 §5.4.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.2). That is why a static field can be observed as `0` or `null` before its initializer runs (the recursive case below).
- **Resolution** turns a symbolic reference in the constant pool (a class name, a field or method name with its descriptor; [§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)) into a direct reference to the loaded class or member. The JVMS lets an implementation resolve "lazily", "each symbolic reference … individually when it is used", or eagerly, but "any error detected during resolution must be thrown at a point in the program that (directly or indirectly) uses a symbolic reference" [Doc: JVMS 25 §5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4). In the lab, HotSpot loads and initializes a `Report` class whose `Chart` dependency is missing; `Report.header()` works, and only `Report.withChart()`, the method that uses `Chart`, throws `NoClassDefFoundError: Chart` [Lab: LinkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/LinkingTest.java).

**When initialization happens.** Initialization runs "the class or interface initialization method `<clinit>`" [Doc: JVMS 25 §5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html), which javac builds from the static field initializers and `static` blocks in text order (the order itself is [01 §5](01-java-oop-fundamentals.md#5-constructors-and-initialization-order)'s). A class or interface T is initialized immediately before the first of: an instance of T is created, a static method declared by T is invoked, a static field declared by T is assigned, or a static field declared by T is used "and the field is not a constant variable"; certain reflective methods also initialize; and "a class or interface will not be initialized under any other circumstance" [Doc: JLS 25 §12.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.1). The JVMS says the same in bytecode terms: the instructions `new`, `getstatic`, `putstatic` and `invokestatic`, the first call of a method handle for a static member or constructor, reflection, the initialization of a subclass, and being the main class [Doc: JVMS 25 §5.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.5). Each row below was run against classes loaded in a fresh class loader:

| Action on `Config` (or its subclass `SubConfig`) | Initializes `Config`? | Why |
|---|---|---|
| `loader.loadClass("Config")` | no | loading only |
| `Class.forName("Config", false, loader)` | no | `initialize` is `false` |
| `Class.forName("Config")`, or with `true` | yes | "A call to `forName("X")` causes the class named `X` to be initialized" |
| read `Config.MAX_ITEMS` (`static final int` = `50`) | no | a constant variable: its value is compiled into the reader |
| read `Config.BOXED_LIMIT` (`static final Integer` = `50`) | yes | not a constant variable (`Integer` is neither primitive nor `String`) |
| `new Config[3]`, `Config.class` | no | neither is in the list |
| read `SubConfig.requests` (declared in `Config`) | `Config` only | only the declaring class is initialized |
| `Config.limit()` (static method) | yes | `invokestatic` |
| `new SubConfig()` | yes, then `SubConfig` | superclass first |
| `MethodHandles.lookup().ensureInitialized(Config.class)` | yes | its purpose |

Sources for the table: [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java), with the `forName` quotation from [Doc: Java 25 API, Class.forName](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#forName(java.lang.String)) and the subclass and declaring-class rules from [Doc: JLS 25 §12.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.1). `Lookup.ensureInitialized` was added in Java 15 (`@since 15`) and returns once the class "is fully initialized, or when `targetClass` is being initialized by the current thread" [Src: JDK 25, java.lang.invoke.MethodHandles](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/MethodHandles.java).

**Interfaces.** Initializing a class initializes its superclasses and those superinterfaces "that declare any default methods"; initializing an interface does not initialize its superinterfaces [Doc: JLS 25 §12.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.1). In the lab, initializing `class Impl implements Plain, WithDefault` runs the field initializer of `WithDefault` (which has a default method) and then `Impl`'s static block, and never touches `Plain` [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java).

**Constant variables are not read at run time.** A constant variable is a `final` variable of primitive or `String` type initialized with a constant expression [Doc: JLS 25 §4.12.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-4.html#jls-4.12.4). A reference to one "must be resolved at compile time to the value", and "no reference to the field should be present in the code in a binary file" [Doc: JLS 25 §13.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.1). The declaring class keeps the value in a `ConstantValue` attribute on the field, which the JVM assigns during initialization, before `<clinit>` runs [Doc: JVMS 25 §4.7.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.7.2). In the lab, `Limits.MAX_ITEMS` has a `ConstantValue` attribute, and a reader's bytecode pushes `50` with no field instruction at all, while `Limits.BOXED_LIMIT` (an `Integer`) and `Limits.COMPUTED` (an `int` set by `Integer.parseInt("50")`) have no such attribute and are read with `getstatic` [Lab: LinkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/LinkingTest.java). This is why reading a constant never initializes its class, and why a changed constant does not reach callers that were not recompiled, the incident [01 §10](01-java-oop-fundamentals.md#10-static-final-and-constants) and [Q01.25](01-java-oop-fundamentals.md#q01-25) teach.

**The initialization procedure and its lock.** Several threads may reach the same uninitialized class at once, and an initializer may, through other classes, ask for its own class again. JLS §12.4.2 handles both with a unique initialization lock per class and four states (not initialized, being initialized by thread T, initialized, erroneous). A thread that finds the class "in progress … by some other thread" releases the lock and blocks until that initialization completes; a thread that finds it in progress by itself treats the request as recursive and returns at once; an erroneous class throws `NoClassDefFoundError` [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2). Three consequences, each run in the lab:

- **Initialization runs once, and other threads wait for it.** While one thread is inside a static initializer held open by a latch, a second thread that needs the class does not finish within 500 ms; when the latch opens, both finish and the initializer has run exactly once [Lab: InitializationProcedureTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationProcedureTest.java). This is what makes the holder idiom a safe lazy singleton ([Q08.12](#q08-12)).
- **A cycle in one thread exposes default values.** If `Account.FEE`'s initializer calls `Defaults.fee()`, which reads `Account.BASE` declared later, the read is a recursive request, so it returns the prepared default: in the lab `FEE` is `0` and `BASE` is `100` [Lab: InitializationProcedureTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationProcedureTest.java). The JLS warns that initialization code can observe a class variable "when it still has its initial default value" [Doc: JLS 25 §12.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.1).
- **A cycle across two threads deadlocks.** If thread 1 initializes `Left`, whose initializer needs `Right`, while thread 2 initializes `Right`, whose initializer needs `Left`, each waits for the other forever. In the lab both threads were still alive after 2 seconds, and neither initializer finished [Lab: ClassInitDeadlockTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/ClassInitDeadlockTest.java). [Q08.13](#q08-13) is the production version.

**How HotSpot waits, and what a thread dump shows.** HotSpot's `InstanceKlass::initialize_impl` follows the JLS steps: it locks the class's init lock and, while another thread is initializing, calls `wait_uninterruptibly`, so an interrupt does not free a waiting thread; with `-Xlog:class+init=debug` it logs `Thread "…" waiting for initialization of … by thread "…"` [Src: HotSpot jdk-25-ga, instanceKlass.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceKlass.cpp). A thread dump prints `- waiting on the Class initialization monitor for <class>` under such a thread [Src: HotSpot jdk-25-ga, vframe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vframe.cpp). In the lab, the waiting threads report `Thread.State.RUNNABLE`, not `BLOCKED` or `WAITING`, both through `Thread.getState()` and in the `jcmd <pid> Thread.print` dump, and `ThreadMXBean.findDeadlockedThreads()` returns none for the two deadlocked initializers [Lab: ClassInitDeadlockTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/ClassInitDeadlockTest.java) [Lab: InitializationProcedureTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationProcedureTest.java). Monitoring that counts `BLOCKED` threads, or relies on the JVM's deadlock detection, does not see this.

**Doing it ahead of time.** HotSpot can skip much of loading and linking at start-up by mapping classes that were loaded and linked in an earlier run: the JDK has shipped a default class data-sharing (CDS) archive since Java 12 [Doc: JEP 341](https://openjdk.org/jeps/341), and Java 24 added an ahead-of-time cache that stores "the loaded and linked forms of all classes" of an application [Doc: JEP 483](https://openjdk.org/jeps/483). Start-up tuning with them is [10 § 3](10-jvm-performance-and-troubleshooting.md#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)'s subject.

### Code

The approach: observe initialization instead of guessing it. Each test compiles small classes in memory whose static blocks record their name in a shared log, loads them in a fresh class loader so nothing is initialized yet, performs one action, and asserts which names the log holds.

1. Compile `Config`, its subclass `SubConfig` and a `Uses` class whose static methods each perform one action on `Config`, with `InitLog` (a test helper loaded once by the application loader) on the compiler's class path.
2. Before each test, clear the log; each `load` call creates a new loader, so the classes are new too.
3. Perform the action (a `loadClass`, a `forName` call, or a call to one `Uses` method) and assert the log's contents.

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java
    private static final String CONFIG = """
            import dev.interview.jvm.m08.support.InitLog;

            public class Config {
                public static final int MAX_ITEMS = 50;          // constant variable
                public static final String REGION = "eu-west-1"; // constant variable
                public static final Integer BOXED_LIMIT = 50;    // not a constant variable: Integer
                public static int requests;

                static {
                    InitLog.record("Config");
                }

                public static int limit() {
                    return MAX_ITEMS;
                }
            }
            """;

    @Test
    @DisplayName("M08 §4 · Class.forName initializes unless told not to")
    void forName_initializesUnlessToldNotTo() throws Exception {
        ClassLoader loader = compiled.load("Uses").getClassLoader();

        Class.forName("Config", false, loader);
        assertThat(InitLog.events()).isEmpty();

        Class.forName("Config", true, loader);
        assertThat(InitLog.events()).containsExactly("Config");
    }
```

The deadlock is provoked only in a child JVM, which reports what it sees and ends itself. A `CyclicBarrier` makes both initializers be in progress before either touches the other class, because the deadlock is the point of the example:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/s04/ClassInitDeadlock.java
    static final class Left {
        static final int VALUE;

        static {
            awaitOtherInitializer();
            VALUE = Right.VALUE + 1; // needs Right initialized, which another thread is doing
        }
    }

    static final class Right {
        static final int VALUE;

        static {
            awaitOtherInitializer();
            VALUE = Left.VALUE + 1; // needs Left initialized, which another thread is doing
        }
    }
```

Part of the `jcmd <pid> Thread.print` output the child takes of itself (JDK 25.0.5.1; addresses shortened), asserted by [Lab: ClassInitDeadlockTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/ClassInitDeadlockTest.java):

```text
"init-left" #23 [1396] daemon prio=5 os_prio=0 cpu=1.50ms elapsed=4.49s tid=0x… nid=1396 in Object.wait()  […]
   java.lang.Thread.State: RUNNABLE
	at dev.interview.jvm.m08.s04.ClassInitDeadlock$Left.<clinit>(ClassInitDeadlock.java:29)
	- waiting on the Class initialization monitor for dev.interview.jvm.m08.s04.ClassInitDeadlock$Right
"init-right" #24 [1397] daemon prio=5 os_prio=0 cpu=0.65ms elapsed=4.49s tid=0x… nid=1397 in Object.wait()  […]
   java.lang.Thread.State: RUNNABLE
	at dev.interview.jvm.m08.s04.ClassInitDeadlock$Right.<clinit>(ClassInitDeadlock.java:38)
	- waiting on the Class initialization monitor for dev.interview.jvm.m08.s04.ClassInitDeadlock$Left
```

To watch initialization in a running JVM, `-Xlog:class+init=info` replaces the old `TraceClassInitialization` flag [Doc: java 25 man page, Convert Runtime Logging Flags to Xlog](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#convert-runtime-logging-flags-to-xlog), and the `debug` level adds the "waiting for initialization" lines quoted above [Src: HotSpot jdk-25-ga, instanceKlass.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceKlass.cpp).

### Failure modes and operations

- **A static initializer that throws.** The first use gets `ExceptionInInitializerError`, the class becomes erroneous, and every later use gets `NoClassDefFoundError: Could not initialize class …` [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2). The sequence, its messages and how to find the first error are [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors) and [Q06.12](06-java-exceptions-strings-io.md#q06-12)'s; what matters here is that the class stays broken for the life of its class loader.
- **`VerifyError` at first use.** Bytecode produced at run time or at build time by a tool (an agent, a proxy or bytecode-generation library, a weaving plugin) can be invalid for the JVM that runs it. HotSpot reports it when the class is linked, just before initialization, not when it is loaded [Lab: LinkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/LinkingTest.java), so the error appears on the first code path that uses the class, possibly long after start-up. The usual fix is a version of the tool that supports the running Java version.
- **Resolution errors after a dependency upgrade.** Code compiled against one version of a library and run against another fails only when a changed reference is used: `NoSuchMethodError`, `NoSuchFieldError`, `IncompatibleClassChangeError` or `NoClassDefFoundError`, thrown "at a point in the program that … uses" the reference [Doc: JVMS 25 §5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4). In the lab, a class whose dependency is missing works until the one method that uses it runs [Lab: LinkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/LinkingTest.java). A passing start-up proves nothing about rarely used paths; two versions of one library on the class path are [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s case.
- **Under load: first-use convoys.** Initialization happens on whichever thread first uses the class, and every other thread that needs the class during that time waits [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2) [Lab: InitializationProcedureTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationProcedureTest.java). A slow initializer therefore turns into a latency spike for every request in flight right after each deploy, and a hung one (a remote call without a timeout) holds all of them, uninterruptibly [Src: HotSpot jdk-25-ga, instanceKlass.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceKlass.cpp).
- **Class-initialization deadlock.** Two classes whose initializers need each other, first used from two threads at once, hang both threads forever; the timing makes it rare, often seen only on bigger machines or under start-up load ([Q08.13](#q08-13)). It is invisible to `findDeadlockedThreads()` and the threads show `RUNNABLE` [Lab: ClassInitDeadlockTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/ClassInitDeadlockTest.java).
- **Observability.** In a thread dump, search for `waiting on the Class initialization monitor for` [Src: HotSpot jdk-25-ga, vframe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vframe.cpp), and find the thread whose top frame is that class's `<clinit>`; at start-up, `-Xlog:class+init=info` (or `debug`) shows initialization as it happens [Doc: java 25 man page, Convert Runtime Logging Flags to Xlog](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#convert-runtime-logging-flags-to-xlog).
- **Deployment.** If an initializer's cost or failure should happen before traffic, trigger it deliberately during start-up, before the readiness check passes: `Class.forName(name, true, loader)` or `Lookup.ensureInitialized` initializes, `loadClass` and `forName(name, false, loader)` do not [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java). Start-up time from loading and linking itself is reduced with CDS and the AOT cache ([10 § 3](10-jvm-performance-and-troubleshooting.md#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)).

> [!IMPORTANT]
> **Production scenario: the first minute after every deploy times out.** *As the interviewer frames it:* "After each deploy, the first minute of traffic has a p99 of 30 seconds, then everything is normal. CPU is low. Our alert on blocked threads never fires. A thread dump shows almost 200 request threads `RUNNABLE`."
> **Reasoning.** Low CPU with many `RUNNABLE` threads means the state is lying: in HotSpot a thread waiting for another thread's class initialization reports `RUNNABLE` [Lab: InitializationProcedureTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationProcedureTest.java), which is also why the blocked-threads alert stays silent. The evidence is in the same dump: the request threads carry `- waiting on the Class initialization monitor for com.acme.FxRates` [Src: HotSpot jdk-25-ga, vframe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vframe.cpp), and one thread is inside `FxRates.<clinit>`, in a socket read to the rates service. The static initializer runs on the first request that uses `FxRates`, and JLS §12.4.2 makes every other thread wait until it completes [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2); the `loadClass` call in the boot code did not help, because loading does not initialize [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java). The fix: move the remote call out of the static initializer into an explicit start-up step with a timeout that the readiness check waits for, and keep `FxRates` a plain holder of the loaded data. If a class must be initialized early, do it with `Class.forName(name, true, loader)` or `ensureInitialized` before readiness. Prevention: no I/O in static initializers (a review rule), `-Xlog:class+init=info` in a start-up test to see what initializes on the first request, and alerting on request latency right after deploys rather than on thread states. This differs from [Q08.13](#q08-13): there two initializers wait for each other and nothing ever completes; here one slow initializer delays everyone and then completes.

> [!NOTE]
> **Version notes.** Java 11: nested classes became *nestmates* that may access each other's private members directly, "without the need for compilers to insert accessibility-broadening bridge methods" [Doc: JEP 181](https://openjdk.org/jeps/181); the JVM checks nest membership through the `NestHost` and `NestMembers` attributes when it resolves the access [Doc: JVMS 25 §4.7.28](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.7.28). In the lab, javac 25 compiles an inner class's read of a private outer field as a direct `getfield`, while `--release 8` still adds an `access$` bridge method to the outer class [Lab: LinkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/LinkingTest.java). · Java 12: a default CDS archive ships with the JDK [Doc: JEP 341](https://openjdk.org/jeps/341). · Java 15: `MethodHandles.Lookup.ensureInitialized` [Src: JDK 25, java.lang.invoke.MethodHandles](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/MethodHandles.java). · Java 24: ahead-of-time class loading and linking (JEP 483) [Doc: JEP 483](https://openjdk.org/jeps/483), covered in [10 § 3](10-jvm-performance-and-troubleshooting.md#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache).

### Best practices and anti-patterns

- Keep static initializers cheap and free of I/O, because they run on whichever thread first uses the class while every other thread that needs it waits, uninterruptibly in HotSpot [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2) [Src: HotSpot jdk-25-ga, instanceKlass.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceKlass.cpp); do expensive or fallible set-up in an explicit start-up step.
- Initialize on purpose when you want the cost or the failure up front, with `Class.forName(name, true, loader)` or `Lookup.ensureInitialized`, because `loadClass` and `forName(name, false, loader)` only load [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java).
- Do not let the static initializers of two classes depend on each other, because in one thread one of them reads default values and in two threads they can deadlock [Lab: InitializationProcedureTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationProcedureTest.java) [Lab: ClassInitDeadlockTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/ClassInitDeadlockTest.java); give shared values one owner class that depends on nothing else.
- Use a holder class or an enum for a lazy singleton instead of hand-written locking, because the initialization lock already gives one initialization and waiting threads [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2); [Q08.12](#q08-12) compares the options, and double-checked locking with `volatile` is [11 § 10](11-concurrency-threads-and-jmm.md#10-safe-publication-final-fields-and-double-checked-locking)'s.
- Expose values that can change between releases through a method, not a `public static final` constant variable, because constant variables are copied into callers at compile time [Doc: JLS 25 §13.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.1) ([01 §10](01-java-oop-fundamentals.md#10-static-final-and-constants)).
- Test against the exact class path you deploy, because linkage errors from a mismatched dependency appear only when the affected code runs [Doc: JVMS 25 §5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4) [Lab: LinkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/LinkingTest.java).
- **Security:** never pass an untrusted string to the one-argument `Class.forName`, because it initializes the named class [Doc: Java 25 API, Class.forName](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#forName(java.lang.String)), so the caller chooses which class on the class path runs its static initializer; map external names to classes through an allowlist, and load with `initialize` set to `false` when you only need the `Class` [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java). Deserialization, which also chooses classes from input, is [06 §9](06-java-exceptions-strings-io.md#9-java-serialization-and-its-risks).

### Misconceptions and traps

- *"Loading a class runs its static block."* Loading only creates the class; the static block runs at initialization, on first active use, and `loadClass` does not trigger it [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java). The myth exists because ordinary code loads and initializes a class in one step, at its first use, so the two look like one event.
- *"`Class.forName` only loads the class."* The one-argument form initializes it, and so does the three-argument form with `true` [Doc: Java 25 API, Class.forName](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#forName(java.lang.String)) [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java). The name suggests a lookup, but the old JDBC idiom `Class.forName("…Driver")` worked precisely because it ran the driver's static initializer; `DriverManager` still loads the classes named in `jdbc.drivers` with `Class.forName(name, true, loader)` [Src: JDK 25, java.sql.DriverManager](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.sql/share/classes/java/sql/DriverManager.java).
- *"`static final` always means a compile-time constant that is inlined."* Only constant variables are: primitive or `String` type with a constant-expression initializer [Doc: JLS 25 §4.12.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-4.html#jls-4.12.4). A `static final Integer`, or a `static final int` set from a method call, is an ordinary field read with `getstatic`, and reading it initializes its class [Doc: JLS 25 §12.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.1) [Lab: LinkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/LinkingTest.java) [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java). The idea comes from C's `#define` and from the common case of literal constants.
- *"Using `SubConfig.requests` initializes `SubConfig`."* Only the class that declares the field is initialized, whatever name the code uses [Doc: JLS 25 §12.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.1) [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java). It comes from reading the expression as "touch `SubConfig`", which is what the source text says.
- *"A thread stuck on a class initializer shows as `BLOCKED`, and the JVM's deadlock detection finds initialization deadlocks."* In HotSpot those threads report `RUNNABLE`, and `findDeadlockedThreads()` found nothing for two deadlocked initializers [Lab: ClassInitDeadlockTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/ClassInitDeadlockTest.java); the dump line about the class initialization monitor is the evidence [Src: HotSpot jdk-25-ga, vframe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vframe.cpp). The belief comes from `synchronized` deadlocks, which do show `BLOCKED` threads and are reported, and from JLS §12.4.2 describing a "lock".

Questions that drill this section: [Q08.10](#q08-10), [Q08.11](#q08-11), [Q08.12](#q08-12), [Q08.13](#q08-13); exercises [Ex08.1](#ex08-1) (a plugin whose initializer throws) and [Ex08.3](#ex08-3) (when the target class is initialized).

## 5. Class loaders: delegation, identity, custom loaders and leaks
### The problem it solves

A reporting platform runs customer plugins inside one JVM. Plugin A was built against version 1 of a JSON library and plugin B against version 2, which renamed a method. Put both JARs and both library versions on one class path and one of the two plugins breaks: the JVM keeps a single `com.acme.json.Parser` for the name, taken from whichever JAR comes first, and the other plugin fails with `NoSuchMethodError` the first time it calls the renamed method. The platform team fixes it by giving each plugin its own class loader, and a month later a second problem appears: after every plugin redeploy the JVM's class metadata grows, and after about a dozen redeploys the process dies with `OutOfMemoryError: Metaspace`. The old plugin's classes were never unloaded, because one object from the old plugin was still registered in a host-side listener list. Both problems come from the same two facts: a class is identified by its name *and* the loader that defined it, and a class can be unloaded only when that loader becomes unreachable.

### Mental model

Think of a library network. Each branch (a class loader) has a parent branch it asks first. When you request a title at a branch, the librarian asks the parent branch, which asks its own parent, up to the central library (the bootstrap loader); only when no ancestor has the title does the local branch lend its own copy. That is **parent delegation**, and it is why everyone gets the same `java.lang.String`. Every book carries a stamp of the branch that catalogued it, and two books with the same title but different stamps are different books: a reader holding one cannot hand it in as the other (**class identity**). A branch that must offer its own edition of a popular title asks itself first and the parent only for what it lacks (**child-first**), but it may never catalogue anything under the "java" shelf mark. And a branch can close, with all its books pulped (**class unloading**), only when nobody holds a book stamped by it or a card for the branch itself.

```mermaid
flowchart BT
    APP["application loader 'app'<br/>class path, unnamed module"] -->|"parent"| PLAT["platform loader 'platform'<br/>java.sql, …"]
    PLAT -->|"parent"| BOOT["bootstrap loader (null)<br/>java.base, …"]
    PA["plugin loader A<br/>parent-first"] -->|"1 ask parent first"| APP
    PB["plugin loader B<br/>child-first"] -.->|"2 only for java.* and the shared API,<br/>or what it does not have"| APP
```

What to notice: an ordinary loader asks its parent before looking at its own classes, a child-first loader inverts that for everything except `java.*` and the API it shares with the host, and every class is stamped with the one loader that defined it.

### How it actually works

**The built-in loaders.** Since Java 9 the JDK has three: the **bootstrap** loader defines the core Java SE and JDK modules, `java.base` among them, and is "represented by `null` in the `ClassLoader` API"; the **platform** loader, which replaced the extension loader, defines selected Java SE and JDK modules such as `java.sql`; and the **application** loader loads the class path and is "no longer an instance of `URLClassLoader`" but of an internal class [Doc: JEP 261, Class loaders](https://openjdk.org/jeps/261). In the lab, `String.class.getClassLoader()` is `null`, `java.sql.Connection`'s loader is `ClassLoader.getPlatformClassLoader()`, the two loaders are named `app` and `platform`, and the application loader's class is `jdk.internal.loader.ClassLoaders$AppClassLoader` [Lab: BuiltinLoadersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/BuiltinLoadersTest.java).

**Parent delegation, as `ClassLoader.loadClass` implements it.** The inherited `loadClass(name, resolve)` takes a lock for the class name, then (1) calls `findLoadedClass(name)` and returns the class if this loader already has it, (2) otherwise asks the parent (or the bootstrap loader when the parent is `null`), and (3) only if that fails calls `findClass(name)`, the method a custom loader overrides [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java). Delegation is why a loader that also holds a copy of a class still returns the parent's: in the lab a parent-first plugin loader holding `Formatter` 2.0, below a host that holds 1.0, returns the host's 1.0 [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java). The JVMS asks every loader for the same consistency: "Given the same name, a good class loader should always return the same `Class` object" [Doc: JVMS 25 §5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3).

**What Java 9 changed in the built-in delegation.** The built-in loaders first look for a *named module* that contains the class's package: "If a suitable module is defined to one of these loaders then that loader will load the class"; only otherwise does the application loader ask its parent and then search the class path [Doc: JEP 261, Class loaders](https://openjdk.org/jeps/261). The JDK's `BuiltinClassLoader.loadClassOrNull` does exactly this: it looks up the loaded module for the package and, if another built-in loader owns it, delegates straight to that loader [Src: JDK 25, jdk.internal.loader.BuiltinClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/loader/BuiltinClassLoader.java). In the lab, asking the application loader for `java.sql.Connection` returns the platform loader's class from module `java.sql` [Lab: BuiltinLoadersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/BuiltinLoadersTest.java). So a class path JAR cannot replace a class in a package that a JDK module owns.

**The class path.** `--class-path`, `-classpath` or `-cp` lists "directories, JAR files, and ZIP archives to search for class files", separated by `;` on Windows and `:` elsewhere; the option overrides the `CLASSPATH` environment variable, and without either the class path is the current directory. An entry whose base name is `*` expands to every `.jar` file in that directory, but "the order of JAR files is unspecified" [Doc: java 25 man page, Standard Options for Java](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java). A directory entry is the root of a package tree (`com/acme/App.class` is found under it), and a JAR's manifest may add relative entries through its `Class-Path` attribute [Doc: JAR File Specification, Class-Path Attribute](https://docs.oracle.com/en/java/javase/25/docs/specs/jar/jar.html#class-path-attribute). Entries are searched in order: in the lab, a loader whose path is `formatter-1.0.jar` then `formatter-2.0.jar` loads 1.0, the reverse order loads 2.0, and `getResources("com/acme/util/Formatter.class")` returns both copies, which is how to detect the duplicate [Lab: ClasspathOrderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClasspathOrderTest.java). The module path, its resolution and its `requires`/`exports` checks are [07 §7](07-java-modern-language-features.md#7-the-module-system-jpms)'s.

**Identity: the name and the defining loader.** "After creation, a class or interface is determined not by its name alone, but by a pair: its binary name … and its defining loader", and its run-time package is likewise the package name plus that loader [Doc: JVMS 25 §5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3). The *defining* loader is the one that called `defineClass`; a loader that merely delegated is an *initiating* loader. In the lab, the same `Widget` bytes defined by loaders `plugin-a` and `plugin-b` give two `Class` objects with one name; the second class's `isInstance` returns `false` for the first class's object, `Class.cast` fails with `Cannot cast Widget to Widget`, and a cast in bytecode (`checkcast`) fails with a message that names both loaders [Lab: ClassIdentityTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassIdentityTest.java), built by HotSpot from the pattern `class %s cannot be cast to class %s (%s%s%s)` [Src: HotSpot jdk-25-ga, sharedRuntime.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/sharedRuntime.cpp). The JVM also records *loading constraints* when a class from one loader uses a type that another loader must resolve to the same class [Doc: JVMS 25 §5.3.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3.4); breaking one throws `LinkageError: loader constraint violation: loader … wants to load class …` [Src: HotSpot jdk-25-ga, systemDictionary.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/systemDictionary.cpp).

**Writing a loader: `findClass`, `defineClass`, locks.** A custom loader that only adds a place to find bytes overrides `findClass` and calls `defineClass`; it inherits delegation, the cache and the locking. `defineClass` refuses any class in a `java.*` package unless the caller is the platform loader, with `SecurityException: Prohibited package name: …` [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java) (asserted in [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java)), and defining one name twice in the same loader throws `LinkageError: … attempted duplicate class definition` [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java), which is why `loadClass` checks `findLoadedClass` first. The lock `loadClass` takes comes from `getClassLoadingLock(name)`: the loader object itself, unless the class registered with `registerAsParallelCapable()`, in which case it is one lock object per class name; `ClassLoader` is registered by default, but "its subclasses still need to register themselves" [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java). Both lab loaders register in a `static` block, and `isRegisteredAsParallelCapable()` is `true` for each [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java).

**Child-first.** A plugin host or a web container that must let each application use its own library versions overrides `loadClass` to look in its own classes before the parent. Two kinds of classes must stay parent-first: `java.*`, which only the built-in loaders may define anyway, and the *shared API* the host and the plugin exchange objects through, because otherwise the plugin's copy of the interface is a different class from the host's and nothing the plugin returns can be cast to it. In the lab, a child-first loader returns its own `Formatter` 2.0 while the host keeps 1.0, the two classes have one name and are not the same `Class`, and a plugin class implementing the host's `Greeter` interface is an instance of the host's `Greeter`, because that package stays parent-first [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java).

**The thread context class loader.** Code in a parent loader cannot see classes of a child loader by delegation, because delegation only goes upward. Library code that must find application classes it does not know (service providers, JNDI factories, framework configuration) therefore asks for a loader explicitly: every thread carries a *context class loader*, inherited from the thread that created it [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). `ServiceLoader.load(Class)` is implemented as `load(service, Thread.currentThread().getContextClassLoader())` [Src: JDK 25, java.util.ServiceLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/ServiceLoader.java). In the lab, a provider declared in a plugin JAR's `META-INF/services` file is invisible while the context loader is the application loader and found once it is the plugin's loader; `ServiceLoader.load(Greeter.class, plugin)` finds it whatever the context loader is [Lab: ContextClassLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ContextClassLoaderTest.java). [Q08.19](#q08-19) is the bug this causes.

**Module layers map modules to loaders.** A `ModuleLayer` built from a resolved `Configuration` assigns each module to a loader: `defineModulesWithOneLoader` puts all of the layer's modules in one new loader, `defineModulesWithManyLoaders` creates one loader per module [Src: JDK 25, java.lang.ModuleLayer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ModuleLayer.java). In the lab, with two modules `acme.api` and `acme.impl`, the first gives both the same loader (whose parent is the one passed in), the second gives two loaders, and `acme.impl`'s loader resolves `acme.api.Api` to the class defined by `acme.api`'s loader; two layers built from one configuration hold two different copies of `acme.impl.Impl` [Lab: ModuleLayerLoadersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ModuleLayerLoadersTest.java). Layers are how a module-based plugin system runs two versions of a module side by side.

**Unloading.** "A class or interface may be unloaded if and only if its defining class loader may be reclaimed by the garbage collector", and classes of the bootstrap loader "may not be unloaded" [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7). A loader is reachable from every class it defined and every instance of those classes, so a single live object keeps its class, its loader, and every other class that loader defined in memory. In the lab, a plugin loader with no remaining references was collected after at most twenty `System.gc()` calls (polled with a `WeakReference`, bounded so that a failure is a test failure rather than a hang), while one object of the plugin's class held in a host-owned static list, or left in a host-owned `ThreadLocal` on the test thread, kept the loader alive until it was removed [Lab: ClassUnloadingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassUnloadingTest.java). HotSpot logs unloading under the `class+unload` tag as `unloading class <name> <address>` [Src: HotSpot jdk-25-ga, instanceKlass.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceKlass.cpp), and a child JVM in the lab printed that line for its `Widget` once its loader was collected [Lab: ClassLoadingLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassLoadingLogTest.java).

### Code

The approach: write the plugin loader as a small subclass of a parent-first loader, override only the delegation decision, and prove isolation with two versions of one class.

1. `InMemoryClassLoader` overrides only `findClass` (bytes from a map, then `defineClass`), so it is an ordinary parent-first loader.
2. `ChildFirstClassLoader` extends it and overrides `loadClass`: names under `java.` or a shared prefix go to `super.loadClass` (parent-first); every other name takes the per-name lock, checks `findLoadedClass`, then defines its own copy if it has one and asks the parent only if it does not.
3. Both classes call `registerAsParallelCapable()` in a `static` block, so `getClassLoadingLock` returns one lock per class name instead of the loader itself.
4. The test builds a host loader holding `Formatter` 1.0 and a child-first plugin loader holding 2.0, and asserts that each sees its own version.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/s05/ChildFirstClassLoader.java
public final class ChildFirstClassLoader extends InMemoryClassLoader {

    static {
        registerAsParallelCapable();
    }

    private final List<String> parentFirstPrefixes;

    public ChildFirstClassLoader(
            String name, Map<String, byte[]> classFiles, ClassLoader parent, List<String> sharedPrefixes) {
        super(name, classFiles, parent);
        this.parentFirstPrefixes =
                Stream.concat(Stream.of("java."), sharedPrefixes.stream()).toList();
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (isParentFirst(name)) {
            return super.loadClass(name, resolve);
        }
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                loaded = hasClassFile(name) ? findClass(name) : Class.forName(name, false, getParent());
            }
            if (resolve) {
                resolveClass(loaded);
            }
            return loaded;
        }
    }

    private boolean isParentFirst(String name) {
        return parentFirstPrefixes.stream().anyMatch(name::startsWith);
    }
}
```

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java
    @Test
    @DisplayName("M08 §5 · a child-first loader can load a second version of a class the parent already has")
    void childFirst_loadsItsOwnVersion() throws Exception {
        ClassLoader plugin = new ChildFirstClassLoader("plugin", Formatters.version("2.0"), host, List.of());

        Class<?> pluginFormatter = plugin.loadClass(Formatters.NAME);
        Class<?> hostFormatter = host.loadClass(Formatters.NAME);

        assertThat(Formatters.versionOf(pluginFormatter)).isEqualTo("2.0");
        assertThat(Formatters.versionOf(hostFormatter)).isEqualTo("1.0");
        assertThat(pluginFormatter.getName()).isEqualTo(hostFormatter.getName());
        assertThat(pluginFormatter).isNotSameAs(hostFormatter);
    }
```

The leak test hands one plugin object to a host-owned registry and keeps only a `WeakReference` to the loader, created in a helper method so that no local variable of the test can keep the loader reachable. Garbage collection is not deterministic, so "collected" is polled with `System.gc()` under a bound, and "still reachable" holds because a strong path exists:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassUnloadingTest.java
    @Test
    @DisplayName("M08 §5 · one object in a host-owned static registry keeps the whole plugin loader alive")
    void staticRegistry_pinsTheLoader() throws Exception {
        WeakReference<ClassLoader> loader = deployPlugin(PluginRegistry::register);

        assertThat(collectedWithinBound(loader)).isFalse();

        PluginRegistry.unregisterAll();
        assertThat(collectedWithinBound(loader)).isTrue();
    }

    // Loads the plugin in its own loader, hands one instance to the host, and keeps only a weak reference,
    // so no local variable of the test method can keep the loader reachable.
    private WeakReference<ClassLoader> deployPlugin(Consumer<Object> host) throws ReflectiveOperationException {
        ClassLoader loader =
                new InMemoryClassLoader("plugin", PLUGIN, getClass().getClassLoader());
        host.accept(loader.loadClass("PluginListener").getDeclaredConstructor().newInstance());
        return new WeakReference<>(loader, collected);
    }
```

To see where every class came from, and when classes go away, run with `-Xlog:class+load=info,class+unload=info`. Lines from the lab's child JVM (JDK 25.0.5.1), asserted by [Lab: ClassLoadingLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassLoadingLogTest.java): `shared objects file` is the CDS archive ([§4](#4-class-loading-linking-and-initialization)), `file:` is a class path entry, and `__JVM_DefineClass__` marks a class defined from bytes by a custom loader [Src: HotSpot jdk-25-ga, jvm.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/prims/jvm.cpp).

```text
[0.011s][info][class,load] java.lang.Object source: shared objects file
[0.024s][info][class,load] dev.interview.jvm.m08.s05.ClassLoadingLogProbe source: file:/…/labs/jvm/target/test-classes/
[0.037s][info][class,load] Widget source: __JVM_DefineClass__
[0.042s][info][class,unload] unloading class Widget 0x000000004a040c00
```

### Failure modes and operations

- **Class-loader leak on redeploy.** Each redeploy creates a new loader and new copies of every application class; if anything longer-lived than the old application still references one of its objects, classes or its loader, none of the old classes can be unloaded [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7), and class metadata grows until `OutOfMemoryError: Metaspace` ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), [Q08.18](#q08-18)). The usual roots: a static registry or cache in a parent loader (asserted in [Lab: ClassUnloadingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassUnloadingTest.java)); a `ThreadLocal` value left on a pooled thread (same test; `ThreadLocal` itself is [11 § 11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)'s); a JDBC driver registered in `DriverManager`, whose `registeredDrivers` list is a static field of a platform-loader class [Src: JDK 25, java.sql.DriverManager](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.sql/share/classes/java/sql/DriverManager.java); a thread the application started and never stopped, which references its `Runnable` and keeps the context class loader it inherited [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java); and a shutdown hook, which `Runtime.addShutdownHook` keeps in a static map until it is removed or the JVM exits [Src: JDK 25, java.lang.ApplicationShutdownHooks](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ApplicationShutdownHooks.java).
- **`ClassCastException: class X cannot be cast to class X`.** Two loaders defined the class, and an object crossed from one to the other: the shared type was loaded child-first, or the same JAR sits both in the host and in the plugin. The message names both loaders, which is the diagnosis [Lab: ClassIdentityTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassIdentityTest.java).
- **`LinkageError`.** `loader constraint violation` means two loaders disagree about which class a name used in a method or field signature is [Src: HotSpot jdk-25-ga, systemDictionary.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/systemDictionary.cpp), usually a library present both in a parent and a child-first loader; `attempted duplicate class definition` means a custom `loadClass` defined a name twice [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java). The fix in both cases is one owner per class: shared types parent-first, everything else in exactly one loader.
- **Nothing found through `ServiceLoader` or a framework lookup.** Code called from a thread whose context class loader is not the plugin's sees no plugin providers [Lab: ContextClassLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ContextClassLoaderTest.java); [Q08.19](#q08-19).
- **Under load: lock contention while loading.** A loader that does not register as parallel capable locks the loader object itself for every `loadClass` call [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java), so during a start-up or a traffic burst that loads many classes, all threads using that loader take turns. Registering gives one lock per class name. Each redeploy also pays the loading and linking of every class again, and the old copies stay in Metaspace until a collection unloads them [Lab: ClassLoadingLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassLoadingLogTest.java).
- **Observability.** `-Xlog:class+load=info` shows each class with its source and `-Xlog:class+unload=info` each unloading [Lab: ClassLoadingLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassLoadingLogTest.java); `jcmd <pid> VM.classloaders` prints the loader hierarchy, `VM.classloader_stats` statistics per loader and `VM.metaspace` the Metaspace use [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html). A leak shows as a growing number of loaders of the same type after each redeploy; a heap dump then gives the path from a GC root to the old loader ([10 § 8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)).
- **Configuration and deployment.** The class path is fixed at launch (`-cp`, `CLASSPATH`, the manifest's `Class-Path`) [Doc: java 25 man page, Standard Options for Java](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java); Metaspace is bounded with `-XX:MaxMetaspaceSize` ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)), which turns a slow leak into a clear `OutOfMemoryError: Metaspace` instead of unbounded native growth. In containers, prefer restarting the process over redeploying into a long-lived JVM, because a restart cannot leak a loader.

> [!IMPORTANT]
> **Production scenario: `NoSuchMethodError` in one environment only.** *As the interviewer frames it:* "We upgraded a client library. Every test passes, staging is fine, but production throws `NoSuchMethodError` on a method that exists in the new version. Same artifact, same Java version."
> **Reasoning.** A method that exists at compile time and is missing at run time means the class was loaded from a different JAR than the one compiled against; the error appears at the first call because resolution is lazy and errors are thrown where the reference is used [Doc: JVMS 25 §5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4). Two versions of the library end up on the production class path (a transitive dependency, a JAR copied into a shared `lib/` directory), and the first entry wins [Lab: ClasspathOrderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClasspathOrderTest.java); with a `lib/*` wildcard "the order of JAR files is unspecified" [Doc: java 25 man page, Standard Options for Java](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java), so a different directory listing on another host can pick the other version. Evidence: start once with `-Xlog:class+load=info` and read the `source:` of the class [Lab: ClassLoadingLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassLoadingLogTest.java), or call `getResources` for its `.class` path to list every copy [Lab: ClasspathOrderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClasspathOrderTest.java); `mvn dependency:tree` shows which dependency brought the old version. Fix: pin one version in dependency management and remove the stray JAR. Prevention: build one self-contained artifact rather than assembling the class path on the host, and fail the build on duplicate classes. This differs from [Q08.18](#q08-18): there the problem is too many copies of the application over time; here it is two versions of one library at the same time.

> [!NOTE]
> **Version notes.** Java 8: three loaders (bootstrap, extension, application), the last two `URLClassLoader`s, and the extension mechanism (`lib/ext`, `-Djava.ext.dirs`). · Java 9: the extension loader became the platform loader and the application loader an internal class, so code that casts `ClassLoader.getSystemClassLoader()` to `URLClassLoader` fails [Doc: JEP 261, Class loaders](https://openjdk.org/jeps/261) (in the lab its class is `jdk.internal.loader.ClassLoaders$AppClassLoader` [Lab: BuiltinLoadersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/BuiltinLoadersTest.java)); the extension mechanism was removed [Removed in Java 9] [Doc: JEP 220](https://openjdk.org/jeps/220), and on JDK 25 `-Djava.ext.dirs=…` stops the JVM with "is not supported. Use -classpath instead." [Lab: ClassLoadingLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassLoadingLogTest.java); `ClassLoader` gained names (`getName`, the `app` and `platform` loaders) [Lab: BuiltinLoadersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/BuiltinLoadersTest.java) and `ModuleLayer` [Src: JDK 25, java.lang.ModuleLayer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ModuleLayer.java). · Java 24: the Security Manager is permanently disabled [Doc: JEP 486](https://openjdk.org/jeps/486), so a class loader is not a security boundary (see the Security practice below).

> [!NOTE]
> **Framework vs language.** What the JDK guarantees: the three built-in loaders, parent delegation in `ClassLoader.loadClass`, identity by name and defining loader, and unloading only with the loader [Doc: JVMS 25 §5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3) [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7). What frameworks add, each as an ordinary `ClassLoader` subclass: Spring Boot's executable JAR starts the application in `org.springframework.boot.loader.launch.LaunchedClassLoader`, a parent-first `URLClassLoader` subclass over `BOOT-INF/classes` and `BOOT-INF/lib` [Src: spring-boot-loader 4.1.2, LaunchedClassLoader and JarLauncher](https://github.com/spring-projects/spring-boot/tree/v4.1.2/loader/spring-boot-loader/src/main/java/org/springframework/boot/loader/launch); and DevTools restarts the application in a fresh `RestartClassLoader`, which is child-first (it calls `findClass` before asking the parent) and [Src: spring-boot-devtools 4.1.2, RestartClassLoader](https://github.com/spring-projects/spring-boot/blob/v4.1.2/module/spring-boot-devtools/src/main/java/org/springframework/boot/devtools/restart/classloader/RestartClassLoader.java); the restart loader holds the project's own classes and "is thrown away and a new one is created" on each restart, while classes from third-party JARs stay in a *base* loader [Doc: Spring Boot 4.1.2 reference, Developer Tools, Restart vs Reload](https://github.com/spring-projects/spring-boot/blob/v4.1.2/documentation/spring-boot-docs/src/docs/antora/modules/reference/pages/using/devtools.adoc). DevTools itself is [20](20-spring-boot-autoconfiguration-and-config.md)'s; class-loader leaks apply to its restarts exactly as to an app server's redeploys.

### Best practices and anti-patterns

- Override `findClass`, not `loadClass`, when a loader only adds a place to find bytes, because the inherited `loadClass` already does the cache check, the delegation and the per-name locking [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java); override `loadClass` only to change the delegation order, and then keep `getClassLoadingLock` and `findLoadedClass`, because defining a name twice throws `LinkageError` [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java).
- Call `registerAsParallelCapable()` in every loader subclass that is safe for concurrent use, because without it the whole loader is one lock [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java).
- In a child-first loader, keep `java.*` and the shared API parent-first, because objects cross the boundary only through types both sides load from the same loader [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java).
- Pass the loader explicitly (`ServiceLoader.load(type, loader)`, `Class.forName(name, false, loader)`) in library code, and set the thread context class loader in a `try`/`finally` when calling into code that uses it, because the context loader is whatever the current thread happens to carry [Lab: ContextClassLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ContextClassLoaderTest.java).
- Give every plugin or deployment an explicit shutdown that unregisters listeners, removes `ThreadLocal` values, deregisters JDBC drivers, stops its threads and removes its shutdown hooks, because any one of them keeps the whole loader and all its classes alive [Lab: ClassUnloadingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassUnloadingTest.java) [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7); test it the way the lab does, with a `WeakReference` to the old loader.
- Do not assemble the class path from a shared directory on the host, because duplicate JARs are silently ordered and wildcard order is unspecified [Doc: java 25 man page, Standard Options for Java](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java); ship one artifact with one version of each library.
- **Security:** treat class loading as code execution: a loader that reads class files or JARs from a location an attacker can write, or from the network, runs the attacker's code with the application's full permissions, and since the Security Manager is permanently disabled [Doc: JEP 486](https://openjdk.org/jeps/486), separate loaders isolate class *names*, not privileges. Load plugins only from signed or checksummed artifacts in a directory the application cannot write, and run untrusted code in a separate process or container.

### Misconceptions and traps

- *"A class is identified by its fully qualified name."* It is identified by its binary name and its defining loader [Doc: JVMS 25 §5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3); the same bytes defined by two loaders are two classes, and casting between them fails [Lab: ClassIdentityTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassIdentityTest.java). The myth holds in an application with one class path, where every class has the same loader and the name is enough.
- *"Child-first loading lets a plugin replace `java.lang.String`."* `defineClass` refuses every `java.*` name outside the built-in loaders [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java) [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java), and since Java 9 a class path entry cannot add classes to a package a JDK module owns, because the built-in loaders look such a package up in its module and never search the class path for it [Doc: JEP 261, Class loaders](https://openjdk.org/jeps/261) [Src: JDK 25, jdk.internal.loader.BuiltinClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/loader/BuiltinClassLoader.java). The worry comes from delegation being described as a security mechanism; the real protection is the `java.*` check and module ownership, not the order of lookup.
- *"A class is unloaded when the program stops using it."* A class can be unloaded only when its defining loader is unreachable, never on its own, and never for bootstrap classes [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7); in the lab, one leftover object kept a whole plugin loader alive [Lab: ClassUnloadingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassUnloadingTest.java). The idea comes from treating classes like ordinary objects, which are collected one by one.
- *"The application class loader is a `URLClassLoader`, so I can add JARs to it at run time."* Once true: until Java 8. Now: it is an internal class and has no public `addURL` [Changed in Java 9: the application loader is no longer a `URLClassLoader`] [Doc: JEP 261, Class loaders](https://openjdk.org/jeps/261) [Lab: BuiltinLoadersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/BuiltinLoadersTest.java). Create a new `URLClassLoader` (or a `ModuleLayer`) for code added at run time.

Questions that drill this section: [Q08.14](#q08-14), [Q08.15](#q08-15), [Q08.16](#q08-16), [Q08.17](#q08-17), [Q08.18](#q08-18), [Q08.19](#q08-19); exercise [Ex08.1](#ex08-1) (a plugin host with isolated, unloadable plugin loaders).

## 6. Bytecode basics: `javap`, the constant pool and the invoke instructions
### The problem it solves

A pricing library changes `Prices.total()` from returning `int` to returning `long`, because totals started to overflow. The library team runs its tests, publishes the JAR, and the checkout service picks it up at the next deployment without being recompiled. The first checkout after the deployment fails with `java.lang.NoSuchMethodError: 'int Prices.total()'`. The developer on call opens the new library's source, finds `public static long total()` right there, and cannot see what is missing: the method exists, has the same name and takes the same (zero) arguments. In the same incident, the stack trace of a second error points at a frame called `lambda$parser$0`, a method that appears nowhere in the source. Both puzzles disappear once you read what the compiled code actually says: the checkout class does not call "`total`", it calls "`total` with descriptor `()I`" (no arguments, returns `int`), and the library no longer has that method; and the lambda's body was compiled into a private method with a generated name. This section is about reading that compiled form: the constant pool that holds every name a class uses, the descriptors that make a method reference exact, the stack machine that runs a method body, and the five instructions that call methods.

### Mental model

Think of a class file as a recipe written for a cook who only has a stack of plates. Every instruction either puts a value on top of the stack, takes values off the top, combines them and puts the result back, or moves a value between the stack and a row of numbered drawers (the local variables). The recipe never names another recipe by its page number; it points into an index at the front of the book, where each entry says "the recipe called `total`, in the book `Prices`, that takes nothing and gives back an `int`". When the cook first reaches that line, someone looks the entry up and pins the page (resolution, [§4](#4-class-loading-linking-and-initialization)); if the book now has only a `total` that gives back a `long`, the lookup fails, however close the match. `invokedynamic` is the one line that says "the first time you get here, phone this number and ask which recipe to use": the answer is pinned to that line, and later visits go straight to the recipe.

```mermaid
sequenceDiagram
    participant S as "invokedynamic call site"
    participant JVM
    participant B as "bootstrap method"
    participant T as "target MethodHandle"
    Note over S,T: first execution
    S->>JVM: resolve this call site
    JVM->>B: invoke (Lookup, name, MethodType, static args)
    B-->>JVM: CallSite (holds the target)
    JVM->>S: bind the CallSite to this instruction
    S->>T: invoke target
    Note over S,T: every later execution
    S->>T: invoke target directly (no bootstrap)
```

What to notice: the bootstrap method runs once per call site, not once per call; everything it decided is captured in the `CallSite` that the JVM binds to that one instruction.

### How it actually works

**What a class file contains.** A class file is a single `ClassFile` structure: a magic number, the minor and major version (which [01 §1](01-java-oop-fundamentals.md#1-how-java-runs) and [Q01.03](01-java-oop-fundamentals.md#q01-03) cover), the constant pool, the access flags, `this_class` and `super_class`, the interfaces, the fields, the methods, and the class's attributes [Doc: JVMS 25 §4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.1). Each method that has a body carries a `Code` attribute holding its bytecode together with `max_stack`, the deepest the operand stack ever gets in that method, and `max_locals`, the size of its local variable array; the bytecode itself (`code_length`) must be shorter than 65536 bytes [Doc: JVMS 25 §4.7.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.7.3).

**The constant pool and symbolic references.** Every class, method, field, string and numeric constant a class mentions is an entry in its constant pool: `CONSTANT_Class`, `CONSTANT_Methodref`, `CONSTANT_InterfaceMethodref`, `CONSTANT_Fieldref`, `CONSTANT_NameAndType`, `CONSTANT_Utf8` and so on [Doc: JVMS 25 §4.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.4). A call instruction carries only a two-byte index into that pool, and the entry it points to is a *symbolic reference*: a class name, a method name and a descriptor, never an address [Doc: JVMS 25 §6.5 invokevirtual](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.invokevirtual). In the lab, the pool of a class that calls `size()` through an `ArrayList` and through a `List` holds `java/util/ArrayList.size:()I` as a `Methodref` and `java/util/List.size:()I` as an `InterfaceMethodref` [Lab: ConstantPoolTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/ConstantPoolTest.java). The JVM turns a symbolic reference into a direct one when it resolves it, lazily in HotSpot ([§4](#4-class-loading-linking-and-initialization)); that is the moment a missing method surfaces. The pool kinds for method handles, method types and `invokedynamic` arrived with class-file version 51.0 (Java 7), and `CONSTANT_Dynamic` with 55.0 (Java 11) [Doc: JVMS 25 §4.4, Table 4.4-B](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.4).

**Descriptors.** A field descriptor is one character per primitive type (`B` byte, `C` char, `D` double, `F` float, `I` int, `J` long, `S` short, `Z` boolean), `L<binary name>;` for a class type and a leading `[` per array dimension; a method descriptor is the parameter descriptors in parentheses followed by the return descriptor, `V` for `void` [Doc: JVMS 25 §4.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.3). In the lab, `int perimeter(int, int)` is `(II)I`, `long scaled(long, int)` is `(JI)J`, `int interfaceCall(List<String>)` is `(Ljava/util/List;)I`, and a static factory returning `CallSites` is `()Ldev/interview/jvm/m08/s06/CallSites;` [Lab: ConstantPoolTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/ConstantPoolTest.java). Two facts follow. The return type is part of the descriptor, so a method reference names its return type as well as its parameters. And type arguments are not: `List<String>` is just `Ljava/util/List;`, because the generic form lives in a separate `Signature` attribute that only the compiler and reflection read ([Q03.14](03-java-generics.md#q03-14)).

**A frame is a stack machine.** Each method invocation gets a frame with a local variable array and an operand stack; instructions take their operands from the stack and push their results back on it [Doc: JVMS 25 §2.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6). Parameters arrive in the first local variables: in an instance method, "local variable 0 is always used to pass a reference to the object on which the instance method is being invoked" (`this`), and the parameters follow from slot 1; a `long` or a `double` "occupies two consecutive local variables" [Doc: JVMS 25 §2.6.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6.1). These are the same frames whose memory [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory) placed on the thread stack. Walk through `perimeter(width, height)`, whose body is `int sum = width + height; return sum * 2;`; javac compiled it to these eight instructions [Lab: FrameLayoutTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/FrameLayoutTest.java):

| Offset | Instruction | Operand stack after it (top on the right) | Locals |
|---|---|---|---|
| 0 | `iload_0` | `width` | 0 = width, 1 = height |
| 1 | `iload_1` | `width, height` | |
| 2 | `iadd` | `width+height` | |
| 3 | `istore_2` | (empty) | 2 = sum |
| 4 | `iload_2` | `sum` | |
| 5 | `iconst_2` | `sum, 2` | |
| 6 | `imul` | `sum*2` | |
| 7 | `ireturn` | (returned to the caller) | |

The stack is never deeper than two values and the method uses three slots, so javac wrote `max_stack` 2 and `max_locals` 3. For `scaled(long value, int factor)` the lab reads `max_locals` 5: `value` takes slots 0 and 1, `factor` slot 2 and the `long` result slots 3 and 4; and `max_stack` 4, because two `long`s are on the stack before `lmul` [Lab: FrameLayoutTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/FrameLayoutTest.java). In an instance method the first instruction that touches the object is `aload_0`, the load of `this` [Lab: FrameLayoutTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/FrameLayoutTest.java). This stack machine is the contract between `javac` and the JVM; what the JIT compiler turns it into is [10 § 1](10-jvm-performance-and-troubleshooting.md#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)'s.

**Reading it with `javap`.** `javap` "disassembles one or more class files": `-c` prints the instructions, `-v` (`-verbose`) prints additional information about the class, `-p` (`-private`) shows all members including private ones, `-s` prints the descriptors, `-l` the line and local variable tables, and `-constants` the values of `static final` constants [Doc: javap 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javap.html). In the lab, `-v` adds the constant pool, a `stack=… locals=… args_size=…` line per method and the `BootstrapMethods` attribute [Lab: JavapOutputTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/JavapOutputTest.java). Each call is printed with its constant-pool index and, as a comment, the symbolic reference it names, for example `invokevirtual #20 // Method java/util/ArrayList.size:()I` [Lab: JavapOutputTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/JavapOutputTest.java).

**The five invoke instructions.** Which instruction a call compiles to depends on how the call is written, not on the method that finally runs [Doc: JVMS 25 §6.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.invokevirtual). In the lab javac 25 emitted [Lab: InvokeInstructionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeInstructionsTest.java):

| Instruction | What javac uses it for | How the method that runs is chosen |
|---|---|---|
| `invokestatic` | `String.valueOf(value)`: static methods | The resolved method itself; the class that declares it is initialized first if it is not yet ([§4](#4-class-loading-linking-and-initialization)) [Doc: JVMS 25 §6.5 invokestatic](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.invokestatic) |
| `invokespecial` | `new CallSites()` (`<init>`, after `new` and `dup`), the implicit `super()` in a constructor, `super.describe()` | No dispatch on the receiver: the resolved method, or for `super.` calls the first match upward from the direct superclass [Doc: JVMS 25 §6.5 invokespecial](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.invokespecial) |
| `invokevirtual` | `items.size()` on an `ArrayList`; since Java 11 also calls to private methods of the same class | Selected from the receiver's run-time class [Doc: JVMS 25 §6.5 invokevirtual](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.invokevirtual) |
| `invokeinterface` | `items.size()` on a `List` | Selected from the receiver's run-time class; an abstract selection throws `AbstractMethodError` [Doc: JVMS 25 §6.5 invokeinterface](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.invokeinterface) |
| `invokedynamic` | lambdas, string concatenation, pattern `switch` | Whatever target the call site's bootstrap method returned when the site was linked [Doc: JVMS 25 §6.5 invokedynamic](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.invokedynamic) |

How `invokevirtual` and `invokeinterface` select a method from the receiver's class (JVMS §5.4.6), and how HotSpot implements that with vtables and itables, is [01 §8](01-java-oop-fundamentals.md#8-polymorphism-overloading-overriding-and-dispatch)'s, with [Q01.21](01-java-oop-fundamentals.md#q01-21). The private-method row is the one that changed: nest-based access control lets javac use `invokevirtual` "for private non-interface, nestmate instance methods" instead of `invokespecial` [Doc: JEP 181](https://openjdk.org/jeps/181). In the lab, the same `private int step()` call compiles to `invokespecial Counter.step()I` with `--release 10` and to `invokevirtual Counter.step()I` by default [Lab: InvokeInstructionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeInstructionsTest.java); the private method is still never overridden ([01 §8](01-java-oop-fundamentals.md#8-polymorphism-overloading-overriding-and-dispatch)).

**`invokedynamic`: a call site linked by user code.** The constant-pool entry of an `invokedynamic` instruction is a dynamically-computed call site: a name, a method descriptor, and a bootstrap method with its static arguments, listed in the class's `BootstrapMethods` attribute [Doc: JVMS 25 §4.7.23](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.7.23). The first time the instruction runs, the JVM resolves the reference by invoking the bootstrap method with a `MethodHandles.Lookup` for the caller, the name, the `MethodType` and the static arguments; the bootstrap method returns a `java.lang.invoke.CallSite` [Doc: JVMS 25 §5.4.3.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.3.6). The `CallSite` "is considered 'bound' to this specific `invokedynamic` instruction", and each execution invokes its target method handle as if by `invokeExact` [Doc: JVMS 25 §6.5 invokedynamic](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.invokedynamic). "Subsequent attempts to resolve the symbolic reference always succeed trivially and result in the same entity produced by the initial resolution" [Doc: JVMS 25 §5.4.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.3). The lab generates a class with two call sites whose bootstrap method counts its calls: three executions of the first site ran the bootstrap method once, and the second site ran it once more [Lab: InvokeDynamicLinkageTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeDynamicLinkageTest.java). If several threads reach an unlinked site at once, the bootstrap method "may be invoked concurrently", and the JVM "chooses the result of one invocation and installs it visibly to all threads" [Doc: JVMS 25 §5.4.3.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.3.6). A `ConstantCallSite` binds the instruction permanently; a `MutableCallSite` or `VolatileCallSite` can later be relinked to another target of the same type [Src: JDK 25, java.lang.invoke.CallSite](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/CallSite.java).

javac uses `invokedynamic` wherever the best translation should be chosen by the JDK at run time rather than frozen into the class file. In the lab, a lambda links through `LambdaMetafactory.metafactory`, `name + "=" + count` through `StringConcatFactory.makeConcatWithConstants`, and a pattern `switch` through `SwitchBootstraps.typeSwitch`, and `javap -v` lists all three in the `BootstrapMethods` attribute [Lab: InvokeInstructionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeInstructionsTest.java) [Lab: JavapOutputTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/JavapOutputTest.java). What each of those bootstrap methods builds belongs to its own module: lambdas to [05 §2](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final) and [Q05.05](05-java-lambdas-streams-optional.md#q05-05), concatenation to [Q06.17](06-java-exceptions-strings-io.md#q06-17), pattern `switch` to [07 §5](07-java-modern-language-features.md#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness). The method handles a bootstrap method returns are [§7](#7-reflection-methodhandles-and-their-cost)'s.

**Binary compatibility: callers link against descriptors.** Because a call names its target by class, name and descriptor, "changing the result type of a method … has the combined effect of deleting the old method and adding a new method with the new result type" [Doc: JLS 25 §13.4.15](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.15). In the lab, `Checkout` compiled against `int total()` refers to `Prices.total:()I`, the same source compiled against `long total()` refers to `Prices.total:()J`, and running the first `Checkout` with the second `Prices` throws `NoSuchMethodError` with the message `'int Prices.total()'` [Lab: BinaryCompatibilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/BinaryCompatibilityTest.java). Interfaces have a subtler rule: "adding an `abstract`, `private`, or `static` method to an interface does not break compatibility with pre-existing binaries" [Doc: JLS 25 §13.5.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.5.4), so an old implementation still loads and links; it fails only when the new method is called on it, because `invokeinterface` throws `AbstractMethodError` when the selected method is abstract [Doc: JVMS 25 §6.5 invokeinterface](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.invokeinterface). In the lab the message is `Receiver class Legacy does not define or inherit an implementation of the resolved method 'abstract java.lang.String version()' of interface Plugin.`, and the same old class returns the default's value once the new method is a `default` method [Lab: BinaryCompatibilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/BinaryCompatibilityTest.java), which is binary compatible [Doc: JLS 25 §13.5.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.5.7).

**Methods the source never declared.** javac adds methods of its own, marked `ACC_SYNTHETIC`. A lambda's body becomes a private static method named after the enclosing method: in the lab, `parser`'s lambda is `lambda$parser$0` with descriptor `(Ljava/lang/String;)Ljava/lang/Integer;` (the captured `text` became a parameter), and a `NumberFormatException` thrown inside the lambda has that name in its stack trace [Lab: InvokeInstructionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeInstructionsTest.java). A record implementing `Comparable<Version>` gets a second `compareTo`, the bridge `compareTo(Object)` flagged `ACC_BRIDGE` and `ACC_SYNTHETIC`, whose body is `aload_0, aload_1, checkcast, invokevirtual, ireturn`: it casts and calls the real method [Lab: BridgeMethodTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/BridgeMethodTest.java). Why erasure needs bridges is [03 §5](03-java-generics.md#5-type-erasure-and-bridge-methods)'s.

**Reading and writing class files in code: the Class-File API.** `java.lang.classfile` is a standard API "for parsing, generating, and transforming Java class files" [Final since Java 24, JEP 484] [Doc: JEP 484](https://openjdk.org/jeps/484), previewed in Java 22 ([JEP 457](https://openjdk.org/jeps/457)) and 23 ([JEP 466](https://openjdk.org/jeps/466)). Its reason to exist is version skew: frameworks bundle libraries such as ASM, and because the class-file format now changes with the six-month release cadence, "the ASM version for JDK N cannot finalize until after JDK N finalizes" [Doc: JEP 484](https://openjdk.org/jeps/484); an API shipped inside the JDK always reads the JDK's own class-file version. Every bytecode fact in this section's lab is read with it (`ClassFile.of().parse(bytes)`, then the methods, their instructions and the constant pool), and the `invokedynamic` class above is written with it, because the Java language has no syntax for an arbitrary `invokedynamic` [Lab: InvokeDynamicLinkageTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeDynamicLinkageTest.java).

### Code

The approach: never guess what a class file says; compile a small class, read its bytecode, and assert it. Three experiments cover the section.

1. Disassemble a two-method class with `javap -c -v -p` and match each instruction to the stack walk-through above.
2. Write a class with two `invokedynamic` call sites using the Class-File API, point them at a bootstrap method that counts its calls, and run each site several times.
3. Compile a caller against one version of a library, run it against another, and read the error.

The class for experiment 1:

```java
package dev.interview.jvm.m08.s06;

// Two small methods whose bytecode §6 walks through: the operand stack, the local variable slots, and a long that
// takes two slots.
public final class StackMachine {

    private StackMachine() {}

    public static int perimeter(int width, int height) {
        int sum = width + height;
        return sum * 2;
    }

    public static long scaled(long value, int factor) {
        long result = value * factor;
        return result;
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/s06/StackMachine.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/s06/StackMachine.java)</sub>

`javap -c -v -p -cp labs/jvm/target/classes dev.interview.jvm.m08.s06.StackMachine` on JDK 25.0.5.1, shortened (`…`); the lines shown are the ones [Lab: JavapOutputTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/JavapOutputTest.java) asserts or that the text discusses. The class was compiled with `-parameters`, which is why the parameter names appear in the pool:

```text
  major version: 69
Constant pool:
   #1 = Methodref          #2.#3          // java/lang/Object."<init>":()V
   …
  #14 = Utf8               perimeter
  #15 = Utf8               (II)I
   …
  public static int perimeter(int, int);
    descriptor: (II)I
    flags: (0x0009) ACC_PUBLIC, ACC_STATIC
    Code:
      stack=2, locals=3, args_size=2
         0: iload_0
         1: iload_1
         2: iadd
         3: istore_2
         4: iload_2
         5: iconst_2
         6: imul
         7: ireturn
  …
  public static long scaled(long, int);
    descriptor: (JI)J
    flags: (0x0009) ACC_PUBLIC, ACC_STATIC
    Code:
      stack=4, locals=5, args_size=2
         0: lload_0
         1: iload_2
         2: i2l
         3: lmul
         4: lstore_3
         5: lload_3
         6: lreturn
```

For experiment 2, the bootstrap method has the shape the JVM calls (a `Lookup`, the call site's name and its `MethodType`) and returns a `ConstantCallSite` around the target:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/s06/CountingBootstrap.java
    public static CallSite bootstrap(MethodHandles.Lookup caller, String name, MethodType type)
            throws ReflectiveOperationException {
        LINKS.incrementAndGet();
        MethodHandle target = MethodHandles.lookup().findStatic(CountingBootstrap.class, "greeting", type);
        return new ConstantCallSite(target);
    }
```

The writer builds a class whose methods `first()` and `second()` each contain one `invokedynamic` naming that bootstrap method, followed by `areturn`:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/s06/IndyClassWriter.java
    public static byte[] write(String className, String bootstrapName) {
        DirectMethodHandleDesc bootstrap = MethodHandleDesc.ofMethod(
                DirectMethodHandleDesc.Kind.STATIC, BOOTSTRAP_OWNER, bootstrapName, BOOTSTRAP_TYPE);
        return ClassFile.of().build(ClassDesc.of(className), clazz -> {
            withCallSite(clazz, "first", bootstrap);
            withCallSite(clazz, "second", bootstrap);
        });
    }

    private static void withCallSite(ClassBuilder clazz, String methodName, DirectMethodHandleDesc bootstrap) {
        int flags = AccessFlag.PUBLIC.mask() | AccessFlag.STATIC.mask();
        clazz.withMethodBody(
                methodName,
                RETURNS_STRING,
                flags,
                code -> code.invokedynamic(DynamicCallSiteDesc.of(bootstrap, "greeting", RETURNS_STRING))
                        .areturn());
    }
```

The test loads the generated class in a fresh loader ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s `InMemoryClassLoader`) and counts bootstrap calls. The counter is a delta, so the test does not depend on what other tests linked before it:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeDynamicLinkageTest.java
    void callSite_isLinkedOncePerSite() throws Exception {
        Class<?> generated = generate("bootstrap");
        Method first = generated.getMethod("first");
        Method second = generated.getMethod("second");
        int before = CountingBootstrap.links();

        for (int i = 0; i < 3; i++) {
            assertThat(first.invoke(null)).isEqualTo("linked");
        }
        int afterFirst = CountingBootstrap.links();
        assertThat(second.invoke(null)).isEqualTo("linked");

        assertThat(afterFirst - before).isEqualTo(1);
        assertThat(CountingBootstrap.links() - before).isEqualTo(2);
    }
```

For experiment 3, the test compiles `Checkout` against `Prices` version 1, takes `Prices` from a build of version 2, and runs the mix in a fresh loader, as a deployment that upgraded only the library JAR would:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/s06/BinaryCompatibilityTest.java
    private static final String PRICES_V1 = """
            public class Prices {
                public static int total() { return 10; }
            }
            """;
    private static final String PRICES_V2 = """
            public class Prices {
                public static long total() { return 10L; }
            }
            """;
    private static final String CHECKOUT = """
            public class Checkout {
                public static long run() { return Prices.total(); }
            }
            """;

    @Test
    @DisplayName("M08 §6 · calling a method whose return type changed throws NoSuchMethodError")
    void changedReturnType_throwsNoSuchMethodError() throws Exception {
        Map<String, byte[]> deployed = merge(compile(PRICES_V1, CHECKOUT), "Checkout", compile(PRICES_V2), "Prices");
        Class<?> checkout = load(deployed, "Checkout");

        assertThatThrownBy(() -> checkout.getMethod("run").invoke(null))
                .cause()
                .isInstanceOf(NoSuchMethodError.class)
                .hasMessage("'int Prices.total()'");
    }
```

The source of `Checkout` compiles against both versions (an `int` widens to the `long` that `run` returns), which is exactly why the incident in "The problem it solves" looks impossible from the source.

### Failure modes and operations

- **`NoSuchMethodError` after recompiling only one side.** The caller's descriptor no longer matches any method of the class it runs against, because a return or parameter type changed or the method was deleted [Doc: JLS 25 §13.4.12](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.12) [Doc: JLS 25 §13.4.15](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.15) [Lab: BinaryCompatibilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/BinaryCompatibilityTest.java). It surfaces at the first execution of the call, because resolution is lazy in HotSpot ([§4](#4-class-loading-linking-and-initialization)), so a rarely used code path can fail days after the deployment. Evidence: the message is the missing descriptor in readable form (`'int Prices.total()'`); `javap -c -p` on the caller shows the reference it holds, and `javap -s -p` on the library class shows the descriptors it offers. Which JAR the class came from is [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s production scenario.
- **`AbstractMethodError`.** An implementation compiled against an older interface is called through a method the interface gained later as `abstract` [Lab: BinaryCompatibilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/BinaryCompatibilityTest.java). It links and loads fine, so it passes start-up checks and fails on the first call [Doc: JLS 25 §13.5.4](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.5.4). Adding the method as `default` instead keeps old implementations working; a `default` method can still cause `IncompatibleClassChangeError` when a class inherits the same default method from two unrelated interfaces [Doc: JLS 25 §13.5.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.5.7).
- **`BootstrapMethodError`.** A bootstrap method that throws an exception that is not an `Error` makes resolution fail "with a `BootstrapMethodError` whose cause is the thrown exception" [Doc: JVMS 25 §5.4.3.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.3.6); the JDK's wrapper uses the message `bootstrap method initialization exception` [Src: JDK 25, java.lang.invoke.BootstrapMethodInvoker](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/BootstrapMethodInvoker.java). Because the error is a `LinkageError`, the call site keeps failing with it and the bootstrap method never runs again [Doc: JVMS 25 §5.4.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.3). HotSpot records only the error's class and message for the site, so in the lab the second failure is a `BootstrapMethodError` with no cause [Lab: InvokeDynamicLinkageTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeDynamicLinkageTest.java) [Src: HotSpot jdk-25-ga, cpCache.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/cpCache.cpp): the root cause is in the *first* stack trace only, so make sure first occurrences are logged. Errors that are not linkage errors, such as an `OutOfMemoryError` inside the bootstrap method, are not recorded and the next execution tries again [Src: HotSpot jdk-25-ga, linkResolver.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/interpreter/linkResolver.cpp).
- **`code too large`.** A method's bytecode must stay under 65536 bytes [Doc: JVMS 25 §4.7.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.7.3), and a static initializer counts as a method. In the lab, a class whose `static final int[]` initializer lists 20,000 values fails to compile with `compiler.err.limit.code` [Lab: InvokeInstructionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeInstructionsTest.java); code generators (lookup tables, template engines, large `switch` statements) hit it first. Move the data into a resource file read at start-up.
- **Bytecode tools lagging the JDK.** A framework or agent that reads or writes class files with a bundled library must know the newest class-file version; JEP 484 names this delay as the reason the Class-File API exists [Doc: JEP 484](https://openjdk.org/jeps/484). After a JDK upgrade or a higher `--release`, check that every bytecode-processing dependency (agents, mocking and proxy libraries, coverage tools) supports the new version before rolling out.
- **What runs may not be what `javap` shows.** A Java agent's `ClassFileTransformer` is "invoked before the class is defined by the Java virtual machine" and can replace the bytes [Src: JDK 25, java.lang.instrument.ClassFileTransformer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.instrument/share/classes/java/lang/instrument/ClassFileTransformer.java), so `javap` on the JAR shows the bytecode before transformation; the classes behind lambdas are hidden classes generated at run time, with no file at all ([05 §2](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final)).
- **Under load.** Linking an `invokedynamic` site is a one-time cost at its first execution [Lab: InvokeDynamicLinkageTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeDynamicLinkageTest.java), so it shows up during start-up and warm-up, not in steady-state traffic. When many threads hit a new site together, each may run the bootstrap method and all but one result are discarded [Doc: JVMS 25 §5.4.3.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.3.6); a custom bootstrap method must therefore be thread-safe and free of side effects that must happen once. Start-up cost and the ahead-of-time cache are [10 § 3](10-jvm-performance-and-troubleshooting.md#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)'s.
- **Configuration and deployment.** Build with `--release` equal to the oldest runtime you deploy ([01 §1](01-java-oop-fundamentals.md#1-how-java-runs)), rebuild every consumer when a library's public signatures change, and deploy a library and its callers from one build where you can: binary compatibility is a property of the pair of class files, and only a build of both sides together checks it.

> [!NOTE]
> **Version notes.** Java 7: `invokedynamic` and the `MethodHandle`, `MethodType` and `InvokeDynamic` constant-pool entries (class-file version 51.0) [Doc: JVMS 25 §4.4, Table 4.4-B](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.4), specified by JSR 292 [Doc: JSR 292](https://jcp.org/en/jsr/detail?id=292). · Java 8: lambdas compile to `invokedynamic` ([05 §2](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final)). · Java 9: string concatenation compiles to `invokedynamic` [Doc: JEP 280](https://openjdk.org/jeps/280) ([Q06.17](06-java-exceptions-strings-io.md#q06-17)). · Java 11: [Changed in Java 11: private methods of a class are called with `invokevirtual`, not `invokespecial`] [Doc: JEP 181](https://openjdk.org/jeps/181) [Lab: InvokeInstructionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeInstructionsTest.java); dynamic constants, `CONSTANT_Dynamic`, loaded through a bootstrap method "just as linking an `invokedynamic` call site delegates linkage to a bootstrap method" (class-file version 55.0) [Doc: JEP 309](https://openjdk.org/jeps/309). · Java 21: pattern `switch` links through `SwitchBootstraps` ([07 §5](07-java-modern-language-features.md#5-pattern-matching-for-switch-guards-dominance-null-and-exhaustiveness)). · Java 24: the Class-File API is final [Final since Java 24, JEP 484] [Doc: JEP 484](https://openjdk.org/jeps/484), after previews in Java 22 and 23; before it, reading bytecode in code meant ASM, BCEL or Javassist.

### Best practices and anti-patterns

- When you see `NoSuchMethodError` or `AbstractMethodError`, compare descriptors with `javap -c -p` on the caller and `javap -s -p` on the class it runs against before reading any source, because the JVM matches the class file's descriptor, not the source's method name [Lab: BinaryCompatibilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/BinaryCompatibilityTest.java).
- In a published library, never change the parameter or return types of a public method in place; add a new method and deprecate the old one, because a changed descriptor deletes the old method for every caller that was not rebuilt [Doc: JLS 25 §13.4.15](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.15).
- Add methods to a published interface as `default` methods, because an `abstract` addition compiles and links against old implementations and then fails at the first call with `AbstractMethodError` [Lab: BinaryCompatibilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/BinaryCompatibilityTest.java).
- Read or generate bytecode with `java.lang.classfile` in new code on Java 24 and later, and test what `javac` emits with it instead of parsing `javap` text, because the API tracks the JDK's own class-file version [Doc: JEP 484](https://openjdk.org/jeps/484) and its model is typed (this section's tests use it throughout).
- Write a bootstrap method so that running it twice is harmless, because concurrent first executions may each run it and only one result is kept [Doc: JVMS 25 §5.4.3.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.3.6).
- Keep generated methods and static initializers small, and keep large tables in resources, because a method body is limited to 65535 bytes [Doc: JVMS 25 §4.7.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.7.3).
- Do not reshape source code to avoid lambdas or `invokedynamic` for speed, because each call site is linked once [Lab: InvokeDynamicLinkageTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeDynamicLinkageTest.java) and any remaining cost is a measurement question for [10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies).
- **Security:** treat generated bytecode as code you are executing: a class or a bootstrap method built from untrusted input runs with the application's full permissions, and the Security Manager that could once restrict it is permanently disabled [Doc: JEP 486](https://openjdk.org/jeps/486). Generate classes only from templates you control, never splice untrusted strings into class names, method names or descriptors, and leave bytecode verification ([§4](#4-class-loading-linking-and-initialization)) to the JVM rather than working around `VerifyError`.

### Misconceptions and traps

- *"`javap` decompiles a class back to Java."* It disassembles: the man page's own description is "disassemble one or more class files" [Doc: javap 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javap.html), and the output is instructions and constant-pool entries [Lab: JavapOutputTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/JavapOutputTest.java). The myth comes from IDEs, which show decompiled Java for a class without source and put it next to `javap` in the same menu.
- *"A method is identified by its name and parameter types, so changing only the return type is safe."* That is the rule for overloading in source; the class file's method reference includes the return type, and changing it breaks every caller that is not recompiled [Doc: JLS 25 §13.4.15](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.4.15) [Lab: BinaryCompatibilityTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/BinaryCompatibilityTest.java). The myth exists because inside one build everything is recompiled together and the change looks free.
- *"`invokedynamic` is slow because the call is decided at run time on every call."* The bootstrap method runs once per call site; later executions invoke the bound target directly [Doc: JVMS 25 §5.4.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.3) [Lab: InvokeDynamicLinkageTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeDynamicLinkageTest.java). What that call costs once the JIT has compiled it is a measurement question for [10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies), not something the opcode tells you. The myth comes from the word "dynamic" and from reflection, which does look things up by name.
- *"`invokeinterface` is always slower than `invokevirtual`."* The instruction names the lookup rule (an interface method vs a class method), not its cost; HotSpot implements both with method tables ([01 §8](01-java-oop-fundamentals.md#8-polymorphism-overloading-overriding-and-dispatch)), and what either costs after JIT compilation is a measurement question for [10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies), with no general answer. The myth comes from reading the selection rule as a cost: for an interface method it may also search superinterfaces ([01 §8](01-java-oop-fundamentals.md#8-polymorphism-overloading-overriding-and-dispatch)), which sounds slower than following one superclass chain.
- *"Calls to private methods compile to `invokespecial`."* Once true: until Java 10. Now: javac 25 emits `invokevirtual` for a private method of the same class, and still emits `invokespecial` when compiling with `--release 10` [Changed in Java 11: private methods of a class are called with `invokevirtual`] [Doc: JEP 181](https://openjdk.org/jeps/181) [Lab: InvokeInstructionsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s06/InvokeInstructionsTest.java). Older books and many answers predate nestmates; the method is still selected directly, never overridden ([01 §8](01-java-oop-fundamentals.md#8-polymorphism-overloading-overriding-and-dispatch)).

Questions that drill this section: [Q08.20](#q08-20), [Q08.21](#q08-21); [Ex08.3](#ex08-3) works with method types and descriptors.

## 7. Reflection, `MethodHandle`s and their cost
### The problem it solves

An export service turns any domain object into a CSV row. Its author did not want to write a mapper per type, so the exporter takes the object, calls `getClass().getDeclaredMethods()`, keeps the getters, and calls each one with `Method.invoke`. It worked in tests. In production three things went wrong. When a getter threw, the log said only `java.lang.reflect.InvocationTargetException` with no message, and the real exception was one `getCause()` away, where nobody looked. After a JDK upgrade, a call to `setAccessible(true)` on a field of a JDK class started throwing `InaccessibleObjectException` at start-up. And once traffic grew, the CPU profile showed the export spending its time in `getDeclaredMethods` and its array copies, not in the getters. None of these is visible in the source, because reflection moves the compiler's work (finding the method, checking access, matching argument types, propagating exceptions) to run time, and does part of it on every call. Frameworks cannot avoid that: a dependency-injection container, a test runner or a JSON mapper must call code that did not exist when the framework was compiled. This section is about how that run-time path works, which parts happen once and which happen on every call, and how method handles let you pay the lookup and the access check once.

### Mental model

Reflection is visiting someone in an office building by asking at reception every time. The receptionist looks the person up by name (the lookup), checks your badge (the access check), puts your message in an envelope (the `Object[]` of boxed arguments), and if the person you visit throws something at you, you receive a note saying "your visit raised an exception" with the real thing attached (`InvocationTargetException`). A method handle is a direct line you are given once, after reception has checked your badge: the line is typed (it only accepts the exact call it was issued for), anyone you hand it to can use it without a further check, and whatever the other side throws reaches you as is. A method handle kept in a `static final` field is a line the JIT can wire into the calling code. Hidden classes are the rooms a framework builds for itself at run time: they have no entry in the building directory, so only the holder of their key can reach them.

### How it actually works

**The `Class` object is the entry point.** Every loaded type is represented by one `java.lang.Class` object per defining loader ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)), and every reflective operation starts from it. There are three ways to get one: `obj.getClass()` for an object's run-time class, a class literal (`Invoice.class`) checked by the compiler, and `Class.forName(name)` for a name known only at run time. In the lab all three return the same object [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java). `Class.forName(String)` also initializes the class, unlike a class literal ([§4](#4-class-loading-linking-and-initialization)).

**Introspection.** From the `Class` object you can list members: `getMethods()` returns the public methods, inherited ones included, and `getDeclaredMethods()` returns every method the class itself declares, private ones included but inherited ones excluded [Doc: Java 25 API, Class.getDeclaredMethods](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#getDeclaredMethods()). Each `Method` reports its modifiers, parameter types and return type, and its generic types too, read from the `Signature` attribute that erasure leaves in the class file ([Q03.14](03-java-generics.md#q03-14)): in the lab `tags()` has the return type `java.util.List` and the generic return type `java.util.List<java.lang.String>`. A record's components, in declaration order, come from `getRecordComponents()` [Doc: Java 25 API, Class.getRecordComponents](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#getRecordComponents()); in the lab `Line(String sku, int quantity)` reports `sku` and `quantity`, the second of type `int` [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java).

**Every lookup returns copies.** The JDK caches a class's reflective members in a `ReflectionData` object held through a `SoftReference` from the `Class` object, and rebuilds it when the reference has been cleared or the class has been redefined; but `getDeclaredMethods()` returns `copyMethods(...)` of that cache, a new array holding a new `Method` object for each element, and `getMethod` and `getDeclaredMethod` return a copy too [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java). In the lab two calls to `getDeclaredMethods()` return different arrays with equal contents, two `getDeclaredMethod("auditTag")` calls return equal but distinct objects, and `setAccessible(true)` on one of them leaves the other inaccessible [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java). Each lookup therefore allocates, and the accessibility flag belongs to the `Method` object you hold, not to the method.

**Calling through `Method.invoke`.** `invoke(target, args...)` takes the arguments as an `Object[]`: "individual parameters are automatically unwrapped to match primitive formal parameters", both kinds are "subject to method invocation conversions", a primitive result "is first appropriately wrapped in an object", an exception thrown by the method is wrapped in `InvocationTargetException`, and invoking a static method initializes its class [Doc: Java 25 API, Method.invoke](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/Method.html#invoke(java.lang.Object,java.lang.Object...)). In the lab `addLine(int, long)` called with `2` and `150` returns a `Long` of `300` (the boxed `Integer` 150 is unboxed and widened to `long`), and a wrong argument fails only at the call: a `String` gives `IllegalArgumentException: argument type mismatch`, a missing argument `wrong number of arguments: 1 expected: 2`, and `null` for the `int` parameter an `IllegalArgumentException` [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java). When the target throws `IllegalStateException`, `invoke` throws an `InvocationTargetException` whose own message is `null` and whose cause is the original exception [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java).

**Access is checked on every call.** Finding a private method succeeds; calling it is what is checked. `Method.invoke` runs `checkAccess` against the caller class on each call unless the object's `override` flag (set by `setAccessible(true)`) is on; `AccessibleObject` caches the last caller that passed so that a repeat call by the same class takes a quick path [Src: JDK 25, java.lang.reflect.Method](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/reflect/Method.java) [Src: JDK 25, java.lang.reflect.AccessibleObject](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/reflect/AccessibleObject.java). In the lab `getDeclaredMethod("auditTag")` works from the test class, `invoke` throws `IllegalAccessException: class dev.interview.jvm.m08.s07.AccessChecksTest cannot access a member of class dev.interview.jvm.m08.s07.Invoice with modifiers "private"`, and after `setAccessible(true)` the same call returns `audit:acme` [Lab: AccessChecksTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/AccessChecksTest.java).

**Modules bound `setAccessible`.** `setAccessible(true)` succeeds only where the caller could have access anyway or the target's package is *open* to the caller's module; "all packages in unnamed and open modules are open to all modules", so on the class path it always works for class-path classes [Doc: Java 25 API, AccessibleObject.setAccessible](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/AccessibleObject.html#setAccessible(boolean)). For JDK classes it does not: in the lab, `String`'s private `value` field throws `InaccessibleObjectException: Unable to make field private final byte[] java.lang.String.value accessible: module java.base does not "opens java.lang" to unnamed module @…`, and `trySetAccessible()` returns `false` instead of throwing [Lab: AccessChecksTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/AccessChecksTest.java) [Doc: Java 25 API, AccessibleObject.trySetAccessible](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/AccessibleObject.html#trySetAccessible()). What `exports` and `opens` mean and how `--add-opens` works are [07 §7](07-java-modern-language-features.md#7-the-module-system-jpms)'s, with [Q07.17](07-java-modern-language-features.md#q07-17). Even an accessible field may refuse a write: `setAccessible` "cannot be used to enable write access to a non-modifiable final field", and those are static final fields, final fields of hidden classes, and final fields of records [Doc: Java 25 API, AccessibleObject.setAccessible](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/AccessibleObject.html#setAccessible(boolean)). In the lab the final `customer` field of the ordinary class `Invoice` can be rewritten after `setAccessible(true)`, while the record `Line`'s `sku` can be read but `set` throws `IllegalAccessException` [Lab: AccessChecksTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/AccessChecksTest.java).

**Method handles: the access check moves to lookup time.** A `java.lang.invoke.MethodHandle` is a typed, directly executable reference to a method, constructor or field. You obtain one from a `MethodHandles.Lookup`, an object that carries the access rights of the class that created it (`MethodHandles.lookup()`), through `findVirtual`, `findStatic`, `findConstructor`, `findGetter`, or `unreflect` for an existing `Method`; each takes a `MethodType`, the parameter and return types. The Javadoc states the difference from reflection directly: "Access checks are applied in the factory methods of `Lookup`, when a method handle is created. This is a key difference from the Core Reflection API, since `Method.invoke` performs access checking against every caller, on every call" [Doc: Java 25 API, MethodHandles.Lookup](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/MethodHandles.Lookup.html). In the lab the test's own lookup cannot find `Invoice`'s private `auditTag` (it throws `IllegalAccessException` with the misleading message `no such method: dev.interview.jvm.m08.s07.Invoice.auditTag()String/invokeVirtual`), but a handle created by `InvoiceHandles`, which had access, can be invoked by the test with no further check [Lab: MethodHandlesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java). A handle is therefore a capability: whoever holds it can call the method. `unreflect` keeps reflection's rule: it fails on the private `Method` until that `Method`'s accessible flag is set [Lab: MethodHandlesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java).

**`privateLookupIn`: private access without `setAccessible`.** `MethodHandles.privateLookupIn(target, caller)` returns a lookup with private access to `target`. If both classes are in the same module, the result has full privilege access; across modules, the caller's module must read the target's and the target's package must be open to it, the same rule as for `setAccessible` [Doc: Java 25 API, MethodHandles.privateLookupIn](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/MethodHandles.html#privateLookupIn(java.lang.Class,java.lang.invoke.MethodHandles.Lookup)). In the lab `privateLookupIn(Invoice.class, …)` has full privilege access and finds `auditTag`, while `privateLookupIn(String.class, …)` throws `IllegalAccessException: module java.base does not open java.lang to unnamed module @…` [Lab: MethodHandlesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java). This is how a framework should reach private members of application classes: the application opens its package to the framework, and the framework never touches the JDK's internals.

**`invokeExact`, `invoke` and signature polymorphism.** `invokeExact` and `invoke` are *signature polymorphic*: a call to them compiles whatever the arguments, and "the symbolic type descriptor is derived from the actual argument and return types, not from the method declaration" [Doc: Java 25 API, MethodHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/MethodHandle.html). The return type comes from the context: the type of a cast around the call, `void` if the call is an expression statement, and otherwise `Object` [Doc: JLS 25 §15.12.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.12.3). With `invokeExact` that descriptor "must exactly match the method type" of the handle; `invoke` first adapts the handle with `asType`, which can box, unbox and widen [Doc: Java 25 API, MethodHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/MethodHandle.html). In the lab the handle for `addLine` has type `(Invoice,int,long)long`: `(long) addLine.invokeExact(invoice, 2, 150L)` works; the same call assigned to `Object` throws `WrongMethodTypeException: handle's method type (Invoice,int,long)long but found (Invoice,int,long)Object`; passing the `int` literal `150` gives `… but found (Invoice,int,int)long`; and `addLine.invoke(invoice, 2, 150)` succeeds and returns a boxed `Long` [Lab: MethodHandlesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java). "Anything thrown by the underlying method propagates unchanged through the method handle call" [Doc: Java 25 API, MethodHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/MethodHandle.html): in the lab `cancel` throws its `IllegalStateException` directly, with no wrapper [Lab: MethodHandlesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java).

**`VarHandle`.** A `VarHandle` "is a dynamically strongly typed reference to a variable", such as a field or an array element, supporting "plain read/write access, volatile read/write access, and compare-and-set" [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html), added in Java 9 [Doc: JEP 193](https://openjdk.org/jeps/193). It is the method-handle counterpart of `Field`, defined as the standard way to perform the equivalents of `java.util.concurrent.atomic` and `sun.misc.Unsafe` operations on fields and array elements [Doc: JEP 193](https://openjdk.org/jeps/193); its memory-ordering modes are [11 § 8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)'s and [12 § 6](12-concurrency-locks-atomics-collections.md#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes)'s.

**Core reflection runs on method handles (JEP 416).** Until Java 17, `Method.invoke` used native code in HotSpot for the first invocations of a `Method` and then generated a bytecode stub for it, and `Field` used `sun.misc.Unsafe`; since Java 18 all three operations run "direct invocations of the method handles", with the native path used only during early VM start-up [Doc: JEP 416](https://openjdk.org/jeps/416). In the lab the stack trace of an exception thrown through `Method.invoke` contains `jdk.internal.reflect.DirectMethodHandleAccessor` and no `NativeMethodAccessorImpl` or `GeneratedMethodAccessor` frame [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java). JEP 416 gave a fallback property, `-Djdk.reflect.useDirectMethodHandle=false`; it is read in the JDK 21 source and gone from the JDK 22 source, so on Java 25 it has no effect [Src: JDK 21, ReflectionFactory](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/jdk/internal/reflect/ReflectionFactory.java) [Src: JDK 22, ReflectionFactory](https://github.com/openjdk/jdk/blob/jdk-22-ga/src/java.base/share/classes/jdk/internal/reflect/ReflectionFactory.java). The JEP also states the performance rule this section keeps returning to: "for optimal performance, `Method`, `Constructor`, and `Field` instances should be held in `static final` fields so that they can be constant-folded by the JIT"; it reports the new implementation faster than the old one in that case and slower when the reflective object sits in a non-final field or an array, most of all for field access [Doc: JEP 416](https://openjdk.org/jeps/416). How the JIT inlines is [10 § 2](10-jvm-performance-and-troubleshooting.md#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)'s.

**Hidden classes: defining classes at run time.** Frameworks that generate code at run time need somewhere to put it. A hidden class is created by `Lookup.defineHiddenClass(bytes, …)`, is "not discoverable by the JVM during bytecode linkage, nor by programs making explicit use of class loaders", and "can be unloaded when it is no longer reachable" unless defined with the `STRONG` option [Doc: JEP 371](https://openjdk.org/jeps/371) [Final since Java 15, JEP 371]. It is not anonymous: its name is the name in the bytes plus `/` and a suffix the JVM chooses [Doc: JEP 371](https://openjdk.org/jeps/371). In the lab a class built with the Class-File API ([§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)) as `dev.interview.jvm.m08.s07.Generated` is defined twice: each definition is a distinct class named `dev.interview.jvm.m08.s07.Generated/…`, `isHidden()` is `true`, `Class.forName` finds neither the plain nor the hidden name, and its method is reached only through the returned `Lookup` [Lab: HiddenClassTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/HiddenClassTest.java). The class behind a lambda is hidden as well [Lab: HiddenClassTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/HiddenClassTest.java); what `LambdaMetafactory` puts in it is [05 §2](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final)'s.

**The four ways to call a method you did not compile against**, compared on what happens when (cells are qualitative; the basis is the lab and the documentation cited above):

| | Direct call | `Method.invoke` | `MethodHandle` in a `static final` field, `invokeExact` | Code generated at build time |
|---|---|---|---|---|
| Member found | `javac` and class-file resolution ([§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)) | at run time, by name, on each lookup (a copy each time) | once, when the handle is created | `javac` |
| Access checked | `javac` and linking | on every call, per caller class | once, at lookup | `javac` and linking |
| Argument and result types | checked by `javac` | `Object[]` in, `Object` out: boxing, conversions, `IllegalArgumentException` at run time | exact type, checked at the call (`WrongMethodTypeException`) | checked by `javac` |
| Exception from the target | propagates | wrapped in `InvocationTargetException` | propagates | propagates |
| JIT | ordinary call | can be folded only if the `Method` is a constant (JEP 416) | constant handle, can be folded (JEP 416) | ordinary call |

**How frameworks use them.** Spring creates a bean by calling its constructor reflectively (`BeanUtils.instantiateClass` calls `ReflectionUtils.makeAccessible` and `Constructor.newInstance`) [Src: spring-beans 7.0.10, BeanUtils](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-beans/src/main/java/org/springframework/beans/BeanUtils.java); its instantiation and injection are [15](15-spring-ioc-and-bean-lifecycle.md)'s and its generated proxies [16](16-spring-aop-and-proxies.md)'s. The last column of the table is the other route: MapStruct is an annotation processor that generates the mapper's implementation at compile time, using "plain Java method invocations … i.e. no reflection is involved" [Src: MapStruct 1.6.3, readme](https://github.com/mapstruct/mapstruct/blob/1.6.3/readme.md); mapping design is [23](23-jpa-hibernate-fundamentals.md)'s and [51](51-design-principles-and-patterns.md)'s.

### Code

The approach: call the same method three ways and compare what each one checks, converts and throws; then define a class at run time.

1. Keep method handles in `static final` fields of a holder class, so the lookup and its access check happen once, when the holder is initialized.
2. Call `addLine(int, long)` through `Method.invoke` and through the handle, and compare the result types and the exceptions.
3. Generate a class's bytes and define it as a hidden class, then reach it only through the returned `Lookup`.

The holder for step 1. `AUDIT_TAG` reaches a private method of `Invoice` through `privateLookupIn`, which works because both classes are in the same (unnamed) module:

```java
package dev.interview.jvm.m08.s07;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// Method handles for Invoice, looked up once and kept in static final fields: the access check happens here, when
// each handle is created, and a handle in a static final field is a constant the JIT can fold (JEP 416).
public final class InvoiceHandles {

    public static final MethodHandle ADD_LINE =
            find(MethodHandles.lookup(), "addLine", MethodType.methodType(long.class, int.class, long.class));

    // InvoiceHandles and Invoice are in the same module, so privateLookupIn returns a lookup with private access to
    // Invoice; no setAccessible is involved.
    public static final MethodHandle AUDIT_TAG =
            find(privateLookupInInvoice(), "auditTag", MethodType.methodType(String.class));

    private InvoiceHandles() {}

    public static long addLine(Invoice invoice, int quantity, long unitCents) throws Throwable {
        return (long) ADD_LINE.invokeExact(invoice, quantity, unitCents);
    }

    private static MethodHandles.Lookup privateLookupInInvoice() {
        try {
            return MethodHandles.privateLookupIn(Invoice.class, MethodHandles.lookup());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MethodHandle find(MethodHandles.Lookup lookup, String name, MethodType type) {
        try {
            return lookup.findVirtual(Invoice.class, name, type);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/s07/InvoiceHandles.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/s07/InvoiceHandles.java)</sub>

Step 2 through reflection: the primitive result comes back boxed, and the target's exception comes back wrapped:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java
    void invoke_boxesArgumentsAndResult() throws ReflectiveOperationException {
        Method addLine = Invoice.class.getMethod("addLine", int.class, long.class);

        Object result = addLine.invoke(new Invoice("acme"), 2, 150);

        assertThat(result).isInstanceOf(Long.class).isEqualTo(300L);
        assertThat(addLine.getParameterTypes()).containsExactly(int.class, long.class);
    }
    void invoke_wrapsTargetException() throws NoSuchMethodException {
        Method cancel = Invoice.class.getMethod("cancel");

        assertThatThrownBy(() -> cancel.invoke(new Invoice("acme")))
                .isInstanceOf(InvocationTargetException.class)
                .hasMessage(null)
                .cause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("invoice for acme is already paid");
    }
```

Step 2 through the handle: the cast in front of `invokeExact` is part of the call's type, so leaving it out, or passing an `int` where the handle takes a `long`, fails the exact match:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java
    void invokeExact_requiresExactType() throws Throwable {
        MethodHandle addLine = InvoiceHandles.ADD_LINE;
        Invoice invoice = new Invoice("acme");

        long total = (long) addLine.invokeExact(invoice, 2, 150L);
        assertThat(total).isEqualTo(300L);
        assertThat(addLine.type().toString()).isEqualTo("(Invoice,int,long)long");

        assertThatThrownBy(() -> {
                    Object boxed = addLine.invokeExact(invoice, 2, 150L);
                })
                .isInstanceOf(WrongMethodTypeException.class)
                .hasMessage("handle's method type (Invoice,int,long)long but found (Invoice,int,long)Object");
        assertThatThrownBy(() -> {
                    long widened = (long) addLine.invokeExact(invoice, 2, 150);
                })
                .isInstanceOf(WrongMethodTypeException.class)
                .hasMessage("handle's method type (Invoice,int,long)long but found (Invoice,int,int)long");

        Object adapted = addLine.invoke(invoice, 2, 150);
        assertThat(adapted).isEqualTo(600L);
    }
```

The last call returns `600` because `addLine` accumulates on the same invoice. Step 3, the hidden class; the bytes are a class with one static method that returns a constant:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/s07/HiddenClassFactory.java
    public static MethodHandles.Lookup define(String greeting) throws IllegalAccessException {
        int flags = AccessFlag.PUBLIC.mask() | AccessFlag.STATIC.mask();
        byte[] bytes = ClassFile.of()
                .build(
                        ClassDesc.of(NAME),
                        clazz -> clazz.withMethodBody(
                                "greeting",
                                RETURNS_STRING,
                                flags,
                                code -> code.ldc(greeting).areturn()));
        return MethodHandles.lookup().defineHiddenClass(bytes, true);
    }
```

The returned `Lookup`'s `lookupClass()` is the hidden class, and `findStatic` on it is the only way in [Lab: HiddenClassTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/HiddenClassTest.java).

### Failure modes and operations

- **The real exception hidden behind `InvocationTargetException`.** Its own message is `null` and the target's exception is its cause [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java), so a log line that prints only `e.getMessage()` or the top of the trace shows nothing useful. Unwrap with `getCause()` where you call `invoke`, and rethrow the cause (or wrap it in your own exception that keeps it as the cause). Method handles do not wrap [Lab: MethodHandlesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java).
- **Errors that the compiler would have caught arrive at run time.** A renamed method gives `NoSuchMethodException` at the lookup; a wrong argument gives `IllegalArgumentException` (`argument type mismatch`, `wrong number of arguments`) at the call [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java); a handle called with the wrong static type gives `WrongMethodTypeException` [Lab: MethodHandlesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java). Every reflective path needs a test that runs it, because nothing else checks it before production.
- **Access failures.** `IllegalAccessException` from `Method.invoke` on a member the caller cannot access [Lab: AccessChecksTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/AccessChecksTest.java); from a `Lookup`, the same exception with a message that says `no such method` [Lab: MethodHandlesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java), so read the exception type, not only the message. `InaccessibleObjectException` from `setAccessible` on a package that is not open, typically after a JDK upgrade or when a library moves into a named module: the message names the module, the package and the caller's module [Lab: AccessChecksTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/AccessChecksTest.java); diagnosing it and choosing between `opens` and `--add-opens` is [07 §7](07-java-modern-language-features.md#7-the-module-system-jpms)'s ([Q07.17](07-java-modern-language-features.md#q07-17)).
- **Deeper stacks.** Since JEP 416 a reflective call runs through several Java frames, which "may require more stack space"; the JEP warns this "may result in a `StackOverflowError` or, if a `StackOverflowError` is thrown while initializing a class, then a `NoClassDefFoundError`" [Doc: JEP 416](https://openjdk.org/jeps/416). Deeply recursive code that recurses through reflection (serializers walking object graphs, interpreters) hits the thread's stack limit sooner than it did on Java 17; stack sizing is [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)'s.
- **Under load: lookups in the hot path.** Each `getDeclaredMethods()` or `getMethod` call allocates a new array or `Method` copy, and the cache behind them is softly reachable, so under memory pressure the collector may clear it and the next lookup rebuilds it [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java); `Method.invoke` adds the access check (fast for a repeat caller) and the boxing of every primitive argument and result [Src: JDK 25, java.lang.reflect.AccessibleObject](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/reflect/AccessibleObject.java) [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java). The cost scales with calls, not with the work done, so it grows with traffic: look up once per type and cache the result (in a `static final` field or a `ClassValue`, which [Ex08.3](#ex08-3) uses), and measure with a profiler and JMH ([10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)) before and after. [Q08.24](#q08-24) is this incident in full.
- **Memory: generated classes.** Proxies, lambdas and framework-generated accessors are classes, and their metadata lives in Metaspace ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)). A hidden class defined without `STRONG` can be unloaded once it is unreachable, while a normal class lives as long as its loader [Doc: JEP 371](https://openjdk.org/jeps/371); a framework that defines a normal class per request, or caches generated classes keyed by a type from a plugin loader, grows Metaspace or pins the loader ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)).
- **Configuration and observability.** Nothing in reflection is tuned by a flag on Java 25: the pre-18 accessor switch is gone [Src: JDK 22, ReflectionFactory](https://github.com/openjdk/jdk/blob/jdk-22-ga/src/java.base/share/classes/jdk/internal/reflect/ReflectionFactory.java), and access is configured through the module system (`opens` in `module-info.java`, or `--add-opens` on the command line as a stopgap, [07 §7](07-java-modern-language-features.md#7-the-module-system-jpms)). In a CPU profile, reflective calls show as `DirectMethodHandleAccessor` frames [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java) and repeated lookups as `Class.getDeclaredMethods` and its copies; profiling itself is [10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)'s.

> [!NOTE]
> **Version notes.** Java 7: method handles and `java.lang.invoke` (JSR 292) [Doc: JSR 292](https://jcp.org/en/jsr/detail?id=292). · Java 9: `VarHandle` [Doc: JEP 193](https://openjdk.org/jeps/193); `AccessibleObject.trySetAccessible` and `MethodHandles.privateLookupIn` (`@since 9`) [Src: JDK 25, java.lang.reflect.AccessibleObject](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/reflect/AccessibleObject.java) [Src: JDK 25, java.lang.invoke.MethodHandles](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/MethodHandles.java); `setAccessible` becomes bounded by modules [Doc: JEP 261](https://openjdk.org/jeps/261), with the JDK 8-era internals left open to class-path code by default ("relaxed strong encapsulation") until Java 16 made strong encapsulation the default [Doc: JEP 396](https://openjdk.org/jeps/396) and Java 17 made `--illegal-access` obsolete [Doc: JEP 403](https://openjdk.org/jeps/403) ([07 §7](07-java-modern-language-features.md#7-the-module-system-jpms)). · Java 15: hidden classes [Final since Java 15, JEP 371] [Doc: JEP 371](https://openjdk.org/jeps/371). · Java 16: `Class.getRecordComponents` (`@since 16`) [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java). · Java 18: [Changed in Java 18: `Method`, `Constructor` and `Field` run on method handles instead of native code, generated stubs and `Unsafe`] [Doc: JEP 416](https://openjdk.org/jeps/416). · Java 22: `-Djdk.reflect.useDirectMethodHandle=false`, the fallback to the old implementation, no longer exists [Src: JDK 22, ReflectionFactory](https://github.com/openjdk/jdk/blob/jdk-22-ga/src/java.base/share/classes/jdk/internal/reflect/ReflectionFactory.java).

### Best practices and anti-patterns

- Look up `Method`, `Field` and `MethodHandle` objects once per type and cache them, because every lookup allocates a copy [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java) [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java); key per-type caches with `ClassValue` rather than a `Map<Class<?>, …>` so that the cache does not keep a plugin's classes alive ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks), [Ex08.3](#ex08-3)).
- For a reflective call on a hot path, keep a `MethodHandle` in a `static final` field and call it with `invokeExact` and a cast, because a constant handle can be folded by the JIT and its call keeps primitive types without boxing [Doc: JEP 416](https://openjdk.org/jeps/416) [Lab: MethodHandlesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java).
- Unwrap `InvocationTargetException` at the point of the call and rethrow or log its cause, because the wrapper's message is `null` and hides the real failure [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java).
- Get private access through `privateLookupIn` with a package the owning module opens to you, not through `setAccessible` on another module's internals or `--add-opens`, because the open package is a declared, reviewable contract and the internals change between releases ([07 §7](07-java-modern-language-features.md#7-the-module-system-jpms)) [Doc: Java 25 API, MethodHandles.privateLookupIn](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/MethodHandles.html#privateLookupIn(java.lang.Class,java.lang.invoke.MethodHandles.Lookup)).
- Use `trySetAccessible` when access is optional (a library that can fall back to public API), because it returns `false` instead of throwing [Lab: AccessChecksTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/AccessChecksTest.java).
- Do not write `final` fields through reflection, because it works only on some of them (not static, record or hidden-class fields) [Doc: Java 25 API, AccessibleObject.setAccessible](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/AccessibleObject.html#setAccessible(boolean)) [Lab: AccessChecksTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/AccessChecksTest.java), and code that worked for a class breaks when the type becomes a record. Construct a new object instead.
- When you control both types, prefer code generated at build time (an annotation processor such as MapStruct) to run-time reflection for mapping, because the compiler then checks names and types and the generated code is plain method calls [Src: MapStruct 1.6.3, readme](https://github.com/mapstruct/mapstruct/blob/1.6.3/readme.md).
- **Security:** never pass a class or method name taken from a request, a file or a message to `Class.forName`, `getMethod` or a `Lookup` without an allow-list, because it lets the sender choose which code runs and which classes get initialized ([§4](#4-class-loading-linking-and-initialization)); deserialization gadget chains exploit exactly this ([06 §9](06-java-exceptions-strings-io.md#9-java-serialization-and-its-risks)). Treat a `Lookup` with private access as a capability and never hand it to code you do not trust, because it can create handles to every private member of its class and, from `privateLookupIn`, define classes in that class's package [Doc: Java 25 API, MethodHandles.privateLookupIn](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/MethodHandles.html#privateLookupIn(java.lang.Class,java.lang.invoke.MethodHandles.Lookup)).

### Misconceptions and traps

- *"Reflection is slow."* The lookup and the call are different costs: finding a member allocates copies and should happen once [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java), while a cached `Method` or a constant `MethodHandle` is a call the JIT can optimize, and JEP 416 reports reflective calls on constant `Method` objects faster than the old implementation [Doc: JEP 416](https://openjdk.org/jeps/416). Whether it matters for your code is a measurement ([10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)), not a rule. The myth comes from code that repeats the lookup on every call, and from the pre-Java 18 implementation, whose first calls went through native code.
- *"`setAccessible(true)` gives access to anything."* Once true: until Java 8 for any class (unless a Security Manager forbade it), and from Java 9 to 15 for the JDK internals that existed in Java 8, which the default "relaxed strong encapsulation" left open with a warning. Now: it throws `InaccessibleObjectException` for a package that is not open to the caller [Lab: AccessChecksTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/AccessChecksTest.java) [Changed in Java 16: JDK internals are strongly encapsulated by default] [Doc: JEP 396](https://openjdk.org/jeps/396) [Doc: JEP 403](https://openjdk.org/jeps/403), and even when it succeeds it cannot make static, record or hidden-class `final` fields writable [Doc: Java 25 API, AccessibleObject.setAccessible](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/AccessibleObject.html#setAccessible(boolean)). The myth comes from two decades of frameworks that relied on it before modules existed.
- *"A `MethodHandle` is just a faster `Method`."* The two have different contracts: a handle is access-checked once, at lookup, and can then be used by anyone who holds it; it is typed, so `invokeExact` with the wrong static type throws `WrongMethodTypeException` instead of converting; and it does not wrap exceptions [Doc: Java 25 API, MethodHandles.Lookup](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/MethodHandles.Lookup.html) [Lab: MethodHandlesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java). The myth comes from tutorials that present handles only as a performance tool.
- *"If the arguments match, `invokeExact` works."* The return type is part of the match, and it comes from the call's context: inside an expression lambda such as `() -> handle.invokeExact(invoice)` the call is not an expression statement, so its return type is `Object`, and a `void` handle fails with `handle's method type (Invoice)void but found (Invoice)Object`; the same call in a block lambda (`{ handle.invokeExact(invoice); }`) works [Doc: JLS 25 §15.12.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.12.3) [Lab: MethodHandlesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java). The trap exists because for every other method the return type comes from the declaration.
- *"Hidden classes are anonymous classes."* A hidden class "is not anonymous. It has a name", the bytes' name plus `/` and a JVM-chosen suffix, visible in stack traces and diagnostics; what it lacks is a binary name that other classes or `Class.forName` could use [Doc: JEP 371](https://openjdk.org/jeps/371) [Lab: HiddenClassTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/HiddenClassTest.java). The confusion comes from the API it replaced, the non-standard `Unsafe::defineAnonymousClass`, and from Java's anonymous inner classes, which are ordinary named classes such as `Outer$1`.

Questions that drill this section: [Q08.22](#q08-22), [Q08.23](#q08-23), [Q08.24](#q08-24); [Ex08.3](#ex08-3) builds a property copier with both reflection and method handles.

## 8. Native code and memory: JNI and the Foreign Function & Memory API
### The problem it solves

A payment service needs a hardware security module whose vendor ships only a C library, and an indexing service wants to keep 20 GB of lookup tables out of the garbage collector's way. Both need something Java alone cannot give: a call into code the JVM did not compile, and memory the collector does not manage. For most of Java's history the tools were a `native` method backed by C glue code written against the Java Native Interface (JNI), and direct `ByteBuffer`s or the unsupported `sun.misc.Unsafe` for off-heap memory. Each worked and each had a price nobody saw in code review: a bug in the C glue could crash the whole process with no Java stack trace, a direct buffer's memory came back only when the collector happened to reclaim the buffer object, and `Unsafe` let any library read and write any address. This section is about what those mechanisms do inside the JVM, why the Foreign Function & Memory (FFM) API replaced them as the standard way in Java 22, and what still cannot be made safe.

### Mental model

Think of the JVM as a country with border control. Everything inside follows Java's rules: every array access is checked, every object is reclaimed when unreachable, and an error becomes an exception you can catch. Native code is a neighbouring country with none of those rules. JNI is a private tunnel that each library digs for itself: you write the C glue at both ends, the guards (the JVM) see only that someone went in, and whatever happens on the other side, including a collapse, takes the whole country down. The FFM API is an official border crossing: the JVM describes the trip itself (the function's address and the C types of its arguments), checks every parcel of memory you carry across against its size and its expiry date (spatial and temporal bounds), and keeps a register of who is allowed to use the crossing at all (native access). The crossing does not make the other country safe; it makes the Java side of the trip checkable and the permission explicit.

```mermaid
flowchart LR
    subgraph JNI["JNI path"]
        J1["Java: native method"] --> G["C glue code<br/>Java_pkg_Class_method"]
        G --> L1["Native library"]
    end
    subgraph FFM["FFM path"]
        J2["Java: downcall MethodHandle"] --> K["Linker<br/>(built into the JDK)"]
        K --> L2["Native library"]
        S["MemorySegment + Arena:<br/>bounds and lifetime checked"] -.-> J2
    end
```

What to notice: the JNI path needs C code you write, compile per platform and ship; the FFM path needs only Java, and the memory it hands to native code is described by segments the JVM checks before the call.

### How it actually works

**A `native` method is a declaration without a body.** `javac` compiles `static native int checksum(byte[] data)` to a method with the `ACC_NATIVE` flag and no `Code` attribute; in the lab its descriptor is `([B)I` [Lab: NativeMethodTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeMethodTest.java). The body lives in a native library, which Java code loads with `System.loadLibrary(name)`, typically from a static initializer; the name is mapped to a platform file name, `libp_q_r_A.so` on Linux and `p_q_r_A.dll` on Windows for the name `p_q_r_A`, and the JVM keeps the list of loaded libraries per class loader, so one library serves only classes of one loader [Doc: JNI specification 25, Compiling, loading and linking native methods](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#compiling-loading-and-linking-native-methods). That per-loader rule is why the same JNI library cannot be loaded from classes of two different loaders, for example two plugin loaders ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)) [Doc: JEP 454](https://openjdk.org/jeps/454).

**Binding by name.** On the first call of a native method, the JVM links the method to a C function whose name it derives from the declaration: `Java_`, the class's binary name with `/` replaced by `_`, `_`, the method name, and, only when native methods are overloaded, `__` plus the escaped parameter descriptor; `_1`, `_2` and `_3` escape `_`, `;` and `[` [Doc: JNI specification 25, Resolving native method names](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#resolving-native-method-names) [Doc: JEP 472](https://openjdk.org/jeps/472). For the lab's class the function would be `Java_dev_interview_jvm_m08_s08_JniChecksum_checksum`, receiving a `JNIEnv*` interface pointer, a reference to the class (for a static method; the object for an instance method), and then the Java arguments [Doc: JNI specification 25, Native method arguments](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#native-method-arguments). A library can also bind its functions explicitly with `RegisterNatives`, usually from its `JNI_OnLoad` hook [Doc: JNI specification 25, Resolving native method names](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#resolving-native-method-names). If nothing is bound, the call fails: in the lab, calling `checksum` with no library loaded throws `UnsatisfiedLinkError: 'int dev.interview.jvm.m08.s08.JniChecksum.checksum(byte[])'`, and `System.loadLibrary("checksum")` throws `UnsatisfiedLinkError: no checksum in java.library.path: …` [Lab: NativeMethodTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeMethodTest.java). The error is an `Error`, not an exception, and if the `loadLibrary` call sits in a static initializer it turns into the `ExceptionInInitializerError` then `NoClassDefFoundError` sequence of [§4](#4-class-loading-linking-and-initialization).

**What crossing the boundary costs.** The JNI specification itself lists the work: objects are passed to native code as *local references*, which the JVM records in a registry created "for each transition of control from Java to a native method" and keeps alive until the method returns; native code reads fields and calls methods only through accessor functions on those opaque references, whose overhead "is higher than that of direct access to C data structures"; and for a primitive array, native code either copies a region into a native buffer or asks for a pinned version of the elements, which "may require the Java VM to perform storage allocation and copying" when the collector cannot pin [Doc: JNI specification 25, Global and local references](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#global-and-local-references) [Doc: JNI specification 25, Accessing primitive arrays](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#accessing-primitive-arrays). A native call is therefore cheap only when the native work is large compared with that crossing; how large is a measurement ([10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)), never a rule.

**What can go wrong in JNI.** Four hazards, all named by JEP 472. Native code can fail in ways the runtime "cannot prevent", which "do not provoke exceptions for Java code to catch", up to a JVM crash long after the native call returned. It can hand Java a direct buffer over invalid memory. It can read and write fields "without any access checks", final fields and a `String`'s private array included. And misused `GetPrimitiveArrayCritical` or `GetStringCritical` can disturb the garbage collector [Doc: JEP 472](https://openjdk.org/jeps/472). Two more come from the reference rules: a *global reference*, which native code creates to keep an object across calls, stays valid "until [it is] explicitly freed", so a forgotten `DeleteGlobalRef` keeps its object reachable (JNI references are GC roots, [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)); and a Java exception raised during a JNI call is only *pending* in native code, which must check it with `ExceptionCheck` before continuing [Doc: JNI specification 25, Global and local references](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#global-and-local-references) [Doc: JNI specification 25, Exceptions and error codes](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#exceptions-and-error-codes). `-Xcheck:jni` makes HotSpot validate JNI calls (wrong thread, invalid references, bad arguments) and terminate on the serious ones [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java), which is how you test a JNI library, not how you run it.

**Off-heap memory before FFM.** A direct `ByteBuffer` (`ByteBuffer.allocateDirect`) is a Java object backed by memory outside the heap, recommended for "large, long-lived buffers" used in native I/O [Doc: Java 25 API, ByteBuffer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/nio/ByteBuffer.html). JEP 454 sums up its limits: a region is at most 2 GB, access is "little more than indexed access to primitive values", and the memory "is deallocated only when the buffer object is garbage collected, which developers cannot control" [Doc: JEP 454](https://openjdk.org/jeps/454). Their total is bounded by `-XX:MaxDirectMemorySize` [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java): in the lab, with a 1 MB limit, a second 600,000-byte direct buffer fails with `OutOfMemoryError: Cannot reserve 600000 bytes of direct buffer memory (allocated: 600000, limit: 1048576)` [Lab: DirectMemoryTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/DirectMemoryTest.java). `sun.misc.Unsafe` offered the opposite trade: huge regions and explicit `freeMemory`, with no protection against use after free [Doc: JEP 454](https://openjdk.org/jeps/454); its memory-access methods are deprecated for removal and warn on first use (Legacy callout below).

**The FFM API: memory.** `java.lang.foreign` [Final since Java 22, JEP 454] models memory as a `MemorySegment`, a contiguous region that is native (off-heap, "as if via malloc"), mapped from a file, or a view of a Java array or buffer, and every segment carries *spatial bounds* (its address range) and *temporal bounds* (its lifetime) that each access is checked against [Doc: JEP 454](https://openjdk.org/jeps/454). The lifetime comes from the `Arena` that allocated the segment, and the four built-in arenas differ on three points [Doc: Java 25 API, Arena](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html):

| Arena | Lifetime | Closed by | Threads that may access its segments |
|---|---|---|---|
| `Arena.global()` | unbounded, never freed | cannot be closed | any |
| `Arena.ofAuto()` | until the collector finds the segments unreachable | cannot be closed | any |
| `Arena.ofConfined()` | until `close()` | the owner thread only | the owner thread only |
| `Arena.ofShared()` | until `close()` | any thread | any |

In the lab, `close()` on the global or an automatic arena throws `UnsupportedOperationException`; after a confined arena is closed its `scope().isAlive()` is `false`, reading a segment throws `IllegalStateException: Already closed`, and closing it again throws `IllegalStateException`; reading a confined segment, or closing its arena, from another thread throws `WrongThreadException: Attempted access outside owning thread`; a shared segment is readable from another thread [Lab: MemorySegmentTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/MemorySegmentTest.java). Reading one element past the end of a 32-byte segment throws `IndexOutOfBoundsException: Out of bound access on segment MemorySegment{ kind: native, … byteSize: 32 }; new offset = 32; new length = 8` [Lab: MemorySegmentTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/MemorySegmentTest.java). Closing a shared arena while a downcall is using one of its segments throws `IllegalStateException` instead of freeing memory under the native code [Doc: Java 25 API, Arena.close](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html#close()). Every one of these is a Java exception where JNI or `Unsafe` would have corrupted memory. Value layouts (`ValueLayout.JAVA_INT`, `JAVA_LONG`, `ADDRESS`) give the size, alignment and byte order of each access [Doc: JEP 454](https://openjdk.org/jeps/454).

**The FFM API: functions.** A `SymbolLookup` finds a function's address: `Linker.defaultLookup()` for the libraries commonly used on the platform (the C library), `SymbolLookup.libraryLookup(path, arena)` for a library you name, unloaded when the arena closes, or `loaderLookup()` for libraries loaded with `System.loadLibrary` [Doc: JEP 454](https://openjdk.org/jeps/454). A found symbol is a zero-length segment: its address is the function, and any read throws `IndexOutOfBoundsException` [Lab: ForeignFunctionTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/ForeignFunctionTest.java). `Linker.nativeLinker()`, which follows the platform's calling convention (its ABI), turns the address and a `FunctionDescriptor` (the C return and parameter layouts) into a *downcall* `MethodHandle`; `upcallStub` goes the other way and turns a Java method handle into a function pointer that C code can call back [Doc: JEP 454](https://openjdk.org/jeps/454). In the lab the handle for `strlen` has the type `(MemorySegment)long`, is called with `invokeExact` like any handle ([§7](#7-reflection-methodhandles-and-their-cost)), returns 13 for `"Hello, native"`, and returns 6 for `"héllo"`, because `allocateFrom` writes the string as NUL-terminated UTF-8 and `é` takes two bytes [Lab: ForeignFunctionTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/ForeignFunctionTest.java) [Doc: Java 25 API, SegmentAllocator.allocateFrom](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/SegmentAllocator.html). When a segment is passed to native code, the FFM API passes its base address, not the Java object [Doc: JEP 454](https://openjdk.org/jeps/454). Unlike a JNI library, a library opened with `libraryLookup` is not tied to a class loader and can be loaded again from other loaders, because FFM gives native code no way to call back into the Java environment except through upcalls you create [Doc: JEP 454](https://openjdk.org/jeps/454). Writing descriptors by hand is tedious for a large C API: `jextract` generates them from C headers, and it is a separate download built on the FFM API, not part of the JDK [Src: openjdk/jextract README](https://github.com/openjdk/jextract/blob/master/README.md).

**What FFM cannot check: restricted methods.** A `FunctionDescriptor` that does not match the real C function, or a pointer returned from C turned into a sized segment with `MemorySegment.reinterpret`, can crash the JVM just like JNI, so these methods are *restricted*: they run, but the JVM decides whether code may call them [Doc: JEP 454](https://openjdk.org/jeps/454). In the lab a child JVM that reads address 0 through `MemorySegment.NULL.reinterpret(8)` exits with a non-zero code after printing `# A fatal error has been detected by the Java Runtime Environment:`; its `catch (Throwable)` and `finally` blocks never run, and the `-XX:ErrorFile` it was given holds an error report with a `Problematic frame:` line [Lab: NativeCrashTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeCrashTest.java). Without that option, the report is written to `hs_err_pid<pid>.log` in the working directory [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).

**Native access: integrity by default.** Since Java 24 the same rule covers both APIs: loading a library (`System.load`, `System.loadLibrary` and their `Runtime` twins), binding a native method declared in a module, and calling a restricted FFM method all need *native access*, enabled per module with `--enable-native-access=M1,M2` or `ALL-UNNAMED` for the class path, or with `Enable-Native-Access: ALL-UNNAMED` in an executable JAR's manifest [Doc: JEP 472](https://openjdk.org/jeps/472) [Doc: java 25 man page, standard options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java). Code that only calls a native method declared in another module needs nothing [Doc: JEP 472](https://openjdk.org/jeps/472). What happens without it is set by `--illegal-native-access`: `allow`, `warn` (the default in JDK 25, which will change) or `deny`, which throws `IllegalCallerException` [Doc: java 25 man page, standard options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java). In the lab's child JVMs, class-path code that creates two downcall handles gets one four-line warning starting `WARNING: A restricted method in java.lang.foreign.Linker has been called` and naming `--enable-native-access=ALL-UNNAMED`; `System.loadLibrary` alone gets the same warning for `java.lang.System`; when both run, only the first warning appears, because warnings are per module, not per API or per call; `--enable-native-access=ALL-UNNAMED` removes it; `--illegal-native-access=deny` turns the first call into `IllegalCallerException: Illegal native access from an unnamed module`; and enabling native access for some other module still only warns for the class path [Lab: NativeAccessTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeAccessTest.java). That last case changed in Java 24: under JEP 454 (Java 22) naming any module made restricted calls from every other module throw, and JEP 472 relaxed it to the warning so that JNI and FFM behave alike [Doc: JEP 472](https://openjdk.org/jeps/472). To find the code that needs native access, `jnativescan` scans a class or module path for restricted-method calls and `native` declarations, and the JFR events `jdk.NativeLibraryLoad` and `jdk.NativeLibraryUnload` record library loads [Doc: JEP 472](https://openjdk.org/jeps/472).

### Code

The approach: call one C function through the FFM API, then show that the memory checks turn the classic native-memory bugs into Java exceptions, and that the one unchecked operation still kills the process.

1. Look up `strlen` once, describe its C signature, and keep the downcall handle in a `static final` field.
2. For each call, copy the string into a confined arena, pass the segment, and let try-with-resources free it.
3. Allocate an off-heap array from an arena and access it out of bounds and after the arena is closed.
4. In a child JVM, read address 0 through a reinterpreted segment.

Steps 1 and 2:

```java
package dev.interview.jvm.m08.s08;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

// Calls the C library's strlen through the FFM API: no C glue code, no native method declaration.
// Linker.downcallHandle is a restricted method, so the JVM warns once per module unless native access is enabled
// (the lab's surefire argLine passes --enable-native-access=ALL-UNNAMED).
public final class NativeStrings {

    // size_t strlen(const char *s): a C pointer is an ADDRESS, size_t is 64 bits on the platforms the lab targets.
    private static final MethodHandle STRLEN = Linker.nativeLinker()
            .downcallHandle(
                    Linker.nativeLinker().defaultLookup().find("strlen").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));

    private NativeStrings() {}

    // Copies the string off-heap as a NUL-terminated UTF-8 C string, calls strlen, and frees the copy when the
    // confined arena closes at the end of the try block.
    public static long strlen(String text) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment cString = arena.allocateFrom(text);
            return (long) STRLEN.invokeExact(cString);
        }
    }

    public static MethodHandle strlenHandle() {
        return STRLEN;
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/s08/NativeStrings.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/s08/NativeStrings.java)</sub>

The handle's type, `(MemorySegment)long`, comes from the descriptor: `ADDRESS` becomes a `MemorySegment` parameter and `JAVA_LONG` a `long` result, so `invokeExact` needs the `(long)` cast ([§7](#7-reflection-methodhandles-and-their-cost)). A descriptor that lied about the C signature would still produce a handle; the call would then be undefined behavior, which is why `downcallHandle` is restricted.

Step 3, with the lab's `OffHeapLongs`, a fixed-size array of `long`s that keeps a `MemorySegment` from the caller's arena ([source](../labs/jvm/src/main/java/dev/interview/jvm/m08/s08/OffHeapLongs.java)):

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/s08/MemorySegmentTest.java
    void outOfBounds_throws() {
        try (Arena arena = Arena.ofConfined()) {
            OffHeapLongs prices = OffHeapLongs.allocate(arena, 4);

            assertThatThrownBy(() -> prices.get(4))
                    .isInstanceOf(IndexOutOfBoundsException.class)
                    .hasMessageStartingWith("Out of bound access on segment MemorySegment{ kind: native")
                    .hasMessageEndingWith("byteSize: 32 }; new offset = 32; new length = 8");
        }
    }
    void closedArena_throws() {
        Arena arena = Arena.ofConfined();
        OffHeapLongs prices = OffHeapLongs.allocate(arena, 4);
        prices.set(0, 42L);
        arena.close();

        assertThat(arena.scope().isAlive()).isFalse();
        assertThatThrownBy(() -> prices.get(0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Already closed");
        assertThatThrownBy(arena::close).isInstanceOf(IllegalStateException.class);
    }
```

Step 4. The read faults inside the JVM's native code, so neither the `catch` nor the `finally` block runs; the test asserts that the child exits with a non-zero code, never prints `caught` or `finally ran`, and leaves an error report [Lab: NativeCrashTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeCrashTest.java):

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeCrashProbe.java
    public static void main(String[] args) {
        MemorySegment nowhere = MemorySegment.NULL.reinterpret(8);
        System.out.println("reading address 0");
        try {
            System.out.println(nowhere.get(ValueLayout.JAVA_INT, 0));
        } catch (Throwable t) {
            System.out.println("caught " + t);
        } finally {
            System.out.println("finally ran");
        }
    }
```

The JNI side has no Java code worth showing beyond the declaration (`public static native int checksum(byte[] data);` in [JniChecksum](../labs/jvm/src/main/java/dev/interview/jvm/m08/s08/JniChecksum.java)): the rest is a C function named `Java_dev_interview_jvm_m08_s08_JniChecksum_checksum`, compiled for every target platform and shipped with the application. The lab ships none, which is the point of the comparison.

### Failure modes and operations

- **A native crash.** A bad pointer, a wrong descriptor or a bug inside the library ends the JVM process: no exception and no `finally`; what remains is the console banner and the `hs_err_pid<pid>.log` report with the problematic frame [Lab: NativeCrashTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeCrashTest.java) [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). A JNI bug may also corrupt memory and crash much later in unrelated code [Doc: JEP 472](https://openjdk.org/jeps/472). Point `-XX:ErrorFile` at a persistent volume (in a container the working directory disappears with the pod) and keep the reports; the Production scenario below reads one.
- **Direct-buffer exhaustion.** `OutOfMemoryError: Cannot reserve … bytes of direct buffer memory` while the heap is half empty [Lab: DirectMemoryTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/DirectMemoryTest.java). The buffers' memory comes back only when the collector reclaims the buffer objects [Doc: JEP 454](https://openjdk.org/jeps/454); when a reservation fails, the allocating thread waits for pending reference processing, calls `System.gc()` and retries with back-off before it throws [Src: JDK 25, java.nio.Bits](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/nio/Bits.java). So the error means that the buffers are still reachable (a leak, or more buffers in use than the limit allows), or that `-XX:+DisableExplicitGC` turned that `System.gc()` into a no-op [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java); before it fails, the retry loop shows up as latency in the allocating thread. The NIO `direct` buffer pool ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)) shows the trend; pooling buffers is the fix; diagnosis is [10 § 9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means)'s.
- **Native memory nobody bounds.** In the same 1 MB-limited JVM, an FFM arena allocated a 2,000,000-byte segment without complaint [Lab: DirectMemoryTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/DirectMemoryTest.java): `-XX:MaxDirectMemorySize` covers "java.nio package, direct-buffer allocations" only [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java), and memory that a native library mallocs is invisible to every JVM flag. Both count towards the container's limit; Native Memory Tracking and RSS (resident set size, the physical memory the process occupies) monitoring are [10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s. A global arena never frees, and an automatic arena frees only after a collection [Doc: Java 25 API, Arena](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html), so either can grow native memory under load.
- **Lifetime and thread errors under concurrency.** A confined segment handed to a worker thread throws `WrongThreadException`; a segment used after its arena closed throws `IllegalStateException: Already closed`; closing a shared arena while a downcall uses one of its segments throws `IllegalStateException` [Lab: MemorySegmentTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/MemorySegmentTest.java) [Doc: Java 25 API, Arena.close](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html#close()). These are bugs found at the first bad access, in Java, which is the improvement over JNI; they still need tests that exercise the concurrent path.
- **`UnsatisfiedLinkError` at deployment.** The library is missing from `java.library.path` in the image, or it was already loaded by classes of another class loader [Lab: NativeMethodTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeMethodTest.java) [Doc: JNI specification 25, Compiling, loading and linking native methods](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#compiling-loading-and-linking-native-methods) [Doc: JEP 454](https://openjdk.org/jeps/454). JNI code means "platform-dependent artifacts" kept in sync across toolchains [Doc: JEP 454](https://openjdk.org/jeps/454), so the artifact is platform-specific: build and test the image on each operating system and CPU you deploy to.
- **Start-up warnings, then failures, after a JDK upgrade.** On Java 24 and later, a library that loads native code prints the native-access warning at its first restricted call [Lab: NativeAccessTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeAccessTest.java); a future release will make `deny` the default and the same call will throw `IllegalCallerException` [Doc: JEP 472](https://openjdk.org/jeps/472). Find the callers now with `jnativescan` and a test run under `--illegal-native-access=deny`, then add `--enable-native-access` for exactly those modules [Doc: java 25 man page, standard options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java).

> [!IMPORTANT]
> **Production scenario: the pod that dies without a stack trace.** *As the interviewer frames it:* "A document service converts uploads with a native imaging library through JNI. A few times a day a pod restarts. The application logs stop mid-request with no exception, the `OutOfMemoryError` alerts never fire, and the heap graphs look normal. Restarts cluster after customers upload a certain kind of scanned PDF."
> **Reasoning.** A JVM that vanishes without a Java stack trace was killed from outside or crashed inside. First rule out a kill from outside, such as the kernel's OOM killer, which the container's termination reason records; that is a memory problem and [10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s. Otherwise look for the fatal-error banner on the container's standard output and the `hs_err_pid` report: the crash demo above shows the banner, and the report names the problematic frame [Lab: NativeCrashTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeCrashTest.java). If the report was written to the working directory of a dead container it is gone, so the first fix is operational: `-XX:ErrorFile` on a persistent volume [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). A problematic frame inside the imaging library, with the request's input in hand, confirms the hypothesis; reproduce it on a test machine with `-Xcheck:jni`, which makes the JVM stop at the first invalid JNI call it detects instead of crashing later somewhere unrelated [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java). The fix is to upgrade or patch the library; until then, isolate it: run the conversion in a separate worker process (a sidecar or a pool of short-lived JVMs) so that a crash fails one conversion, not every request the pod was serving, and validate inputs before they reach native code. Prevention: native access enabled only for the module that needs it (`--enable-native-access=com.acme.imaging` instead of `ALL-UNNAMED`) so that no other library can quietly load native code [Doc: JEP 472](https://openjdk.org/jeps/472); fuzz the native path with hostile files in CI; alert on container restarts whose logs end without a JVM shutdown message.

> [!NOTE]
> **Version notes.** Java 1.1: JNI [Doc: JEP 472](https://openjdk.org/jeps/472). · Java 14–16: foreign-memory access incubators (JEPs 370, 383, 393) and the Foreign Linker incubator (JEP 389, 16); Java 17–18: the combined FFM API incubating (JEPs 412, 419); Java 19–21: FFM preview (JEPs 424, 434, 442), so Java 21 code needs `--enable-preview` [Doc: JEP 412](https://openjdk.org/jeps/412) [Doc: JEP 424](https://openjdk.org/jeps/424) [Doc: JEP 442](https://openjdk.org/jeps/442). · Java 22: [Final since Java 22, JEP 454], with the `Enable-Native-Access` manifest attribute [Doc: JEP 454](https://openjdk.org/jeps/454); Java 25 is the first LTS release with it. · Java 23: the memory-access methods of `sun.misc.Unsafe` [Deprecated for removal since Java 23 — use `java.lang.foreign`] [Doc: JEP 471](https://openjdk.org/jeps/471). · Java 24: JNI library loading and native-method binding become restricted and warn by default (`--illegal-native-access=warn`), `jnativescan` is added, and naming a module in `--enable-native-access` no longer makes other modules' restricted FFM calls throw [Doc: JEP 472](https://openjdk.org/jeps/472); the first use of an `Unsafe` memory-access method prints a warning [Doc: JEP 498](https://openjdk.org/jeps/498).

> [!WARNING]
> **Legacy / deprecated.** `sun.misc.Unsafe` memory access (`allocateMemory`, `getLong(address)`, `freeMemory` and their relatives) gave libraries fast off-heap memory with no bounds or lifetime checks. Its memory-access methods are deprecated for removal since Java 23 and warn on first use since Java 24; `--sun-misc-unsafe-memory-access=deny` (Java 23 and later) shows what breaks once they throw [Doc: JEP 471](https://openjdk.org/jeps/471) [Doc: JEP 498](https://openjdk.org/jeps/498). The migration path is `MemorySegment` and `Arena` for memory and `VarHandle` for on-heap atomic access ([§7](#7-reflection-methodhandles-and-their-cost)); finding and upgrading the libraries that still use `Unsafe` is part of [07 §10](07-java-modern-language-features.md#10-migration-paths-from-java-8-to-25).

> [!NOTE]
> **Framework vs language.** The JNI specification and `java.lang.foreign` are Java SE and bind every JVM [Doc: JNI specification 25](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html) [Doc: Java 25 API, java.lang.foreign](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/package-summary.html). `-Xcheck:jni`, `-XX:MaxDirectMemorySize`, `-XX:ErrorFile` and the `hs_err_pid` report are HotSpot's [Doc: java 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html), and the warning and error texts quoted in this section are what JDK 25 printed in the lab, not specified wording. JNA, JNR and JavaCPP are third-party frameworks that grew up to fill JNI's gaps [Doc: JEP 454](https://openjdk.org/jeps/454); jextract is an OpenJDK tool published apart from the JDK.

### Best practices and anti-patterns

- Use the FFM API, not new JNI code, to call a C library from Java 22 on, because it needs no C glue to build per platform, checks every memory access against bounds and lifetime, and reports misuse as Java exceptions [Doc: JEP 454](https://openjdk.org/jeps/454) [Lab: MemorySegmentTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/MemorySegmentTest.java). Keep JNI for existing libraries until they offer an FFM or pure-Java version.
- Look up symbols and create downcall handles once, in `static final` fields, because the lookup and the linking are the expensive, restricted part and a constant handle is what the JIT optimizes ([§7](#7-reflection-methodhandles-and-their-cost)) [Doc: JEP 416](https://openjdk.org/jeps/416).
- Allocate per-call native memory from a confined arena in try-with-resources, because it is freed deterministically when the block exits and no other thread can touch it [Doc: Java 25 API, Arena](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html) [Lab: MemorySegmentTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/MemorySegmentTest.java). Use a shared arena only when several threads really need the segment, and the global arena only for memory that lives as long as the process.
- Treat `reinterpret` as an assertion you must prove: give a pointer from C exactly the size the C API documents, and keep the call next to that documentation, because the JVM cannot check it and a wrong size reads or writes outside the region [Doc: JEP 454](https://openjdk.org/jeps/454) [Lab: NativeCrashTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeCrashTest.java).
- Do not use direct `ByteBuffer`s as a general off-heap store, because they are freed only by the collector and capped by `-XX:MaxDirectMemorySize`; keep them for long-lived NIO buffers, as the Javadoc recommends, and pool them [Doc: Java 25 API, ByteBuffer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/nio/ByteBuffer.html) [Lab: DirectMemoryTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/DirectMemoryTest.java).
- Write `-XX:ErrorFile` to a location that survives the process, and keep the reports, because a native crash leaves no other trace [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).
- Run JNI code under `-Xcheck:jni` in tests, because it turns silent JNI misuse into an immediate, explained failure [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java).
- **Security:** enable native access for the named modules that need it, not `ALL-UNNAMED`, and run CI with `--illegal-native-access=deny`, because native code bypasses every Java guarantee (access checks, `final`, bounds) and a library that can load native code can do anything the process can [Doc: JEP 472](https://openjdk.org/jeps/472) [Lab: NativeAccessTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeAccessTest.java). Never build a library path or a symbol name from external input, and treat every native library as part of your supply chain, versioned and scanned like a JAR, because `System.loadLibrary` runs the library's initialization code as soon as it loads [Doc: JEP 472](https://openjdk.org/jeps/472).

### Misconceptions and traps

- *"Native code is faster than Java."* A native call pays for the crossing: local-reference bookkeeping per call, accessor functions for every field, and copying or pinning arrays [Doc: JNI specification 25, Accessing primitive arrays](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#accessing-primitive-arrays). The JNI specification itself assumes native methods do "nontrivial tasks that overshadow the overhead of this interface" [Doc: JNI specification 25, Accessing Java objects](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#accessing-java-objects): a native call pays off when the native work is large or has no Java equivalent, and only a benchmark ([10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)) decides for small calls. The myth dates from JVMs without a JIT compiler, when C really was much faster than interpreted bytecode.
- *"Off-heap memory has no GC cost, so it is free."* It has no collection cost, and that is the problem: you own its lifetime. With an arena you must close it at the right time [Doc: Java 25 API, Arena](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html); with direct buffers the collector still decides when memory comes back [Doc: JEP 454](https://openjdk.org/jeps/454); and none of it shows in heap graphs or is bounded by `-Xmx` ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)). The myth comes from caches that moved data off-heap to shorten GC pauses, which is a real gain bought with manual memory management.
- *"The FFM API is still a preview."* Once true: it was incubating in Java 17 and 18 and in preview in Java 19 to 21, so most Java 21 tutorials show it behind `--enable-preview`. Now: [Final since Java 22, JEP 454], no flag needed, and Java 25 is the first LTS release where it is final [Doc: JEP 454](https://openjdk.org/jeps/454) [Doc: JEP 442](https://openjdk.org/jeps/442). What looks like a preview warning is the native-access warning, which applies to JNI too [Lab: NativeAccessTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeAccessTest.java).
- *"FFM is safe, so a crash is impossible."* The checked part (segments from arenas, bounds, lifetimes, threads) is safe; the restricted part (descriptors, `reinterpret`, the native function itself) is exactly as dangerous as JNI, and in the lab one `reinterpret` crashes the JVM [Doc: JEP 454](https://openjdk.org/jeps/454) [Lab: NativeCrashTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeCrashTest.java). The myth comes from reading "safely accessing foreign memory" in JEP 454's summary without its Safety section.
- *"`--enable-native-access` for one module locks everyone else out."* Once true: in Java 22 and 23, naming any module made restricted FFM calls from all other modules throw `IllegalCallerException`, as JEP 454's text still says. Now: the others get the warning, unless `--illegal-native-access=deny` is also given [Changed in Java 24: illegal native access warns by default for JNI and FFM alike] [Doc: JEP 472](https://openjdk.org/jeps/472) [Lab: NativeAccessTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeAccessTest.java).
- *"`catch (Throwable)` around a native call keeps the service up."* A JVM crash is not a `Throwable`: in the lab neither the `catch` nor the `finally` block ran [Lab: NativeCrashTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeCrashTest.java). Only process isolation contains a native crash. The trap exists because `UnsatisfiedLinkError`, the one native failure everybody has seen, is catchable.

Questions that drill this section: [Q08.25](#q08-25), [Q08.26](#q08-26).

## Summary
A JVM process is several memory areas, and `-Xmx` bounds only one of them. Each thread has a pc register, a native method stack and a stack of frames, one per call in progress, holding that call's locals and operand stack, popped (not collected) when the call completes. All threads share the heap, where every object and array lives, and the method area, which HotSpot implements as Metaspace in native memory, unlimited by default. On top come the code cache, direct buffers, the collector's and compilers' structures and native libraries. A variable's kind decides where it lives, not its type: a local or a parameter is in the frame, a field is inside its object on the heap, `int` or not, and a frame holds references, never objects. HotSpot keeps static fields in the class's `Class` object on the heap. PermGen, the fixed-size part of the heap that held class metadata, is gone since Java 8, and since Java 17 `-XX:MaxPermSize` stops the JVM from starting. An object stays alive while a chain of references from a GC root reaches it: the locals of live threads' frames, the static fields of loaded classes, and the references native code holds through JNI ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)). An object is a header plus its fields plus padding to a multiple of 8 bytes. By default the header is 12 bytes, an 8-byte mark word and a 4-byte compressed class pointer, so `new Object()` takes 16 bytes and a `Long` 24. Compressed oops store references in 4 bytes up to a 32 GB heap by default, so going from `-Xmx31g` to `-Xmx32g` doubles every reference. Compact object headers are a product feature of Java 25 but off by default, and their 4-byte saving shows only when it crosses an 8-byte boundary: `new Object()` halves, an `Integer` stays at 16 ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)). `new` takes its memory from the thread's own TLAB with a pointer bump, no lock and no atomic instruction, then zeroes it and writes the header. C2's escape analysis can remove an allocation whose object never leaves the compiled code (scalar replacement). HotSpot never allocates on the stack, and the interpreter and C1 always allocate, so code cannot rely on the optimization ([§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement)).

A class is loaded (bytes become a class), linked (verified, prepared with default static values, its symbolic references resolved, possibly lazily) and initialized, and only initialization runs your code. It runs once, at the first active use: an instance creation, a static method call, or a use of a static field that is not a constant variable. Loading the class, a class literal, an array of the type, `Class.forName(name, false, loader)` and reading a constant variable (which `javac` copies into the caller) initialize nothing, and reading an inherited static field initializes only the class that declares it. The JVM's initialization lock is what makes the holder idiom a thread-safe lazy singleton. It also turns two classes that need each other during initialization into a start-up deadlock, which HotSpot shows as `RUNNABLE` threads and `findDeadlockedThreads()` does not report ([§4](#4-class-loading-linking-and-initialization)). Class loaders ask their parent first (application → platform → bootstrap, which Java code sees as `null`), and a class is identified by its name *and* its defining loader: the same bytes defined by two loaders are two classes, and a cast between them throws `ClassCastException`. A child-first plugin loader still keeps `java.*` and the shared API parent-first, and `defineClass` refuses `java.*` names anyway. A class is unloaded only when its loader is unreachable, so one leftover reference per redeploy (a thread, a listener, a JDBC driver, a `ThreadLocal`) keeps a whole generation of classes in Metaspace, until `OutOfMemoryError: Metaspace`. `ServiceLoader.load(Class)` searches the thread's context loader, not the caller's ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)).

Bytecode computes on an operand stack and numbered local slots, and it names every class, field and method through the constant pool, by name and descriptor. The descriptor includes the return type, so changing only a method's return type breaks every caller that is not recompiled, with `NoSuchMethodError`. A static call compiles to `invokestatic`, a constructor or `super.` call to `invokespecial`, a call through a class type to `invokevirtual` (private methods too, since Java 11) and a call through an interface type to `invokeinterface`. `invokedynamic` runs its bootstrap method once per call site and then calls the bound target directly ([§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)). Reflection finds members by name and checks access and arguments on every call, boxes arguments and wraps exceptions in `InvocationTargetException`; the lookup, which returns copies, is the cost to cache. A `MethodHandle` is access-checked once, when it is looked up, and strictly typed (`invokeExact` with another call-site type throws `WrongMethodTypeException`), and in a `static final` field the JIT treats it as a constant. `setAccessible` cannot open a package that its module does not open, and a hidden class has a name but no binary name that other code could use ([§7](#7-reflection-methodhandles-and-their-cost)). Native code runs outside Java's checks. JNI needs C glue compiled for each platform, and a bug in it crashes the whole process, which neither `catch (Throwable)` nor `finally` sees. The FFM API, final since Java 22, replaces the glue with a `Linker` downcall handle and checks every `MemorySegment` access against its bounds and its `Arena`'s lifetime. Its restricted methods are still as dangerous as JNI, and since Java 24 both print a native-access warning unless `--enable-native-access` names the caller. Off-heap memory is outside `-Xmx` and you own its lifetime ([§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)).

## Question bank

<a id="q08-01"></a>
### Q08.01 · Concept · The JVM's run-time data areas: which are per thread, which are shared, and what lives in each
<!-- ledger: honeywell-optum-md-01-33 -->

An interviewer asks: "Name the memory areas of a running JVM. Which does each thread get for itself, and which do all threads share? And where are a `static` field, a `final` field and a `static final` constant stored?" A candidate answers: "Heap, stack and PermGen. `static` and `static final` variables go to PermGen, `final` variables go to a constant area, and everything else is on the heap." Answer the question, and correct the candidate.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Per thread: a pc register, a JVM stack of frames (one per method call in progress, holding its locals and operand stack) and a native method stack. Shared: the heap (every object and array) and the method area (per-class structures, including each class's run-time constant pool). That is what the JVMS requires of every JVM. HotSpot implements the method area as Metaspace, in native memory, and adds the code cache and other native memory. PermGen has not existed since Java 8. A `static` field, `final` or not, is stored with its class: in HotSpot, inside the class's `java.lang.Class` object on the heap. An instance field, `final` or not, is stored inside its object on the heap. `final` changes whether a variable can be reassigned, never where it lives. A `static final` constant variable is also copied, at compile time, into the class files that read it.

**Full explanation.** The JVMS splits the run-time data areas by lifetime: some "are created on Java Virtual Machine start-up and are destroyed only when the Java Virtual Machine terminates", and "per-thread data areas are created when a thread is created and destroyed when the thread terminates" [Doc: JVMS 25 §2.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5). [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory) walks through each area; the map is:

| Area | Per thread or shared | What lives there |
|---|---|---|
| pc register | per thread | address of the JVM instruction being executed (undefined in a `native` method) |
| JVM stack | per thread | frames: local variables, operand stack, a link to the class's run-time constant pool |
| Native method stack | per thread | C frames of native code ([§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)) |
| Heap | shared | all class instances and arrays |
| Method area | shared | per-class structures: run-time constant pool, field and method data, method code |

The table restates JVMS §2.5.1 to §2.5.6 [Doc: JVMS 25 §2.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5). The JVMS fixes *which* areas exist, not *where* they are: the method area is "logically part of the heap", but its location is not mandated [Doc: JVMS 25 §2.5.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.4). HotSpot puts class metadata in Metaspace, in native memory, since Java 8 [Doc: JEP 122](https://openjdk.org/jeps/122), and adds areas the JVMS does not name: the compressed class space, the code cache for JIT-compiled code, and native memory for the collector, the compilers and libraries [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java). [Q08.04](#q08-04) lists those with their flags.

Correcting the candidate, claim by claim:
- **"Heap, stack and PermGen."** PermGen was HotSpot's, not the JVMS's, and JEP 122 removed it in Java 8 [Doc: JEP 122](https://openjdk.org/jeps/122); [Q08.03](#q08-03) is the history. The list also misses the per-thread pc register and native method stack, the method area, and HotSpot's code cache.
- **"`static` variables go to PermGen."** JEP 122 moved "class statics" from PermGen to the Java heap [Doc: JEP 122](https://openjdk.org/jeps/122). In HotSpot they live in the class's `java.lang.Class` object, its *mirror*: `InstanceMirrorKlass` describes `Class` instances as special "because they contain the static fields of the class in addition to the normal fields of Class" [Src: HotSpot jdk-25-ga, instanceMirrorKlass.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceMirrorKlass.hpp). So a static field lives as long as its class, and a class can be unloaded only when its defining loader can be reclaimed [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7), which is how a static cache in a redeployed web application keeps a whole loader alive ([Q08.18](#q08-18)).
- **"`final` variables go to a constant area."** `final` is a rule about assignment that the compiler checks. A `final` instance field is stored in its object like any other field, and a `final` local in its frame like any other local [Doc: JVMS 25 §2.6.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6.1) [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3).
- **"`static final` goes to PermGen."** It is a static field, so it lives in the mirror on the heap. If it is a *constant variable* (a `final` primitive or `String` initialized with a constant expression), the compiler also gives it a `ConstantValue` attribute and copies its value into every class that reads it; in the lab, the reader's bytecode holds the value, and reading the constant does not even initialize the declaring class [Lab: LinkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/LinkingTest.java) [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java). That copy, in each reader's class file and so in its constant pool, is the grain of truth behind "a constant area" ([§4](#4-class-loading-linking-and-initialization)).

**Follow-ups an interviewer will ask.**
- *Where do string literals live?* In the string pool, whose `String` objects are on the heap; HotSpot moved interned strings out of PermGen in JDK 7 [Doc: JDK 7 release notes](https://www.oracle.com/java/technologies/javase/jdk7-relnotes.html). The pool's rules are [06 §6](06-java-exceptions-strings-io.md#6-strings-the-pool-compact-strings-concatenation-and-the-string-api) and [Q06.16](06-java-exceptions-strings-io.md#q06-16).
- *Is a virtual thread's stack on the JVM stack?* No: "the stacks of virtual threads are stored in Java's garbage-collected heap as stack chunk objects" [Doc: JEP 444](https://openjdk.org/jeps/444), while the carrier platform thread keeps its own native stack ([14](14-concurrency-virtual-threads.md)).
- *Which areas can throw `OutOfMemoryError`?* All shared ones and the stacks: the heap (`Java heap space`), Metaspace and the class space (`Metaspace`, `Compressed class space`), direct buffers (`Direct buffer memory`), and a stack that cannot be created for a new thread; a stack that grows past its limit throws `StackOverflowError` instead [Doc: JVMS 25 §2.5.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.2) [Src: HotSpot jdk-25-ga, metaspace.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/metaspace.cpp). The messages are listed in [06 §4](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors).
- *Are the areas the same on every JVM?* The five JVMS areas are; their names, layout and flags are not. Metaspace, the class space and the segmented code cache are HotSpot's, the JVM of OpenJDK and of most vendor builds ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), "Framework vs language").

**Trap to avoid.** Answering with a Java 7 picture. "Statics in PermGen" and "`final` decides where a variable lives" are both wrong on every JVM a team runs today; say "class metadata in Metaspace, statics in the `Class` object on the heap", and keep `final` out of the memory answer.

</details>

<a id="q08-02"></a>
### Q08.02 · Difference · Stack vs heap: where locals, parameters, objects, fields and static fields live, and how long each lives
<!-- ledger: core-java-240-06-21, core-java-240-06-09, core-java-240-06-11, core-java-pdf-03-15 -->

Given these members of a class `FrameAndHeap`, say for each of `first`, `second`, `names`, the `ArrayList`, the strings it holds, and the field `calls` where it is stored and when it stops existing. Then answer the follow-on claims a candidate made: "local variables are created when the method is created", "a local's object dies when the method returns", "instance variables don't need initializing, but they are on the stack while the method runs", and "the stack is garbage collected, just faster".

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/s01/FrameAndHeap.java
    private int calls; // an instance field: stored inside this object, on the heap, with a default value of 0

    public List<String> collect(String first, String second) {
        calls++;
        List<String> names = new ArrayList<>();
        names.add(first);
        names.add(second);
        return names;
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `first`, `second` and `names` are slots in the frame of this call to `collect`: the frame is created when the method is *invoked* and popped when the call completes, normally or with an exception. They hold references, not objects. The `ArrayList` and the strings are objects, so they are on the heap, and they live as long as something reachable refers to them: the list outlives the frame because `collect` returns it. `calls` is an instance field, so it is stored inside the `FrameAndHeap` object on the heap, starts at 0 by default, and lives as long as that object. A static field would be stored with its class and live until the class is unloaded. The rule is "local or parameter → frame; object or any field, whatever its type → heap", and frames are popped, never garbage collected.

**Full explanation.** The JVMS gives each thread a stack of frames: "a new frame is created each time a method is invoked" and "destroyed when its method invocation completes, whether that completion is normal or abrupt" [Doc: JVMS 25 §2.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6). A frame's local-variable array holds the parameters and locals, one slot for an `int`, `float` or `reference`, two for a `long` or `double` [Doc: JVMS 25 §2.6.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6.1), and the heap is the area "from which memory for all class instances and arrays is allocated" [Doc: JVMS 25 §2.5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.5.3). [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory) has the full picture. Side by side:

| | Stored in | Created | Ends | Initial value |
|---|---|---|---|---|
| Parameter (`first`, `second`) | the frame | when the method is invoked, with the argument's value | when the call completes | the argument |
| Local variable (`names`) | the frame | when the method is invoked (its slot) | when the call completes | none: must be assigned before use |
| Object or array (the `ArrayList`) | the heap | by `new` (or a literal, for strings) | when no longer reachable, then reclaimed by the collector | fields zeroed |
| Instance field (`calls`) | inside its object, on the heap | with the object | with the object | default value (0, `false`, `null`) |
| Static field | with its class (HotSpot: the `Class` object, on the heap) | when the class is prepared (linking) | when the class is unloaded | default value, then its initializer |

The rows come from JVMS §2.6 and §2.5.3 above, the default-value rules of JLS §4.12.5 (fields and array components get a default "when it is created", a local "must be explicitly given a value before it is used") [Doc: JLS 25 §4.12.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-4.html#jls-4.12.5), preparation, which creates the static fields and sets them to their default values [Doc: JVMS 25 §5.4.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.2), and class unloading in JLS §12.7 [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7). The static-field row is HotSpot's layout [Src: HotSpot jdk-25-ga, instanceMirrorKlass.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceMirrorKlass.hpp). In the lab, two calls to `collect` return two different lists, the first keeping its contents after its frame is gone, and `calls` counts both calls; a method that reads an unassigned local does not compile (`compiler.err.var.might.not.have.been.initialized`), while a new object's `int` field reads 0 [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java).

The candidate's claims:
- **"Locals are created when the method is created."** A method is declared once; its locals exist per *invocation*, in that invocation's frame. A recursive method has one set of locals per active call, which is why deep recursion exhausts the stack.
- **"A local's object dies when the method returns."** The *reference* in the frame is gone; the object lives on while anything reachable still refers to it, here the caller holding the returned list. An object no one refers to after the return becomes unreachable and is reclaimed at some later collection, not at the return [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1).
- **"Instance variables are on the stack while the method runs."** They never move: `calls` stays inside its object. The frame holds `this`, a reference to that object: "on instance method invocation, local variable 0 is always used to pass a reference to the object on which the instance method is being invoked" [Doc: JVMS 25 §2.6.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6.1). And "don't need initializing" holds only for fields: they get a default value, while a local must be assigned before it is read [Doc: JLS 25 §4.12.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-4.html#jls-4.12.5).
- **"The stack is garbage collected."** Frames are popped when their call completes [Doc: JVMS 25 §2.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6). The collector only reads live frames, as the roots it traces from ([09 § 1](09-jvm-garbage-collection.md#1-reachability-gc-roots-and-what-a-collector-guarantees)).

**Follow-ups an interviewer will ask.**
- *Can the JIT put an object on the stack?* Not in the language. HotSpot's server compiler uses escape analysis to "analyze the scope of a new object's uses and decide whether to allocate the object on the Java heap" [Doc: Java 25 HotSpot VM Guide, Escape Analysis](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html); an object that does not escape can be replaced by its fields in registers or frame slots (scalar replacement). It is an optimization of compiled code, invisible to the program and not something to rely on; [§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement) and [Q08.09](#q08-09) show what defeats it.
- *Can an object die before the method that holds it returns?* Yes. The JLS allows "optimizing transformations" that make fewer objects reachable "than those which would naively be considered reachable", for example by treating a variable that will no longer be used as `null` [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). That matters for cleaners and finalizers, and is why `Reference.reachabilityFence` exists (`@since 9`) [Src: JDK 25, java.lang.ref.Reference](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ref/Reference.java); reference types are [09 § 7](09-jvm-garbage-collection.md#7-reference-types-cleaner-and-the-end-of-finalization)'s.
- *Why are locals thread-safe and fields not?* A frame "is local to that thread and cannot be referenced by any other thread" [Doc: JVMS 25 §2.6](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6), while the heap is shared. A local *reference* is still only a pointer: if the object it points at is shared, the object needs the synchronization rules of [11 § 12](11-concurrency-threads-and-jmm.md#12-thread-safety-strategies-confinement-immutability-and-synchronization).
- *What is the difference between a field and a local, beyond where they live?* Scope and initialization: a field is visible to all the class's methods and gets a default value; a local is visible only in its block and must be definitely assigned before it is read [Doc: JLS 25 §4.12.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-4.html#jls-4.12.5). The language-level comparison is [01 §4](01-java-oop-fundamentals.md#4-classes-objects-references-and-pass-by-value).

**Trap to avoid.** "Primitives on the stack, objects on the heap." The deciding question is *local or field*, not *primitive or object*: an `int` field is on the heap inside its object, and a local `String` variable is in the frame while its `String` object is on the heap.

</details>

<a id="q08-03"></a>
### Q08.03 · Difference · PermGen vs Metaspace: what moved where in Java 7 and 8, why, and what can still run out
<!-- ledger: honeywell-optum-md-01-33 -->

"PermGen was replaced by Metaspace in Java 8, so we can't get class-loading out-of-memory errors any more." Is that right? Explain what PermGen held, what moved where in Java 7 and in Java 8, why HotSpot made the change, and which memory errors a service on Java 25 can still hit when it loads many classes.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** No. PermGen was a fixed-size part of HotSpot's Java heap, bounded by `-XX:MaxPermSize`, that held class metadata, interned strings and class statics. JDK 7 moved interned strings to the main heap. JDK 8 (JEP 122) removed PermGen: class metadata went to native memory, called Metaspace, and the class statics went to the heap. The reason was that nobody could size PermGen correctly: metadata is now limited by available native memory instead of a fixed flag. What can still run out: Metaspace (`OutOfMemoryError: Metaspace`) when a `-XX:MaxMetaspaceSize` cap is reached or the process runs out of native memory, the compressed class space (`OutOfMemoryError: Compressed class space`, 1 GiB by default), and the heap, which now also carries the interned strings and statics. The usual cause of all three is the same: classes or class loaders that are never released.

**Full explanation.** JEP 122 describes the old design: class metadata "is currently stored in a portion of the Java heap referred to as the permanent generation", together with "interned Strings and class static variables", and the permanent generation "must have enough room for all the class meta-data, interned Strings and class statics used by the Java application" [Doc: JEP 122](https://openjdk.org/jeps/122). The move happened in two steps:

| | Up to JDK 6 | JDK 7 | JDK 8 and later |
|---|---|---|---|
| Class metadata | PermGen | PermGen | Metaspace (native memory) |
| Interned strings | PermGen | main Java heap | main Java heap |
| Class static variables | PermGen | PermGen | Java heap (in the `Class` object) |
| Bounded by | `-XX:MaxPermSize` | `-XX:MaxPermSize` (smaller need) | `-XX:MaxMetaspaceSize`, unlimited by default |

The JDK 7 column comes from its release notes: "interned strings are no longer allocated in the permanent generation of the Java heap, but are instead allocated in the main part of the Java heap", which "may require heap sizes to be adjusted" [Doc: JDK 7 release notes](https://www.oracle.com/java/technologies/javase/jdk7-relnotes.html). The JDK 8 column is JEP 122's proposal, "allocate class meta-data in native memory and move interned Strings and class statics to the Java heap" [Doc: JEP 122](https://openjdk.org/jeps/122), and the default comes from the `java` man page: `MaxMetaspaceSize` sets "the maximum amount of native memory that can be allocated for class metadata. By default, the size isn't limited" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). The static-variable cell is HotSpot's `Class` mirror [Src: HotSpot jdk-25-ga, instanceMirrorKlass.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceMirrorKlass.hpp).

*Why.* The JEP's motivation is convergence with JRockit, whose users "do not need to configure the permanent generation", and its design goal is that metadata allocation "would be limited by the amount of available native memory rather than fixed by the value of `-XX:MaxPermSize`" [Doc: JEP 122](https://openjdk.org/jeps/122). Metaspace is allocated in blocks, each "associated with a class loader", and freed "when the class loader dies by freeing all the blocks associated with the class loader" [Doc: JEP 122](https://openjdk.org/jeps/122). That design ties Metaspace to loaders, which is what [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s leaks exploit. Java 16's Elastic Metaspace returns unused Metaspace to the operating system more promptly [Doc: JEP 387](https://openjdk.org/jeps/387).

*What still runs out.* Metaspace removed the *fixed* limit, not the limit:
- **`OutOfMemoryError: Metaspace`**: a cap someone set with `-XX:MaxMetaspaceSize` is reached, or native memory is exhausted first. HotSpot names the area in the message [Src: HotSpot jdk-25-ga, metaspace.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/metaspace.cpp).
- **`OutOfMemoryError: Compressed class space`**: with compressed class pointers, the class structures objects point to live in a separate reserved region, 1 GiB by default in the lab's JDK 25 [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java), which the JDK 25 release notes put at "about 1.5 million classes" [Doc: JDK 25 release notes, JDK-8350753](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8350753).
- **`OutOfMemoryError: Java heap space`** from interned strings or large static collections, since both now live on the heap (JDK 7 release notes and JEP 122 above).
- **A container killed by the kernel**: with no cap, a Metaspace leak grows until the process exceeds its memory limit, with no Java error at all ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), [Q08.04](#q08-04)).

**Follow-ups an interviewer will ask.**
- *What does `-XX:MetaspaceSize` do? Is it the initial size?* Not exactly: it "sets the size of the allocated class metadata space that triggers a garbage collection the first time it's exceeded", and that threshold then moves up or down with the amount of metadata used [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). Class metadata is freed only when a collection finds its loader unreachable, so this is the knob for when that check first happens.
- *What happens to `-XX:MaxPermSize` on a current JDK?* JDK 8 ignored it with a warning, JDK 16 still accepted it as obsolete, and JDK 17 removed it, so a JDK 25 JVM refuses to start with "Unrecognized VM option 'MaxPermSize=256m'" [Doc: JDK 8 compatibility guide](https://www.oracle.com/java/technologies/javase/8-compatibility-guide.html) [Doc: java 17 man page, removed options](https://docs.oracle.com/en/java/javase/17/docs/specs/man/java.html#removed-java-options) [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java). [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)'s Production scenario is that upgrade.
- *Should we set `MaxMetaspaceSize`?* Only from measured use plus headroom, as a tripwire: unlimited means a leak shows up as a killed container instead of a Java error with a name, while a cap too low turns normal class loading into `OutOfMemoryError: Metaspace` ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), Best practices).
- *Metaspace grows after every redeploy. What is it?* A class-loader leak: something outside the application's loader still references one of its classes or objects, so none of its classes can be unloaded ([Q08.18](#q08-18)).

**Trap to avoid.** Saying "Metaspace is unlimited, so it cannot fail". Unlimited by flag still means limited by the machine or the container, and a leak with no cap fails later and less clearly.

</details>

<a id="q08-04"></a>
### Q08.04 · Concept · Beyond the heap: the native memory a JVM process uses, and the flag that bounds each area
<!-- ledger: architect-md-04-15 -->

A service runs with `-Xmx2g` in a container with a 3 GB limit. The heap graph is flat at 1.4 GB, yet the process's resident memory keeps creeping up, and the pod is eventually killed by the kernel. The interviewer asks: "What else besides the heap uses memory in a JVM process? Which flag, if any, bounds each part? And how would you see the breakdown?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The heap is one area of several. A HotSpot process also uses Metaspace and the compressed class space for classes, the code cache for JIT-compiled code, one stack per platform thread, direct and mapped byte buffers, the garbage collector's own structures, the JIT compilers' working memory, symbol tables, and whatever native libraries allocate. Some have a flag (`-XX:MaxMetaspaceSize`, `-XX:CompressedClassSpaceSize`, `-XX:ReservedCodeCacheSize`, `-Xss`, `-XX:MaxDirectMemorySize`); the GC and compiler overhead, the thread count and native libraries have none. Native Memory Tracking (`-XX:NativeMemoryTracking=summary`) breaks the JVM's own share down by category. A flat heap with growing resident memory points at one of the non-heap areas, not at `-Xmx`.

**Full explanation.** The areas and their bounds are [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)'s table; the answer to "which flag" is:

| Area | What grows it | Bound (HotSpot, JDK 25) |
|---|---|---|
| Java heap | objects and arrays | `-Xmx` |
| Metaspace | loaded classes, per class loader | `-XX:MaxMetaspaceSize` (unlimited by default) |
| Compressed class space | loaded classes | `-XX:CompressedClassSpaceSize` (1 GiB by default) |
| Code cache | JIT-compiled methods | `-XX:ReservedCodeCacheSize` (240 MB with tiered compilation) |
| Thread stacks | number of platform threads × stack size | `-Xss` per thread; no flag for the count |
| Direct byte buffers | `ByteBuffer.allocateDirect` | `-XX:MaxDirectMemorySize` (chosen by the JVM when unset) |
| GC and compiler structures | heap size, collector, compilation activity | no direct flag |
| Native libraries, JNI and FFM | the library's own allocations, `Arena` segments | none in the JVM ([§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)) |

The flags and defaults are the `java` man page's [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java) [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java) [Doc: java 25 man page, advanced JIT options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-jit-compiler-options-for-java) and the lab's flag readings [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java). For direct buffers, the man page says that if `MaxDirectMemorySize` is "not set, the flag is ignored and the JVM chooses the size for NIO direct-buffer allocations automatically" [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). Memory from an FFM `Arena` is not counted against that limit, as §8's lab shows ([§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)).

*Seeing the breakdown.* Two views, one from inside Java and one from the JVM:
1. The `java.lang.management` memory pools and buffer pools, which a metrics exporter can publish: in the lab, the non-heap pools are `Metaspace`, `Compressed Class Space` and the three `CodeHeap` segments, and the `direct` and `mapped` buffer pools are reported apart [Lab: RuntimeDataAreasTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/RuntimeDataAreasTest.java).
2. Native Memory Tracking, whose `summary` mode "tracks memory usage only by JVM subsystems, such as Java heap, class, code, and thread" [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). In the lab, the summary a JDK 25 child JVM prints at exit includes the categories `Java Heap`, `Class`, `Metaspace`, `Thread`, `Code`, `GC`, `Compiler`, `Symbol` and `Internal`, each with reserved and committed bytes [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java).

NMT counts only what the JVM itself allocates: it "doesn't track memory allocations by non-JVM code" [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77). A native library calling `malloc` directly does not appear in it, so a resident size well above NMT's committed total points at native code or at the C allocator, which is where [10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s diagnosis continues. Resident memory can also stay high after the JVM frees memory, because the allocator keeps it; JDK 25 offers `-XX:TrimNativeHeapInterval`, which trims the glibc native heap at an interval and "is only supported on Linux with GNU C Library (glibc)" [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java).

**Code.** NMT has to be switched on at start-up; then `jcmd` reads it from the running process, whose `VM.native_memory summary` option reports "total reserved and committed memory, along with memory usage summary by each subsystem" [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html) (the baseline-and-diff workflow is [10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s):

```bash
java -XX:NativeMemoryTracking=summary -jar app.jar
jcmd <pid> VM.native_memory summary
```

**Follow-ups an interviewer will ask.**
- *Which areas grow with the number of threads?* The stacks, one reservation per platform thread (`ThreadStackSize`, 1024 KB on Linux/x64 by default) [Lab: HotSpotMemoryFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s01/HotSpotMemoryFlagsTest.java), and the `Thread` category in NMT. Virtual threads keep their stacks on the heap instead [Doc: JEP 444](https://openjdk.org/jeps/444).
- *Does `-Xmx` plus the flags above give the container size?* No. Several areas have no flag (GC structures, compiler memory, native libraries), and the reservations are maximums, not use; size from measured committed memory, which is [10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)'s method.
- *Can a `ThreadLocal` leak show up outside the heap?* The values of a `ThreadLocal` are heap objects held from the thread, in its `threadLocals` map [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java), so they show in a heap dump, not in NMT; what grows natively is thread count, if threads are created without bound. The heap-side diagnosis is [10 § 8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s.
- *What does NMT cost?* It is off by default [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). The Troubleshooting Guide states that enabling it "will result in a 5-10 percent JVM performance drop" and adds "2 machine words to all malloc memory as a malloc header" [Doc: Java 25 Troubleshooting Guide, Native Memory Tracking](https://docs.oracle.com/en/java/javase/25/troubleshoot/diagnostic-tools.html#GUID-1F53A50E-86FF-491D-A023-8EC4F1D1AC77). Treat that as Oracle's estimate: turn it on in a canary or a reproduction, and measure on your workload.

**Trap to avoid.** Raising `-Xmx` because the pod was killed. If the heap graph was flat, a bigger heap leaves even less room for the area that is actually growing.

</details>

<a id="q08-05"></a>
### Q08.05 · Concept · What is in an object header (mark word, class pointer), what it is used for, and what compact object headers change

An interviewer asks: "Every Java object starts with a header. What is in it on HotSpot, which parts of the JVM use each piece, and what does Java 25's `-XX:+UseCompactObjectHeaders` change about it?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** By default a 64-bit HotSpot header is a mark word of 8 bytes plus a class word of 4 bytes (a compressed class pointer), 12 bytes in all; an array adds a 4-byte length. The mark word holds the identity hash code once it has been computed, the object's GC age, a self-forwarding bit and the lock bits; when an object's monitor is inflated, the lock bits say so. The class word says what the object is, for method dispatch, casts and reflection. Compact object headers fold a smaller, 22-bit class pointer into the mark word, so the whole header is 8 bytes. To make that work, locking must never overwrite the header, and the GC marks self-forwarded objects with a bit instead of a pointer. It is a product feature in Java 25 but off by default.

**Full explanation.** The JVMS mandates no object layout at all [Doc: JVMS 25 §2.7](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.7); this is HotSpot's, and [§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers) measures it. JEP 450 lists what the header serves: garbage collection ("storing forwarding pointers and tracking object ages"), the type system ("identifying an object's class, which is used for method invocation, reflection, type checks"), locking, and hash codes ("storing an object's stable identity hash code, once computed") [Doc: JEP 450](https://openjdk.org/jeps/450). Piece by piece, in the default layout:

| Piece | Size | Used by | What it holds |
|---|---|---|---|
| Mark word | 8 bytes ("the size of a machine address") | GC, locking, `hashCode` | from the top: unused bits, a 31-bit identity hash, unused bits, a 4-bit age, a self-forwarding bit, 2 lock bits |
| Class word | 4 bytes compressed (default), 8 uncompressed | type system | pointer to the class's metadata in the compressed class space |
| Array length (arrays only) | 4 bytes | bounds checks, `length` | the element count |

The mark-word bits are from `markWord.hpp` at `jdk-25-ga` [Src: HotSpot jdk-25-ga, markWord.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/markWord.hpp); the sizes are JEP 450's [Doc: JEP 450](https://openjdk.org/jeps/450) and the lab's (`int[0]` takes 16 bytes: 12 of header and 4 of length) [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java).

*How each user reads it.*
- **Locking.** An uncontended `synchronized` flips the tag bits from `01` (unlocked) to `00` (lightweight-locked); contention or `wait`/`notify` moves the object to `10` (monitor-locked) with a separate monitor structure [Doc: JEP 450](https://openjdk.org/jeps/450). How monitors behave is [11 § 6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy)'s subject.
- **GC age.** The age counts the young collections the object has survived; four bits cap it at 15, which is why the `java` man page says of `-XX:MaxTenuringThreshold` that "the largest value is 15" [Doc: java 25 man page, advanced GC options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-garbage-collection-options-for-java). Promotion is [09 § 2](09-jvm-garbage-collection.md#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)'s subject.
- **Identity hash.** `Object.hashCode()` (when not overridden) and `System.identityHashCode` compute the value on first use and store it in the header, so it stays stable when a collector moves the object [Doc: JEP 450](https://openjdk.org/jeps/450).
- **Class word.** It is never overwritten, so "an object's type information is always available" without coordinating with locking or GC [Doc: JEP 450](https://openjdk.org/jeps/450).

*What compact headers change.* JEP 450 "subsum[es] the class pointer, in compressed form, into the mark word": the header becomes 64 bits holding a 22-bit compressed class pointer, the unchanged 31-bit hash, four bits "reserved for future use by Project Valhalla", the age, a self-forwarded tag and the lock bits [Doc: JEP 450](https://openjdk.org/jeps/450). Three things had to change for the class pointer to be always readable inside the mark word [Doc: JEP 450](https://openjdk.org/jeps/450):
1. **Locking** no longer overwrites the mark word with a pointer. The legacy stack-locking scheme copied the header to the locking thread's stack and replaced it with a pointer to the copy, so compact headers are "not compatible with legacy locking".
2. **GC forwarding.** A collector that fails to copy an object marks it self-forwarded by "setting the third bit of the object header rather than by overwriting the entire header", and sliding collections encode forwarding in the lower 42 bits, which addresses up to 8 TB; with a larger heap and a collector other than ZGC, compact headers are disabled.
3. **Class pointers** shrink from 32 to 22 bits, and compact headers require compressed class pointers: in the lab, combining them with `-XX:-UseCompressedClassPointers` prints "Compact object headers require compressed class pointers. Disabling compact object headers." [Lab: CompressedPointerFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/CompressedPointerFlagsTest.java).

Status: experimental in Java 24 [Experimental in Java 24: -XX:+UnlockExperimentalVMOptions] [Doc: JEP 450](https://openjdk.org/jeps/450), a product feature in Java 25 whose non-goal is "to make compact object headers be the default object-header layout" [Final since Java 25, JEP 519] [Doc: JEP 519](https://openjdk.org/jeps/519); the lab's JDK 25 reports `UseCompactObjectHeaders` false by default [Lab: CompressedPointerFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/CompressedPointerFlagsTest.java). What the change saves per object is [Q08.06](#q08-06); whether to turn it on is [Q08.07](#q08-07).

**Follow-ups an interviewer will ask.**
- *Where did biased locking go?* It used header bits to bias a lock towards one thread. JEP 374 disabled it by default and deprecated its options in Java 15, because the gains "are far less evident today" and it added "a lot of complex code" [Doc: JEP 374](https://openjdk.org/jeps/374). In the lab, JDK 25 does not recognize the flag at all: `-XX:+UseBiasedLocking` stops the JVM with "Unrecognized VM option 'UseBiasedLocking'" [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java). Remove it from old start scripts like the PermGen flags ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)).
- *Does the header change with an object's state?* The class word never does. The mark word does: its lock bits change on every lock transition, its age on every young collection the object survives, and its hash bits the first time an identity hash is requested [Doc: JEP 450](https://openjdk.org/jeps/450). None of this changes the object's size.
- *Why not make headers 32 bits?* JEP 450 lists 32-bit headers as the "ultimate goal", but they would need "on-demand side storage for identity hash codes" and much more work [Doc: JEP 450](https://openjdk.org/jeps/450).
- *Can Java code read the header?* Not through any standard API: the JVMS hides object layout [Doc: JVMS 25 §2.7](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.7). Tools read it through JVM internals; standard code sees only sizes, through `Instrumentation.getObjectSize` ([Q08.06](#q08-06)).

**Trap to avoid.** Describing the header as "the object's class plus its lock" and stopping there. The interviewer is looking for the four users (type, locking, GC age and forwarding, identity hash) and for why compact headers needed changes to locking and to the collectors, not just a smaller number.

</details>

<a id="q08-06"></a>
### Q08.06 · Output · How many bytes do `new Object()`, a `Long`, an `int[3]` and a record of two `int`s take, with and without compact object headers?

`Q08_06` is started twice on JDK 25 (HotSpot, 64-bit), each time with `-javaagent` naming it as the agent, so that `premain` receives the `Instrumentation` instance before `main` runs: once with no other option, once with `-XX:+UseCompactObjectHeaders`. What does each run print?

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_06.java
    record TwoInts(int first, int second) {}

    public static void premain(String arguments, Instrumentation instrumentation) {
        Q08_06.instrumentation = instrumentation;
    }

    static long sizeOf(Object object) {
        Instrumentation current = instrumentation;
        if (current == null) {
            throw new IllegalStateException("start the JVM with -javaagent naming " + Q08_06.class.getName());
        }
        return current.getObjectSize(object);
    }

    public static void main(String[] args) {
        System.out.println("new Object(): " + sizeOf(new Object()));
        System.out.println("Long: " + sizeOf(Long.valueOf(1_000_000L)));
        System.out.println("int[3]: " + sizeOf(new int[3]));
        System.out.println("TwoInts: " + sizeOf(new TwoInts(1, 2)));
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Default headers:

```text
new Object(): 16
Long: 24
int[3]: 32
TwoInts: 24
```

With `-XX:+UseCompactObjectHeaders`:

```text
new Object(): 8
Long: 16
int[3]: 24
TwoInts: 16
```

Each size is header + payload, rounded up to 8 bytes. The header is 12 bytes by default and 8 with compact headers, so `new Object()` goes from 12 → 16 to exactly 8, a `Long` from 12 + 8 = 20 → 24 to 16, an `int[3]` from 12 + 4 (length) + 12 = 28 → 32 to 24, and the record from 12 + 8 = 20 → 24 to 16.

**Full explanation.** `Instrumentation.getObjectSize` returns "an implementation-specific approximation of the amount of storage consumed by the specified object" [Doc: Java 25 API, Instrumentation.getObjectSize](https://docs.oracle.com/en/java/javase/25/docs/api/java.instrument/java/lang/instrument/Instrumentation.html#getObjectSize(java.lang.Object)), and it is shallow: the object itself, not what its fields point to. The only standard way to get an `Instrumentation` is an agent: the JVM calls the `premain` of the class named in the jar's `Premain-Class` attribute before `main` [Doc: Java 25 API, java.lang.instrument](https://docs.oracle.com/en/java/javase/25/docs/api/java.instrument/java/lang/instrument/package-summary.html). The arithmetic, with [§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)'s rules (header, fields packed by size, padding to `ObjectAlignmentInBytes`, 8 by default):

| Object | Payload | Default: 12-byte header | Compact: 8-byte header |
|---|---|---|---|
| `new Object()` | none | 12 → padded to 16 | 8, no padding |
| `Long` | one `long`, 8 bytes | 20 → 24 | 16 |
| `int[3]` | 4-byte length + 3 × 4 bytes | 28 → 32 | 24 |
| record `TwoInts` | two `int`s, 8 bytes | 20 → 24 | 16 |

The lab runs `Q08_06` in two child JVMs with a manifest-only agent jar and asserts the eight lines exactly [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java); the same sizes appear in §2's wider measurement, which also checks them against the `ObjectLayout` model [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). A record is an ordinary final class as far as layout goes, so `TwoInts` costs what a class with two `int` fields costs. Each of the four shrinks by exactly 8 bytes because each default size had 4 or more bytes of padding or header to give back; the 4 bytes saved in the header either cross an 8-byte boundary or do nothing.

**Follow-ups an interviewer will ask.**
- *Does every object shrink with compact headers?* No. An `Integer` is 12 + 4 = 16 by default and 8 + 4 = 12 → 16 with compact headers: no change; the same holds for `int[0]` and `boolean[64]` [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). That is why the man page speaks of "4 bytes per object (on average)" [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java): per object the saving is 0 or 8.
- *And with `-XX:-UseCompressedOops`?* These four do not change, because none has a reference field; an `Object[4]` grows from 32 to 48 bytes and a class with one `Long` field from 16 to 24 [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java) ([Q08.07](#q08-07)).
- *So a `Long` field costs 24 bytes?* It costs a 4-byte reference in its owner plus a separate 24-byte `Long` object, unless the value comes from the `Long.valueOf` cache, which "will always cache values in the range -128 to 127" [Src: JDK 25, java.lang.Long](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Long.java), where many fields share one object. In the lab a class with one `long` field takes 24 bytes; a class with one `Long` field takes 16 plus the `Long`'s 24 [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). The cache itself is [01 §13](01-java-oop-fundamentals.md#13-wrappers-autoboxing-and-the-integer-cache)'s.
- *Will another JVM print the same numbers?* Not necessarily: the result is "useful for comparison within an implementation but not between implementations" [Doc: Java 25 API, Instrumentation.getObjectSize](https://docs.oracle.com/en/java/javase/25/docs/api/java.instrument/java/lang/instrument/Instrumentation.html#getObjectSize(java.lang.Object)), and the JVMS mandates no layout [Doc: JVMS 25 §2.7](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.7).

**Trap to avoid.** Answering "8 bytes for a `Long`" (the size of a `long`) or "4 bytes saved per object". The value is a fraction of the object; the header and padding decide the rest.

</details>

<a id="q08-07"></a>
### Q08.07 · Trade-off · Compressed oops and compact object headers: what each saves, what each costs, and the heap size where compressed oops switch off

A team runs a cache-heavy service with `-Xmx28g` and plans two changes: raise the heap to 40 GB "for headroom", and turn on `-XX:+UseCompactObjectHeaders` on Java 25. The interviewer asks: "What does each of these features do for memory, what does each cost, where does compressed oops stop working, and would you make either change?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Compressed oops store references as 32-bit offsets scaled by 8, so every reference field and every `Object[]` element takes 4 bytes instead of 8; the price is a shift (and sometimes a base add) on each decode, and a ceiling of `4GB * ObjectAlignmentInBytes`, 32 GB by default. At `-Xmx32g` HotSpot switches them off and every reference doubles, so a 40 GB heap may hold *less* than a 31 GB one for a reference-heavy cache. Compact object headers save 4 bytes of header, which turns into 8 or 0 bytes per object; the price is a slightly more complex class-pointer decode, locking and GC forwarding, a few cases where the JVM disables them, and the fact that they are not yet the default. Advice: do not cross 32 GB without measuring live data on both sides (prefer staying at 31 GB, or scaling out), and try compact headers in a canary, keeping them if live heap and CPU improve.

**Full explanation.** Both features shrink metadata, not data, and both are HotSpot-specific ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)).

| Criterion | Compressed oops | Compact object headers | Larger `ObjectAlignmentInBytes` (e.g. 16) |
|---|---|---|---|
| What it shrinks | each reference: 8 → 4 bytes | each header: 12 → 8 bytes | nothing; it extends compressed oops to bigger heaps |
| Saving per object | 4 bytes per reference field or array slot | 0 or 8 bytes, after padding | negative: more padding per object |
| Run-time cost | decode on each reference load: none, a shift, or a shift and a base add (mode by heap size) | class-pointer decode, the newer locking and GC-forwarding schemes | none beyond the padding |
| Default on JDK 25 | on, up to the limit | off | 8 |
| Limit or condition | `4GB * ObjectAlignmentInBytes` (32 GB at 8) | needs compressed class pointers; off for heaps over 8 TB without ZGC, and with JVMCI | must be a power of two from 8 to 256 |

Sources for the table: the HotSpot VM guide explains compressed oops as "32-bit object offsets from the 64-bit Java heap base address", reaching "about 32 gigabytes", decoded by scaling by 8 and adding the base [Doc: Java 25 HotSpot VM Guide, Compressed Ordinary Object Pointer](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html); the man page gives the default range of 32 GB, the `4GB * ObjectAlignmentInBytes` formula, the 8-to-256 range of the alignment, and says that representing references as 32-bit offsets "typically increases performance when running the application with Java heap sizes smaller than the compressed oops pointer range" [Doc: java 25 man page, advanced runtime options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#advanced-runtime-options-for-java). The compact-header column is JEP 450's: decoding the class pointer needs "some simple arithmetic" whose cost "is low compared to the cost of the memory accesses involved in a GC walk", the risks name "performance costs for indirectly accessing the class pointer, using the alternative stack locking scheme, and employing the alternative GC sliding forwarding machinery", and the disabling conditions are those of [Q08.05](#q08-05) [Doc: JEP 450](https://openjdk.org/jeps/450).

*The decode modes, observed.* The VM guide says that with zero-based compressed oops the base add disappears and that "for heap sizes less than 4 gigabytes" the JVM can also avoid the scaling [Doc: Java 25 HotSpot VM Guide, Zero-Based Compressed Ordinary Object Pointers](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html). In the lab, `-Xlog:gc+heap+coops=debug` on JDK 25 (Linux/x64) reports mode `32-bit` at `-Xmx1g`, `Zero based` at `-Xmx8g`, a `Non-zero` base at `-Xmx31g`, and no compressed-oops mode at all at `-Xmx32g` [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java); the switch itself is §2's flag test, true at `-Xmx31g` and false at `-Xmx32g`, and true again at `-Xmx48g` with `-XX:ObjectAlignmentInBytes=16` [Lab: CompressedPointerFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/CompressedPointerFlagsTest.java). Where the heap lands in the address space depends on the operating system, so the mode for a given size can differ on another machine; read it with that log tag.

*What compact headers buy.* JEP 519 reports SPECjbb2015 using "22% less heap space and 8% less CPU time" in one setting and 15% fewer collections in another [Doc: JEP 519](https://openjdk.org/jeps/519). Those are Oracle's benchmark settings, not a promise: per object the lab shows savings of 8 bytes for `new Object()`, `Long`, `int[3]` and a two-`int` record, and none for `Integer` [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java), so the gain depends on how many of a heap's objects sit just above an 8-byte boundary.

*When each wins.*
- **Stay under 32 GB with compressed oops** when the heap is reference-heavy (maps, lists, object graphs): crossing the limit adds 4 bytes to every reference, and §2's lab shows an `Object[4]` growing from 32 to 48 bytes [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). For the team above, 40 GB with 8-byte references may hold about what 31 GB held with 4-byte ones; measure the live set after a full collection on both sizes before deciding.
- **Go above 32 GB** when the data is mostly large primitive arrays or byte buffers, where references are few and the extra heap is real, or raise `ObjectAlignmentInBytes` to 16 to keep compressed oops up to 64 GB and pay extra padding on every object (measure; [Ex08.2](#ex08-2) practices the arithmetic).
- **Turn on compact headers** for heaps of many small objects, after a canary shows lower live heap and no CPU regression; keep the flag out where JVMCI is used or heaps exceed 8 TB without ZGC, since the JVM would silently switch it off [Doc: JEP 450](https://openjdk.org/jeps/450). Java 27 makes them the default layout [Doc: JEP 534](https://openjdk.org/jeps/534), so adopting them on 25 is also an early test of the future default.

**Follow-ups an interviewer will ask.**
- *How do you check what a running JVM really uses?* Read final flag values, not the command line: `-XX:+PrintFlagsFinal` or `HotSpotDiagnosticMXBean` for `UseCompressedOops` and `UseCompactObjectHeaders`, and `-Xlog:gc+heap+coops=debug` for the mode ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)) [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java).
- *Do compact headers and compressed oops combine?* Yes; they shrink different things, and the lab's compact-header sizes are measured with compressed oops on [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). What compact headers do need is compressed *class* pointers ([Q08.05](#q08-05)).
- *Why not just turn compressed oops off for "faster" pointers?* Because the decode is cheap and the memory is not: the VM guide notes that "bandwidth and cache are in short supply", which is the reason compressed oops exist [Doc: Java 25 HotSpot VM Guide, Compressed Ordinary Object Pointer](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html). Turn them off only to test a hypothesis, with a measurement.
- *Do these change program behavior?* No. Layout is invisible to Java code [Doc: JVMS 25 §2.7](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.7), and JEP 450 requires the original layout and sizes to be kept exactly when the feature is off [Doc: JEP 450](https://openjdk.org/jeps/450). What changes is footprint, GC frequency and CPU, which is what the canary measures.

**Trap to avoid.** "More heap is always more room." Past `4GB * ObjectAlignmentInBytes` the same objects need more bytes, so a larger `-Xmx` can hold fewer of them; give the 32 GB threshold and say how you would measure the live set before and after.

</details>

<a id="q08-08"></a>
### Q08.08 · Concept · How `new` allocates in HotSpot: TLABs, bump-the-pointer, and the slow path

An interviewer asks: "Walk me through what HotSpot does when a request thread runs `new Order(id, lines)`. Does it take a lock on the heap? What happens when the object does not fit? And why do people say allocation in Java is cheap?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The `new` instruction first makes sure `Order` is loaded and initialized, then asks for memory. In HotSpot each thread allocates in its own thread-local allocation buffer (TLAB), a chunk of the heap that only it allocates into, so the common case is a bounds check and a pointer increment: no lock, no atomic instruction. The memory is then zeroed and the header written, and only after that does the constructor run. When the object does not fit, the thread either retires its TLAB and gets a new one from the shared heap, or, if the TLAB still has too much free space to throw away, allocates this one object directly in the shared heap. That is why allocation is cheap: the shared, synchronized work happens once per TLAB, not once per object. The cost that remains grows with the object's size, and the real bill comes later, from the garbage collector.

**Full explanation.** The steps, in order, for one `new` (the mechanism is [§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement)'s):

1. **Resolve and initialize the class.** The JVMS `new` instruction resolves the class and, "on successful resolution of the class, it is initialized if it has not already been initialized" [Doc: JVMS 25 §6.5 new](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.new). That is the "an instance is created" trigger of [§4](#4-class-loading-linking-and-initialization).
2. **Bump the pointer in the TLAB.** If the TLAB's `end - top` is at least the object's size, `top` moves forward by that size and the old `top` is the new object's address [Src: HotSpot jdk-25-ga, threadLocalAllocBuffer.inline.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/threadLocalAllocBuffer.inline.hpp). No other thread allocates in this buffer, so nothing is synchronized.
3. **The slow path, when it does not fit.** `MemAllocator::mem_allocate` keeps the TLAB if its free space is above the refill waste limit and allocates this object outside it, in the shared heap; otherwise it retires the TLAB and asks the collector for a new one [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp). Retiring fills the unused tail with a dummy object (`insert_filler` calls `fill_with_dummy_object`), so the heap stays a walkable sequence of objects for the collector [Src: HotSpot jdk-25-ga, threadLocalAllocBuffer.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/threadLocalAllocBuffer.cpp). If the collector has no memory to give, this is where a collection, and in the end an `OutOfMemoryError`, comes from ([09 § 1](09-jvm-garbage-collection.md#1-reachability-gc-roots-and-what-a-collector-guarantees), [10 § 9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means)).
4. **Zero the body, write the header.** The fields are cleared and the header ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)) is written, the class pointer last, with a release store [Src: HotSpot jdk-25-ga, memAllocator.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/memAllocator.cpp). This is where default field values come from: the JVMS says the instance variables are "initialized to their default initial values" by `new` itself [Doc: JVMS 25 §6.5 new](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.new).
5. **Run the constructor.** "The new instruction does not completely create a new instance; instance creation is not completed until an instance initialization method … has been invoked" [Doc: JVMS 25 §6.5 new](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.new): javac follows `new` with `invokespecial <init>`, and the constructor's assignments overwrite the zeros ([§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)).

*How big is a TLAB?* It is sized per thread and resized at each collection. HotSpot assumes each thread's TLAB is on average half full at a collection and aims for a number of refills per collection of `100 / (2 * TLABWasteTargetPercent)`, which is 50 with the default of 1; the new size is the thread's share of recent allocation divided by that target, clamped between a minimum and a maximum [Src: HotSpot jdk-25-ga, threadLocalAllocBuffer.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/threadLocalAllocBuffer.cpp). So a thread that allocates a lot gets bigger TLABs and a mostly idle one gets small ones. The flags that steer it, with their JDK 25 defaults read from a child JVM:

| Flag | Default | Meaning (tlab_globals.hpp) |
|---|---|---|
| `UseTLAB` | `true` | "Use thread-local object allocation" |
| `ResizeTLAB` | `true` | "Dynamically resize TLAB size for threads" |
| `TLABSize` | `0` | "Starting TLAB size (in bytes); zero means set ergonomically" |
| `MinTLABSize` | `2048` | "Minimum allowed TLAB size (in bytes)" |
| `TLABWasteTargetPercent` | `1` | "Percentage of Eden that can be wasted (half-full TLABs at GC)" |
| `TLABRefillWasteFraction` | `64` | "Maximum TLAB waste at a refill (internal fragmentation)" |

Sources for the table: [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java) for the values, [Src: HotSpot jdk-25-ga, tlab_globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/tlab_globals.hpp) for the descriptions.

*Why "cheap" is true and where it stops.* Per object, the fast path is a compare and an add on thread-local data; the shared heap is touched once per TLAB, about 50 times per thread between two collections at the default target. What does not go away is the zeroing, proportional to size, and the collector's work, proportional to how much survives ([09 § 2](09-jvm-garbage-collection.md#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). And when the JIT can prove the object never escapes, it is not allocated at all ([Q08.09](#q08-09)).

**Follow-ups an interviewer will ask.**
- *If the TLAB is private, are the objects in it private too?* No. Only the right to allocate into the buffer is per thread; the objects are ordinary heap objects, and once a reference to one is published any thread can read it. Whether that thread sees the constructor's writes is a Java Memory Model question, safe publication, which is [11 § 10](11-concurrency-threads-and-jmm.md#10-safe-publication-final-fields-and-double-checked-locking)'s.
- *How do you find which code allocates the most?* With JDK Flight Recorder. Its event types include `jdk.ObjectAllocationInNewTLAB` ("Allocation in new Thread Local Allocation Buffer"), `jdk.ObjectAllocationOutsideTLAB` ("Allocation outside Thread Local Allocation Buffers") and `jdk.ObjectAllocationSample`, whose weights, aggregated over many samples, give "a statistically accurate representation of the allocation pressure" per class, thread or stack trace [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java) [Src: JDK 25, `jfr metadata`]. Recording and reading them is [10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)'s subject; `-Xlog:gc+tlab=debug` gives the per-collection totals ([§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement)).
- *Should you tune `TLABSize`?* Rarely. With `ResizeTLAB` on, each thread's size follows its own allocation rate [Src: HotSpot jdk-25-ga, threadLocalAllocBuffer.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/threadLocalAllocBuffer.cpp). Look at the `slow allocs` and `waste` figures of the TLAB log first; a high slow-allocation count usually means large arrays on a hot path, which is a code fix.
- *What about objects too large for any TLAB?* They take the outside-TLAB path of step 3. How each collector places very large objects (G1 handles them specially) is [09 § 5](09-jvm-garbage-collection.md#5-g1-in-depth-regions-remembered-sets-mixed-collections-and-humongous-objects)'s.

**Trap to avoid.** Saying that every `new` synchronizes on a shared heap, or the opposite, that allocation is free. The fast path is lock-free and thread-local; the cost that remains is zeroing, the occasional refill, and above all the collector's work for whatever survives.

</details>

<a id="q08-09"></a>
### Q08.09 · Concept · Escape analysis and scalar replacement: what the JIT can remove, what defeats it, and why you cannot design around it

An interviewer asks: "What is escape analysis, and what does HotSpot do with its result? A colleague says 'small temporary objects are free in Java because of escape analysis, so allocation never matters'. Is that right?" Then, pointing at this loop, which publishes one `Point` in 1,024 for a debugging view: "How many bytes does each iteration allocate once the loop is hot?"

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_09.java
    static long escapesOnRareBranch(int iterations) {
        long total = 0;
        for (int i = 0; i < iterations; i++) {
            Point point = new Point(i, i + 1L);
            if ((i & 1023) == 0) {
                lastPublished = point;
            }
            total += point.x() + point.y();
        }
        return total;
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Escape analysis is a C2 compiler pass that decides, for each allocation in the code it compiles, whether the object can be seen outside that compiled code. If it cannot, C2 removes the allocation and keeps the fields in registers (scalar replacement), and it removes locks on objects that do not escape the thread. HotSpot does not allocate on the stack. The colleague is wrong because the analysis is fragile: it runs only in C2-compiled code, after warm-up; it works per allocation site, for every path the compiled code keeps; and it depends on inlining. The loop above allocates a whole `Point`, 32 bytes, on *every* iteration, not one in 1,024: the rare branch is compiled, so the allocation site escapes. The same loop with a branch that is never taken allocates nothing.

**Full explanation.** C2 classifies each allocation as `NoEscape`, `ArgEscape` or `GlobalEscape`, and only `NoEscape` objects can be replaced by their fields; `ArgEscape` objects keep the allocation but lose their locks [Src: HotSpot jdk-25-ga, escape.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/escape.hpp). The Oracle guide states the result: C2 "eliminates the scalar replaceable object allocations and the associated locks" and "does not replace a heap allocation with a stack allocation" [Doc: Java 25 HotSpot VM Guide, Escape Analysis](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html). [§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement) shows the basic cases measured; this answer is about the limits.

*Why the rare branch costs every iteration.* The analysis is an adaptation of Choi et al.'s algorithm, and escape.hpp says plainly that "the flow-insensitive analysis described in the paper has been implemented" [Src: HotSpot jdk-25-ga, escape.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/escape.hpp). Flow-insensitive means it does not ask *on which path* the object escapes: one store to a static field anywhere in the compiled code marks the allocation site `GlobalEscape`, and every object it creates is then allocated. In the lab the loop above allocates at least 28 bytes per iteration after warm-up (32 in every run, one `Point`) [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java).

*Why a branch never taken costs nothing.* The same loop with `if (i < 0)` around the store allocates under 16 bytes per iteration (0 in every run) [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java). C2 compiles from the interpreter's profile: when a branch "seems never taken", it does not compile the branch at all and puts an *uncommon trap* there instead, a call back into the interpreter tagged `Reason_unstable_if` [Src: HotSpot jdk-25-ga, parse2.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/opto/parse2.cpp). The store is no longer in the compiled code, so the `Point` does not escape there. If the branch is ever taken, the code deoptimizes, the eliminated objects are re-created (`realloc_objects`, [§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement)) and the method is later recompiled with the branch in it, now allocating.

*What defeats it, summed up.*

| Situation | Allocated? | Basis |
|---|---|---|
| Object only read inside the hot loop | no (after warm-up) | [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java) |
| Stored in a static field, a collection, a long-lived object | yes | [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java) |
| Stored on a rarely taken path that the profile has seen | yes, on every path | [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java) |
| Stored on a path the profile has never seen | no, until the path runs | [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java) |
| Passed to a method that is inlined / not inlined | no / yes | [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java) |
| Interpreter, C1 only, or `-XX:-DoEscapeAnalysis` | yes | [Lab: EscapeAnalysisTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/EscapeAnalysisTest.java) |

*Why you cannot design around it.* Every row depends on something the source code does not control: whether and when C2 compiles the method, what the profile saw during warm-up, and the inlining decisions, which change with method size, call-site type profiles and JDK version ([10 § 2](10-jvm-performance-and-troubleshooting.md#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)). A refactor that adds a log statement or splits a method can move an allocation from "removed" to "allocated" with no visible change. So the sound position is: write small objects freely, because both outcomes are cheap ([Q08.08](#q08-08)), and when a path's allocation rate truly matters, measure it in bytes per operation on the real call path, and if needed remove the allocation in the code (a primitive field, a reused buffer the code owns), not by hoping the JIT will.

**Follow-ups an interviewer will ask.**
- *Does escape analysis remove `synchronized` on a local `StringBuffer`?* It can: C2 "also eliminates locks for objects that do not globally escape" [Doc: Java 25 HotSpot VM Guide, Escape Analysis](https://docs.oracle.com/en/java/javase/25/vm/java-hotspot-virtual-machine-performance-enhancements.html), controlled by `EliminateLocks`, on by default [Lab: TlabFlagsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s03/TlabFlagsTest.java). The same limits apply, and the answer is still to use `StringBuilder` for local work.
- *Does Java have stack allocation, then?* Not in HotSpot: the guide says so in those words (quoted above). Scalar replacement is better than stack allocation when it applies, because the object disappears entirely, but there is no language feature that asks for it.
- *How do you check whether a path depends on it?* Measure allocated bytes per operation (`getCurrentThreadAllocatedBytes`, [§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement)) with defaults and again with `-XX:-DoEscapeAnalysis`; the difference is what escape analysis is saving you on that path today. Use the flag only as that diagnostic.
- *Would a benchmark of this loop be valid?* Only with a harness that controls warm-up and dead-code elimination (JMH, [10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)), and only for the profile it ran: a benchmark that never takes the rare branch measures the 0-byte version.

**Trap to avoid.** Treating escape analysis as a guarantee ("temporaries are free") or as a myth ("Java allocates everything"). Both are wrong; say what removes an allocation, what defeats it, and that you would measure before relying on either.

</details>

<a id="q08-10"></a>
### Q08.10 · Concept · Loading, linking and initialization: what happens in each phase, and which error each phase throws
<!-- ledger: core-java-240-03-25, core-java-240-03-26, core-java-240-06-10 (secondary; primaries in 06 and 01) -->

An interviewer asks: "Before a class's code can run, the JVM loads, links and initializes it. What does each phase do, when does each happen, and which error tells you a class failed in which phase? And how long does a `static` field live?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** *Loading* finds the class's bytes through a class loader and creates the class; it fails with `ClassFormatError` (not a class file), `UnsupportedClassVersionError` (too new a version), `NoClassDefFoundError` (missing, or the bytes name another class), or `ClassNotFoundException` when code asked for the class by name. *Linking* verifies the bytecode (`VerifyError`), prepares the static fields with default values, and resolves symbolic references, possibly lazily, one at a time (`NoSuchMethodError`, `NoSuchFieldError`, `IllegalAccessError`, `IncompatibleClassChangeError`, `NoClassDefFoundError`). *Initialization* runs the static initializers, once, at the first active use; if one throws, the first caller gets `ExceptionInInitializerError` and every later one `NoClassDefFoundError: Could not initialize class`. A static field lives as long as its class, and a class lives until its defining class loader can be garbage-collected, which for the application loader means the life of the JVM, but not for a plugin's or a redeployed web app's loader.

**Full explanation.** The phases are [§4](#4-class-loading-linking-and-initialization)'s; this answer maps them to their errors, which is what you need to read a stack trace.

| Phase | What it does | When | Errors (JVMS) |
|---|---|---|---|
| Loading (creation) | a loader finds the bytes; the JVM parses them and creates the class | when the class is first needed, or when code asks for it by name | `ClassFormatError`, `UnsupportedClassVersionError` (a subclass of it), `NoClassDefFoundError` (wrong name, or the loader could not find it), `LinkageError` (duplicate definition), `ClassCircularityError`, `IncompatibleClassChangeError` (e.g. the superclass is an interface) |
| Verification | checks the bytecode is type-safe | during linking; in HotSpot, before initialization | `VerifyError` |
| Preparation | creates static fields with default values | during linking | none of its own |
| Resolution | turns each symbolic reference into a direct one | eagerly or lazily, at the latest when an instruction uses it | `NoClassDefFoundError`, `IllegalAccessError`, `NoSuchFieldError`, `NoSuchMethodError`, `IncompatibleClassChangeError` |
| Initialization | runs `<clinit>` (static initializers in text order) | at the first active use ([Q08.11](#q08-11)) | `ExceptionInInitializerError`, then `NoClassDefFoundError` |

Sources for the table: loading errors from JVMS §5.3.5, which lists them in that order ("derivation throws a ClassFormatError", "an UnsupportedClassVersionError", "a NoClassDefFoundError" when the bytes do "not actually represent a class or interface named N", a `LinkageError` when the loader is already recorded as initiating loader of N, a `ClassCircularityError` when the JVM is already deriving N for that loader) [Doc: JVMS 25 §5.3.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3.5); verification from §5.4.1, "a VerifyError must be thrown at the point in the program that caused the class or interface to be verified" [Doc: JVMS 25 §5.4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.1); resolution from §5.4.3 (field lookup failure "throws a NoSuchFieldError", method lookup failure "a NoSuchMethodError", access control "an IllegalAccessError") [Doc: JVMS 25 §5.4.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.3); initialization from §5.5, which wraps any exception that is not an `Error` in an `ExceptionInInitializerError` and labels the class erroneous [Doc: JVMS 25 §5.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.5).

*Seen in the lab.* Handing raw bytes to `defineClass` gives each loading error in turn: four junk bytes → `ClassFormatError`; a valid class with major version 70 → `UnsupportedClassVersionError` whose message says "class file version 70.0" and that this runtime recognizes versions "up to 69.0" (Java 25); a valid class defined under another name → `NoClassDefFoundError` with "wrong name"; the same class defined twice by one loader → `LinkageError` "duplicate class definition" [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java). A class that is not type-safe loads fine and throws `VerifyError` when it is initialized, and a missing dependency throws `NoClassDefFoundError` only when the method that uses it runs [Lab: LinkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/LinkingTest.java).

*`ClassNotFoundException` vs `NoClassDefFoundError`, by phase.* `ClassNotFoundException` is the checked exception of the by-name APIs: `ClassLoader.loadClass`, `Class.forName`; in the lab, `loadClass("com.acme.Missing")` throws it [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java). It is not "the JVM failed to load": it is your code asking for a name that no loader has. When the *JVM* needs a class while resolving a reference in already compiled code and the loader throws `ClassNotFoundException`, "the process of loading and creating C then fails with a NoClassDefFoundError whose cause is the ClassNotFoundException" [Doc: JVMS 25 §5.3.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3.1): the class was there at compile time and is missing at run time. `NoClassDefFoundError` has a second meaning, "Could not initialize class", after a failed static initializer. Telling the two apart from the message and the cause chain is [Q06.12](06-java-exceptions-strings-io.md#q06-12)'s.

**Follow-ups an interviewer will ask.**
- *How long does a `static` field live?* As long as its class, which is not always the whole application. JLS §12.7: "A class or interface may be unloaded if and only if its defining class loader may be reclaimed by the garbage collector", and classes of the bootstrap loader are never unloaded [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7). For classes on the class path (application loader) that means until the JVM exits; for a plugin, a redeployed web application or a test framework's loader it ends with the loader, and in the lab such a class is collected once nothing refers to its loader ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)) [Lab: ClassUnloadingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassUnloadingTest.java). A static field that refers to a large cache keeps it alive exactly that long, which is how class-loader leaks hold memory ([Q08.18](#q08-18)).
- *Why does HotSpot verify late?* The JVMS allows it: verification may happen any time before initialization, as long as the error is thrown at the point that caused it [Doc: JVMS 25 §5.4.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.1). In practice it means bytecode generated by an agent or a proxy library can fail on the first request that uses the class, not at start-up [Lab: LinkingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/LinkingTest.java).
- *What is the `NoSuchMethodError` after a dependency upgrade?* Resolution failing: the caller was compiled against a method the library at run time no longer has. Compile and test against the exact versions you deploy ([§4](#4-class-loading-linking-and-initialization)); two versions of a library on one class path are [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s.
- *Is `UnsupportedClassVersionError` a version problem in the JVM or in the build?* In the build: a class compiled for a newer release than the runtime. The fix is `--release` set to the oldest runtime you deploy on, [Q01.03](01-java-oop-fundamentals.md#q01-03).

**Trap to avoid.** Saying `ClassNotFoundException` and `NoClassDefFoundError` are "the same error for missing classes". One is a checked exception from a lookup by name; the other is a `LinkageError` from code compiled against a class, or the after-effect of a failed static initializer. Name the phase and the API.

</details>

<a id="q08-11"></a>
### Q08.11 · Output · Which of these lines initializes `Config`: a constant, an array, a class literal, `Class.forName` with `false`, a subclass's inherited static field, a static method call?

`Q08_11` is started in a fresh JVM (so neither nested class has been initialized). What does it print?

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_11.java
    static class Config {
        static final int MAX_ITEMS = 50; // a constant variable
        static int requests;

        static {
            System.out.println("Config initialized");
        }

        static int limit() {
            return MAX_ITEMS;
        }
    }

    static class SubConfig extends Config {
        static {
            System.out.println("SubConfig initialized");
        }
    }

    private Q08_11() {}

    public static void main(String[] args) throws ClassNotFoundException {
        System.out.println("1 constant: " + Config.MAX_ITEMS);
        Config[] slots = new Config[3];
        System.out.println("2 array: " + slots.length);
        Class<?> literal = Config.class;
        System.out.println("3 class literal: " + literal.getSimpleName());
        Class<?> found = Class.forName(Config.class.getName(), false, Q08_11.class.getClassLoader());
        System.out.println("4 forName(false): " + found.getSimpleName());
        System.out.println("5 inherited field: " + SubConfig.requests);
        System.out.println("6 static method: " + Config.limit());
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).**

```text
1 constant: 50
2 array: 3
3 class literal: Config
4 forName(false): Config
Config initialized
5 inherited field: 0
6 static method: 50
```

Lines 1 to 4 do not initialize `Config`. Line 5 does, because `requests` is declared in `Config`: the message prints before "5 inherited field" because the field is read while the string is being built. `SubConfig` is never initialized, and line 6 initializes nothing because `Config` already is.

**Full explanation.** A class is initialized only by the actions JLS §12.4.1 lists: creating an instance, calling a static method it declares, assigning a static field it declares, using a static field it declares "and the field is not a constant variable", and certain reflective calls; "a class or interface will not be initialized under any other circumstance" [Doc: JLS 25 §12.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.1). Line by line:

1. `Config.MAX_ITEMS` is a constant variable (`final`, primitive type, constant initializer), so javac copies `50` into `main` and no field access exists at run time [Doc: JLS 25 §13.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.1). Nothing touches `Config`.
2. Creating an *array* of `Config` creates an array object, not a `Config`; array creation is not in the list.
3. A class literal gives the `Class` object, which exists once the class is loaded; loading is not initialization ([§4](#4-class-loading-linking-and-initialization)).
4. `Class.forName(name, false, loader)` loads without initializing, because `initialize` is `false` [Doc: Java 25 API, Class.forName](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#forName(java.lang.String,boolean,java.lang.ClassLoader)).
5. `SubConfig.requests` names the subclass, but the field is declared in `Config`, and "a reference to a static field … causes initialization of only the class or interface that actually declares it, even though it might be referred to through the name of a subclass" [Doc: JLS 25 §12.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.1). `Config`'s static block prints before the `println` of line 5 runs, because the argument string is evaluated first.
6. `Config.limit()` is a static method call, an initialization trigger, but initialization happens once and `Config` is already initialized.

The lab runs `Q08_11` in a child JVM and asserts the seven lines exactly [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java); the same rules, checked one action per fresh class loader, are [§4](#4-class-loading-linking-and-initialization)'s table [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java).

**Follow-ups an interviewer will ask.**
- *What if `MAX_ITEMS` were `static final Integer`?* Then it is not a constant variable (`Integer` is neither primitive nor `String`), line 1 reads the field with `getstatic`, and "Config initialized" prints first, before "1 constant: 50" [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java).
- *And `new SubConfig()` on line 5?* Creating a `SubConfig` initializes it, and initializing a class first initializes its superclass, so both messages print, `Config` first [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2) [Lab: InitializationTriggersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationTriggersTest.java). The order of static blocks, instance initializers and constructors across a hierarchy is [Q01.12](01-java-oop-fundamentals.md#q01-12)'s.
- *And `Class.forName("…Config")` with one argument?* It initializes: "A call to `forName("X")` causes the class named `X` to be initialized" [Doc: Java 25 API, Class.forName](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#forName(java.lang.String)).
- *Why does this matter in practice?* Because "warming up" a class with a class literal, `loadClass` or `forName(…, false, …)` does not run its static initializer, so its cost and its failures still land on the first real use ([§4](#4-class-loading-linking-and-initialization)'s Production scenario).

**Trap to avoid.** Expecting "Config initialized" at line 1 (the constant is inlined) or "SubConfig initialized" at line 5 (only the declaring class is initialized), or putting it after the "5 inherited field" line (the field is read before `println` runs).

</details>

<a id="q08-12"></a>
### Q08.12 · Design · A lazily created, thread-safe singleton: the holder idiom and why the JVM makes it safe, vs an enum and an eager field

An interviewer asks: "You need one shared `Settings` object, expensive to build, created only if it is actually used, and safe when many threads ask for it at once. Show me how you would write it without `synchronized`, explain why it is thread-safe, and compare it with an enum and with a plain `static final` field."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Use the holder idiom: a private static nested class whose only field is `static final Settings INSTANCE = new Settings()`, returned by `Settings.instance()`. The instance is created when `instance()` first reads `Holder.INSTANCE`, because that read initializes `Holder`, and the JVM's class-initialization procedure guarantees that the initializer runs exactly once, that every other thread waits until it finishes, and that every thread then sees the fully built object. It needs no `volatile` and no lock in your code. An enum with one constant gives the same guarantees, and also refuses reflective construction and keeps one instance through serialization, but it is created when the enum is first used. A plain `static final` field is already lazy per class, and is the right choice when the class has nothing else that would initialize it early. In a Spring application, the container's singleton bean usually replaces all three.

**Full explanation.** The approach: let the JVM's initialization lock do the synchronization by putting the instance in a class that nothing else touches.

1. `Settings` keeps its other static members (here `name()`), and declares a private nested class `Holder` with one field.
2. `instance()` returns `Holder.INSTANCE`; that is a `getstatic` of a field declared in `Holder`, an initialization trigger [Doc: JLS 25 §12.4.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.1).
3. The first thread to get there initializes `Holder`, which runs `new Settings()`; any other thread arriving meanwhile waits on `Holder`'s initialization lock.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_12.java
    static final class Settings {
        static final AtomicInteger CONSTRUCTED = new AtomicInteger();

        static {
            System.out.println("Settings initialized");
        }

        private Settings() {
            CONSTRUCTED.incrementAndGet();
            System.out.println("Settings instance created");
        }

        static String name() {
            return "settings";
        }

        static Settings instance() {
            return Holder.INSTANCE; // getstatic Holder.INSTANCE: initializes Holder on first use
        }

        private static final class Holder {
            static final Settings INSTANCE = new Settings();
        }
    }
```

*Why it is lazy.* Calling `Settings.name()` initializes `Settings` but not `Holder`: in the lab "Settings initialized" and "name: settings" print before "Settings instance created", which appears only at the first `instance()` call [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java).

*Why it is thread-safe.* JLS §12.4.2 gives each class a unique initialization lock; a thread that finds the class being initialized by another thread blocks until that initialization completes, and the initializing thread marks the class fully initialized and notifies the waiters under that lock [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2). Visibility follows from the same lock: a release followed by an acquire of one lock is a happens-before edge [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5), so the constructor's writes are visible to every thread that later reads `INSTANCE`. After initialization the JVM may skip the lock, "provided that, in terms of the memory model, all happens-before orderings that would exist if the lock were acquired, still exist" [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2), which is why later calls cost a plain field read. In the lab, 32 threads released together all receive one instance, and the constructor ran once [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java); [§4](#4-class-loading-linking-and-initialization) shows the waiting thread held until the initializer finishes [Lab: InitializationProcedureTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationProcedureTest.java).

*The options compared.*

| Criterion | Holder idiom | Enum singleton | Eager `static final` field | Double-checked locking |
|---|---|---|---|---|
| When the instance is created | first `instance()` call | first use of the enum | first use of the class (any static member) | first `getInstance()` |
| Who synchronizes | class-initialization lock | class-initialization lock | class-initialization lock | your code: `volatile` + `synchronized` |
| Reflection can make a second one | yes, through `setAccessible` on the private constructor | no: "Cannot reflectively create enum objects" | yes | yes |
| Serialization keeps one instance | only with `readResolve` | yes, by the spec | only with `readResolve` | only with `readResolve` |
| Failure in the constructor | `ExceptionInInitializerError`, then never retried | same | same, and the whole class is unusable | can be retried on the next call |
| Can extend a class | yes | no (enums extend `Enum`) | yes | yes |

Sources for the table: the enum rows from JLS §8.9, "Reflective instantiation of enum classes is prohibited" and serialization "ensures that duplicate instances are never created as a result of deserialization" [Doc: JLS 25 §8.9](https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.9), `Constructor.newInstance` throwing `IllegalArgumentException` "if this constructor pertains to an enum class" [Doc: Java 25 API, Constructor.newInstance](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/Constructor.html#newInstance(java.lang.Object...)), and the serialization spec: "the serialized form of an enum constant consists solely of its name", read back with `Enum.valueOf` [Doc: Java Object Serialization Specification, 1.12](https://docs.oracle.com/en/java/javase/25/docs/specs/serialization/serial-arch.html#serialization-of-enum-constants). In the lab, `newInstance` on the enum's constructor throws `IllegalArgumentException: Cannot reflectively create enum objects`, a serialized enum constant comes back as the same object, and a `Serializable` class singleton without `readResolve` comes back as a second object [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java). The "reflection can make a second one" cells for classes rest on `setAccessible(true)` switching off the access check for a private constructor of a class on the class path ([§7](#7-reflection-methodhandles-and-their-cost)). The failure row is [§4](#4-class-loading-linking-and-initialization)'s erroneous state; double-checked locking and why its field must be `volatile` are [11 § 10](11-concurrency-threads-and-jmm.md#10-safe-publication-final-fields-and-double-checked-locking)'s.

*Which to choose.*
- **Eager field** when the class exists only to hold the instance: it is already lazy at class granularity, and the simplest.
- **Holder idiom** when the class has other static members used without the instance (constants, factory methods), so that using them does not build it.
- **Enum** when the singleton must resist reflection and serialization (a registry, a strategy with no state), and does not need to extend a class.
- **Double-checked locking** only when a failed creation must be retried on a later call; otherwise it is more code for the same guarantee.
- **None of them** in a Spring application: a singleton-scoped bean is created once per container and injected, which keeps it replaceable in tests ([15](15-spring-ioc-and-bean-lifecycle.md)).

**Follow-ups an interviewer will ask.**
- *Why not `synchronized` on `getInstance()`?* It is correct, but every call, not only the first, takes a lock; the holder pays for synchronization only during initialization (the JLS lets the JVM elide the lock afterwards, quoted above).
- *What happens if `new Settings()` throws?* The first caller gets `ExceptionInInitializerError`, `Holder` is marked erroneous, and every later call gets `NoClassDefFoundError` for the life of the class loader [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2) ([Q06.12](06-java-exceptions-strings-io.md#q06-12)). If construction can fail for a transient reason (a remote call), do not use any of the class-initialization options; build the object in an explicit start-up step.
- *Can the holder deadlock?* Yes, if `Settings`'s constructor, through other classes, needs a class whose initializer calls `Settings.instance()` from another thread: the cycle of [Q08.13](#q08-13). Keep the constructor free of calls back into code that uses the singleton.
- *Is a singleton a good idea at all?* It is global state: hard to replace in tests and hidden in signatures. Prefer passing the dependency in; use a singleton for what is truly one per process.

**Trap to avoid.** Answering "double-checked locking" first, or writing it without `volatile`. The class-initialization guarantee already gives lazy, once-only, safely published creation; say why (JLS §12.4.2 and its happens-before), then compare.

</details>

<a id="q08-13"></a>
### Q08.13 · Production scenario · A service hangs at start-up on bigger machines; the thread dump shows two threads inside static initializers

*As the interviewer frames it:* "A pricing service starts fine on developers' laptops and on our old 4-core nodes. Since we moved to 32-core nodes, about one start in ten hangs: the readiness probe never passes, CPU is near zero, and Kubernetes restarts the pod after five minutes. Our deadlock alert, which calls `findDeadlockedThreads()`, never fires. A thread dump from a hung pod shows two warm-up threads, both `RUNNABLE`, one of them inside `Shape.<clinit>`. What is going on, how do you prove it, and how do you fix it?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A class-initialization deadlock. Two classes need each other during initialization, and two threads started them at the same moment: here `Shape`'s static initializer creates an `EmptyShape`, a subclass of `Shape`, while another warm-up thread uses `EmptyShape` first, which must initialize its superclass `Shape` first. Each thread holds one class's initialization and waits for the other's, forever. More cores make the two threads truly run at the same time, so the window that never opened on 4 cores opens one start in ten. HotSpot shows such threads as `RUNNABLE` and `findDeadlockedThreads()` does not report them; the evidence is the line `waiting on the Class initialization monitor for …` in the dump. The fix is to break the cycle (the superclass must not create its subclass in its initializer), and to initialize shared classes in one thread, in a fixed order, before going parallel.

**Full explanation.**
- **What the symptoms tell you.** A hang (not a crash) at start-up, near-zero CPU, intermittent, more frequent with more cores: threads waiting for each other, with timing deciding whether they meet. A deadlock alert that stays silent rules out ordinary monitor deadlocks, which `findDeadlockedThreads()` does report, and points at something the JVM does not count as one.
- **Hypotheses, ranked.**
  1. *A class-initialization deadlock.* JLS §12.4.2 makes a thread that finds a class "being initialized by some other thread" block until that initialization completes [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2), and initializing a class first initializes its superclass (same procedure). A superclass whose initializer creates its subclass, raced by a thread that starts with the subclass, is the most common form; two classes whose initializers read each other's fields is the other ([§4](#4-class-loading-linking-and-initialization)). Fits every symptom, including the silent alert and the `RUNNABLE` states [Lab: ClassInitDeadlockTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/ClassInitDeadlockTest.java).
  2. *A monitor deadlock between two `synchronized` blocks.* Would show `BLOCKED` threads, a "Found one Java-level deadlock" section in the dump [Src: HotSpot jdk-25-ga, threadService.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/services/threadService.cpp), and would fire the alert. Ruled out by the states and the silent alert.
  3. *A static initializer blocked on I/O* (a remote call without a timeout). One thread would be in a socket read inside `<clinit>`, and the others would wait for it; that is [§4](#4-class-loading-linking-and-initialization)'s Production scenario. Ruled out if no thread is in I/O, but check it first, it is cheaper to see.
- **The evidence that confirms it.** Take a thread dump of the hung process with `jcmd <pid> Thread.print` (or `jstack`). In the lab's reproduction of this exact shape, the two threads read:

  ```text
  "init-shape" #23 … in Object.wait()  […]
     java.lang.Thread.State: RUNNABLE
  	at dev.interview.jvm.m08.outputs.Q08_13$Shape.<clinit>(Q08_13.java:32)
  	- waiting on the Class initialization monitor for dev.interview.jvm.m08.outputs.Q08_13$EmptyShape
  "init-empty-shape" #24 … in Object.wait()  […]
     java.lang.Thread.State: RUNNABLE
  	at dev.interview.jvm.m08.outputs.Q08_13.lambda$main$1(Q08_13.java:42)
  	- waiting on the Class initialization monitor for dev.interview.jvm.m08.outputs.Q08_13$Shape
  ```

  One thread is inside `Shape.<clinit>` waiting for `EmptyShape`; the other is at the line that first used `EmptyShape`, waiting for `Shape`. The second thread shows no `<clinit>` frame, because it is still initializing `EmptyShape`'s superclass, before `EmptyShape`'s own initializer could start [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java). The line is printed by HotSpot for a thread waiting on a class's initialization [Src: HotSpot jdk-25-ga, vframe.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/vframe.cpp). Two such lines naming each other's class are the proof. To catch the start of the cycle, run a start-up with `-Xlog:class+init=debug`, which logs `Thread "…" waiting for initialization of … by thread "…"` [Src: HotSpot jdk-25-ga, instanceKlass.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceKlass.cpp).

  The code behind the dump:

  ```java
  // Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_13.java
      static class Shape {
          static final Shape EMPTY;

          static {
              BASE_STARTED.countDown();
              // Holds Shape's initialization open until the other thread waits for Shape, which it does only after it
              // has started initializing EmptyShape: on a busy machine the same window opens by itself.
              awaitDumpLine(SUB_THREAD, WAITING_FOR + Shape.class.getName());
              EMPTY = new EmptyShape(); // needs EmptyShape initialized
          }
      }

      static final class EmptyShape extends Shape {}
  ```

- **The fix.** Restore service first: start with the warm-up threads disabled, or warm up sequentially, so only one thread initializes classes (the cycle then resolves as a recursive request in one thread). Then break the cycle in the code. Move `EMPTY` out of `Shape` into a class that depends on both (`Shapes.EMPTY`), or make `EmptyShape` not a subclass (a separate implementation of a `Shape` interface whose constant lives elsewhere), so that no initializer needs a class that needs it back. If several classes must be initialized before traffic, do it in one thread in a fixed order with `Class.forName(name, true, loader)` or `MethodHandles.lookup().ensureInitialized` ([§4](#4-class-loading-linking-and-initialization)), then start the parallel work.
- **Prevention and what to monitor.** Code review rule: a static initializer never instantiates a subclass of its own class and never reaches back into a class that depends on it. Add a start-up test that starts the warm-up threads at the same moment many times, since on small CI machines the window rarely opens. Make the hang visible: a start-up watchdog that, when readiness is not reached in time, takes a thread dump and searches it for `waiting on the Class initialization monitor`, because neither thread states nor `findDeadlockedThreads()` show this case [Lab: ClassInitDeadlockTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/ClassInitDeadlockTest.java). Kubernetes restarting the pod hides the problem; alert on start-up duration and restarts.

**Follow-ups an interviewer will ask.**
- *Why does one thread alone never deadlock here?* Because when the thread initializing `Shape` reaches `EmptyShape`, `EmptyShape` asks for `Shape`, finds it "in progress" by the *current* thread, and treats it as a recursive request that returns at once [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2). The price is that code in that cycle may see `Shape`'s static fields still at their default values (§4's one-thread case, [Lab: InitializationProcedureTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/InitializationProcedureTest.java)).
- *Can you interrupt the stuck threads, or set a timeout?* No. HotSpot waits for another thread's class initialization uninterruptibly (`wait_uninterruptibly`) [Src: HotSpot jdk-25-ga, instanceKlass.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/oops/instanceKlass.cpp), and the JLS has no timeout. The only way out is a new process.
- *Why does the JVM not detect it like a monitor deadlock?* `findDeadlockedThreads()` "finds cycles of platform threads that are in deadlock waiting to acquire object monitors or ownable synchronizers" [Doc: Java 25 API, ThreadMXBean.findDeadlockedThreads](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html#findDeadlockedThreads()), and a class-initialization wait is neither: in the lab `findDeadlockedThreads()` returned none for two deadlocked initializers [Lab: ClassInitDeadlockTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s04/ClassInitDeadlockTest.java). Treat the dump line as the signal.
- *Where else does this pattern hide?* Anywhere a class's static field holds an instance of a subclass or of a class that refers back: a "default" or "null object" constant on a base class, a registry that a subclass registers itself into from its initializer. Spring singletons are created by the container, not by class initializers, which is one reason to prefer them for shared objects ([Q08.12](#q08-12)).

**Trap to avoid.** Calling it "a normal deadlock" and looking for `BLOCKED` threads and lock owners, or adding `synchronized` somewhere. The threads are `RUNNABLE`, no monitor is involved, and adding locks cannot help; the cycle between initializers is the bug.

</details>

<a id="q08-14"></a>
### Q08.14 · Concept · Bootstrap, platform and application loaders: parent delegation, why `String.class.getClassLoader()` is `null`, and what Java 9 changed

An interviewer asks: "Which class loaders does every JVM start with, and who loads what? How does a loader decide whether to load a class itself? Why does `String.class.getClassLoader()` return `null`, and what changed in Java 9?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Three built-in loaders, in a parent chain. The **bootstrap** loader is part of the virtual machine and defines `java.base` and other core modules; the **platform** loader defines other Java SE and JDK modules such as `java.sql`; the **application** (system) loader loads the class path and the module path. A loader asked for a class first checks whether it already has it, then asks its parent, and only if the parent fails looks for the class itself: parent delegation, which is why every class sees the same `java.lang.String`. The bootstrap loader is not a Java object, and the API represents it as `null`, so `String.class.getClassLoader()` is `null`. Java 9 replaced the extension loader with the platform loader, made the application loader an internal class instead of a `URLClassLoader`, gave the loaders names (`platform`, `app`), and made the built-in loaders look up a package's module first, so a class path JAR cannot add classes to a package a JDK module owns.

**Full explanation.** The mechanism, with the flowchart, is [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks); here are the facts an interviewer checks, each with where it is confirmed.

| Loader | Defines | Seen from Java | Parent |
|---|---|---|---|
| Bootstrap | `java.base` and the other core modules | `null` | none |
| Platform | other Java SE and JDK modules, e.g. `java.sql` | `ClassLoader.getPlatformClassLoader()`, named `platform` | bootstrap |
| Application (system) | the class path, the module path, JDK tools | `ClassLoader.getSystemClassLoader()`, named `app` | platform |

- **Why `null`.** The `ClassLoader` Javadoc describes the bootstrap loader as "the virtual machine's built-in class loader, typically represented as `null`, and does not have a parent" [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java), and `Class.getClassLoader()` returns `null` "if this class was loaded by the bootstrap class loader" [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java). In the lab, `String.class.getClassLoader()` is `null`, `java.sql.Connection`'s loader is the platform loader, and a class from the class path has the system loader [Lab: BuiltinLoadersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/BuiltinLoadersTest.java); the chain app → platform → `null` is the module's smoke test [Lab: M08LabSmokeTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/smoke/M08LabSmokeTest.java).
- **Delegation.** `ClassLoader.loadClass` runs `findLoadedClass` → parent (or the bootstrap loader when the parent is `null`) → `findClass` [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java). The parent is asked *before* the loader looks at its own classes; that order is what a child-first loader changes ([Q08.17](#q08-17)).
- **What Java 9 changed** [Doc: JEP 261, Class loaders](https://openjdk.org/jeps/261):
  1. The extension loader became the platform loader, and the extension mechanism (`lib/ext`, `java.ext.dirs`) was removed [Doc: JEP 220](https://openjdk.org/jeps/220); on JDK 25 `-Djava.ext.dirs=…` stops the launch [Lab: ClassLoadingLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassLoadingLogTest.java).
  2. The application loader is `jdk.internal.loader.ClassLoaders$AppClassLoader`, not a `URLClassLoader`, so code that casts it to `URLClassLoader` to call `addURL` fails [Lab: BuiltinLoadersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/BuiltinLoadersTest.java).
  3. Delegation by module: if a named module defined to a built-in loader contains the package, that loader loads the class. Asked for `java.sql.Connection`, the application loader returns the platform loader's class from `java.sql` [Lab: BuiltinLoadersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/BuiltinLoadersTest.java).
  4. Loaders have names, `app` and `platform`, which appear in `ClassCastException` messages ([Q08.16](#q08-16)).

**Follow-ups an interviewer will ask.**
- *Why ask the parent first at all?* So that one name gives one class across the whole application: the JVMS requires that "given the same name, a good class loader should always return the same `Class` object" [Doc: JVMS 25 §5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3), and delegation makes every loader return the bootstrap loader's `String`. It is not what stops someone from replacing `java.lang.String`: `defineClass` refuses `java.*` names and module ownership protects JDK packages ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) Misconceptions).
- *How do you load a class "through the bootstrap loader" if you cannot get it as an object?* Pass `null` as the loader: for `Class.forName(name, initialize, loader)`, "if the parameter `loader` is `null`, the class is loaded through the bootstrap class loader" [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java). A custom loader created with a `null` parent delegates straight to the bootstrap loader, so it cannot see the platform modules: use `ClassLoader.getPlatformClassLoader()` as the parent when a loader must see `java.sql` but not the class path ([Q08.16](#q08-16) does this).
- *Is the system class loader always the `app` loader?* By default. If the property `java.system.class.loader` names a class, that class is instantiated with the default system loader as its parent and becomes the system loader [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java). It is rare and fragile: prefer a loader you create for the code that needs it.
- *Where do modules from `--module-path` go?* To the application loader as well; the Javadoc says the system loader defines classes "on the application class path, module path, and JDK-specific tools" [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java). Class path classes join its *unnamed* module ([Q08.15](#q08-15)).

**Trap to avoid.** Reading `null` as "no class loader" or "loaded by nobody", and naming the "extension class loader" for a Java 9+ JVM. `null` is the bootstrap loader, and the middle loader is the platform loader.

</details>

<a id="q08-15"></a>
### Q08.15 · Concept · The classpath: what an entry is, `-cp` vs `CLASSPATH`, separators and wildcards, and how it relates to the module path
<!-- ledger: core-java-240-06-07 -->

An interviewer asks: "What exactly is the class path? What can an entry be, how do you set it, what happens when both `-cp` and the `CLASSPATH` variable are set, and how does `lib/*` work? Where does the module path fit in?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The class path is the ordered list of places where the application loader looks for classes and resources: directories, JAR files and ZIP archives. A directory entry is the *root* of a package tree, so `com.acme.b.B` is found as `com/acme/b/B.class` under it, not in the folder that holds `B.class`. Set it with `-cp`, `-classpath` or `--class-path`; that option replaces the `CLASSPATH` environment variable entirely, and with neither the class path is the current directory. Entries are separated by `:` on Linux and macOS and `;` on Windows (`File.pathSeparator`). An entry `dir/*` is expanded by the launcher, before the JVM starts, to the JARs directly in `dir`, in an unspecified order, and not to its class files or subdirectories. `java -jar app.jar` ignores all of it and uses the JAR plus its manifest's `Class-Path`. The module path is a separate list of *modules*; everything on the class path ends up in the application loader's single unnamed module.

**Full explanation.** The man page defines the option: a list of "directories, JAR files, and ZIP archives to search for class files", semicolons on Windows and colons elsewhere; "specifying classpath overrides any setting of the `CLASSPATH` environment variable"; without either, "the user class path consists of the current directory"; and a base name of `*` stands for "all the files in the directory with the extension `.jar` or `.JAR`", expanded before the JVM starts, "except that the order of JAR files is unspecified" [Doc: java 25 man page, Standard Options for Java](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java). The lab launches a probe, `Q08_15`, that prints the class path it was given (file names only) and where each requested class came from, with exactly the options of each row [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java):

| Launch | Probe prints | What it shows |
|---|---|---|
| no `-cp`, `CLASSPATH=classes:a.jar` | `class path: [classes, a.jar]`, `com.acme.a.A: found in a.jar` | the variable is used when no option is given |
| `-cp classes`, same `CLASSPATH` | `class path: [classes]`, `com.acme.a.A: not found` | the option replaces the variable; it does not add to it |
| `-cp classes:lib/*` (lib holds `a.jar`, `com/acme/b/B.class`, `nested/c.jar`) | `class path: [classes, a.jar]`; A found in `a.jar`; B and C not found | `*` means the JARs directly in `lib`, and the program sees the expanded list |
| `-cp classes:tree` (holds `com/acme/b/B.class`) | `com.acme.b.B: found in tree` | a directory entry is a package root |
| `-cp classes:tree/com/acme/b` | `com.acme.b.B: not found` | the class's own folder is not a valid entry |

Two more ways an entry gets on the path: a JAR's manifest `Class-Path` attribute lists further JARs or directories relative to the JAR [Doc: JAR File Specification, Class-Path Attribute](https://docs.oracle.com/en/java/javase/25/docs/specs/jar/jar.html#class-path-attribute), and `-jar` makes the JAR "the source of all user classes, and other class path settings are ignored" [Doc: java 25 man page, Synopsis](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#synopsis). Entries are searched in order, so the first copy of a duplicated class wins ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks), [Lab: ClasspathOrderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClasspathOrderTest.java)).

*The module path.* Since Java 9 there are two lists. "Classes found on the class path are loaded as members of this loader's unnamed module" [Doc: JEP 261, Class loaders](https://openjdk.org/jeps/261): no module boundaries, everything sees everything. Modules on `--module-path` are resolved as named modules, with `requires` and `exports` checked. How the two coexist, and when to move to the module path, is [Q07.18](07-java-modern-language-features.md#q07-18).

The question in older study material shows only a Windows example with `;` and treats the entry as "the folder that contains the classes"; on JDK 25 the separator depends on the platform, the option is preferred over the variable, and the entry is the package root (rows 4 and 5).

**Follow-ups an interviewer will ask.**
- *My class is in `/app/classes/com/acme/App.class` and I put `/app/classes/com/acme` on the class path. Why `ClassNotFoundException`?* Because the loader turns `com.acme.App` into the path `com/acme/App.class` and looks for it *under* each entry; the entry must be `/app/classes` (row 5).
- *How do you find out the class path a running JVM actually got?* `System.getProperty("java.class.path")` shows it after wildcard expansion, as the probe prints; "Java programs never see wildcards that aren't expanded" except by reading the environment [Doc: java 25 man page, Standard Options for Java](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#standard-options-for-java). To see which entry each class came from, `-Xlog:class+load=info` ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)).
- *Is `lib/*` safe in production?* Only if `lib` never holds two versions of one library: the expansion order is unspecified, so two hosts can pick different copies. That incident is [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s Production scenario.
- *Should a Spring Boot fat JAR be run with `-cp`?* No: `java -jar app.jar` ignores `-cp`, and Spring Boot's launcher builds its own loader over `BOOT-INF/lib` ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) Framework vs language).

**Trap to avoid.** Saying `-cp` "adds to" `CLASSPATH`, that `;` is the separator everywhere, or that `lib/*` picks up `.class` files and subfolders. The option replaces the variable, the separator is the platform's, and the wildcard means JARs in that one directory.

</details>

<a id="q08-16"></a>
### Q08.16 · Output · The same class bytes loaded by two loaders: what do `==` on the `Class` objects, `isInstance` and a cast do?

`Q08_16` reads the class file of its own nested class `Widget` and defines it in two new loaders, `loader-a` and `loader-b`, whose parent is the platform loader. Both messages are shortened by the program: the full class name becomes `Widget`, and the loaders' hash codes (` @1b6d3586`) are removed. What does it print?

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_16.java
    public static void main(String[] args) throws Exception {
        byte[] bytes = classFile(Widget.class);
        Map<String, byte[]> classFiles = Map.of(Widget.class.getName(), bytes);
        ClassLoader parent = ClassLoader.getPlatformClassLoader(); // cannot see the class path, so each loader defines
        Class<?> a = new InMemoryClassLoader("loader-a", classFiles, parent).loadClass(Widget.class.getName());
        Class<?> b = new InMemoryClassLoader("loader-b", classFiles, parent).loadClass(Widget.class.getName());
        Object widget = a.getDeclaredConstructor().newInstance();

        System.out.println("1 same name: " + a.getName().equals(b.getName()));
        System.out.println("2 a == b: " + (a == b));
        System.out.println("3 a == Widget.class: " + (a == Widget.class));
        System.out.println("4 a.isInstance(widget): " + a.isInstance(widget));
        System.out.println("5 b.isInstance(widget): " + b.isInstance(widget));
        try {
            b.cast(widget);
        } catch (ClassCastException e) {
            System.out.println("6 b.cast(widget): " + shorten(e.getMessage()));
        }
        try {
            Widget mine = (Widget) widget; // checkcast against the Widget of this class's own loader, 'app'
            System.out.println("7 unreachable " + mine);
        } catch (ClassCastException e) {
            System.out.println("7 (Widget) widget: " + shorten(e.getMessage()));
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).**

```text
1 same name: true
2 a == b: false
3 a == Widget.class: false
4 a.isInstance(widget): true
5 b.isInstance(widget): false
6 b.cast(widget): Cannot cast Widget to Widget
7 (Widget) widget: class Widget cannot be cast to class Widget (Widget is in unnamed module of loader 'loader-a'; Widget is in unnamed module of loader 'app')
```

There are three `Widget` classes with one name: `loader-a`'s, `loader-b`'s and the application loader's (the one `Q08_16`'s source code refers to). A class is its name *plus* its defining loader, so the object made from `a` is an instance of `a` only, and both casts fail.

**Full explanation.** "A class or interface is determined not by its name alone, but by a pair: its binary name … and its defining loader" [Doc: JVMS 25 §5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3). Line by line:

1. `getName()` is the binary name, which comes from the bytes, so both report the same string.
2. Each loader's parent is the platform loader, which cannot see the class path, so delegation fails and each loader calls `defineClass` itself: two defining loaders, two `Class` objects ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)).
3. `Widget.class` in `Q08_16`'s source resolves through `Q08_16`'s own loader, the application loader, which defines a third `Widget` from the class path.
4. and 5. `isInstance` is the dynamic form of `instanceof`: the object's class is `a`, which is not `b` and not a subclass of it.
6. `Class.cast` throws with the message `"Cannot cast " + obj.getClass().getName() + " to " + getName()` [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java): two identical names, which is exactly what makes this bug confusing in a log.
7. The cast in source compiles to `checkcast` against the `Widget` that `Q08_16`'s loader resolves, the `app` one. HotSpot's message for a failed `checkcast` adds the module and loader of each class [Src: HotSpot jdk-25-ga, sharedRuntime.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/sharedRuntime.cpp): `loader-a` for the object, `app` for the target. Each loader appears by name; a custom loader's name is followed by its hash code, which the program strips [Lab: ClassIdentityTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassIdentityTest.java).

The lab runs `Q08_16` in a child JVM and asserts the seven lines exactly [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java); the two-loader identity checks without the program are [Lab: ClassIdentityTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassIdentityTest.java).

**Follow-ups an interviewer will ask.**
- *What if the two loaders' parent were the application loader?* Then delegation finds `Widget` in the parent first, neither loader defines anything, and `a`, `b` and `Widget.class` are the same class: every line becomes `true` and both casts succeed. A parent-first loader returning the parent's copy of a class it also holds is [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java).
- *How do a host and a plugin exchange objects, then?* Through a type both sides get from the *same* loader: an interface the host loads and the plugin's loader delegates to (parent-first for that package). The plugin object is then an instance of the host's interface, even though the plugin's class is its own ([Q08.17](#q08-17)).
- *Can reflection help, for example calling `widget.getClass().getMethod(…)`?* Yes, reflection works on the object's own class, which is how frameworks call plugin code without a shared type; but every typed access, cast or generic collection of `Widget` on the host side still fails.
- *What does a `ClassCastException: X cannot be cast to X` in production tell you?* Two loaders defined X: a library both in the host and in the application (for example in a server-wide directory and inside the deployed application), or a shared type loaded child-first. Read the two loader names in the message ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) Failure modes).

**Trap to avoid.** Answering `true` for line 2 or line 5 because "the bytes are identical", or expecting line 7 to succeed because the cast names `Widget`. The name is half of a class's identity; the loader is the other half.

</details>

<a id="q08-17"></a>
### Q08.17 · Design · Write a plugin class loader: `findClass` vs `loadClass`, child-first with parent-first exceptions, and what `defineClass` refuses

An interviewer asks: "Design the class loader for a plugin system. Each plugin ships its own libraries, possibly in versions the host also uses. Which method do you override, how do you make the plugin's libraries win without breaking the plugin API, what will the JVM refuse to let you define, and what must happen when a plugin is unloaded?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** One loader per plugin, its parent the host's loader. If the plugin only adds classes, override `findClass` (read the bytes, call `defineClass`) and keep the inherited `loadClass`, which checks the cache, delegates to the parent first and locks per class name. To let the plugin's library versions win, override `loadClass` to look in the plugin first, but keep `java.*` and the plugin API packages parent-first, or nothing the plugin returns can be cast to the host's API type. Override `getResource` and `getResources` the same way, register the loader as parallel capable, and on unload close it and drop every reference to it. `defineClass` refuses a `java.*` name (`SecurityException`), bytes whose class name differs from the name given (`NoClassDefFoundError`), invalid bytes (`ClassFormatError`), a second definition of a name in the same loader (`LinkageError`), and a class whose signers differ from those of its package (`SecurityException`).

**Full explanation.** Requirements first: isolation (a plugin's libraries do not leak into the host or other plugins), sharing (host and plugin exchange objects through an API), and lifecycle (an unloaded plugin's classes can be collected). The design that meets them, step by step:

1. **Parent and structure.** Each plugin gets its own loader whose parent is the loader that holds the plugin API (usually the host's). One loader per plugin is what gives each its own copy of a library: a class is its name plus its defining loader ([Q08.16](#q08-16)).
2. **`findClass` for parent-first loaders.** The inherited `loadClass` already does `findLoadedClass` → parent → `findClass` under `getClassLoadingLock(name)` [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java). Override only `findClass`; `InMemoryClassLoader` in the lab is exactly that ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) Code).
3. **Child-first, with exceptions.** Override `loadClass`: for names under `java.` and the API packages, call `super.loadClass` (parent-first); for everything else, take the per-name lock, check `findLoadedClass`, define the plugin's own copy if it has one, and only otherwise ask the parent. The lab's `ChildFirstClassLoader` (shown in [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) Code) returns its own `Formatter` 2.0 while the host keeps 1.0, and its plugin class is an instance of the host's `Greeter` because that package stays parent-first [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java). Why `java.*` must stay parent-first is in the list below; why the API must is [Q08.16](#q08-16)'s line 7.
4. **Resources follow the same order.** The default `getResource` and `getResources` "first search the parent class loader", then call `findResource(s)` [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java). A child-first loader that does not override them loads the plugin's class but reads the host's configuration file or `META-INF/services` entry of the same name. The Javadoc asks overriding implementations to keep `getResources` "consistent with the `getResource(String)` method" (same source).
5. **Concurrency.** Call `registerAsParallelCapable()` in a `static` block of every loader subclass; otherwise `getClassLoadingLock` returns the loader itself and all threads loading through it take turns [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java) [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java).
6. **Unloading.** In practice the loader extends `URLClassLoader` over the plugin's JARs. On unload, call `close()`, which stops it loading "new classes or resources" and closes the JAR files it opened, while classes already loaded keep working [Src: JDK 25, java.net.URLClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/URLClassLoader.java); then drop every reference to the loader, its classes and their objects, because the classes go only when the loader is unreachable ([Q08.18](#q08-18)).

What `defineClass` refuses, from its Javadoc and `preDefineClass` [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java):

| Attempt | Result | Seen in |
|---|---|---|
| a class in a `java.*` package, from any loader but the platform loader | `SecurityException: Prohibited package name: …` | [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java) |
| the same name twice in one loader | `LinkageError: … attempted duplicate class definition` | [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java) |
| bytes whose class is not the name passed | `NoClassDefFoundError` (wrong name) | [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java) (Q08.10) |
| bytes that are not a valid class file | `ClassFormatError` | [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java) (Q08.10) |
| a class signed by other certificates than the classes already in its package | `SecurityException` ("signer information does not match") | Javadoc and `checkCerts` only |

*Alternatives.* If plugins are modules, a `ModuleLayer` per plugin assigns loaders for you (`defineModulesWithOneLoader` or `ManyLoaders`) and checks `requires`/`exports` between plugins [Lab: ModuleLayerLoadersTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ModuleLayerLoadersTest.java). If plugins are untrusted, no loader design is enough: with the Security Manager permanently disabled [Doc: JEP 486](https://openjdk.org/jeps/486), a loader isolates names, not privileges, so run them in a separate process.

**Follow-ups an interviewer will ask.**
- *Why not override `loadClass` even for a parent-first loader?* Because you must then reimplement the cache check and the per-name lock; skipping `findLoadedClass` makes a second request define the class again and fail with `LinkageError` [Lab: CustomLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/CustomLoaderTest.java).
- *Which packages besides `java.*` should stay parent-first?* The plugin API, and anything whose objects cross the boundary (annotations the host reads, logging facades if the host configures the logging). `javax.*` and `jakarta.*` are not protected by `defineClass`; whether they are parent-first is your design decision, made by the same rule: does the host exchange these types with the plugin?
- *How do you test the design?* Exercise [Ex08.1](#ex08-1) asks for exactly this: two plugins with two versions of one library, a shared API, and a test that the unloaded plugin's loader is collected.
- *What does Spring Boot do?* Its executable JAR starts the application in a parent-first `LaunchedClassLoader`, and DevTools restarts it in a child-first `RestartClassLoader` that is thrown away on each restart ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) Framework vs language).

**Trap to avoid.** Making everything child-first, including the plugin API (every returned object fails its cast to the API type), or overriding `loadClass` while forgetting `getResource(s)`, which makes the plugin read the host's resources while running its own classes.

</details>

<a id="q08-18"></a>
### Q08.18 · Production scenario · Metaspace grows after every hot redeploy until `OutOfMemoryError: Metaspace`
<!-- ledger: architect-md-04-19, architect-md-04-12 (secondary; primary 10) -->

*As the interviewer frames it:* "A reporting service runs plugins that operators redeploy in place, without restarting the JVM, several times a day. The heap looks healthy: after each GC it drops back to the same level. But the `Metaspace` pool steps up after every redeploy and never comes back down, and after about a dozen redeploys the service dies with `java.lang.OutOfMemoryError: Metaspace`. What is happening, how do you prove it, and how do you fix it?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A class-loader leak. Each redeploy creates a new loader and new copies of the plugin's classes, whose metadata lives in Metaspace, outside the heap. The old copies can be unloaded only when the old loader is unreachable, and something longer-lived still holds one object, class or thread from each old deployment, so every generation stays. The heap barely notices (a few objects per deployment); Metaspace fills up. Prove it with the loader count per type (`jcmd <pid> VM.classloader_stats`), a GC log full of `Metadata GC Threshold` collections that free nothing, and a heap dump path from a GC root to an old loader. Fix the reference (unregister listeners, remove `ThreadLocal`s, deregister JDBC drivers, stop threads and shutdown hooks on undeploy), restart to restore service, and test every redeploy for a collectable loader.

**Full explanation.**
- **What the symptoms tell you.** Growth in steps that match redeploys, not traffic, and a healthy heap: the memory is class metadata, which lives in Metaspace, native memory outside the Java heap ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)). Metaspace is bounded only if `-XX:MaxMetaspaceSize` is set; with the bound, the end is `OutOfMemoryError` with the message `Metaspace`, or `Compressed class space` when the class-pointer part runs out first [Src: HotSpot jdk-25-ga, metaspace.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/memory/metaspace.cpp).
- **Hypotheses, ranked.**
  1. *Old plugin loaders still reachable.* "A class or interface may be unloaded if and only if its defining class loader may be reclaimed by the garbage collector" [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7), and one object of a plugin class reaches its class, the loader and every class that loader defined. The usual holders are a static registry in the host, a `ThreadLocal` value on a pooled thread, a JDBC driver in `DriverManager`, a thread the plugin started, and a shutdown hook ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) Failure modes). Fits the steps per redeploy.
  2. *Classes generated at run time without a redeploy.* Proxies, generated serializers, scripting engines compiling scripts, each new class in a loader that never dies. Growth would follow traffic or features, not redeploys; check before blaming the plugins.
  3. *A limit set too low.* One deployment simply needs more than `MaxMetaspaceSize` after a library upgrade. Growth would be flat between redeploys and the error would come early; the steps rule it out.
- **The evidence that confirms it.**
  - *Count loaders.* `jcmd <pid> VM.classloader_stats` prints statistics per class loader, and `VM.classloaders` the hierarchy [Doc: jcmd 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jcmd.html): after *n* redeploys a leak shows *n* + 1 plugin loaders instead of one. `VM.metaspace show-loaders` shows Metaspace use per loader (same page).
  - *Watch unloading.* `-Xlog:class+unload=info` logs `unloading class …` when a loader's classes go ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks), [Lab: ClassLoadingLogTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassLoadingLogTest.java)); after a leaking redeploy the old plugin's classes never appear. The class-loading MXBean's unloaded count stays flat.
  - *Read the GC log.* When Metaspace reaches its threshold, HotSpot collects with cause `Metadata GC Threshold`; when that and expanding fail, it collects again with `Metadata GC Clear Soft References`, and only then throws [Src: HotSpot jdk-25-ga, gcVMOperations.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcVMOperations.cpp) [Src: HotSpot jdk-25-ga, gcCause.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/gc/shared/gcCause.cpp). The lab's leaking run (`-XX:MaxMetaspaceSize=32m`, G1, JDK 25.0.5.1), with full collections that free almost nothing on a heap of about 10 MB:

    ```text
    [0.248s][info][gc] GC(3) Pause Full (Metadata GC Threshold) 11M->10M(34M) 19.954ms
    [0.268s][info][gc] GC(4) Pause Full (Metadata GC Clear Soft References) 10M->8M(34M) 20.637ms
    …
    after more than 1000 redeploys: java.lang.OutOfMemoryError: Metaspace
    ```

  - *Find the holder.* A heap dump (`jcmd <pid> GC.heap_dump`) opened in a heap analyzer: take one old plugin loader and ask for its path to a GC root; the first object on that path outside the plugin is the bug. Heap-dump analysis itself is [10 § 8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s.

  The lab reproduces both sides of the diagnosis. `Q08_18` redeploys an application 20,000 times, each time in a new loader; with `leak`, a host-owned list keeps one object of each deployment:

  ```java
  // Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_18.java
          try {
              for (int i = 0; i < redeploys; i++) {
                  Object listener = deploy(classFiles);
                  if (leak) {
                      HOST_LISTENERS.add(listener);
                  }
              }
  ```

  With `leak` it fails with `OutOfMemoryError: Metaspace` after more than 1,000 redeploys, the log showing both GC causes; with `release` the same 20,000 redeploys complete, `Metadata GC Threshold` collections appear, and the JVM reports unloaded classes [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java). The leak is the reference, not the redeploys.
- **The fix.** Restore service by restarting the process: a restart cannot leak a loader. Then remove the holder found in the dump. Give each plugin an explicit stop that unregisters its listeners from host registries, removes its `ThreadLocal` values (or never puts plugin objects in host-thread locals), calls `DriverManager.deregisterDriver` for drivers it registered, stops the threads and executors it started, and removes its shutdown hooks; then the host closes the loader and drops it ([Q08.17](#q08-17)). Keep `-XX:MaxMetaspaceSize` set, so a future leak fails with a clear error instead of growing native memory until the container is killed.
- **Prevention and what to monitor.** A redeploy test in CI that deploys, undeploys and asserts that a `WeakReference` to the old loader is cleared within a bounded number of `System.gc()` calls, as the lab does [Lab: ClassUnloadingTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s05/ClassUnloadingTest.java). In production, alert on the `Metaspace` pool's used bytes after GC rising across deploys, and on the loaded-minus-unloaded class count. In containers, prefer rolling restarts to in-place redeploys.

**Follow-ups an interviewer will ask.**
- *Why does the heap look fine?* Because the leaked objects are few and small; what they pin is class metadata (methods, constant pools, bytecode), which is in Metaspace, not on the heap ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)). A heap-only dashboard misses the leak until the error.
- *Does raising `MaxMetaspaceSize` fix it?* It only moves the failure further out, by a number of redeploys proportional to the increase; without a limit, the leak grows native memory until the operating system or the container's memory limit stops the process, which is harder to diagnose ([10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking) covers container memory).
- *What did Java 8 change for this problem?* Class metadata moved from PermGen, a fixed-size part of the heap bounded by `-XX:MaxPermSize`, to Metaspace in native memory, limited only by `MaxMetaspaceSize` or the memory available ([Q08.03](#q08-03)). The leak itself did not change: an old loader that stays reachable pins its classes in either place; only the name of the space that runs out differs.
- *Does Spring Boot DevTools have this problem?* Its restart loader is thrown away on every restart, so a reference from a base-loader class into the application keeps old restart loaders alive in exactly the same way ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) Framework vs language).

**Trap to avoid.** Treating it as a heap leak (raising `-Xmx`, tuning the GC) or as a JVM bug ("Metaspace is not collected"). Metaspace is collected: classes are unloaded with their loader, as the `release` run shows. Something keeps the loader reachable.

</details>

<a id="q08-19"></a>
### Q08.19 · Bug hunt · A plugin's `ServiceLoader` finds no implementations, but only when called from a framework thread

A plugin looks up its `Greeter` implementations, declared in its own JAR under `META-INF/services/dev.interview.jvm.m08.s05.Greeter`, with this helper. When the host calls the plugin on a request thread, the list has one greeting. When the plugin moves the same call into `CompletableFuture.supplyAsync`, the list is empty. No exception, no log line. Find the bug.

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_19.java
    // The bug: ServiceLoader.load(Class) searches the current thread's context class loader, whatever it is.
    public static List<String> greetAll(String name) {
        return greet(ServiceLoader.load(Greeter.class), name);
    }
```

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java
            List<String> onRequestThread = Q08_19.withContextLoader(plugin, () -> Q08_19.greetAll("Ana"))
                    .get();
            List<String> onPoolThread =
                    CompletableFuture.supplyAsync(() -> Q08_19.greetAll("Ana")).get(30, TimeUnit.SECONDS);
```

(`withContextLoader` stands in for the host, which sets the plugin's loader as the thread's context class loader before calling into the plugin, as app servers and plugin frameworks do.)

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `ServiceLoader.load(Greeter.class)` does not search the caller's loader; it searches the *current thread's context class loader*. On the request thread the host has set that to the plugin's loader, so the plugin's `META-INF/services` file is found. `supplyAsync` without an executor runs on the common `ForkJoinPool`, whose threads use the *system* class loader as their context loader, and the system loader cannot see the plugin's JAR, so the lookup quietly returns nothing. Fix: name the loader (`ServiceLoader.load(Greeter.class, pluginLoader)`, where the plugin's own code can use `getClass().getClassLoader()`), or set the context loader around the task and restore it.

**Full explanation.**
- **Where the lookup looks.** `ServiceLoader.load(Class)` is `load(service, Thread.currentThread().getContextClassLoader())` [Src: JDK 25, java.util.ServiceLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/ServiceLoader.java). Why the JDK uses the context loader at all, rather than the caller's loader, is [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s: library code in a parent loader has no other way to reach a child's classes.
- **What the pool thread carries.** "All *async* methods without an explicit Executor argument … are performed using the `ForkJoinPool.commonPool()`" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java), and unless a thread factory is configured, "the common pool uses a factory that uses the system class loader as the thread context class loader" [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). Common-pool workers even put the system loader back after a task that changed it [Src: JDK 25, java.util.concurrent.ForkJoinWorkerThread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinWorkerThread.java), so the plugin's loader never sticks to them.
- **Why it is silent.** A provider that the loader cannot see is not an error: the stream is just empty. Code that takes "the first greeter or a default" falls back without a trace.
- **Seen in the lab.** With a plugin JAR holding one `Greeter` provider: on a thread whose context loader is the plugin's, `greetAll` returns `[hello Ana]`; inside `supplyAsync`, `[]`, and the pool thread's context loader is `ClassLoader.getSystemClassLoader()` [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java).
- **Other "framework threads" fail the same way, sometimes intermittently.** A new thread inherits the context loader of the thread that *creates* it: the Javadoc lists it among the inheritable values copied "at the time that the child `Thread` is created" [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java), and the lab's thread created under the plugin's context loader sees the plugin's loader [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java). A scheduler or executor that the host created at start-up therefore carries the host's loader, and a pool that creates threads lazily carries whatever context loader the thread that triggered the creation had: one plugin's, another's, or the host's.

The fix, in order of preference:

1. **Name the loader.** Code that knows where its providers are should say so; inside the plugin that is its own loader. `ServiceLoader.load(Class, loader)` ignores the context loader, and in the lab it finds the greeter on a common-pool thread.

   ```java
   // Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_19.java
       // Fix 1: name the loader that holds the providers.
       public static List<String> greetAll(String name, ClassLoader providers) {
           return greet(ServiceLoader.load(Greeter.class, providers), name);
       }
   ```

2. **Set the context loader around the task** when the lookup is in a library you cannot change (a JSON or XML library looking up its own providers, a JDBC or JNDI lookup). Set it at the start of the task, on the thread that runs it, and restore it in `finally`, because pool threads are shared:

   ```java
   // Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_19.java
       // Fix 2, for code you cannot change: run the task with the right context loader, and always restore it.
       public static <T> Supplier<T> withContextLoader(ClassLoader loader, Supplier<T> task) {
           return () -> {
               Thread thread = Thread.currentThread();
               ClassLoader previous = thread.getContextClassLoader();
               thread.setContextClassLoader(loader);
               try {
                   return task.get();
               } finally {
                   thread.setContextClassLoader(previous);
               }
           };
       }
   ```

   `CompletableFuture.supplyAsync(Q08_19.withContextLoader(plugin, () -> Q08_19.greetAll("Ana")))` finds the greeter [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java).
3. **Give the plugin its own executor** whose thread factory sets the plugin's context loader, instead of the shared common pool; it is also what lets the plugin shut its threads down on unload ([Q08.18](#q08-18)). Executors and thread factories are [13 § 1](13-concurrency-executors-and-completablefuture.md#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)'s.

**Follow-ups an interviewer will ask.**
- *Why not set the context loader once, when the plugin starts?* Because it belongs to the thread, not to the plugin. Setting it on a shared pool thread leaks the plugin's loader to every later task on that thread (and, if the plugin is unloaded, keeps its loader alive); restoring it in `finally` is the rule ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) Best practices).
- *The same bug in a Spring Boot executable JAR?* The application's classes and libraries are loaded by Spring Boot's own loader, not by the system loader ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) Framework vs language), so a library that uses the context loader on a common-pool thread cannot see them in the packaged JAR, even though the same code works in the IDE, where everything is on the class path. Same diagnosis, same fixes.
- *How do you debug it in the moment?* Log `Thread.currentThread().getContextClassLoader()` next to the lookup, and list what the loader can see with `loader.getResources("META-INF/services/<interface name>")`; an empty enumeration on the failing thread is the proof.
- *Does `ServiceLoader` work with modules?* Yes: in a module, providers are declared with `provides … with …` and the user with `uses`; the loader or layer you pass still decides which modules are searched. For plugins in their own `ModuleLayer` ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)), `ServiceLoader.load(ModuleLayer, Class)` searches that layer and its parents instead of a loader [Src: JDK 25, java.util.ServiceLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/ServiceLoader.java); the module declarations are [07 §7](07-java-modern-language-features.md#7-the-module-system-jpms)'s.

**Trap to avoid.** Blaming the plugin JAR (a missing or misspelled `META-INF/services` file) because the lookup "found nothing": the file is fine, it works on the request thread. Equally, "fixing" it by calling `setContextClassLoader` on the pool thread without restoring it, which moves the bug to the next task that runs there.

</details>

<a id="q08-20"></a>
### Q08.20 · Concept · Reading `javap -c -v`: the constant pool, descriptors, the operand stack and local variable slots
<!-- ledger: core-java-240-01-12 (secondary) -->

The interviewer shows you this class and the part of `javap -c -v -p` output that belongs to `total`, then asks you to explain the output line by line: what `#7` and `#13` point to, what `(I)J` means, why the header says `stack=4, locals=4, args_size=2`, and what each instruction does.

```java
package dev.interview.jvm.m08.outputs;

// Q08.20 (Concept): an instance method small enough to read in full with javap -c -v: `this` in slot 0, a field read
// through a constant-pool Fieldref, an int widened to long, a long that takes two slots, and an inlined constant.
public final class Q08_20 {

    static final long SHIPPING_CENTS = 499;

    private final long unitCents;

    public Q08_20(long unitCents) {
        this.unitCents = unitCents;
    }

    public long total(int quantity) {
        long subtotal = unitCents * quantity;
        return subtotal + SHIPPING_CENTS;
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_20.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_20.java)</sub>

```text
Constant pool:
   #7 = Fieldref           #8.#9          // dev/interview/jvm/m08/outputs/Q08_20.unitCents:J
   …
  #13 = Long               499l
  #15 = Utf8               SHIPPING_CENTS
   …
  public long total(int);
    descriptor: (I)J
    flags: (0x0001) ACC_PUBLIC
    Code:
      stack=4, locals=4, args_size=2
         0: aload_0
         1: getfield      #7                  // Field unitCents:J
         4: iload_1
         5: i2l
         6: lmul
         7: lstore_2
         8: lload_2
         9: ldc2_w        #13                 // long 499l
        12: ladd
        13: lreturn
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `javap` disassembles the class file that `javac` wrote. The constant pool is the class's table of every name and constant it uses: instructions carry only an index into it, so `getfield #7` means "the field that entry 7 describes", here `unitCents` of type `J` (`long`), and `#13` is the constant 499 copied in from `SHIPPING_CENTS`. `(I)J` is the method's descriptor: takes an `int`, returns a `long`. `locals=4` counts slots, not variables: `this` in 0, `quantity` in 1, and the `long` `subtotal` in 2 and 3. `stack=4` is the deepest the operand stack gets, counting a `long` as two units. `args_size=2` counts the arguments, `this` included. The instructions then run as a stack machine: push `this`, replace it with the field, push `quantity` and widen it to `long`, multiply, store, reload, push 499, add, return.

**Full explanation.**
- **What you are reading.** Bytecode is the JVM's instruction set, which `javac` writes into a class file and every JVM runs, whatever the CPU; how a program gets from source to running code is [01 §1](01-java-oop-fundamentals.md#1-how-java-runs)'s. `javap` disassembles it: `-c` prints the instructions, `-v` adds the constant pool and each method's header, `-p` includes private members [Doc: javap 25 man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javap.html). Everything below was printed for the lab class and is asserted by [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java).
- **The constant pool.** Instructions never contain names or addresses. `getfield #7` points at entry 7, a `Fieldref`, which points at a class entry and a name-and-type entry; `javap` prints the resolved text, `Q08_20.unitCents:J`, as a comment. That symbolic reference is what the JVM resolves to a real field the first time the instruction runs ([§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)) [Doc: JVMS 25 §4.4](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.4).
- **Why there is no `#14`.** A `long` or `double` constant takes two pool entries: "the next usable entry in the table is located at index n+2", and the specification adds that "in retrospect, making 8-byte constants take two constant pool entries was a poor choice" [Doc: JVMS 25 §4.4.5](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.4.5). In the lab the `Long` is entry 13 and the next entry printed is 15.
- **The constant was copied in.** `total` does not read the field `SHIPPING_CENTS`: `ldc2_w #13` pushes the value 499 from this class's own pool, because a `static final` primitive initialized with a constant expression is a constant variable, which `javac` inlines into every class that uses it. That is the mechanism behind [Q01.25](01-java-oop-fundamentals.md#q01-25)'s stale-constant incident, and [01 §10](01-java-oop-fundamentals.md#10-static-final-and-constants) explains it.
- **Descriptors.** `(I)J` lists the parameter types in parentheses and then the return type, one letter per primitive (`I` int, `J` long) [Doc: JVMS 25 §4.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.3); the full alphabet and why the return type matters for binary compatibility are [§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)'s.
- **The header line.** `stack` and `locals` are the `Code` attribute's `max_stack` and `max_locals` [Doc: JVMS 25 §4.7.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.7.3). In an instance method, local variable 0 holds `this` and the parameters follow from slot 1, and a `long` or `double` occupies two consecutive slots [Doc: JVMS 25 §2.6.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6.1), hence 4 slots for three variables. On the operand stack, "a value of type long or double contributes two units to the depth" [Doc: JVMS 25 §2.6.2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.6.2): after `i2l` the stack holds two `long`s, depth 4. `args_size` counts arguments, not slots: the constructor `Q08_20(long)` shows `stack=3, locals=3, args_size=2` (`this` and one `long` argument, three slots) [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java).
- **The instructions.** The opcode's first letter is the type it works on (`a` reference, `i` int, `l` long), because "most of the instructions in the Java Virtual Machine instruction set encode type information about the operations they perform" [Doc: JVMS 25 §2.11.1](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html#jvms-2.11.1). Walked through:

  | Offset | Instruction | Operand stack after it (top on the right) | Depth |
  |---|---|---|---|
  | 0 | `aload_0` | `this` | 1 |
  | 1 | `getfield #7` | `unitCents` | 2 |
  | 4 | `iload_1` | `unitCents, quantity` | 3 |
  | 5 | `i2l` | `unitCents, (long) quantity` | 4 |
  | 6 | `lmul` | `product` | 2 |
  | 7 | `lstore_2` | (empty); slots 2–3 = `subtotal` | 0 |
  | 8 | `lload_2` | `subtotal` | 2 |
  | 9 | `ldc2_w #13` | `subtotal, 499` | 4 |
  | 12 | `ladd` | `sum` | 2 |
  | 13 | `lreturn` | (returned to the caller) | |

  The `i2l` is the source's implicit widening of `quantity` made visible, because `lmul` takes two `long` values from the stack [Doc: JVMS 25 §6.5 lmul](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.lmul). The offsets jump (1 to 4, 9 to 12) because `getfield` and `ldc2_w` carry a two-byte pool index after the opcode [Doc: JVMS 25 §6.5 getfield](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.getfield).
- **Names come from optional attributes.** `javap` prints `quantity` and `subtotal` from the `LocalVariableTable`, which `javac` writes only with `-g`: "by default, only line number and source file information is generated" [Doc: javac 25 man page, -g](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javac.html#option-g). In the lab, a class compiled in memory with no options has a `LineNumberTable` and no `LocalVariableTable`, while the lab's Maven-built `Q08_20` has both [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java); `-l` prints those tables. The lab also compiles with `-parameters`, which stores parameter names in a `MethodParameters` attribute for reflection [Doc: javac 25 man page, -parameters](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javac.html#option-parameters).

**Follow-ups an interviewer will ask.**
- *Is this what the CPU runs?* Not for long: the JVM starts by interpreting the bytecode and compiles hot methods to machine code, which `javap` never shows; the compilers are [10 § 1](10-jvm-performance-and-troubleshooting.md#1-how-the-jvm-runs-your-code-the-interpreter-c1-c2-and-tiered-compilation)'s. A Java agent may also have rewritten the bytes before the class was defined ([§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions) Failure modes), so `javap` shows the file, not necessarily the loaded class.
- *Why does reflection sometimes report parameters as `arg0`, `arg1`?* Because neither attribute that carries names is required: without `MethodParameters`, `Parameter.getName` "synthesizes a name of the form argN" [Src: JDK 25, java.lang.reflect.Parameter](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/reflect/Parameter.java). Frameworks that bind parameters by name need classes compiled with `-parameters`.
- *Where does a lambda's code appear?* In a private synthetic method of the enclosing class, such as `lambda$parser$0`, which `javap -p` lists; the class that implements the functional interface is generated at run time and has no file ([§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions), [05 §2](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final)).
- *How would you check bytecode in a test rather than by eye?* Parse the class with the Class-File API (`ClassFile.of().parse(bytes)`) and assert on its methods and instructions [Doc: JEP 484](https://openjdk.org/jeps/484); this question's test reads the opcodes of `total` that way.

**Trap to avoid.** Reading `locals=4` as "four local variables" or `args_size=2` as "two parameters". Slots, units and arguments are three different counts: a `long` takes two slots and two units of stack depth, and `this` is an argument of every instance method.

</details>

<a id="q08-21"></a>
### Q08.21 · Difference · Output · `invokestatic`, `invokespecial`, `invokevirtual`, `invokeinterface` and `invokedynamic`: which instruction does each call in this class compile to?

List, in order, every invoke instruction that `javac` 25 emits for `calls()`, with the class or interface each one names. Some calls in the source produce no visible method name, and one line produces three.

```java
package dev.interview.jvm.m08.outputs;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

// Q08.21 (Difference · Output): one method with one call of each kind. The test reads this class's bytecode and lists
// the invoke instruction that each call in calls() compiled to.
public final class Q08_21 {

    private final ArrayList<String> names = new ArrayList<>();
    private final List<String> view = names;

    public String calls() {
        Q08_21 other = new Q08_21();
        int onClass = names.size();
        int onInterface = view.size();
        int fromPrivate = step();
        String fromStatic = String.valueOf(onClass);
        Supplier<String> reference = this::toString;
        String fromSuper = super.toString();
        return fromStatic + reference.get() + fromSuper + onInterface + fromPrivate + other.hashCode();
    }

    private int step() {
        return 1;
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_21.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_21.java)</sub>

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Ten instructions, in this order:

```text
invokespecial dev/interview/jvm/m08/outputs/Q08_21.<init>()V
invokevirtual java/util/ArrayList.size()I
invokeinterface java/util/List.size()I
invokevirtual dev/interview/jvm/m08/outputs/Q08_21.step()I
invokestatic java/lang/String.valueOf(I)Ljava/lang/String;
invokedynamic get via java.lang.invoke.LambdaMetafactory.metafactory
invokespecial java/lang/Object.toString()Ljava/lang/String;
invokeinterface java/util/function/Supplier.get()Ljava/lang/Object;
invokevirtual java/lang/Object.hashCode()I
invokedynamic makeConcatWithConstants via java.lang.invoke.StringConcatFactory.makeConcatWithConstants
```

The instruction follows from how each call is written, not from the method that will run: the compile-time type of the receiver picks `invokevirtual` (a class) or `invokeinterface` (an interface), constructors and `super.` calls use `invokespecial`, the private method uses `invokevirtual` since Java 11, and the method reference and the string concatenation are `invokedynamic` call sites.

**Full explanation.** The list is what the lab's test reads from the compiled class with the Class-File API [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java). Line by line:
1. **`new Q08_21()`** is `new`, `dup`, then `invokespecial` of the constructor `<init>`: constructors are never selected by the receiver's class [Doc: JVMS 25 §6.5 invokespecial](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.invokespecial).
2. **`names.size()`** names `ArrayList`, not `List`, and **`view.size()`** names `List` and uses `invokeinterface`, although both reach the same object. The class or interface in the reference is "the erasure of the compile-time type" of the receiver expression [Doc: JLS 25 §13.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.1), and an interface method is called with `invokeinterface`. Both instructions then select `ArrayList.size` from the receiver's run-time class ([01 §8](01-java-oop-fundamentals.md#8-polymorphism-overloading-overriding-and-dispatch)).
3. **`step()`**, a private method, is `invokevirtual`: nest-based access control lets `javac` use it "for private non-interface, nestmate instance methods" [Doc: JEP 181](https://openjdk.org/jeps/181). Before Java 11 the same call was `invokespecial`, as [§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)'s lab shows with `--release 10`.
4. **`String.valueOf(onClass)`** is `invokestatic`, with the overload chosen by `javac` frozen in the descriptor `(I)Ljava/lang/String;` [Doc: JVMS 25 §6.5 invokestatic](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.invokestatic).
5. **`this::toString`** calls nothing yet: it is an `invokedynamic` site linked by `LambdaMetafactory.metafactory`, which returns a `Supplier`, and its call-site type `(Q08_21)Supplier` shows that `this` is captured. A method reference to an existing method needs no synthetic body: the lab's class has no `lambda$` method [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java). What the factory builds is [Q05.05](05-java-lambdas-streams-optional.md#q05-05)'s.
6. **`super.toString()`** is `invokespecial java/lang/Object.toString`: a `super.` call must not dispatch on the receiver, or it would call this class's own override [Doc: JVMS 25 §6.5 invokespecial](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-6.html#jvms-6.5.invokespecial).
7. **`reference.get()`** is `invokeinterface Supplier.get()Ljava/lang/Object;`: the descriptor is the erased one, returning `Object`, and `javac` adds a `checkcast` to `String` after it (present in the lab's bytecode) [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java); erasure in the class file is [Q03.14](03-java-generics.md#q03-14)'s.
8. **`other.hashCode()`** names `java/lang/Object`, not `Q08_21`, although the receiver's type is `Q08_21`: "if D is Object then the qualifying class or interface of the method invocation is Object", where D is the class that declares the method [Doc: JLS 25 §13.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-13.html#jls-13.1).
9. **The `+` chain** is one `invokedynamic` linked by `StringConcatFactory.makeConcatWithConstants`, emitted after all six operands have been computed, which is why it comes last ([Q06.17](06-java-exceptions-strings-io.md#q06-17)).

**Follow-ups an interviewer will ask.**
- *Does `invokeinterface` make the call slower?* The instruction names a lookup rule, not a cost; what either instruction costs after JIT compilation is a measurement for [10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies) ([§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions) Misconceptions).
- *Why does it matter in production which class the reference names?* Because the reference is what must still resolve at run time. A caller compiled against `int total()` fails with `NoSuchMethodError` when the library changes the return type ([§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)), and the class named in the reference (here `ArrayList`, not `List`) is the one that must still have the method.
- *How often does `LambdaMetafactory` run for line 5?* Once per call site, at its first execution; every later execution invokes the bound target [Doc: JVMS 25 §5.4.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.4.3), as [§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)'s counting bootstrap method shows.

**Trap to avoid.** Answering with the method that will run ("`ArrayList.size` in both cases") or with the declared variable's interface out of habit ("`List.size` in both cases"). The instruction and the class it names come from the receiver's compile-time type; dispatch to the run-time class happens afterwards. And counting only the calls with visible names: the constructor, the `get` on the `Supplier` and the concatenation are instructions too.

</details>

<a id="q08-22"></a>
### Q08.22 · Concept · The `Class` object and reflection: what you can discover and do at run time, and what modules and access checks still forbid
<!-- ledger: core-java-pdf-02-55, core-java-pdf-03-62 (duplicate-of core-java-pdf-02-55) -->

What is `java.lang.Class`, how do you get one, and what does it let a program learn and do with a type it was not compiled against? Then the other half: what can reflection still not see or do on Java 25?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A `Class` object is the run-time representation of one loaded type, one per type and defining loader, and it is where every reflective operation starts. You get it from `obj.getClass()`, a class literal `Order.class`, or `Class.forName(name)`, which also initializes the class. Through it you can list constructors, methods, fields, record components, modifiers, generic declarations and run-time annotations, and you can create instances, call methods and read or write fields. What stays forbidden: calling a member the caller cannot access unless it is made accessible, which modules allow only for packages opened to the caller; writing `static final`, record and hidden-class `final` fields; seeing annotations not retained at run time; and recovering the type arguments of an object, because instances carry none.

**Full explanation.**
- **One `Class` object per loaded type.** The JVM creates it when it loads the class, and a type defined by two loaders has two `Class` objects ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks), [Q08.16](#q08-16)). The three ways to reach it return the same object in the lab, and only `Class.forName(String)` initializes the class [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java); which actions initialize a class is [Q08.11](#q08-11)'s.
- **What you can discover.** `getMethods()` gives the public methods including inherited ones; `getDeclaredMethods()` gives what the class itself declares, private ones included [Doc: Java 25 API, Class.getDeclaredMethods](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#getDeclaredMethods()), "not sorted and … not in any particular order" [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java). Declarations keep their generic types (`tags()` reports `java.util.List<java.lang.String>`), and a record lists its components in order [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java). An annotation is visible only if its retention is `RUNTIME`; `CLASS`, the default, records it in the class file "but need not be retained by the VM at run time" [Src: JDK 25, java.lang.annotation.RetentionPolicy](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/annotation/RetentionPolicy.java). In the lab, a class carrying a `RUNTIME` and a default-retention annotation reports only the first [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java).
- **What you can do.** Create an instance with `getDeclaredConstructor(...).newInstance(...)`, call a method with `Method.invoke`, and read or write a field with `Field.get` and `set`; arguments and results are boxed, and exceptions from the target come back wrapped in `InvocationTargetException` [Doc: Java 25 API, Method.invoke](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/Method.html#invoke(java.lang.Object,java.lang.Object...)). The older `clazz.newInstance()` has been deprecated since Java 9 because it "propagates any exception thrown by the nullary constructor, including a checked exception", bypassing the compiler's exception checking [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java) [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java).
- **Access checks still apply, at call time.** Finding a private method works; calling it throws `IllegalAccessException` until `setAccessible(true)` is called on that `Method` object [Lab: AccessChecksTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/AccessChecksTest.java), because `Method.invoke` checks access on each call ([§7](#7-reflection-methodhandles-and-their-cost)).
- **Modules bound `setAccessible`.** It succeeds only for packages open to the caller's module; on a JDK class such as `String` it throws `InaccessibleObjectException` from the class path [Doc: Java 25 API, AccessibleObject.setAccessible](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/AccessibleObject.html#setAccessible(boolean)) [Lab: AccessChecksTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/AccessChecksTest.java). `exports`, `opens` and `--add-opens` are [Q07.17](07-java-modern-language-features.md#q07-17)'s.
- **Some `final` fields stay final.** Even when accessible, static final fields, final fields of records and final fields of hidden classes cannot be written [Doc: Java 25 API, AccessibleObject.setAccessible](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/AccessibleObject.html#setAccessible(boolean)): in the lab the record's `set` throws `IllegalAccessException` [Lab: AccessChecksTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/AccessChecksTest.java).
- **What the run-time type does not carry.** `new ArrayList<String>().getClass()` and `new ArrayList<Integer>().getClass()` are the same object in the lab [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java): type arguments exist in declarations (the `Signature` attribute), not in objects ([Q03.14](03-java-generics.md#q03-14)). And a hidden class cannot be found by name at all ([§7](#7-reflection-methodhandles-and-their-cost)).

**Code.**

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java
    @Retention(RetentionPolicy.RUNTIME)
    @interface Audited {}

    @interface ClassFileOnly {} // no @Retention: the default, RetentionPolicy.CLASS

    @Audited
    @ClassFileOnly
    static final class Annotated {}
    void q08_22_whatReflectionCanSee() throws Exception {
        assertThat(Annotated.class.getAnnotation(Audited.class)).isNotNull();
        assertThat(Annotated.class.getAnnotation(ClassFileOnly.class)).isNull();

        assertThat(new ArrayList<String>().getClass()).isSameAs(new ArrayList<Integer>().getClass());

        Deprecated deprecated = Class.class.getMethod("newInstance").getAnnotation(Deprecated.class);
        assertThat(deprecated).isNotNull();
        assertThat(deprecated.since()).isEqualTo("9");
        assertThat(deprecated.forRemoval()).isFalse();
    }
```

**Follow-ups an interviewer will ask.**
- *How does a JSON library know that a `List<Order>` field holds `Order`s, if erasure removes type arguments?* It reads the field's declaration: `Field.getGenericType()` returns the `ParameterizedType` recorded in the class file's `Signature` attribute ([Q03.14](03-java-generics.md#q03-14)); only a bare object, with no declaration around it, has lost them.
- *Why is a `getDeclaredMethods()` result in a different order on another JVM?* Because no order is specified [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java). Code that maps methods to columns or positions must sort them, as [Q08.24](#q08-24)'s exporter does.
- *Can reflection call a method of a class it cannot name at compile time?* Yes, that is its purpose: `Class.forName(name)` with a name read from configuration, then `getMethod` and `invoke`. The name must come from an allow-list, not from input, because loading by name also runs static initializers ([§7](#7-reflection-methodhandles-and-their-cost) Best practices).
- *What replaced `Class.newInstance()`?* `getDeclaredConstructor().newInstance()`, which wraps a constructor's exception in a checked `InvocationTargetException` [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java).

**Trap to avoid.** Two opposite overstatements. "Reflection can reach anything" stopped being true with modules (Java 9, strongly enforced since 16, [§7](#7-reflection-methodhandles-and-their-cost) Misconceptions). "Generics are completely erased, so reflection sees no type arguments" ignores declarations, which keep them.

</details>

<a id="q08-23"></a>
### Q08.23 · Trade-off · Reflection vs `MethodHandle` vs generated code: access model, typing, cost and when each fits
<!-- ledger: honeywell-optum-md-01-14 -->

You are designing the part of a framework that calls getters and constructors of user classes it was not compiled against: a mapper, a serializer or a dependency-injection container. How does reflection work and what does it cost? Compare it with method handles and with generated code (at run time or at build time), and say when you would pick each.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** All three call code you did not compile against; they differ in when the work happens. Reflection finds members by name and checks access and argument types on every call, boxing arguments and wrapping exceptions: the simplest to write, fine on cold paths, expensive when the lookup is repeated. A method handle moves the lookup and the access check to creation time and is strictly typed; kept in a `static final` field it is a constant the JIT can optimize, so it fits hot paths when the member is known at setup time. Generated code turns the call into an ordinary call: at build time (an annotation processor such as MapStruct) the compiler checks it and there is no reflection at all, which wins whenever you control the types; at run time (hidden classes, bytecode libraries) it serves frameworks that meet types only at run time and need plain calls, at the price of complexity and Metaspace. Since Java 18 reflection itself runs on method handles, so the choice is less about raw speed than about when errors appear and what you cache.

**Full explanation.**
- **How reflection works.** A lookup (`getMethod`, `getDeclaredMethods`) searches the class's cached reflective data and returns fresh copies each time [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java). A call (`Method.invoke`) checks access against the caller, unboxes and converts an `Object[]` of arguments, boxes the result, and wraps any exception in `InvocationTargetException` [Doc: Java 25 API, Method.invoke](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/Method.html#invoke(java.lang.Object,java.lang.Object...)) [Lab: ReflectionBasicsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/ReflectionBasicsTest.java). Since Java 18 the call itself runs through a method handle [Doc: JEP 416](https://openjdk.org/jeps/416).
- **What it costs, without inventing numbers.** Each cost scales with something different: a lookup allocates per call, so repeating it per request is the classic waste; the access check has a fast path for a repeated caller; boxing allocates per primitive argument and result ([§7](#7-reflection-methodhandles-and-their-cost)). JEP 416 states the JIT rule: reflective objects "should be held in `static final` fields so that they can be constant-folded", and the new implementation is faster than the old one in that case but slower when the `Method` sits in a non-final field or an array [Doc: JEP 416](https://openjdk.org/jeps/416). How much any of this matters for a given call is a JMH measurement ([10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)); [Q08.24](#q08-24) shows a lab measurement of the lookup's allocation.
- **Method handles.** "Access checks are applied in the factory methods of `Lookup`, when a method handle is created", unlike `Method.invoke`, which checks "on every call" [Doc: Java 25 API, MethodHandles.Lookup](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/MethodHandles.Lookup.html). `invokeExact` requires the exact type, so primitives stay unboxed and a mismatch is a `WrongMethodTypeException`, and exceptions propagate unwrapped [Lab: MethodHandlesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/MethodHandlesTest.java).
- **Generated code at run time.** The framework writes bytecode (with the Class-File API or a library) and defines it, ideally as a hidden class, which only the defining `Lookup` can reach and which can be unloaded when unreachable [Doc: JEP 371](https://openjdk.org/jeps/371) [Lab: HiddenClassTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s07/HiddenClassTest.java). The JDK does this for every lambda ([05 §2](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final)). The cost is a generator to maintain, class-file version skew ([§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)), and Metaspace for every generated class ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)).
- **Generated code at build time.** An annotation processor writes Java source during compilation; MapStruct's mappers use "plain Java method invocations … i.e. no reflection is involved" [Src: MapStruct 1.6.3, readme](https://github.com/mapstruct/mapstruct/blob/1.6.3/readme.md). Errors become compile errors, and the module system needs nothing beyond normal `exports`, because the generated code makes ordinary calls.

| Criterion | `Method.invoke` | `MethodHandle` (`static final`, `invokeExact`) | Generated at run time | Generated at build time |
|---|---|---|---|---|
| When the member is found | at each lookup, by name | once, when the handle is created | once, when the class is generated | at compile time |
| Access check | each call, per caller | once, at lookup; the handle is then a capability | at definition and linking | `javac` and linking |
| Type errors appear | at the call (`IllegalArgumentException`) | at the call (`WrongMethodTypeException`) | in the generator, or at verification | at compile time |
| Primitives | boxed | unboxed | unboxed | unboxed |
| Target's exception | wrapped | propagates | propagates | propagates |
| Types must be known | at run time | at setup time | at run time | at build time |
| Main cost | lookups repeated in the hot path | building and caching the handles | generator code, Metaspace, start-up work | build step, generated sources |

(Qualitative; the basis is the sources and labs cited above.)

When each wins:
- **Reflection:** start-up wiring, configuration binding, test tooling, admin endpoints; anywhere a call happens once or rarely, provided the lookups are cached.
- **Method handles:** a hot path where the member is known after setup (a per-type plan built once and cached in a `ClassValue`), and private access granted through `privateLookupIn` and an opened package rather than `setAccessible` ([§7](#7-reflection-methodhandles-and-their-cost)). [Ex08.3](#ex08-3) builds exactly this.
- **Run-time generation:** framework internals that meet unknown types at run time and want plain call sites, such as proxies ([16](16-spring-aop-and-proxies.md)) and serializers; rarely application code.
- **Build-time generation:** application mappers and DTO conversions where you own both types; the compiler finds the renamed getter that reflection would only find in production.

**Follow-ups an interviewer will ask.**
- *Is a method handle always faster than reflection?* No. JEP 416 reports the method-handle-based reflection as slower than the old implementation when the reflective object is not a constant [Doc: JEP 416](https://openjdk.org/jeps/416), and a handle stored in a mutable field or a map has the same problem; the gain comes from constants the JIT can see, then from measurement.
- *How does the module system change the choice?* Reflection's `setAccessible` and `privateLookupIn` both need the target package to be open to the caller's module [Doc: Java 25 API, MethodHandles.privateLookupIn](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/MethodHandles.html#privateLookupIn(java.lang.Class,java.lang.invoke.MethodHandles.Lookup)); public members of exported packages need nothing. Build-time generated code calls public API only, so it needs no `opens` at all.
- *What does Spring use?* Reflection to instantiate beans (`BeanUtils.instantiateClass` → `Constructor.newInstance`) [Src: spring-beans 7.0.10, BeanUtils](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-beans/src/main/java/org/springframework/beans/BeanUtils.java), and generated proxy classes for AOP; the details are [15](15-spring-ioc-and-bean-lifecycle.md)'s and [16](16-spring-aop-and-proxies.md)'s.

**Trap to avoid.** Quoting a fixed ratio ("reflection is 10 times slower"). It depends on whether lookups are repeated, whether the reflective object is a constant, and on the JDK version (JEP 416 changed the implementation in Java 18); the honest answer names the costs and says how you would measure them.

</details>

<a id="q08-24"></a>
### Q08.24 · Production scenario · A generic reflective mapper dominates CPU profiles after traffic grows
<!-- ledger: honeywell-optum-md-01-14 (secondary) -->

*As the interviewer frames it:* "Our export service turns any domain object into a CSV row with a generic reflective mapper. Since a campaign tripled export traffic, the export pods run near their CPU limit, young collections are three times as frequent, and p99 latency of the export endpoint doubled. Nothing in the export code changed. What do you look at, and what do you change?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Cost that grows with traffic while the code is unchanged means per-row work. The prime suspect is a mapper that repeats its reflective lookup for every row: `getDeclaredMethods()` returns a new array of new `Method` copies on each call, so CPU and allocation scale with rows. Confirm it with a CPU profile whose hot frames are `Class.getDeclaredMethods` and its copying, and an allocation profile dominated by `Method` objects and arrays. The fix is to look the getters up once per class and cache them, in a `ClassValue` so that the cache does not pin plugin classes; in the lab that cut allocation from about 1,550 to about 540 bytes per row. For a further step, switch the cached `Method`s to method handles or the mapper to generated code.

**Full explanation.**
- **What the symptoms say.** CPU and allocation rate rose with traffic, and young collections followed allocation: the cost is per request or per row, not a leak (a leak would grow over time, not with load) and not a change in the code.
- **Hypotheses, ranked.**
  1. *Per-row reflective lookups.* The mapper calls `getDeclaredMethods()` (or `getMethod`) for each object. Each call returns `copyMethods(...)`, a new array with a new `Method` per element, built from a cache that the JVM itself keeps only softly reachable [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java); then the mapper filters and sorts them.
  2. *Exceptions used as control flow inside the mapper*, such as calling every getter and catching failures: each throw builds an `InvocationTargetException` with a stack trace ([§7](#7-reflection-methodhandles-and-their-cost)).
  3. *Boxing and string building* in the row itself: present in every version, so it grows with traffic too, but it is the useful work.
  4. *Not the mapper at all*: output streaming, compression or GC configuration. Rule it out from the same profile.
- **The evidence.** A CPU profile from JFR (`jdk.ExecutionSample` events) or async-profiler: hypothesis 1 shows `Class.getDeclaredMethods`, `Class.copyMethods` and `ReflectionFactory.copyMethod` under the mapper's frames [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java). An allocation profile (`jdk.ObjectAllocationSample`) shows `java.lang.reflect.Method` and `Method[]` among the top types. Hypothesis 2 shows as a high `jdk.JavaExceptionThrow` count (disabled by default; `jdk.ExceptionStatistics` gives a total). These event names are listed by `jfr metadata` on JDK 25; recording and reading them is [10 § 6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)'s. The lab reproduces hypothesis 1. After warm-up, a naive row of a three-getter `Order` allocated about 1,550 bytes and a cached row about 540 (one run on JDK 25.0.5.1, 2026-12-05). The test asserts only that the naive row allocates at least 500 bytes more, and that the naive version looks up once per row while the cached one looks up once per class [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java).
- **The fix.** Approach: separate what depends on the class (which getters, in which order) from what depends on the object (their values), and compute the first once per class.
  1. Move the lookup, filter and sort into one method that takes a `Class`.
  2. Cache its result per class in a `ClassValue`. `computeValue` may run more than once under a race, "but exactly one value is associated to a `Class` and returned" [Src: JDK 25, java.lang.ClassValue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassValue.java), so the lookup must be free of side effects (the lab's counter is only for the test). A `ConcurrentHashMap<Class<?>, …>` works too, but it holds each class strongly, which keeps a plugin's loader alive after an undeploy ([Q08.18](#q08-18)).
  3. For each row, only invoke the cached `Method`s, and unwrap `InvocationTargetException` so that a failing getter is reported with its name and the real cause.
- **The next steps, if the profile still shows the mapper.** Replace the cached `Method`s with method handles adapted to one type, or generate the mapper at build time ([Q08.23](#q08-23)); [Ex08.3](#ex08-3) builds the method-handle version. Measure each step with JMH before keeping it ([10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)).
- **Prevention and monitoring.** Make "no `getDeclared*`, `getMethod` or `Class.forName` on a per-request path" a review rule. Keep an allocation-per-operation test like the lab's next to the mapper. Alert on allocation rate and young-GC frequency per request, not only on CPU. Keep continuous profiling (a JFR recording that is always on) so the next regression has a profile from before and after.

**Code.** The naive and the cached exporter share everything except where the getters come from:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_24.java
    private static final ClassValue<List<Method>> GETTERS = new ClassValue<>() {
        @Override
        protected List<Method> computeValue(Class<?> type) {
            return getters(type);
        }
    };
    // Before: every row pays for getDeclaredMethods (a fresh array of fresh Method copies), the filter and the sort.
    public static String naiveRow(Object bean) {
        return row(bean, getters(bean.getClass()));
    }

    // After: the lookup runs once per class; each row only invokes the cached Method objects.
    public static String cachedRow(Object bean) {
        return row(bean, GETTERS.get(bean.getClass()));
    }
    private static List<Method> getters(Class<?> type) {
        LOOKUPS.incrementAndGet();
        // getDeclaredMethods returns the methods in no particular order, so the columns are sorted by name.
        return Arrays.stream(type.getDeclaredMethods())
                .filter(Q08_24::isGetter)
                .sorted(Comparator.comparing(Method::getName))
                .toList();
    }
    private static String read(Method getter, Object bean) {
        try {
            return String.valueOf(getter.invoke(bean));
        } catch (InvocationTargetException e) {
            // The wrapper's message is null: report the getter and keep the real exception as the cause.
            throw new IllegalStateException("getter " + getter.getName() + " failed", e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
```

The sort is not decoration: `getDeclaredMethods()` returns methods "not in any particular order" [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java), so an unsorted exporter can change its column order between JVMs. In the lab both versions produce `acme,7,125000` (`getCustomer`, `getId`, `getTotalCents`) [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java).

**Follow-ups an interviewer will ask.**
- *Why not cache in a `static final Map<Class<?>, List<Method>>`?* It works in a flat application, but the map keeps every class it has seen reachable; in a server with redeployable applications or plugins that pins their loaders and leaks Metaspace ([Q08.18](#q08-18)). `ClassValue` attaches the value to the `Class` object itself, so it goes away with the class.
- *Would `setAccessible(true)` on the cached methods help?* It skips the per-call access check for that `Method` object ([§7](#7-reflection-methodhandles-and-their-cost)), but the access-check fast path for a repeat caller already makes that check cheap, and `setAccessible` fails for packages not opened to the mapper's module. Fix the lookups first, then measure.
- *How do you prove the fix in production, not only in the lab?* Compare the allocation rate per request and the CPU profile before and after the deployment: the reflective frames should disappear from the top of the profile, and young-GC frequency should fall back with allocation.

**Trap to avoid.** Blaming "reflection" as a whole and rewriting the mapper by hand for every type. The expensive part here is the repeated lookup, which one cache removes; the reflective call that remains is a separate, smaller cost to measure before acting on it.

</details>

<a id="q08-25"></a>
### Q08.25 · Concept · JNI and `native` methods: how a native method is bound, what it costs, and what can go wrong
<!-- ledger: core-java-pdf-01-07, core-java-pdf-01-50 (duplicate-of core-java-pdf-01-07) -->

What is a `native` method, and what is the Java Native Interface? Walk through what happens between the declaration in Java and the C function that runs: how the library is found, how the JVM finds the function, and what each call costs. Then give the pros and cons, including what happens when the native code is wrong.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A `native` method is a Java declaration with no body; the body is a C (or C++) function in a native library, and the Java Native Interface (JNI) is the contract between the two. The library is loaded with `System.loadLibrary`, usually from a static initializer, and on the first call the JVM binds the method to a function named `Java_<class>_<method>` (or one the library registered with `RegisterNatives`); `javac -h` writes the matching C header. Each call crosses a boundary with bookkeeping: objects go to C as references, fields and methods are reached through accessor functions, and arrays are copied or pinned. JNI gives access to existing C libraries, operating-system APIs and hardware. The price: C glue to build for every platform, and native code that runs outside every Java guarantee, where a bug crashes the whole JVM with no exception to catch. Since Java 22 the Foreign Function & Memory API ([Q08.26](#q08-26)) is the standard alternative, and since Java 24 loading a library needs native access or prints a warning.

**Full explanation.**
- **The declaration.** `static native int checksum(byte[] data)` compiles to a method with `ACC_NATIVE` and no `Code` attribute, descriptor `([B)I` [Lab: NativeMethodTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeMethodTest.java).
- **Loading the library.** `System.loadLibrary("checksum")` maps the name to a platform file (`libchecksum.so` on Linux) found on `java.library.path`; `System.load` takes a file whose "argument must be an absolute path name" [Src: JDK 25, java.lang.System](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/System.java). The JVM keeps loaded libraries per class loader, so one library cannot serve classes of two loaders [Doc: JNI specification 25, Compiling, loading and linking native methods](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#compiling-loading-and-linking-native-methods). A missing library is `UnsatisfiedLinkError: no checksum in java.library.path` [Lab: NativeMethodTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeMethodTest.java).
- **Binding the function.** By name: `Java_`, the class's binary name with `_` for `/`, `_`, the method name, and, for overloaded native methods only, `__` plus the escaped argument descriptor, where `_1`, `_2` and `_3` stand for `_`, `;` and `[` [Doc: JNI specification 25, Resolving native method names](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#resolving-native-method-names). Or explicitly, with `RegisterNatives` from the library's `JNI_OnLoad` [Doc: JNI specification 25, Resolving native method names](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#resolving-native-method-names). The C side receives a `JNIEnv*`, then a `jclass` for a static method or a `jobject` for an instance method, then the Java arguments [Doc: JNI specification 25, Native method arguments](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#native-method-arguments). In the lab, `javac -h` for a class with two overloaded `checksum` methods and an instance method `digest(String)` writes `Java_demo_Checksum_checksum___3B (JNIEnv *, jclass, jbyteArray)`, `Java_demo_Checksum_checksum___3BI (JNIEnv *, jclass, jbyteArray, jint)` and `Java_demo_Checksum_digest (JNIEnv *, jobject, jstring)` [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java). `-h` "specifies where to place generated native header files" [Doc: javac 25 man page, -h](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javac.html#option-h); it replaced the separate `javah` tool, removed in Java 10 [Doc: JEP 313](https://openjdk.org/jeps/313). A call to a method that nothing is bound to throws `UnsatisfiedLinkError` naming the method [Lab: NativeMethodTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeMethodTest.java).
- **What each call costs.** The JNI specification lists it: a registry of local references per transition from Java to native code, accessor functions whose overhead "is higher than that of direct access to C data structures", and array access that may copy [Doc: JNI specification 25, Global and local references](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#global-and-local-references) [Doc: JNI specification 25, Accessing primitive arrays](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#accessing-primitive-arrays). A native method pays off when it does "nontrivial tasks that overshadow the overhead of this interface" [Doc: JNI specification 25, Accessing Java objects](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#accessing-java-objects).
- **What can go wrong.** JEP 472 names the hazards: native code can fail in ways that "do not provoke exceptions for Java code to catch", up to a JVM crash; it can read and write fields "without any access checks", `final` fields included; it can hand Java buffers over invalid memory; and misused critical-region functions can disturb the collector [Doc: JEP 472](https://openjdk.org/jeps/472). A forgotten `DeleteGlobalRef` keeps its object alive, and a pending Java exception must be checked by the C code [Doc: JNI specification 25, Global and local references](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#global-and-local-references). [§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api) shows the crash: neither `catch (Throwable)` nor `finally` runs [Lab: NativeCrashTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeCrashTest.java).
- **Pros and cons, summed up.** For: reuse of C libraries and OS facilities Java does not expose, and fast native code for large units of work. Against: per-platform builds ("platform-dependent artifacts" [Doc: JEP 454](https://openjdk.org/jeps/454)), crossing costs on every call, no memory safety, crashes that take the process down, and one library per class loader.
- **What the source this question came from leaves out.** Two facts change the answer on Java 25. The FFM API has been final since Java 22 and is the recommended way to call C from Java [Doc: JEP 454](https://openjdk.org/jeps/454). And since Java 24, loading a library or binding a `native` method is a restricted operation, for class-path code as much as for named modules: it prints a warning unless native access is enabled, and a future release will deny it by default [Doc: JEP 472](https://openjdk.org/jeps/472) [Lab: NativeAccessTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeAccessTest.java).

**Code.** The lab's header check compiles three native declarations with `javac -h` and reads the generated header:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java
        Files.writeString(source, """
                package demo;

                public class Checksum {
                    static native int checksum(byte[] data);

                    static native int checksum(byte[] data, int offset);

                    native long digest(String text);
                }
                """);
        Path headers = directory.resolve("headers");

        String output = run(
                "javac",
                "-h",
                headers.toString(),
                "-d",
                directory.resolve("classes").toString(),
                source.toString());

        assertThat(output).isEmpty();
        assertThat(Files.readString(headers.resolve("demo_Checksum.h")))
                .contains("JNIEXPORT jint JNICALL Java_demo_Checksum_checksum___3B\n  (JNIEnv *, jclass, jbyteArray);")
                .contains("JNIEXPORT jint JNICALL Java_demo_Checksum_checksum___3BI\n"
                        + "  (JNIEnv *, jclass, jbyteArray, jint);")
                .contains("JNIEXPORT jlong JNICALL Java_demo_Checksum_digest\n  (JNIEnv *, jobject, jstring);");
```

**Follow-ups an interviewer will ask.**
- *Why does the overloaded method get `___3B`?* `__` starts the argument signature, and `[B` (a `byte[]`) is escaped as `_3B`, because `[` cannot appear in a C identifier [Doc: JNI specification 25, Resolving native method names](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#resolving-native-method-names); `digest` is not overloaded, so its name has no signature.
- *How does C code call back into Java?* Through the `JNIEnv` functions: it looks up a method ID once (`GetMethodID` with a name and descriptor) and then calls `CallXxxMethod` with it; an ID does not keep its class loaded, so the code must hold a reference to the class while it uses the ID [Doc: JNI specification 25, Accessing fields and methods](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#accessing-fields-and-methods).
- *How do you test JNI code?* Run the tests with `-Xcheck:jni`, which makes HotSpot validate JNI calls and stop at the first serious misuse instead of crashing later somewhere unrelated [Doc: java 25 man page, extra options](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#extra-options-for-java).
- *Can two web applications in one server both load the same JNI library?* Not from their own loaders: a library is bound to one class loader [Doc: JNI specification 25, Compiling, loading and linking native methods](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/design.html#compiling-loading-and-linking-native-methods), so the second load fails with `UnsatisfiedLinkError: Native Library <path> already loaded in another classloader` [Src: JDK 25, jdk.internal.loader.NativeLibraries](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/loader/NativeLibraries.java). The usual fix is to load it from a class in a shared parent loader.

**Trap to avoid.** "Native code is faster, so move hot loops to C." The crossing costs on every call, and the JIT already compiles hot Java code; native code pays off for large units of work or functionality Java lacks, and only a benchmark settles the rest ([§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api) Misconceptions). The other trap is wrapping native calls in `catch (Throwable)` and calling the service safe: a crash is not a `Throwable`.

</details>

<a id="q08-26"></a>
### Q08.26 · Difference · JNI vs the Foreign Function & Memory API: `Linker`, `MemorySegment`, `Arena`, and restricted native access
<!-- ledger: core-java-pdf-01-07 (secondary) -->

A team still writes JNI glue for every C library it uses. You propose the Foreign Function & Memory (FFM) API. Explain what changes: how a C function is described and called, how native memory is allocated and freed, what the JVM now checks, how C calls back into Java, and what remains as dangerous as before.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** With JNI you write and compile C glue for each platform, and the JVM binds a `native` method to it by name. With FFM there is no C glue: you look up the function's address with a `SymbolLookup`, describe its C signature with a `FunctionDescriptor`, and the `Linker` gives you a downcall `MethodHandle` to call from Java; `upcallStub` turns a Java method into a C function pointer for callbacks. Native memory is a `MemorySegment` allocated from an `Arena`, and every access is checked against the segment's bounds, its arena's lifetime and its owner thread, so the classic memory bugs become Java exceptions. What stays dangerous is what the JVM cannot check: a descriptor that does not match the C function, a pointer resized with `reinterpret`, and the native code itself. Those are *restricted methods*, and since Java 24 they need native access, exactly like loading a JNI library. FFM is final since Java 22, so Java 25 is the first LTS release with it.

**Full explanation.**

| | JNI | FFM API (`java.lang.foreign`) |
|---|---|---|
| Glue code | C functions written against `jni.h`, built per platform [Doc: JEP 454](https://openjdk.org/jeps/454) | none: a `FunctionDescriptor` in Java; `jextract` can generate them from C headers [Src: openjdk/jextract README](https://github.com/openjdk/jextract/blob/master/README.md) |
| How a function is reached | `native` method bound by name or `RegisterNatives` ([Q08.25](#q08-25)) | `SymbolLookup.find` → `Linker.downcallHandle` → `MethodHandle` [Doc: JEP 454](https://openjdk.org/jeps/454) |
| Callbacks from C | C calls `JNIEnv` functions with method IDs | `Linker.upcallStub` turns a `MethodHandle` into a function pointer [Doc: JEP 454](https://openjdk.org/jeps/454) |
| Native memory | `malloc` in C; from Java, direct `ByteBuffer`s (≤ 2 GB, freed by the GC) or `Unsafe` (unchecked) [Doc: JEP 454](https://openjdk.org/jeps/454) | `MemorySegment` from an `Arena`: global, automatic, confined or shared lifetimes [Doc: Java 25 API, Arena](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html) |
| Checks on memory access | none in native code | bounds, lifetime and owner thread, as Java exceptions [Lab: MemorySegmentTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/MemorySegmentTest.java) |
| Still unchecked | everything in C | restricted methods (`downcallHandle`, `upcallStub`, `reinterpret`, `AddressLayout.withTargetLayout`) and the native function itself [Src: JDK 25, java.lang.foreign.Linker](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/foreign/Linker.java) [Src: JDK 25, java.lang.foreign.AddressLayout](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/foreign/AddressLayout.java) |
| Native access (Java 24+) | loading a library and binding a native method are restricted | calling a restricted method is restricted; same flags, same warning [Doc: JEP 472](https://openjdk.org/jeps/472) |
| Class loaders | one library per loader | a library opened with `libraryLookup` is not tied to a loader [Doc: JEP 454](https://openjdk.org/jeps/454) |
| Status | since Java 1.1 [Doc: JEP 472](https://openjdk.org/jeps/472) | [Final since Java 22, JEP 454]; incubator in 17–18, preview in 19–21 ([§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api) Version notes) |

- **Calling a function.** `Linker.nativeLinker()` follows the platform's calling convention, and the `FunctionDescriptor` gives the C types: `ADDRESS` for a pointer, `JAVA_INT` for `int`, `JAVA_LONG` for a 64-bit `size_t` [Doc: JEP 454](https://openjdk.org/jeps/454). The downcall handle is an ordinary method handle, so `invokeExact` needs the exact Java types, including the cast of the result ([§7](#7-reflection-methodhandles-and-their-cost)). [§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)'s `strlen` example is the minimal case; the code below adds a callback.
- **Memory.** Each segment carries spatial and temporal bounds [Doc: JEP 454](https://openjdk.org/jeps/454). In the lab, reading past the end throws `IndexOutOfBoundsException`, using a closed arena's segment throws `IllegalStateException: Already closed`, and a confined segment read from another thread throws `WrongThreadException` [Lab: MemorySegmentTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/MemorySegmentTest.java): bugs that JNI or `Unsafe` would have turned into memory corruption.
- **Restricted methods and native access.** The JVM cannot check that a descriptor matches the C function or that a size given to `reinterpret` is true, so those methods are restricted [Doc: JEP 454](https://openjdk.org/jeps/454). In the lab, one wrong `reinterpret` crashes a child JVM [Lab: NativeCrashTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeCrashTest.java). Without `--enable-native-access` for the calling module, the first restricted call prints a warning on Java 25, or throws `IllegalCallerException` under `--illegal-native-access=deny` [Lab: NativeAccessTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/NativeAccessTest.java). JEP 472 applies the same rule to JNI library loading, so moving from JNI to FFM changes neither the flags nor the warning [Doc: JEP 472](https://openjdk.org/jeps/472).
- **Performance.** JEP 454's goal is overhead "comparable to, if not better than, JNI and `sun.misc.Unsafe`" [Doc: JEP 454](https://openjdk.org/jeps/454); that is a design goal, not a measurement, so compare the two for your own calls with JMH ([10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)). Either way, look up symbols and create handles once, in `static final` fields ([§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api) Best practices).

**Code.** The approach: call the C library's `qsort` on a Java array, with a Java method as the comparator, using no C code at all.
1. Look up `qsort` once and describe its signature: base pointer, element count, element size, comparator function pointer.
2. Describe the comparator's C signature: two pointers to `int`. `withTargetLayout(JAVA_INT)` makes each pointer a 4-byte segment that Java can read.
3. For each call, copy the array into a confined arena, create an upcall stub from the Java comparator in the same arena, call `qsort`, and copy the sorted values back; closing the arena frees both the array and the stub.

```java
package dev.interview.jvm.m08.outputs;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// Q08.26 (Difference): the C library's qsort called through the FFM API, with a Java method as its comparator. The
// downcall goes Java → C; the upcall stub lets C call back into Java. No C code is written or compiled.
public final class Q08_26 {

    private static final Linker LINKER = Linker.nativeLinker();

    // void qsort(void *base, size_t count, size_t size, int (*compare)(const void *, const void *))
    private static final MethodHandle QSORT = LINKER.downcallHandle(
            LINKER.defaultLookup().find("qsort").orElseThrow(),
            FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, JAVA_LONG, ADDRESS));

    // int compare(const int *a, const int *b): the target layout makes each pointer a 4-byte segment Java can read.
    private static final FunctionDescriptor COMPARE_DESCRIPTOR =
            FunctionDescriptor.of(JAVA_INT, ADDRESS.withTargetLayout(JAVA_INT), ADDRESS.withTargetLayout(JAVA_INT));

    private static final MethodHandle COMPARE = compareHandle();

    private Q08_26() {}

    public static int[] sort(int[] values) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment array = arena.allocateFrom(JAVA_INT, values);
            MemorySegment comparator = LINKER.upcallStub(COMPARE, COMPARE_DESCRIPTOR, arena);
            QSORT.invokeExact(array, (long) values.length, JAVA_INT.byteSize(), comparator);
            return array.toArray(JAVA_INT);
        }
    }

    static int compare(MemorySegment left, MemorySegment right) {
        return Integer.compare(left.get(JAVA_INT, 0), right.get(JAVA_INT, 0));
    }

    private static MethodHandle compareHandle() {
        try {
            return MethodHandles.lookup()
                    .findStatic(
                            Q08_26.class,
                            "compare",
                            MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_26.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/outputs/Q08_26.java)</sub>

In the lab, `sort(new int[] {5, 3, 9, 1, 3})` returns `[1, 3, 3, 5, 9]` and leaves the caller's array unchanged, because `allocateFrom` copied it off-heap [Lab: Q08OutputsTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/outputs/Q08OutputsTest.java). The JNI version needs a C file with a `Java_…_sort` function that reaches the array through `JNIEnv` functions (copying or pinning it, [Q08.25](#q08-25)) and calls `qsort` with a C comparator, plus a build of that file for every platform.

**Follow-ups an interviewer will ask.**
- *What if the Java comparator throws?* The JVM cannot carry a Java exception through C frames: "if the target method handle does throw an exception, the JVM will terminate abruptly", so wrap the target (for example with `MethodHandles.catchException`) and turn failures into a return value [Src: JDK 25, java.lang.foreign.Linker](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/foreign/Linker.java). `Integer.compare` cannot throw, which is why the lab's comparator needs no wrapper.
- *And if C keeps the function pointer and calls it after the arena is closed?* The stub is deallocated when its arena closes [Src: JDK 25, java.lang.foreign.Linker](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/foreign/Linker.java), and a call through a dangling pointer happens in native code, where no check can catch it. Give a stub the lifetime of the C code that holds it: a per-call arena for `qsort`, which returns before the arena closes; a longer-lived arena for a callback a library registers and calls later.
- *Should a team rewrite its working JNI code now?* Not by default. New bindings should use FFM. Migrate existing JNI code when it is touched anyway, when the per-platform C build hurts, or when the library has a JNI-specific crash history; and enable native access for the binding's module either way, since both need it from Java 24 ([§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)).
- *Does FFM make native memory visible to the JVM's limits?* No: in the lab an FFM segment is not counted against `-XX:MaxDirectMemorySize` [Lab: DirectMemoryTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s08/DirectMemoryTest.java), so arena memory needs its own budget and monitoring (Native Memory Tracking and RSS, [10 § 10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)).

**Trap to avoid.** Saying "FFM is safe, JNI is unsafe". FFM makes the memory you allocate through it safe; a wrong descriptor or `reinterpret` crashes the process exactly like JNI does, which is why those calls are restricted. The other trap is answering from Java 21 tutorials that still show FFM behind `--enable-preview`: on Java 22 and later it is final.

</details>

## Hands-on exercises

<a id="ex08-1"></a>
### Exercise 08.1 · A plugin host with isolated, unloadable plugin loaders

**Problem.** A text-processing service lets teams drop plugin JARs into a running host. Each plugin implements one shared interface, `Plugin`, and brings its own libraries, and two teams already ship different versions of the same helper class, `com.acme.util.Formatter` (`v1` prefixes its output with `v1:`, `v2` with `v2:`). With every JAR on one class path only one `Formatter` can exist ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)), and the host must also be able to unload or redeploy a plugin without restarting, which a class path cannot do. Write `PluginHost`, which loads each plugin JAR through its own `PluginClassLoader`, hands back the plugin as a `Plugin`, and can unload it so that its classes can be garbage collected. A plugin JAR names its entry class in a manifest attribute, `Plugin-Class: com.acme.upper.UpperPlugin`; the JAR specification lets applications add such attributes, which the JDK ignores [Doc: JAR File Specification, JAR Manifest](https://docs.oracle.com/en/java/javase/25/docs/specs/jar/jar.html#jar-manifest). The shared API is given:

```java
package dev.interview.jvm.m08.ex1.api;

// The contract the host and every plugin share. It is loaded once, by the host's loader: each plugin loader
// delegates this package to the host, so an object a plugin returns is an instance of this very interface.
public interface Plugin {

    String transform(String input);
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/ex1/api/Plugin.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex1/api/Plugin.java)</sub>

**Constraints.** JDK only: `URLClassLoader`, `java.util.jar` and reflection, no framework and no `ModuleLayer`. `PluginClassLoader` is a `URLClassLoader` over one plugin JAR, and it changes *where* classes come from, never *how* the inherited `loadClass` locks and caches: it overrides `findClass` and nothing else of the loading path, and contains no `synchronized`. The host keeps exactly one reference per loaded plugin. The tests build every plugin JAR themselves: they compile the plugin sources in memory with `InMemoryCompiler` against the API and pack them with `java.util.jar` into a `@TempDir` ([PluginJars](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex1/PluginJars.java)), so nothing plugin-specific sits on the test class path.

**Acceptance criteria.**
- [ ] (1) Two plugins bundle different versions of `com.acme.util.Formatter`, and each sees its own: `java.*` and the shared API package `dev.interview.jvm.m08.ex1.api` are parent-first, everything else is child-first.
- [ ] (2) A plugin object is an instance of the host's `Plugin` (the API is loaded once, by the host's loader), and the two `Formatter` classes are different `Class` objects with the same name.
- [ ] (3) `PluginClassLoader` overrides `findClass` (its delegation hook) and never copies `loadClass`'s locking: it calls `registerAsParallelCapable()`, so `isRegisteredAsParallelCapable()` is `true`, and two threads that load the same class from it at the same moment get the same `Class`.
- [ ] (4) `unload(id)` closes the loader and removes every host-side reference: a `WeakReference` to the loader is cleared after bounded `System.gc()` polling, and redeploying an id releases the previous version's loader the same way.
- [ ] (5) Loading a plugin whose static initializer throws reports the plugin id and the original cause, and the other plugins, including the version a failed redeploy would have replaced, keep working.

<details><summary>Hint 1</summary>

The inherited `loadClass` already does three things in order under a per-name lock: the cache check, the parent, then `findClass` ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)). So the delegation order is decided by two choices: *which loader is the parent*, and *what `findClass` does*. If the parent were the host's loader, the host's `Formatter` would always win. Which built-in loader can serve `java.*` and nothing of the host? And then, inside `findClass`, in which order should the API package, the plugin's JAR and the host be asked?

</details>

<details><summary>Hint 2</summary>

For (4), list every place where the host could keep a plugin object, a plugin class or the loader, and make sure there is exactly one. A test cannot see "collected" directly: keep only a `WeakReference` to the loader, created in a helper method so that no local variable of the test method holds the plugin, and poll it with `System.gc()` under a bound, the way [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s `ClassUnloadingTest` does. For (5), `Class.forName(name, true, loader)` runs the static initializer; what does the JVM wrap the initializer's exception in?

</details>

<details><summary>Worked solution</summary>

**Approach.** Put the whole policy into two decisions and let the JDK do the rest: the parent is the platform loader, so the inherited `loadClass` serves the JDK parent-first; `findClass`, which the inherited `loadClass` calls only after the parent has failed, decides between the host and the plugin. The host then owns each plugin through a single map entry, so unloading is "remove the entry, close the loader".

1. **The parent.** `ClassLoader.getPlatformClassLoader()` delegates to the bootstrap loader and defines the other Java SE and JDK modules [Doc: JEP 261, Class loaders](https://openjdk.org/jeps/261), so with it as the parent, `java.lang.String` and every other JDK class come from the JDK, first, under the inherited lock and cache check [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java). The host's own classes are not in the parent chain at all, so the plugin's `Formatter` cannot be shadowed by a host copy.
2. **`findClass` as the delegation hook.** It receives every name the JDK does not have. A name in the shared API package goes to the host's loader (the loader of `Plugin` itself), so there is one `Plugin` class for host and plugins. Any other name is looked up in the plugin's JAR first (`super.findClass`, `URLClassLoader`'s search of its URLs [Src: JDK 25, java.net.URLClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/URLClassLoader.java)), and the host is the fallback for what the JAR does not contain. That is child-first for everything except the JDK and the API, written without touching `loadClass`.
3. **Parallel capable.** `URLClassLoader` registers itself, but registration is per class, and "its subclasses still need to register themselves" [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java); a `static` block in `PluginClassLoader` does it, so `getClassLoadingLock` gives one lock per class name instead of the whole loader.
4. **Loading.** Everything that can fail happens before the host stores anything: read `Plugin-Class` from the manifest (`PluginJar`), run `Class.forName(entryClass, true, loader)`, which initializes the class [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java), check the type with `asSubclass(Plugin.class)` and call the no-argument constructor. On any failure, close the new loader and throw `PluginLoadException` with the id and the unwrapped cause: an initializer's exception reaches the caller wrapped in `ExceptionInInitializerError` [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2), a constructor's in `InvocationTargetException`.
5. **Owning and releasing.** One `ConcurrentHashMap<String, LoadedPlugin>`; `load` puts the new entry only after loading succeeded and closes the entry it replaced, `unload` removes the entry and closes its loader. `close()` stops the loader from loading "new classes or resources" and closes the JAR files it opened [Src: JDK 25, java.net.URLClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/URLClassLoader.java); collection then needs only that nothing else points at the loader, its classes or their objects [Doc: JLS 25 §12.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.7).

```java
package dev.interview.jvm.m08.ex1;

import dev.interview.jvm.m08.ex1.api.Plugin;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;

// One loader per plugin JAR. The parent is the platform loader, so the inherited loadClass (per-name lock,
// findLoadedClass, parent first) serves java.* and the other JDK classes. Everything else reaches findClass,
// the delegation hook: the shared API comes from the host, the plugin's own classes come first, and the host
// is the fallback for anything the JAR does not contain.
public final class PluginClassLoader extends URLClassLoader {

    static {
        registerAsParallelCapable();
    }

    private static final String SHARED_API = Plugin.class.getPackageName() + ".";

    private final ClassLoader host = Plugin.class.getClassLoader();

    public PluginClassLoader(String pluginId, Path jar) {
        super("plugin-" + pluginId, new URL[] {toUrl(jar)}, ClassLoader.getPlatformClassLoader());
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        if (name.startsWith(SHARED_API)) {
            return host.loadClass(name);
        }
        try {
            return super.findClass(name);
        } catch (ClassNotFoundException notInPlugin) {
            return host.loadClass(name);
        }
    }

    private static URL toUrl(Path jar) {
        try {
            return jar.toUri().toURL();
        } catch (MalformedURLException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/ex1/PluginClassLoader.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex1/PluginClassLoader.java)</sub>

```java
package dev.interview.jvm.m08.ex1;

import dev.interview.jvm.m08.ex1.api.Plugin;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// Loads each plugin JAR in its own PluginClassLoader and keeps exactly one reference per plugin: the entry in
// `plugins`. Removing that entry and closing the loader is all unloading has to do, because nothing else in
// the host points at a plugin object, class or loader.
public final class PluginHost {

    private final Map<String, LoadedPlugin> plugins = new ConcurrentHashMap<>();

    // Loads (or redeploys) a plugin. The new version replaces the old one only once it has loaded, so a
    // failed redeploy leaves the running version in place; the replaced version's loader is then closed.
    public Plugin load(String id, Path jar) {
        LoadedPlugin loaded = loadIsolated(id, jar);
        Optional.ofNullable(plugins.put(id, loaded)).ifPresent(LoadedPlugin::close);
        return loaded.plugin();
    }

    public Plugin plugin(String id) {
        return Optional.ofNullable(plugins.get(id))
                .map(LoadedPlugin::plugin)
                .orElseThrow(() -> new NoSuchElementException("no plugin '" + id + "'"));
    }

    public Set<String> ids() {
        return Set.copyOf(plugins.keySet());
    }

    public void unload(String id) {
        Optional.ofNullable(plugins.remove(id)).ifPresent(LoadedPlugin::close);
    }

    // Everything that can fail happens here, before the host keeps any reference: on failure the new loader is
    // closed and dropped, and the report carries the plugin id and the original problem.
    private static LoadedPlugin loadIsolated(String id, Path jar) {
        PluginClassLoader loader = new PluginClassLoader(id, jar);
        try {
            return new LoadedPlugin(instantiate(loader, PluginJar.entryClass(jar)), loader);
        } catch (IOException | ReflectiveOperationException | LinkageError | RuntimeException e) {
            PluginLoadException failure = new PluginLoadException(id, reason(e));
            closeAfterFailure(loader, failure);
            throw failure;
        }
    }

    // Class.forName with initialize = true runs the static initializer here, inside the host's error handling,
    // instead of at the plugin's first call.
    private static Plugin instantiate(ClassLoader loader, String entryClass) throws ReflectiveOperationException {
        Class<?> type = Class.forName(entryClass, true, loader);
        return type.asSubclass(Plugin.class).getDeclaredConstructor().newInstance();
    }

    // The JVM wraps an initializer's exception in ExceptionInInitializerError and reflection wraps a
    // constructor's in InvocationTargetException; the report names the original problem.
    private static Throwable reason(Throwable failure) {
        return switch (failure) {
            case ExceptionInInitializerError e when e.getCause() != null -> e.getCause();
            case InvocationTargetException e when e.getCause() != null -> e.getCause();
            default -> failure;
        };
    }

    private static void close(PluginClassLoader loader) {
        try {
            loader.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void closeAfterFailure(PluginClassLoader loader, PluginLoadException failure) {
        try {
            loader.close();
        } catch (IOException e) {
            failure.addSuppressed(e);
        }
    }

    private record LoadedPlugin(Plugin plugin, PluginClassLoader loader) {

        void close() {
            PluginHost.close(loader);
        }
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/ex1/PluginHost.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex1/PluginHost.java)</sub>

`PluginJar.entryClass` reads the manifest with `JarFile` in try-with-resources ([PluginJar.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex1/PluginJar.java)), and `PluginLoadException` keeps the id and puts it in the message ([PluginLoadException.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex1/PluginLoadException.java)). Returning another loader's class from `findClass` is legal: the plugin loader is then only an *initiating* loader of `Plugin`, its *defining* loader stays the host's [Doc: JVMS 25 §5.3](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-5.html#jvms-5.3), which is exactly what criterion (2) needs.

The collection test keeps only a weak reference, made in a helper so that no local variable of the test method holds the plugin:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/ex1/PluginHostTest.java
    @Test
    @DisplayName("Ex08.1 · (4) while loaded the host pins the loader; after unload it is garbage collected")
    void unloadedLoaderIsCollected() throws Exception {
        WeakReference<ClassLoader> loader = loadAndUse("upper", PluginJars.upper(dir));

        assertThat(collectedWithinBound(loader)).isFalse();

        host.unload("upper");
        assertThat(collectedWithinBound(loader)).isTrue();
    }

    // Loads and calls the plugin, so its helper class is loaded too, and returns only a weak reference to the
    // loader: no local variable of the calling test can keep it reachable.
    private WeakReference<ClassLoader> loadAndUse(String id, Path jar) {
        Plugin plugin = host.load(id, jar);
        assertThat(plugin.transform("x")).isNotBlank();
        return new WeakReference<>(plugin.getClass().getClassLoader(), collected);
    }
```

**How each criterion is met** [Lab: PluginHostTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex1/PluginHostTest.java) [Lab: PluginClassLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex1/PluginClassLoaderTest.java). Every test builds its JARs with `PluginJars` in a `@TempDir`, and an `@AfterEach` unloads whatever a test left loaded.
- (1) `Ex08.1 · (1) two plugins bundle different versions of Formatter and each sees its own`: `upper` (bundling `v1`) turns `abc` into `v1:ABC` and `reverse` (bundling `v2`) into `v2:cba`, in one host at the same time. `Ex08.1 · (1) java.* and the shared API package are parent-first, everything else child-first`: through the plugin loader, `java.lang.String` is the JDK's `String.class`, `dev.interview.jvm.m08.ex1.api.Plugin` is the host's `Plugin.class`, and `Formatter` and `UpperPlugin` are defined by the plugin loader itself.
- (2) `Ex08.1 · (2) a plugin is an instance of the host's Plugin; the two Formatters are different classes`: both plugin objects pass `isInstanceOf(Plugin.class)` and `UpperPlugin`'s only interface is the host's `Plugin`; the two `Formatter` classes have the same name, are not the same `Class`, and are defined by loaders named `plugin-upper` and `plugin-reverse`, the names that a `ClassCastException` between them would print ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)).
- (3) `Ex08.1 · (3) PluginClassLoader overrides findClass only and is registered as parallel capable`: by reflection, the class declares `findClass` and no `loadClass`, and `isRegisteredAsParallelCapable()` is `true`. `Ex08.1 · (3) two threads loading the same class at once get the same Class object`: a `CyclicBarrier` releases two pool threads into `loadClass("com.acme.util.Formatter")` on a fresh loader; both get the same `Class`, defined by that loader, in each of 20 repetitions. The test asserts the invariant, never an interleaving (STYLE-GUIDE §7.5); without the inherited per-name lock and cache check, a second `defineClass` of the same name would fail with `LinkageError` ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)).
- (4) `Ex08.1 · (4) unload forgets the plugin and closes its loader`: after `unload("upper")`, `ids()` is empty, `plugin("upper")` throws `NoSuchElementException` "no plugin 'upper'", and the old loader, which still answered `getResource` for `UpperPlugin.class` before, returns `null`, as a closed `URLClassLoader` must [Src: JDK 25, java.net.URLClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/URLClassLoader.java). `Ex08.1 · (4) while loaded the host pins the loader; after unload it is garbage collected`: while the plugin is registered, twenty `System.gc()` calls do not clear the weak reference; after `unload` they do. `Ex08.1 · (4) redeploying an id releases the previous version's loader`: loading `reverse.jar` under the id `text`, which held `upper.jar`, serves `v2:cba` and lets the first loader be collected. [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s lab had already found this kind of assertion reliable, and in this task all three collection checks passed in each of the four runs, so the criterion asserts collection itself rather than only the host's empty map.
- (5) `Ex08.1 · (5) a plugin whose initializer throws is reported with its id and cause; others keep working`: loading `broken`, whose `static final` field calls a method that throws `IllegalStateException("licence key missing")`, throws `PluginLoadException` with `pluginId()` `broken`, the message `plugin 'broken' failed to load: java.lang.IllegalStateException: licence key missing` and that `IllegalStateException` as its cause; `upper` still answers and `ids()` is `[upper]`. `Ex08.1 · (5) a failed redeploy keeps the version that was running`: loading `broken.jar` under the id `text` fails, and `text` still serves the `upper` version. `Ex08.1 · (5) an entry class that is not a Plugin, or a JAR without one, is reported the same way`: `asSubclass` fails with `ClassCastException: class com.acme.odd.NotAPlugin` (its message is the class's `toString()` [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java)), and a JAR without the attribute with `IllegalArgumentException: no Plugin-Class attribute in nameless.jar`; neither leaves an entry behind.

**Alternative approach:** [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s `ChildFirstClassLoader`: keep the host's loader as the parent and override `loadClass` to look in the plugin first, except for `java.*` and the shared prefixes, taking `getClassLoadingLock(name)` and calling `findLoadedClass` by hand. A second alternative is a `ModuleLayer` per plugin, when plugins are modules ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks), [Q08.17](#q08-17)). **Trade-offs:** overriding `loadClass` keeps the host as the real parent (`getParent()` returns it) and lets the delegation order be read in one method; the price is that the locking and the cache check are copied code, and a copy that forgets `findLoadedClass` fails only under a second request for the same name. The `findClass` hook inherits both, and its parent chain contains only the JDK, so nothing of the host can shadow a plugin class by accident; its cost is a `getParent()` that is the platform loader, not the host, and a host fallback that lets a plugin quietly depend on a host class it forgot to bundle (drop the fallback, and such a plugin fails at once with `NoClassDefFoundError`). Resources follow the same order without extra code: the inherited `getResource` asks the parent, the JDK, and then `findResource`, the plugin's JAR [Src: JDK 25, java.lang.ClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassLoader.java) [Src: JDK 25, java.net.URLClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/URLClassLoader.java), so the trap of [Q08.17](#q08-17), a plugin reading the host's copy of its own configuration file, cannot happen; host resources are simply invisible to the plugin. A layer per plugin gives `requires`/`exports` checks between plugins, but needs every plugin to be a module.

**Interviewer follow-ups.**
- *A plugin starts a thread, registers a JDBC driver or adds a shutdown hook. Does `unload` still free it?* No: each of those is a path from a GC root to a plugin object or to the loader, which [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) lists under failure modes, and the weak reference would stay set ([Q08.18](#q08-18)). Add a lifecycle method to the API (for example `default void stop() {}`), have `unload` call it before closing the loader, and keep the collection test as the regression check for each plugin.
- *How do you know, in production, that unloading works?* Run with `-Xlog:class+unload=info` and look for `unloading class` lines after a redeploy, and watch `jcmd <pid> VM.classloaders` and `VM.metaspace`: a count of `PluginClassLoader` instances that grows by one per redeploy is the leak, and a heap dump then gives the path from a GC root to the old loader ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) Failure modes and operations).
- *A request is still running inside a plugin when `unload` runs.* The classes it already uses keep working after `close()`, but the Javadoc states that "if another thread is loading a class when the `close` method is invoked, then the result of that load is undefined" [Src: JDK 25, java.net.URLClassLoader](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/net/URLClassLoader.java), and a plugin path that has not run yet may need a class that is not loaded yet. Remove the map entry first, so no new call reaches the plugin, wait until the calls in flight have finished (a per-plugin counter or a read-write lock around calls), then close the loader.
- *Plugins and the host both use a logging facade. Bundle it in each plugin or share it?* If objects of that type cross the boundary (the host passes a logger in, or configures the facade for everyone), share it: add its package to the parent-first list, or the plugin's copy is a different class and the exchange fails with a `ClassCastException` or a `loader constraint violation` ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)). If it is used only inside the plugin, bundling keeps each plugin free to pick its version, which is the point of the exercise.

**Tests:** [PluginHostTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex1/PluginHostTest.java), [PluginClassLoaderTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex1/PluginClassLoaderTest.java), with the JAR builder [PluginJars](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex1/PluginJars.java).

</details>

<a id="ex08-2"></a>
### Exercise 08.2 · Shrink a hot cache entry

**Problem.** The pricing service of [§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers) keeps millions of price entries in an in-memory cache, and its heap is several times what the fields suggest. The entry was written the comfortable way, every value an object:

```java
package dev.interview.jvm.m08.ex2;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

// The starting point of Ex08.2, as a pricing service first wrote it: every value is an object. A cache keeps
// millions of these, so each boxed number, the timestamp's three objects and the list's array and Integers are
// paid for once per entry.
public record PriceEntry(Long id, Double price, String currency, LocalDateTime timestamp, List<Integer> tiers) {

    public PriceEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(timestamp, "timestamp");
        tiers = List.copyOf(tiers);
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/ex2/PriceEntry.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex2/PriceEntry.java)</sub>

Do two things. First, write `Footprint`, a helper that reports what one entry really costs: its *shallow* size (the entry object alone) and its *retained* size (every object reachable from it that would be freed with it), measured by the JVM rather than estimated. Second, redesign the entry as `CompactPriceEntry`, which holds the same information in primitives and must be a drop-in replacement for the code that reads entries. A sample entry for the measurements: id `4_211_337`, price `1234.5` EUR, timestamp `2026-12-06T10:15:30`, quantity tiers `500, 1_000, 5_000`.

**Constraints.** JDK only. Sizes come from `Instrumentation.getObjectSize` through [§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)'s `support.AgentJar` agent, in child JVMs (one per header mode), never from a formula alone. `Footprint` walks the object graph by reflection and counts each object once, by identity, however many references lead to it; it stops at `Class` objects and at the shared constants the caller names, because dropping an entry would not free them. The compact entry uses a `long` id, a `long` price in minor units (cents for EUR), a `short` index into a table of currencies, a `long` count of epoch seconds and an `int[]` of tiers. Timestamps are whole seconds in UTC, and a value the compact form cannot hold exactly is rejected, never rounded.

**Acceptance criteria.**
- [ ] (1) `Footprint` reports the shallow and the retained size of an entry graph in a child JVM through the `support.AgentJar` agent, counting each reachable object once and stopping at shared constants such as the interned currency code, both with default headers and with `-XX:+UseCompactObjectHeaders`.
- [ ] (2) `CompactPriceEntry` keeps `PriceEntry`'s public behavior: the same accessor values, equality and hash codes that agree with `PriceEntry`'s, a lossless round trip to and from `PriceEntry`, no way to change a cached entry through an accessor, and a clear rejection of what it cannot hold exactly.
- [ ] (3) The retained size of `CompactPriceEntry` is at most 40% of `PriceEntry`'s under both header modes.
- [ ] (4) Each saved byte is explained by [§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)'s layout rules (every object of both graphs has the size that header plus fields plus padding predicts), and the solution names what escape analysis ([§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement)) would remove and what it would not.

<details><summary>Hint 1</summary>

Count objects before you count bytes. Draw the graph a `PriceEntry` points at: the record, then one object per boxed number, then what a `LocalDateTime` holds, then what `List.copyOf` returns and what *that* holds. Every box in the drawing pays a header and its own padding ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)). For the walk, two equal `Integer`s are still two objects, so "seen" must mean the same object (`IdentityHashMap`), not an equal one. And the string `"EUR"` written as a literal is shared by every EUR entry: is it part of an entry's cost?

</details>

<details><summary>Hint 2</summary>

For each component, ask which primitive holds the same information: an id fits a `long`; a price with a fixed number of fraction digits is an integer count of minor units; the few hundred ISO currencies fit a `short` index; a whole-second UTC timestamp is one `long`; a list of small numbers is an `int[]`. Then predict the size with [§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)'s `ObjectLayout` before you measure, and only then write the 40% assertion. For "same public behavior", remember that a class holding an array gets identity equality unless you write `equals` and `hashCode` yourself ([02 §6](02-java-equality-immutability-records.md#6-records)).

</details>

<details><summary>Worked solution</summary>

**Approach.** Measure first, then redesign, then explain the difference object by object. The measuring tool and the redesign are independent: `Footprint` works on any graph, and the redesign is checked by the same tool.

1. **Walk the graph.** Start at the root with a stack and an identity set. For each object not yet seen, skip it if it is a `Class` or a shared constant; otherwise record its class, its array length and its shallow size, and push what it refers to: the elements of a reference array, or the values of every non-static reference field of the class and its superclasses (`Field.setAccessible`, then `Field.get`). The sizer is a strategy (`ToLongFunction<Object>`), so the walk can be unit-tested with fake sizes and run in production code against `Instrumentation`.
2. **Measure in child JVMs.** Reading the private fields of `Long`, `LocalDateTime` or the immutable list needs `--add-opens` for `java.lang`, `java.time` and `java.util`, because `java.base` does not open its packages to class-path code [Doc: JEP 403](https://openjdk.org/jeps/403); the child JVMs get those options, the agent, and, in one of them, `-XX:+UseCompactObjectHeaders`. The probe names the literal `"EUR"` as the only shared constant: string literals are interned, so every EUR entry points at the same `String` [Doc: JLS 25 §3.10.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-3.html#jls-3.10.5). The tiers are above 127 on purpose: `Integer.valueOf` "will always cache values in the range -128 to 127" [Src: JDK 25, java.lang.Integer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Integer.java), and a cached box would be shared, not retained.
3. **Redesign component by component.** `long id`; `long priceMinor`, the price times 10 to the power of the currency's fraction digits, which `Currency.getDefaultFractionDigits` gives (2 for the euro, 0 for the yen, -1 for pseudo-currencies, which the table leaves out) [Src: JDK 25, java.util.Currency](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Currency.java); `short currency`, an index into `CurrencyTable`, one shared sorted list of the JDK's currencies; `long epochSecond` in UTC; `int[] tiers`.
4. **Keep the behavior.** Accessors rebuild the original types (`price()` divides the minor units back, `timestamp()` calls `LocalDateTime.ofEpochSecond`, `tiers()` returns a fresh unmodifiable list), so callers do not change. `equals` and `hashCode` compare the array's contents with `Arrays.equals` and `Arrays.hashCode`, because a field of array type would otherwise compare by identity ([02 §6](02-java-equality-immutability-records.md#6-records), [Q02.19](02-java-equality-immutability-records.md#q02-19)). Conversion refuses what it cannot hold exactly: a price whose minor units do not divide back to the same `double`, and a timestamp with nanoseconds.
5. **Predict, then assert.** [§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)'s rules predict 80 of 256 bytes (31%) by default and 64 of 200 (32%) with compact headers; the measurements matched, so the 40% bound holds in both modes with a margin and still fails if, say, the timestamp went back to being an object.

```java
package dev.interview.jvm.m08.ex2;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import java.util.stream.Stream;

// The memory an object graph costs: the root's shallow size, and its retained size, the sum of every object
// reachable from the root that is not shared with the rest of the program. Each object counts once, however many
// references lead to it. The walk stops at Class objects and at whatever `shared` accepts (interned strings,
// cached boxes), because dropping the entry would not free them. Sizes come from the `sizer` strategy, in practice
// Instrumentation.getObjectSize; reading JDK classes' private fields needs --add-opens for their packages.
public record Footprint(long shallowBytes, long retainedBytes, List<Part> parts) {

    // One object of the graph: its class, its array length (-1 for a non-array) and its shallow size.
    public record Part(Class<?> type, int arrayLength, long bytes) {}

    public static Footprint of(Object root, Predicate<Object> shared, ToLongFunction<Object> sizer) {
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Object> pending = new ArrayDeque<>(List.of(root));
        List<Part> parts = new ArrayList<>();
        while (!pending.isEmpty()) {
            Object current = pending.pop();
            if (seen.add(current) && !(current instanceof Class<?>) && !shared.test(current)) {
                parts.add(new Part(current.getClass(), arrayLength(current), sizer.applyAsLong(current)));
                referents(current).forEach(pending::push);
            }
        }
        long retained = parts.stream().mapToLong(Part::bytes).sum();
        return new Footprint(parts.getFirst().bytes(), retained, List.copyOf(parts));
    }

    private static int arrayLength(Object object) {
        return object.getClass().isArray() ? Array.getLength(object) : -1;
    }

    private static Stream<Object> referents(Object object) {
        Class<?> type = object.getClass();
        if (type.isArray()) {
            return type.getComponentType().isPrimitive() ? Stream.empty() : elements((Object[]) object);
        }
        return referenceFields(type).map(field -> read(field, object)).filter(value -> value != null);
    }

    private static Stream<Object> elements(Object[] array) {
        return Stream.of(array).filter(element -> element != null);
    }

    // Instance fields of reference type, declared by the class or any superclass.
    static Stream<Field> referenceFields(Class<?> type) {
        return instanceFields(type).filter(field -> !field.getType().isPrimitive());
    }

    static Stream<Field> instanceFields(Class<?> type) {
        return Stream.<Class<?>>iterate(type, current -> current != null, Class::getSuperclass)
                .flatMap(current -> Stream.of(current.getDeclaredFields()))
                .filter(field -> !Modifier.isStatic(field.getModifiers()));
    }

    private static Object read(Field field, Object owner) {
        try {
            field.setAccessible(true);
            return field.get(owner);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("cannot read " + field, e);
        }
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/ex2/Footprint.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex2/Footprint.java)</sub>

```java
package dev.interview.jvm.m08.ex2;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

// The redesign of PriceEntry: one object with primitive fields and one int[], instead of a record whose five
// references lead to eight more objects. Its public behavior is PriceEntry's: the same accessor values, equality
// that agrees with PriceEntry's, and a lossless round trip. Timestamps are whole seconds in UTC and prices have at
// most the currency's fraction digits; anything else is rejected instead of being rounded.
public final class CompactPriceEntry {

    private final long id;
    private final long priceMinor;
    private final long epochSecond;
    private final short currency;
    private final int[] tiers;

    private CompactPriceEntry(long id, long priceMinor, short currency, long epochSecond, int[] tiers) {
        this.id = id;
        this.priceMinor = priceMinor;
        this.currency = currency;
        this.epochSecond = epochSecond;
        this.tiers = tiers;
    }

    public static CompactPriceEntry from(PriceEntry entry) {
        short currency = CurrencyTable.indexOf(entry.currency());
        return new CompactPriceEntry(
                entry.id(),
                toMinorUnits(entry.price(), currency),
                currency,
                toEpochSecond(entry.timestamp()),
                toIntArray(entry.tiers()));
    }

    public PriceEntry toPriceEntry() {
        return new PriceEntry(id, price(), currency(), timestamp(), tiers());
    }

    public long id() {
        return id;
    }

    public double price() {
        return (double) priceMinor / CurrencyTable.minorUnitsPerMajor(currency);
    }

    public long priceMinor() {
        return priceMinor;
    }

    public String currency() {
        return CurrencyTable.code(currency);
    }

    public LocalDateTime timestamp() {
        return LocalDateTime.ofEpochSecond(epochSecond, 0, ZoneOffset.UTC);
    }

    // A fresh list each time: handing out the array itself would let a caller change a cached entry.
    public List<Integer> tiers() {
        return Arrays.stream(tiers).boxed().toList();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof CompactPriceEntry that
                && id == that.id
                && priceMinor == that.priceMinor
                && currency == that.currency
                && epochSecond == that.epochSecond
                && Arrays.equals(tiers, that.tiers);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, priceMinor, currency, epochSecond, Arrays.hashCode(tiers));
    }

    @Override
    public String toString() {
        return "CompactPriceEntry[id=%d, price=%s %s, timestamp=%s, tiers=%s]"
                .formatted(id, price(), currency(), timestamp(), Arrays.toString(tiers));
    }

    // Exact or rejected: 12.34 EUR becomes 1234, while 12.345 EUR, which has no exact minor-unit value, fails.
    private static long toMinorUnits(double price, short currency) {
        long perMajor = CurrencyTable.minorUnitsPerMajor(currency);
        long minor = Math.round(price * perMajor);
        if ((double) minor / perMajor != price) {
            throw new IllegalArgumentException(
                    "price " + price + " has more fraction digits than " + CurrencyTable.code(currency) + " allows");
        }
        return minor;
    }

    // A plain loop, so a cache refresh allocates the entry and this array and nothing else (CacheEntrySizeTest
    // measures exactly one entry's retained size per refresh).
    private static int[] toIntArray(List<Integer> values) {
        int[] array = new int[values.size()];
        for (int i = 0; i < array.length; i++) {
            array[i] = values.get(i);
        }
        return array;
    }

    private static long toEpochSecond(LocalDateTime timestamp) {
        if (timestamp.getNano() != 0) {
            throw new IllegalArgumentException("timestamp " + timestamp + " is not a whole second");
        }
        return timestamp.toEpochSecond(ZoneOffset.UTC);
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/ex2/CompactPriceEntry.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex2/CompactPriceEntry.java)</sub>

`CurrencyTable` keeps the sorted list and an index map, and returns interned codes, so `currency()` hands back the same `String` object as the literal ([CurrencyTable.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex2/CurrencyTable.java)). The child JVM's probe builds the sample entry and prints both footprints ([FootprintProbe.java](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/FootprintProbe.java)).

**Where the bytes go.** Every row below is a size measured with `Instrumentation.getObjectSize` in the lab, and each equals what `ObjectLayout` predicts from the class's instance fields: a 12-byte header by default or 8 with compact headers, the fields, an array's 4-byte length, and padding to 8 [Lab: CacheEntrySizeTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/CacheEntrySizeTest.java). The fields of the JDK classes are those declared at `jdk-25-ga` [Src: JDK 25, java.time.LocalDateTime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/time/LocalDateTime.java) [Src: JDK 25, java.time.LocalDate](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/time/LocalDate.java) [Src: JDK 25, java.time.LocalTime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/time/LocalTime.java) [Src: JDK 25, java.util.ImmutableCollections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/ImmutableCollections.java).

| Object (HotSpot, 64-bit, JDK 25.0.5.1) | Fields after the header | Default | Compact headers |
|---|---|---|---|
| `PriceEntry` (record) | 5 references (20) | 32 | 32 |
| `Long` | `long` (8) | 24 | 16 |
| `Double` | `double` (8) | 24 | 16 |
| `LocalDateTime` | 2 references (8) | 24 | 16 |
| `LocalDate` | `int`, 2 × `short` (8) | 24 | 16 |
| `LocalTime` | 3 × `byte`, `int` (7) | 24 | 16 |
| `ImmutableCollections.ListN` (from `List.copyOf`) | reference, `boolean` (5) | 24 | 16 |
| `Object[3]` | length (4), 3 references (12) | 32 | 24 |
| 3 × `Integer` | `int` (4) each | 48 | 48 |
| `"EUR"` (interned literal, shared) | not retained | 0 | 0 |
| **`PriceEntry` retained** | 11 objects | **256** | **200** |
| `CompactPriceEntry` | 3 × `long`, `short`, reference (30) | 48 | 40 |
| `int[3]` | length (4), 3 × `int` (12) | 32 | 24 |
| **`CompactPriceEntry` retained** | 2 objects | **80** | **64** |

Read it row by row and the saving explains itself. Nine of the eleven objects disappear, and with them nine headers and nine paddings: a `Long` costs a 4-byte reference plus a 24-byte object to carry 8 bytes of data, while the `long` field costs those 8 bytes and nothing else. The timestamp alone was three objects (72 bytes by default) for what one `long` holds. The tiers were a list object, an array and three boxes (104 bytes) for 12 bytes of `int`s, now one 32-byte `int[]`. The currency costs a 2-byte `short` instead of a 4-byte reference, which in this entry the padding absorbs (30 bytes of fields pad to 48 either way). Two traps show in the same table. The *shallow* size grew, from 32 to 48 bytes, because primitives live inside the object while references point out of it: a heap histogram sorted by shallow size would call the redesign a regression, which is why the criterion is about retained size. And compact headers shrink both designs but leave the `Integer`s at 16 bytes, because 8 + 4 pads back to 16 ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)); turning the flag on alone saves 56 bytes per entry (256 → 200), the redesign 176 (256 → 80), both together 192 (256 → 64) [Lab: CacheEntrySizeTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/CacheEntrySizeTest.java).

**What escape analysis removes, and what it cannot.** Escape analysis removes allocations that never leave C2-compiled code ([§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement)). The compact entry creates such temporaries on purpose: `timestamp()` builds a `LocalDateTime`, a `LocalDate` and a `LocalTime` on every call. In the lab, a hot loop that reads `entry.timestamp().getHour()` allocated 0 bytes per iteration with C2's defaults and 72 with `-XX:-DoEscapeAnalysis`, the three 24-byte objects of the table [Lab: CacheEntrySizeTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/CacheEntrySizeTest.java), so rebuilding the original types in accessors is cheap on hot paths that only read them, once they are compiled and inlined. What it can never remove is the entry itself. A cache stores its entries in a structure that outlives the method, which is the `GlobalEscape` case ([§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement)): in the lab, a refresh loop that converts a `PriceEntry` and stores the result in a static array allocated, per iteration, at least the entry's 80 retained bytes, with escape analysis on [Lab: CacheEntrySizeTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/CacheEntrySizeTest.java). The same holds for the original design: the `Long`, the `Double` and the time objects are stored in the record, so they escape with it. Escape analysis removes a whole allocation or nothing, and it never changes the layout of an object that stays on the heap; only the class design does.

**How each criterion is met** [Lab: FootprintTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/FootprintTest.java) [Lab: CompactPriceEntryTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/CompactPriceEntryTest.java) [Lab: CacheEntrySizeTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/CacheEntrySizeTest.java).
- (1) `Ex08.2 · (1) Footprint counts each reachable object once and reports shallow and retained size`: in-process, with a fake sizer (100 bytes for the root, 10 for anything else), a `Leaf` reached through two fields and an array slot counts once, null fields and slots cost nothing, and the result is 100 shallow and 130 retained. `Ex08.2 · (1) Footprint stops at shared constants and at Class objects`: a shared string and a `Class` field are not in the parts. `Ex08.2 · (1) Footprint reports shallow and retained size of an entry graph in both header modes`: in the child JVMs, `PriceEntry` is 32 shallow and 256 retained (200 with compact headers), over 11 objects and without the shared `String`, and `CompactPriceEntry` is 48 and 80 (40 and 64).
- (2) `Ex08.2 · (2) the accessors return PriceEntry's values and the round trip is lossless`: id, price `1234.5`, minor units `123_450`, the same `"EUR"` object, the timestamp and the tiers come back, and `toPriceEntry()` equals the original. `Ex08.2 · (2) minor units follow the currency: 0 fraction digits for JPY, 3 for KWD`: 1,500 yen is 1,500 minor units and 12.345 dinars 12,345, both round-tripping. `Ex08.2 · (2) equality and hash codes agree with PriceEntry's`: entries built from equal `PriceEntry`s are equal with equal hash codes, and a different tier list or price makes them unequal. `Ex08.2 · (2) a caller cannot change a cached entry through tiers()`: the returned list throws `UnsupportedOperationException` on `set`. `Ex08.2 · (2) values the compact form cannot hold exactly are rejected, not rounded`: `price 12.345 has more fraction digits than EUR allows`, `timestamp 2026-12-06T10:15:30.000000001 is not a whole second`, `unknown currency ABC`, each an `IllegalArgumentException`.
- (3) `Ex08.2 · (3) CompactPriceEntry retains at most 40% of PriceEntry's bytes under both header modes`: 80 of 256 and 64 of 200, asserted in integer arithmetic (`after × 100 ≤ before × 40`).
- (4) `Ex08.2 · (4) every object of both graphs has the size §2's rules predict: header, fields, padding`: for each of the 13 objects measured in each mode, the test reads the class's instance fields (superclasses included) by reflection, maps them to `FieldType`s and checks the measured size against `ObjectLayout.DEFAULT` or `ObjectLayout.COMPACT_HEADERS`; arrays against `arraySize`. `Ex08.2 · (4) escape analysis removes the accessor's temporary LocalDateTime but never a stored entry`: below 24 bytes per iteration with defaults and at least 72 without escape analysis for the accessor loop, and at least the measured 80 retained bytes per stored entry. These are JIT effects, so the bounds are wide (STYLE-GUIDE §7.5); the task's runs measured exactly 0, 72 and 80.

**Alternative approach:** a *columnar* cache. Instead of one object per entry, keep parallel arrays, `long[] ids`, `long[] prices`, `short[] currencies`, `long[] seconds`, plus every entry's tiers in one shared `int[]` with an `int[]` of offsets, and give out a lightweight view (an index) instead of an entry object. By [§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)'s rules, an entry then costs only its elements, 8 + 8 + 2 + 8 bytes, 4 bytes of offset and 4 per tier, with no header and no padding per entry, because a primitive array stores its elements back to back [Lab: ObjectSizesTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/s02/ObjectSizesTest.java). A second alternative moves the data off the heap with the FFM API's memory segments ([§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)), which removes it from garbage collection altogether. **Trade-offs:** the object-per-entry design keeps the code ordinary: entries can be put in any map, passed around, compared and replaced one at a time, and the garbage collector frees an evicted entry. The columnar layout saves the remaining header and padding per entry but deletion, resizing and concurrent updates become your code, and every reader must go through index arithmetic; it pays only when the entry count is large and the shape is fixed. Off-heap storage also removes the data from the GC's work, at the price of manual lifetime management (arenas) and of serializing values in and out. Choose the compact class first, and measure again before going further.

**Interviewer follow-ups.**
- *The cache holds ten million entries. What does the redesign save?* By the table, (256 − 80) × 10,000,000 bytes, about 1.76 GB of live data at default settings, before counting the map's own nodes and keys ([04 §10](04-java-collections-internals.md#10-choosing-a-collection-complexity-memory-and-workload) does that arithmetic for `HashMap`). Less live data also means fewer and shorter collections ([09 § 2](09-jvm-garbage-collection.md#2-generations-the-generational-hypothesis-young-and-old-minor-major-and-full-collections)). Say "about" and "by the measured sizes on this JVM": the sizes are HotSpot's, not the JVMS's ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers)).
- *Why not just turn on `-XX:+UseCompactObjectHeaders`?* Do both, but know what each buys: in the lab the flag alone takes the entry from 256 to 200 bytes, the redesign alone to 80, both to 64 [Lab: CacheEntrySizeTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/CacheEntrySizeTest.java). The flag shrinks every header but cannot remove an object or a box, and it is off by default in Java 25 [Doc: JEP 519](https://openjdk.org/jeps/519), so it needs a canary rollout of its own.
- *Why a `long` of minor units and not a `double`, or a `BigDecimal`?* Size is not the reason against `double`: both take 8 bytes. A binary `double` cannot hold most decimal fractions exactly, so sums of prices drift ([01 §2](01-java-oop-fundamentals.md#2-primitive-types-conversions-and-overflow): `0.1 + 0.2` prints `0.30000000000000004`), while an integer count of cents is exact for the currency's precision; the conversion in this solution refuses any price it cannot represent exactly instead of rounding silently. A `BigDecimal` is exact too, but it is a reference to another object per entry, which is the cost this exercise removes.
- *How do you show the saving in production?* Compare class histograms (`jcmd <pid> GC.class_histogram`) before and after the change: the instance counts of `java.lang.Long`, `java.lang.Double`, `java.time.LocalDate`, `java.time.LocalTime` and `java.lang.Integer` should fall by about one per entry each, and the live heap after a full collection should fall by roughly the per-entry difference times the entry count ([§2](#2-object-layout-headers-compressed-pointers-and-compact-object-headers) Failure modes and operations). A heap dump's retained size of the cache object is the direct measure; reading heap dumps is [10 § 8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)'s.

**Tests:** [FootprintTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/FootprintTest.java), [CompactPriceEntryTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/CompactPriceEntryTest.java), [CacheEntrySizeTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/CacheEntrySizeTest.java), with the child-JVM probes [FootprintProbe](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/FootprintProbe.java) and [EntryAllocationProbe](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex2/EntryAllocationProbe.java).

</details>

<a id="ex08-3"></a>
### Exercise 08.3 · A property copier: reflection, then method handles

**Problem.** An order service turns API records into the JavaBeans that a legacy reporting library expects: `Order` becomes `OrderForm`, `Refund` becomes `RefundForm`, and a new pair arrives every sprint. Nobody wants a hand-written mapper per pair, so the team asks for one generic copier: for each component of the source record, call the target's public setter of the same name (`quantity` → `setQuantity`). Plugins loaded in their own class loaders ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks), [Ex08.1](#ex08-1)) will use the same copier for their own record and bean types. Write it twice, behind one interface. `ReflectiveCopier` is the obvious version: `Class.getRecordComponents` and `Method.invoke` ([§7](#7-reflection-methodhandles-and-their-cost)). `HandleCopier` does the lookups and checks once per pair of types, turns them into method handles, and caches the result without keeping a plugin's classes alive. The interface and a pair of types from the tests are given:

```java
package dev.interview.jvm.m08.ex3;

// Copies the components of a record into a new JavaBean: component `quantity` goes to the public setter
// `setQuantity`. Two strategies implement it: ReflectiveCopier (Method.invoke) and HandleCopier (method handles).
public interface PropertyCopier {

    <T> CopyResult<T> copy(Record source, Class<T> targetType);
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/ex3/PropertyCopier.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex3/PropertyCopier.java)</sub>

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/ex3/CopyFixtures.java
    // internalId has no setter in OrderForm, so it is skipped and reported.
    public record Order(
            String sku, int quantity, long amountMinor, String couponCode, boolean gift, String internalId) {}
```

`CopyResult` holds the new target and a `CopyReport`: the names of the components that were copied and of those that were skipped, both in declaration order ([CopyResult.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex3/CopyResult.java), [CopyReport.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex3/CopyReport.java)). `OrderForm` has a public no-argument constructor and the setters `setSku(String)`, `setQuantity(Integer)`, `setAmountMinor(long)`, `setCouponCode(CharSequence)` and `setGift(boolean)`, and no setter for `internalId` ([CopyFixtures.java](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex3/CopyFixtures.java)).

**Constraints.** JDK only: `java.lang.reflect` and `java.lang.invoke`, no framework, no bytecode generation. The copiers use only what any caller may use: public constructors and public methods of public classes. Neither calls `setAccessible`, and `HandleCopier` looks members up with `MethodHandles.publicLookup()`. A component is copied when the setter's parameter type is the component's type, or a reference type that accepts the boxed value (`int` into `Integer`, `Number` or `Object`; `String` into `CharSequence`); a reference component into a primitive setter (`Integer` into `int`) is refused, because a `null` cannot be unboxed. A target with no setter for a component is fine (the component is skipped); a setter that exists but cannot take the value is an error. Both copiers share the matching rules, so they cannot disagree on which pairs are valid.

**Acceptance criteria.**
- [ ] (1) `ReflectiveCopier` copies each component into the public setter of the same name, through `getRecordComponents` and `Method.invoke`: a value into its own type (`long`, `boolean`, `String`), a primitive into its wrapper (`int` into `Integer`) and a reference into a supertype (`String` into `CharSequence`); a `null` reference as `null`; a component with no setter is skipped and listed in the `CopyReport`.
- [ ] (2) `HandleCopier` builds, once per (source, target) pair, a plan of method handles: a constructor handle of type `()Object` and one step of type `(Object,Object)void` per copied component (accessor → setter, adapted with `asType`). Plans are cached in a `ClassValue`: the same pair returns the same plan object, and copying a plugin's types does not keep the plugin's loader reachable, while a `HashMap` keyed by the plugin's class does.
- [ ] (3) Both copiers give equal targets and equal reports on the same inputs, and when a setter throws, both let the setter's own exception reach the caller, not a wrapper.
- [ ] (4) A pair the copier cannot fill fails while the plan is built, before any target exists, with a `CopyPlanException` whose message names the members involved: a `String` component into an `Integer` setter (the message names the component and the setter), a boxed component into a primitive setter, an overloaded setter, a target with no public no-argument constructor.
- [ ] (5) The target class is initialized when the plan is built, not when it is loaded or when the copier is created ([§4](#4-class-loading-linking-and-initialization)'s initialization log shows the order), and a private setter is reported as skipped and never called.

<details><summary>Hint 1</summary>

Separate what depends only on the two *types* from what depends on the *values*. Which component goes to which setter, whether the setter can take the value and how to create the target are all decided by the two `Class` objects; only the reads and the setter calls need the source object. Put the first part in one place that both copiers call, and criteria (3) and (4) follow almost for free. For the handle version, ask what one copied property is as a function: it takes the target and the source and returns nothing. Which `MethodHandles` combinator feeds the result of one handle (the accessor) into an argument of another (the setter)?

</details>

<details><summary>Hint 2</summary>

A cache keyed by `Class` is where loader leaks come from ([§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)): a `static` or long-lived `Map<Class<?>, …>` in the host is a strong path to the plugin's class, and through it to its loader. `ClassValue` stores each value with the `Class` object itself. A pair of types needs two keys: what can you put inside a `ClassValue`'s value to add the second one? For (5), recall from [§4](#4-class-loading-linking-and-initialization) which operations initialize a class: does `getMethods()` or `unreflect` do it, and what does?

</details>

<details><summary>Worked solution</summary>

**Approach.** One matcher decides everything that depends on the types; two strategies (the Strategy pattern behind `PropertyCopier`) differ only in how they *call* what the matcher found. The reflective copier asks the matcher again on every copy and calls through `Method.invoke`, which is exactly the hot-path cost of [§7](#7-reflection-methodhandles-and-their-cost) and [Q08.24](#q08-24). The handle copier asks the matcher once per pair, turns each match into a handle of one erased type, and keeps the list in a `ClassValue`.

1. **Match by types, fail early.** `PropertyMatcher.match(sourceType, targetType)` initializes the target class, finds its public no-argument constructor with `getConstructor()`, and for each record component looks for a public instance method named `set` + the capitalized component name with one parameter among `getMethods()`, which returns public methods only, inherited ones included [Doc: Java 25 API, Class.getMethods](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#getMethods()) [Doc: Java 25 API, Class.getConstructor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#getConstructor(java.lang.Class...)). No candidate means "skip and report"; two candidates, an incompatible parameter type or no constructor mean `CopyPlanException`. A private setter is never a candidate, so nothing ever needs `setAccessible`.
2. **The compatibility rule in one line.** `MethodType.methodType(value).wrap()` turns a primitive into its wrapper and leaves reference types unchanged [Src: JDK 25, java.lang.invoke.MethodType](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/MethodType.java); the setter accepts the value when its parameter is the same type, or a reference type assignable from the wrapped type. This is stricter than what `asType` would allow: `asType` also unboxes a reference into a primitive "at runtime" [Src: JDK 25, java.lang.invoke.MethodHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/MethodHandle.java), which turns a `null` component into an exception in the middle of a copy. Refusing it at plan time is the design choice of the constraints.
3. **Initialize at plan time, on purpose.** Looking members up does not initialize a class: a handle from `unreflectConstructor` initializes the constructor's class only "if the returned method handle is invoked" [Src: JDK 25, java.lang.invoke.MethodHandles](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/MethodHandles.java). Left alone, the target's static initializer would run inside the first copy. The matcher calls `Class.forName(name, true, loader)`, one of the initialization triggers of [§4](#4-class-loading-linking-and-initialization) [Doc: Java 25 API, Class.forName](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Class.html#forName(java.lang.String,boolean,java.lang.ClassLoader)), so a failing initializer surfaces while the plan is built, where every other type problem surfaces too.
4. **One step per property.** `unreflect` of the record accessor gives `(S)C` and of the setter `(T,P)R`, with the receiver as the first parameter [Src: JDK 25, java.lang.invoke.MethodHandles](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/MethodHandles.java). `filterArguments(setter, 1, read)` makes a handle that runs `read` on argument 1 and passes the result to the setter, and requires the filter's return type to be "identical to the corresponding parameter type of the target" [Src: JDK 25, java.lang.invoke.MethodHandles](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/MethodHandles.java), so the accessor is first adapted from `(S)C` to `(S)P` with `asType` (boxing `int` to `Integer`, widening `String` to `CharSequence`). A final `asType` to `(Object,Object)void` casts both references and discards a fluent setter's return value ("if the return type T1 is marked as void, any returned value is discarded") [Src: JDK 25, java.lang.invoke.MethodHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/MethodHandle.java). Every step now has the same type, so a plan is a plain list, called with `invokeExact`; its descriptor is `(Ljava/lang/Object;Ljava/lang/Object;)V`, the form [§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions) reads in `javap` output.
5. **A two-key cache that belongs to the classes.** `ClassValue.get(type)` keeps its value in a map held by the `Class` object itself (`Class.classValueMap`, a `WeakHashMap` keyed by the `ClassValue`'s identity) [Src: JDK 25, java.lang.ClassValue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassValue.java) [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java). The copier keeps a `ClassValue` keyed by the target type whose value is another `ClassValue`, keyed by the source type, whose value is the plan. The copier holds only the outer `ClassValue`; each plan hangs off the source `Class`, so when the plugin's classes become unreachable the plan goes with them. A `ClassValue` computes once and associates "exactly one value" per class even under a race [Src: JDK 25, java.lang.ClassValue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ClassValue.java), and a `computeValue` that throws associates nothing, so a bad pair fails again on the next call instead of caching the failure.

The matcher, shared by both copiers:

```java
// Excerpt of labs/jvm/src/main/java/dev/interview/jvm/m08/ex3/PropertyMatcher.java
    static Matches match(Class<?> sourceType, Class<?> targetType) {
        initialize(targetType);
        Constructor<?> constructor = noArgConstructor(targetType);
        List<PropertyMatch> matched = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (RecordComponent component : sourceType.getRecordComponents()) {
            setterFor(component, targetType)
                    .ifPresentOrElse(
                            setter -> matched.add(new PropertyMatch(component, setter)),
                            () -> skipped.add(component.getName()));
        }
        List<String> copied = matched.stream().map(m -> m.component().getName()).toList();
        return new Matches(constructor, matched, new CopyReport(copied, skipped));
    }

    // Runs the target's static initializer now, while the plan is built, so a failing initializer surfaces here
    // and not inside the first copy. Looking up members and method handles does not initialize a class.
    private static void initialize(Class<?> targetType) {
        try {
            Class.forName(targetType.getName(), true, targetType.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    // An absent public setter is not an error (the component is skipped); an unusable one is.
    private static Optional<Method> setterFor(RecordComponent component, Class<?> targetType) {
        String name = "set" + Character.toUpperCase(component.getName().charAt(0))
                + component.getName().substring(1);
        List<Method> candidates = Arrays.stream(targetType.getMethods())
                .filter(m -> m.getName().equals(name) && isInstanceSetter(m))
                .toList();
        if (candidates.size() > 1) {
            throw new CopyPlanException("cannot copy %s: %s.%s is overloaded"
                    .formatted(describe(component), targetType.getSimpleName(), name));
        }
        return candidates.stream().findFirst().map(setter -> requireCompatible(component, setter));
    }

    // The same type, or a reference parameter that accepts the value once boxed (int into Integer, Number or
    // Object). A reference into a primitive is refused: a null component could not be unboxed.
    private static boolean accepts(Class<?> parameter, Class<?> value) {
        Class<?> boxed = MethodType.methodType(value).wrap().returnType();
        return parameter == value || (!parameter.isPrimitive() && parameter.isAssignableFrom(boxed));
    }
```

The reflective strategy calls the matcher on every copy and every member through `Method.invoke`; `PropertyCopyException.propagate` rethrows an unchecked exception as it is, rethrows an `Error`, and wraps only a checked exception ([PropertyCopyException.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex3/PropertyCopyException.java)):

```java
package dev.interview.jvm.m08.ex3;

import java.lang.reflect.InvocationTargetException;

// The first version: everything through core reflection, on every call. It matches the types again for each
// copy (each lookup returns fresh Method copies), calls each accessor and setter with Method.invoke (an Object[]
// of boxed arguments, an access check per call) and unwraps InvocationTargetException.
public final class ReflectiveCopier implements PropertyCopier {

    @Override
    public <T> CopyResult<T> copy(Record source, Class<T> targetType) {
        Matches matches = PropertyMatcher.match(source.getClass(), targetType);
        T target = targetType.cast(call(() -> matches.constructor().newInstance()));
        for (PropertyMatch match : matches.matched()) {
            Object value = call(() -> match.component().getAccessor().invoke(source));
            call(() -> match.setter().invoke(target, value));
        }
        return new CopyResult<>(target, matches.report());
    }

    // The target's own exception is the cause of InvocationTargetException; the caller gets it as it was thrown.
    private static Object call(ReflectiveCall call) {
        try {
            return call.run();
        } catch (InvocationTargetException e) {
            throw PropertyCopyException.propagate(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw PropertyCopyException.propagate(e);
        }
    }

    @FunctionalInterface
    private interface ReflectiveCall {
        Object run() throws ReflectiveOperationException;
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/ex3/ReflectiveCopier.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex3/ReflectiveCopier.java)</sub>

The handle strategy:

```java
package dev.interview.jvm.m08.ex3;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// The second version: the lookups, the access checks and the type adaptation happen once per (source, target)
// pair, when the plan is built; a copy is then a few invokeExact calls. Plans are cached in ClassValues, which
// store each value with the Class object it belongs to, so the cache does not keep a plugin's classes alive.
public final class HandleCopier implements PropertyCopier {

    // Minimal trust: only public members of public classes in exported packages, the same rule as for any caller.
    private static final MethodHandles.Lookup LOOKUP = MethodHandles.publicLookup();
    private static final MethodType FACTORY = MethodType.methodType(Object.class);
    private static final MethodType STEP = MethodType.methodType(void.class, Object.class, Object.class);

    // Outer key: the target type; inner key: the source type.
    private final ClassValue<ClassValue<CopyPlan>> plans = new ClassValue<>() {
        @Override
        protected ClassValue<CopyPlan> computeValue(Class<?> targetType) {
            return new ClassValue<>() {
                @Override
                protected CopyPlan computeValue(Class<?> sourceType) {
                    return build(sourceType, targetType);
                }
            };
        }
    };

    @Override
    public <T> CopyResult<T> copy(Record source, Class<T> targetType) {
        CopyPlan plan = plan(source.getClass(), targetType);
        return new CopyResult<>(targetType.cast(plan.apply(source)), plan.report());
    }

    public CopyPlan plan(Class<? extends Record> sourceType, Class<?> targetType) {
        return plans.get(targetType).get(sourceType);
    }

    private static CopyPlan build(Class<?> sourceType, Class<?> targetType) {
        Matches matches = PropertyMatcher.match(sourceType, targetType);
        try {
            MethodHandle factory =
                    LOOKUP.unreflectConstructor(matches.constructor()).asType(FACTORY);
            var steps = matches.matched().stream().map(HandleCopier::step).toList();
            return new CopyPlan(factory, steps, matches.report());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    // accessor (S)C, adapted to (S)P, feeds argument 1 of the setter (T,P)R; the result is erased to
    // (Object,Object)void, which casts the two references and drops any return value.
    private static MethodHandle step(PropertyMatch match) {
        try {
            MethodHandle accessor = LOOKUP.unreflect(match.component().getAccessor());
            MethodHandle setter = LOOKUP.unreflect(match.setter());
            Class<?> parameter = match.setter().getParameterTypes()[0];
            MethodHandle read = accessor.asType(accessor.type().changeReturnType(parameter));
            return MethodHandles.filterArguments(setter, 1, read).asType(STEP);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/ex3/HandleCopier.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex3/HandleCopier.java)</sub>

The plan itself is the list of handles and the call loop. Both calls have the exact erased types the handles were adapted to, so `invokeExact` matches ([§7](#7-reflection-methodhandles-and-their-cost)); the step call is an expression statement, so its return type is `void` [Doc: JLS 25 §15.12.3](https://docs.oracle.com/javase/specs/jls/se25/html/jls-15.html#jls-15.12.3):

```java
package dev.interview.jvm.m08.ex3;

import java.lang.invoke.MethodHandle;
import java.util.List;

// The compiled form of one (source, target) pair: a factory of type ()Object and one step of type
// (Object,Object)void per copied component, each "read the component, then call the setter".
public record CopyPlan(MethodHandle factory, List<MethodHandle> steps, CopyReport report) {

    public CopyPlan {
        steps = List.copyOf(steps);
    }

    // invokeExact with the erased types the handles were adapted to; a handle propagates the target's exceptions
    // unchanged.
    Object apply(Object source) {
        try {
            Object target = (Object) factory.invokeExact();
            for (MethodHandle step : steps) {
                step.invokeExact(target, source);
            }
            return target;
        } catch (Throwable failure) {
            throw PropertyCopyException.propagate(failure);
        }
    }
}
```
<sub>Source: [labs/jvm/src/main/java/dev/interview/jvm/m08/ex3/CopyPlan.java](../labs/jvm/src/main/java/dev/interview/jvm/m08/ex3/CopyPlan.java)</sub>

The leak test copies a plugin's `Point` into its `PointForm`, both compiled in memory and loaded by a fresh loader, in a helper that returns only a weak reference to the loader; the contrast test keeps the same plan in a `HashMap` keyed by the plugin's class:

```java
// Excerpt of labs/jvm/src/test/java/dev/interview/jvm/m08/ex3/HandleCopierTest.java
    @Test
    @DisplayName("Ex08.3 · (2) the plan cache does not keep a discarded plugin loader reachable")
    void cacheDoesNotPinPluginTypes() throws Exception {
        WeakReference<ClassLoader> loader = copyPluginPoint();

        assertThat(collectedWithinBound(loader)).isTrue();
    }

    @Test
    @DisplayName("Ex08.3 · (2) by contrast, a HashMap keyed by the plugin's class pins the loader until cleared")
    void hashMapCachePinsPluginTypes() throws Exception {
        Map<Class<?>, CopyPlan> mapCache = new HashMap<>();
        WeakReference<ClassLoader> loader = copyPluginPointInto(mapCache);

        assertThat(collectedWithinBound(loader)).isFalse();

        mapCache.clear();
        assertThat(collectedWithinBound(loader)).isTrue();
    }

    // Loads the plugin's types in a fresh loader, copies one record, checks the result, and returns only a weak
    // reference to the loader, so no local variable of the test method keeps the plugin reachable.
    private WeakReference<ClassLoader> copyPluginPoint() throws ReflectiveOperationException {
        ClassLoader loader =
                new InMemoryClassLoader("plugin", PLUGIN_TYPES, getClass().getClassLoader());
        Class<?> pointType = loader.loadClass("plugin.Point");
        Record point = (Record) pointType.getConstructor(int.class, int.class).newInstance(3, 4);

        Object form = copier.copy(point, loader.loadClass("plugin.PointForm")).target();

        assertThat(form).hasToString("3,4");
        return new WeakReference<>(loader, collected);
    }
```

**How each criterion is met** [Lab: ReflectiveCopierTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex3/ReflectiveCopierTest.java) [Lab: HandleCopierTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex3/HandleCopierTest.java) [Lab: CopierEquivalenceTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex3/CopierEquivalenceTest.java) [Lab: CopyPlanFailureTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex3/CopyPlanFailureTest.java).
- (1) `Ex08.3 · (1) components reach the setters of the same name, with boxing and supertypes`: `Order("SKU-42", 3, 12_999L, "WINTER", true, "internal-7")` becomes an `OrderForm` with those five values, the `int` 3 arriving as an `Integer` and the `String` as a `CharSequence`. `Ex08.3 · (1) a null reference is copied as null`: null `sku` and `couponCode` stay null. `Ex08.3 · (1) a component without a setter is skipped and reported, in component order`: `copied` is `[sku, quantity, amountMinor, couponCode, gift]` and `skipped` is `[internalId]`.
- (2) `Ex08.3 · (2) one plan per type pair: a constructor handle and one (Object,Object)void step per property`: a second `plan(Order.class, OrderForm.class)` returns the same object; the factory's type is `()Object`; each of the five steps has type `(Object,Object)void` and descriptor `(Ljava/lang/Object;Ljava/lang/Object;)V`. `Ex08.3 · (2) the plan cache does not keep a discarded plugin loader reachable`: after the copy, with the copier still alive and its cache holding the plugin's plan, twenty bounded `System.gc()` calls clear the weak reference to the plugin's loader. `Ex08.3 · (2) by contrast, a HashMap keyed by the plugin's class pins the loader until cleared`: the same plan stored in a `HashMap<Class<?>, CopyPlan>` keeps the loader reachable, and `clear()` releases it, which shows that the first test can detect a pinned loader. Both collection checks passed in each of the four runs of this task (three targeted, one full build).
- (3) `Ex08.3 · (3) both copiers produce equal targets and equal reports`, for three orders (ordinary values; nulls with `0` and `Long.MIN_VALUE`; empty strings with `Integer.MAX_VALUE` and `Long.MAX_VALUE`): the targets are equal field by field (AssertJ's recursive comparison) and the reports are equal records. `Ex08.3 · (3) a setter's exception reaches the caller unwrapped, the same from both copiers`: copying `Count(0)` into `CountForm`, whose setter rejects non-positive counts, throws exactly `IllegalArgumentException: count must be positive: 0` from both; the reflective copier unwraps it from `InvocationTargetException`, the handle copier never wraps it [Doc: Java 25 API, MethodHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/MethodHandle.html).
- (4) `Ex08.3 · (4) a String component into an Integer setter fails when the plan is built, naming both members`: `plan(TextQuantity.class, OrderForm.class)`, with no `TextQuantity` instance in existence, throws `cannot copy TextQuantity.quantity (java.lang.String) into OrderForm.setQuantity(java.lang.Integer)`. `Ex08.3 · (4) both copiers reject the mismatch before creating the target`: `copy` with an instance fails the same way from both. `Ex08.3 · (4) a boxed component into a primitive setter is rejected at plan time, not left to a null`: `cannot copy BoxedCount.count (java.lang.Integer) into CountForm.setCount(int)` from both. `Ex08.3 · (4) an overloaded setter or a missing no-arg constructor is rejected at plan time`: `cannot copy Count.count: OverloadedForm.setCount is overloaded` and `NoDefaultConstructorForm has no public no-arg constructor` from both.
- (5) `Ex08.3 · (5) the target class is initialized when the plan is built, not when it is loaded`: `forms.AuditForm`, compiled in memory with a static initializer and a constructor that write to `InitLog`, is loaded with `loadClass` (which does not initialize, [§4](#4-class-loading-linking-and-initialization)) and a new copier is created: the log is empty. After `plan(Credentials.class, formType)` it is `[AuditForm.<clinit>]`, and only the copy adds `AuditForm.<init>`. `Ex08.3 · (5) a private setter is reported as skipped and never called`: for both copiers, `Credentials("ana", "s3cret")` into `CredentialsForm`, whose `setSecret` is private, copies `user`, leaves `secret` null and reports `skipped` `[secret]`.

**Alternative approach:** generate the copier at build time. An annotation processor such as MapStruct writes a plain Java class per mapping, with "plain Java method invocations … i.e. no reflection is involved" [Src: MapStruct 1.6.3, readme](https://github.com/mapstruct/mapstruct/blob/1.6.3/readme.md); in this guide's own code a mapper then exposes `Mapper INSTANCE = Mappers.getMapper(Mapper.class)` (STYLE-GUIDE §7.1). A second alternative stays at run time but goes one step further than handles: generate a hidden class per pair with the Class-File API and `defineHiddenClass` ([§7](#7-reflection-methodhandles-and-their-cost)'s `HiddenClassFactory`), the route of serializers that need a real class per type. **Trade-offs:** build-time generation moves every error of criterion (4) to compile time and the code is readable and debuggable like any other; the price is that it needs the types at build time, so it cannot serve plugins loaded at run time, the case `HandleCopier` is built for. Method handles keep the program generic and pay the lookup and checks once per pair; the JIT can fold a handle held in a `static final` field [Doc: JEP 416](https://openjdk.org/jeps/416), but a handle read from a cache is not such a constant, so a copy through `HandleCopier` still costs one indirect call per property, which only a measurement ([10 § 4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)) can price for your workload. A hidden class per pair turns each copy into direct calls, at the cost of generating bytecode and of one class per pair in Metaspace ([§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)). Inside `HandleCopier`, the nested `ClassValue` has one limit worth knowing: the plan hangs off the *source* class and refers to the *target* class through its handles, so if a host-owned record is copied into a plugin's bean, the host's `Class` keeps the plugin's bean class, and its loader, reachable until the host class itself goes. The `WeakHashMap` behind each class's values does not help here: its values are held strongly, and a value that refers, even indirectly, to its own key keeps that key from being discarded [Src: JDK 25, java.util.WeakHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/WeakHashMap.java); a cache for mixed pairs should be keyed so that the value lives with the class whose lifetime is shorter, or be cleared with `ClassValue.remove` when a plugin is unloaded.

**Interviewer follow-ups.**
- *Why does the reflective copier not just cache its `Method` objects too?* It could, and it then becomes the middle column of [§7](#7-reflection-methodhandles-and-their-cost)'s table: the lookup cost disappears, but `Method.invoke` still takes an `Object[]`, boxes every primitive and checks access per call [Src: JDK 25, java.lang.reflect.Method](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/reflect/Method.java). Keeping the first version uncached is deliberate here: it is the shape of the incident in [Q08.24](#q08-24), with `getMethods()` returning a fresh copy of every public `Method` on each copy [Src: JDK 25, java.lang.Class](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Class.java).
- *How do you make it map nested records, lists or renamed properties?* Keep the matcher as the single place of policy and add strategies to it: a `@CopyAs("couponCode")` annotation read from the record component (`RecordComponent.getAnnotation`), a converter registry keyed by (component type, parameter type) whose converters become one more `filterArguments` stage in the step, and recursion for a component whose type is itself a record. Each addition is still decided once per pair, so the copy path does not grow.
- *A target class's static initializer fails. What does the caller see, and when?* With this design, the first `plan` or `copy` for that target throws `ExceptionInInitializerError` from the matcher's `Class.forName`, and every later attempt throws `NoClassDefFoundError`, because the class stays in the erroneous state [Doc: JLS 25 §12.4.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.4.2) ([§4](#4-class-loading-linking-and-initialization), [Q08.10](#q08-10)). The `ClassValue` caches nothing for that pair, since `computeValue` threw. A host that must survive such a plugin catches `LinkageError` at the plugin boundary, as [Ex08.1](#ex08-1) does.
- *Could the copier use `MethodHandles.lookup()` or `privateLookupIn` and reach private setters?* `privateLookupIn(target, lookup())` would give private access to every class in the copier's own module, which for a class-path application is every class on the class path [Doc: Java 25 API, MethodHandles.privateLookupIn](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/MethodHandles.html#privateLookupIn(java.lang.Class,java.lang.invoke.MethodHandles.Lookup)), so the copier would quietly bypass the bean's own decision to keep a setter private. `publicLookup()` is trusted minimally: it "can only be used to create method handles to public members of public classes in packages that are exported unconditionally" [Src: JDK 25, java.lang.invoke.MethodHandles](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/MethodHandles.java). **Security:** a generic copier is called with types chosen far away from it; least privilege keeps it from becoming a way around encapsulation, which is the [§7](#7-reflection-methodhandles-and-their-cost) rule of treating a private `Lookup` as a capability.

**Tests:** [ReflectiveCopierTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex3/ReflectiveCopierTest.java), [HandleCopierTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex3/HandleCopierTest.java), [CopierEquivalenceTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex3/CopierEquivalenceTest.java), [CopyPlanFailureTest](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex3/CopyPlanFailureTest.java), with the fixtures [CopyFixtures](../labs/jvm/src/test/java/dev/interview/jvm/m08/ex3/CopyFixtures.java).

</details>

## Check your understanding
**Explain it back.**
1. To an SRE whose service is killed by the container while the heap graph shows 900 MB used: which memory areas a JVM process has besides the heap, which ones are per thread, which flag bounds each one (and which have none by default), and why `-Xmx` set just below the container limit is not a memory budget.
2. To a teammate who wants to turn on compact object headers "to halve the cache's memory" and to pool small objects "because allocation is expensive": what an object header holds, why the saving per object is 0 or 8 bytes and never 4, where compressed oops stop, what a TLAB allocation costs, and why escape analysis is not something to design around.
3. To a colleague who writes lazy singletons with `volatile` and double-checked locking: which actions initialize a class and which do not, what the JVM guarantees while a class is being initialized, why the holder idiom needs no `volatile`, and how two static initializers can hang start-up without a single `BLOCKED` thread in the dump.
4. To a platform engineer whose application server fails with `OutOfMemoryError: Metaspace` after the tenth hot redeploy: how parent delegation works, why a class's identity includes its loader, what has to become unreachable before a class can be unloaded, the usual holders of an old loader, and the `jcmd` output and heap-dump path that prove which one it is.
5. To a library maintainer who changed `Prices.total()` from `int` to `long` and broke a service that was not rebuilt: what the constant pool and a method descriptor record, which invoke instruction each kind of call compiles to, when a symbolic reference is resolved, and why the failure is a `NoSuchMethodError` at the first call rather than a compile error.
6. To a reviewer who believes "reflection is slow and native code is fast": where reflection really spends its time and what a cached `Method` or a `static final` `MethodHandle` changes, what every JNI call pays to cross the boundary, what the FFM API checks and what it cannot, and why a native crash cannot be caught.

**Flashcards.**

<details><summary>The heap is capped with <code>-Xmx2g</code>. Is that the most memory the JVM process can use?</summary>

No: `-Xmx` bounds only the heap; Metaspace (unlimited by default), the code cache, one stack per platform thread, direct buffers and native libraries come on top ([Q08.04](#q08-04)).

</details>

<details><summary>A class has an <code>int</code> field. Where is that <code>int</code> stored?</summary>

Inside its object, on the heap: whether a variable is a local or a field decides where it lives, not whether it is a primitive ([Q08.02](#q08-02)).

</details>

<details><summary>How many bytes does <code>new Object()</code> take on 64-bit HotSpot 25, by default and with <code>-XX:+UseCompactObjectHeaders</code>?</summary>

16 by default (a 12-byte header padded to 16), 8 with compact headers ([Q08.06](#q08-06)).

</details>

<details><summary>A cache runs with <code>-Xmx31g</code>. What changes if you raise it to <code>-Xmx32g</code>?</summary>

HotSpot turns compressed oops off, so every reference grows from 4 to 8 bytes, and a reference-heavy heap can hold less than before ([Q08.07](#q08-07)).

</details>

<details><summary>Does HotSpot allocate an object that never escapes its method on the stack?</summary>

No: C2 may remove the allocation and keep the fields as scalar values, only in compiled code after warm-up; otherwise the object is allocated on the heap ([Q08.09](#q08-09)).

</details>

<details><summary>Does <code>Class.forName("com.acme.Config", false, loader)</code> run <code>Config</code>'s static block?</summary>

No: `false` loads without initializing; the one-argument `Class.forName` does initialize ([Q08.11](#q08-11)).

</details>

<details><summary>Two loaders define a class from the same bytes. Is <code>a == b</code>, and does a cast from one to the other work?</summary>

No and no: a class is its name plus its defining loader, so they are two classes and the cast throws `ClassCastException` ([Q08.16](#q08-16)).

</details>

<details><summary>When can the classes of an undeployed plugin be unloaded?</summary>

Only when their defining class loader is unreachable: any leftover object, class or thread that leads to it keeps every class it defined ([Q08.18](#q08-18)).

</details>

<details><summary>A library changes a method's return type from <code>int</code> to <code>long</code>. What happens to a caller compiled against the old JAR?</summary>

It throws `NoSuchMethodError` the first time the call runs, because its method reference includes the old descriptor `()I` ([§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)).

</details>

<details><summary>A JNI call crashes the JVM inside <code>try { … } catch (Throwable t) { … } finally { … }</code>. Which block runs?</summary>

Neither: a native crash ends the process and is not a `Throwable`; only process isolation contains it ([§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)).

</details>

## Connections
- **Builds on:** [01. OOP fundamentals § 1. How Java runs](01-java-oop-fundamentals.md#1-how-java-runs), because the class file, its version and the JVM that runs it are the starting point of [§4](#4-class-loading-linking-and-initialization) and [§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions); [§ 4. Classes, objects, references and pass-by-value](01-java-oop-fundamentals.md#4-classes-objects-references-and-pass-by-value), whose references and objects [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory) places in frames and on the heap; [§ 5. Constructors and initialization order](01-java-oop-fundamentals.md#5-constructors-and-initialization-order), the order of static and instance initializers inside a class, where [§4](#4-class-loading-linking-and-initialization) adds when the JVM runs them; [§ 8. Polymorphism](01-java-oop-fundamentals.md#8-polymorphism-overloading-overriding-and-dispatch), the method selection that [§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions)'s `invokevirtual` and `invokeinterface` perform; [§ 10. `static`, `final` and constants](01-java-oop-fundamentals.md#10-static-final-and-constants), the constant variables that [§4](#4-class-loading-linking-and-initialization) shows copied into callers; [03. Generics, Q03.14](03-java-generics.md#q03-14), the `Signature` attribute that the class files of [§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions) and the reflection of [§7](#7-reflection-methodhandles-and-their-cost) carry for erased types; [05. Lambdas, streams and `Optional` § 2. How lambdas compile and capture](05-java-lambdas-streams-optional.md#2-how-lambdas-compile-and-capture-invokedynamic-and-effectively-final), the best-known `invokedynamic` call site and hidden class, explained in general in [§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions) and [§7](#7-reflection-methodhandles-and-their-cost); [06. Exceptions, strings and I/O § 4. The JVM's errors](06-java-exceptions-strings-io.md#4-custom-exceptions-the-cost-of-stack-traces-and-the-jvms-errors), which owns `ExceptionInInitializerError`, `NoClassDefFoundError` and the `OutOfMemoryError` kinds that [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), [§4](#4-class-loading-linking-and-initialization) and [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks) trace to an area or a phase; [07. Modern language features § 7. The module system](07-java-modern-language-features.md#7-the-module-system-jpms), whose `exports`, `opens` and layers decide what [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s loaders and [§7](#7-reflection-methodhandles-and-their-cost)'s `setAccessible` may reach.
- **Read next:** [09. JVM garbage collection](09-jvm-garbage-collection.md), because it starts from [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)'s GC roots and explains how collectors trace from them, the heap's generations, the reference types that weaken a link, and the `Metadata GC Threshold` collections of [Q08.18](#q08-18); [10. JVM performance and troubleshooting](10-jvm-performance-and-troubleshooting.md), which diagnoses what this module describes: native memory tracking and container RSS for [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)'s areas, the JIT tiers behind [§3](#3-allocation-tlabs-escape-analysis-and-scalar-replacement)'s escape analysis, the path from a GC root to a leaked loader in a heap dump, and the benchmarks that measure [§6](#6-bytecode-basics-javap-the-constant-pool-and-the-invoke-instructions) to [§8](#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)'s call costs.
- **Uses these ideas later:** [11. Threads and the JMM](11-concurrency-threads-and-jmm.md) (the per-thread stacks of [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), the visibility that class initialization gives the holder idiom of [Q08.12](#q08-12), and the `ThreadLocal` values that pin a plugin loader in [Q08.18](#q08-18)); [13. Executors and `CompletableFuture`](13-concurrency-executors-and-completablefuture.md) (choosing the executor whose threads carry the right context loader, the fix of [Q08.19](#q08-19)); [14. Virtual threads](14-concurrency-virtual-threads.md) (stacks kept on the heap instead of [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory)'s fixed per-thread reservation); [15. Spring IoC and bean lifecycle](15-spring-ioc-and-bean-lifecycle.md) (bean classes found, loaded and instantiated through [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s loaders and [§7](#7-reflection-methodhandles-and-their-cost)'s reflection); [16. Spring AOP and proxies](16-spring-aop-and-proxies.md) (JDK dynamic proxies and generated subclasses, classes defined at run time as in [§7](#7-reflection-methodhandles-and-their-cost)); [21. Boot Actuator and operations](21-spring-boot-actuator-and-operations.md) (start-up time, where loading and linking done ahead of time shortens [§4](#4-class-loading-linking-and-initialization)'s work); [22. JDBC and connection pooling](22-jdbc-and-connection-pooling.md) (`DriverManager`, which still loads drivers with an initializing `Class.forName`, and the driver deregistration that [Q08.18](#q08-18) needs on undeploy); [48. Build with Maven and Gradle](48-build-maven-and-gradle.md) (dependency mediation and duplicate-class checks that prevent [§5](#5-class-loaders-delegation-identity-custom-loaders-and-leaks)'s `NoSuchMethodError` in one environment only); [49. Containers, Kubernetes and AWS](49-containers-kubernetes-and-aws.md) (sizing a container's memory limit from every area of [§1](#1-runtime-data-areas-heap-stacks-metaspace-code-cache-and-native-memory), not from `-Xmx`).
- **Comparisons:** [Angular guide, 05. Modules, memory and modern features § 4. Garbage collection and memory leaks](../../angular-fullstack-guide/modules/05-js-modules-memory-modern-features.md#4-garbage-collection-and-memory-leaks), where a JavaScript engine also keeps whatever its roots reach, and an interval callback nobody cleared plays the part of the leftover listener that keeps a plugin loader alive in [Q08.18](#q08-18); the difference is where it shows: a page's leak grows its heap, while a leaked loader barely moves the Java heap and fills Metaspace with the class metadata it pins. [§ 1. ES modules](../../angular-fullstack-guide/modules/05-js-modules-memory-modern-features.md#1-es-modules-static-structure-linking-and-live-bindings), where every module of the graph is linked and evaluated once, eagerly, at start-up, against [§4](#4-class-loading-linking-and-initialization)'s lazy initialization at a class's first active use; in both, a cycle read too early goes wrong: there with a `ReferenceError`, here with a silent default value in one thread or a start-up deadlock in two.
