# 12. Locks, atomics and concurrent collections

> **What this covers:** the `java.util.concurrent` tools that replace hand-written monitors: explicit locks and conditions and the queue-based synchronizer under them, read-write and stamped locks, deadlock and its relatives, compare-and-set atomics, `VarHandle`, contention and false sharing, `ConcurrentHashMap` from the inside, copy-on-write and skip-list collections, blocking queues and the synchronizers. It ends with how to find contention and races in production and what a test can and cannot prove, from the first `lock()`/`unlock()` to the internals and trade-offs an architect interview probes.
> **Prerequisites:** [04. Java collections internals § 3. `HashMap` internals](04-java-collections-internals.md#3-hashmap-internals), [04. Java collections internals § 7. Iterators: fail-fast, weakly consistent and snapshot](04-java-collections-internals.md#7-iterators-fail-fast-weakly-consistent-and-snapshot), [11. Threads and the JMM § 6. `synchronized`: monitors, intrinsic locks and reentrancy](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy), [11. Threads and the JMM § 8. The Java Memory Model: visibility, reordering and happens-before](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before), [11. Threads and the JMM § 9. `volatile`: visibility and ordering without atomicity](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity)
> **Leads to:** [13. Executors and `CompletableFuture`](13-concurrency-executors-and-completablefuture.md), [14. Virtual threads](14-concurrency-virtual-threads.md), [24. JPA performance and locking](24-jpa-performance-and-locking.md), [27. Redis](27-redis.md)
> **Applies to:** Java 25 (`java.util.concurrent`, `java.util.concurrent.locks`, `java.util.concurrent.atomic`, `java.lang.invoke.VarHandle`; JLS 25 chapter 17), HotSpot where a statement says so
> **Study time:** ~7 hours reading + ~4 hours exercises
> **Short on time:** [1. `Lock` and `ReentrantLock`: explicit locking and how it compares with `synchronized`](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized), [5. Atomics and compare-and-set: `AtomicInteger`, `AtomicReference` and the ABA problem](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem), [8. `ConcurrentHashMap` internals, and what a plain `HashMap` does under concurrent writes](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes), [10. Blocking queues: `ArrayBlockingQueue`, `LinkedBlockingQueue`, `SynchronousQueue`, `DelayQueue` and producer–consumer](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer), then [Q12.01](#q12-01), [Q12.10](#q12-10), [Q12.13](#q12-13), [Q12.19](#q12-19), [Q12.25](#q12-25) and the [Summary](#summary).
> **Labs:** [`labs/concurrency/`](../labs/concurrency/), package `dev.interview.concurrency.m12`. Run: `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn -q -f java-backend-guide/labs/pom.xml -pl concurrency -am verify`. Needs Docker: no.

## Contents

1. [`Lock` and `ReentrantLock`: explicit locking and how it compares with `synchronized`](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)
2. [`Condition`, `LockSupport` and the `AbstractQueuedSynchronizer`](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)
3. [`ReadWriteLock` and `StampedLock`: shared reads and optimistic reads](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads)
4. [Deadlock, livelock and starvation: conditions, lock ordering and detection](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)
5. [Atomics and compare-and-set: `AtomicInteger`, `AtomicReference` and the ABA problem](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)
6. [`VarHandle`: atomic access to fields and arrays, and memory-ordering modes](#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes)
7. [Contention: `LongAdder`, striping and false sharing (`@Contended`)](#7-contention-longadder-striping-and-false-sharing-contended)
8. [`ConcurrentHashMap` internals, and what a plain `HashMap` does under concurrent writes](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)
9. [Copy-on-write collections, concurrent skip lists and non-blocking queues](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues)
10. [Blocking queues: `ArrayBlockingQueue`, `LinkedBlockingQueue`, `SynchronousQueue`, `DelayQueue` and producer–consumer](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)
11. [Synchronizers: `CountDownLatch`, `CyclicBarrier`, `Semaphore`, `Phaser` and `Exchanger`](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)
12. [Finding contention and races in production, and testing concurrent code](#12-finding-contention-and-races-in-production-and-testing-concurrent-code)
- [Summary](#summary)
- [Question bank](#question-bank)
- [Hands-on exercises](#hands-on-exercises)
- [Check your understanding](#check-your-understanding)
- [Connections](#connections)

## 1. `Lock` and `ReentrantLock`: explicit locking and how it compares with `synchronized`
<!-- TASK: SEC-M12-01 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M12-01 -->

## 2. `Condition`, `LockSupport` and the `AbstractQueuedSynchronizer`
<!-- TASK: SEC-M12-02 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M12-02 -->

## 3. `ReadWriteLock` and `StampedLock`: shared reads and optimistic reads
<!-- TASK: SEC-M12-03 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M12-03 -->

## 4. Deadlock, livelock and starvation: conditions, lock ordering and detection
<!-- TASK: SEC-M12-04 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M12-04 -->

## 5. Atomics and compare-and-set: `AtomicInteger`, `AtomicReference` and the ABA problem
<!-- TASK: SEC-M12-05 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M12-05 -->

## 6. `VarHandle`: atomic access to fields and arrays, and memory-ordering modes
<!-- TASK: SEC-M12-06 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M12-06 -->

## 7. Contention: `LongAdder`, striping and false sharing (`@Contended`)
<!-- TASK: SEC-M12-07 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M12-07 -->

## 8. `ConcurrentHashMap` internals, and what a plain `HashMap` does under concurrent writes
<!-- TASK: SEC-M12-08 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M12-08 -->

## 9. Copy-on-write collections, concurrent skip lists and non-blocking queues
<!-- TASK: SEC-M12-09 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M12-09 -->

## 10. Blocking queues: `ArrayBlockingQueue`, `LinkedBlockingQueue`, `SynchronousQueue`, `DelayQueue` and producer–consumer
<!-- TASK: SEC-M12-10 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M12-10 -->

## 11. Synchronizers: `CountDownLatch`, `CyclicBarrier`, `Semaphore`, `Phaser` and `Exchanger`
<!-- TASK: SEC-M12-11 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M12-11 -->

## 12. Finding contention and races in production, and testing concurrent code
<!-- TASK: SEC-M12-12 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M12-12 -->

## Summary
<!-- TASK: CLOSE-M12 -->
<!-- /TASK: CLOSE-M12 -->

## Question bank

<!-- TASK: QB-M12-01 -->
<a id="q12-01"></a>
### Q12.01 · Difference · `ReentrantLock` vs `synchronized`: what the explicit lock adds, what it costs, and which to choose

<a id="q12-02"></a>
### Q12.02 · Output · `tryLock()` by the owner, by another thread while it is held, and `getHoldCount()` after nested locks: what does it print?

<a id="q12-03"></a>
### Q12.03 · Bug hunt · `lock()` inside `try`, an early `return` that skips `unlock()`, and `unlock()` from the wrong thread

<a id="q12-04"></a>
### Q12.04 · Concept · Fair vs non-fair locks: barging, throughput, and why the untimed `tryLock()` ignores fairness

<a id="q12-05"></a>
### Q12.05 · Difference · `Condition` `await`/`signal` vs `wait`/`notify`: several conditions per lock, timed waits, and why `await` still sits in a loop

<a id="q12-06"></a>
### Q12.06 · Concept · How explicit locks and synchronizers park threads: the `AbstractQueuedSynchronizer`, its state and its wait queue

<a id="q12-07"></a>
### Q12.07 · Output · `LockSupport`: `unpark` before `park`, two `unpark`s, and `park` on an interrupted thread: which calls return at once?

<a id="q12-08"></a>
### Q12.08 · Difference · `ReentrantReadWriteLock` vs `StampedLock`: reentrancy, downgrade, writer starvation and optimistic reads

<!-- /TASK: QB-M12-01 -->

<!-- TASK: QB-M12-02 -->
<a id="q12-09"></a>
### Q12.09 · Output · A thread holding the read lock asks for the write lock, and a `StampedLock` optimistic read races a write: what happens?

<a id="q12-10"></a>
### Q12.10 · Concept · Deadlock: the four necessary conditions, and which one each prevention technique breaks

<a id="q12-11"></a>
### Q12.11 · Production scenario · After a release, money transfers hang and CPU is idle: two code paths take account locks in opposite order

<a id="q12-12"></a>
### Q12.12 · Difference · Deadlock vs livelock vs starvation vs lock convoy: symptoms, evidence and fixes

<a id="q12-13"></a>
### Q12.13 · Concept · Compare-and-set: how `AtomicInteger.incrementAndGet` works without a lock, and when a CAS loop spins

<a id="q12-14"></a>
### Q12.14 · Bug hunt · The ABA problem: a lock-free stack with recycled nodes pops a node that is no longer on the stack

<a id="q12-15"></a>
### Q12.15 · Output · `updateAndGet` with a function that logs: how many log lines for 4 threads × 1,000 updates?

<a id="q12-16"></a>
### Q12.16 · Concept · `VarHandle` access modes: plain, opaque, acquire/release and volatile, and why application code rarely needs them

<!-- /TASK: QB-M12-02 -->

<!-- TASK: QB-M12-03 -->
<a id="q12-17"></a>
### Q12.17 · Difference · `AtomicLong` vs `LongAdder` vs `LongAccumulator`: contention, `sum()` consistency and memory

<a id="q12-18"></a>
### Q12.18 · Concept · False sharing: cache lines, padding, `@Contended`, and why the annotation does nothing in your code by default

<a id="q12-19"></a>
### Q12.19 · Concept · How `ConcurrentHashMap` works since Java 8: CAS into empty bins, locking the first node, tree bins, cooperative resize and counter cells

<a id="q12-20"></a>
### Q12.20 · Difference · Design · `ConcurrentHashMap` vs `Collections.synchronizedMap` vs `Hashtable` for a shared cache: lock granularity, compound actions and iteration

<a id="q12-21"></a>
### Q12.21 · Output · `computeIfAbsent` whose loader puts into the same map: what happens in Java 25?

<a id="q12-22"></a>
### Q12.22 · Output · Four threads `put` 10,000 distinct keys each into a shared `HashMap`: what can `size()` and the lookups show, and what changes with `ConcurrentHashMap`?

<a id="q12-23"></a>
### Q12.23 · Concept · No `null`s, `size()` vs `mappingCount()`, weakly consistent iteration: what a concurrent map promises while it is being updated

<a id="q12-24"></a>
### Q12.24 · Trade-off · `CopyOnWriteArrayList` vs a synchronized list vs `ConcurrentLinkedQueue` vs a lock around an `ArrayList` for shared listeners and work lists

<!-- /TASK: QB-M12-03 -->

<!-- TASK: QB-M12-04 -->
<a id="q12-25"></a>
### Q12.25 · Difference · The `BlockingQueue` family: throw, special value, block or time out, and choosing `ArrayBlockingQueue`, `LinkedBlockingQueue`, `SynchronousQueue`, `PriorityBlockingQueue` or `DelayQueue`

<a id="q12-26"></a>
### Q12.26 · Production scenario · An order-ingest service runs out of memory during a downstream outage: a producer feeds an unbounded `LinkedBlockingQueue`

<a id="q12-27"></a>
### Q12.27 · Design · Producer–consumer with a clean shutdown: bounded hand-off, poison pills or interruption, and draining what is left

<a id="q12-28"></a>
### Q12.28 · Difference · `CountDownLatch` vs `CyclicBarrier` vs `Phaser` vs `Exchanger`: one-shot or reusable, fixed or dynamic parties

<a id="q12-29"></a>
### Q12.29 · Production scenario · A `Semaphore` guards calls to a partner API and, a few hours after a deploy, every request times out waiting for a permit

<a id="q12-30"></a>
### Q12.30 · Production scenario · Monthly totals are occasionally off by a few cents, no exception anywhere, nothing reproduces locally: finding the race

<!-- /TASK: QB-M12-04 -->

## Hands-on exercises

<!-- TASK: EX-M12-01 -->
<a id="ex12-1"></a>
### Exercise 12.1 · Transfers between accounts without deadlock
<!-- /TASK: EX-M12-01 -->

<!-- TASK: EX-M12-02 -->
<a id="ex12-2"></a>
### Exercise 12.2 · A permit-limited client with no leaked permits
<!-- /TASK: EX-M12-02 -->

<!-- TASK: EX-M12-03 -->
<a id="ex12-3"></a>
### Exercise 12.3 · A memoizing loader on `ConcurrentHashMap`
<!-- /TASK: EX-M12-03 -->

<!-- TASK: EX-M12-04 -->
<a id="ex12-4"></a>
### Exercise 12.4 · An ingest pipeline with back-pressure and a clean shutdown
<!-- /TASK: EX-M12-04 -->

## Check your understanding
<!-- TASK: CLOSE-M12 -->
<!-- /TASK: CLOSE-M12 -->

## Connections
<!-- TASK: CLOSE-M12 -->
<!-- /TASK: CLOSE-M12 -->
