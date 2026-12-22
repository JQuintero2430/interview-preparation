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
<!-- ledger: data-storage-md-01-12 -->
### The problem it solves

[11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy) ended with a currency cache whose `synchronized` lookup held one monitor across a remote call, and the fix was to take the remote call out of the lock. Some work cannot be taken out. A catalog service keeps the whole price list in memory and refreshes it from a pricing service every minute. The fetch is expensive (a few megabytes, a heavy query on the other side), so only one thread may run it at a time: the others should wait for that fetch and reuse its result rather than send ten identical fetches. The first version marks `refresh()` `synchronized`, and that is correct. It is also the outage.

One afternoon the pricing service stalls and its responses take 30 seconds. The thread inside `refresh()` waits for the socket. Every request that finds the list stale calls `refresh()` too and waits to enter the monitor, and a thread waiting to enter a monitor has no timeout and ignores `interrupt()` ([11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy)). Within a minute the request pool is full of threads that are doing nothing, latency is 30 seconds for every caller, and the frustrating part is that the service *had* a perfectly usable price list, one minute old, the whole time. What the code needed to say was "wait at most 100 ms for the refresh; if someone else is still fetching, serve the list we have". `synchronized` cannot say that: it has no way to try, to give up, or to be called off.

`java.util.concurrent.locks` adds locks that are ordinary objects with methods, so they can do what the keyword cannot: try without waiting, wait with a timeout, wait until interrupted, hand the lock out in arrival order, and keep several wait queues per lock. This section teaches the `Lock` interface and `ReentrantLock`, how they behave down to the queue-based synchronizer underneath, and when the keyword is still the better choice.

### Mental model

A monitor is a key on a hook by the door: you take it, or you stand in the corridor until it comes back, however long that is. A `ReentrantLock` is a service counter with a ticket machine and a clerk who keeps records. The clerk knows who is being served (the *owner*) and how many times that person has said "and one more thing" without finishing (the *hold count*: the owner can come back to the counter without queuing behind themselves, as with a monitor). Everyone else takes a ticket and waits in line, and the clerk offers four ways to ask for service:

- "Is the counter free right now? If not, I'll go": `tryLock()`.
- "I'll wait, but at most 100 ms": `tryLock(100, MILLISECONDS)`.
- "I'll wait as long as it takes, unless my manager calls me back": `lockInterruptibly()`.
- "I'll wait as long as it takes, whatever happens": `lock()`, the only form that behaves like `synchronized`.

The clerk also has a policy. A *fair* clerk always serves the oldest ticket. A *non-fair* clerk (the default) serves whoever is at the counter when it frees up, so someone walking in at the right instant can be served before the person whose number was just called and who is still walking up: that is *barging*. Barging wastes no time with an empty counter, so it serves more people per hour, at the price of no promise about who goes next.

```mermaid
flowchart TD
    A(["acquire attempt"]) --> F{"lock free, or held by me?"}
    F -- "yes (on a fair lock, except for tryLock(): and nobody queued)" --> H["owner: hold count + 1"]
    F -- "no" --> M{"which method?"}
    M -- "tryLock()" --> R1(["return false at once"])
    M -- "tryLock(t, unit)" --> W1["parked in the queue"]
    M -- "lockInterruptibly()" --> W2["parked in the queue"]
    M -- "lock()" --> W3["parked in the queue"]
    W1 -- "granted" --> H
    W1 -- "time elapsed" --> R2(["return false"])
    W1 -- "interrupted" --> X(["InterruptedException"])
    W2 -- "granted" --> H
    W2 -- "interrupted" --> X
    W3 -- "granted" --> H
    W3 -- "interrupted: remember it, park again" --> W3
```

What to notice: only `lock()` has no exit except being granted the lock, which is exactly the behavior of a `synchronized` block; the untimed `tryLock()` never queues at all, which is why it can take a free lock even on a fair lock with threads waiting; and the waiting threads are *parked* in a queue the lock itself keeps, not `BLOCKED` on a monitor, which changes what thread dumps show (below).

### How it actually works

**The `Lock` interface.** `java.util.concurrent.locks.Lock` arrived in Java 5 with `ReentrantLock` as its main implementation [Src: JDK 25, java.util.concurrent.locks.Lock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/Lock.java) (`@since 1.5`). It has six methods: `lock()`, `lockInterruptibly()`, `tryLock()`, `tryLock(long, TimeUnit)`, `unlock()` and `newCondition()` ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer) owns conditions). Its Javadoc states the trade in two sentences. `synchronized` "forces all lock acquisition and release to occur in a block-structured way: when multiple locks are acquired they must be released in the opposite order, and all locks must be released in the same lexical scope in which they were acquired", whereas a `Lock` can be acquired and released "in different scopes", in any order. And: "The absence of block-structured locking removes the automatic release of locks that occurs with `synchronized` methods and statements" [Doc: Java 25 API, Lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Lock.html). Everything the explicit lock adds comes from being an object with methods; everything it costs comes from the compiler no longer writing the release for you.

**The idiom, and why `lock()` goes before `try`.** The Javadoc prescribes one shape: `l.lock();` "as the last statement before the try block", and `l.unlock();` "as the first statement in the finally block" [Doc: Java 25 API, Lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Lock.html). `finally` gives the release that `synchronized` gave for free: it runs however the body ends. `lock()` stays *outside* the `try` because if it threw (an `Error` from a hold-count overflow, below, or anything a custom `Lock` throws), the thread would not hold the lock, and a `finally` reached from that failure would call `unlock()` on a lock it does not own. That throws `IllegalMonitorStateException` [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java), and an exception thrown from `finally` replaces the one in flight: "If the `finally` block completes abruptly for reason S, then the `try` statement completes abruptly for reason S (and reason R is discarded)" [Doc: JLS 25 §14.20.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.20.2). The log then shows an `IllegalMonitorStateException` and nothing about the real failure. [Q12.03](#q12-03) hunts this bug and its siblings.

**Ownership and the hold count.** "A `ReentrantLock` is *owned* by the thread last successfully locking, but not yet unlocking it"; `lock()` returns at once if the caller already owns it, and the hold count records how many times [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). Inside, the lock delegates to a `Sync` object, a subclass of `AbstractQueuedSynchronizer` (AQS, [§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)), that "uses AQS state to represent the number of holds on the lock": state 0 means free, and a free lock is taken by an atomic compare-and-set of the state from 0 to 1 (a CAS, the single atomic "write the new value only if the old one is still there" instruction that [§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem) teaches), after which the owner thread is recorded; a re-entry by the owner just adds one to the state [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java). Releasing subtracts one, and `tryRelease` begins by checking `getExclusiveOwnerThread() != Thread.currentThread()`, which is where a non-owner's `unlock()` gets its `IllegalMonitorStateException`; the lock becomes free, and the first queued thread is woken, only when the state returns to 0. The class supports "a maximum of 2147483647 recursive locks by the same thread", beyond which the locking methods throw `Error` [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). In the lab, another thread's `tryLock()` returns `false` while a holder thread owns the lock, `getHoldCount()` reads 0 for every thread but the owner, `toString()` ends with `[Locked by thread holder]`, the owner's second `tryLock()` makes the hold count 2, one `unlock()` leaves it locked and the second frees it; and a non-owner's `unlock()` throws `IllegalMonitorStateException` and releases nothing [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java).

**Nothing releases the lock but `unlock()`.** A monitor is released by the JVM when its block ends, normally or by an exception. A `ReentrantLock` is a Java object holding an `int` and a `Thread` reference, and the JVM does not know it is a lock. If a thread takes it and never calls `unlock()`, because a code path skipped the `finally` or the thread simply ended, it stays locked for the life of the object. In the lab, a thread that calls `lock()` and returns leaves the lock locked after it has terminated: `isLocked()` is `true`, another thread's `tryLock(100 ms)` fails, and `toString()` still names the dead owner [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java).

**Four ways to acquire.** The methods differ only in what ends the wait. Each row is the Javadoc's contract, checked in the lab:

| Method | If the lock is held by another thread | Interrupt while waiting | Honors fairness |
|---|---|---|---|
| `lock()` | waits until granted, with no timeout | ignored: the thread keeps waiting, and its interrupt status is set again when it acquires | yes |
| `lockInterruptibly()` | waits until granted or interrupted | `InterruptedException`, status cleared; also thrown on entry if the status is already set, even when the lock is free | yes |
| `tryLock()` | returns `false` at once | not checked | **no**: takes a free lock even if threads are queued |
| `tryLock(timeout, unit)` | waits until granted, interrupted or the time elapses (returns `false`); a time ≤ 0 does not wait at all | `InterruptedException`, status cleared | yes |

The contracts come from the `ReentrantLock` method Javadoc [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). The `lock()` row is an implementation detail of AQS: when a non-interruptible acquire was interrupted, the cancellation path ends with `Thread.currentThread().interrupt()`, so the interrupt is not lost, only postponed [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java) (`cancelAcquire`). In the lab: a thread parked in `lockInterruptibly()` leaves with `InterruptedException` while the lock is still held, with its interrupt status cleared; a thread parked in `lock()` is still queued and `WAITING` after `interrupt()`, acquires when the owner releases, and then finds its interrupt status set; `lockInterruptibly()` on an already interrupted thread throws even though the lock is free; a timed `tryLock(1 hour)` leaves with `InterruptedException` as soon as it is interrupted [Lab: LockInterruptionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/LockInterruptionTest.java). A `tryLock(100 ms)` against a held lock returned `false` after at least 100 ms and well within 5 s, and `tryLock(0, SECONDS)` returned `false` without waiting [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java). This is the capability [11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy) showed `synchronized` lacks: a thread `BLOCKED` on a monitor stays there after `interrupt()`.

**Fairness and barging.** `new ReentrantLock(true)` creates a fair lock: "under contention, locks favor granting access to the longest-waiting thread. Otherwise this lock does not guarantee any particular access order." The price is stated as plainly: fair locks under many threads "may display lower overall throughput (i.e., are slower; often much slower)", in exchange for "smaller variances in times to obtain locks" and a guarantee against starvation; and "fairness of locks does not guarantee fairness of thread scheduling", so one thread may still take a fair lock many times in a row while others are not running [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). The difference lives in one check. The non-fair `NonfairSync.initialTryLock()` starts with an unconditional CAS ("first attempt is unguarded"), so a thread arriving just as the lock frees up can take it before the queued thread that `unlock()` has just woken; the fair `FairSync` takes a free lock only if `!hasQueuedThreads()`, and its `tryAcquire` only if `!hasQueuedPredecessors()` [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java). Barging is about *newcomers*: among threads already in the queue, AQS lets "earlier queued threads … recontend before later queued threads", and it calls the barging default the strategy with the highest throughput, "not guaranteed to be fair or starvation-free" [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java). The untimed `tryLock()` always barges: it "*will* immediately acquire the lock if it is available, whether or not other threads are currently waiting", and the Javadoc's way to honor fairness is `tryLock(0, TimeUnit.SECONDS)` [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). In the lab, three threads queued one after another on a fair lock acquired it in arrival order in every one of 10 repetitions [Lab: FairnessTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/FairnessTest.java). Barging needs the instant "lock free, waiter still queued", which normally lasts microseconds. The lab freezes it: a child JVM with a single virtual-thread carrier (`-Djdk.virtualThreadScheduler.parallelism=1`, a system property the JDK 25 default scheduler reads [Src: JDK 25, java.lang.VirtualThread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/VirtualThread.java)) queues a virtual-thread waiter on a fair lock and keeps the only carrier busy with a spinning virtual thread; the main thread then releases the lock, and `tryLock(0, SECONDS)` returns `false` while the untimed `tryLock()` returns `true` [Lab: FairnessTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/FairnessTest.java). Without the single carrier, the same probe printed `tryLock(0, SECONDS): true` in 2 of 3 manual runs (2026-12-22, 4 CPUs), because the waiter had already run and released the lock: the window is a race, which is why the test removes it rather than hoping to hit it. [Q12.04](#q12-04) drills fairness.

**Memory effects.** The `Lock` Javadoc requires every implementation to "enforce the same memory synchronization semantics as provided by the built-in monitor lock": a successful `lock` has the effects of a *Lock* action and a successful `unlock` those of an *Unlock* action; "unsuccessful locking and unlocking operations, and reentrant locking/unlocking operations, do not require any memory synchronization effects" [Doc: Java 25 API, Lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Lock.html). So the rule "an unlock on a monitor happens-before every subsequent lock on that monitor" [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) carries over: everything a thread wrote before `unlock()` is visible to the next thread that acquires the same lock ([11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)). A failed `tryLock()` gives no such edge, so code that reads shared state after a `false` must not assume it sees anything. In the lab, four threads each making 5,000 `addTwice` calls (10,000 increments, each one re-entering the lock) always end at 40,000, and a reader taking the same lock never sees the count go down or past 40,000, in 20 of 20 repetitions [Lab: GuardedCounterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/GuardedCounterTest.java).

**What tools see.** A thread waiting for a monitor is `BLOCKED`; a thread waiting for a `ReentrantLock` is parked by AQS with `LockSupport.park(this)` and is `WAITING` (`TIMED_WAITING` in a timed `tryLock`) [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java). The park records the lock's `Sync` object as the thread's *blocker*, so monitoring APIs can still say what it waits for. In the lab, `ThreadMXBean.getThreadInfo` reports a waiting thread's lock as `java.util.concurrent.locks.ReentrantLock$NonfairSync` (`$FairSync` for a fair lock) and names the owner; the owner's `getLockedSynchronizers()` lists the same `NonfairSync`; `LockSupport.getBlocker` returns it; and a thread waiting to enter a monitor is instead `BLOCKED` on the object itself with no blocker [Lab: LockObservabilityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/LockObservabilityTest.java). `ThreadInfo` calls these *ownable synchronizers* [Doc: Java 25 API, ThreadInfo](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadInfo.html). The same information is what a thread dump prints as "parking to wait for <0x…> (a java.util.concurrent.locks.ReentrantLock$NonfairSync)" and what JFR records as `jdk.ThreadPark` rather than `jdk.JavaMonitorEnter`; reading those is [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)'s and [10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)'s. The lock's own inspection methods (`isLocked`, `getQueueLength`, `hasQueuedThreads`, `hasQueuedThread`) are for gauges and tests only: `getQueueLength` "is only an estimate because the number of threads may change dynamically while this method traverses internal data structures" and "is designed for use in monitoring system state, not for synchronization control" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html).

**`synchronized` or `ReentrantLock`.** The comparison interviews ask for ([Q12.01](#q12-01)):

| Criterion | `synchronized` | `ReentrantLock` |
|---|---|---|
| Release | automatic at the end of the block, also on an exception ([11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy)) | only by `unlock()`, which the code must reach in `finally` |
| Scope | one lexical block; nested locks released in reverse order | any scope, any order (hand-over-hand locking) |
| Give up waiting | no | `tryLock()`, `tryLock(timeout, unit)` |
| Interrupt a waiter | no: a `BLOCKED` thread keeps waiting | `lockInterruptibly()`, timed `tryLock` |
| Fair ordering | no promise | optional, `new ReentrantLock(true)` |
| Wait queues | one wait set per monitor (`wait`/`notify`, [11 §7](11-concurrency-threads-and-jmm.md#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)) | any number of `Condition`s per lock ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)) |
| Inspection | `Thread.holdsLock(obj)` | owner, hold count, queue length, `toString()` |
| Waiting thread state | `BLOCKED` | `WAITING` or `TIMED_WAITING` (parked) |
| Memory effects | unlock happens-before the next lock | the same, by the `Lock` contract |

The rows are backed by the Javadoc and lab tests cited above. The table has no speed row on purpose: an uncontended `synchronized` in HotSpot 25 is one CAS on the object header ([11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy)), an uncontended `ReentrantLock` is one CAS on its state field [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java), and under contention both queue threads; which is faster for a given workload is a measurement, not a rule. The choice follows from the features: `synchronized` by default, because it is shorter and cannot be left locked; `ReentrantLock` when the code needs a timeout, interruptible waiting, fairness, several conditions or non-block-structured locking.

**Virtual threads.** In Java 21 to 23, a virtual thread ([14](14-concurrency-virtual-threads.md)) that blocked inside `synchronized` pinned its carrier thread, and JEP 444 advised "revising `synchronized` blocks or methods that run frequently and guard potentially long I/O operations to use `java.util.concurrent.locks.ReentrantLock` instead" [Doc: JEP 444](https://openjdk.org/jeps/444); since Java 24, JEP 491 lets "virtual threads that block in such constructs … release their underlying platform threads" [Doc: JEP 491](https://openjdk.org/jeps/491), so on Java 25 that reason to prefer `ReentrantLock` is gone. [14](14-concurrency-virtual-threads.md) covers what still pins.

**More than one lock.** One `ReentrantLock` per object is the usual shape. When one lock becomes the bottleneck because unrelated keys share it, the next step is an array of locks chosen by key, *lock striping*, which [§7](#7-contention-longadder-striping-and-false-sharing-contended) teaches with the contention it relieves; taking several locks at once brings lock ordering, [§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s subject.

### Code

The first example is the idiom itself. The approach: a counter whose every access, the read included, goes through one private `ReentrantLock`, with one method that re-enters the lock to show the hold count at work.

1. `lock` is `private final`: no other code can take it, and every thread locks the same object.
2. Each method calls `lock.lock()` as the last statement before `try` and `lock.unlock()` as the first statement of `finally`, so the lock is released however the body ends, and a failed `lock()` never reaches `unlock()`.
3. `addTwice` holds the lock and calls `add`, which locks again: the owner re-enters (hold count 2) instead of waiting for itself, and the lock is free only after the outer `unlock()`.
4. `value()` locks too, because the reader needs the unlock-to-lock happens-before edge to see the latest count.

```java
package dev.interview.concurrency.m12.s01;

import java.util.concurrent.locks.ReentrantLock;

// The lock idiom of M12 §1: lock() as the last statement before try, unlock() as the first statement of finally.
// addTwice() calls add() while holding the lock: the hold count goes to 2 and back, as with a monitor.
public final class GuardedCounter {

    private final ReentrantLock lock = new ReentrantLock();
    private long value; // guarded by lock

    public void add(long delta) {
        lock.lock();
        try {
            value += delta;
        } finally {
            lock.unlock();
        }
    }

    public void addTwice(long delta) {
        lock.lock();
        try {
            add(delta); // re-enters: same owner, hold count 2
            add(delta);
        } finally {
            lock.unlock();
        }
    }

    public long value() {
        lock.lock(); // the read takes the lock too: unlock happens-before the next lock (§1)
        try {
            return value;
        } finally {
            lock.unlock();
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s01/GuardedCounter.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s01/GuardedCounter.java)</sub>

The invariant test of the memory-effects paragraph above runs this class from four threads [Lab: GuardedCounterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/GuardedCounterTest.java). Compared with `synchronized`, the code is longer and has one more way to be wrong: delete a `finally` and the class still compiles.

The second example is a wait that can be called off. The approach: hold a lock in the test thread, start a waiter in `lockInterruptibly()`, interrupt it, and check how it left.

1. The test thread takes the lock, so the waiter must queue.
2. The waiter parks in `lockInterruptibly()`; `ThreadStates.awaitState` (from [11 §3](11-concurrency-threads-and-jmm.md#3-thread-states-and-scheduling-sleep-join-and-yield)'s lab) polls until it is `WAITING`, instead of sleeping and hoping.
3. `interrupt()` ends the wait with `InterruptedException` while the lock is still held, and the exception clears the interrupt status, as `InterruptedException` always does ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)).

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/LockInterruptionTest.java
@Test
@DisplayName("M12 §1 · a thread waiting in lockInterruptibly leaves with InterruptedException when interrupted")
void lockInterruptiblyLeavesOnInterrupt() throws InterruptedException {
    ReentrantLock lock = new ReentrantLock();
    AtomicReference<String> outcome = new AtomicReference<>();
    AtomicBoolean statusAfter = new AtomicBoolean(true);
    lock.lock();
    try {
        Thread waiter = Threads.startDaemon("waiter", () -> {
            try {
                lock.lockInterruptibly();
                lock.unlock();
                outcome.set("acquired");
            } catch (InterruptedException e) {
                outcome.set("InterruptedException");
                statusAfter.set(Thread.currentThread().isInterrupted());
            }
        });
        ThreadStates.awaitState(waiter, Thread.State.WAITING); // parked in the lock's queue
        waiter.interrupt();
        Threads.joinAll(Threads.DEFAULT_BOUND, waiter); // leaves while the lock is still held
    } finally {
        lock.unlock();
    }

    assertThat(outcome).hasValue("InterruptedException");
    assertThat(statusAfter).isFalse(); // throwing cleared the interrupt status
}
```

The same test with `lock()` in place of `lockInterruptibly()` (`lockIgnoresInterrupt` in the same class) never leaves the queue until the owner unlocks [Lab: LockInterruptionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/LockInterruptionTest.java). That is the difference a shutdown hook or a cancelled request relies on: only an interruptible or timed acquire lets the thread notice it is no longer wanted.

The last example is the price-list refresh from the opening, in the broken and the fixed form. The approach: an immutable `PriceList` held in a `volatile` field, so reading the current list never takes a lock ([11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity)), and a `ReentrantLock` that makes refreshes run one at a time. The two caches differ in one line: how they acquire that lock.

1. `refresh()` remembers which list it saw, then acquires the refresh lock.
2. Once it holds the lock, it checks whether another thread replaced the list while it waited; if so, it returns that list instead of fetching again, so ten callers that arrive together cause one fetch.
3. Otherwise it fetches and publishes the new list, inside `try`/`finally`, so a fetch that throws still releases the lock.
4. `BlockingPriceListCache` acquires with `lock()`: a caller waits for as long as the fetch in progress takes. `PriceListCache` acquires with `tryLock(maxWait)`: a caller that cannot get the lock in time returns the list it already has.

```java
package dev.interview.concurrency.m12.s01;

import java.util.Map;

// An immutable snapshot of prices, replaced as a whole by the caches of the M12 §1 Production scenario.
public record PriceList(long version, Map<String, Long> centsBySku) {

    public PriceList {
        centsBySku = Map.copyOf(centsBySku);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s01/PriceList.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s01/PriceList.java)</sub>

```java
package dev.interview.concurrency.m12.s01;

// The slow dependency behind the M12 §1 caches: a remote call that can take seconds when the pricing service is
// under load.
@FunctionalInterface
public interface PriceListSource {

    PriceList fetch();
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s01/PriceListSource.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s01/PriceListSource.java)</sub>

```java
package dev.interview.concurrency.m12.s01;

import java.util.concurrent.locks.ReentrantLock;

// The anti-pattern of the M12 §1 Production scenario: refresh() takes the lock with lock(), so while one thread
// waits for the remote fetch, every other caller of refresh() parks behind it, cannot time out and cannot be
// interrupted out of the wait.
public final class BlockingPriceListCache {

    private final ReentrantLock refreshLock = new ReentrantLock();
    private final PriceListSource source;
    private volatile PriceList current;

    public BlockingPriceListCache(PriceListSource source, PriceList initial) {
        this.source = source;
        this.current = initial;
    }

    public PriceList current() {
        return current;
    }

    public PriceList refresh() {
        PriceList seen = current;
        refreshLock.lock(); // waits as long as the fetch in progress takes
        try {
            if (current != seen) {
                return current; // another thread refreshed while this one waited
            }
            current = source.fetch();
            return current;
        } finally {
            refreshLock.unlock();
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s01/BlockingPriceListCache.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s01/BlockingPriceListCache.java)</sub>

```java
package dev.interview.concurrency.m12.s01;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

// The fix of the M12 §1 Production scenario: one refresh at a time, and a caller that cannot get the lock within
// maxWait gives up and serves the list it already has. A monitor cannot do this: a thread waiting to enter
// synchronized has no timeout (11 §6).
public final class PriceListCache {

    private final ReentrantLock refreshLock = new ReentrantLock();
    private final PriceListSource source;
    private final Duration maxWait;
    private volatile PriceList current;

    public PriceListCache(PriceListSource source, PriceList initial, Duration maxWait) {
        this.source = source;
        this.current = initial;
        this.maxWait = maxWait;
    }

    public PriceList current() {
        return current;
    }

    public PriceList refresh() throws InterruptedException {
        PriceList seen = current;
        if (!refreshLock.tryLock(maxWait.toNanos(), TimeUnit.NANOSECONDS)) {
            return current; // someone else is still fetching: serve the stale list
        }
        try {
            if (current != seen) {
                return current; // another thread refreshed while this one waited
            }
            current = source.fetch();
            return current;
        } finally {
            refreshLock.unlock();
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s01/PriceListCache.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s01/PriceListCache.java)</sub>

In the lab, the source blocks its first fetch until the test releases it. Against `BlockingPriceListCache`, a second `refresh()` parks (`WAITING`, with a park blocker) until the fetch ends and then returns the list that fetch produced, with one fetch in total; reading `current()` meanwhile returns the old list without waiting. Against `PriceListCache` with a 100 ms limit, the second `refresh()` returns the stale list while the first fetch is still running, and the cache holds the new list once that fetch ends, again with one fetch. When the first fetch throws, another thread's `refresh()` then gets the lock and fetches, so the failed call released it [Lab: PriceListCacheTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/PriceListCacheTest.java).

### Failure modes and operations

- **A path that skips `unlock()`.** An early `return` or a `throw` placed before the `try`, an `unlock()` written after the body instead of in `finally`, or a lock taken in one method and released in another that is not always called: the lock stays held, with no exception anywhere. Every later caller parks, and keeps parking after the thread that leaked the lock has gone back to its pool or ended [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java). The evidence is a thread dump where many threads are "parking to wait for" one `ReentrantLock$NonfairSync` and no thread lists it under "Locked ownable synchronizers", or the thread that does is idle in a pool ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)); `toString()` on the lock names the owner, even a thread that has ended [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java). Nothing clears it but a restart.
- **`unlock()` without a matching `lock()`.** `lock()` written inside the `try`, or `unlock()` in a `finally` after a `tryLock()` that returned `false`: the `unlock()` throws `IllegalMonitorStateException` [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java) and, from a `finally`, replaces the exception that was in flight [Doc: JLS 25 §14.20.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.20.2). The log shows a locking error instead of the real cause.
- **A lock held across I/O.** The same failure as the monitor version in [11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy), with one difference: threads that use `lock()` wait without a bound, while threads that use `tryLock(timeout)` give up after the timeout and can do something else [Lab: PriceListCacheTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/PriceListCacheTest.java). Under load the queue in front of the lock grows with the arrival rate; parked threads use no CPU, so the symptom is a full request pool with low CPU. The Production scenario below works through it.
- **`tryLock` without a plan for `false`.** A timed acquire only helps if the caller has something useful to do when it fails: serve a stale value, return a "busy" response, skip the optional work. A caller that loops straight back into `tryLock` has rebuilt `lock()` with extra CPU, and when several threads back off and retry in step against each other it becomes livelock ([§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)).
- **Fair locks under load.** A fair lock hands the lock to a thread that must first be woken and scheduled, while a non-fair lock lets a running thread take it at once, so under contention fair locks "may display lower overall throughput (i.e., are slower; often much slower)" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). Use one only when bounded waiting matters more than throughput; the convoys and starvation that fairness trades against are [§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s.
- **Mixing a `Lock` with its own monitor.** A `Lock` is an object, so `synchronized (lock)` compiles; it takes the object's monitor, which has "no specified relationship" with the lock's `lock()` methods, and the Javadoc recommends never doing it [Doc: Java 25 API, Lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Lock.html). Code half converted from `synchronized` to `ReentrantLock` that keeps one old `synchronized (lock)` block excludes nothing.
- **Operations.** There is no JVM flag for `ReentrantLock`; the knobs are the application's own: which acquire method each call site uses, its timeout, and the fairness flag at construction. To observe contention, export `getQueueLength()` as a gauge (an estimate, fine for a metric) and watch JFR's `jdk.ThreadPark` events, which record parks above a threshold with the blocker's class ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)); a thread dump shows who owns what ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). At deployment, a lock is local to one JVM: two instances of the service do not exclude each other, which matters once the "one refresh at a time" rule must hold across a cluster ([27](27-redis.md) covers distributed locks). And "a deserialized lock is in the unlocked state, regardless of its state when serialized" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html), so a lock inside replicated session state does not carry its holder with it.

> [!IMPORTANT]
> **Production scenario: refresh threads parked behind a lock with no way out.** *As the interviewer frames it:* "Our catalog service keeps the price list in memory and refreshes it from the pricing service once a minute; refreshes are guarded by a `ReentrantLock` so only one runs at a time. Yesterday the pricing service hung for four minutes. During that window our p99 went from 40 ms to 30 s, the Tomcat pool hit its 200-thread limit, and CPU sat at 5%. The price list we had was only a few minutes old the whole time. What happened, and how do you change the code?"
> **Reasoning.** Low CPU and a full pool mean threads are waiting, so start with a thread dump, not a profiler. It shows about 200 request threads `WAITING (parking)`, all "parking to wait for" the same `ReentrantLock$NonfairSync`, and one thread, listed as that synchronizer's owner, `RUNNABLE` in a socket read inside the pricing client ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention) reads these lines; JFR shows the same as long `jdk.ThreadPark` events on one blocker, [10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)). The refresh takes the lock with `lock()`, so every request that found the list stale joined the queue behind a fetch that would take minutes, and `lock()` has no timeout and ignores interruption [Lab: LockInterruptionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/LockInterruptionTest.java). Using a `ReentrantLock` instead of `synchronized` changed nothing, because the code used only the one method that behaves like `synchronized`. Fix in three steps. First, acquire with `tryLock(100, MILLISECONDS)` and serve the current list when it fails: in the lab, a second refresher against `PriceListCache` returns the stale list while the slow fetch is still running, where against `BlockingPriceListCache` it parks until the fetch ends [Lab: PriceListCacheTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/PriceListCacheTest.java). Second, give the pricing client its own connect and read timeouts, because the lock holder is still stuck for as long as the socket allows. Third, take the refresh off the request path: one scheduled thread refreshes, requests only read the `volatile` list, and staleness becomes a metric with an alert instead of a latency spike. Prevention: no remote call while holding a lock that request threads can wait for, and an alert on `jdk.ThreadPark` duration or on the lock's queue length.

> [!NOTE]
> **Framework vs language.** JVM vs JDK library vs Spring: *the JLS and the JVM* define monitors and `synchronized`, and HotSpot implements them in the object header ([11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy)). *`ReentrantLock` is library code*: plain Java in `java.util.concurrent.locks`, built on `AbstractQueuedSynchronizer`, whose memory effects are promised by the `Lock` Javadoc rather than by the JLS [Doc: Java 25 API, Lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Lock.html); the JVM contributes only the atomic instructions and thread parking under it, which is why it does not release the lock when a thread ends [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java). *Spring* adds no in-process locking: a singleton bean's `ReentrantLock` field is one lock shared by every request thread ([15](15-spring-ioc-and-bean-lifecycle.md)), `@Transactional` locks database rows, not Java objects ([17](17-spring-transactions.md), [24](24-jpa-performance-and-locking.md)), and a lock across instances needs a distributed lock ([27](27-redis.md)).

> [!NOTE]
> **Version notes.** Java 5: `java.util.concurrent.locks` (`Lock`, `ReentrantLock`, `Condition`) added [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java) (`@since 1.5`). Java 21: virtual threads final; a virtual thread blocking in `synchronized` pins its carrier, and JEP 444 advises moving frequent, I/O-guarding `synchronized` code to `ReentrantLock` [Doc: JEP 444](https://openjdk.org/jeps/444). Java 24: virtual threads that block in `synchronized` release their carrier [Changed in Java 24: JEP 491] [Doc: JEP 491](https://openjdk.org/jeps/491). Java 25 (default): the choice between the two is about features (timeouts, interruptibility, fairness, conditions), not about virtual threads. The `Lock` API itself has not changed since Java 5.

### Best practices and anti-patterns

- **Use `synchronized` unless you need something only `ReentrantLock` has: a timeout, interruptible waiting, fairness, several conditions, or locking that is not block-structured**, because the keyword releases the lock by itself and is shorter, while an explicit lock adds a way to leave a lock held forever [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java).
- **Write `lock.lock();` immediately before `try` and `lock.unlock();` as the first statement of `finally`**, because that is the only shape in which every path releases the lock and a failed `lock()` never reaches `unlock()` [Doc: Java 25 API, Lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Lock.html).
- **After `if (lock.tryLock(…))`, put the `try`/`finally` inside the `if`**, because only the branch that acquired the lock may unlock it; an `unlock()` on the `false` path throws `IllegalMonitorStateException`.
- **Make the lock field `private final`**, because a lock other code can reach can be held by other code, and a reassignable field lets two threads lock two different objects.
- **Prefer `tryLock(timeout, unit)` or `lockInterruptibly()` on any path a request thread waits on**, and decide what the caller does when it cannot get the lock, because a bounded wait is the whole reason to choose `ReentrantLock`, and `lock()` on such a path is a `synchronized` block with more code [Lab: PriceListCacheTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/PriceListCacheTest.java).
- **When `lockInterruptibly()` throws, restore or propagate the interrupt**, because the exception cleared the interrupt status, and code above that expects to see the cancellation will not ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)).
- **Keep the default non-fair lock unless you have measured starvation**, because fairness costs throughput under contention and does not make scheduling fair [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html).
- **Do not do I/O or call code you do not own while holding the lock**, because its duration and the locks it takes become yours; publish results through a `volatile` field or a concurrent structure so readers need no lock at all.
- **Use `isLocked`, `getQueueLength` and `getHoldCount` for assertions, tests and gauges, never for control flow**, because their answers can be out of date by the time the next statement runs [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html).
- **Never use a `Lock` object as a `synchronized` monitor**, because the monitor and the lock are unrelated, so code that mixes them excludes nothing [Doc: Java 25 API, Lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Lock.html).
- **Security:** never let a request hold a shared lock while it waits on something its client controls (reading a request body or a slow upload, waiting for a client callback), and bound every acquire that a request can reach with `tryLock(timeout)`, because otherwise one slow or malicious client holds the lock and every other request parks behind it: a denial of service that needs only a slow connection. Never key locks by unvalidated client input (a lock per user name in a map that only grows) without a bound on the map, because each new key costs memory.

### Misconceptions and traps

- **"`ReentrantLock` is faster than `synchronized`."** Correction: no general rule holds. In HotSpot 25 an uncontended `synchronized` is one CAS on the object header ([11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy)) and an uncontended `ReentrantLock` is one CAS on its state field [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java); under contention both make threads wait, and only a measurement of the workload decides. Why it exists: contention is slow whichever lock is used and the cost gets blamed on the keyword, and the API with more features looks like the advanced, faster choice. Choose by features.
- **"A fair lock makes threads run fairly."** Correction: it orders the *grant* among waiting threads; "fairness of locks does not guarantee fairness of thread scheduling", and one thread may take a fair lock several times in a row while others are not running [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). Why it exists: the word "fair" promises more than a queue policy.
- **"A non-fair lock grants waiting threads in random order."** Correction: queued threads still come off the queue in order ("earlier queued threads are allowed to recontend before later queued threads"); non-fair means a thread that has not queued yet can take a free lock first [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java). Why it exists: "does not guarantee any particular access order" is read as "uses a random order".
- **"`tryLock()` respects the fairness setting."** Correction: the untimed `tryLock()` takes a free lock "whether or not other threads are currently waiting"; `tryLock(0, TimeUnit.SECONDS)` honors fairness [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html) [Lab: FairnessTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/FairnessTest.java). Why it exists: fairness is a constructor argument, so it looks like a property of every method of the lock.
- **"`interrupt()` frees a thread that is waiting for any lock."** Correction: only `lockInterruptibly()` and the timed `tryLock` respond; a thread in `lock()` keeps waiting and gets its interrupt status back once it acquires, and a thread `BLOCKED` on a monitor ignores the interrupt entirely [Lab: LockInterruptionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/LockInterruptionTest.java). Why it exists: interruption does wake `sleep`, `wait`, `join` and `lockInterruptibly`, so it is assumed to wake every kind of waiting.
- **"Switching from `synchronized` to `ReentrantLock` fixes a lock held too long."** Correction: `lock()` waits exactly as long as monitor entry does; only the code that uses a timed or interruptible acquire, and does something useful when it fails, behaves differently [Lab: PriceListCacheTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/PriceListCacheTest.java). Why it exists: "use `ReentrantLock` for timeouts" is remembered as "`ReentrantLock` has timeouts".
- **"If the owner thread dies, the lock is released."** Correction: a `ReentrantLock` is released only by `unlock()`; a thread that ends while holding one leaves it locked for good [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java). Why it exists: monitors are released automatically whenever their block ends, so every lock is imagined to clean up after its owner.

Drilled in [Q12.01](#q12-01), [Q12.02](#q12-02), [Q12.03](#q12-03) and [Q12.04](#q12-04).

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
