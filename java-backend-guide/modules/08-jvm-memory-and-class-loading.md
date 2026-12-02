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
<!-- TASK: SEC-M08-01 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M08-01 -->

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
