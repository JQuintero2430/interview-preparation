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
<!-- TASK: SEC-M11-01 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M11-01 -->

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
