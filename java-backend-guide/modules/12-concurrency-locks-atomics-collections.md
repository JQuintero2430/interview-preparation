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
### The problem it solves

An audit service accepts events from about 200 request threads and writes them to the database in batches of 500 rows, because one bulk insert is far cheaper than 500 single ones. The first version is [11 §7](11-concurrency-threads-and-jmm.md#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)'s guarded block: one private monitor, a list of pending events with a fixed capacity, request threads that `wait()` while the list is full, and one flusher thread that `wait()`s until 500 events are pending. Both kinds of thread wait in the *same* wait set, because a monitor has only one.

That one detail decides everything else. When a request thread adds the 500th event, it must wake the flusher, but `notify()` wakes an arbitrary member of the wait set, which is most likely one of the waiting request threads: it re-checks, finds the list still full, waits again, and the notification is gone. Under the right timing every thread ends up waiting and nobody is left to notify, the "lost wake-up" that 11 §7 described. So the code uses `notifyAll()`, which is correct and expensive: with 150 request threads waiting for space, every `add` wakes all 150 of them and the flusher, each one takes the monitor in turn only to find nothing changed for it, and goes back to sleep. During a database slowdown, exactly when the list stays full, the service spends its CPU on wake-ups that do nothing. What the code needs is two waiting rooms on one lock: request threads wait for "space free", the flusher waits for "batch ready", and each change wakes only the kind of thread that can use it.

`java.util.concurrent.locks.Condition` gives a `Lock` any number of such waiting rooms. Underneath it, and underneath `ReentrantLock`, `Semaphore` and `CountDownLatch`, sits one piece of machinery, the `AbstractQueuedSynchronizer`, which parks and wakes threads through `LockSupport`. This section teaches the three from the top down: conditions to use, the parking primitive under them, and the framework that explains why a thread dump shows every one of these waiters as `WAITING`, never `BLOCKED`.

### Mental model

Keep [§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)'s service counter. A `Condition` is a waiting room next to it, with its own name on the door, and a lock can have as many as the code needs. A customer at the counter who cannot be served yet (`await()`) gives the counter back, which lets the next person in, and sits down in the named room. When the clerk sees that something has changed, they open *one* door and call out: `signal()` calls the person who has waited longest in that room, `signalAll()` calls everyone in it. The person called does not go straight to the counter: they join the end of the ordinary line, because the clerk is still busy with the customer who made the call, and once back at the counter they check again whether their business can be done now. That last check is the `while` loop, and it is still required.

`LockSupport` is the layer below, a single token slot that every thread has. `unpark(t)` puts a token in `t`'s slot; there is room for one, so a second `unpark` adds nothing. `park()` takes the token if there is one and carries on at once; otherwise the thread sleeps until a token arrives, until it is interrupted, or, now and then, for no reason at all. The `AbstractQueuedSynchronizer` (AQS) is the ticket machine built from those tokens: a queue of sleeping threads and one number on a display. AQS does not know what the number means. `ReentrantLock` reads it as "how many times the owner has locked", `Semaphore` as "permits left", `CountDownLatch` as "count still to go", and each of them only tells AQS when a thread may take a turn.

```mermaid
flowchart TD
    A(["acquire"]) --> T{"tryAcquire: CAS on state"}
    T -- "success" --> O(["owns it: return"])
    T -- "failure" --> Q["enqueue a node at the tail"]
    Q --> P["park"]
    P -- "unparked, interrupted or spurious" --> F{"first in the queue?"}
    F -- "yes" --> T
    F -- "no" --> P
    R(["release"]) --> TR{"tryRelease: state back to free?"}
    TR -- "yes" --> U["unpark the first queued thread"]
    TR -- "no (still held)" --> E(["return"])
    U --> E
```

What to notice: every explicit lock, semaphore and latch in the JDK runs this one loop, and only the two diamonds that say `tryAcquire` and `tryRelease` differ between them; a newcomer runs `tryAcquire` *before* joining the queue, which is where [§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)'s barging comes from; and a thread waiting here is parked, so its state is `WAITING` or `TIMED_WAITING`.

```mermaid
flowchart LR
    H["holds the lock"] -- "await(): release every hold" --> C["condition queue (parked)"]
    C -- "signal() by the lock holder" --> L["lock queue (still parked)"]
    C -- "interrupt or timeout" --> L
    L -- "holder unlocks, this thread wins tryAcquire" --> H2["holds the lock again, hold count restored"]
    H2 --> R(["await returns, or throws InterruptedException"])
```

What to notice: `signal()` moves a waiter from one queue to the other and does not hand it the lock; whatever ended the wait, the thread leaves `await` only after it has the lock back, so even an interrupted `await` throws while holding the lock.

### How it actually works

**The `Condition` contract.** "`Condition` factors out the `Object` monitor methods (`wait`, `notify` and `notifyAll`) into distinct objects to give the effect of having multiple wait-sets per object", and a `Condition` comes from its lock, `lock.newCondition()` [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html). Waiting "atomically releases the associated lock and suspends the current thread, just like `Object.wait`", and "before this method can return the current thread must re-acquire the lock associated with this condition"; the waiting forms are `await()`, `awaitUninterruptibly()`, `awaitNanos(long)`, `await(long, TimeUnit)` and `awaitUntil(Date)`, and the waking forms are `signal()` and `signalAll()` [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html). For a `ReentrantLock`'s conditions the Javadoc adds four promises: calling a waiting or signalling method without holding the lock throws `IllegalMonitorStateException`; waiting releases the lock and, before returning, reacquires it with "the lock hold count restored to what it was when the method was called"; an interrupted wait throws `InterruptedException` and clears the interrupt status; and "waiting threads are signalled in FIFO order" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html) (`newCondition`). In the lab, a thread that locked twice and then called `await` left the lock free for another thread's `tryLock()`, was counted by `hasWaiters` and `getWaitQueueLength`, and had a hold count of 2 again when `await` returned; `signal`, `signalAll` and `await` without the lock each threw `IllegalMonitorStateException`, and so did `hasWaiters`, which also requires the lock [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java). The memory effect matches the monitor's: `Condition.await` is one of the "acquiring" methods that a release on the same synchronizer happens-before [Doc: java.util.concurrent package summary, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility), the same unlock-to-lock edge as in [§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized).

**The loop stays.** "When waiting upon a `Condition`, a 'spurious wakeup' is permitted to occur", and the interface's advice is that a `Condition` "should always be waited upon in a loop, testing the state predicate that is being waited for" [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html). The JDK implementation adds a second reason, independent of spurious wake-ups: a signalled thread does not get the lock directly, it queues for it, and on a non-fair lock a thread that was never waiting can take the lock first and consume the item or the slot the signal announced ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized), barging). The timed form fits the loop: `awaitNanos` "returns an estimate of the number of nanoseconds remaining to wait given the supplied `nanosTimeout` value upon return, or a value less than or equal to zero if it timed out", so the caller re-waits with the value it got back and needs no clock of its own [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html). In the lab, `awaitNanos(100 ms)` in that loop with no signal returned a value ≤ 0 after at least 100 ms and well within 5 s, with the lock held again [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java). `awaitUntil` takes a `java.util.Date`, so code that keeps its deadlines as `System.nanoTime()` values or `java.time` types uses `awaitNanos` instead.

**Several conditions per lock, and `signal` vs `signalAll`.** The interface's own example is a bounded buffer with `notFull` and `notEmpty` on one lock, "so that we can use the optimization of only notifying a single thread at a time when items or spaces become available" [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html), and it says there is no reason to write that class: `ArrayBlockingQueue` is exactly it. Its source holds one `final ReentrantLock lock` and two conditions; `enqueue` ends with `notEmpty.signal()` and `dequeue` with `notFull.signal()` [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java) ([§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer) covers the queue). The choice between `signal` and `signalAll` follows [11 §7](11-concurrency-threads-and-jmm.md#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)'s rule for `notify`, now applied per condition: `signal()` is safe when every thread waiting on that condition waits for the same predicate and the change enables at most one of them; when one change enables many (a flush that frees hundreds of slots, a gate that opens), use `signalAll()`. Separate conditions are what make the first case common: in a monitor both kinds of waiter share one wait set, so `notify` is rarely safe; with a condition per kind of waiter, `signal` usually is. In the lab, with a waiter on each of two conditions of one lock, `signal()` on one condition let its waiter finish while the other stayed `WAITING` and was still counted by `getWaitQueueLength` on its own condition [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java).

**What `signal` really does.** AQS's `ConditionObject`, the class behind every `ReentrantLock` condition, documents `signal()` as moving "the longest-waiting thread, if one exists, from the wait queue for this condition to the wait queue for the owning lock" [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java) (`ConditionObject.signal`). The source shows the two queues: "Upon await, a node is inserted into a condition queue. Upon signal, the node is enqueued on the main queue"; the condition queue is a plain linked list, because it is "only accessed when exclusively held" [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java). `await` saves the state (the hold count), calls `release(savedState)` to free the lock in one step whatever the count, parks until its node is on the lock queue, and then reacquires with the saved state, which is how the hold count comes back. In the lab, while a thread waited in `await`, `LockSupport.getBlocker` returned an `AbstractQueuedSynchronizer$ConditionObject` and `hasQueuedThread` was `false`; right after the lock holder called `signal()`, `hasWaiters` was `false`, `hasQueuedThread` was `true` and `await` had not returned; it returned only after the holder unlocked [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java). Interruption takes the same route: an interrupted waiter leaves the condition queue, waits in the lock queue like anyone else, and throws `InterruptedException` only once it holds the lock again, which the lab checked with `isHeldByCurrentThread()` inside the `catch` [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java). This is why a `catch (InterruptedException e)` around `await` still sits inside the `try` whose `finally` unlocks. If the interrupt arrives *after* the signal, `await` returns normally and only sets the interrupt status again (the source comment reads "interrupted after signal"), so the signal is not lost; the interface requires exactly that of any implementation that favors the interrupt: "the signal is redirected to another waiting thread, if there is one" [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html). `awaitUninterruptibly` keeps waiting through an interrupt and returns with the status set; in the lab it was still counted by `hasWaiters` after `interrupt()` and finished only when signalled, with its interrupt status set [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java).

**`LockSupport`: one permit per thread.** "This class associates, with each thread that uses it, a permit … A call to `park` will return immediately if the permit is available, consuming it in the process; otherwise it *may* block. A call to `unpark` makes the permit available, if it was not already available. (Unlike with Semaphores though, permits do not accumulate. There is at most one.)" [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html). In HotSpot the permit is an `int` field of the thread's `Parker`: `unpark` sets it to 1 (not "adds 1"), and `park` swaps it to 0 and returns at once if it was positive [Src: HotSpot jdk-25-ga, os_posix.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/posix/os_posix.cpp) (`Parker::park`, `Parker::unpark`). Because the permit is remembered, an `unpark` that arrives *before* the `park` is not lost, which is the property that makes the primitive usable: "races between one thread invoking `park` and another thread trying to `unpark` it will preserve liveness, due to the permit" [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html). That is the reverse of `notify`, which does nothing if no thread is waiting yet ([11 §7](11-concurrency-threads-and-jmm.md#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)). `park` returns when another thread unparks it, when it is interrupted, or "spuriously (that is, for no reason)", and "does *not* report which of these caused the method to return": it throws nothing and leaves the interrupt status as it is [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html). In the lab, a thread that unparked itself twice returned from `parkNanos(1 minute)` at once and then parked in its loop until the test unparked it; a parked thread that was interrupted returned from `park` without an exception and with its status still set; and in HotSpot, `parkNanos(1 minute)` on an already interrupted thread returned at once three times in a row, because the status stays set and `Parker::park` returns early when it finds an interrupt pending [Lab: LockSupportTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/LockSupportTest.java) [Src: HotSpot jdk-25-ga, os_posix.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/posix/os_posix.cpp).

**The blocker and the intended use.** The forms `park(Object blocker)`, `parkNanos(Object, long)` and `parkUntil(Object, long)` (`@since 1.6`) record an object "to permit monitoring and diagnostic tools to identify the reasons that threads are blocked", readable through `getBlocker(Thread)`, and their use "is strongly encouraged"; the normal blocker inside a lock is `this` [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html). The source sets the blocker before parking and clears it in a `finally` [Src: JDK 25, java.util.concurrent.locks.LockSupport](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/LockSupport.java); in the lab, `getBlocker` returned the object while the thread was parked and `null` after it ended [Lab: LockSupportTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/LockSupportTest.java). The Javadoc is explicit that these methods "are designed to be used as tools for creating higher-level synchronization utilities, and are not in themselves useful for most concurrency control applications", that `park` belongs only in a loop of the form `while (!canProceed()) { … LockSupport.park(this); }`, that "reliable usage requires the use of volatile (or atomic) variables to control when to park or unpark", and that "any intermediary uses of `park`, including implicitly via class loading, could lead to an unresponsive thread (a 'lost unpark')" [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html). For a virtual thread ([14](14-concurrency-virtual-threads.md)), `park` takes a different path that unmounts it from its carrier (`if (t.isVirtual()) JLA.parkVirtualThread()`) [Src: JDK 25, java.util.concurrent.locks.LockSupport](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/LockSupport.java), which is why every lock and synchronizer in this module lets a waiting virtual thread give its carrier back.

**The `AbstractQueuedSynchronizer`.** AQS "provides a framework for implementing blocking locks and related synchronizers (semaphores, events, etc) that rely on first-in-first-out (FIFO) wait queues", built around "a single atomic `int` value to represent state", read and changed only through `getState`, `setState` and `compareAndSetState` [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html). A subclass, meant to be a private helper class inside the synchronizer, overrides only `tryAcquire`, `tryRelease`, `tryAcquireShared`, `tryReleaseShared` and `isHeldExclusively`, which must be short and must not block; "all other methods are declared `final`", and they "carry out all queuing and blocking mechanics" [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html). The core is the loop in the diagram, which the Javadoc writes as "`while (!tryAcquire(arg))` { enqueue thread if it is not already queued; possibly block current thread }" and "`if (tryRelease(arg))` unblock the first queued thread" [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html). The queue "is a variant of a 'CLH' (Craig, Landin, and Hagersten) lock queue", a linked list in which a thread enqueues with "a single atomic operation on 'tail'" and parks with `LockSupport.park(this)`; the queue is created only "upon first contention", so an uncontended lock never allocates a node; and a thread unparked at the head retries `tryAcquire` a growing number of times ("up to 256") before parking again, to cope with barging newcomers [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java).

**Exclusive and shared mode, and what `state` means.** "When acquired in exclusive mode, attempted acquires by other threads cannot succeed. Shared mode acquires by multiple threads may (but need not) succeed", and when a shared acquire succeeds "the next waiting thread (if one exists) must also determine whether it can acquire as well" [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html), so opening a latch wakes its waiters one after another down the queue. The JDK's synchronizers are AQS subclasses that differ in the meaning of `state`: `ReentrantLock`'s `Sync` "uses AQS state to represent the number of holds on the lock" (exclusive) [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java); `Semaphore`'s `Sync` uses it for the permits, set from the constructor's `permits` [Src: JDK 25, java.util.concurrent.Semaphore](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Semaphore.java); `CountDownLatch`'s `Sync` "uses AQS state to represent count" [Src: JDK 25, java.util.concurrent.CountDownLatch](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CountDownLatch.java) (both shared; [§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger) uses them). Only exclusive mode supports conditions: `ConditionObject` needs `isHeldExclusively` and a `release` of the whole state [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html). AQS extends `AbstractOwnableSynchronizer`, whose owner thread field is what "enables monitoring and diagnostic tools to assist users in determining which threads hold locks" [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html): it is where [§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)'s `getLockedSynchronizers()` found the `NonfairSync` its owner held. In the lab, three threads waiting on a twenty-line shared-mode synchronizer (the Code below) were `WAITING` with the synchronizer's `Sync` as blocker, one `open()` let all three through, a timed wait on the closed gate returned `false` within its bound, and an interrupted wait threw `InterruptedException` [Lab: ReadyGateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ReadyGateTest.java).

**What tools see.** Every waiter in this module parks, so a thread waiting for an explicit lock, a condition, a semaphore permit, a latch or a blocking queue is `WAITING` (`TIMED_WAITING` with a timeout) and never `BLOCKED`, which is reserved for monitors [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html). The blocker tells them apart: a lock waiter's blocker is the lock's `Sync` ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)), a condition waiter's is the `ConditionObject`, set by `await` with `LockSupport.setCurrentBlocker(this)` [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java) [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java). A thread dump prints the blocker on the "parking to wait for" line and JFR records it in `jdk.ThreadPark`; reading both is [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)'s and [10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)'s. A thread waiting on a condition owns nothing and is not trying to acquire anything, so `ThreadMXBean.findDeadlockedThreads()`, which "finds cycles of platform threads that are in deadlock waiting to acquire object monitors or ownable synchronizers" [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html), reports nothing for a hang made of lost signals ([§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection) is the case it does find).

### Code

The first example is the audit batcher from the opening. The approach: one `ReentrantLock` guards the pending list, and two conditions separate the two kinds of waiting thread, so each change wakes only the threads that can use it.

1. `add` waits on `spaceFree` while the list is at capacity, in a `while` loop.
2. After adding, it signals `batchReady` exactly when the list reaches a full batch; `signal()` is enough, because only the flusher waits there and one batch serves one flusher.
3. `nextBatch` waits on `batchReady` with `awaitNanos` until a full batch is pending or its time is up, re-waiting with the time `awaitNanos` returned.
4. It then takes everything pending and calls `spaceFree.signalAll()`, because emptying the list frees many slots at once and every waiting producer may proceed.
5. Every method takes the lock with `lockInterruptibly()` or `lock()` before `try` and unlocks in `finally` ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)).

```java
package dev.interview.concurrency.m12.s02;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

// M12 §2: request threads add items, one flusher takes them in batches (for example rows for one bulk insert). Two
// kinds of thread wait for two different things, so the lock has two Conditions: producers wait in spaceFree while
// the buffer is full, the flusher waits in batchReady until a full batch is pending or its time is up. Every await
// sits in a loop that re-checks the state, because a wake-up is a hint, not a promise.
public final class BatchCollector<T> {

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition spaceFree = lock.newCondition(); // producers wait here
    private final Condition batchReady = lock.newCondition(); // the flusher waits here
    private final List<T> pending; // guarded by lock
    private final int batchSize;
    private final int capacity;

    public BatchCollector(int batchSize, int capacity) {
        if (batchSize < 1 || capacity < batchSize) {
            throw new IllegalArgumentException("need 1 <= batchSize <= capacity: " + batchSize + ", " + capacity);
        }
        this.batchSize = batchSize;
        this.capacity = capacity;
        this.pending = new ArrayList<>(capacity);
    }

    public void add(T item) throws InterruptedException {
        lock.lockInterruptibly();
        try {
            while (pending.size() == capacity) {
                spaceFree.await(); // releases the lock while waiting, holds it again on return
            }
            pending.add(item);
            if (pending.size() == batchSize) {
                batchReady.signal(); // one flusher can use a full batch: wake one, and only a flusher
            }
        } finally {
            lock.unlock();
        }
    }

    // Waits until a full batch is pending or maxWait has passed, then takes everything pending (possibly nothing).
    public List<T> nextBatch(Duration maxWait) throws InterruptedException {
        long nanos = maxWait.toNanos();
        lock.lockInterruptibly();
        try {
            while (pending.size() < batchSize && nanos > 0) {
                nanos = batchReady.awaitNanos(nanos); // returns the time left, so the loop needs no clock
            }
            List<T> batch = List.copyOf(pending);
            pending.clear();
            spaceFree.signalAll(); // many slots freed at once: every waiting producer may proceed
            return batch;
        } finally {
            lock.unlock();
        }
    }

    public int pending() {
        lock.lock();
        try {
            return pending.size();
        } finally {
            lock.unlock();
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s02/BatchCollector.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s02/BatchCollector.java)</sub>

In the lab, a flusher waiting in `nextBatch(1 minute)` stayed `TIMED_WAITING` after two adds and returned the moment the third completed a batch of three; with one item pending, `nextBatch(100 ms)` returned that item after at least 100 ms; two producers parked on a full list both continued after one `nextBatch`; and four producers adding 2,500 items each through a list of capacity 32 with one flusher delivered every item exactly once (multiset equality) in 20 of 20 repetitions in each of 3 runs [Lab: BatchCollectorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/BatchCollectorTest.java). The same design with one condition and `signalAll()` everywhere would also be correct; it would just wake 150 producers whenever an event is added.

The second example rebuilds [11 §7](11-concurrency-threads-and-jmm.md#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)'s one-shot `Gate` on AQS, the way `CountDownLatch` is built. The approach: let AQS do all the queuing and parking, and write only the two methods that say what the state means.

1. State 0 means closed and 1 means open; AQS starts at 0.
2. `tryAcquireShared` returns a negative number while closed (fail: AQS queues and parks the caller) and a positive one when open (pass, and the next queued thread may pass too). Shared mode, because any number of threads may pass.
3. `tryReleaseShared` sets the state to 1 and returns `true`, which tells AQS to wake the queued threads.
4. The public methods only forward: `await()` to `acquireSharedInterruptibly`, the timed `await` to `tryAcquireSharedNanos`, `open()` to `releaseShared`.

```java
package dev.interview.concurrency.m12.s02;

import java.time.Duration;
import java.util.concurrent.locks.AbstractQueuedSynchronizer;

// M12 §2: 11 §7's one-shot Gate rebuilt on the AbstractQueuedSynchronizer, the way CountDownLatch is built. AQS
// keeps the queue, parks and wakes the threads; this class only says what its int state means (0 closed, 1 open)
// and when a shared acquire may succeed. It is the BooleanLatch of the AQS Javadoc with a timed await added.
public final class ReadyGate {

    private final Sync sync = new Sync();

    public void open() {
        sync.releaseShared(1); // sets the state, then AQS wakes the first waiter, which wakes the next, and so on
    }

    public boolean isOpen() {
        return sync.isOpen();
    }

    public void await() throws InterruptedException {
        sync.acquireSharedInterruptibly(1);
    }

    public boolean await(Duration timeout) throws InterruptedException {
        return sync.tryAcquireSharedNanos(1, timeout.toNanos());
    }

    // Shared mode: any number of threads may pass once the gate is open, so acquire never takes anything away.
    private static final class Sync extends AbstractQueuedSynchronizer {

        boolean isOpen() {
            return getState() != 0;
        }

        @Override
        protected int tryAcquireShared(int ignored) {
            return isOpen() ? 1 : -1; // negative: fail and queue; positive: pass, and the next waiter may pass too
        }

        @Override
        protected boolean tryReleaseShared(int ignored) {
            setState(1); // a volatile write: what the opener did before open() is visible to every thread let through
            return true; // true: wake the waiters
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s02/ReadyGate.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s02/ReadyGate.java)</sub>

The class is the `BooleanLatch` of the AQS Javadoc's usage examples with a timed `await` added [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html). Compared with the `wait`/`notifyAll` version in 11 §7, there is no loop, no lock and no timeout arithmetic in the class: AQS's acquire loop is the guarded block. In application code, use `CountDownLatch(1)` instead ([§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)); the point of writing it is to see that a JDK synchronizer is this small.

The last example shows `signal` moving a waiter between the two queues. The approach: park a thread in `await`, then, while holding the lock, check which queue it is in before and after `signal()`.

1. The waiter locks and awaits a flag in a loop; the test waits until it is `WAITING`.
2. The test takes the lock: the waiter's blocker is the `ConditionObject` and it is not in the lock's queue.
3. The test sets the flag and signals: the waiter has left the condition queue and is now queued for the lock, which the test still holds, so `await` has not returned.
4. Only after the test unlocks does the waiter finish.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java
@Test
@DisplayName("M12 §2 · signal moves the waiter from the condition queue to the lock queue; it runs after unlock")
void signalMovesTheWaiterToTheLockQueue() throws InterruptedException {
    ReentrantLock lock = new ReentrantLock();
    Condition changed = lock.newCondition();
    AtomicBoolean ready = new AtomicBoolean(); // guarded by lock
    AtomicBoolean returned = new AtomicBoolean();
    Thread waiter = Threads.startDaemon("waiter", () -> {
        awaitFlag(lock, changed, ready);
        returned.set(true);
    });
    ThreadStates.awaitState(waiter, Thread.State.WAITING);

    lock.lock();
    try {
        assertThat(LockSupport.getBlocker(waiter).getClass().getName())
                .isEqualTo("java.util.concurrent.locks.AbstractQueuedSynchronizer$ConditionObject");
        assertThat(lock.hasQueuedThread(waiter)).isFalse(); // in the condition queue only
        ready.set(true);
        changed.signal();

        assertThat(lock.hasWaiters(changed)).isFalse();
        assertThat(lock.hasQueuedThread(waiter)).isTrue(); // now queued for the lock, which this thread holds
        assertThat(returned).isFalse(); // await cannot return before it holds the lock again
    } finally {
        lock.unlock();
    }
    Threads.joinAll(Threads.DEFAULT_BOUND, waiter);

    assertThat(returned).isTrue();
}
```

### Failure modes and operations

- **`await` under `if` instead of `while`.** A spurious wake-up, a `signalAll` meant for another predicate, or a barging thread that took the item between the signal and the reacquire lets the thread run with its condition false: a `take` that removes from an empty list, a producer that overfills [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html). Nothing fails at the `await`; the damage appears later as an exception or corrupted state. [Exercise 11.2](11-concurrency-threads-and-jmm.md#ex11-2)'s tests catch the `if` version by forcing a wake-up that changes nothing.
- **Signalling the wrong condition, or forgetting to signal.** A path that changes the state and does not signal the condition its waiters use (an early `return`, a `remove` method added later that frees a slot without `spaceFree.signal()`) leaves threads parked although they could proceed. If every thread ends up waiting, the service hangs with idle CPU, every thread `WAITING` on a `ConditionObject`, and no deadlock for `findDeadlockedThreads()` to report, because a condition wait is not an acquire [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html). Timed waits (`awaitNanos`) turn such a bug into latency instead of a hang, which is one reason the flusher above waits with a limit.
- **`signal()` where the waiters are not interchangeable.** If threads waiting for different predicates share one condition (producers of large and small items, readers of different keys), `signal()` can wake one whose predicate is still false; it waits again, and the signal that would have released another thread is spent: the lost wake-up of [11 §7](11-concurrency-threads-and-jmm.md#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups) on a smaller scale. Give each predicate its own condition, or use `signalAll()`.
- **`signalAll()` under load.** Correct but not free: every waiter moves to the lock queue and must reacquire the lock one at a time, re-check and, usually, wait again, so a change that can serve one thread costs a wake-up and a lock hand-off per waiter [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java) (`doSignal` with `all`). With hundreds of waiters this is the herd of the opening; separate conditions with `signal()` remove it.
- **`awaitUninterruptibly` in code that must stop.** Shutdown interrupts the thread, the wait continues, and the thread ends only if someone signals [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java). Use `await` or `awaitNanos` on every path a shutdown or a cancelled request must be able to end.
- **Hand-written `park` loops.** A loop that parks until a plain (non-`volatile`) flag changes may never see the change; "orderings of calls to these methods are maintained with respect to volatile variable accesses, but not necessarily non-volatile variable accesses" [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html). A loop that ignores the interrupt status spins at full CPU once its thread is interrupted, because in HotSpot `park` keeps returning at once while the status is set [Lab: LockSupportTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/LockSupportTest.java); the Javadoc's `FIFOMutex` example clears the status with `Thread.interrupted()` inside the loop and restores it on the way out for this reason [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html). And a library call inside the loop that itself parks and is unparked can consume the permit meant for the loop, a "lost unpark" [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html).
- **Operations.** There are no JVM flags for conditions or AQS; the knobs are the code's: which waiting method, its timeout, and the lock's fairness, which also decides the order in which signalled threads get the lock back ("for *fair* locks favors those threads that have been waiting the longest") [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). To observe, export `getWaitQueueLength(condition)` as a gauge: it must be called with the lock held and "serves only as an upper bound on the actual number of waiters", so it is for monitoring, not control [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). In a thread dump, many threads parked on one `ConditionObject` with nobody holding the lock is a missing or misdirected signal; many threads parked on one `Sync` is lock contention ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). Conditions, like locks, exist inside one JVM, so a restart drops every waiter, and two instances of a service never signal each other.

> [!NOTE]
> **Version notes.** Java 5: `Condition`, `LockSupport` and `AbstractQueuedSynchronizer` added with `java.util.concurrent.locks` [Src: JDK 25, java.util.concurrent.locks.LockSupport](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/LockSupport.java) (`@since 1.5`). Java 6: the blocker forms `park(Object)`, `parkNanos(Object, long)`, `parkUntil(Object, long)` and `getBlocker`, plus `AbstractOwnableSynchronizer` and `AbstractQueuedLongSynchronizer` (`@since 1.6` in the same sources). Java 14: `LockSupport.setCurrentBlocker` (`@since 14`), and AQS's internals rewritten: the JDK 13 source tracks each node with a `waitStatus` field whose values are `SIGNAL` (−1), `CONDITION` (−2), `PROPAGATE` (−3) and `CANCELLED` (1), the JDK 14 source with status bits `WAITING`, `COND` and `CANCELLED`, and untimed condition waits block through `ForkJoinPool.managedBlock` [Changed in Java 14: AQS queue nodes and condition waits rewritten] [Src: JDK 13, AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-13%2B33/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java) [Src: JDK 14, AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-14%2B36/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java). Articles that explain AQS with `waitStatus` and `SIGNAL` describe the Java 8 and 11 code; the public API and its contracts did not change. Java 21: virtual threads final [Doc: JEP 444](https://openjdk.org/jeps/444); `LockSupport.park` on a virtual thread unmounts it, as the JDK 25 source shows [Src: JDK 25, java.util.concurrent.locks.LockSupport](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/LockSupport.java) ([14](14-concurrency-virtual-threads.md)). Java 25 (default): as Java 14 for everything in this section.

### Best practices and anti-patterns

- **Use a `BlockingQueue`, `CountDownLatch` or `Semaphore` before writing your own conditions**, because the JDK classes are these exact patterns, tested, with timeouts and interruption already right; the `Condition` Javadoc itself says its bounded-buffer example has no reason to exist next to `ArrayBlockingQueue` [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html).
- **Give each kind of waiting thread its own `Condition`**, because then every waiter of a condition waits for the same predicate and `signal()` becomes safe, instead of `signalAll()` waking everyone [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java).
- **Always `await` in a `while` loop that re-tests the predicate**, because spurious wake-ups are permitted and a barging thread can consume what the signal announced [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html).
- **Use `signal()` only when one change enables at most one waiter and all waiters of the condition are interchangeable; otherwise `signalAll()`**, because a `signal()` that wakes the wrong thread is lost, and a `signalAll()` that wakes too many only costs time.
- **Signal on every path that changes the predicate, while holding the lock**, because a forgotten signal leaves threads parked with nothing to report it, and signalling without the lock throws `IllegalMonitorStateException` [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java).
- **Prefer `awaitNanos` in a loop with the returned time to `await(time, unit)` in a loop**, because `awaitNanos` hands back the time left, so a wake-up that changes nothing does not restart the full timeout [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html).
- **Keep the `catch (InterruptedException e)` of an `await` inside the `try` whose `finally` unlocks, and restore or propagate the interrupt**, because `await` throws only after it holds the lock again, and the exception cleared the status [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java).
- **Do not call `LockSupport.park` in application code**; if you build a synchronizer, extend AQS in a private nested class, because AQS already handles the permit, the queue, cancellation, timeouts and interruption that a hand-written park loop gets wrong [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html).
- **When you must park, use the blocker forms with `this`**, because the blocker is what a thread dump and `getBlocker` show, and a bare `park()` leaves the reader of the dump guessing [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html).
- **Never synchronize on a `Condition` or call its `wait`/`notify`**, because its monitor "has no specified relationship" with the `Condition`'s own methods, so mixing them coordinates nothing [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html).
- **Security:** bound every wait that a request thread can reach (`awaitNanos`, a timed `offer`/`poll`, `tryAcquire(timeout)`), because a wait without a limit lets one client that stops reading, or a flood of requests during an outage, park every request thread on one condition, a denial of service that needs no exploit.

### Misconceptions and traps

- **"A `Condition` removes the need for the `while` loop."** Correction: the loop stays; spurious wake-ups are permitted, and a signalled thread competes for the lock with threads that never waited [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html). Why it exists: separate conditions do remove the *wrong kind* of wake-up, and that is mistaken for removing every unwanted one.
- **"`signal()` hands the lock to the waiting thread."** Correction: it moves the waiter from the condition queue to the lock's queue; the waiter runs only after the signalling thread unlocks and the waiter wins the lock [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java). Why it exists: "signal" suggests a hand-off, and a waiter that seems to "wake up" right after the `unlock` hides the queue in between.
- **"An `unpark` before the `park` is lost, like a `notify` before the `wait`."** Correction: the permit remembers it, so the next `park` returns at once; only extra `unpark`s are dropped, because there is at most one permit [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html) [Lab: LockSupportTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/LockSupportTest.java). Why it exists: `notify` really is lost when nobody waits ([11 §7](11-concurrency-threads-and-jmm.md#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)), and `park`/`unpark` look like its low-level twin.
- **"`park` throws `InterruptedException` like `sleep`."** Correction: it returns without telling why, and leaves the interrupt status set; the caller must check it [Lab: LockSupportTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/LockSupportTest.java). Why it exists: every other blocking call in the JDK that responds to interruption does so by throwing.
- **"Threads waiting for a `ReentrantLock` or a condition are `BLOCKED`."** Correction: they are parked, so `WAITING` or `TIMED_WAITING`; `BLOCKED` means waiting for a monitor [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html) [Lab: ReadyGateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ReadyGateTest.java). Why it exists: in everyday speech a thread stuck on a lock is "blocked", and dashboards that count only `BLOCKED` threads then miss all explicit-lock contention.
- **"AQS is a lock."** Correction: it is a framework that implements no synchronization interface; locks, semaphores and latches are built on it by giving its `int` state a meaning [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html). Why it exists: it appears in every lock's stack trace and class name (`ReentrantLock$NonfairSync`), so it is taken for the lock itself.
- **"AQS waiters spin on the CPU."** Correction: AQS parks waiting threads; it only retries `tryAcquire` a bounded number of times when a woken first thread loses to a newcomer ("Except in this case, AQS locks do not spin") [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java). Why it exists: "CLH queue" is known as a spinlock design, and the AQS queue is a variant of it.

Drilled in [Q12.05](#q12-05), [Q12.06](#q12-06) and [Q12.07](#q12-07).

## 3. `ReadWriteLock` and `StampedLock`: shared reads and optimistic reads
<!-- TASK: SEC-M12-03 -->
### The problem it solves

An API gateway sends every request to a backend chosen by tenant: a routing table of a few thousand entries, read on every request (several thousand reads per second across 200 request threads) and replaced about once a minute, when the configuration service publishes a change. The first version guards the table with one `ReentrantLock` ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)). That is correct, and it makes every lookup wait for every other lookup, although none of them changes anything: two reads never conflict, yet a mutual-exclusion lock lets only one thread in at a time. When a refresh is slow, because it parses a large document while holding the lock, every request thread queues behind it, and the gateway's latency jumps once a minute.

What the table needs is a lock that knows the difference between reading and writing: any number of readers at once, a writer alone. `java.util.concurrent.locks.ReadWriteLock` is that contract and `ReentrantReadWriteLock` its implementation. `StampedLock` (Java 8) goes one step further for very short reads: an *optimistic read* that takes no lock at all, reads the fields, and then checks whether a writer came by in the meantime. Both come with rules that a plain lock does not have (a reader cannot become a writer, a `StampedLock` is not reentrant, an optimistic read may see garbage until it is checked), and both can be *slower* than a plain lock when the reads are tiny. This section teaches when each one pays off, and the simpler design that often beats both.

### Mental model

A `ReadWriteLock` is a museum room with a sign on the door. Visitors (readers) may enter while other visitors are inside; the restorer (the writer) may enter only when the room is empty, and while the restorer works nobody else enters. A visitor already in the room who decides to restore a painting cannot just start: they must leave, wait for the room to empty, and come back as the restorer. If they wait *inside* for the room to empty, they wait for themselves, forever. The restorer, on the other hand, may put on a visitor badge before taking off the work clothes, so there is never a moment when another restorer could slip in: that is a downgrade.

A `StampedLock` adds a third way in: looking through the window. The visitor notes the number on a counter above the door (the *stamp*), looks at the painting from outside, and then checks the counter again. Every restorer who enters changes the number. If the number is the same, what the visitor saw was a picture nobody touched; if it changed, the visitor saw something that may have been half repainted and must look again, this time from inside the room. Looking through the window costs nothing and blocks no one, but nothing seen through it may be trusted before the second look at the counter.

```mermaid
sequenceDiagram
    participant R as Reader
    participant L as StampedLock
    participant W as Writer
    R->>L: tryOptimisticRead() returns stamp s
    R->>R: copy x and y into locals (no lock held)
    W->>L: writeLock()
    W->>W: change x and y
    W->>L: unlockWrite()
    R->>L: validate(s) returns false
    R->>L: readLock()
    R->>R: copy x and y again
    R->>L: unlockRead()
    R->>R: use the copies
```

What to notice: the reader held nothing while it copied the fields, so the writer did not wait for it; the copies taken before `validate` may mix old and new values, so the reader does nothing with them except throw them away; and only the copies taken under the read lock (or before a `validate` that returned `true`) are used.

### How it actually works

**The `ReadWriteLock` contract.** A `ReadWriteLock` "maintains a pair of associated locks, one for read-only operations and one for writing. The read lock may be held simultaneously by multiple reader threads, so long as there are no writers. The write lock is exclusive" [Doc: Java 25 API, ReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReadWriteLock.html). Both are ordinary `Lock`s, used with the `lock()`-then-`try`/`finally` idiom of [§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized). The memory effect is the one a reader needs: "a thread successfully acquiring the read lock will see all updates made upon previous release of the write lock" [Doc: Java 25 API, ReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReadWriteLock.html). In the lab, while one thread held the read lock, a second thread's `readLock().tryLock()` succeeded and `getReadLockCount()` was 2; a thread asking for the write lock in the meantime was `WAITING` and queued, and it got the lock as soon as the reader left [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java).

**Whether it pays off.** The interface's own Javadoc is the best summary of the trade-off: whether a read-write lock beats a mutual-exclusion lock "depends on the frequency that the data is read compared to being modified, the duration of the read and write operations, and the contention for the data"; a collection "initially populated with data and thereafter infrequently modified, while being frequently searched … is an ideal candidate"; but "if the read operations are too short the overhead of the read-write lock implementation (which is inherently more complex than a mutual exclusion lock) can dominate the execution cost", and "only profiling and measurement will establish whether the use of a read-write lock is suitable" [Doc: Java 25 API, ReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReadWriteLock.html). The source shows why short reads suffer. In JDK 25 every read acquire is a compare-and-set on the one `state` word that all readers share (`compareAndSetState(c, c + SHARED_UNIT)`), every release another, and each reader also updates its own hold count, kept in a `ThreadLocal` with a one-entry cache for the last reader [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java) (`tryAcquireShared`, `HoldCounter`, `cachedHoldCounter`). Readers never wait for one another, but they all write the same memory location, so on many cores a single `Map.get` behind a read lock is dominated by that shared counter ([§7](#7-contention-longadder-striping-and-false-sharing-contended) explains why a contended word is expensive). The read-write lock wins when the read section is long (a scan, a search in a large sorted structure, a computation over the data) and writes are rare.

**`ReentrantReadWriteLock`: reentrancy, downgrade, no upgrade.** "This lock allows both readers and writers to reacquire read or write locks in the style of a `ReentrantLock`"; "a writer can acquire the read lock, but not vice-versa"; "downgrading from the write lock to a read lock" works "by acquiring the write lock, then the read lock and then releasing the write lock. However, upgrading from a read lock to the write lock is **not** possible", and "if a reader tries to acquire the write lock it will never succeed" [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html). The reason is in the semantics, not the implementation: two readers who both want to upgrade would each wait for the other to leave, so the lock refuses the move for everyone. In the lab, a thread holding the read lock got `false` from the write lock's `tryLock()` and from `tryLock(100 ms)`, although no other thread held anything, and `true` from the same call once it had released its read hold; a reader that called `writeLock().lockInterruptibly()` parked (`WAITING`, queued) with nobody able to wake it and left only when interrupted; and a thread that took the write lock, then the read lock, then released the write lock still held a read hold, while another thread could take the read lock but not the write lock [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java). Hold counts are per thread and per mode (`getReadHoldCount`, `getWriteHoldCount`; `getReadLockCount` counts every reader's holds), and unlocking a lock the thread does not hold throws `IllegalMonitorStateException` for both locks [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java). Only the write lock has conditions: "`readLock().newCondition()` throws `UnsupportedOperationException`" [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html), which the lab confirms [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java). Both locks support `lockInterruptibly` and the timed `tryLock` [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html).

**Who goes first: readers, writers and fairness.** "This class does not impose a reader or writer preference ordering for lock access." In the default non-fair mode "the order of entry to the read and write lock is unspecified", and "a nonfair lock that is continuously contended may indefinitely postpone one or more reader or writer threads, but will normally have higher throughput than a fair lock". In fair mode, threads "contend for entry using an approximately arrival-order policy": when the lock is released, either the longest-waiting writer gets the write lock or a group of readers that waited longer than every writer gets the read lock, and a new reader blocks "if either the write lock is held, or there is a waiting writer thread" [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html). The non-fair mode is not a free-for-all either. Its `NonfairSync` lets writers always barge (`writerShouldBlock` returns `false`), and makes a new reader queue when the thread at the head of the wait queue is a writer, "as a heuristic to avoid indefinite writer starvation"; the comment calls it "only a probabilistic effect", because a writer queued behind other waiting readers is not seen [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java) (`NonfairSync.readerShouldBlock`, `apparentlyFirstQueuedIsExclusive`). In the lab, with one reader holding the lock and a writer queued, a new reader's `lock()` parked behind the writer although only a reader held the lock, while `readLock().tryLock()` from the test thread succeeded at once [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java): the untimed `tryLock()` methods "do not honor this fair setting and will immediately acquire the lock if it is possible, regardless of waiting threads" [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html), the same exception as `ReentrantLock`'s in [§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized).

**How the two locks share one state.** `ReentrantReadWriteLock` is one AQS synchronizer ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)) used in both modes: the write lock is an exclusive acquire, the read lock a shared one. In JDK 25 its `Sync` extends `AbstractQueuedLongSynchronizer` and splits the `long` state into two `int` halves: "the lower one representing the exclusive (writer) lock hold count, and the upper the shared (reader) hold count" (`SHARED_SHIFT = 32`), with a maximum of `Integer.MAX_VALUE` holds of each kind; exceeding it throws an `Error` ("Maximum lock count exceeded") [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java). Through JDK 24 the same design packed both counts into AQS's `int` state, 16 bits each, so the limit was 65535 of each [Src: JDK 24, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-24-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java) (`SHARED_SHIFT = 16`; the class Javadoc names "65535 recursive write locks and 65535 read locks"). Because readers and writers wait in the same queue, a writer's waiter parks on the lock's `Sync` like any AQS waiter, which is what a thread dump shows as `ReentrantReadWriteLock$NonfairSync` ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).

**`StampedLock`: three modes and a stamp.** `StampedLock` is "a capability-based lock with three modes for controlling read/write access"; its acquisition methods return a `long` stamp, the "try" forms return 0 on failure, and "lock release and conversion methods require stamps as arguments, and fail if they do not match the state of the lock" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html). *Writing* (`writeLock`, `unlockWrite`) and *reading* (`readLock`, `unlockRead`) behave like a read-write lock. *Optimistic reading* is the new part: "`tryOptimisticRead` returns a non-zero stamp only if the lock is not currently held in write mode", and "`validate` returns true if the lock has not been acquired in write mode since obtaining a given stamp" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html). Underneath it is a sequence lock (seqlock): the source describes "a sequence number that is odd when write-locked and even otherwise", with a small reader count beside it (7 bits, "127 readers", plus an overflow word), and `validate` only compares the stamp's version bits with the current state's after a load fence (`U.loadFence(); return (stamp & SBITS) == (state & SBITS)`) [Src: JDK 25, java.util.concurrent.locks.StampedLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/StampedLock.java). That is why an optimistic read is so cheap: it reads one `volatile` field twice and writes nothing, so readers do not contend with each other at all. In the lab, an optimistic stamp stayed valid across a read lock taken and released, became invalid the moment a writer held the lock (and `tryOptimisticRead()` then returned 0), stayed invalid after the writer left, and `validate(0)` was always `false` [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java).

**What an optimistic read may see.** "Fields read while in optimistic read mode may be wildly inconsistent", so "optimistic read sections should only read fields and hold them in local variables for later use after validation"; the Javadoc warns in particular about reading a reference and then following it ("first reading an object or array reference, and then accessing one of its fields, elements or methods"), which can hit a half-built or replaced object [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html). The memory guarantee is conditional: "actions prior to the most recent write mode unlock action are guaranteed to happen-before those following a `tryOptimisticRead` only if a later `validate` returns true; otherwise there is no guarantee that the reads between `tryOptimisticRead` and `validate` obtain a consistent snapshot" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html). Those unvalidated reads are a data race in the sense of [11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before): each field may show an older or a newer value independently of the other, and a non-`volatile` `double` or `long` may even be read half from one write and half from another [Doc: JLS 25 §17.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.7); the pattern is correct only because nothing computed from them escapes before `validate`. What the lab asserts is the invariant of the correct pattern, never the race: three readers using validate-and-fall-back while a writer moved a point 20,000 times along the line x = y never saw a point off that line, in 20 of 20 repetitions in each of 3 runs [Lab: StampedPointTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedPointTest.java).

**What `StampedLock` is not.** It is not reentrant: "they are not reentrant, so locked bodies should not call other unknown methods that may try to re-acquire locks" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html). In the lab, the thread holding the write stamp got 0 from its own `tryWriteLock()` and `tryReadLock()`, and a thread that called `writeLockInterruptibly()` while holding the write lock parked waiting for itself until it was interrupted [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java). It has no owner: "unlike most `Lock` implementations, StampedLocks have no notion of ownership. Locks acquired in one thread can be released or converted in another" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html); in the lab a second thread released the first thread's write stamp, and unlocking with a stale or wrong-mode stamp threw `IllegalMonitorStateException` [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java). It is not a `Lock` and has no conditions: it "does not directly implement the `Lock` or `ReadWriteLock` interfaces", but offers the views `asReadLock()`, `asWriteLock()` and `asReadWriteLock()`, whose `newCondition()` throws `UnsupportedOperationException` [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html) [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java). And it promises no scheduling policy: it "does not consistently prefer readers over writers or vice versa", and "all 'try' methods are best-effort" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html); the source adds that `writeLock` and `readLock` first try one unconditional compare-and-set and "may 'barge' their way in" ahead of queued threads, while queued waiters follow "a mainly-FIFO scheme" [Src: JDK 25, java.util.concurrent.locks.StampedLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/StampedLock.java). Its waiting threads park, like AQS waiters, though `StampedLock` keeps its own CLH-style queue rather than extending AQS [Src: JDK 25, java.util.concurrent.locks.StampedLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/StampedLock.java).

**Conversions.** `tryConvertToWriteLock(stamp)` "attempts to 'upgrade' a mode, returning a valid write stamp if (1) already in writing mode (2) in reading mode and there are no other readers or (3) in optimistic read mode and the lock is available"; `tryConvertToReadLock` and `tryConvertToOptimisticRead` go the other ways [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html). So `StampedLock` *can* upgrade a read, which `ReentrantReadWriteLock` cannot, but only when the caller is the sole reader, and a failed conversion returns 0 for the caller to handle (release and take the write lock). In the lab, a sole reader's stamp converted to a write stamp in one step, the same call with a second reader present returned 0, and converting a valid optimistic stamp produced a write stamp that invalidated the optimistic stamp it came from [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java). The static checks `isWriteLockStamp`, `isReadLockStamp`, `isLockStamp` and `isOptimisticReadStamp` (`@since 10`) let a `finally` block release whatever mode the stamp ended in [Src: JDK 25, java.util.concurrent.locks.StampedLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/StampedLock.java).

**The simpler alternative: swap an immutable snapshot.** For data that is replaced as a whole, like the routing table of the opening, neither lock is needed: build a new immutable map, publish it through a `volatile` field (or an `AtomicReference`), and let readers read the field. Readers then take no lock and write no shared memory, and the `volatile` write and read give the happens-before edge that makes the whole map visible ([11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity), [11 §10](11-concurrency-threads-and-jmm.md#10-safe-publication-final-fields-and-double-checked-locking)). It is the copy-on-write idea that `CopyOnWriteArrayList` applies to lists ([§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues)). A read-write lock is the right tool when the data is updated *in place* (a large map whose entries change one at a time, a structure too big to copy on every change), and `StampedLock` when a few primitive fields are read far more often than they change and the read must not write shared memory.

### Code

The first example is the routing table. The approach: a `ReentrantReadWriteLock` lets lookups share the table; a lookup that finds the table stale reloads it under the write lock and downgrades, because it cannot upgrade.

1. `route` takes the read lock and checks `stale`.
2. If the table is stale, it releases the read lock first: asking for the write lock while holding the read lock would wait forever.
3. `reloadAndDowngrade` takes the write lock and checks `stale` again, because another reader may have reloaded between the unlock and the lock.
4. After reloading, it takes the read lock *before* releasing the write lock (the downgrade), so no writer can change the routes between the reload and the read.
5. The method either returns holding the read lock or throws holding nothing, so `route` needs one `try`/`finally` for the read, and a failed load leaves no lock held.

```java
package dev.interview.concurrency.m12.s03;

import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

// M12 §3: a read-mostly routing table. Thousands of route() calls per second share the read lock; a reload, rare,
// takes the write lock. A reader that finds the table stale cannot upgrade its read lock, so it releases it, takes
// the write lock, checks again, reloads, and downgrades (read lock taken before the write lock is released), so
// the routes it then reads are the ones it loaded.
public final class RoutingTable {

    private final ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();
    private final Lock read = rwl.readLock();
    private final Lock write = rwl.writeLock();
    private final RouteSource source;
    private Map<String, String> routes = Map.of(); // guarded by rwl
    private boolean stale = true; // guarded by rwl

    public RoutingTable(RouteSource source) {
        this.source = source;
    }

    // Returns the backend for a tenant, or null if it has no route. Loads the table first if it is stale.
    public String route(String tenant) {
        read.lock();
        if (stale) {
            read.unlock(); // a reader cannot upgrade: asking for the write lock now would wait forever
            reloadAndDowngrade(); // returns holding the read lock, or throws holding nothing
        }
        try {
            return routes.get(tenant);
        } finally {
            read.unlock();
        }
    }

    // The next route() call reloads the table.
    public void invalidate() {
        write.lock();
        try {
            stale = true;
        } finally {
            write.unlock();
        }
    }

    // For tests and metrics: how many read holds exist right now, and whether a writer holds the lock.
    int readLockCount() {
        return rwl.getReadLockCount();
    }

    boolean isWriteLocked() {
        return rwl.isWriteLocked();
    }

    private void reloadAndDowngrade() {
        write.lock();
        try {
            if (stale) { // check again: another reader may have reloaded between our unlock and our lock
                routes = Map.copyOf(source.load());
                stale = false;
            }
            read.lock(); // downgrade: a writer may take the read lock
        } finally {
            write.unlock(); // still holding the read lock, so no writer can change routes before we read them
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s03/RoutingTable.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s03/RoutingTable.java)</sub>

In the lab, eight threads released together by a barrier onto a stale table caused exactly one load, and all eight got the right backend, in 20 of 20 repetitions in each of 3 runs; `invalidate()` made the next call reload; and a load that threw propagated its exception with no read or write hold left, so the next call loaded again [Lab: RoutingTableTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/RoutingTableTest.java). For this table, whose refresh replaces everything, the `volatile` snapshot of the last part of How it works is simpler and cheaper: the class is here to show the upgrade rule and the downgrade, which appear whenever a read-write lock guards data that readers sometimes have to repair.

The second example is the `StampedLock` Javadoc's point, as a vehicle position that a dispatcher reads far more often than the GPS feed moves it. The approach: try the optimistic read first and fall back to a read lock only when a write got in the way.

1. `moveTo` takes the write lock, sets both fields, and unlocks with the stamp it got.
2. `coordinates` takes an optimistic stamp (0 if a writer holds the lock) and copies both fields into locals, doing nothing else with them.
3. If `validate(stamp)` is `true`, no write happened since the stamp, so the two copies belong to the same move: return them.
4. Otherwise it counts a fallback and reads again under `readLock()`, which waits for the writer.

```java
package dev.interview.concurrency.m12.s03;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.StampedLock;

// M12 §3: the StampedLock Javadoc's Point, as a vehicle position that a dispatcher reads far more often than the
// GPS feed moves it. Reads first try an optimistic read: copy the fields into locals, then validate the stamp. Only
// if a write happened in between (or is in progress) does the read fall back to a real read lock.
public final class StampedPoint {

    public record Coordinates(double x, double y) {}

    private final StampedLock lock;
    private final AtomicLong fallbackReads = new AtomicLong(); // how often the optimistic read failed
    private double x; // guarded by lock
    private double y; // guarded by lock

    public StampedPoint() {
        this(new StampedLock());
    }

    StampedPoint(StampedLock lock) { // tests pass a lock they can hold themselves
        this.lock = lock;
    }

    public void moveTo(double newX, double newY) {
        long stamp = lock.writeLock();
        try {
            x = newX;
            y = newY;
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    public Coordinates coordinates() {
        long stamp = lock.tryOptimisticRead(); // 0 if a writer holds the lock right now
        double currentX = x; // possibly racy reads: only copied, never acted on before validate
        double currentY = y;
        if (lock.validate(stamp)) { // no write since the stamp: the two copies belong together
            return new Coordinates(currentX, currentY);
        }
        fallbackReads.incrementAndGet();
        return readLocked();
    }

    public long fallbackReads() {
        return fallbackReads.get();
    }

    private Coordinates readLocked() {
        long stamp = lock.readLock();
        try {
            return new Coordinates(x, y);
        } finally {
            lock.unlockRead(stamp);
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s03/StampedPoint.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s03/StampedPoint.java)</sub>

In the lab, with no writer, 1,000 reads took no lock (the fallback count stayed 0); with the test holding the write lock, a read parked in `readLock()` (`WAITING`, fallback count 1) and returned the point as soon as the write lock was released [Lab: StampedPointTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedPointTest.java). The fallback count is worth exporting as a metric: if most reads fall back, writes are too frequent for optimistic reading, and a plain read-write lock or a snapshot would do better. The Javadoc's version loops back to the read lock with a labelled `continue` and releases in `finally` with `isReadLockStamp`; the two-path version above does the same with fewer moving parts, because the read under the lock always succeeds.

The last example shows the non-fair mode's writer heuristic, the reason readers do not starve a writer forever by default. The approach: hold the read lock in one thread, queue a writer, then send a new reader and see where it ends up.

1. A first reader takes the read lock and holds it.
2. A writer asks for the write lock and parks: it is first in the queue.
3. A late reader asks for the read lock. Only a reader holds the lock, so it could share it, but it parks behind the writer.
4. The untimed `tryLock()` ignores the queue and gets the read lock at once.
5. When the first reader leaves, the writer goes, then the late reader.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java
@Test
@DisplayName("M12 §3 · non-fair mode: a new reader queues behind a waiting writer, but readLock().tryLock() barges")
void newReaderQueuesBehindWaitingWriter() throws InterruptedException {
    ReentrantReadWriteLock rwl = new ReentrantReadWriteLock(); // non-fair, the default
    CountDownLatch release = new CountDownLatch(1);
    Thread firstReader = holdInAnotherThread("first-reader", rwl.readLock(), release);
    Thread writer = Threads.startDaemon("writer", () -> lockAndUnlock(rwl.writeLock()));
    ThreadStates.awaitState(writer, Thread.State.WAITING);
    Thread lateReader = Threads.startDaemon("late-reader", () -> lockAndUnlock(rwl.readLock()));
    try {
        // Only a reader holds the lock, yet the late reader parks: the head of the queue is a writer.
        ThreadStates.awaitState(lateReader, Thread.State.WAITING);
        assertThat(rwl.hasQueuedThread(lateReader)).isTrue();
        assertThat(rwl.getReadLockCount()).isEqualTo(1);

        assertThat(rwl.readLock().tryLock()).isTrue(); // untimed tryLock ignores the queue
        rwl.readLock().unlock();
    } finally {
        release.countDown();
    }
    Threads.joinAll(Threads.DEFAULT_BOUND, firstReader, writer, lateReader);
    assertThat(rwl.getReadLockCount()).isZero();
    assertThat(rwl.isWriteLocked()).isFalse();
}
```

### Failure modes and operations

- **The upgrade deadlock.** A thread that holds the read lock and calls `writeLock().lock()` waits for all readers to leave, itself included, and never returns; `lock()` ignores interrupts, so only a restart ends it [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html) [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java). Worse, every writer that arrives later queues behind it and, in non-fair mode, so do new readers, because the head of the queue is now a writer: one thread's mistake stops the whole data structure. The thread dump shows the thread `WAITING` on the lock's `Sync` in `writeLock().lock()`, called from code that took the read lock a few frames lower; nothing names it as a holder, because `ThreadMXBean` lists only the write lock under its owner's locked synchronizers, never a read hold, and `findDeadlockedThreads()` does not report it either, since there is no owner to follow [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java) ([§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection) covers the cycles it does find). It typically appears when a "refresh on read" path is added to code that already reads under the read lock.
- **Writer starvation, and reader starvation.** With many overlapping readers, a writer waits until the read count reaches zero. The non-fair heuristic stops *new* readers only while the writer is at the head of the queue, and the class says a continuously contended non-fair lock "may indefinitely postpone one or more reader or writer threads" [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html); long read sections (a slow report under the read lock) are what make it bite. Fair mode bounds the writer's wait, at the cost of throughput, and makes readers wait behind every queued writer. `StampedLock` gives no policy at all, and its `readLock`/`writeLock` may barge [Src: JDK 25, java.util.concurrent.locks.StampedLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/StampedLock.java). The symptom is a refresh that is "applied" minutes late, or a write latency that tracks read load; the evidence is a writer `WAITING` in `writeLock().lock()` with a non-zero `getReadLockCount()` and `getQueueLength()` growing.
- **Re-entering a `StampedLock`.** A method that holds the write stamp and calls a listener, a logger with a callback, or another public method of the same class that locks again deadlocks on itself, with no exception and no owner for a dump to name [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java). Keep `StampedLock` inside one small class whose locked bodies call nothing you do not own, as the Javadoc says it is designed for ("internal utilities in the development of thread-safe components") [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html).
- **Acting on unvalidated optimistic reads.** Code that divides by a field, indexes an array with it, follows a reference or allocates based on it before `validate` can throw (`ArithmeticException`, `ArrayIndexOutOfBoundsException`, `NullPointerException`) or loop on a value that never existed, because those reads are racy and "may be wildly inconsistent" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html). Such bugs appear only under concurrent writes, rarely, and pass every single-threaded test.
- **A lost stamp.** A `StampedLock` has no owner, so nothing releases a stamp that an exception skipped: the write lock stays taken, and every later reader and writer waits. Release in `finally`, and keep the stamp in a local variable, never a field another thread could overwrite. Releasing with the wrong stamp throws `IllegalMonitorStateException` [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java).
- **A read-write lock around a tiny read.** Under load the shared reader count becomes the bottleneck: every reader's acquire and release is a compare-and-set on the same word [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java), and "many read-write lock implementations still serialize all threads through a small section of code" [Doc: Java 25 API, ReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReadWriteLock.html). Adding cores then adds contention, not throughput ([§7](#7-contention-longadder-striping-and-false-sharing-contended)).
- **Operations.** There are no JVM flags; the knobs are the fairness constructor argument (default non-fair) [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html) and the choice of lock. For observability, `ReentrantReadWriteLock` offers `getReadLockCount()`, `isWriteLocked()`, `getQueueLength()` and `hasQueuedThreads()`, "designed for monitoring system state, not for synchronization control" [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html); `StampedLock` offers `isWriteLocked()`, `isReadLocked()` and `getReadLockCount()`, plus whatever fallback count the code keeps. Waiting threads of both are parked, so JFR's `jdk.ThreadPark` events show them, not `jdk.JavaMonitorEnter` ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)). Both locks exist in one JVM only; `StampedLock`s "always deserialize into initial unlocked state, so they are not useful for remote locking" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html), and two instances of a service share nothing (distributed locks are [27](27-redis.md)'s).

> [!WARNING]
> **Production scenario: the read-write lock that made the cache slower.** "We replaced `synchronized` with a `ReentrantReadWriteLock` on our product cache because it is 99% reads. On the 8-core staging box it looked fine; on the 64-core production hosts p99 latency got worse and CPU went up. Why?" Reasoning: each read is a single `HashMap.get`, so the cost is the lock itself, and with a read-write lock every read is two compare-and-sets on one shared state word plus a per-thread hold-count update [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java). With 64 cores hammering that word, the cache line that holds it moves between cores on every read ([§7](#7-contention-longadder-striping-and-false-sharing-contended)), and failed CASes retry. The interface Javadoc predicts exactly this: for short reads "the overhead of the read-write lock implementation … can dominate the execution cost" [Doc: Java 25 API, ReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReadWriteLock.html). Evidence: a CPU profile with the time in `ReentrantReadWriteLock$Sync.tryAcquireShared` and `tryReleaseShared` rather than in the map, few threads actually parked (readers rarely wait, they spin on CAS failures), and the same code faster on fewer cores. Fix: for a cache replaced as a whole, an immutable map in a `volatile` field; for one updated entry by entry, a `ConcurrentHashMap` ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)), whose reads take no lock at all; `StampedLock` optimistic reads if it must stay a few fields under one lock. Prevention: measure on the production core count before changing a lock, and keep the read-write lock for read sections long enough to matter.

> [!NOTE]
> **Version notes.** Java 5: `ReadWriteLock` and `ReentrantReadWriteLock` added with `java.util.concurrent.locks` (`@since 1.5`) [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java). Java 8: `StampedLock` (`@since 1.8`) [Src: JDK 25, java.util.concurrent.locks.StampedLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/StampedLock.java), delivered with the Java 8 concurrency updates of JEP 155, whose text announces "additional Lock and Future classes" without naming it [Doc: JEP 155](https://openjdk.org/jeps/155). Java 10: the static stamp checks `isWriteLockStamp`, `isReadLockStamp`, `isLockStamp` and `isOptimisticReadStamp` (`@since 10`, same source). Java 14: `StampedLock`'s queue rewritten alongside AQS's ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)): the JDK 13 source has `WNode` wait nodes and spin constants (`SPINS`, `HEAD_SPINS`), the JDK 14 source `ReaderNode` and `WriterNode` on the AQS-style queue [Changed in Java 14: StampedLock wait queue rewritten] [Src: JDK 13, StampedLock](https://github.com/openjdk/jdk/blob/jdk-13%2B33/src/java.base/share/classes/java/util/concurrent/locks/StampedLock.java) [Src: JDK 14, StampedLock](https://github.com/openjdk/jdk/blob/jdk-14%2B36/src/java.base/share/classes/java/util/concurrent/locks/StampedLock.java); the API did not change. Java 25: `ReentrantReadWriteLock`'s `Sync` moved from `AbstractQueuedSynchronizer` (16-bit counts, at most 65535 read holds and 65535 write holds) to `AbstractQueuedLongSynchronizer` (32-bit counts, at most `Integer.MAX_VALUE` of each) [Changed in Java 25: ReentrantReadWriteLock hold limit raised from 65535 to Integer.MAX_VALUE] [Src: JDK 24, ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-24-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java) [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java); code on Java 24 or earlier (Java 21 included) that nests read locks deeply (recursive traversals, one hold per level) can still hit "Maximum lock count exceeded" at 65536.

### Best practices and anti-patterns

- **Start with a plain lock, a `ConcurrentHashMap` or an immutable snapshot; move to a read-write lock only when measurement shows readers waiting for readers**, because a read-write lock costs more per acquire than a mutual-exclusion lock and wins only with long reads and rare writes [Doc: Java 25 API, ReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReadWriteLock.html).
- **For data replaced as a whole, publish a new immutable object through a `volatile` field instead of locking**, because readers then neither wait nor write shared memory, and the `volatile` edge makes the whole object visible ([11 §10](11-concurrency-threads-and-jmm.md#10-safe-publication-final-fields-and-double-checked-locking)).
- **Never ask for the write lock while holding the read lock: release the read lock, take the write lock, and re-check the condition**, because the upgrade waits forever and another thread may have done the work in between [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java) [Lab: RoutingTableTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/RoutingTableTest.java).
- **Downgrade by taking the read lock before releasing the write lock**, because that is the only order that keeps other writers out between the write and the read [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html).
- **Keep read sections free of writes to the guarded data**, because the read lock is shared: two readers that both "fix up" a field race each other exactly as without a lock.
- **Choose fair mode only when a bounded writer wait matters more than throughput**, because fairness makes every reader queue behind any waiting writer, and the default heuristic already keeps a queued writer at the head from being overtaken [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java).
- **In an optimistic read, copy fields into locals, validate, and only then use them; fall back to `readLock()` on failure**, because unvalidated reads may be inconsistent and the read lock always gives a consistent view [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html) [Lab: StampedPointTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedPointTest.java).
- **Do not follow references inside an optimistic read section**; validate after reading the reference and again after reading through it, or use the read lock, because the object may be replaced or half-initialized while you read it [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html).
- **Keep a `StampedLock` private to one small class and never call unknown code while holding a stamp**, because it is not reentrant and a callback that locks again deadlocks its own thread [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java).
- **Release every stamp in `finally`, from a local variable**, because there is no owner to release it on your behalf, and a lost write stamp blocks every thread that uses the lock.
- **Do not pick `StampedLock` when you need conditions, reentrancy, or a `Lock` to pass to other code**, because it has none of them; its `Lock` views throw on `newCondition()` [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java).
- **Security:** never expose a stamp outside the component (as a lease token in an API, a field another class can read), because stamps "are not cryptographically secure (i.e., a valid stamp may be guessable)" and a `StampedLock` lets any thread that presents a matching stamp release or convert the lock [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html); and bound the write-lock waits a request can trigger (`tryLock(timeout)`), because long read sections let a flood of requests delay writers without limit.

### Misconceptions and traps

- **"A read-write lock is always faster for read-heavy code."** Correction: only when read sections are long enough that readers would otherwise wait for each other; for short reads its shared reader count and extra bookkeeping make it slower than a plain lock, and the Javadoc says only measurement decides [Doc: Java 25 API, ReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReadWriteLock.html). Why it exists: "many readers at once" sounds like pure gain, and the cost of the shared counter is invisible in the code.
- **"You can upgrade a read lock to a write lock."** Correction: `ReentrantReadWriteLock` never allows it, and the attempt waits forever (`tryLock` returns `false`); `StampedLock.tryConvertToWriteLock` upgrades only a sole reader and returns 0 otherwise [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java) [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java). Why it exists: the reverse, downgrading, is allowed, and database locks do support shared-to-exclusive upgrades (with deadlocks the database detects and breaks).
- **"`StampedLock` is a faster drop-in `ReentrantReadWriteLock`."** Correction: it is not a `Lock`, not reentrant, has no owner and no conditions, takes and returns stamps, and gives no fairness option, so replacing one with the other changes the calling code and its failure modes [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html). Why it exists: both offer a read mode and a write mode, and `asReadWriteLock()` looks like an adapter for exactly that swap.
- **"An optimistic read is a lock."** Correction: it takes nothing and blocks no writer; it is a version number read before and checked after, and what was read in between may be inconsistent until `validate` returns `true` [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html) [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java). Why it exists: it is a method of a lock class and returns a stamp like the real locking methods do.
- **"Readers on a non-fair `ReentrantReadWriteLock` starve writers forever."** Correction: a new reader queues when a writer is at the head of the queue, which the source calls a heuristic against "indefinite writer starvation"; starvation remains possible under continuous contention, but it is not the default outcome [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java) [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java). Why it exists: textbook reader-preference locks do starve writers, and "non-fair" suggests no protection at all.
- **"A `ReentrantReadWriteLock` holds at most 65535 read locks."** Correction: that was the limit through Java 24; since Java 25 each count is 32 bits, so the limit is `Integer.MAX_VALUE` [Src: JDK 24, ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-24-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java) [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java). Why it exists: it was true for twenty years, and articles about the 16-bit split of AQS's `int` state still describe the old code.

Drilled in [Q12.08](#q12-08) and [Q12.09](#q12-09).
<!-- /TASK: SEC-M12-03 -->

## 4. Deadlock, livelock and starvation: conditions, lock ordering and detection
<!-- TASK: SEC-M12-04 -->
<!-- ledger: data-storage-md-01-07, honeywell-optum-md-01-26 -->
### The problem it solves

An inventory service keeps one `Warehouse` object per site, each guarded by its own `ReentrantLock` ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)), so that moves between different sites run in parallel. Moving stock locks the source warehouse, then the destination, takes the units from one and adds them to the other. It worked for months. Then a release added a nightly rebalancing job that moves stock back from the busy sites to the quiet ones, and the next morning two pods stopped answering stock moves. CPU was idle, memory was fine, no exception was logged, and a restart fixed it until it happened again a week later. One request thread was moving units from Bogotá to Lima and held Bogotá's lock; the rebalancer was moving units from Lima to Bogotá at the same moment and held Lima's lock. Each was waiting for the lock the other held, and neither would ever let go. Every later move that touched either warehouse queued behind them, until the request pool was full of threads waiting for locks that would never be released.

That is a **deadlock**: "two or more threads are blocked forever, waiting for each other" [Doc: The Java Tutorials, Deadlock](https://docs.oracle.com/javase/tutorial/essential/concurrency/deadlock.html). Nothing in the JVM notices it or ends it, and nothing in the code was wrong in isolation: each method took its locks correctly; only the *order* differed between the two paths. This section explains why such cycles form, the four conditions every deadlock needs and the technique that removes each one, how to find a deadlock from inside the process, and the two cousins that are not deadlocks but stop progress too: **livelock** and **starvation**, plus the **lock convoy** that makes a hot lock slower than one thread.

### Mental model

Draw every thread as a circle and add an arrow from a thread to the thread it is waiting for ("T1 waits for T2, because T2 holds the lock T1 wants"). That drawing is the *wait-for graph*. A thread waiting for a lock is fine as long as the arrows end somewhere: the last thread in the chain holds what it needs, finishes, releases, and the chain unwinds. A deadlock is the moment the arrows close into a loop. Every thread in the loop waits for the next, and nobody in it can ever finish to release anything.

A global lock order is a staircase that everyone climbs in the same direction. Every lock gets a number, and a thread may only ask for a lock with a higher number than the ones it holds. Then every arrow in the graph points "up", from a thread holding lower-numbered locks to a thread holding a higher-numbered one, and a chain of arrows that only goes up can never come back to where it started. Two people climbing the same staircase can wait for each other at a landing, but they can never block each other forever.

```mermaid
flowchart LR
    subgraph Opposite["Opposite order: a cycle"]
        direction LR
        T1["T1 holds A"] -->|"waits for B"| T2["T2 holds B"]
        T2 -->|"waits for A"| T1
    end
    subgraph Ordered["Global order: A before B"]
        direction LR
        U2["T2 holds nothing"] -->|"waits for A"| U1["T1 holds A, takes B"]
        U1 --> Done["T1 finishes and releases"]
    end
```

What to notice: with opposite orders each thread holds one lock and waits for the other, so the two arrows close a loop; with a global order T2 must ask for A *before* it holds anything, so it waits holding nothing, T1 gets B unopposed, and no arrow can ever lead back to T1.

Livelock is the corridor dance: two people trying to pass each other both step left, then both step right, again and again, busy and polite and never past each other [Doc: The Java Tutorials, Starvation and Livelock](https://docs.oracle.com/javase/tutorial/essential/concurrency/starvelive.html). Starvation is the person at the shop counter who is always overtaken: the queue moves, just never for them.

### How it actually works

**The language leaves deadlock to you.** The JLS is explicit: "The Java programming language neither prevents nor requires detection of deadlock conditions. Programs where threads hold (directly or indirectly) locks on multiple objects should use conventional techniques for deadlock avoidance, creating higher-level locking primitives that do not deadlock, if necessary" [Doc: JLS 25 §17.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.1). A thread `BLOCKED` on a monitor cannot be interrupted out of the wait ([11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy)), and `ReentrantLock.lock()` ignores interrupts too ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)), so a deadlock built from those waits lasts until the process ends. In the lab, two threads that took two `ReentrantLock`s in opposite order with `lockInterruptibly`, aligned by a barrier so that each held its first lock before asking for the second, deadlocked on every run: both were `WAITING`, `findDeadlockedThreads()` returned exactly their two ids, and interrupting them ended both waits with `InterruptedException` and left both locks free [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java). Interruption is the only way out the code itself can offer, and only for waits that accept it.

**The four conditions.** Coffman, Elphick and Shoshani's 1971 survey of deadlocks in operating systems named four conditions that must all hold at once for a deadlock to exist, and every prevention technique since works by removing one of them [Doc: Coffman, Elphick and Shoshani, "System Deadlocks", ACM Computing Surveys 3(2), 67–78, 1971](https://doi.org/10.1145/356586.356588). In Java terms:

| Condition | What it means with Java locks | Technique that removes it | What it costs |
|---|---|---|---|
| Mutual exclusion | A lock has one owner at a time (a monitor, a `ReentrantLock`, a write lock) | Do not lock: immutable snapshots, confinement, atomics and lock-free structures ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem), [11 §12](11-concurrency-threads-and-jmm.md#12-thread-safety-strategies-confinement-immutability-and-synchronization)) | Only works where the state fits one atomic variable or can be copied; multi-object invariants still need a lock |
| Hold and wait | A thread keeps the locks it has while it waits for another | Take all locks at once or none: `tryLock` the second lock, and on failure release the first before waiting; or one coarse lock for the whole operation | Retries and back-off (`tryLock`), or less parallelism (one coarse lock) |
| No preemption | Nobody can take a lock away from its owner | Let the waiter give up: timed `tryLock`, `lockInterruptibly` plus a cancelling caller | The caller must handle "did not get it" (retry, fail the request) |
| Circular wait | The wait-for graph can close a loop | A global lock order: every thread takes locks in the same order | Every code path must know and follow the order, including future ones |

The table's last column is design reasoning, not measurement. Lock ordering is the usual choice for a fixed small set of locks per operation, because it costs nothing at run time; timed `tryLock` with back-off is the choice when no order can be imposed (the locks belong to different modules, or the set is discovered while running).

**Breaking circular wait: a global order.** The order needs a key that is total, stable and unique: a database id, an account number, a warehouse id. The lab's `StockTransfers.move` always locks the warehouse with the lower id first, whatever the direction of the move; 8 threads making 2,000 moves each between 4 warehouses, in every direction at once, finished within the bound and conserved the total stock in 20 of 20 repetitions in each of 3 runs [Lab: StockTransfersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/StockTransfersTest.java). When objects have no natural key, `System.identityHashCode` is tempting, but it is not unique: `Object.hashCode` returns distinct integers for distinct objects only "as far as is reasonably practical", and the contract states that unequal objects need not produce distinct hash codes [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java) (`hashCode`; `identityHashCode` returns the same value [Src: JDK 25, java.lang.System](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/System.java)). Two objects with equal identity hashes have no order between them, so the usual fallback takes a third, global "tie-breaker" lock first in that rare case, which makes the two inner acquisitions safe whatever their order. The lab's mover refuses two different warehouses with the same id with an `IllegalArgumentException` rather than guess an order [Lab: StockTransfersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/StockTransfersTest.java). A move from a warehouse to itself is a no-op that takes no lock: with a reentrant lock it would not deadlock, but it would be a pointless double acquisition.

**Breaking hold and wait or no preemption: `tryLock` with back-off.** `tryMove` never waits while it holds a lock: it calls the untimed `tryLock()` on the source, then on the destination, and if the second fails it releases the first, parks for a random time between 10 µs and 1 ms, and tries again until its budget runs out. In the lab the same workload finished within the bound with every warehouse holding exactly its initial stock plus the moves that succeeded, in 20 of 20 repetitions in each of 3 runs; while another thread held the destination's lock, `tryMove` returned `false` well within 2 s with a 100 ms budget, held nothing and moved nothing; and a mover parked in its back-off ended with `InterruptedException` when interrupted [Lab: StockTransfersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/StockTransfersTest.java). The randomness matters. Two movers that back off for the *same* fixed time after colliding can collide again on the next try, and the next: that is livelock (below). A random delay makes the next attempts land at different moments. The untimed `tryLock()` barges past queued threads, even on a fair lock ("does not honor the fairness setting") [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html); the timed `tryLock(timeout, unit)` honors fairness and waits, so it fits a single lock better than a pair ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)).

**Orders you do not see.** Most production lock-order inversions are not two methods written side by side. They are a lock held while calling code that takes another lock: a listener or callback invoked under the lock, an overridable method, a logging appender, a cache loader, a library that synchronizes internally. The caller's order is "my lock, then whatever the callee takes", and a second path elsewhere takes them the other way round. Monitors make this easier to hit, because `synchronized` methods on two objects that call each other take both monitors in call order; that is 11's `transferTo` example ([11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy)). The Tutorial's own deadlock example is exactly this shape: two `synchronized` methods that call each other on two objects [Doc: The Java Tutorials, Deadlock](https://docs.oracle.com/javase/tutorial/essential/concurrency/deadlock.html). Calling alien code with no lock held ("open calls") removes the hidden edge.

**Deadlocks that are not lock cycles.** The four conditions apply to any resource, not only locks, and the cycles that involve something other than a lock are the ones the tools miss. In the lab, a thread held a lock while it waited on a `CountDownLatch`, and the only thread that would count the latch down first needed that lock: both were `WAITING` forever, and `findDeadlockedThreads()` returned `null`, because a latch has no owner the JVM can follow; interrupting the latch waiter released the lock and the other thread finished [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java). The same blind spot covers a bounded pool whose tasks wait for other tasks queued in the same pool (thread-starvation deadlock, [13](13-concurrency-executors-and-completablefuture.md) and [Q10.18](10-jvm-performance-and-troubleshooting.md#q10-18)), a cycle through a read lock, which has no owner ([§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads)), class initialization ([Q08.13](08-jvm-memory-and-class-loading.md#q08-13)), and a cycle that crosses into the database, where each Java thread is `RUNNABLE` in a socket read while two transactions wait for each other's rows ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).

**Detection inside the process.** `ThreadMXBean.findDeadlockedThreads()` "finds cycles of platform threads that are in deadlock waiting to acquire object monitors or ownable synchronizers": each thread "owns one lock while trying to acquire another lock already held by another platform thread in the cycle". `findMonitorDeadlockedThreads()` looks at monitors only. Both return `null` when there is no cycle, both say "cycles that include virtual threads are not found", and the first is "designed for troubleshooting use, but not for synchronization control. It might be an expensive operation" [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html). An *ownable synchronizer* is a synchronizer that records an exclusive owner thread, such as a `ReentrantLock` ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). In the lab, a thread waiting for a lock held by a thread that was not waiting for anything was not reported (`null`, not an empty array); the `ReentrantLock` cycle was reported by `findDeadlockedThreads()` while `findMonitorDeadlockedThreads()` returned `null`; and a monitor cycle, which cannot be broken from inside the process, was run in a child JVM, where both methods named both threads [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java). That child's `main` printed the result and returned, and the JVM exited although the two threads were still deadlocked, because they were daemon threads and a program exits when its last non-daemon thread ends [Doc: JLS 25 §12.8](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.8). With non-daemon threads the process would hang at shutdown instead. Reading the same cycle in a thread dump ("Found one Java-level deadlock") is [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention) and [Q10.17](10-jvm-performance-and-troubleshooting.md#q10-17).

**What happens next: nothing, unless you planned for it.** The JVM picks no victim and rolls nothing back; the JLS requires no detection at all [Doc: JLS 25 §17.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.1). A database is different: PostgreSQL checks for a deadlock after `deadlock_timeout` and aborts one of the transactions, which the application sees as an error it can retry ([17 §10](17-spring-transactions.md#10-optimistic-and-pessimistic-locking-retries-and-deadlocks); [24](24-jpa-performance-and-locking.md) and [26](26-postgresql-internals.md) go further). So in Java, recovery is designed in: waits that can time out or be interrupted, and a caller that cancels them; otherwise the only recovery is a restart. Deadlocks between processes that hold distributed locks are [27](27-redis.md)'s.

**Livelock.** "As with deadlock, livelocked threads are unable to make further progress. However, the threads are not blocked — they are simply too busy responding to each other to resume work" [Doc: The Java Tutorials, Starvation and Livelock](https://docs.oracle.com/javase/tutorial/essential/concurrency/starvelive.html). The backend form is two `tryLock` loops that collide, both release, both wait the same fixed time and collide again; or two services that retry each other's failed calls on the same schedule. The threads are `RUNNABLE` or in short timed waits, so a dump shows them busy and the deadlock detector shows nothing. The fixes break the symmetry: a random back-off (as `tryMove` uses), a bound on attempts, or a global order so that one side always wins.

**Starvation.** "Starvation describes a situation where a thread is unable to gain regular access to shared resources and is unable to make progress" [Doc: The Java Tutorials, Starvation and Livelock](https://docs.oracle.com/javase/tutorial/essential/concurrency/starvelive.html). With locks, its usual source is non-fair acquisition: a non-fair `ReentrantLock` "does not guarantee any particular access order", while a fair one favors "the longest-waiting thread" and guarantees "lack of starvation", at a cost: fair locks under many threads "may display lower overall throughput (i.e., are slower; often much slower)" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). Even a fair lock does not make the *scheduler* fair: "one of many threads using a fair lock may obtain it multiple times in succession while other active threads are not progressing and not currently holding the lock" (same page). Starvation is permitted, not promised, so the lab never asserts that it happens; [§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized) asserted only the deterministic part, that queued threads are served in order on a fair lock and that an untimed `tryLock()` barges. The other common forms are writers starved by a stream of readers ([§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads)), and a shared queue or pool that one kind of task fills so that another kind never runs ([13](13-concurrency-executors-and-completablefuture.md)). Thread priorities are no fix: [11 §2](11-concurrency-threads-and-jmm.md#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities) explains why they are only hints.

**Lock convoys.** When many threads queue on one hot lock, each release has to wake the next waiter: AQS's `release` calls `signalNext`, which unparks the thread at the head of the queue [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java) (`release`, `signalNext`). The woken thread must then be scheduled before it can run its critical section, so if every hand-off goes to a parked thread (which is what fairness enforces), the lock spends part of each hand-off owned by nobody, the queue never drains, and throughput can fall below what one thread working alone would reach. That is the convoy. A non-fair lock reduces it by letting a thread that is already running take the lock first ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized), barging), which is exactly why it has better throughput and weaker ordering. The real fix is less time under the lock or fewer threads needing it: [Q11.29](11-concurrency-threads-and-jmm.md#q11-29) covers the scaling side, and [§7](#7-contention-longadder-striping-and-false-sharing-contended) striping.

### Code

The first example is the deadlock-free mover. The approach: two strategies over the same `Warehouse` (an id, a stock count and a `ReentrantLock`), one that removes the circular wait with a global order and one that removes hold-and-wait with `tryLock` and a random back-off.

1. Both methods reject non-positive amounts and treat a move to the same warehouse as a no-op, before taking any lock.
2. `move` picks the warehouse with the lower id as `first`, whatever the direction, and refuses two different warehouses with the same id, because they have no order.
3. It takes both locks with `lockInterruptibly`, so a caller can still cancel a wait, and releases them in reverse order in nested `finally` blocks, so a failure inside (not enough stock) leaves both locks free.
4. `tryMove` calls `attempt`, which takes the source lock with the untimed `tryLock()`, then the destination; if the second fails it returns `false`, and its `finally` releases the first, so it never waits holding a lock.
5. Between attempts, `backOff` parks for a random 10 µs to 1 ms, so two colliding movers do not retry in lock-step, and turns an interrupt into `InterruptedException`.
6. `tryMove` returns `false` once its budget has passed; nothing has moved then.

```java
package dev.interview.concurrency.m12.s04;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.LockSupport;

// M12 §4: two ways to move stock between two warehouses without deadlock.
// move() breaks the circular wait: every thread takes the lower id first, so no cycle of waiting threads can form.
// tryMove() breaks hold-and-wait: it never waits while holding a lock; when it cannot take both, it releases what it
// holds, backs off for a random time (so two movers do not retry in lock-step) and tries again until its budget ends.
public final class StockTransfers {

    private static final long MIN_BACKOFF_NANOS = Duration.ofMillis(1).toNanos() / 100; // 10 µs
    private static final long MAX_BACKOFF_NANOS = Duration.ofMillis(1).toNanos();

    private StockTransfers() {}

    public static void move(Warehouse from, Warehouse to, int units) throws InterruptedException {
        requirePositive(units);
        if (from == to) {
            return;
        }
        Warehouse first = lowerId(from, to);
        Warehouse second = first == from ? to : from;
        first.lock().lockInterruptibly();
        try {
            second.lock().lockInterruptibly();
            try {
                from.take(units);
                to.put(units);
            } finally {
                second.lock().unlock();
            }
        } finally {
            first.lock().unlock();
        }
    }

    // Returns false if both locks could not be taken within the budget; nothing has moved then.
    public static boolean tryMove(Warehouse from, Warehouse to, int units, Duration budget)
            throws InterruptedException {
        requirePositive(units);
        if (from == to) {
            return true;
        }
        long deadline = System.nanoTime() + budget.toNanos();
        while (!attempt(from, to, units)) {
            if (System.nanoTime() - deadline >= 0) {
                return false;
            }
            backOff();
        }
        return true;
    }

    private static boolean attempt(Warehouse from, Warehouse to, int units) {
        if (!from.lock().tryLock()) {
            return false;
        }
        try {
            if (!to.lock().tryLock()) {
                return false; // the finally below releases from's lock before anyone waits
            }
            try {
                from.take(units);
                to.put(units);
                return true;
            } finally {
                to.lock().unlock();
            }
        } finally {
            from.lock().unlock();
        }
    }

    private static void backOff() throws InterruptedException {
        LockSupport.parkNanos(ThreadLocalRandom.current().nextLong(MIN_BACKOFF_NANOS, MAX_BACKOFF_NANOS));
        if (Thread.interrupted()) {
            throw new InterruptedException("interrupted while backing off");
        }
    }

    private static Warehouse lowerId(Warehouse a, Warehouse b) {
        if (a.id() == b.id()) {
            throw new IllegalArgumentException("two warehouses share id " + a.id() + ": no lock order between them");
        }
        return a.id() < b.id() ? a : b;
    }

    private static void requirePositive(int units) {
        if (units <= 0) {
            throw new IllegalArgumentException("units must be positive: " + units);
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s04/StockTransfers.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s04/StockTransfers.java)</sub>

The second example is the deadlock itself, built on purpose so that it forms on every run. The approach: two threads take two locks in opposite order, and a barrier makes sure each holds its first lock before it asks for the second, so the timing that production needs "bad luck" for happens every time.

1. `lockBoth` takes its first lock, waits at the barrier for the other thread to hold its own first lock, then asks for the second.
2. The test polls `findDeadlockedThreads()` with a bound until the cycle appears, and checks that it contains exactly the two threads, that `findMonitorDeadlockedThreads()` sees nothing (no monitor is involved), and that both threads are `WAITING`.
3. It interrupts both threads in `finally`: `lockInterruptibly` turns the interrupt into `InterruptedException`, the inner `finally` releases the first lock, and both locks end up free.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java
@Test
@DisplayName(
        "M12 §4 · two threads taking two ReentrantLocks in opposite order deadlock and ThreadMXBean reports both")
void oppositeOrderDeadlocks() throws InterruptedException {
    ReentrantLock a = new ReentrantLock();
    ReentrantLock b = new ReentrantLock();
    CyclicBarrier bothHoldOne = new CyclicBarrier(2);
    AtomicReference<Throwable> endedA = new AtomicReference<>();
    AtomicReference<Throwable> endedB = new AtomicReference<>();
    Thread t1 = Threads.startDaemon("takes-a-then-b", () -> lockBoth(a, b, bothHoldOne, endedA));
    Thread t2 = Threads.startDaemon("takes-b-then-a", () -> lockBoth(b, a, bothHoldOne, endedB));
    try {
        long[] cycle = awaitCycle();
        assertThat(cycle).containsExactlyInAnyOrder(t1.threadId(), t2.threadId());
        assertThat(THREADS.findMonitorDeadlockedThreads()).isNull(); // no monitor is involved
        assertThat(t1.getState()).isEqualTo(Thread.State.WAITING);
        assertThat(t2.getState()).isEqualTo(Thread.State.WAITING);
    } finally {
        t1.interrupt(); // lockInterruptibly is the way out; lock() would wait forever
        t2.interrupt();
    }
    Threads.joinAll(Threads.DEFAULT_BOUND, t1, t2);
    assertThat(endedA.get()).isInstanceOf(InterruptedException.class);
    assertThat(endedB.get()).isInstanceOf(InterruptedException.class);
    assertThat(a.isLocked()).isFalse();
    assertThat(b.isLocked()).isFalse();
    assertThat(THREADS.findDeadlockedThreads()).isNull();
}

// Takes first, waits until the other thread holds its first lock too, then asks for second.
private static void lockBoth(
        ReentrantLock first, ReentrantLock second, CyclicBarrier bothHoldOne, AtomicReference<Throwable> ended) {
    try {
        first.lockInterruptibly();
        try {
            bothHoldOne.await();
            second.lockInterruptibly();
            second.unlock();
        } finally {
            first.unlock();
        }
    } catch (InterruptedException | BrokenBarrierException e) {
        ended.set(e);
    }
}
```

### Failure modes and operations

- **Deadlocks that need rare timing.** A lock-order inversion deadlocks only when both paths run at the same moment and each gets its first lock before the other's second, so it may pass every test and months of production, then appear under load or after a release changes call frequencies, as in the opening. The probability grows with concurrency, and every request thread that touches either lock afterwards joins the queue: a deadlock of two threads becomes a full pool and a service that answers nothing (pool exhaustion, [13](13-concurrency-executors-and-completablefuture.md)). The lab forces the timing with a barrier precisely because unforced runs prove nothing [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java).
- **A new code path that breaks the order.** The order is a convention in the code, not a property of the locks: nothing stops the next developer from locking `to` before `from`. Keep the multi-lock acquisition in one method (as `StockTransfers` does) that every path must call, and document the order on the class that owns the locks.
- **Nested locks across modules.** A library that synchronizes internally, a logging appender that locks while your code holds a lock, a cache loader that calls back into your service: each adds a hidden edge to the wait-for graph. The evidence is a dump where the cycle passes through frames you did not write ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).
- **Retry storms instead of deadlocks.** A `tryLock` loop with no back-off, or a fixed one, turns a deadlock into a livelock: CPU busy, threads `RUNNABLE` or in short timed waits, no progress and no detector output [Doc: The Java Tutorials, Starvation and Livelock](https://docs.oracle.com/javase/tutorial/essential/concurrency/starvelive.html). Under load the retries themselves add contention. Bound the attempts or the time, randomize the back-off, and count failed attempts as a metric, because a rising "lock not acquired" rate is the early warning.
- **Latches and conditions that are never signalled.** A `countDown` skipped by an exception, or a signal sent before the waiter arrives, leaves threads `WAITING` forever with no owner to blame; the detector reports nothing [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java). Count down in `finally`, and wait with a timeout (`await(timeout, unit)`), so the failure becomes an error instead of a hang ([§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)).
- **Observability.** The JVM has no flag that prevents or breaks deadlocks [Doc: JLS 25 §17.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.1); what it offers is evidence. A thread dump runs the cycle search and prints any Java-level deadlock ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)); in-process, a watchdog can call `findDeadlockedThreads()` on a schedule and log the `ThreadInfo` of the threads it returns, but the method "might be an expensive operation" and is for troubleshooting [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html), so run it rarely (once a minute, not per request). JFR records the parking (`jdk.ThreadPark`) and monitor waits (`jdk.JavaMonitorEnter`) that precede a hang ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)). Neither method finds cycles that involve virtual threads (same Javadoc); for those, the JSON thread dump of [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention) shows the waiting threads, and [14](14-concurrency-virtual-threads.md) covers virtual threads.
- **Deployment.** A deadlock built from `synchronized` or `lock()` survives until the process ends, so the operational recovery is a restart: a liveness check that fails when the watchdog finds a cycle lets the orchestrator restart the instance, and a thread dump taken *before* the restart is the only evidence of the cause. Rolling restarts hide the bug without fixing it, which is why the opening's deadlock came back every week.

> [!IMPORTANT]
> **Production scenario: the refresh that waited for its own helpers.** *As the interviewer frames it:* "Our price service refreshes its cache every five minutes using four loader threads. Since last week, after a refresh some pods stop serving prices. A thread dump shows no deadlock, just the refresh thread and the four loaders all `WAITING`. What is going on?"
> **Reasoning.** "No deadlock found" only means no cycle of *owned* locks; a cycle through a latch is invisible to the detector [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java) [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html). Read the stacks instead: the refresh thread holds the cache's `ReentrantLock` (it appears in its locked ownable synchronizers with `Thread.print -l`, [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) and is parked in `CountDownLatch.await`; each loader is parked in `ReentrantLock.lock` on that same lock, from the line that stores its results in the cache, before its `countDown`. Last week's change moved the store into the loaders. The refresh waits for the loaders, the loaders wait for the lock the refresh holds: a deadlock across two kinds of resource. Fix: never wait while holding the lock; the loaders return their results (futures, [13](13-concurrency-executors-and-completablefuture.md)), the refresh waits for them with no lock held and then swaps the new data in one short locked step (or publishes an immutable snapshot, [§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads)). Prevention: `await` with a timeout so a hang becomes a logged failure, `countDown` in `finally`, and a review rule that no code blocks on another thread while holding a lock.

### Best practices and anti-patterns

- **When an operation needs several locks, take them in one global order defined by a stable unique key, inside one method every caller uses**, because a single place that orders the locks cannot be bypassed by accident, and an order removes the circular wait every deadlock needs [Lab: StockTransfersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/StockTransfersTest.java).
- **Do not order by `System.identityHashCode` alone; add a tie-breaker lock or use a real key**, because identity hashes of distinct objects can be equal, and two objects with equal keys have no order [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java).
- **Never call code you do not own (listeners, callbacks, overridable methods, remote clients) while holding a lock**, because the locks it takes add edges to the wait-for graph that you cannot see or order ([11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy)).
- **Never block on another thread (a latch, a future, a queue, a pool) while holding a lock**, because the detector cannot see that cycle and nothing will break it [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java).
- **Prefer `lockInterruptibly` or a timed `tryLock` over `lock()` and `synchronized` where a deadlock is conceivable**, because they are the only waits a caller can end without restarting the process [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java) [Lab: StockTransfersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/StockTransfersTest.java).
- **When you use `tryLock` and retry, release everything before waiting, randomize the back-off and bound the total time**, because a fixed delay can repeat the same collision forever (livelock) and an unbounded loop hides the failure instead of reporting it [Doc: The Java Tutorials, Starvation and Livelock](https://docs.oracle.com/javase/tutorial/essential/concurrency/starvelive.html).
- **Hold as few locks as possible, for as short as possible**, because a thread that holds one lock and needs no other can never be part of a lock cycle, and shorter hold times shrink both the deadlock window and convoys.
- **Count down latches and release permits in `finally`, and wait on them with timeouts**, because a skipped signal hangs its waiters forever with nothing for a dump to report.
- **Choose a fair lock only when bounded waiting is a requirement, and measure the throughput cost**, because fairness prevents starvation at the lock but makes every hand-off go to a parked thread, which the Javadoc warns is "often much slower" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html).
- **Take a thread dump (or log `findDeadlockedThreads()`) before restarting a hung instance**, because the restart destroys the only evidence of which code paths formed the cycle ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).
- **Security:** do not let request input decide which locks are taken in which order without the global order applied, and bound every lock wait a request can cause, because a client that can send two crafted requests at once (a transfer A→B and one B→A) can otherwise deadlock request threads on purpose and, by repeating it, exhaust the pool: a denial of service that needs no load.

### Misconceptions and traps

- **"The JVM detects and breaks deadlocks."** Correction: the JLS "neither prevents nor requires detection of deadlock conditions" [Doc: JLS 25 §17.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.1); HotSpot can *find* cycles when asked (a thread dump, `ThreadMXBean`), but it never ends one [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java). Why it exists: databases do detect and break deadlocks by aborting a transaction ([17 §10](17-spring-transactions.md#10-optimistic-and-pessimistic-locking-retries-and-deadlocks)), and the dump's "Found one Java-level deadlock" line sounds like the JVM is handling it.
- **"Deadlock needs `synchronized`."** Correction: any wait that holds one resource while asking for another can deadlock: `ReentrantLock`s in opposite order, a lock plus a latch, pool tasks waiting on tasks of the same pool, database rows [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java). Why it exists: the classic textbook and Tutorial examples use `synchronized` methods [Doc: The Java Tutorials, Deadlock](https://docs.oracle.com/javase/tutorial/essential/concurrency/deadlock.html), and explicit locks are often introduced as "the safer alternative".
- **"`tryLock` cannot deadlock, so it is always the fix."** Correction: it removes the wait-forever, but a careless retry loop livelocks, an unbounded one hangs as surely as a deadlock while burning CPU, and every caller must handle "did not get the lock"; a global order fixes the cause at no run-time cost [Lab: StockTransfersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/StockTransfersTest.java). Why it exists: `tryLock` is the visible API difference from `synchronized`, so it gets presented as the deadlock answer.
- **"Starvation and deadlock are the same thing."** Correction: deadlocked threads all wait for each other and nobody makes progress; a starved thread waits while others keep making progress, and livelocked threads run without making progress [Doc: The Java Tutorials, Starvation and Livelock](https://docs.oracle.com/javase/tutorial/essential/concurrency/starvelive.html). They have different evidence (a cycle in the dump; one thread's wait time growing; busy CPU with no throughput) and different fixes (order; fairness or shorter holds; random back-off). Why it exists: all three look like "requests hang" from outside.
- **"If `findDeadlockedThreads()` returns `null`, nothing is stuck."** Correction: it only finds cycles of platform threads over monitors and ownable synchronizers; latches, semaphores, read locks, pools, class initialization, virtual threads and database waits are invisible to it [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html) [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java). Why it exists: the method's name promises more than its Javadoc does.
- **"A fair lock makes every thread progress equally."** Correction: it orders the lock's queue, not the CPU: "fairness of locks does not guarantee fairness of thread scheduling", so one thread may still get the lock several times in a row [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). Why it exists: "fair" reads as a promise about the whole system.

Drilled in [Q12.10](#q12-10), [Q12.11](#q12-11) and [Q12.12](#q12-12); built hands-on in [Exercise 12.1](#ex12-1).
<!-- /TASK: SEC-M12-04 -->

## 5. Atomics and compare-and-set: `AtomicInteger`, `AtomicReference` and the ABA problem
<!-- TASK: SEC-M12-05 -->
### The problem it solves

An order service shows "orders placed today" on its operations dashboard. The first version kept the number in a `volatile long` field and ran `ordersToday++` on every request thread. During the first sale the dashboard reported a few thousand orders fewer than the database held. `volatile` made every write visible, but `++` is three steps (read, add, write), and two threads that read the same value both wrote the same result, so one increment disappeared ([11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write), [11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity), [Q11.22](11-concurrency-threads-and-jmm.md#q11-22)). The fix in review was a `synchronized` method around the increment. It was correct, but now every request thread queued on one monitor to perform one addition, and under load the profile showed threads `BLOCKED` on a lock whose whole critical section was a single instruction's worth of work.

The same service had a second problem of the same shape: a reference to the current discount table that a refresh job replaced, while an admin endpoint could also replace it. "Replace it, but only if nobody else replaced it since I read it" needs a read and a conditional write that no other thread can split, and a lock is again the only tool the language itself offers ([11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy)).

The **atomic classes** of `java.util.concurrent.atomic` solve both: they are "a small toolkit of classes that support lock-free thread-safe programming on single variables" [Doc: Java 25 API, java.util.concurrent.atomic](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/package-summary.html). Their core operation is **compare-and-set** (CAS). This section explains what CAS does and how HotSpot runs it, the retry loop built on it and why it is lock-free but not wait-free, the classes and their memory effects, the **ABA problem** that CAS cannot see, and where atomics stop being the right tool.

### Mental model

CAS is an edit with a condition attached: "set this variable to *new*, but only if it still holds *expected*; tell me whether you did". It is the in-memory version of an HTTP `PUT` with `If-Match`: the write goes through only if the resource still has the version you read, and if someone changed it first you re-read and try again. Nobody waits for anybody; a thread that loses simply repeats its read, its computation and its conditional write.

```mermaid
flowchart LR
    Read["read current value v"] --> Compute["compute next = f(v)"]
    Compute --> CAS{"CAS(v, next): does the variable still hold v?"}
    CAS -->|"yes: next is written"| Done["done"]
    CAS -->|"no: another thread wrote first"| Read
```

What to notice: a failed CAS writes nothing and costs only a retry, and it fails only because some other thread's CAS succeeded, so the group as a whole always makes progress even when one unlucky thread does not.

The condition compares *values*, not history. If the variable went from A to B and back to A while you were computing, CAS cannot tell, and says yes. For a counter that is harmless (5 is 5); for a reference to a node that was removed and reused, it is the ABA problem, shown below.

### How it actually works

**The contract.** `AtomicInteger.compareAndSet(expectedValue, newValue)` "atomically sets the value to `newValue` if the current value `== expectedValue`", returns `true` on success, and "false return indicates that the actual value was not equal to the expected value"; its memory effects are those of `VarHandle.compareAndSet` [Doc: Java 25 API, AtomicInteger](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/AtomicInteger.html). In the lab, `compareAndSet(10, 9)` on a value of 10 returned `true` and left 9; a second `compareAndSet(10, 8)` returned `false` and left 9 untouched. `compareAndExchange` (Java 9) returns the *witness* instead of a boolean: the value it found, which equals the expected value when it wrote and is the competing value when it did not, so a loop can retry without a separate `get()` [Lab: CompareAndSetTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/CompareAndSetTest.java). Everything else in the class is built from that one conditional write plus volatile reads and writes: `get()` has the memory effects of `getVolatile` and `set()` those of `setVolatile` [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java), so an atomic is at least as strong as a `volatile` field for visibility ([11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity)), and a successful CAS both reads and writes with volatile semantics, which gives the same happens-before edges ([11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)). The weaker modes (`getPlain`, `getOpaque`, `getAcquire`, `setRelease` and the `lazySet` that predates it) are [§6](#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes)'s subject.

**Inside `AtomicInteger`.** The class is a `private volatile int value` plus static access to it through the JDK-internal `jdk.internal.misc.Unsafe`; a comment explains that it was "intended to be implemented using VarHandles, but there are unresolved cyclic startup dependencies". `incrementAndGet()` is one line, `return U.getAndAddInt(this, VALUE, 1) + 1;`, and `compareAndSet` is `U.compareAndSetInt(this, VALUE, expectedValue, newValue)` [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java). Both `Unsafe` methods are marked `@IntrinsicCandidate`: `compareAndSetInt` is `native`, and `getAndAddInt` has a Java body (read with `getIntVolatile`, then loop on `weakCompareAndSetInt` until it succeeds) that the JIT may replace [Src: JDK 25, jdk.internal.misc.Unsafe](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/misc/Unsafe.java). An *intrinsic* is a method the JIT compiler replaces with hand-written machine code instead of compiling its Java body ([10 §2](10-jvm-performance-and-troubleshooting.md#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)); HotSpot lists `_compareAndSetInt` among its intrinsics [Src: HotSpot jdk-25-ga, vmIntrinsics.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/vmIntrinsics.hpp).

**The instruction, in HotSpot.** On x86-64, C2 compiles a CAS on an `int` to `lock cmpxchgl` (the format string reads "If rax == $mem_ptr then store $newval into $mem_ptr"), and a `getAndAdd` whose result is used to `lock xaddl`, a single fetch-and-add with no retry loop at all [Src: HotSpot jdk-25-ga, x86_64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/x86_64.ad) (`compareAndSwapI`, `xaddI`). On AArch64, HotSpot emits the single `cas` instruction of the Large System Extensions when `UseLSE` is on, and otherwise a load-exclusive/store-exclusive pair (`ldaxr`/`stlxr`) whose store can fail, in which case the strong CAS tries again [Src: HotSpot jdk-25-ga, macroAssembler_aarch64.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/aarch64/macroAssembler_aarch64.cpp) (`MacroAssembler::cmpxchg`). The x86 `lock` prefix is a CPU mechanism that makes one instruction atomic; it has nothing to do with a Java lock: no Java thread is queued, parked or reported as `BLOCKED`. That is the whole difference from the `synchronized` fix in the opening, and also why contention on an atomic shows up as CPU time rather than as waiting threads (Failure modes below).

**Lock-free, not wait-free.** A CAS loop (read, compute, CAS, repeat on failure) can fail only because another thread's CAS on the same variable succeeded in between, so at every moment *some* thread is making progress: that is what **lock-free** means. It is not **wait-free**: no bound exists on how many times one particular thread fails, and under heavy contention a thread can lose many rounds in a row. Java 7's `incrementAndGet` was exactly such a loop in Java code (`for (;;) { int current = get(); int next = current + 1; if (compareAndSet(current, next)) return next; }`); Java 8 changed it to `unsafe.getAndAddInt(this, valueOffset, 1) + 1` [Src: jdk7u, AtomicInteger](https://github.com/openjdk/jdk7u/blob/master/jdk/src/share/classes/java/util/concurrent/atomic/AtomicInteger.java) [Src: jdk8u, AtomicInteger](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/concurrent/atomic/AtomicInteger.java), which on x86-64 compiles to the single `lock xadd` above, so the increment no longer retries there. Either way the result is exact: in the lab, 4 threads calling `incrementAndGet` 25,000 times each, released together by a barrier, always ended at 100,000, in 20 of 20 repetitions in each of 3 runs [Lab: AtomicCountersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AtomicCountersTest.java).

**Functional updates re-run the function.** `updateAndGet`, `getAndUpdate`, `accumulateAndGet` and `getAndAccumulate` (Java 8) take a function and run the CAS loop for you. Their Javadoc says the function "should be side-effect-free, since it may be re-applied when attempted updates fail due to contention among threads" [Doc: Java 25 API, AtomicInteger](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/AtomicInteger.html). The JDK 25 loop reads `prev`, computes `next = f(prev)`, tries `weakCompareAndSetVolatile(prev, next)`, and on failure re-reads; it calls the function again only if the value actually changed (`haveNext = (prev == (prev = get()))`), so a spurious failure of the weak CAS repeats the CAS but not the function [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java). In the lab, 4 threads × 1,000 `updateAndGet(x -> x + 1)` calls whose function also counted its own invocations always ended at 4,000, with the function called at least 4,000 times, in 20 of 20 repetitions in each of 3 runs [Lab: AtomicCountersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AtomicCountersTest.java); in three plain manual runs of the same workload on 2026-12-23 (JDK 25.0.5.1, 4 CPUs) the function ran 4,000, 5,363 and 4,220 times. The test asserts only "at least", because how many retries happen depends on the scheduling of that run (STYLE-GUIDE §7.5).

**Weak CAS.** `weakCompareAndSetPlain`, `weakCompareAndSetVolatile` and their acquire and release forms "possibly atomically" set the value: they may fail even when the value matched: the `VarHandle` Javadoc says such an operation "may fail spuriously (typically, due to memory contention)" [Doc: Java 25 API, AtomicInteger](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/AtomicInteger.html) [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html). HotSpot's AArch64 code says the same of its own weak CAS: it "doesn't retry and may fail spuriously" [Src: HotSpot jdk-25-ga, macroAssembler_aarch64.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/aarch64/macroAssembler_aarch64.cpp). So weak CAS belongs only inside a retry loop, which re-reads and tries again anyway. The old `weakCompareAndSet` [Deprecated since Java 9 — use weakCompareAndSetPlain] has plain memory effects, but its name suggests volatile ones, which is the reason the Javadoc gives for deprecating it [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java).

**The classes.**

| Class | Holds | Typical use | Basis |
|---|---|---|---|
| `AtomicBoolean`, `AtomicInteger`, `AtomicLong` | one primitive | flags, sequence numbers, counters with low contention | [Doc: package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/package-summary.html) |
| `AtomicReference<V>` | one reference | swapping an immutable snapshot or configuration | [Doc: AtomicReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/AtomicReference.html) |
| `AtomicIntegerArray`, `AtomicLongArray`, `AtomicReferenceArray` | an array whose elements are updated atomically, with "`volatile` access semantics for their array elements" | per-slot counters, slots of a table | [Doc: package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/package-summary.html) |
| `AtomicIntegerFieldUpdater`, `AtomicLongFieldUpdater`, `AtomicReferenceFieldUpdater` | nothing: CAS on a named `volatile` field of other objects, found by reflection | many objects that each need one atomic field, without one extra object each | [Doc: AtomicIntegerFieldUpdater](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/AtomicIntegerFieldUpdater.html) |
| `AtomicStampedReference<V>` | a reference plus an `int` stamp, compared and set together | version numbers against ABA | [Doc: AtomicStampedReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/AtomicStampedReference.html) |
| `AtomicMarkableReference<V>` | a reference plus a `boolean` mark | "logically deleted" flags in linked structures | [Doc: AtomicMarkableReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/AtomicMarkableReference.html) |
| `LongAdder`, `LongAccumulator`, `DoubleAdder`, `DoubleAccumulator` | a sum spread over cells | counters under heavy contention | [§7](#7-contention-longadder-striping-and-false-sharing-contended) |

The package summary adds that these classes "are not general purpose replacements for `java.lang.Integer`": they do not define `equals`, `hashCode` or `compareTo`, so they are poor hash-map keys [Doc: Java 25 API, java.util.concurrent.atomic](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/package-summary.html).

**Field updaters.** An updater is created once, as a `static final`, for a class and a field name, and then does CAS on that field of any instance. It checks the field when it is created: in the lab, a non-`volatile` `int` field gave `IllegalArgumentException: Must be volatile type`, a `volatile long` field asked for through `AtomicIntegerFieldUpdater` gave `Must be integer type`, and a missing field gave a plain `RuntimeException` wrapping `NoSuchFieldException` [Lab: FieldUpdaterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/FieldUpdaterTest.java) [Src: JDK 25, java.util.concurrent.atomic.AtomicIntegerFieldUpdater](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicIntegerFieldUpdater.java). The point is footprint: an `AtomicInteger` field is a reference to a separate object, an updated `volatile int` is just the int. JEP 193 lists the old choices as "a stand-alone AtomicInteger (adding both space overhead and additional concurrency issues to manage indirection)" or "atomic FieldUpdaters (often encountering more overhead than the operation itself)", and introduced `VarHandle` (Java 9) to replace both inside the JDK [Doc: JEP 193](https://openjdk.org/jeps/193); new code that needs atomic access to its own fields uses a `VarHandle` ([§6](#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes)), and updaters remain in older code.

**CAS on references compares identity.** `AtomicReference.compareAndSet` succeeds only if the current reference is `==` to the expected one, never by `equals`. In the lab, a CAS whose expected value was a distinct but equal `String` failed; with boxed integers, a CAS from `100` to `101` succeeded, while one from `1000` to `1001` failed, because each `1000` literal was boxed into a new `Integer` [Lab: CompareAndSetTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/CompareAndSetTest.java). The JLS guarantees identical boxes only for values from −128 to 127 (and `true`, `false` and the characters up to `\u007f`); "for other values, the rule disallows any assumptions about the identity of the boxed values" [Doc: JLS 25 §5.1.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-5.html#jls-5.1.7). An `AtomicReference<Integer>` used as a counter therefore works in a unit test with small numbers and fails above 127: use `AtomicInteger`. Identity versus equality in general is [02 §1](02-java-equality-immutability-records.md#1-identity-vs-equality-and-the-equals-contract).

**The ABA problem.** CAS asks "is the value still what I saw?", and assumes that "yes" means "nothing happened". That assumption breaks when the value can return to what it was while meaning something else. The textbook case is a **Treiber stack**: a lock-free stack whose only shared variable is the top pointer; `push` sets the new node's `next` to the current top and CASes the top to the new node, and `pop` reads the top and the node below it, then CASes the top from the first to the second; the lab's `RecyclingStack` is one [Lab: AbaReplayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AbaReplayTest.java). If popped nodes are reused (an object pool, a free list, off-heap memory managed by hand), a slow pop can be fooled:

```mermaid
sequenceDiagram
    participant T1 as Thread 1 (slow pop)
    participant Top as top pointer
    participant T2 as Thread 2
    T1->>Top: read top = node A (holds "A"), below it node B
    Note over T1: paused before its CAS
    T2->>Top: pop A (node A goes to the pool)
    T2->>Top: pop B (node B goes to the pool)
    T2->>Top: push "D", reusing node A: top = node A again
    T1->>Top: CAS(top: A → B) succeeds
    Note over Top: top = node B, already popped; "D" is lost
```

What to notice: the CAS compared node identities, and node A really was on top again; what had changed was its meaning, which no single-reference comparison can see.

The lab replays that interleaving step by step in one thread, so it happens on every run without any race: on the stack with a plain `AtomicReference` top, the slow pop's CAS succeeded, it returned `"A"`, which thread 2 had already popped, the stack then read `B, C` (B popped a second time, D gone), and the next push reused node B while it was still the top, so its `next` pointed to itself and the stack became an endless cycle of the new value. The same replay on a stack whose top is an `AtomicStampedReference` failed the slow pop's CAS (node A matched, but the stamp was 6 instead of 3), the stack still read `D, C`, and a fresh pop succeeded [Lab: AbaReplayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AbaReplayTest.java). `AtomicStampedReference` compares and sets the reference *and* an `int` stamp together; the implementation keeps them in an immutable internal `Pair` object and swaps the whole pair, so each successful update allocates one [Src: JDK 25, java.util.concurrent.atomic.AtomicStampedReference](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicStampedReference.java). Under contention, 4 threads that each pushed and popped 2,000 values on the stamped, recycling stack never lost or duplicated a value, in 20 of 20 repetitions in each of 3 runs [Lab: AbaReplayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AbaReplayTest.java).

**Why garbage collection usually prevents ABA, and when it does not.** If every push allocates a fresh node and nothing recycles them, the slow thread's local variable keeps node A reachable, (a reachable object is one that "can be accessed in any potential continuing computation from any live thread" [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1), and the collector reclaims only objects that are no longer reachable); so a later `new Node` can never be `==` to it, and the CAS cannot be fooled by "the same node". That is why a structure such as `ConcurrentLinkedQueue`, which allocates a new node for every element it adds [Src: JDK 25, java.util.concurrent.ConcurrentLinkedQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentLinkedQueue.java), needs no stamps. ABA returns as soon as identity can repeat: pooled objects, a free list like the lab's, indexes into an array used as references, off-heap memory, and values with no identity at all, such as boxed integers inside the cached range or plain `int`s, where "A again" is truly indistinguishable from "A still". For a counter that is fine; for an `int` used as a slot index or a state machine that can return to an earlier state, it is the same bug.

**Several fields that must change together.** CAS covers one variable. When two values must stay consistent (a count and a total; the start of a rate-limit window and the number of calls in it), put them into one immutable object and CAS the reference: each writer builds a new object from the current one and swaps it in, so every reader sees a pair that one update produced. In the lab, 4 writers each recorded 10,000 amounts of 25 through `updateAndGet` on an `AtomicReference<Totals>`, while a reader checked every snapshot it could get: no snapshot ever had `sum != 25 × count`, and the final totals were exactly 40,000 and 1,000,000, in 20 of 20 repetitions in each of 3 runs [Lab: RunningTotalsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/RunningTotalsTest.java). The cost is one allocation per update, and under contention a failed CAS throws away the object it built. When an invariant spans several *objects* that each have their own identity (two accounts in a transfer), no single CAS can cover it: that is a lock ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized), with the ordering rules of [§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)) or a transaction ([17](17-spring-transactions.md)).

### Code

The first example is the multi-field case from the end of "How it actually works". The approach: keep the two numbers in one immutable record and let `AtomicReference.updateAndGet` run the CAS loop, so there is no window in which one field is updated and the other is not.

1. `Totals` is a record with `count` and `sum`; `plus(amount)` returns a *new* record, so a published `Totals` never changes.
2. `record(amount)` calls `updateAndGet` with `totals -> totals.plus(amount)`: read the current record, build the next one, CAS it in, and on failure build again from the newer record. The function has no side effects, because it may run more than once.
3. `snapshot()` is a single volatile read of the reference, so a reader gets one record that one update produced.

```java
package dev.interview.concurrency.m12.s05;

import java.util.concurrent.atomic.AtomicReference;

// M12 §5: two numbers that must change together (how many orders, and their total), kept in one immutable record
// behind one AtomicReference. A writer builds the next record from the current one and swaps it in with a
// compare-and-set (updateAndGet), so a reader always gets a pair that belongs together: never the count of one
// update with the total of another.
public final class RunningTotals {

    public record Totals(long count, long sum) {

        static final Totals EMPTY = new Totals(0, 0);

        Totals plus(long amount) {
            return new Totals(count + 1, sum + amount);
        }
    }

    private final AtomicReference<Totals> current = new AtomicReference<>(Totals.EMPTY);

    public void record(long amount) {
        current.updateAndGet(totals -> totals.plus(amount)); // side-effect-free: it may run more than once
    }

    public Totals snapshot() {
        return current.get();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s05/RunningTotals.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s05/RunningTotals.java)</sub>

The second example is a CAS used as a one-way switch, the most common atomic idiom after counters: something must happen exactly once (release a permit, close a connection, complete a future), and several threads may try at the same moment. The approach: a `volatile int` state field updated through a static field updater, and a CAS from `HELD` to `RELEASED` that only one caller can win.

1. One `AtomicIntegerFieldUpdater<Lease>` is created for the class, as a `static final`; creating it checks that `state` exists, is an `int` and is `volatile`.
2. `release()` tries `compareAndSet(this, HELD, RELEASED)`. Exactly one caller sees `true`; every concurrent or later caller sees `false` and returns without running the action.
3. Only the winner runs `onRelease`, after the state has changed, so the action cannot run twice even if it throws.

```java
package dev.interview.concurrency.m12.s05;

import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;

// M12 §5: a lease whose release action must run exactly once, however many threads call release(). The state is a
// volatile int field of the lease itself, updated through one static AtomicIntegerFieldUpdater shared by every
// lease, so each lease carries an int instead of a reference to a separate AtomicInteger object.
public final class Lease {

    private static final int HELD = 0;
    private static final int RELEASED = 1;
    private static final AtomicIntegerFieldUpdater<Lease> STATE =
            AtomicIntegerFieldUpdater.newUpdater(Lease.class, "state");

    private final Runnable onRelease;
    private volatile int state = HELD;

    public Lease(Runnable onRelease) {
        this.onRelease = onRelease;
    }

    // Returns true for the one call that released the lease; every other call, concurrent or later, returns false.
    public boolean release() {
        if (!STATE.compareAndSet(this, HELD, RELEASED)) {
            return false;
        }
        onRelease.run();
        return true;
    }

    public boolean isReleased() {
        return state == RELEASED;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s05/Lease.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s05/Lease.java)</sub>

In the lab, 8 threads released by one barrier called `release()` on the same lease: exactly one got `true` and the action ran exactly once, in 20 of 20 repetitions in each of 3 runs [Lab: FieldUpdaterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/FieldUpdaterTest.java). An `AtomicBoolean` field would work the same way at the cost of one extra object per lease; a `VarHandle` is the modern way to do the same on the field ([§6](#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes)).

The third example is the ABA fix. The lab's `RecyclingStack` is a Treiber stack that recycles popped nodes through a free list, with its top pointer as a Strategy: `PlainTop` wraps an `AtomicReference`, `StampedTop` an `AtomicStampedReference`. The approach for the stamped one: read the node and the stamp together, and CAS both, adding one to the stamp on every successful change.

1. `read()` calls `get(int[])`, which returns the reference and writes the stamp into the array from the same internal pair, so the two always belong together.
2. `compareAndSet` passes the node and stamp that `read()` saw, and the new node with `stamp + 1`; a node that left the top and came back carries a higher stamp, so the CAS fails.

```java
package dev.interview.concurrency.m12.s05;

import java.util.concurrent.atomic.AtomicStampedReference;

// M12 §5: a top pointer that carries a version stamp, incremented by every successful change. A compare-and-set
// succeeds only if both the node and the stamp are unchanged, so a node that left and came back is rejected.
final class StampedTop<T> implements Top<T> {

    private final AtomicStampedReference<RecyclingStack.Node<T>> top = new AtomicStampedReference<>(null, 0);

    @Override
    public Seen<T> read() {
        int[] stamp = new int[1];
        RecyclingStack.Node<T> node = top.get(stamp); // reads node and stamp together, from one internal pair
        return new Seen<>(node, stamp[0]);
    }

    @Override
    public boolean compareAndSet(Seen<T> expected, RecyclingStack.Node<T> newTop) {
        return top.compareAndSet(expected.node(), newTop, expected.stamp(), expected.stamp() + 1);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s05/StampedTop.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s05/StampedTop.java)</sub>

The replay test plays both threads of the diagram in order. The approach: split a pop into its read (`readTop`) and its CAS (`tryComplete`), so the test can put the "fast" thread's operations between them.

1. Fill the stack with A, B, C (A on top) and start the slow pop: it records node A, node B below it, and the value `"A"`.
2. As the fast thread, pop A and B (both nodes go to the free list) and push D, which reuses node A.
3. Finish the slow pop: with the plain top the CAS succeeds and the stack is corrupted; the companion test runs the same steps on the stamped top, where the CAS fails.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AbaReplayTest.java
@Test
@DisplayName("M12 §5 · a recycled node makes a plain CAS succeed after A to B to A")
void plainTopIsFooledByARecycledNode() {
    RecyclingStack<String> stack = filledWithAbc(RecyclingStack.withPlainTop());

    RecyclingStack.PendingPop<String> slow = stack.readTop(); // slow thread: top is A, below it B

    assertThat(stack.pop()).isEqualTo("A"); // fast thread: A's node goes to the pool
    assertThat(stack.pop()).isEqualTo("B"); // B's node goes to the pool
    stack.push("D"); // reuses A's node: the top is the same node again, now holding D
    assertThat(stack.contents(5)).containsExactly("D", "C");

    assertThat(stack.tryComplete(slow)).isTrue(); // the CAS sees "same node on top" and succeeds
    assertThat(slow.value()).isEqualTo("A"); // A is handed out a second time
    assertThat(stack.contents(5)).containsExactly("B", "C"); // B, already popped, is back; D is lost

    stack.push("E"); // reuses B's node, which is also the current top: its next now points to itself
    assertThat(stack.contents(5)).containsExactly("E", "E", "E", "E", "E");
}

private static RecyclingStack<String> filledWithAbc(RecyclingStack<String> stack) {
    for (String value : List.of("C", "B", "A")) {
        stack.push(value);
    }
    assertThat(stack.contents(5)).containsExactly("A", "B", "C");
    return stack;
}
```

### Failure modes and operations

- **Hot CAS loops under contention.** When many threads update one atomic variable, every one of them needs exclusive access to the same cache line for its CAS (in HotSpot on x86-64, a `lock`-prefixed instruction on that location [Src: HotSpot jdk-25-ga, x86_64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/x86_64.ad)), so the updates are serialized by the hardware, and in a read-compute-CAS loop the losers repeat their work. Nothing parks: the threads stay `RUNNABLE`, the CPU stays busy, and throughput can stop rising, or fall, as cores are added. The evidence is a CPU profile with its time inside the update method or an `Unsafe` frame ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)), not lock events; the fix for counters is `LongAdder`, which spreads updates over cells ([§7](#7-contention-longadder-striping-and-false-sharing-contended)).
- **Unbounded retries for one thread.** Lock-free guarantees progress for the group, not for each thread, so a thread can lose many rounds in a row while others win (unfairness). For short updates this rarely matters; for an expensive update function, every lost round repeats the expensive part. Keep the function cheap, or compute outside the loop and CAS only the result.
- **Side effects in update functions.** A function passed to `updateAndGet` or `accumulateAndGet` "may be re-applied" [Doc: Java 25 API, AtomicInteger](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/AtomicInteger.html): a log line, a metric, an e-mail or a remote call inside it can happen more times than the update. Under load it does (the lab's manual runs above saw up to 5,363 calls for 4,000 updates); in a single-threaded test it never does, so the bug passes every unit test.
- **Two atomics updated "together".** Two `AtomicLong`s for a count and a total, or for a window start and a counter, are each consistent but not consistent with each other: between the two updates another thread can read one new value and one old one, or update both in an interleaved order. The symptom is an occasional impossible reading (an average above the maximum, a rate limit exceeded right after a window reset) that no single-threaded test reproduces. The fix is one immutable holder behind one `AtomicReference` [Lab: RunningTotalsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/RunningTotalsTest.java), or a lock.
- **ABA in recycled structures.** Object pools, free lists, ring buffers indexed by `int` and off-heap memory reuse identities, and a plain CAS then succeeds against a reused one [Lab: AbaReplayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AbaReplayTest.java). The failure is silent corruption (an element handed out twice, an element lost, a cycle) long after the race, which is why it is found by invariant checks, not by stack traces.
- **Allocation per update.** An immutable snapshot, and `AtomicStampedReference`'s internal pair [Src: JDK 25, java.util.concurrent.atomic.AtomicStampedReference](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicStampedReference.java), allocate one object per successful update and one per failed attempt that built a new value. At high update rates that is young-generation garbage, which is cheap but not free ([09](09-jvm-garbage-collection.md)); watch the allocation rate if a CAS-swapped object is large.
- **Observability and configuration.** Atomics have no settings to tune and emit no lock events, so contention on them is invisible to JFR's monitor and park events and to the dump's lock sections ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)): a CPU profile is the tool. Correctness problems (lost updates from a non-atomic path, ABA, side effects) show up only in invariant checks: totals that do not reconcile with the database, duplicated or missing elements, counts that disagree with logs ([§12](#12-finding-contention-and-races-in-production-and-testing-concurrent-code)).
- **Deployment.** Contention depends on how many threads run at once, so moving the same code to a host with more cores, or raising a pool size, can turn a quiet atomic into a hot spot. Test the update path at the production thread count before such a change.

> [!IMPORTANT]
> **Production scenario: the rate limiter that let bursts through.** *As the interviewer frames it:* "Our API gateway allows 1,000 calls per second per tenant. Its limiter keeps the start of the current one-second window in one `AtomicLong` and the number of calls in the window in an `AtomicInteger`. Each call checks whether the window has expired, resets both if so, then increments the count and rejects the call above 1,000. Tenants regularly get 1,200 to 1,500 calls through in a second, always right after a window boundary. Every unit test passes."
> **Reasoning.** Each variable is atomic, but the check and the two resets are a compound action across two variables ([11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)): at a boundary several threads see the expired window, each resets the counter to zero, and the increments made between those resets are wiped out, so more calls than the limit fit into the new window. No exception occurs, and single-threaded tests never interleave, which is why only production at the boundary shows it. Evidence: per-tenant counts from the access log, grouped by second, exceed the limit only in the first milliseconds of a window. Fix: one immutable `Window(start, count)` record in an `AtomicReference`, replaced with a CAS loop that computes "same window, count + 1" or "new window, count 1" from the snapshot it read and rejects when the count is at the limit, the pattern of `RunningTotals` [Lab: RunningTotalsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/RunningTotalsTest.java); or a lock around the whole decision, which is simpler and fast enough at a few thousand calls per second. Prevention: a contention test that releases many threads at a window boundary with a barrier and asserts the invariant "accepted calls per window ≤ limit", and a review rule that two atomics never carry one invariant.

> [!NOTE]
> **Framework vs language.** JDK vs HotSpot: *the JLS* gives `volatile` fields their visibility and ordering ([11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity)) but has no compare-and-set; *the JDK library* defines the atomic classes and their contracts (atomicity, memory effects "as specified by" the `VarHandle` access modes, side-effect-free update functions) in its Javadoc [Doc: Java 25 API, java.util.concurrent.atomic](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/package-summary.html); *HotSpot and the CPU* supply the instruction underneath (`lock cmpxchg`, `lock xadd`, AArch64 `cas` or load/store-exclusive) [Src: HotSpot jdk-25-ga, x86_64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/x86_64.ad) [Src: HotSpot jdk-25-ga, macroAssembler_aarch64.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/aarch64/macroAssembler_aarch64.cpp). Code reasons only from the contract: whether an increment retries in a loop or is one instruction is a HotSpot and CPU detail that changed between Java 7 and 8 without changing a single caller. *Spring* adds nothing here: a singleton bean's `AtomicLong` field is one variable shared by every request thread of that instance, and nothing across instances ([15](15-spring-ioc-and-bean-lifecycle.md)); counters for many instances belong in a metrics system or a database ([24](24-jpa-performance-and-locking.md)).

> [!NOTE]
> **Version notes.** Java 5: `java.util.concurrent.atomic` with `AtomicInteger`, `AtomicLong`, `AtomicBoolean`, `AtomicReference`, the array classes, the field updaters, `AtomicStampedReference` and `AtomicMarkableReference` (`@since 1.5`) [Src: JDK 25, java.util.concurrent.atomic.AtomicStampedReference](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicStampedReference.java). Java 6: `lazySet` (`@since 1.6`). Java 7: `incrementAndGet` and friends are CAS loops written in Java [Src: jdk7u, AtomicInteger](https://github.com/openjdk/jdk7u/blob/master/jdk/src/share/classes/java/util/concurrent/atomic/AtomicInteger.java). Java 8: `updateAndGet`, `getAndUpdate`, `accumulateAndGet`, `getAndAccumulate` (`@since 1.8`), and the increments delegate to `Unsafe.getAndAddInt`, a single fetch-and-add on x86-64 in compiled code [Src: jdk8u, AtomicInteger](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/concurrent/atomic/AtomicInteger.java); `LongAdder` and the other adders arrive too ([§7](#7-contention-longadder-striping-and-false-sharing-contended)). Java 9: `VarHandle` (JEP 193) [Doc: JEP 193](https://openjdk.org/jeps/193), and the atomic classes gain `compareAndExchange`, the plain, opaque, acquire and release accessors, and the weak CAS family (`@since 9`) [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java); `weakCompareAndSet` [Deprecated since Java 9 — use weakCompareAndSetPlain]. Java 25 (default): as Java 9 for everything in this section.

### Best practices and anti-patterns

- **Use `AtomicInteger`/`AtomicLong` for a single counter, flag or sequence that threads update independently**, because a CAS or fetch-and-add is exact without making threads wait for each other [Lab: AtomicCountersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AtomicCountersTest.java); switch to `LongAdder` when many threads update a counter that is read rarely ([§7](#7-contention-longadder-striping-and-false-sharing-contended)).
- **Keep values that must agree in one immutable object behind one `AtomicReference`**, because each atomic is only consistent with itself, and one CAS on one reference is the only way to change two values at once without a lock [Lab: RunningTotalsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/RunningTotalsTest.java).
- **Pass only pure functions to `updateAndGet` and `accumulateAndGet`, and act on the returned value afterwards**, because the function may run more than once per update and anything it does outside the return value happens that many times [Doc: Java 25 API, AtomicInteger](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/AtomicInteger.html).
- **Use a CAS from "not done" to "done" to make an action run exactly once**, because exactly one caller can win the CAS, and the winner can act after the switch with no lock held [Lab: FieldUpdaterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/FieldUpdaterTest.java).
- **Prefer `compareAndExchange` when a failed CAS needs the current value**, because it returns the witness in the same atomic step, while `compareAndSet` followed by `get()` may read a newer value than the one that made it fail [Lab: CompareAndSetTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/CompareAndSetTest.java).
- **Never use `AtomicReference<Integer>` (or any boxed type) as a counter or a CAS on values**, because the CAS compares identity and boxes are shared only from −128 to 127 [Doc: JLS 25 §5.1.7](https://docs.oracle.com/javase/specs/jls/se25/html/jls-5.html#jls-5.1.7).
- **Do not recycle nodes in a hand-written lock-free structure; if you must, stamp the reference**, because recycling is what lets a stale CAS succeed, and a stamp is what lets it fail [Lab: AbaReplayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AbaReplayTest.java). Better still, use the JDK's concurrent collections ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes), [§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues)) instead of writing one.
- **Use a lock when an invariant spans several objects or the update is a long computation**, because a CAS covers one variable, and a long computation in a CAS loop is repeated by every loser under contention.
- **Prefer a `VarHandle` to a new field updater in new code**, because JEP 193 introduced it to replace updaters' reflective setup and overhead ([§6](#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes)) [Doc: JEP 193](https://openjdk.org/jeps/193).
- **Security:** never let an atomic check-then-act guard a security limit (rate limits, login attempt counters, quotas) when the check and the update are separate calls, because concurrent requests sent at once by a client can all pass the check before any update lands; make the whole decision one CAS on one snapshot, or hold a lock, as in the Production scenario above.

### Misconceptions and traps

- **"Atomics are lock-free, so threads never wait."** Correction: no thread *parks*, but under contention a thread can fail its CAS and retry many times, busy on the CPU without progress for itself; lock-free promises progress for the group, not for each thread, and HotSpot's instructions serialize the updates in hardware [Src: HotSpot jdk-25-ga, x86_64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/x86_64.ad). Why it exists: "lock-free" is read as "free of waiting", and the absence of `BLOCKED` threads in a dump looks like the absence of contention.
- **"A CAS-based counter is always faster than a lock."** Correction: with few threads, yes; with many threads hammering one variable, the CAS line becomes the bottleneck and retries burn CPU, which is why the JDK added `LongAdder` ([§7](#7-contention-longadder-striping-and-false-sharing-contended)), and a lock that parks losers can use less CPU than spinning retries. Why it exists: microbenchmarks with two threads, and the true observation that an uncontended CAS costs far less than parking and waking a thread.
- **"ABA cannot happen in Java because of garbage collection."** Correction: GC prevents it only for references to freshly allocated objects that are never reused; pooled or recycled objects, free lists, `int` indexes and states, and cached boxed values reuse identities, and a plain CAS is fooled [Lab: AbaReplayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AbaReplayTest.java). Why it exists: ABA is usually taught with C and manual memory reuse, where it is a memory-reclamation problem that GC does solve; the identity-reuse half of the problem survives.
- **"`AtomicInteger` makes my check-and-act atomic."** Correction: each method call is atomic; a `get()` followed by a `set()` or an `incrementAndGet()` is two atomic steps with a gap between them, exactly the check-then-act race of [11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write). The atomic version of "check and act" is one `compareAndSet`, or one `updateAndGet` whose function contains the check. Why it exists: the class name promises atomicity, and people read it as a property of the variable rather than of each operation.
- **"`compareAndSet` on an `AtomicReference` uses `equals`."** Correction: it compares with `==`; an equal but distinct object fails the CAS [Lab: CompareAndSetTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/CompareAndSetTest.java). Why it exists: collections compare with `equals`, and with small boxed integers or literal strings, which are shared, the identity comparison happens to give the `equals` answer in tests.
- **"`volatile` plus `AtomicInteger` methods is redundant; `volatile` alone is enough for a counter."** Correction: `volatile` gives visibility and ordering, not atomicity of `++` ([Q11.22](11-concurrency-threads-and-jmm.md#q11-22)); the atomic classes add the atomic read-modify-write on top of volatile semantics. Why it exists: both are described as "thread-safe" in passing, and a `volatile` counter seems to work in light testing because lost updates need real overlap.

Drilled in [Q12.13](#q12-13), [Q12.14](#q12-14) and [Q12.15](#q12-15); [§6](#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes) continues with the access modes underneath, and [Exercise 12.2](#ex12-2) and [Exercise 12.3](#ex12-3) use atomics as building blocks.
<!-- /TASK: SEC-M12-05 -->

## 6. `VarHandle`: atomic access to fields and arrays, and memory-ordering modes
### The problem it solves

A product-catalogue cache holds four million `CacheEntry` objects, and the eviction policy needs a hit count on each one, updated by every request thread. The obvious version gives each entry an `AtomicInteger hits` field. It is correct, but each entry now points to a second object: four million extra objects, each with its own header, and one more pointer to follow on every hit (object layout and headers are [08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers)'s). [§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem) showed the older answer, a field updater, which keeps the `int` inside the entry but checks the receiver's class on every call (`accessCheck` in the JDK 25 source) [Src: JDK 25, java.util.concurrent.atomic.AtomicIntegerFieldUpdater](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicIntegerFieldUpdater.java). Libraries that could not afford either went around the platform: they took `sun.misc.Unsafe`, asked it for the field's memory offset, and called `compareAndSwapInt(object, offset, expected, new)` directly. That is fast, but nothing checks the offset or the types, and the methods are now on their way out of the JDK. JEP 193 states the problem the same way: the only options were "a stand-alone `AtomicInteger` (adding both space overhead and additional concurrency issues to manage indirection)", field updaters "(often encountering more overhead than the operation itself)", or `sun.misc.Unsafe`, which is "unsafe (and unportable and unsupported)" [Doc: JEP 193](https://openjdk.org/jeps/193).

A second need comes from the same libraries: a queue or a cache that publishes an object to readers wants the ordering guarantee it actually needs and no stronger one. A `volatile` write orders more than a one-way publication requires, and the JLS offers nothing between a plain field and a `volatile` one ([11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity)).

A **`VarHandle`** (`java.lang.invoke.VarHandle`, [Final since Java 9, JEP 193]) solves both. It is "a dynamically strongly typed reference to a variable", such as a static field, an instance field or an array element, with access "under various *access modes*, including plain read/write access, volatile read/write access, and compare-and-set" [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html). This section explains how a `VarHandle` is created and called, the access modes from plain to volatile, the atomic updates and fences, how the JDK itself uses `VarHandle` and its internal `Unsafe`, and why application code should still prefer the atomic classes and locks.

### Mental model

A `VarHandle` is a typed remote control for one kind of variable. You build it once for "the `hits` field of `CacheEntry`" or "an element of a `long[]`", and then point it at a particular entry or a particular array and index on each call. The buttons on the remote are the access modes: read, write, compare-and-set, add, each in a choice of strengths. Pressing "compare-and-set" on the `hits` remote with entry `e` does exactly what `AtomicInteger.compareAndSet` would do, but on the `int` that lives inside `e`, so no second object is needed.

The strengths are the part to get right. Think of a shared notebook ([11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)): a *plain* write is a note in pencil that another reader may not see, or may see out of order with your other notes; an *opaque* write is in ink and never torn, but promises nothing about the notes around it; a *release* write is "everything I wrote before this is already in the notebook", and the matching *acquire* read is "I read this before anything after it"; a *volatile* write also takes a place in one order that every thread agrees on.

| Mode (weakest first) | Read / write methods | What it guarantees [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html) | Typical use |
|---|---|---|---|
| Plain | `get` / `set` | As a non-`volatile` field: bitwise atomic only for references and values of at most 32 bits, "no observable ordering constraints" for other threads | Data confined to one thread, or ordered by a later release or a lock |
| Opaque | `getOpaque` / `setOpaque` | Bitwise atomic and "coherently ordered with respect to accesses to the same variable"; "no assurance of memory ordering effects with respect to other threads" | A progress or statistics value read on its own, where no other variable depends on it |
| Release / acquire | `setRelease` / `getAcquire` | Opaque, plus: acquire reads "and their subsequent accesses are ordered after matching *Release* mode writes and their previous accesses" | Publishing an object or a slot to readers (one-way handoff) |
| Volatile | `getVolatile` / `setVolatile` | Acquire and release, plus "all *Volatile* operations are totally ordered with respect to each other"; the same as a `volatile` field | The default when two variables or two threads must agree on an order |

What to notice: each row adds a guarantee to the one above it, and only the last row is the `volatile` that [11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity) proves programs correct with.

### How it actually works

**Creating a handle.** A field handle comes from a `MethodHandles.Lookup`: `MethodHandles.lookup().findVarHandle(CacheEntry.class, "hits", int.class)` for an instance field, `findStaticVarHandle` for a static field, and `unreflectVarHandle` to convert a `java.lang.reflect.Field`. Access is checked "immediately on behalf of the lookup class", once, when the handle is created, not on every call as core reflection does [Src: JDK 25, java.lang.invoke.MethodHandles](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/MethodHandles.java) [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html). Because the check is done at creation, the Javadoc warns that a handle to a private field "can be used in any place by any caller who receives a reference to it", so it should be kept private. `findVarHandle` needs the field's exact declared type (asking for `long.class` on an `int` field throws `NoSuchFieldException`), and, unlike a field updater, it accepts a field that is not `volatile` [Lab: FieldHandleTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/FieldHandleTest.java). An array handle comes from `MethodHandles.arrayElementVarHandle(long[].class)`; its coordinates are the array and an `int` index, and it checks the index like an array access (`ArrayIndexOutOfBoundsException: Index 4 out of bounds for length 4`) [Lab: ArrayElementHandleTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/ArrayElementHandleTest.java). `byteArrayViewVarHandle` and `byteBufferViewVarHandle` view a `byte[]` or a `ByteBuffer` as `int`s, `long`s and so on, and off-heap memory goes through the Foreign Function & Memory API's `MemorySegment` ([08 §8](08-jvm-memory-and-class-loading.md#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)).

**Variable type, coordinates and access mode types.** Each handle has a *variable type* (`int` for `hits`) and a list of *coordinate types* that locate one variable (`CacheEntry` for a field; `long[]` and `int` for an array element) [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html). Every access mode has an *access mode type*, a `MethodType` built from them: for `compareAndSet` on the `count` field of a class `Probe` it prints `(Probe,int,int)boolean`, and for `getAndAdd` on a `long[]` element `(long[],int,long)long` [Lab: CallSiteTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/CallSiteTypesTest.java) [Lab: ArrayElementHandleTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/ArrayElementHandleTest.java). There are 31 access modes in `VarHandle.AccessMode` on Java 25: four reads, four writes, eleven compare-and-set, compare-and-exchange and get-and-set variants, three get-and-add variants and nine bitwise ones [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). Not every mode applies to every variable: on a `final` field only the reads are supported, numeric modes need a numeric primitive, bitwise modes need `boolean` or an integral type, and an unsupported mode throws `UnsupportedOperationException` with the method name as its message (`set`, `compareAndSet`, `getAndAdd`) [Src: JDK 25, java.lang.invoke.MethodHandles](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/MethodHandles.java) [Lab: FieldHandleTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/FieldHandleTest.java). For `float` and `double`, CAS compares bit patterns, so `-0.0` and `+0.0` differ and one NaN may not match another.

**Signature polymorphism: why a wrong call compiles.** The access mode methods are declared as `native Object get(Object... args)` and so on, marked `@MethodHandle.PolymorphicSignature` [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). For such a *signature polymorphic* method, javac does not convert the arguments to `Object[]`: it records the static types of the arguments as written, and the return type from the cast around the call (`Object` for an uncast expression, `void` for a statement), in the call site's descriptor [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html). Nothing checks that descriptor at compile time. When the call runs, the handle compares it with its access mode type and, by default, adapts it "as if by `asType`": references are cast, primitives are boxed, unboxed or widened. So in the lab `(long) COUNT.get(probe)` on an `int` field works (widening); `(short) COUNT.get(probe)` throws `WrongMethodTypeException` ("cannot convert MethodHandle(VarHandle,Probe)int to (VarHandle,Probe)short"); `COUNT.compareAndSet(probe, 0L, 1L)` compiles and throws `WrongMethodTypeException` ("cannot convert MethodHandle(VarHandle,Probe,int,int)boolean to (VarHandle,Probe,long,long)boolean"), leaving the field unchanged; and a reference that does not cast, an `Integer` passed as `Object` to a `String` field's `set`, throws `ClassCastException` ("Cannot cast java.lang.Integer to java.lang.String") [Lab: CallSiteTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/CallSiteTypesTest.java). `withInvokeExactBehavior()` (`@since 16`) returns a handle that accepts only an exact match: there even the widening cast and a `getAndAdd` used as a statement (descriptor `void` against `int`) fail with `WrongMethodTypeException` [Lab: CallSiteTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/CallSiteTypesTest.java) [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). Calling an access mode method through `Method.invoke` does not work at all: it throws `UnsupportedOperationException` ("VarHandle access mode methods cannot be invoked reflectively") [Lab: FieldHandleTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/FieldHandleTest.java). The same mechanism is what `MethodHandle.invokeExact` uses ([08 §7](08-jvm-memory-and-class-loading.md#7-reflection-methodhandles-and-their-cost)).

**Why the handle lives in a `static final` field.** JEP 193 says handles "should be held in static final fields", which "ensures that constant folding will occur for access mode method invocations, such as folding away method signature checks and/or argument cast checks" [Doc: JEP 193](https://openjdk.org/jeps/193). Once the JIT treats the handle as a constant, it can inline the whole chain down to the memory access ([10 §2](10-jvm-performance-and-troubleshooting.md#2-what-the-jit-does-inlining-devirtualization-intrinsics-and-deoptimization)). That chain is short: for an `int` field, `compareAndSet` ends in `UNSAFE.compareAndSetInt(Objects.requireNonNull(handle.receiverType.cast(holder)), handle.fieldOffset, expected, value)` on the JDK-internal `jdk.internal.misc.Unsafe`, the same intrinsic `AtomicInteger` calls ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)) [Src: JDK 25, java.lang.invoke.VarHandleInts, generated from X-VarHandle.java.template](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/X-VarHandle.java.template). The receiver cast and the null check in that line are the "safety checks" JEP 193 accepted, with the goal that the generated code be "almost identical" to the `sun.misc.Unsafe` version [Doc: JEP 193](https://openjdk.org/jeps/193).

**Memory ordering modes.** The four strengths of the table are defined in the `VarHandle` Javadoc, not in the JLS: chapter 17 of the JLS 25 defines plain and `volatile` accesses, locks and `final` fields, and contains no opaque or acquire/release access modes [Doc: JLS 25 chapter 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html). JEP 193 designed the modes "to be compatible with C/C++11 atomics without depending on a revised update to the Java Memory Model" [Doc: JEP 193](https://openjdk.org/jeps/193), the Javadoc says that "more precise phrasing ... may accompany future updates of the Java Language Specification" [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html), and JEP 188, "Java Memory Model Update", is an informational JEP still in Draft status [Doc: JEP 188](https://openjdk.org/jeps/188). In practice, reason with happens-before only about `volatile` and locks, and treat the weaker modes as the Javadoc's contract. The access modes "override any memory ordering effects specified at the declaration site": `get` on a `volatile` field is a plain read, and mixing modes on one variable needs "extreme care since the Java Memory Model may permit surprising results" [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). `setRelease` "ensures that prior loads and stores are not reordered after this access", and `getAcquire` "ensures that subsequent loads and stores are not reordered before this access"; their API notes compare them with C++ `memory_order_release` and `memory_order_acquire` [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). The lab asserts only the guarantee: in 50 repetitions, a reader that sees a `PriceList` through `getAcquire` always sees the three plain fields the writer set before `setRelease` [Lab: ReleaseAcquireTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/ReleaseAcquireTest.java). What a weaker pair, plain or opaque, would let a reader see is claimed from the Javadoc only (STYLE-GUIDE §7.5).

**Atomic updates and fences.** Each read-modify-write mode exists with volatile effects and usually in acquire, release and, for weak CAS, plain variants: `compareAndSet`, `compareAndExchange` (returns the witness value, as in [§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)), `weakCompareAndSet` (may fail spuriously, for retry loops), `getAndSet`, `getAndAdd`, and `getAndBitwiseOr`/`And`/`Xor` [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html). JEP 193's own example of a numeric mode is "get-and-add with plain memory order effects for writing and acquire memory order effects for reading", which is `getAndAddAcquire` [Doc: JEP 193](https://openjdk.org/jeps/193). The static fences order accesses around a point rather than on one variable: `fullFence` ("loads and stores before the fence will not be reordered with loads and stores after the fence", like C++ `memory_order_seq_cst`), `acquireFence` (loads before, against loads and stores after), `releaseFence` (loads and stores before, against stores after), `loadLoadFence` and `storeStoreFence` [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). How much each costs depends on the processor. In C2-compiled code on x86-64, the acquire and release barriers match an instruction rule with "(empty encoding)" and size 0, so they only stop the compiler from reordering, while on AArch64 the same barriers emit `dmb ishld` (acquire) and `dmb ishst` plus `dmb ishld` (release) [Src: HotSpot jdk-25-ga, x86_64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/x86_64.ad) [Src: HotSpot jdk-25-ga, aarch64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/aarch64/aarch64.ad). HotSpot's own C++ runtime shows the same split: on Linux x86 only its store-load `fence()` emits an instruction (`lock; addl $0,0(%rsp)`), on Linux AArch64 `acquire()` and `release()` are hardware fences [Src: HotSpot jdk-25-ga, orderAccess_linux_x86.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os_cpu/linux_x86/orderAccess_linux_x86.hpp) [Src: HotSpot jdk-25-ga, orderAccess_linux_aarch64.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os_cpu/linux_aarch64/orderAccess_linux_aarch64.hpp). That is why a mode that is too weak can look correct on x86 and fail on ARM servers.

**How the JDK uses them.** `AtomicReference`, `AtomicBoolean`, `AtomicIntegerArray`, `AtomicReferenceArray`, `FutureTask` and `ConcurrentLinkedQueue` keep `static final VarHandle` fields and do their CAS through them. `AtomicInteger`, `AtomicLong` and `ConcurrentHashMap` call `jdk.internal.misc.Unsafe` instead; `AtomicInteger`'s source explains that it was "intended to be implemented using VarHandles, but there are unresolved cyclic startup dependencies" [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java) [Src: JDK 25, java.util.concurrent.atomic.AtomicReference](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicReference.java) [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java). The lab checks the static field types of these classes [Lab: JdkUsageTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/JdkUsageTest.java). Every atomic class documents its methods "with memory effects as specified by" a `VarHandle` mode, so the table above is also the specification of `AtomicInteger.lazySet` (`setRelease`), `getPlain`, `getOpaque` and `getAcquire`.

**`sun.misc.Unsafe` on the way out.** The `sun.misc.Unsafe` in the `jdk.unsupported` module is a separate class from the JDK's internal one. JEP 471 deprecated its memory-access methods for removal in Java 23, naming the replacements one by one: `compareAndSwap[Type]` → `VarHandle::compareAndSet`, `putOrdered[Type]` → `VarHandle::setRelease`, `get[Type]Volatile` → `VarHandle::getVolatile`, and `objectFieldOffset` is among the methods whose use cases "are now addressed by `VarHandle` and `MemorySegment::ofArray`" [Doc: JEP 471](https://openjdk.org/jeps/471). JEP 498 made Java 24 warn "on the first occasion that any memory-access method" is used [Doc: JEP 498](https://openjdk.org/jeps/498). In the lab, on Java 25, a CAS through `sun.misc.Unsafe` prints exactly one `WARNING: A terminally deprecated method in sun.misc.Unsafe has been called` block, naming `objectFieldOffset` (the first such call) and the calling class, and then succeeds; with `--sun-misc-unsafe-memory-access=deny` the same program ends with `Exception in thread "main" java.lang.UnsupportedOperationException: objectFieldOffset` [Lab: UnsafeWarningTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/UnsafeWarningTest.java). The other values are `allow` (no warning) and `debug` (a warning and a stack trace on every use) [Doc: JEP 471](https://openjdk.org/jeps/471). [08 §8](08-jvm-memory-and-class-loading.md#8-native-code-and-memory-jni-and-the-foreign-function--memory-api) covers the off-heap half of the same migration.

### Code

**A hit count inside each entry.** The approach: declare the count as an ordinary `int` field of the entry and update it through one `VarHandle` shared by all entries, so the entry carries four bytes for the count and no extra object.

1. Create the handle once, in a `static final` field initialized in a static block; `findVarHandle` throws checked exceptions, which a static initializer must wrap.
2. `recordHit()` calls `getAndAdd(this, 1)`. The `(int)` cast gives javac the call site's return type, so the descriptor matches the access mode type `(CacheEntry,int)int` and the call needs no adaptation.
3. `hits()` reads the field directly: it is declared `volatile`, so a plain Java read is a volatile read. (Through the handle, `get` would be a *plain* read, because the access mode overrides the declaration.)

```java
package dev.interview.concurrency.m12.s06;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// M12 §6: a cache entry that counts its own hits. The count is an int field of the entry, updated atomically through
// one static final VarHandle shared by every entry, so a million entries carry a million ints and no AtomicInteger
// objects.
public final class CacheEntry {

    private static final VarHandle HITS;

    static {
        try {
            HITS = MethodHandles.lookup().findVarHandle(CacheEntry.class, "hits", int.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private final String key;
    private final String value;
    private volatile int hits;

    public CacheEntry(String key, String value) {
        this.key = key;
        this.value = value;
    }

    // Counts one hit and returns the new count. The cast tells javac the call site's return type: int.
    public int recordHit() {
        return (int) HITS.getAndAdd(this, 1) + 1;
    }

    public int hits() {
        return hits;
    }

    public String key() {
        return key;
    }

    public String value() {
        return value;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s06/CacheEntry.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s06/CacheEntry.java)</sub>

In the lab, four threads recording 10,000 hits each on one entry always leave 40,000 (20 repetitions), and a hand-written `getVolatile` + `compareAndSet` loop on a `volatile int` field gives the same invariant [Lab: FieldHandleTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/FieldHandleTest.java).

**Atomic updates on array elements.** The approach: keep a histogram as one `long[]` and update each bucket through an array-element handle, so the buckets are contiguous primitives instead of one `AtomicLong` object each.

1. `MethodHandles.arrayElementVarHandle(long[].class)` gives a handle whose coordinates are `(long[], int)`.
2. `increment` passes the array, the index and `1L`; the element is updated atomically, independently of its neighbours.
3. `get` uses `getVolatile`, because `counts[bucket]` would be a plain array read: `volatile` cannot be declared on array elements ([11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity)).

```java
package dev.interview.concurrency.m12.s06;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// M12 §6: a latency histogram as one plain long[] whose elements are updated atomically through an array-element
// VarHandle, instead of one AtomicLong object per bucket (or an AtomicLongArray wrapper around the same array).
public final class BucketCounts {

    private static final VarHandle COUNTS = MethodHandles.arrayElementVarHandle(long[].class);

    private final long[] counts;

    public BucketCounts(int buckets) {
        this.counts = new long[buckets];
    }

    public void increment(int bucket) {
        COUNTS.getAndAdd(counts, bucket, 1L);
    }

    // A volatile read of one element: a plain counts[bucket] would be an ordinary array read with no ordering.
    public long get(int bucket) {
        return (long) COUNTS.getVolatile(counts, bucket);
    }

    public int buckets() {
        return counts.length;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s06/BucketCounts.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s06/BucketCounts.java)</sub>

`AtomicLongArray` does the same thing behind a class and is the better choice in application code; `BucketCounts` shows the mechanism. Four threads spreading 16,000 increments each over 8 buckets leave exactly 8,000 in every bucket in 20 of 20 repetitions [Lab: ArrayElementHandleTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/ArrayElementHandleTest.java).

**Release/acquire publication.** The approach: a slot that one producer fills and readers poll, with the weakest pair of modes that still publishes the object safely.

1. The field is a plain `T value`; it is only ever accessed through the handle. Generic fields are looked up by their erasure, `Object.class`.
2. `publish` uses `setRelease`: every write the producer made before it (the object's fields) is ordered before the write of the reference.
3. `poll` uses `getAcquire`: a reader that sees the reference sees those earlier writes. Opaque on either side would drop that guarantee.

```java
package dev.interview.concurrency.m12.s06;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// M12 §6: a single-slot handoff from one producer to its consumers. The field is not volatile; every access goes
// through the VarHandle in release (write) and acquire (read) mode, which is enough to publish an object: a reader
// that sees the reference also sees every write the producer made before setRelease.
public final class Handoff<T> {

    private static final VarHandle VALUE;

    static {
        try {
            VALUE = MethodHandles.lookup().findVarHandle(Handoff.class, "value", Object.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @SuppressWarnings("unused") // accessed only through VALUE
    private T value;

    public void publish(T item) {
        VALUE.setRelease(this, item);
    }

    // Returns the published item, or null if nothing has been published yet.
    @SuppressWarnings("unchecked")
    public T poll() {
        return (T) VALUE.getAcquire(this);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s06/Handoff.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s06/Handoff.java)</sub>

A `volatile` field or an `AtomicReference` would publish just as safely with stronger ordering; release/acquire is what a library chooses after it has shown that nothing else depends on the total order.

**A wrong call site compiles.** The approach: call `compareAndSet` on an `int` field with `long` literals, which javac accepts because the method is signature polymorphic, and observe the failure at run time.

1. `0L` and `1L` make the call site's descriptor `(VarHandle,Probe,long,long)boolean`.
2. The handle's access mode type is `(Probe,int,int)boolean`; `long` cannot be converted to `int` by `asType`, so the call throws before touching the field.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/CallSiteTypesTest.java
    @Test
    @DisplayName("M12 §6 · a call site with the wrong static types compiles and fails at run time")
    void wrongArgumentTypesFailAtRunTime() {
        Probe probe = new Probe();

        assertThatThrownBy(() -> {
                    boolean swapped = COUNT.compareAndSet(probe, 0L, 1L);
                })
                .isInstanceOf(WrongMethodTypeException.class)
                .hasMessage(
                        "cannot convert MethodHandle(VarHandle,Probe,int,int)boolean to (VarHandle,Probe,long,long)boolean");
        assertThat(probe.count).isZero();
    }
```

#### Legacy

Before Java 9, libraries reached the same CAS through `sun.misc.Unsafe`: take the singleton from its private `theUnsafe` field, compute the field's offset once, and pass object and offset on each call. Nothing checks that the offset belongs to that object's class or that the types match. On Java 25 the program still works, with the warning above.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/UnsafeCasProbe.java
    @SuppressWarnings("removal")
    public static void main(String[] args) throws ReflectiveOperationException {
        Field theUnsafe = Unsafe.class.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Unsafe unsafe = (Unsafe) theUnsafe.get(null);
        long offset = unsafe.objectFieldOffset(UnsafeCasProbe.class.getDeclaredField("value"));
        UnsafeCasProbe probe = new UnsafeCasProbe();
        boolean swapped = unsafe.compareAndSwapInt(probe, offset, 0, 1);
        System.out.println("cas=" + swapped + " value=" + probe.value);
    }
```

The migration is mechanical: the offset becomes a `static final VarHandle`, and `unsafe.compareAndSwapInt(probe, offset, 0, 1)` becomes `VALUE.compareAndSet(probe, 0, 1)` [Doc: JEP 471](https://openjdk.org/jeps/471).

### Failure modes and operations

- **A handle that is not a constant.** A `VarHandle` looked up on every call, or kept in an instance field, a local variable or a map, does the lookup and access check each time and loses the constant folding that removes the signature and cast checks [Doc: JEP 193](https://openjdk.org/jeps/193). The code stays correct and becomes slower on a hot path; the evidence is a CPU profile with time in `java.lang.invoke` frames ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)). Keep handles in `static final` fields.
- **A wrong call site found in production.** Because javac does not check the descriptor, a refactoring that changes a field from `int` to `long`, or a literal written as `1` where the variable is `long`, compiles everywhere and fails only when that path runs, with `WrongMethodTypeException` or `ClassCastException` [Lab: CallSiteTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/CallSiteTypesTest.java). A rarely taken path (an eviction, an error branch) can ship broken. Each handle's call sites need a test that runs them; a handle created with `withInvokeExactBehavior()` turns silent adaptations into failures in those tests.
- **Weaker modes without a proof.** A mode one step too weak (opaque where acquire was needed, a plain read of a flag that guards other data) gives a race the JMM allows but x86 rarely shows, because there the processor already keeps the order that acquire and release ask for and C2 emits no instruction for them; the same code on AArch64 hosts, where the barriers are real `dmb` instructions, or after a JIT change that reorders the loads, can show stale or half-initialized data [Src: HotSpot jdk-25-ga, x86_64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/x86_64.ad) [Src: HotSpot jdk-25-ga, aarch64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/aarch64/aarch64.ad). No test can prove the weaker mode correct, which is why the argument must be written down and reviewed.
- **Mixed access to one variable.** A field updated through the handle in one method and written with a plain assignment in another (`entry.hits = 0` in a reset) is a data race again: the plain write is not atomic with the CAS, and the Javadoc warns that mixed access may give "surprising results" [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). The symptom is a lost reset or a lost update under load. Route every access to the variable through the handle, or through `volatile` semantics that the design accounts for.
- **Contention.** A `VarHandle` CAS on a hot field contends exactly like an `AtomicInteger`, because it ends in the same intrinsic [Src: JDK 25, java.lang.invoke.VarHandleInts, generated from X-VarHandle.java.template](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/X-VarHandle.java.template): the losers retry on the CPU and nothing parks ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)). Adjacent array elements and adjacent fields of small objects share cache lines, so updating neighbours from different threads also contends (false sharing, [§7](#7-contention-longadder-striping-and-false-sharing-contended)).
- **`Unsafe` warnings after a JDK upgrade, and the next step.** On Java 24 and 25 a library that still calls the memory-access methods of `sun.misc.Unsafe` prints the warning block once at its first use [Lab: UnsafeWarningTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/UnsafeWarningTest.java). JEP 498 announces that "JDK 26 or later will throw an exception whenever a memory-access method is used" [Doc: JEP 498](https://openjdk.org/jeps/498). Observability: the warning names the method and the calling class and JAR; `--sun-misc-unsafe-memory-access=debug` prints a stack trace on every use, and a JFR recording started on the command line records `jdk.DeprecatedInvocation` events for terminally deprecated methods [Doc: JEP 471](https://openjdk.org/jeps/471). Deployment: run the test suite with `deny` before upgrading, so the libraries that break are found in CI rather than at startup.

> [!IMPORTANT]
> **Production scenario: the queue that lost messages only on ARM.** *As the interviewer frames it:* "We moved our order-ingest service to ARM instances to cut costs. It uses a small in-house ring buffer between the network threads and the workers. Since the move, a few orders a day are processed with an empty customer ID, though every order we log on the network side has one. On the x86 fleet this never happened, and the buffer's stress test passes on both."
> **Reasoning.** An order that is complete when it is enqueued and incomplete when it is dequeued points at publication: the worker saw the reference to the order before the writes that filled it in. Reading the buffer's code finds the cause: the producer writes each slot with `setRelease`, but the consumer reads it with `getOpaque`, chosen because it "is cheaper". Opaque gives "no assurance of memory ordering effects with respect to other threads" [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java), so the order's fields may be read before the slot. On x86-64, C2 emits no instruction for an acquire barrier, because the processor keeps those reads in order anyway, so the bug was invisible; on AArch64 an acquire is a real `dmb ishld`, and leaving it out lets the processor reorder the reads [Src: HotSpot jdk-25-ga, x86_64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/x86_64.ad) [Src: HotSpot jdk-25-ga, aarch64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/aarch64/aarch64.ad). The stress test passes because it asserts nothing the JMM guarantees about weak modes, and no test can force the reordering. Fix: `getAcquire` on the consumer side, which makes the pair a release/acquire publication [Lab: ReleaseAcquireTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/ReleaseAcquireTest.java); or replace the buffer with an `ArrayBlockingQueue` ([§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)) unless a profile shows the JDK queue is the bottleneck. Prevention: a review rule that any access mode weaker than volatile comes with a written ordering argument naming the matching release for every acquire, and CI on the production architecture.

> [!WARNING]
> **Legacy / deprecated.** `sun.misc.Unsafe` (module `jdk.unsupported`) gave libraries field offsets, CAS, ordered writes and off-heap memory with no type, bounds or lifetime checks; it became the standard trick for fast atomics on fields before Java 9. Its memory-access methods are [Deprecated for removal since Java 23 — use VarHandle and MemorySegment] [Doc: JEP 471](https://openjdk.org/jeps/471), and since Java 24 the first use prints a warning [Doc: JEP 498](https://openjdk.org/jeps/498). Migration: `objectFieldOffset` + `compareAndSwapInt` → a `static final VarHandle` from `findVarHandle` + `compareAndSet`; `putOrderedInt` → `setRelease`; `getIntVolatile`/`putIntVolatile` → `getVolatile`/`setVolatile`; off-heap memory → `MemorySegment` and `Arena` ([08 §8](08-jvm-memory-and-class-loading.md#8-native-code-and-memory-jni-and-the-foreign-function--memory-api)) [Doc: JEP 471](https://openjdk.org/jeps/471). The JDK's own classes use `jdk.internal.misc.Unsafe`, which is not exported and is not the class being removed. Finding the libraries that still call it is part of [07 §10](07-java-modern-language-features.md#10-migration-paths-from-java-8-to-25).

> [!NOTE]
> **Version notes.** Java 8 and earlier: no `VarHandle`; field-level atomics need a field updater or `sun.misc.Unsafe`, and `lazySet` (`@since 1.6`, today specified as `setRelease`) is the atomic classes' only write weaker than volatile [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java). Java 9: `VarHandle`, `MethodHandles.Lookup.findVarHandle`, `arrayElementVarHandle` and the fences [Final since Java 9, JEP 193] [Doc: JEP 193](https://openjdk.org/jeps/193). Java 16: `withInvokeExactBehavior()` and `hasInvokeExactBehavior()` (`@since 16`) [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). Java 18: `sun.misc.Unsafe.objectFieldOffset` [Deprecated for removal since Java 18 — use VarHandle] [Src: JDK 25, sun.misc.Unsafe](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.unsupported/share/classes/sun/misc/Unsafe.java). Java 22: `MemorySegment` for off-heap access [Doc: JEP 471](https://openjdk.org/jeps/471). Java 23: the remaining memory-access methods of `sun.misc.Unsafe` deprecated for removal and the `--sun-misc-unsafe-memory-access` option added, default `allow` [Doc: JEP 471](https://openjdk.org/jeps/471). Java 24: default `warn` [Doc: JEP 498](https://openjdk.org/jeps/498). Java 25 (default): as Java 24; the warning observed in the lab [Lab: UnsafeWarningTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/UnsafeWarningTest.java).

### Best practices and anti-patterns

- **Use the atomic classes, locks and concurrent collections in application code, and reach for `VarHandle` only in infrastructure where a measurement shows the extra objects or the updater overhead matter**, because the handle gives the same CAS ([Src: JDK 25, java.lang.invoke.VarHandleInts, generated from X-VarHandle.java.template](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/X-VarHandle.java.template)) with less safety: no compile-time type check and an easy path to weaker modes. This is [11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity)'s advice applied here.
- **Hold every handle in a `private static final` field, created in a static initializer**, because a constant handle is what lets the JIT fold away its checks and inline the access [Doc: JEP 193](https://openjdk.org/jeps/193), and a private one cannot be used by code that was never meant to have the access [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html).
- **Cast every result to the variable's exact type and pass arguments of the exact types (`1L` for a `long`)**, because the call site's static types are the descriptor, and only an exact match avoids a run-time adaptation or a `WrongMethodTypeException` [Lab: CallSiteTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/CallSiteTypesTest.java).
- **Cover every access mode call site with a test that runs it**, because javac does not check the types and a wrong call site fails only when it executes [Lab: CallSiteTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/CallSiteTypesTest.java).
- **Start with volatile modes (`getVolatile`, `setVolatile`, `compareAndSet`) and weaken one only with a written ordering argument**, because the weaker modes are defined only in the Javadoc, are not covered by the JLS happens-before rules, and fail mostly on weaker hardware [Doc: JLS 25 chapter 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html) [Src: HotSpot jdk-25-ga, aarch64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/aarch64/aarch64.ad).
- **Pair every `setRelease` with a `getAcquire` (or stronger) on the reading side**, because the release orders the writer's earlier writes only for a reader whose read is an acquire [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java).
- **Do not mix plain Java accesses and handle accesses on one variable**, because the plain access is neither atomic with the handle's updates nor ordered by them, and the Javadoc itself warns about mixed access.
- **Prefer a `VarHandle` to a new field updater, and both to `sun.misc.Unsafe`**, because JEP 193 was written to replace the updaters' overhead and `Unsafe`'s lack of checks [Doc: JEP 193](https://openjdk.org/jeps/193), and `Unsafe`'s memory-access methods already warn and will throw [Doc: JEP 498](https://openjdk.org/jeps/498).
- **Security:** do not hand a `VarHandle` for a private field to code you do not trust, because access is checked only when the handle is created, and whoever holds it can read and write the field from anywhere [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html); and treat the `sun.misc.Unsafe` warning as a supply-chain finding, because it names a dependency that bypasses the platform's integrity checks and will stop working [Doc: JEP 471](https://openjdk.org/jeps/471).

### Misconceptions and traps

- **"`VarHandle` is faster than `AtomicInteger`."** Correction: both end in the same `Unsafe` CAS intrinsic (`compareAndSetInt` and `getAndAddInt`), so one operation costs the same [Src: JDK 25, java.lang.invoke.VarHandleInts, generated from X-VarHandle.java.template](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/X-VarHandle.java.template) [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java); the saving is the separate `AtomicInteger` object per field, which matters only with very many instances. Why it exists: `VarHandle` is described as the low-level API, and low-level is read as fast; JEP 193's performance goal is to match `Unsafe`, not to beat the atomics.
- **"`getOpaque` is like reading a `volatile`."** Correction: opaque guarantees only that the access is bitwise atomic and coherent for that one variable; it orders nothing else, so a reader can see a reference before the fields it points to [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). Why it exists: both are "not plain" and both are bitwise atomic for every type, `long` and `double` included [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java), and on x86 the missing ordering rarely shows (Failure modes above).
- **"`setRelease` makes the write visible to other threads immediately."** Correction: release is about *order*, not timing: it promises that earlier writes are not reordered after it, and only a reader that later acquires the value gets that order [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). No access mode promises "immediately"; even `volatile` only promises that a read that comes later in the synchronization order sees the write ([11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)). Why it exists: "release" sounds like "flush", and the older name of the same write, `AtomicInteger.lazySet`, suggests a write that is merely late.
- **"`sun.misc.Unsafe` is fine because the JDK uses it."** Correction: the JDK uses `jdk.internal.misc.Unsafe`, an internal class in `java.base` that is not exported [Lab: JdkUsageTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/JdkUsageTest.java); the public `sun.misc.Unsafe` in `jdk.unsupported` is the one whose memory-access methods are deprecated for removal, warn on Java 25 and are planned to throw [Doc: JEP 471](https://openjdk.org/jeps/471) [Lab: UnsafeWarningTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/UnsafeWarningTest.java). Once true: in Java 8 the JDK's concurrency classes did call `sun.misc.Unsafe` itself [Src: jdk8u, AtomicInteger](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/concurrent/atomic/AtomicInteger.java); in Java 25 they use the internal class or `VarHandle`. Why it exists: years of blog posts and libraries (serializers, off-heap caches, Netty-style buffers) used `sun.misc.Unsafe` successfully.
- **"If it compiles, the `VarHandle` call has the right types."** Correction: access mode methods are signature polymorphic; javac records whatever types the call site has, and the check happens at run time [Lab: CallSiteTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/CallSiteTypesTest.java). Why it exists: everywhere else in Java, a call with the wrong argument types is a compile error.
- **"A `VarHandle` on a `volatile` field always gives volatile access."** Correction: the access mode decides: `get` and `set` are plain even on a `volatile` field [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). Why it exists: with a field updater and with ordinary Java code the declaration decides, and `get` reads like the safe default.

Drilled in [Q12.16](#q12-16); [§7](#7-contention-longadder-striping-and-false-sharing-contended) continues with what happens when many threads update the same or neighbouring variables.

## 7. Contention: `LongAdder`, striping and false sharing (`@Contended`)
### The problem it solves

A checkout service counts its requests in one `static final AtomicLong` that every request thread increments, and keeps per-thread statistics in a shared `long[]` where thread *i* writes only slot *i*. Both are correct: no update is lost ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)). Both stop scaling as cores are added. Every `incrementAndGet` is an atomic read-modify-write of the same eight bytes (one `lock xadd` on x86-64, a CAS that may retry elsewhere, [§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)), so the cores take turns owning them. The array is worse in a way the code does not show: the slots are separate variables, but neighbouring `long`s sit on the same cache line, so threads that never touch each other's data still fight over the line. JEP 142 describes exactly that: "Memory contention occurs when two memory locations that are in use by two different cores end up on the same cache line and at least one of the cores is performing writes" [Doc: JEP 142](https://openjdk.org/jeps/142).

In the lab, on a 4-CPU cloud container (JDK 25.0.5.1, one manual run of three repetitions, 2026-12-24, no JMH), 4 threads × 20 million increments took 2.2–2.5 s on one `AtomicLong` and 0.23–0.27 s on one `LongAdder`; the same work on four adjacent elements of an `AtomicLongArray` took 2.9–3.5 s, and on four elements 128 bytes apart 0.55–0.61 s. These are observations of one machine, not numbers to quote ([10 §4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies) says why naive timing lies); the direction is what this section explains. It covers the two remedies, spreading one logical variable over several physical ones (`LongAdder`, `LongAccumulator`, lock striping) and keeping independent variables on separate cache lines (padding and `@Contended`), and how to tell when either is worth its memory.

### Mental model

Picture a shop with one tally sheet on the counter. Every cashier must walk to the counter, take the sheet, add a mark and put it back; with eight cashiers, most of the time is spent queuing for the sheet, not counting. Give each cashier a pad instead, and add up the pads when the manager asks for the total: marking is instant, and the total costs a walk past every pad. That is a `LongAdder`: a base value plus an array of cells, where contending threads write to different cells and `sum()` adds them all.

False sharing is a second, sneakier queue. The processor does not move single variables between cores; it moves whole cache lines (64 bytes in HotSpot's x86-64 and AArch64 definitions [Src: HotSpot jdk-25-ga, globalDefinitions_x86.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/globalDefinitions_x86.hpp)). Two cashiers with their own pads, but both pads glued to the same clipboard, still pass the clipboard back and forth. Padding puts each pad on its own clipboard.

```mermaid
flowchart TD
    A["increment()"] --> B{"cells exist?"}
    B -- no --> C["CAS base"]
    C -- success --> D["done"]
    C -- "failure (contention)" --> E["hash thread to a cell (probe)"]
    B -- yes --> E
    E --> F{"cell present?"}
    F -- no --> G["create cell under the cellsBusy spinlock"]
    G --> D
    F -- yes --> H["CAS the cell"]
    H -- success --> D
    H -- failure --> I["rehash the probe, or double the table (up to the CPU count)"]
    I --> E
    S["sum()"] --> T["base + every cell, read one by one"]
```

What to notice: writers spread themselves over cells only after a CAS fails, so an uncontended adder costs one CAS on `base` like an `AtomicLong`; readers pay for the spread, because `sum()` reads every cell and is not one atomic snapshot.

### How it actually works

**Cache lines and coherence, in one paragraph.** Caches keep copies of memory in lines, and a coherence protocol lets many cores hold a line for reading but only one hold it for writing. A core that writes a line another core is using must first take ownership of it, which invalidates the other copies; if both keep writing, the line moves back and forth between their caches on every write. That traffic is what JEP 142 calls memory contention, and it happens whether the two writes are to the same variable (true sharing, the `AtomicLong`) or to different variables on the same line (false sharing, the array slots) [Doc: JEP 142](https://openjdk.org/jeps/142). HotSpot's platform files define `DEFAULT_CACHE_LINE_SIZE` as 64 for both x86 and AArch64, and a default padding of twice that, because "adjacent cache line prefetchers on some hardware may pull two cache lines on access" [Src: HotSpot jdk-25-ga, globalDefinitions_x86.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/globalDefinitions_x86.hpp) [Src: HotSpot jdk-25-ga, globalDefinitions_aarch64.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/aarch64/globalDefinitions_aarch64.hpp). The Java language itself knows nothing of cache lines: the JLS only promises that "updates to one field or element must not interact with reads or updates of any other field or element" [Doc: JLS §17.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.6), so false sharing can slow a program but never change its results.

**`LongAdder` and `Striped64`.** `LongAdder` (`@since 1.8`) extends the package-private `Striped64`, which holds a `volatile long base`, a lazily created `volatile Cell[] cells`, and a `volatile int cellsBusy` spinlock [Src: JDK 25, java.util.concurrent.atomic.Striped64](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/Striped64.java). `add(x)` first tries a CAS on `base`; only if the cells exist or that CAS fails does it pick a cell with the thread's probe (a per-thread hash kept for `ThreadLocalRandom`; the source's comment says "for the current carrier thread", so virtual threads share their carrier's probe) and CAS that cell; if the cell is missing or its CAS fails, the slow path `longAccumulate` takes over [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java). The class comment states the growth policy: "Upon first contention (a failed CAS on base update), the table is initialized to size 2. The table size is doubled upon further contention until reaching the nearest power of two greater than or equal to the number of CPUS"; a thread that collides at full size gets a new probe ("Marsaglia XorShift") instead of a bigger table, and cells are never removed, even when the threads that used them have ended [Src: JDK 25, java.util.concurrent.atomic.Striped64](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/Striped64.java). Each `Cell` is a `volatile long` updated with `weakCompareAndSetRelease` through a `VarHandle` ([§6](#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes)), and the class is annotated `@jdk.internal.vm.annotation.Contended`, because "Atomic objects residing in arrays will tend to be placed adjacent to each other, and so will most often share cache lines (with a huge negative performance impact) without this precaution" [Src: JDK 25, java.util.concurrent.atomic.Striped64](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/Striped64.java) [Lab: JdkContendedUsageTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/JdkContendedUsageTest.java). In the lab, a `Cell`'s `value` field sat at offset 144 on a default JVM, after 128 bytes of padding (the test asserts at least the padding width) [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java): with at most one cell per CPU rounded up to a power of two, a contended adder on a 64-CPU host can hold 64 such cells, which is the "higher space consumption" the Javadoc trades for throughput.

**Reading an adder.** `sum()` is `base` plus every non-null cell, read one after another without a lock. Its Javadoc says: "The returned value is NOT an atomic snapshot; invocation in the absence of concurrent updates returns an accurate result, but concurrent updates that occur while the sum is being calculated might not be incorporated" [Doc: Java 25 API, LongAdder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAdder.html). After the writers are joined, the sum is exact: 8 threads × 10,000 increments read 80,000 in 20 of 20 repetitions [Lab: LongAdderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/LongAdderTest.java). `reset()` "is only effective if there are no concurrent updates", and `sumThenReset()` under concurrent updates is "not guaranteed to be the final value occurring before the reset", so a scraper that reads-and-resets a live adder can lose or double-count a few increments at the boundary [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java). There is no `incrementAndGet` and no `compareAndSet`: an adder cannot tell a thread what value its own update produced. It extends `Number` but deliberately does not define `equals`, `hashCode` or `compareTo`; two adders with the same sum are not equal [Lab: LongAdderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/LongAdderTest.java).

**`LongAccumulator` and the double variants.** `LongAccumulator(LongBinaryOperator, long identity)` generalizes the adder to any function: the Javadoc's example of a running maximum is `Long::max` with `Long.MIN_VALUE` as the identity, and `new LongAdder()` "is equivalent to `new LongAccumulator((x, y) -> x + y, 0L)`" [Doc: Java 25 API, LongAccumulator](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAccumulator.html) [Lab: LongAdderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/LongAdderTest.java). The contract is strict: "The order of accumulation within or across threads is not guaranteed and cannot be depended upon", the function "should be side-effect-free, since it may be re-applied when attempted updates fail due to contention", and it "should be associative and commutative" for predictable results [Doc: Java 25 API, LongAccumulator](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAccumulator.html). `accumulate` skips the CAS when the function returns the value already stored, so a maximum that rarely changes writes rarely [Src: JDK 25, java.util.concurrent.atomic.LongAccumulator](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAccumulator.java). `get()` has the same non-snapshot caveat as `sum()`, and `getThenReset()` returns to the identity [Lab: LongAdderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/LongAdderTest.java). `DoubleAdder` and `DoubleAccumulator` add a numeric caveat: because the order of accumulation is not fixed and "floating-point arithmetic is not strictly associative", `sum()` "need not be identical to the value that would be obtained in a sequential series of updates" [Src: JDK 25, java.util.concurrent.atomic.DoubleAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/DoubleAdder.java).

**Striping as a general technique.** The adder is one case of a broader idea: split one hot variable or lock into *N* independent stripes chosen by hash, so that unrelated operations rarely meet. `ConcurrentHashMap` uses it twice: it locks only the first node of the bin it changes (the internals are [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)), and it counts its mappings with a `baseCount` plus an array of `@Contended` `CounterCell`s "adapted from LongAdder and Striped64", so `size()` and `mappingCount()` add them up the same way and `mappingCount()` is documented as "an estimate" under concurrent changes [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java) [Lab: JdkContendedUsageTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/JdkContendedUsageTest.java). In application code the common form is a fixed array of locks indexed by a key's hash, the answer to [02 §8](02-java-equality-immutability-records.md#8-value-based-classes-and-identity)'s per-id lock map that grows without bound: the memory is fixed, the same key always gets the same lock, and two keys share a lock only when they fall into the same stripe (Code below). Striping trades exactness of whole-structure operations for throughput: anything that needs all stripes at once (a consistent total, a global lock) must visit or lock every stripe.

**False sharing and padding.** JEP 142 (Java 8) added a way to ask HotSpot to pad a field "before and after" so that "no other field (or other object) can end up on the same cache line" [Doc: JEP 142](https://openjdk.org/jeps/142). The annotation is `jdk.internal.vm.annotation.Contended`, in a package `java.base` does not export [Lab: JdkContendedUsageTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/JdkContendedUsageTest.java); its Javadoc defines *contention groups*: fields with the same tag are isolated from other groups but not from each other, a field without a tag gets its own anonymous group, a class-level annotation puts all unannotated fields into one group, and the effects add "significant space overhead" [Src: JDK 25, jdk.internal.vm.annotation.Contended](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/vm/annotation/Contended.java). HotSpot honors it only when three product flags allow: `EnableContended` (default `true`), `RestrictContended` (default `true`, "Restrict @Contended to trusted classes") and `ContendedPaddingWidth` (default 128, range 0–8192) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp). The class file parser ignores the annotation unless the class is "privileged", meaning loaded by the boot or platform loader (or otherwise allowed VM annotations), or `RestrictContended` is off [Src: HotSpot jdk-25-ga, classFileParser.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/classFileParser.cpp). The field layout builder then inserts a padding block of `ContendedPaddingWidth` bytes before each contention group and after the last one, and ignores the annotation on static fields [Src: HotSpot jdk-25-ga, fieldLayoutBuilder.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/fieldLayoutBuilder.cpp).

The lab measures all of it with field offsets in a child JVM [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java):
- An application class with `@Contended("g") long a, b`, `@Contended long c` and a plain `long d` is laid out as four longs 8 bytes apart by default: the annotation is silently ignored.
- With `-XX:-RestrictContended`, `a` and `b` stay adjacent (same group), while `c` and `d` are each at least 128 bytes from the group; a class-level `@Contended` moves the whole field block past 128 bytes of padding.
- `-XX:ContendedPaddingWidth=256` widens the gap to at least 256 bytes; `-XX:ContendedPaddingWidth=100` stops the JVM at startup with `ContendedPaddingWidth (100) must be a multiple of 8` [Src: HotSpot jdk-25-ga, jvmFlagConstraintsRuntime.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/flags/jvmFlagConstraintsRuntime.cpp).
- `-XX:-EnableContended` did not unpad the JDK's own `Striped64.Cell` on a default JVM: the class came from the default CDS archive ([10 §3](10-jvm-performance-and-troubleshooting.md#3-warm-up-and-start-up-class-data-sharing-and-the-ahead-of-time-cache)) with its archived layout. Only with `-Xshare:off` did `value` move to offset 16.

**Hand padding.** Before JEP 142, and still in libraries that cannot use an internal annotation, padding is written by hand: seven unused `long` fields around the hot one. The JVMS does not fix field order, and HotSpot chooses its own: in the lab, a class declaring `volatile int a`, then `long p1` to `p7`, then `volatile int b` had `a` at offset 12, in the gap after the 12-byte header and *before* the longs, and `b` at 72, so the two hot fields ended 60 bytes apart, close enough to share a 64-byte line (the test asserts that `a` precedes the longs and that the gap is under 64 bytes) [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java). Hand padding also protects only the fields inside one object: the object's neighbours in the heap are whatever the allocator put there ([08 §3](08-jvm-memory-and-class-loading.md#3-allocation-tlabs-escape-analysis-and-scalar-replacement) for TLABs).

**Where the JDK uses `@Contended` on Java 25.** In `java.base`, on `Striped64.Cell` and `ConcurrentHashMap.CounterCell` [Src: JDK 25, java.util.concurrent.atomic.Striped64](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/Striped64.java) [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). Java 8's `Thread` also annotated its `ThreadLocalRandom` seed and probe fields with `@sun.misc.Contended("tlr")` [Src: jdk8u, Thread](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/lang/Thread.java); on Java 25 those fields carry no annotation [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) [Lab: JdkContendedUsageTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/JdkContendedUsageTest.java).

### Code

**Request statistics with adders.** The approach: a metrics holder that every request thread writes and a scraper reads now and then, so writes must not contend and reads may be slightly behind.

1. Counts and sums are `LongAdder`s: `increment()` and `add(x)` spread over cells under contention.
2. The maximum is a `LongAccumulator` with `Long::max`; latencies are never negative, so `0` is a valid identity and an empty snapshot reads 0.
3. `snapshot()` reads each value separately; the record documents that the three numbers are not one atomic view.

```java
package dev.interview.concurrency.m12.s07;

import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

// M12 §7: request statistics written by every request thread and read by a metrics scraper a few times a minute.
// Counts and sums are LongAdders, the maximum is a LongAccumulator, so concurrent writers spread their updates over
// cells instead of retrying a CAS on one shared variable.
public final class RequestStats {

    private final LongAdder requests = new LongAdder();
    private final LongAdder totalMicros = new LongAdder();
    // Latencies are never negative, so 0 is an identity for max over them.
    private final LongAccumulator maxMicros = new LongAccumulator(Long::max, 0L);

    public void record(long latencyMicros) {
        requests.increment();
        totalMicros.add(latencyMicros);
        maxMicros.accumulate(latencyMicros);
    }

    // Each value is read separately, so under concurrent writes the three numbers need not describe the same set of
    // requests. That is acceptable for statistics; it is not acceptable for an invariant.
    public Snapshot snapshot() {
        return new Snapshot(requests.sum(), totalMicros.sum(), maxMicros.get());
    }

    public record Snapshot(long requests, long totalMicros, long maxMicros) {}
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s07/RequestStats.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s07/RequestStats.java)</sub>

Eight threads recording latencies 1 to 8,000 once each leave exactly 8,000 requests, a total of 32,004,000 and a maximum of 8,000 after they are joined, in 20 of 20 repetitions [Lab: RequestStatsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/RequestStatsTest.java). A scrape *during* the run may see a count that includes a request whose latency is not yet in the total. In a Spring Boot service, the same job is usually done by a Micrometer counter or timer, which is [44](44-observability-logging-metrics-slos.md)'s.

**Per-key locking with striped locks.** The approach: a fixed power-of-two array of `ReentrantLock`s, indexed by the key's spread hash, so memory stays bounded however many keys exist.

1. Round the requested stripe count up to a power of two, so `hash & (n - 1)` selects a stripe.
2. Spread the high bits of `hashCode` into the low ones, as `HashMap` does ([04 §3](04-java-collections-internals.md#3-hashmap-internals)), because the mask keeps only the low bits.
3. `withLock` uses the `lock()` → `try` → `finally unlock()` idiom of [§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized).

```java
package dev.interview.concurrency.m12.s07;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

// M12 §7: lock striping for per-key locking. A fixed array of locks is shared by an unbounded set of keys: each key
// maps to one stripe by its hash, so operations on the same key always serialize, operations on keys of different
// stripes run in parallel, and no lock is ever created or removed per key.
public final class StripedLocks {

    private final ReentrantLock[] stripes;

    public StripedLocks(int minimumStripes) {
        if (minimumStripes < 1 || minimumStripes > 1 << 16) {
            throw new IllegalArgumentException("stripes must be between 1 and 65536: " + minimumStripes);
        }
        int size = Integer.highestOneBit(minimumStripes - 1) << 1;
        stripes = new ReentrantLock[Math.max(1, size)];
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new ReentrantLock();
        }
    }

    public int stripes() {
        return stripes.length;
    }

    public ReentrantLock lockFor(Object key) {
        return stripes[indexFor(key)];
    }

    public <T> T withLock(Object key, Supplier<T> action) {
        ReentrantLock lock = lockFor(key);
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }

    // Spreads the high bits into the low ones (as HashMap does), because the mask keeps only the low bits.
    private int indexFor(Object key) {
        int h = key.hashCode();
        return (h ^ (h >>> 16)) & (stripes.length - 1);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s07/StripedLocks.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s07/StripedLocks.java)</sub>

With 4 stripes for 32 keys, 8 threads making 4,000 updates each to plain `long` counters, each under its key's stripe, leave exactly 1,000 in every counter in 20 of 20 repetitions; equal keys that are different `String` objects get the same lock [Lab: StripedLocksTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/StripedLocksTest.java). Two rules come with striping: never hold two stripes at once without a global order ([§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)), because two keys may hash to stripes in either order; and size the array for the expected parallelism, not the number of keys. For a per-key *value*, `ConcurrentHashMap.compute` usually removes the need for an explicit lock ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)).

**Seeing `@Contended` take effect.** The approach: compile a probe class that uses the internal annotation (it needs `--add-exports java.base/jdk.internal.vm.annotation=ALL-UNNAMED` to compile and `jdk.internal.misc.Unsafe.objectFieldOffset` to print offsets), then run it in child JVMs with different flags.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java
    @Test
    @DisplayName("M12 §7 · @Contended pads fields only with -XX:-RestrictContended")
    void paddingNeedsTheFlag() throws Exception {
        assumeSupportedPlatform();

        Map<String, Long> restricted = offsets(List.of(), "LayoutProbe$Grouped", "a", "b", "c", "d");
        Map<String, Long> unrestricted =
                offsets(List.of("-XX:-RestrictContended"), "LayoutProbe$Grouped", "a", "b", "c", "d");
        long width = unrestricted.get("width");

        // Restricted (the default): the annotation on an application class is ignored; four longs, 8 bytes apart.
        assertThat(restricted.get("width")).isEqualTo(128);
        assertThat(restricted.get("b") - restricted.get("a")).isEqualTo(8);
        assertThat(restricted.get("c") - restricted.get("b")).isEqualTo(8);
        assertThat(restricted.get("d") - restricted.get("c")).isEqualTo(8);
        // Unrestricted: a and b share group "g" and stay adjacent; c, in its own group, and the plain d are at least
        // a padding width away from the group.
        assertThat(unrestricted.get("b") - unrestricted.get("a")).isEqualTo(8);
        assertThat(unrestricted.get("c") - (unrestricted.get("b") + 8)).isGreaterThanOrEqualTo(width);
        assertThat(unrestricted.get("a") - (unrestricted.get("d") + 8)).isGreaterThanOrEqualTo(width);
    }
```

The probe's `Grouped` class declares `@Contended("g") volatile long a`, `@Contended("g") volatile long b`, `@Contended volatile long c` and `volatile long d`. On the default JVM nothing in the output reveals that the annotation was ignored: no warning is printed.

### Failure modes and operations

- **A global counter that stops scaling.** A single `AtomicLong`, a `synchronized` counter or one `ConcurrentHashMap` key updated by every request makes all cores serialize on one cache line; throughput flattens or falls as cores or threads are added, and CPU stays high because no thread parks: each stalls on the line inside its `lock xadd` [Src: HotSpot jdk-25-ga, x86_64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/x86_64.ad), or retries a failed CAS in `updateAndGet`-style loops ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)). Observability: a CPU profile with samples in `incrementAndGet` or `getAndAddLong` (an `Unsafe` intrinsic, so the frame may be inlined into its caller; [10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)); for a lock, JFR `jdk.JavaMonitorEnter` or `jdk.ThreadPark` events on one address ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). Fix: `LongAdder` for statistics, striping for locks [Doc: Java 25 API, LongAdder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAdder.html).
- **False sharing, which no Java tool names.** Independent per-thread slots, adjacent `AtomicLong`s in an array, or two hot fields of one object written by different threads contend exactly like one variable, with no lock and no failed CAS in sight [Doc: JEP 142](https://openjdk.org/jeps/142). A profiler shows time in plain stores or loads that look trivial. The tool that sees it is a hardware-counter one: on Linux, `perf c2c` ("Cache To Cache") "allows you to track down the cacheline contentions", using load-latency and store events on Intel, IBS on AMD (not supported on Zen3) and SPE on Arm64 [Doc: Linux perf-c2c(1)](https://github.com/torvalds/linux/blob/master/tools/perf/Documentation/perf-c2c.txt); it needs access to the host's performance counters, which containers often do not grant.
- **An adder used for control.** Code that checks `adder.sum() < limit` before admitting a request, or uses an adder as an ID source, gets values that are not snapshots and no per-update result [Doc: Java 25 API, LongAdder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAdder.html). The limit is exceeded under load by roughly the number of in-flight requests. Use an `AtomicLong` with `compareAndSet` or a `Semaphore` ([§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)) for admission, and an `AtomicLong` for sequence numbers.
- **Memory growth.** Each contended adder grows to as many padded cells as the next power of two at or above the CPU count, and keeps them [Src: JDK 25, java.util.concurrent.atomic.Striped64](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/Striped64.java); each cell's field sits 128 bytes into its object by default [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java). One adder per metric is cheap; one adder per user, per URL or per map key in a `ConcurrentHashMap<String, LongAdder>` with unbounded keys multiplies that by the key count. Observability: a heap histogram with many `Striped64$Cell` instances ([10 §8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)).
- **Read-and-reset at scrape time.** `sumThenReset()` on an adder that is still being written can drop or double-count updates at the reset boundary [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java). Prefer cumulative counters that the metrics backend differentiates over time.
- **Padding that is silently not there.** `@Contended` in application code does nothing unless the JVM runs with `-XX:-RestrictContended`, and nothing tells you [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java). Deployment: the flag is a JVM option, so it must be in every launch configuration (container entrypoint, `JAVA_TOOL_OPTIONS`), and a layout check like the lab's belongs in the test suite if performance depends on it. Hand padding fails just as silently when HotSpot reorders fields.

> [!IMPORTANT]
> **Production scenario: adding cores made the service slower.** *As the interviewer frames it:* "Our pricing API ran on 8-core instances. To cut latency we moved it to 64-core instances with the same JVM settings. Throughput per instance went up by about 20% instead of 8×, CPU is at 90%, and p99 latency got worse. GC logs are clean and there is no I/O wait."
> **Reasoning.** High CPU with flat throughput and no GC or I/O points at threads that are busy but not making progress: spinning, retrying or stalling on memory. A CPU profile ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)) shows a large share of samples in a request-metrics class: a `static final AtomicLong` request counter and a `long[] latencyByThread` indexed by a worker number. The counter is true sharing: 64 cores run an atomic add on one variable, and each must own its cache line in turn ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem); [Src: HotSpot jdk-25-ga, x86_64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/x86_64.ad)). The array is false sharing: eight neighbouring slots share each 64-byte line, so "independent" writes contend [Doc: JEP 142](https://openjdk.org/jeps/142). On 8 cores both effects were small; contention grows with the number of cores writing. If the platform allows it, `perf c2c` on the host confirms the hot cache lines [Doc: Linux perf-c2c(1)](https://github.com/torvalds/linux/blob/master/tools/perf/Documentation/perf-c2c.txt). Fix: `LongAdder` for the counter and the sums and `LongAccumulator` for the maximum (the `RequestStats` class above; [Lab: RequestStatsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/RequestStatsTest.java)), which pad their cells with `@Contended` inside the JDK; or the metrics library's own counters. Prevention: a load test at the production core count before a vertical scale-up, and a review rule that shared mutable counters on the request path are adders or metrics-library meters.

> [!NOTE]
> **Framework vs language.** JDK vs HotSpot: *the JLS* knows nothing of cache lines and guarantees only that separate fields and array elements do not interfere [Doc: JLS §17.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.6); false sharing is therefore never a correctness question in Java. *The JDK library* defines `LongAdder`, `LongAccumulator` and their contracts (not a snapshot, order of accumulation unspecified) in Javadoc [Doc: Java 25 API, LongAccumulator](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAccumulator.html). *HotSpot* decides field layout, and `@Contended` is a HotSpot layout directive carried by a JDK-internal annotation, enabled for the JDK's own classes and for others only behind `-XX:-RestrictContended` [Src: HotSpot jdk-25-ga, classFileParser.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/classFileParser.cpp); it is not a Java language feature, and another JVM may ignore it. *Spring* adds nothing here; Micrometer's meters are [44](44-observability-logging-metrics-slos.md)'s.

> [!NOTE]
> **Version notes.** Java 7 and earlier: no `LongAdder`, `LongAccumulator`, `DoubleAdder` or `DoubleAccumulator` in the JDK (all `@since 1.8`) [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java) [Doc: JEP 155](https://openjdk.org/jeps/155). Java 8: adders and accumulators added [Final since Java 8, JEP 155]; `@Contended` support added to HotSpot [Final since Java 8, JEP 142] [Doc: JEP 142](https://openjdk.org/jeps/142), with the annotation at `sun.misc.Contended` (used on `Thread`'s `ThreadLocalRandom` fields) [Src: jdk8u, Thread](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/lang/Thread.java). Java 25 (default): the annotation is `jdk.internal.vm.annotation.Contended`, not exported [Lab: JdkContendedUsageTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/JdkContendedUsageTest.java), so code compiled against `sun.misc.Contended` needs changing, and application use still needs both `--add-exports` at compile time and `-XX:-RestrictContended` at run time [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java).

### Best practices and anti-patterns

- **Use `LongAdder` for counters and sums that many threads write and few read (request counts, bytes served, cache hits)**, because under contention it spreads writes over padded cells, and the Javadoc recommends it over `AtomicLong` for "collecting statistics, not for fine-grained synchronization control" [Doc: Java 25 API, LongAdder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAdder.html).
- **Keep `AtomicLong` for sequence numbers, CAS-based logic and any value a thread must read right after its own update**, because an adder has no `incrementAndGet`, no `compareAndSet`, and a `sum()` that is not a snapshot [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java).
- **Give a `LongAccumulator` only associative, commutative, side-effect-free functions and a true identity**, because the order of application is unspecified and the function may be re-applied after a failed CAS [Doc: Java 25 API, LongAccumulator](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAccumulator.html).
- **Use `ConcurrentHashMap<K, LongAdder>` with `computeIfAbsent(key, k -> new LongAdder()).increment()` for a frequency map with a bounded key set**, because it is the Javadoc's own idiom, but bound the keys, because every contended adder keeps its cells [Doc: Java 25 API, LongAdder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAdder.html).
- **Stripe locks with a fixed power-of-two array instead of a per-key lock map**, because memory stays bounded and equal keys always share a lock [Lab: StripedLocksTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/StripedLocksTest.java); and never take two stripes without a global order, because two keys can map to stripes in either order ([§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)).
- **Give each thread's hot data its own object, or space array slots at least 128 bytes apart, before reaching for padding annotations**, because separate per-thread objects are rarely adjacent, while neighbouring array elements share lines; and 128 is HotSpot's own default padding [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp).
- **Do not rely on hand padding, and use `@Contended` outside the JDK only with a measured gain and a test that checks the layout**, because HotSpot reorders fields and ignores the annotation by default, both without any message [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java).
- **Measure contention with JMH at the production core count before and after a change** ([10 §4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)), because contention effects scale with the number of writing cores and a laptop with 4 cores hides them.

### Misconceptions and traps

- **"`LongAdder` is always better than `AtomicLong`."** Correction: without contention the two behave alike (the adder does one CAS on `base`), and the adder costs more memory once contended and gives up exact reads, per-update results and `compareAndSet` [Doc: Java 25 API, LongAdder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAdder.html). Why it exists: benchmarks of hot counters show the adder an order of magnitude faster, as the lab observation above did, and that result gets generalized to every use of a counter.
- **"`sum()` gives the exact count at that moment."** Correction: it adds the cells one at a time without a lock and "is NOT an atomic snapshot"; it is exact only when no update runs concurrently [Doc: Java 25 API, LongAdder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAdder.html). Why it exists: `AtomicLong.get()` is exact, and the two classes look interchangeable.
- **"`@Contended` works in my code."** Correction: for classes outside the boot and platform loaders HotSpot ignores it unless the JVM runs with `-XX:-RestrictContended`, and the annotation is not even exported, so compiling against it needs `--add-exports` [Src: HotSpot jdk-25-ga, classFileParser.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/classFileParser.cpp) [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java). Why it exists: articles about `LongAdder`'s internals show the JDK using it, and the JDK's classes are the trusted ones.
- **"False sharing is a correctness bug."** Correction: the JLS forbids word tearing, so writes to adjacent fields or elements never corrupt each other; false sharing costs only time [Doc: JLS §17.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.6). Why it exists: it appears next to races and visibility bugs in every concurrency talk, and its fix (padding) looks like a correctness fix.
- **"Padding by adding seven `long` fields is reliable."** Correction: the field order is HotSpot's choice; in the lab an `int` declared before seven padding longs was placed in the header gap, ahead of them, and ended 60 bytes from the other hot `int` [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java). Once true: older JVMs and libraries relied on layouts that kept declaration order more often, and libraries still use class-hierarchy padding tricks for that reason. Now: verify the layout on the JVM you run, or use the JDK's padded classes. Why it exists: 7 × 8 = 56 plus the field is 64, the cache line size, and the arithmetic looks convincing.
- **"`-XX:-EnableContended` removes the padding from `LongAdder`."** Correction: in the lab, the JDK's `Striped64.Cell` kept its padded layout on a default JVM, because it was loaded from the CDS archive with the layout it was archived with; only `-Xshare:off` let the flag change it [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java). Why it exists: the flag's description, "Enable @Contended annotation support" [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp), says nothing about archived classes.

Drilled in [Q12.17](#q12-17) and [Q12.18](#q12-18); [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes) shows the same striping inside `ConcurrentHashMap`.

## 8. `ConcurrentHashMap` internals, and what a plain `HashMap` does under concurrent writes
### The problem it solves

A catalog service caches products in a `static final HashMap<String, Product>`. Request threads call `get`, and on a miss they load the product from the database and `put` it. Every test passes. Under load, things go wrong without any error: products that were just loaded are missing again on the next request, so the database sees more queries than the hit rate allows, and `cache.size()` drifts away from the number of inserts the logs show. The `HashMap` Javadoc warns about this in bold: "Note that this implementation is not synchronized", and if several threads use one map and at least one of them adds or removes mappings, the map "*must* be synchronized externally" [Doc: Java 25 API, HashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/HashMap.html). The first fix people reach for, `Collections.synchronizedMap(new HashMap<>())`, is correct, but now every `get` of every request waits for one lock. The usual next step, `ConcurrentHashMap`, is correct and scales, but only if the code also replaces its `get`-then-`put` with the map's atomic per-key operations.

This section explains why the plain map breaks, how `ConcurrentHashMap` (Java 8 and later) is built so that reads never lock and a write locks at most one bin, and what that design means for `compute`, `merge`, `size()`, iteration and `null`. The `HashMap` structure it builds on (bins, hash spreading, resize, tree bins) is [04 §3](04-java-collections-internals.md#3-hashmap-internals); the basic comparison with `Hashtable` is [Q04.12](04-java-collections-internals.md#q04-12).

### Mental model

Think of a wall of numbered pigeonholes in a post office: the bins. A plain `HashMap` is a wall with no rules. Two clerks sorting into the same pigeonhole at the same moment can drop a letter, and when the wall is rebuilt bigger, two clerks moving letters at once can lose some. `ConcurrentHashMap` adds three rules:
- Anyone may read any pigeonhole at any time, without asking.
- Putting the first letter into an *empty* pigeonhole is one quick grab (a CAS, [§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)): if someone else got there first, look again.
- Everything else (adding to a pigeonhole that already has letters, replacing, removing) requires holding that pigeonhole's first letter. Only clerks working on the *same* pigeonhole ever wait for each other.

When the wall is rebuilt, each emptied pigeonhole gets a "moved, see the new wall" card, and a clerk who finds the card helps move the rest instead of waiting.

```mermaid
flowchart TD
    A["put(key, value)"] --> B{"table created?"}
    B -- no --> C["initTable (CAS on sizeCtl)"]
    C --> D
    B -- yes --> D{"bin at index (n - 1) & hash"}
    D -- empty --> E["CAS a new Node into the bin (no lock)"]
    E -- "CAS lost" --> D
    E -- "CAS won" --> K["addCount: baseCount or a CounterCell; resize past the threshold"]
    D -- "ForwardingNode (MOVED)" --> F["helpTransfer, then retry on the new table"]
    F --> D
    D -- occupied --> G["synchronized (first node)"]
    G --> H{"still the first node?"}
    H -- no --> D
    H -- yes --> I["list: replace or append / TreeBin: putTreeVal"]
    I --> J["unlock; treeify if the list reached 8 nodes"]
    J --> K
```

What to notice: the lock covers one bin, the commonest case (an empty bin) takes no lock at all, and a thread that runs into a resize joins it rather than waiting for it.

### How it actually works

**Why a plain `HashMap` breaks.** `HashMap.put` reads the bin, walks its nodes, links a new node, then runs `++size` and, past the threshold, `resize()` ([04 §3](04-java-collections-internals.md#3-hashmap-internals)). All of these read and write plain fields. Two threads doing that with no happens-before edge between them form a data race, and the JLS promises sequentially consistent behavior only to programs free of data races [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5) ([11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)). In concrete terms:
- Two threads adding to the same empty bin both read `null` and both store their node, and the second store overwrites the first, so an entry is lost.
- `++size` is a read-modify-write ([11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)), so the count loses increments independently of the entries.
- During a resize, one thread can install the new table while another is still linking into the old one.

The lab runs 4 threads that each put 10,000 distinct keys into one shared map in a child JVM. On a 4-CPU cloud container (JDK 25.0.5.1, 10 manual runs, 2026-12-24) every `HashMap` run finished without an exception or a hang, but lost entries: `size()` ended between 25,584 and 38,344, `get` found between 22,139 and 38,929 of the 40,000 keys, and the two numbers disagreed in every run. The same program on a `ConcurrentHashMap` kept all 40,000. The test asserts only the permitted set for `HashMap` (complete with any count up to 40,000, an exception, or unfinished within the bound) and the exact result for `ConcurrentHashMap` [Lab: HashMapRaceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/HashMapRaceTest.java). Older JVMs had a worse failure. Java 7's `transfer` moved each node to the *head* of its new bin, which reverses the order of each list [Src: jdk7u, HashMap](https://github.com/openjdk/jdk7u/blob/master/jdk/src/share/classes/java/util/HashMap.java). Two threads reversing the same list can each leave a node pointing at the other, and a `get` that enters a cyclic bin never returns. That is the "`HashMap` infinite loop at 100% CPU" reported against Java 7 and earlier. Since Java 8, `resize` splits each bin into a "lo" and a "hi" list and keeps their order ("preserve order") [Src: JDK 25, java.util.HashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/HashMap.java). That removes this particular cycle, but nothing else changed: the map is still unsynchronized, and the guide makes no claim about which other corruptions are possible.

**The table, and reads without locks.** A `ConcurrentHashMap` holds a `transient volatile Node<K,V>[] table` whose size is a power of two and which is created on the first insertion. Bins are read with acquire semantics (`tabAt` uses `Unsafe.getReferenceAcquire`), and `Node.val` and `Node.next` are `volatile` [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). `get` spreads the hash, reads the bin and walks it. A node with a negative hash is a special node (a forwarding node, a tree bin or a reservation), and `get` asks that node's `find` to continue the search. No lock appears anywhere on this path [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). The contract this gives: "Retrievals reflect the results of the most recently *completed* update operations holding upon their onset", and an update "bears a *happens-before* relation with any (non-null) retrieval for that key reporting the updated value" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). In the lab, while a `compute` on key `a` is still running, `get(a)` returns the old value immediately [Lab: BinLockTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/BinLockTest.java).

**Writes: a CAS into an empty bin, otherwise lock the first node.** The source's design notes say it directly: "Insertion (via put or its variants) of the first node in an empty bin is performed by just CASing it to the bin. This is by far the most common case for put operations under most key/hash distributions." Other updates need a lock, and to avoid one lock object per bin the map uses "the first node of a bin list itself as a lock", with built-in `synchronized` monitors. After acquiring the monitor, the writer checks that the node is still first in the bin and retries if it is not [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). With random hash codes most bins hold zero or one node, and the comment estimates that the "Lock contention probability for two threads accessing distinct elements is roughly 1 / (8 * #elements)". The lab forces the rare case. Keys `a` and `b` get the same hash code, so they share a bin. While a slow `compute(a, …)` runs, a `put(b, …)` in another thread goes `BLOCKED` on a monitor named `java.util.concurrent.ConcurrentHashMap$Node@…`, owned by the computing thread. A `put` to a key in another bin completes, and so does `get(b)` [Lab: BinLockTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/BinLockTest.java). In a thread dump ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) this shows as a thread waiting to lock a `ConcurrentHashMap$Node`.

**Tree bins.** When an insertion brings a bin's list to `TREEIFY_THRESHOLD` (8) nodes, the bin is converted to a `TreeBin` holding a red-black tree, unless the table has fewer than `MIN_TREEIFY_CAPACITY` (64) bins, in which case the table is doubled instead [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). The tree is ordered by hash, then by `compareTo` when the keys are `Comparable`. Keys that are not comparable and have equal hashes may force a search of both subtrees, which "corresponds to the full list search" the tree was meant to avoid. A `TreeBin` also has its own small read-write lock (`lockState` with `WRITER`, `WAITER` and `READER` bits). Writers, which already hold the bin's monitor, wait for readers to leave before rotating the tree, but "readers need never block": while a writer holds the tree, they walk the nodes' `next` links as a list [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java).

**Resizing together.** When the count passes the threshold (`sizeCtl`, three quarters of the table length), the map moves every bin to a table twice as large. Threads claim *strides* of bins (the table length divided by 8 × the CPU count, at least 16) through a `transferIndex` field, working from the last bin downward. Each finished or empty bin gets a `ForwardingNode` with hash `MOVED` that points to the new table. A writer that finds a forwarding node calls `helpTransfer` and moves bins itself before retrying. A reader that finds one follows it into the new table [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). The transfer reuses tail nodes whose `next` does not change and copies the others ("only about one-sixth of them need cloning when a table doubles"), so a reader still walking an old bin sees a complete list. `sizeCtl` encodes the state: `-1` while the table is created, negative during a resize (a resize stamp plus the number of helping threads), otherwise the count at which the next resize starts [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java).

**Counting.** The mapping count is kept like a `LongAdder` ([§7](#7-contention-longadder-striping-and-false-sharing-contended)): a `baseCount` updated by CAS, plus an array of `@Contended` `CounterCell`s once threads collide on it. `size()` and `mappingCount()` add them up. To keep the cells from being read too often, a write under contention checks the resize threshold "only upon adding to a bin already holding two or more nodes" [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). The Javadoc spells out what that means for callers. `mappingCount()` "should be used instead of `size`" because the map may hold more than `Integer.MAX_VALUE` mappings, and "The value returned is an estimate". In general `size`, `isEmpty` and `containsValue` are "typically useful only when a map is not undergoing concurrent updates": "adequate for monitoring or estimation purposes, but not for program control" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html).

**Atomic per-key operations.** `compute`, `computeIfAbsent`, `computeIfPresent` and `merge` each promise that "The entire method invocation is performed atomically". The same Javadoc warns: "Some attempted update operations on this map by other threads may be blocked while computation is in progress, so the computation should be short and simple" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). The mechanism is the bin lock. The function runs while the thread holds the monitor of the bin's first node. If the bin is empty, `computeIfAbsent` and `compute` first CAS a locked `ReservationNode` placeholder into it, run the function, then replace the placeholder with the real node, or with nothing [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). `computeIfAbsent` checks the bin's first node without locking first, so a hit on that node costs no lock. On a miss, the function "is invoked exactly once per invocation of this method if the key is absent, else not at all". If the function returns `null`, no mapping is stored. If it throws, "the mapping is left unestablished" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). In the lab, 16 threads released by one barrier ask for the same absent key and the loader runs once, with every caller getting the same instance. Eight threads × 10,000 `merge` increments over 16 keys always total 80,000. Both results held in 20 of 20 repetitions. A loader that throws leaves the key absent, so the next call loads again [Lab: AtomicUpdatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/AtomicUpdatesTest.java). Why a `get` followed by a `put` races, and why `computeIfAbsent` does not, is [11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write) and [Q11.13](11-concurrency-threads-and-jmm.md#q11-13). This section adds how the map achieves it.

**Recursive updates.** The Javadoc forbids a function from changing the map it was passed to: "The mapping function must not modify this map during computation". `computeIfAbsent` may throw `IllegalStateException` "if the computation detectably attempts a recursive update to this map that would otherwise never complete" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). The check is in the update paths. Because monitors are reentrant, a nested call from the same thread gets into the bin it already holds. If that call finds a `ReservationNode` at the head of the bin, it throws `IllegalStateException("Recursive update")`. `computeIfAbsent` and `compute` also throw it when the list changed under them while their function ran [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). The lab pins down four cases [Lab: RecursiveUpdateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/RecursiveUpdateTest.java):
- The same key inside its own `computeIfAbsent`: `IllegalStateException: Recursive update`, and the map stays empty.
- Another key in the same empty bin, through `computeIfAbsent` or `put`: the same exception.
- Another key in the same *non-empty* bin: the inner call inserts its key, then the outer call notices the changed list and throws. The inner key stays in the map.
- A key in a different bin: no exception at all. Both mappings are stored, although the code broke the Javadoc rule.

So the detection is a best-effort safety net: it fires only when the nested call lands in the bin that is locked. Java 8 had no such check. Its update loops had no branch for a `ReservationNode`, so a nested update that found one retried forever [Src: jdk8u, ConcurrentHashMap](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/concurrent/ConcurrentHashMap.java). The exception appears in the Java 9 source [Src: JDK 9, ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-9%2B181/jdk/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java).

**Conditional updates.** `putIfAbsent(k, v)`, `replace(k, expected, next)` and `remove(k, expected)` are the map's compare-and-set: each one checks and changes one key as one atomic step, so a caller cannot overwrite a value it never saw [Lab: AtomicUpdatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/AtomicUpdatesTest.java). They replace check-then-act sequences such as `if (!map.containsKey(k)) map.put(k, v)`.

**No `null`s.** "Like `Hashtable` but unlike `HashMap`, this class does *not* allow `null` to be used as a key or value" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). In the lab `put`, `get`, `containsKey`, `merge` and `computeIfAbsent` all throw `NullPointerException` for a `null` key or value [Lab: NullsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/NullsTest.java). The reason is meaning, not speed. In a `HashMap`, `get(k) == null` means either "absent" or "stored `null`", and only a second call, `containsKey`, tells them apart. In a map that other threads change, the second call may see a different state from the first, so the answer would be unreliable. Without `null`s, one `get` answers the question on its own. The Javadoc names the property in its description of bulk operations: "because keys and values in the map are never null, null serves as a reliable atomic indicator of the current lack of any result" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). The lab shows both sides: a `HashMap` with a stored `null` answers `get` with `null` and `containsKey` with `true`, while a `computeIfAbsent` whose function returns `null` stores nothing [Lab: NullsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/NullsTest.java).

**Iteration, views and bulk operations.** Iterators are weakly consistent: "they will never throw `ConcurrentModificationException`", and "they are guaranteed to traverse elements as they existed upon construction exactly once, and may (but are not guaranteed to) reflect any modifications subsequent to construction" [Doc: Java 25 API, java.util.concurrent package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html). One iterator is still meant for one thread: "iterators are designed to be used by only one thread at a time" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). In the lab, an iterator created over 1,000 keys while another thread inserts 20,000 more (several resizes) returns each of the 1,000 exactly once and never throws, in 20 of 20 repetitions [Lab: WeaklyConsistentIterationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/WeaklyConsistentIterationTest.java). The iterator kinds side by side are [Q04.25](04-java-collections-internals.md#q04-25). Two factory methods give concurrent sets: `ConcurrentHashMap.newKeySet()` creates a `Set` backed by a new map, and `keySet(mappedValue)` is a view whose `add` puts the key with that common value. The bulk methods `forEach`, `search` and `reduce` take a `parallelismThreshold`: they run sequentially when the map's estimated size is below it, and otherwise split the work over `ForkJoinPool.commonPool()` (`Long.MAX_VALUE` turns parallelism off). Their results are "not necessarily atomic with respect to the map as a whole unless it is somehow known to be quiescent" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). The common pool is [13](13-concurrency-executors-and-completablefuture.md)'s.

**`Hashtable` and `Collections.synchronizedMap`: one lock for everything.** `Hashtable`'s access and update methods are `synchronized` on the table, and the `synchronizedMap` wrapper runs every method inside `synchronized (mutex)`, where the mutex is the wrapper itself [Src: JDK 25, java.util.Hashtable](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Hashtable.java) [Src: JDK 25, java.util.Collections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Collections.java). Every reader and writer of the map therefore takes turns. Compound actions are atomic only if the caller holds the same lock around them. Iteration must hold it too: "It is imperative that the user manually synchronize on the returned map when traversing any of its collection views", with the Javadoc's own reminder "Synchronizing on m, not s!", and "Failure to follow this advice may result in non-deterministic behavior" [Doc: Java 25 API, Collections.synchronizedMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Collections.html#synchronizedMap(java.util.Map)). The one thing a single lock can do that `ConcurrentHashMap` cannot is make several keys change together. `ConcurrentHashMap` has "*not* any support for locking the entire table in a way that prevents all access" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html), so `synchronized (chm)` locks only the map object's own monitor and excludes no `put`.

### Code

**A frequency counter with `merge`.** The approach: one map from page to count, written by every request thread, read by a reporting job.

1. `record` is a single `merge` call, so the read, the addition and the write of one key happen under that key's bin lock, or as one CAS when the key is new.
2. `viewsOf` reads without a lock.
3. `snapshot` copies the map through its weakly consistent iterator. The copy is exact only when writers have stopped.

```java
package dev.interview.concurrency.m12.s08;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// M12 §8: a page-view counter shared by every request thread. merge() is one atomic read-modify-write per key: the
// map locks only the bin of that key (or CASes a new node into an empty bin), so no increment is lost and requests
// for different pages rarely meet.
public final class PageViews {

    private final ConcurrentHashMap<String, Long> views = new ConcurrentHashMap<>();

    public void record(String page) {
        views.merge(page, 1L, Long::sum);
    }

    public long viewsOf(String page) {
        return views.getOrDefault(page, 0L);
    }

    // A copy built from a weakly consistent traversal: exact once writers have stopped, otherwise each count is a
    // value the map held at some moment during the copy, not one consistent view of all pages.
    public Map<String, Long> snapshot() {
        return Map.copyOf(views);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s08/PageViews.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s08/PageViews.java)</sub>

Eight threads recording 10,000 views each over 16 pages always leave exactly 5,000 per page and 80,000 in all [Lab: AtomicUpdatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/AtomicUpdatesTest.java). For a handful of extremely hot keys, `computeIfAbsent(page, k -> new LongAdder()).increment()` spreads the writes of one key over cells ([§7](#7-contention-longadder-striping-and-false-sharing-contended)); `merge` is simpler and is enough when the keys are many.

**A read-through cache with `computeIfAbsent`.** The approach: let the map decide which thread loads a missing key, so concurrent misses for one key cause one load.

1. `get` is one `computeIfAbsent` call with the source's `load` as the function.
2. A `null` from the source (an unknown id) stores nothing, and so does an exception, so neither is cached.
3. The load runs while the bin is locked, so this shape fits loads that are short and bounded, such as a local index or a fast store. A slow remote call needs the placeholder design of [Exercise 12.3](#ex12-3).

```java
package dev.interview.concurrency.m12.s08;

import java.util.concurrent.ConcurrentHashMap;

// M12 §8: a read-through cache. computeIfAbsent runs the loader at most once per absent key, while the key's bin is
// locked: concurrent callers for the same id wait for that one load instead of all calling the source. The price is
// that the load holds the bin lock, so it must be short; a loader that can take seconds belongs outside the map
// (a placeholder future per key, Ex12.3).
public final class ProductCache {

    private final ConcurrentHashMap<String, Product> products = new ConcurrentHashMap<>();
    private final ProductSource source;

    public ProductCache(ProductSource source) {
        this.source = source;
    }

    // Returns null for an unknown id; nothing is cached then, because a null result leaves the key absent.
    // An exception from the loader reaches the caller and leaves the key absent too, so the next call retries.
    public Product get(String id) {
        return products.computeIfAbsent(id, source::load);
    }

    public void invalidate(String id) {
        products.remove(id);
    }

    public int cachedCount() {
        return products.size();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s08/ProductCache.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s08/ProductCache.java)</sub>

Sixteen threads released together by one barrier load `sku-1` once and share one instance (20 of 20 repetitions). A failed load reaches its caller and the next call retries, and an unknown id is looked up again every time [Lab: AtomicUpdatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/AtomicUpdatesTest.java). Callers that need to cache "not found" must store an explicit marker value, because `null` cannot be stored.

**Seeing the per-bin lock.** The approach: two keys with the same hash code share a bin. One thread holds the bin inside a `compute` (a latch keeps it there), and the test watches what other operations do meanwhile.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/BinLockTest.java
    @Test
    @DisplayName("M12 §8 · a slow compute blocks a put to the same bin, not a put to another bin")
    void computeBlocksItsBinOnly() throws InterruptedException {
        map.put(a, "old");
        Thread computer = startSlowCompute();
        insideCompute.await();

        Thread sameBin = Threads.startDaemon("put-same-bin", () -> map.put(b, "b"));
        ThreadStates.awaitState(sameBin, Thread.State.BLOCKED);
        ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(sameBin.threadId());
        // The monitor is the bin's first node, the one holding key a.
        assertThat(info.getLockName()).startsWith("java.util.concurrent.ConcurrentHashMap$Node@");
        assertThat(info.getLockOwnerName()).isEqualTo("slow-compute");

        // Another bin is not affected, and reads are never blocked, even for the waiting key.
        assertTimeoutPreemptively(QUICK, () -> map.put(c, "c"));
        assertThat(assertTimeoutPreemptively(QUICK, () -> map.get(b))).isNull();

        finishCompute.countDown();
        Threads.joinAll(QUICK, computer, sameBin);
        assertThat(map).containsEntry(a, "new").containsEntry(b, "b").containsEntry(c, "c");
    }
```

`FixedHashKey` is a test record whose `hashCode` returns a chosen number, so `a` and `b` (hash 7) share a bin and `c` (hash 8) does not. The waiting thread is `BLOCKED` on a monitor, not parked, because bin locks are `synchronized` blocks: a thread dump names the monitor's class, `ConcurrentHashMap$Node`, and the owner.

### Failure modes and operations

- **A slow function inside `compute`, `merge` or `computeIfAbsent`.** The function runs under the bin lock, so every caller for the same key and every writer of any key in the same bin waits, with no timeout and no way to interrupt a thread `BLOCKED` on a monitor ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)) [Lab: BinLockTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/BinLockTest.java). A remote call that hangs for 30 seconds turns into 30 seconds of blocked request threads. Observability: thread dumps in series ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) show many threads waiting to lock one `ConcurrentHashMap$Node` (or a `ConcurrentHashMap$ReservationNode` when the key was absent) held by a thread whose stack is inside your function; JFR `jdk.JavaMonitorEnter` events point at the same monitor ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)). Fix: load outside the map and store a placeholder future per key (Ex12.3).
- **A function that updates the same map.** From Java 9, `IllegalStateException: Recursive update` when the nested call hits the locked bin. A nested call into another bin passes unnoticed and only fails later, when keys happen to collide, and on Java 8 a thread spins forever [Lab: RecursiveUpdateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/RecursiveUpdateTest.java) [Src: jdk8u, ConcurrentHashMap](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/concurrent/ConcurrentHashMap.java). Observability: the exception's stack shows two nested `computeIfAbsent` (or `compute`) frames of the same map. A typical source is a memoized recursive function, such as a cache of Fibonacci numbers whose loader calls the cache.
- **`size()` used as a gate.** `if (sessions.size() < MAX) sessions.put(id, s)` uses an estimate and is check-then-act across two calls, so under load the cap is exceeded [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). Use a `Semaphore` ([§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)) or an `AtomicInteger` with `compareAndSet` for admission.
- **Check-then-act across two calls.** `get` then `put`, or `containsKey` then `put`: each call is thread-safe, the pair is not, so updates are lost and loads are duplicated (the Production scenario below). Fix: `merge`, `compute`, `computeIfAbsent`, `putIfAbsent` or `replace(k, expected, next)`.
- **Unbounded growth.** `ConcurrentHashMap` has no eviction and no expiry. A cache keyed by user input (search terms, session ids, URLs) grows until the heap is full. Observability: a heap dump whose dominator tree shows a `ConcurrentHashMap` retaining most of the heap through its `Node[]` table ([10 §8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)). Fix: a cache library with a size or time bound.
- **A bad `hashCode`.** Many keys with one hash code share one bin, hence one lock. Lookups in that bin are lists, or trees whose searches stay short only when the keys are `Comparable` [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). Observability: CPU profiles in `equals` of the key class, and monitor contention on `ConcurrentHashMap$Node`.
- **A plain `HashMap` shared by threads.** Entries vanish and `size()` disagrees with the contents, with no exception in any log [Lab: HashMapRaceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/HashMapRaceTest.java). The usual source is a `static` map in a singleton bean that is "only a cache". Prevention: a review rule that every mutable field of a singleton is either immutable, confined, or a concurrent type ([11 §12](11-concurrency-threads-and-jmm.md#12-thread-safety-strategies-confinement-immutability-and-synchronization)).

> [!IMPORTANT]
> **Production scenario: the cache that stampedes the database.** *As the interviewer frames it:* "Our catalog service caches products in a `ConcurrentHashMap`. All day the hit rate is above 99%. But after every deploy, and every night when a job clears the cache, database CPU goes to 100% for about a minute and some requests time out."
> **Reasoning.** The cache code is `Product p = cache.get(id); if (p == null) { p = repository.load(id); cache.put(id, p); }`. Each call is thread-safe; the sequence is check-then-act ([11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)). With an empty cache, hundreds of concurrent requests for the same popular product all miss and all query the database for the same row: N identical loads per hot key, at the moment the database is coldest. Evidence: APM traces or the database's statement statistics show the same query by id repeated many times within one second right after the cache clear, and the duplicates fade as the map fills. Fix: make the miss atomic per key with `computeIfAbsent(id, repository::load)`, so one thread loads and the others for that id wait for its result (the `ProductCache` above; [Lab: AtomicUpdatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/AtomicUpdatesTest.java)). The waiting happens under the bin lock, so it has no timeout and also holds up other keys that share the bin. When a load can take seconds, put a placeholder future in the map and load outside the lock (Exercise 12.3). Prevention: do not clear a hot cache wholesale; let entries expire one by one, and warm the hottest keys after a deploy. In Spring, `@Cacheable(sync = true)` asks the cache provider to "Synchronize the invocation of the underlying method if several threads are attempting to load a value for the same key", but its Javadoc calls this "effectively a hint" that a provider might not honor [Src: Spring Framework 7.0.10, Cacheable](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/cache/annotation/Cacheable.java); the caching abstraction is [21](21-spring-boot-actuator-and-operations.md)'s.

> [!NOTE]
> **Version notes.** Java 5: `ConcurrentHashMap` added (`@since 1.5`) [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). Java 5 to 7: the table was divided among `Segment`s, each a subclass of `ReentrantLock`, and the `concurrencyLevel` constructor argument (default 16) chose how many [Src: jdk7u, ConcurrentHashMap](https://github.com/openjdk/jdk7u/blob/master/jdk/src/share/classes/java/util/concurrent/ConcurrentHashMap.java). Java 8: rewritten as described here (CAS into empty bins, `synchronized` on the first node, tree bins, counter cells), with `compute`, `computeIfAbsent`, `merge`, `mappingCount`, `newKeySet` and the bulk operations added (`@since 1.8`) [Src: jdk8u, ConcurrentHashMap](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/concurrent/ConcurrentHashMap.java). JEP 155 lists "methods to compute values for keys when they are not present" among its cache-oriented additions [Final since Java 8, JEP 155] [Doc: JEP 155](https://openjdk.org/jeps/155). `concurrencyLevel` survives only as a sizing hint, and the `Segment` class remains only for serialization compatibility [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). In Java 8 a recursive update to the locked bin spins forever. Java 9: it throws `IllegalStateException("Recursive update")` [Src: JDK 9, ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-9%2B181/jdk/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). `HashMap`: Java 7's head-inserting resize was replaced in Java 8 by an order-preserving split [Src: jdk7u, HashMap](https://github.com/openjdk/jdk7u/blob/master/jdk/src/share/classes/java/util/HashMap.java) [Src: JDK 25, java.util.HashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/HashMap.java). Java 25 (default): behavior as described in this section.

### Best practices and anti-patterns

- **Use `ConcurrentHashMap` for maps that many threads read and write, not `Hashtable` or `Collections.synchronizedMap`**, because its reads take no lock and a write locks at most one bin, while the other two serialize every call on one monitor [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java) [Src: JDK 25, java.util.Collections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Collections.java).
- **Write every read-modify-write of one key as one call (`merge`, `compute`, `computeIfAbsent`, `putIfAbsent`, `replace(k, expected, next)`, `remove(k, expected)`)**, because each is atomic for its key, while a `get` and a `put` are two separate atomic steps with a gap between them [Lab: AtomicUpdatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/AtomicUpdatesTest.java).
- **Keep functions passed to `compute*` and `merge` short, free of I/O, and away from the same map**, because they run under the bin lock and block other keys of the bin, and a recursive update is detected only when it lands in the locked bin [Lab: BinLockTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/BinLockTest.java) [Lab: RecursiveUpdateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/RecursiveUpdateTest.java).
- **Read the count with `mappingCount()` for metrics and never use `size()` for control**, because both are estimates under concurrent updates and `size()` is capped at `Integer.MAX_VALUE` [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html).
- **Pass an `initialCapacity` when the expected size is known**, because resizing "may be a relatively slow operation", even when other threads help with it [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html).
- **Give keys a well-distributed `hashCode`, and make keys `Comparable` when collisions may be adversarial (keys taken from requests)**, because one bin means one lock, and the Javadoc says that for `Comparable` keys "this class may use comparison order among keys to help break ties" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html).
- **Use `Collections.synchronizedMap` only when several keys must change together, and hold its lock for those changes and for every iteration**, because a single lock is then the point, and its Javadoc requires the manual lock for traversal [Doc: Java 25 API, Collections.synchronizedMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Collections.html#synchronizedMap(java.util.Map)).
- **Do not use `ConcurrentHashMap` as an unbounded cache of request-derived keys**, because it never evicts, and its growth only shows up in a heap dump.

### Misconceptions and traps

- **"`ConcurrentHashMap` locks segments."** Correction: that was the Java 5–7 design; since Java 8 an insertion into an empty bin is a CAS and other updates lock the bin's first node [Src: jdk7u, ConcurrentHashMap](https://github.com/openjdk/jdk7u/blob/master/jdk/src/share/classes/java/util/concurrent/ConcurrentHashMap.java) [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java). Why it exists: interview material from the Java 6 and 7 years, and a constructor that still accepts `concurrencyLevel`.
- **"`ConcurrentHashMap` makes my compound actions atomic."** Correction: each method is atomic for one key. Two calls in a row, or an action over several keys, are not, and the map offers no lock that covers the whole table [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). Why it exists: the class is described as a "thread-safe map", and readers take thread safety to mean the code that uses it is thread-safe.
- **"`get` takes a lock, so reads are slow."** Correction: `get` is a sequence of volatile and acquire reads with no lock, and it returns while a `compute` on the same key is still running [Lab: BinLockTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/BinLockTest.java). Why it exists: `Hashtable` and `synchronizedMap`, where every `get` does lock.
- **"`size()` is exact."** Correction: it adds up the base count and the counter cells, and the Javadoc calls the result "adequate for monitoring or estimation purposes, but not for program control" while updates run [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). Why it exists: `HashMap.size()` is exact in single-threaded code, and an `int` result looks precise.
- **"Nulls are forbidden for performance."** Correction: they are forbidden so that `null` from `get` always means "absent", which a concurrent map needs because a follow-up `containsKey` could observe a different state [Lab: NullsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/NullsTest.java) [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). Why it exists: `Hashtable` also forbids `null`s and `HashMap` allows them, so the rule looks like an implementation detail of the synchronized classes.
- **"The map detects recursive updates, so a nested `computeIfAbsent` is safe or fails loudly."** Correction: the check fires only in the locked bin. A nested update into another bin completes silently, and the same code fails once two keys share a bin [Lab: RecursiveUpdateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/RecursiveUpdateTest.java). Why it exists: the specific exception message looks like a guaranteed check, and small tests with few keys rarely collide.

Drilled in [Q12.19](#q12-19), [Q12.20](#q12-20), [Q12.21](#q12-21), [Q12.22](#q12-22) and [Q12.23](#q12-23); [Exercise 12.3](#ex12-3) builds a memoizer that loads outside the bin lock, and [§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues) covers the other concurrent collections.

## 9. Copy-on-write collections, concurrent skip lists and non-blocking queues
### The problem it solves

A notification service has a small in-process event bus. Its listeners live in an `ArrayList`: request threads call `publish`, which loops over the list, and a configuration watcher adds and removes listeners at runtime when a tenant turns a feature on or off. Most days nothing happens. A few times a week the logs show a `ConcurrentModificationException` thrown from `publish`, and after some config changes one listener stops getting events with no error at all. [04 §7](04-java-collections-internals.md#7-iterators-fail-fast-weakly-consistent-and-snapshot) and [Q04.26](04-java-collections-internals.md#q04-26) showed the single-threaded version of this bug, where a listener removes itself during the loop. Here the change comes from another thread, so the loop also reads plain fields that another thread is writing, which is a data race ([11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)). The first fix tried is `Collections.synchronizedList(new ArrayList<>())`, and the exception still appears, because the wrapper does not lock a for-each loop. The second is `synchronized (listeners)` around the whole `publish` call, which works, but now every event of every request thread waits for one lock, and one slow listener stalls them all. What this bus needs is a list that readers can loop over without a lock while a rare writer changes it: a copy-on-write list.

This section covers the concurrent collections other than `ConcurrentHashMap` ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)) and the blocking queues ([§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)): copy-on-write lists and sets, the synchronized wrappers and when they are enough, the concurrent sorted map and set built on skip lists, and the lock-free queue and deque. Each one fits one access pattern and fails badly outside it, so the section ends with a table for choosing.

### Mental model

Each collection here matches a different way of sharing a document:
- **Copy-on-write is a notice board with printed sheets.** Anyone reads the sheet that is pinned up, without asking. To change it, an editor (one at a time) prints a whole new sheet with the change and pins it over the old one. Someone who is halfway through reading the old sheet keeps reading it to the end. Reading is free; every edit costs a full reprint.
- **A synchronized wrapper is a reading room with one key.** Every single visit, to read one line or to write one, takes the key. Reading the whole document line by line is many visits, unless the reader keeps the key for the whole time.
- **A skip list is a sorted line of people with express lanes.** Everyone stands in key order on the ground floor. A quarter of them also hold a sign on a higher floor, and fewer still on the floors above, so a search walks the top floor until it would overshoot, then drops down a floor. A newcomer squeezes into the line by changing one neighbor's "next" link, with a compare-and-set.
- **A non-blocking queue is a line where you join by grabbing the spot behind the last person.** If someone else grabbed it first, you look again and grab the next one. Nobody waits for a clerk, and if the line is empty you are told so at once.

```mermaid
flowchart LR
    subgraph writer["add(e): one writer at a time"]
        W1["synchronized (lock)"] --> W2["es = getArray()"]
        W2 --> W3["copy = Arrays.copyOf(es, n + 1)"]
        W3 --> W4["copy[n] = e"]
        W4 --> W5["setArray(copy): volatile write"]
    end
    subgraph readers["get, iterator, for-each: any number, no lock"]
        R1["es = getArray(): volatile read"] --> R2["walk es, which never changes"]
    end
    W5 -. "later reads see the new array" .-> R1
```

What to notice: the writer never changes an array that a reader may hold. It builds a new one and publishes it with one volatile write, so a reader always walks one complete version, old or new, and never a half-made one.

### How it actually works

**Copy-on-write: one volatile array, replaced on every write.** `CopyOnWriteArrayList` has two fields that matter: `private transient volatile Object[] array` and `final transient Object lock`. Every mutator runs inside `synchronized (lock)`, reads the current array, makes a copy with the change (`add` uses `Arrays.copyOf(es, len + 1)` and stores the new element in the last slot), and stores the copy with `setArray`, a volatile write. Reads (`get`, `size`, `contains`, `iterator`) call `getArray()`, a volatile read, and take no lock. `set` stores the array even when the element did not change, with the comment "Ensure volatile write semantics even when oldvalue == element" [Src: JDK 25, java.util.concurrent.CopyOnWriteArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java). That volatile write and read are what give the class its documented happens-before edge: actions in a thread before it places an object into the list happen-before actions after another thread accesses or removes that element [Doc: Java 25 API, CopyOnWriteArrayList](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CopyOnWriteArrayList.html) ([11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity) explains the edge). In the lab, one `add` to a list of 100,000 elements allocates at least 400,004 bytes (a new array of 100,001 references), while an `add` to an `ArrayList` with spare capacity allocates no array [Lab: CopyOnWriteSnapshotTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/CopyOnWriteSnapshotTest.java). The same shape, a `volatile` reference to an immutable snapshot replaced by a writer, is the hand-rolled copy-on-write of [11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity) and [§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads); this class packages it as a `List`.

**Snapshot iterators.** `iterator()` captures the array at that moment: "This array never changes during the lifetime of the iterator, so interference is impossible and the iterator is guaranteed not to throw `ConcurrentModificationException`. The iterator will not reflect additions, removals, or changes to the list since the iterator was created." Its `remove`, `set` and `add` "throw `UnsupportedOperationException`" [Doc: Java 25 API, CopyOnWriteArrayList](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CopyOnWriteArrayList.html). In the lab, an iterator created over `[a, b, c]` still yields `a, b, c` after the list gains `d`, loses `a` and has its first element replaced, and all three iterator mutators throw, while `removeIf` on the list itself works. Four threads appending 500 elements each while a fifth thread copies the list 200 times: every copy is a prefix of the final 2,000-element list, in 20 of 20 repetitions [Lab: CopyOnWriteSnapshotTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/CopyOnWriteSnapshotTest.java). A prefix is exactly what "a complete earlier version" means for a list that only grows at the end. The iterator kinds side by side (fail-fast, weakly consistent, snapshot) are [Q04.25](04-java-collections-internals.md#q04-25), with why "fail-safe" is a misleading name for the last two.

**Atomic operations, and the set built on the list.** Each method is atomic on its own because it runs under the one lock. `addIfAbsent(e)` searches a snapshot without the lock, then takes the lock and searches again only the part that changed since the snapshot, before appending [Src: JDK 25, java.util.concurrent.CopyOnWriteArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java). `CopyOnWriteArraySet` is a `Set` "that uses an internal `CopyOnWriteArrayList` for all of its operations", and its `add` is that list's `addIfAbsent`. So `contains` and `add` are linear searches, and the class is "best suited for applications in which set sizes generally stay small, read-only operations vastly outnumber mutative operations" [Src: JDK 25, java.util.concurrent.CopyOnWriteArraySet](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArraySet.java). In the lab, eight threads adding the same 100 values leave exactly 100, in 20 of 20 repetitions [Lab: CopyOnWriteSnapshotTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/CopyOnWriteSnapshotTest.java). As with `ConcurrentHashMap`, two calls in a row are not atomic together: `if (!list.contains(x)) list.add(x)` is check-then-act, and `addIfAbsent` is the one-call version. Unlike the other collections in this section, the list "permits all elements, including `null`" [Doc: Java 25 API, CopyOnWriteArrayList](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CopyOnWriteArrayList.html), which the lab confirms [Lab: CopyOnWriteSnapshotTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/CopyOnWriteSnapshotTest.java).

**What copy-on-write costs.** The class Javadoc is blunt: copying on every write "is ordinarily too costly, but may be *more* efficient than alternatives when traversal operations vastly outnumber mutations" [Doc: Java 25 API, CopyOnWriteArrayList](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CopyOnWriteArrayList.html). Concretely, from the source above:
- Each write takes `O(n)` time and leaves an `n`-element array as garbage.
- Writes are serialized on one lock, and each holds it for the whole copy, so concurrent writers to a large list queue up behind each other.
- Reads cost one volatile read and no lock, and readers never block writers or each other.
- A reader may work on stale data for as long as its iteration lasts, and the old array stays reachable until the last iterator over it is gone.

The `java.util.concurrent` package summary states the rule of thumb: "A `CopyOnWriteArrayList` is preferable to a synchronized `ArrayList` when the expected number of reads and traversals greatly outnumber the number of updates to a list" [Doc: Java 25 API, java.util.concurrent package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html). Listener lists, interceptor chains and small configuration lists fit it. A list that every request writes, or one with tens of thousands of elements that changes every second, does not.

**Synchronized wrappers: one lock, and the caller holds it for iteration.** `Collections.synchronizedList` (and `synchronizedCollection`, `synchronizedSet`, `synchronizedMap`, and the sorted and navigable variants) return a wrapper whose `mutex` is the wrapper itself. Every method runs `synchronized (mutex) { return c.add(e); }` and so on, including `forEach` and `removeIf`, but `iterator()`, `spliterator()` and `stream()` return the backing collection's objects unlocked, with the source comment "Must be manually synched by user!" [Src: JDK 25, java.util.Collections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Collections.java). The Javadoc puts it as a requirement: "It is imperative that the user manually synchronize on the returned list when traversing it via `Iterator`, `Spliterator` or `Stream`", inside `synchronized (list) { … }`, and "Failure to follow this advice may result in non-deterministic behavior" [Doc: Java 25 API, Collections.synchronizedList](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Collections.html#synchronizedList(java.util.List)). The lab shows each side [Lab: SynchronizedListTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SynchronizedListTest.java):
- A loop inside `synchronized (list)` sees exactly the elements it started with, while an `add` from another thread waits `BLOCKED` until the loop releases the monitor.
- `list.forEach(…)` holds the lock while its callback runs (another thread's `add` goes `BLOCKED`), but between two `next()` calls of `list.iterator()` no lock is held: another thread's `add` completes, and the iterator's next `next()` throws `ConcurrentModificationException`.
- A for-each loop over the list with no lock, while another thread adds 10,000 elements, either completes or throws `ConcurrentModificationException`. The test accepts both and asserts neither, because the outcome depends on timing and the Javadoc promises nothing more.

A synchronized wrapper is enough when contention is low, writes are as common as reads, iteration is rare or short, or several operations must happen atomically together, which only a single lock gives. `Vector` and `Hashtable` are the legacy classes with the same one-lock design ([Q04.08](04-java-collections-internals.md#q04-08), [Q04.12](04-java-collections-internals.md#q04-12)), and `synchronizedMap` follows the same rules ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)). The package summary explains the naming: a "synchronized" collection is "governed by a single exclusion lock", while a "concurrent" one is "thread-safe, but not governed by a single exclusion lock", and "'Synchronized' classes can be useful when you need to prevent all access to a collection via a single lock, at the expense of poorer scalability" [Doc: Java 25 API, java.util.concurrent package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html).

**Concurrent sorted collections: skip lists.** `ConcurrentSkipListMap` (Java 6) is the concurrent counterpart of `TreeMap` ([04 §4](04-java-collections-internals.md#4-ordered-and-special-purpose-maps)): a `ConcurrentNavigableMap` sorted by natural order or a `Comparator`, "providing expected average *log(n)* time cost for the `containsKey`, `get`, `put` and `remove` operations and their variants", whose operations "safely execute concurrently by multiple threads". `ConcurrentSkipListSet` is the set view over it [Doc: Java 25 API, ConcurrentSkipListMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentSkipListMap.html). A skip list is a sorted linked list plus sparser linked lists of "index" nodes above it, each level skipping over more nodes, so a search starts at the top level and drops down when the next step would overshoot. The JDK's version uses no lock at all [Src: JDK 25, java.util.concurrent.ConcurrentSkipListMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentSkipListMap.java):
- The base level is a linked list of nodes. An insertion links a new node with a CAS on its predecessor's `next` ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)), and retries if the predecessor changed.
- A deletion first CASes the node's value to `null`, which makes it logically deleted, then CASes a marker node into its `next` so that no insertion can attach behind it, then unlinks it.
- Index levels are linked with CAS too, and a lost race there only makes the index sparser: "even when this happens, the index lists correctly guide search". About one-quarter of the nodes get index nodes, and "The expected total space requirement for a map is slightly less than for the current implementation of `java.util.TreeMap`."
- The count lives in a `LongAdder` ([§7](#7-contention-longadder-striping-and-false-sharing-contended)), and `size()` sums it, capping at `Integer.MAX_VALUE`.

Why a skip list and not a concurrent red-black tree is a data-structures question this guide leaves out of scope; what matters here is that each change touches a few `next` links with CAS, where rebalancing a tree can change many nodes at once. The contract follows from that design. Iterators are weakly consistent. "Ascending key ordered views and their iterators are faster than descending ones". `Map.Entry` objects returned by the map "represent snapshots of mappings at the time they were produced" and "do *not* support the `Entry.setValue` method". `putAll`, `equals`, `toArray`, `containsValue` and `clear` "are *not* guaranteed to be performed atomically". And `null` keys and values are not permitted, "because some null return values cannot be reliably distinguished from the absence of elements" [Doc: Java 25 API, ConcurrentSkipListMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentSkipListMap.html). In the lab, eight threads inserting disjoint keys in random order leave 40,000 keys in ascending order; an iteration that runs while another thread inserts 10,000 keys returns keys in ascending order without duplicates, includes all 10,000 keys present at the start, and never throws (both in 20 of 20 repetitions); `null` keys and values throw `NullPointerException`, an entry's `setValue` throws `UnsupportedOperationException` and the entry keeps its old value after a `put`, and a `headMap` view shows keys added after the view was made [Lab: SkipListTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SkipListTest.java). For a sorted map shared by many threads, the package summary's advice is that "a `ConcurrentSkipListMap` is normally preferable to a synchronized `TreeMap`" [Doc: Java 25 API, java.util.concurrent package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html).

**Ordering defines equality.** A sorted set "performs all element comparisons using its `compareTo` (or `compare`) method, so two elements that are deemed equal by this method are, from the standpoint of the sorted set, equal" [Src: JDK 25, java.util.SortedSet](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/SortedSet.java). In the lab, a `ConcurrentSkipListSet` of session deadlines ordered only by time rejects a second session due at the same millisecond (`add` returns `false`), while one that breaks ties by session id keeps both [Lab: SkipListTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SkipListTest.java). `TreeSet` behaves the same way; the concurrent version only makes the lost element harder to notice, because it disappears under load rather than in a unit test with distinct timestamps.

**Non-blocking queues: `ConcurrentLinkedQueue` and `ConcurrentLinkedDeque`.** `ConcurrentLinkedQueue` (Java 5) is "an unbounded thread-safe queue based on linked nodes", FIFO, which "employs an efficient *non-blocking* algorithm based on one described in" Michael and Scott's paper on concurrent queues [Doc: Java 25 API, ConcurrentLinkedQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentLinkedQueue.html). Non-blocking here means that no thread ever waits for a lock: a thread that loses a CAS race retries, and the thread that won has made progress. The source shows the two operations [Src: JDK 25, java.util.concurrent.ConcurrentLinkedQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentLinkedQueue.java):
- `offer` walks from `tail` to the node whose `next` is `null` and CASes the new node into that `next`. The successful CAS "is the linearization point" (the instant the element becomes part of the queue). `tail` itself is allowed to lag and is moved only when it is two or more nodes behind, because "failing to update them every time one could is a significant optimization (fewer CASes)".
- `poll` CASes the first live node's `item` to `null`, which "atomically removes it from the queue", and moves `head` forward. A dequeued node is linked to itself, so a slow thread still holding it knows to restart from `head`, and old nodes do not keep newer ones reachable for the garbage collector.
- The comment also says why the textbook ABA defence is missing ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)): "in garbage collected systems, there is no possibility of ABA problems due to recycled nodes", since a node cannot be reused while any thread still refers to it.

The contract: no `null` elements, because `poll` returns `null` for "empty"; weakly consistent iterators, which return every element present since the iterator's creation exactly once; bulk operations (`addAll`, `removeIf`, `forEach`) "are *not* guaranteed to be performed atomically"; the same happens-before edge as the other concurrent collections; and `size()` "is *NOT* a constant-time operation", because it "requires an O(n) traversal", and "if elements are added or removed during execution of this method, the returned result may be inaccurate" [Doc: Java 25 API, ConcurrentLinkedQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentLinkedQueue.html). `ConcurrentLinkedDeque` (Java 7) is the double-ended version, with the same contract, including the `O(n)` `size()` [Doc: Java 25 API, ConcurrentLinkedDeque](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentLinkedDeque.html). In the lab, four producers offering 10,000 distinct values each while four consumers poll leave every value consumed exactly once, and four threads pushing and popping one `ConcurrentLinkedDeque` as a shared stack lose and duplicate nothing (both in 20 of 20 repetitions); `offer(null)` throws `NullPointerException` and `poll` on an empty queue returns `null` immediately [Lab: NonBlockingQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/NonBlockingQueueTest.java). That last point is the boundary with [§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer): these queues never make anyone wait, neither a consumer on an empty queue nor a producer on a full one, because they have no capacity limit. A consumer that must sleep until work arrives, or a producer that must slow down when consumers fall behind, needs a `BlockingQueue`.

### Code

**A listener registry on a copy-on-write list.** The approach: keep the listeners in a `CopyOnWriteArrayList`, so `publish` loops over a snapshot without a lock and a subscription made during an event, from any thread, applies from the next event.

1. `subscribe` appends to the list (one array copy) and returns a `Subscription` whose `cancel` removes that listener (another copy).
2. `publish` uses a plain for-each loop. The loop's iterator is a snapshot, so changes made by listeners or by other threads while it runs cannot break it.
3. Nothing in the class locks, and nothing needs to, because the list is the only shared state.

```java
package dev.interview.concurrency.m12.s09;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

// M12 §9: an in-process event bus whose listener list is read on every publish and changed rarely. The list is a
// CopyOnWriteArrayList: publish iterates a snapshot without taking any lock, so a listener may subscribe or
// unsubscribe (from inside a callback or from another thread) without a ConcurrentModificationException, and the
// change takes effect from the next event. Each subscribe or unsubscribe copies the array, which is cheap only
// because listeners are few and change rarely.
public final class EventBus<E> {

    private final List<Consumer<? super E>> listeners = new CopyOnWriteArrayList<>();

    public Subscription subscribe(Consumer<? super E> listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    // Returns how many listeners received the event: those in the snapshot taken when the loop started.
    public int publish(E event) {
        int delivered = 0;
        for (Consumer<? super E> listener : listeners) {
            listener.accept(event);
            delivered++;
        }
        return delivered;
    }

    public int listenerCount() {
        return listeners.size();
    }

    @FunctionalInterface
    public interface Subscription {
        void cancel();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s09/EventBus.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s09/EventBus.java)</sub>

In the lab, a listener that subscribes another listener during `e1` does not throw, `e1` reaches the two original listeners only, and `e2` reaches all three. A one-shot listener that cancels itself during `e1` does not stop the listener after it, the exact bug of [Q04.26](04-java-collections-internals.md#q04-26). Two threads publishing 2,000 events each while four threads subscribe 100 listeners each end with all 401 listeners registered and no exception, in 20 of 20 repetitions [Lab: EventBusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/EventBusTest.java). A listener that throws still aborts the rest of the loop. Whether the bus should catch and log per listener is a design choice this class leaves to its caller.

**An expiry index on a concurrent sorted set.** The approach: request threads add sessions keyed by expiry time, and several sweeper threads remove the expired ones. The set keeps the order without a lock, and removal of a specific entry is the claim that decides which sweeper owns it.

1. Each entry is a `Deadline(dueAtMillis, id)` record, ordered by time and then by id, so two sessions due at the same millisecond are two elements (`Deadline.ORDER` in the lab).
2. `pollExpired(now)` walks the live `headSet` of entries due by `now`, in ascending order.
3. For each entry it calls `remove(entry)`. Exactly one caller gets `true` for a given entry, so only that sweeper reports the session.

```java
package dev.interview.concurrency.m12.s09;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentSkipListSet;

// M12 §9: sessions ordered by expiry time, shared by the request threads that add them and by several sweeper
// threads that remove the expired ones. A ConcurrentSkipListSet keeps the order without a lock, headSet gives a live
// view of the entries due so far, and remove(entry) succeeds for exactly one caller, so two sweepers never both
// claim the same session.
public final class DeadlineIndex {

    private final ConcurrentSkipListSet<Deadline> deadlines = new ConcurrentSkipListSet<>(Deadline.ORDER);

    public void track(String sessionId, long dueAtMillis) {
        deadlines.add(new Deadline(dueAtMillis, sessionId));
    }

    // Removes and returns the ids due at or before nowMillis, earliest first. "" is the smallest id, so every entry
    // due at nowMillis + 1 sorts after the bound and the exclusive head set holds exactly the entries due by now.
    public List<String> pollExpired(long nowMillis) {
        List<String> expired = new ArrayList<>();
        for (Deadline due : deadlines.headSet(new Deadline(nowMillis + 1, ""))) {
            if (deadlines.remove(due)) { // false: another sweeper claimed it first
                expired.add(due.id());
            }
        }
        return expired;
    }

    public int trackedCount() {
        return deadlines.size();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s09/DeadlineIndex.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s09/DeadlineIndex.java)</sub>

In the lab, four sweepers racing over 10,000 sessions, 8,000 of them due, claim 8,000 distinct ids between them and leave 2,000, in 20 of 20 repetitions [Lab: DeadlineIndexTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/DeadlineIndexTest.java). A `TreeSet` here would need one lock around every `add` and every sweep.

**A hand-off nobody waits on.** The approach: request threads add audit records to a `ConcurrentLinkedQueue`, and a background flusher drains it on each tick. Producers never block, and the flusher takes whatever is there.

1. `add` is one `offer`: a CAS on the last node, never a lock.
2. `drainTo` polls until the queue reports empty and hands each record to the sink.
3. `isIdle` uses `isEmpty`, not `size() == 0`, because `size()` walks the whole queue.

```java
package dev.interview.concurrency.m12.s09;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

// M12 §9: audit records that request threads hand to a background flusher. Nobody needs to wait: producers never
// block, and the flusher drains whatever is there on each tick. A ConcurrentLinkedQueue is lock-free and unbounded,
// so this shape fits only when the producers' rate is bounded elsewhere; a queue that must push back on producers
// is a bounded BlockingQueue (§10).
public final class PendingWrites {

    private final ConcurrentLinkedQueue<String> records = new ConcurrentLinkedQueue<>();

    public void add(String record) {
        records.offer(record);
    }

    // Hands every record present when the call runs, plus any added meanwhile, to the sink; returns how many.
    public int drainTo(Consumer<String> sink) {
        int drained = 0;
        String record;
        while ((record = records.poll()) != null) {
            sink.accept(record);
            drained++;
        }
        return drained;
    }

    // isEmpty is cheap; size() would walk every node (O(n), Javadoc) and is only an estimate under concurrent use.
    public boolean isIdle() {
        return records.isEmpty();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s09/PendingWrites.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s09/PendingWrites.java)</sub>

In the lab, a flusher draining while four producers add 5,000 records each receives all 20,000 exactly once, in 20 of 20 repetitions [Lab: PendingWritesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/PendingWritesTest.java). This design is right only when something else limits how fast producers add. If the flusher stalls, the queue grows until the heap is gone ([§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer) and [Q12.26](#q12-26)).

**Iterating a synchronized list correctly.** The approach: hold the wrapper's own monitor for the whole loop, and watch another thread's `add` wait for it.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SynchronizedListTest.java
    @Test
    @DisplayName("M12 §9 · iterating a synchronizedList while another thread adds needs the list's lock")
    void iterationUnderTheListLock() throws InterruptedException {
        List<Integer> seen = new ArrayList<>();
        Thread adder;
        synchronized (list) { // the wrapper is its own mutex
            Iterator<Integer> iterator = list.iterator();
            seen.add(iterator.next());
            adder = Threads.startDaemon("adder", () -> list.add(4));
            // add() needs the same monitor, so it waits until the loop is finished.
            ThreadStates.awaitState(adder, Thread.State.BLOCKED);
            iterator.forEachRemaining(seen::add);
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, adder);

        assertThat(seen).containsExactly(1, 2, 3);
        assertThat(list).containsExactly(1, 2, 3, 4);
    }
```

The lock must be the wrapper (`list`), not the `ArrayList` inside it, because the wrapper's methods synchronize on themselves. Every other thread's call waits while the loop runs, so the loop body must be short: copy the elements under the lock (`List.copyOf(list)` inside `synchronized (list)`) and do slow work on the copy.

**Choosing a shared collection.** The criteria are the read/write ratio, whether order matters, whether a consumer or producer must wait, and how large the collection gets. The single-threaded table is [04 §10](04-java-collections-internals.md#10-choosing-a-collection-complexity-memory-and-workload); this one is for collections that several threads read and write.

| Need | Use | Reads | Writes | Iteration | `size()` | Avoid when |
|---|---|---|---|---|---|---|
| Key-value lookups, any mix of reads and writes | `ConcurrentHashMap` ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)) | no lock | CAS or one bin lock | weakly consistent | estimate | several keys must change together |
| A small list or set read far more often than changed (listeners, interceptors) | `CopyOnWriteArrayList`, `CopyOnWriteArraySet` | no lock, one volatile read | one global lock plus an `O(n)` copy | snapshot | exact for one version | writes are frequent or the list is large |
| Several operations that must be atomic together, or low contention | `Collections.synchronizedList`/`Set`/`Map` | one global lock per call | one global lock per call | caller must hold the lock | exact under the lock | many threads read at once |
| Sorted keys, ranges, "next after", shared by threads | `ConcurrentSkipListMap`, `ConcurrentSkipListSet` | no lock, expected `O(log n)` | CAS, expected `O(log n)` | weakly consistent, ascending | `LongAdder` sum, estimate | a hash map would do (no order needed) |
| FIFO or LIFO hand-off where nobody waits | `ConcurrentLinkedQueue`, `ConcurrentLinkedDeque` | `poll`/`peek` CAS, `null` when empty | `offer` CAS, never blocks | weakly consistent | `O(n)` traversal, estimate | consumers must sleep until work arrives, or producers must be slowed down |
| Producer–consumer with waiting or a bound | a `BlockingQueue` ([§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)) | `take` blocks when empty | `put` blocks when full (bounded) | weakly consistent | per implementation | nobody needs to wait |

Bases: [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes) for the first row; [Src: JDK 25, java.util.concurrent.CopyOnWriteArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java), [Src: JDK 25, java.util.Collections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Collections.java), [Src: JDK 25, java.util.concurrent.ConcurrentSkipListMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentSkipListMap.java) and [Doc: Java 25 API, ConcurrentLinkedQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentLinkedQueue.html) for the next four, as quoted above. [Q12.24](#q12-24) drills the choice for listeners and work lists.

### Failure modes and operations

- **Copy-on-write on a list that changes often or grows large.** Every write allocates a full-size array and holds the list's single lock while it copies [Lab: CopyOnWriteSnapshotTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/CopyOnWriteSnapshotTest.java) [Src: JDK 25, java.util.concurrent.CopyOnWriteArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java). Under load this shows up as allocation pressure, frequent young collections ([09](09-jvm-garbage-collection.md)) and writers queued on one monitor. Observability: JFR allocation samples whose top frames are `Arrays.copyOf` called from `CopyOnWriteArrayList.add` or `remove`, and thread dumps with several threads `BLOCKED` waiting to lock a `java.lang.Object` while the owner's stack is inside `CopyOnWriteArrayList` ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control), [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). The Production scenario below is this failure. Fix: a `ConcurrentHashMap.newKeySet()` or a `ConcurrentLinkedQueue`, whichever matches the access pattern.
- **Long iterations over a copy-on-write list.** The iterator keeps its array reachable and keeps acting on data that may be minutes old, for example notifying a listener that was removed long ago [Doc: Java 25 API, CopyOnWriteArrayList](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CopyOnWriteArrayList.html). Code that must not call a removed listener checks a flag inside the listener, or the bus delivers through a structure that removes atomically.
- **Iterating a synchronized wrapper without its lock.** Intermittent `ConcurrentModificationException` far from the thread that modified the list, or a silently skipped element [Lab: SynchronizedListTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SynchronizedListTest.java). The same applies to `stream()` pipelines and to helper code that loops over the list, such as a logging or metrics method. Observability: the exception's stack shows `ArrayList$Itr.checkForComodification` under a for-each loop or a stream pipeline over a `Collections$SynchronizedList`. Fix: hold `synchronized (list)` for the loop, call `list.forEach` (which locks), or switch to a concurrent collection.
- **Holding the wrapper's lock for slow work.** The correct loop `synchronized (list) { for (…) slowCall(item); }` makes every other thread's `add`, `get` and `size` wait for the whole loop, with no timeout [Lab: SynchronizedListTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SynchronizedListTest.java). Observability: many threads `BLOCKED` on the `Collections$SynchronizedRandomAccessList` monitor, owned by the looping thread. Fix: copy under the lock, then work on the copy.
- **`size()` in a hot path or as a decision.** On `ConcurrentLinkedQueue` and `ConcurrentLinkedDeque`, `size()` walks every node, so a monitoring gauge or an `if (queue.size() > limit)` per request costs `O(n)` each time, and the number is already stale when it returns [Doc: Java 25 API, ConcurrentLinkedQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentLinkedQueue.html). On `ConcurrentSkipListMap` it is a `LongAdder` sum since Java 10, cheap but still an estimate [Src: JDK 25, java.util.concurrent.ConcurrentSkipListMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentSkipListMap.java). Observability: a CPU profile with time in `ConcurrentLinkedQueue.size`. Fix: `isEmpty()` for "is there work", an `AtomicInteger` or `LongAdder` maintained beside the queue for a gauge, and a bounded queue or a `Semaphore` ([§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)) for limits.
- **An unbounded `ConcurrentLinkedQueue` as a work queue.** Producers never slow down, so when consumers stall (a downstream outage, a long GC) the queue grows until `OutOfMemoryError` [Doc: Java 25 API, ConcurrentLinkedQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentLinkedQueue.html). Consumers that poll in a loop also burn CPU while the queue is empty. Observability: a heap dump whose dominator tree shows a `ConcurrentLinkedQueue` retaining millions of `ConcurrentLinkedQueue$Node`s ([10 §8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)), or a CPU profile of consumers spinning in `poll`. Fix: a bounded `BlockingQueue` with `put` and `take` ([§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)).
- **A comparator that ties distinct elements in a skip-list set or map.** Two sessions due at the same millisecond count as one element, and the second `add` returns `false`, so a session is never expired or an entry is overwritten [Lab: SkipListTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SkipListTest.java). It appears only under load, when timestamps collide. Fix: break ties with a unique field.

> [!IMPORTANT]
> **Production scenario: the session list that copies itself to death.** *As the interviewer frames it:* "Our push service keeps the open WebSocket sessions of each topic in a `CopyOnWriteArrayList`, and broadcasts by looping over it. It ran fine for two years with a few hundred sessions per topic. Last month a large customer moved 40,000 devices onto one topic, and the devices reconnect every few minutes. Now the service runs at 100% CPU, young collections happen several times per second, and connecting takes seconds. Broadcasts themselves still look fast."
> **Reasoning.** Broadcasts are fast because reads take no lock. Connects are slow because every connect and every disconnect copies the whole list under one lock [Src: JDK 25, java.util.concurrent.CopyOnWriteArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java). With 40,000 sessions, each copy is a new array of 40,000 references, at least 160 KB with 4-byte compressed references ([08 §2](08-jvm-memory-and-class-loading.md#2-object-layout-headers-compressed-pointers-and-compact-object-headers)), and the lab confirms that each `add` allocates a full-length array [Lab: CopyOnWriteSnapshotTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/CopyOnWriteSnapshotTest.java). If 40,000 devices reconnect every five minutes, that is about 133 disconnects and 133 connects per second, so roughly 266 copies per second, or around 40 MB of short-lived arrays per second for one topic, all made one at a time on one monitor. Evidence: a JFR recording whose allocation samples are dominated by `Arrays.copyOf` under `CopyOnWriteArrayList.add` and `remove`, thread dumps showing connect threads `BLOCKED` on a `java.lang.Object` owned by a thread inside `CopyOnWriteArrayList` ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control), [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), and a GC log whose young-collection rate tracks the reconnect rate ([09](09-jvm-garbage-collection.md)). Fix: store sessions in `ConcurrentHashMap.newKeySet()`, whose `add` and `remove` touch one bin ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)). A broadcast then iterates weakly consistently, so a device that connects during a broadcast may or may not get that message, which the protocol must tolerate anyway. Prevention: copy-on-write only for collections that are small and change rarely, load tests at the largest size a customer can create, and a per-topic session limit.

> [!NOTE]
> **Version notes.** Java 5: `CopyOnWriteArrayList`, `CopyOnWriteArraySet` and `ConcurrentLinkedQueue` added [Src: JDK 25, java.util.concurrent.CopyOnWriteArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java) [Src: JDK 25, java.util.concurrent.ConcurrentLinkedQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentLinkedQueue.java). Java 6: `ConcurrentSkipListMap` and `ConcurrentSkipListSet` [Src: JDK 25, java.util.concurrent.ConcurrentSkipListMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentSkipListMap.java). Java 7: `ConcurrentLinkedDeque` [Doc: Java 25 API, ConcurrentLinkedDeque](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentLinkedDeque.html). Java 8: `CopyOnWriteArrayList` guards its writes with a `ReentrantLock` [Src: jdk8u, CopyOnWriteArrayList](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/concurrent/CopyOnWriteArrayList.java); `ConcurrentSkipListMap.size()` "is *not* a constant-time operation" and "requires a traversal of the elements" [Src: jdk8u, ConcurrentSkipListMap](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/concurrent/ConcurrentSkipListMap.java). Java 9: the list uses a plain monitor ("a mild preference for builtin monitors over `ReentrantLock`"), so a contended writer shows in thread dumps as `BLOCKED` on a `java.lang.Object` rather than parked on a lock [Src: JDK 9, CopyOnWriteArrayList](https://github.com/openjdk/jdk/blob/jdk-9%2B181/jdk/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java). Java 10: `ConcurrentSkipListMap` counts with a `LongAdder` [Changed in Java 10: `size()` sums a `LongAdder` instead of traversing] [Src: JDK 10, ConcurrentSkipListMap](https://github.com/openjdk/jdk/blob/jdk-10%2B46/src/java.base/share/classes/java/util/concurrent/ConcurrentSkipListMap.java). Java 21: `CopyOnWriteArrayList` implements the sequenced-collection methods (`addFirst`, `addLast`, `removeFirst`, `removeLast`, `reversed`, `@since 21`) under its lock [Src: JDK 25, java.util.concurrent.CopyOnWriteArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java); sequenced collections are [04 §1](04-java-collections-internals.md#1-the-collections-framework-interfaces-contracts-and-sequenced-collections)'s. Java 25 (default): behavior as described in this section.

### Best practices and anti-patterns

- **Use `CopyOnWriteArrayList` or `CopyOnWriteArraySet` for small collections that are read or iterated far more often than they change, such as listener lists**, because reads take no lock and iteration can never fail, while every write copies the whole array under one lock [Doc: Java 25 API, CopyOnWriteArrayList](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CopyOnWriteArrayList.html) [Lab: CopyOnWriteSnapshotTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/CopyOnWriteSnapshotTest.java).
- **Do not use copy-on-write for collections written on every request or sized by users**, because the cost of a write grows with the size of the collection and all writes are serialized (the Production scenario above).
- **Use `addIfAbsent` (or a `CopyOnWriteArraySet`) instead of `contains` followed by `add`**, because each call is atomic but the pair is check-then-act [Src: JDK 25, java.util.concurrent.CopyOnWriteArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java).
- **When you use a synchronized wrapper, iterate, stream and run every compound action inside `synchronized (wrapper)`, and keep that block short**, because only single method calls lock on their own and the Javadoc requires the manual lock for traversal [Doc: Java 25 API, Collections.synchronizedList](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Collections.html#synchronizedList(java.util.List)) [Lab: SynchronizedListTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SynchronizedListTest.java).
- **Never touch the collection behind a synchronized wrapper directly**, because "it is critical that **all** access to the backing list is accomplished through the returned list" [Doc: Java 25 API, Collections.synchronizedList](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Collections.html#synchronizedList(java.util.List)).
- **Use `ConcurrentSkipListMap` or `ConcurrentSkipListSet`, not a `TreeMap` behind a lock, for sorted data shared by many threads**, because its operations run concurrently without a lock at expected `O(log n)` cost [Doc: Java 25 API, ConcurrentSkipListMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentSkipListMap.html) [Doc: Java 25 API, java.util.concurrent package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html).
- **Give every sorted concurrent collection a comparator that is unique per element**, because elements the comparator ties are the same element to the set, and the loss appears only when values collide under load [Lab: SkipListTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SkipListTest.java).
- **Use `remove(element)` or `pollFirst` as the claim when several threads consume one sorted set or queue**, because each succeeds for exactly one caller, while reading `first()` and then removing it is check-then-act [Lab: DeadlineIndexTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/DeadlineIndexTest.java).
- **Use `isEmpty()`, not `size()`, on `ConcurrentLinkedQueue` and `ConcurrentLinkedDeque`**, because `size()` traverses every node and is inexact under concurrent updates [Doc: Java 25 API, ConcurrentLinkedQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentLinkedQueue.html).
- **Use `ConcurrentLinkedQueue` only where nobody needs to wait and the producers' rate is bounded elsewhere; otherwise use a bounded `BlockingQueue`**, because it never blocks a consumer on empty or a producer on full ([§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)) [Lab: NonBlockingQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/NonBlockingQueueTest.java).
- **Security:** bound every shared collection whose size a client controls (subscriptions per connection, sessions per topic, queued requests per tenant), because an unbounded concurrent queue grows until the heap is exhausted, and with copy-on-write each extra element also makes every later write slower, so a single client can degrade the service for everyone [Doc: Java 25 API, ConcurrentLinkedQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentLinkedQueue.html) [Src: JDK 25, java.util.concurrent.CopyOnWriteArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java).

### Misconceptions and traps

- **"Copy-on-write is free for reads, so use it everywhere."** Correction: reads are cheap, but each write costs `O(n)` time, an `n`-element array of garbage and a turn on one global lock [Lab: CopyOnWriteSnapshotTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/CopyOnWriteSnapshotTest.java), and the Javadoc calls the approach "ordinarily too costly" outside read-mostly use [Doc: Java 25 API, CopyOnWriteArrayList](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CopyOnWriteArrayList.html). Why it exists: it is the quickest way to make a `ConcurrentModificationException` disappear, and it is tried on small lists in tests, where the copies cost nothing.
- **"A synchronized wrapper makes iteration safe."** Correction: each method call is locked, but an iterator, a spliterator or a stream is not; the caller must hold `synchronized (list)` for the whole traversal. Only `forEach` and `removeIf` lock for you [Src: JDK 25, java.util.Collections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Collections.java) [Lab: SynchronizedListTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SynchronizedListTest.java). Why it exists: the method is named "synchronized" and its Javadoc's first sentence calls the list "thread-safe"; the iteration rule is in the second paragraph.
- **"`ConcurrentSkipListMap.size()` walks the whole map."** Once true: in Java 8 and 9 it traversed the elements and the Javadoc warned that it was not constant-time [Src: jdk8u, ConcurrentSkipListMap](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/concurrent/ConcurrentSkipListMap.java). Now: it sums a `LongAdder` [Changed in Java 10: `size()` sums a `LongAdder` instead of traversing] [Src: JDK 10, ConcurrentSkipListMap](https://github.com/openjdk/jdk/blob/jdk-10%2B46/src/java.base/share/classes/java/util/concurrent/ConcurrentSkipListMap.java). It is still only an estimate under concurrent updates, and `ConcurrentLinkedQueue` and `ConcurrentLinkedDeque` still traverse [Doc: Java 25 API, ConcurrentLinkedQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentLinkedQueue.html). Why it exists: Java 8 documentation and the interview material written from it.
- **"`size()` on a concurrent collection is cheap and exact, like on `ArrayList`."** Correction: it ranges from an `O(n)` walk (the linked queues) to a sum of cells (`ConcurrentHashMap`, `ConcurrentSkipListMap`), and under concurrent updates it is an estimate: "if elements are added or removed during execution of this method, the returned result may be inaccurate" [Doc: Java 25 API, ConcurrentLinkedQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentLinkedQueue.html), and [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes) quotes the same caveat for `ConcurrentHashMap`. Why it exists: the `Collection` interface gives every class the same `size()` method, and in single-threaded code it is always exact.
- **"Concurrent collections have fail-safe iterators that work on a copy."** Correction: only the copy-on-write classes iterate over a copy (a snapshot); the skip lists, the linked queues and `ConcurrentHashMap` walk the live structure weakly consistently and may or may not show later changes [Lab: SkipListTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SkipListTest.java) [Doc: Java 25 API, java.util.concurrent package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html). Why it exists: "fail-safe" is a blog term the JDK documentation does not use, and it lumps the two kinds together ([Q04.25](04-java-collections-internals.md#q04-25)).
- **"`ConcurrentLinkedQueue` is the thread-safe queue to use between producers and consumers."** Correction: it is thread-safe, but `poll` returns `null` at once when it is empty and `offer` never refuses, so consumers must spin or sleep and nothing slows a fast producer [Lab: NonBlockingQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/NonBlockingQueueTest.java). Producer–consumer needs a `BlockingQueue` ([§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)). Why it exists: its Javadoc calls it "an appropriate choice when many threads will share access to a common collection", which is true for sharing, not for waiting.

Drilled in [Q12.24](#q12-24) (the choice for listeners and work lists) and [Q12.20](#q12-20) (the synchronized-map side); [§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer) continues with the queues that make threads wait.

## 10. Blocking queues: `ArrayBlockingQueue`, `LinkedBlockingQueue`, `SynchronousQueue`, `DelayQueue` and producer–consumer
### The problem it solves

A payments service ships its audit log to a central log store. The first version writes each line from the request thread straight to the store's HTTP endpoint, so when the store slows down, every request slows down with it. The fix someone wrote one afternoon: request threads append lines to a `new LinkedBlockingQueue<>()`, and one background thread takes them and sends them in batches. Requests are fast again. Three weeks later the log store has a two-hour outage. The shipping thread retries and waits, the request threads keep adding lines, and the queue, which looks bounded because it is a "blocking" queue, keeps growing. The heap fills, full collections run back to back, and the service dies with `OutOfMemoryError` an hour into an outage that was not its own. The other half of the code has its own trouble: the team's first attempt at a hand-off buffer was the hand-written `wait`/`notify` buffer of [11 §7](11-concurrency-threads-and-jmm.md#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups), which every service ends up rewriting and which is easy to get subtly wrong.

A *blocking queue* is the JDK's ready-made version of that buffer: a thread-safe queue whose `take` waits while it is empty and, if it has a capacity, whose `put` waits while it is full. This section covers the `BlockingQueue` contract, the implementations and what each one is for, and the *producer–consumer* pattern built on them: threads that produce work, threads that consume it, and a queue between them whose bound is what keeps a fast producer from burying a slow consumer. The lock-free queues that never make anyone wait are [§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues)'s; the thread pools that put a blocking queue in front of their workers are [13](13-concurrency-executors-and-completablefuture.md)'s.

### Mental model

Each blocking queue is a different way of passing parcels between two rooms:
- **A bounded queue (`ArrayBlockingQueue`, a bounded `LinkedBlockingQueue`) is a hatch with a shelf of N slots.** Packers put parcels on the shelf and leave; pickers take them from the other side. When the shelf is full, a packer stands at the hatch with the parcel in hand until a slot frees up. When it is empty, a picker stands and waits. The size of the shelf decides how far the packers can get ahead.
- **An unbounded queue (`new LinkedBlockingQueue<>()`, `PriorityBlockingQueue`, `DelayQueue`) is a hatch onto a warehouse with no back wall.** Packers never wait, whatever the pickers do. The parcels pile up instead, and the pile is your heap.
- **A `SynchronousQueue` is a hatch with no shelf at all.** A packer can only let go of a parcel when a picker is at the hatch to take it from their hand.
- **A `PriorityBlockingQueue` is a triage desk.** Whoever is most urgent is seen next, nobody is turned away, and two equally urgent patients are seen in no promised order.
- **A `DelayQueue` is a hold shelf whose parcels say "do not open before".** A picker gets only a parcel whose date has passed, and waits until the earliest one is due.

```mermaid
sequenceDiagram
    participant P as Producers
    participant Q as Bounded queue (capacity C)
    participant C as Consumers (K threads)
    P->>Q: put(item), repeatedly
    Q-->>C: take() returns the oldest item
    Note over P,Q: queue holds C items: the next put waits (WAITING)
    C->>Q: take() frees a slot
    Q-->>P: the waiting put completes
    P->>Q: shutdown: put(STOP) once per consumer
    Q-->>C: each consumer drains the items ahead of its STOP
    Note over C: a consumer that takes STOP ends; K STOPs end K consumers
```

What to notice: the bound is what slows producers down to the speed of consumers. Without it, the queue absorbs the overload in memory and nothing tells the producers there is a problem, until the heap does. The STOP messages travel through the same FIFO queue as the work, so every item submitted before shutdown is processed before the consumers end.

### How it actually works

**The contract: four forms of every operation.** `BlockingQueue` (Java 5) is a `Queue` that "additionally supports operations that wait for the queue to become non-empty when retrieving an element, and wait for space to become available in the queue when storing an element". Each operation comes in four forms, for when it "cannot be satisfied immediately": "one throws an exception, the second returns a special value (either `null` or `false`, depending on the operation), the third blocks the current thread indefinitely until the operation can succeed, and the fourth blocks for only a given maximum time limit before giving up" [Src: JDK 25, java.util.concurrent.BlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/BlockingQueue.java):

| | Throws exception | Special value | Blocks | Times out |
|---|---|---|---|---|
| Insert | `add(e)` | `offer(e)` → `false` | `put(e)` | `offer(e, time, unit)` → `false` |
| Remove | `remove()` | `poll()` → `null` | `take()` | `poll(time, unit)` → `null` |
| Examine | `element()` | `peek()` → `null` | not applicable | not applicable |

In the lab, on an `ArrayBlockingQueue` of capacity 1, `remove()` and `element()` on the empty queue throw `NoSuchElementException`, `poll()` and `peek()` return `null`, and `add` on the full queue throws `IllegalStateException` with the message `Queue full` while `offer` returns `false` [Lab: BlockingQueueFormsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/BlockingQueueFormsTest.java). The rest of the contract, from the same interface [Src: JDK 25, java.util.concurrent.BlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/BlockingQueue.java):
- **No `null` elements.** `add`, `put` and `offer` throw `NullPointerException`, because "a `null` is used as a sentinel value to indicate failure of `poll` operations". The lab checks all three on two implementations.
- **Capacity.** A queue "may be capacity bounded"; `remainingCapacity()` says how many more elements fit, and a queue "without any intrinsic capacity constraints always reports a remaining capacity of `Integer.MAX_VALUE`".
- **No close operation.** A blocking queue does "*not* intrinsically support any kind of 'close' or 'shutdown' operation", and "a common tactic is for producers to insert special *end-of-stream* or *poison* objects, that are interpreted accordingly when taken by consumers". That is where the poison pill comes from.
- **Atomicity.** Every queuing method is atomic, but the bulk `Collection` methods `addAll`, `containsAll`, `retainAll` and `removeAll` are "*not* necessarily performed atomically", so `addAll(c)` can fail after adding only some elements. `remove(x)` of an arbitrary element works but is "intended for only occasional use, such as when a queued message is cancelled".
- **`drainTo(c)` and `drainTo(c, max)`** remove the elements available now, without waiting, and add them to `c`; draining a queue into itself throws `IllegalArgumentException`. In the lab, `drainTo` on an empty queue returns `0` at once, and `drainTo(batch, 3)` on five elements moves exactly the first three [Lab: BlockingQueueFormsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/BlockingQueueFormsTest.java).
- **Memory consistency.** "Actions in a thread prior to placing an object into a `BlockingQueue` *happen-before* actions subsequent to the access or removal of that element from the `BlockingQueue` in another thread." So an object handed through a queue needs no `volatile` fields to be seen fully built; [11 §10](11-concurrency-threads-and-jmm.md#10-safe-publication-final-fields-and-double-checked-locking) explains the edge, and its lab shows a consumer always reading the producer's fully built object [Lab: HandoffPublicationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s10/HandoffPublicationTest.java).

**`ArrayBlockingQueue`: one lock, two conditions.** It is "a classic 'bounded buffer', in which a fixed-sized array holds elements inserted by producers and extracted by consumers. Once created, the capacity cannot be changed" [Doc: Java 25 API, ArrayBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ArrayBlockingQueue.html). Inside, one `ReentrantLock` guards a circular array, and two `Condition`s of that lock, `notEmpty` and `notFull`, hold the waiting takers and the waiting putters ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)). `put` takes the lock with `lockInterruptibly()` and runs `while (count == items.length) notFull.await();` before it enqueues [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java). That is the guarded block of [11 §7](11-concurrency-threads-and-jmm.md#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups), with the one difference that matters: separate wait sets for "not full" and "not empty", so a `take` signals a putter and never wastes the signal on another taker. The constructor's optional `fair` flag is passed straight to the lock (`new ReentrantLock(fair)`), which "grants threads access in FIFO order" and "generally decreases throughput but reduces variability and avoids starvation" [Doc: Java 25 API, ArrayBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ArrayBlockingQueue.html) ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized) on fair locks). In the lab, a producer calling `put` on a full queue and a consumer calling `take` on an empty one both show `WAITING`, parked in a condition rather than `BLOCKED` on a monitor, and each finishes as soon as the other side acts; `offer(e, 100 ms)` on a full queue returns `false` after at least 100 ms and well within 2 s, and leaves the queue unchanged [Lab: BlockingQueueFormsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/BlockingQueueFormsTest.java).

**`LinkedBlockingQueue`: two locks, and unbounded unless told otherwise.** It is "an optionally-bounded blocking queue based on linked nodes", and "the capacity, if unspecified, is equal to `Integer.MAX_VALUE`. Linked nodes are dynamically created upon each insertion" [Doc: Java 25 API, LinkedBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/LinkedBlockingQueue.html). The source calls its design "a variant of the 'two lock queue' algorithm": a `putLock` for `put` and `offer`, a `takeLock` for `take` and `poll`, each with its own condition, and an `AtomicInteger count` both sides read, "to avoid needing to get both locks in most cases". A producer and a consumer therefore never wait for each other's lock, only for space or for elements. Like [§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues)'s `ConcurrentLinkedQueue`, a dequeued node is linked to itself so that old nodes do not keep newer ones reachable [Src: JDK 25, java.util.concurrent.LinkedBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/LinkedBlockingQueue.java). The Javadoc's trade-off against the array version: "Linked queues typically have higher throughput than array-based queues but less predictable performance in most concurrent applications" [Doc: Java 25 API, LinkedBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/LinkedBlockingQueue.html). In the lab, `new LinkedBlockingQueue<>()` reports `Integer.MAX_VALUE` remaining and `Integer.MAX_VALUE − 3` after three offers, while `new LinkedBlockingQueue<>(2)` refuses the third `offer` [Lab: BlockingQueueFormsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/BlockingQueueFormsTest.java). That default is the whole story of the problem above: a capacity of 2^31 − 1 is a bound no heap reaches. `LinkedBlockingDeque` (Java 6) is the double-ended version, a `BlockingDeque` with the same optional bound and the same `Integer.MAX_VALUE` default [Doc: Java 25 API, LinkedBlockingDeque](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/LinkedBlockingDeque.html).

**`PriorityBlockingQueue`: ordered, unbounded, `put` never blocks.** It is "an unbounded blocking queue that uses the same ordering rules as class `PriorityQueue` and supplies blocking retrieval operations", and "while this queue is logically unbounded, attempted additions may fail due to resource exhaustion (causing `OutOfMemoryError`)" [Doc: Java 25 API, PriorityBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/PriorityBlockingQueue.html). Its `put` is one line, `offer(e); // never need to block`, and its Javadoc says "As the queue is unbounded, this method will never block" [Src: JDK 25, java.util.concurrent.PriorityBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/PriorityBlockingQueue.java). Only `take` waits, for an element to exist. Three details come from the class Javadoc: it "make[s] no guarantees about the ordering of elements with equal priority", so FIFO among equals needs a sequence number as a tie-breaker; its iterator and spliterator traverse "in any particular order" only by accident; and `drainTo` removes "in priority order" [Doc: Java 25 API, PriorityBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/PriorityBlockingQueue.html). In the lab, five values put in the order 5, 1, 4, 2, 3 come out of `take` as 1, 2, 3, 4, 5, `drainTo` returns them in the same order, and `remainingCapacity()` is `Integer.MAX_VALUE` [Lab: PriorityAndDelayQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PriorityAndDelayQueueTest.java).

**`DelayQueue`: elements become available when their delay runs out.** It is "an unbounded blocking queue of `Delayed` elements, in which an element generally becomes eligible for removal when its delay has expired", and an element is *expired* "when its `getDelay(TimeUnit.NANOSECONDS)` method would return a value less than or equal to zero" [Doc: Java 25 API, DelayQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/DelayQueue.html). `Delayed` extends `Comparable<Delayed>`, and the queue is a `PriorityQueue` behind one `ReentrantLock`, so the head is the element that expires first. The class "intentionally violates the general contract of `BlockingQueue`": `poll`, timed `poll`, `take` and `remove()` "disregard the presence of unexpired elements and only ever remove the *expired head*", while every other method sees all elements, so `size()` counts unexpired ones and `peek()` "may return the (non-null) head even when `take()` would block waiting for that element to expire" [Doc: Java 25 API, DelayQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/DelayQueue.html). `take` peeks at the head, calls `getDelay`, returns the head if the delay is `≤ 0`, and otherwise waits on one condition, `available`. To avoid every waiter setting a timer, it uses "this variant of the Leader-Follower pattern": the first waiter becomes the *leader* and waits with a timeout equal to the head's delay, "but other threads await indefinitely"; a `put` that installs a new, earlier head resets the leader and signals a waiter [Src: JDK 25, java.util.concurrent.DelayQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/DelayQueue.java). So the queue never watches a clock: it asks the element for its delay each time it looks, and `getDelay` must compute the remaining time from a clock on every call. The lab uses a `Delayed` whose clock the test moves by hand [Lab: PriorityAndDelayQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PriorityAndDelayQueueTest.java):
- Before any delay has passed, `poll()` returns `null` while `peek()` shows the earliest element and `size()` is 2.
- After the test clock moves to the first due time, `poll()` returns that element and only that one.
- On the real clock, `take` of an element due in 150 ms returns after at least 150 ms.
- A taker waiting `TIMED_WAITING` for an element due in an hour is woken by the `put` of an element that is already due, and takes that one.

**`SynchronousQueue`: a hand-off with no capacity.** "Each insert operation must wait for a corresponding remove operation by another thread, and vice versa. A synchronous queue does not have any internal capacity, not even a capacity of one." It cannot be peeked or iterated, and "for purposes of other `Collection` methods (for example `contains`), a `SynchronousQueue` acts as an empty collection" [Doc: Java 25 API, SynchronousQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/SynchronousQueue.html). The source implements "extensions of the dual stack and dual queue algorithms" of Scherer and Scott: a waiting `take` leaves a "request" node that the next `put` fulfills, and vice versa, with no lock. The queue is "treated as a Lifo stack in non-fair mode, and a Fifo queue in fair mode", and LIFO "is generally preferable in resource management settings (for example cached thread pools) because of better temporal locality" [Src: JDK 25, java.util.concurrent.SynchronousQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/SynchronousQueue.java). In the lab, `offer` with no taker waiting returns `false` and `remainingCapacity()` is `0`; a producer in `put` is `WAITING` while `size()` is `0`, `isEmpty()` is `true`, `peek()` is `null` and `contains` of its element is `false`, and a `poll` then receives the element and releases the producer; with a taker already waiting, `offer` succeeds [Lab: HandOffQueuesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/HandOffQueuesTest.java). `LinkedTransferQueue` (Java 7) generalizes the idea: an unbounded queue whose producers may either `put` and move on or `transfer` and wait until a consumer has received the element [Src: JDK 25, java.util.concurrent.TransferQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/TransferQueue.java). In the lab, `tryTransfer` with no consumer returns `false` and enqueues nothing, and a `transfer` stays `WAITING` until a consumer has taken the element [Lab: HandOffQueuesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/HandOffQueuesTest.java).

**Which queues the standard thread pools use.** `Executors.newFixedThreadPool` and `newSingleThreadExecutor` build their `ThreadPoolExecutor` with `new LinkedBlockingQueue<Runnable>()`, the unbounded default, and `newCachedThreadPool` uses a `SynchronousQueue<Runnable>` with up to `Integer.MAX_VALUE` threads [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). So a fixed pool under overload queues tasks without limit, and a cached pool under overload creates threads without limit; what that means for sizing, rejection and back-pressure in pools is [13](13-concurrency-executors-and-completablefuture.md)'s.

**Producer–consumer, back-pressure and shutdown.** The pattern needs three decisions beyond the queue class:
- **The bound.** A bounded queue gives *back-pressure*: when consumers fall behind, producers are slowed (`put` waits) or told "no" (`offer` returns `false`), and the overload is visible where it starts. Which of the two depends on the producer. A batch importer can wait; a request thread with a deadline, or an event loop, must not, so it uses `offer` or the timed `offer` and has a policy for "no" (drop and count, reject the request, spill to disk). Back-pressure across services and in pools is [13](13-concurrency-executors-and-completablefuture.md)'s.
- **Shutdown.** Since a blocking queue has no "close", a consumer stops in one of two ways. With a *poison pill*, the producer side puts one end marker per consumer after the last item; because the queue is FIFO, each consumer drains the items ahead of its pill and then ends, so nothing submitted is lost. With *interruption* ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)), `take` throws `InterruptedException` at once, which stops consumers quickly but leaves queued items behind, so the caller drains them with `drainTo` if they must be saved. Pills fit "finish what you have"; interruption fits "stop now". [Ex12.4](#ex12-4) builds both.
- **Failures.** A consumer that lets an exception escape dies, and if it was the only one, producers then block forever on the full queue. Each item's failure is caught and recorded, so the consumer lives on.

In the lab, four producers putting 2,500 items each through a queue of capacity 16 to three consumers, followed by three pills, have every item processed exactly once and all three consumers ended within 5 s, in 20 of 20 repetitions. With two pills for three consumers, two consumers end and the third stays `WAITING` in `take` on an empty queue until the test interrupts it. A lone consumer that dies on an exception leaves a producer `WAITING` on a full queue of capacity 2 after three `put`s: one item went to the dead consumer, two fill the queue, and nothing will take again [Lab: PoisonPillWorkersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PoisonPillWorkersTest.java).

### Code

**Consumers that stop on a poison pill.** The approach: K consumer threads take messages from one bounded queue; a message is either work or a stop marker, and `finish` queues one stop marker per consumer behind the work.

1. The queue holds a small sealed type, `Work(item)` or `Stop()`, so a pill can never be confused with a real item (a magic string or `null` could; `null` is not even allowed).
2. `submit` is `put`: a producer waits while the queue is full, which is the back-pressure.
3. Each consumer loops `while (queue.take() instanceof Work<T>(T item))`: the record pattern unpacks work, and a `Stop` ends the loop.
4. `process` catches the handler's `RuntimeException`, counts it in a `LongAdder` ([§7](#7-contention-longadder-striping-and-false-sharing-contended)) and moves on, so one bad item cannot kill a consumer.
5. `finish` puts K stop markers and joins the consumers within one shared bound.

```java
package dev.interview.concurrency.m12.s10;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.stream.IntStream;

// M12 §10: K consumer threads take work from one bounded queue. Producers call submit, which blocks while the queue is
// full: that wait is the back-pressure. finish() puts one Stop message per consumer behind the queued work, so each
// consumer drains what was submitted before it and then ends on its own Stop. A handler that throws fails only its
// item, so one bad item cannot kill a consumer and leave the producers blocked forever.
public final class PoisonPillWorkers<T> {

    private sealed interface Message<T> permits Work, Stop {}

    private record Work<T>(T item) implements Message<T> {}

    private record Stop<T>() implements Message<T> {}

    private final BlockingQueue<Message<T>> queue;
    private final Consumer<? super T> handler;
    private final List<Thread> consumers;
    private final LongAdder failed = new LongAdder();

    public PoisonPillWorkers(int capacity, int consumerCount, Consumer<? super T> handler) {
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.handler = handler;
        this.consumers = IntStream.range(0, consumerCount)
                .mapToObj(
                        i -> Thread.ofPlatform().name("consumer-" + i).daemon().start(this::consume))
                .toList();
    }

    // Blocks while the queue is full. Must not be called after finish.
    public void submit(T item) throws InterruptedException {
        queue.put(new Work<>(item));
    }

    // Queues one Stop per consumer and waits, within the bound shared by all of them, for every consumer to end.
    public boolean finish(Duration bound) throws InterruptedException {
        for (int i = 0; i < consumers.size(); i++) {
            queue.put(new Stop<>());
        }
        long deadline = System.nanoTime() + bound.toNanos();
        for (Thread consumer : consumers) {
            consumer.join(Duration.ofNanos(Math.max(1, deadline - System.nanoTime())));
        }
        return consumers.stream().noneMatch(Thread::isAlive);
    }

    public long failedCount() {
        return failed.sum();
    }

    private void consume() {
        try {
            while (queue.take() instanceof Work<T>(T item)) {
                process(item);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // stopping on interrupt, without draining, is Ex12.4's shutdownNow
        }
    }

    private void process(T item) {
        try {
            handler.accept(item);
        } catch (RuntimeException e) {
            failed.increment(); // the item failed; the consumer lives on
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s10/PoisonPillWorkers.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s10/PoisonPillWorkers.java)</sub>

In the lab, 10,000 items from four producers, three consumers and a queue of 16 end with every item processed exactly once and `finish` returning `true`, in 20 of 20 repetitions; a handler that throws on every tenth of 100 items leaves 10 failed and 90 processed, with both consumers still ending on their pills [Lab: PoisonPillWorkersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PoisonPillWorkersTest.java). What this class leaves out on purpose, and [Ex12.4](#ex12-4) adds: stopping now by interruption and returning the undrained items, refusing `submit` after shutdown, and `offer` with a timeout for producers that must not wait.

**A log shipper that drops instead of growing.** The approach: the fix for the problem at the top of the section. Request threads must never wait for the log store, so they use the non-blocking `offer` on a bounded queue; when it is full, the line is dropped and counted, and the counter is the alarm.

1. `log` calls `offer`, which returns `false` at once when the queue is full. A `false` increments `dropped`.
2. The shipping thread waits for the first line with a timed `poll`, so it wakes up regularly to see whether `close` was called.
3. It takes the rest of a batch with `drainTo(batch, batchSize - 1)`, which never blocks, and hands the batch to the sink.
4. `close` sets a `volatile` flag ([11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity)); the thread keeps shipping until the queue is empty, then ends.

```java
package dev.interview.concurrency.m12.s10;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;

// M12 §10: request threads hand log lines to one shipping thread through a bounded queue. Request threads must never
// wait for the log sink, so log() uses the non-blocking offer: when the queue is full the sink is behind, and the
// line is dropped and counted instead of queued in memory. The shipping thread waits with a timed poll (so it can
// notice close()) and then takes the rest of a batch with drainTo, which never blocks.
public final class LogShipper {

    private static final long POLL_MILLIS = 50;

    private final BlockingQueue<String> lines;
    private final Consumer<List<String>> sink;
    private final int batchSize;
    private final LongAdder dropped = new LongAdder();
    private final Thread shipper;
    private volatile boolean closed;

    public LogShipper(int capacity, int batchSize, Consumer<List<String>> sink) {
        this.lines = new ArrayBlockingQueue<>(capacity);
        this.sink = sink;
        this.batchSize = batchSize;
        this.shipper = Thread.ofPlatform().name("log-shipper").daemon().start(this::shipUntilClosed);
    }

    // Never blocks. Returns false, and counts the line, when the queue is full or the shipper is closed.
    public boolean log(String line) {
        if (closed || !lines.offer(line)) {
            dropped.increment();
            return false;
        }
        return true;
    }

    public long droppedCount() {
        return dropped.sum();
    }

    public int queuedCount() {
        return lines.size();
    }

    // Ships every line accepted before this call, then stops the shipping thread. Returns false if the thread is
    // still running after the bound (the sink is stuck).
    public boolean close(Duration bound) throws InterruptedException {
        closed = true;
        shipper.join(bound);
        return !shipper.isAlive();
    }

    private void shipUntilClosed() {
        List<String> batch = new ArrayList<>(batchSize);
        try {
            while (!closed || !lines.isEmpty()) {
                String first = lines.poll(POLL_MILLIS, TimeUnit.MILLISECONDS);
                if (first != null) {
                    batch.add(first);
                    lines.drainTo(batch, batchSize - 1);
                    sink.accept(List.copyOf(batch));
                    batch.clear();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // nobody interrupts this thread except to abandon it
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s10/LogShipper.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s10/LogShipper.java)</sub>

In the lab, with the sink stuck on its first batch, a request thread logging 1,000 lines finishes without waiting: 100 lines are accepted (the capacity), 900 are dropped and counted, and after the sink recovers the shipped lines are the first batch and those 100, in order. With four threads logging 5,000 lines each into a queue of 64, accepted plus dropped is always 20,000, every accepted line is shipped exactly once, and no batch exceeds 16 lines, in 20 of 20 repetitions [Lab: LogShipperTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/LogShipperTest.java). Whether dropping is acceptable is a business decision: for debug logs and metrics samples it usually is, for audit records or orders it is not, and then the producer must wait or the request must fail ([Q12.26](#q12-26)).

**A `Delayed` element whose delay is computed on every call.** The approach: store the due time, not the delay, and compute `due − now` in `getDelay`, because `DelayQueue` asks again each time it looks at the head.

```java
package dev.interview.concurrency.m12.s10;

import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

// M12 §10: a delivery retry that becomes due at a point in time, for a DelayQueue. getDelay is computed from the clock
// on every call, because the queue asks again each time it looks at the head; a fixed delay captured at creation would
// never reach zero. The clock is a parameter so tests can move time by hand (production passes System::nanoTime).
public record RetryAt(String messageId, long dueAtNanos, LongSupplier clock) implements Delayed {

    public static RetryAt after(String messageId, long delayNanos, LongSupplier clock) {
        return new RetryAt(messageId, clock.getAsLong() + delayNanos, clock);
    }

    @Override
    public long getDelay(TimeUnit unit) {
        return unit.convert(dueAtNanos - clock.getAsLong(), TimeUnit.NANOSECONDS);
    }

    // Earlier due time first; ties broken by id, so two retries due at the same instant are both kept in order.
    @Override
    public int compareTo(Delayed other) {
        if (other instanceof RetryAt retry) {
            int byTime = Long.compare(dueAtNanos, retry.dueAtNanos);
            return byTime != 0 ? byTime : messageId.compareTo(retry.messageId);
        }
        return Long.compare(getDelay(TimeUnit.NANOSECONDS), other.getDelay(TimeUnit.NANOSECONDS));
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s10/RetryAt.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s10/RetryAt.java)</sub>

The clock is a parameter only so that tests can move time by hand; production code passes `System::nanoTime`, the right clock for delays because its value is "not related to any other notion of system or wall-clock time", so adjusting the wall clock does not move it [Src: JDK 25, java.lang.System](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/System.java). The tie-break on `messageId` keeps two retries due at the same nanosecond in a stable order. The queue holds the retries but runs nothing: some thread must `take` them, and a scheduled executor ([13](13-concurrency-executors-and-completablefuture.md)) is usually the better tool for "run this later".

**Choosing a blocking queue.** The criteria are whether the queue needs a bound, the order consumers must see, and whether a producer may wait.

| Need | Use | Bound | Order | `put` when "full" | Inside |
|---|---|---|---|---|---|
| A fixed buffer between producers and consumers, predictable memory | `ArrayBlockingQueue(capacity)` | fixed at construction | FIFO | waits | one lock, two conditions, an array |
| The same, with producers and consumers rarely contending with each other | `LinkedBlockingQueue(capacity)` | optional, default `Integer.MAX_VALUE` | FIFO | waits (if bounded) | two locks, a node per element |
| Both ends (work stealing by hand, undo) | `LinkedBlockingDeque(capacity)` | optional, default `Integer.MAX_VALUE` | either end | waits (if bounded) | one lock, nodes |
| A direct hand-off: the producer waits until a consumer has it | `SynchronousQueue` | none: no capacity at all | LIFO, or FIFO if fair | waits for a taker; `offer` fails without one | dual stack or dual queue, no lock |
| Most urgent first | `PriorityBlockingQueue` | none | by `Comparable` or `Comparator`; ties unordered | never waits | one lock, a balanced binary heap |
| Available only after a delay | `DelayQueue` | none | earliest expiry first; only expired ones come out | never waits | one lock, a `PriorityQueue`, a leader thread |
| Sometimes wait for the consumer, sometimes not | `LinkedTransferQueue` | none | FIFO per producer | `put` never waits; `transfer` waits for a consumer | lock-free nodes (a Michael & Scott variant) |

Bases: [Doc: Java 25 API, ArrayBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ArrayBlockingQueue.html), [Doc: Java 25 API, LinkedBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/LinkedBlockingQueue.html), [Doc: Java 25 API, LinkedBlockingDeque](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/LinkedBlockingDeque.html), [Src: JDK 25, java.util.concurrent.SynchronousQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/SynchronousQueue.java), [Src: JDK 25, java.util.concurrent.PriorityBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/PriorityBlockingQueue.java), [Src: JDK 25, java.util.concurrent.DelayQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/DelayQueue.java) and [Src: JDK 25, java.util.concurrent.LinkedTransferQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/LinkedTransferQueue.java), as quoted above. [Q12.25](#q12-25) drills the choice.

### Failure modes and operations

- **An unbounded queue hiding overload.** `new LinkedBlockingQueue<>()`, `PriorityBlockingQueue`, `DelayQueue` and the queue of a fixed thread pool accept every element, so when consumers slow down the backlog moves into the heap: latency grows by the time an item waits in the queue, then old-generation occupancy climbs, full collections follow, and finally `OutOfMemoryError` [Doc: Java 25 API, LinkedBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/LinkedBlockingQueue.html) [Doc: Java 25 API, PriorityBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/PriorityBlockingQueue.html). Observability: a queue-size gauge (`size()` on `ArrayBlockingQueue`, `LinkedBlockingQueue`, `LinkedBlockingDeque`, `PriorityBlockingQueue` and `DelayQueue` reads a count, while `LinkedTransferQueue` and [§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues)'s linked queues traverse their nodes [Src: JDK 25, java.util.concurrent.LinkedBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/LinkedBlockingQueue.java) [Src: JDK 25, java.util.concurrent.LinkedTransferQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/LinkedTransferQueue.java)), the age of the oldest item, and in a heap dump a `LinkedBlockingQueue` dominating millions of `LinkedBlockingQueue$Node`s ([10 §8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)). Fix: a capacity, and a decision for what happens at the limit.
- **`put` on a full queue in a thread that must not block.** An event-loop thread, a request thread with a deadline, or a thread holding a lock that consumers need, waits with no timeout; the service stops responding while CPU is idle [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java). Observability: thread dumps with request threads `WAITING` under `ArrayBlockingQueue.put` or `LinkedBlockingQueue.put`, with a "parking to wait for" line ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention) reads such a dump). Fix: `offer` or `offer(e, timeout)` with a policy for `false`.
- **Consumers that die on an exception.** The consumer's `run` lets a parsing error escape, the thread ends with only an uncaught-exception log line, the queue fills, and every producer then waits forever [Lab: PoisonPillWorkersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PoisonPillWorkersTest.java). Observability: fewer consumer threads in a dump than were started, producers `WAITING` in `put`, and the one stack trace in the log. Fix: catch per item and record the failure; supervise consumer threads, or let a pool replace them ([13](13-concurrency-executors-and-completablefuture.md)).
- **Fewer poison pills than consumers.** A consumer added later, or a pill count computed before a resize, leaves one consumer parked in `take` forever, so shutdown hangs or the JVM cannot exit if the thread is not a daemon [Lab: PoisonPillWorkersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PoisonPillWorkersTest.java). Observability: a shutdown that times out with one consumer `WAITING` in `take`. Fix: send one pill per consumer you actually started, from the same list, and bound the join.
- **Interrupting consumers and losing the queued items.** `shutdownNow`-style stops end the consumers at once, and whatever was still queued is garbage unless someone drains it [Src: JDK 25, java.util.concurrent.BlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/BlockingQueue.java). Fix: after the consumers end, `drainTo` a list and persist or report it.
- **A `Delayed` whose `getDelay` returns a fixed value.** If `getDelay` returns the delay captured at creation instead of computing it from a clock, the element never expires and `take` waits forever, or always expires and comes out at once [Src: JDK 25, java.util.concurrent.DelayQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/DelayQueue.java). A `compareTo` that disagrees with `getDelay` makes the queue wait for the wrong head. Fix: store the due time and compute from `System.nanoTime()`, as `RetryAt` does.
- **`DelayQueue` used as a scheduler.** It only holds elements; if the thread that takes from it dies or is never started, retries silently never run, and the queue grows [Doc: Java 25 API, DelayQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/DelayQueue.html). Fix: a `ScheduledExecutorService` ([13](13-concurrency-executors-and-completablefuture.md)), which pairs a delay queue with threads that run what comes out.
- **A `SynchronousQueue` with `offer` and no waiting consumer.** `offer` fails whenever no consumer is waiting at that instant, even if consumers are a millisecond away, so a producer that treats `false` as "overloaded" rejects work on an idle system [Lab: HandOffQueuesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/HandOffQueuesTest.java). Fix: `put`, a timed `offer`, or a small bounded queue.

> [!IMPORTANT]
> **Production scenario: the log shipper that took the service down.** *As the interviewer frames it:* "Our payments API was healthy for a year. During a two-hour outage of our central log store, the API's heap grew steadily, GC pauses got longer, and after about an hour every pod died with `OutOfMemoryError: Java heap space`. Restarted pods died again within the hour. The log store is not even on the request path: request threads hand log lines to a background shipper. What happened, and how do you make sure a logging outage can never take payments down again?"
> **Reasoning.** "Not on the request path" means "connected through a queue", and the first question is that queue's bound. The shipper was written with `new LinkedBlockingQueue<>()`, whose capacity "if unspecified, is equal to `Integer.MAX_VALUE`", with a node allocated per insertion [Doc: Java 25 API, LinkedBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/LinkedBlockingQueue.html). In the lab, that queue reports `Integer.MAX_VALUE − 3` remaining after three offers: the bound exists but no heap reaches it [Lab: BlockingQueueFormsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/BlockingQueueFormsTest.java). With the store down, the shipper stopped taking, every log line of every request stayed in memory, and the heap filled at the log rate. Restarted pods died on the same schedule because the outage was still on. Evidence: a heap dump (`-XX:+HeapDumpOnOutOfMemoryError`) whose dominator tree puts one `LinkedBlockingQueue` and millions of `LinkedBlockingQueue$Node` and `String` objects at the top ([10 §8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)); a thread dump with the shipper thread inside the HTTP client's retry loop, not in `take` ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)); a GC log whose post-collection old-generation occupancy rises in a straight line from the start of the outage ([09](09-jvm-garbage-collection.md)); and, if anyone exported it, a queue-size gauge rising at the log rate. Fix: a bounded queue sized to what the heap can spare, `offer` without waiting on the request path, and a counter of dropped lines, as `LogShipper` does; in the lab, a stuck sink then costs 100 queued lines and a drop count, and the logging thread never waits [Lab: LogShipperTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/LogShipperTest.java). For lines that must not be lost, such as audit records, dropping is wrong; spill them to local disk, or make the request fail, which is a product decision to take before the outage. Prevention: no unbounded queue anywhere between a request and a dependency; a size gauge and an alert on every in-process queue; dropped-line counters on the dashboard; and a chaos test that stops the log store for longer than the heap can absorb. The same failure inside a thread pool's queue is [13](13-concurrency-executors-and-completablefuture.md)'s, and [Q12.26](#q12-26) is the case where nothing may be dropped.

> [!NOTE]
> **Version notes.** Java 5: `BlockingQueue`, `ArrayBlockingQueue`, `LinkedBlockingQueue`, `PriorityBlockingQueue`, `DelayQueue`, `SynchronousQueue` and `Delayed` (`@since 1.5`) [Src: JDK 25, java.util.concurrent.BlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/BlockingQueue.java); before them, each service wrote the `wait`/`notify` buffer of [11 §7](11-concurrency-threads-and-jmm.md#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups). Java 6: `BlockingDeque` and `LinkedBlockingDeque` [Doc: Java 25 API, LinkedBlockingDeque](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/LinkedBlockingDeque.html). Java 7: `TransferQueue` and `LinkedTransferQueue` [Src: JDK 25, java.util.concurrent.TransferQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/TransferQueue.java). Java 21: `SynchronousQueue` still has its own `TransferStack` and `TransferQueue` classes [Src: JDK 21, SynchronousQueue](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/util/concurrent/SynchronousQueue.java). Java 22: it is rebuilt on `LinkedTransferQueue`, with the same API and contract [Changed in Java 22: `SynchronousQueue` extends `LinkedTransferQueue` internally] [Src: JDK 22, SynchronousQueue](https://github.com/openjdk/jdk/blob/jdk-22-ga/src/java.base/share/classes/java/util/concurrent/SynchronousQueue.java). Java 25 (default): behavior as described in this section; a virtual thread ([14](14-concurrency-virtual-threads.md)) that waits in `put` or `take` parks through `LockSupport` like any other `java.util.concurrent` wait ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)).

### Best practices and anti-patterns

- **Give every queue between producers and consumers a capacity**, because the unbounded default of `LinkedBlockingQueue` (`Integer.MAX_VALUE`) turns any slowdown of the consumers into heap growth instead of a visible signal [Doc: Java 25 API, LinkedBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/LinkedBlockingQueue.html) [Lab: BlockingQueueFormsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/BlockingQueueFormsTest.java).
- **Choose the insert form by who the producer is: `put` for a producer that may wait, `offer(e, timeout)` for one with a deadline, `offer(e)` for one that must never wait**, and write down what happens on `false`, because the four forms differ only in what they do when the queue is full [Src: JDK 25, java.util.concurrent.BlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/BlockingQueue.java) [Lab: LogShipperTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/LogShipperTest.java).
- **Count what you drop or reject, and export the queue size**, because a bounded queue that drops silently replaces an `OutOfMemoryError` with data loss nobody sees (the Production scenario above).
- **Prefer `ArrayBlockingQueue` for a fixed buffer, and a bounded `LinkedBlockingQueue` when producers and consumers contend heavily**, because the array version allocates nothing per element and the linked one lets a put and a take proceed under separate locks [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java) [Src: JDK 25, java.util.concurrent.LinkedBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/LinkedBlockingQueue.java).
- **Stop consumers with one pill per started consumer when queued work must finish, and by interruption plus `drainTo` when it must stop now**, because a blocking queue has no close operation and each method loses something different if done halfway [Src: JDK 25, java.util.concurrent.BlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/BlockingQueue.java) [Lab: PoisonPillWorkersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PoisonPillWorkersTest.java).
- **Make the pill a value of its own type (a sealed `Stop` record), never `null` or a magic string**, because `null` is rejected by every blocking queue and a magic string can arrive as real data.
- **Catch per item inside a consumer and record the failure**, because a consumer that dies leaves the producers blocked on a full queue for good [Lab: PoisonPillWorkersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PoisonPillWorkersTest.java).
- **Use `drainTo` to take a batch after one blocking `take` or timed `poll`**, because it moves everything available under one lock acquisition without blocking, which suits batching to a slow sink [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java).
- **Pass objects through a blocking queue instead of sharing them by other means**, because the queue's happens-before edge publishes the object safely and the producer can stop touching it after the hand-off ([11 §10](11-concurrency-threads-and-jmm.md#10-safe-publication-final-fields-and-double-checked-locking)) [Doc: java.util.concurrent package summary, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility).
- **Compute `getDelay` from a monotonic clock and keep `compareTo` consistent with it**, because `DelayQueue` asks the element each time and orders by `compareTo` [Src: JDK 25, java.util.concurrent.DelayQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/DelayQueue.java) [Lab: PriorityAndDelayQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PriorityAndDelayQueueTest.java).
- **Security:** bound every queue that clients can fill (requests per tenant, uploaded jobs, messages per connection), and reject with an error the client sees rather than queueing, because an unbounded queue lets one client exhaust the heap for everyone, and `PriorityBlockingQueue` and `DelayQueue` are unbounded by design ("attempted additions may fail due to resource exhaustion") [Doc: Java 25 API, PriorityBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/PriorityBlockingQueue.html) [Doc: Java 25 API, DelayQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/DelayQueue.html).

### Misconceptions and traps

- **"`LinkedBlockingQueue` is bounded; it is a blocking queue."** Correction: it is "optionally-bounded", and without a capacity argument its capacity is `Integer.MAX_VALUE`, so `put` effectively never blocks [Doc: Java 25 API, LinkedBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/LinkedBlockingQueue.html) [Lab: BlockingQueueFormsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/BlockingQueueFormsTest.java). Why it exists: "blocking" is read as "blocks producers", and the no-argument constructor is the one in most examples, including `Executors.newFixedThreadPool`.
- **"`SynchronousQueue` holds one element."** Correction: it has "no internal capacity, not even a capacity of one"; `offer` without a waiting consumer fails, and a waiting producer's element is invisible to `size`, `peek` and `contains` [Doc: Java 25 API, SynchronousQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/SynchronousQueue.html) [Lab: HandOffQueuesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/HandOffQueuesTest.java). Why it exists: it implements `Queue`, and a queue that never holds anything sounds like a contradiction, so people picture a one-slot buffer.
- **"`PriorityBlockingQueue.put` can block when the queue is busy or full."** Correction: the queue is unbounded and `put` "will never block"; only `take` waits, and the limit you hit is the heap [Src: JDK 25, java.util.concurrent.PriorityBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/PriorityBlockingQueue.java) [Lab: PriorityAndDelayQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PriorityAndDelayQueueTest.java). Why it exists: every `BlockingQueue` has `put` with `throws InterruptedException` in its signature, so it looks like it may wait.
- **"Iterating a `PriorityBlockingQueue` gives the elements in priority order."** Correction: the iterator and spliterator promise no order; `take`, `poll` and `drainTo` remove in priority order [Doc: Java 25 API, PriorityBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/PriorityBlockingQueue.html) [Lab: PriorityAndDelayQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PriorityAndDelayQueueTest.java). Why it exists: the same is true of `PriorityQueue`, and in small examples the heap's array order often looks sorted.
- **"A bigger queue makes the system faster, so set the capacity high to be safe."** Correction: a queue does not add capacity; it stores the backlog. Past the size that absorbs short bursts, a bigger queue only adds waiting time to every item and memory to the heap, and delays the moment producers learn that consumers are behind (the Production scenario above). Why it exists: a queue that rejects work looks like a failure in a dashboard, while a queue that grows looks healthy until it does not.
- **"`DelayQueue` runs tasks after their delay."** Correction: it only makes elements available; a thread must call `take`, and `peek` and `size` include elements that are not due yet [Doc: Java 25 API, DelayQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/DelayQueue.html) [Lab: PriorityAndDelayQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PriorityAndDelayQueueTest.java). Why it exists: `ScheduledThreadPoolExecutor` is built around a delay queue of its own (its nested `DelayedWorkQueue`) [Src: JDK 25, java.util.concurrent.ScheduledThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledThreadPoolExecutor.java), so the two are described together and the queue gets credit for the threads.

Drilled in [Q12.25](#q12-25) (the family and the choice), [Q12.26](#q12-26) (an unbounded queue in an outage where nothing may be dropped) and [Q12.27](#q12-27) (a clean shutdown); [Ex12.4](#ex12-4) builds the full pipeline. [§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger) continues with the synchronizers that coordinate threads without passing data.

## 11. Synchronizers: `CountDownLatch`, `CyclicBarrier`, `Semaphore`, `Phaser` and `Exchanger`
<!-- TASK: SEC-M12-11 -->
### The problem it solves

Three requests from one team's backlog, all in the same week. A pricing service must not take traffic until four warm-up steps have finished: load the rate tables, prime the currency cache, check the database, compile the rules. A nightly reconciliation job splits each day's transactions across four shard threads, and the day's total can be computed only when all four have finished their part of that day, before any of them starts the next. And a partner's API allows at most ten concurrent calls per client; the eleventh gets HTTP 429 and counts against a quota. None of the three passes data from one thread to another, so the queues of [§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer) do not fit. Each can be built with a lock, a counter and a condition ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)), and each hand-built version has the same bugs waiting: a signal sent before anyone waits, a counter not decremented on the exception path, a waiter that never wakes because the last worker died.

*Synchronizers* are the JDK's ready-made versions of these coordination shapes. This section covers the five in `java.util.concurrent`: `CountDownLatch` ("wait until N things have happened"), `CyclicBarrier` ("N threads wait for each other, again and again"), `Semaphore` ("at most N at a time"), `Phaser` (a barrier whose parties can come and go) and `Exchanger` (two threads swap objects). It explains what each guarantees, how each is built, and how each fails in production, which is almost always "someone waits forever" or "the limit quietly stopped being N".

### Mental model

Each synchronizer is a different way of holding people at a door:
- **`CountDownLatch` is a departure board counting down the boarding checks.** Passengers wait at the gate; each check that finishes ticks the counter down by one, and at zero the gate opens for everyone, for good. Late passengers walk straight through. The counter never goes back up: the next flight needs a new board.
- **`CyclicBarrier` is a group of hikers who regroup at every summit.** Nobody goes on until the whole group is there; the last one to arrive takes the group photo (the barrier action), and then all go on to the next summit together. If one hiker turns back, the others are told the group is broken rather than left waiting on the peak.
- **`Semaphore` is a car park with N spaces and a counter at the barrier.** A car enters only when the counter shows a free space and decrements it; leaving increments it. The counter does not know which car is which: anybody pressing "leave" frees a space, even a car that never came in.
- **`Phaser` is a tour group whose members can join or leave at any stop.** The guide waits at each stop for everyone currently in the group; whoever signs off is no longer waited for, and when the last member signs off the tour ends.
- **`Exchanger` is two couriers meeting halfway to swap bags.** Whoever arrives first waits for the other; each leaves with the other's bag.

```mermaid
sequenceDiagram
    participant A as shard-0
    participant B as shard-1
    participant C as shard-2
    participant X as CyclicBarrier(3, closeStage)
    A->>X: await() (arrival index 2)
    Note over A: WAITING
    B->>X: await() (arrival index 1)
    Note over B: WAITING
    C->>X: await() (arrival index 0, the last)
    Note over C,X: closeStage() runs in shard-2, before anyone is released
    X-->>A: released
    X-->>B: released
    X-->>C: await returns 0
    Note over A,C: count resets to 3: the next stage uses the same barrier
```

What to notice: the barrier action runs in the last thread to arrive, not in a thread of its own, and it runs before anyone is released, so it sees every party's work of that stage and every party sees its result. If any party never arrives, the others wait until a timeout, an interrupt or a `reset` breaks the barrier for all of them.

### How it actually works

**`CountDownLatch`: a one-shot gate.** A latch is created with a count; `await` "block[s] until the current count reaches zero due to invocations of the `countDown` method, after which all waiting threads are released and any subsequent invocations of `await` return immediately. This is a one-shot phenomenon -- the count cannot be reset" [Doc: Java 25 API, CountDownLatch](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CountDownLatch.html). The Javadoc names its two classic uses: a count of one is "a simple on/off latch, or gate", and a count of N makes "one thread wait until N threads have completed some action". The threads that count down do not wait for anything; only `await` blocks. Inside, the class is about twenty lines over AQS ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)): its `Sync` "uses AQS state to represent count", `tryAcquireShared` succeeds only when the state is 0, and `tryReleaseShared` decrements with a CAS loop that returns `false` at once when the count is already 0 and reports `true` only on the transition to zero, which is when the waiters are woken; the constructor throws `IllegalArgumentException("count < 0")` for a negative count [Src: JDK 25, java.util.concurrent.CountDownLatch](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CountDownLatch.java). In the lab, a waiter stays `WAITING` after the first of two `countDown`s and passes after the second; a later `await()` and `await(0, SECONDS)` return at once; three `countDown`s on a latch of one leave `getCount()` at 0 and `toString()` ending in `[Count = 0]`; a timed `await(100 ms)` on a closed latch returns `false` after at least 100 ms and well within 2 s; and an interrupted `await` throws `InterruptedException` and leaves the count unchanged. A waiting thread's blocker is `java.util.concurrent.CountDownLatch$Sync`, the name a thread dump prints on its "parking to wait for" line [Lab: CountDownLatchTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CountDownLatchTest.java).

**`CyclicBarrier`: N parties, many rounds.** A barrier "allows a set of threads to all wait for each other to reach a common barrier point", and it is "called *cyclic* because it can be re-used after the waiting threads are released". Its optional barrier action "is run once per barrier point, after the last thread in the party arrives, but before any threads are released"; each `await` returns the thread's *arrival index*, from `getParties() - 1` for the first to arrive down to 0 for the last [Doc: Java 25 API, CyclicBarrier](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CyclicBarrier.html). It is not an AQS subclass: it holds a `ReentrantLock`, a `Condition trip`, a `count` of parties still missing and a `Generation` object. `dowait` decrements `count` under the lock; the thread that brings it to 0 runs the command itself (`command.run()`), then `nextGeneration()` signals all, resets `count` to `parties` and creates a new `Generation`; the others loop on `trip.await()` until the generation changes [Src: JDK 25, java.util.concurrent.CyclicBarrier](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CyclicBarrier.java). In the lab, three threads making two trips each run the action exactly twice, each time in one of the three party threads, the one whose `await` returned 0; the indexes are 2, 1 and 0 on every trip; and a waiting party's blocker is `AbstractQueuedSynchronizer$ConditionObject`, the barrier lock's `trip` condition, in 20 of 20 repetitions [Lab: CyclicBarrierTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CyclicBarrierTest.java).

**The broken barrier.** The barrier "uses an all-or-none breakage model for failed synchronization attempts: If a thread leaves a barrier point prematurely because of interruption, failure, or timeout, all other threads waiting at that barrier point will also leave abnormally via `BrokenBarrierException`" [Doc: Java 25 API, CyclicBarrier](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CyclicBarrier.html). In the source, an interrupted or timed-out waiter calls `breakBarrier()`, which marks the generation `broken`, resets `count` and signals everyone; a barrier action that throws also breaks the barrier, and the exception propagates from the `await` of the thread that ran it; and `dowait` starts with `if (g.broken) throw new BrokenBarrierException()`, so the barrier stays broken until `reset()`, which breaks the current generation and starts a new one [Src: JDK 25, java.util.concurrent.CyclicBarrier](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CyclicBarrier.java). The Javadoc warns that a reset "after a breakage has occurred for other reasons can be complicated to carry out" and that creating a new barrier may be preferable [Doc: Java 25 API, CyclicBarrier](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CyclicBarrier.html). In the lab: interrupting one of two waiting parties gives it `InterruptedException` and the other `BrokenBarrierException`, and a later `await` throws `BrokenBarrierException` at once until `reset()`; a party whose `await(100 ms)` expires gets `TimeoutException` and the waiting one `BrokenBarrierException`; `reset()` while a party waits gives it `BrokenBarrierException` and leaves the barrier usable for a full trip; and an action that throws `IllegalStateException("merge failed")` surfaces that exception in the last party and `BrokenBarrierException` in the other [Lab: CyclicBarrierTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CyclicBarrierTest.java). What breaks a barrier is a party that *leaves* it; a party that never arrives (its thread died before `await`) breaks nothing, and the others wait until one of them times out. That is why every `await` in production code has a timeout, and why `StagedTotals` in the Code below resets the barrier when a shard fails.

**`Semaphore`: a count of permits, not a set of owners.** "Conceptually, a semaphore maintains a set of permits. Each `acquire` blocks if necessary until a permit is available, and then takes it. Each `release` adds a permit … However, no actual permit objects are used; the `Semaphore` just keeps a count of the number available and acts accordingly" [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html). Three consequences follow, each one stated in the Javadoc: "There is no requirement that a thread that releases a permit must have acquired that permit by calling `acquire`. Correct usage of a semaphore is established by programming convention in the application"; a binary semaphore can be "released by a thread other than the owner (as semaphores have no notion of ownership)"; and the initial count "may be negative, in which case releases must occur before any acquires will be granted" [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html). Inside, `Sync extends AbstractQueuedSynchronizer` and "uses AQS state to represent permits", in shared mode; release adds to the state with a CAS and throws `Error("Maximum permit count exceeded")` on overflow [Src: JDK 25, java.util.concurrent.Semaphore](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Semaphore.java). In the lab, 16 threads × 200 acquisitions through a semaphore of 3 never had more than 3 inside, and all 3 permits were back at the end, in 20 of 20 repetitions; two `release()` calls without any `acquire()` raised a semaphore of 2 to 4 available permits and let `tryAcquire(4)` succeed; a thread that never acquired anything released the permit that let a waiting `acquire` through; a semaphore created with −1 needed two releases before a `tryAcquire` succeeded; `release()` on `Integer.MAX_VALUE` permits threw `Error` with that message; `drainPermits()` took the 3 remaining permits of 5 at once; and a waiter's blocker is `java.util.concurrent.Semaphore$NonfairSync` [Lab: SemaphoreTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/SemaphoreTest.java).

**Fairness, again.** `Semaphore(permits, true)` "guarantees that threads invoking any of the `acquire` methods are selected to obtain permits in the order in which their invocation of those methods was processed (first-in-first-out; FIFO)"; without it, "barging is permitted". The fair `FairSync.tryAcquireShared` checks `hasQueuedPredecessors()` first, the same check as a fair `ReentrantLock` ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)), and the untimed `tryAcquire()` calls `nonfairTryAcquireShared` whatever the setting [Src: JDK 25, java.util.concurrent.Semaphore](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Semaphore.java). The Javadoc's advice is specific: "semaphores used to control resource access should be initialized as fair, to ensure that no thread is starved out from accessing a resource. When using semaphores for other kinds of synchronization control, the throughput advantages of non-fair ordering often outweigh fairness considerations" [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html).

**What a semaphore limits.** A semaphore limits how many callers are *inside* a region at once. It does not hold connections, hand them out or reuse them: a connection pool such as HikariCP does that ([22](22-jdbc-and-connection-pooling.md)), and the Javadoc's own pool example keeps the items in a separate array, synchronized separately, using the semaphore only to guarantee "that an item is available for use" [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html). Used as a *bulkhead*, a semaphore caps the concurrent calls to one dependency so that a slow partner can occupy at most N request threads; comparing that with a thread-pool bulkhead is [42](42-resilience-patterns.md)'s.

**`Phaser`: a barrier with registration.** A phaser is "a reusable synchronization barrier, similar in functionality to `CyclicBarrier` and `CountDownLatch` but supporting more flexible usage". "Unlike the case for other barriers, the number of parties *registered* to synchronize on a phaser may vary over time": `register`, `bulkRegister` and constructors add parties, and `arriveAndDeregister` removes one. Each generation has a *phase number* that "starts at zero, and advances when all parties arrive at the phaser, wrapping around to zero after reaching `Integer.MAX_VALUE`". Arriving and waiting are separate: `arrive` and `arriveAndDeregister` "do not block, but return an associated arrival phase number", `awaitAdvance(phase)` waits for the phase to change, and `arriveAndAwaitAdvance` is the `CyclicBarrier.await` equivalent. The party that completes a phase runs `onAdvance(phase, registeredParties)`, which "also controls termination": the default "returns `true` if a deregistration has caused the number of registered parties to become zero", and after termination "all synchronization methods immediately return without waiting for advance, as indicated by a negative return value". Unlike `CyclicBarrier`, `awaitAdvance` "continues to wait even if the waiting thread is interrupted", and exceptions in the interruptible or timed versions "do not change the state of the phaser". The implementation limits a phaser to 65,535 parties; large groups use *tiering*, a tree of phasers that share a parent so that arrivals do not all contend on one state word [Doc: Java 25 API, Phaser](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Phaser.html). Inside, it is not AQS either: the whole state (unarrived count, parties, phase, terminated bit) is packed into one `volatile long` updated by CAS, and waiters park on two Treiber stacks (lock-free linked stacks) of `QNode`s, used for even and odd phases alternately "to eliminate contention when releasing some threads while adding others" [Src: JDK 25, java.util.concurrent.Phaser](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Phaser.java). In the lab: with three parties, the third `arrive` advances phase 0 to 1, and after one `arriveAndDeregister` two arrivals advance the next phase; a party registered mid-phase must also arrive before the phase advances; two `arriveAndDeregister` calls on a phaser of two terminate it, after which `register` and `arriveAndAwaitAdvance` return negative numbers at once; an `onAdvance` that returns `true` from phase 2 runs the loop of four workers exactly three rounds; `arrive` on a phaser with no parties throws `IllegalStateException`, as does `register` after `bulkRegister(65_535)`; a thread interrupted in `awaitAdvance` goes back to `WAITING`, returns the new phase when it advances and still has its interrupt status set; a timed `awaitAdvanceInterruptibly` throws `TimeoutException` and leaves the phase and the unarrived count unchanged; four workers that stay for one to four phases and deregister all finish, in 20 of 20 repetitions; and a waiter's blocker is `java.util.concurrent.Phaser$QNode` [Lab: PhaserTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/PhaserTest.java).

**`Exchanger`: a two-party swap.** "A synchronization point at which threads can pair and swap elements within pairs. Each thread presents some object on entry to the `exchange` method, matches with a partner thread, and receives its partner's object on return. An Exchanger may be viewed as a bidirectional form of a `SynchronousQueue`"; its sample use is double buffering, where the thread filling a buffer swaps it for an emptied one [Doc: Java 25 API, Exchanger](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Exchanger.html). The core is a single slot that the first arrival fills with a node by CAS and the second empties; because one slot "scales horribly when there are more than a few participants", the implementation adds an *elimination arena* of slots that threads spread over under contention [Src: JDK 25, java.util.concurrent.Exchanger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Exchanger.java). In the lab, two threads swap their strings; a timed `exchange` with no partner throws `TimeoutException` within its bound; and a filler and a drainer swapping 8-element buffers deliver 1,000 items exactly once and in order, in 20 of 20 repetitions [Lab: ExchangerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/ExchangerTest.java). In service code it is rare: a bounded queue ([§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)) is the usual hand-off.

**Memory consistency.** Each class states a happens-before edge, the guarantee that makes plain fields written before the signal visible after the wait ([11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)): for a latch, "actions in a thread prior to calling `countDown()` happen-before actions following a successful return from a corresponding `await()` in another thread" [Doc: Java 25 API, CountDownLatch](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CountDownLatch.html); for a barrier, actions before `await()` happen-before the barrier action, which happens-before the actions after the other threads' `await()` returns [Doc: Java 25 API, CyclicBarrier](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CyclicBarrier.html); for a semaphore, actions before a "release" method happen-before actions after a successful "acquire" in another thread [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html); for a phaser, actions before any arrive happen-before the phase advance and `onAdvance`, which happen-before the actions after the advance [Doc: Java 25 API, Phaser](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Phaser.html); and for an exchanger, actions before `exchange()` in each thread happen-before those after the other thread's return [Doc: Java 25 API, Exchanger](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Exchanger.html). In the lab, a plain `int` written before `countDown` was read correctly after `await` in 20 of 20 repetitions, which is the guarantee, not luck [Lab: CountDownLatchTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CountDownLatchTest.java); `StagedTotals` below relies on the barrier's edge to read plain `long[]` partials in its action.

**Higher-level alternatives.** Much latch code in services is "start N tasks and wait for all of them". `CompletableFuture.allOf` "returns a new CompletableFuture that is completed when all of the given CompletableFutures complete", completes exceptionally if any of them does, and leaves each result in its own future, so failures reach the caller without hand-written bookkeeping [Doc: Java 25 API, CompletableFuture](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CompletableFuture.html); it is [13](13-concurrency-executors-and-completablefuture.md)'s. Structured concurrency, which ties subtasks to a scope that waits for them and cancels the rest on failure, is still a preview API in Java 25 [Preview in Java 25, JEP 505] [Doc: JEP 505](https://openjdk.org/jeps/505); it is [14](14-concurrency-virtual-threads.md)'s.

### Code

**A readiness gate that always opens.** The approach: one latch counted by the warm-up steps, with the count-down in `finally` so that a failing step still counts, and a bounded wait so a hanging one cannot block start-up forever.

1. `start` creates a latch with one count per step and starts one daemon thread per step.
2. Each thread runs its step; a `RuntimeException` or `Error` is recorded in a concurrent queue instead of escaping.
3. `countDown()` sits in `finally`, so the latch reaches zero whatever happened.
4. `awaitFinished(bound)` is a timed `await`: `true` means every step finished, `false` means at least one is still running.
5. `ready()` is "finished and nothing failed"; a readiness probe reports it.

```java
package dev.interview.concurrency.m12.s11;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// M12 §11: a readiness gate for start-up warm-up steps (cache loads, connection checks). One thread per step runs it
// and counts the latch down in finally, so a step that throws still counts and the gate always opens; the failure is
// recorded instead, and the caller decides what "finished with failures" means. awaitFinished has a bound, so a step
// that hangs makes the caller time out rather than wait forever.
public final class WarmUpGate {

    private final CountDownLatch remaining;
    private final ConcurrentLinkedQueue<Throwable> failures = new ConcurrentLinkedQueue<>();

    private WarmUpGate(int steps) {
        this.remaining = new CountDownLatch(steps);
    }

    public static WarmUpGate start(List<? extends Runnable> steps) {
        WarmUpGate gate = new WarmUpGate(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            Runnable step = steps.get(i);
            Thread.ofPlatform().name("warm-up-" + i).daemon().start(() -> gate.run(step));
        }
        return gate;
    }

    // True when every step has finished (successfully or not) within the bound.
    public boolean awaitFinished(Duration bound) throws InterruptedException {
        return remaining.await(bound.toNanos(), TimeUnit.NANOSECONDS);
    }

    public boolean ready() {
        return remaining.getCount() == 0 && failures.isEmpty();
    }

    public List<Throwable> failures() {
        return List.copyOf(failures);
    }

    private void run(Runnable step) {
        try {
            step.run();
        } catch (RuntimeException | Error e) {
            failures.add(e);
        } finally {
            remaining.countDown(); // in finally: an exception must not leave the waiters stuck
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s11/WarmUpGate.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s11/WarmUpGate.java)</sub>

In the lab, three steps finish and the gate is ready in 20 of 20 repetitions; with one step throwing `IllegalStateException("cache load failed")`, `awaitFinished` still returns `true`, `ready()` is `false` and the failure is reported; with one step hanging, `awaitFinished(100 ms)` returns `false` well within 2 s [Lab: WarmUpGateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/WarmUpGateTest.java). The contrast: a worker that calls `countDown()` at the end of its `try` block, after a call that throws, leaves the count at 1 and its waiter timing out [Lab: CountDownLatchTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CountDownLatchTest.java). Without the timeout, that waiter is the hung start-up of the Production scenario below.

**Shards that meet at the end of every stage.** The approach: a `CyclicBarrier` with one party per shard and a barrier action that adds the shards' partial sums into the stage total; a failing shard resets the barrier so the others stop at once.

1. Each shard thread computes its partial for the stage and stores it in its own slot of a plain `long[]`.
2. It then waits at the barrier with the time left before a shared deadline.
3. The barrier action `closeStage` runs in the last shard to arrive, before anyone is released; the happens-before edge makes every partial visible to it, and it appends the stage total.
4. The barrier resets itself, and the shards go on to the next stage with the same barrier.
5. A shard whose work throws, or whose wait times out, records the failure and calls `reset()`; the shards already waiting get `BrokenBarrierException` and stop.
6. `compute` joins the shards within the deadline and returns the totals, or throws with the first failure.

```java
package dev.interview.concurrency.m12.s11;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

// M12 §11: a batch job split into shards that must meet at the end of every stage (a day of transactions). Each shard
// thread writes its partial sum, then waits at a CyclicBarrier; the barrier action, run by the last thread to arrive
// before any is released, adds the partials into that stage's total. The barrier then resets for the next stage.
// A shard that fails resets the barrier, which breaks it for the shards already waiting, so nobody waits for a
// party that will never come; every wait also has a deadline.
public final class StagedTotals {

    @FunctionalInterface
    public interface ShardSum {
        long sum(int stage, int shard);
    }

    private final int stages;
    private final ShardSum work;
    private final long[] partials;
    private final List<Long> totals = new ArrayList<>();
    private final CyclicBarrier barrier;
    private final AtomicReference<Exception> failure = new AtomicReference<>();
    private final long deadline;

    private StagedTotals(int stages, int shards, ShardSum work, Duration bound) {
        this.stages = stages;
        this.work = work;
        this.partials = new long[shards];
        this.barrier = new CyclicBarrier(shards, this::closeStage);
        this.deadline = System.nanoTime() + bound.toNanos();
    }

    // Returns one total per stage, or throws if a shard failed or the bound passed.
    public static List<Long> compute(int stages, int shards, ShardSum work, Duration bound)
            throws InterruptedException {
        return new StagedTotals(stages, shards, work, bound).run(shards);
    }

    private List<Long> run(int shards) throws InterruptedException {
        List<Thread> threads = IntStream.range(0, shards)
                .mapToObj(i -> Thread.ofPlatform().name("shard-" + i).daemon().start(() -> work(i)))
                .toList();
        for (Thread thread : threads) {
            thread.join(Duration.ofNanos(Math.max(1, deadline - System.nanoTime())));
        }
        if (failure.get() != null) {
            throw new IllegalStateException("a shard failed", failure.get());
        }
        if (threads.stream().anyMatch(Thread::isAlive)) {
            throw new IllegalStateException("shards still running when the bound passed");
        }
        return List.copyOf(totals); // join happens-before this read
    }

    private void work(int shard) {
        try {
            for (int stage = 0; stage < stages; stage++) {
                partials[shard] = work.sum(stage, shard);
                barrier.await(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            }
        } catch (BrokenBarrierException e) {
            // another shard failed first and recorded why; this one just stops
        } catch (Exception e) { // the shard's own work, an interrupt or the deadline
            failure.compareAndSet(null, e);
            barrier.reset(); // breaks the barrier for the shards already waiting
        }
    }

    // Runs in the last shard to arrive, before any shard is released: every partial of this stage is visible.
    private void closeStage() {
        totals.add(Arrays.stream(partials).sum());
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s11/StagedTotals.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s11/StagedTotals.java)</sub>

In the lab, four shards over five stages of 1,000 amounts return the five expected totals in stage order in 20 of 20 repetitions, and a shard that throws `IllegalArgumentException("corrupt shard file")` on stage 1 makes `compute` throw `IllegalStateException("a shard failed")` with that cause, well within its 2 s bound [Lab: StagedTotalsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/StagedTotalsTest.java). A shard that reaches `await` after another has already reset joins the new generation and waits until its own deadline, which then breaks that generation too; the deadline is what guarantees the job ends in every interleaving.

**At most N calls to a partner.** The approach: a fair semaphore with N permits, a timed `tryAcquire` so a caller gives up rather than queueing without limit, and the release in `finally` on the acquired path only.

1. `tryAcquire(maxWait)` waits for a permit at most `maxWait`; on `false` the call fails with `TimeoutException` and releases nothing, because it holds nothing.
2. Only after a successful acquire does the `try` begin, so the `finally` that releases runs exactly once per permit taken.
3. The semaphore is fair, so under saturation callers get permits in arrival order (the Javadoc's advice for resource access).

```java
package dev.interview.concurrency.m12.s11;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// M12 §11: at most maxInFlight concurrent calls to a partner API that allows only that many. A caller waits at most
// maxWait for a permit, then fails fast instead of piling up. The permit is released in finally, and only on the path
// where tryAcquire returned true, so neither an exception from the call nor a timeout can leak or over-release one.
// Fair, so a caller that has waited longest is served first (the Semaphore Javadoc's advice for resource access).
public final class PartnerApiLimiter {

    private final Semaphore permits;

    public PartnerApiLimiter(int maxInFlight) {
        this.permits = new Semaphore(maxInFlight, true);
    }

    public <T> T call(Callable<T> request, Duration maxWait) throws Exception {
        if (!permits.tryAcquire(maxWait.toNanos(), TimeUnit.NANOSECONDS)) {
            throw new TimeoutException("no permit within " + maxWait);
        }
        try {
            return request.call();
        } finally {
            permits.release();
        }
    }

    public int availablePermits() {
        return permits.availablePermits();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s11/PartnerApiLimiter.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s11/PartnerApiLimiter.java)</sub>

In the lab, 16 threads × 100 calls through a limit of 4, one call in seven failing, never had more than 4 calls in flight and ended with all 4 permits available in 20 of 20 repetitions; with the single permit held, a second caller failed with `TimeoutException("no permit within PT0.1S")` within 2 s, and the permit count was 1 again once the holder finished [Lab: PartnerApiLimiterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/PartnerApiLimiterTest.java). The broken shape is `acquire(); call(); release();` with no `finally`: in the lab, two failing calls through a semaphore of 2 left 0 permits and every later `tryAcquire` failing [Lab: SemaphoreTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/SemaphoreTest.java). [Ex12.2](#ex12-2) extends the limiter with a rejection type, metrics and a guard against double release.

**Choosing a synchronizer.** The criteria are whether the wait happens once or every round, whether the number of participants is fixed, and whether the tool gates progress or counts capacity.

| Need | Use | Reusable | Parties | Who waits | Built on |
|---|---|---|---|---|---|
| Wait until N events have happened (start-up, "all tasks done") | `CountDownLatch(n)` | no: one-shot | events, not threads; any thread counts down | only `await` callers | AQS, shared mode |
| N threads wait for each other at the end of every round | `CyclicBarrier(n, action)` | yes: resets after each trip | fixed at construction | every party | `ReentrantLock` + `Condition` |
| At most N callers inside at once | `Semaphore(n, fair)` | yes | any number of callers; permits have no owner | callers when no permit is free | AQS, shared mode |
| Rounds with participants joining and leaving; termination | `Phaser` | yes: phases | dynamic (`register`, `arriveAndDeregister`), up to 65,535 per phaser | parties that call an await method | own CAS state + Treiber stacks |
| Two threads swap objects (double buffering) | `Exchanger<V>` | yes | two at a time | the first of each pair | CAS slot + elimination arena |
| Start N tasks and combine their results or failures | `CompletableFuture.allOf` ([13](13-concurrency-executors-and-completablefuture.md)) | no | futures | whoever joins | a Treiber stack of dependent completions |

Bases: [Src: JDK 25, java.util.concurrent.CountDownLatch](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CountDownLatch.java), [Src: JDK 25, java.util.concurrent.CyclicBarrier](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CyclicBarrier.java), [Src: JDK 25, java.util.concurrent.Semaphore](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Semaphore.java), [Src: JDK 25, java.util.concurrent.Phaser](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Phaser.java), [Src: JDK 25, java.util.concurrent.Exchanger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Exchanger.java), [Doc: Java 25 API, CompletableFuture](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CompletableFuture.html).

### Failure modes and operations

- **A latch never counted down after an exception.** A worker calls `countDown()` at the end of its `try` and throws before it; the count never reaches zero, and every untimed `await` waits forever with CPU idle [Lab: CountDownLatchTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CountDownLatchTest.java). Observability: threads `WAITING` with "parking to wait for … (a java.util.concurrent.CountDownLatch$Sync)" in a dump ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), and the worker's stack trace once in the log. Fix: `countDown()` in `finally`, a timed `await`, and the failures recorded where the waiter can read them (`WarmUpGate`).
- **A latch counted for the wrong N.** A count computed from a list before an item is added or filtered out never reaches zero, or reaches it before the last task has run [Src: JDK 25, java.util.concurrent.CountDownLatch](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CountDownLatch.java). Fix: build the latch from the same collection that starts the tasks, or use `CompletableFuture.allOf` over the futures themselves ([13](13-concurrency-executors-and-completablefuture.md)).
- **A barrier broken by one party, or waited on by a party that is gone.** One slow, interrupted or timed-out party breaks the barrier for all of them, and the barrier stays broken until `reset()`; a party whose thread died before `await` breaks nothing, and the others wait until their own timeout [Src: JDK 25, java.util.concurrent.CyclicBarrier](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CyclicBarrier.java) [Lab: CyclicBarrierTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CyclicBarrierTest.java). Observability: `BrokenBarrierException` in several threads' logs with one `InterruptedException` or `TimeoutException` as the cause; `isBroken()` and `getNumberWaiting()` as gauges. Fix: timed `await`, a failure path that resets or abandons the barrier, and a new barrier for a new job.
- **Semaphore permits leaked.** An exception path between `acquire` and `release` without `finally` loses a permit each time; capacity shrinks silently until `availablePermits()` is 0 and every caller waits or times out, hours or days after the deploy [Lab: SemaphoreTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/SemaphoreTest.java). Observability: an `availablePermits()` gauge that steps down after errors and never recovers. Fix: acquire, then `try`/`finally` release; [Q12.29](#q12-29) works the incident.
- **Semaphore permits over-released.** A `release()` in both the caller's and the library's `finally`, or in a path that never acquired (a timed `tryAcquire` that returned `false`), raises the count above N, and the limit quietly becomes N + k [Lab: SemaphoreTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/SemaphoreTest.java). Observability: `availablePermits()` above the configured limit, and the partner's 429 responses. Fix: release only on the acquired path, exactly once; [Ex12.2](#ex12-2) guards it.
- **An untimed `acquire` or `await` on a request path.** When the dependency behind a semaphore slows down, request threads queue on `acquire` without limit, and the service's own thread pool is exhausted by threads waiting for permits [Src: JDK 25, java.util.concurrent.Semaphore](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Semaphore.java). Observability: many request threads `WAITING` on `Semaphore$NonfairSync` or `$FairSync`. Fix: `tryAcquire(timeout)` shorter than the request deadline, and a fast failure the client can retry.
- **A `Phaser` whose parties never deregister.** A worker that ends (or fails) without `arriveAndDeregister` is still counted, so the next phase waits for it forever, and the phaser never terminates [Doc: Java 25 API, Phaser](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Phaser.html). Observability: `getUnarrivedParties()` stuck above zero, threads `WAITING` on `Phaser$QNode`. Fix: `arriveAndDeregister` in `finally`; `forceTermination()` to release waiters in an abort path.
- **Assuming an interrupt stops a `Phaser` wait.** `awaitAdvance` and `arriveAndAwaitAdvance` keep waiting after an interrupt, so a shutdown that interrupts workers does not end them while a phase is incomplete [Lab: PhaserTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/PhaserTest.java). Fix: `awaitAdvanceInterruptibly` with a timeout, or `forceTermination()` in the shutdown path.

> [!IMPORTANT]
> **Production scenario: the pods that never became ready.** *As the interviewer frames it:* "We changed one line in the rate-table loader of our pricing service. On deploy, every new pod stayed 'not ready' until the orchestrator killed it, again and again. CPU was idle, there were no errors on the request path because no request ever arrived, and the old version still ran fine. Rolling back fixed it. What would you look for, and how would you make start-up fail loudly instead of hanging?"
> **Reasoning.** Idle CPU and "never ready" point to a thread waiting, not working, so the first evidence is a thread dump of a stuck pod. The start-up thread is `WAITING` in `CountDownLatch.await` with "parking to wait for … (a java.util.concurrent.CountDownLatch$Sync)" [Lab: CountDownLatchTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CountDownLatchTest.java), and the readiness check is gated on that latch reaching zero. The latch was created with one count per warm-up step, and each step called `countDown()` as its last statement. The changed loader threw on a new rate format; its thread died with one stack trace in the log, the count stayed at 1, and `await()` without a timeout waits until the count reaches zero or the thread is interrupted, nothing else [Doc: Java 25 API, CountDownLatch](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CountDownLatch.html). The orchestrator's restart only repeated the same sequence. The fix has three parts, all in `WarmUpGate`: `countDown()` in `finally`, so the gate always opens; failures recorded and turned into a clear "not ready: rate tables failed to load" state, or an exit with a non-zero status, rather than silence; and a timed `await`, so even a step that hangs (a database that never answers) ends start-up with an error after a bound [Lab: WarmUpGateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/WarmUpGateTest.java). Prevention: every `await` has a timeout, every latch count-down sits in `finally`, and a start-up test runs with one warm-up step forced to fail.

> [!NOTE]
> **Version notes.** Java 5: `CountDownLatch`, `CyclicBarrier`, `Semaphore`, `Exchanger` and `BrokenBarrierException` (`@since 1.5`) [Src: JDK 25, java.util.concurrent.CountDownLatch](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CountDownLatch.java) [Src: JDK 25, java.util.concurrent.Exchanger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Exchanger.java); before them, coordination was hand-written with `wait`/`notify` ([11 §7](11-concurrency-threads-and-jmm.md#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)). Java 7: `Phaser` (`@since 1.7`) [Src: JDK 25, java.util.concurrent.Phaser](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Phaser.java). Java 8: `CompletableFuture.allOf`, the usual replacement for "start N tasks, wait for all" ([13](13-concurrency-executors-and-completablefuture.md)). Java 25 (default): the five synchronizers are unchanged in API; structured concurrency is a preview API [Preview in Java 25, JEP 505] [Doc: JEP 505](https://openjdk.org/jeps/505) ([14](14-concurrency-virtual-threads.md)).

### Best practices and anti-patterns

- **Call `countDown()` in `finally`**, because a worker that throws before counting down leaves every waiter stuck, and the latch can never be reset to recover [Doc: Java 25 API, CountDownLatch](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CountDownLatch.html) [Lab: WarmUpGateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/WarmUpGateTest.java).
- **Give every `await`, `acquire` and `exchange` in service code a timeout**, because each untimed form waits until the event or an interrupt and nothing else, and the event may never come [Doc: Java 25 API, CountDownLatch](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CountDownLatch.html) [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html).
- **Release a permit in `finally`, only on the path that acquired it, exactly once**, because the semaphore counts and does not check: a skipped release shrinks the limit and an extra one raises it [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html) [Lab: SemaphoreTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/SemaphoreTest.java).
- **Make a semaphore that guards a resource fair**, because the Javadoc recommends it "to ensure that no thread is starved out", and accept the lower throughput it costs; keep the default non-fair one for other kinds of coordination [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html).
- **Export `availablePermits()`, `getCount()` or `getUnarrivedParties()` as gauges, never use them as conditions**, because they are snapshots that may be stale by the time they are read ("not in general useful for synchronization control", as the `Phaser` Javadoc says of its own) but are the earliest signal of a leak [Doc: Java 25 API, Phaser](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Phaser.html).
- **Keep barrier actions and `onAdvance` short and non-throwing**, because they run in a party thread while all the others wait, and an exception from a barrier action breaks the barrier for every party [Src: JDK 25, java.util.concurrent.CyclicBarrier](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CyclicBarrier.java) [Lab: CyclicBarrierTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CyclicBarrierTest.java).
- **Create a new barrier for a new job instead of resetting a broken one**, because the Javadoc warns that a reset after a breakage "can be complicated to carry out" while other threads may still be arriving [Doc: Java 25 API, CyclicBarrier](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CyclicBarrier.html).
- **Deregister from a `Phaser` in `finally`**, because a party that leaves without deregistering is waited for in every later phase [Doc: Java 25 API, Phaser](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Phaser.html) [Lab: PhaserTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/PhaserTest.java).
- **Prefer `CompletableFuture.allOf` or an executor's `invokeAll` to a latch when the tasks produce results or can fail**, because a latch carries neither results nor exceptions and the error handling around it is hand-written ([13](13-concurrency-executors-and-completablefuture.md)) [Doc: Java 25 API, CompletableFuture](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CompletableFuture.html).
- **Use a synchronizer instead of `Thread.sleep` to order threads in tests**, because a sleep only makes an ordering likely while a latch or barrier makes it certain; every test in this module follows that rule (M12 plan §1).
- **Security:** a semaphore guarding something clients can trigger (exports, report generation, calls to a paid API) needs a timed `tryAcquire` and a per-tenant limit, because with an untimed `acquire` one client's burst parks request threads until the server has none left for anyone else, and a shared limit lets one tenant take all N permits [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html).

### Misconceptions and traps

- **"A `Semaphore` is a lock with N owners."** Correction: it has no notion of ownership; "no actual permit objects are used", any thread may release, and a release without an acquire raises the count above its initial value [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html) [Lab: SemaphoreTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/SemaphoreTest.java). Why it exists: a binary semaphore is taught as a mutex, and `acquire`/`release` read like `lock`/`unlock`; but `ReentrantLock.unlock` from a non-owner throws ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)) and `release` never does.
- **"`CountDownLatch` can be reset, or counted back up."** Correction: "the count cannot be reset"; `countDown` at zero does nothing, and there is no method that raises the count; the Javadoc points to `CyclicBarrier` for a resetting version [Doc: Java 25 API, CountDownLatch](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CountDownLatch.html) [Lab: CountDownLatchTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CountDownLatchTest.java). Why it exists: other counters (`AtomicInteger`, `Semaphore`) go both ways, and `getCount()` makes the latch look like one of them.
- **"A `CyclicBarrier` action runs in a separate thread, after the parties are released."** Correction: it runs in the last thread to arrive, before any party is released, and that thread's `await` returns 0 [Src: JDK 25, java.util.concurrent.CyclicBarrier](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CyclicBarrier.java) [Lab: CyclicBarrierTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CyclicBarrierTest.java). Why it exists: it is passed as a `Runnable`, the type usually handed to an executor.
- **"A `Semaphore` pools connections."** Correction: it limits how many callers proceed; it holds, hands out and reuses nothing, and the Javadoc's pool example keeps the items in its own synchronized structure [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html). A connection pool ([22](22-jdbc-and-connection-pooling.md)) does the holding. Why it exists: pools are the first example in every textbook, so the counter gets the credit for the pool around it.
- **"Interrupting the workers ends any synchronizer wait."** Correction: true for `CountDownLatch.await`, `CyclicBarrier.await`, `Semaphore.acquire` and `Exchanger.exchange`, but `Phaser.awaitAdvance` and `arriveAndAwaitAdvance` keep waiting, and `Semaphore.acquireUninterruptibly` exists for the same reason [Doc: Java 25 API, Phaser](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Phaser.html) [Lab: PhaserTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/PhaserTest.java). Why it exists: most blocking methods in `java.util.concurrent` throw `InterruptedException`, so the exceptions go unnoticed.
- **"A thread that dies before reaching a `CyclicBarrier` breaks it."** Correction: only a party that leaves the barrier (interrupt, timeout, failed action, `reset`) breaks it; a party that never arrives just leaves the others waiting, untimed forever [Src: JDK 25, java.util.concurrent.CyclicBarrier](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CyclicBarrier.java). Why it exists: the "all-or-none breakage model" reads as if any failure anywhere breaks the barrier.

Drilled in [Q12.28](#q12-28) (the four coordination tools compared) and [Q12.29](#q12-29) (a leaked-permit incident); [Ex12.2](#ex12-2) builds a permit-limited client and [Ex12.4](#ex12-4) uses a latch or phaser to start a pipeline without sleeps. [§12](#12-finding-contention-and-races-in-production-and-testing-concurrent-code) turns to finding contention and races in production.
<!-- /TASK: SEC-M12-11 -->

## 12. Finding contention and races in production, and testing concurrent code
<!-- TASK: SEC-M12-12 -->
### The problem it solves

Two tickets reach the same team in one month. The first comes from finance: the monthly statement of a few merchant accounts is off by a few cents, a different few each month, always too low. No log line shows an exception, the nightly job reports success, and replaying the same postings on a laptop gives the right totals every time. The second comes from capacity planning: a pricing service was moved to instances with twice the cores, and its throughput did not move; CPU sits at 35%. Both are concurrency bugs, and neither will be found by reading a stack trace, because there is none. The first is a *race* (a result that depends on how threads interleaved, [11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)); the second is *contention* (threads waiting for each other on a shared lock).

Sections 1 to 11 explain the tools that prevent both. This section is about the evidence: how to tell a concurrency bug from its look-alikes, which JVM facilities show who waits for whom and for how long, how a production system catches a race that leaves no trace when it happens, and what a test of concurrent code can and cannot prove. Reading thread dumps and recording with JDK Flight Recorder belong to [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention) and [10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control); this section says what to look for in them.

### Mental model

Contention is a traffic jam and a race is a pickpocket.
- **A traffic jam is visible while it happens.** Count the cars waiting at the light and how long each waited, and you know where the bottleneck is. Contention is the same: threads waiting for a lock are in a state the JVM can report (`BLOCKED` on a monitor, `WAITING` in a parked lock), and the JVM can count and time the waits.
- **A pickpocket leaves nothing to see at the moment of the theft.** Nobody notices in the crowd; the loss shows up later, when someone counts the money. Finding the thief takes a count that should match and does not (a reconciliation), recordings with timestamps of who stood where (ordered logs), or recreating the crowd on purpose (a stress test). A race is the same: the two threads that interleaved badly left a wrong number and no error.

```mermaid
flowchart TD
    S["Symptom"] --> Q{"What does it look like?"}
    Q -->|"throughput flat as threads or cores grow, CPU far from busy"| C["Contention"]
    Q -->|"wrong data, no exception, intermittent, load-dependent"| R["Race"]
    Q -->|"threads stuck forever, CPU idle"| D["Deadlock or lost wake-up: §4, §11"]
    C --> CE["Evidence: dumps in series, JFR JavaMonitorEnter / ThreadPark, ThreadMXBean blocked and waited time, the lock owner"]
    R --> RE["Evidence: a failed invariant (reconciliation), ordered logs with thread and sequence, a barrier-aligned stress run, code review for compound actions"]
    CE --> CF["Fix: shorter critical section, split or stripe, atomic or concurrent class, no sharing"]
    RE --> RF["Fix: one atomic action, or one lock around the whole compound action; keep the invariant check"]
```

What to notice: the two branches use different evidence. Contention is measured while it happens; a race is inferred afterwards from an invariant that failed, so the most valuable race evidence is the check that was built before the bug.

### How it actually works

**The signature of a concurrency bug.** A race needs two threads inside the same window at the same time, so it is *intermittent* (most runs miss the window), *load-dependent* (more concurrent requests mean more overlapping windows) and worse on more cores (more threads truly run at once). It throws nothing, because the JVM sees two legal writes, one of which overwrote the other. And it often disappears when someone adds logging, because the log call changes the timing and may add synchronization: `PrintStream.println` on `System.out` runs its write inside `synchronized (this)` [Src: JDK 25, java.io.PrintStream](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/io/PrintStream.java). The JLS states the root condition: a program "is correctly synchronized if and only if all sequentially consistent executions are free of data races", and only then do "all executions of the program … appear to be sequentially consistent" [Doc: JLS §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). A higher-level race (check-then-act on a thread-safe map) needs no data race at all: each call is correct, the pair is not ([11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)).

**Look-alikes.** Not every intermittent wrong number is a race inside one JVM. A stale cache entry or a read from a lagging replica produces the same "sometimes old" symptom, and so does any eventually consistent store; those are distributed-systems effects ([40](40-distributed-systems-fundamentals.md)). A distributed trace that records which instance and which replica served each read tells them apart ([44](44-observability-logging-metrics-slos.md)). Two JVMs updating the same database row without a lock or a version check lose updates too; that race is the database's, and it belongs to [17](17-spring-transactions.md) and [24](24-jpa-performance-and-locking.md). Ruling these out first saves days: a race inside one JVM does not care about cache flushes or replica health, and it can be reproduced against a single instance under a stress test.

**Contention evidence 1: thread dumps in series.** A single dump shows where every thread is at one instant; several dumps a few seconds apart show which waits persist. Many threads `BLOCKED` "waiting to lock" the same monitor, held by one thread that is doing slow work, is the classic hot lock; reading the dump lines is [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)'s. A thread waiting for a `java.util.concurrent` lock is not `BLOCKED`: it is `WAITING` or `TIMED_WAITING` in `LockSupport.park`, with the lock's synchronizer as its blocker ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)) [Doc: Java 25 API, ThreadInfo](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadInfo.html).

**Contention evidence 2: JFR events.** JDK Flight Recorder writes a `jdk.JavaMonitorEnter` event when a thread enters a `synchronized` monitor it had to wait for, `jdk.JavaMonitorWait` for `Object.wait`, and `jdk.ThreadPark` for `LockSupport.park`, which is how `ReentrantLock`, the synchronizers and the blocking queues wait. Each records only waits at least as long as its threshold: 20 ms in `default.jfc`, 10 ms in `profile.jfc` [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc) [Src: JDK 25, profile.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/profile.jfc). A `JavaMonitorEnter` event names the monitor's class, the previous owner and the waiting thread's stack, which [10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control) shows in its lab. The threshold matters in both directions: a lock that makes thousands of requests wait 5 ms each is invisible with the defaults, and a threshold of 0 records every wait.

**Contention evidence 3: `ThreadMXBean` contention monitoring.** The platform `ThreadMXBean` can count and time each thread's waits from inside the process. "When thread contention monitoring is enabled, the accumulated elapsed time that the thread has blocked for synchronization or waited for notification will be collected", and "the thread contention monitoring is disabled by default" [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html). The numbers live in `ThreadInfo`: `getBlockedCount()` and `getBlockedTime()` count and time the `BLOCKED` state, that is, waits "to enter or reenter a monitor"; `getWaitedCount()` and `getWaitedTime()` cover `WAITING` and `TIMED_WAITING`. Both times are "approximate accumulated elapsed time (in milliseconds)", are `-1` "if thread contention monitoring is disabled", and are "reset when the thread contention monitoring is re-enabled"; the counts are kept either way [Doc: Java 25 API, ThreadInfo](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadInfo.html). The bean "does not support monitoring or management of virtual threads" ([14](14-concurrency-virtual-threads.md)) [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html). In the lab: a fresh child JVM reports contention monitoring supported, disabled, and both times `-1`; with it enabled, a thread forced to block on a held monitor for 200 ms reported one block and a blocked time of at least 100 ms and at most the measured wall time plus 50 ms; and a thread that waited for a held `ReentrantLock` was `WAITING`, its waited count went up and its blocked count did not [Lab: ThreadContentionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/ThreadContentionTest.java). That last point decides what to graph: blocked time alone misses every explicit lock, semaphore and queue.

**Who holds the lock.** `ThreadInfo.getLockName()` names the object a thread waits for (the monitor, or the parked thread's blocker), and `getLockOwnerName()` names the thread that owns it, or is `null` if it is not owned by any thread; `getLockedSynchronizers()` lists the ownable synchronizers a thread holds, when they were requested [Doc: Java 25 API, ThreadInfo](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadInfo.html). In the lab, a thread blocked on a monitor reported the monitor's class followed by `@` and a hash, and the owner `ledger-writer`; a thread waiting for a `ReentrantLock` reported `java.util.concurrent.locks.ReentrantLock$NonfairSync@…` and the same owner [Lab: ThreadContentionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/ThreadContentionTest.java). The owner's own stack, in the same snapshot or dump, says what it does while everybody waits, which is usually the real finding: a remote call, a log write or a large copy inside the critical section.

**From a hot lock to a fix.** A lock that every request takes is a serial part of the work, and Amdahl's Law caps the speed-up at one over that part however many cores are added ([Q11.29](11-concurrency-threads-and-jmm.md#q11-29) works the incident). The fixes, cheapest first: shrink the critical section so that slow work happens outside it ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)); split the lock by key or stripe it ([§7](#7-contention-longadder-striping-and-false-sharing-contended)); replace the lock with an atomic or a concurrent class whose single calls are atomic, such as `ConcurrentHashMap.merge`, whose "entire method invocation is performed atomically" [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java) ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem), [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)); or stop sharing the state at all ([11 §12](11-concurrency-threads-and-jmm.md#12-thread-safety-strategies-confinement-immutability-and-synchronization)). Measure again after each step, because removing one hot lock often exposes the next. A lock shared across JVMs is a different tool with different failure modes ([27](27-redis.md)).

**Race evidence 1: an invariant checked in production.** A race cannot be watched, so the system must check something that a race would break. For money, the classic check is a *reconciliation*: an independent, append-only journal of every posting, and a job that compares each account's balance with the sum of its journal entries. The journal must itself be thread-safe and independent of the code under suspicion; in the lab it takes sequence numbers from an `AtomicLong` and stores entries in a `ConcurrentLinkedQueue`, and in 20 of 20 barrier-aligned runs of 8 threads (twice the 4 CPUs) × 2,000 postings its sequence numbers were exactly 1 to 16,000 [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java). The same idea at smaller scale is an assertion on totals at the end of a batch, or a counter of items in against items out.

**Race evidence 2: ordered logs.** When the invariant fails, the question becomes "which postings interleaved". Each journal or log entry therefore records the thread name and a sequence number from one shared counter; sorted by sequence, the entries for one account show two postings close together from different threads, and the balance shows only one of them. Queue order is not sequence order: a thread can take a number and be preempted before it appends, so the investigation sorts by the number, not by position. Thread names that say what the thread does (`batch-a`, `ledger-writer`) make the interleaving readable in the log and in a dump; in the lab, entries from threads `batch-a` and `batch-b` came back as sequence 1 and 2 with those names [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java).

**Race evidence 3: reproducing with stress.** A race that happens once a month in production can usually be made to happen in seconds by raising the overlap: many threads (more than the cores, so the scheduler preempts threads mid-operation), released together by one barrier so that they start at the same instant, each doing many iterations against a small set of keys. The lab's `stress` method does exactly that with `Threads.runConcurrently` ([§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)'s `CyclicBarrier`). In the lab on 2026-12-25 (JDK 25.0.5.1, 4 CPUs, three manual runs of 20 stress runs each, 8 threads × 2,000 one-cent postings to four accounts), the check-then-act ledger lost postings in 60 of 60 stress runs, up to 5,000 of 16,000 cents in one run; the merging ledger reconciled in every run. That observation is not a guarantee: on another machine the broken ledger may lose nothing in a run, which is why its test asserts only the permitted set [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java).

**Race evidence 4: code review for the shapes.** Most races in service code have one of three shapes, and a reviewer can find them without running anything: *check-then-act* (`if (!map.containsKey(k)) map.put(k, v)`), a *compound action over thread-safe calls* (`get` then `put` on a `ConcurrentHashMap`, `size()` then `add`), and a *field written by one thread and read by another with no lock, `volatile` or atomic* ([11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write), [11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity)). The month-end ledger is the second shape: every call on the map is thread-safe, and the posting is still lost.

**What a test can prove.** A test of concurrent code can show that a correct program keeps its invariant over many runs that force overlap; it cannot prove that a race is absent, because a passing run says only that the interleavings it happened to get were harmless, and it cannot reliably prove that a race is present, because the bad interleaving may not occur on that machine. The guide's labs therefore assert an invariant for a correct program and only the permitted set of outcomes for a broken one, coordinate threads with latches and barriers instead of sleeps, and bound every wait (STYLE-GUIDE §7.5; M12 plan §1). For questions about the memory model itself (can this read see a stale value, can these writes be reordered), the specialist tool is jcstress, "an experimental harness and a suite of tests to aid the research in the correctness of concurrency support in the JVM, class libraries, and hardware" [Doc: OpenJDK Code Tools, jcstress](https://openjdk.org/projects/code-tools/jcstress/). The only release on Maven Central is 0.16, uploaded in 2023 ([VERSIONS](../VERSIONS.md)), so this guide does not use it in its labs. The general treatment of testing, including repeated and parameterized tests, is [46](46-testing-junit-and-mockito.md)'s.

### Code

**A contention sampler.** The approach: enable contention monitoring once, take a snapshot of every platform thread's synchronization statistics, take a second one after the load has run, and rank threads by how much blocked time they gained in between.

1. `ThreadContention` copies the fields that matter out of a `ThreadInfo`: counts, times, the lock and its owner.
2. `enable()` turns monitoring on only if it is off, because turning it on again resets every thread's accumulated times, and returns whether it was already on so the caller can restore the setting.
3. `snapshot()` asks for every thread's info with no stack frames (cheap) and skips the `null` entries of threads that ended in between.
4. `hottest` subtracts the first snapshot from the second, per thread present in both, and sorts by blocked time gained.

```java
package dev.interview.concurrency.m12.s12;

import java.lang.management.ThreadInfo;

// M12 §12: one thread's synchronization statistics, copied out of a ThreadInfo. Times are in milliseconds and are
// -1 while contention monitoring is disabled; counts are kept either way.
public record ThreadContention(
        long id,
        String name,
        Thread.State state,
        long blockedCount,
        long blockedMillis,
        long waitedCount,
        long waitedMillis,
        String lockName,
        String lockOwnerName) {

    public static ThreadContention of(ThreadInfo info) {
        return new ThreadContention(
                info.getThreadId(),
                info.getThreadName(),
                info.getThreadState(),
                info.getBlockedCount(),
                info.getBlockedTime(),
                info.getWaitedCount(),
                info.getWaitedTime(),
                info.getLockName(),
                info.getLockOwnerName());
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/ThreadContention.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/ThreadContention.java)</sub>

```java
package dev.interview.concurrency.m12.s12;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

// M12 §12: in-process contention evidence from ThreadMXBean. Take a snapshot, let the load run, take another, and
// rank threads by the time they spent BLOCKED on monitors in between. Covers platform threads only.
public final class ContentionSampler {

    public record Delta(String thread, long blockedCount, long blockedMillis, long waitedCount, long waitedMillis) {}

    private final ThreadMXBean threads;

    public ContentionSampler(ThreadMXBean threads) {
        this.threads = threads;
    }

    public static ContentionSampler platform() {
        return new ContentionSampler(ManagementFactory.getThreadMXBean());
    }

    // Turns monitoring on only if it is off: enabling it again would reset every thread's accumulated times.
    // Returns whether it was already on, so a caller that turned it on can turn it off again.
    public boolean enable() {
        boolean wasEnabled = threads.isThreadContentionMonitoringEnabled();
        if (!wasEnabled) {
            threads.setThreadContentionMonitoringEnabled(true);
        }
        return wasEnabled;
    }

    public void disable() {
        threads.setThreadContentionMonitoringEnabled(false);
    }

    public Map<Long, ThreadContention> snapshot() {
        ThreadInfo[] infos = threads.getThreadInfo(threads.getAllThreadIds(), 0);
        return Arrays.stream(infos)
                .filter(Objects::nonNull) // a thread that ended between the two calls has no info
                .map(ThreadContention::of)
                .collect(Collectors.toMap(ThreadContention::id, Function.identity()));
    }

    public static List<Delta> hottest(
            Map<Long, ThreadContention> before, Map<Long, ThreadContention> after, int limit) {
        return after.values().stream()
                .filter(now -> before.containsKey(now.id()))
                .map(now -> between(before.get(now.id()), now))
                .sorted(Comparator.comparingLong(Delta::blockedMillis).reversed())
                .limit(limit)
                .toList();
    }

    private static Delta between(ThreadContention then, ThreadContention now) {
        return new Delta(
                now.name(),
                now.blockedCount() - then.blockedCount(),
                now.blockedMillis() - then.blockedMillis(),
                now.waitedCount() - then.waitedCount(),
                now.waitedMillis() - then.waitedMillis());
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/ContentionSampler.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/ContentionSampler.java)</sub>

In the lab, two snapshots around a thread forced to block for 200 ms on a held monitor put that thread first, with a blocked count of 1 and at least 100 ms of blocked time gained [Lab: ThreadContentionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/ThreadContentionTest.java). The sampler ranks by blocked time only; for a service whose locks are `ReentrantLock`s, semaphores or queues, rank by waited time as well, and remember that waited time also includes threads that are idle by design, such as pool workers waiting for tasks.

**The month-end race and its fix.** The approach: a `Ledger` interface with two implementations that differ in one line, so the bug is visible side by side.

1. `CheckThenActLedger` reads the old balance with `get` and writes the new one with `put`: two thread-safe calls that are not one atomic action.
2. `MergingLedger` does the read, the addition and the write in one `merge`, which `ConcurrentHashMap` performs atomically for that key.

```java
package dev.interview.concurrency.m12.s12;

import java.util.Map;

// M12 §12: the ledger the totals job reads. Two implementations contrast a compound action over thread-safe calls
// (CheckThenActLedger) with one atomic call (MergingLedger).
public interface Ledger {

    void post(Posting posting);

    long balance(String account);

    Map<String, Long> balances();
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/Ledger.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/Ledger.java)</sub>

```java
package dev.interview.concurrency.m12.s12;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// M12 §12, broken on purpose: every call on the map is thread-safe, but get-then-put is two calls, so two threads
// can read the same old balance and the second put overwrites the first. No exception, no corrupted map: only a
// balance that is a few cents short, sometimes.
public final class CheckThenActLedger implements Ledger {

    private final Map<String, Long> balances = new ConcurrentHashMap<>();

    @Override
    public void post(Posting posting) {
        Long old = balances.get(posting.account());
        long updated = (old == null ? 0 : old) + posting.cents();
        balances.put(posting.account(), updated);
    }

    @Override
    public long balance(String account) {
        return balances.getOrDefault(account, 0L);
    }

    @Override
    public Map<String, Long> balances() {
        return Map.copyOf(balances);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/CheckThenActLedger.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/CheckThenActLedger.java)</sub>

```java
package dev.interview.concurrency.m12.s12;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// M12 §12, the fix: merge reads, adds and writes the balance as one atomic action on the key's bin (§8).
public final class MergingLedger implements Ledger {

    private final Map<String, Long> balances = new ConcurrentHashMap<>();

    @Override
    public void post(Posting posting) {
        balances.merge(posting.account(), posting.cents(), Long::sum);
    }

    @Override
    public long balance(String account) {
        return balances.getOrDefault(account, 0L);
    }

    @Override
    public Map<String, Long> balances() {
        return Map.copyOf(balances);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/MergingLedger.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/MergingLedger.java)</sub>

**The reconciliation that catches it.** The approach: record every posting in an independent journal before the ledger sees it, and compare the two when writers are quiet.

1. `Journal.record` takes a sequence number from one `AtomicLong`, records the posting thread's name, and appends to a lock-free queue.
2. `JournaledLedger` is a Decorator: it writes to the journal, then delegates to the real ledger, so neither ledger implementation changes.
3. `Reconciler.check` sums the journal per account and reports every account whose balance differs, with both numbers.

```java
package dev.interview.concurrency.m12.s12;

import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

// M12 §12: an append-only record of every posting, kept apart from the ledger it checks. Each entry carries a
// sequence number from one atomic counter and the name of the thread that posted it, so an investigation can put
// the postings of one account in order and see which threads interleaved.
public final class Journal {

    public record Entry(long sequence, String thread, Posting posting) {}

    private final AtomicLong sequence = new AtomicLong();
    private final Queue<Entry> entries = new ConcurrentLinkedQueue<>();

    public Entry record(Posting posting) {
        Entry entry =
                new Entry(sequence.incrementAndGet(), Thread.currentThread().getName(), posting);
        entries.add(entry);
        return entry;
    }

    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    public Map<String, Long> expectedBalances() {
        return entries.stream()
                .map(Entry::posting)
                .collect(Collectors.groupingBy(Posting::account, Collectors.summingLong(Posting::cents)));
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/Journal.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/Journal.java)</sub>

```java
package dev.interview.concurrency.m12.s12;

import java.util.Map;

// M12 §12: a Decorator that writes every posting to the journal before the ledger sees it, so the reconciliation
// compares the ledger with an independent record instead of with itself.
public final class JournaledLedger implements Ledger {

    private final Ledger delegate;
    private final Journal journal;

    public JournaledLedger(Ledger delegate, Journal journal) {
        this.delegate = delegate;
        this.journal = journal;
    }

    @Override
    public void post(Posting posting) {
        journal.record(posting);
        delegate.post(posting);
    }

    @Override
    public long balance(String account) {
        return delegate.balance(account);
    }

    @Override
    public Map<String, Long> balances() {
        return delegate.balances();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/JournaledLedger.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/JournaledLedger.java)</sub>

```java
package dev.interview.concurrency.m12.s12;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

// M12 §12: the invariant check a totals job runs in production. Every account's balance must equal the sum of its
// journal entries; a mismatch is reported with both numbers, never corrected silently. Run it when writers are
// quiet (after the batch, or against a snapshot): a check that races with the writers reports noise.
public final class Reconciler {

    public record Mismatch(String account, long expected, long actual) {

        public long difference() {
            return expected - actual;
        }
    }

    private Reconciler() {}

    public static List<Mismatch> check(Journal journal, Ledger ledger) {
        Map<String, Long> expected = journal.expectedBalances();
        return expected.entrySet().stream()
                .map(e -> new Mismatch(e.getKey(), e.getValue(), ledger.balance(e.getKey())))
                .filter(m -> m.difference() != 0)
                .sorted(Comparator.comparing(Mismatch::account))
                .toList();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/Reconciler.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/Reconciler.java)</sub>

In the lab, a journal entry recorded but never applied (the shape of a lost update) made the reconciler report exactly one mismatch, for `acct-2`, expected 345 and actual 300, a difference of 45 cents, and nothing for the account that matched [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java).

**The stress test, and what it asserts.** The approach: line up more threads than cores behind one barrier, have each post many one-cent postings to four accounts, then assert the invariant for the fixed ledger and only the permitted set for the broken one.

1. `THREADS` is twice the processor count, at least 4; each thread starts at a different account so that all four are hit from the first iteration.
2. `stress` uses `Threads.runConcurrently`, which releases every thread through one `CyclicBarrier` and fails the test if any thread is still alive after the bound.
3. The merging ledger must hold exactly 4,000 cents per account on a 4-CPU machine (in general, threads × 2,000 ÷ 4) and reconcile with no mismatch, in every one of 20 repetitions.
4. The check-then-act ledger may hold anything from 1 cent to the full amount per account; the test asserts that range and that the reconciler names exactly the accounts that came up short. It never asserts that a posting was lost.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java
// More threads than cores, so that the scheduler preempts threads in the middle of a posting, and every thread
// released by one barrier, so that they all post at the same time.
static final int THREADS = Math.max(4, 2 * Runtime.getRuntime().availableProcessors());
static final int POSTINGS_PER_THREAD = 2_000;
static final List<String> ACCOUNTS = List.of("acct-1", "acct-2", "acct-3", "acct-4");

@RepeatedTest(20)
@DisplayName("M12 §12 · a barrier-aligned stress run of the merging ledger always reconciles")
void mergingLedgerReconciles() throws InterruptedException {
    Journal journal = new Journal();
    Ledger ledger = new JournaledLedger(new MergingLedger(), journal);

    stress(ledger);

    long expectedPerAccount = (long) THREADS * POSTINGS_PER_THREAD / ACCOUNTS.size();
    assertThat(ledger.balances())
            .hasSize(ACCOUNTS.size())
            .allSatisfy((account, cents) -> assertThat(cents).isEqualTo(expectedPerAccount));
    assertThat(Reconciler.check(journal, ledger)).isEmpty();
}

@RepeatedTest(20)
@DisplayName(
        "M12 §12 · the check-then-act ledger stays within its permitted set, and reconciliation names any loss")
void checkThenActLedgerPermittedSet() throws InterruptedException {
    Journal journal = new Journal();
    Ledger ledger = new JournaledLedger(new CheckThenActLedger(), journal);

    stress(ledger);

    long expectedPerAccount = (long) THREADS * POSTINGS_PER_THREAD / ACCOUNTS.size();
    // Permitted: any balance from one posting up to all of them. Never asserted: that a posting is lost.
    assertThat(ledger.balances())
            .allSatisfy((account, cents) -> assertThat(cents).isBetween(1L, expectedPerAccount));
    List<Reconciler.Mismatch> mismatches = Reconciler.check(journal, ledger);
    assertThat(mismatches).allSatisfy(m -> {
        assertThat(m.expected()).isEqualTo(expectedPerAccount);
        assertThat(m.difference()).isPositive();
        assertThat(m.actual()).isEqualTo(ledger.balance(m.account()));
    });
    Set<String> shortAccounts = ledger.balances().entrySet().stream()
            .filter(e -> e.getValue() < expectedPerAccount)
            .map(Map.Entry::getKey)
            .collect(Collectors.toSet());
    assertThat(mismatches)
            .extracting(Reconciler.Mismatch::account)
            .containsExactlyInAnyOrderElementsOf(shortAccounts);
}

static void stress(Ledger ledger) throws InterruptedException {
    AtomicInteger nextThread = new AtomicInteger();
    Threads.runConcurrently(THREADS, () -> {
        int offset = nextThread.getAndIncrement();
        for (int i = 0; i < POSTINGS_PER_THREAD; i++) {
            ledger.post(new Posting(ACCOUNTS.get((i + offset) % ACCOUNTS.size()), 1));
        }
    });
}
```

**Choosing the evidence.** The criteria are what the symptom is and which kind of lock or state is involved.

| Symptom | First evidence | What it shows | Misses |
|---|---|---|---|
| Throughput flat as threads or cores grow, CPU far from busy | Thread dumps a few seconds apart ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) | the same lock, the same owner, dump after dump | short waits between dumps |
| Latency spikes, no obvious hot spot | JFR `jdk.JavaMonitorEnter`, `jdk.JavaMonitorWait`, `jdk.ThreadPark` | every wait at least the threshold long, with stacks and the monitor's previous owner | waits under the threshold (20 ms in `default.jfc`, 10 ms in `profile.jfc`) |
| A gauge or alert on lock contention, in process | `ThreadMXBean` with contention monitoring enabled | blocked and waited counts and milliseconds per platform thread, the lock and its owner | virtual threads; times while monitoring is off (`-1`) |
| Wrong totals, no exception | Reconciliation against an independent journal | which account, how much, and when it broke | which threads interleaved (the ordered log says) |
| A suspected race to confirm before release | Barrier-aligned stress test with more threads than cores | the invariant of the fixed code over many runs | proof that the race is gone; memory-model outcomes (jcstress) |

Bases: [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html), [Doc: Java 25 API, ThreadInfo](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadInfo.html), [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc), [Src: JDK 25, profile.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/profile.jfc), [Lab: ThreadContentionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/ThreadContentionTest.java), [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java). [Q12.30](#q12-30) works the month-end incident from the interviewer's side.

### Failure modes and operations

- **Watching only `BLOCKED` threads.** A dashboard of blocked time, or a dump search for `BLOCKED`, sees only `synchronized`; a service built on `ReentrantLock`, semaphores and blocking queues shows zero contention while its threads queue in `park` [Lab: ThreadContentionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/ThreadContentionTest.java). Observability: waited counts and times next to blocked ones, `jdk.ThreadPark` next to `jdk.JavaMonitorEnter`, and the blocker named on each parked thread. Fix: graph both, and filter out threads whose waiting is by design (idle pool workers).
- **Contention monitoring toggled at runtime.** Turning it on again resets every thread's accumulated times, so a tool that enables it on each scrape reports near-zero numbers forever; while it is off, times read `-1` and a naive average goes negative [Doc: Java 25 API, ThreadInfo](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadInfo.html). Fix: enable it once at start-up (as `ContentionSampler.enable` does, only if off), and compare deltas between snapshots, never absolute values.
- **The JFR threshold hiding many short waits.** With the default 20 ms threshold, a lock that adds 5 ms to every request writes no event at all, and the recording "proves" there is no contention [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc). Fix: a short recording with a lower threshold for the lock events (single settings such as `jdk.JavaMonitorEnter#threshold=…`, [10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)), and the `ThreadMXBean` deltas, which have no threshold.
- **Virtual threads missing from the numbers.** `ThreadMXBean` does not cover virtual threads, so a service that moved its request handling to them loses its in-process contention metrics without any error [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html). Fix: JFR events and the virtual-thread dump format ([14](14-concurrency-virtual-threads.md)).
- **A reconciliation that races with the writers.** A check that reads balances while postings are still being applied sees journal entries whose ledger update has not run yet, and raises false alarms; teams then learn to ignore it [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java). Fix: run it when writers are quiet (after the batch, against a snapshot, or up to a journal sequence number the ledger has confirmed), and alert on a mismatch that persists.
- **A stress test sized for the developer's laptop.** A test with as many threads as the CI runner has cores, or with a few iterations, gives the scheduler little reason to interleave, and a broken implementation passes for months; then the test is trusted as proof [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java). Fix: size threads from `availableProcessors()` (more than the cores), release them through a barrier, run many iterations on few keys, repeat the test, and keep the reconciliation in production anyway.
- **"Fixed" by a log line.** Adding a `System.out.println` inside the racy method adds a monitor and changes the timing, so the race may stop showing up in tests while the bug stays [Src: JDK 25, java.io.PrintStream](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/io/PrintStream.java). Observability: the bug returns when the log level changes. Fix: find the compound action and make it one atomic action.

> [!IMPORTANT]
> **Production scenario: the fraud-score cache that made checkout slow, and the dashboard that said nothing.** *As the interviewer frames it:* "We added an in-memory cache of fraud scores to checkout, guarded by a `ReentrantLock`. p99 latency went from 120 ms to 900 ms at peak, CPU stayed at 30%, and our lock-contention dashboard, built on blocked time from JMX, stayed flat at zero. A JFR recording with the default settings showed almost no `JavaMonitorEnter` events. Where is the time going, and why did our tools miss it?"
> **Reasoning.** Idle CPU with rising latency means threads are waiting, and the dashboard's zero is the first clue: blocked time counts only waits for a monitor, and a thread waiting for a `ReentrantLock` is `WAITING`, counted as waited, never as blocked [Lab: ThreadContentionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/ThreadContentionTest.java) [Doc: Java 25 API, ThreadInfo](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadInfo.html). The JFR recording missed it for the same reason: explicit locks park, so their waits are `jdk.ThreadPark` events, not `jdk.JavaMonitorEnter` ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)), and both are recorded only above the 20 ms threshold of `default.jfc` [Src: JDK 25, default.jfc](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jfr/share/conf/jfr/default.jfc). Evidence: in the same recording, `jdk.ThreadPark` events from request threads with the cache's lock as the parked-on object; in `ThreadMXBean` snapshots taken a minute apart, request threads gaining waited time, each one's `getLockName()` reading `java.util.concurrent.locks.ReentrantLock$NonfairSync@…` and `getLockOwnerName()` naming one request thread at a time [Lab: ThreadContentionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/ThreadContentionTest.java); and the owner's stack inside the fraud service's HTTP client, because a cache miss called the fraud service while holding the lock. One lock held across a remote call made every checkout wait for every other customer's cache miss. Fix: never hold the lock during the remote call; compute per key, so that only callers of the same key wait for one load, and publish the loaded value with one atomic action (a map of per-key futures, [Ex12.3](#ex12-3)); and bound the remote call with a timeout ([42](42-resilience-patterns.md)). Prevention: graph waited time and `jdk.ThreadPark` next to blocked time and `JavaMonitorEnter`; review every critical section for I/O; and add a load test whose cache starts cold.

> [!NOTE]
> **Version notes.** Java 5: `ThreadMXBean` and `ThreadInfo`, with contention monitoring and the blocked and waited counts and times (`@since 1.5`) [Src: JDK 25, java.lang.management.ThreadMXBean](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.management/share/classes/java/lang/management/ThreadMXBean.java). Java 6: `ThreadInfo.getLockInfo()`, locked monitors and `getLockedSynchronizers()`, which made `java.util.concurrent` locks visible to monitoring (`@since 1.6`) [Src: JDK 25, java.lang.management.ThreadInfo](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.management/share/classes/java/lang/management/ThreadInfo.java). Java 11: JDK Flight Recorder in OpenJDK, with the lock events above ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)) [Doc: JEP 328](https://openjdk.org/jeps/328). Java 21: virtual threads, which `ThreadMXBean` does not cover ([14](14-concurrency-virtual-threads.md)) [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html). Java 25 (default): unchanged in these APIs.

### Best practices and anti-patterns

- **Build the invariant check before the bug**, because a race leaves no trace when it happens and the reconciliation is the only evidence it ever existed [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java).
- **Keep the journal independent of the code it checks**, written through its own thread-safe path, because a journal updated by the same compound action loses the same postings and always agrees with the ledger.
- **Record a sequence number and the thread name with each event that changes shared state**, because when the invariant fails, the order of the events and who wrote them is what tells a race from a bad input.
- **Graph waited time and `jdk.ThreadPark` next to blocked time and `jdk.JavaMonitorEnter`**, because explicit locks, semaphores and queues park, and blocked numbers never see them [Lab: ThreadContentionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/ThreadContentionTest.java).
- **Enable contention monitoring once and work with deltas**, because re-enabling resets the accumulated times and absolute values mix the whole life of the thread into one number [Doc: Java 25 API, ThreadInfo](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadInfo.html).
- **Take several thread dumps a few seconds apart, not one**, because one dump cannot tell a lock held for a microsecond from one held for a minute ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).
- **Look at the lock owner's stack first**, because the waiting threads only show that there is a queue; the owner shows why it is long.
- **Fix a hot lock in order: shorter critical section, split or striped lock, atomic or concurrent class, no sharing**, because each step is cheaper and less risky than the next, and the first one is often enough.
- **Write concurrency tests as invariants over barrier-aligned, repeated runs, with more threads than cores and bounded joins**, because that maximizes overlap without making the test flaky or able to hang the build (STYLE-GUIDE §7.5) [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java).
- **Never assert that a race happens**, because it may not on the CI machine, and the test becomes flaky; assert the permitted set for the broken version and the invariant for the fixed one.
- **Security:** journals and audit logs used for reconciliation carry account identifiers and amounts, and thread dumps and `ThreadInfo` snapshots carry stack traces and thread names; restrict who can read them, keep personal data out of thread names and log lines ([44](44-observability-logging-metrics-slos.md)), and never expose the JMX port or a thread-dump endpoint without authentication, because a dump shows the code paths and sometimes the data an attacker would need.

### Misconceptions and traps

- **"No `BLOCKED` threads means no lock contention."** Correction: only threads waiting for a monitor are `BLOCKED`; threads waiting for a `ReentrantLock`, a semaphore or a queue are `WAITING` or `TIMED_WAITING`, and their waits are counted as waited time [Lab: ThreadContentionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/ThreadContentionTest.java) [Doc: Java 25 API, ThreadInfo](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadInfo.html). Why it exists: most tutorials show contention with `synchronized`, and the `BLOCKED` state's name sounds general.
- **"The test passed 10,000 times, so there is no race."** Correction: a passing run shows only that the interleavings it got were harmless; correctness comes from the program being correctly synchronized in the JLS sense, which a reviewer establishes by reading the code [Doc: JLS §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Why it exists: for sequential code, a deterministic test that passes once passes always.
- **"Using `ConcurrentHashMap` makes the code thread-safe."** Correction: each call is atomic, a sequence of calls is not; `get` then `put` lost postings in every one of 60 stress runs in the lab, while `merge` lost none [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java). Why it exists: "thread-safe class" is read as "thread-safe code that uses the class".
- **"A race would throw `ConcurrentModificationException`."** Correction: that exception comes from fail-fast iterators, "on a best-effort basis", and the Javadoc warns that "it would be wrong to write a program that depended on this exception for its correctness"; a lost update throws nothing [Src: JDK 25, java.util.HashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/HashMap.java). Why it exists: it is the one concurrency-sounding exception most developers have seen.
- **"Adding a log line fixed it, so the bug was in the timing."** Correction: the log call changed the timing and, through `PrintStream`'s monitor, added synchronization; the compound action is still there and returns when the log line goes [Src: JDK 25, java.io.PrintStream](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/io/PrintStream.java). Why it exists: the symptom disappears, which feels like a fix.
- **"Contention monitoring is always on, and its numbers cover the whole JVM."** Correction: it is disabled by default (times read `-1`), and the bean covers platform threads only, not virtual threads [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html) [Lab: ThreadContentionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/ThreadContentionTest.java). Why it exists: the counts are always kept, so the API looks fully populated until someone reads the times.

Drilled in [Q12.30](#q12-30) (finding the month-end race), with [Q11.12](11-concurrency-threads-and-jmm.md#q11-12) for the lost-update arithmetic and [Q11.29](11-concurrency-threads-and-jmm.md#q11-29) for the hot lock and Amdahl's Law.
<!-- /TASK: SEC-M12-12 -->

## Summary
<!-- TASK: CLOSE-M12 -->
<!-- /TASK: CLOSE-M12 -->

## Question bank

<!-- TASK: QB-M12-01 -->
<a id="q12-01"></a>
### Q12.01 · Difference · `ReentrantLock` vs `synchronized`: what the explicit lock adds, what it costs, and which to choose
<!-- ledger: data-storage-md-01-12 -->

An interviewer asks: "Both `synchronized` and `ReentrantLock` give you mutual exclusion. What can `ReentrantLock` do that the keyword cannot, what does it cost you, and which one do you reach for in new code on Java 25?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Both are reentrant, exclusive and give the same memory guarantee: an unlock happens-before the next lock of the same lock. `ReentrantLock` adds what an object with methods can offer: `tryLock()` and `tryLock(timeout)` to give up, `lockInterruptibly()` to be called off, an optional fair ordering, several `Condition`s per lock, locking that is not tied to one block, and inspection (owner, hold count, queue length). It costs the automatic release: only an `unlock()` in `finally` frees it, and a path that skips it leaves the lock held for good, even after the owner thread has ended. Choose `synchronized` by default, and `ReentrantLock` when the code needs one of its features. The old virtual-thread reason (pinning) is gone since Java 24.

**Full explanation.** The two locks share their core. A monitor can be locked "multiple times; each unlock reverses the effect of one lock operation" [Doc: JLS 25 §17.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.1), and `ReentrantLock` counts holds the same way [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java). Every `Lock` must "enforce the same memory synchronization semantics as provided by the built-in monitor lock" [Doc: Java 25 API, Lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Lock.html), so code that is correct with one is correct with the other as far as visibility goes [Lab: GuardedCounterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/GuardedCounterTest.java).

What the explicit lock adds, each checked in [§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)'s lab:

1. **Giving up.** `tryLock()` returns `false` at once and `tryLock(100, MILLISECONDS)` after the time; a thread waiting to enter a monitor has no such exit [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java). This is what lets a cache serve a stale value instead of queuing behind a slow refresh [Lab: PriceListCacheTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/PriceListCacheTest.java).
2. **Being called off.** A thread in `lockInterruptibly()` leaves with `InterruptedException` when interrupted; a thread in `lock()`, like one `BLOCKED` on a monitor, keeps waiting [Lab: LockInterruptionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/LockInterruptionTest.java).
3. **Fair ordering**, optional: `new ReentrantLock(true)` grants waiters in arrival order [Lab: FairnessTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/FairnessTest.java) ([Q12.04](#q12-04)).
4. **Several wait queues.** One monitor has one wait set; a lock has any number of `Condition`s ([Q12.05](#q12-05)).
5. **Any scope, any order.** The `Lock` Javadoc: a monitor "forces all lock acquisition and release to occur in a block-structured way", while a `Lock` can be acquired and released "in different scopes" [Doc: Java 25 API, Lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Lock.html), which hand-over-hand traversal of a linked structure needs.
6. **Inspection**: `isLocked`, `getHoldCount`, `getQueueLength`, and a `toString()` that names the owner, for gauges and tests rather than control flow [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html).

What it costs, and therefore what `synchronized` still does better:

- **It cannot be left locked.** The JVM releases a monitor when its block ends, normally or by an exception. "The absence of block-structured locking removes the automatic release of locks" [Doc: Java 25 API, Lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Lock.html): in the lab, a thread that took a `ReentrantLock` and returned left it locked after the thread had terminated [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java). [Q12.03](#q12-03) shows three ways to get the release wrong.
- **It is shorter.** One keyword instead of a field, `lock()`, `try`, `finally` and `unlock()`, so there is less to review.
- **Tools see it as a lock without help.** A thread waiting for a monitor is `BLOCKED` on the object; a thread waiting for a `ReentrantLock` is parked, `WAITING`, with the lock's `Sync` as its blocker [Lab: LockObservabilityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/LockObservabilityTest.java), and JFR records it as `jdk.ThreadPark` instead of `jdk.JavaMonitorEnter` ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)), so a dashboard that counts `BLOCKED` threads misses explicit-lock contention. In a thread dump the monitor owner shows `- locked <0x…>` in its own stack, while the `ReentrantLock` owner appears only under "Locked ownable synchronizers", which `Thread.print` prints only with `-l` ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).

Speed is not a criterion. Uncontended, HotSpot 25 takes a monitor with one CAS on the object header ([11 §6](11-concurrency-threads-and-jmm.md#6-synchronized-monitors-intrinsic-locks-and-reentrancy)) and a `ReentrantLock` with one CAS on its state field [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java); under contention both make threads wait, and only a measurement of the real workload says which is faster. Nor, on Java 25, is the virtual-thread argument. In Java 21 to 23 a virtual thread blocked inside `synchronized` pinned its carrier, and JEP 444 advised moving such code to `ReentrantLock` [Doc: JEP 444](https://openjdk.org/jeps/444); since Java 24 virtual threads that block in `synchronized` "release their underlying platform threads" [Doc: JEP 491](https://openjdk.org/jeps/491) ([14](14-concurrency-virtual-threads.md) covers what still pins). The decision rule is therefore about features: `synchronized` unless the code needs a timeout, interruptible waiting, fairness, several conditions or non-block-structured locking.

**Follow-ups an interviewer will ask.**
- *Then is `ReentrantLock` faster?* There is no general answer: both take one CAS when uncontended, and under contention both queue threads, so the answer is a measurement of your workload ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)). Contention itself is the cost to remove ([§7](#7-contention-longadder-striping-and-false-sharing-contended), [Q11.29](11-concurrency-threads-and-jmm.md#q11-29)).
- *You switched a slow `synchronized` method to `ReentrantLock` and nothing improved. Why?* Because it uses `lock()`, which waits exactly as long as monitor entry and ignores interrupts [Lab: LockInterruptionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/LockInterruptionTest.java). Only a timed or interruptible acquire, with a plan for when it fails, changes the behavior [Lab: PriceListCacheTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/PriceListCacheTest.java).
- *Can you write `synchronized (lock)` on a `ReentrantLock` field?* It compiles and takes the object's monitor, which has no relationship with the lock's own methods, so it excludes nothing against code that calls `lock.lock()`; the Javadoc recommends never doing it [Doc: Java 25 API, Lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Lock.html).
- *Does either lock work across two instances of the service?* No. Both live in one JVM; a "one at a time" rule across a cluster needs a distributed lock ([27](27-redis.md)) or a database lock ([24](24-jpa-performance-and-locking.md)).

**Trap to avoid.** Saying "`ReentrantLock` is reentrant and `synchronized` is not": both are reentrant [Doc: JLS 25 §17.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.1). The name describes a property the keyword already had. The difference is in giving up, interruption, fairness, conditions and scope, and in who releases the lock.

</details>

<a id="q12-02"></a>
### Q12.02 · Output · `tryLock()` by the owner, by another thread while it is held, and `getHoldCount()` after nested locks: what does it print?

This `main` runs in a fresh JVM. What does it print, line by line?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_02.java
    public static void main(String[] args) throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();

        lock.lock();
        System.out.println("owner tryLock(): " + lock.tryLock());
        System.out.println("owner hold count: " + lock.getHoldCount());

        Thread other = new Thread(
                () -> {
                    System.out.println("other tryLock(): " + lock.tryLock());
                    System.out.println("other hold count: " + lock.getHoldCount());
                },
                "other");
        other.start();
        other.join();

        lock.unlock();
        System.out.println("after one unlock(): locked=" + lock.isLocked() + ", hold count " + lock.getHoldCount());
        lock.unlock();
        System.out.println("after two unlock(): locked=" + lock.isLocked() + ", hold count " + lock.getHoldCount());

        try {
            lock.unlock();
        } catch (IllegalMonitorStateException e) {
            System.out.println("third unlock(): " + e);
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It prints these seven lines, and the JVM exits with status 0:

```text
owner tryLock(): true
owner hold count: 2
other tryLock(): false
other hold count: 0
after one unlock(): locked=true, hold count 1
after two unlock(): locked=false, hold count 0
third unlock(): java.lang.IllegalMonitorStateException
```

The owner's `tryLock()` re-enters and raises the hold count to 2, so the lock stays held until a second `unlock()`; another thread's `tryLock()` fails at once and holds nothing. A third `unlock()` finds a thread that does not own the lock and throws.

**Full explanation.** The lab runs this exact `main` in a child JVM and asserts the seven lines and the exit status [Lab: Q12OutputsTest.q12_02](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java). Line by line:

1. `main` holds the lock, so its `tryLock()` is a re-entry: "If the current thread already holds this lock then the hold count is incremented by one and the method returns `true`" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html).
2. `getHoldCount()` counts "each lock action that is not matched by an unlock action" of the *current* thread: one `lock()` plus one `tryLock()` is 2 [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html).
3. On `other`, "if the lock is held by another thread then this method will return immediately with the value `false`" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). It neither waits nor queues ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)'s flowchart).
4. `getHoldCount()` returns "zero if this lock is not held by the current thread": it is a per-thread question, not "how many holds does the lock have" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). `other.join()` makes lines 3 and 4 come before line 5.
5. One `unlock()` subtracts one hold. The lock becomes free only when the state, which is the hold count, returns to 0 [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java) (`tryRelease`), so `isLocked()` is still `true`.
6. The second `unlock()` brings the state to 0, clears the owner and frees the lock.
7. `tryRelease` begins with `if (getExclusiveOwnerThread() != Thread.currentThread()) throw new IllegalMonitorStateException();`: no owner is not this thread, so it throws, with no message, and `toString()` prints only the class name [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java).

The practical rule behind lines 2 and 5: every acquire that returns `true`, including a re-entering `tryLock()`, needs its own `unlock()`.

**Follow-ups an interviewer will ask.**
- *What if `other` called `lock()` instead of `tryLock()`?* The program would hang: `main` holds the lock while it waits in `other.join()`, and `other` waits for the lock without a timeout. Neither is in a lock cycle that `ThreadMXBean.findDeadlockedThreads()` reports, because it finds threads "waiting to acquire object monitors or ownable synchronizers" [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html), and `main` is waiting for a thread to end, not acquiring anything. With `tryLock(1, SECONDS)`, `other` would print `false` after about a second and the program would finish.
- *Why does `getHoldCount()` exist if code should not branch on it?* The Javadoc says it is "typically only used for testing and debugging purposes", for example `assert lock.getHoldCount() == 0;` at the top of a method that must not be entered with the lock held [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). `isHeldByCurrentThread()` serves the same purpose for "do I hold it at all".
- *How does the owner's re-entry differ on a fair lock?* It does not: the fair `tryAcquire` checks for queued predecessors only when the lock is free, and a held lock owned by the caller is a re-entry in both modes [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java) (`FairSync`, `Sync.tryLock`).

**Trap to avoid.** Answering `false` for the owner's `tryLock()` ("the lock is already taken"), or `locked=false` after the first `unlock()`. The owner re-enters, and each successful acquire is one hold to release.

</details>

<a id="q12-03"></a>
### Q12.03 · Bug hunt · `lock()` inside `try`, an early `return` that skips `unlock()`, and `unlock()` from the wrong thread

A reviewer finds these three classes in a booking service. `SeatReservations` is a singleton called by request threads; `AuditTrail.append` is called by request threads that may be cancelled (interrupted) when the client goes away; `ExportJob.start` is called by an admin endpoint and must let only one export run at a time. All three "use the `ReentrantLock` idiom". Find the bugs, say what each does in production, and fix them.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_03.java
    // Under review (1 of 3): a singleton called by request threads.
    public static final class SeatReservations {
        private final ReentrantLock lock = new ReentrantLock();
        private int free;

        public SeatReservations(int free) {
            this.free = free;
        }

        public boolean reserve(int seats) {
            lock.lock();
            if (seats > free) {
                return false;
            }
            free -= seats;
            lock.unlock();
            return true;
        }
    }

    // Under review (2 of 3): called by request threads that are interrupted when their client goes away.
    public static final class AuditTrail {
        private final ReentrantLock lock = new ReentrantLock();
        private final List<String> entries = new ArrayList<>();

        public void append(String entry) throws InterruptedException {
            try {
                lock.lockInterruptibly();
                entries.add(entry);
            } finally {
                lock.unlock();
            }
        }

        public int size() {
            lock.lock();
            try {
                return entries.size();
            } finally {
                lock.unlock();
            }
        }
    }

    // Under review (3 of 3): called by an admin endpoint; only one export may run at a time.
    public static final class ExportJob {
        private final ReentrantLock lock = new ReentrantLock();

        public CompletableFuture<Void> start(Runnable work, Executor executor) {
            lock.lock();
            return CompletableFuture.runAsync(work, executor).whenComplete((ignored, failure) -> lock.unlock());
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `SeatReservations.reserve` returns `false` while holding the lock, so the first request that asks for too many seats leaves the lock held and every later caller parks forever. `AuditTrail.append` acquires inside the `try`: when `lockInterruptibly()` throws, the `finally` calls `unlock()` on a lock this thread does not hold, and the resulting `IllegalMonitorStateException` replaces the `InterruptedException`, losing both the cause and the cancellation. `ExportJob.start` locks on the caller's thread and unlocks on whichever pool thread completes the work, which throws `IllegalMonitorStateException` and leaves the lock owned by the caller. Fixes: `lock()` immediately before `try` and `unlock()` first in `finally`, and a `Semaphore` for a permit that another thread releases.

**Full explanation.** Each bug is demonstrated by a test in the lab [Lab: Q12OutputsTest.q12_03](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java) (the `q12_03_…` tests).

1. **The early return.** `reserve(5)` with 2 seats free returns `false` and never reaches `unlock()`. In the lab the lock is then still locked, the caller's hold count is 1 and another thread's `tryLock()` returns `false`. Nothing throws, nothing is logged. A `ReentrantLock` is released only by `unlock()`, never because a method returned or a thread ended [Lab: ReentrantLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/ReentrantLockBasicsTest.java), and the request thread goes back to its pool still owning it. From then on every `reserve` parks in `lock()`, and so does every request that calls it, until the pool is full. The same happens if anything between `lock()` and `unlock()` throws, because there is no `finally` at all. In a thread dump this looks like many threads "parking to wait for" one `ReentrantLock$NonfairSync`, whose owner under "Locked ownable synchronizers" (with `-l`) is an idle pool thread ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized), failure modes).
2. **The acquire inside `try`.** On an interrupted thread `lockInterruptibly()` throws `InterruptedException` before it tries the lock: the JDK 25 code is `if (Thread.interrupted()) throw new InterruptedException();`, which also clears the interrupt status [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java). Control goes to the `finally`, `unlock()` finds a thread that is not the owner and throws `IllegalMonitorStateException` [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java) (`tryRelease`), and "if the `finally` block completes abruptly for reason S, then the `try` statement completes abruptly for reason S (and reason R is discarded)" [Doc: JLS 25 §14.20.2](https://docs.oracle.com/javase/specs/jls/se25/html/jls-14.html#jls-14.20.2). In the lab the caller receives exactly an `IllegalMonitorStateException` with no cause, and the thread's interrupt status is `false`: the cancellation is gone, and the log shows a locking error instead of "request cancelled". The same shape hurts with a timed `tryLock` that times out, and with any custom `Lock` whose `lock()` can throw; this is why the `Lock` Javadoc places `lock()` "as the last statement before the try block" [Doc: Java 25 API, Lock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Lock.html).
3. **The release on another thread.** `lock()` runs on the admin request thread. The action of a non-async method such as `whenComplete` "may be performed by the thread that completes the current CompletableFuture, or by any other caller of a completion method" [Doc: Java 25 API, CompletableFuture](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CompletableFuture.html), here the pool thread that ran `work`, and `unlock()` there throws `IllegalMonitorStateException`, because a `ReentrantLock` is owned by "the thread last successfully locking" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). `CompletionStage.whenComplete` says that "if this stage completed normally but the supplied action throws an exception, then the returned stage completes exceptionally with the supplied action's exception" [Doc: Java 25 API, CompletionStage](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CompletionStage.html). In the lab, `join()` throws a `CompletionException` caused by `IllegalMonitorStateException`, the admin thread still holds the lock, and another thread's `tryLock()` fails. So an export that succeeded reports failure, and the next `start()` from a different request thread parks forever; a second `start()` from the *same* thread would re-enter and start a second export. (If `work` had already finished when `whenComplete` was attached, the action would run on the caller and the unlock would succeed, so the bug depends on timing; the test holds the work on a latch to make the bad case certain.)

The fix: in the first two classes, the idiom of [§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized), with the early return inside the `try`. For the export, the rule "one at a time" spans two threads, so it needs a primitive without an owner. A `Semaphore` has "no notion of ownership", and "there is no requirement that a thread that releases a permit must have acquired that permit" [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html); `tryAcquire()` also turns "an export is already running" into an immediate answer instead of a parked admin request. `runAsync` itself can throw (an executor that rejects the task throws from `execute`, which `runAsync` calls directly [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java) (`asyncRunStage`)), so that path releases the permit too.

**Code.**

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_03.java
    // Fix 1: lock() as the last statement before try, unlock() as the first statement of finally.
    public static final class FixedSeatReservations {
        private final ReentrantLock lock = new ReentrantLock();
        private int free;

        public FixedSeatReservations(int free) {
            this.free = free;
        }

        public boolean reserve(int seats) {
            lock.lock();
            try {
                if (seats > free) {
                    return false;
                }
                free -= seats;
                return true;
            } finally {
                lock.unlock();
            }
        }
    }

    // Fix 2: a failed acquire throws before the try, so the InterruptedException reaches the caller.
    public static final class FixedAuditTrail {
        private final ReentrantLock lock = new ReentrantLock();
        private final List<String> entries = new ArrayList<>();

        public void append(String entry) throws InterruptedException {
            lock.lockInterruptibly();
            try {
                entries.add(entry);
            } finally {
                lock.unlock();
            }
        }

        public int size() {
            lock.lock();
            try {
                return entries.size();
            } finally {
                lock.unlock();
            }
        }
    }

    // Fix 3: "one export at a time" across threads needs a permit, not an owned lock: any thread may release it.
    public static final class FixedExportJob {
        private final Semaphore running = new Semaphore(1);

        public CompletableFuture<Void> start(Runnable work, Executor executor) {
            if (!running.tryAcquire()) {
                return CompletableFuture.failedFuture(new IllegalStateException("an export is already running"));
            }
            try {
                return CompletableFuture.runAsync(work, executor).whenComplete((ignored, failure) -> running.release());
            } catch (RuntimeException e) { // for example RejectedExecutionException from the executor
                running.release();
                throw e;
            }
        }
    }
```

In the lab, the fixed reservation releases the lock on the early return, the fixed audit trail lets `InterruptedException` reach the caller, and the fixed export refuses a second start while the first runs and accepts one after the pool thread released the permit [Lab: Q12OutputsTest.q12_03](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java).

**Follow-ups an interviewer will ask.**
- *`lock()` on a `ReentrantLock` almost never throws. Is `lock()` inside `try` harmless then?* Rarely harmful with that one method (it throws only an `Error` past 2,147,483,647 holds [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html)), but code changes: the day someone switches to `lockInterruptibly()` or a timed `tryLock`, or swaps in another `Lock`, the bug of `AuditTrail` appears. Keep the shape that is correct for every acquire.
- *After fixing `AuditTrail`, what should its caller do with the `InterruptedException`?* Propagate it, or restore the status with `Thread.currentThread().interrupt()` before returning, because the throw cleared it; in the lab the fixed version leaves the status `false` after throwing [Lab: Q12OutputsTest.q12_03](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java) ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)).
- *How do you recover a service whose lock leaked as in bug 1?* In-process, nothing safe: only the owner may `unlock()`, and the owner is a pool thread doing other work. Restart, then fix the code. That is the strongest argument for `synchronized` when no feature of `ReentrantLock` is needed: a monitor cannot leak this way ([Q12.01](#q12-01)).

**Trap to avoid.** Fixing only the visible symptom: adding `unlock()` before the early `return` keeps the method one exception away from the same leak, and catching `IllegalMonitorStateException` in `ExportJob` hides a lock that is still held. Put every release in `finally`, and do not use an owned lock for work that ends on another thread.

</details>

<a id="q12-04"></a>
### Q12.04 · Concept · Fair vs non-fair locks: barging, throughput, and why the untimed `tryLock()` ignores fairness

An interviewer asks: "`new ReentrantLock(true)` makes a fair lock. What does fair mean exactly, what is barging, why is non-fair the default, and what does `tryLock()` do on a fair lock?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A fair lock grants the lock to the longest-waiting thread. A non-fair lock, the default, lets a thread that has just arrived take a free lock before the queued thread that was just woken: that is barging. Threads already in the queue still come off it in order. Barging keeps the lock busy instead of idle while a woken thread is scheduled, so non-fair locks have higher throughput; fair locks are "often much slower" under contention but guarantee no starvation. The untimed `tryLock()` always barges, even on a fair lock; `tryLock(0, TimeUnit.SECONDS)` honors fairness.

**Full explanation.** The Javadoc defines both modes: "under contention, locks favor granting access to the longest-waiting thread. Otherwise this lock does not guarantee any particular access order", and fair locks "may display lower overall throughput (i.e., are slower; often much slower) than those using the default setting, but have smaller variances in times to obtain locks and guarantee lack of starvation" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html).

The mechanism is one check in the source. The non-fair `NonfairSync.initialTryLock()` starts with an unconditional CAS of the state from 0 to 1 ("first attempt is unguarded"), while `FairSync` takes a free lock only if `!hasQueuedThreads()`, and its `tryAcquire` only if `!hasQueuedPredecessors()` [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java). When the owner unlocks, AQS unparks the first queued thread ([Q12.06](#q12-06)), and that thread must be scheduled onto a CPU before it can retry. On a non-fair lock, a running thread that calls `lock()` in that window gets the lock at once, does its work and often releases it before the woken thread is even running: the lock was never idle. AQS describes the barging default as the strategy with the highest throughput, "not guaranteed to be fair or starvation-free", and states that "earlier queued threads are allowed to recontend before later queued threads" [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java). So "non-fair" means newcomers can cut in, not that the queue is shuffled. A woken head that loses to a newcomer retries a bounded number of times and parks again; that is where a non-fair lock's waiting thread can be overtaken repeatedly.

The fair lock pays the scheduling delay on every hand-off under contention, which is the "often much slower". In return the waiting time is bounded by the queue in front of you. In the lab, three threads queued one after another on a fair lock acquired it in arrival order in every one of 10 repetitions [Lab: FairnessTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/FairnessTest.java).

The untimed `tryLock()` is the exception: it "*will* immediately acquire the lock if it is available, whether or not other threads are currently waiting for the lock. This 'barging' behavior can be useful in certain circumstances, even though it breaks fairness. If you want to honor the fairness setting for this lock, then use `tryLock(0, TimeUnit.SECONDS)`" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). `tryLock()` never queues, so it has no place in line to respect. The lab freezes the "lock free, waiter still queued" instant with a single virtual-thread carrier and shows a fair lock answering `tryLock(0, SECONDS)` with `false` and the untimed `tryLock()` with `true` [Lab: FairnessTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/FairnessTest.java); without that trick the window lasts microseconds, which is why the test removes the race rather than hoping to hit it ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)).

**Follow-ups an interviewer will ask.**
- *Does a fair lock make the threads run fairly?* No: "fairness of locks does not guarantee fairness of thread scheduling. Thus, one of many threads using a fair lock may obtain it multiple times in succession while other active threads are not progressing and not currently holding the lock" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). It orders the grant among threads that are waiting, nothing more.
- *When would you pick a fair lock?* When bounded waiting matters more than throughput, and you have seen starvation (a few threads waiting far longer than the rest) in a measurement, for example a lock that some threads take in a tight loop while others take it rarely. Otherwise keep the default ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized), best practices). The same fairness flag exists on `ReentrantReadWriteLock` ([§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads)) and `Semaphore` ([§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)).
- *Is `synchronized` fair?* It has no fairness setting, and [§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)'s comparison table lists its ordering as "no promise"; code that needs arrival order needs a fair `ReentrantLock`. Starvation and the convoys it trades against are [§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s subject.

**Trap to avoid.** Saying "non-fair means waiting threads get the lock in random order", or "fairness is a property of every method of the lock". Queued threads keep their order on both kinds of lock; non-fair lets newcomers barge, and `tryLock()` barges even on a fair lock.

</details>

<a id="q12-05"></a>
### Q12.05 · Difference · `Condition` `await`/`signal` vs `wait`/`notify`: several conditions per lock, timed waits, and why `await` still sits in a loop

An interviewer asks: "You know `wait`, `notify` and `notifyAll`. What does a `Condition` from `lock.newCondition()` give you on top of them, what stays the same, and does it remove the need for the `while` loop around the wait?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A `Condition` is a wait set that belongs to a `Lock`, and a lock can have as many as the code needs, so producers and consumers wait in different rooms and a `signal()` wakes only a thread that can use the change. What stays the same: you must hold the lock to wait or signal (`IllegalMonitorStateException` otherwise), `await` releases the lock and takes it back before returning, and the wait still sits in a `while` loop, because spurious wake-ups are permitted and a signalled thread must queue for the lock again, where another thread can get there first. Extras: `awaitNanos` returns the time left, `awaitUntil` takes a deadline, `awaitUninterruptibly` ignores interrupts, and a `ReentrantLock`'s conditions signal in FIFO order.

**Full explanation.** The guarded block with `wait`/`notify` is [Q11.17](11-concurrency-threads-and-jmm.md#q11-17)'s; this answer covers only what changes. "`Condition` factors out the `Object` monitor methods (`wait`, `notify` and `notifyAll`) into distinct objects to give the effect of having multiple wait-sets per object" [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html). The mapping is direct:

| Monitor | `Condition` of a `ReentrantLock` |
|---|---|
| `synchronized (m) { … }` | `lock.lock(); try { … } finally { lock.unlock(); }` |
| one wait set per monitor | `lock.newCondition()`, as many as needed |
| `m.wait()` / `m.wait(ms)` | `await()`, `awaitNanos(n)` (returns the time left), `await(t, unit)`, `awaitUntil(Date)`, `awaitUninterruptibly()` |
| `m.notify()` / `m.notifyAll()` | `signal()` / `signalAll()` on one condition |
| `IllegalMonitorStateException` without the monitor | the same without the lock |

The rows come from the `Condition` and `ReentrantLock` Javadoc [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html) [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html) (`newCondition`). In the lab, `await`, `signal` and `signalAll` without the lock each threw `IllegalMonitorStateException`; a thread that locked twice and awaited left the lock free for another thread and had its hold count of 2 back when `await` returned [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java).

What several conditions buy is precision. In a monitor, producers waiting for space and a consumer waiting for items share one wait set, so `notify()` may wake the wrong kind of thread and lose the wake-up, and the safe choice is `notifyAll()`, which wakes everybody to find nothing changed for most of them ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)'s audit batcher with 150 waiting producers). With one condition per kind of waiter, every waiter of a condition waits for the same predicate, and `signal()` becomes safe whenever one change enables at most one of them. In the lab, `signal()` on one of two conditions of a lock let its waiter finish while the other waiter stayed `WAITING` [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java), and the batcher built that way delivered every item exactly once in 20 of 20 repetitions [Lab: BatchCollectorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/BatchCollectorTest.java). `ArrayBlockingQueue` is exactly this pattern, one lock with `notEmpty` and `notFull` [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java).

The loop stays, for two reasons. First, "a 'spurious wakeup' is permitted to occur", so a `Condition` "should always be waited upon in a loop, testing the state predicate that is being waited for" [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html). Second, `signal()` does not hand over the lock: it moves the waiter from the condition queue to the lock's queue [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java) (`ConditionObject.signal`). In the lab, right after `signal()` the waiter was queued for the lock and `await` had not returned; it returned only after the signaller unlocked [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java). Between those moments, on a non-fair lock, a thread that never waited can barge in and consume the item the signal announced ([Q12.04](#q12-04)).

The timed form fits the loop better than `wait(ms)`: `awaitNanos` returns "an estimate of the number of nanoseconds remaining", so the loop re-waits with what is left and a wake-up that changed nothing does not restart the full timeout [Doc: Java 25 API, Condition](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/Condition.html); with `wait(ms)` the caller has to keep its own clock.

**Follow-ups an interviewer will ask.**
- *What happens to a thread interrupted in `await`?* It leaves the condition queue, waits for the lock like anyone else, and throws `InterruptedException` only once it holds the lock again, with the status cleared; in the lab `isHeldByCurrentThread()` was `true` inside the `catch` [Lab: ConditionBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ConditionBasicsTest.java). So the `catch` belongs inside the `try` whose `finally` unlocks. An interrupt that arrives after the signal makes `await` return normally with the status set, so the signal is not lost [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java).
- *A service hangs, every thread is `WAITING` on one `ConditionObject`, and `findDeadlockedThreads()` returns nothing. What is the bug?* A missing or misdirected signal: some path changed the state without signalling the condition its waiters use. A condition wait is not an acquire, so no deadlock detector sees it ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer), failure modes); a thread dump shows each waiter "parking to wait for" the `ConditionObject` ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).
- *Should application code write conditions at all?* Usually not: a `BlockingQueue`, `CountDownLatch` or `Semaphore` is the same pattern, tested, with timeouts and interruption already right ([§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer), [§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)). Write one when the predicate is your own, like the batcher's "a full batch, or the time is up".

**Trap to avoid.** Saying that a `Condition` makes the `while` loop unnecessary, or that `signal()` hands the lock to the waiter. Separate conditions remove the wrong *kind* of wake-up, not every unwanted one, and the signalled thread still has to win the lock.

</details>

<a id="q12-06"></a>
### Q12.06 · Concept · How explicit locks and synchronizers park threads: the `AbstractQueuedSynchronizer`, its state and its wait queue

An interviewer asks: "`ReentrantLock`, `Semaphore` and `CountDownLatch` look like three different tools. What do they have in common under the hood, how does a thread get queued and woken, and why does a thread dump show all their waiters as `WAITING` and never `BLOCKED`?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** All three are built on the `AbstractQueuedSynchronizer` (AQS): one atomic `int` state changed by compare-and-set, a FIFO queue of waiting threads, and `LockSupport.park`/`unpark` to put them to sleep and wake them. Each class only says what the state means and when an acquire may succeed: `ReentrantLock`'s state is the hold count (exclusive mode), `Semaphore`'s the permits left and `CountDownLatch`'s the count still to go (both shared mode). A thread that fails `tryAcquire` is added to the queue's tail and parked; a release that frees the synchronizer unparks the first queued thread, which retries. Parked threads are `WAITING` or `TIMED_WAITING`, with the synchronizer as their blocker; `BLOCKED` is reserved for monitors.

**Full explanation.** AQS "provides a framework for implementing blocking locks and related synchronizers (semaphores, events, etc) that rely on first-in-first-out (FIFO) wait queues", built on "a single atomic `int` value to represent state", read and written only through `getState`, `setState` and `compareAndSetState` [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html). A synchronizer uses it through a private nested subclass that overrides only `tryAcquire`, `tryRelease`, `tryAcquireShared`, `tryReleaseShared` and `isHeldExclusively`; "all other methods are declared `final`" and "carry out all queuing and blocking mechanics" [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html).

The acquire and release paths, as the Javadoc writes them: "`while (!tryAcquire(arg))` { enqueue thread if it is not already queued; possibly block current thread }" and "`if (tryRelease(arg))` unblock the first queued thread" [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html). The JDK 25 source adds the details interviews probe [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java):

1. **The queue** "is a variant of a 'CLH' (Craig, Landin, and Hagersten) lock queue": a linked list of nodes, one per waiting thread, appended with "a single atomic operation on 'tail'".
2. **Lazily created**: the queue is set up only "upon first contention", so an uncontended lock costs one CAS on the state and allocates nothing.
3. **Parking**: a queued thread calls `LockSupport.park(this)`, so it sleeps in the operating system and uses no CPU ([Q12.07](#q12-07) shows the permit underneath).
4. **Waking**: a release that makes `tryRelease` return `true` unparks the first queued thread, which retries `tryAcquire`. Because a newcomer may have barged in first ([Q12.04](#q12-04)), the woken head retries a growing number of times, "up to 256", before parking again; "except in this case, AQS locks do not spin".
5. **Shared mode**: when a shared acquire succeeds, "the next waiting thread (if one exists) must also determine whether it can acquire as well" [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html), so opening a latch releases its waiters one after another down the queue.

What `state` means is each class's choice. `ReentrantLock`'s `Sync` "uses AQS state to represent the number of holds on the lock" [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java), `Semaphore`'s `Sync` stores the permits [Src: JDK 25, java.util.concurrent.Semaphore](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Semaphore.java), `CountDownLatch`'s "uses AQS state to represent count" [Src: JDK 25, java.util.concurrent.CountDownLatch](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CountDownLatch.java), and in JDK 25 `ReentrantReadWriteLock` uses the `long` variant, `AbstractQueuedLongSynchronizer`, with write holds in the low 32 bits and read holds in the high 32 [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java) ([§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads)). Only exclusive mode supports conditions, through the nested `ConditionObject` ([Q12.05](#q12-05)). How small such a class is shows in [§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)'s `ReadyGate`, a one-shot gate in about twenty lines, the `BooleanLatch` of the AQS Javadoc with a timed wait: in the lab three threads waiting on it were `WAITING` with its `Sync` as blocker and one `open()` let all three through [Lab: ReadyGateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ReadyGateTest.java).

Why dumps show `WAITING`: the `Thread.State` Javadoc reserves `BLOCKED` for "a thread blocked waiting for a monitor lock", and lists `LockSupport.park` among the causes of `WAITING` [Doc: Java 25 API, Thread.State](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.State.html). AQS parks with itself as the blocker, so `LockSupport.getBlocker`, `ThreadMXBean` and a thread dump's "parking to wait for <0x…> (a java.util.concurrent.locks.ReentrantLock$NonfairSync)" line can still say what the thread waits for [Lab: LockObservabilityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/LockObservabilityTest.java). And AQS extends `AbstractOwnableSynchronizer`, whose owner field "enables monitoring and diagnostic tools to assist users in determining which threads hold locks" [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html): that is the "Locked ownable synchronizers" list of `Thread.print -l` ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).

**Follow-ups an interviewer will ask.**
- *How would you write your own synchronizer?* Prefer a JDK class first. If none fits, keep a private nested `Sync extends AbstractQueuedSynchronizer`, override only the `try…` methods for the mode you need (they "must be internally thread-safe, and should in general be short and not block"), and make the public methods forward to `acquire…`/`release…` [Doc: Java 25 API, AbstractQueuedSynchronizer](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/AbstractQueuedSynchronizer.html), exactly like `ReadyGate` [Lab: ReadyGateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/ReadyGateTest.java).
- *Where does barging come from in this design?* From the fact that a newcomer calls `tryAcquire` before it enqueues: a free state can be taken by a thread that never queued. A fair synchronizer makes `tryAcquire` fail when `hasQueuedPredecessors()` is `true` ([Q12.04](#q12-04)).
- *Did AQS always look like this?* No. The JDK 13 source tracked each node with a `waitStatus` (`SIGNAL`, `CONDITION`, `PROPAGATE`, `CANCELLED`); JDK 14 rewrote the queue with status bits and made untimed condition waits block through `ForkJoinPool.managedBlock` [Changed in Java 14: AQS queue nodes and condition waits rewritten] ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer), Version notes). Articles about `waitStatus` describe the old code; the contract did not change.

**Trap to avoid.** Calling AQS "a lock", or saying its waiters spin. It implements no locking interface, it is the framework the locks are built from, and its waiters are parked: bounded retries happen only for a woken head that lost to a barging thread.

</details>

<a id="q12-07"></a>
### Q12.07 · Output · `LockSupport`: `unpark` before `park`, two `unpark`s, and `park` on an interrupted thread: which calls return at once?

This class runs in a fresh JVM on HotSpot (JDK 25). `parksBriefly()` reports whether a one-minute `parkNanos` came back within 10 seconds. What does it print?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_07.java
    private static final long ONE_MINUTE = TimeUnit.MINUTES.toNanos(1);
    private static final long AT_ONCE = TimeUnit.SECONDS.toNanos(10);
    private static volatile boolean firstParkReturned;
    private static volatile boolean released;

    public static void main(String[] args) throws InterruptedException {
        Thread main = Thread.currentThread();

        LockSupport.unpark(main); // no park yet: the permit is stored
        System.out.println("unpark, then parkNanos(1 min) returns at once: " + parksBriefly());

        Thread worker = new Thread(Q12_07::twoUnparksThenTwoParks, "worker");
        worker.start();
        awaitParkedAfterFirstPark(worker);
        System.out.println("two unparks, then two parks: first returned=" + firstParkReturned + ", worker is now "
                + worker.getState());
        released = true;
        LockSupport.unpark(worker);
        worker.join();

        main.interrupt();
        System.out.println("interrupted, then parkNanos(1 min) returns at once: " + parksBriefly());
        System.out.println("interrupt status after park: " + main.isInterrupted());
        System.out.println("parkNanos(1 min) again returns at once: " + parksBriefly());
        System.out.println("Thread.interrupted(): " + Thread.interrupted() + ", then " + main.isInterrupted());
    }

    private static boolean parksBriefly() {
        long start = System.nanoTime();
        LockSupport.parkNanos(ONE_MINUTE);
        return System.nanoTime() - start < AT_ONCE;
    }

    private static void twoUnparksThenTwoParks() {
        Thread self = Thread.currentThread();
        LockSupport.unpark(self);
        LockSupport.unpark(self); // still one permit, not two
        LockSupport.park(); // consumes the permit and returns at once
        firstParkReturned = true;
        while (!released) {
            LockSupport.park(); // no permit left: parks until main unparks it
        }
    }

    private static void awaitParkedAfterFirstPark(Thread worker) throws InterruptedException {
        long deadline = System.nanoTime() + AT_ONCE;
        while (!(firstParkReturned && worker.getState() == Thread.State.WAITING)) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("worker did not park: " + worker.getState());
            }
            Thread.sleep(1);
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It prints these six lines, and the JVM exits with status 0:

```text
unpark, then parkNanos(1 min) returns at once: true
two unparks, then two parks: first returned=true, worker is now WAITING
interrupted, then parkNanos(1 min) returns at once: true
interrupt status after park: true
parkNanos(1 min) again returns at once: true
Thread.interrupted(): true, then false
```

Each thread has at most one permit: an `unpark` before the `park` is stored and consumed, a second `unpark` adds nothing, so the worker's second `park` waits. A `park` on an interrupted thread returns at once without throwing and without clearing the status, so it keeps returning at once until the status is cleared.

**Full explanation.** The lab runs this exact class in a child JVM and asserts the six lines and the exit status [Lab: Q12OutputsTest.q12_07](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java). The rule is in the Javadoc: "A call to `park` will return immediately if the permit is available, consuming it in the process; otherwise it *may* block. A call to `unpark` makes the permit available, if it was not already available. (Unlike with Semaphores though, permits do not accumulate. There is at most one.)" [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html). Line by line:

1. `unpark(main)` before any park sets the permit, and the `parkNanos` consumes it and returns at once. The permit is what makes `park`/`unpark` race-free: "races between one thread invoking `park` and another thread trying to `unpark` it will preserve liveness, due to the permit" [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html).
2. The worker unparks itself twice. In HotSpot the permit is an `int` that `unpark` *sets* to 1 and `park` swaps to 0 [Src: HotSpot jdk-25-ga, os_posix.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/posix/os_posix.cpp) (`Parker::park`, `Parker::unpark`), so the first `park` returns and the second finds no permit and parks. `main` waits until the flag says the first park returned and the worker's state is `WAITING`, prints, then releases it with a third `unpark`. The worker parks in a `while (!released)` loop, the form the Javadoc prescribes, so a spurious return just parks again and cannot change the line.
3. `main.interrupt()` then `parkNanos`: `park` returns when "some other thread interrupts the current thread", and in HotSpot it also returns at once when the interrupt is already pending, because `Parker::park` checks for it before waiting [Src: HotSpot jdk-25-ga, os_posix.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/os/posix/os_posix.cpp). The Javadoc allows `park` to return "for no reason" at any time, so this early return is HotSpot's behavior, observed here, not a guarantee of the API.
4. `park` "does *not* report which of these caused the method to return" [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html): no `InterruptedException`, and the status stays `true`.
5. So the next `park` returns at once again, and so would every one after it: in the lab this held three times in a row [Lab: LockSupportTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s02/LockSupportTest.java).
6. `Thread.interrupted()` returns `true` and clears the status; `isInterrupted()` then reads `false` ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)).

**Follow-ups an interviewer will ask.**
- *How is line 1 different from `notify()` before `wait()`?* A `notify` with no thread waiting does nothing, so a later `wait` sleeps until the next one ([11 §7](11-concurrency-threads-and-jmm.md#7-wait-notify-and-notifyall-guarded-blocks-and-spurious-wake-ups)); an `unpark` is remembered. That is why AQS can unpark a thread that has not quite parked yet without losing the wake-up ([Q12.06](#q12-06)).
- *A hand-written `while (!done) LockSupport.park(this);` loop burns 100% CPU after shutdown. Why?* Shutdown interrupted the thread, and lines 3 to 5 show what follows: every `park` returns at once while the status is set, so the loop spins. Check `Thread.interrupted()` in the loop and exit or restore the status, as the Javadoc's `FIFOMutex` example does ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer), failure modes). And `done` must be `volatile`: the Javadoc requires volatile or atomic variables "to control when to park or unpark" [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html).
- *Should application code call `LockSupport` at all?* No: its methods "are designed to be used as tools for creating higher-level synchronization utilities, and are not in themselves useful for most concurrency control applications" [Doc: Java 25 API, LockSupport](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/LockSupport.html). Use a lock, a condition or a synchronizer. When you do park, use the blocker forms (`park(this)`), which this example skips for brevity, so dumps can say what the thread waits for.

**Trap to avoid.** Expecting the second `park` after two `unpark`s to return (permits do not add up), or expecting `park` on an interrupted thread to throw `InterruptedException` like `sleep`. It returns silently and leaves the status set, which is exactly what makes a careless park loop spin.

</details>

<a id="q12-08"></a>
### Q12.08 · Difference · `ReentrantReadWriteLock` vs `StampedLock`: reentrancy, downgrade, writer starvation and optimistic reads
<!-- ledger: data-storage-md-01-12 -->

An interviewer asks: "A map is read thousands of times per second and changed a few times a minute. Someone suggests a `ReentrantReadWriteLock`, someone else a `StampedLock` with optimistic reads. Compare the two: what each allows, what each forbids, how they treat waiting writers, and when you would use neither."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Both let many readers in at once and a writer alone. `ReentrantReadWriteLock` is a pair of real `Lock`s: reentrant, owned by threads, with conditions on the write lock, downgrade (write → read) allowed and upgrade (read → write) impossible, and an optional fair mode. `StampedLock` is not a `Lock`: not reentrant, no owner, no conditions, no fairness, methods take and return `long` stamps; it can convert a sole reader to a writer, and it adds the optimistic read, which takes no lock, reads, then `validate`s that no writer came by. Use a read-write lock for long reads of data changed in place, `StampedLock` inside a small class whose reads are a few fields, and neither when the data is replaced as a whole: publish an immutable snapshot through a `volatile` field.

**Full explanation.** The common contract: the read lock "may be held simultaneously by multiple reader threads, so long as there are no writers. The write lock is exclusive" [Doc: Java 25 API, ReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReadWriteLock.html); in the lab two threads held the read lock at once while a writer waited [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java). The differences:

| | `ReentrantReadWriteLock` | `StampedLock` |
|---|---|---|
| API | two `Lock`s, `readLock()` and `writeLock()` | stamp methods; `Lock` views via `asReadLock()`, `asWriteLock()`, `asReadWriteLock()` |
| Reentrant | yes, both locks | no: the write-stamp holder waits for itself |
| Owner | yes; another thread's `unlock()` throws | none; any thread holding the stamp may release it |
| Conditions | write lock only | none |
| Downgrade write → read | yes: take the read lock, then release the write lock | `tryConvertToReadLock` |
| Upgrade read → write | never; the attempt waits forever | `tryConvertToWriteLock`, only for a sole reader, else 0 |
| Optimistic read | no | `tryOptimisticRead` + `validate` |
| Fairness | optional fair mode | no policy |

The table is backed by both Javadocs [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html) [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html) and by the lab: a reader's `writeLock().tryLock()` returned `false` with no other thread holding anything, and a downgrade kept other writers out [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java); the write-stamp holder got 0 from its own `tryWriteLock()`, another thread released its write stamp, a sole reader converted to a writer while the same call with two readers returned 0, and the `Lock` views threw on `newCondition()` [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java).

**Waiting writers.** `ReentrantReadWriteLock` "does not impose a reader or writer preference ordering". In non-fair mode a new reader queues when a writer is at the head of the queue, a heuristic "to avoid indefinite writer starvation" that the source calls "only a probabilistic effect"; fair mode uses "an approximately arrival-order policy" and makes new readers wait behind any waiting writer [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html) [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java). In the lab, a new reader queued behind a waiting writer, although `readLock().tryLock()` still barged [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java). `StampedLock` has no policy and its `readLock`/`writeLock` may barge [Src: JDK 25, java.util.concurrent.locks.StampedLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/StampedLock.java). With optimistic reads the question mostly disappears: they do not hold anything, so they never make a writer wait.

**The optimistic read** is a sequence lock: `tryOptimisticRead` returns a stamp if no writer holds the lock, the code copies fields into locals, and `validate(stamp)` "returns true if the lock has not been acquired in write mode since obtaining a given stamp"; only then do the copies count, because "fields read while in optimistic read mode may be wildly inconsistent" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html). On failure the code falls back to `readLock()`. In the lab, an optimistic reader with validate-and-retry always returned a consistent point while writers moved it, and with no writer its reads never took the lock [Lab: StampedPointTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedPointTest.java). Readers that write no shared memory are the reason to choose it: every `ReentrantReadWriteLock` read acquire and release is a CAS on the one state word all readers share [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java), and for short reads that shared counter can cost more than it saves; the interface itself says "only profiling and measurement will establish whether the use of a read-write lock is suitable" [Doc: Java 25 API, ReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReadWriteLock.html).

**When neither.** The interviewer's map is "changed a few times a minute": if each change can build a new immutable map, publish it through a `volatile` field and let readers read the field, with no lock at all; the `volatile` write and read make the whole map visible ([§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads), [11 §10](11-concurrency-threads-and-jmm.md#10-safe-publication-final-fields-and-double-checked-locking)). If entries change one at a time, a `ConcurrentHashMap` is usually the answer ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)). A read-write lock earns its place when reads are long (a scan, a report) over data that is updated in place and too big to copy.

**Follow-ups an interviewer will ask.**
- *What happens if a thread holding the read lock calls `writeLock().lock()`?* It waits forever for all readers to leave, itself included, and `lock()` ignores interrupts; later writers and, in non-fair mode, new readers queue behind it. [Q12.09](#q12-09) works through this and the optimistic read that races a write as an Output question.
- *Why is `StampedLock`'s lack of reentrancy dangerous in practice?* A locked body that calls a listener, a logger with a callback or another public method of the same class that locks again deadlocks its own thread, with no owner for a dump to name [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java). The Javadoc's answer is to keep it inside "internal utilities in the development of thread-safe components" whose bodies "should not call other unknown methods that may try to re-acquire locks" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html).
- *Is there still a limit of 65535 read holds?* Not on Java 25: through JDK 24 the read and write counts were 16-bit halves of AQS's `int` state; JDK 25's `Sync` extends `AbstractQueuedLongSynchronizer` with 32-bit halves, so each limit is `Integer.MAX_VALUE` [Src: JDK 24, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-24-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java) [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java).

**Trap to avoid.** Calling `StampedLock` "a faster drop-in `ReentrantReadWriteLock`", or a read-write lock "always faster for read-heavy code". The first changes the calling code and its failure modes (no reentrancy, no owner, no conditions); the second depends on read length and contention, and for whole-value replacement both lose to a `volatile` snapshot.

</details>

<!-- /TASK: QB-M12-01 -->

<!-- TASK: QB-M12-02 -->
<a id="q12-09"></a>
### Q12.09 · Output · A thread holding the read lock asks for the write lock, and a `StampedLock` optimistic read races a write: what happens?

This class runs in a fresh JVM. `x` and `y` start at `1` and are guarded by the `StampedLock` `POSITION`; `moveTo(2, 2)` sets both under the write lock and `readLocked()` formats both under the read lock. `awaitQueued` waits until the `upgrader` thread is queued on the lock and `WAITING`. What does it print?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_09.java
    public static void main(String[] args) throws InterruptedException {
        ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();

        rwl.readLock().lock();
        System.out.println("reader's writeLock().tryLock(): " + rwl.writeLock().tryLock());
        System.out.println(
                "reader's writeLock().tryLock(100 ms): " + rwl.writeLock().tryLock(100, TimeUnit.MILLISECONDS));
        rwl.readLock().unlock();

        AtomicReference<String> upgraderEnded = new AtomicReference<>("still waiting");
        Thread upgrader = new Thread(() -> readThenAskForWrite(rwl, upgraderEnded), "upgrader");
        upgrader.start();
        awaitQueued(rwl, upgrader);
        System.out.println("upgrader is " + upgrader.getState() + ", read holds " + rwl.getReadLockCount()
                + ", queued for the write lock: " + rwl.hasQueuedThread(upgrader));
        upgrader.interrupt(); // the only way out: nobody else can make the read count reach zero
        upgrader.join();
        System.out.println("upgrader ended with " + upgraderEnded.get() + ", read holds " + rwl.getReadLockCount());
        System.out.println(
                "no reader left, writeLock().tryLock(): " + rwl.writeLock().tryLock());
        rwl.writeLock().unlock();

        long stamp = POSITION.tryOptimisticRead();
        double seenX = x; // copied, not used before validate
        double seenY = y;
        Thread writer = new Thread(() -> moveTo(2, 2), "writer");
        writer.start();
        writer.join(); // the write lands between the copies and validate
        System.out.println("optimistic copies (" + seenX + ", " + seenY + "), validate after the write: "
                + POSITION.validate(stamp));
        System.out.println("fallback under readLock(): " + readLocked());

        long writeStamp = POSITION.writeLock();
        System.out.println("tryOptimisticRead() while a writer holds the lock: " + POSITION.tryOptimisticRead());
        POSITION.unlockWrite(writeStamp);
    }

    private static void readThenAskForWrite(ReentrantReadWriteLock rwl, AtomicReference<String> ended) {
        rwl.readLock().lock();
        try {
            rwl.writeLock().lockInterruptibly(); // waits for every reader to leave, itself included
            ended.set("the write lock");
            rwl.writeLock().unlock();
        } catch (InterruptedException e) {
            ended.set(e.getClass().getSimpleName());
        } finally {
            rwl.readLock().unlock();
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It prints these eight lines, and the JVM exits with status 0:

```text
reader's writeLock().tryLock(): false
reader's writeLock().tryLock(100 ms): false
upgrader is WAITING, read holds 1, queued for the write lock: true
upgrader ended with InterruptedException, read holds 0
no reader left, writeLock().tryLock(): true
optimistic copies (1.0, 1.0), validate after the write: false
fallback under readLock(): (2.0, 2.0)
tryOptimisticRead() while a writer holds the lock: 0
```

A `ReentrantReadWriteLock` never upgrades: while any read hold exists, its own included, the write lock is refused, so a reader that waits for it waits for itself until something interrupts it. A `StampedLock` optimistic stamp is invalidated by any write that lands after it, so `validate` returns `false` and the reader falls back to a real read lock; while a writer holds the lock, `tryOptimisticRead()` returns 0.

**Full explanation.** The lab runs this exact class in a child JVM and asserts the eight lines and the exit status [Lab: Q12OutputsTest.q12_09](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java). Line by line:

1. `main` holds the read lock and calls the write lock's untimed `tryLock()`. The class Javadoc is categorical: "upgrading from a read lock to the write lock is **not** possible" [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html). The JDK 25 source shows why the answer is `false` even with no other thread around: the write `tryAcquire` and `tryWriteLock` fail as soon as the state is non-zero and the write count is zero, with the comment "(Note: if c != 0 and w == 0 then shared count != 0)" [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java) (`Sync.tryAcquire`, `Sync.tryWriteLock`). The check counts read holds, not who holds them.
2. The timed `tryLock(100, MILLISECONDS)` queues, waits, and "if the specified waiting time elapses then the value `false` is returned" [Doc: Java 25 API, ReentrantReadWriteLock.WriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.WriteLock.html). Nothing could make it succeed: the read hold it waits for belongs to the waiting thread. [§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads)'s lab saw the same two `false`s and `true` once the read hold was gone [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java).
3. `upgrader` takes the read lock and calls `writeLock().lockInterruptibly()`: it parks in the lock's queue (`WAITING`, `hasQueuedThread` is `true`) while the read count is 1, its own hold. "If a reader tries to acquire the write lock it will never succeed" [Doc: Java 25 API, ReentrantReadWriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.html).
4. `interrupt()` is the only way out, and only because the wait is `lockInterruptibly`: the thread leaves with `InterruptedException`, and the `finally` releases its read hold, so the count is 0 after `join()`.
5. With no reader left, `tryLock()` succeeds at once; the write lock is then released.
6. `tryOptimisticRead()` returns a non-zero stamp because no writer holds the lock, and `main` copies `x` and `y` (both `1.0`). The `writer` thread then takes the write lock, moves the point and releases it; `join()` makes sure all of that happens before `validate`. `validate` "returns true if the lock has not been acquired in write mode since obtaining a given stamp" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html), and it has been, so the answer is `false`. In the source it compares the stamp's version bits with the current state's after a load fence, and a write-lock release adds the write bit once more, which carries into the version bits [Src: JDK 25, java.util.concurrent.locks.StampedLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/StampedLock.java) (`validate`, `unlockWrite`). Here the copies happen to be consistent, because they were read before the writer started; `validate` cannot know that, and it is not asked to: it answers "did a writer come by", not "are your copies wrong".
7. So the code falls back to `readLock()`, which sees the writer's values, `(2.0, 2.0)`: "methods with the effect of successfully locking in any mode have the same memory synchronization effects as a *Lock* action", and unlocking in write mode those of an *Unlock* action [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html), so the writer's unlock happens-before the reader's lock [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5).
8. "`tryOptimisticRead` returns a non-zero stamp only if the lock is not currently held in write mode" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html); the source returns `0L` when the write bit is set [Src: JDK 25, java.util.concurrent.locks.StampedLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/StampedLock.java) (`tryOptimisticRead`), and `validate(0)` is always `false`, so code that ignores the 0 still falls back correctly.

**Follow-ups an interviewer will ask.**
- *What if `upgrader` had called `writeLock().lock()`?* It would wait forever: `lock()` ignores interrupts, so only a restart ends it. Worse, in the default non-fair mode a new reader queues when a writer is at the head of the queue, so every later reader and writer piles up behind the stuck upgrader, and `findDeadlockedThreads()` reports nothing, because a read hold has no owner to follow ([§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads), failure modes) [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java).
- *The `WriteLock.tryLock()` Javadoc says it succeeds "if neither the read nor write lock are held by another thread". Then why `false` on line 1?* That sentence describes the common case; the class Javadoc and the code are the authority: upgrading is never possible, and `tryWriteLock` fails on any read hold [Doc: Java 25 API, ReentrantReadWriteLock.WriteLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantReadWriteLock.WriteLock.html) [Src: JDK 25, java.util.concurrent.locks.ReentrantReadWriteLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantReadWriteLock.java). The correct shape is release the read lock, take the write lock, check again, as [§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads)'s `RoutingTable` does.
- *Could the optimistic copies ever be `(1.0, 2.0)`?* Not in this program, where the write starts after both copies. With a writer running concurrently, yes: unvalidated reads "may be wildly inconsistent" [Doc: Java 25 API, StampedLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/StampedLock.html), which is why the copies are only kept in locals and thrown away when `validate` fails. The lab asserts the invariant of the correct pattern, never the race: readers using validate-and-fall-back never saw a point off the line x = y [Lab: StampedPointTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedPointTest.java).
- *How would a `StampedLock` reader upgrade?* With `tryConvertToWriteLock(stamp)`, which succeeds for a sole reader and returns 0 otherwise; on 0, release and take the write lock [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java) ([Q12.08](#q12-08)).

**Trap to avoid.** Answering `true` on line 1 ("no other thread holds anything") or expecting `validate` to return `true` because the copies look consistent. The read-write lock counts read holds, not their owners, and `validate` answers only whether a write happened since the stamp.

</details>

<a id="q12-10"></a>
### Q12.10 · Concept · Deadlock: the four necessary conditions, and which one each prevention technique breaks
<!-- ledger: data-storage-md-01-07, architect-md-01-27 -->

An interviewer asks: "What conditions must hold for a deadlock to happen? For each, give a technique that removes it in Java code, and tell me which one you would use first."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Four conditions must all hold at once: mutual exclusion (a resource has one holder), hold and wait (a thread keeps what it has while it waits for more), no preemption (nobody can take a resource away from its holder) and circular wait (the waits form a loop). Removing any one makes deadlock impossible. In Java: avoid the lock (immutable snapshots, confinement, one atomic variable) for mutual exclusion; take everything or nothing (`tryLock` the second lock and release the first on failure, or one coarse lock) for hold and wait; let the waiter give up (timed `tryLock`, `lockInterruptibly`) for no preemption; and a global lock order for circular wait. A global order is the usual first choice: it costs nothing at run time.

**Full explanation.** The four conditions come from Coffman, Elphick and Shoshani's 1971 survey, which showed that all four are necessary, so every prevention technique works by removing one [Doc: Coffman, Elphick and Shoshani, "System Deadlocks", ACM Computing Surveys 3(2), 67–78, 1971](https://doi.org/10.1145/356586.356588). Java adds nothing on top: "The Java programming language neither prevents nor requires detection of deadlock conditions" [Doc: JLS 25 §17.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.1), so the techniques are the programmer's.

| Condition | Technique that removes it | In [§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s lab | What it costs |
|---|---|---|---|
| Mutual exclusion | Do not lock: immutable snapshots, confinement, atomics ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)) | (design choice) | Works only where the state fits one atomic variable or can be copied |
| Hold and wait | Take all locks or none: `tryLock` the second, release the first on failure, back off at random | `StockTransfers.tryMove` | Retries, and every caller must handle "did not get them" |
| No preemption | Let the waiter give up: timed `tryLock`, `lockInterruptibly` and a caller that cancels | `lockInterruptibly` in `move`; interrupting the deadlocked pair freed both locks | A timeout or cancel path in the caller |
| Circular wait | A global lock order by a stable unique key, in one method every path calls | `StockTransfers.move` (lower id first) | Every code path, including future ones, must follow it |

The lab backs the rows it names: two threads that took two `ReentrantLock`s in opposite order, aligned by a barrier, deadlocked on every run, `findDeadlockedThreads()` named both, and interrupting them ended both waits [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java); with the lower id locked first, 8 threads moving stock in every direction finished within the bound and conserved the stock in 20 of 20 repetitions in each of 3 runs, and `tryMove` never waited holding a lock [Lab: StockTransfersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/StockTransfersTest.java). The cost column is design reasoning, not measurement.

Why the order comes first: it removes the cause once, in one method, and adds no retry, no timeout and no failure path. It needs a key that is total, stable and unique (an account number, a database id); `System.identityHashCode` is not unique, because unequal objects need not produce distinct hash codes [Src: JDK 25, java.lang.Object](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Object.java), so a tie needs a third, global lock taken first. `tryLock` with a random back-off is the answer when no order can be imposed: the locks belong to different modules, or the set is discovered while running. Removing mutual exclusion is the strongest fix when it fits, because a thread that never holds a lock can never be in a cycle, but it fits only state that one atomic variable or one immutable snapshot can carry.

The conditions are about resources, not only locks, which is where the cycles that tools miss come from: a lock held while waiting on a latch whose counter needs that lock [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java), pool tasks waiting for tasks queued in the same full pool ([Q10.18](10-jvm-performance-and-troubleshooting.md#q10-18), [13](13-concurrency-executors-and-completablefuture.md)), and two transactions waiting for each other's rows. Database deadlocks are a different animal: the database detects them and aborts a victim that the application can retry ([17 §10](17-spring-transactions.md#10-optimistic-and-pessimistic-locking-retries-and-deadlocks); JPA and PostgreSQL detail in [24](24-jpa-performance-and-locking.md) and [26](26-postgresql-internals.md)), while the JVM detects nothing on its own and breaks nothing.

**Follow-ups an interviewer will ask.**
- *Can one thread deadlock with itself?* Yes, whenever the lock is not reentrant for the request it makes. A thread holding a `StampedLock` write stamp that asks for the write lock again parks waiting for itself, and a `ReentrantReadWriteLock` reader that asks for the write lock waits for its own read hold [Lab: StampedLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/StampedLockBasicsTest.java) [Lab: ReadWriteLockBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s03/ReadWriteLockBasicsTest.java) ([Q12.09](#q12-09)). The cycle has one node.
- *How do you find a deadlock in a running service?* A thread dump runs the cycle search and prints a "Found one Java-level deadlock" section ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention), read in [Q10.17](10-jvm-performance-and-troubleshooting.md#q10-17)); in-process, `ThreadMXBean.findDeadlockedThreads()` finds cycles of platform threads over monitors and ownable synchronizers, "designed for troubleshooting use, but not for synchronization control" [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html). Neither sees latches, read locks or virtual threads.
- *Is `tryLock` with retry always safer than an order?* It cannot wait forever, but a retry loop with a fixed delay can livelock, and an unbounded one hangs while burning CPU ([Q12.12](#q12-12)). Randomize the back-off and bound the total time, as `tryMove` does.

**Trap to avoid.** Naming the four conditions without saying that all four are *necessary*, so that breaking any one is enough, or listing "use `tryLock`" as the fix for everything. Each technique removes one specific condition and has its own cost; the order removes the circular wait for free.

</details>

<a id="q12-11"></a>
### Q12.11 · Production scenario · After a release, money transfers hang and CPU is idle: two code paths take account locks in opposite order
<!-- ledger: honeywell-optum-md-01-26 -->

*As the interviewer frames it:* "Our payment service moves money between accounts in memory before writing the ledger; each `Account` has its own `ReentrantLock`. Tuesday's release added merchant refunds. Since Wednesday, two or three times a day, one pod stops completing payments: requests time out at the gateway after 30 seconds, the request pool fills up within minutes, CPU is near zero, the heap is flat, nothing is logged, and a restart fixes it for a few hours. Payments still work on the other pods. Walk me through it."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Idle CPU with a full pool means threads are waiting, not working, and a hang that started with the refund release and needs a restart points at a lock cycle. The refund reuses the transfer code, which locks the account the money leaves first: a payment locks customer then merchant, the refund of a payment between the same two accounts locks merchant then customer, and when both run at the same moment each holds one lock and waits forever for the other. Every later request touching either account queues behind them. Confirm with a thread dump taken before the restart ("Found one Java-level deadlock", or `findDeadlockedThreads()`), fix with a global order by account id inside one transfer method, and prevent it with a test that forces the interleaving and a watchdog that dumps on a cycle.

**Full explanation.**

*What the symptoms say.* Near-zero CPU with a pool that is full rules out a hot loop, a CPU-bound regression and GC (the heap is flat): threads are parked or blocked. No exception and no log line means nobody is failing, everybody is waiting. One pod at a time, a few times a day, and only since the release that added a new code path, says rare timing between two paths rather than load. A restart that fixes it says the waits never end by themselves: that rules out a slow dependency, whose calls would time out ([Q10.18](10-jvm-performance-and-troubleshooting.md#q10-18) covers that case).

*Hypotheses, ranked.*
1. **A lock-order deadlock between the payment path and the new refund path.** It fits every symptom: it needs both paths on the same two accounts at the same moment (hence rare and per pod), it holds forever (`lock()` ignores interrupts), and it spreads to every request that touches either account.
2. **A non-lock cycle**: a thread holding an account lock while waiting on a latch, a future or a full pool that needs that lock ([§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s latch case). Same symptoms, invisible to the detector.
3. **Pool starvation behind a slow downstream** ([Q10.18](10-jvm-performance-and-troubleshooting.md#q10-18)): ranked last, because threads would be `RUNNABLE` in socket reads and would recover when calls time out.

*The evidence.* Take two or three thread dumps a few seconds apart on the stuck pod *before* restarting it (`jcmd <pid> Thread.print -l`; [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). For hypothesis 1, the dump ends with "Found one Java-level deadlock" naming two request threads; each is `WAITING (parking)` in `ReentrantLock.lockInterruptibly` or `lock`, "parking to wait for" a `ReentrantLock$NonfairSync` that the other lists under "Locked ownable synchronizers" (which needs `-l`), and their stacks show `pay` in one and `refund` in the other. Reading that section is [Q10.17](10-jvm-performance-and-troubleshooting.md#q10-17). The lab reproduces the release's code and reads the same facts through `ThreadMXBean`: with a barrier making each path hold its first lock before asking for the second, `findDeadlockedThreads()` returned exactly the payment and the refund threads; each was `WAITING` on `java.util.concurrent.locks.ReentrantLock$NonfairSync`, held one locked synchronizer, and named the other as the lock owner [Lab: Q12OutputsTest.q12_11](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java) (`q12_11_releasedPathsDeadlock`). Hundreds of other request threads in the dumps park on the same two `NonfairSync` objects, which is the queue that filled the pool. If instead the dump finds no deadlock but the threads still park on account locks whose owners park somewhere else (a latch, a future), it is hypothesis 2: follow each owner by hand, because the detector only sees cycles of owned locks [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html).

*Why the release caused it.* Before Tuesday all money moved customer → merchant, so every thread took a customer lock and then a merchant lock: an order nobody had written down, but an order. A refund moves money merchant → customer through the same "lock the source first" code, which inverts it. Each method is correct alone; the cycle exists only between them, and only when a refund and a payment for the same pair overlap, which is why it passed every test and took a day to appear.

*The fix.* Lock by a stable unique key, the account id, whatever the direction, in the one transfer method both paths call; refuse a transfer whose two accounts share an id, which has no order. Keep `lockInterruptibly` (or a timed `tryLock`) so a stuck request can at least be cancelled. In the lab, 8 threads each running 2,000 payment-and-refund pairs between the same two accounts, the worst case for the old code, finished within the bound with both balances back at their starting value and both locks free, in 20 of 20 repetitions in each of 3 runs [Lab: Q12OutputsTest.q12_11](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java) (`q12_11_orderedPathsFinish`). The general form, with `tryLock` and back-off as the alternative, is [§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s `StockTransfers` and [Exercise 12.1](#ex12-1).

*Prevention and monitoring.* A test that forces the interleaving with a barrier between the first and the second lock, as the lab does, instead of hoping a stress test hits it; a review rule that multi-lock code lives in one method and documents its order; a watchdog that calls `findDeadlockedThreads()` about once a minute (it "might be an expensive operation" [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html)), logs the `ThreadInfo` of any cycle and fails the liveness check, so the orchestrator restarts the pod *after* the evidence is saved; and a metric on lock wait time or on requests in flight per pod, which rises before the gateway's timeouts do.

**Code.** The approach: pick the account with the lower id as `first`, whatever the direction, take both locks with `lockInterruptibly`, and release them in reverse order in nested `finally` blocks.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_11.java
        private static void transfer(Account from, Account to, long cents) throws InterruptedException {
            if (from.id() == to.id()) {
                throw new IllegalArgumentException("a transfer needs two accounts: " + from.id());
            }
            Account first = from.id() < to.id() ? from : to;
            Account second = first == from ? to : from;
            first.lock().lockInterruptibly();
            try {
                second.lock().lockInterruptibly();
                try {
                    from.add(-cents);
                    to.add(cents);
                } finally {
                    second.lock().unlock();
                }
            } finally {
                first.lock().unlock();
            }
        }
```

`OrderedPayments.transfer` above is the fix; the release's `ReleasedPayments.transfer`, in the same file, is identical except that it locks `from` first and then `to`.

**Follow-ups an interviewer will ask.**
- *Why not just make `transfer` `synchronized` on the service?* One service-wide lock removes the cycle (one lock, no order to get wrong) but serializes every payment of the pod, so throughput is that of one thread; the per-account order keeps transfers on different accounts parallel ([Q11.29](11-concurrency-threads-and-jmm.md#q11-29) is the scaling side).
- *The ledger write after the in-memory move goes to PostgreSQL. Can that deadlock too?* Yes, two transactions updating the same two rows in opposite order; there the database detects the cycle and aborts one transaction with an error the code can retry ([17 §10](17-spring-transactions.md#10-optimistic-and-pessimistic-locking-retries-and-deadlocks), [24](24-jpa-performance-and-locking.md)). Updating rows in id order prevents it for the same reason as here.
- *Why does only one pod hang if all run the same code?* Each pod has its own locks: the cycle needs a payment and a refund for the same pair to overlap *on the same JVM*. And with two pods, the in-memory lock protects nothing across them; correctness across instances needs the database or a distributed lock ([27](27-redis.md)).

**Trap to avoid.** Restarting the pod first and then looking for the cause, or "fixing" it with a timeout on the gateway. The restart destroys the only evidence, and a timeout hides the hang while the two threads, and every thread behind them, stay stuck until the next restart.

</details>

<a id="q12-12"></a>
### Q12.12 · Difference · Deadlock vs livelock vs starvation vs lock convoy: symptoms, evidence and fixes
<!-- ledger: data-storage-md-01-07 -->

An interviewer asks: "From outside, all of these look like 'requests hang or crawl'. Tell me how deadlock, livelock, starvation and a lock convoy differ, what each looks like in a thread dump and in metrics, and how you fix each."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** In a deadlock a group of threads wait for each other in a cycle and none can ever proceed: no CPU, a cycle in the dump. In a livelock threads keep running and reacting to each other without progress: busy CPU, no cycle, nothing completes. In starvation the system progresses but one thread, or one kind of work, is always overtaken: its wait grows while others finish. In a lock convoy many threads queue on one hot lock and every hand-off wakes a parked thread, so the lock is often owned by nobody and throughput collapses while CPU stays low. Fixes: a lock order (deadlock), a random bounded back-off (livelock), fairness or shorter holds (starvation), less work under the lock or fewer threads needing it (convoy).

**Full explanation.** The Java Tutorials give the first three definitions: deadlock is "two or more threads are blocked forever, waiting for each other" [Doc: The Java Tutorials, Deadlock](https://docs.oracle.com/javase/tutorial/essential/concurrency/deadlock.html); livelocked threads "are unable to make further progress. However, the threads are not blocked — they are simply too busy responding to each other to resume work"; starvation is "a situation where a thread is unable to gain regular access to shared resources and is unable to make progress" [Doc: The Java Tutorials, Starvation and Livelock](https://docs.oracle.com/javase/tutorial/essential/concurrency/starvelive.html). The convoy is not in the Tutorial; it is a throughput failure of a hot lock, explained below.

| | Deadlock | Livelock | Starvation | Lock convoy |
|---|---|---|---|---|
| Who progresses | nobody in the cycle, ever | nobody, though everyone runs | everyone except the starved | everyone, slowly |
| CPU | idle | busy | normal | low, with many context switches |
| Thread states | `BLOCKED` or `WAITING` on locks, unchanged across dumps | `RUNNABLE` or short `TIMED_WAITING` (back-off), stacks change | the starved thread waits in every dump, others come and go | many `WAITING` on one lock's `Sync`, a different owner in each dump |
| Detector | `findDeadlockedThreads()` and "Found one Java-level deadlock" (owned locks only) | nothing | nothing | nothing |
| Metric | throughput of the affected path drops to 0 | attempts or retries rise, completions do not | one class of request has a growing p99 or no completions | lock wait time and park events rise with thread count |
| Fix | global lock order, or waits that can give up | random back-off, bounded attempts, or an order so one side always wins | fair lock, shorter holds, separate queues or pools | shorter critical sections, striping ([§7](#7-contention-longadder-striping-and-false-sharing-contended)), fewer threads on the lock, non-fair lock |

How each row is backed:

- **Deadlock.** Built on purpose in [§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s lab, where it formed on every run and the detector named both threads; a cycle through a latch was not reported (`null`) although both threads were stuck [Lab: DeadlockDetectionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/DeadlockDetectionTest.java). The detector covers "cycles of platform threads that are in deadlock waiting to acquire object monitors or ownable synchronizers", and "cycles that include virtual threads are not found" [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html). [Q12.10](#q12-10) and [Q12.11](#q12-11) are its prevention and its incident.
- **Livelock.** The backend form is two `tryLock` retry loops that collide, both release, both wait the *same* fixed time and collide again, or two services retrying each other on the same schedule. A random back-off breaks the symmetry; that is why `StockTransfers.tryMove` parks for a random 10 µs to 1 ms and gives up after its budget, which the lab checked returns `false` with nothing moved while the other lock stays held [Lab: StockTransfersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s04/StockTransfersTest.java). The lab never asserts that a livelock happens: it is a timing outcome (STYLE-GUIDE §7.5).
- **Starvation.** Its usual lock source is barging. A non-fair `ReentrantLock` "does not guarantee any particular access order"; a fair one favors "the longest-waiting thread" and guarantees "lack of starvation", but may be "often much slower" [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html) ([Q12.04](#q12-04)). The lab asserts only the deterministic half: queued threads come off a fair lock in arrival order [Lab: FairnessTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s01/FairnessTest.java). The other forms are writers behind a stream of readers ([§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads)) and one kind of task filling a shared pool ([13](13-concurrency-executors-and-completablefuture.md)).
- **Lock convoy.** Every release of an AQS lock unparks the head of the queue (`release` calls `signalNext`) [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java), and the woken thread must be scheduled before it can run. If every hand-off goes to a parked thread, as fairness enforces, the lock sits owned by nobody for part of each hand-off and the queue never drains, so throughput can fall below what one thread alone would reach. Barging shortens it, because a running thread can take the free lock at once. The evidence is in JFR rather than in the dump: many `jdk.ThreadPark` events on one lock class, for a `ReentrantLock` ([10 §6](10-jvm-performance-and-troubleshooting.md#6-profiling-with-jdk-flight-recorder-and-mission-control)), or `jdk.JavaMonitorEnter` for a monitor; [Q11.29](11-concurrency-threads-and-jmm.md#q11-29) is the scaling incident.

**Follow-ups an interviewer will ask.**
- *Can a fix for one create another?* Yes. Replacing a deadlock-prone `lock()` with a `tryLock` loop and a fixed sleep turns the deadlock into a livelock; making a hot lock fair to cure starvation makes every hand-off go to a parked thread, which is the convoy [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). Each fix moves the problem unless it removes its cause (the cycle, the symmetry, the barging, the hot lock).
- *Three dumps 10 seconds apart show the same 40 threads `WAITING` on one `ReentrantLock$NonfairSync`, with a different owner each time. Which one is it?* Not a deadlock: the owner changes, so the lock is being handed on. Many waiters and moving ownership is contention, a convoy if throughput is far below the single-thread rate; look at what the owner does while it holds the lock ([§12](#12-finding-contention-and-races-in-production-and-testing-concurrent-code)).
- *Does a fair lock prevent all starvation?* Only at that lock: "fairness of locks does not guarantee fairness of thread scheduling", and a thread may get a fair lock several times in a row [Doc: Java 25 API, ReentrantLock](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/locks/ReentrantLock.html). A pool or queue that one kind of task floods starves the others whatever the lock does.

**Trap to avoid.** Treating "the dump shows no deadlock" as "nothing is stuck", or calling every hang a deadlock. The detector sees only cycles of owned locks; livelock, starvation, convoys and latch cycles all pass it, and each has its own evidence and its own fix.

</details>

<a id="q12-13"></a>
### Q12.13 · Concept · Compare-and-set: how `AtomicInteger.incrementAndGet` works without a lock, and when a CAS loop spins
<!-- ledger: data-storage-md-01-05 -->

An interviewer asks: "[Q11.22](11-concurrency-threads-and-jmm.md#q11-22) showed that `volatile count++` loses updates. `AtomicInteger.incrementAndGet()` does not. What does it actually do, with no lock, and under what conditions does a thread end up retrying in a loop?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Atomics rest on compare-and-set: "write *new* only if the variable still holds *expected*", done by the processor as one indivisible step and reporting whether it wrote. A CAS loop reads the value, computes the next one and CASes it in; if another thread wrote first, the CAS fails, writes nothing, and the loop re-reads and tries again. `incrementAndGet` in JDK 25 is `getAndAddInt(...) + 1`, whose Java body is such a loop and which HotSpot's JIT turns into a single `lock xadd` on x86-64, with no retry at all. Loops spin when many threads update the same variable at once (each failure means someone else succeeded), when the update function is slow, and with weak CAS or load/store-exclusive pairs that can fail spuriously. It is lock-free (someone always progresses), not wait-free (one thread can lose many rounds).

**Full explanation.** The contract: `compareAndSet(expectedValue, newValue)` "atomically sets the value to `newValue` if the current value `== expectedValue`", and a `false` return "indicates that the actual value was not equal to the expected value"; reads and writes of the atomic have volatile memory effects [Doc: Java 25 API, AtomicInteger](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/AtomicInteger.html). That is the difference from `volatile count++`: the `volatile` makes the read and the write visible but leaves a gap between them where another thread's write is lost; the CAS closes the gap, because the write fails if the value moved ([Q11.22](11-concurrency-threads-and-jmm.md#q11-22)).

From the call down to the instruction, in JDK 25 and HotSpot:

1. `incrementAndGet()` is `return U.getAndAddInt(this, VALUE, 1) + 1;`, where `U` is the JDK-internal `jdk.internal.misc.Unsafe` and `VALUE` the offset of the `volatile int value` field [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java).
2. `getAndAddInt` has a Java body that *is* a CAS loop: `do { v = getIntVolatile(o, offset); } while (!weakCompareAndSetInt(o, offset, v, v + delta)); return v;`, and it is `@IntrinsicCandidate` [Src: JDK 25, jdk.internal.misc.Unsafe](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/jdk/internal/misc/Unsafe.java).
3. C2 replaces it on x86-64 with `lock xaddl`, one fetch-and-add, and compiles a CAS to `lock cmpxchgl` [Src: HotSpot jdk-25-ga, x86_64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/x86_64.ad) (`xaddI`, `compareAndSwapI`). The `lock` prefix makes one instruction atomic in hardware; no Java thread is queued or parked, which is why a dump never shows anyone `BLOCKED` on an atomic ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)).
4. On AArch64, HotSpot uses the single `cas` instruction when `UseLSE` is on, and otherwise a load-exclusive/store-exclusive pair whose store can fail, so the strong CAS retries inside the instruction sequence [Src: HotSpot jdk-25-ga, macroAssembler_aarch64.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/aarch64/macroAssembler_aarch64.cpp) (`MacroAssembler::cmpxchg`).

The result is exact either way: 4 threads × 25,000 `incrementAndGet` calls, released together by a barrier, always ended at 100,000 in 20 of 20 repetitions in each of 3 runs [Lab: AtomicCountersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AtomicCountersTest.java).

**When a loop spins.** A CAS fails only because another thread's update to the same variable landed between the read and the CAS. So the loop retries in proportion to how many threads update the *same* variable at the *same* time and how long the gap between read and CAS is:

- *Many writers on one variable.* Every CAS needs the cache line holding the variable exclusively, so the hardware serializes the updates, and in a read-compute-CAS loop the losers repeat their work: threads stay `RUNNABLE` and burn CPU, and throughput can stop rising as cores are added ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem), failure modes; [§7](#7-contention-longadder-striping-and-false-sharing-contended) explains the cache line and `LongAdder`, the fix for counters).
- *A slow update function.* `updateAndGet` and `accumulateAndGet` run the loop for you and call the function again whenever the value changed in between; the longer the function, the more often it loses ([Q12.15](#q12-15)).
- *Spurious failure.* The weak CAS forms "may fail spuriously", so they belong inside a loop [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html); JDK 25's `updateAndGet` repeats only the CAS, not the function, after such a failure (`haveNext = (prev == (prev = get()))`) [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java).

A failed CAS means some other CAS succeeded, so the group always progresses: the loop is *lock-free*. It is not *wait-free*: nothing bounds how many rounds one particular thread loses.

**Follow-ups an interviewer will ask.**
- *Was it always one instruction?* No. Java 7's `incrementAndGet` was a CAS loop written in Java (`for (;;) { int current = get(); int next = current + 1; if (compareAndSet(current, next)) return next; }`); Java 8 changed it to `getAndAddInt`, which HotSpot compiles to `lock xadd` on x86-64 [Src: jdk7u, AtomicInteger](https://github.com/openjdk/jdk7u/blob/master/jdk/src/share/classes/java/util/concurrent/atomic/AtomicInteger.java) [Src: jdk8u, AtomicInteger](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/concurrent/atomic/AtomicInteger.java). Callers did not change: the contract is the same.
- *A failed CAS needs the current value for the retry. Why `compareAndExchange`?* It returns the *witness*, the value it found, in the same atomic step, so the loop needs no separate `get()`, which could already read a newer value [Lab: CompareAndSetTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/CompareAndSetTest.java).
- *Is an atomic always faster than a lock?* No: uncontended, a CAS is far cheaper than parking a thread, but with many threads on one variable the retries and the cache-line traffic can cost more CPU than a lock that parks the losers; for counters the JDK answer is `LongAdder` ([Q12.17](#q12-17)).
- *Does `AtomicInteger` make `if (count.get() < limit) count.incrementAndGet();` safe?* No: that is two atomic calls with a gap between them, the check-then-act race of [11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write). Put the check inside one `updateAndGet` or one `compareAndSet` loop.

**Trap to avoid.** Saying that `incrementAndGet` "uses a lock internally", or that "lock-free means threads never wait". It takes no Java lock, and under contention its losers do wait, busy on the CPU instead of parked.

</details>

<a id="q12-14"></a>
### Q12.14 · Bug hunt · The ABA problem: a lock-free stack with recycled nodes pops a node that is no longer on the stack

A team wrote a lock-free stack for a high-rate message path, and to avoid garbage it recycles popped nodes through a free list. Under load it occasionally hands the same message to two consumers, loses messages, and once hung a consumer in an endless loop. Every single-threaded test passes. The top pointer is a small strategy object; this is the one in use, and below it the stack's code (the `pop` loop is split into `readTop` and `tryComplete`). Find the bug and fix it.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/s05/PlainTop.java
final class PlainTop<T> implements Top<T> {

    private final AtomicReference<RecyclingStack.Node<T>> top = new AtomicReference<>();

    @Override
    public Seen<T> read() {
        return new Seen<>(top.get(), 0);
    }

    @Override
    public boolean compareAndSet(Seen<T> expected, RecyclingStack.Node<T> newTop) {
        return top.compareAndSet(expected.node(), newTop);
    }
}
```

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/s05/RecyclingStack.java
    public void push(T value) {
        Node<T> node = reuseOrCreate();
        node.value = value;
        Top.Seen<T> seen;
        do {
            seen = top.read();
            node.next = seen.node();
        } while (!top.compareAndSet(seen, node));
    }

    // Returns null when the stack is empty.
    public T pop() {
        while (true) {
            PendingPop<T> pending = readTop();
            if (pending == null) {
                return null;
            }
            if (tryComplete(pending)) {
                return pending.value();
            }
        }
    }

    // Step 1 of pop: read the top, the node below it and the top's value. Returns null when the stack is empty.
    PendingPop<T> readTop() {
        Top.Seen<T> seen = top.read();
        Node<T> node = seen.node();
        return node == null ? null : new PendingPop<>(seen, node.next, node.value);
    }

    // Step 2 of pop: swing the top from what step 1 saw to the node below it; on success the node goes to the pool.
    boolean tryComplete(PendingPop<T> pending) {
        if (!top.compareAndSet(pending.seen(), pending.below())) {
            return false;
        }
        free.addLast(pending.seen().node());
        return true;
    }

    private Node<T> reuseOrCreate() {
        Node<T> recycled = free.pollFirst();
        return recycled != null ? recycled : new Node<>();
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It is the ABA problem. `pop` reads the top node A and the node below it, B, then CASes the top from A to B. If, between the read and the CAS, other threads pop A, pop B and push a new value that reuses node A from the free list, the top is node A again, the CAS compares identities, succeeds, and installs B, a node that was already popped: A's old value is handed out twice, the new value is lost, and B's recycled `next` can even point to itself. The CAS cannot tell "still A" from "A again". Fix it with a stamped top (`AtomicStampedReference`, the stamp incremented on every change), or stop recycling nodes.

**Full explanation.** The stack is a Treiber stack: the only shared variable is the top pointer, `push` links the new node to the current top and CASes the top to it, and `pop` CASes the top from the node it saw to the node below it. With fresh nodes this is correct. The bug is the combination of a single-reference CAS and the free list (`reuseOrCreate` takes a node that a previous `pop` released). Each step in the lab's replay is one call, played in order on one thread, so the bad interleaving happens on every run and no race is needed [Lab: AbaReplayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AbaReplayTest.java):

1. The stack holds A, B, C. A slow `pop` runs `readTop()`: it sees node A on top, node B below it and the value `"A"`, and is paused before its CAS.
2. Other threads pop `"A"` and `"B"`; both nodes go to the free list. They push `"D"`, which reuses node A: the stack is D, C, and its top is node A again.
3. The slow `pop` runs `tryComplete`: `PlainTop.compareAndSet` asks only whether the top is still node A (`AtomicReference.compareAndSet` compares with `==`), so it succeeds and sets the top to node B. It returns `"A"`, which was already handed out; the stack now reads B, C: `"B"` is back, `"D"` is gone.
4. The next push reuses node B, which is also the current top, so its `next` is set to itself: the stack becomes an endless cycle of the new value. That is the hung consumer.

In the lab every assertion of that sequence held: the stale CAS returned `true`, the pop returned `"A"`, the contents read `B, C`, and after one more push `E, E, E, E, E` [Lab: AbaReplayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AbaReplayTest.java). Nothing throws at the moment of the bug, which is why it shows up as duplicates, losses or a cycle long after the race, and only under concurrency.

Garbage collection usually prevents this: while the slow thread's local variable refers to node A, A stays reachable, so no `new Node` can be `==` to it [Doc: JLS 25 §12.6.1](https://docs.oracle.com/javase/specs/jls/se25/html/jls-12.html#jls-12.6.1). The free list defeats that protection by handing the same object out again. So do object pools, ring buffers indexed by `int`, off-heap memory and boxed values in the cached range ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)).

The fix: compare a version along with the reference. `AtomicStampedReference` compares and sets a reference and an `int` stamp together; the implementation keeps both in an immutable internal `Pair` and swaps the whole pair [Src: JDK 25, java.util.concurrent.atomic.AtomicStampedReference](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicStampedReference.java). With the stamp incremented on every successful change, node A that left and came back carries a higher stamp, and the stale CAS fails.

**Code.**

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/s05/StampedTop.java
// M12 §5: a top pointer that carries a version stamp, incremented by every successful change. A compare-and-set
// succeeds only if both the node and the stamp are unchanged, so a node that left and came back is rejected.
final class StampedTop<T> implements Top<T> {

    private final AtomicStampedReference<RecyclingStack.Node<T>> top = new AtomicStampedReference<>(null, 0);

    @Override
    public Seen<T> read() {
        int[] stamp = new int[1];
        RecyclingStack.Node<T> node = top.get(stamp); // reads node and stamp together, from one internal pair
        return new Seen<>(node, stamp[0]);
    }

    @Override
    public boolean compareAndSet(Seen<T> expected, RecyclingStack.Node<T> newTop) {
        return top.compareAndSet(expected.node(), newTop, expected.stamp(), expected.stamp() + 1);
    }
}

```

With this top the same replay fails the slow pop's CAS (node A matched, but the stamp was 6 instead of 3), the stack still reads D, C, and a fresh pop succeeds; and 4 threads each pushing and popping 2,000 values on the stamped, recycling stack never lost or duplicated a value, in 20 of 20 repetitions in each of 3 runs [Lab: AbaReplayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AbaReplayTest.java).

**Follow-ups an interviewer will ask.**
- *Is the stamp a complete fix?* For this stack, in practice: the stamp is an `int` that would have to wrap around through 2³² changes while one thread sits between its read and its CAS for the same node and stamp to repeat. The price is one `Pair` allocation per successful change [Src: JDK 25, java.util.concurrent.atomic.AtomicStampedReference](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicStampedReference.java), which is the garbage the free list was meant to avoid.
- *So what should the team have done?* Not written the stack: `ConcurrentLinkedQueue` or `ConcurrentLinkedDeque` allocate a new node per element and need no stamps [Src: JDK 25, java.util.concurrent.ConcurrentLinkedQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentLinkedQueue.java), and a bounded `ArrayBlockingQueue` gives back-pressure too ([§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues), [§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)). Young-generation garbage from short-lived nodes is cheap ([09](09-jvm-garbage-collection.md)); measure before pooling.
- *Can ABA hit code that holds no references at all?* Yes: an `int` state machine that can return to an earlier state, or a slot index that is reused, is "A again" with no way to tell. A CAS on a counter is the harmless case, because 5 is 5 whatever happened in between.
- *What about `AtomicMarkableReference`?* It pairs the reference with a `boolean`, used to mark a node "logically deleted" in linked structures [Doc: Java 25 API, AtomicMarkableReference](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/AtomicMarkableReference.html); one bit cannot count changes, so it does not fix ABA.

**Trap to avoid.** Answering "ABA cannot happen in Java because of garbage collection", or "make `top` `volatile`". GC protects only references to objects that are never reused, and `volatile` adds visibility, which the `AtomicReference` already has; the CAS needs a version, not more visibility.

</details>

<a id="q12-15"></a>
### Q12.15 · Output · `updateAndGet` with a function that logs: how many log lines for 4 threads × 1,000 updates?

This `main` runs in a fresh JVM on a machine with several cores. `runTogether` starts 4 threads behind one `CyclicBarrier`, each runs the given update 1,000 times, and it returns when all 4 have finished. What does each line print? Give exact values where the program guarantees them, and the set of possible values where it does not.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_15.java
    public static void main(String[] args) throws InterruptedException {
        AtomicInteger counter = new AtomicInteger();
        Queue<String> log = new ConcurrentLinkedQueue<>();
        runTogether(() -> counter.updateAndGet(current -> {
            log.add("incrementing " + current); // a side effect inside the update function
            return current + 1;
        }));
        System.out.println("inside the function: value " + counter.get() + ", log lines " + log.size());

        AtomicInteger fixedCounter = new AtomicInteger();
        Queue<String> fixedLog = new ConcurrentLinkedQueue<>();
        runTogether(() -> {
            int updated = fixedCounter.updateAndGet(current -> current + 1); // pure function
            fixedLog.add("incremented to " + updated); // the side effect, once, after the update
        });
        System.out.println("after the call: value " + fixedCounter.get() + ", log lines " + fixedLog.size());
    }

```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The values are exact and the first count is not:

```text
inside the function: value 4000, log lines N    (N ≥ 4000; any such N is permitted)
after the call: value 4000, log lines 4000
```

`updateAndGet` is a CAS loop that calls the function again whenever another thread changed the value first, so every one of the 4,000 updates is applied exactly once, but the function, and the log line inside it, can run more than once per update. How many extra lines appear depends on how the threads interleave in that run. Logging the returned value after the call gives exactly one line per update.

**Full explanation.** The lab runs this class in a child JVM and asserts both values, the second count, and only "at least 4,000" for the first [Lab: Q12OutputsTest.q12_15](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java). The two halves of the answer come from the same loop.

*Why the value is exactly 4,000.* Each `updateAndGet` returns only after one CAS from the value its function saw to that value plus one succeeded, and a CAS succeeds only if no other update landed in between ([Q12.13](#q12-13)). So the 4,000 calls install 4,000 increments, one each, in some order; no update is lost and none is applied twice. [§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)'s lab asserts the same invariant over 20 repetitions in each of 3 runs [Lab: AtomicCountersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/AtomicCountersTest.java).

*Why the line count is only bounded below.* The Javadoc: "The function should be side-effect-free, since it may be re-applied when attempted updates fail due to contention among threads" [Doc: Java 25 API, AtomicInteger](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/AtomicInteger.html). The JDK 25 loop reads `prev`, computes `next = f(prev)`, tries `weakCompareAndSetVolatile(prev, next)`, and if the value has changed meanwhile, computes again from the new value [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java) (`updateAndGet`). Every successful update ran the function at least once, so N ≥ 4,000. Every lost round adds one more line, and nothing bounds the number of lost rounds, so the specification gives no upper limit. 4,000 itself is permitted (a run in which the threads never collide, for example on one CPU), and the program cannot promise any particular number. In three plain manual runs on 2026-12-25 (JDK 25.0.5.1, 4 CPUs) the first line said 7,291, 8,910 and 8,576 log lines; the `add` to the log inside the function widens the window between the read and the CAS, so more rounds are lost than with a bare `x -> x + 1` (§5 observed 4,000 to 5,363 calls for that function). Those numbers are an observation, not part of the answer (STYLE-GUIDE §7.5).

*Why the second count is exact.* There the function is pure, and the side effect runs once per call, after `updateAndGet` has returned the value it installed. Re-applied functions cost nothing visible when they have no effects, which is what the Javadoc asks for.

**Follow-ups an interviewer will ask.**
- *Could a log line show a value that the counter never had?* No, every line shows a value the function was given, which the variable held at that moment; but the same `"incrementing 17"` can appear several times, and a line does not mean that its increment was the one installed. That is what makes such logs misleading in an incident.
- *What if the function sends an e-mail or calls a payment API?* The same multiplication: under contention, some updates send two or more. Keep the decision in the function and the action after the call, keyed by the returned value, as in the second half; or, if the action must happen exactly once per state change, use a CAS from "not done" to "done" and let only the winner act ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)'s `Lease`) [Lab: FieldUpdaterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s05/FieldUpdaterTest.java).
- *Does a single-threaded unit test catch this?* Never: with one thread no CAS fails, so the function runs exactly once per update and the test sees 4,000. Only concurrent callers create retries, which is why the lab starts its threads behind a barrier.
- *Is `ConcurrentHashMap.compute` the same?* No: "the entire method invocation is performed atomically. The supplied function is invoked exactly once per invocation of this method", and other updates "may be blocked while computation is in progress" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html) (`compute`), because it locks the bin while the function runs ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes), [Q12.21](#q12-21)). The atomic classes retry instead of locking, which is why their function may run again.

**Trap to avoid.** Answering "4,000 lines", or "fewer than 4,000 because some updates are lost". The updates are never lost and the lines are never fewer; it is the function that may run more often than the updates.

</details>

<a id="q12-16"></a>
### Q12.16 · Concept · `VarHandle` access modes: plain, opaque, acquire/release and volatile, and why application code rarely needs them

An interviewer asks: "A `VarHandle` lets you read and write a field in plain, opaque, acquire/release or volatile mode. What does each mode guarantee, where does the JDK use the weak ones, and should a service team ever write `setRelease` or `getOpaque`?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The modes add guarantees in steps. Plain is an ordinary field access: atomic only for references and values up to 32 bits, with no ordering seen by other threads. Opaque is atomic for every type and coherent for that one variable, but orders nothing around it. Release/acquire adds one-way publication: a reader whose `getAcquire` sees a `setRelease` also sees everything the writer did before it. Volatile adds one total order over all volatile accesses, exactly what a `volatile` field gives. The weak modes exist for library code (queues, futures, the atomic classes' `lazySet`) that has proved it needs less than volatile. Application code should use `volatile`, the atomic classes and locks: the JLS's happens-before rules cover only those, the weak modes are defined only in the Javadoc, and a mode that is too weak can pass every test on x86 and fail on ARM.

**Full explanation.** The `VarHandle` Javadoc defines the ladder in one paragraph [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java) [Doc: Java 25 API, VarHandle](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/invoke/VarHandle.html):

| Mode | Methods | The Javadoc's guarantee | Who uses it |
|---|---|---|---|
| Plain | `get`, `set` | "bitwise atomic only for references and for primitive values of at most 32 bits", "no observable ordering constraints with respect to threads other than the executing thread" | data confined to one thread, or ordered by a later release or a lock |
| Opaque | `getOpaque`, `setOpaque` | "bitwise atomic and coherently ordered with respect to accesses to the same variable"; a write carries "no assurance of memory ordering effects with respect to other threads" | a progress or statistics value that no other variable depends on |
| Release / acquire | `setRelease`, `getAcquire` | "*Acquire* mode reads and their subsequent accesses are ordered after matching *Release* mode writes and their previous accesses" | one-way publication of an object or a slot (queues, futures) |
| Volatile | `getVolatile`, `setVolatile`, `compareAndSet` | "all *Volatile* operations are totally ordered with respect to each other" | the default; the same as a `volatile` field |

Three properties of the ladder matter in an interview.

*The modes are a library contract, not part of the JLS.* Chapter 17 of the JLS defines plain and `volatile` accesses, locks and `final` fields and nothing between them [Doc: JLS 25 chapter 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html); JEP 193 designed the modes "to be compatible with C/C++11 atomics without depending on a revised update to the Java Memory Model" [Doc: JEP 193](https://openjdk.org/jeps/193). So happens-before reasoning, the tool [11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before) teaches, applies to volatile and locks; for the weaker modes the Javadoc's sentences are all there is.

*The mode is chosen per access, not per field.* Access modes "override any memory ordering effects specified at the declaration site": `get` on a `volatile` field is a plain read [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). The atomic classes expose the same ladder, documented "with memory effects as specified by" each `VarHandle` mode: `getPlain`, `getOpaque`, `getAcquire`, `setRelease`, and the older `lazySet` (Java 6), which today is `setRelease` [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java).

*A too-weak mode fails on some hardware only.* In C2-compiled code on x86-64 the acquire and release barriers are "(empty encoding)", size 0, because the processor already keeps those orders; on AArch64 they emit `dmb` barrier instructions [Src: HotSpot jdk-25-ga, x86_64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/x86_64.ad) [Src: HotSpot jdk-25-ga, aarch64.ad](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/aarch64/aarch64.ad). An opaque read where an acquire was needed is a bug the JMM allows, x86 hides and ARM can show; [§6](#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes)'s Production scenario is that incident. The lab can only assert the guarantee of the correct pair: in 50 repetitions a reader that saw a `PriceList` through `getAcquire` always saw the three plain fields the writer set before `setRelease` [Lab: ReleaseAcquireTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/ReleaseAcquireTest.java). No test can show that a weaker mode is safe (STYLE-GUIDE §7.5).

Why application code rarely needs them: the saving is real only on a hot path of infrastructure code, it is invisible on x86, the proof is informal, and the handle API is easy to misuse (a call with the wrong static types compiles and fails at run time [Lab: CallSiteTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/CallSiteTypesTest.java)). Where a service needs atomic access to a field of many small objects, a `VarHandle` in volatile modes (`getAndAdd`, `compareAndSet`) is the legitimate use, as [§6](#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes)'s `CacheEntry` shows [Lab: FieldHandleTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/FieldHandleTest.java); the weak modes are a further step that needs a written ordering argument.

**Follow-ups an interviewer will ask.**
- *Where does the JDK itself rely on these modes?* The atomic classes, `FutureTask` and `ConcurrentLinkedQueue` keep `static final VarHandle` fields or call the internal `Unsafe` for their CAS and ordered writes [Lab: JdkUsageTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s06/JdkUsageTest.java); `lazySet` (`@since 1.6`), specified today "with memory effects as specified by `VarHandle#setRelease`" [Src: JDK 25, java.util.concurrent.atomic.AtomicInteger](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicInteger.java), is that release write in the atomic classes' API, for a producer that publishes a value it no longer touches.
- *What does `setRelease` promise about timing?* Nothing: release is about order ("prior loads and stores are not reordered after this access"), and only a reader that later acquires the value gets that order [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java). No mode, volatile included, promises "visible immediately" ([11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)).
- *And the fences?* `VarHandle.fullFence`, `acquireFence`, `releaseFence`, `loadLoadFence` and `storeStoreFence` order accesses around a point instead of on one variable [Src: JDK 25, java.lang.invoke.VarHandle](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/VarHandle.java); they are even further from application code than the modes.
- *Is a `VarHandle` faster than `AtomicInteger`?* No: both end in the same internal `Unsafe` CAS intrinsic, so one operation costs the same; the saving is the separate `AtomicInteger` object per field [Src: JDK 25, java.lang.invoke.VarHandleInts, generated from X-VarHandle.java.template](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/invoke/X-VarHandle.java.template) ([§6](#6-varhandle-atomic-access-to-fields-and-arrays-and-memory-ordering-modes)).

**Trap to avoid.** Calling opaque "a cheaper volatile", or reading `VarHandle.get` as safe because the field is declared `volatile`. Opaque orders nothing but its own variable, and the access mode, not the declaration, decides what a handle access guarantees.

</details>

<!-- /TASK: QB-M12-02 -->

<!-- TASK: QB-M12-03 -->
<a id="q12-17"></a>
### Q12.17 · Difference · `AtomicLong` vs `LongAdder` vs `LongAccumulator`: contention, `sum()` consistency and memory
<!-- ledger: data-storage-md-01-05 -->

An interviewer asks: "All three classes let many threads update one number without a lock. When would you pick each, what does `LongAdder.sum()` actually return while threads are still adding, and what do you pay for the adder's speed?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `AtomicLong` is one `volatile long` updated by CAS or fetch-and-add: exact reads, a result for every update (`incrementAndGet`), `compareAndSet`, but every writer contends for the same eight bytes. `LongAdder` is a base value plus a lazily grown array of padded cells: under contention each thread adds to its own cell, so writes scale, but `sum()` adds the cells one by one and "is NOT an atomic snapshot", an update gets no result back, and a contended adder keeps up to one padded cell per CPU. `LongAccumulator` is the same structure with any associative, commutative, side-effect-free function instead of `+` (a running maximum is `Long::max`). Use the adder or accumulator for statistics that many threads write and few read, and `AtomicLong` for sequence numbers, limits and any logic that needs the value of its own update.

**Full explanation.** The three differ in where the bits live, and everything else follows from that.

| | `AtomicLong` | `LongAdder` | `LongAccumulator` |
|---|---|---|---|
| State | one `volatile long` | `base` plus `Cell[]`, each cell `@Contended` | the same as `LongAdder`, plus the function and identity |
| A write under contention | every thread updates the same variable | a failed CAS on `base` moves the thread to a cell chosen by its probe | the same, with the function applied |
| A read | `get()`: exact | `sum()`: `base` plus each cell, not a snapshot | `get()`: the same caveat |
| Per-update result, CAS | `incrementAndGet`, `getAndAdd`, `compareAndSet`, `updateAndGet` | none (`void increment()`, `void add(long)`) | none (`void accumulate(long)`) |
| Memory | one object | grows to the power of two at or above the CPU count, padded cells, never shrinks | the same |
| Right for | sequence numbers, CAS logic, limits | counters and sums for metrics | maximum, minimum, any commutative fold |

How each row is backed:
- *Writes.* `LongAdder.add` tries one CAS on `base`; only if cells exist or that CAS failed does it use a cell, and the table "is initialized to size 2" on first contention and doubles "until reaching the nearest power of two greater than or equal to the number of CPUS" [Src: JDK 25, java.util.concurrent.atomic.Striped64](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/Striped64.java). So an uncontended adder costs one CAS, like the atomic. `AtomicLong.incrementAndGet` is a fetch-and-add that every thread runs on the same cache line ([Q12.13](#q12-13)). In [§7](#7-contention-longadder-striping-and-false-sharing-contended)'s one manual timing run (4 CPUs), 4 threads × 20 million increments took 2.2–2.5 s on one `AtomicLong` and 0.23–0.27 s on one `LongAdder`: an observation of one machine, not a number to quote.
- *Reads.* The Javadoc: "The returned value is NOT an atomic snapshot; invocation in the absence of concurrent updates returns an accurate result, but concurrent updates that occur while the sum is being calculated might not be incorporated" [Doc: Java 25 API, LongAdder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAdder.html). After the writers are joined it is exact: 8 threads × 10,000 increments read 80,000 in 20 of 20 repetitions [Lab: LongAdderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/LongAdderTest.java). `sumThenReset()` on a live adder can lose or double-count updates at the boundary [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java).
- *Results.* An adder's methods return `void`, so a thread cannot learn which value its own increment produced; two threads that each "take the next number" from an adder can read the same `sum()`. That is why `AtomicLong` stays right for sequence numbers and for compare-and-set logic.
- *The function.* `LongAccumulator`'s function "should be side-effect-free, since it may be re-applied when attempted updates fail due to contention", and the order of accumulation "is not guaranteed", so only an associative, commutative function gives a predictable result; `new LongAdder()` "is equivalent to `new LongAccumulator((x, y) -> x + y, 0L)`" [Doc: Java 25 API, LongAccumulator](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAccumulator.html). The lab's `RequestStats` uses adders for count and total and `LongAccumulator(Long::max, 0L)` for the maximum; 8 threads recording 1 to 8,000 always leave 8,000, 32,004,000 and 8,000 [Lab: RequestStatsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/RequestStatsTest.java).
- *Memory.* Each cell is padded so that its `value` sat 144 bytes into the object on a default JVM [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java), and cells are never removed [Src: JDK 25, java.util.concurrent.atomic.Striped64](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/Striped64.java). One adder per metric is cheap; one per map key with unbounded keys is a heap problem ([§7](#7-contention-longadder-striping-and-false-sharing-contended), failure modes).

The Javadoc's own rule of thumb: an adder "is usually preferable to `AtomicLong` when multiple threads update a common sum that is used for purposes such as collecting statistics, not for fine-grained synchronization control" [Doc: Java 25 API, LongAdder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAdder.html).

**Follow-ups an interviewer will ask.**
- *Is a `LongAdder` slower than an `AtomicLong` when there is no contention?* Not meaningfully: with no failed CAS it never creates cells and does one CAS on `base` [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java). Its costs are the reads and the memory once contended, so the choice is about how the value is used, not about speed alone.
- *Can I enforce "at most 1,000 requests in flight" with a `LongAdder`?* No: `if (adder.sum() < 1000) adder.increment()` reads a non-snapshot and then acts on it, so under load the limit is exceeded by about the number of threads in that gap ([§7](#7-contention-longadder-striping-and-false-sharing-contended), "An adder used for control"). A `Semaphore` ([§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)) or an `AtomicLong` with a `compareAndSet` loop gives an exact limit.
- *What happens with `new LongAccumulator((x, y) -> x - y, 0)`?* The result depends on how updates were grouped into cells and the order `get()` combined them, which the Javadoc leaves unspecified; subtraction is neither associative nor commutative, so the value is not predictable [Doc: Java 25 API, LongAccumulator](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/atomic/LongAccumulator.html).
- *In a Spring Boot service, do I write adders myself?* Usually not: request counts and timings belong in Micrometer meters, which are [44](44-observability-logging-metrics-slos.md)'s. Adders remain the tool for an in-process hot counter that is not a published metric.

**Trap to avoid.** Saying "`LongAdder` is a faster `AtomicLong`, always use it". It is a different contract: no exact read while writers run, no per-update result and no compare-and-set, bought with memory. And the opposite trap: "`sum()` may return garbage". It returns a value built only from real updates, and it is exact once writes have stopped.

</details>

<a id="q12-18"></a>
### Q12.18 · Concept · False sharing: cache lines, padding, `@Contended`, and why the annotation does nothing in your code by default
<!-- ledger: data-storage-md-01-14 -->

An interviewer asks: "Each worker thread increments only its own slot of a shared `long[]`. Nothing is shared, yet adding threads makes it slower. Explain what is happening, how you would confirm it, and whether `@Contended` would fix it in your service."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** That is false sharing. Caches move whole lines (64 bytes in HotSpot's x86-64 and AArch64 definitions), and a core must own a line exclusively to write it. Neighbouring `long`s share a line, so threads writing "their own" slots still pass the line back and forth on every write, exactly as if they wrote one variable. It costs only time, never correctness: the JLS forbids one element's update from interfering with another's. The fix is to put each hot value on its own line: separate objects per thread, slots spaced at least 128 bytes apart, or padding. `@Contended` is the JDK's padding directive, but it is the JDK-internal `jdk.internal.vm.annotation.Contended`, which `java.base` does not export, and HotSpot ignores it on application classes unless the JVM runs with `-XX:-RestrictContended`, silently. Hand padding with seven dummy `long`s is fragile too, because HotSpot chooses the field order.

**Full explanation.** *The mechanism.* A coherence protocol lets many cores hold a copy of a line for reading but only one hold it for writing; a write by another core first invalidates the other copies. JEP 142 states the effect: "Memory contention occurs when two memory locations that are in use by two different cores end up on the same cache line and at least one of the cores is performing writes" [Doc: JEP 142](https://openjdk.org/jeps/142). HotSpot defines `DEFAULT_CACHE_LINE_SIZE` as 64 on x86 and AArch64 and pads by twice that by default, because "adjacent cache line prefetchers on some hardware may pull two cache lines on access" [Src: HotSpot jdk-25-ga, globalDefinitions_x86.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/globalDefinitions_x86.hpp) [Src: HotSpot jdk-25-ga, globalDefinitions_aarch64.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/aarch64/globalDefinitions_aarch64.hpp). In [§7](#7-contention-longadder-striping-and-false-sharing-contended)'s one manual timing run (4 CPUs, 4 threads × 20 million increments), four adjacent elements of an `AtomicLongArray` took 2.9–3.5 s and four elements 128 bytes apart 0.55–0.61 s: the direction is the point, not the numbers. The Java language guarantees that "updates to one field or element must not interact with reads or updates of any other field or element" [Doc: JLS §17.6](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.6), so false sharing is a performance question only.

*How to confirm it.* No Java tool names it: there is no lock and no failed CAS, and a CPU profile shows time in plain stores that look trivial. On Linux, `perf c2c` ("Cache To Cache") exists to "track down the cacheline contentions" from hardware load and store events [Doc: Linux perf-c2c(1)](https://github.com/torvalds/linux/blob/master/tools/perf/Documentation/perf-c2c.txt); it needs the host's performance counters, which containers often do not expose. The practical confirmation is a JMH benchmark at the production core count that compares the current layout with a spaced one ([10 §4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)).

*Why `@Contended` does nothing in your code by default.* Three facts, each checked in the lab:
1. The annotation lives in `jdk.internal.vm.annotation`, which `java.base` does not export, so compiling against it needs `--add-exports java.base/jdk.internal.vm.annotation=ALL-UNNAMED` [Lab: JdkContendedUsageTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/JdkContendedUsageTest.java). Java 8 had it as `sun.misc.Contended`.
2. HotSpot's class file parser honours it only for privileged classes (boot or platform loader) unless `RestrictContended` ("Restrict @Contended to trusted classes", default `true`) is turned off [Src: HotSpot jdk-25-ga, classFileParser.cpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/classfile/classFileParser.cpp) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp).
3. Ignored means ignored without a message: a probe class with `@Contended("g") long a, b`, `@Contended long c` and a plain `long d` had four fields 8 bytes apart on a default JVM, and with `-XX:-RestrictContended` `a` and `b` stayed adjacent (same group) while `c` and `d` were at least 128 bytes away [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java).

The JDK's own classes are trusted, which is why `LongAdder`'s `Striped64.Cell` and `ConcurrentHashMap`'s `CounterCell` are padded: a cell's `value` sat at offset 144 on a default JVM [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java) [Src: JDK 25, java.util.concurrent.atomic.Striped64](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/Striped64.java).

*Why hand padding is fragile.* The JVM decides the field layout. In the lab, a class declaring `volatile int a`, then `long p1` to `p7`, then `volatile int b` had `a` placed at offset 12, in the gap after the header and *before* the longs, and `b` at 72: the two hot fields ended 60 bytes apart, inside one 64-byte line [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java). Padding also protects only the fields inside one object, not the object's neighbours in the heap.

So, for the interviewer's `long[]`: give each worker its own object holding its counter (separate allocations are rarely adjacent, though nothing guarantees it), or space the slots at least 16 `long`s (128 bytes) apart, or, if the slots are really one total, use a `LongAdder`, whose cells are already padded ([Q12.17](#q12-17)).

**Follow-ups an interviewer will ask.**
- *Why 128 bytes and not 64?* Because of adjacent-line prefetching, as HotSpot's own comment says; `ContendedPaddingWidth` defaults to 128 for that reason [Src: HotSpot jdk-25-ga, globalDefinitions_x86.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/cpu/x86/globalDefinitions_x86.hpp) [Src: HotSpot jdk-25-ga, globals.hpp](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/hotspot/share/runtime/globals.hpp).
- *Should we run production with `-XX:-RestrictContended`?* Only with a measured gain and a test that checks the layout, because the flag must be in every launch configuration and nothing warns when it is missing; the padding also costs memory per instance ([§7](#7-contention-longadder-striping-and-false-sharing-contended), "Padding that is silently not there"). Most services never need it: per-thread objects or the JDK's padded classes solve the common cases.
- *Does `-XX:-EnableContended` remove the padding from `LongAdder`?* Not on a default JVM in the lab: `Striped64$Cell` came from the CDS archive with its padded layout, and only with `-Xshare:off` did its `value` move to offset 16 [Lab: ContendedLayoutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s07/ContendedLayoutTest.java).
- *Is the `AtomicLong` counter of the same service false sharing too?* No, that is true sharing: all threads write the same variable. The cure is different (spread the variable, `LongAdder`), and padding would not help it.

**Trap to avoid.** Recommending `@Contended` as the fix without saying that it is internal, unexported and ignored for application classes by default, or calling false sharing a race. It never changes a result; it only makes independent writes as slow as shared ones.

</details>

<a id="q12-19"></a>
### Q12.19 · Concept · How `ConcurrentHashMap` works since Java 8: CAS into empty bins, locking the first node, tree bins, cooperative resize and counter cells
<!-- ledger: core-java-240-08-09, honeywell-optum-md-01-19 -->

An interviewer asks: "Walk me through how `ConcurrentHashMap` handles a `get` and a `put` in Java 8 and later. Where does it lock, where does it not, and what happens when the table has to grow?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It is a `volatile` power-of-two array of bins, like `HashMap`'s, built so that reads never lock and a write locks at most one bin. `get` spreads the hash, reads the bin with acquire semantics and walks it, with no lock at all. `put` into an empty bin is one CAS; into an occupied bin it takes the `synchronized` monitor of the bin's first node, checks that the node is still first, and appends or replaces. A bin that reaches 8 nodes becomes a red-black `TreeBin` once the table has at least 64 bins. When the count passes three quarters of the table, threads move bins to a table twice as large in strides, leave a `ForwardingNode` in each moved bin, and any writer that meets one helps. The count is a `baseCount` plus `@Contended` counter cells, like a `LongAdder`. It is not "a synchronized `HashMap`", it forbids `null` keys and values, and it has atomic per-key `compute` and `merge`. The Java 5–7 design with locked segments is gone.

**Full explanation.** The source's design notes and the lab back each step [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java):

1. **Hashing.** `spread(h)` is `(h ^ (h >>> 16)) & HASH_BITS`: the high bits are folded into the low ones, as in `HashMap` ([04 §3](04-java-collections-internals.md#3-hashmap-internals)), and the sign bit is cleared, because negative hashes mark special nodes: `MOVED` (−1) for forwarding nodes, `TREEBIN` (−2) for tree roots, `RESERVED` (−3) for the placeholders of `computeIfAbsent` and `compute`.
2. **`get`.** The table is `transient volatile Node<K,V>[]`, a bin is read with `getReferenceAcquire`, and `Node.val` and `Node.next` are `volatile`. `get` walks the bin, and a special node's `find` continues the search (into the new table, or the tree). While a slow `compute` on key `a` was running, `get(a)` returned the old value at once [Lab: BinLockTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/BinLockTest.java). The guarantee: an update "bears a *happens-before* relation with any (non-null) retrieval for that key reporting the updated value" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html).
3. **`put` into an empty bin.** "Insertion (via put or its variants) of the first node in an empty bin is performed by just CASing it to the bin. This is by far the most common case for put operations under most key/hash distributions." A lost CAS just retries the loop.
4. **`put` into an occupied bin.** "We do not want to waste the space required to associate a distinct lock object with each bin, so instead use the first node of a bin list itself as a lock. Locking support for these locks relies on builtin 'synchronized' monitors." After locking, the writer must "validate that it is still the first node after locking it, and retry if not". In the lab, with keys `a` and `b` forced into one bin, a `put(b)` during a slow `compute(a)` was `BLOCKED` on a monitor named `java.util.concurrent.ConcurrentHashMap$Node@…`, while a `put` to another bin completed [Lab: BinLockTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/BinLockTest.java). The notes estimate the "Lock contention probability for two threads accessing distinct elements" at "roughly 1 / (8 * #elements)" under random hashes.
5. **Tree bins.** At `TREEIFY_THRESHOLD` (8) nodes a bin becomes a `TreeBin`, unless the table has fewer than `MIN_TREEIFY_CAPACITY` (64) bins, when the table is doubled instead. Writers to the tree hold the bin monitor and also wait for readers through the `TreeBin`'s own `lockState`; readers "need never block", because while a writer holds the tree they walk the `next` links as a list.
6. **Resize.** When the count reaches `sizeCtl` (three quarters of the length), a thread starts `transfer` into a table twice as large. Threads claim strides of bins (at least 16) through `transferIndex`, from the top down; each moved bin gets a `ForwardingNode` with hash `MOVED`. A writer that meets one calls `helpTransfer` and moves bins itself; a reader follows it to the new table. Nodes whose `next` does not change are reused, so a reader still walking an old bin sees a whole list. While 20,000 keys were inserted (several resizes), an iterator over the first 1,000 returned each exactly once and never threw [Lab: WeaklyConsistentIterationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/WeaklyConsistentIterationTest.java).
7. **Counting.** `addCount` CASes `baseCount`, and once threads collide uses an array of `@Contended` `CounterCell`s, a padded cell "Adapted from LongAdder and Striped64"; `size()` and `mappingCount()` sum them ([Q12.23](#q12-23) is what that means for callers). The same call checks the resize threshold, so the thread whose insert crosses it starts the resize.

The atomic per-key operations sit on the same bin lock: `compute`, `computeIfAbsent`, `computeIfPresent` and `merge` run their function while holding the bin, so "The entire method invocation is performed atomically" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html); 8 threads × 10,000 `merge` increments over 16 keys always totalled 80,000 [Lab: AtomicUpdatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/AtomicUpdatesTest.java). Two ideas that interview material from the Java 6 years still repeats are wrong today. Java 5 to 7 divided the table among `Segment`s, each a `ReentrantLock`, with `concurrencyLevel` (default 16) choosing how many [Src: jdk7u, ConcurrentHashMap](https://github.com/openjdk/jdk7u/blob/master/jdk/src/share/classes/java/util/concurrent/ConcurrentHashMap.java); since Java 8, `concurrencyLevel` is only a sizing hint and the `Segment` class survives for serialization compatibility. And "a synchronized `HashMap`" describes `Collections.synchronizedMap`, one lock for every call, which is the opposite design ([Q12.20](#q12-20)). `null` keys and values throw `NullPointerException` [Lab: NullsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/NullsTest.java), for the reason [Q12.23](#q12-23) gives.

**Follow-ups an interviewer will ask.**
- *Why `synchronized` on a node rather than a `ReentrantLock` per bin?* The source says it: a lock object per bin would cost space, and the first node already exists. Bin locks are held briefly and rarely contended, which is the case monitors handle well; the price is that a thread waiting for a bin is `BLOCKED` and cannot be interrupted or time out ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)), which matters when a `compute` function is slow ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes), failure modes).
- *Can a `get` ever wait?* Not for a lock. During a resize it may follow a `ForwardingNode` into the new table, and in a `TreeBin` that a writer holds it walks the list instead of the tree, slower but never blocked [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java).
- *What does a thread dump of a contended `ConcurrentHashMap` look like?* Threads `BLOCKED` "waiting to lock" a `java.util.concurrent.ConcurrentHashMap$Node` (or a `ReservationNode` when the key was absent), owned by a thread whose stack is inside your `compute` function ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) [Lab: BinLockTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/BinLockTest.java).
- *What makes it degrade?* Many keys with one hash code: one bin, one lock, and tree searches that stay short only for `Comparable` keys. That is a key-design bug, and with keys taken from requests, a denial-of-service risk ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes), best practices).

**Trap to avoid.** Describing segments and `concurrencyLevel` as the current design, or saying "it locks on every write". Since Java 8 the commonest write, into an empty bin, takes no lock at all, and the others lock one bin's first node.

</details>

<a id="q12-20"></a>
### Q12.20 · Difference · Design · `ConcurrentHashMap` vs `Collections.synchronizedMap` vs `Hashtable` for a shared cache: lock granularity, compound actions and iteration
<!-- ledger: core-java-240-08-10, core-java-240-08-05, core-java-240-08-06 -->

An interviewer asks: "You need an in-process cache that every request thread reads and that misses fill. A colleague proposes `Collections.synchronizedMap(new HashMap<>())`, another `Hashtable`, a third `ConcurrentHashMap`. Compare them for this job, and tell me when the single-lock maps are actually the right choice."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `Hashtable` and `synchronizedMap` are the same design: one monitor for the whole map, taken by every `get`, every `put` and every other call, so request threads take turns even to read; compound actions (`get` then `put`) and iteration are safe only if the caller holds that same monitor around them. `ConcurrentHashMap` never locks on reads, locks at most one bin per write, has atomic per-key operations (`computeIfAbsent`, `merge`, `putIfAbsent`) and weakly consistent iterators that never throw. For a shared cache that is the right base, with the miss written as one `computeIfAbsent` and a bound on its size. A single lock wins only when several keys must change together, or a reader must see the whole map in one consistent state: that is the one thing `ConcurrentHashMap` cannot do, because it has no lock over the whole table.

**Full explanation.** The basic comparison of the three (nulls, legacy status, iterator kinds) is [Q04.12](04-java-collections-internals.md#q04-12); this answer is about using them from many threads.

| For a shared cache | `Hashtable` | `Collections.synchronizedMap(m)` | `ConcurrentHashMap` |
|---|---|---|---|
| Lock granularity | the table's own monitor, on every access and update method | the wrapper's monitor (`mutex` is the wrapper), on every method | none for reads; a CAS into an empty bin, otherwise one bin's first node |
| Readers while a writer runs | wait | wait | proceed, and see the last completed update |
| A miss: check, load, store | atomic only inside `synchronized (table)` | atomic only inside `synchronized (wrapper)` | `computeIfAbsent`: atomic per key, loader runs once per miss |
| Iteration | must hold the monitor (its `Enumeration` and iterators are not locked) | "imperative" to hold `synchronized (wrapper)` | weakly consistent, never `ConcurrentModificationException`, no lock |
| Change several keys as one step | yes, under the one monitor | yes, under the one monitor | no: no whole-table lock exists |
| `null` keys or values | no | whatever the wrapped map allows (a `HashMap` allows them) | no |

How each row is backed. `Hashtable`'s methods are declared `synchronized` [Src: JDK 25, java.util.Hashtable](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Hashtable.java), and `SynchronizedMap` wraps every delegated call in `synchronized (mutex)`, with `mutex = this` unless one is passed in [Src: JDK 25, java.util.Collections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Collections.java). For iteration the Javadoc says: "It is imperative that the user manually synchronize on the returned map when traversing any of its collection views", inside `synchronized (m)`, with the reminder "Synchronizing on m, not s!" [Doc: Java 25 API, Collections.synchronizedMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Collections.html#synchronizedMap(java.util.Map)); [§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues)'s lab shows the same rule for the list wrapper: an iterator between two `next()` calls holds no lock, another thread's `add` completes, and the next `next()` throws `ConcurrentModificationException` [Lab: SynchronizedListTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SynchronizedListTest.java). `ConcurrentHashMap`'s side is [Q12.19](#q12-19): a `get` is never blocked, a `put` to another bin completes during a slow `compute` [Lab: BinLockTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/BinLockTest.java), 16 threads missing on one key run the loader once [Lab: AtomicUpdatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/AtomicUpdatesTest.java), and iteration during 20,000 inserts never throws [Lab: WeaklyConsistentIterationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/WeaklyConsistentIterationTest.java). The map has "*not* any support for locking the entire table in a way that prevents all access" [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html).

Two corrections to what is often said. "`ConcurrentHashMap` uses lock striping over 16 segments" describes Java 5 to 7; since Java 8 the unit is the bin ([Q12.19](#q12-19)) [Src: jdk7u, ConcurrentHashMap](https://github.com/openjdk/jdk7u/blob/master/jdk/src/share/classes/java/util/concurrent/ConcurrentHashMap.java). And a synchronized map is not "safe to iterate because it is synchronized": only its single calls are.

*The design for the cache.*
1. A `ConcurrentHashMap` whose miss is `cache.computeIfAbsent(id, source::load)`, so concurrent misses for one key cause one load, and a `null` or an exception from the loader caches nothing ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)'s `ProductCache`) [Lab: AtomicUpdatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/AtomicUpdatesTest.java).
2. The loader runs under the bin lock, so only a short, bounded load belongs there; a remote call that can take seconds goes outside the map behind a placeholder future per key ([Exercise 12.3](#ex12-3)).
3. A bound: the map never evicts, so a cache keyed by request data needs a size or time limit, which a cache library provides; Spring's caching abstraction over such a library is [21](21-spring-boot-actuator-and-operations.md)'s.

*When one lock is right.* An invariant across keys, for example "a reservation and the matching seat count change together", or a reader that needs a consistent view of the whole map (an audit, a checksum). Then a `synchronizedMap`, or better a private lock object and a plain `HashMap` that nothing else can reach, with every multi-key action inside the lock and slow work done on a copy. `Hashtable` adds nothing over that and is a legacy class ([Q04.12](04-java-collections-internals.md#q04-12)).

**Follow-ups an interviewer will ask.**
- *Can I write `synchronized (chm) { … }` to update two keys of a `ConcurrentHashMap` together?* It compiles and excludes nothing: the map's own methods never lock the map object, so other threads' `put`s run straight through ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)) [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html). Either keep both values under one key (an immutable record replaced with `compute`), or use a map with one lock.
- *Is `Collections.synchronizedMap(new ConcurrentHashMap<>())` the best of both?* No: the wrapper's monitor serializes every call again, so reads wait as with any synchronized map, and multi-key atomicity still requires callers to hold the wrapper's lock.
- *Which one when contention is low?* Any of them is correct, and the difference in speed may not matter; `ConcurrentHashMap` still wins on its atomic per-key methods and its iteration, which remove two classes of bugs regardless of load.

**Trap to avoid.** Treating "thread-safe" as one property. All three are thread-safe per call; they differ in what is atomic beyond one call, whether readers wait, and whether iteration needs your lock. Choosing by "it is synchronized, so it is safe" leaves the check-then-act and the unlocked iteration in place.

</details>

<a id="q12-21"></a>
### Q12.21 · Output · `computeIfAbsent` whose loader puts into the same map: what happens in Java 25?
<!-- ledger: data-storage-md-01-06 -->

A memoized Fibonacci caches every value in a map, and the loader of key `n` calls `fib(n - 1)` and `fib(n - 2)`, which call `computeIfAbsent` on the same map. `run` calls `fib(n)` and returns the result or the exception's `toString()`, followed by `", cached "` and the map's `size()`; each line uses a new, default-sized map. `OutsideMemo` (in the Code part) computes outside the map and stores with `putIfAbsent`. This `main` runs single-threaded on JDK 25. What does it print?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_21.java
    public static void main(String[] args) {
        System.out.println("ConcurrentHashMap fib(13): " + run(new Memo(new ConcurrentHashMap<>()), 13));
        System.out.println("ConcurrentHashMap fib(14): " + run(new Memo(new ConcurrentHashMap<>()), 14));
        System.out.println("ConcurrentHashMap fib(20): " + run(new Memo(new ConcurrentHashMap<>()), 20));
        System.out.println("HashMap fib(20): " + run(new Memo(new HashMap<>()), 20));
        System.out.println("loaded outside the map fib(20): " + run(new OutsideMemo(new ConcurrentHashMap<>()), 20));
    }

    // The loader of key n calls fib(n - 1) and fib(n - 2), which call computeIfAbsent on the same map.
    static final class Memo implements Fibonacci {

        private final Map<Integer, Long> cache;

        Memo(Map<Integer, Long> cache) {
            this.cache = cache;
        }

        @Override
        public long fib(int n) {
            if (n < 2) {
                return n;
            }
            return cache.computeIfAbsent(n, k -> fib(k - 1) + fib(k - 2));
        }

        @Override
        public int cached() {
            return cache.size();
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).**

```text
ConcurrentHashMap fib(13): 233, cached 12
ConcurrentHashMap fib(14): java.lang.IllegalStateException: Recursive update, cached 12
ConcurrentHashMap fib(20): java.lang.IllegalStateException: Recursive update, cached 0
HashMap fib(20): java.util.ConcurrentModificationException, cached 1
loaded outside the map fib(20): 6765, cached 19
```

Every `Memo` call breaks the Javadoc rule that the function "must not modify this map during computation", but `ConcurrentHashMap` notices only when a nested call, or a resize, reaches the bin the outer call has reserved: never for `fib(13)`, at the resize for `fib(14)`, and at once for `fib(20)`, whose keys 20 and 4 share a bin. `HashMap` checks after each function returns that the map did not change, so its second-innermost call already throws. Loading outside the map is always correct.

**Full explanation.** The lab runs this class in a child JVM and asserts the five lines [Lab: Q12OutputsTest.q12_21](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java). The program is single-threaded, so the output is deterministic; it depends on JDK 25's implementation (a default table of 16 bins, `Integer` keys whose hash is their value), which is exactly the problem with relying on it.

How `computeIfAbsent` handles an absent key, from the JDK 25 source [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java): if the bin is empty, it creates a `ReservationNode`, locks it, CASes it into the bin, runs the function while holding it, and finally replaces it with the real node (or with nothing, if the function threw or returned `null`); only after that does `addCount` count the mapping and, past the threshold (12 of 16), start a resize. A nested call from the same thread can enter the reserved bin, because monitors are reentrant, and when it finds a `ReservationNode` at the head it throws `IllegalStateException("Recursive update")`. The resize, `transfer`, throws the same exception when it meets a `ReservationNode`.

Line by line:
1. **`fib(13)`.** The outer call reserves bin 13, its function calls into key 12, which reserves bin 12, and so on down to key 2. Keys 2 to 13 fall into 12 different bins, so no nested call meets a reservation. The innermost loader finishes first and each mapping is added as its call returns; the 12th addition reaches the threshold of 12 only when the last reservation, key 13, has just been replaced by its node, so the resize meets no reservation. Result 233 with 12 entries, and nothing reported that the rule was broken.
2. **`fib(14)`.** The same nesting, one level deeper. When the call for key 13 adds the 12th mapping, the reservation for key 14 is still in bin 14, because its function has not returned. The resize starts, walks the old table from the top, puts a forwarding node into the empty bin 15, meets the reservation in bin 14 and throws. The exception passes through the outer function, so key 14 is not stored; keys 2 to 13 were already stored and stay: 12 entries.
3. **`fib(20)`.** The calls reserve bins 20 & 15 = 4, then 3, 2, 1, 0, 15, … down to bin 5 for key 5. Then the call for key 4 lands in bin 4, which holds key 20's reservation: "Recursive update", before any loader has finished, so every reservation is removed and the map is empty.
4. **`HashMap`.** Since Java 9, `HashMap.computeIfAbsent` saves `modCount`, runs the function, and throws `ConcurrentModificationException` (no message) if the count changed [Src: JDK 25, java.util.HashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/HashMap.java) [Src: JDK 9, HashMap](https://github.com/openjdk/jdk/blob/jdk-9%2B181/jdk/src/java.base/share/classes/java/util/HashMap.java). The innermost call, for key 2, modifies nothing inside its function (`fib(1) + fib(0)` touch no map) and stores 1; its caller, for key 3, sees that the map changed during its function and throws. One entry remains.
5. **`OutsideMemo`.** It calls `get`, and on a miss computes `fib(n - 1) + fib(n - 2)` *before* touching the map, then stores with `putIfAbsent`: no map method runs a function that modifies the map, so keys 2 to 20 are all stored.

The [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes) lab pins down the same detection with keys forced into chosen bins: the same key, or another key in the same empty bin, throws; another key in a non-empty bin is inserted and then the outer call throws; another bin is not detected at all [Lab: RecursiveUpdateTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/RecursiveUpdateTest.java). The table size changes where the keys land, so it changes the outcome without making the code correct: with `new ConcurrentHashMap<>(64)` (128 bins, threshold 96), the same `Memo` computes `fib(90)` without any exception [Lab: Q12OutputsTest.q12_21_largerTableHidesTheRecursion](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java).

Java 8 behaved differently. Its update loops had no branch for a `ReservationNode`, so a nested call that found one retried forever: the thread hung at 100% CPU instead of throwing [Src: jdk8u, ConcurrentHashMap](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/concurrent/ConcurrentHashMap.java). The exception exists since Java 9 [Src: JDK 9, ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-9%2B181/jdk/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java), and so does `HashMap`'s check; Java 8's `HashMap.computeIfAbsent` had none [Src: jdk8u, HashMap](https://github.com/openjdk/jdk8u/blob/master/jdk/src/share/classes/java/util/HashMap.java). The Javadoc documents the exception as a possibility ("may throw"), not a guarantee [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html).

The fix: never modify the map from inside one of its own functions. Compute first, then store.

**Code.**

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_21.java
    // The fix: compute outside any map call, then store with putIfAbsent. Two threads may both compute a value, but
    // the map is never modified from inside one of its own functions.
    static final class OutsideMemo implements Fibonacci {

        private final ConcurrentHashMap<Integer, Long> cache;

        OutsideMemo(ConcurrentHashMap<Integer, Long> cache) {
            this.cache = cache;
        }

        @Override
        public long fib(int n) {
            if (n < 2) {
                return n;
            }
            Long known = cache.get(n);
            if (known != null) {
                return known;
            }
            long value = fib(n - 1) + fib(n - 2);
            Long raced = cache.putIfAbsent(n, value);
            return raced != null ? raced : value;
        }

        @Override
        public int cached() {
            return cache.size();
        }
    }
```

**Follow-ups an interviewer will ask.**
- *Why not just give the map a bigger initial capacity, since that made `fib(90)` work?* Because the rule is still broken and the failure has only moved: any `n` whose keys reach the resize threshold or share a bin with a reserved key fails again, and on Java 8 that failure is a hang. A correct design must not depend on the table size.
- *With several threads, is the `Memo` version worse?* Yes, by the same mechanism: each nested call holds one bin's lock while it waits for another, so two threads whose recursions take bins in opposite orders can block each other, the lock-ordering problem of [§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection); and any other thread writing to a reserved bin waits for the whole recursion [Lab: BinLockTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/BinLockTest.java).
- *`OutsideMemo` can compute the same value twice under contention. Is that a bug?* Not here: `putIfAbsent` keeps the first value and every caller returns the stored one, and a pure computation done twice costs only time. When a load is expensive or must run once, store a placeholder future per key, which [Exercise 12.3](#ex12-3) builds.
- *Is recursion through `compute` or `merge` different?* No: both run their function under the bin lock, and `compute` has the same "Recursive update" checks in JDK 25 [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java).

**Trap to avoid.** Answering "it always throws `IllegalStateException`" or "it works, it is a concurrent map". The detection is a best-effort safety net that fires only when the nested call meets the locked bin; the same code returns a correct result, throws, or (on Java 8) hangs, depending on the key set and the table size.

</details>

<a id="q12-22"></a>
### Q12.22 · Output · Four threads `put` 10,000 distinct keys each into a shared `HashMap`: what can `size()` and the lookups show, and what changes with `ConcurrentHashMap`?
<!-- ledger: data-storage-md-01-06, honeywell-optum-md-01-19 -->

`fill` starts 4 daemon threads behind one `CyclicBarrier`; thread *t* puts the keys *t* × 10,000 to *t* × 10,000 + 9,999 (no key is shared). After joining them it counts with `get` how many of the 40,000 keys are present, and returns `size=… found=…`, or `exception <class>` if a writer threw, or `unfinished` if a thread did not end within 10 seconds. The program runs in a fresh JVM on a machine with several cores. What can each line print?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_22.java
    public static void main(String[] args) throws InterruptedException {
        System.out.println("HashMap: " + fill(new HashMap<>()));
        System.out.println("ConcurrentHashMap: " + fill(new ConcurrentHashMap<>()));
    }

    // Returns "size=<size()> found=<keys get() finds>", "exception <class>" or "unfinished".
    private static String fill(Map<Integer, Integer> map) throws InterruptedException {
        CyclicBarrier start = new CyclicBarrier(THREADS);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread[] writers = new Thread[THREADS];
        for (int t = 0; t < THREADS; t++) {
            int first = t * KEYS_PER_THREAD;
            writers[t] = daemon(() -> {
                try {
                    start.await();
                    for (int key = first; key < first + KEYS_PER_THREAD; key++) {
                        map.put(key, key);
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                }
            });
        }
        if (!finished(writers)) {
            return "unfinished";
        }
        if (failure.get() != null) {
            return "exception " + failure.get().getClass().getName();
        }
        AtomicInteger found = new AtomicInteger();
        Thread reader = daemon(() -> {
            for (int key = 0; key < THREADS * KEYS_PER_THREAD; key++) {
                if (map.get(key) != null) {
                    found.incrementAndGet();
                }
            }
        });
        return finished(reader) ? "size=" + map.size() + " found=" + found.get() : "unfinished";
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Only the second line is fixed:

```text
HashMap: size=S found=F    (permitted: any S and F from 0 to 40,000, not necessarily equal; or "exception <class>"; or "unfinished")
ConcurrentHashMap: size=40000 found=40000
```

The `HashMap` writers race on plain fields with no happens-before between them, so the JLS promises nothing: entries can be lost, `size` (a separately raced counter) can disagree with what `get` finds in either direction, and an exception or a stuck thread is not excluded. A result of exactly 40,000 is also permitted. `ConcurrentHashMap` makes every `put` atomic and visible, so all 40,000 keys are present and counted.

**Full explanation.** The lab runs the class in a child JVM and asserts the second line exactly and the first only against the permitted set [Lab: Q12OutputsTest.q12_22](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java); [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)'s probe asserts the same pair [Lab: HashMapRaceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/HashMapRaceTest.java).

*Why the `HashMap` line is only a set.* `HashMap.put` reads a bin, links a node, runs `++size` and may `resize()`, all on plain fields ([04 §3](04-java-collections-internals.md#3-hashmap-internals)). The writers have no happens-before edge between them, so this is a data race, and the JLS gives sequentially consistent behavior only to programs free of data races [Doc: JLS 25 §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5). Concretely, from the source: two threads adding to the same empty bin both read `null` and the second store overwrites the first (an entry lost); `++size` is a read-modify-write, so the count loses increments on its own ([11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)); and during a resize one thread can install the new table while another still links into the old one [Src: JDK 25, java.util.HashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/HashMap.java). Distinct keys do not help: keys of different threads still meet in bins and in the shared `size` and `table` fields. Because entries and the counter are lost independently, `size` can be above or below `found`. The `HashMap` Javadoc says what is required instead: if several threads use one map and at least one changes its structure, it "*must* be synchronized externally" [Doc: Java 25 API, HashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/HashMap.html).

*What it did in the lab.* Five manual runs on a 4-CPU container (JDK 25.0.5.1, 2026-12-26) printed `size=31886 found=31725`, `size=39539 found=23406`, `size=32388 found=35094`, `size=22616 found=36683` and `size=37454 found=29088`, so `found` was larger than `size` in two of them; §8's 10 runs (2026-12-24) all finished without an exception or a hang and lost entries every time. That is an observation, not part of the answer: another machine or JIT decision can produce 40,000 or something worse (STYLE-GUIDE §7.5).

*The classic worse outcome.* On Java 7 and earlier, `resize` moved each node to the head of its new bin, reversing every list; two threads reversing the same list could leave a cycle, and a `get` that entered it never returned: the "`HashMap` infinite loop at 100% CPU" [Src: jdk7u, HashMap](https://github.com/openjdk/jdk7u/blob/master/jdk/src/share/classes/java/util/HashMap.java). Since Java 8 the split keeps order ("preserve order"), which removes that particular cycle [Src: JDK 25, java.util.HashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/HashMap.java), but the map is still unsynchronized, which is why `unfinished` stays in the permitted set and every thread is a daemon.

*Why the `ConcurrentHashMap` line is exact.* Each `put` is a CAS into an empty bin or an update under the bin's monitor, and the count is kept in `baseCount` and counter cells updated atomically ([Q12.19](#q12-19)). Once the writers are joined, their updates happen-before the reader's `get`s (`Thread.join`, [11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)) and before `size()`, so all 40,000 keys are found and the count is exact: `size()` is an estimate only while updates are running ([Q12.23](#q12-23)).

**Follow-ups an interviewer will ask.**
- *Would `Collections.synchronizedMap(new HashMap<>())` also print 40,000?* Yes: every `put` and `get` runs under the wrapper's one monitor, which gives mutual exclusion and the happens-before edges that the plain map lacks [Src: JDK 25, java.util.Collections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Collections.java). It is correct, just serialized ([Q12.20](#q12-20)).
- *What if the map is filled by one thread at start-up and only read afterwards?* Then there is no race, provided the map is published safely: built before the threads start, or held in a `final` field of an object that is safely published, or wrapped once as an unmodifiable copy ([11 §10](11-concurrency-threads-and-jmm.md#10-safe-publication-final-fields-and-double-checked-locking)). The bug in this question needs concurrent writes.
- *Why does the program print no exception in most runs?* Nothing in `HashMap.put` checks for concurrent use; `ConcurrentModificationException` comes from iterators and from the `compute`-family checks, not from `put`. Lost entries are silent, which is what makes this bug survive tests.

**Trap to avoid.** Answering "it prints 40,000 because the keys are distinct", or predicting one specific wrong number. Distinct keys still share bins, the counter and the table, and a racy program has a set of outcomes, not an answer.

</details>

<a id="q12-23"></a>
### Q12.23 · Concept · No `null`s, `size()` vs `mappingCount()`, weakly consistent iteration: what a concurrent map promises while it is being updated

An interviewer asks: "Other threads are writing to a `ConcurrentHashMap` while your code reads it. What exactly can you rely on from `get`, from `size()` and `mappingCount()`, and from iterating it? And why will it not let you store `null`?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Per key, a lot: a `get` reflects the most recently *completed* update of that key, and seeing a value means seeing everything the writer did before storing it. Across the map, little: `size()`, `mappingCount()` and `isEmpty()` are sums of counter cells, "estimates" while updates run, useful for monitoring and never for decisions; `size()` also caps at `Integer.MAX_VALUE`, which is why `mappingCount()` returns a `long`. Iteration is weakly consistent: no `ConcurrentModificationException`, every element present when the iterator was created is returned exactly once (unless removed meanwhile), later changes may or may not appear, and no iteration is a snapshot. `null` is banned so that `get` returning `null` always means "absent": in a map that other threads change, a second call to `containsKey` could see a different state from the first.

**Full explanation.** The Javadoc and the JDK 25 source give four promises and their limits [Doc: Java 25 API, ConcurrentHashMap](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html) [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java).

*1. Per-key reads are current and publish what they show.* "Retrievals reflect the results of the most recently *completed* update operations holding upon their onset", and an update "bears a *happens-before* relation with any (non-null) retrieval for that key reporting the updated value". So a thread that reads an object out of the map also sees the fields its writer set before `put` ([11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)). An update still in progress is not visible: while a slow `compute` on key `a` ran, `get(a)` returned the old value at once [Lab: BinLockTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/BinLockTest.java). Nothing more holds across keys: two `get`s of two keys can see one key's new value and the other's old one.

*2. `null` means absent, always.* "Like `Hashtable` but unlike `HashMap`, this class does *not* allow `null` to be used as a key or value". In a `HashMap`, `get(k) == null` is ambiguous (absent, or a stored `null`), and the second call that would tell them apart, `containsKey`, is a separate step; in a concurrent map another thread can change the key between the two calls, so the pair would answer about two different states. Without `null`s one `get` answers alone, and the Javadoc relies on it: "null serves as a reliable atomic indicator of the current lack of any result". The lab shows both sides: `put`, `get`, `containsKey`, `merge` and `computeIfAbsent` throw `NullPointerException` for a `null` key or value; a `HashMap` with a stored `null` answers `get` with `null` and `containsKey` with `true`; a `computeIfAbsent` whose function returns `null` stores nothing [Lab: NullsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/NullsTest.java). A cache that must remember "not found" stores an explicit marker value instead.

*3. Counts are estimates while writes run.* The count lives in `baseCount` plus `CounterCell`s ([Q12.19](#q12-19)). `mappingCount()` returns their sum as a `long`, with negative sums turned into 0 ("ignore transient negative values"); `size()` is the same sum clamped to `0..Integer.MAX_VALUE`, and `isEmpty()` is `sumCount() <= 0`. The Javadoc's words: `mappingCount()` "should be used instead of `size`" because a map may hold more than `Integer.MAX_VALUE` mappings, "The value returned is an estimate; the actual count may differ if there are concurrent insertions or removals", and in general `size`, `isEmpty` and `containsValue` are "typically useful only when a map is not undergoing concurrent updates", "adequate for monitoring or estimation purposes, but not for program control". Once updates stop, the count is exact: after four writers were joined, `size()` read exactly 40,000 [Lab: Q12OutputsTest.q12_22](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java).

*4. Iteration is weakly consistent.* The package summary defines it: such iterators "will never throw `ConcurrentModificationException`", "are guaranteed to traverse elements as they existed upon construction exactly once, and may (but are not guaranteed to) reflect any modifications subsequent to construction" [Doc: Java 25 API, java.util.concurrent package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html). An iterator created over 1,000 keys while another thread inserted 20,000 more returned each of the 1,000 exactly once and never threw, in 20 of 20 repetitions [Lab: WeaklyConsistentIterationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s08/WeaklyConsistentIterationTest.java). The iterator's `remove` works (it calls the map's own removal for the last key returned), and one iterator is meant for one thread at a time. Bulk operations (`forEach`, `search`, `reduce`) and copies built from an iteration share the caveat: they are "not necessarily atomic with respect to the map as a whole unless it is somehow known to be quiescent". [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)'s `PageViews.snapshot()` documents exactly that: each count in the copy is a value the map held at some moment during the copy. The three iterator kinds side by side are [Q04.25](04-java-collections-internals.md#q04-25).

**Follow-ups an interviewer will ask.**
- *How do I get a consistent snapshot of a live `ConcurrentHashMap`?* You cannot without stopping its writers: there is no whole-table lock ([Q12.20](#q12-20)). If readers need consistent views, change the design: keep an immutable map behind a `volatile` reference and replace it on each change (copy-on-write, [§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads) and [§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues)), or guard a plain map with one lock.
- *How can the sum be negative, even briefly?* The cells are added one by one without a lock, so a reader can count a removal from one cell and miss the matching insertion in a cell it already passed; the source ignores such "transient negative values" rather than report them [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java).
- *Is `getOrDefault(k, d)` atomic?* It is one lookup, so it is as consistent as `get`; it returns `d` when the key is absent, which a concurrent map can state reliably precisely because no value is ever `null`.
- *Can I rely on `containsKey(k)` followed by `get(k)`?* Each call is consistent on its own; the pair is check-then-act, and the key may vanish between them. Call `get` once and test the result ([11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)).

**Trap to avoid.** Saying "the iterator works on a copy" or "`size()` is exact because the map is thread-safe". Only the copy-on-write collections iterate a snapshot; `ConcurrentHashMap` walks the live table, and its counts describe no single moment while writers run.

</details>

<a id="q12-24"></a>
### Q12.24 · Trade-off · `CopyOnWriteArrayList` vs a synchronized list vs `ConcurrentLinkedQueue` vs a lock around an `ArrayList` for shared listeners and work lists
<!-- ledger: core-java-240-08-11, honeywell-optum-md-01-21, core-java-240-08-13 -->

An interviewer asks: "A service has two shared lists. One holds event listeners: every request iterates it, and it changes when a feature is toggled. The other collects work items: request threads add to it, and a background job takes them out. For each, would you use `CopyOnWriteArrayList`, `Collections.synchronizedList`, `ConcurrentLinkedQueue`, or an `ArrayList` behind your own lock? Argue both sides."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** There is no single winner; the access pattern decides. For the listeners, `CopyOnWriteArrayList`: readers loop over a snapshot with no lock and can never get `ConcurrentModificationException`, and the cost, a full array copy under one lock on every change, is paid rarely and on a small list. It loses as soon as the list is large or changes often. For the work items, `ConcurrentLinkedQueue`: adds and removals are CASes on the ends, nobody waits, and the background job drains whatever is there; it loses when consumers must sleep until work arrives or producers must be slowed down, which needs a bounded `BlockingQueue`. `Collections.synchronizedList` and a private lock around an `ArrayList` are the single-lock designs: right when several operations must be atomic together, wrong when many threads read at once. Between them, the private lock is the better form, because nobody else can hold it and iteration under it is explicit.

**Full explanation.** The two lists stress different things: the listener list is read on every request and written rarely; the work list is written on every request and read by one consumer.

| | `CopyOnWriteArrayList` | `Collections.synchronizedList(new ArrayList<>())` | `ArrayList` behind a private lock | `ConcurrentLinkedQueue` |
|---|---|---|---|---|
| Read or iterate | no lock, one volatile read; iterates a snapshot | each call locks; iteration only inside `synchronized (list)` | only inside your lock | `poll`/`peek` by CAS; weakly consistent iteration |
| Write | one global lock plus a copy of the whole array | one global lock, cheap | one lock, cheap | CAS at the tail, never blocks |
| Change during a loop | never breaks the loop; the loop does not see it | `ConcurrentModificationException` unless the loop holds the lock | impossible while you hold the lock | allowed; may or may not be seen |
| Atomic multi-step actions | single calls only (`addIfAbsent`) | under `synchronized (list)` | under your lock | single calls only |
| Garbage per write | an `n`-element array | none beyond growth | none beyond growth | one node |
| Wins for | listeners, interceptors, small config lists | low contention, legacy APIs that take a `List` | compound invariants, copy-then-work | hand-off where nobody waits |

The table is qualitative on purpose: which design is faster depends on the read/write ratio, the size and the core count, and is a JMH question ([10 §4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)). What the lab and the sources pin down:

- *Copy-on-write.* Every mutator copies the array inside `synchronized (lock)` and publishes it with a volatile write; one `add` to a 100,000-element list allocated at least 400,004 bytes, an `ArrayList` `add` with spare capacity none [Src: JDK 25, java.util.concurrent.CopyOnWriteArrayList](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArrayList.java) [Lab: CopyOnWriteSnapshotTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/CopyOnWriteSnapshotTest.java). The iterator is a snapshot that "will not reflect additions, removals, or changes to the list since the iterator was created", and its `remove`, `set` and `add` throw `UnsupportedOperationException` [Doc: Java 25 API, CopyOnWriteArrayList](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CopyOnWriteArrayList.html). In [§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues)'s `EventBus`, a listener that subscribes another during an event does not break the loop, and two publishing threads with four subscribing threads ended with all 401 listeners and no exception, in 20 of 20 repetitions [Lab: EventBusTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/EventBusTest.java). The package summary gives the rule: it "is preferable to a synchronized `ArrayList` when the expected number of reads and traversals greatly outnumber the number of updates to a list" [Doc: Java 25 API, java.util.concurrent package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html).
- *The synchronized wrapper.* The factory is `Collections.synchronizedList(list)`. Every method locks the wrapper, but `iterator()`, `spliterator()` and `stream()` are "Must be manually synched by user!" [Src: JDK 25, java.util.Collections](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Collections.java). In the lab, a loop inside `synchronized (list)` saw exactly its elements while another thread's `add` waited `BLOCKED`; without the lock, an `add` between two `next()` calls completed and the next `next()` threw `ConcurrentModificationException` [Lab: SynchronizedListTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/SynchronizedListTest.java).
- *A private lock around an `ArrayList`.* The same one-lock design, with two differences that matter in review: the lock object is private, so no other code (a logging helper, a framework) can hold it or forget to; and the class decides which compound actions exist, for example "add unless full" or "copy under the lock, work on the copy" ([§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues), "Iterating a synchronized list correctly"). It is the confinement-by-encapsulation strategy of [11 §12](11-concurrency-threads-and-jmm.md#12-thread-safety-strategies-confinement-immutability-and-synchronization).
- *`ConcurrentLinkedQueue`.* `offer` CASes a node onto the tail and `poll` CASes the head item to `null`; it is unbounded, `poll` returns `null` at once when it is empty, and `size()` is an `O(n)` walk [Doc: Java 25 API, ConcurrentLinkedQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ConcurrentLinkedQueue.html). In the lab a flusher draining while four producers added 5,000 records each received all 20,000 exactly once, in 20 of 20 repetitions [Lab: PendingWritesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/PendingWritesTest.java).

*The listener list, both sides.* For `CopyOnWriteArrayList`: the read path has no lock and cannot fail, and a change made during an event (even by a listener) applies from the next event. Against it: every change copies the whole list, so at tens of thousands of entries changed many times a second it turns into allocation pressure and writers queued on one monitor, the incident in [§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues)'s Production scenario, where `ConcurrentHashMap.newKeySet()` is the fix; and a removed listener can still be called by a loop that started before the removal. A private lock wins only if publishing must exclude changes entirely, at the price of every event waiting for the lock and one slow listener stalling all publishers.

*The work list, both sides.* For `ConcurrentLinkedQueue`: request threads never wait and the consumer takes everything on its tick. Against it: nothing limits the queue, so a stalled consumer means growth until `OutOfMemoryError`, and a consumer that must wake when work arrives has to poll. When either matters, a bounded `BlockingQueue` with `put`/`take` or a timed `offer` is the answer ([§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer), [Q12.26](#q12-26)). `CopyOnWriteArrayList` is the worst choice here, because every request would copy the list; the synchronized list works but makes producers and the draining consumer take turns.

**Follow-ups an interviewer will ask.**
- *Are copy-on-write iterators "fail-safe"?* They are snapshot iterators; "fail-safe" is a blog term the JDK documentation does not use, and it wrongly lumps snapshot iterators together with the weakly consistent ones of `ConcurrentHashMap` and `ConcurrentLinkedQueue`, which walk the live structure ([Q04.25](04-java-collections-internals.md#q04-25)).
- *Why not `CopyOnWriteArraySet` for the listeners, to avoid duplicates?* It is fine for a small set: it is built on the list, and its `add` is `addIfAbsent`, a linear search, which suits sets that "stay small" and are read far more than changed [Src: JDK 25, java.util.concurrent.CopyOnWriteArraySet](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CopyOnWriteArraySet.java). Eight threads adding the same 100 values left exactly 100 [Lab: CopyOnWriteSnapshotTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s09/CopyOnWriteSnapshotTest.java).
- *A listener throws. What happens to the others?* [§9](#9-copy-on-write-collections-concurrent-skip-lists-and-non-blocking-queues)'s `EventBus.publish` has no `try` around `listener.accept`, so the exception leaves the loop and the listeners after it miss that event, whatever the list type; catching and logging per listener is a design decision of the bus, not of the collection.
- *Would `Vector` do for the work list?* It is the legacy one-lock list, with the same iteration rules as the wrapper ([Q04.08](04-java-collections-internals.md#q04-08)); it brings nothing a synchronized wrapper or a private lock does not.

**Trap to avoid.** Answering with one class for both lists, or "`CopyOnWriteArrayList`, because it is thread-safe and never throws". Copy-on-write fits only data that is small and changes rarely; a list written on every request needs a queue, and a decision that spans several operations needs one lock.

</details>

<!-- /TASK: QB-M12-03 -->

<!-- TASK: QB-M12-04 -->
<a id="q12-25"></a>
### Q12.25 · Difference · The `BlockingQueue` family: throw, special value, block or time out, and choosing `ArrayBlockingQueue`, `LinkedBlockingQueue`, `SynchronousQueue`, `PriorityBlockingQueue` or `DelayQueue`

An interviewer asks: "`BlockingQueue` has `add`, `offer`, `put` and a timed `offer`, and the same four shapes for removing. What does each one do when the queue cannot satisfy it right now? And given five implementations, how do you pick one for a hand-off between request threads and a background worker?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Every operation comes in four forms that differ only in what happens when it cannot succeed at once: `add`/`remove`/`element` throw, `offer`/`poll`/`peek` return `false` or `null`, `put`/`take` block until they can succeed, and `offer(e, t, u)`/`poll(t, u)` block for at most a timeout and then return `false` or `null`. No implementation accepts `null`, because `null` is the "nothing there" answer of `poll`. Choose by three questions: does the queue need a bound (almost always: `ArrayBlockingQueue`, or `LinkedBlockingQueue` *with* a capacity), must the consumer see a different order (`PriorityBlockingQueue` by priority, `DelayQueue` by due time, both unbounded), and should the producer wait until a consumer has the element (`SynchronousQueue`, which holds nothing at all)? The trap is `new LinkedBlockingQueue<>()`, whose capacity is `Integer.MAX_VALUE`.

**Full explanation.** The interface defines the forms and their table [Src: JDK 25, java.util.concurrent.BlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/BlockingQueue.java):

| When it cannot succeed now | Throws exception | Special value | Blocks | Times out |
|---|---|---|---|---|
| Insert | `add(e)`: `IllegalStateException` | `offer(e)` → `false` | `put(e)` | `offer(e, time, unit)` → `false` |
| Remove | `remove()`: `NoSuchElementException` | `poll()` → `null` | `take()` | `poll(time, unit)` → `null` |
| Examine | `element()`: `NoSuchElementException` | `peek()` → `null` | not applicable | not applicable |

[§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)'s lab pins each cell down on an `ArrayBlockingQueue` of capacity 1: `add` on the full queue throws `IllegalStateException("Queue full")` while `offer` returns `false`; `remove()` and `element()` on the empty one throw `NoSuchElementException` while `poll()` and `peek()` return `null`; a `put` on the full queue and a `take` on the empty one both leave their thread `WAITING`; and `offer(e, 100 ms)` returns `false` after at least 100 ms and well within 2 s [Lab: BlockingQueueFormsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/BlockingQueueFormsTest.java). The blocking and timed forms throw `InterruptedException`, which is how a waiting thread is cancelled ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)). Which form a caller uses is a decision about the caller, not the queue: a batch importer may `put` and wait; a request thread with a deadline uses the timed `offer`; a thread that must never wait (an event loop, a logging call) uses `offer` and has a policy for `false`.

The implementations differ in three properties, which are the questions to ask, in this order:

1. **Bound.** `ArrayBlockingQueue(capacity)` has a fixed capacity set at construction. `LinkedBlockingQueue` and `LinkedBlockingDeque` are "optionally-bounded": with no argument their capacity is `Integer.MAX_VALUE`. `PriorityBlockingQueue` and `DelayQueue` are unbounded by design, and a `SynchronousQueue` has no capacity at all. In the lab, `new LinkedBlockingQueue<>()` reports `Integer.MAX_VALUE − 3` remaining after three offers, while `new LinkedBlockingQueue<>(2)` refuses the third `offer` [Lab: BlockingQueueFormsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/BlockingQueueFormsTest.java). A queue between a fast producer and a slower consumer needs a bound, because the bound is the only thing that slows the producer down ([Q12.26](#q12-26)).
2. **Order.** The array and linked queues are FIFO. `PriorityBlockingQueue` hands out the smallest element by its `Comparable` or `Comparator`, with no promised order among equals; five values put as 5, 1, 4, 2, 3 came out of `take` as 1 to 5, and `put` never blocks [Lab: PriorityAndDelayQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PriorityAndDelayQueueTest.java). `DelayQueue` releases an element only once its `getDelay` reaches zero, earliest first, and `peek` and `size` still count elements that are not due [Lab: PriorityAndDelayQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PriorityAndDelayQueueTest.java).
3. **Hand-off.** In a `SynchronousQueue` each insert "must wait for a corresponding remove operation by another thread": `offer` with no taker waiting returns `false`, and a producer in `put` stays `WAITING` while `size()` is 0 and `peek()` is `null`, until a consumer takes the element from its hand [Lab: HandOffQueuesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/HandOffQueuesTest.java). `LinkedTransferQueue` lets each producer choose per call: `put` and move on, or `transfer` and wait for a consumer.

Inside, the two bounded FIFO queues make a different trade: `ArrayBlockingQueue` uses one `ReentrantLock` with two conditions over a preallocated array, so it allocates nothing per element; `LinkedBlockingQueue` uses a put lock and a take lock and allocates a node per element, so a producer and a consumer never wait for each other's lock [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java) [Src: JDK 25, java.util.concurrent.LinkedBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/LinkedBlockingQueue.java). The Javadoc's own summary of that trade is "Linked queues typically have higher throughput than array-based queues but less predictable performance in most concurrent applications" [Doc: Java 25 API, LinkedBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/LinkedBlockingQueue.html); which is faster for a given service is a measurement, not a rule ([10 §4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)).

For the interviewer's hand-off, then: `new ArrayBlockingQueue<>(n)` (or `new LinkedBlockingQueue<>(n)`), a timed `offer` on the request side with a refusal the client sees, and `take` or `poll(timeout)` plus `drainTo` on the worker side. The full choice table, with `LinkedBlockingDeque` and `LinkedTransferQueue`, is [§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)'s "Choosing a blocking queue".

**Follow-ups an interviewer will ask.**
- *What is the difference between a `SynchronousQueue` and an `ArrayBlockingQueue` of capacity 1?* The array queue lets the producer leave the element on its one slot and go on, even if no consumer exists yet; the synchronous queue makes the producer wait until a consumer has taken it, and `offer` fails if no consumer is waiting at that instant [Doc: Java 25 API, SynchronousQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/SynchronousQueue.html) [Lab: HandOffQueuesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/HandOffQueuesTest.java). That is why a producer that reads `false` from a synchronous queue's `offer` as "overloaded" rejects work on an idle system.
- *Which queues do the `Executors` factories use, and why does it matter?* `newFixedThreadPool` and `newSingleThreadExecutor` use the unbounded `new LinkedBlockingQueue<Runnable>()`, and `newCachedThreadPool` a `SynchronousQueue` with up to `Integer.MAX_VALUE` threads [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java): under overload the first grows its queue and the second its thread count, without limit. Sizing pools and their queues is [13](13-concurrency-executors-and-completablefuture.md)'s.
- *Why can a blocking queue not hold `null`?* Because `poll` and the timed `poll` use `null` to say "no element"; `add`, `put` and `offer` throw `NullPointerException` for a `null` element [Src: JDK 25, java.util.concurrent.BlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/BlockingQueue.java), the same reasoning as `ConcurrentHashMap`'s ban ([Q12.23](#q12-23)).
- *Is `DelayQueue` a scheduler?* No: it only makes elements available after their delay, and some thread must `take` them; `ScheduledThreadPoolExecutor` pairs a delay queue of its own with the threads that run what comes out ([13](13-concurrency-executors-and-completablefuture.md)).

**Trap to avoid.** Saying "it is a *blocking* queue, so producers block when it is full" about `new LinkedBlockingQueue<>()`, or "a `SynchronousQueue` holds one element". The first has a bound no heap reaches, so its `put` effectively never waits; the second holds nothing, and its `size()` is always 0.

</details>

<a id="q12-26"></a>
### Q12.26 · Production scenario · An order-ingest service runs out of memory during a downstream outage: a producer feeds an unbounded `LinkedBlockingQueue`
<!-- ledger: data-storage-md-01-09 -->

*As the interviewer frames it:* "Our order-ingest service answers `202 Accepted` as soon as an order is validated; a writer thread stores accepted orders in the orders database in the background. Last Friday the database failed over and was unavailable for 40 minutes. Twenty minutes in, the ingest pods started dying with `OutOfMemoryError: Java heap space`, came back, and died again. When the database returned, about 30,000 orders that customers had confirmation for were not in it. Nothing like it happened in a year of normal traffic. What happened, how do you prove it, and how do you change the design so that an outage can delay orders but never lose one?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The hand-off between the request threads and the writer is almost certainly `new LinkedBlockingQueue<>()`, whose capacity is `Integer.MAX_VALUE`: when the writer stopped storing, every validated order was still "accepted" into the heap, the heap filled at the order rate, and each crash threw away every order that was acknowledged but only in memory. Prove it with a heap dump whose dominator is one `LinkedBlockingQueue` with hundreds of thousands of `Node`s holding orders, a GC log whose old generation rises in a straight line from the start of the outage, and a thread dump with the writer stuck in its database retry loop. Fix it in two layers: bound the queue and make a request wait a short time for space, then refuse with `503` so the client retries; and, for orders, never acknowledge before the order is durable. Unlike a log line, an order may not be dropped, so the answer is back-pressure or refusal, never "drop and count".

**Full explanation.**

*What the symptoms say.* A year without trouble and a crash only during an outage means the memory grows with something the outage causes, not with traffic or time: a slow leak would have shown up on a normal week ([Q10.22](10-jvm-performance-and-troubleshooting.md#q10-22) hunts that kind). Twenty minutes before the first crash, and repeated crashes after restarts, means the growth rate is steady and restarts the moment the pod does. And the lost orders say where the memory went: orders that had been acknowledged existed only in that process.

*Hypotheses, ranked.*
1. **An unbounded in-process queue absorbing the backlog.** The writer cannot store, the request threads keep enqueueing, and nothing pushes back. It explains the timing, the slope (the order rate), the repeat after restart and the lost orders.
2. **Something else that grows during an outage:** retry state per order (a list of attempts, a scheduled retry per order), or a connection pool's waiting threads. Possible, but the retry state would still be per queued order, which is hypothesis 1 under another name.
3. **A genuine leak that the outage only made visible.** Ranked last: it would have shown a rising post-collection baseline on normal days ([Q10.21](10-jvm-performance-and-troubleshooting.md#q10-21) is how to tell a leak from a large working set).

*The evidence.*
- **The heap dump.** With `-XX:+HeapDumpOnOutOfMemoryError` set (a standard flag, off by default), the dump of a dying pod has a dominator tree topped by one `java.util.concurrent.LinkedBlockingQueue`, retaining a chain of `LinkedBlockingQueue$Node` objects, each holding an order and its strings ([10 §8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)). The path to the GC root leads to the ingest component's queue field. Divide the retained size by the size of one order and the order count matches the orders received since the outage began.
- **The GC log** ([09](09-jvm-garbage-collection.md)): old-generation occupancy after each collection rises in a straight line from the failover, with no plateau, then back-to-back full collections before the error.
- **A thread dump** ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)): the writer thread is not `WAITING` in `take`; it is inside the JDBC driver or the retry loop, so it is alive but not consuming. Request threads are not waiting anywhere: they return at once.
- **The code and a test.** The queue is created without a capacity; the lab reproduces it: with the writer stalled, `UnboundedIngest` accepted all 100,000 orders, its backlog was 100,000, and `remainingCapacity()` was `Integer.MAX_VALUE − 100,000`. The queue "pushes back" only at a size no heap can hold [Lab: Q12OutputsTest.q12_26](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java) (`q12_26_unboundedQueueAcceptsEveryOrder`) [Doc: Java 25 API, LinkedBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/LinkedBlockingQueue.html).

*Why orders were lost, not only delayed.* `202 Accepted` was sent when the order entered the queue, so for the client the order was done. A process that dies takes its heap with it, and the queue was the only copy. An unbounded queue makes this worse in two ways: it accepts far more orders before the crash, and it removes the signal (refusals, rising latency) that would have told clients to hold on.

*The fix.* Two layers, because they solve two different problems.
1. **Back-pressure in the process.** A bounded queue sized to what the heap can spare and to the wait a request may add, with a timed `offer` shorter than the request's deadline; if no space frees up in time, the order is refused with `503` and `Retry-After`, so the client still owns it and retries. The overload then shows up where it starts, as a refusal count, instead of as heap. In the lab, `BoundedIngest` of capacity 100 queued 100 orders and refused the 101st after at least 100 ms and within 2 s, leaving the backlog at 100 and the refused counter at 1; a request arriving at a full queue with a 5 s wait was `TIMED_WAITING` (the producer slowed down) and was queued as soon as the writer took one order [Lab: Q12OutputsTest.q12_26](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java) (`q12_26_boundedQueueRefusesWithinItsBound`, `q12_26_boundedQueueMakesTheRequestWait`). Dropping and counting, the right policy for [§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)'s log shipper, is wrong here: a dropped order is a lost sale.
2. **Durability before acknowledgment.** A bound only limits how many acknowledged orders a crash can lose; to lose none, acknowledge after the order is stored somewhere that survives the process: written to the database in the request (and refuse while the database is down), or published to a durable broker or an outbox table that a relay forwards ([30](30-kafka-fundamentals.md), [43](43-distributed-transactions-and-data-patterns.md)). The in-memory queue then carries only work that can be rebuilt from that store.

*Prevention and monitoring.* A rule that every in-process queue has a capacity, a size gauge, an "age of the oldest item" gauge and a refused or dropped counter on the dashboard; an alert on backlog age, which rises within seconds of a stalled consumer, long before the heap; `-XX:+HeapDumpOnOutOfMemoryError` with a dump path on every service, so the first crash leaves its evidence, and possibly `-XX:+ExitOnOutOfMemoryError` so a pod that ran out of heap restarts at once instead of limping ([10 §9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means)); and a game-day test that stops the database for longer than the queue can absorb and checks that every acknowledged order arrives.

**Code.** The approach: replace the unbounded `put` with a timed `offer` on a bounded queue, and turn a full queue into an explicit refusal that the request handler maps to `503`.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_26.java
        public Admission accept(Order order) throws InterruptedException {
            if (queue.offer(order, maxWait.toNanos(), TimeUnit.NANOSECONDS)) {
                return Admission.QUEUED;
            }
            refused.increment(); // exported as a metric: the overload is visible where it starts
            return Admission.REFUSED;
        }
```

The incident version, `UnboundedIngest` in the same file, calls `queue.put(order)` on a `new LinkedBlockingQueue<>()` and always returns `QUEUED`.

**Follow-ups an interviewer will ask.**
- *How big should the bound be?* Work it out from two numbers you choose: the longest extra wait a request may absorb and the memory you can spare. Little's law says the number of items in a queue equals their arrival rate times the time each one spends there, so at 500 orders per second, a writer outage that requests may absorb for 2 s needs room for about 1,000 orders; beyond that, refusing is better than waiting. Check the memory side with the heap dump's size per order.
- *Why not just `put` without a timeout, which never loses anything?* A request thread waiting with no timeout holds a server thread; when the writer stalls, every server thread ends up parked in `put`, the service stops answering health checks, and clients time out without knowing whether their order counted. A bounded wait turns that into a clear refusal.
- *How is back-pressure different from rate limiting?* Rate limiting caps how fast clients may send, whatever the consumer's health; back-pressure reacts to the consumer falling behind, through a full queue, a refused call or a slowed producer. A service usually needs both; back-pressure in thread pools and across services is [13](13-concurrency-executors-and-completablefuture.md)'s.
- *Would a fixed thread pool instead of a hand-written writer have avoided it?* No: `Executors.newFixedThreadPool` uses the same unbounded `LinkedBlockingQueue` [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java), so tasks would pile up the same way ([Q12.25](#q12-25)).

**Trap to avoid.** "Increase the heap" or "make the queue bigger". Either one only moves the crash later into the outage and raises the number of acknowledged orders that die with the pod; the fix is a bound, a refusal the client sees, and acknowledging only what is durable.

</details>

<a id="q12-27"></a>
### Q12.27 · Design · Producer–consumer with a clean shutdown: bounded hand-off, poison pills or interruption, and draining what is left
<!-- ledger: honeywell-optum-md-01-94, data-storage-md-01-09 -->

An interviewer asks: "Implement producer–consumer in Java: several producers, several consumers, and a `shutdown` that the service calls when it is stopping. Nothing that was handed over before shutdown may be silently lost, a bad item must not stop the consumers, and the shutdown must finish within a bound. Walk me through the design and the code."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Put a bounded `BlockingQueue` between the two sides, so `put` is the back-pressure; carry a small sealed message type, `Work(item)` or `Stop()`, so the end marker can never be confused with data; have each consumer loop on `take()` until it receives a `Stop`, catching per item so one failure does not kill it. Offer two shutdowns: *graceful*, which puts one `Stop` per consumer behind the queued work and joins the consumers within a bound, and *immediate*, which interrupts the consumers and drains what is left with `drainTo`. In both, anything still in the queue after the consumers end is returned to the caller, never dropped. `ExecutorService` already packages most of this ([13](13-concurrency-executors-and-completablefuture.md)), and knowing why each piece is there is what the question tests.

**Full explanation.** The design has five decisions, each of which closes one way of losing items or hanging.

1. **A bounded queue.** `new ArrayBlockingQueue<>(capacity)`: producers `put` and wait while it is full, which slows them to the consumers' pace instead of moving the backlog into the heap ([Q12.26](#q12-26)). Producers that must not wait use a timed `offer` and handle "no". An unbounded queue is the one choice that makes every other decision irrelevant during an overload.
2. **An end marker that is a type, not a value.** A blocking queue does "*not* intrinsically support any kind of 'close' or 'shutdown' operation", and the interface's own suggestion is for producers to insert "special *end-of-stream* or *poison* objects" [Src: JDK 25, java.util.concurrent.BlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/BlockingQueue.java). A `sealed` message type with a `Stop` record makes the pill impossible to send by accident: a magic string can arrive as real data, and `null` is rejected by every blocking queue.
3. **One pill per consumer, behind the work.** The queue is FIFO, so a consumer that takes its `Stop` has already taken every item queued before it; with K consumers, K pills end all of them. In the lab, four producers putting 2,500 items each through a queue of 16 to three consumers, followed by three pills, processed every item exactly once and ended all consumers within 5 s, in 20 of 20 repetitions; with two pills for three consumers, the third consumer stayed `WAITING` in `take` until the test interrupted it [Lab: PoisonPillWorkersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PoisonPillWorkersTest.java). The pills are sent by whoever knows that all producers are done: the coordinator that joins the producer threads, or one that waits on a `CountDownLatch` or `Phaser` they count down ([Q12.28](#q12-28)).
4. **Failures caught per item.** A consumer that lets an exception escape dies, and when the last one dies, producers wait on a full queue forever. In the lab, a lone consumer that died on an exception left the producer `WAITING` after three `put`s on a queue of capacity 2 (one item went to the dead consumer, two filled the queue); the fixed consumer, with a handler that threw on every tenth of 100 items, counted 10 failures, processed 90 and still ended on its pill [Lab: PoisonPillWorkersTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/PoisonPillWorkersTest.java). A failed item is recorded (a counter, a dead-letter list), not swallowed.
5. **Bounded shutdown, and nothing left behind.** Graceful shutdown joins the consumers within one shared deadline; if the deadline passes, it falls back to the immediate path. Immediate shutdown interrupts the consumers: `take` throws `InterruptedException` at once ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)), the consumer restores the flag and ends, and the queued items stay where they are. Either way, after the consumers have ended, `drainTo(leftovers)` takes whatever is still queued, without blocking, and `shutdown` returns it so the caller can persist, retry or report it. That last drain also catches the one race a flag cannot close by itself: a producer that passed the "still open?" check just before shutdown and put its item behind the pills.

`ExecutorService` is the same design behind an API: `shutdown()` is the graceful path ("previously submitted tasks are executed, but no new tasks will be accepted"), and `shutdownNow()` "attempts to stop all actively executing tasks, halts the processing of waiting tasks, and returns a list of the tasks that were awaiting execution", typically by interrupting the workers [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java). Writing the queue and the consumers by hand is right when the consumers hold state of their own (a batch, a connection, an ordering guarantee per key); otherwise an executor with a bounded queue is the shorter answer, and its rejection policies are [13](13-concurrency-executors-and-completablefuture.md)'s.

**Code.** The approach: [§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)'s `PoisonPillWorkers` covers decisions 1 to 4 and the graceful half of 5. `finish` queues one `Stop` per started consumer, from the same list that started them, and joins all of them within one deadline; each consumer's loop unpacks `Work` with a record pattern and ends on anything else.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/s10/PoisonPillWorkers.java
    public boolean finish(Duration bound) throws InterruptedException {
        for (int i = 0; i < consumers.size(); i++) {
            queue.put(new Stop<>());
        }
        long deadline = System.nanoTime() + bound.toNanos();
        for (Thread consumer : consumers) {
            consumer.join(Duration.ofNanos(Math.max(1, deadline - System.nanoTime())));
        }
        return consumers.stream().noneMatch(Thread::isAlive);
    }
```

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/s10/PoisonPillWorkers.java
    private void consume() {
        try {
            while (queue.take() instanceof Work<T>(T item)) {
                process(item);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // stopping on interrupt, without draining, is Ex12.4's shutdownNow
        }
    }
```

What it leaves out on purpose, and [Exercise 12.4](#ex12-4) adds with tests: refusing `submit` after shutdown, the immediate path by interruption, and returning the drained leftovers from both paths.

**Follow-ups an interviewer will ask.**
- *Poison pills or interruption: which one by default?* Pills, when queued work must finish (an import, a batch of payments), because they let each consumer complete what was queued before the stop; interruption when the service must stop now (a deploy with a short grace period), because it ends the waits at once, and then the leftovers are drained and saved. A good `shutdown` does the first with a deadline and falls back to the second.
- *Could consumers poll with a timeout and check a `volatile` flag instead of using pills?* Yes, and [§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)'s `LogShipper` does: it needs no pill count and works for any number of consumers, at the cost of a shutdown that may take up to one poll timeout and of consumers waking up periodically while idle [Lab: LogShipperTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s10/LogShipperTest.java).
- *What changes with a `PriorityBlockingQueue`?* The pill no longer travels behind the work, because the queue orders by priority, not arrival: it must compare as the lowest priority of all (or the consumers must use the flag-and-poll approach), otherwise consumers stop before the work queued ahead of them.
- *How do you start the consumers and know they are all running before producers start?* A `CountDownLatch` counted down by each consumer as it starts, awaited with a timeout by the coordinator; never a `sleep` ([§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)).

**Trap to avoid.** Writing one pill for "the consumers", using `null` as the pill, or calling `shutdownNow` and ignoring its return value. Each one ends in the same place: a consumer parked forever, or items that were handed over and silently disappear.

</details>

<a id="q12-28"></a>
### Q12.28 · Difference · `CountDownLatch` vs `CyclicBarrier` vs `Phaser` vs `Exchanger`: one-shot or reusable, fixed or dynamic parties

An interviewer asks: "Four coordination tools in `java.util.concurrent`. For each: what does it wait for, can it be reused, and who decides how many threads take part? Give me a real use for each, and tell me which one you would reach for first in service code."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** A `CountDownLatch` waits for N *events*: any threads count down, waiters pass once the count hits zero, and it is one-shot. A `CyclicBarrier` makes a fixed number of *threads* wait for each other at the end of every round, runs an optional action in the last one to arrive, and resets itself. A `Phaser` is a reusable barrier whose parties can register and deregister between phases, and that can terminate itself. An `Exchanger` pairs two threads that swap objects. In service code the latch is the common one (start-up gates, "wait for these N things"), and often `CompletableFuture.allOf` is better still, because it carries results and failures; barriers and phasers belong to staged parallel computations; `Exchanger` is rare.

**Full explanation.** The four differ in what they count, whether they reset, and who waits; the comparison, with each row tested in [§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)'s lab:

| | `CountDownLatch` | `CyclicBarrier` | `Phaser` | `Exchanger<V>` |
|---|---|---|---|---|
| Waits for | the count to reach 0 | all N parties to arrive | all *registered* parties to arrive | one partner |
| Who counts | any thread, any number of `countDown` calls | the parties themselves, by arriving | the parties, by `arrive*` | the two threads |
| Who waits | only `await` callers | every party | parties that call an await method; `arrive` does not wait | the first of each pair |
| Reuse | never: "the count cannot be reset" | resets after each trip; `reset()` after a breakage | phases 0, 1, 2…; terminates when `onAdvance` says so | every exchange |
| Parties | events, not threads | fixed at construction | dynamic: `register`, `arriveAndDeregister` | two at a time |
| Action at the point | none | barrier action, in the last arriving thread | `onAdvance`, in the party that completes the phase | none |
| On interrupt or timeout | that waiter throws; others keep waiting | breaks the barrier: the others get `BrokenBarrierException` | `awaitAdvance` keeps waiting; interruptible and timed forms exist | that thread throws |
| Built on | AQS, shared mode | `ReentrantLock` + `Condition` | its own CAS state + Treiber stacks | a CAS slot + elimination arena |

The behaviors in the table, as the lab shows them:
- **Latch.** A waiter stayed `WAITING` after the first of two `countDown`s and passed after the second; later `await` calls returned at once; three `countDown`s on a latch of one left the count at 0 [Lab: CountDownLatchTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CountDownLatchTest.java). The Javadoc names its two uses: a count of one as an on/off gate, and a count of N to wait "until N threads have completed some action" [Doc: Java 25 API, CountDownLatch](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CountDownLatch.html).
- **Barrier.** Three threads making two trips ran the action exactly twice, each time in the party whose `await` returned 0; interrupting one of two waiting parties gave it `InterruptedException` and the other `BrokenBarrierException`, and the barrier stayed broken until `reset()` [Lab: CyclicBarrierTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/CyclicBarrierTest.java). Its use: [§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)'s `StagedTotals`, shards that must all finish a stage before the stage total is computed and any shard starts the next one [Lab: StagedTotalsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/StagedTotalsTest.java).
- **Phaser.** With three parties the third `arrive` advanced phase 0 to 1, and after one `arriveAndDeregister` two arrivals advanced the next; a party registered mid-phase also had to arrive; an `onAdvance` returning `true` from phase 2 ran a loop of four workers exactly three rounds; and a thread interrupted in `awaitAdvance` went back to waiting [Lab: PhaserTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/PhaserTest.java). Its use: rounds of work where workers join or finish at different times, such as a crawler whose tasks spawn more tasks per level.
- **Exchanger.** A filler and a drainer swapping 8-element buffers delivered 1,000 items exactly once and in order, in 20 of 20 repetitions [Lab: ExchangerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/ExchangerTest.java). Its use: double buffering, the Javadoc's own example [Doc: Java 25 API, Exchanger](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Exchanger.html); in service code a bounded queue is the usual hand-off.

All four give a happens-before edge from the actions before the signal to the actions after the wait (count-down to `await`, `await` to the barrier action to the other parties, arrival to advance, and each side of an exchange) [Doc: Java 25 API, java.util.concurrent package summary](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html), so plain fields written before the signal are visible after it ([11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)). `Semaphore`, the fifth synchronizer, counts capacity rather than progress; it is [Q12.29](#q12-29)'s.

**Follow-ups an interviewer will ask.**
- *Why not `Thread.join` instead of a latch?* `join` waits for a thread to *end*, so it fits only when you own the threads; a latch waits for an event, which works with pool threads that never end, with several events per thread, and with a timeout per wait.
- *Can a `CountDownLatch` of N stand in for a `CyclicBarrier` of N?* For one round only, and differently: with a latch the workers count down and go on while someone else waits; with a barrier the workers themselves wait for each other, and the barrier resets for the next round. A second round needs a new latch.
- *What happens when a party never arrives?* For a barrier, nothing breaks: the others wait until one of them times out or is interrupted, which then breaks the barrier for all [Src: JDK 25, java.util.concurrent.CyclicBarrier](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CyclicBarrier.java). For a phaser, a party that ended without `arriveAndDeregister` is waited for in every later phase. That is why every wait in service code has a timeout and every deregistration sits in `finally`.
- *Which one would you use for "start these five calls and wait for all of them"?* None of the four: `CompletableFuture.allOf` over the five futures completes when all do, completes exceptionally if any fails, and keeps each result [Doc: Java 25 API, CompletableFuture](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CompletableFuture.html) ([13](13-concurrency-executors-and-completablefuture.md)).

**Trap to avoid.** Saying the barrier action runs "in a separate thread after everyone is released", or that a latch "can be reset". The action runs in the last arriving party before anyone is released, which is why its result is visible to all parties; and a latch is one-shot by design, so a reusable gate needs a barrier, a phaser or a new latch.

</details>

<a id="q12-29"></a>
### Q12.29 · Production scenario · A `Semaphore` guards calls to a partner API and, a few hours after a deploy, every request times out waiting for a permit
<!-- ledger: honeywell-optum-md-01-32, microservices-pdf-02-01 -->

*As the interviewer frames it:* "Our pricing service calls a partner's quote API, which allows at most 10 concurrent calls per client, so the client wraps each call in a `Semaphore(10)` with a 2-second `tryAcquire`. On Tuesday we deployed a change that parses the partner's price into cents. Between three and six hours after each pod starts, it fails every quote request with our own `no permit within PT2S` error. CPU is idle, the partner says it has received nothing from that pod since the failures began, and a restart fixes the pod for a few more hours. Other pods fail at different times. What is going on?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The pod is not overloaded: it has run out of permits while nobody is using them. Some path between `tryAcquire` and `release` throws without reaching the `release`, so each such error costs one permit for the life of the process; after the tenth, `availablePermits()` is 0 and every caller waits 2 s and fails. The deploy added that path: parsing a price can throw `NumberFormatException`, and the client releases only after success and in its `IOException` handler. Confirm it with a thread dump in which request threads park on the semaphore while no thread is inside the partner call, and an `availablePermits()` gauge that steps down with each parse error and never recovers. Fix it with acquire, then `try`/`finally` release on the acquired path only; prevent it with a test that throws an unchecked exception through the guarded region and a gauge with an alert.

**Full explanation.**

*What the symptoms say.* Idle CPU and a partner that receives nothing mean the requests are waiting before the call, not in it. Failure hours after start, at a different time per pod, means something is used up gradually and at a rate that varies between pods, not a load peak. A restart that fixes it means the thing used up lives in the process. A semaphore is exactly such a thing: it "just keeps a count of the number available" and "there is no requirement that a thread that releases a permit must have acquired that permit by calling `acquire`. Correct usage of a semaphore is established by programming convention in the application" [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html). Nothing in the class notices a permit that was never returned.

*Hypotheses, ranked.*
1. **Permits leaked on an exception path added by the deploy.** Gradual, per pod, cured by restart, starting after a deploy, with nobody calling the partner: all of it fits.
2. **Calls stuck inside the partner call, holding permits.** A partner that accepts connections and never answers would hold all 10 permits; but then 10 threads would sit in socket reads inside the HTTP client, and the partner would see 10 open connections. The partner sees none.
3. **Over-acquisition**: a code path that takes a second permit while holding one (a retry or a nested call through the same client), so 10 concurrent callers can wait for each other. Possible, but it would follow load, not hours since start, and it would show threads inside the guarded region.

*The evidence.*
- **A thread dump of a failing pod** ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)): request threads `TIMED_WAITING (parking)` in `Semaphore.tryAcquire`, "parking to wait for" a `java.util.concurrent.Semaphore$NonfairSync`, and *no* thread anywhere inside the partner client. A semaphore has no owner, so unlike a lock the dump cannot point at a holder: the absence of any thread in the guarded region is the finding. The lab reproduces it with the release's client: after two parse errors on a semaphore of 2, a caller was `TIMED_WAITING`, `getLockName()` began with `java.util.concurrent.Semaphore$NonfairSync@`, `getLockOwnerName()` was `null`, and the number of calls in flight to the partner was 0 [Lab: Q12OutputsTest.q12_29](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java) (`q12_29_waitersParkWithNoOwner`).
- **Logs and a gauge.** Count the exceptions from the quote path since the pod started: the tenth `NumberFormatException` (for a price such as `12.50` where cents were expected) is the moment the failures begin. If `availablePermits()` is exported, it steps from 10 down by one per parse error and never comes back up; pods fail at different times because they see the malformed product at different rates.
- **The code, read against the exception types.** The release's client releases on two paths, success and `IOException`, which are the two its tests exercised. The parse sits between them and the success `release`, outside any `finally`. In the lab, ten `IOException`s left all 3 permits in place, while three parse errors took a semaphore of 3 to 2, 1 and 0, after which a good request failed with `TimeoutException("no permit within PT0.1S")` within 2 s [Lab: Q12OutputsTest.q12_29](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java) (`q12_29_ioErrorsReturnTheirPermits`, `q12_29_parseErrorsLeakPermits`).

*The fix.* One `release` in `finally`, entered only after `tryAcquire` returned `true`, around everything that runs under the permit: the call *and* the parse. [§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)'s `PartnerApiLimiter` is that shape, and the fixed client simply runs fetch-and-parse inside it. In the lab, five parse errors through the fixed client still failed their calls, all 3 permits were back, and the next good call returned its quote [Lab: Q12OutputsTest.q12_29](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/outputs/Q12OutputsTest.java) (`q12_29_fixedClientKeepsItsPermits`). Put the release only on the acquired path: a `release` in a `finally` that also runs after a failed `tryAcquire` raises the count above 10, and the partner's limit is then exceeded instead [Lab: SemaphoreTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s11/SemaphoreTest.java). Separately, fix or tolerate the price format, which is a parsing bug, not a concurrency one.

*Prevention and monitoring.* A unit test per guarded region that makes the protected call throw an *unchecked* exception and asserts that `availablePermits()` is back to the limit; a review rule that `acquire`/`tryAcquire` is followed directly by `try`, with `release` in its `finally` (the same rule as for `lock()`, [Q12.03](#q12-03)); an `availablePermits()` gauge with an alert when it stays below the limit while no calls are in flight; and a timed `tryAcquire` shorter than the request deadline, as here, so that even a leak degrades into fast errors rather than parked request threads. [Exercise 12.2](#ex12-2) builds a limiter with a guard against double release and those metrics.

**Code.** The approach: the release's client releases on the two paths it knew about; the fix moves everything under the permit inside the limiter, whose `release` is in `finally`.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_29.java
        public Quote quote(String sku, Duration maxWait) throws Exception {
            if (!permits.tryAcquire(maxWait.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new TimeoutException("no permit within " + maxWait);
            }
            String body;
            try {
                body = api.fetch(sku);
            } catch (IOException e) {
                permits.release();
                throw e;
            }
            Quote quote = parse(body); // new in the release: NumberFormatException skips the release below
            permits.release();
            return quote;
        }
```

The fix, `FixedClient` in the same file:

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/outputs/Q12_29.java
        public Quote quote(String sku, Duration maxWait) throws Exception {
            return limiter.call(() -> parse(api.fetch(sku)), maxWait);
        }
```

**Follow-ups an interviewer will ask.**
- *Could a `Semaphore` be the connection pool for the partner calls?* No: a semaphore limits how many callers proceed, and it holds, hands out and reuses nothing; the Javadoc's own pool example keeps the items in a separate, separately synchronized structure and uses the semaphore only to guarantee "that an item is available for use" [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html). The HTTP client's connection pool, or HikariCP for a database ([22](22-jdbc-and-connection-pooling.md)), does the pooling; the semaphore caps concurrency in front of it.
- *Is this a bulkhead?* Yes, a semaphore bulkhead: it caps how many request threads one dependency can occupy, so a slow partner cannot take the whole server. Comparing it with a thread-pool bulkhead, which also isolates the calling threads and adds a timeout on the call itself, is [42](42-resilience-patterns.md)'s.
- *Why `tryAcquire` with a timeout instead of `acquire`?* With `acquire`, a leak, or a partner that slows down, parks request threads without limit until the server has none left; the timed form returns `false` after the wait, which here turned a hidden leak into a visible error [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html).
- *Should the semaphore be fair?* For guarding a resource, the Javadoc recommends it, "to ensure that no thread is starved out from accessing a resource" [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html); fairness would not have prevented this leak, only changed which callers waited.

**Trap to avoid.** Raising the permit count, or restarting pods on a schedule. Both only stretch the time until the permits run out again, and a higher count breaks the partner's limit on the pods that have not leaked yet; the leak is in the code path, and the fix is `try`/`finally`.

</details>

<a id="q12-30"></a>
### Q12.30 · Production scenario · Monthly totals are occasionally off by a few cents, no exception anywhere, nothing reproduces locally: finding the race
<!-- ledger: architect-md-05-16, architect-md-05-21 -->

*As the interviewer frames it:* "Our settlement service credits merchants for every card payment and pays out monthly. Finance reports that each month a handful of merchant statements are a few cents to a few euros *too low*; a different handful every month, mostly our busiest merchants. No exception in any log, the nightly job reports success, and when we replay a merchant's postings on a laptop the total is right every time. Where do you start, how do you prove what it is, and how do you make sure it never comes back unnoticed?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Intermittent, load-dependent, silent, and only ever in one direction is the signature of a lost update: two concurrent postings to the same account read the same old balance, and the second write overwrites the first. First locate the shared state: inside one JVM (an in-memory balance map) or across instances (a database row updated by read-modify-write), and rule out look-alikes such as a stale cache or replica lag, which would change when the report is re-run. Then prove it with evidence built for races: a reconciliation of each balance against an independent, append-only journal of postings, ordered logs with a sequence number and the thread name, and a barrier-aligned stress test with more threads than cores, which turns a monthly event into one that happens in seconds. The fix is one atomic action per update (`merge` in memory, `balance = balance + ?` or a version check in the database); the prevention is a reconciliation that runs every day.

**Full explanation.**

*What the symptoms say.* A sequential bug, such as rounding or a wrong currency conversion, would reproduce on the laptop with the same postings; this one does not, so the result depends on timing. "Too low" for credits means postings are lost, not double-counted. The busiest merchants are the accounts most likely to receive two postings within the same few microseconds. No exception is expected: a lost update is two legal writes, one of which hides the other, and nothing in the JVM objects to that ([11 §5](11-concurrency-threads-and-jmm.md#5-race-conditions-and-atomicity-check-then-act-and-read-modify-write)). [Q11.12](11-concurrency-threads-and-jmm.md#q11-12) works the arithmetic of lost increments on a plain `int`.

*Hypotheses, ranked.*
1. **A compound action on shared state inside one JVM:** `get` then `put` on a `ConcurrentHashMap` of balances, or `balance += amount` on an object shared by request threads. Fits intermittent, load-dependent, silent and one-directional.
2. **The same lost update across instances:** two pods each read a merchant's balance row, add, and write it back, with no row lock and no version column. Same symptoms; it belongs to the database ([17 §10](17-spring-transactions.md#10-optimistic-and-pessimistic-locking-retries-and-deadlocks), [24](24-jpa-performance-and-locking.md)), and it survives any fix inside the JVM.
3. **A look-alike:** the statement job reads a cache or a lagging replica and misses the last postings ([40](40-distributed-systems-fundamentals.md)). It produces "sometimes too low" as well, but the numbers change when the statement is regenerated an hour later, which a race's do not.

*The evidence, in the order to collect it.*
- **Regenerate the statement later, from the primary.** If the total is now right, it was lag or caching (hypothesis 3), and a trace of which replica served the read confirms it ([44](44-observability-logging-metrics-slos.md)). If it is still wrong by the same amount, postings were really lost.
- **Find where the balance is computed.** If each balance lives in one pod's memory (hypothesis 1), look there; if pods share a database row and the code does `SELECT` then `UPDATE balance = ?` (hypothesis 2), look at the transaction code. The question "where does the shared state live" decides which code to read ([§12](#12-finding-contention-and-races-in-production-and-testing-concurrent-code)'s triage diagram).
- **Reconcile against an independent journal.** An append-only journal of every posting, written through its own thread-safe path before the balance is touched, lets a job compare each balance with the sum of its entries and report the account, the expected and the actual amount. In the lab, one posting recorded but not applied produced exactly one mismatch, `acct-2` expected 345 and actual 300, and none for the other account [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java). If the service has no such journal, the card network's settlement file or the payment table is the independent record to reconcile against.
- **Order the postings of one bad account.** With a sequence number from one shared `AtomicLong` and the thread name on every journal entry, sorting an account's entries by sequence shows two postings from different threads close together where the balance reflects only one; in the lab the journal's sequence numbers were exactly 1 to 16,000 in 20 of 20 runs of 8 threads × 2,000 postings, so the order is complete [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java).
- **Review the update path for the three shapes:** check-then-act, a compound action over thread-safe calls, and a field shared without a lock, `volatile` or atomic ([§12](#12-finding-contention-and-races-in-production-and-testing-concurrent-code)). The usual finding is the middle one: every call on the map is thread-safe, and the posting is still lost.
- **Reproduce under stress before fixing.** More threads than cores, released together through one `CyclicBarrier`, many postings to a few accounts. The laptop replay was sequential, which is why it never failed. In the lab on 2026-12-25 (JDK 25.0.5.1, 4 CPUs, three manual runs of 20 stress runs each), the `get`-then-`put` ledger lost postings in 60 of 60 runs and the `merge` ledger reconciled in every run; that is an observation of one machine, so the test asserts only the permitted range for the broken ledger and the exact total for the fixed one [Lab: LedgerReconciliationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/s12/LedgerReconciliationTest.java).

*The fix.* Make the read, the addition and the write one atomic action. In memory: `ConcurrentHashMap.merge(account, cents, Long::sum)`, whose "entire method invocation is performed atomically" for that key [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java), or a `LongAdder` per account if only sums are needed ([§7](#7-contention-longadder-striping-and-false-sharing-contended)). In the database: an `UPDATE … SET balance = balance + ?` in one statement, or optimistic locking with a version column and a retry ([17 §10](17-spring-transactions.md#10-optimistic-and-pessimistic-locking-retries-and-deadlocks)). Then correct the past months from the journal, which is why the journal must be independent of the code that lost the postings.

*Prevention and monitoring.* Keep the reconciliation as a daily job with an alert on any persistent mismatch, run when writers are quiet or up to a confirmed journal sequence, because a check that races with the writers reports noise and gets ignored; keep the barrier-aligned stress test of the ledger in CI, sized from `availableProcessors()`; add the three shapes to the review checklist for shared state; and for questions about the memory model itself (can this read see a stale value), use the specialist harness jcstress, which this guide describes but does not run ([§12](#12-finding-contention-and-races-in-production-and-testing-concurrent-code), [VERSIONS](../VERSIONS.md)).

**Code.** The approach: the two ledgers differ in one method. The broken one reads with `get` and writes with `put`, two thread-safe calls; the fixed one does both in one `merge`.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/CheckThenActLedger.java
    public void post(Posting posting) {
        Long old = balances.get(posting.account());
        long updated = (old == null ? 0 : old) + posting.cents();
        balances.put(posting.account(), updated);
    }
```

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/s12/MergingLedger.java
    public void post(Posting posting) {
        balances.merge(posting.account(), posting.cents(), Long::sum);
    }
```

**Follow-ups an interviewer will ask.**
- *Why did the laptop replay never fail?* It posted one entry at a time on one thread, so there was never a second posting inside the window between `get` and `put`. A race needs overlap, which comes from concurrency and cores, not from the data; that is why the reproduction uses more threads than cores and a barrier.
- *We added a log line in `post` and the problem disappeared in staging. Fixed?* No. The log call changes the timing and, through `PrintStream`'s monitor, adds synchronization, so the window shrinks or moves; the compound action is still there and returns when the log level changes [Src: JDK 25, java.io.PrintStream](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/io/PrintStream.java).
- *Would `synchronized` on `post` be an acceptable fix?* It is correct, but it serializes every posting of every merchant through one lock; `merge` locks only the bin of the key being updated, so postings to different merchants proceed in parallel. On a hot path, one lock is the scaling limit of [Q11.29](11-concurrency-threads-and-jmm.md#q11-29).
- *If the stress test passes 10,000 times after the fix, is the code proven correct?* No: a passing run shows only that the interleavings it got were harmless. Correctness comes from every update being one atomic action, which a reviewer verifies by reading the code; the test guards against regressions [Doc: JLS §17.4.5](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html#jls-17.4.5).

**Trap to avoid.** Starting with a debugger, or trying to reproduce on a laptop until it happens. A race found by luck is not found; the evidence that works is an invariant that should hold and does not (the reconciliation), the order of events (sequence numbers and thread names), and a stress test that makes the overlap certain.

</details>

<!-- /TASK: QB-M12-04 -->

## Hands-on exercises

<!-- TASK: EX-M12-01 -->
<a id="ex12-1"></a>
### Exercise 12.1 · Transfers between accounts without deadlock

**Problem.** A wallet service keeps each customer's balance in memory, in cents, and moves money between wallets thousands of times a second: payments, refunds, top-ups from a promotions account. One service-wide lock would be correct but would let only one transfer run at a time, so every `Account` is guarded by its own `ReentrantLock`, and a transfer holds the locks of exactly its two accounts. Write `AccountService` with `transfer(from, to, amountCents)` and `tryTransfer(from, to, amountCents, timeout)` so that no mix of concurrent transfers can deadlock, a transfer that waits can be cancelled or given a time limit, and no exit path, normal or exceptional, leaves a lock held or half a transfer done. Then prove the deadlock you avoided is real: show the naive "lock the source, then the destination" version deadlocking on every run, not only under bad luck.

The account is given. Its balance changes only through `withdraw` and `deposit`, which refuse to run unless the caller holds the account's lock:

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex1/Account.java
public final class Account {

    private final long id;
    private final ReentrantLock lock;
    private long balanceCents; // guarded by lock

    void withdraw(long amountCents) {
        requireHeld();
        if (amountCents > balanceCents) {
            throw new InsufficientFundsException(id, balanceCents, amountCents);
        }
        balanceCents -= amountCents;
    }

    void deposit(long amountCents) {
        requireHeld();
        balanceCents = Math.addExact(balanceCents, amountCents);
    }

    // Throws ArithmeticException if a deposit of this amount would overflow, without changing anything.
    void requireRoomFor(long amountCents) {
        requireHeld();
        Math.addExact(balanceCents, amountCents);
    }

    private void requireHeld() {
        if (!lock.isHeldByCurrentThread()) {
            throw new IllegalStateException("account " + id + " changed without holding its lock");
        }
    }
}
```

The omitted members are the constructors (a public one that creates a non-fair `ReentrantLock`, and a package-private one that accepts the lock, for tests), `id()`, `balanceCents()` (which reads under the lock) and the package-private `lock()`. `isHeldByCurrentThread()` is the check the `ReentrantLock` Javadoc itself recommends for "a method that should only be called while a lock is held"; it is meant for debugging and testing, and here it turns a forgotten lock into an exception instead of a silent race [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java). `InsufficientFundsException` is an unchecked domain exception that carries the account id, its balance and the amount requested.

**Constraints.**
- One `ReentrantLock` per account and no lock that covers all accounts: transfers between disjoint pairs must run in parallel. No `synchronized`, no `Thread.sleep`.
- Account ids are unique and never change; amounts are positive `long` cents.
- `transfer` waits as long as it takes but responds to interruption; `tryTransfer` waits at most `timeout` *in total* for both locks.
- The classes follow STYLE-GUIDE §7.1: small methods, at most 4 injected dependencies, a named pattern instead of one long class.

**Acceptance criteria.**
- [ ] (1) `transfer` conserves the total and cannot deadlock: 8 threads making 10,000 random transfers each among 10 accounts, in every direction at once, finish within 10 s, every balance equals its opening balance plus what the transfers brought it, no lock is left held and `findDeadlockedThreads()` reports nothing, in each of 10 repetitions.
- [ ] (2) A transfer to the same account moves nothing and takes that account's lock once (hold count 1, never 2), so it cannot wait for itself.
- [ ] (3) While another thread holds either account's lock, `tryTransfer` with a 100 ms timeout returns `false` in at least 100 ms and less than 2 s, leaves both balances unchanged and holds no lock; once the lock is free, the same call succeeds.
- [ ] (4) A thread waiting inside `transfer`, for its first lock or for its second, can be cancelled: interrupting it ends the call with `InterruptedException` within 2 s, nothing has moved, and it holds no lock.
- [ ] (5) Insufficient funds throws `InsufficientFundsException` with the account id, balance and amount, whichever of the two accounts is locked first; nothing moves and both locks end up released (`isLocked()` is `false`). A deposit that would overflow the destination is refused the same way.
- [ ] (6) A contrast test shows the naive version (lock `from`, then `to`) deadlocking when two threads transfer in opposite directions, every run: `ThreadMXBean.findDeadlockedThreads()` reports exactly those two threads, both `WAITING`, and interrupting them releases both locks with nothing moved.

<details><summary>Hint 1</summary>

Go back to the four conditions of [§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection) and pick the one you can remove at no run-time cost. A transfer knows both its accounts before it takes any lock, and every account has a unique id: what does that let every thread agree on, whatever the direction of the money? Then look at the two degenerate pairs that rule needs an answer for: a transfer from an account to itself, and two different `Account` objects that claim the same id.

</details>

<details><summary>Hint 2</summary>

Count the exits of a transfer: it moves the money, it finds insufficient funds, it is interrupted while waiting for its first lock, it is interrupted (or times out) while holding the first and waiting for the second. Each must leave holding nothing. Two tools make that mechanical: an object that owns the locks taken and releases them in `close()`, so a try-with-resources block cannot forget one; and, for the timed version, a deadline computed once so the second `tryLock(time, unit)` only gets what is left of the budget. For criterion 6 the problem is the opposite: you want the deadlock to happen *every* time, so each thread must be held between its two acquisitions until the other has its first lock. Since the account accepts its lock in a constructor, the test can hand it a `ReentrantLock` that does exactly that.

</details>

<details><summary>Worked solution</summary>

**Approach.** Remove the circular wait with a global lock order by account id, and keep the code that takes and releases locks apart from the code that moves money. A `PairLocking` strategy takes the two locks and returns them in a `HeldLocks` holder; `AccountService` runs the money movement inside a try-with-resources block on that holder. The naive order is a second `PairLocking`, used only by the contrast test, so the same service can be run both ways (Strategy).

1. **Order by id, whatever the direction.** `GlobalOrderLocking` locks the account with the lower id first. Every thread then asks for locks in increasing id order, so a thread waiting for a lock holds only lower-numbered ones, every arrow of the wait-for graph points up, and no cycle can close ([§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)). Two different accounts with the same id have no order, so they are refused with `IllegalArgumentException` before any lock is taken.
2. **Waiting with the first lock held is safe here.** With a global order, a thread that holds the lower lock and waits for the higher one cannot be part of a cycle, so the second acquisition may block. That is the difference from [§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s `tryMove`, which takes the locks in the caller's order and therefore must never wait while holding one.
3. **Every wait is cancellable.** `lockBoth` uses `lockInterruptibly()` for both locks: if the thread "is interrupted while acquiring the lock", it gets `InterruptedException` and its interrupt status is cleared [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java). If that happens while it waits for the second lock, a `finally` guarded by a `both` flag releases the first before the exception leaves, so the method either returns with both locks held or throws holding none. `lock()` would ignore the interrupt, and a deadlock built on it lasts until the process ends ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)).
4. **One budget for both locks.** `tryLockBoth` computes the deadline once. The first `tryLock(time, unit)` gets the whole timeout, the second gets `deadline - System.nanoTime()`; if that is zero or less, "the method will not wait at all" [Src: JDK 25, java.util.concurrent.locks.ReentrantLock](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/ReentrantLock.java). On a failure the first lock is released and the result is empty. Unlike the untimed `tryLock()`, the timed form honors a fair lock's queue: "an available lock *will not* be acquired if any other threads are waiting for the lock" (same source), so a fair account lock would stay fair through `tryTransfer`.
5. **The same account is locked once.** `from == to` takes one lock and returns a holder of one lock. The naive "lock `from`, then `to`" takes the same `ReentrantLock` twice: reentrancy only raises the hold count to 2, but with a non-reentrant lock (a `Semaphore(1)`, a `StampedLock` write lock, [§3](#3-readwritelock-and-stampedlock-shared-reads-and-optimistic-reads)) that thread would wait for itself forever.
6. **Release in reverse order, on every path.** `HeldLocks.close()` releases the second lock, then the first in a `finally`, so one failed `unlock()` cannot strand the other. `AccountService` never calls `unlock()` itself: try-with-resources calls `close()` however the block ends.
7. **Check before changing.** With both locks held, `move` asks the destination whether the deposit fits (`Math.addExact` throws `ArithmeticException` on overflow) and lets `withdraw` check the funds; both checks happen before either balance changes, so a refused transfer moves nothing, and the exception leaves through `close()`.

The strategy and the holder:

```java
package dev.interview.concurrency.m12.ex1;

import java.time.Duration;
import java.util.Optional;

// Exercise 12.1: how a transfer takes the locks of its two accounts (a Strategy, so the deadlock-prone order and the
// safe one can run the same AccountService). Both methods either return with every lock they took held, or throw or
// return empty with none of them held.
public interface PairLocking {

    // Waits as long as it takes, but can be cancelled: an interrupt ends the wait with InterruptedException.
    HeldLocks lockBoth(Account from, Account to) throws InterruptedException;

    // Waits at most the timeout, in total, for both locks; empty when it could not take them in time.
    Optional<HeldLocks> tryLockBoth(Account from, Account to, Duration timeout) throws InterruptedException;
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex1/PairLocking.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex1/PairLocking.java)</sub>

```java
package dev.interview.concurrency.m12.ex1;

import java.util.concurrent.locks.Lock;

// Exercise 12.1: the locks a PairLocking acquired, released by close() in the reverse order of acquisition, so a
// try-with-resources block cannot forget one or release them in the wrong order. One lock when both accounts are the
// same account. The holder is used by the thread that acquired the locks, and closed once.
public final class HeldLocks implements AutoCloseable {

    private final Lock first;
    private final Lock second; // null when only one lock was taken

    private HeldLocks(Lock first, Lock second) {
        this.first = first;
        this.second = second;
    }

    static HeldLocks of(Lock only) {
        return new HeldLocks(only, null);
    }

    static HeldLocks of(Lock first, Lock second) {
        return new HeldLocks(first, second);
    }

    @Override
    public void close() {
        try {
            if (second != null) {
                second.unlock();
            }
        } finally {
            first.unlock();
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex1/HeldLocks.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex1/HeldLocks.java)</sub>

The global order. `Ordered` is the one place that decides which lock comes first:

```java
package dev.interview.concurrency.m12.ex1;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

// Exercise 12.1's lock order: whatever the direction of the transfer, the account with the lower id is locked first.
// Every thread climbs the same staircase, so no cycle of waiting threads can form (M12 §4), and a thread may wait for
// its second lock while holding the first. A transfer to the same account takes that account's lock once.
public final class GlobalOrderLocking implements PairLocking {

    @Override
    public HeldLocks lockBoth(Account from, Account to) throws InterruptedException {
        if (from == to) {
            from.lock().lockInterruptibly();
            return HeldLocks.of(from.lock());
        }
        Ordered pair = Ordered.of(from, to);
        pair.first().lockInterruptibly();
        boolean both = false;
        try {
            pair.second().lockInterruptibly();
            both = true;
        } finally {
            if (!both) {
                pair.first().unlock(); // interrupted while waiting for the second: leave holding nothing
            }
        }
        return HeldLocks.of(pair.first(), pair.second());
    }

    @Override
    public Optional<HeldLocks> tryLockBoth(Account from, Account to, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        if (from == to) {
            return from.lock().tryLock(timeout.toNanos(), NANOSECONDS)
                    ? Optional.of(HeldLocks.of(from.lock()))
                    : Optional.empty();
        }
        Ordered pair = Ordered.of(from, to);
        if (!pair.first().tryLock(timeout.toNanos(), NANOSECONDS)) {
            return Optional.empty();
        }
        boolean both = false;
        try {
            // What is left of the budget; zero or less means "do not wait at all".
            both = pair.second().tryLock(deadline - System.nanoTime(), NANOSECONDS);
        } finally {
            if (!both) {
                pair.first().unlock();
            }
        }
        return both ? Optional.of(HeldLocks.of(pair.first(), pair.second())) : Optional.empty();
    }

    // The two locks of a transfer between different accounts, lower id first.
    private record Ordered(ReentrantLock first, ReentrantLock second) {

        static Ordered of(Account a, Account b) {
            if (a.id() == b.id()) {
                throw new IllegalArgumentException("two accounts share id " + a.id() + ": no lock order between them");
            }
            return a.id() < b.id() ? new Ordered(a.lock(), b.lock()) : new Ordered(b.lock(), a.lock());
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex1/GlobalOrderLocking.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex1/GlobalOrderLocking.java)</sub>

The service, which knows nothing about lock order:

```java
package dev.interview.concurrency.m12.ex1;

import java.time.Duration;
import java.util.Optional;

// Exercise 12.1's solution: moves money between two accounts while holding both accounts' locks, so no other
// transfer can see or change either balance halfway. How the locks are taken is the PairLocking's job (a Strategy);
// with GlobalOrderLocking no set of concurrent transfers can deadlock. Every exit, normal or exceptional, releases
// both locks through the try-with-resources block.
public final class AccountService {

    private final PairLocking locking;

    public AccountService(PairLocking locking) {
        this.locking = locking;
    }

    // Waits for both locks as long as it takes; an interrupt ends the wait with InterruptedException, nothing moved.
    public void transfer(Account from, Account to, long amountCents) throws InterruptedException {
        requirePositive(amountCents);
        try (HeldLocks held = locking.lockBoth(from, to)) {
            move(from, to, amountCents);
        }
    }

    // false when both locks could not be taken within the timeout; nothing has moved then.
    public boolean tryTransfer(Account from, Account to, long amountCents, Duration timeout)
            throws InterruptedException {
        requirePositive(amountCents);
        Optional<HeldLocks> locks = locking.tryLockBoth(from, to, timeout);
        if (locks.isEmpty()) {
            return false;
        }
        try (HeldLocks held = locks.get()) {
            move(from, to, amountCents);
        }
        return true;
    }

    // Called with both locks held. Both checks run before anything changes, so an InsufficientFundsException (or an
    // overflow of the destination) leaves both balances as they were. A transfer to the same account moves nothing.
    private static void move(Account from, Account to, long amountCents) {
        if (from == to) {
            return;
        }
        to.requireRoomFor(amountCents);
        from.withdraw(amountCents);
        to.deposit(amountCents);
    }

    private static void requirePositive(long amountCents) {
        if (amountCents <= 0) {
            throw new IllegalArgumentException("amount must be positive: " + amountCents);
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex1/AccountService.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex1/AccountService.java)</sub>

The contrast of criterion 6 needs the deadlock to form on every run. `NaiveLocking` (test side) locks `from` and then `to`. Each account gets an `AligningLock`, a `ReentrantLock` whose first `lockInterruptibly()` waits at a shared `CyclicBarrier` *after* acquiring, so each thread holds its first lock before either asks for its second, the timing that production needs bad luck for:

```java
package dev.interview.concurrency.m12.ex1;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

import dev.interview.concurrency.m12.support.Threads;
import java.io.Serial;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

// Test side: a ReentrantLock that, the first time it is acquired through lockInterruptibly, waits at a shared barrier
// until the other AligningLock has been acquired too. Two opposite naive transfers then each hold one lock before
// either asks for its second, so the deadlock forms on every run instead of by bad luck (M12 §4).
final class AligningLock extends ReentrantLock {

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient CyclicBarrier bothHoldOne;
    private final AtomicBoolean aligned = new AtomicBoolean();

    AligningLock(CyclicBarrier bothHoldOne) {
        this.bothHoldOne = bothHoldOne;
    }

    @Override
    public void lockInterruptibly() throws InterruptedException {
        super.lockInterruptibly();
        if (aligned.compareAndSet(false, true)) {
            waitForTheOther();
        }
    }

    // Holding this lock, waits for the other thread to hold its own; on any failure leaves holding nothing.
    private void waitForTheOther() throws InterruptedException {
        try {
            bothHoldOne.await(Threads.DEFAULT_BOUND.toNanos(), NANOSECONDS);
        } catch (BrokenBarrierException | TimeoutException e) {
            unlock();
            throw new IllegalStateException("the other lock was never taken", e);
        } catch (InterruptedException e) {
            unlock();
            throw e;
        }
    }
}
```
<sub>Source: [labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1/AligningLock.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1/AligningLock.java)</sub>

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1/AccountServiceTest.java
    @Test
    @DisplayName("Ex12.1 · (6) the naive order deadlocks two opposite transfers; ThreadMXBean finds the cycle and"
            + " interrupting both threads releases it")
    void naiveOrderDeadlocks() throws InterruptedException {
        CyclicBarrier bothHoldOne = new CyclicBarrier(2);
        Account a = new Account(1, 5_000, new AligningLock(bothHoldOne));
        Account b = new Account(2, 5_000, new AligningLock(bothHoldOne));
        AccountService naive = new AccountService(new NaiveLocking());
        AtomicReference<Throwable> endedAtoB = new AtomicReference<>();
        AtomicReference<Throwable> endedBtoA = new AtomicReference<>();
        Thread aToB = Threads.startDaemon("a-to-b", () -> transferCatching(naive, a, b, endedAtoB));
        Thread bToA = Threads.startDaemon("b-to-a", () -> transferCatching(naive, b, a, endedBtoA));
        try {
            long[] cycle = awaitCycle();
            assertThat(cycle).containsExactlyInAnyOrder(aToB.threadId(), bToA.threadId());
            assertThat(aToB.getState()).isEqualTo(Thread.State.WAITING);
            assertThat(bToA.getState()).isEqualTo(Thread.State.WAITING);
        } finally {
            aToB.interrupt(); // lockInterruptibly is the way out of the cycle
            bToA.interrupt();
        }
        Threads.joinAll(BOUND, aToB, bToA);
        assertThat(endedAtoB.get()).isInstanceOf(InterruptedException.class);
        assertThat(endedBtoA.get()).isInstanceOf(InterruptedException.class);
        assertThat(a.lock().isLocked()).isFalse();
        assertThat(b.lock().isLocked()).isFalse();
        assertThat(a.balanceCents()).isEqualTo(5_000);
        assertThat(b.balanceCents()).isEqualTo(5_000);
        assertThat(THREADS.findDeadlockedThreads()).isNull();
    }
```

`findDeadlockedThreads()` finds the cycle because `ReentrantLock` is an ownable synchronizer: its AQS records the exclusive owner, which the JVM can follow from each waiting thread to the next ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer); [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html)). The subclass changes when the thread waits at the barrier, not how the lock is owned.

**How each criterion is met.**
- (1) `randomTransfersConserveTheTotal` (10 repetitions) releases 8 threads through one barrier ([§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)); each makes 10,000 transfers between random accounts, sometimes the same one, of 1 to 100 cents, and records every delta in an `AtomicLongArray`. The opening balance is 10,000,000 cents, more than can ever leave one account, so no transfer is refused. `Threads.runConcurrently` fails the test if any thread is still alive after 10 s; then every balance must equal its opening balance plus its delta, the total must equal 10 × 10,000,000, no lock may be held and `findDeadlockedThreads()` must return `null` [Lab: AccountServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1/AccountServiceTest.java).
- (2) `selfTransferTakesTheLockOnce` asserts a hold count of 1 inside `lockBoth(a, a)` and an unlocked account after `close()`; `transfer(a, a, …)` and `tryTransfer(a, a, …)` leave the balance at 5,000 and the lock free. The same test shows the contrast: `NaiveLocking.lockBoth(a, a)` reaches a hold count of 2 [Lab: AccountServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1/AccountServiceTest.java).
- (3) `tryTransferGivesUpWithinItsBound` runs twice, with a holder thread on the source and then on the destination. `tryTransfer(…, 100 ms)` returns `false` after at least 100 ms and less than 2 s, the other account's lock is free (when the holder has the destination, the source's lock was taken and given back), both balances are 5,000, and after the holder releases, the same call returns `true` and moves the money [Lab: AccountServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1/AccountServiceTest.java).
- (4) `waitingTransferCanBeCancelled` runs twice: the holder owns the lower-id account (the transferrer waits for its first lock, holding nothing) or the higher-id one (it holds the first and waits for the second). The test waits, with a bound, until the transferrer is `WAITING` and queued on the held lock, interrupts it, and asserts it ended with `InterruptedException` within 2 s, that the other lock is free, and after the holder releases that both locks are free and both balances unchanged. The transfer runs from the higher id to the lower, to show the order does not follow the direction [Lab: AccountServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1/AccountServiceTest.java).
- (5) `insufficientFundsMovesNothing` asserts the exception's account id, balance and amount for a transfer whose source is locked first, and the exact message `account 2 holds 300 cents, 301 requested` for a `tryTransfer` whose source is locked second; balances 500 and 300 and both locks free afterwards. `overflowingDepositMovesNothing` sends 1 cent to an account at `Long.MAX_VALUE`: `ArithmeticException`, the source still at 500, both locks free [Lab: AccountServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1/AccountServiceTest.java).
- (6) `naiveOrderDeadlocks` (above) asserts that the cycle contains exactly the two transfer threads, both `WAITING`; after the interrupts, both calls ended with `InterruptedException`, both locks are free, both balances are 5,000 and `findDeadlockedThreads()` returns `null` [Lab: AccountServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1/AccountServiceTest.java).

The class (18 test runs with the repetitions and parameters) was green in 3 of 3 runs (2026-12-26, JDK 25.0.5.1, linux-x64 container).

**Alternative approach:** remove hold-and-wait instead of the circular wait, the way [§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s `tryMove` does: take the source with the untimed `tryLock()`, then the destination, and if either fails release everything, back off for a random time and retry until a budget runs out. It needs no order at all, so it works when the locks are discovered while running or belong to code you cannot change. **Trade-offs:** the ordered version never retries and never wastes work, but every path in the code base must use the one method that knows the order; the back-off version works without an order but turns contention into retries, can livelock if the back-off is not random, and makes every caller handle "did not get the locks" even when nothing was wrong. A single service-wide lock is the third option: it cannot deadlock and is the simplest to get right, at the price of running one transfer at a time per JVM.

**Interviewer follow-ups.**
- *"Now each transfer also credits a fee to one shared fee account."* Sort all the locks of a transfer by id and take them in that order; `HeldLocks` becomes a list released in reverse. The new problem is not deadlock but contention: every transfer now queues on the fee account's lock, which turns parallel transfers back into a single line ([§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)'s lock convoy). Keep the fee out of the lock: add it to a `LongAdder` and settle it to the account in batches ([§7](#7-contention-longadder-striping-and-false-sharing-contended)).
- *"Why not order by `System.identityHashCode` and skip the ids?"* Identity hashes are not unique, so two accounts can tie and then have no order; the fix [§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection) gives is a tie-breaker lock taken first only on a tie. A real, unique key is simpler and costs nothing ([§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)).
- *"We run three pods and the balances live in PostgreSQL."* These locks exist only inside one JVM, so they protect nothing across pods. Move the guarantee to the database: one transaction that locks both rows with `SELECT … FOR UPDATE` in id order (the same ordering argument, applied to row locks), or an optimistic version column with retries. PostgreSQL, unlike the JVM, detects a deadlock and aborts one transaction, which the application retries ([17 §10](17-spring-transactions.md#10-optimistic-and-pessimistic-locking-retries-and-deadlocks); [24](24-jpa-performance-and-locking.md)).
- *"Would the naive version deadlock on virtual threads too, and would the test still see it?"* The cycle forms the same way: two threads, each holding one lock and waiting for the other, whatever kind of thread they are. Detection is what changes: `findDeadlockedThreads()` states that cycles that include virtual threads are not found [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html), so the evidence moves to a thread dump of the virtual threads' stacks ([14](14-concurrency-virtual-threads.md)). The prevention, the global order, does not depend on the kind of thread.

**Tests:** [AccountServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1/AccountServiceTest.java) (criteria 1 to 6), with the test-side contrast [NaiveLocking](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1/NaiveLocking.java) and [AligningLock](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex1/AligningLock.java).

</details>
<!-- /TASK: EX-M12-01 -->

<!-- TASK: EX-M12-02 -->
<a id="ex12-2"></a>
### Exercise 12.2 · A permit-limited client with no leaked permits

**Problem.** A pricing service calls a partner's quote API, which accepts at most 4 concurrent calls per client and answers the fifth with an error. Dozens of request threads may want a quote at the same moment, and each request has its own deadline. Write `LimitedClient<T>`, a wrapper around the slow call that lets at most N calls run at once, makes a caller wait for a free slot no longer than the timeout it passes, and then rejects it with an exception that says how long it waited. No exit path may cost a permit: not a failing call, not an interrupt while waiting, not an interrupt during the call. No exit path may add one either, even when a caller that holds a permit across several steps releases it in its own `finally` and the client releases it again. Count every attempt as succeeded, failed or rejected, and let the constructor choose whether waiting callers are served in arrival order.

The downstream is given as a functional interface, so tests can make it fast, slow, failing or blocked on a latch:

```java
package dev.interview.concurrency.m12.ex2;

// Exercise 12.2: the slow call that LimitedClient protects, such as an HTTP request to a partner API that allows only
// a few concurrent calls per client. Any exception it throws is the downstream's failure, not the limiter's.
@FunctionalInterface
public interface Downstream<T> {

    T send(String request) throws Exception;
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex2/Downstream.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex2/Downstream.java)</sub>

**Constraints.**
- A `java.util.concurrent.Semaphore` does the limiting; no `synchronized`, no lock of your own around the call, no `Thread.sleep`.
- `call(request, timeout)` never waits longer than `timeout` for a permit, and a timeout of zero or less does not wait at all. There is no untimed wait anywhere on the call path.
- The limit, the downstream and the fairness choice come in through the constructor; the classes follow STYLE-GUIDE §7.1: small methods, at most 4 injected dependencies, a named pattern instead of one long class.

**Acceptance criteria.**
- [ ] (1) With 32 callers making 50 calls each through a limit of 4, the number of calls inside the downstream, tracked with an `AtomicInteger` high-water mark, never exceeds 4, every call succeeds and all 4 permits are free at the end, in each of 20 repetitions; and the limit is reachable: 4 calls held inside the downstream are all there at once, with 0 permits left.
- [ ] (2) With every permit busy, `call(request, 100 ms)` fails after at least 100 ms and less than 2 s with `RejectedCallException`, which carries the timeout and the time actually waited; the downstream is not called and nothing is released. A timeout of zero is rejected at once.
- [ ] (3) A downstream exception, checked or unchecked, or an interrupt never leaks a permit: after 1,000 calls from 8 threads, a fifth of them succeeding, three fifths failing inside the downstream (`IOException`, `IllegalStateException`, `InterruptedException`) and a fifth made by an already interrupted caller, `availablePermits()` equals 4, in each of 10 repetitions. A caller interrupted while it waits in the queue, and a call interrupted inside the downstream, both end with `InterruptedException`, and the permit count is back to the limit.
- [ ] (4) A permit is released exactly once even if the caller's own `finally` and the client's both run: closing it twice returns one permit (a bare `Semaphore` released twice shows the over-release), and with 8 callers × 100 permits, each closed by two threads at the same moment, a gauge thread never sees `availablePermits()` above 4.
- [ ] (5) Metrics with `LongAdder`: after the callers join, succeeded + failed + rejected equals the number of attempts (16 callers × 100 calls with a timeout short enough that some are rejected), and each counter equals what the callers themselves saw, in each of 20 repetitions.
- [ ] (6) Fairness is a constructor option: `FIFO` builds a fair semaphore and `BARGING` a non-fair one; with `FIFO`, a permit released while a caller is queued goes to that caller and never to a newcomer that asks at the same moment (20 of 20 repetitions); with `BARGING` the newcomer may win, and either way the queued caller is served and no permit is lost. The written answer says what fairness changes and what it costs.

<details><summary>Hint 1</summary>

Go back to the three ways out of [§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)'s `PartnerApiLimiter`: the permit was taken and the call returned, the permit was taken and the call threw, or no permit was taken at all. The `release` belongs to the first two and never to the third, and the timed `tryAcquire` has two ways of not taking a permit: it returns `false`, or it throws `InterruptedException`. Now list what the semaphore cannot tell you: who holds a permit, and whether a given permit was already returned. Criterion 4 asks you to know the second, so something other than the semaphore has to remember it.

</details>

<details><summary>Hint 2</summary>

Turn a taken permit into an object. If `acquire` returns a `Permit` that is `AutoCloseable`, `call` becomes one try-with-resources block, and a caller that needs the permit for longer gets the same object. "Released exactly once" is then a property of that object: a flag that only the first `close()` can flip, set with one compare-and-set ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)) so that two threads closing at the same moment cannot both win. For criterion 6, a newcomer can only beat the queued caller in the short window between the release and the moment the queued caller takes the permit; make sure the queued caller stays inside once it has the permit, or a newcomer that finds the permit free may simply be arriving after the queued call has finished.

</details>

<details><summary>Worked solution</summary>

**Approach.** Keep the semaphore, and put the bookkeeping that it does not do into two small classes around it. `LimitedClient` is a semaphore bulkhead: it takes a permit with a timed `tryAcquire`, runs the downstream, and counts the outcome. `Permit` is a taken permit as an object, a handle whose `close()` gives it back once. `CallMetrics` holds the three counters. The steps:

1. **Wait with a bound, and tell the two ways of not getting a permit apart.** `tryAcquire(timeout, NANOSECONDS)` returns `true` with a permit, returns `false` when "the specified waiting time elapses", does "not wait at all" when the time is zero or less, and throws `InterruptedException` if the thread "has its interrupted status set on entry to this method" or is interrupted while waiting, clearing the interrupt status [Src: JDK 25, java.util.concurrent.Semaphore](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Semaphore.java). On `false`, `acquire` throws `RejectedCallException` with the timeout and the time measured with `System.nanoTime()` around the wait; on `InterruptedException` it rethrows. Both count a rejection and release nothing, because nothing was taken.
2. **One object per permit taken.** Only after `tryAcquire` returned `true` does `acquire` create a `Permit`; `call` opens it in a try-with-resources block, so `close()` runs whether the downstream returns, throws a checked exception, throws an unchecked one or is interrupted. That is [§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)'s rule (release in `finally`, only on the acquired path) made structural, the way [§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)'s rule puts `unlock()` in a `finally` right after `lock()`.
3. **Exactly once, from any thread.** A semaphore "just keeps a count", and "there is no requirement that a thread that releases a permit must have acquired that permit" [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html), so every extra `release()` raises the limit. `Permit.close()` first flips an `AtomicBoolean` from `false` to `true` with `compareAndSet`, which succeeds only "if the current value `== expectedValue`" [Src: JDK 25, java.util.concurrent.atomic.AtomicBoolean](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/AtomicBoolean.java), and calls `release()` only if it won. A second close, from the caller's `finally`, from try-with-resources or from another thread at the same moment, loses the CAS and does nothing. Ownership is still not checked, on purpose: a permit handed to another thread may be closed there, as a semaphore allows.
4. **Count each attempt once.** `acquire` counts the rejections; `call` counts a success after the downstream returns and a failure in each `catch`. The downstream's `InterruptedException` is rethrown as it is, so the caller sees the interrupt; any other `Exception` is wrapped in `DownstreamException` with the request. An `Error` is neither caught nor counted, and its permit still comes back through `close()`, which try-with-resources runs however the block ends. The counters are `LongAdder`s, because every caller writes them and only a metrics scrape reads them ([§7](#7-contention-longadder-striping-and-false-sharing-contended)); `sum()` "is NOT an atomic snapshot" while updates run [Src: JDK 25, java.util.concurrent.atomic.LongAdder](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/atomic/LongAdder.java), so the three add up exactly only once the callers have finished, which is when criterion 5 reads them.
5. **Fairness is the semaphore's.** The `Fairness` enum maps to `new Semaphore(n, fair)`. The timed `tryAcquire` goes through `tryAcquireSharedNanos` to the semaphore's `tryAcquireShared`, and the fair version of that method returns failure while `hasQueuedPredecessors()` is `true`, so the timeout path honors the setting; only the untimed `tryAcquire()` would ignore it [Src: JDK 25, java.util.concurrent.Semaphore](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Semaphore.java). That is why `LimitedClient` has no untimed `tryAcquire()` at all.

The permit:

```java
package dev.interview.concurrency.m12.ex2;

import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

// Exercise 12.2: one permit taken from a LimitedClient. close() gives it back exactly once, however many times it is
// called and from however many threads: the first caller wins the compare-and-set, every later call does nothing. A
// Semaphore cannot do that by itself, because it only counts and every release() adds a permit (M12 §11).
public final class Permit implements AutoCloseable {

    private final Semaphore permits;
    private final AtomicBoolean released = new AtomicBoolean();

    Permit(Semaphore permits) {
        this.permits = permits;
    }

    @Override
    public void close() {
        if (released.compareAndSet(false, true)) {
            permits.release();
        }
    }

    public boolean isReleased() {
        return released.get();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex2/Permit.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex2/Permit.java)</sub>

The counters:

```java
package dev.interview.concurrency.m12.ex2;

import java.util.concurrent.atomic.LongAdder;

// Exercise 12.2: what happened to every call through a LimitedClient. Each attempt ends in exactly one of the three
// counters. They are LongAdders because every caller updates them and nobody reads them on the hot path (M12 §7);
// sum() is not an atomic snapshot while updates run, so the totals add up exactly only once the callers have finished.
public final class CallMetrics {

    private final LongAdder succeeded = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private final LongAdder rejected = new LongAdder();

    void succeeded() {
        succeeded.increment();
    }

    void failed() {
        failed.increment();
    }

    void rejected() {
        rejected.increment();
    }

    public Snapshot snapshot() {
        return new Snapshot(succeeded.sum(), failed.sum(), rejected.sum());
    }

    // succeeded: the downstream returned; failed: it was called and threw; rejected: it was never called.
    public record Snapshot(long succeeded, long failed, long rejected) {

        public long attempts() {
            return succeeded + failed + rejected;
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex2/CallMetrics.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex2/CallMetrics.java)</sub>

The client:

```java
package dev.interview.concurrency.m12.ex2;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

import java.time.Duration;
import java.util.concurrent.Semaphore;

// Exercise 12.2's solution: at most maxInFlight calls to the downstream run at once (a semaphore bulkhead, M12 §11).
// A caller waits at most its timeout for a permit and is then rejected without calling anything. The permit is a
// Permit object closed by try-with-resources, so every exit after a successful acquire returns it, and a second close,
// from the caller or from another thread, returns nothing more. Each attempt is counted once in CallMetrics.
public final class LimitedClient<T> {

    private final Downstream<T> downstream;
    private final Semaphore permits;
    private final int maxInFlight;
    private final CallMetrics metrics = new CallMetrics();

    public LimitedClient(Downstream<T> downstream, int maxInFlight, Fairness fairness) {
        if (maxInFlight <= 0) {
            throw new IllegalArgumentException("maxInFlight must be positive: " + maxInFlight);
        }
        this.downstream = downstream;
        this.maxInFlight = maxInFlight;
        this.permits = new Semaphore(maxInFlight, fairness.fair());
    }

    // Calls the downstream under a permit. RejectedCallException: no permit within the timeout, nothing was called.
    // DownstreamException: the downstream threw. InterruptedException: interrupted while waiting (nothing was called)
    // or the downstream itself was interrupted. In every case no permit is kept.
    public T call(String request, Duration timeout)
            throws RejectedCallException, DownstreamException, InterruptedException {
        try (Permit permit = acquire(timeout)) {
            return send(request);
        }
    }

    // For a caller that must hold the permit across several steps (a call and then reading a streamed body). The
    // caller closes the permit; closing it more than once is harmless. Only the rejections are counted here.
    public Permit acquire(Duration timeout) throws RejectedCallException, InterruptedException {
        long start = System.nanoTime();
        boolean acquired;
        try {
            acquired = permits.tryAcquire(timeout.toNanos(), NANOSECONDS);
        } catch (InterruptedException e) {
            metrics.rejected(); // interrupted while waiting: never called, and no permit to give back
            throw e;
        }
        if (!acquired) {
            metrics.rejected();
            throw new RejectedCallException(timeout, Duration.ofNanos(System.nanoTime() - start));
        }
        return new Permit(permits);
    }

    public int availablePermits() {
        return permits.availablePermits();
    }

    public int maxInFlight() {
        return maxInFlight;
    }

    public boolean isFair() {
        return permits.isFair();
    }

    public CallMetrics metrics() {
        return metrics;
    }

    private T send(String request) throws DownstreamException, InterruptedException {
        try {
            T response = downstream.send(request);
            metrics.succeeded();
            return response;
        } catch (InterruptedException e) {
            metrics.failed();
            throw e;
        } catch (Exception e) {
            metrics.failed();
            throw new DownstreamException(request, e);
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex2/LimitedClient.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex2/LimitedClient.java)</sub>

`Fairness` is an enum with `FIFO` and `BARGING` and a package-private `fair()`; `RejectedCallException` (checked) stores the timeout and the wait and builds the message `no permit within PT0.1S (waited 100 ms)`; `DownstreamException` (checked) wraps the downstream's exception with the request in its message. All three are in the same package [Lab: m12/ex2](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex2/).

Criterion 4's caller holds the permit across two steps and releases it in its own `finally`, inside a try-with-resources block that closes it again:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex2/LimitedClientTest.java
    @Test
    @DisplayName("Ex12.2 · (4) a permit closed by the caller and again by try-with-resources is returned once;"
            + " a bare Semaphore released twice goes above its limit")
    void doubleCloseReturnsOnePermit() throws RejectedCallException, InterruptedException {
        LimitedClient<String> client = new LimitedClient<>(request -> "ok", 2, Fairness.FIFO);
        try (Permit permit = client.acquire(BOUND)) {
            try {
                assertThat(client.availablePermits()).isEqualTo(1);
            } finally {
                permit.close(); // the caller's own finally
            }
            assertThat(permit.isReleased()).isTrue();
            assertThat(client.availablePermits()).isEqualTo(2);
        } // try-with-resources closes it again: nothing more is returned
        assertThat(client.availablePermits()).isEqualTo(2);

        Semaphore bare = new Semaphore(2);
        bare.acquire();
        bare.release();
        bare.release(); // the same double release without the guard
        assertThat(bare.availablePermits()).isEqualTo(3);
    }
```

Criterion 6 needs the newcomer to ask in the window between the release and the queued caller taking the permit. The helper holds the only permit, starts a caller and waits (with a bounded poll) until it is `TIMED_WAITING` in `tryAcquire`, then releases and asks with a timeout of zero. The queued caller's downstream stays inside until the test opens a gate, so a newcomer can get the permit only by barging, not because the queued call has already finished:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex2/LimitedClientTest.java
    // Holds the only permit, queues a caller, then releases and at once asks for a permit without waiting. The queued
    // caller stays inside the downstream once it gets the permit, so a newcomer can only win by barging, never because
    // the queued call had already finished. Returns whether the newcomer got the permit; in both cases the queued
    // caller is served afterwards and the permit comes back.
    private static boolean newcomerAfterRelease(Fairness fairness) throws Exception {
        Held inside = new Held(1);
        LimitedClient<String> client = new LimitedClient<>(inside::send, 1, fairness);
        AtomicReference<Throwable> waiterEnded = new AtomicReference<>();
        Thread waiter;
        boolean newcomerServed;
        try {
            try (Permit held = client.acquire(BOUND)) {
                waiter = startCalling(client, "queued", waiterEnded);
                ThreadStates.awaitState(waiter, Thread.State.TIMED_WAITING); // queued in tryAcquire
                held.close();
                newcomerServed = tryNewcomer(client);
            }
            assertThat(inside.entered.await(BOUND.toMillis(), TimeUnit.MILLISECONDS))
                    .isTrue();
        } finally {
            inside.gate.countDown();
        }
        joinWithin(BOUND, waiter);
        assertThat(waiterEnded.get()).isNull(); // the queued caller's call returned normally
        assertThat(client.availablePermits()).isEqualTo(1);
        return newcomerServed;
    }
```

**How each criterion is met.**
- (1) `neverMoreThanTheLimitInFlight` (20 repetitions) starts 32 callers together at one barrier; the downstream raises an `AtomicInteger`, records its maximum with `accumulateAndGet(…, Math::max)`, yields 20 times so the calls overlap, and lowers it in `finally`. After the join the high-water mark is between 1 and 4, every call returned its own response, all 4 permits are free and the metrics read 1,600 succeeded, 0 failed, 0 rejected. `fourCallsRunTogether` holds 4 calls inside a downstream that waits on a gate: the latch of arrivals reaches zero, so all 4 are inside at once, and `availablePermits()` is 0 [Lab: LimitedClientTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex2/LimitedClientTest.java).
- (2) `rejectsAfterItsTimeout` keeps the only permit busy with a held call. `call("late", 100 ms)` throws `RejectedCallException` after at least 100 ms and less than 2 s; `timeout()` is 100 ms, `waited()` is between 100 ms and the time the test measured, the message starts with `no permit within PT0.1S (waited `, the downstream ran once (the holder's call) and the permit count stayed 0. A timeout of zero is rejected at once. After the holder finishes, the count is 1 and the metrics read 1 succeeded, 0 failed, 2 rejected [Lab: LimitedClientTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex2/LimitedClientTest.java).
- (3) `mixedFailuresLeakNoPermit` (10 repetitions) makes 1,000 numbered calls from 8 threads; the number decides the outcome: success, `IOException`, `IllegalStateException`, an `InterruptedException` thrown by the downstream, or a caller that interrupts itself before calling. Each caller checks it got exactly the expected exception type and that its interrupt status is clear afterwards; at the end all 4 permits are free and the metrics read 200 succeeded, 600 failed, 200 rejected. `anErrorStillReturnsThePermit` throws a `StackOverflowError` from the downstream: it reaches the caller unwrapped, nothing is counted, and the permit is free. `interruptWhileWaitingTakesNothing` interrupts a caller parked in `tryAcquire` behind a held call: `InterruptedException`, the permit still the holder's, then 1 free. `interruptInsideTheDownstreamReturnsThePermit` interrupts the holder itself, which waits on the gate interruptibly: `InterruptedException`, 1 permit free, 1 failure counted [Lab: LimitedClientTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex2/LimitedClientTest.java).
- (4) `doubleCloseReturnsOnePermit` (above) ends with 2 permits after two closes of one of them, and the bare `Semaphore(2)` acquired once and released twice shows 3. `concurrentClosesNeverOverRelease` (20 repetitions) runs 8 callers that each take 100 permits and close every one from two threads released by one barrier, while a gauge thread reads `availablePermits()` in a loop: the highest value it saw is at most 4 and the final count is 4 [Lab: LimitedClientTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex2/LimitedClientTest.java).
- (5) `metricsAddUpToTheAttempts` (20 repetitions) makes 1,600 calls from 16 callers through a limit of 2 with a 50 µs timeout and a downstream that fails about a third of the requests; each caller tallies its own outcomes in `AtomicLong`s by the exception it caught. After the join, `attempts()` is 1,600 and the snapshot equals the callers' tallies, counter by counter; 2 permits are free [Lab: LimitedClientTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex2/LimitedClientTest.java).
- (6) `fairnessIsAConstructorOption` checks `isFair()` for both values and the refusal of a limit of 0. `fifoServesTheQueuedCallerFirst` (20 repetitions) asserts the newcomer is rejected every time; `bargingMayServeTheNewcomer` (20 repetitions) asserts only the permitted set, either result, and in both tests the queued caller's call returns normally and the permit count is back to 1 (the helper above) [Lab: LimitedClientTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex2/LimitedClientTest.java).

The class (118 test runs with the repetitions and parameters) was green in 3 of 3 runs (2026-12-26, JDK 25.0.5.1, linux-x64 container, 4 CPUs).

**What fairness changes and what it costs.** With `BARGING`, a thread that arrives just as a permit is released "can be allocated a permit ahead of a thread that has been waiting - logically the new thread places itself at the head of the queue of waiting threads"; with `FIFO`, threads "are selected to obtain permits in the order in which their invocation of those methods was processed" [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html). The window is real: in a manual run of criterion 6's scenario, 1,000 times per setting, three times (2026-12-26, JDK 25.0.5.1, 4 CPUs), the newcomer won 855, 827 and 832 times with `BARGING` and 0 times with `FIFO`. The cost is the reverse of the same window: under `FIFO` a released permit waits, unused, until the queued thread has been woken and scheduled, while `BARGING` gives it to whichever thread is already running. The Javadoc's guidance follows from that: "semaphores used to control resource access should be initialized as fair, to ensure that no thread is starved out from accessing a resource", while for other synchronization "the throughput advantages of non-fair ordering often outweigh fairness considerations" (same source). For a request path with per-caller timeouts, starvation means a caller rejected after its full timeout while newcomers are served, so `FIFO` is the better default here; this guide gives no throughput figure, because it was not measured.

**Alternative approach:** a thread-pool bulkhead. Submit each call to a `ThreadPoolExecutor` with N threads and a small bounded queue, and wait for the result with `Future.get(timeout)`; when the pool and the queue are full, the default handler "throws a `RejectedExecutionException`" [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). **Trade-offs:** the pool isolates the calling threads, so a caller can stop waiting for a slow call (`Future.get` times out) while the call itself keeps a pool thread until it ends or is cancelled; the semaphore runs the call on the caller's own thread, adds no hand-off and no extra threads, but the caller waits for the call as long as the call takes, so the call needs its own timeout (the HTTP client's). With virtual threads the pool version is the wrong tool: JEP 444 says "do not be tempted to pool virtual threads in order to limit concurrency. Instead use constructs specifically designed for that purpose, such as semaphores" [Doc: JEP 444](https://openjdk.org/jeps/444). Choosing between the two, and adding a time limiter and a rate limiter, is [42](42-resilience-patterns.md)'s.

**Interviewer follow-ups.**
- *"Our request handlers now run on virtual threads. Does the client still work, and is it still needed?"* It works unchanged: `Semaphore` parks through `LockSupport`, and JEP 444 made `LockSupport` park a virtual thread by releasing its carrier, which "enables all APIs that use it (Locks, Semaphores, blocking queues, etc.) to park gracefully when invoked in virtual threads" [Doc: JEP 444](https://openjdk.org/jeps/444). It is needed more, not less: with a thread per request there is no longer a pool size that happens to cap the calls to the partner, so the semaphore is the only limit ([14](14-concurrency-virtual-threads.md)).
- *"We run 6 pods, and the partner's limit of 24 is for our whole account."* A `Semaphore` limits one JVM, so 6 pods with 4 permits each are within 24 only while the pod count stays at 6; autoscaling to 8 breaks it. Either derive each pod's limit from the account limit and the current pod count, accepting that it is approximate during scaling, or move the limit to something all pods share (a gateway in front of the partner, or a distributed limiter), and still treat the partner's "too many requests" response as a signal to back off ([42](42-resilience-patterns.md)).
- *"The partner also says at most 100 calls per second. Is that the same limit?"* No: a semaphore caps calls in flight, not calls per unit of time. With 4 permits and calls of 50 ms, the client can make up to 80 calls a second; if the partner speeds up to 10 ms, the same 4 permits allow up to 400. A rate limit needs a rate limiter (a token bucket, for example) in addition to the bulkhead ([42](42-resilience-patterns.md)).
- *"What would you put on the dashboard?"* The three counters as rates, `availablePermits()` against the limit (a value that stays low while few calls are in flight is [Q12.29](#q12-29)'s leak), and `getQueueLength()` for callers waiting, which the Javadoc calls "an estimate", "designed for use in monitoring system state, not for synchronization control" [Src: JDK 25, java.util.concurrent.Semaphore](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Semaphore.java). Alert on rejections, which say the partner's capacity, not your code, is now the bottleneck ([44](44-observability-logging-metrics-slos.md)).

**Tests:** [LimitedClientTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex2/LimitedClientTest.java) (criteria 1 to 6), with the test-side caller launcher [Callers](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex2/Callers.java).

</details>
<!-- /TASK: EX-M12-02 -->

<!-- TASK: EX-M12-03 -->
<a id="ex12-3"></a>
### Exercise 12.3 · A memoizing loader on `ConcurrentHashMap`

**Problem.** A pricing service reads exchange rates, product records and tax rules from slow sources: a database query takes tens of milliseconds, a partner call can take seconds. Each value is read far more often than it changes, so the service keeps what it loaded in memory. [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)'s `ProductCache` does that with one `computeIfAbsent` call, and its Production scenario showed why the call is better than `get`-then-`put`: concurrent misses for one key cause one load. It also showed the price. The loader runs while the key's bin is locked, so a load that takes seconds holds up every caller of that key with no timeout, and every writer of any other key that happens to share the bin. A loader that reads another key through the same map breaks the Javadoc rule and may fail with "Recursive update" ([Q12.21](#q12-21)). Write `Memoizer<K, V>`: it loads each key at most once at a time, makes concurrent callers of that key share the one load, runs the load outside every map method, never caches a failure, lets an invalidation win over a load that was already running, and counts hits, misses and failed loads.

The load is given as a functional interface, so tests can make it fast, slow, failing, held on a latch or recursive:

```java
package dev.interview.concurrency.m12.ex3;

// Exercise 12.3: the slow work that Memoizer runs at most once per key at a time, such as a database query or a remote
// call. It runs on the thread of the caller that missed, outside any ConcurrentHashMap method, so it may take seconds
// and may ask the same Memoizer for other keys. Returning null counts as a failed load: nothing is cached.
@FunctionalInterface
public interface Loader<K, V> {

    V load(K key) throws Exception;
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex3/Loader.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex3/Loader.java)</sub>

**Constraints.**
- One `ConcurrentHashMap` holds the entries; no `synchronized`, no lock of your own, no `Thread.sleep`, no executor: the load runs on the thread of the caller that missed.
- The loader is never called from inside `compute`, `computeIfAbsent`, `computeIfPresent` or `merge`.
- `null` cannot be stored in a `ConcurrentHashMap` ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)); a loader that returns `null` has failed.
- The loader comes in through the constructor; the classes follow STYLE-GUIDE §7.1: small methods, at most 4 injected dependencies, a named pattern instead of one long class.

**Acceptance criteria.**
- [ ] (1) 16 threads released by one `CyclicBarrier` that ask for the same key cause exactly one load and all get the same instance, in each of 20 repetitions; callers that arrive while a load runs wait for it instead of loading again.
- [ ] (2) Loads of different keys run in parallel: while the load of key A is held on a latch, key B is loaded and returned, even when A and B have the same `hashCode` and so share a bin. A contrast test shows that the same slow function inside `computeIfAbsent` leaves B's thread `BLOCKED`.
- [ ] (3) A failed load is not cached: its caller gets the cause, every caller that waited for that load gets the same cause, the entry is gone, and the next call loads again, including a waiter that calls `get` again at once (20 repetitions). A `null` result is a failure with a `NullPointerException` cause. An `Error` reaches its own caller unwrapped and still releases the waiters, and a loader interrupted inside the load leaves its caller's interrupt status set.
- [ ] (4) A loader may ask the memoizer for other keys: a recursive `fib(90)` whose loader calls `get(k - 1)` and `get(k - 2)` returns the right value with 91 loads; 8 threads computing `fib(60)` together get the same value with 61 loads, in each of 10 repetitions; a nested load of another key in the *same* bin works, where the same nesting through `computeIfAbsent` throws `IllegalStateException: Recursive update`.
- [ ] (5) `invalidate(key)` during a load does not resurrect the stale value: the old load's own caller gets its result, the next `get` loads a fresh value, and the old load, finishing afterwards, neither overwrites the fresh entry nor, if it fails, removes it.
- [ ] (6) Hits, misses and failed loads are `LongAdder`s, and after 16 callers × 200 calls over 10 keys, with invalidations and first loads that fail, they add up: hits + misses equal the calls, misses equal the loader's runs, failed loads equal the loader's failures, in each of 20 repetitions.

<details><summary>Hint 1</summary>

Separate *deciding who loads* from *loading*. Deciding must be atomic, one map operation per key; loading must not happen inside a map operation. So what goes into the map on a miss cannot be the value, which does not exist yet. It has to be something that stands for "the value, once somebody has loaded it", which other callers can find and wait on. The JDK has that type: a `CompletableFuture` that nobody has completed yet, which some thread later completes by hand ([13](13-concurrency-executors-and-completablefuture.md) covers the rest of the API; here it is only a placeholder). Then ask which single-key operation from [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes) tells you whether *your* placeholder went in, or someone else's was already there.

</details>

<details><summary>Hint 2</summary>

Write down every way an entry leaves the map: a failed load, and an `invalidate`. Now imagine the slow interleaving for each. A load starts, the key is invalidated, a second caller installs a new placeholder and loads a fresh value, and only then does the first load finish or fail. What may the first load still do to the map? A `put` would bring the stale value back; a plain `remove(key)` would delete the fresh entry. [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)'s conditional updates are the map's compare-and-set ([§5](#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)), and a future has no `equals` of its own.

</details>

<details><summary>Worked solution</summary>

**Approach.** The map holds one placeholder future per key. The first caller to miss installs its own future and becomes the loader of that key; every other caller finds the future and waits on it. The pattern is a read-through cache (a Proxy in front of the loader) whose entries are promises of a value rather than values. Three small classes: `Memoizer` decides who loads, loads and waits; `LoadMetrics` holds the counters; `LoadException` carries a failure to every caller of a load. The steps:

1. **Decide who loads with one atomic step.** `get` first reads the map, which takes no lock ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)), and a hit returns the existing future's result. On a miss it creates a new, uncompleted `CompletableFuture` and calls `putIfAbsent(key, mine)`, which "if the specified key is not already associated with a value, associates it with the given value", like a `get` followed by a `put`, "except that the action is performed atomically" [Src: JDK 25, java.util.concurrent.ConcurrentMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentMap.java). A `null` result means `mine` went in, so this caller loads; anything else is a future another caller installed a moment earlier, and this caller waits on that one. Of 16 callers that miss together, exactly one gets `null`.
2. **Load outside the map.** The loading caller runs `loader.load(key)` after `putIfAbsent` has returned, so no bin lock is held while it runs. A slow load delays only the callers of its own key; a loader can call `get` for other keys, which is just another `get`, with no lock taken and nothing to detect.
3. **Publish the result through the future, not the map.** A successful load calls `mine.complete(value)` and returns. It writes nothing to the map, because the future is already there. The waiters are parked in `get()`, which "waits if necessary for this future to complete, and then returns its result" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java); completing the future wakes them, and they all return the same instance.
4. **Fail by removing exactly your own future.** On an exception the loader calls `remove(key, mine)`, which removes the entry "only if currently mapped to a given value", compared with `Objects.equals`, atomically [Src: JDK 25, java.util.concurrent.ConcurrentMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentMap.java). `CompletableFuture` does not override `equals`, so the comparison is identity [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). If the key was invalidated and another caller installed a newer future in the meantime, the remove does not match and the newer entry stays. Only then does it call `completeExceptionally(cause)`: a waiter that sees the failure and calls `get` again then finds no entry and starts a new load. The waiters' `get()` throws `ExecutionException` "if this future completed exceptionally", and in JDK 25 its cause is the exception the loader threw (`reportGet` unwraps only a `CompletionException`) [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java); `await` turns it into a `LoadException` with that cause, so the loading caller and the waiters see one exception type with the same cause. A `null` result fails through `Objects.requireNonNull` inside the same `try`. An `Error` gets the same clean-up and is rethrown as it is: a future that nobody completes would park its waiters forever. A loader's `InterruptedException` is wrapped and the interrupt status is set again, so the caller still sees that its thread was interrupted ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)).
5. **Invalidate with a plain `remove(key)`.** It removes whatever future is there, finished or still loading. The callers already waiting on that future keep it and get its result, because they asked before the invalidation; the next `get` misses and loads a fresh value. Steps 3 and 4 are what make this safe: a finishing load never writes to the map, and a failing one removes only its own future.
6. **Count with `LongAdder`s.** `get` counts a hit when it found a future (finished or still loading) and a miss when it installed its own; a miss whose load fails also counts a failed load. Every caller writes the counters and only a metrics scrape reads them, the case [§7](#7-contention-longadder-striping-and-false-sharing-contended) recommends `LongAdder` for, and `sum()` is exact only once the callers have finished, which is when criterion 6 reads them.

The memoizer:

```java
package dev.interview.concurrency.m12.ex3;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;

// Exercise 12.3's solution: a read-through memoizer that loads each key at most once at a time. The map holds one
// placeholder future per key. The first caller to miss installs its future with putIfAbsent and runs the loader on
// its own thread, outside every map method, so no bin lock is held while the load runs (M12 §8); every other caller
// for that key waits on the same future. A failed load removes exactly its own future (remove(key, future)), so it is
// never cached and never removes a newer entry; a successful load writes nothing to the map at all, so a load that
// was invalidated while it ran cannot put its stale value back.
public final class Memoizer<K, V> {

    private final ConcurrentHashMap<K, CompletableFuture<V>> entries = new ConcurrentHashMap<>();
    private final Loader<K, V> loader;
    private final LoadMetrics metrics = new LoadMetrics();

    public Memoizer(Loader<K, V> loader) {
        this.loader = Objects.requireNonNull(loader, "loader");
    }

    // Returns the value for key, loading it on this thread if no entry exists. LoadException: the load this call ran
    // or waited for failed (cause attached). InterruptedException: interrupted while waiting for another caller's load.
    public V get(K key) throws LoadException, InterruptedException {
        CompletableFuture<V> existing = entries.get(key);
        if (existing != null) {
            metrics.hit();
            return await(key, existing);
        }
        CompletableFuture<V> mine = new CompletableFuture<>();
        CompletableFuture<V> raced = entries.putIfAbsent(key, mine);
        if (raced != null) {
            metrics.hit();
            return await(key, raced);
        }
        metrics.miss();
        return load(key, mine);
    }

    // Drops the entry, finished or still loading. Callers already waiting keep the old load's result; the next get
    // loads again. The old load, when it finishes, does not touch the map.
    public void invalidate(K key) {
        entries.remove(key);
    }

    public boolean contains(K key) {
        return entries.containsKey(key);
    }

    public LoadMetrics metrics() {
        return metrics;
    }

    private V load(K key, CompletableFuture<V> mine) throws LoadException {
        try {
            V value = Objects.requireNonNull(loader.load(key), "the loader returned null");
            mine.complete(value);
            return value;
        } catch (Exception e) {
            fail(key, mine, e);
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt(); // the loader was interrupted: keep the status for the caller
            }
            throw new LoadException(key, e);
        } catch (Error e) {
            fail(key, mine, e); // waiters must not wait forever for a future nobody will complete
            throw e;
        }
    }

    // Remove before completing: a waiter that sees the failure and calls get again starts a new load instead of
    // finding the failed future still in the map.
    private void fail(K key, CompletableFuture<V> mine, Throwable cause) {
        entries.remove(key, mine);
        metrics.loadFailed();
        mine.completeExceptionally(cause);
    }

    private V await(K key, CompletableFuture<V> future) throws LoadException, InterruptedException {
        try {
            return future.get();
        } catch (ExecutionException e) {
            throw new LoadException(key, e.getCause());
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex3/Memoizer.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex3/Memoizer.java)</sub>

The counters:

```java
package dev.interview.concurrency.m12.ex3;

import java.util.concurrent.atomic.LongAdder;

// Exercise 12.3: what happened to every call to Memoizer.get. Each call is either a hit (served by an entry that was
// already there, finished or still loading) or a miss (this caller ran the loader); a miss whose loader threw or
// returned null is also a load failure. LongAdders, because every caller writes them and only a metrics scrape reads
// them (M12 §7); sum() is not an atomic snapshot while calls run, so the totals add up once the callers have finished.
public final class LoadMetrics {

    private final LongAdder hits = new LongAdder();
    private final LongAdder misses = new LongAdder();
    private final LongAdder loadFailures = new LongAdder();

    void hit() {
        hits.increment();
    }

    void miss() {
        misses.increment();
    }

    void loadFailed() {
        loadFailures.increment();
    }

    public Snapshot snapshot() {
        return new Snapshot(hits.sum(), misses.sum(), loadFailures.sum());
    }

    // misses is the number of loader runs; loadFailures is how many of them failed.
    public record Snapshot(long hits, long misses, long loadFailures) {

        public long calls() {
            return hits + misses;
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex3/LoadMetrics.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex3/LoadMetrics.java)</sub>

`LoadException` (checked) stores the key and the cause and builds the message `loading sku-1 failed: java.io.IOException: database unavailable` [Lab: m12/ex3](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex3/).

Criterion 2 holds key A's load on a latch and asks for key B, which has the same hash code and so the same bin. B must come back within a bound while A is still loading; the contrast test runs the same slow function inside `computeIfAbsent` and finds B's thread `BLOCKED` on A's bin:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex3/MemoizerTest.java
    @Test
    @DisplayName("Ex12.3 · (2) a slow load of key A does not delay key B, even when A and B share a bin")
    void slowLoadDoesNotDelayAnotherKeyInTheSameBin() throws InterruptedException {
        CollidingKey a = new CollidingKey("a", 7);
        CollidingKey b = new CollidingKey("b", 7);
        CountDownLatch insideA = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        Memoizer<CollidingKey, String> memo = new Memoizer<>(key -> {
            if (key.equals(a)) {
                insideA.countDown();
                releaseA.await();
            }
            return "value of " + key.name();
        });

        Attempt<String> loadingA = Attempt.start("loading-a", () -> memo.get(a));
        try {
            assertThat(insideA.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
            assertThat(a.hashCode()).isEqualTo(b.hashCode());
            // A is still loading; B is loaded and returned without waiting for it.
            assertThat(assertTimeoutPreemptively(QUICK, () -> memo.get(b))).isEqualTo("value of b");
            assertThat(memo.contains(a)).isTrue();
        } finally {
            releaseA.countDown();
        }
        assertThat(loadingA.result(BOUND)).isEqualTo("value of a");
    }
```

Criterion 5 holds the first load, invalidates the key while it runs, loads a fresh value, and only then lets the old load finish:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex3/MemoizerTest.java
    @Test
    @DisplayName("Ex12.3 · (5) invalidate during a load: the old load finishes for its caller and is not put back")
    void invalidateDuringALoadDoesNotResurrectIt() throws Exception {
        HeldLoader loader = new HeldLoader("price");
        Memoizer<String, Loaded> memo = new Memoizer<>(loader);
        Attempt<Loaded> oldLoad = Attempt.start("old-load", () -> memo.get("price"));
        loader.awaitEntered();

        memo.invalidate("price"); // the price changed while version 1 was being read
        assertThat(memo.contains("price")).isFalse();
        Loaded fresh = memo.get("price"); // a new load, not held
        assertThat(fresh.version()).isEqualTo(2);

        loader.gate.countDown(); // only now does the old load finish
        assertThat(oldLoad.result(BOUND).version()).isEqualTo(1); // its own caller still gets its own result
        assertThat(memo.get("price")).isSameAs(fresh); // the finished old load did not overwrite the newer entry
        assertThat(loader.loads.get()).isEqualTo(2);
    }
```

**How each criterion is met.**
- (1) `sixteenCallersOneLoad` (20 repetitions) releases 16 callers at one barrier against a loader that counts its runs and yields 50 times, so callers arrive during the load: 1 load, 16 results that are all the same instance, metrics 15 hits, 1 miss, 0 failed loads. `callersJoinTheLoadInFlight` holds the load on a latch, starts 4 more callers and waits until each is `WAITING` in the future's `get()`; the metrics then already read 4 hits and 1 miss, and after the release all 5 callers have the same instance from 1 load [Lab: MemoizerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex3/MemoizerTest.java).
- (2) `slowLoadDoesNotDelayAnotherKeyInTheSameBin` (above) gets B's value within 2 s while A's load is held, with both keys at hash 7. `computeIfAbsentBlocksTheSameBin` runs A's slow function inside `computeIfAbsent`: a `computeIfAbsent` for B goes `BLOCKED`, and finishes only after A's function returns, [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)'s per-bin lock seen from the cache's side [Lab: MemoizerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex3/MemoizerTest.java).
- (3) `failedLoadIsNotCached`: the first load throws an `IOException`; the caller gets a `LoadException` whose cause is that same instance, `contains` is false, the second call loads and returns the value, metrics 0 hits, 2 misses, 1 failed load. `waitersOfAFailedLoadGetTheCause` holds a failing load until 4 waiters are `WAITING`: all 5 callers get the same cause, nothing stays cached, and the next call loads again. `aWaiterRetryingAfterTheFailureLoadsAgain` (20 repetitions) has one waiter call `get` again as soon as it sees the failure: it gets the value from a second load. `nullIsAFailedLoad` gets a `NullPointerException` cause with the message `the loader returned null`. `anErrorReleasesTheWaiters` throws a `StackOverflowError`: the loading caller gets the `Error` itself, the waiter a `LoadException` with it as the cause, and the entry is gone. `anInterruptedLoadKeepsTheStatus` has the loader throw `InterruptedException`: a `LoadException` with that cause, the thread's interrupt status set afterwards, nothing cached [Lab: MemoizerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex3/MemoizerTest.java).
- (4) `loaderMayAskForOtherKeys` computes `fib(90)` = 2,880,067,194,370,816,120 through a loader that calls `get(k - 1)` and `get(k - 2)`: 91 loads, one per key from 0 to 90, and no exception, where [Q12.21](#q12-21)'s `computeIfAbsent` version already failed at `fib(14)` on a default-sized map. `recursiveLoadsFromManyThreads` (10 repetitions) starts 8 threads on `fib(60)` at one barrier: 8 equal results, 61 loads. No deadlock is possible there, because a loader of key k waits only for smaller keys. `nestedLoadInTheSameBin` loads key `order`, whose loader reads `customer` at the same hash: the value is `order of alice` and both keys are cached; the same nesting through `computeIfAbsent` throws `IllegalStateException` with the message `Recursive update` [Lab: MemoizerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex3/MemoizerTest.java).
- (5) `invalidateDuringALoadDoesNotResurrectIt` (above): the old caller gets version 1, the fresh `get` version 2, and after the old load has finished the memoizer still returns the version-2 instance, with 2 loads in all. `failingOldLoadKeepsTheNewEntry` lets the invalidated load fail after the fresh one has finished: its caller gets a `LoadException`, and the fresh entry is still there, with no third load [Lab: MemoizerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex3/MemoizerTest.java). With `remove(key)` in place of `remove(key, mine)`, this test fails (checked once on 2026-12-27, then reverted).
- (6) `metricsAddUp` (20 repetitions): 16 callers make 200 calls each over 10 keys, each caller invalidates a key every 50 calls, and every odd key's first load throws. Each caller counts the values it got and the `LoadException`s it caught. After the join, `calls()` is 3,200 and equals the callers' two counts added up, misses equal the loader's runs, failed loads equal the loader's failures (5), and the callers saw at least as many failures as there were failed loads, because the waiters of a failed load see it too [Lab: MemoizerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex3/MemoizerTest.java).

The class (82 test runs with the repetitions) was green in 3 of 3 runs (2026-12-27, JDK 25.0.5.1, linux-x64 container, 4 CPUs).

**Why the order in `fail` matters, and what the test can show.** If `fail` completed the future before removing it, a waiter could wake, see the failure, call `get` again and find the failed future still in the map: the failure would be served once more, cached for a moment. Removing first closes that window, because by the time any waiter can see the failure, the entry is gone. The window is short, so a test cannot prove the order: with the two lines swapped, `aWaiterRetryingAfterTheFailureLoadsAgain` failed in 1 of 60 runs (3 manual runs of 20 repetitions, 2026-12-27). The argument above is the proof; the test catches the mistake only sometimes.

**Alternative approach:** an asynchronous loader. `computeIfAbsent(key, k -> CompletableFuture.supplyAsync(() -> load(k), executor))` keeps the function passed to the map short, because it only creates a future and submits the load; the load runs on the executor, and every caller waits on the future. **Trade-offs:** the calling threads are free to stop waiting at their own deadline while the load continues, and the load's cost is paid by a pool you size and monitor. In exchange there is an executor to own and shut down, a hand-off per load, and failure clean-up moves into a callback (remove the entry, only if it is still the failed future, when the future completes exceptionally). A loader that asks for other keys from a pool thread and then waits for them can use up a bounded pool with threads waiting on loads that have no thread left to run on, the thread-starvation problem of [13](13-concurrency-executors-and-completablefuture.md). The synchronous `Memoizer` has none of that, and when loads are short and never nested, [§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)'s plain `computeIfAbsent` is simpler still.

**Interviewer follow-ups.**
- *"A load hangs for 30 seconds. Can the waiting callers give up?"* Yes, each on its own: wait with `get(timeout, unit)`, which throws `TimeoutException` "if the wait timed out" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java), and map it to the caller's own deadline. The load keeps running for the callers that are still waiting and for the cache. To bound the load itself, give the loader its own timeout (the JDBC query timeout, the HTTP client's), not the future: `orTimeout` (Java 9) "exceptionally completes this CompletableFuture with a `TimeoutException`" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java), which would fail every waiter at once and still leave the load running. With this `Memoizer`, the loader would then complete a future that is already completed: `complete` would have no effect, and the timed-out future would stay in the map, because only `fail` removes an entry.
- *"What if a loader asks for its own key, or A's loader asks for B and B's for A?"* With `computeIfAbsent`, a nested call that reaches the reserved bin throws "Recursive update" ([Q12.21](#q12-21)). Here the nested `get` is a hit on the caller's own uncompleted future, and `get()` parks until somebody completes it, which only the parked thread itself would do: the thread waits forever, with no exception, and every later caller of the key waits behind it. Across two threads, A→B→A is a deadlock with futures in place of locks ([§4](#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)). The design rule is that the key graph has no cycles, as in `fib`, where a key depends only on smaller keys. To fail fast instead, record the keys the current thread is loading (a thread-local set) and throw when `get` finds one of them, and wait with a timeout so a cross-thread cycle ends in a `TimeoutException`.
- *"This is going to production as our product cache. What is missing?"* A bound and an expiry: a `ConcurrentHashMap` never evicts, so a memoizer keyed by request data grows until the heap is full ([§8](#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes)), and a value loaded once is served until somebody invalidates it. Production code uses a cache library that bounds size and time and coalesces loads the same way, behind Spring's caching abstraction, whose `@Cacheable(sync = true)` asks the provider for this per-key loading ([21](21-spring-boot-actuator-and-operations.md)). And it is per JVM: 20 pods restarted together still send 20 loads of each hot key to the database, which a shared cache or refresh-ahead before a deploy addresses ([27](27-redis.md)).

**Tests:** [MemoizerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex3/MemoizerTest.java) (criteria 1 to 6), with the test-side helpers [Attempt](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex3/Attempt.java) (one call on its own daemon thread), [Callers](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex3/Callers.java) and [CollidingKey](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex3/CollidingKey.java).

</details>
<!-- /TASK: EX-M12-03 -->

<!-- TASK: EX-M12-04 -->
<a id="ex12-4"></a>
### Exercise 12.4 · An ingest pipeline with back-pressure and a clean shutdown

**Problem.** A search service keeps a product index up to date. Change events reach it from three places: an HTTP endpoint the catalog team calls, a nightly bulk import and a message listener. Writing one document to the index takes a few milliseconds, and seconds while the index is busy merging. The team wants the three sources to hand events to K indexer threads through an in-memory pipeline, and three past incidents set the rules. Memory must stay bounded when the index is slow: [§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)'s log shipper died of an unbounded queue. An event the pipeline accepted must never vanish: it is indexed, or reported to a dead-letter store, or handed back at shutdown so that its source can deliver it again (the listener does not acknowledge it, the import resumes from its checkpoint). And a deploy must stop the pipeline within the platform's grace period, even when the index hangs. [§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)'s `PoisonPillWorkers` and [Q12.27](#q12-27) built the graceful half and left the rest out on purpose: refusing items after shutdown, stopping at once by interruption, and handing back what was left. Write `Pipeline<T>`, with P producer threads (the callers), one bounded queue of capacity C and K consumer threads, and the lifecycle of an `ExecutorService`: `submit`, `offer` with a timeout, `shutdown`, `shutdownNow`, `awaitTermination`.

The work and the failure path are given as functional interfaces, so tests can make a handler fast, failing, or held on a latch:

```java
package dev.interview.concurrency.m12.ex4;

// Exercise 12.4: what a consumer thread does with one item, such as writing a document to a search index. It runs on
// one of the pipeline's consumer threads. An exception fails only this item: the pipeline counts it, hands it to the
// FailureReporter and takes the next item. During shutdownNow the consumer is interrupted, so a handler that waits
// should let InterruptedException out (or restore the interrupt status).
@FunctionalInterface
public interface ItemHandler<T> {

    void handle(T item) throws Exception;
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex4/ItemHandler.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex4/ItemHandler.java)</sub>

```java
package dev.interview.concurrency.m12.ex4;

// Exercise 12.4: where an item goes when its handler threw, such as a dead-letter table or a retry topic. Called on
// the consumer thread that failed the item, so it should be quick; if it throws, the consumer ignores that and lives
// on.
@FunctionalInterface
public interface FailureReporter<T> {

    void report(T item, Exception cause);
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex4/FailureReporter.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex4/FailureReporter.java)</sub>

**Constraints.**
- `java.util.concurrent` and its locks only: no `ExecutorService` (this exercise builds what one hides; [13](13-concurrency-executors-and-completablefuture.md) does the same with a pool), no `synchronized`, no `Thread.sleep`.
- The pipeline starts its K consumers itself, as platform daemon threads named `<name>-consumer-<i>`, so a thread dump shows whose they are.
- `submit` waits for space and `offer(item, timeout)` waits at most its timeout; after shutdown neither accepts. `shutdown` and `shutdownNow` do not wait for the consumers; `awaitTermination(timeout)` does. These are `ExecutorService`'s meanings ([Q12.27](#q12-27)).
- Handler and reporter come in through a static factory; the classes follow STYLE-GUIDE §7.1: small methods, at most 4 injected dependencies, a named pattern instead of one long class.

**Acceptance criteria.**
- [ ] (1) 4 producers putting 2,500 items each through a capacity of 16 to 3 consumers: every item is handled exactly once (the handled items, sorted, equal the produced ones) and the metrics read 10,000 accepted and 10,000 processed, in each of 20 repetitions.
- [ ] (2) Back-pressure: with the only consumer held on an item, 4 more items fill a capacity of 4 without waiting, and 3 more producers then wait (`WAITING`, seen with `ThreadStates`) while exactly 4 items are queued; they finish once the consumer continues. On the full pipeline, `offer(item, 100 ms)` returns `false` after at least 100 ms and within 2 s, leaves the queue as it was and counts one rejection.
- [ ] (3) `shutdown()` refuses new items at once (`submit` throws `PipelineClosedException`, `offer` returns `false`), including a producer that was already waiting for space; the consumers handle every queued item and then each ends on its own stop message; `awaitTermination(5 s)` reports `true` and no consumer thread is alive. With 4 producers submitting as fast as they can while `shutdown` runs, every accepted item is handled exactly once and each producer is refused exactly once (20 repetitions). A graceful `stop(grace)` that finishes in time returns nothing.
- [ ] (4) `shutdownNow()` interrupts the consumers and returns the queued items no consumer took, in queue order; the items that were being handled are reported as failed with an `InterruptedException`; a producer waiting for space is refused; a handler that swallows the interrupt still lets its consumer end; `awaitTermination(5 s)` reports `true` and no consumer is alive. Called while 4 producers are submitting, handled + failed + returned equals accepted, as multisets (20 repetitions). `stop(grace)` whose grace runs out falls back to `shutdownNow` and returns the leftovers.
- [ ] (5) A handler that throws fails only its item: the item and its exception go to the `FailureReporter` and to the failure count, and the consumer goes on with the next item, even when the reporter itself throws. With 1,000 items and every tenth failing across 3 consumers, 900 are handled and 100 reported (20 repetitions).
- [ ] (6) `awaitStarted(timeout)` returns `true` once all K consumers run, so a producer can start without sleeping, and each consumer is then `WAITING`, parked on the queue's condition ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)). The written answer compares poison pills with interruption.

<details><summary>Hint 1</summary>

Start with `shutdown` and ask two questions about the stop messages. Where do they go when the queue is full? A `put` of a stop would wait for a free slot, and if the consumers are stuck in a slow handler, `shutdown` would hang with them. And can an item ever land *behind* a stop? A producer that checked "still open?" a moment before `shutdown` ran, and enqueues a moment after, puts its item behind every stop, where no consumer will ever take it. Both problems go away if closing never has to wait for space, and if "check that the pipeline is open, then enqueue" can never interleave with "close, then enqueue the stops". [§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger) has a class that can keep some of the queue's slots in reserve.

</details>

<details><summary>Hint 2</summary>

For `shutdownNow`, list every thread that may be waiting at that moment and what would wake it: a consumer parked in `take`, a consumer inside a slow handler (which may or may not answer an interrupt), and a producer waiting for space that no consumer will ever free again. Each needs its own wake-up: an interrupt, a flag the consumer reads before it takes again, and space given back when the queue is drained ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)).

</details>

<details><summary>Worked solution</summary>

**Approach.** Two classes, one job each. `Inbox<T>` is where accepted items wait: the queue, the admission rule and the back-pressure. `Pipeline<T>` is who handles them and how they stop: the consumer threads, the lifecycle and the metrics. `Pipeline` is a Facade with the lifecycle of an `ExecutorService`, and the handler and the reporter are Strategies. The steps:

1. **Bound the items, and keep room for the stops.** The queue is an `ArrayBlockingQueue` of C + K slots, and a `Semaphore` of C permits hands out the first C of them. A producer acquires a permit before it enqueues an item, and a consumer's `take` of an item releases one, so at most C items are ever queued and K slots always stay free for the K stop messages. `submit` therefore waits in `acquire` ([§11](#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger)), and `offer` in `tryAcquire(timeout)`, which returns `false` "if the waiting time elapsed before a permit was acquired"; a permit may be released by a thread that did not acquire it ("There is no requirement that a thread that releases a permit must have acquired that permit"), which is what lets the consumer give the producer's permit back [Src: JDK 25, java.util.concurrent.Semaphore](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Semaphore.java). The enqueue itself is `add`, which on `ArrayBlockingQueue` is an `offer` that takes the lock with `lock()` and returns at once, never waiting for space [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java); the permit guarantees that a slot is free, so the `add` cannot fail. Why not simply `put` into a queue of C? Because then the stops would need a free slot too, and `shutdown` would wait for one, behind a consumer that may be stuck.
2. **Make admission and closing exclusive.** A `ReentrantLock` guards two short actions ([§1](#1-lock-and-reentrantlock-explicit-locking-and-how-it-compares-with-synchronized)): "if open, add the item" and "set closed, add K stops". Neither waits while it holds the lock, because by step 1 neither `add` can find the queue full. So every item that is ever enqueued is ahead of every stop, and since the queue is FIFO, each consumer takes every item it will ever get before it takes its stop. A producer that got its permit while the pipeline was open but reaches the lock after `close` gives the permit back and is refused. The `open` flag is `volatile` and written only under the lock, so `put` and `offer` can refuse at once, without locking, once the pipeline is closed ([11 §9](11-concurrency-threads-and-jmm.md#9-volatile-visibility-and-ordering-without-atomicity)).
3. **Consume until a stop, a flag or an interrupt.** Each consumer first counts down the `started` latch, which `awaitStarted` waits on: actions before `countDown()` happen-before the return from the matching `await()` [Src: JDK 25, java.util.concurrent.CountDownLatch](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CountDownLatch.java). Then it loops `while (!stopping && inbox.take() instanceof Work<T>(T item))`: a record pattern unpacks an item, and anything else, a `Stop`, ends the loop. An idle consumer is parked in `take`, which is `lockInterruptibly()` and `notEmpty.await()` [Src: JDK 25, java.util.concurrent.ArrayBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ArrayBlockingQueue.java), so it is `WAITING` on a condition of the queue's lock ([§2](#2-condition-locksupport-and-the-abstractqueuedsynchronizer)) and an interrupt ends the wait with `InterruptedException`.
4. **Fail one item, never the consumer.** `process` catches `Exception` from the handler, counts the failure and hands the item and the exception to the reporter, whose own exceptions are caught too, so a broken dead-letter store cannot kill the consumer either. An `InterruptedException` from the handler also restores the interrupt status ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)), so the next `take` ends the consumer at once.
5. **`shutdown` closes; `shutdownNow` closes, flags, interrupts and drains.** `shutdown` is step 2's `close`: from then on the consumers work through what is queued and end on their stops. `shutdownNow` closes too, sets the `volatile` `stopping` flag, interrupts every consumer, and calls `drainItems`, which moves everything still queued out with `drainTo`, keeps the items in queue order, drops the stops, and releases one permit per item it removed. Each waiting thread gets its wake-up: a consumer parked in `take` gets an `InterruptedException`; a consumer inside a handler that waits interruptibly fails that item with the `InterruptedException` (step 4) and ends at the next `take`; a consumer whose handler swallowed the interrupt sees `stopping` before it takes again, which is why the flag is set *before* the interrupts; and a producer waiting in `acquire` gets one of the released permits, reaches the lock, finds the pipeline closed and is refused.
6. **Wait with one deadline, and fall back.** `awaitTermination` joins each consumer with what is left of one shared deadline and uses the result of `join(Duration)`, which is "`true` if the thread has terminated" (Java 19) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). `stop(grace)` is the shutdown a deploy needs: `shutdown`, then `awaitTermination(grace)`, then `shutdownNow` if the consumers are still running, returning what that handed back.

The inbox:

```java
package dev.interview.concurrency.m12.ex4;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

// Exercise 12.4: where accepted items wait for a consumer. The queue has capacity + consumers slots, and a Semaphore
// hands out only the first capacity of them, one per item: a producer waits for a permit (the back-pressure), and the
// last consumers slots stay free for the stop messages, so close() never waits. A short lock makes "check that the
// inbox is open, then enqueue an item" and "close, then enqueue the stops" exclusive, so no item can ever land behind
// a stop; nothing blocks while it is held. A consumer's take releases the item's permit.
final class Inbox<T> {

    sealed interface Message<T> permits Work, Stop {}

    record Work<T>(T item) implements Message<T> {}

    record Stop<T>() implements Message<T> {}

    enum Admission {
        ACCEPTED,
        FULL,
        CLOSED
    }

    private final BlockingQueue<Message<T>> queue;
    private final Semaphore freeSlots;
    private final ReentrantLock admission = new ReentrantLock();
    private final int stops;
    private volatile boolean open = true; // written only while holding admission

    Inbox(int capacity, int consumers) {
        this.queue = new ArrayBlockingQueue<>(capacity + consumers);
        this.freeSlots = new Semaphore(capacity);
        this.stops = consumers;
    }

    // Waits for a free slot. A producer that is still waiting when the inbox closes gets CLOSED once a slot frees up:
    // consumers free slots as they drain, and drainItems frees the slots of everything it removes.
    Admission put(T item) throws InterruptedException {
        if (!open) {
            return Admission.CLOSED;
        }
        freeSlots.acquire();
        return enqueue(item);
    }

    Admission offer(T item, Duration timeout) throws InterruptedException {
        if (!open) {
            return Admission.CLOSED;
        }
        if (!freeSlots.tryAcquire(timeout.toNanos(), TimeUnit.NANOSECONDS)) {
            return Admission.FULL;
        }
        return enqueue(item);
    }

    Message<T> take() throws InterruptedException {
        Message<T> message = queue.take();
        if (message instanceof Work) {
            freeSlots.release();
        }
        return message;
    }

    // Enqueues one stop per consumer behind every accepted item. Returns false if the inbox was already closed.
    boolean close() {
        admission.lock();
        try {
            if (!open) {
                return false;
            }
            open = false;
            for (int i = 0; i < stops; i++) {
                queue.add(new Stop<>()); // one of the reserved slots: never full
            }
            return true;
        } finally {
            admission.unlock();
        }
    }

    // Removes everything still queued, without waiting, and returns the items in queue order; the stops are dropped.
    List<T> drainItems() {
        List<Message<T>> drained = new ArrayList<>();
        queue.drainTo(drained);
        List<T> items = new ArrayList<>(drained.size());
        for (Message<T> message : drained) {
            if (message instanceof Work<T>(T item)) {
                items.add(item);
            }
        }
        freeSlots.release(items.size()); // wakes producers still waiting for a slot, so they see CLOSED
        return items;
    }

    boolean isOpen() {
        return open;
    }

    // Messages waiting in the queue: the accepted items not yet taken, plus the stops after close.
    int size() {
        return queue.size();
    }

    private Admission enqueue(T item) {
        admission.lock();
        try {
            if (!open) {
                freeSlots.release(); // closed while this producer waited: give the slot back
                return Admission.CLOSED;
            }
            queue.add(new Work<>(item)); // this producer holds a permit, so a work slot is free
            return Admission.ACCEPTED;
        } finally {
            admission.unlock();
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex4/Inbox.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex4/Inbox.java)</sub>

The pipeline:

```java
package dev.interview.concurrency.m12.ex4;

import dev.interview.concurrency.m12.ex4.Inbox.Admission;
import dev.interview.concurrency.m12.ex4.Inbox.Work;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

// Exercise 12.4's solution: P producers hand items to K consumer threads through a bounded Inbox. submit waits for
// space (back-pressure) and offer waits at most its timeout. shutdown stops accepting and queues one stop per consumer
// behind the accepted items, so every accepted item is handled before the consumers end; shutdownNow stops accepting,
// interrupts the consumers and returns the items that no consumer took. A handler that throws fails only its item.
// The lifecycle mirrors ExecutorService (shutdown, shutdownNow, awaitTermination), with the queue and the consumers
// visible instead of hidden in a pool.
public final class Pipeline<T> {

    private final PipelineSpec spec;
    private final Inbox<T> inbox;
    private final ItemHandler<? super T> handler;
    private final FailureReporter<? super T> reporter;
    private final PipelineMetrics metrics = new PipelineMetrics();
    private final CountDownLatch started;
    private final List<Thread> consumers;
    private volatile boolean stopping; // set by shutdownNow: consumers end without taking more

    private Pipeline(PipelineSpec spec, ItemHandler<? super T> handler, FailureReporter<? super T> reporter) {
        this.spec = spec;
        this.inbox = new Inbox<>(spec.capacity(), spec.consumers());
        this.handler = Objects.requireNonNull(handler, "handler");
        this.reporter = Objects.requireNonNull(reporter, "reporter");
        this.started = new CountDownLatch(spec.consumers());
        this.consumers = IntStream.range(0, spec.consumers())
                .mapToObj(i -> Thread.ofPlatform()
                        .name(spec.name() + "-consumer-" + i)
                        .daemon()
                        .unstarted(this::consume))
                .toList();
    }

    // Builds the pipeline, then starts its consumers: no thread starts inside the constructor, so none can see a
    // partly constructed pipeline.
    public static <T> Pipeline<T> start(
            PipelineSpec spec, ItemHandler<? super T> handler, FailureReporter<? super T> reporter) {
        Pipeline<T> pipeline = new Pipeline<>(spec, handler, reporter);
        pipeline.consumers.forEach(Thread::start);
        return pipeline;
    }

    // Waits while the inbox is full. PipelineClosedException: the pipeline was shut down before or during the wait,
    // and the item was not accepted.
    public void submit(T item) throws InterruptedException {
        if (!admitted(inbox.put(item))) {
            throw new PipelineClosedException(spec.name());
        }
    }

    // Waits at most timeout for space. false: not accepted, because the inbox stayed full or the pipeline is shut down.
    public boolean offer(T item, Duration timeout) throws InterruptedException {
        return admitted(inbox.offer(item, timeout));
    }

    // true once every consumer thread is running, so a caller can start producing without sleeping first.
    public boolean awaitStarted(Duration timeout) throws InterruptedException {
        return started.await(timeout.toNanos(), TimeUnit.NANOSECONDS);
    }

    // Stops accepting; the consumers handle every accepted item, then each ends on its stop. Does not wait.
    public void shutdown() {
        inbox.close();
    }

    // Stops accepting, interrupts the consumers and returns the accepted items no consumer had taken, in queue order.
    // An item a consumer was handling at that moment is processed or, if its handler fails, reported as failed.
    public List<T> shutdownNow() {
        inbox.close();
        stopping = true;
        consumers.forEach(Thread::interrupt);
        return inbox.drainItems();
    }

    // Graceful first, then immediate: shutdown, wait up to grace for the consumers, and if they are still running,
    // shutdownNow. Returns what shutdownNow handed back, or an empty list if the graceful path finished.
    public List<T> stop(Duration grace) throws InterruptedException {
        shutdown();
        return awaitTermination(grace) ? List.of() : shutdownNow();
    }

    // true if every consumer thread has ended within the timeout, which is shared by all of them.
    public boolean awaitTermination(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        boolean allEnded = true;
        for (Thread consumer : consumers) {
            allEnded &= consumer.join(Duration.ofNanos(Math.max(0, deadline - System.nanoTime())));
        }
        return allEnded;
    }

    public boolean isShutdown() {
        return !inbox.isOpen();
    }

    // Accepted items waiting for a consumer (plus one stop per consumer still queued after shutdown).
    public int queued() {
        return inbox.size();
    }

    public PipelineMetrics.Snapshot metrics() {
        return metrics.snapshot();
    }

    private boolean admitted(Admission admission) {
        if (admission == Admission.ACCEPTED) {
            metrics.accepted();
            return true;
        }
        metrics.rejected();
        return false;
    }

    private void consume() {
        started.countDown();
        try {
            while (!stopping && inbox.take() instanceof Work<T>(T item)) {
                process(item);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // shutdownNow: end now; shutdownNow drains what is left
        }
    }

    private void process(T item) {
        try {
            handler.handle(item);
            metrics.processed();
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt(); // keep it, so the next take ends this consumer
            }
            metrics.failed();
            report(item, e);
        }
    }

    private void report(T item, Exception cause) {
        try {
            reporter.report(item, cause);
        } catch (RuntimeException reporterFailed) {
            // The failure is still counted; a reporter that throws must not end the consumer as well.
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex4/Pipeline.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex4/Pipeline.java)</sub>

`PipelineSpec` is a record of the name, the capacity and the consumer count that rejects values below 1; `PipelineMetrics` holds four `LongAdder`s (accepted, rejected, processed, failed) behind a `Snapshot` record, the counters of [§7](#7-contention-longadder-striping-and-false-sharing-contended); `PipelineClosedException` extends `IllegalStateException` with the message `<name> is shut down and accepts no more items` [Lab: m12/ex4](../labs/concurrency/src/main/java/dev/interview/concurrency/m12/ex4/).

Criterion 3's race test runs four producers that submit as fast as they can, calls `shutdown` once 200 items are in, and then checks that what the consumers handled is exactly what the producers were told was accepted:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex4/PipelineTest.java
    @RepeatedTest(20)
    @DisplayName("Ex12.4 · (3) producers racing shutdown: every accepted item is handled once, the rest are refused")
    void producersRacingShutdown() throws InterruptedException {
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 8, 3), handled::add, this::record);
        CountDownLatch someAccepted = new CountDownLatch(200);
        List<Producer> producers = IntStream.range(0, 4)
                .mapToObj(p -> Producer.start("producer-" + p, accepted -> {
                    for (int n = p * 1_000_000; ; n++) {
                        pipeline.submit(n); // until PipelineClosedException
                        accepted.add(n);
                        someAccepted.countDown();
                    }
                }))
                .toList();
        assertThat(someAccepted.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();

        pipeline.shutdown();

        List<Integer> accepted = new ArrayList<>();
        for (Producer producer : producers) {
            Producer.Outcome outcome = producer.join(BOUND);
            assertThat(outcome.failure()).isInstanceOf(PipelineClosedException.class);
            accepted.addAll(outcome.accepted());
        }
        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(sorted(handled)).isEqualTo(sorted(accepted));
        assertThat(pipeline.metrics().accepted()).isEqualTo(accepted.size());
        assertThat(pipeline.metrics().rejected()).isEqualTo(4);
    }
```

Criterion 4's main test holds both consumers inside the handler, so that five items are still queued when `shutdownNow` runs:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex4/PipelineTest.java
    @Test
    @DisplayName("Ex12.4 · (4) shutdownNow interrupts the consumers, returns the queued items and leaves no thread")
    void shutdownNowReturnsTheUndrainedItems() throws InterruptedException {
        CountDownLatch inside = new CountDownLatch(2);
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 8, 2), stalled(inside), this::record);
        for (int n = 0; n < 7; n++) {
            pipeline.submit(n);
        }
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue(); // 0 and 1 being handled

        List<Integer> undrained = pipeline.shutdownNow();

        assertThat(undrained).containsExactly(2, 3, 4, 5, 6);
        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(liveConsumers()).isEmpty();
        assertThat(failures).extracting(Failure::item).containsExactlyInAnyOrder(0, 1);
        assertThat(failures).extracting(Failure::cause).allMatch(InterruptedException.class::isInstance);
        assertThat(handled).isEmpty();
        assertThat(pipeline.metrics()).isEqualTo(new PipelineMetrics.Snapshot(7, 0, 0, 2));
    }
```

**How each criterion is met.**
- (1) `everyItemIsConsumedExactlyOnce` (20 repetitions) waits for the consumers to start, runs 4 producers of 2,500 items each through a capacity of 16 to 3 consumers, shuts down after the producers have finished and gets `true` from `awaitTermination(5 s)`; the handled items, sorted, are exactly 0 to 9,999, and the metrics read 10,000 accepted, 0 rejected, 10,000 processed, 0 failed [Lab: PipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex4/PipelineTest.java).
- (2) `producersWaitWhenFullAndResume` holds item 0 inside the only consumer, submits items 1 to 4 without waiting, and starts 3 producers: all three reach `WAITING` while `queued()` is 4 and the metrics show 5 accepted; after the release, all three return and items 0 to 7 are handled. `offerReturnsFalseWithinItsBound` fills the same pipeline and calls `offer(99, 100 ms)`: `false`, after at least 100 ms and less than 2 s, 4 still queued, metrics 5 accepted and 1 rejected, and item 99 is never handled [Lab: PipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex4/PipelineTest.java).
- (3) `shutdownDrainsTheQueueThenEnds` holds 2 items inside 2 consumers with 8 queued, calls `shutdown`, and gets `PipelineClosedException` with its message from `submit`, `false` from `offer`, and `false` from a 50 ms `awaitTermination` while the consumers are still held; after the release, `awaitTermination(5 s)` is `true`, items 0 to 9 are all handled, and no thread named `<name>-consumer-` is alive. `producersRacingShutdown` (above, 20 repetitions): each producer ends with exactly one `PipelineClosedException`, the handled items equal the accepted ones, and the metrics count 4 rejections. `aWaitingProducerIsRefusedAfterShutdown` has a producer `WAITING` for space when `shutdown` runs: it gets `PipelineClosedException` once the consumer frees a slot, and only items 0 to 2 are handled. `stopOnAHealthyPipelineReturnsNothing`: `stop(5 s)` after 100 items returns an empty list, all 100 handled [Lab: PipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex4/PipelineTest.java).
- (4) `shutdownNowReturnsTheUndrainedItems` (above): `shutdownNow` returns 2, 3, 4, 5, 6 in that order, both consumers end, items 0 and 1 are reported with `InterruptedException` causes, nothing is handled, and the metrics read 7 accepted, 2 failed. `aWaitingProducerIsRefusedAfterShutdownNow`: the queued item comes back and the producer waiting for space gets `PipelineClosedException` instead of waiting forever. `aHandlerThatSwallowsTheInterruptStillEnds`: a handler that catches the `InterruptedException` and returns normally counts as processed, and its consumer still ends, on the `stopping` flag. `shutdownNowLosesNothing` (20 repetitions) calls `shutdownNow` after 500 items from 4 producers: the handled, reported and returned items together equal the accepted ones. `stopFallsBackToShutdownNow`: with the handler held, `stop(200 ms)` returns items 1 to 3 and item 0 is reported as failed [Lab: PipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex4/PipelineTest.java).
- (5) `aFailedItemIsReportedAndTheConsumerContinues`: the handler throws an `IOException` on item 3 of 10; the reporter receives item 3 with that same exception, items 0 to 2 and 4 to 9 are handled in order by the one consumer, and the metrics read 10 accepted, 9 processed, 1 failed. `failuresAcrossConsumersAddUp` (20 repetitions): 900 handled, none a multiple of ten, 100 reported, all multiples of ten. `aThrowingReporterDoesNotEndTheConsumer`: a reporter that throws on item 0 does not stop the consumer from handling items 1 to 4 [Lab: PipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex4/PipelineTest.java).
- (6) `producersCanWaitForTheConsumersToStart`: `awaitStarted(5 s)` is `true` for 4 consumers, all 4 are found by name, each reaches `WAITING`, and `LockSupport.getBlocker` returns an `AbstractQueuedSynchronizer.ConditionObject` for each, the queue's `notEmpty` condition; 100 items are then handled. The comparison follows below [Lab: PipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex4/PipelineTest.java).

The class (92 test runs with the repetitions) was green in 3 of 3 runs (2026-12-27, JDK 25.0.5.1, linux-x64 container, 4 CPUs).

**What the admission lock is for, and what the tests catch.** Without the second `open` check under the lock, a producer that was waiting for a permit when `shutdown` ran would get one as soon as a consumer took an item, and would add its item behind the stops, where no consumer takes it. With that check removed from `enqueue`, `producersRacingShutdown` failed in 20 of 20 repetitions in each of 3 runs, and both "waiting producer is refused" tests failed (manual mutation, 2026-12-27, then reverted). With one stop fewer than consumers (`stops = consumers - 1`), every test that relies on the stops to end the consumers failed, 68 of the 92 runs in one run, because one consumer never ended ([§10](#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)'s fewer-pills failure); the `shutdownNow` tests passed, because interruption does not need the stops (same date, reverted).

**Poison pills or interruption.** The two ways this pipeline stops differ in what they cost and what they can lose:

| | Poison pills (`shutdown`) | Interruption (`shutdownNow`) |
|---|---|---|
| What ends a consumer | taking its stop message, which arrives after every item queued ahead of it | an `InterruptedException` in `take`, or the `stopping` flag before the next `take` |
| Items still queued | handled first | returned to the caller, in queue order |
| The item in progress | finishes | interrupted if the handler waits interruptibly, then reported as failed; a handler that ignores interrupts finishes it |
| How long it takes | as long as the backlog: unbounded if a handler hangs | about as long as the slowest handler takes to answer an interrupt |
| What it relies on | one stop per consumer, and FIFO order (a `PriorityBlockingQueue` would hand out the stop too early, [Q12.27](#q12-27)) | handlers that answer interrupts: a read on a classic `java.net.Socket` on a platform thread does not ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)) |
| Fits | "finish what you accepted": an import, a deploy with a long grace period | "stop now": the grace period is ending, or the consumers are stuck |

Neither is enough on its own for a deploy: pills can hang, and interruption alone would throw away a backlog that could have finished. `stop(grace)` does the first within a bound and falls back to the second, and because `shutdownNow` hands back what it did not handle, the caller decides what happens to it instead of losing it.

**Alternative approach:** a `ThreadPoolExecutor` with K threads and a bounded `ArrayBlockingQueue`, where each item becomes a task. `ExecutorService` already has `shutdown`, `awaitTermination`, and a `shutdownNow` that "returns a list of the tasks that were awaiting execution" [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java). **Trade-offs:** much less code, and the pool replaces a worker that "exited due to user task exception" [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). In exchange, back-pressure is not a wait but a rejection: a pool with "finite bounds for both maximum threads and work queue capacity" that "is saturated" rejects the task in `execute` instead of waiting for space [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java), so making producers wait needs a policy of your own or a `Semaphore` in front ([13](13-concurrency-executors-and-completablefuture.md) covers the policies); `shutdownNow` returns `Runnable`s, not items, so handing the leftovers back means unwrapping your own task type; and a consumer that holds state across items (a batch, a connection, an order per key) does not map onto independent tasks. With virtual threads, a thread per item behind a `Semaphore` of K permits is a third option, with no queue to size at all ([14](14-concurrency-virtual-threads.md)).

**Interviewer follow-ups.**
- *"Two updates of the same product must be indexed in order."* K consumers on one queue break that: two events for one product can be taken by two consumers and finish in either order. Partition instead: K inboxes with one consumer each, and route an item to inbox `Math.floorMod(key.hashCode(), K)`, so all events of a key go through one FIFO queue and one thread. It is the same idea as a Kafka topic's partitions ([30](30-kafka-fundamentals.md)); the cost is that one hot key can keep one consumer busy while the others idle.
- *"What do you do with the list `shutdownNow` returns?"* Give the items back to whoever can deliver them again: leave the listener's messages unacknowledged so the broker re-delivers them, write the import's checkpoint before the first leftover, or persist the list locally and replay it at startup. Re-delivery means an item can be handled twice (once before a crash, once after), so the handler must be idempotent, which is the at-least-once trade-off of [43](43-distributed-transactions-and-data-patterns.md). Dropping the list is the one wrong answer.
- *"How does this fit the deploy?"* Call `stop(grace)` from the application's shutdown callback (Spring's lifecycle callbacks and Boot's graceful shutdown are [21](21-spring-boot-actuator-and-operations.md)'s), with a grace shorter than the platform's termination grace period ([49](49-containers-kubernetes-and-aws.md)), so `shutdownNow` and the hand-back still run before the process is killed. Stop the sources first, so that producers are not refused in the middle of a request.
- *"A consumer thread died anyway. How would you know?"* Export the number of live consumers and the queue size as gauges ([44](44-observability-logging-metrics-slos.md)): a steady queue size with fewer consumers than K is the signal, and a thread dump shows which `<name>-consumer-<i>` is missing ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). This pipeline lets only an `Error` escape `process`; a supervisor that restarts a consumer, or a pool, is what replaces it.

**Tests:** [PipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex4/PipelineTest.java) (criteria 1 to 6), with the test-side helper [Producer](../labs/concurrency/src/test/java/dev/interview/concurrency/m12/ex4/Producer.java) (one producer on its own daemon thread, joined with a bound).

</details>
<!-- /TASK: EX-M12-04 -->

## Check your understanding
<!-- TASK: CLOSE-M12 -->
<!-- /TASK: CLOSE-M12 -->

## Connections
<!-- TASK: CLOSE-M12 -->
<!-- /TASK: CLOSE-M12 -->
