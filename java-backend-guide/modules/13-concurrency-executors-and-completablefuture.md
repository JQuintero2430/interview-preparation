# 13. Executors and `CompletableFuture`

> **What this covers:** how Java runs work on pools of threads instead of starting a thread per task: the `Executor` framework and the lifecycle of an `ExecutorService`, what `ThreadPoolExecutor` does with its core threads, queue, maximum and rejection policy, how to size pools and apply back-pressure, scheduled executors, `ForkJoinPool` and the common pool, `CompletableFuture` composition, exceptions, threads, timeouts and cancellation, Spring's `@Async` and `@Scheduled` pools, and carrying request context across threads. It ends with the three ways a pool stops a service (exhaustion, thread-starvation deadlock, a slow downstream) and the design rules that prevent them, from the first `submit` to the internals and trade-offs an architect interview probes.
> **Prerequisites:** [05. Lambdas, streams and `Optional` § 8. Parallel streams and the common `ForkJoinPool`](05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool), [11. Threads and the JMM § 2. Creating and starting threads: `Thread`, `Runnable`, `Callable`, daemons and priorities](11-concurrency-threads-and-jmm.md#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities), [11. Threads and the JMM § 4. Interruption: cooperative cancellation and `InterruptedException`](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception), [11. Threads and the JMM § 11. `ThreadLocal`: per-thread state, leaks in pools and `InheritableThreadLocal`](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal), [12. Locks, atomics and concurrent collections § 10. Blocking queues](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)
> **Leads to:** [14. Virtual threads](14-concurrency-virtual-threads.md), [19. Spring reactive and WebFlux](19-spring-reactive-webflux.md), [30. Kafka fundamentals](30-kafka-fundamentals.md), [40. Distributed systems fundamentals](40-distributed-systems-fundamentals.md), [42. Resilience patterns](42-resilience-patterns.md), [45. OpenTelemetry](45-opentelemetry.md)
> **Applies to:** Java 25 (`java.util.concurrent`: `Executor`, `ExecutorService`, `ThreadPoolExecutor`, `ScheduledThreadPoolExecutor`, `ForkJoinPool`, `Future`, `CompletableFuture`), Spring Framework 7.0.10 and Spring Boot 4.1.2 for §10 and §11; HotSpot where a statement says so
> **Study time:** ~7 hours reading + ~4 hours exercises
> **Short on time:** [1. The `Executor` framework: submitting tasks instead of starting threads](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads), [3. `ThreadPoolExecutor` inside: core threads, the work queue, the maximum and keep-alive](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive), [8. `CompletableFuture`: building and composing asynchronous results](#8-completablefuture-building-and-composing-asynchronous-results), [9. `CompletableFuture`: exceptions, threads, timeouts and cancellation](#9-completablefuture-exceptions-threads-timeouts-and-cancellation), [10. Spring `@Async` and `@Scheduled`: proxies, Boot's pools and their defaults](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults), [12. Pool exhaustion, thread-starvation deadlock and slow downstreams: diagnosis and design rules](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)
> **Labs:** [`labs/concurrency/`](../labs/concurrency/), package `dev.interview.concurrency.m13`. Run: `JAVA_HOME=$(/usr/libexec/java_home -v 25) mvn -q -f java-backend-guide/labs/pom.xml -pl concurrency -am verify`. Needs Docker: no.

## Contents

1. [The `Executor` framework: submitting tasks instead of starting threads](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)
2. [`ExecutorService` lifecycle: shutdown, cancellation and the states of a `Future`](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)
3. [`ThreadPoolExecutor` inside: core threads, the work queue, the maximum and keep-alive](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)
4. [Rejection policies, unbounded queues and back-pressure](#4-rejection-policies-unbounded-queues-and-back-pressure)
5. [Sizing pools: CPU-bound vs I/O-bound work, separate pools and what to measure](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)
6. [Scheduled executors: delays, fixed rate vs fixed delay, and `Timer`](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)
7. [`ForkJoinPool`: work stealing and the common pool](#7-forkjoinpool-work-stealing-and-the-common-pool)
8. [`CompletableFuture`: building and composing asynchronous results](#8-completablefuture-building-and-composing-asynchronous-results)
9. [`CompletableFuture`: exceptions, threads, timeouts and cancellation](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)
10. [Spring `@Async` and `@Scheduled`: proxies, Boot's pools and their defaults](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)
11. [Context propagation across thread pools: MDC, security context and traces](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)
12. [Pool exhaustion, thread-starvation deadlock and slow downstreams: diagnosis and design rules](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)
- [Summary](#summary)
- [Question bank](#question-bank)
- [Hands-on exercises](#hands-on-exercises)
- [Check your understanding](#check-your-understanding)
- [Connections](#connections)

## 1. The `Executor` framework: submitting tasks instead of starting threads
<!-- TASK: SEC-M13-01 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M13-01 -->

## 2. `ExecutorService` lifecycle: shutdown, cancellation and the states of a `Future`
<!-- TASK: SEC-M13-02 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M13-02 -->

## 3. `ThreadPoolExecutor` inside: core threads, the work queue, the maximum and keep-alive
<!-- TASK: SEC-M13-03 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M13-03 -->

## 4. Rejection policies, unbounded queues and back-pressure
<!-- TASK: SEC-M13-04 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M13-04 -->

## 5. Sizing pools: CPU-bound vs I/O-bound work, separate pools and what to measure
<!-- TASK: SEC-M13-05 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M13-05 -->

## 6. Scheduled executors: delays, fixed rate vs fixed delay, and `Timer`
<!-- TASK: SEC-M13-06 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M13-06 -->

## 7. `ForkJoinPool`: work stealing and the common pool
<!-- TASK: SEC-M13-07 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M13-07 -->

## 8. `CompletableFuture`: building and composing asynchronous results
<!-- TASK: SEC-M13-08 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M13-08 -->

## 9. `CompletableFuture`: exceptions, threads, timeouts and cancellation
<!-- TASK: SEC-M13-09 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M13-09 -->

## 10. Spring `@Async` and `@Scheduled`: proxies, Boot's pools and their defaults
<!-- TASK: SEC-M13-10 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M13-10 -->

## 11. Context propagation across thread pools: MDC, security context and traces
<!-- TASK: SEC-M13-11 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M13-11 -->

## 12. Pool exhaustion, thread-starvation deadlock and slow downstreams: diagnosis and design rules
<!-- TASK: SEC-M13-12 -->
### The problem it solves
### Mental model
### How it actually works
### Code
### Failure modes and operations
### Best practices and anti-patterns
### Misconceptions and traps
<!-- /TASK: SEC-M13-12 -->

## Summary
<!-- TASK: CLOSE-M13 -->
<!-- /TASK: CLOSE-M13 -->

## Question bank

<!-- TASK: QB-M13-01 -->
<a id="q13-01"></a>
### Q13.01 · Concept · Why executors: separating task submission from execution, and `Executor` vs `ExecutorService` vs `ScheduledExecutorService`

<a id="q13-02"></a>
### Q13.02 · Output · `execute` vs `submit` with a task that throws: what is printed, where does the exception go, and what does `get()` throw?

<a id="q13-03"></a>
### Q13.03 · Difference · The `Executors` factory methods: the `ThreadPoolExecutor` behind each, and why many teams build pools by hand

<a id="q13-04"></a>
### Q13.04 · Difference · `shutdown` vs `shutdownNow` vs `close()` and `awaitTermination`: stopping a pool cleanly

<a id="q13-05"></a>
### Q13.05 · Output · `cancel(true)` on a running task that ignores interruption: what do `isCancelled()`, `isDone()`, `state()` and `get()` report, and does the task stop?

<a id="q13-06"></a>
### Q13.06 · Concept · How `ThreadPoolExecutor.execute` decides: core threads, the queue, extra threads up to the maximum, then rejection

<a id="q13-07"></a>
### Q13.07 · Output · Core 2, max 4, an `ArrayBlockingQueue` of 2, and 7 tasks that block: how many threads, how many queued, which submission is rejected?

<!-- /TASK: QB-M13-01 -->

<!-- TASK: QB-M13-02 -->
<a id="q13-08"></a>
### Q13.08 · Bug hunt · A pool configured with core 1, max 50 and a `new LinkedBlockingQueue<>()` never runs more than one task at a time

<a id="q13-09"></a>
### Q13.09 · Difference · Abort, caller-runs, discard and discard-oldest: what each rejection policy does to the caller and to the work

<a id="q13-10"></a>
### Q13.10 · Concept · Back-pressure vs rate limiting vs load shedding: bounded queues, `CallerRunsPolicy` and semaphores in front of a pool

<a id="q13-11"></a>
### Q13.11 · Production scenario · Thousands of threads appear and CPU spikes after a feature launch: a thread per task and a cached thread pool

<a id="q13-12"></a>
### Q13.12 · Trade-off · Sizing a pool for CPU-bound and for I/O-bound work: the formula, Little's Law, and why the downstream limit usually wins

<a id="q13-13"></a>
### Q13.13 · Design · One pool or several: separating workloads, naming threads, bounding each pool and the metrics every pool needs

<a id="q13-14"></a>
### Q13.14 · Difference · `scheduleAtFixedRate` vs `scheduleWithFixedDelay` vs `Timer`: overruns, exceptions and why `Timer` is legacy

<a id="q13-15"></a>
### Q13.15 · Concept · Inside `ScheduledThreadPoolExecutor`: the delayed work queue, a fixed pool size, cancelled tasks that stay queued, and shutdown policies

<!-- /TASK: QB-M13-02 -->

<!-- TASK: QB-M13-03 -->
<a id="q13-16"></a>
### Q13.16 · Difference · `ForkJoinPool` vs `ThreadPoolExecutor`: per-worker deques, work stealing, `fork`/`join`, and which work suits each

<a id="q13-17"></a>
### Q13.17 · Concept · The common `ForkJoinPool`: its size, who shares it, compensation when tasks block, and why to pass your own executor

<a id="q13-18"></a>
### Q13.18 · Difference · `Future` vs `CompletableFuture`, and `get` vs `join` vs `getNow` vs `resultNow`

<a id="q13-19"></a>
### Q13.19 · Difference · `thenApply` vs `thenCompose` vs `thenCombine`, and `allOf` vs `anyOf`

<a id="q13-20"></a>
### Q13.20 · Output · Which thread runs each stage: `thenApply` on a completed future, on a pending one completed by another thread, and `thenApplyAsync` with and without an executor

<a id="q13-21"></a>
### Q13.21 · Output · A failure travels down a chain: what do `exceptionally`, `handle`, `whenComplete`, `join()` and `get()` see?

<a id="q13-22"></a>
### Q13.22 · Concept · Timeouts and cancellation: `orTimeout`, `completeOnTimeout`, `get(timeout)`, and why `cancel(true)` does not stop the supplier

<!-- /TASK: QB-M13-03 -->

<!-- TASK: QB-M13-04 -->
<a id="q13-23"></a>
### Q13.23 · Production scenario · A REST endpoint takes 30 s because it calls three services one after another: making the calls parallel, bounded and with deadlines

<a id="q13-24"></a>
### Q13.24 · Concept · How `@Async` works: `@EnableAsync`, the proxy, supported return types, exceptions, and which executor runs it

<a id="q13-25"></a>
### Q13.25 · Production scenario · `@Async` was added to a slow call, yet requests still block, and under load the async work runs minutes late

<a id="q13-26"></a>
### Q13.26 · Concept · `@Scheduled` in Spring Boot: the default one-thread scheduler, fixed rate vs fixed delay vs cron, overlapping runs, and what changes on several pods

<a id="q13-27"></a>
### Q13.27 · Bug hunt · Log lines from async work lose the request ID and `@Async` code sees no user: find where the context is lost and fix it

<a id="q13-28"></a>
### Q13.28 · Production scenario · A partner API slows from 100 ms to 10 s and the whole service stops answering, including endpoints that never call it

<!-- /TASK: QB-M13-04 -->

## Hands-on exercises

<!-- TASK: EX-M13-01 -->
<a id="ex13-1"></a>
### Exercise 13.1 · A bounded, observable executor factory
<!-- /TASK: EX-M13-01 -->

<!-- TASK: EX-M13-02 -->
<a id="ex13-2"></a>
### Exercise 13.2 · A product-page aggregator with parallel calls, timeouts and fallbacks
<!-- /TASK: EX-M13-02 -->

<!-- TASK: EX-M13-03 -->
<a id="ex13-3"></a>
### Exercise 13.3 · A bounded upload pipeline with retries and durable progress
<!-- /TASK: EX-M13-03 -->

<!-- TASK: EX-M13-04 -->
<a id="ex13-4"></a>
### Exercise 13.4 · `@Async` with a bounded executor, context propagation and error handling
<!-- /TASK: EX-M13-04 -->

## Check your understanding
<!-- TASK: CLOSE-M13 -->
<!-- /TASK: CLOSE-M13 -->

## Connections
<!-- TASK: CLOSE-M13 -->
<!-- /TASK: CLOSE-M13 -->
