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
<!-- ledger: honeywell-optum-md-01-27 -->
### The problem it solves

An account service lets customers export their order history as a PDF. Rendering one export takes about forty seconds, most of it spent waiting on the reporting database, so the first version does the obvious thing and hands each request its own thread: `new Thread(() -> render(request)).start()`, then answers "your export is being prepared". With twenty exports an hour nobody notices anything. On the last day of the quarter, finance teams ask for 3,000 exports in ten minutes. The service starts 3,000 platform threads, each reserving its own stack; the reporting database's connection pool is exhausted after the first few dozen, so almost all of those threads sit waiting for a connection; memory climbs until the JVM fails with `OutOfMemoryError: unable to create native thread` ([10 §9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means)), and every other endpoint of the service goes down with it.

The outage is only the loudest of four gaps. Exports that failed left a stack trace on `System.err` of some `Thread-2817` and nothing in the logs, because an exception that escapes a thread ends that thread and nobody else ([11 §2](11-concurrency-threads-and-jmm.md#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). The request handler had no way to learn whether an export finished or what it produced. And at the next deploy, the shutdown had no way to tell the export threads to stop, so it waited for them or killed them mid-write. Raw threads give no bound on how many run, no reuse, no result and no lifecycle. 11 §2 promised the fix: hand the task to an *executor* and let it decide which thread runs it. This section teaches the framework that does that: the `Executor` and `ExecutorService` interfaces, `Callable` and `Future`, the difference between `execute` and `submit`, the bulk methods, the factory methods in `Executors`, and the thread factories that make a pool's threads recognizable.

### Mental model

A task is *what* to do; an executor decides *how, where and when* it runs. Think of a restaurant kitchen. A waiter does not hire a cook for each order. They clip a ticket to the rail (the work queue), and a fixed brigade of cooks (the worker threads) takes tickets off the rail one at a time. The waiter keeps a stub with the ticket number (the `Future`) and can check later whether the dish is ready, wait for it, or cancel it. The kitchen decides how many cooks to employ and what happens when the rail is full; at closing time it stops taking tickets and the cooks finish what is on the rail (shutdown, [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)). The waiter's code is the same whether the kitchen has one cook, twenty, or a new temporary cook for every ticket: that is the point of separating submission from execution.

```mermaid
flowchart LR
    C(["caller"]) -- "submit(task)" --> E["executor"]
    E -- "returns at once" --> F(["Future: the stub"])
    E --> Q["work queue"]
    Q --> W1["worker 1"]
    Q --> W2["worker 2"]
    Q --> W3["worker 3"]
    W1 -- "result or exception" --> F
    C -. "get(): waits for the result" .-> F
```

What to notice: the caller's thread never runs the task and never waits for a worker unless it calls `get()`; the queue sits between the two sides, so the number of tasks in flight and the number of threads are separate numbers; and the result travels back through the `Future`, not through the caller. [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive) adds the decisions inside the executor box (start a thread, queue, or reject).

### How it actually works

**`Executor`: one method.** `java.util.concurrent.Executor` has a single method, `void execute(Runnable command)`. Its Javadoc states the purpose: it "provides a way of decoupling task submission from the mechanics of how each task will be run, including details of thread use, scheduling, etc.", and it "is normally used instead of explicitly creating threads" [Doc: Java 25 API, Executor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Executor.html). The interface does not even require a second thread: the Javadoc's first example is a `DirectExecutor` whose `execute` calls `r.run()` in the caller, and its second is a `ThreadPerTaskExecutor` that calls `new Thread(r).start()`. Both are valid executors. That is useful in tests (a direct executor makes asynchronous code synchronous) and a warning in production: code that receives an `Executor` knows nothing about where its task will run unless the contract of the concrete executor says so.

**`ExecutorService`: results, bulk work and a lifecycle.** `ExecutorService` extends `Executor` with three groups of methods [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html):
- `submit(Runnable)`, `submit(Runnable, T result)` and `submit(Callable<T>)`, which return a `Future`;
- `invokeAll` and `invokeAny`, "the most commonly useful forms of bulk execution", which run a collection of tasks and wait for all of them or for one;
- the lifecycle: `shutdown`, `shutdownNow`, `awaitTermination`, `isShutdown`, `isTerminated`, and `close`, which [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future) owns.

`ScheduledExecutorService` extends it again with delayed and periodic execution ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)). In JDK 25 the main implementations are `ThreadPoolExecutor` ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)), `ScheduledThreadPoolExecutor` ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)), `ForkJoinPool` ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)) and the package-private `ThreadPerTaskExecutor` behind `Executors.newThreadPerTaskExecutor` [Src: JDK 25, java.util.concurrent.ThreadPerTaskExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPerTaskExecutor.java).

**`Callable` and `Future`.** A `Callable<V>` is a task that returns a `V` and may throw a checked exception ([11 §2](11-concurrency-threads-and-jmm.md#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities) introduced it). A `Future<V>` "represents the result of an asynchronous computation": `get()` waits for it, `get(timeout, unit)` waits at most that long and throws `TimeoutException`, `isDone()` asks without waiting, `cancel(mayInterruptIfRunning)` attempts to cancel, and since Java 19 `state()`, `resultNow()` and `exceptionNow()` read a finished task without the checked exceptions of `get` [Doc: Java 25 API, Future](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Future.html) [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java) (`@since 19` on all three). When the task threw, `get()` throws `ExecutionException` with the task's exception as its cause. A `Future` is a handle you poll or block on, not a callback: nothing runs when the task finishes unless a thread is waiting in `get()`. Callbacks are what `CompletableFuture` adds ([§8](#8-completablefuture-building-and-composing-asynchronous-results)); cancellation and the states are [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)'s.

**`submit` is `execute` plus a `FutureTask`.** `AbstractExecutorService`, the base class of the JDK pools, implements every `submit` the same way: wrap the task with `newTaskFor`, which returns a `FutureTask`, call `execute(ftask)`, and return the `FutureTask` as the `Future` [Src: JDK 25, java.util.concurrent.AbstractExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/AbstractExecutorService.java). That one wrapper explains the most-asked difference between the two methods, which is about exceptions, not return values:
- **`submit`**: the worker thread runs `FutureTask.run()`, which catches every `Throwable` from the task and stores it with `setException` [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java). To the worker the task returned normally, so the worker lives on and no handler is called. The exception exists only inside the `Future`, and comes out only when someone calls `get()`, wrapped in `ExecutionException`. In the lab, `get` throws `ExecutionException` whose cause is the task's own exception object, `state()` is `FAILED`, the thread factory's uncaught-exception handler is never called, and the next task runs on the same thread, `orders-1` [Lab: SubmitVsExecuteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/SubmitVsExecuteTest.java).
- **`execute`**: the worker runs the `Runnable` itself. In `ThreadPoolExecutor.runWorker`, an exception from the task is passed to the `afterExecute(task, ex)` hook and rethrown, the worker loop ends, `processWorkerExit` starts a replacement worker, and the exception leaves the thread's `run` method [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). From there the JVM hands it to the thread's `UncaughtExceptionHandler`; if the thread has none, its `ThreadGroup` passes it to the default handler, and if no default handler is set either, the group prints `Exception in thread "<name>"` and the stack trace to `System.err` [Src: JDK 25, java.lang.ThreadGroup](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadGroup.java). In the lab, a handler installed by the pool's thread factory receives the exception on thread `orders-1`, and the next task runs on `orders-2`, the replacement; in a child JVM with the default thread factory and no handler, the output contains `Exception in thread "pool-1-thread-1" java.lang.IllegalStateException: boom`, and the next task runs on `pool-1-thread-2` [Lab: SubmitVsExecuteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/SubmitVsExecuteTest.java).

So with `submit`, a failure is silent until someone reads the `Future`; with `execute`, it is loud, but by default only on `System.err`, and it costs the pool a thread. A periodic task on a scheduled executor is a third case, where the exception is stored in a `ScheduledFuture` nobody reads and the schedule silently stops: that incident is [Q06.13](06-java-exceptions-strings-io.md#q06-13)'s, and [§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer) explains its mechanism.

**`invokeAll`: all of them, in task order.** `invokeAll(tasks)` returns "a list of Futures representing the tasks, in the same sequential order as produced by the iterator for the given task list, each of which has completed"; a completed task "could have terminated either normally or by throwing an exception"; if the calling thread is interrupted while waiting, "unfinished tasks are cancelled". The timed `invokeAll(tasks, timeout, unit)` returns when all are done or the time is up, and "upon return, tasks that have not completed are cancelled" [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html). The implementation is short: `execute` a `FutureTask` for every task, then call `get()` on each future in list order, ignoring `ExecutionException` and `CancellationException`, and cancel everything if anything else is thrown [Src: JDK 25, java.util.concurrent.AbstractExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/AbstractExecutorService.java). Because it waits for each future in turn, the list order is the task order whatever order the tasks finish in. In the lab, three tasks forced by latches to finish third, second, first come back as futures in task order, all `isDone()`, with the middle one `FAILED` and its exception available through `exceptionNow()` [Lab: BulkExecutionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/BulkExecutionTest.java).

**`invokeAny`: the first success, then cancel the rest.** `invokeAny(tasks)` returns "the result of one that has completed successfully (i.e., without throwing an exception), if any do", and "upon normal or exceptional return, tasks that have not completed are cancelled" [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html). Inside, it submits through an `ExecutorCompletionService` (a wrapper that puts each finished future on a queue), submits one task, then submits the next only while no earlier one has finished ("for efficiency, especially in executors with limited parallelism"), returns the first future whose `get()` succeeds, and in a `finally` calls `cancel(true)` on every future it submitted; if every task failed, it throws the last `ExecutionException` it saw [Src: JDK 25, java.util.concurrent.AbstractExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/AbstractExecutorService.java). `cancel(true)` interrupts a loser that is already running; a loser that has not started yet simply never runs ([Doc: Java 25 API, Future](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Future.html), "if this task has not started when `cancel` is called, this task should never run"). In the lab, a winner that returns only after both losers have started makes `invokeAny` return its result, and both running losers are then interrupted; when both tasks fail, `invokeAny` throws `ExecutionException` with the task's exception as the cause [Lab: BulkExecutionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/BulkExecutionTest.java). Interruption only stops a task that responds to it ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)); a loser stuck in a call that ignores interrupts keeps its thread busy after `invokeAny` has returned.

**What the `Executors` factories build.** The static factories in `Executors` are one-line constructor calls, and the line is what matters [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java):

| Factory | What it builds | Threads | Queue | Lab check |
|---|---|---|---|---|
| `newFixedThreadPool(n)` | `ThreadPoolExecutor(n, n, 0 ms, new LinkedBlockingQueue<>())` | exactly `n`, kept until shutdown | unbounded (capacity `Integer.MAX_VALUE`) | core = max = `n`, keep-alive 0, `LinkedBlockingQueue` with `Integer.MAX_VALUE` remaining capacity, `AbortPolicy` |
| `newSingleThreadExecutor()` | the same with `n = 1`, wrapped in `AutoShutdownDelegatedExecutorService` | one | unbounded | not a `ThreadPoolExecutor` from the outside; `newFixedThreadPool(1)` can be cast and grown to 8 threads |
| `newCachedThreadPool()` | `ThreadPoolExecutor(0, Integer.MAX_VALUE, 60 s, new SynchronousQueue<>())` | from 0 to unbounded; idle ones end after 60 s | none: a `SynchronousQueue` holds no tasks, it hands each one to a thread | core 0, max `Integer.MAX_VALUE`, keep-alive 60 s, `SynchronousQueue` |
| `newScheduledThreadPool(n)` | `ScheduledThreadPoolExecutor(n)` ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)) | `n` | its own unbounded delay queue | core 2 for `n = 2` |
| `newWorkStealingPool(p)` | `ForkJoinPool(p, …, asyncMode = true)` ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)) | grows and shrinks around parallelism `p` | one deque per worker | parallelism 3, async mode on |
| `newThreadPerTaskExecutor(factory)`, `newVirtualThreadPerTaskExecutor()` | `ThreadPerTaskExecutor`: a new thread from the factory for every task | "unbounded" | none | three tasks on `per-task-1`, `-2`, `-3`; the virtual one runs tasks on virtual threads |

The rows are the factory bodies and their Javadoc [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java), and the last column is asserted in the lab [Lab: ExecutorsFactoriesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/ExecutorsFactoriesTest.java). Two rows hide the trap most interviews look for. A fixed pool bounds its *threads*, not its *work*: its queue accepts tasks until memory runs out, so overload shows up as heap growth and latency rather than as an error ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive), [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). A cached pool bounds neither: with tasks that block, every new task finds no idle thread and gets a new one, which is the export outage above in pool form ([Q13.11](#q13-11)). The single-thread executor is wrapped for two reasons the source states: the wrapper "exposes only the ExecutorService methods", so the pool is "guaranteed not to be reconfigurable to use additional threads", unlike `newFixedThreadPool(1)`; and it registers a `Cleaner` that shuts the inner pool down "when the wrapper becomes phantom reachable", a backstop for a forgotten executor that depends on garbage collection timing and is no substitute for shutting it down [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). The thread-per-task executors come back in [14](14-concurrency-virtual-threads.md): with virtual threads, a thread per task is the intended design for blocking work, because a virtual thread is cheap; with platform threads it is the unbounded design this section started from.

**Thread factories: who names the threads.** Every pool creates its threads through a `ThreadFactory`, an interface with one method, `Thread newThread(Runnable r)`. The factories above that take no factory argument use `Executors.defaultThreadFactory()`, whose `DefaultThreadFactory` names threads `"pool-" + poolNumber + "-thread-" + threadNumber` (both counters start at 1, the pool number is global to the JVM) and resets each new thread to non-daemon and normal priority [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). The reset matters because a thread created with a public constructor, or with a `Thread.Builder` on which the flag is not set, inherits the daemon status and priority of the thread that creates it [Doc: Java 25 API, Thread, "Inheritance when creating threads"](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.html#inheritance), and a pool creates its workers lazily, on whichever thread happens to submit when a worker is needed. In the lab, a fixed pool whose first tasks are submitted from a daemon thread still gets workers named `pool-N-thread-1` and `pool-N-thread-2` that are not daemons [Lab: ExecutorsFactoriesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/ExecutorsFactoriesTest.java). The same inheritance applies to `InheritableThreadLocal` values, which a lazily created worker copies from the request thread that triggered its creation ([11 §11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal), [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)).

A name like `pool-7-thread-3` says nothing about which component owns the thread, and the name is the only field of a thread dump, a log line's thread column or a profiler view that ties a thread to its pool ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). Since Java 21, `Thread.ofPlatform().name(prefix, start).factory()` builds a naming factory in one expression: the thread name is the prefix plus a counter that starts at `start` and increases with each `newThread` [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) (`Thread.ofPlatform` and `Thread.Builder` are `@since 21`). The same builder sets the daemon flag and an `UncaughtExceptionHandler` for every thread it makes. In the lab, `name("worker-", 0)` produces `worker-0`, `worker-1`, `worker-2`, and the module's `PoolThreads.named` factory and its Java 8 equivalent both name a fixed pool's three workers `orders-1`, `orders-2`, `orders-3`, with the daemon flag and handler they were given [Lab: ThreadFactoriesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/ThreadFactoriesTest.java).

**Ordering.** Only the single-thread executor promises an order: its tasks "are guaranteed to execute sequentially, and no more than one task will be active at any given time" [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). A pool with several threads takes tasks from its queue in order, but they then run at the same time, so the order in which they *finish*, or even reach their first line, is up to the scheduler; a work-stealing pool "makes no guarantees about the order in which submitted tasks are executed" at all. In the lab, 200 tasks submitted to a single-thread executor appended to a plain `ArrayList` in submission order, and never more than one ran at a time, in 20 of 20 repetitions [Lab: ExecutionOrderAndVisibilityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/ExecutionOrderAndVisibilityTest.java).

**Memory consistency.** Handing data to another thread through an executor is safe without `volatile` or locks, because the package guarantees two *happens-before* edges (the ordering rule of the Java Memory Model under which one thread's writes are visible to another's reads, [11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)): "Actions in a thread prior to the submission of a `Runnable` to an `Executor` *happen-before* its execution begins. Similarly for `Callables` submitted to an `ExecutorService`", and "Actions taken by the asynchronous computation represented by a `Future` *happen-before* actions subsequent to the retrieval of the result via `Future.get()` in another thread" [Doc: Java 25 API, java.util.concurrent, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility). So the request thread may fill a plain object, submit a task that reads it, and read the task's plain writes after `get()` returns. The guarantee is about the hand-off only: two tasks that run at the same time and share a mutable object still need their own synchronization ([12](12-concurrency-locks-atomics-collections.md)). In the lab, a plain field written before `submit` was always seen by the task, and the task's plain write was always seen after `get`, in 20 of 20 repetitions [Lab: ExecutionOrderAndVisibilityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/ExecutionOrderAndVisibilityTest.java); the guarantee itself is the specification's, which a passing test cannot prove.

### Code

The first example is the shape most service code needs: ask several suppliers for a quote at once, wait a bounded time for all of them, and report what came back. The approach: turn each supplier call into a `Callable`, hand them all to the timed `invokeAll` on a pool the caller owns, and classify each returned future by its state.

1. The constructor receives the `ExecutorService`; the class never creates or shuts down threads, so the application decides the pool's size and lifecycle in one place and a test can pass any pool.
2. Each `QuoteSource::fetch` becomes a `Callable<Quote>`, so its checked exceptions and its result travel through the future.
3. The timed `invokeAll` returns when every call has finished or the timeout has passed, and cancels the unfinished ones; its list is in source order, so index `i` is source `i`.
4. `Future.state()` sorts each future into a quote, a failure (with `exceptionNow()`) or a timeout (a cancelled future). Failures become part of the result instead of an unread exception inside a future.

```java
package dev.interview.concurrency.m13.s01;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

// Asks every source for a quote at the same time and waits at most `timeout` for all of them (M13 §1). The pool
// belongs to the caller: this class submits tasks and reads their futures, it never creates or stops threads.
public final class QuoteFetcher {

    private final ExecutorService pool;
    private final Duration timeout;

    public QuoteFetcher(ExecutorService pool, Duration timeout) {
        this.pool = pool;
        this.timeout = timeout;
    }

    public QuoteReport fetchAll(List<QuoteSource> sources) throws InterruptedException {
        List<Callable<Quote>> calls =
                sources.stream().<Callable<Quote>>map(source -> source::fetch).toList();
        // Timed invokeAll: returns when all are done or the time is up, and cancels the unfinished ones.
        List<Future<Quote>> futures = pool.invokeAll(calls, timeout.toNanos(), TimeUnit.NANOSECONDS);

        List<Quote> quotes = new ArrayList<>();
        Map<String, String> failures = new LinkedHashMap<>();
        List<String> timedOut = new ArrayList<>();
        for (int i = 0; i < futures.size(); i++) { // futures come back in the order of the tasks
            String source = sources.get(i).name();
            Future<Quote> future = futures.get(i);
            switch (future.state()) {
                case SUCCESS -> quotes.add(future.resultNow());
                case FAILED -> failures.put(source, String.valueOf(future.exceptionNow()));
                case CANCELLED -> timedOut.add(source);
                case RUNNING -> throw new IllegalStateException("invokeAll returned an unfinished future");
            }
        }
        return new QuoteReport(quotes, failures, timedOut);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s01/QuoteFetcher.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s01/QuoteFetcher.java)</sub>

`QuoteReport` is a record of the three lists ([QuoteReport.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s01/QuoteReport.java)). In the lab, three sources where the middle one throws `IOException` give the two quotes in source order and the failure `java.io.IOException: supplier down`; a source that blocks forever is reported as timed out, the call returns within a 5 s bound with a 200 ms timeout, and if the slow task had started, it was interrupted by the cancellation [Lab: QuoteFetcherTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/QuoteFetcherTest.java). The `RUNNING` branch never runs, because `invokeAll` returns only finished futures, but the `switch` must cover every constant of `Future.State`; failing loudly is the honest choice for "impossible". The per-call timeout is the pool's problem only if the suppliers honor interruption: [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation) and [Q13.23](#q13-23) build the same fan-out with `CompletableFuture`, per-call deadlines and fallbacks.

The second example is the thread factory every pool in this module uses. The approach: build the factory from `Thread.ofPlatform()`, so naming, the daemon flag and the handler are three builder calls rather than a class.

1. `name(pool + "-", 1)` numbers workers from 1, so a dump shows `orders-1`, `orders-2`, and so on.
2. `daemon(daemon)` sets the flag explicitly instead of inheriting it from whichever thread creates the worker.
3. `uncaughtExceptionHandler(handler)` gives every worker the same handler, so an exception from an `execute`d task reaches the application's logging instead of `System.err`.

```java
package dev.interview.concurrency.m13.s01;

import java.lang.Thread.UncaughtExceptionHandler;
import java.util.concurrent.ThreadFactory;

// Thread factories that name every worker after its pool (M13 §1). The name is the only field of a thread dump
// that says which pool a thread belongs to, so every pool gets one.
public final class PoolThreads {

    private PoolThreads() {}

    // Workers <pool>-1, <pool>-2, ...: platform threads with an explicit daemon flag (otherwise it is inherited from
    // whichever thread happens to create the worker) and a handler for exceptions that escape a task.
    public static ThreadFactory named(String pool, boolean daemon, UncaughtExceptionHandler handler) {
        return Thread.ofPlatform()
                .name(pool + "-", 1)
                .daemon(daemon)
                .uncaughtExceptionHandler(handler)
                .factory();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s01/PoolThreads.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s01/PoolThreads.java)</sub>

The third example shows the `execute` path end to end. The approach: give a one-thread pool a factory whose handler records what it receives, `execute` a task that throws, and check who reported it and which thread runs the next task.

1. The handler stores the thread name and the exception and counts down a latch, so the test waits for the report instead of sleeping.
2. `execute(FAILING)` runs the `Runnable` directly on the worker, so its exception escapes the worker's `run` and reaches the handler on `orders-1`.
3. The next task runs on `orders-2`: the pool replaced the worker the exception killed.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/SubmitVsExecuteTest.java
class SubmitVsExecuteTest {

    private static final IllegalStateException BOOM = new IllegalStateException("boom");

    private static final Runnable FAILING = () -> {
        throw BOOM;
    };

    @Test
    @DisplayName("M13 §1 · execute lets a task's exception reach the worker's UncaughtExceptionHandler")
    void executeReachesTheHandler() throws Exception {
        CountDownLatch reported = new CountDownLatch(1);
        AtomicReference<String> reportingThread = new AtomicReference<>();
        AtomicReference<Throwable> reportedError = new AtomicReference<>();
        UncaughtExceptionHandler handler = (thread, error) -> {
            reportingThread.set(thread.getName());
            reportedError.set(error);
            reported.countDown();
        };
        ExecutorService pool = Executors.newFixedThreadPool(1, PoolThreads.named("orders", true, handler));
        try {
            pool.execute(FAILING);

            assertThat(reported.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(reportingThread.get()).isEqualTo("orders-1");
            assertThat(reportedError.get()).isSameAs(BOOM);
            // The exception ended orders-1; the pool created orders-2 to replace it (§3).
            assertThat(pool.submit(() -> Thread.currentThread().getName()).get(10, TimeUnit.SECONDS))
                    .isEqualTo("orders-2");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }
}
```

The same file's `submitCapturesTheException` runs the same task through `submit`: the handler is never called and the next task runs on `orders-1` [Lab: SubmitVsExecuteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/SubmitVsExecuteTest.java). [Q13.02](#q13-02) turns the contrast into an Output question.

#### Legacy

Before Java 21 there is no thread builder, so code bases on Java 8 to 17 carry a small factory class. It does the same three things by hand; the `AtomicInteger` is needed because a pool may call `newThread` from several submitting threads at once.

```java
package dev.interview.concurrency.m13.s01;

import java.lang.Thread.UncaughtExceptionHandler;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

// The same factory as PoolThreads.named, written the way Java 8 to 17 code does it (M13 §1, Legacy).
public final class LegacyNamedThreadFactory implements ThreadFactory {

    private final String pool;
    private final boolean daemon;
    private final UncaughtExceptionHandler handler;
    private final AtomicInteger next = new AtomicInteger(1); // newThread may be called by several threads at once

    public LegacyNamedThreadFactory(String pool, boolean daemon, UncaughtExceptionHandler handler) {
        this.pool = pool;
        this.daemon = daemon;
        this.handler = handler;
    }

    @Override
    public Thread newThread(Runnable task) {
        Thread thread = new Thread(task, pool + "-" + next.getAndIncrement());
        thread.setDaemon(daemon); // a new Thread inherits the creating thread's daemon status and priority
        thread.setUncaughtExceptionHandler(handler);
        return thread;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s01/LegacyNamedThreadFactory.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s01/LegacyNamedThreadFactory.java)</sub>

In Spring code bases, `CustomizableThreadFactory` from `spring-context` is a ready-made `ThreadFactory` with a name prefix [Src: spring-context 7.0.10, CustomizableThreadFactory](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/CustomizableThreadFactory.java); on Java 21 and later the JDK builder does the same without a dependency.

### Failure modes and operations

- **Silent failures from unread futures.** A task given to `submit` whose `Future` nobody reads fails without a trace: the exception is stored, the worker carries on, no handler runs [Lab: SubmitVsExecuteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/SubmitVsExecuteTest.java). The visible symptom is work that did not happen (exports never e-mailed, a cache never refreshed) with clean logs. Either read every future (`get` with a timeout, or `state()` as `QuoteFetcher` does), or catch and log inside the task itself; [44](44-observability-logging-metrics-slos.md) covers making swallowed errors visible, and [Q06.13](06-java-exceptions-strings-io.md#q06-13) is the scheduled version of this incident.
- **Loud failures nobody collects.** With `execute` and the default factory, the stack trace goes to `System.err` from `pool-3-thread-7` [Src: JDK 25, java.lang.ThreadGroup](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadGroup.java), not to the logging framework, so log-based alerts never see it, and each failure costs a thread that the pool must recreate [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). A task that fails on every run turns the pool into a thread factory working at the task rate. Install a handler that logs, per pool through its factory or once with `Thread.setDefaultUncaughtExceptionHandler` ([06 §5](06-java-exceptions-strings-io.md#5-exceptions-at-boundaries-and-uncaught-exceptions)).
- **The factories' hidden limits under load.** A fixed or single-thread executor queues without limit, so a producer faster than the pool fills the heap and every queued task waits longer; a cached pool adds a thread for every task that finds no idle one, so blocking tasks under a spike end in native-thread exhaustion [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java) ([10 §9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means)). Both are configurations, not bugs: [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive) and [§4](#4-rejection-policies-unbounded-queues-and-back-pressure) show how to bound the queue and choose what happens when it is full, and [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure) how big to make the pool.
- **An executor per request, never shut down.** A fixed pool's threads "will exist until it is explicitly shutdown" [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java), and they are non-daemon threads, so a method that creates a pool on every call and forgets it leaks threads at the request rate and keeps a batch process from exiting ([11 §2](11-concurrency-threads-and-jmm.md#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). Create pools once per component, as long-lived objects, and stop them at shutdown ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)).
- **One shared executor for unrelated work.** If report rendering, outbound webhooks and cache refreshes share one pool, a slow webhook endpoint takes every thread and the cache stops refreshing: the work types are coupled through the pool. One pool per workload, named after it, is [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)'s rule and [§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)'s incident.
- **Cancelled is not stopped.** A timed `invokeAll` or `invokeAny` cancels unfinished tasks with `cancel(true)`, which only interrupts them [Src: JDK 25, java.util.concurrent.AbstractExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/AbstractExecutorService.java); a task blocked in a call that ignores interruption keeps its worker after the caller has moved on, so under a slow downstream the pool fills with abandoned work. Give the blocking call its own timeout (socket and HTTP client timeouts), so that it ends by itself ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)).
- **What to observe.** A `ThreadPoolExecutor` exposes `getPoolSize()`, `getActiveCount()`, `getQueue().size()`, `getCompletedTaskCount()` and `getLargestPoolSize()`; the counts are approximate ("Returns the approximate number of threads that are actively executing tasks") because they are read while the pool runs [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java), which is fine for gauges and wrong for control decisions. Publish them per pool, named like the threads, so a dashboard shows which pool is saturated; [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure) lists the metrics every pool needs and [44](44-observability-logging-metrics-slos.md) the metric names. In a thread dump, the pool's prefix groups its threads ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).
- **Deployment.** Pools belong to the application's lifecycle: created at startup, stopped when the application stops. Spring's executor classes, such as `ThreadPoolTaskExecutor`, extend `ExecutorConfigurationSupport`, which implements `DisposableBean`, so an executor *bean* is stopped when the context closes [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java) ([§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)); a pool that a component builds for itself with `Executors.newFixedThreadPool` is just a field, and nothing stops it unless the component does so in its own shutdown callback. How long a redeploy waits for running tasks is [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)'s subject.

> [!NOTE]
> **Version notes.** Java 5: `Executor`, `ExecutorService`, `Executors`, `Callable`, `Future` and `ThreadPoolExecutor` arrive with `java.util.concurrent` (`@since 1.5`) [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). · Java 8: `Executors.newWorkStealingPool` (`@since 1.8`) [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). · Java 19: `ExecutorService` extends `AutoCloseable` and gains `close()` (`@since 19`), and `Future` gains `state()`, `resultNow()` and `exceptionNow()` (`@since 19`) [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java) [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java); the Java 17 `ExecutorService` has `Executor` as its only superinterface [Doc: Java 17 API, ExecutorService](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/ExecutorService.html), so try-with-resources on an executor needs 19 or later. · Java 21: `Executors.newThreadPerTaskExecutor`, `Executors.newVirtualThreadPerTaskExecutor`, `Thread.ofPlatform()` and `Thread.Builder` (`@since 21`) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java), final with virtual threads [Final since Java 21, JEP 444] [Doc: JEP 444](https://openjdk.org/jeps/444). · Java 25 (default): everything in this section; code on Java 8 to 17 uses a hand-written `ThreadFactory` (Legacy above) and `get()` with `ExecutionException` instead of `state()`.

### Best practices and anti-patterns

- **Submit tasks to an executor instead of starting threads for application work**, because the executor bounds the threads, reuses them, returns results through futures and stops them all in one call, which `new Thread(...).start()` per task cannot do.
- **Inject the `ExecutorService` into the class that submits work, and create pools in one place**, because the creator owns the size and the lifecycle; a class that builds its own pool in a method hides a thread count and a shutdown obligation from everyone else (`QuoteFetcher` above).
- **Create a pool once per workload and keep it for the application's life**, because creating one per request leaks non-daemon threads and pays thread start-up on every call.
- **Name every pool's threads through a `ThreadFactory`**, because the name is the only link from a thread in a dump, a log line or a profile back to the pool and the code that owns it.
- **Give every pool an `UncaughtExceptionHandler` that logs**, because tasks run with `execute`, and the workers themselves, otherwise report failures only on `System.err`.
- **Read every `Future` you create, or do not create one**: use `execute` for fire-and-forget work that logs its own failures, and `submit` only when someone will call `get`, `state()` or `exceptionNow()`, because an unread future swallows the exception.
- **Bound every wait: `get(timeout, unit)` and timed `invokeAll` rather than the untimed forms on request paths**, because an untimed `get` turns a stuck task into a stuck caller.
- **Prefer an explicit `ThreadPoolExecutor` to `newFixedThreadPool` and `newCachedThreadPool` for work that arrives from outside**, because the factories choose an unbounded queue or an unbounded thread count for you ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive), [Q13.03](#q13-03)).
- **Anti-pattern: passing the common pool or "any executor" to blocking work**, because blocking calls hold threads that other, unrelated work expects to find free ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool), [§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)).
- **Security:** never let request input decide how many tasks or threads are created (a "parallelism" parameter, one task per item of an unbounded list), and never put request work on a pool with an unbounded queue or an unbounded thread count, because a client that controls the count can exhaust memory or native threads for every user of the service; cap the fan-out and bound the pool ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).
- **Security:** keep personal data out of thread names (a user's e-mail as a suffix, a tenant name), because thread names are copied into every log line, dump and error report, where retention and access rules for personal data no longer apply.

### Misconceptions and traps

- **"`submit` and `execute` behave the same apart from the return value."** Correction: `submit` wraps the task in a `FutureTask` that catches every exception and stores it in the future, so the worker survives and no handler runs; `execute` lets the exception kill the worker and reach its `UncaughtExceptionHandler` [Lab: SubmitVsExecuteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/SubmitVsExecuteTest.java) [Src: JDK 25, java.util.concurrent.AbstractExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/AbstractExecutorService.java). Why it exists: both run the task on a pool thread, and on the success path the only visible difference is the `Future`.
- **"`Executors.newFixedThreadPool` is bounded."** Correction: its thread count is fixed, but its `LinkedBlockingQueue` has capacity `Integer.MAX_VALUE`, so the amount of queued work is limited only by memory [Lab: ExecutorsFactoriesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/ExecutorsFactoriesTest.java). Why it exists: "fixed" and "pool" both suggest a limit, and the queue is not in the method's signature.
- **"An executor runs tasks in submission order."** Correction: only a single-thread executor guarantees sequential execution in submission order [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java); a pool with several threads starts queued tasks in order but runs them concurrently, and a work-stealing pool promises no order at all. Why it exists: the queue inside a `ThreadPoolExecutor` is FIFO, and small tests with fast tasks often finish in submission order by luck.
- **"A `Future` is a callback."** Correction: a `Future` is a handle that is polled or blocked on; nothing runs when the task completes unless a thread is waiting in `get` [Doc: Java 25 API, Future](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Future.html). Callbacks on completion are `CompletableFuture`'s ([§8](#8-completablefuture-building-and-composing-asynchronous-results)). Why it exists: in JavaScript and in many other languages the word "future" or "promise" names an object you attach callbacks to, and `CompletableFuture` implements `Future`, so the two are easily merged.
- **"`newSingleThreadExecutor()` is the same as `newFixedThreadPool(1)`."** Correction: the single-thread executor is wrapped so that it cannot be cast to `ThreadPoolExecutor` and given more threads, and its wrapper shuts the pool down when it becomes unreachable; `newFixedThreadPool(1)` can be reconfigured by any code that holds it [Lab: ExecutorsFactoriesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/ExecutorsFactoriesTest.java) [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). Why it exists: the Javadoc itself calls them "otherwise equivalent", and their behavior is the same until someone tries to resize the pool.
- **"`invokeAny` stops the other tasks."** Correction: it calls `cancel(true)` on them, which interrupts running tasks and prevents unstarted ones from running; a task that ignores interruption keeps running and keeps its thread [Lab: BulkExecutionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/BulkExecutionTest.java) [Doc: Java 25 API, Future](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Future.html). Why it exists: "cancelled" sounds final, and `isCancelled()` does return `true` at once, whatever the task is still doing ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)).

Drilled in [Q13.01](#q13-01), [Q13.02](#q13-02) and [Q13.03](#q13-03).

## 2. `ExecutorService` lifecycle: shutdown, cancellation and the states of a `Future`
### The problem it solves

The export service from [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) now submits its renders to a fixed pool of eight threads. Two new problems appear on the first day. The nightly batch job that reuses the same component prints "done" and then never exits: the operations team finds the process still alive in the morning, holding a database connection, with eight idle threads called `pool-1-thread-1` to `pool-1-thread-8` in its thread dump. And on the application server, every redeploy of the service leaves the previous version's eight threads behind, so after a week of deploys the process carries dozens of idle workers from versions nobody runs any more. In both cases the pool was created and never stopped. A pool's workers are ordinary non-daemon threads, and the JVM waits for every non-daemon thread before it exits ([11 §2](11-concurrency-threads-and-jmm.md#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)).

Stopping a pool raises the questions this section answers. What happens to the tasks still in the queue, and to the ones that are running? How long should shutdown wait, and what happens when a task refuses to stop? And on the other side of the `Future`: what does cancelling one task do to the thread running it, and how does the caller tell a task that succeeded from one that failed, was cancelled, or has not run yet? The answers are the lifecycle of an `ExecutorService` (`shutdown`, `shutdownNow`, `awaitTermination`, `close`), cancellation through `Future.cancel`, and the states a `Future` reports.

### Mental model

Go back to the kitchen of [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads). At closing time there are two ways to close. The polite one is to lock the front door: no new orders are taken, but every ticket already on the rail is cooked and served, and the kitchen is empty when the last cook leaves (`shutdown`). The urgent one is to lock the door, take every ticket off the rail and hand the pile to the manager, and shout to the cooks to stop (`shutdownNow`). Shouting works only on cooks who listen: a cook who has decided to finish the dish finishes it ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)). Neither way waits for anything; the manager who wants to know when the kitchen is empty stands at the door with a watch (`awaitTermination`), and `close` is a manager who locks the door and waits as long as it takes.

A `Future` is the order stub. Tearing it up (`cancel`) means the kitchen should not cook that order if it has not started; if a cook is already on it, `cancel(true)` also shouts at that cook. Either way the stub says "cancelled" at once, whatever the cook is still doing. The stub has four readings: still open, served, burnt, or cancelled.

```mermaid
stateDiagram-v2
    direction LR
    [*] --> RUNNING
    RUNNING --> SHUTDOWN: shutdown()
    RUNNING --> STOP: shutdownNow()
    SHUTDOWN --> STOP: shutdownNow()
    SHUTDOWN --> TIDYING: queue and pool empty
    STOP --> TIDYING: pool empty
    TIDYING --> TERMINATED: terminated() hook done
```

```mermaid
stateDiagram-v2
    direction LR
    [*] --> RUNNING: submit (queued or running)
    RUNNING --> SUCCESS: task returns
    RUNNING --> FAILED: task throws
    RUNNING --> CANCELLED: cancel(...) before completion
```

What to notice: the pool's run state only moves forward, so a pool that has been shut down can never accept work again; there are two roads to `TERMINATED`, and on both of them the pool must first have no threads, which is why one task that never ends keeps a pool from terminating. In the `Future` diagram, `RUNNING` is the only state that is not final, and it covers "queued" as well as "running": the state machine does not distinguish a task that has not started from one that is halfway through.

### How it actually works

**The run states.** A `ThreadPoolExecutor` packs its run state and its worker count into one `AtomicInteger`, `ctl`. The source lists the five run states and their transitions: `RUNNING` ("Accept new tasks and process queued tasks"), `SHUTDOWN` ("Don't accept new tasks, but process queued tasks"), `STOP` ("Don't accept new tasks, don't process queued tasks, and interrupt in-progress tasks"), `TIDYING` ("All tasks have terminated, workerCount is zero", the thread that moves the pool there runs the `terminated()` hook) and `TERMINATED` ("terminated() has completed"); "the runState monotonically increases over time, but need not hit each state" [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). The public view is coarser: `isShutdown()` is true from `SHUTDOWN` on, `isTerminated()` only at `TERMINATED`, and `ThreadPoolExecutor.isTerminating()` in between, a method whose Javadoc says that `true` long after shutdown "may indicate that submitted tasks have ignored or suppressed interruption". `toString()` prints `Running`, `Shutting down` or `Terminated` with the pool size and active count; in the lab the same pool reads `[Running, pool size = 1, active threads = 1`, then `[Shutting down, pool size = 1`, then `[Terminated, pool size = 0`, and a second `shutdown()` on the terminated pool changes nothing [Lab: ShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/ShutdownTest.java). The `terminated()` hook is a protected method that does nothing by default; a subclass can override it to release resources once the last worker has gone, and in the lab it runs after the last task and before `awaitTermination` returns [Lab: ShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/ShutdownTest.java).

**`shutdown`: stop taking work, finish the queue.** `shutdown()` "initiates an orderly shutdown in which previously submitted tasks are executed, but no new tasks will be accepted", and "does not wait for previously submitted tasks to complete execution" [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html). In `ThreadPoolExecutor` it moves the state to `SHUTDOWN` and interrupts only the *idle* workers, those blocked waiting for the next task, so they notice the new state and exit "promptly, not waiting for a straggler task to finish"; a worker running a task holds its own lock and is not interrupted [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Workers keep taking tasks from the queue in `SHUTDOWN` and exit when it is empty. In the lab, with one task running and one queued, `shutdown()` leaves `isShutdown()` true and `isTerminated()` false; a new `submit` throws `RejectedExecutionException` whose message contains `Shutting down`; the running task is not interrupted, and once it is released the queued task still runs and the pool terminates [Lab: ShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/ShutdownTest.java).

The rejection goes through the pool's `RejectedExecutionHandler`: `execute` calls it for any task that arrives when the pool is not `RUNNING` [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). The default `AbortPolicy` throws, which is the loud outcome; a pool configured with `CallerRunsPolicy` behaves differently after shutdown, because that policy runs the task on the caller only "unless the executor has been shut down, in which case the task is discarded", silently. The policies themselves are [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)'s.

**`shutdownNow`: interrupt, drain and hand back.** `shutdownNow()` "attempts to stop all actively executing tasks, halts the processing of waiting tasks, and returns a list of the tasks that were awaiting execution", with "no guarantees beyond best-effort attempts": "typical implementations will cancel via `Thread#interrupt`, so any task that fails to respond to interrupts may never terminate" [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html). `ThreadPoolExecutor` moves to `STOP`, interrupts every started worker, and drains the queue into a new list [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). The list holds whatever was in the queue, and for submitted tasks that is the `FutureTask` objects `submit` returned ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)). Nothing completes those futures: they were never run and never cancelled, so they stay `RUNNING` forever, and a thread blocked in an untimed `get()` on one of them never wakes up. In the lab, `shutdownNow()` with one task running and two queued interrupts the running task and returns a list of two elements that are the very `Future` objects of the queued tasks, in queue order; afterwards the pool terminates, but the first drained future reports `isDone()` false and `state()` `RUNNING`, and `get(100 ms)` throws `TimeoutException` [Lab: ShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/ShutdownTest.java). Whoever calls `shutdownNow` therefore owns that list: run the tasks elsewhere, persist them, or at least cancel their futures so that waiters get an answer.

**`awaitTermination`: the only method that waits.** `awaitTermination(timeout, unit)` "blocks until all tasks have completed execution after a shutdown request, or the timeout occurs, or the current thread is interrupted, whichever happens first", and returns `false` if the time ran out [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html). Called without a prior `shutdown`, it simply waits out its timeout, because `isTerminated` "is never `true` unless either `shutdown` or `shutdownNow` was called first". The boolean is the result: ignoring it means not knowing whether the pool stopped. In the lab, a task that catches `InterruptedException` and goes back to waiting survives `shutdownNow()`: `awaitTermination(200 ms)` returns `false`, `isTerminating()` is true and `isTerminated()` false, and the pool terminates only once the task is released [Lab: ShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/ShutdownTest.java).

**The two-phase idiom.** The `ExecutorService` Javadoc gives the standard way to combine the three methods: `shutdown()`, wait a while with `awaitTermination`; if the pool has not terminated, `shutdownNow()` and wait a while again; and if the waiting thread is itself interrupted, call `shutdownNow()` and "preserve interrupt status" with `Thread.currentThread().interrupt()` [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html). The first phase gives well-behaved tasks a grace period to finish; the second stops the rest; the interrupt branch makes sure that a shutdown which is itself being cancelled does not keep waiting. The Code below is that idiom with the drained futures cancelled and a result instead of a line on `System.err`.

**`close()`: shutdown and wait, as a resource.** Since Java 19, `ExecutorService` extends `AutoCloseable`. Its default `close()` "initiates an orderly shutdown in which previously submitted tasks are executed, but no new tasks will be accepted" and "waits until all tasks have completed execution and the executor has terminated"; "if interrupted while waiting, this method stops all executing tasks as if by invoking `shutdownNow()`. It then continues to wait until all actively executing tasks have completed. Tasks that were awaiting execution are not executed. The interrupt status will be re-asserted before this method returns" [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html). The implementation is a loop: if the pool is not terminated, `shutdown()`, then `awaitTermination(1, DAYS)` until it returns `true`, calling `shutdownNow()` once on the first interrupt [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java). So `close()` has no timeout at all: it is the right tool when the work is finite and must finish (a batch step, a test, a request that fans out and joins), and the wrong one for an application's shutdown, which needs a bound. In the lab, a `try`-with-resources block over a fixed pool returns only after the running and the queued task have both completed, with the pool terminated and nothing interrupted; a thread interrupted while inside `close()` makes the running task see the interrupt, the queued task never runs, and `close()` returns with the caller's interrupt flag set [Lab: CloseTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/CloseTest.java).

One case follows directly from that loop: a task that calls `close()` on its own pool waits for the pool to terminate, which needs that very task to end, so it waits for itself. In the lab's child JVM, `close()` called from a task of a one-thread pool had not returned after a 1 s bound, the pool was shut down but not terminated, and after an outside `shutdownNow()` it still had not returned after another 1 s bound, because `close()` answers the interrupt by calling `shutdownNow()` and waiting again [Lab: CloseTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/CloseTest.java) (child main `SelfClosingPoolProbe`). The JVM could exit only because the pool's threads were daemons. `ForkJoinPool` overrides `close()` and documents one exception, the common pool, for which `close()` "has no effect on execution, and does not wait" [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java) ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)).

**The JVM and a pool that is never stopped.** Idle workers of a fixed pool wait in the queue's `take()` forever, because a fixed pool has no keep-alive for its core threads ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)), and the default thread factory makes them non-daemon ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)). In the lab, a child JVM whose `main` runs one task on `pool-1-thread-1` and returns without shutting the pool down is still running after a 1 s bound; when a daemon helper thread reads a line from the child's standard input and calls `shutdown()`, the JVM exits with status 0 [Lab: LingeringPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/LingeringPoolTest.java) (child main `LingeringPoolProbe`). The helper thread did not keep the JVM alive itself because it was a daemon, and that is the tempting shortcut: a pool of daemon threads never blocks exit. It also never finishes anything at exit: in the same probe with a daemon thread factory, the JVM exits as soon as `main` returns, and the task still running prints nothing [Lab: LingeringPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/LingeringPoolTest.java). Daemon status fits threads whose work may be lost (a metrics flusher that can skip its last flush), not pools that run business work.

**`Future.cancel` on a `FutureTask`.** `cancel(mayInterruptIfRunning)` "attempts to cancel execution of this task": it "has no effect if the task is already completed or cancelled"; "if this task has not started when `cancel` is called, this task should never run"; if it has started, the flag "determines whether the thread executing this task (when known by the implementation) is interrupted in an attempt to stop the task" [Doc: Java 25 API, Future](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Future.html). `FutureTask` implements it with one compare-and-set on its `state` field: only a task still in `NEW` can be cancelled; the state goes straight to a cancelled value, the runner thread (if there is one) is interrupted when the flag is true, and every thread waiting in `get()` is released [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java). Three consequences follow from that code, each checked in the lab [Lab: FutureCancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/FutureCancellationTest.java):
- **Not started yet:** `FutureTask.run()` begins with `if (state != NEW ...) return`, so a cancelled task that a worker later takes off the queue is skipped. In the lab, a queued task cancelled with `cancel(false)` never runs, and its future is `isCancelled()`, `isDone()`, `CANCELLED`, with `get()` throwing `CancellationException`.
- **Running, `cancel(true)`:** the runner is interrupted, and the task stops only if it responds ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)). The worker clears the interrupt before its next task (`runWorker` interrupts a worker only while the pool is stopping, and otherwise clears the flag [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java)); in the lab, the next task on the same one-thread pool sees `isInterrupted()` false.
- **Running, the task ignores the interrupt, or `cancel(false)`:** the `Future` reports cancelled at once, while the task runs on and holds its thread; when it finishes, its `set(result)` fails the compare-and-set and the result is thrown away. In the lab, after `cancel(true)` on a task that swallows `InterruptedException`, `isCancelled()` and `isDone()` are true and `state()` is `CANCELLED` while the task has not finished, `resultNow()` throws `IllegalStateException("Task was cancelled")`, and once the task returns, `get()` still throws `CancellationException`. With `cancel(false)` the task is never interrupted and runs to the end, and its value is discarded the same way.

`cancel` returns `false` when the task had already completed, and changes nothing: in the lab, the future of a finished task keeps its result [Lab: FutureCancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/FutureCancellationTest.java). The Javadoc adds that the return value "does not necessarily indicate whether the task is now cancelled; use `isCancelled`" [Doc: Java 25 API, Future](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Future.html). So `cancel` answers "will anyone wait for this result?" (no), never "has the work stopped?". [Q11.10](11-concurrency-threads-and-jmm.md#q11-10) is the incident where a task that swallows interruption makes a Cancel button useless; [Q13.05](#q13-05) asks for the exact readings.

**The states of a `Future`.** `Future.State` (Java 19) has four constants: `RUNNING` ("The task has not completed"), `SUCCESS`, `FAILED` and `CANCELLED` [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java). `FutureTask` keeps seven internal values (`NEW`, `COMPLETING`, `NORMAL`, `EXCEPTIONAL`, `CANCELLED`, `INTERRUPTING`, `INTERRUPTED`) and maps them: `NEW` to `RUNNING`, `NORMAL` to `SUCCESS`, `EXCEPTIONAL` to `FAILED`, the three cancellation values to `CANCELLED`, and it spins through the brief `COMPLETING` value so that `state()` never reports a half-written result [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java). `isDone()` is true for all three final states ("Completion may be due to normal termination, an exception, or cancellation -- in all of these cases, this method will return `true`" [Doc: Java 25 API, Future](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Future.html)), so it never means "succeeded". `resultNow()` and `exceptionNow()` read a final state without waiting and without checked exceptions, and throw `IllegalStateException` for every other state. In the lab, a running task and a queued one both report `RUNNING`, and `resultNow()` on the queued one throws `IllegalStateException("Task has not completed")`; a successful task gives its value through `resultNow()` while `exceptionNow()` throws `"Task completed with a result"`; a failed one gives its exception through `exceptionNow()` while `resultNow()` throws `"Task completed with exception"`; a cancelled one throws `"Task was cancelled"` from both; and `isDone()` is true for success, failure and cancellation alike [Lab: FutureStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/FutureStatesTest.java).

**`FutureTask`: the adapter `submit` builds.** `FutureTask` "can be used to wrap a `Callable` or `Runnable` object", and "because `FutureTask` implements `Runnable`, a `FutureTask` can be submitted to an `Executor` for execution" [Doc: Java 25 API, FutureTask](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/FutureTask.html). It is the object `AbstractExecutorService.newTaskFor` creates for every `submit` ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)), so it is also what `shutdownNow` returns and what a custom pool's `beforeExecute` receives. Its `run()` executes the callable at most once: in the lab, a `FutureTask` run twice calls its callable once, and the `Future` returned by a `ThreadPoolExecutor`'s `submit` is a `FutureTask` [Lab: FutureStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/FutureStatesTest.java). Spring's executor beans are stopped by the container when the context closes ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)), and by default their `shutdown()` calls `shutdownNow()` on the JDK pool and cancels every task it returns, without waiting, unless `waitForTasksToCompleteOnShutdown` or an await-termination period is configured [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java); Boot's properties for that are [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)'s.

### Code

The example is the shutdown method an application calls when it stops, for every pool it owns. The approach: follow the two-phase idiom of the `ExecutorService` Javadoc, cancel the futures of the tasks that never started, and return what happened instead of printing it.

1. `shutdown()` stops new submissions; `awaitTermination(grace)` gives running and queued tasks time to finish. If they do, the report says so and nothing was interrupted.
2. Otherwise `shutdownNow()` interrupts the running tasks and drains the queue. Every drained task that is a `Future` (every `submit`ted one) is cancelled, so a thread waiting in `get()` gets a `CancellationException` instead of waiting forever.
3. A second, shorter `awaitTermination` tells whether the interrupt worked; `false` means some task ignores interruption, which the caller should log with the pool's name.
4. If the thread calling this method is interrupted, the application is being stopped harder: stop the pool at once, re-assert the interrupt for the caller, and return.

```java
package dev.interview.concurrency.m13.s02;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

// The two-phase shutdown of the ExecutorService Javadoc (M13 §2), with two additions: the tasks shutdownNow returns
// are cancelled, because their futures would otherwise never complete, and the caller learns what happened instead
// of reading a line on System.err.
public final class PoolShutdown {

    private PoolShutdown() {}

    public static ShutdownReport shutdownGracefully(ExecutorService pool, Duration grace, Duration afterInterrupt) {
        pool.shutdown(); // phase 1: no new tasks; running and queued tasks go on
        try {
            if (pool.awaitTermination(grace.toNanos(), TimeUnit.NANOSECONDS)) {
                return new ShutdownReport(true, false, List.of());
            }
            List<Runnable> neverStarted = stopNow(pool); // phase 2: interrupt running tasks, drain the queue
            boolean terminated = pool.awaitTermination(afterInterrupt.toNanos(), TimeUnit.NANOSECONDS);
            return new ShutdownReport(terminated, true, neverStarted);
        } catch (InterruptedException e) {
            List<Runnable> neverStarted = stopNow(pool); // the caller is being stopped too: do not keep waiting
            Thread.currentThread().interrupt(); // re-assert, so the caller's own code sees it
            return new ShutdownReport(pool.isTerminated(), true, neverStarted);
        }
    }

    private static List<Runnable> stopNow(ExecutorService pool) {
        List<Runnable> neverStarted = pool.shutdownNow();
        for (Runnable task : neverStarted) {
            if (task instanceof Future<?> future) { // a submitted task is a FutureTask: complete its Future
                future.cancel(false);
            }
        }
        return neverStarted;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s02/PoolShutdown.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s02/PoolShutdown.java)</sub>

`ShutdownReport` is a record of `terminated`, `forced` and the `neverStarted` list ([ShutdownReport.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s02/ShutdownReport.java)). In the lab, a pool whose task finishes within the grace period reports `terminated` and not `forced`; a pool with a task blocked interruptibly and one queued reports `forced` and `terminated`, the running task was interrupted, and the queued task's future is the single `neverStarted` element, cancelled, with `get()` throwing `CancellationException`; a task that swallows interruption makes the report say `terminated = false`; and an interrupted caller returns at once with `forced` true and its interrupt flag set [Lab: PoolShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/PoolShutdownTest.java). The two durations add up to the longest time a shutdown can take, so they must fit inside the platform's own limit: a Kubernetes pod is "granted a term to terminate gracefully, which defaults to 30 seconds", after which the remaining processes get `KILL` [Doc: Kubernetes, Pod lifecycle](https://kubernetes.io/docs/concepts/workloads/pods/pod-lifecycle/) ([49](49-containers-kubernetes-and-aws.md)), and a pool that waits longer is killed mid-task anyway. The returned list is where a durable system saves the work it did not do (re-queue it in the broker, mark the job as not started), which is what [Ex13.3](#ex13-3) asks for.

The second example is the cancellation reading an interviewer asks about most, from the lab: cancel a task that ignores interruption, and compare what the `Future` says with what the task does.

1. The task swallows `InterruptedException` and goes back to waiting, so `cancel(true)` interrupts it without stopping it.
2. Right after `cancel(true)`, the `Future` already reports `isCancelled()`, `isDone()` and `CANCELLED`, and `resultNow()` refuses with "Task was cancelled".
3. The task is still running on the pool's only thread; when it is released it finishes, and its result is discarded: `get()` still throws `CancellationException`.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/FutureCancellationTest.java
@Test
@DisplayName(
        "M13 §2 · a task that ignores interruption keeps running after cancel(true) while the Future already reports cancelled")
void cancelledIsNotStopped() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
    try {
        StubbornTask stubborn = new StubbornTask();
        Future<String> future = pool.submit(stubborn);
        stubborn.awaitStarted();

        assertThat(future.cancel(true)).isTrue();
        stubborn.awaitInterrupted();

        assertThat(future.isCancelled()).isTrue();
        assertThat(future.isDone()).isTrue();
        assertThat(future.state()).isEqualTo(Future.State.CANCELLED);
        assertThat(stubborn.hasFinished()).isFalse(); // still running, and still holding the pool's only thread
        assertThatThrownBy(future::resultNow)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Task was cancelled");
        stubborn.release();
        stubborn.awaitFinished(); // it returned "finished anyway"; the Future discards it
        assertThatThrownBy(future::get).isInstanceOf(CancellationException.class);
    } finally {
        Pools.shutdownAndAwait(pool);
    }
}
```

`StubbornTask` is a test-side `Callable` that records each interrupt and waits again ([StubbornTask.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/StubbornTask.java)); it stands for any code that catches `InterruptedException` and carries on, or that blocks in a call which ignores interrupts, such as a socket read without a timeout ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)).

#### Legacy

On Java 8 to 17 there is no `close()`, no `state()` and no `resultNow()`. Finite work that today sits in a `try`-with-resources block is written with the two-phase idiom in a `finally`, and a future is classified with `isCancelled()` and a `get()` that throws:

```java
// Java 8 to 17: what try (ExecutorService pool = ...) { ... } and future.state() do on 19 and later
ExecutorService pool = Executors.newFixedThreadPool(4);
try {
    Future<Report> future = pool.submit(task);
    try {
        Report report = future.get(30, TimeUnit.SECONDS); // SUCCESS
    } catch (ExecutionException e) {
        log.warn("report failed", e.getCause()); // FAILED: the task's own exception is the cause
    } catch (CancellationException e) {
        // CANCELLED
    }
} finally {
    pool.shutdown();
    if (!pool.awaitTermination(30, TimeUnit.SECONDS)) {
        pool.shutdownNow();
    }
}
```
<sub>Illustrative partial: `task`, `Report` and `log` stand for application code; the shutdown part is the [`PoolShutdown`](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s02/PoolShutdown.java) logic without the report.</sub>

Before Java 11, `ThreadPoolExecutor` also had a `finalize()` method that shut the pool down; in JDK 25 it is empty and deprecated for removal, and the source notes that "previous versions of this class had a finalize method that shut down this executor, but in this version, finalize does nothing" [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Code that relied on garbage collection to stop forgotten pools never had a guarantee that it would happen, and on 11 and later it does not happen at all (the single-thread executor's `Cleaner` of [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) is the only remaining backstop, and only for that factory).

### Failure modes and operations

- **The process does not exit.** A batch job, a CLI tool or a test JVM that "finishes" but never ends almost always has a live non-daemon pool: its `main` returned while idle workers wait in `take()` [Lab: LingeringPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/LingeringPoolTest.java). A thread dump shows the workers `WAITING (parking)` in `LinkedBlockingQueue.take` under `ThreadPoolExecutor.getTask`, which waits with an untimed `take()` when the worker is not allowed to time out [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java) ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), and their names say which pool, if the pool was named ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)). Fix: shut the pool down in a `finally` or use `try`-with-resources, not `System.exit`, which skips the work still queued.
- **Shutdown that never completes.** `shutdownNow()` interrupts, and a task that swallows the interrupt or blocks in a call that ignores it keeps the pool alive; `awaitTermination` returns `false` and `isTerminating()` stays true [Lab: ShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/ShutdownTest.java). The symptom in production is a deploy that waits the whole grace period on every stop and then has the process killed. Log the pool name and the dump of its threads when the second `awaitTermination` fails, then fix the task: restore the interrupt flag, and give every blocking call its own timeout ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)).
- **Unbounded waits on the way down.** `awaitTermination` with a huge timeout, or `close()`, on an application's shutdown path turns one stuck task into a stuck shutdown; a `close()` inside a task of the same pool never returns at all [Lab: CloseTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/CloseTest.java). Bound every wait, check its boolean, and keep `close()` for finite work owned by the calling thread.
- **Losing the list `shutdownNow` returns.** The drained tasks are the work that was accepted and never done, and their futures never complete [Lab: ShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/ShutdownTest.java). Ignoring the list loses that work without a trace and leaves any thread waiting in an untimed `get()` blocked forever. Cancel the futures, and re-queue or record the tasks.
- **Work lost at exit with daemon pools.** A daemon thread factory makes exit fast by dropping whatever is running or queued when the last non-daemon thread ends [Lab: LingeringPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/LingeringPoolTest.java) ([11 §2](11-concurrency-threads-and-jmm.md#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities)). Use daemon threads only for work that may be lost.
- **"Cancelled" work still holding threads.** A request that times out and cancels its future frees the caller, not the worker: the task runs on if it ignores the interrupt, and under a slow downstream the pool fills with work whose results nobody will read [Lab: FutureCancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/FutureCancellationTest.java). The pool metric that shows it is an active count at the maximum while the callers' own timeouts fire ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure), [§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)).
- **What to observe at shutdown.** Log, per pool, how long the first phase took, whether `shutdownNow` was needed and how many tasks it returned (the `ShutdownReport` fields); a pool that needs `shutdownNow` on every deploy has a task that ignores interruption or a grace period shorter than its tasks. After a redeploy, the live thread count should return to its previous level: threads whose names belong to the old deployment are the leak of the Production scenario below.

> [!IMPORTANT]
> **Production scenario: every redeploy adds 32 threads until the app server dies.** *As the interviewer frames it:* "Our services run as WAR files on a shared Tomcat. After each redeploy of the billing service the JVM's live thread count goes up by 32 and never comes back down; after about forty redeploys in a month the server fails with `OutOfMemoryError: unable to create native thread` and takes six other applications with it. A restart fixes it until the next month. What is happening, and what do you change?"
> **Reasoning.** A thread count that steps up by the same amount on every redeploy and never falls is a pool created by the application and never stopped, not a load problem. Confirm it with a thread dump ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)): groups of 32 idle workers `WAITING (parking)` in `ThreadPoolExecutor.getTask`, and with the default thread factory their names climb (`pool-1-thread-*`, `pool-2-thread-*`, ...), because the factory's pool counter is a static field of a JDK class and is shared by every deployment in the JVM [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). The code is usually a field like `private final ExecutorService pool = Executors.newFixedThreadPool(32)` in a singleton or a servlet listener, with no code that stops it. Every redeploy creates a new class loader and a new pool; the old pool's workers are non-daemon threads that wait forever, and each of them keeps the old deployment's classes reachable through its task objects and its context class loader, so the old loader can never be unloaded ([08 §5](08-jvm-memory-and-class-loading.md#5-class-loaders-delegation-identity-custom-loaders-and-leaks)): a heap dump shows one web-application class loader per redeploy ([10 §8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)), and metaspace grows along with the thread count. The failure comes when the process cannot create another native thread ([10 §9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means)). Fix: give the pool an owner with a lifecycle and stop it there: in Spring, declare the executor as a bean (`ThreadPoolTaskExecutor`, which the context shuts down on close [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java)) or stop it in a `@PreDestroy` method; in plain servlet code, in `ServletContextListener.contextDestroyed`; in both cases with the bounded two-phase shutdown above [Lab: PoolShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/PoolShutdownTest.java), and with a named thread factory so the next dump says whose threads they are. Prevention: a live-thread-count metric per pool prefix with an alert when it grows across deploys, and a redeploy test that asserts no thread of the old deployment's pools is alive after undeploy.

> [!NOTE]
> **Version notes.** Java 5: `shutdown`, `shutdownNow`, `awaitTermination`, `Future.cancel` and `FutureTask` (`@since 1.5`) [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java). · Java 11: `ThreadPoolExecutor.finalize()` no longer shuts the pool down ("Before JDK 11, finalize() had a non-empty method body") [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). · Java 19: `ExecutorService.close()` and `AutoCloseable`, `Future.state()`, `Future.State`, `resultNow()` and `exceptionNow()` (`@since 19`) [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java), so the first LTS with them is 21. · Java 25 (default): everything in this section; on 8 to 17 the Legacy block above replaces `close()` and `state()`.

### Best practices and anti-patterns

- **Give every pool an owner that stops it**: a component with a shutdown callback, a Spring bean, or a `try`-with-resources block, because a pool nobody stops keeps the JVM alive and, in a container, outlives its deployment.
- **Stop application pools with the bounded two-phase shutdown** (`shutdown`, `awaitTermination`, `shutdownNow`, `awaitTermination`, re-assert the interrupt), because it lets well-behaved tasks finish and still bounds how long a stop can take.
- **Fit the shutdown bounds inside the platform's grace period**, because the orchestrator kills the process when its own limit expires, whatever the pool is doing.
- **Check the boolean of every `awaitTermination` and log the pool name when it is `false`**, because a pool that does not terminate means a task that ignores interruption, which is a bug to find, not a delay to wait out.
- **Handle the list `shutdownNow` returns: cancel the futures and re-queue or record the tasks**, because it is accepted work that will otherwise vanish, and its futures never complete on their own.
- **Use `close()` for finite work owned by the calling thread** (a fan-out inside a request, a batch step, a test), and never from a task of the same pool, because it waits without a bound.
- **Make tasks cancellable: respond to interruption and put timeouts on blocking calls**, because `shutdownNow`, `cancel(true)` and timed `invokeAll` all rely on interruption and nothing else ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)).
- **Classify a finished future with `state()`, not with `isDone()`**, because `isDone()` is true for failures and cancellations too.
- **Anti-pattern: daemon threads as the fix for a process that will not exit**, because they make the JVM drop running and queued work at exit instead of finishing it.
- **Anti-pattern: `System.exit` to end a program whose pools are still running**, because it skips the queued work and hides the missing shutdown.
- **Security:** when a pool stops, tasks that hold credentials, open transactions or partially written files are interrupted mid-way; make them clean up in `finally` (close connections, delete temporary files with personal data), because work dropped at shutdown otherwise leaves sensitive leftovers on disk or locks held in the database ([17](17-spring-transactions.md)).

### Misconceptions and traps

- **"`shutdown` stops running tasks."** Correction: it only stops new submissions; running tasks are not interrupted and queued tasks still run; stopping running tasks is `shutdownNow`'s job, and even that only interrupts [Lab: ShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/ShutdownTest.java) [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html). Why it exists: "shut down" sounds like switching a machine off, and the method returns at once, as if the work had stopped.
- **"`shutdown()` waits until the pool is done."** Correction: neither `shutdown` nor `shutdownNow` waits; only `awaitTermination` and `close()` do [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html). Why it exists: code that calls `shutdown()` at the end of `main` appears to work, because the JVM itself waits for the non-daemon workers to finish the queue before it exits.
- **"`cancel(true)` kills the thread."** Correction: it interrupts the thread running the task, and the task stops only if it responds to interruption; the thread is never killed, and a task that ignores the interrupt runs to the end on it [Lab: FutureCancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/FutureCancellationTest.java) [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java). Why it exists: the `Future` reports `CANCELLED` at once, and `Thread.stop`, which did force a thread to stop, existed until Java 20 made it always throw `UnsupportedOperationException` ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)).
- **"`isDone()` means it succeeded."** Correction: `isDone()` is true after success, failure and cancellation; `state()` (or `get()`'s exceptions before Java 19) tells them apart [Lab: FutureStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/FutureStatesTest.java) [Doc: Java 25 API, Future](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Future.html). Why it exists: in everyday English "done" means "finished the job", and the happy path never shows the difference.
- **"`Future.State.RUNNING` means the task is running."** Correction: it means "not completed", and a task still waiting in the queue reports it too [Lab: FutureStatesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/FutureStatesTest.java) [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java). Why it exists: the constant's name, and `FutureTask`'s single `NEW` value covers both "queued" and "running".
- **"Daemon pool threads are a fix for shutdown."** Correction: they let the JVM exit, by dropping the running and queued tasks at exit; they replace a missing shutdown with lost work [Lab: LingeringPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/LingeringPoolTest.java). Why it exists: the symptom (a process that does not exit) disappears at once, and the lost work is invisible until a job is found half done.
- **"The tasks `shutdownNow` returns are cancelled."** Correction: they are removed from the queue and handed back, not cancelled; their futures stay `RUNNING` until someone cancels them [Lab: ShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/ShutdownTest.java). Why it exists: the Javadoc speaks of cancelling "lingering tasks", and Spring's executor shutdown does cancel them, so code moved from Spring to a plain pool loses that step.

Drilled in [Q13.04](#q13-04) and [Q13.05](#q13-05).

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
