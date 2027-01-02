# 13. Executors and `CompletableFuture`

> **What this covers:** how Java runs work on pools of threads instead of starting a thread per task: the `Executor` framework and the lifecycle of an `ExecutorService`, what `ThreadPoolExecutor` does with its core threads, queue, maximum and rejection policy, how to size pools and apply back-pressure, scheduled executors, `ForkJoinPool` and the common pool, `CompletableFuture` composition, exceptions, threads, timeouts and cancellation, Spring's `@Async` and `@Scheduled` pools, and carrying request context across threads. It ends with the three ways a pool stops a service (exhaustion, thread-starvation deadlock, a slow downstream) and the design rules that prevent them, from the first `submit` to the internals and trade-offs an architect interview probes.
> **Prerequisites:** [05. Lambdas, streams and `Optional` § 8. Parallel streams and the common `ForkJoinPool`](05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool), [11. Threads and the JMM § 2. Creating and starting threads: `Thread`, `Runnable`, `Callable`, daemons and priorities](11-concurrency-threads-and-jmm.md#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities), [11. Threads and the JMM § 4. Interruption: cooperative cancellation and `InterruptedException`](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception), [11. Threads and the JMM § 11. `ThreadLocal`: per-thread state, leaks in pools and `InheritableThreadLocal`](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal), [12. Locks, atomics and concurrent collections § 10. Blocking queues](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)
> **Leads to:** [14. Virtual threads](14-concurrency-virtual-threads.md), [19. Spring reactive and WebFlux](19-spring-reactive-webflux.md), [30. Kafka fundamentals](30-kafka-fundamentals.md), [40. Distributed systems fundamentals](40-distributed-systems-fundamentals.md), [42. Resilience patterns](42-resilience-patterns.md), [45. OpenTelemetry](45-opentelemetry.md)
> **Applies to:** Java 25 (`java.util.concurrent`: `Executor`, `ExecutorService`, `ThreadPoolExecutor`, `ScheduledThreadPoolExecutor`, `ForkJoinPool`, `Future`, `CompletableFuture`), Spring Framework 7.0.10 and Spring Boot 4.1.2 for §10 and §11; HotSpot where a statement says so
> **Study time:** ~7 hours reading + ~4 hours exercises
> **Short on time:** [3. `ThreadPoolExecutor` inside: core threads, the work queue, the maximum and keep-alive](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive), [8. `CompletableFuture`: building and composing asynchronous results](#8-completablefuture-building-and-composing-asynchronous-results), [10. Spring `@Async` and `@Scheduled`: proxies, Boot's pools and their defaults](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults), [12. Pool exhaustion, thread-starvation deadlock and slow downstreams: diagnosis and design rules](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules), then [Q13.04](#q13-04), [Q13.06](#q13-06), [Q13.12](#q13-12), [Q13.20](#q13-20), [Q13.25](#q13-25), [Q13.28](#q13-28) and the [Summary](#summary).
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
### The problem it solves

The export service of [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) gets a busy season. The team expects rush hours, so it replaces the fixed pool with a hand-built one: `new ThreadPoolExecutor(10, 100, 60, SECONDS, new LinkedBlockingQueue<>())`, reading it as "ten threads normally, up to a hundred when it gets busy". On the first busy evening the dashboards show ten threads, never more, while the time between a user's click and the start of the render climbs from milliseconds to minutes. Nothing fails, nothing is rejected, and the ninety extra threads the configuration seems to promise never appear. A second team makes the opposite mistake: it uses `Executors.newCachedThreadPool()` for calls to a slow partner API, and during a partner outage the pool starts a new thread for every request until the process can no longer create threads.

Both teams read the constructor's numbers as independent dials. They are not: the core size, the maximum, the queue and the keep-alive work together through one algorithm in `execute`, and the queue decides whether the maximum can ever be reached. This section opens that algorithm: when a `ThreadPoolExecutor` starts a thread, when it queues, when it grows, when threads end, what happens to a worker whose task throws, and how to read a live pool without fooling yourself.

### Mental model

Think of a service counter. The **core** staff are hired as customers arrive and then stay, even when the hall is empty. When every core clerk is busy, a new customer joins the **waiting line** (the queue). Only when the line is full does the manager call in **temporary staff**, up to a fixed head count (the **maximum**), and a temporary clerk serves the customer who could not join the line, right away, ahead of everyone already waiting. When the line is full and the head count is reached, the next customer is turned away (rejection, [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). A clerk who stands idle for longer than the **keep-alive** goes home, as long as more clerks than the core head count are on duty; with `allowCoreThreadTimeOut` even the core staff may go home.

Two consequences follow from the picture before any code. A waiting line with no end (an unbounded queue) is never full, so the manager never calls anyone in, and the maximum is a number nobody uses. And a counter with no waiting line at all (a `SynchronousQueue`) calls in a new clerk for every customer that no idle clerk can take at once.

```mermaid
flowchart TD
    A["execute(task)"] --> B{"fewer threads<br/>than core?"}
    B -- yes --> C["start a thread<br/>with task as its first task"]
    B -- no --> D{"queue.offer(task)<br/>accepted?"}
    D -- yes --> E{"re-check: still running?<br/>any thread left?"}
    E -- "running, threads > 0" --> F["task waits in the queue"]
    E -- "running, 0 threads" --> G["start a thread<br/>with no first task"]
    E -- "shut down" --> R["remove the task and reject it"]
    D -- no --> H{"fewer threads<br/>than max?"}
    H -- yes --> I["start a thread<br/>with task as its first task"]
    H -- no --> R2["reject: RejectedExecutionHandler (§4)"]
```

What to notice: the queue is tried *before* the maximum, so the maximum matters only when `offer` can fail, which means a bounded queue or a `SynchronousQueue`; and a thread started on the left or right branch runs the submitted task first, while a queued task waits for whichever thread frees up next.

### How it actually works

**The three steps of `execute`.** The class Javadoc states the rule: "if fewer than corePoolSize threads are running, a new thread is created to handle the request, even if other worker threads are idle. Else if fewer than maximumPoolSize threads are running, a new thread will be created to handle the request only if the queue is full", and, on queuing, "if corePoolSize or more threads are running, the Executor always prefers queuing a request rather than adding a new thread" [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). The source implements it in three steps: if the worker count is below core, `addWorker(command, true)`; otherwise, if the pool is running and `workQueue.offer(command)` succeeds, re-check; otherwise `addWorker(command, false)`, and if that fails, `reject(command)` [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). `offer` never blocks: a full queue answers `false` at once, which is what sends the task to the "grow or reject" branch. In the lab, a pool with core 2, maximum 4 and an `ArrayBlockingQueue` of 2, fed tasks that block on a latch, reads 1, 2, 2, 2, 3, 4 threads and 0, 0, 1, 2, 2, 2 queued tasks after the first six submissions, and the seventh is rejected with `RejectedExecutionException` [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java).

**A new thread runs the task that caused it.** `addWorker(firstTask, core)` creates a `Worker` with the submitted task as its `firstTask`, and the new thread runs that task before it ever looks at the queue [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). So a `ThreadPoolExecutor` is not first-in, first-out under saturation: in the same lab run, tasks 5 and 6 (which made threads 3 and 4) are running while tasks 3 and 4, submitted earlier, are still in the queue [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java). Code that needs submission order needs one thread, or an ordering of its own.

**The re-check after enqueueing.** Between reading the worker count and enqueueing, the pool may have been shut down or its last thread may have died. The source comment explains that after a successful `offer` "we still need to double-check whether we should have added a thread (because existing ones died since last checking) or that the pool shut down since entry into this method": if the pool is no longer running and the task can be removed again, it is rejected; else, if the worker count is 0, `addWorker(null, false)` starts a thread with no first task [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). That branch has a visible effect with a core size of 0: the first step never fires, every task is queued, and the re-check starts exactly one thread. In the lab, core 0, maximum 10 and an unbounded queue run three blocked tasks on one thread, with two queued [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java). A "core 0, max 10" pool with an unbounded queue is a single-thread executor.

**`ctl`: one integer for the state and the count.** The run state of [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future) and the worker count live in one `AtomicInteger`, `ctl`: the high 3 bits hold the run state and the low 29 bits (`COUNT_BITS = Integer.SIZE - 3`) the count, which limits a pool to (2²⁹)−1 workers, "about 500 million", and makes the effective bounds `corePoolSize & COUNT_MASK` and `maximumPoolSize & COUNT_MASK` [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Packing both into one word lets `addWorker` check "still running and below the bound" and increment the count in a single compare-and-set ([12 §5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)): two concurrent `execute` calls cannot both take the last free slot. The source also warns that the count "may be transiently different from the actual number of live threads", and that the user-visible pool size "is reported as the current size of the workers set". Creating the `Thread` and adding it to that set happen under the pool's `mainLock`, after the count was reserved; if the `ThreadFactory` returns `null` or the pool was shut down meanwhile, `addWorkerFailed` gives the slot back.

**`Worker`: a lock per thread, so that interrupts hit only idle threads.** Each worker is a small `AbstractQueuedSynchronizer` subclass ([12 §2](12-concurrency-locks-atomics-collections.md#2-condition-locksupport-and-the-abstractqueuedsynchronizer)) that its own thread locks around every task. The source explains why: the lock "protects against interrupts that are intended to wake up a worker thread waiting for a task from instead interrupting a task being run", and it is deliberately not reentrant, so a task that calls pool control methods such as `setCorePoolSize` cannot take it again [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). `interruptIdleWorkers` (used by `shutdown`, `setCorePoolSize`, `allowCoreThreadTimeOut` and `setMaximumPoolSize`) interrupts only a worker whose lock it can take, which is one waiting for a task; `getActiveCount()` is the number of workers whose lock is held at the moment it looks.

**The worker loop and `getTask`.** A worker's thread runs `runWorker`: its first task, if it has one, then `getTask()` in a loop until that returns `null` [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). `getTask` is where keep-alive lives. A worker is "subject to culling" when `allowCoreThreadTimeOut || wc > corePoolSize`; such a worker waits with `workQueue.poll(keepAliveTime, NANOSECONDS)`, any other with an untimed `workQueue.take()`. A worker whose `poll` timed out returns `null` and exits, provided it is not the last thread while tasks remain queued. Nothing marks a worker as "core": core is only a count, and whichever worker's `poll` times out while the pool is above it is the one that leaves. In the lab, a pool with core 1 and maximum 2 grows to two threads; once both are idle, the pool shrinks back to one within the bound, and the thread that stays is either of the two, so the test asserts only that set (20 repetitions) [Lab: KeepAliveTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/KeepAliveTest.java).

**Keep-alive and `allowCoreThreadTimeOut`.** The Javadoc: "if the pool currently has more than corePoolSize threads, excess threads will be terminated if they have been idle for more than the keepAliveTime", and "by default, the keep-alive policy applies only when there are more than corePoolSize threads, but method `allowCoreThreadTimeOut(boolean)` can be used to apply this time-out policy to core threads as well, so long as the keepAliveTime value is non-zero" [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). With it, a pool can shrink to zero threads, and the next task simply starts a new one. In the lab, a pool of core 2 with `allowCoreThreadTimeOut(true)` and a 50 ms keep-alive drops to 0 threads after its tasks, a later task runs on a third, newly created thread, and calling `allowCoreThreadTimeOut(true)` on a pool with a zero keep-alive throws `IllegalArgumentException("Core threads must have nonzero keep alive times")` [Lab: KeepAliveTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/KeepAliveTest.java). This is also why a forgotten fixed pool keeps the JVM alive ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)): its idle workers are at core, so they wait in `take()` with no time limit.

**On-demand start and prestarting.** "By default, even core threads are initially created and started only when new tasks arrive"; `prestartCoreThread()` and `prestartAllCoreThreads()` start them early, and "you probably want to prestart threads if you construct the pool with a non-empty queue" [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). `prestartAllCoreThreads` calls `addWorker(null, true)` until it fails, so it never starts more than core [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). In the lab, a new pool of core 3 has 0 threads; `prestartAllCoreThreads()` returns 3 and the pool has 3 threads with no task completed; a second call returns 0; and a pool built over a queue that already holds a task has no thread and has not run it until `prestartCoreThread()` starts one [Lab: PrestartTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/PrestartTest.java). Prestarting moves thread creation out of the first requests after a deploy, which matters for pools whose thread creation is expensive (a large stack, a `ThreadFactory` that does work).

**The queue decides what the maximum means.** The Javadoc names three strategies [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html), and the lab checks each with blocked tasks [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java):
- **Direct hand-off, `SynchronousQueue`.** The queue holds nothing ([12 §10](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)): `offer` succeeds only if an idle worker is already waiting in `poll`, so "an attempt to queue a task will fail if no threads are immediately available to run it, so a new thread will be constructed". It "generally require[s] unbounded maximumPoolSizes", which "admits the possibility of unbounded thread growth when commands continue to arrive on average faster than they can be processed". This is `newCachedThreadPool`: `ThreadPoolExecutor(0, Integer.MAX_VALUE, 60L, SECONDS, new SynchronousQueue<Runnable>())` [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). In the lab, five blocked tasks make five threads and the queue size stays 0; once those five are idle in `getTask`, seven more blocked tasks reuse the five and start two new threads, seven in all.
- **Unbounded queue, `new LinkedBlockingQueue<>()`.** New tasks "wait in the queue when all corePoolSize threads are busy. Thus, no more than corePoolSize threads will ever be created. (And the value of the maximumPoolSize therefore doesn't have any effect.)", which "admits the possibility of unbounded work queue growth". This is `newFixedThreadPool` and `newSingleThreadExecutor` [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). In the lab, core 2, maximum 50 and 100 blocked tasks give 2 threads, a largest pool size of 2, and 98 queued tasks, with `Integer.MAX_VALUE - 98` capacity left.
- **Bounded queue, `ArrayBlockingQueue(n)` or `LinkedBlockingQueue(n)`.** The only configuration in which core, queue and maximum all take effect, in that order, as the first lab run above shows. It "helps prevent resource exhaustion when used with finite maximumPoolSizes, but can be more difficult to tune": "using large queues and small pools minimizes CPU usage, OS resources, and context-switching overhead, but can lead to artificially low throughput", while "use of small queues generally requires larger pool sizes". Choosing the numbers is [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)'s job, and what happens when both are full is [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)'s.

A fourth choice is an ordering queue, `PriorityBlockingQueue`. It is unbounded, so the maximum is dead as with any unbounded queue, and it orders by `compareTo`, so every task that reaches it must be `Comparable`. `execute` hands the queue the task itself; `submit` hands it the `FutureTask` it wraps the task in ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)), and `FutureTask` is not `Comparable`. `PriorityBlockingQueue.offer` casts each element to `Comparable` as it inserts it [Src: JDK 25, java.util.concurrent.PriorityBlockingQueue](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/PriorityBlockingQueue.java). In the lab, a one-thread pool over a `PriorityBlockingQueue` runs executed tasks of priorities 3, 1, 2 in the order 1, 2, 3; with `submit`, the first task is accepted (it goes to a new thread as its first task and never touches the queue), and the second throws `ClassCastException` naming `java.util.concurrent.FutureTask` and `java.lang.Comparable` from `submit`, even though the task inside is `Comparable`, and is not queued [Lab: PriorityQueuePoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/PriorityQueuePoolTest.java). The failure therefore appears only under load, once a task has to wait.

**A worker whose task throws.** In `runWorker`, an exception thrown by `task.run()` is passed to `afterExecute` and rethrown, and "any thrown exception also conservatively causes thread to die"; `processWorkerExit` then removes the worker and calls `addWorker(null, false)` when the worker "exited due to user task exception or if fewer than corePoolSize workers are running or queue is non-empty but there are no workers" [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). The exception ends in the dying thread's uncaught-exception handler ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)). A `submit`ted task never gets that far: its `FutureTask` catches the exception and keeps it for `get()`. In the lab, on a one-thread pool, a task given to `execute` that throws reaches the thread factory's handler with its message, the first thread ends, and the next task runs on `replaced-2` with the pool back at one thread; the same exception from a `submit`ted task leaves `kept-1` alive to run the next task, and no handler is called [Lab: WorkerReplacementTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/WorkerReplacementTest.java). The pool supervises its workers for you, which is exactly what a hand-written consumer thread from [12 §10](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer) has to do itself; the cost is a new thread (and a new thread name in the logs) per failed `execute`d task.

**Hook methods.** `beforeExecute(Thread, Runnable)` and `afterExecute(Runnable, Throwable)` are protected no-op methods "called before and after execution of each task", meant for "reinitializing ThreadLocals, gathering statistics, or adding log entries"; `terminated()` runs once the pool has terminated ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)) [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). Both per-task hooks run on the worker thread. The trap is in `afterExecute`'s Javadoc: "when actions are enclosed in tasks (such as `FutureTask`) either explicitly or via methods such as `submit`, these task objects catch and maintain computational exceptions, and so they do not cause abrupt termination, and the internal exceptions are *not* passed to this method"; it gives a sample that probes `r instanceof Future<?>` and calls `get()` to find them. The order matters too: a hook that throws kills the worker, and if `afterExecute` throws, "this exception is the one that will be in effect even if task.run throws" [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). A `ThreadLocal` cleared in `afterExecute` is the pool-side half of [11 §11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)'s leak, and logging context across pools is [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)'s.

**Reading a live pool.** `getPoolSize()` is the size of the workers set (0 once the pool is at least `TIDYING`); `getActiveCount()` counts the workers whose lock is held and is documented as "the approximate number of threads that are actively executing tasks"; `getTaskCount()` and `getCompletedTaskCount()` are "only an approximation" because "the states of tasks and threads may change dynamically during computation", the completed count being one that "does not ever decrease across successive calls"; `getLargestPoolSize()` is the peak; `getQueue()` is "intended primarily for debugging and monitoring" [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Each getter takes the pool's main lock on its own, so five calls are five moments, not one snapshot: under load, active + queued can disagree with the task count by the tasks that moved in between. The lab gets exact numbers only by blocking every task on a latch it controls; a dashboard never can, and it does not need to, because the trend is the signal.

### Code

The first example is the pool the export team should have built: a `ThreadPoolExecutor` whose every number takes effect, plus the failure hook. The approach: choose a bounded queue so that the maximum is reachable, name the threads, make the rejection policy explicit, and subclass the pool only to override `afterExecute`.

1. `BoundedPools.create` refuses a queue capacity below 1 and builds an `ArrayBlockingQueue`, so the pool queues after core and grows to the maximum only when the queue is full.
2. The threads come from a naming factory (`exports-1`, `exports-2`, ...) and are non-daemon: the owner stops the pool ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)).
3. `FailureReportingExecutor` passes `AbortPolicy` explicitly, so the reader of the code sees what happens on saturation instead of relying on the default ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).
4. Its `afterExecute` calls `super` first, takes the `Throwable` when the task was `execute`d, and otherwise asks the `FutureTask` for its state: `FAILED` means `exceptionNow()` holds the task's own exception. Cancellations are not reported.

```java
package dev.interview.concurrency.m13.s03;

import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;

// A pool built by hand so that every number in its configuration takes effect (M13 §3): the queue is bounded, so the
// pool grows past its core size once the queue is full and the maximum is reachable; the threads are named after the
// pool; the rejection policy is explicit; failures are reported with the task. Which policy to choose is §4's topic.
public final class BoundedPools {

    private BoundedPools() {}

    public static ThreadPoolExecutor create(
            String name, int core, int max, int queueCapacity, Duration keepAlive, TaskFailureListener listener) {
        if (queueCapacity < 1) {
            throw new IllegalArgumentException("a bounded pool needs a queue capacity of at least 1: " + queueCapacity);
        }
        return new FailureReportingExecutor(
                core,
                max,
                keepAlive,
                new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().name(name + "-", 1).factory(), // non-daemon: the pool's owner must stop it (§2)
                listener);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s03/BoundedPools.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s03/BoundedPools.java)</sub>

```java
package dev.interview.concurrency.m13.s03;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// A ThreadPoolExecutor whose afterExecute hook reports every failed task (M13 §3), whichever way it was handed in:
// an execute()d task's exception arrives as afterExecute's Throwable; a submit()ted task's exception was caught by its
// FutureTask, so afterExecute receives null and the failure is read from the Future. This is the afterExecute example
// of the ThreadPoolExecutor Javadoc, written with Future.state() (Java 19) instead of a get() that can throw.
public class FailureReportingExecutor extends ThreadPoolExecutor {

    private final TaskFailureListener listener;

    public FailureReportingExecutor(
            int corePoolSize,
            int maximumPoolSize,
            Duration keepAlive,
            BlockingQueue<Runnable> queue,
            ThreadFactory threadFactory,
            TaskFailureListener listener) {
        super(
                corePoolSize,
                maximumPoolSize,
                keepAlive.toNanos(),
                TimeUnit.NANOSECONDS,
                queue,
                threadFactory,
                new ThreadPoolExecutor.AbortPolicy());
        this.listener = Objects.requireNonNull(listener, "listener");
    }

    @Override
    protected void afterExecute(Runnable task, Throwable thrown) {
        super.afterExecute(task, thrown); // nest correctly with other subclasses: super first
        Throwable failure = thrown != null ? thrown : failureInside(task);
        if (failure != null) {
            listener.onFailure(task, failure);
        }
    }

    // A submitted task is a FutureTask that has already completed when afterExecute runs. A cancelled task is not
    // reported: cancelling is the caller's decision, not a failure of the task.
    private static Throwable failureInside(Runnable task) {
        if (task instanceof Future<?> future && future.state() == Future.State.FAILED) {
            return future.exceptionNow();
        }
        return null;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s03/FailureReportingExecutor.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s03/FailureReportingExecutor.java)</sub>

`TaskFailureListener` is a one-method interface, `onFailure(Runnable task, Throwable failure)`, called on the worker thread ([TaskFailureListener.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s03/TaskFailureListener.java)). In the lab, `BoundedPools.create("exports", 2, 3, 4, ...)` with seven blocked tasks reads 3 threads, 3 active, 4 queued, a largest size of 3 and 0 completed (the `PoolSnapshot` record of one reading of the five counters, [PoolSnapshot.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s03/PoolSnapshot.java)), the first and seventh tasks run on `exports-1` and `exports-3`, and an eighth task is rejected [Lab: BoundedPoolsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/BoundedPoolsTest.java). The hook receives an `execute`d task's exception together with the very `Runnable` that was passed in, and a `submit`ted task's exception together with the `FutureTask` that `submit` returned; it runs on the worker that ran the task; the `execute`d failure still reaches the thread's uncaught-exception handler and still replaces the worker; and a successful task and a task cancelled while queued produce no report [Lab: HooksTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/HooksTest.java). The default handler of a thread built without one prints the stack trace to standard error, so an `execute`d failure appears twice in the output (the stack trace and the listener's report); a team that logs through the listener can give the factory a quieter handler, as [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) shows.

The second example is the reading an interviewer asks for most: feed a bounded pool tasks that cannot finish, and read its counts after each submission.

1. Every task waits on one release latch, so nothing in the pool can change between two readings, and the readings are exact.
2. After each `execute`, record the pool size and the queue size.
3. The seventh submission finds the queue full and the pool at its maximum, and is rejected.
4. The tasks that made threads 3 and 4 run before the tasks queued earlier.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java
@Test
@DisplayName(
        "M13 §3 · with a bounded queue the pool starts core threads, then queues, then grows to max, then rejects")
void coreThenQueueThenMaxThenReject() throws Exception {
    ThreadPoolExecutor pool = new ThreadPoolExecutor(
            2, 4, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(2), new RecordingThreadFactory("bounded"));
    CountDownLatch release = new CountDownLatch(1);
    try {
        List<BlockingTask> tasks = new ArrayList<>();
        List<String> readings = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            BlockingTask task = new BlockingTask(release);
            tasks.add(task);
            pool.execute(task);
            readings.add("task " + i + ": threads=" + pool.getPoolSize() + " queued="
                    + pool.getQueue().size());
        }

        assertThat(readings)
                .containsExactly(
                        "task 1: threads=1 queued=0", // below core: a new thread, with this task as its first
                        "task 2: threads=2 queued=0",
                        "task 3: threads=2 queued=1", // core reached: queue before growing
                        "task 4: threads=2 queued=2",
                        "task 5: threads=3 queued=2", // queue full: a thread beyond core, up to max
                        "task 6: threads=4 queued=2");
        assertThatThrownBy(() -> pool.execute(new BlockingTask(release)))
                .isInstanceOf(RejectedExecutionException.class); // queue full and max reached: AbortPolicy
        // Task 5 runs before tasks 3 and 4, which were submitted earlier: a new thread starts with the task that
        // made it necessary, while the queued tasks wait for a free thread.
        tasks.get(4).awaitStarted();
        tasks.get(5).awaitStarted();
        assertThat(tasks.get(2).hasStarted()).isFalse();
        assertThat(tasks.get(3).hasStarted()).isFalse();
        assertThat(PoolSnapshot.of(pool).largestPoolSize()).isEqualTo(4);
    } finally {
        release.countDown();
        Pools.shutdownAndAwait(pool);
    }
}
```

`RecordingThreadFactory` is a test-side factory of daemon threads that keeps every thread it creates and records the exceptions that escape tasks ([RecordingThreadFactory.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/RecordingThreadFactory.java)); `BlockingTask` is the shared latch-blocked task of `m13.support.Pools`. [Q13.07](#q13-07) turns this reading into an Output question, and [Ex13.1](#ex13-1) asks for a pool configuration that survives a review.

#### Legacy

On Java 8 to 17 there is no `Future.state()` and no `exceptionNow()`, so `afterExecute` follows the Javadoc sample: probe for a completed `Future` and call `get()`, which cannot block there but still declares checked exceptions. Thread naming uses a hand-written factory such as [`LegacyNamedThreadFactory`](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s01/LegacyNamedThreadFactory.java) instead of `Thread.ofPlatform()`.

```java
// Java 8 to 17: the afterExecute sample of the ThreadPoolExecutor Javadoc, reporting instead of printing
@Override
protected void afterExecute(Runnable r, Throwable t) {
    super.afterExecute(r, t);
    if (t == null && r instanceof Future<?> && ((Future<?>) r).isDone()) {
        try {
            ((Future<?>) r).get(); // already done: returns at once or throws
        } catch (CancellationException ce) {
            t = null; // cancelled: the caller's decision, not reported (the Javadoc sample reports it)
        } catch (ExecutionException ee) {
            t = ee.getCause(); // the task's own exception
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
    if (t != null) {
        listener.onFailure(r, t);
    }
}
```
<sub>Illustrative partial: the method of a `ThreadPoolExecutor` subclass with a `listener` field; on 19 and later it is [`FailureReportingExecutor`](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s03/FailureReportingExecutor.java)'s `afterExecute`.</sub>

### Failure modes and operations

- **The maximum that never arrives.** Core 10, max 100 and an unbounded queue run 10 threads forever; overload shows up as queueing time, not as threads or errors [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java) [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). The pool's own numbers give it away: `getPoolSize()` and `getLargestPoolSize()` stuck at core while the queue size grows. Fix: a bounded queue (with a rejection policy, [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)), or set core to the number of threads you actually want and drop the pretence of a maximum. The incident is the Production scenario below; [Q13.08](#q13-08) is the same bug read from code.
- **Thread explosion with a direct hand-off.** A `SynchronousQueue` with an unbounded maximum (`newCachedThreadPool`) starts a thread for every task no idle thread can take, so when tasks slow down (a downstream timeout grows from 50 ms to 30 s) the thread count follows the arrival rate [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java) [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). The end is native memory and `OutOfMemoryError: unable to create native thread` ([10 §9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means)); before it, the live-thread metric and a thread dump full of identically named workers in the same blocking call ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). Fix: a finite maximum; a hand-off pool then rejects instead of growing. [Q13.11](#q13-11) is the incident.
- **A priority pool that fails only under load.** `submit` to a pool over a `PriorityBlockingQueue` throws `ClassCastException` from the first task that has to wait, because `FutureTask` is not `Comparable` [Lab: PriorityQueuePoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/PriorityQueuePoolTest.java); a quiet test environment never queues a task, so the bug ships. Fix: `execute` with `Comparable` tasks, or override `newTaskFor` to return a comparable `FutureTask` subclass; and remember the queue is unbounded.
- **Lost exceptions from `submit`.** A `submit`ted task that throws leaves no trace unless someone calls `get()`; the worker survives and no handler runs [Lab: WorkerReplacementTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/WorkerReplacementTest.java). Fire-and-forget work submitted this way fails silently. Fix: `execute` with a handler, or the `afterExecute` hook above [Lab: HooksTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/HooksTest.java).
- **Thread churn from failing tasks.** Each `execute`d task that throws ends its worker and the pool starts a replacement [Lab: WorkerReplacementTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/WorkerReplacementTest.java), so a task that fails on every message turns the pool into a thread-per-task executor with ever-rising thread numbers in the names. The thread-name counter in the logs is the symptom; catch and report inside the task when failure is routine.
- **A hook that throws or blocks.** `beforeExecute` and `afterExecute` run on the worker, around every task; an exception from them kills the worker, and a slow one adds its time to every task [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Keep hooks to bookkeeping (counters, `ThreadLocal` clean-up, one log line).
- **Counters read as exact.** `getActiveCount()` and the task counts are approximations, and five getters are five different moments [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Alert on trends and saturation (active equal to the maximum for minutes, a queue that keeps growing), never on one exact reading.
- **What to observe per pool.** Pool size, active count, largest pool size, queue size and remaining capacity, completed-task rate, rejections ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)), and the time a task waited in the queue (measured by stamping tasks at submission and reading the stamp in `beforeExecute`), because queue time is what users feel first. Which metrics Spring Boot and Micrometer export for a pool is [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)'s and [44](44-observability-logging-metrics-slos.md)'s.

> [!IMPORTANT]
> **Production scenario: core 10, max 200, and the pool never grows during the sale.** *As the interviewer frames it:* "Our checkout service hands confirmation e-mails and loyalty-point updates to an executor configured with core 10, max 200 and a `LinkedBlockingQueue`. On Black Friday customers got their confirmations 40 minutes late and loyalty points appeared the next morning. There were no errors, no rejections, CPU was at 15 %, and the team had sized the maximum for exactly this traffic. What happened, how do you prove it, and what do you change?"
> **Reasoning.** No errors and no rejections with work arriving late means the work was accepted and waited, so look at the queue before the threads. The configuration explains it: a `LinkedBlockingQueue` built without a capacity is unbounded, `offer` never fails, and `execute` starts threads beyond core only when `offer` fails, so the pool ran 10 threads all evening and every task above their throughput waited in the queue [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html) [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java). Evidence, in order: the pool's metrics (pool size and largest pool size flat at 10, active count at 10, queue size climbing into the tens of thousands during the peak and draining for hours after it), a thread dump during the peak showing exactly ten workers with the pool's name, all `RUNNABLE` or waiting on the mail server ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), and the heap: tens of thousands of queued task objects, each holding an order, are what a heap histogram shows if the queue grows long enough to matter ([10 §8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)). Low CPU fits too: ten threads mostly waiting on SMTP cannot use the machine. The 40 minutes is the queue length divided by the throughput of ten threads, Little's Law ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). Fix: decide which number you meant. If the downstream can take more concurrency, raise *core* to that number (with an unbounded queue, core is the pool size); if bursts should grow the pool, give the queue a capacity sized from the latency you can accept, so that it fills and the maximum takes effect [Lab: BoundedPoolsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/BoundedPoolsTest.java), and choose what happens beyond it ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)); size both from the downstream's limits, not from a guess ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)). Separate the two kinds of work, because loyalty updates should not wait behind e-mails ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)). Prevention: alert on the age of the oldest queued task, not only on the queue size or errors, and review every `ThreadPoolExecutor` constructor and `queueCapacity` setting for the combination "unbounded queue, maximum above core", which is dead configuration by definition.

> [!NOTE]
> **Framework vs language.** *The JDK* owns the algorithm: core, queue, maximum and keep-alive behave as above in every `ThreadPoolExecutor`, whoever builds it [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). *Spring* does not change it: `ThreadPoolTaskExecutor` builds a `ThreadPoolExecutor` in `initializeExecutor` (an anonymous subclass whose `execute` only applies the `TaskDecorator` before calling `super.execute`, and whose hooks forward to the Spring bean), with defaults core 1, max `Integer.MAX_VALUE`, keep-alive 60 s, `allowCoreThreadTimeOut` false and queue capacity `Integer.MAX_VALUE`; "any positive value will lead to a LinkedBlockingQueue instance; any other value will lead to a SynchronousQueue instance" [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java). So the Spring defaults are an effectively unbounded queue, and the maximum does nothing until `queueCapacity` is set, exactly as with the JDK; a capacity of 0 gives the cached-pool hand-off with whatever maximum is configured. *Spring Boot* only sets those properties from `spring.task.execution.pool.*`, with defaults of its own that are [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)'s topic.

> [!NOTE]
> **Version notes.** Java 5: `ThreadPoolExecutor`, the hook methods, `prestartCoreThread`, `prestartAllCoreThreads` (`@since 1.5`) [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). · Java 6: `allowCoreThreadTimeOut` and `allowsCoreThreadTimeOut` (`@since 1.6`) [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java); before it, only threads beyond core could time out. · Java 19: `Future.state()` and `exceptionNow()`, which `FailureReportingExecutor` uses (`@since 19`) [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java); on 8 to 17 the Legacy block above uses `get()`. · Java 21: `Thread.ofPlatform()`, which `BoundedPools` uses to name threads (`@since 21`) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). · Java 25 (default): everything in this section.

### Best practices and anti-patterns

- **Build application pools with the `ThreadPoolExecutor` constructor and a bounded queue**, because only then do core, queue and maximum all mean what they say, and the pool's capacity is a decision instead of an accident.
- **Pass every argument explicitly: queue, `ThreadFactory` with names, `RejectedExecutionHandler`**, because the defaults (unnamed `pool-N-thread-M` threads, `AbortPolicy`) are what a reader has to guess otherwise ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads), [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).
- **With an unbounded queue, set core to the pool size you want and max equal to it**, because the maximum has no effect there, and a different number only misleads the next reader.
- **Never pair a `SynchronousQueue` with an unbounded maximum for work that can slow down**, because the thread count then follows the arrival rate; give it a finite maximum and a policy.
- **Use `allowCoreThreadTimeOut(true)` for pools that are idle most of the time** (a nightly job's pool inside a long-running service), because idle core threads otherwise hold their stacks and keep a forgotten pool's JVM alive.
- **Report failures of `submit`ted tasks in `afterExecute` or at the `Future`**, because the pool itself never logs them.
- **Keep hooks short and exception-free**, because they run around every task on the worker thread and an exception kills the worker.
- **Prestart core threads when the pool must answer fast right after start or is built over a non-empty queue**, because threads are otherwise created by the first tasks, or never.
- **Anti-pattern: `PriorityBlockingQueue` with `submit`**, because the `FutureTask` wrapper is not `Comparable` and the first queued task throws.
- **Anti-pattern: reading `getActiveCount()` as an exact number in code that makes decisions** ("submit only if a thread is free"), because it is an approximation the next instant can contradict; bound the work with the queue or a `Semaphore` instead ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).
- **Security:** a pool with an unbounded queue or an unbounded maximum lets whoever controls the submission rate (a public endpoint, a message topic) consume memory or threads without limit; bound both for any pool fed by external input, because exhausting them is a denial of service that needs no exploit.

### Misconceptions and traps

- **"The pool grows to max before it queues."** Correction: it queues once core threads are busy, and adds threads beyond core only when the queue refuses a task [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java) [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). Why it exists: "core" and "maximum" read like a minimum and a ceiling on one dial, and `newCachedThreadPool`, the pool most people watch grow, has no queue at all.
- **"With an unbounded queue the maximum is a safety net for bursts."** Correction: with an unbounded queue the maximum is never reached; the Javadoc says it "doesn't have any effect" [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java) [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). Why it exists: the constructor accepts any maximum without a warning, and Spring's `ThreadPoolTaskExecutor` exposes `maxPoolSize` next to a default queue capacity of `Integer.MAX_VALUE` [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java).
- **"Keep-alive applies to core threads."** Correction: only to threads beyond core, unless `allowCoreThreadTimeOut(true)` is set, which in turn needs a non-zero keep-alive [Lab: KeepAliveTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/KeepAliveTest.java) [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). Why it exists: there is one keep-alive argument and it sits next to the core size in the constructor.
- **"The extra threads are the ones that leave."** Correction: workers carry no core or non-core mark; whichever idle worker times out while the pool is above core leaves, so a thread created first can be the one that ends [Lab: KeepAliveTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/KeepAliveTest.java) [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Why it exists: the mental model of "temporary staff" suggests named roles; the code only counts.
- **"Tasks run in the order they were submitted."** Correction: a thread started for a task runs that task first, so under saturation later tasks can start before earlier queued ones; and a `PriorityBlockingQueue` reorders by design [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java) [Lab: PriorityQueuePoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/PriorityQueuePoolTest.java). Why it exists: with a FIFO queue and a fixed pool, the order does look like submission order, because no thread is ever added.
- **"Core 0 means the pool runs as many threads as it needs."** Correction: with core 0 and a queue that accepts tasks, the re-check after enqueueing starts one thread and the rest queue behind it [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java) [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Why it exists: `newCachedThreadPool` has core 0 and grows, but only because its queue is a `SynchronousQueue`.
- **"A task that throws kills the pool."** Correction: it kills only the worker that ran it, which the pool replaces, and only for `execute`; a `submit`ted task's exception stays in its `Future` and the worker lives on [Lab: WorkerReplacementTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/WorkerReplacementTest.java). Why it exists: a raw `Thread` whose `run` throws does end, and the stack trace on standard error looks like a crash.
- **"`getActiveCount()` is exact."** Correction: the Javadoc calls it "the approximate number of threads that are actively executing tasks"; it counts workers holding their lock at one instant, and the other counters are read at other instants [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Why it exists: in a quiet test it always prints the expected number.

Drilled in [Q13.03](#q13-03), [Q13.06](#q13-06), [Q13.07](#q13-07), [Q13.08](#q13-08) and [Q13.11](#q13-11).

## 4. Rejection policies, unbounded queues and back-pressure
### The problem it solves

The export team of [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive) takes the advice and bounds its queue: core 10, max 40, an `ArrayBlockingQueue` of 500. The next busy evening the queue fills up for the first time, and the logs fill with `RejectedExecutionException`. The web layer did not expect an exception from "hand this to the pool", so it returns HTTP 500 for exports that would have finished a minute later. Someone changes the policy to `DiscardPolicy` "so it stops crashing", and the 500s stop; two weeks later finance notices that about one export request in fifty never produced a file, and nothing in any log says why. A third attempt, `CallerRunsPolicy`, keeps every export but makes the HTTP threads render PDFs themselves, and the login page becomes slow whenever exports are busy.

A bounded pool moves the overload decision from "later, as an out-of-memory error" to "now, at `execute`". When the queue is full and the pool is at its maximum, something must give, and the `RejectedExecutionHandler` decides what: the caller fails, the caller does the work, the work disappears, or older work disappears. Each answer is right for some work and an incident for other work. This section covers the four JDK policies and what each does to the caller and to the task (including the `Future` that `submit` returned), why an unbounded queue only hides the decision, and how to design back-pressure: make the producer slow down instead of failing or growing a backlog.

### Mental model

Go back to the service counter of [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive). The waiting line is full and every clerk, temporary staff included, is busy. A new customer arrives. The doorman has one standing instruction, and there are four classic ones:
- **Abort:** "We are full", said to the customer's face. The customer knows and can come back or go elsewhere.
- **Caller runs:** the customer is handed the forms and serves themselves at a side desk. Nobody is turned away, but this customer is busy and cannot send the next one in, and if the customer was really a clerk from another counter, that counter stops too.
- **Discard:** the customer is quietly shown out the back door. Nobody is told, and anyone waiting outside for that customer waits forever.
- **Discard oldest:** the person at the front of the line, the one who has waited longest, is shown out the back door, and the newcomer takes a place at the end.

Back-pressure is a fifth instruction, given before anyone reaches the door: a ticket dispenser outside with a fixed number of tickets. A new customer waits outside until a ticket comes back, so the hall never overflows and nobody is turned away, but the waiting moves upstream, to whoever sends customers.

```mermaid
flowchart TD
    A["execute(task)"] --> B{"pool running?"}
    B -- no --> H["RejectedExecutionHandler"]
    B -- yes --> C{"queue.offer(task)<br/>or a thread below max?"}
    C -- accepted --> D["task queued or running (§3)"]
    C -- "queue full, max reached" --> H
    H --> P1["AbortPolicy:<br/>caller gets RejectedExecutionException"]
    H --> P2["CallerRunsPolicy:<br/>caller runs the task<br/>(after shutdown: dropped)"]
    H --> P3["DiscardPolicy:<br/>task dropped, nothing reported"]
    H --> P4["DiscardOldestPolicy:<br/>queue head dropped, execute retried<br/>(after shutdown: dropped)"]
```

What to notice: the same handler is called for two different reasons, saturation and shutdown, and three of the four policies treat the shutdown case as "drop silently"; and for three of the four, the caller of `execute` gets no exception, so the caller learns nothing unless the policy itself reports.

### How it actually works

**When the handler is called.** The class Javadoc: new tasks "will be rejected when the Executor has been shut down, and also when the Executor uses finite bounds for both maximum threads and work queue capacity, and is saturated. In either case, the `execute` method invokes the `RejectedExecutionHandler.rejectedExecution(Runnable, ThreadPoolExecutor)` method of its `RejectedExecutionHandler`" [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). In the source, `execute` calls `reject(command)` in two places: after a successful `offer` when the re-check finds the pool no longer running and can still remove the task, and when `addWorker(command, false)` fails, which happens either because the pool is at its maximum or because it is shut down; `reject` is one line, `handler.rejectedExecution(command, this)` [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). The handler runs on the thread that called `execute` (or `submit`), never on a pool thread. The interface contract: "in the absence of other alternatives, the method may throw an unchecked `RejectedExecutionException`, which will be propagated to the caller of `execute`" [Src: JDK 25, java.util.concurrent.RejectedExecutionHandler](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/RejectedExecutionHandler.java). An unbounded queue never triggers the saturation case, so for `newFixedThreadPool` the handler matters only after shutdown.

**What `submit` hands the handler.** `submit` wraps the task in a `FutureTask` and calls `execute` with the wrapper ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)), so the handler receives the `FutureTask`, not your task, and the caller already holds a reference to that same `FutureTask` as its `Future`. A policy that throws makes `submit` throw before it returns. A policy that drops the task leaves the caller with a `Future` that nobody will ever run: `FutureTask.state()` maps every not-yet-completed state to `RUNNING` [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java), which `Future.State` documents as "the task has not completed", so a dropped task reports `RUNNING` forever, and `get()` without a timeout never returns. This is the most expensive fact in this section, and the policies' own documentation states it only as "a task that cannot be executed is simply dropped".

**`AbortPolicy`, the default.** It "always throws `RejectedExecutionException`", with the message `"Task " + r + " rejected from " + e`, which includes the pool's `toString()` (run state, `pool size`, `active threads`, `queued tasks`, `completed tasks`) and so is a free snapshot for the log line; it is "the default handler for `ThreadPoolExecutor` and `ScheduledThreadPoolExecutor`" (the `defaultHandler` field is a `new AbortPolicy()`) [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). In the lab, a pool built without a handler reports an `AbortPolicy`; a saturated one-thread pool with a queue of 2 throws `RejectedExecutionException` whose message contains "rejected from", leaves its two queued tasks in place, and later completes exactly the three accepted tasks; and after `shutdown`, `AbortPolicy` is the only one of the four policies that throws [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java). Abort is the honest default: the caller learns of the overload at once and decides (fail the request with a 503 and a `Retry-After`, try later, use a fallback). Its cost is that every caller must handle an unchecked exception that nothing in the signature announces.

**`CallerRunsPolicy`: the submitter does the work.** "A handler for rejected tasks that runs the rejected task directly in the calling thread of the `execute` method, unless the executor has been shut down, in which case the task is discarded"; the code is `if (!e.isShutdown()) { r.run(); }` [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). The class Javadoc calls this "a simple feedback control mechanism that will slow down the rate that new tasks are submitted" [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html): while the producer runs one task itself it cannot submit others, so its submission rate drops to what the pool plus the producer can process. In the lab, a task rejected from a saturated pool runs on the test's own thread, `execute` returns only after it has run, and the pool's worker and queue are unchanged; with `submit`, the caller runs the `FutureTask`, so a task that throws does not throw from `submit`: the returned `Future` is already `FAILED` and `get()` throws `ExecutionException` with the task's exception as its cause [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java). Three properties follow. The task runs with the caller's thread-local state, not the pool's (its MDC, security context and open transaction, [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)). The caller is blocked for the full duration of the task, however long that is. And after `shutdown` the policy drops the task without a word: in the lab, `execute` on a shut-down `CallerRunsPolicy` pool returns normally and the task never runs [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java). "Caller runs never loses work" is true only while the pool is running.

**`DiscardPolicy`: dropped, unreported.** "A handler for rejected tasks that silently discards the rejected task"; its `rejectedExecution` is empty [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java), and the class Javadoc says it "is designed only for those rare cases in which task completion is never relied upon" [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). In the lab, a rejected task under `DiscardPolicy` causes no exception and never runs, and the pool's completed-task count afterwards counts only the accepted tasks, so nothing in the pool's own numbers records the loss; a task that was `submit`ted and discarded leaves a `Future` that is not done, reports `RUNNING` after the pool has terminated, and makes a timed `get` throw `TimeoutException` [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java).

**`DiscardOldestPolicy`: the head of the queue makes room.** It "obtains and ignores the next task that the executor would otherwise execute, if one is immediately available, and then retries execution of task r, unless the executor is shut down, in which case task r is instead discarded"; the code is `e.getQueue().poll(); e.execute(r);` inside an `isShutdown` check [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Three details hide in that line. "Oldest" means "the head of the queue", which is the oldest task only in a FIFO queue. The retry is a full `execute`, which "can fail again, causing this to be repeated" when other producers refill the queue in between. And the evicted task is not cancelled: the class Javadoc calls the policy "rarely acceptable" and says that "in nearly all cases, you should also cancel the task to cause an exception in any component waiting for its completion, and/or log the failure", and the policy's own Javadoc offers a handler that polls the head, calls `cancel(false)` on it if it is a `Future`, and retries [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html) [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). In the lab, a one-thread pool with tasks A and B queued and a new task C ends with the queue holding exactly B, C, and after release B and C run in that order while A never runs; a `submit`ted task that is evicted the same way is neither done nor cancelled after the pool has terminated, while the task that replaced it succeeded [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java). The policy fits work where only the newest item matters (the latest price, the latest position of a vehicle), and then only if each task is self-contained, because nobody is told which one was dropped.

**Custom handlers.** "It is possible to define and use other kinds of `RejectedExecutionHandler` classes. Doing so requires some care especially when policies are designed to work only under particular capacity or queuing policies" [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). The useful ones do little: count the rejection (a metric per pool), cancel a dropped `Future` so its waiter is released, log at a rate-limited level, and then throw or drop. The popular "blocking" handler, which calls `executor.getQueue().put(task)` so that `execute` waits for space, is a trap. It writes into the queue behind `execute`'s back, skipping the re-check of [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive), and the handler is also called on shutdown. In the lab, such a handler on a pool that has already terminated returns normally, the task sits in the queue of a pool with zero threads, and it never runs [Lab: BlockingHandlerTrapTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/BlockingHandlerTrapTest.java). The `ThreadPoolExecutor` Javadoc also calls `getQueue()` "intended primarily for debugging and monitoring" [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). If producers should wait, make them wait *before* `execute`, with a semaphore, as below.

**Why an unbounded queue hides overload.** With an unbounded queue `offer` never fails, so the handler is never called for saturation, and the pool accepts work at any rate. In the lab, a fixed pool of two blocked threads accepts 10,000 further tasks without an exception or a handler call, holds all 10,000 in its queue with `Integer.MAX_VALUE - 10000` capacity left, and never grows past two threads [Lab: UnboundedQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/UnboundedQueueTest.java). Nothing fails; instead, three quantities grow together. *Latency:* a task that joins behind N queued tasks waits until those N have been processed, so at a throughput of X tasks per second it waits about N ÷ X seconds before it starts. This is Little's Law, L = λ·W (the average number of items in a stable system equals the arrival rate times the average time each spends there), applied to the queue: W = L ÷ λ, and in a queue that drains at the pool's throughput, λ is that throughput. For example, 24,000 queued e-mails drained by 10 threads that each send one e-mail per second leave the last one waiting about 24,000 ÷ 10 = 2,400 s, the 40 minutes of [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)'s sale; when arrivals exceed throughput, N keeps growing and so does W, without a limit. *Memory:* every queued task holds what it captured (an order, a request body), so the heap fills at the rate of the backlog ([Q12.26](12-concurrency-locks-atomics-collections.md#q12-26) is that incident with a hand-written producer). *Lost work on restart:* everything in the queue lives only in memory. And by the time the queue's latency is visible, the users have already felt it. A bounded queue turns all three into one early, visible event: a rejection, at a known backlog.

**Back-pressure, rate limiting and load shedding.** Three different answers to "work arrives faster than we can do it", often confused:
- **Back-pressure** slows the producer down to the consumer's pace: the producer waits (a full bounded queue's `put`, a semaphore's `acquire`) or does the work itself (`CallerRunsPolicy`). It needs a producer that *can* wait, such as a batch reader, a message consumer that stops polling, or a scheduler. Nothing is lost, and the delay moves upstream, all the way to whoever can absorb it (a broker holds messages; a user does not want to).
- **Rate limiting** caps the rate at which work is admitted, whatever the consumer's current state (100 requests per second per client), usually at the edge of a service. It protects a resource from a known budget and is fair between clients, but it does not react to the consumer slowing down ([42](42-resilience-patterns.md) for limiters).
- **Load shedding** refuses work early, cheaply and explicitly when the system is saturated (`AbortPolicy` mapped to `503 Service Unavailable`, a timed `tryAcquire` that gives up), so that the work the system does accept still finishes within its deadline. It loses work by design, so it suits requests the client can retry.

Inside one process, the tools are a bounded queue plus a policy, and a `Semaphore` in front of the pool. A `Semaphore`'s `acquire` "acquires a permit from this semaphore, blocking until one is available, or the thread is interrupted", and its timed `tryAcquire` waits at most the given time [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html) ([12 §11](12-concurrency-locks-atomics-collections.md#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger) for the mechanism). So one semaphore gives both behaviors: `acquire` is back-pressure, `tryAcquire(timeout)` is back-pressure up to a deadline and then shedding. The permit is released by the pool thread when the task ends, which a `Semaphore` allows: "there is no requirement that a thread that releases a permit must have acquired that permit by calling `acquire`" [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html). The Code below builds this. Across services, back-pressure needs a protocol (a broker's consumer lag, HTTP 429 and 503 with `Retry-After`, gRPC flow control), which is [40](40-distributed-systems-fundamentals.md)'s; reactive streams make demand explicit with `request(n)`, which is [19](19-spring-reactive-webflux.md)'s.

**A bounded pipeline as the worked design.** A service that uploads a large file in chunks has a fast producer (reading chunks from disk) and slow consumers (uploads over the network). Without a bound, the reader loads the whole file into memory while uploads crawl. The design: one reader thread, N uploader threads, and a bounded hand-off between them (a semaphore of N + k permits in front of an N-thread pool, or a bounded `BlockingQueue` the uploaders take from), so that at most N + k chunks are in memory and the reader waits when uploads are slow. Failed uploads are retried after a delay on a scheduler instead of by sleeping in an uploader ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)), with a maximum number of attempts, and progress (which chunks are done) is written somewhere durable so a restart resumes instead of starting over ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)'s `shutdownNow` list is the in-process half of that). [Ex13.3](#ex13-3) builds and tests it; the system-design version with object storage and multipart uploads is [53](53-system-design-method-and-cases.md)'s.

**Spring's layer.** `ThreadPoolTaskExecutor` passes its `rejectedExecutionHandler` to the `ThreadPoolExecutor` it builds; the field defaults to a `new ThreadPoolExecutor.AbortPolicy()`, and `setRejectedExecutionHandler(null)` also falls back to `AbortPolicy` [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java). Its `execute` and `submit` methods catch the JDK's `RejectedExecutionException` and throw Spring's `TaskRejectedException`, which extends `RejectedExecutionException` [Src: spring-core 7.0.10, TaskRejectedException](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/TaskRejectedException.java), carrying the executor and the task [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java). So the policies above behave identically under Spring, and `@Async` callers see the exception as soon as a bounded executor is full ([§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults) for Boot's default, unbounded, queue).

### Code

The first example is the semaphore in front of a pool, the in-process back-pressure tool. The approach: count tasks in flight (queued or running) with permits, take a permit before handing a task to the executor, and give it back exactly once, whatever happens to the task.

1. `submit` calls `acquire`, so a producer that finds no permit waits, parked, until a task ends; `trySubmit` waits at most a bound and returns `false`, which the caller turns into shedding (a 503, a retry later).
2. `dispatch` wraps the task so that the permit is released in a `finally` on the pool thread, also when the task throws.
3. If the executor refuses the task (it was shut down, or its own bound is smaller), `dispatch` releases the permit at once and rethrows: a permit that a failure path forgets is exactly the leak of [Q12.29](12-concurrency-locks-atomics-collections.md#q12-29).
4. The bound must fit inside the pool's queue: a worker releases its permit before it is free to take the next task, so for an instant every permitted task may be waiting in the queue.

```java
package dev.interview.concurrency.m13.s04;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

// Back-pressure in front of an executor (M13 §4): at most maxInFlight tasks are queued or running at once. A producer
// that finds no permit waits (submit) or waits up to a bound and then gives up (trySubmit), instead of failing or
// filling an unbounded queue. With maxInFlight no larger than the pool's queue capacity the pool never has to reject:
// a worker gives its permit back before it is free to take the next task, so for a moment every permitted task may be
// waiting in the queue (threads plus capacity is not enough). Every permit is released exactly once: when the task
// ends, however it ends, or at once when the executor refuses the task (the leak of 12's Q12.29 is a permit that a
// failure path never gives back).
public final class BoundedSubmitter {

    private final Executor executor;
    private final Semaphore permits;

    public BoundedSubmitter(Executor executor, int maxInFlight) {
        if (maxInFlight < 1) {
            throw new IllegalArgumentException("maxInFlight must be at least 1: " + maxInFlight);
        }
        this.executor = Objects.requireNonNull(executor, "executor");
        this.permits = new Semaphore(maxInFlight);
    }

    // Blocks the producer until a permit is free: the producer slows to the pool's pace.
    public void submit(Runnable task) throws InterruptedException {
        permits.acquire();
        dispatch(task);
    }

    // Waits at most maxWait for a permit; false means the task was not accepted (shed it, or tell the client to retry).
    public boolean trySubmit(Runnable task, Duration maxWait) throws InterruptedException {
        if (!permits.tryAcquire(maxWait.toNanos(), TimeUnit.NANOSECONDS)) {
            return false;
        }
        dispatch(task);
        return true;
    }

    public int availablePermits() {
        return permits.availablePermits();
    }

    private void dispatch(Runnable task) {
        try {
            executor.execute(() -> runAndRelease(task));
        } catch (RuntimeException rejected) {
            permits.release(); // the task will never run, so its permit must come back now
            throw rejected;
        }
    }

    private void runAndRelease(Runnable task) {
        try {
            task.run();
        } finally {
            permits.release();
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s04/BoundedSubmitter.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s04/BoundedSubmitter.java)</sub>

In the lab, with a fixed pool of 2 threads and 3 permits, three blocked tasks take every permit (two run, one queued); a fourth producer then sits in `WAITING` inside `acquire` instead of failing, and its task runs once the first tasks are released; `trySubmit` with no permit free returns `false` after its bound and the task never runs; a task that throws and a submission to a shut-down pool both give their permit back; and with 4 permits in front of a 2-thread pool with an `ArrayBlockingQueue` of 4 and `AbortPolicy`, eight producers submitting 50 tasks each complete all 400 with no rejection, in 20 of 20 repetitions [Lab: BoundedSubmitterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/BoundedSubmitterTest.java).

The second example is the policy for work that may be dropped, written so that the drop is never silent. The approach: count each rejection, cancel the dropped task if it is a `Future`, and never run it on the caller.

1. A `LongAdder` counts drops; it is cheap under contention ([12 §7](12-concurrency-locks-atomics-collections.md#7-contention-longadder-striping-and-false-sharing-contended)) and is what a metrics gauge reads.
2. If the rejected `Runnable` is a `Future` (it came from `submit`), `cancel(false)` completes it, so a caller waiting on it gets `CancellationException` at once instead of waiting forever.
3. The handler neither throws nor runs the task: the caller's latency stays independent of the pool's.

```java
package dev.interview.concurrency.m13.s04;

import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.LongAdder;

// A rejection policy for work that may be dropped under overload, without the two faults of DiscardPolicy (M13 §4):
// every dropped task is counted, so the loss shows up on a dashboard, and a dropped submit()ted task is cancelled, so
// a caller waiting on its Future gets a CancellationException instead of waiting forever. The calling thread never
// runs the task and never blocks: shedding keeps the caller's latency independent of the pool's.
public final class SheddingPolicy implements RejectedExecutionHandler {

    private final LongAdder shed = new LongAdder();

    @Override
    public void rejectedExecution(Runnable task, ThreadPoolExecutor pool) {
        shed.increment();
        if (task instanceof Future<?> future) {
            future.cancel(false); // the task never started: completing its Future releases whoever waits on it
        }
    }

    public long shedCount() {
        return shed.sum();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s04/SheddingPolicy.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s04/SheddingPolicy.java)</sub>

In the lab, three tasks rejected by a saturated pool with `SheddingPolicy` give a count of 3 and none of them runs, and a `submit`ted task that is shed returns a `Future` that is already cancelled, whose `get()` throws `CancellationException` without waiting [Lab: SheddingPolicyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/SheddingPolicyTest.java). Compare `DiscardPolicy` on the same pool:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java
@Test
@DisplayName("M13 §4 · a submitted task that DiscardPolicy drops leaves a Future that never completes")
void discardedSubmitNeverCompletes() throws InterruptedException {
    ThreadPoolExecutor pool = SmallPools.oneThread(1, new ThreadPoolExecutor.DiscardPolicy());
    CountDownLatch release = new CountDownLatch(1);
    Future<?> dropped;
    try {
        SmallPools.saturate(pool, release);
        dropped = pool.submit(() -> {});
    } finally {
        release.countDown();
        Pools.shutdownAndAwait(pool);
    }
    // The pool has terminated, so nothing can ever run the FutureTask: it reports RUNNING ("has not completed")
    // for good, and a caller without a timeout would wait forever.
    assertThat(pool.isTerminated()).isTrue();
    assertThat(dropped.isDone()).isFalse();
    assertThat(dropped.state()).isEqualTo(Future.State.RUNNING);
    assertThatThrownBy(() -> dropped.get(50, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
}
```

`SmallPools` builds the one-thread pools of these tests and fills them with tasks blocked on a latch ([SmallPools.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/SmallPools.java)). [Q13.09](#q13-09) compares the four policies, and [Q13.10](#q13-10) asks where back-pressure, rate limiting and shedding each belong; [Ex13.1](#ex13-1) adds an overflow strategy to a pool factory.

### Failure modes and operations

- **An unhandled `RejectedExecutionException` becomes a 500.** `AbortPolicy` throws an unchecked exception that no signature announces [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java), so the first saturation of a newly bounded pool surfaces as generic errors in whatever called `execute`. Fix: catch it at the boundary that can decide (map it to `503` with `Retry-After`, or to a "try again later" response), and count it. Observability: a rejection counter per pool name, and an alert on any non-zero rate for pools that should never reject.
- **Silent data loss with `DiscardPolicy` or `DiscardOldestPolicy`.** Neither reports, and the pool's completed count does not record the drop [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java); the loss is found weeks later from business data. Fix: a counting policy ([`SheddingPolicy`](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s04/SheddingPolicy.java)) and a dashboard panel for it.
- **Callers hanging on dropped futures.** A `submit`ted task that a discard policy drops, or that `DiscardOldestPolicy` evicts, leaves a `Future` that never completes [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java); a `get()` without a timeout blocks its thread forever, and under load those blocked threads are the next pool exhaustion ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)). Fix: cancel in the policy ([Lab: SheddingPolicyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/SheddingPolicyTest.java)), and give every `get` a timeout.
- **`CallerRunsPolicy` on the wrong thread.** On a request thread it adds the task's duration to the request's latency; on an event-loop or a message-listener thread it stalls every connection or partition that thread serves; on a pool thread that submits to its own saturated pool, the worker runs the new task inline instead of taking the queued work it was waiting to reach. The Production scenario below is the incident. Fix: use it only where the producer is a thread whose slowing down is the goal (a batch reader, a scheduler).
- **Work dropped at shutdown without a trace.** After `shutdown`, `CallerRunsPolicy`, `DiscardPolicy` and `DiscardOldestPolicy` all drop new tasks silently [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java). During a rolling deploy, the requests still arriving at a stopping instance lose their background work. Fix: stop accepting traffic before stopping the pool (readiness probe first, [49](49-containers-kubernetes-and-aws.md)), and keep work that must survive in a durable queue.
- **A blocking rejection handler.** A handler that `put`s into the queue strands tasks in a terminated pool [Lab: BlockingHandlerTrapTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/BlockingHandlerTrapTest.java) and blocks callers without a bound while the pool is saturated. Fix: a semaphore before `execute`, with a timed acquire.
- **Under load, unbounded queues fail late and all at once.** Queue time grows as backlog ÷ throughput (Little's Law above), memory grows with the backlog, and the first visible symptom is latency or an `OutOfMemoryError`, not an error at submission [Lab: UnboundedQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/UnboundedQueueTest.java). What bounds it: a queue capacity chosen from the latency budget (capacity ≈ acceptable wait × throughput), and an alert on the age of the oldest queued task.

> [!IMPORTANT]
> **Production scenario: `CallerRunsPolicy` turned the HTTP threads into batch workers.** *As the interviewer frames it:* "Every API call in our order service writes an audit event through a small pool: 4 threads, a queue of 1,000, `CallerRunsPolicy`, because the audit trail is mandatory and must never lose events. Yesterday the audit database had a slow hour, writes went from 5 ms to 2 s, and the order API's p99 went from 80 ms to over 2 seconds, then requests started timing out at the load balancer, even for endpoints that never touch the order database. CPU was low. Why did a slow audit store take down the whole API, and what do you change?"
> **Reasoning.** The audit store slowing down should only have slowed audit writes. What connects it to every endpoint is the rejection policy: 4 threads at 2 s per write process 2 events per second, the queue of 1,000 fills within seconds at API traffic rates, and from then on `CallerRunsPolicy` makes the thread that called `execute` run the audit write itself [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java) [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java). That thread is a request thread of the servlet container, so each request now includes a 2 s audit write; the container's request pool fills with threads doing audit work, and requests for unrelated endpoints wait for a free request thread, which explains the slowdown everywhere with idle CPU. Evidence: a thread dump during the incident with most request threads (`http-nio-…-exec-N`) inside the audit writer's JDBC call, with `ThreadPoolExecutor$CallerRunsPolicy.rejectedExecution` and `ThreadPoolExecutor.execute` below the audit frames in their stacks ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)); the audit pool's metrics flat at 4 active threads with a full queue; the container's busy-thread metric at its maximum. Fix: decide what "must never lose events" means. If it means durability, the in-memory queue never gave it (a restart loses up to 1,000 events), so write audit events to a durable outbox in the same transaction as the order, or to a broker, and let a separate consumer move them to the audit store at its own pace ([43](43-distributed-transactions-and-data-patterns.md) for the outbox). If an in-memory path stays, replace `CallerRunsPolicy` with a policy that sheds and counts (and spills to a local durable buffer if the business requires it), so the request thread never does audit work, and put a timeout on the audit write itself ([42](42-resilience-patterns.md)). Prevention: choose the policy per caller (`CallerRunsPolicy` only where the caller's slowing down is the intended effect, never on request or event-loop threads), alert on rejections and on queue-full time per pool, and load-test with a slowed dependency.

### Best practices and anti-patterns

- **Choose the rejection policy explicitly for every pool, from what the caller can do**, because the default (`AbortPolicy`) is right only if every caller handles `RejectedExecutionException`, and the three others each lose or delay work in a way that must be a decision.
- **Make every drop visible: count rejections per pool, and cancel dropped `Future`s**, because the JDK's discard policies record nothing and leave `submit` callers waiting forever.
- **Put back-pressure before `execute` (a `Semaphore` with a timed acquire), not inside a rejection handler**, because a handler that blocks bypasses the pool's checks and is also called at shutdown.
- **Size a semaphore in front of a pool no larger than the pool's queue capacity**, because a worker releases its permit before it can take the next task, so threads plus capacity can still be rejected under concurrency.
- **Use `CallerRunsPolicy` only when the submitting thread is one you want slowed down** (a batch reader, a scheduler thread), because on a request or event-loop thread it moves the pool's slowness into every unrelated request.
- **Bound queues from the latency budget: capacity ≈ acceptable queue wait × the pool's throughput**, because that is the backlog whose last task still starts in time (Little's Law); a larger queue only delays the rejection past the point where the result is useful.
- **Map rejection to a retryable answer at the edge** (`503` with `Retry-After`, a negative acknowledgement to the broker), because the client or the broker is where waiting is cheap.
- **Anti-pattern: `DiscardPolicy` to "stop the exceptions"**, because it trades a visible error for invisible data loss.
- **Anti-pattern: a bigger queue as the fix for rejections**, because it adds queueing latency and memory and moves the same rejection later, when the work is already too old to matter.
- **Security:** a pool fed by external input with an unbounded queue, or with `CallerRunsPolicy` on request threads, lets a client who controls the request rate exhaust memory or every request thread; bound the queue, shed with a cheap rejection, and rate-limit per client at the edge ([42](42-resilience-patterns.md)), because an overload that is accepted costs more than one that is refused.

### Misconceptions and traps

- **"`CallerRunsPolicy` never loses tasks."** Correction: after `shutdown` it discards the task without running it or throwing [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java) [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Why it exists: the class Javadoc's summary of the four policies describes the shutdown case only for `DiscardOldestPolicy`; the shutdown clause of `CallerRunsPolicy` is in its own Javadoc.
- **"A bigger queue is safer."** Correction: a bigger queue delays the rejection and adds backlog ÷ throughput of waiting to every task behind it, plus the memory the tasks hold; an unbounded one never rejects at all [Lab: UnboundedQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/UnboundedQueueTest.java). Why it exists: in a quiet environment the queue is always short, so a larger capacity looks free.
- **"Back-pressure and rate limiting are the same thing."** Correction: back-pressure follows the consumer's actual pace and makes the producer wait; rate limiting enforces a fixed budget whatever the consumer is doing; shedding refuses work. They solve different problems and are often combined. Why it exists: all three reduce the incoming rate, and some libraries put them under one "throttling" name.
- **"`DiscardPolicy` only loses the task."** Correction: with `submit` it also leaves the caller a `Future` that never completes, so a `get()` without a timeout hangs [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java) [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java). Why it exists: the policy's documentation is written in terms of `execute`, where nobody holds a future.
- **"`DiscardOldestPolicy` drops the oldest task."** Correction: it drops the head of the queue, "the next task that the executor would otherwise execute", which is the oldest only in a FIFO queue, and it retries `execute`, which can reject again [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Why it exists: the class name; almost every pool uses a FIFO queue.
- **"The rejection handler runs on a pool thread."** Correction: it runs inside `execute`, on the submitting thread, which is why `CallerRunsPolicy` can run the task there and why a slow handler slows the caller [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java) [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java). Why it exists: "the pool rejects" sounds like something the pool does on its own threads.
- **"A fixed thread pool rejects when it is overloaded."** Correction: its queue is unbounded, so it rejects only after shutdown; overload becomes backlog [Lab: UnboundedQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/UnboundedQueueTest.java). Why it exists: it has a fixed number of threads, which reads as a fixed capacity.

Drilled in [Q13.07](#q13-07), [Q13.09](#q13-09) and [Q13.10](#q13-10); built in [Ex13.1](#ex13-1) and [Ex13.3](#ex13-3).

## 5. Sizing pools: CPU-bound vs I/O-bound work, separate pools and what to measure
### The problem it solves

Two teams in the same company size their pools on the same day and both get it wrong. The reporting team renders charts, pure computation, and gives its pool 200 threads "to be safe" on an 8-core machine; the reports get no faster than with 8 threads, and the rest of the service slows down, because 200 runnable threads now take turns on 8 cores. The integration team calls a partner API that takes about 200 ms to answer and does almost no work of its own, and gives its pool 8 threads "one per core"; the service tops out at 40 calls per second while the CPU sits at 5%, and the queue in front of the pool grows every afternoon.

Both teams asked the same question, "how many threads?", without asking first what the threads spend their time doing. A thread that computes needs a core for all of its time, so more threads than cores add only switching. A thread that waits on a socket needs a core only for a sliver of its time, so many threads can share each core, until the thing they wait on runs out first. This section turns that into a starting number for each kind of work, derives the formula from Little's Law so that you can rebuild it in an interview instead of memorizing it, explains why the downstream limit usually decides, and shows why each workload gets its own pool, with a name and the metrics that tell you whether the number was right.

### Mental model

Think of the clerks of [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive) again, and of the desks they work at. There are only as many desks as cores. A clerk who fills in forms needs a desk the whole time: hire more clerks than desks and they stand around taking turns, and every change of clerk at a desk costs a little time. A clerk who phones a supplier and waits on hold needs a desk only to dial and to write down the answer; while on hold, the clerk can stand in the corridor, and another clerk can use the desk. So a counter that mostly phones can employ many clerks per desk.

How many? Count how much of each call is spent at the desk and how much on hold. If every call is 1 minute at the desk and 9 on hold, each desk can keep 10 clerks busy. But the supplier has only so many phone lines: if it answers 20 calls at a time, the 21st clerk waits for a line, not for a desk, and hiring a 100th clerk only lengthens the line at the supplier's switchboard. And if the forms clerks and the phone clerks share one team, a slow supplier keeps every clerk on hold, and nobody fills in forms.

That picture holds the whole section: desks are cores, "at the desk" is compute time, "on hold" is wait time, the phone lines are the downstream limit, and the separate teams are separate pools.

### How it actually works

**CPU-bound work: about one thread per available processor.** A task that never waits can use a core for its whole life, so the pool's useful size is the number of cores the JVM may use: `Runtime.availableProcessors()` "returns the number of processors available to the Java virtual machine", is "never smaller than one", and "may change during a particular invocation of the virtual machine", so "applications that are sensitive to the number of available processors should therefore occasionally poll this property" [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java). In a container, HotSpot computes that number from the CPU limits it reads, not from the host's cores ([Q10.28](10-jvm-performance-and-troubleshooting.md#q10-28) covers what it reads and how it rounds). In the lab, `PoolSizing.forCpuBound()` returns exactly `availableProcessors()`, and a child JVM started with `-XX:ActiveProcessorCount=2` or `=16` reports that count, and with it the CPU-bound size, as 2 or 16 [Lab: PoolSizingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolSizingTest.java) [Lab: ProcessorCountTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/ProcessorCountTest.java). More threads than that cannot add parallelism, only switching: the processors are the *n* of Amdahl's Law, and the extra runnable threads wait in the operating system's run queue ([11 §1](11-concurrency-threads-and-jmm.md#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law), "Oversubscription"). Fewer threads than that leave cores idle, unless the rest of the process (request threads, GC threads, other pools) is meant to use them, which is why a CPU-bound pool in a web service is often set a little below the count rather than above it. `ForkJoinPool.commonPool()` follows the same rule with one thread fewer by default, `Math.max(1, availableProcessors() - 1)` [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java), because the thread that starts a parallel stream works too ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)).

**I/O-bound work: the formula, derived from Little's Law.** Little's Law says that in a stable system the average number of items inside equals the arrival rate times the average time each item spends inside, L = λ·W ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure) applied it to a queue). Apply it to the pool's threads. Let *C* be the CPU time one task needs (compute), *W* the time it spends waiting (on a socket, a disk, a lock), *N* the number of cores, and *U* the share of those cores you want this pool to keep busy (1.0 for "all of them").
1. Each task occupies a core for *C*, so *N* cores at utilization *U* complete at most λ = *N* · *U* ÷ *C* tasks per second.
2. Each task occupies a thread for *C* + *W*.
3. By Little's Law, the number of threads busy at that rate is λ · (*C* + *W*) = *N* · *U* · (*C* + *W*) ÷ *C*.

So threads ≈ *N* · *U* · (1 + *W* ÷ *C*). With *W* = 0 it gives back *N* · *U*, the CPU-bound case; the ratio *W* ÷ *C*, not the absolute latency, decides how many threads share a core. In the lab, `PoolSizing.forIoBound` implements the formula (rounded up), `fromLittlesLaw` implements L = λ·W, and the test checks that the two agree on the worked case below: 8 cores × 1.0 ÷ 10 ms = 800 tasks per second, times 100 ms each, is 80 threads either way [Lab: PoolSizingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolSizingTest.java). Worked numbers, each one a row of that test:

| Cores *N* | Utilization *U* | Wait *W* | Compute *C* | *W* ÷ *C* | Threads ≈ *N*·*U*·(1 + *W*÷*C*) | What it describes |
|---|---|---|---|---|---|---|
| 8 | 1.0 | 0 ms | 10 ms | 0 | 8 | pure computation: one per core |
| 8 | 1.0 | 90 ms | 10 ms | 9 | 80 | a remote call that waits 9 times as long as it computes |
| 8 | 0.5 | 90 ms | 10 ms | 9 | 40 | the same calls, leaving half the CPU to the rest of the service |
| 4 | 0.75 | 50 ms | 5 ms | 10 | 33 | 4 × 0.75 × 11 = 33 |
| 2 | 1.0 | 90 ms | 10 ms | 9 | 20 | the second row on a 2-CPU container |
| 16 | 1.0 | 190 ms | 10 ms | 19 | 320 | a slower downstream: 20 threads per core |

*W* and *C* are measured, not guessed. A trace shows how long each call waited on its dependency; CPU time per task comes from a profiler or from `ThreadMXBean.getCurrentThreadCpuTime()`, which "returns the total CPU time for the current thread in nanoseconds" [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html#getCurrentThreadCpuTime()). The formula also assumes the waits overlap freely, which is true only until something else is full.

**The downstream limit usually wins.** The formula answers "how many threads keep the CPU busy?", but an I/O-bound pool rarely runs out of CPU first. Its tasks wait on a resource with its own capacity: a database connection pool of 20, a partner who accepts 50 concurrent requests, a message broker's partition count. Little's Law applies to that resource too: a partner that answers in 200 ms and accepts 50 calls at a time can complete at most 50 ÷ 0.2 s = 250 calls per second, however many threads call it. Threads beyond the downstream limit do not raise throughput; they wait for a connection or a permit instead of for a reply, they hold their stack and their request while they wait, and they turn the dependency's limit into timeouts inside the connection pool ([22](22-jdbc-and-connection-pooling.md) sizes that pool and explains why it should stay small). So the useful pool size is the smaller of the formula's result and the downstream limit, which the lab's `capToDownstream` expresses as `min(computed, limit)` [Lab: PoolSizingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolSizingTest.java). In the integration team's example, *C* ≈ 2 ms and *W* ≈ 200 ms on 8 cores gives 8 × 101 = 808 threads by the formula, and a partner quota of 50 makes 50 the real answer. This is also why the number is a starting point: run a load test at the expected peak, watch the pool and the dependency, and adjust.

**Separate pools per workload.** When two kinds of work share one pool, the slower one decides how fast both go: if the partner slows down, its calls hold every thread, and catalog lookups that never touch the partner queue behind them. In the lab, a shared 2-thread pool with both threads inside slow partner calls holds a catalog task in its queue, not done, until the partner calls return; with one pool per dependency, a saturated "partner" pool (2 threads busy, queue full, the next call rejected) does not stop the "catalog" pool from completing 100 tasks while every partner thread is still waiting, in 20 of 20 repetitions [Lab: PoolIsolationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolIsolationTest.java). This is the bulkhead pattern: one compartment floods, the ship stays up ([42](42-resilience-patterns.md) covers it across a service, with semaphores and timeouts). Each pool is sized from its own *W* ÷ *C* and its own downstream limit, bounded and given a rejection policy ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)), and named, so a thread dump shows which workload is stuck: the lab's pools name their threads `partner-1`, `partner-2` [Lab: PoolIsolationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolIsolationTest.java), using the thread factory of [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads). The cost is idle capacity: each pool's threads cannot help the others, so separate pools only where a workload has its own dependency or its own latency budget.

**What to measure per pool.** A size is right only if the metrics say so under real load. The numbers per pool, all available from `ThreadPoolExecutor` ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)) except the last two:
- *active threads* against the maximum: a pool that sits at its maximum is saturated, one that never gets near it is oversized;
- *queue size* and *remaining capacity*: a queue that grows means arrivals exceed throughput;
- *queue wait time* (from submission to start): the latency the pool adds, which Little's Law predicts as backlog ÷ throughput;
- *completed tasks* as a rate: the pool's throughput;
- *rejections*: overload made visible ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)'s counting policy).

Micrometer's `ExecutorServiceMetrics` binds most of these. For a `ThreadPoolExecutor` it registers `executor.completed` (a function counter over `getCompletedTaskCount`), and gauges `executor.active`, `executor.queued`, `executor.queue.remaining`, `executor.pool.size`, `executor.pool.core` and `executor.pool.max`, each tagged with the executor's name; the `ExecutorService` returned by `ExecutorServiceMetrics.monitor(...)` wraps every task so that it also records two timers, `executor` for the run time and `executor.idle`, started when the task is wrapped and stopped when it starts running, which is the queue wait [Src: Micrometer 1.17.2, ExecutorServiceMetrics](https://github.com/micrometer-metrics/micrometer/blob/v1.17.2/micrometer-core/src/main/java/io/micrometer/core/instrument/binder/jvm/ExecutorServiceMetrics.java) [Src: Micrometer 1.17.2, TimedExecutorService](https://github.com/micrometer-metrics/micrometer/blob/v1.17.2/micrometer-core/src/main/java/io/micrometer/core/instrument/internal/TimedExecutorService.java) [Src: Micrometer 1.17.2, TimedRunnable](https://github.com/micrometer-metrics/micrometer/blob/v1.17.2/micrometer-core/src/main/java/io/micrometer/core/instrument/internal/TimedRunnable.java). It registers no rejection counter, so rejections are counted by the policy itself. Naming, dashboards and alerts on these meters are [44](44-observability-logging-metrics-slos.md)'s.

**The memory side of "more threads".** Each platform thread reserves a full stack (`-Xss`, 1024 KB on Linux/x64 by default) [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html) but commits only the pages it uses, so an idle thread costs far less than its reservation, and a pool that grows with load still grows the process's native memory with it ([10 §10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking) measured it). Past the operating system's or the container's limit on threads, starting one more fails with `OutOfMemoryError: unable to create native thread` ([10 §9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means)). That is what a thread per task or a `newCachedThreadPool` with slow tasks runs into: one new thread for every task that arrives while the others still wait ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive) showed the cached pool's unbounded maximum; [Q13.11](#q13-11) is that incident).

**Virtual threads change the thread cost, not the downstream.** A virtual thread per task removes the reason to limit threads for blocking work, because a waiting virtual thread does not hold a platform thread; it does not add a single connection or partner permit, so the downstream limit still needs a bound, typically a semaphore ([14](14-concurrency-virtual-threads.md)).

### Code

The sizing code is arithmetic, kept in one place so that every pool's number has a written reason. The approach: one method per rule, each checking that its inputs make sense, each rounding up so that a fraction of a thread becomes a whole one.

1. `forCpuBound` reads the processor count the JVM sees at the moment of the call.
2. `forIoBound` computes *N* · *U* · (1 + *W* ÷ *C*) from two durations, so the inputs are the measured times, not a ratio someone guessed.
3. `fromLittlesLaw` gives the same answer from a throughput and a time per task, the form to use when you know the request rate rather than the CPU time.
4. `capToDownstream` applies the limit of the resource the tasks wait on.

```java
package dev.interview.concurrency.m13.s05;

import java.time.Duration;

// Starting points for pool sizes (M13 §5), as plain arithmetic. A CPU-bound pool gets one thread per processor the
// JVM sees. An I/O-bound pool gets cores × target utilization × (1 + wait ÷ compute), which is Little's Law applied
// to the threads: the cores can finish cores × utilization ÷ compute tasks per second, and each task holds a thread
// for compute + wait. Either result is then capped by the limit of the resource the tasks wait on (a connection
// pool, a partner's concurrency quota), and checked under load: these are starting points, not answers.
public final class PoolSizing {

    private static final double ROUNDING_SLACK = 1e-9;

    private PoolSizing() {}

    // One thread per processor available to this JVM (container-aware; it can change while the JVM runs).
    public static int forCpuBound() {
        return Runtime.getRuntime().availableProcessors();
    }

    public static int forIoBound(int cores, double targetUtilization, Duration waitPerTask, Duration computePerTask) {
        requirePositive(cores, "cores");
        if (!(targetUtilization > 0 && targetUtilization <= 1)) {
            throw new IllegalArgumentException("targetUtilization must be in (0, 1]: " + targetUtilization);
        }
        if (waitPerTask.isNegative() || !computePerTask.isPositive()) {
            throw new IllegalArgumentException(
                    "wait must be >= 0 and compute > 0: " + waitPerTask + ", " + computePerTask);
        }
        double waitToCompute = (double) waitPerTask.toNanos() / computePerTask.toNanos();
        return roundUp(cores * targetUtilization * (1 + waitToCompute));
    }

    // Little's Law: items in the system = arrival rate × time each item spends there.
    public static int fromLittlesLaw(double tasksPerSecond, Duration timePerTask) {
        if (!(tasksPerSecond > 0) || !timePerTask.isPositive()) {
            throw new IllegalArgumentException("rate and time must be positive: " + tasksPerSecond + ", " + timePerTask);
        }
        return roundUp(tasksPerSecond * timePerTask.toNanos() / 1e9);
    }

    // More threads than the resource they wait on only moves the queue into that resource.
    public static int capToDownstream(int poolSize, int downstreamLimit) {
        requirePositive(poolSize, "poolSize");
        requirePositive(downstreamLimit, "downstreamLimit");
        return Math.min(poolSize, downstreamLimit);
    }

    private static int roundUp(double threads) {
        return Math.max(1, (int) Math.ceil(threads - ROUNDING_SLACK));
    }

    private static void requirePositive(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be at least 1: " + value);
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s05/PoolSizing.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s05/PoolSizing.java)</sub>

`ROUNDING_SLACK` keeps a result such as 80.00000000001, which floating point can produce from an exact 80, from rounding up to 81. Every row of the table above is a case of [PoolSizingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolSizingTest.java), which also checks that `fromLittlesLaw(400, 100 ms)` keeps 40 in flight and that inputs outside the formula's domain (zero cores, a utilization above 1, zero compute time) are refused.

The second example shows why a number computed from the core count is fragile. A child JVM runs the computation that a service would run at start-up, once with 2 processors and once with 16:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/ProcessorCountTest.java
@ParameterizedTest(name = "-XX:ActiveProcessorCount={0}")
@CsvSource({"2, 20", "16, 160"})
@DisplayName(
        "M13 §5 · availableProcessors follows -XX:ActiveProcessorCount in a child JVM, and so does every size derived from it")
void sizesFollowTheProcessorCountTheJvmSees(int processors, int ioPool) throws IOException, InterruptedException {
    ChildJvm.Result result =
            ChildJvm.run(ProcessorCountProbe.class, Map.of(), List.of("-XX:ActiveProcessorCount=" + processors));

    assertThat(result.exitCode()).isZero();
    assertThat(result.lines()).contains("processors=" + processors, "cpuPool=" + processors, "ioPool=" + ioPool);
}
```

The probe prints `availableProcessors()`, `forCpuBound()` and `forIoBound(processors, 1.0, 90 ms, 10 ms)` ([ProcessorCountProbe.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/ProcessorCountProbe.java)). The CPU-bound size following the processor count is correct. The I/O-bound size following it is the trap of the Production scenario below: the work waited 90 ms per call on both machines, but the pool went from 160 threads to 20 only because the JVM saw fewer cores. For I/O-bound pools, *N* belongs in the formula only when the CPU really is the limit; otherwise the size comes from the downstream limit and the latency budget, written in configuration.

The isolation test is the third example: two named pools, one saturated by blocked "partner" calls, the other completing its work.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolIsolationTest.java
ThreadPoolExecutor partnerPool = BoundedPools.create("partner", 2, 2, 2, KEEP_ALIVE, (task, failure) -> {});
ThreadPoolExecutor catalogPool =
        BoundedPools.create("catalog", 2, 2, FAST_TASKS, KEEP_ALIVE, (task, failure) -> {});
CountDownLatch partnerAnswers = new CountDownLatch(1); // the slow dependency answers only when the test says so
try {
    saturate(partnerPool, partnerAnswers);
    assertThatThrownBy(() -> partnerPool.execute(new BlockingTask(partnerAnswers)))
            .isInstanceOf(RejectedExecutionException.class);

    CountDownLatch catalogDone = new CountDownLatch(FAST_TASKS);
    for (int i = 0; i < FAST_TASKS; i++) {
        catalogPool.execute(catalogDone::countDown);
    }

    assertThat(catalogDone.await(10, TimeUnit.SECONDS)).isTrue();
    // Every catalog task finished while every partner thread is still waiting on its dependency.
    assertThat(partnerPool.getActiveCount()).isEqualTo(2);
    assertThat(partnerPool.getQueue()).hasSize(2);
    assertThat(partnerPool.getCompletedTaskCount()).isZero();
} finally {
    partnerAnswers.countDown();
    Pools.shutdownAndAwait(partnerPool);
    Pools.shutdownAndAwait(catalogPool);
}
```

`BoundedPools` is [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)'s factory (named threads, a bounded queue, `AbortPolicy`). The catalog pool's queue holds all 100 tasks on purpose: the first version of this test gave it a queue of 50, and the loop that submits 100 tasks outran the two threads and was rejected, which is [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)'s lesson about bounded queues showing up in a test. The test asserts only counts and completion, never how long anything took. [Q13.12](#q13-12) asks for the formula and the downstream argument, [Q13.13](#q13-13) for the pool layout and its metrics; [Ex13.1](#ex13-1) builds a pool factory whose sizes come from a spec, and [Ex13.2](#ex13-2) gives each downstream call an injected executor.

### Failure modes and operations

- **A CPU-bound pool much larger than the cores.** More runnable threads than processors add context switches and cache misses and no parallelism ([11 §1](11-concurrency-threads-and-jmm.md#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)); the symptom is high CPU with throughput no better than at the processor count, and a run queue longer than the core count. Fix: size from `availableProcessors()` [Lab: PoolSizingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolSizingTest.java), and keep blocking calls out of that pool so the small size stays right.
- **One pool for CPU work and I/O work.** Sized for the I/O, it oversubscribes the CPU whenever the computation peaks; sized for the CPU, it idles while the calls wait; and a slow dependency takes every thread, including the ones the computation needed [Lab: PoolIsolationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolIsolationTest.java). Fix: one pool per kind of work, each sized by its own rule.
- **A pool larger than the connection pool it feeds.** 200 worker threads in front of 20 database connections give 180 threads waiting for a connection; latency grows inside the connection pool, its acquisition timeouts fire, and the database sees no more load than before. Observability: the connection pool's "pending" or "waiting threads" metric above zero while the executor's active count is at its maximum. Fix: cap the executor at the downstream limit [Lab: PoolSizingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolSizingTest.java), and size the connection pool itself as [22](22-jdbc-and-connection-pooling.md) explains.
- **Thread explosion.** A thread per task, or a `newCachedThreadPool` in front of slow calls, creates threads as fast as tasks arrive; native memory grows with them, and the end is `unable to create native thread` or a container kill ([10 §9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means), [10 §10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)). Observability: the JVM's live thread count tracking traffic. Fix: a bounded pool with a bounded queue ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)); [Q13.11](#q13-11) is the incident.
- **Sized once, never measured.** A number chosen at launch outlives the latency profile it was chosen for: the downstream gets slower, a cache is added, the instance count doubles. Observability: active threads against the maximum, queue size and queue wait per pool (`executor.active`, `executor.queued`, `executor.idle` with Micrometer [Src: Micrometer 1.17.2, ExecutorServiceMetrics](https://github.com/micrometer-metrics/micrometer/blob/v1.17.2/micrometer-core/src/main/java/io/micrometer/core/instrument/binder/jvm/ExecutorServiceMetrics.java)), reviewed after every change to the dependency or the deployment.

> [!IMPORTANT]
> **Production scenario: the service moved to 2-CPU containers and every pool shrank.** *As the interviewer frames it:* "Our pricing service moved from 16-core VMs to Kubernetes, with a CPU limit of 2 per pod and four pods instead of one VM. Load tests on the VM handled 600 requests per second; now the four pods together top out at about 300, the CPU graphs show each pod at 15%, and p99 latency during the afternoon peak went from 300 ms to 4 seconds. Nothing in the code changed. Where do you look?"
> **Reasoning.** Idle CPU with rising latency says the requests are waiting, not computing, so look for a limit that shrank with the move. The JVM in each pod now reports 2 processors instead of 16 ([Q10.28](10-jvm-performance-and-troubleshooting.md#q10-28)), and any pool sized from `availableProcessors()` at start-up shrank by the same factor: a supplier-call pool written as `availableProcessors() * 10` had 160 threads on the VM and has 20 per pod, 80 in total for the same traffic [Lab: ProcessorCountTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/ProcessorCountTest.java). Each supplier call waits about 250 ms, so by Little's Law 80 threads complete at most 80 ÷ 0.25 s = 320 calls per second, and above that the queue in front of each pool grows and every request waits in it. Evidence: the pool's `executor.pool.max` gauge (or a start-up log line) reading 20 per pod; `executor.active` flat at 20 with `executor.queued` and `executor.idle` rising during the peak; a thread dump showing all 20 `supplier-` threads in socket reads ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)); `availableProcessors()` logged as 2. Fix: size I/O pools from the work, not from the cores: the supplier's concurrency quota and the request rate give the number (600 calls per second × 0.25 s = 150 calls in flight across the fleet, about 38 per pod, capped by the supplier's limit), set it in configuration per pool, and keep only CPU-bound pools tied to the processor count. `-XX:ActiveProcessorCount=16` would restore the old sizes, but it also tells the GC and the common pool that 16 cores exist, so the 2-CPU quota throttles them. Prevention: log every pool's core, maximum and queue capacity at start-up next to `availableProcessors()`, alert on queue wait per pool, and load-test on the target container shape before the move. This differs from 10's container incident ([10 §10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)), where the common pool shrank under parallel streams, and from [Q13.28](#q13-28), where the downstream itself slowed down.

### Best practices and anti-patterns

- **Size CPU-bound pools from `availableProcessors()`, read when the pool is built**, because that is the parallelism the JVM can actually get, container limits included, and more threads add only switching.
- **Size I/O-bound pools from measured wait and compute times, then cap them at the downstream limit**, because the formula only says how many threads keep the CPU busy, and the connection pool or partner quota usually runs out first.
- **Treat every computed size as a starting point and confirm it with a load test at the expected peak**, because *W* ÷ *C* changes with the data, the dependency's latency and the instance count.
- **Give each workload or dependency its own named, bounded pool**, because a shared pool lets the slowest dependency hold every thread, and named threads make a dump show which workload is stuck.
- **Export active threads, queue size, queue wait, completed tasks and rejections for every pool**, because they are the only evidence that the size is right, and queue wait is the latency users feel.
- **Log each pool's sizes at start-up next to the processor count**, because a size derived from the environment changes silently when the environment does.
- **Anti-pattern: "one thread per core" for blocking work**, because it leaves the CPU idle while every thread waits on a socket.
- **Anti-pattern: raising the pool size to fix slowness without checking the downstream**, because threads beyond the downstream limit only add waiting, memory and timeouts in the connection pool.
- **Security:** a pool whose size or queue grows with request volume lets a client who controls that volume exhaust threads or native memory; keep every pool bounded and shed above the bound ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)), because a limit that does not exist cannot be defended.

### Misconceptions and traps

- **"More threads means more throughput."** Correction: for CPU-bound work throughput stops growing at the processor count ([11 §1](11-concurrency-threads-and-jmm.md#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)), and for I/O-bound work it stops at the downstream limit, 50 ÷ 0.2 s = 250 calls per second for a partner that takes 50 concurrent calls of 200 ms, however many threads call it. Why it exists: in a quiet test, adding threads to a pool that waits on I/O does help, up to the point where something else fills.
- **"The formula gives the answer."** Correction: it gives the thread count that keeps the CPU at the target utilization, assuming the waits overlap freely; the downstream limit, memory and the latency budget then cut it, and a load test confirms it [Lab: PoolSizingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolSizingTest.java). Why it exists: it is usually quoted alone, without its derivation, so its assumptions are invisible.
- **"`availableProcessors()` is the machine's core count."** Correction: it is the number of processors available to this JVM, computed from container limits and `-XX:ActiveProcessorCount`, and it "may change during a particular invocation" [Src: JDK 25, java.lang.Runtime](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Runtime.java) [Lab: ProcessorCountTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/ProcessorCountTest.java). Why it exists: on a laptop or a VM the two numbers are the same.
- **"Virtual threads make pool sizing irrelevant."** Correction: they remove the cost of a thread that waits, so the thread count stops being the limit, but the connection pool, the partner's quota and the CPU still are; blocking work on virtual threads still needs a bound on concurrent calls to each dependency ([14](14-concurrency-virtual-threads.md)). Why it exists: "no pool" is read as "no limit".
- **"Separate pools waste threads, so one big pool is more efficient."** Correction: one big pool is more efficient only while every workload is healthy; when one dependency slows down, it takes every thread, and unrelated work queues behind it [Lab: PoolIsolationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolIsolationTest.java). Why it exists: average utilization, the number dashboards show, is higher with one pool.

Drilled in [Q13.11](#q13-11), [Q13.12](#q13-12) and [Q13.13](#q13-13); built in [Ex13.1](#ex13-1) and [Ex13.2](#ex13-2).

## 6. Scheduled executors: delays, fixed rate vs fixed delay, and `Timer`
### The problem it solves

A service has work that must happen later, not now: retry a failed payment call in 2 seconds, refresh an exchange-rate cache every minute, give up on a partner call if no answer arrives within 3 seconds. The first version is usually a thread that sleeps: `new Thread(() -> { sleep(2_000); retry(); })`. That costs one thread per pending job, and a thread asleep is still a thread: 5,000 pending retries are 5,000 stacks, and none of them can be cancelled without an interrupt aimed at the right one. A pool from [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) does not help directly, because a worker that sleeps inside a task is a worker that does nothing else.

What the service needs is a component that holds "run this at time T" entries, sorted by time, and lets a few threads sleep only until the earliest one is due. [11](11-concurrency-threads-and-jmm.md) and [12 §10](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer) promised this section: `DelayQueue` is the data structure, and `ScheduledExecutorService` is the executor built on that idea. This section covers its two periodic modes and what each does when a run takes longer than planned, what happens when a periodic run throws, what is inside `ScheduledThreadPoolExecutor` (a pool whose maximum size is ignored, a queue that keeps cancelled tasks), why `java.util.Timer` is legacy, and what Java 25 added to `ForkJoinPool`. Spring's `@Scheduled` is a layer on top of the same executor and belongs to [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults).

### Mental model

Think of a kitchen ticket rail sorted by time. Each ticket says "start at 12:05" or "start at 12:05, then every 10 minutes". One or more cooks watch only the leftmost ticket; the cook on duty sets a kitchen timer for that ticket's time and naps until it rings or until someone pins an earlier ticket, and the other cooks wait to be called. When a ticket is due, a cook takes it off the rail and cooks it. A repeating ticket goes back on the rail only after the dish is done, with its next time written on it. Two rules decide that next time:
- **Fixed rate:** the next time is the previous *planned* time plus the period, wherever the clock is now. If the dish took 35 minutes instead of 10, the next three tickets are already overdue and are cooked one after another until the rail is back on schedule.
- **Fixed delay:** the next time is "when this dish was finished" plus the delay. A slow dish pushes every later one back; nothing is ever overdue.

Either way, a repeating ticket is on the rail at most once, so the same dish is never cooked twice at the same time, however many cooks are idle. If a dish catches fire, the ticket is not pinned back: the job silently stops. And a ticket torn up before its time (cancelled) by default stays on the rail, crossed out, until its time comes and a cook throws it away.

```mermaid
sequenceDiagram
    participant S as scheduler
    participant R as fixed-rate task (period 10)
    participant D as fixed-delay task (delay 10)
    Note over S,D: both start at t=0; run 1 of each takes 35, later runs are quick
    S->>R: run 1 at t=0 (ends t=35)
    S->>R: run 2 planned t=10, starts t=35 (late)
    S->>R: run 3 planned t=20, starts at once after run 2 (late)
    S->>R: run 4 planned t=30, starts at once after run 3 (late)
    S->>R: run 5 planned t=40: back on the original grid
    S->>D: run 1 at t=0 (ends t=35)
    S->>D: run 2 planned t=45 (35 + 10)
    S->>D: run 3 planned 10 after run 2 ends
```

What to notice: the fixed-rate task keeps its grid of planned times (0, 10, 20, 30, 40) and pays for the overrun with a burst of late, back-to-back runs; the fixed-delay task moves its whole grid by the overrun and never bursts. Neither ever runs two copies of itself at once.

### How it actually works

**The interface.** `ScheduledExecutorService` extends `ExecutorService` with four methods: `schedule(Runnable, delay, unit)` and `schedule(Callable, delay, unit)` for one-shot tasks, and `scheduleAtFixedRate(command, initialDelay, period, unit)` and `scheduleWithFixedDelay(command, initialDelay, delay, unit)` for periodic ones. Each returns a `ScheduledFuture`, which is a `Future` plus `getDelay(unit)`, the time left until the task is due. All delays are relative: "zero and negative delays (but not periods) are also allowed in `schedule` methods, and are treated as requests for immediate execution", while a period or delay of zero or less for the periodic methods throws `IllegalArgumentException` [Src: JDK 25, java.util.concurrent.ScheduledExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledExecutorService.java). `Executors.newScheduledThreadPool(n)` returns a `ScheduledThreadPoolExecutor`; `Executors.newSingleThreadScheduledExecutor()` wraps a one-thread `ScheduledThreadPoolExecutor` in a `DelegatedScheduledExecutorService`, so it cannot be cast back to reach the policy setters below [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). `execute` and `submit` on a `ScheduledThreadPoolExecutor` are schedules with a delay of zero: `submit(callable)` returns a `RunnableScheduledFuture` that went through the same delayed queue [Lab: ScheduledPoolInsideTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ScheduledPoolInsideTest.java).

**Fixed rate vs fixed delay, in the source.** Each task is a `ScheduledFutureTask` (a `FutureTask`) with a field `time`, the `System.nanoTime()` instant it is due, and a field `period`: positive for fixed rate, negative for fixed delay, zero for a one-shot task. After a periodic run returns normally, `setNextRunTime()` computes the next instant, and `reExecutePeriodic` puts the same task object back in the queue. For fixed rate it is `time += period`, the previous *planned* instant plus the period; for fixed delay it is `triggerTime(delay)`, which reads `System.nanoTime()` after the run has returned and adds the delay [Src: JDK 25, java.util.concurrent.ScheduledThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledThreadPoolExecutor.java). Three consequences follow, each asserted in the lab by reading the task's own `getDelay` at the start of every run and comparing instants on the `nanoTime` clock, never durations [Lab: FixedRateVsFixedDelayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/FixedRateVsFixedDelayTest.java):
1. **Fixed delay counts from the end of a run.** The next planned instant is at least one delay after the previous run ended, in 20 of 20 repetitions, including after a first run that overran by three and a half periods.
2. **Fixed rate never overlaps.** The Javadoc says that if a run "takes longer than its period, then subsequent executions may start late, but will not concurrently execute" [Src: JDK 25, java.util.concurrent.ScheduledExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledExecutorService.java). The mechanism is that the task is put back only after `run` returns. In the lab, a task that always takes twice its period, on a pool of 4 threads with 3 idle, never has two runs in flight, and each run starts after the previous one ended.
3. **Fixed rate catches up; it does not skip.** "Start late" means, for several missed periods: the planned instants stay on the original grid, so after a run that overran by 3.5 periods the next three runs are all overdue when it ends, and they start late, one after another. The lab asserts that runs 2, 3 and 4 each start after their own planned instant. A fixed-rate job that stalls for an hour (a long GC pause, a laptop asleep, a blocked call) therefore fires a burst of back-to-back runs afterwards, one per missed period. If the work only makes sense once per wake-up (refresh a cache), use fixed delay, or check the time inside the task and return early.

**An exception ends a periodic task.** A periodic run executes through `FutureTask.runAndReset()`, which returns `false` if the body threw; the task is then not put back, and the exception is stored in the future: when "an execution of the task throws an exception", calling `get()` "will throw `ExecutionException`, holding the exception as its cause", and "subsequent executions are suppressed" [Src: JDK 25, java.util.concurrent.ScheduledExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledExecutorService.java). Nothing is logged, because the pool's thread never sees the exception ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) showed why `submit` swallows it). The lab's task throws on its third run: the future's state is `FAILED`, its exception is the one thrown, the queue is empty, and the run count stays at 3 [Lab: PeriodicFailureTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/PeriodicFailureTest.java). [Q06.13](06-java-exceptions-strings-io.md#q06-13) is the incident this causes (a nightly job that stops without a log line); the fix is to catch inside the body, which is what `GuardedTask` in the Code does.

**Inside `ScheduledThreadPoolExecutor`.** It extends `ThreadPoolExecutor` ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)) and changes three things.
- **A fixed-size pool.** Every constructor passes `Integer.MAX_VALUE` as the maximum and an unbounded `DelayedWorkQueue`, so by §3's rules the pool never grows past its core size: "because it acts as a fixed-sized pool using `corePoolSize` threads and an unbounded queue, adjustments to `maximumPoolSize` have no useful effect" [Src: JDK 25, java.util.concurrent.ScheduledThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledThreadPoolExecutor.java). The setter is not overridden: `setMaximumPoolSize(4)` is accepted and read back, and with one core thread and three due tasks the pool still has 1 thread and 2 tasks waiting in the queue; a maximum below the core size still throws `IllegalArgumentException`, as in any `ThreadPoolExecutor` [Lab: ScheduledPoolInsideTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ScheduledPoolInsideTest.java). The Javadoc also warns that a core size of zero or `allowCoreThreadTimeOut` "may leave the pool without threads to handle tasks once they become eligible to run".
- **Its own delayed work queue.** `DelayedWorkQueue` is "a variant of unbounded DelayQueue": a binary heap ordered by `time`, ties broken by a sequence number so that tasks due at the same instant run in submission order, and each task records its index in the heap, which makes removal of a cancelled task O(log n) instead of a linear search. The threads wait on it with a Leader-Follower scheme: one thread, the leader, waits only until the head task is due, and the others wait without a timeout until signalled; a newly scheduled task that becomes the head resets the leader [Src: JDK 25, java.util.concurrent.ScheduledThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledThreadPoolExecutor.java). In the lab, with the only thread busy, three tasks scheduled at 30, 10 and 20 ms run in the order 10, 20, 30 once they are all due [Lab: ScheduledPoolInsideTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ScheduledPoolInsideTest.java). Delays are capped at about 146 years (`MAX_NANOS`), and the clock is `System.nanoTime()`, so changing the wall clock does not move a schedule.
- **Cancelled tasks stay in the queue by default.** "By default, such a cancelled task is not automatically removed from the work queue until its delay elapses. While this enables further inspection and monitoring, it may also cause unbounded retention of cancelled tasks" [Src: JDK 25, java.util.concurrent.ScheduledThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledThreadPoolExecutor.java). In the lab, 1,000 tasks scheduled an hour ahead and cancelled leave the queue at 1,000 entries; `purge()` (inherited from `ThreadPoolExecutor`) removes them, and with `setRemoveOnCancelPolicy(true)` the next 1,000 cancellations leave it empty at once [Lab: ScheduledPoolInsideTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ScheduledPoolInsideTest.java). What stays is the task object, not what it captured: `FutureTask` sets its `callable` to `null` when it completes or is cancelled ("to reduce footprint") [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java), and in the lab the last of 10,000 cancelled requests is garbage-collected while its 10,000 cancelled tasks are still queued [Lab: CancelledTimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/CancelledTimeoutsTest.java). The cost is one live task object per cancelled schedule until its time comes, and a `getQueue().size()` that counts them.
- **Shutdown policies.** `shutdown()` consults two flags. `continueExistingPeriodicTasksAfterShutdown` defaults to `false`, so periodic tasks are cancelled at shutdown; `executeExistingDelayedTasksAfterShutdown` defaults to `true`, so one-shot delayed tasks still run when due, and the pool terminates only after the last one has fired [Src: JDK 25, java.util.concurrent.ScheduledThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledThreadPoolExecutor.java). In the lab: by default a periodic task's future is cancelled by `shutdown()` and a task due in 50 ms still returns its value; with delayed tasks turned off, a task due in an hour is cancelled and the pool terminates at once; with periodic tasks kept, a heartbeat keeps running after `shutdown()` until `shutdownNow()` [Lab: ShutdownPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ShutdownPoliciesTest.java). The default matters at redeploy time: a pending 30-second timeout delays termination by up to 30 seconds ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future) covers the bounded shutdown).

**`java.util.Timer`, and why it is legacy.** `Timer` (Java 1.3) has one background thread per timer, which runs every task "sequentially"; a slow task "hogs" it, and later tasks "bunch up" behind it [Src: JDK 25, java.util.Timer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Timer.java). Its thread runs `mainLoop()` inside a `try`/`finally` that, on any exit, sets `newTasksMayBeScheduled = false` and clears the queue, and `mainLoop()` catches only `InterruptedException`. So one task that throws a `RuntimeException` ends the thread, every task already queued is dropped, and every later `schedule` throws `IllegalStateException("Timer already cancelled.")`. The lab shows all three: the timer's thread ends, a task queued an hour ahead is still in state "scheduled" (`cancel()` returns `true`: it never ran), and the next `schedule` throws with that message; a one-thread `ScheduledThreadPoolExecutor` given the same failing task keeps its thread and runs the next task on it [Lab: TimerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/TimerTest.java). `Timer` also reads the wall clock: it compares `System.currentTimeMillis()` with each task's execution time and waits with `Object.wait(long)` [Src: JDK 25, java.util.Timer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Timer.java), so a wall-clock change (an NTP step, a manual change) changes when tasks fire, while `ScheduledThreadPoolExecutor` uses `nanoTime`. Its fixed-delay mode schedules the next run from the time the run *started* (`currentTime - period` at the moment it fires), not from its end, which with a single thread only means the next run is due as soon as the previous one returns if it took longer than the delay. The `Timer` Javadoc itself points to the replacement: `ScheduledThreadPoolExecutor` is "effectively a more versatile replacement for the `Timer`/`TimerTask` combination", and with one thread it is "equivalent to `Timer`". `Timer`'s thread is non-daemon by default, so a forgotten timer keeps the JVM alive like the forgotten pool of [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future).

**Java 25: `ForkJoinPool` schedules too.** `ForkJoinPool` now implements `ScheduledExecutorService` (the `schedule` methods are `@since 25`), adds `submitWithTimeout(callable, timeout, unit, timeoutAction)` to cancel a task that runs too long, `cancelDelayedTasksOnShutdown()` and `getDelayedTaskCount()`; each pool starts one `DelayScheduler` thread, named after the pool plus `-delayScheduler`, on first use, which keeps a 4-ary heap of delayed tasks and relays each to the pool when it is due, and which is "designed to accommodate usages in which many or even most tasks are cancelled before executing (which is typical with IO-based timeouts)" [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java) [Src: JDK 25, java.util.concurrent.DelayScheduler](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/DelayScheduler.java). The release note says the change "can help the performance of delayed task handling in network and other applications where delayed tasks are used for timeout handling, and where most timeouts are cancelled" [Doc: JDK 25 release notes, JDK-8319447](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8319447). `CompletableFuture`'s timers moved with it: `delayedExecutor`, `orTimeout` and `completeOnTimeout` now arm their delay on the common pool's scheduler (`ASYNC_POOL.scheduleDelayedTask`) [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). In the lab, a `ForkJoinPool` returns a `ScheduledFuture` that is a `ForkJoinTask`, `submitWithTimeout` cancels and interrupts a task that never finishes, and both a `delayedExecutor` relay and an `orTimeout` fire on the thread `ForkJoinPool.commonPool-delayScheduler` [Lab: ForkJoinSchedulingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ForkJoinSchedulingTest.java). [§7](#7-forkjoinpool-work-stealing-and-the-common-pool) explains the pool itself and [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation) the timeouts.

### Code

The lab packages the two rules this section ends with: a scheduler whose cancelled tasks leave the queue and whose pending timeouts do not hold up shutdown, and a periodic body that cannot end its own schedule. The approach:
1. Build the `ScheduledThreadPoolExecutor` directly (not through `Executors`), so the policy setters are reachable, with named threads ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)).
2. Turn on remove-on-cancel and turn off "run delayed tasks after shutdown"; periodic tasks already stop at shutdown.
3. Wrap every periodic body in a decorator that catches `RuntimeException`, reports it with the job's name, and returns normally, so `runAndReset()` sees success and the task is put back.

```java
package dev.interview.concurrency.m13.s06;

import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;

// A ScheduledThreadPoolExecutor with the two policies a service usually wants (M13 §6). Cancelled tasks leave the
// queue at once instead of waiting there until their delay elapses, so per-request timeouts that are almost always
// cancelled do not pile up. One-shot delayed tasks that have not fired yet are dropped at shutdown, so a pending 30 s
// timeout does not keep the pool alive for 30 s. Periodic tasks already stop at shutdown by default.
public final class Schedulers {

    private Schedulers() {}

    public static ScheduledThreadPoolExecutor create(String name, int threads) {
        return create(threads, Thread.ofPlatform().name(name + "-", 1).factory()); // non-daemon: the owner stops it
    }

    public static ScheduledThreadPoolExecutor create(int threads, ThreadFactory threadFactory) {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(threads, threadFactory);
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return scheduler;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s06/Schedulers.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s06/Schedulers.java)</sub>

```java
package dev.interview.concurrency.m13.s06;

import java.util.Objects;

// A periodic job that survives its own failures (M13 §6). A periodic task that throws is never run again, and the
// exception waits in a ScheduledFuture that nobody reads. Wrapping the body reports each failure with the job's name
// and returns normally, so the next run is scheduled. Errors (OutOfMemoryError and the like) are not caught: they
// still end the schedule and surface through the future.
public final class GuardedTask implements Runnable {

    @FunctionalInterface
    public interface FailureListener {
        void failed(String job, RuntimeException failure);
    }

    private final String job;
    private final Runnable body;
    private final FailureListener listener;

    public GuardedTask(String job, Runnable body, FailureListener listener) {
        this.job = Objects.requireNonNull(job);
        this.body = Objects.requireNonNull(body);
        this.listener = Objects.requireNonNull(listener);
    }

    @Override
    public void run() {
        try {
            body.run();
        } catch (RuntimeException failure) {
            listener.failed(job, failure);
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s06/GuardedTask.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s06/GuardedTask.java)</sub>

With the guard, the body that threw on its third run reports `price-feed: feed unavailable` once and the schedule reaches its fifth run with the future not done [Lab: PeriodicFailureTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/PeriodicFailureTest.java). `Schedulers.create("timeouts", 1)` runs tasks on `timeouts-1`, cancels a 30-second task at `shutdown()` and terminates at once [Lab: CancelledTimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/CancelledTimeoutsTest.java). The listener is where the failure becomes visible: a log line with the job name and a failure counter per job.

The catch-up test shows how a scheduling claim is asserted without timing anything. A test helper, `RunLog`, records for each run the instant the scheduler planned (`getDelay` read at the start of the run, added to `nanoTime`), the start and the end ([RunLog.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/RunLog.java)); the first run stays busy until its own planned instant is 3.5 periods in the past:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/FixedRateVsFixedDelayTest.java
ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, DAEMONS);
RunLog log = new RunLog(4, (index, self) -> {
    if (index == 0) {
        RunLog.overrunUntil(self, PERIOD, 3.5); // runs 2, 3 and 4 were due while run 1 was still busy
    }
});
try {
    ScheduledFuture<?> future =
            scheduler.scheduleAtFixedRate(log.task(), 0, PERIOD.toNanos(), TimeUnit.NANOSECONDS);
    log.bind(future);

    List<Run> runs = log.awaitRuns();
    future.cancel(false);

    // Each next instant is the previous scheduled instant plus the period, so the three missed instants are
    // already in the past when run 1 ends: they are neither skipped nor overlapped, they start late.
    assertThat(runs.subList(1, 4)).allMatch(Run::startedLate);
    for (int i = 1; i + 1 < runs.size(); i++) {
        assertThat(runs.get(i + 1).startNanos())
                .isGreaterThanOrEqualTo(runs.get(i).endNanos());
    }
} finally {
    Pools.shutdownAndAwait(scheduler);
}
```

Why this is deterministic: run *k* (for *k* = 2, 3, 4) is planned at initial + (*k* − 1) × period, at most initial + 3 periods, and run 1 ends after initial + 3.5 periods, so every one of them is overdue when it starts, whatever the machine's speed. The fixed-delay twin of this test asserts the opposite shape (each planned instant at least one delay after the previous end), and both run 20 times per build. `RunLog` reads `getDelay` before `nanoTime`, so the computed planned instant can only be later than the real one, which keeps the "at least one delay after" assertion safe.

#### Legacy

Code from before Java 5, and some code written since, refreshes data with a `java.util.Timer` and an anonymous `TimerTask` subclass passed to `timer.scheduleAtFixedRate(task, 0, 60_000)`: one thread, the wall clock, and a timer that the first `RuntimeException` from `run()` ends for good, with every other task on it ([TimerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/TimerTest.java) shows each of these). The replacement is `Schedulers.create("rates-refresh", 1)` with `scheduleWithFixedDelay(new GuardedTask("rates-refresh", body, listener), 0, 1, TimeUnit.MINUTES)`: the same single thread, `nanoTime` instead of the wall clock, a failure reported instead of fatal, and fixed delay because a cache refresh needs no catch-up burst.

### Failure modes and operations

- **A periodic task without a `try`/`catch`.** The first exception suppresses every later run and is stored in a future nobody reads, so nothing is logged [Lab: PeriodicFailureTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/PeriodicFailureTest.java). Observability: the job's own "last success" timestamp or success counter stops moving; the error rate stays flat. Fix: `GuardedTask`, or a `try`/`catch` in the body; the incident is [Q06.13](06-java-exceptions-strings-io.md#q06-13).
- **Fixed rate for work that can take longer than the period.** After a slow run, or a pause, the missed runs execute back to back [Lab: FixedRateVsFixedDelayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/FixedRateVsFixedDelayTest.java); a job that calls a database every minute calls it ten times in a row after a ten-minute stall. Observability: runs whose start lags their planned time (`getDelay()` negative at the start of the run, which is how the lab measures it). Fix: fixed delay for refresh-style work; fixed rate only when the number of runs per hour is the requirement.
- **One scheduler thread for slow and fast jobs.** `newSingleThreadScheduledExecutor()`, a `Timer`, or Boot's auto-configured scheduler, whose `spring.task.scheduling.pool.size` defaults to 1 [Src: Spring Boot 4.1.2, TaskSchedulingProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskSchedulingProperties.java) ([§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)), runs one task at a time, so a 10-minute report delays a 1-second heartbeat by 10 minutes. Observability: a thread dump with the scheduler thread inside the slow job, and late starts on every other job. Fix: give the scheduler enough threads, or keep the scheduler for triggering only and hand slow work to its own pool ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)).
- **Cancelled tasks left in the queue.** With the default policy every cancelled timeout stays queued until its delay elapses [Lab: ScheduledPoolInsideTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ScheduledPoolInsideTest.java); the Production scenario below is what that does at scale. Fix: `setRemoveOnCancelPolicy(true)` [Lab: CancelledTimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/CancelledTimeoutsTest.java).
- **`Timer` in new code.** One uncaught exception stops every task of the timer and makes the next `schedule` throw `IllegalStateException` [Lab: TimerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/TimerTest.java). Fix: a `ScheduledThreadPoolExecutor` with one thread, as the `Timer` Javadoc recommends.
- **Shutdown that waits for delayed tasks.** The default `executeExistingDelayedTasksAfterShutdown = true` keeps the pool alive until the last pending one-shot task fires, so a pod with pending 30-second timeouts takes up to 30 seconds to stop [Lab: ShutdownPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ShutdownPoliciesTest.java). Fix: turn the policy off for timeouts, or bound the shutdown as in [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future).

> [!IMPORTANT]
> **Production scenario: cancelled idle timeouts fill the heap.** *As the interviewer frames it:* "Our chat gateway keeps a 30-minute idle timeout per connection. Every message re-arms it: cancel the old `ScheduledFuture`, schedule a new one, on a `newScheduledThreadPool(2)`. After each deploy the old generation grows steadily for about half an hour, then levels off far above where the previous release ran; GC runs more often, and our 'pending timeouts' gauge, which reads the scheduler's queue size, shows 3.5 million while we have 6,000 open connections. Nothing leaks in our session map. What is holding the memory?"
> **Reasoning.** A gauge that is 600 times the number of connections says the queue holds something other than live timeouts. Each message cancels a timeout, and a cancelled task in a `ScheduledThreadPoolExecutor` stays in the queue until its delay elapses, by default [Lab: ScheduledPoolInsideTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ScheduledPoolInsideTest.java). Little's Law gives the size: cancelled tasks enter at the message rate and stay for the timeout, so at about 2,000 messages per second and 1,800 seconds the queue settles near 2,000 × 1,800 = 3.6 million entries, and it takes exactly one timeout period after a deploy to get there, which is the half-hour ramp. Evidence: a heap dump whose dominator tree has `ScheduledThreadPoolExecutor$DelayedWorkQueue` at the top, its array holding millions of `ScheduledThreadPoolExecutor$ScheduledFutureTask` objects ([10 §8](10-jvm-performance-and-troubleshooting.md#8-heap-dumps-and-memory-leaks-capture-dominator-trees-and-retained-size)); `isCancelled()` true on a sample of them; a class histogram whose `ScheduledFutureTask` count tracks message rate × 1,800. The sessions themselves are not in that tree, because `FutureTask` drops its callable on cancel, so the memory is the task objects and the heap array, not the connections [Lab: CancelledTimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/CancelledTimeoutsTest.java); if a `decorateTask` override or a wrapper kept its own reference to the `Runnable`, each entry would also retain its session. Fix: build the scheduler with `setRemoveOnCancelPolicy(true)` (`Schedulers.create`), which removes each task from the heap in O(log n) at cancel time, so the queue holds about one entry per open connection; on a pool whose code you cannot change, call `purge()` periodically. On Java 25, timeouts armed through `CompletableFuture.orTimeout` or a `ForkJoinPool`'s `schedule` go to a delay scheduler designed for mostly-cancelled timeouts [Src: JDK 25, java.util.concurrent.DelayScheduler](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/DelayScheduler.java). A cheaper design re-arms nothing: store the last-activity time per connection and let one fixed-delay sweep close the idle ones. Prevention: a gauge of live timeouts kept by the application (not `getQueue().size()`, which counts cancelled ones), and a load test that runs longer than the longest timeout. This is not [Q06.13](06-java-exceptions-strings-io.md#q06-13) (a periodic job that stopped) and not [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)'s unbounded work queue (tasks that will run).

> **Version notes.** Java 1.3: `java.util.Timer` and `TimerTask` (`@since 1.3`) [Src: JDK 25, java.util.Timer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Timer.java). · Java 5: `ScheduledExecutorService`, `ScheduledThreadPoolExecutor`, `Executors.newScheduledThreadPool` (`@since 1.5`) [Src: JDK 25, java.util.concurrent.ScheduledThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledThreadPoolExecutor.java). · Java 6: the `decorateTask` hooks (`@since 1.6`). · Java 7: `setRemoveOnCancelPolicy` and `getRemoveOnCancelPolicy` (`@since 1.7`); on Java 5 and 6 only `purge()` removes cancelled tasks. · Java 9: `CompletableFuture.delayedExecutor`, `orTimeout` and `completeOnTimeout` (`@since 9`) [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java); through Java 24 they used a private one-thread daemon `ScheduledThreadPoolExecutor` named `CompletableFutureDelayScheduler`, with remove-on-cancel turned on [Src: JDK 21, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). · Java 25 (default): `ForkJoinPool` implements `ScheduledExecutorService` and adds `submitWithTimeout`, `cancelDelayedTasksOnShutdown` and `getDelayedTaskCount` (`@since 25`), and `CompletableFuture`'s timers run on the common pool's `ForkJoinPool.commonPool-delayScheduler` thread [Doc: JDK 25 release notes, JDK-8319447](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8319447) [Lab: ForkJoinSchedulingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ForkJoinSchedulingTest.java); a thread dump of a Java 21 service shows `CompletableFutureDelayScheduler` instead.

### Best practices and anti-patterns

- **Use a `ScheduledExecutorService` for delayed and periodic work, never a sleeping thread or a `Timer`**, because a scheduler holds thousands of pending jobs on a few threads, cancels them through their futures, and survives a failing task.
- **Choose fixed delay unless the number of runs per period is the requirement**, because fixed rate answers a stall with a burst of back-to-back runs, and most periodic work (refresh, poll, clean up) needs only the next run.
- **Wrap every periodic body so it cannot throw** (`GuardedTask`), and report the failure with the job's name, because one uncaught exception ends the schedule silently.
- **Build the scheduler with `setRemoveOnCancelPolicy(true)` when tasks are timeouts that are usually cancelled**, because by default every cancelled task stays queued until its delay elapses.
- **Decide the shutdown policies explicitly**, because the default runs pending one-shot tasks after `shutdown()` and holds up termination until the last one fires.
- **Keep scheduler threads for triggering; move slow work to its own pool**, because a scheduler thread busy in one job delays every other job on it.
- **Name the scheduler's threads and keep a reference to every `ScheduledFuture` you may need to cancel or inspect**, because a dump then shows which job is running, and the future is the only handle on the task.
- **Anti-pattern: reading `getQueue().size()` as "pending work"**, because it counts cancelled tasks until their delay elapses.
- **Anti-pattern: `Thread.sleep` inside a pooled task to wait for a retry**, because it holds a worker for the whole delay; schedule the retry instead.

### Misconceptions and traps

- **"Fixed-rate runs can overlap when a run takes longer than the period."** Correction: successive runs of one periodic task never overlap, even with idle threads in the pool; late runs start one after another [Lab: FixedRateVsFixedDelayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/FixedRateVsFixedDelayTest.java). Why it exists: "fixed rate" sounds like a promise to start every period whatever happens, and on other schedulers (cron, two independent instances of a service) runs do overlap.
- **"Fixed rate skips the runs it missed."** Correction: the planned instants stay on the original grid, so the missed runs all execute, late and back to back [Lab: FixedRateVsFixedDelayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/FixedRateVsFixedDelayTest.java). Why it exists: "may start late" in the Javadoc is read as "the late one is dropped"; and cron-style schedulers, which fire only at the next matching time, do skip.
- **"`cancel` removes the task from the queue."** Correction: it marks the future cancelled; the task stays in the queue until its delay elapses unless `setRemoveOnCancelPolicy(true)` is set or `purge()` is called [Lab: ScheduledPoolInsideTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ScheduledPoolInsideTest.java). Why it exists: the cancelled task never runs, so it looks gone; and `CompletableFuture`'s own timers did remove on cancel.
- **"`maximumPoolSize` grows a scheduled pool under load."** Correction: the pool is fixed at its core size, because its queue is unbounded; the setter is accepted and ignored [Lab: ScheduledPoolInsideTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ScheduledPoolInsideTest.java). Why it exists: `ScheduledThreadPoolExecutor` inherits every `ThreadPoolExecutor` setter, and §3's maximum works there once the queue is bounded.
- **"A periodic task that throws is retried at the next period."** Correction: the exception ends the schedule, and only the future knows [Lab: PeriodicFailureTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/PeriodicFailureTest.java). Why it exists: cron keeps firing after a failed run, and so does Spring's `@Scheduled`, whose default error handler for repeating tasks logs the exception and suppresses it [Src: spring-context 7.0.10, TaskUtils](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/support/TaskUtils.java) ([§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)); people assume the JDK does the same.
- **"A cancelled timeout keeps everything it captured alive."** Correction: a `FutureTask` drops its callable when it is cancelled, so what stays queued is the task object, not the request [Lab: CancelledTimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/CancelledTimeoutsTest.java); the queue still grows by one object per cancelled timeout. Why it exists: the lambda captured the request, so the leak looks like a request leak.

Drilled in [Q13.14](#q13-14) and [Q13.15](#q13-15); Spring's `@Scheduled` on top of this executor is [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults).

## 7. `ForkJoinPool`: work stealing and the common pool
### The problem it solves

Some work splits into many small, independent pieces that produce more pieces as they run: sum a 100-million-element array by summing its halves, sort by sorting halves and merging, walk a tree by walking its subtrees. Run that on the `ThreadPoolExecutor` of [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive) and two problems appear. Every subtask goes through one shared work queue, so with eight threads producing and consuming thousands of tiny tasks, that queue's lock becomes the place where all of them wait. Worse, a parent task that submits its two halves and calls `get()` on them blocks its thread while it waits; with deep recursion every thread ends up waiting for children that sit in the queue with no thread free to run them, which is the thread-starvation deadlock of [§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules).

`ForkJoinPool` (Java 7) is an executor built for this shape of work. It gives every worker its own queue, so producing and consuming subtasks is mostly a private, uncontended operation; it lets idle workers take work from busy ones; and it turns "wait for my child" into "run something useful until my child is done". Since Java 8 the JVM also keeps one shared instance, the **common pool**, which parallel streams, `CompletableFuture`'s async methods without an executor and several JDK utilities use behind your back. This section covers both: how the pool and its tasks work, and what the common pool is, who shares it and what happens when one of its users blocks. Parallel streams on top of it are [05 §8](05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool); `CompletableFuture`'s choice of executor is [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation).

### Mental model

Picture a print shop where each worker has a personal stack of job sheets on their desk instead of one shared inbox at the door. A worker who splits a job puts one half on top of their own stack and keeps working on the other half; when they need a new sheet they take it from the top of their own stack, the most recent one, which is the piece of the job they were just working on, still fresh in their head. A worker whose stack is empty does not sit idle: they walk to a colleague's desk and take a sheet from the *bottom* of that stack, the oldest one, which is usually the biggest unsplit piece, so one trip buys a lot of work. The owner and the visitor work at opposite ends, so they rarely reach for the same sheet. Jobs from outside customers land in a few shared submission trays that the workers also check.

Two more rules complete the picture. A worker who needs a sub-result that is not ready does not just wait: they look for the missing piece (often still on their own stack) and do it themselves, or do another piece that leads to it. And if a worker must leave the desk to wait for something outside the shop (a delivery, a phone call), they can say so on the way out, and the manager may call in a spare worker; if they leave without a word, the manager still counts them as working.

```mermaid
flowchart LR
    S["submission queues<br/>(tasks from outside threads)"]
    subgraph W1["worker 1: busy"]
        direction TB
        A3["top: newest subtask<br/>(owner pushes and pops here, LIFO)"] --- A2["subtask"] --- A1["base: oldest subtask"]
    end
    subgraph W2["worker 2: busy"]
        direction TB
        B1["one subtask"]
    end
    W3["worker 3: idle,<br/>scanning"]
    W4["worker 4: idle,<br/>scanning"]
    A1 -- "steal from the base (FIFO)" --> W3
    S -- "take a submission" --> W4
```

What to notice: the owner and the thieves touch opposite ends of a deque, so in the common case a push or pop by the owner does not contend with anybody; the thief takes the oldest subtask, which in a recursive split is the largest one left; and an outside thread never touches a worker's deque, it drops its task into a submission queue.

### How it actually works

**Work-stealing deques.** Each worker owns a `WorkQueue`, a deque that supports only three of the four end operations: the owner pushes and pops at one end, and other workers poll (steal) at the other. Workers give "first priority to processing tasks from their own queues (LIFO or FIFO, depending on mode), then to randomized FIFO steals of tasks in other queues"; submissions from threads outside the pool "enter into submission queues", and the source credits work stealing with "better throughput than 'work dealing' in which producers assign tasks to idle threads", because a thread that finishes early can take a task before a signalled thread even wakes up [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). The order is observable with a single worker, where nobody can steal: a task that forks A, B and C and returns sees them run C, B, A in a default pool and A, B, C in a pool built with `asyncMode = true`, in 20 of 20 repetitions each [Lab: ForkJoinPoolBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/ForkJoinPoolBasicsTest.java). LIFO is right for recursive splitting (the newest subtask is the smallest and its data is still in the cache); FIFO, which the constructor describes as "local first-in-first-out scheduling mode for forked tasks that are never joined", suits event-style tasks [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). `Executors.newWorkStealingPool()` is simply `new ForkJoinPool(parallelism, defaultForkJoinWorkerThreadFactory, null, true)`, an async-mode pool sized to the available processors, which "makes no guarantees about the order in which submitted tasks are executed" [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java) [Lab: ForkJoinPoolBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/ForkJoinPoolBasicsTest.java).

**Tasks: `fork`, `join` and the split threshold.** A `ForkJoinTask` is "a lightweight form of `Future`"; you normally extend `RecursiveTask<V>` (returns a value) or `RecursiveAction` (returns nothing) and implement `compute()`. Inside it, `fork()` "arranges asynchronous execution" by pushing the task on the current worker's deque, or, when called from a thread that is not a worker, on the common pool; `join()` "doesn't proceed until the task's result has been computed"; `invoke()` is "semantically equivalent to `fork(); join()` but always attempts to begin execution in the current thread"; and `invokeAll(a, b)` forks a set and joins them all [Src: JDK 25, java.util.concurrent.ForkJoinTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinTask.java). A task forked from the test thread, not joined, ran on a `ForkJoinWorkerThread` of `ForkJoinPool.commonPool()` [Lab: CommonPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolTest.java). Every recursive task needs a threshold below which it stops splitting and loops. The Javadoc's "very rough rule of thumb" is that a task should perform "more than 100 and less than 10000 basic computational steps": too big and "parallelism cannot improve throughput", too small and "memory and internal task maintenance overhead may overwhelm processing" [Src: JDK 25, java.util.concurrent.ForkJoinTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinTask.java). The threshold changes the cost, never the result: the lab's `RangeSum` over 100,000 values returns exactly the sequential loop's sum with thresholds of 1, 7, 1,000, 50,000 and 200,000 (larger than the array: no split at all) [Lab: RecursiveSumTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/RecursiveSumTest.java). The only deterministic thing about stealing is that `getStealCount()` is not negative; how many steals a run makes depends on timing, so no test asserts it.

**`join` helps instead of waiting.** A worker that joins an unfinished task first tries to "take it from the local queue and run it"; if a thief took it, the worker looks up who stole it (each worker records the queue it last stole from) and runs a task from that thief's queue, which "would be on its own local deque if the to-be-joined task had not been stolen" [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). That is why a recursion thousands of levels wide does not need thousands of threads, and why the order of the calls matters. The Javadoc says joins "should be performed innermost-first": `a.fork(); b.fork(); b.join(); a.join();` is "likely to be substantially more efficient than joining `a` before `b`" [Src: JDK 25, java.util.concurrent.ForkJoinTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinTask.java). The usual form is `left.fork(); right.compute(); left.join()`: the current thread computes one half while the other half waits on its deque, available to a thief. Writing `left.fork(); left.join(); right.compute()` gives the same result, but the joiner's first move is to pop `left` back off its own deque and run it, so unless a thief got there first the two halves run one after the other on one thread.

**`ForkJoinPool` is an `ExecutorService`.** It extends `AbstractExecutorService`, and besides `ForkJoinTask`s its `execute`, `submit` and `invokeAll` accept "plain `Runnable`- or `Callable`-based activities as well" [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). In the lab `submit(() -> 42)` returns a `Future` that is a `ForkJoinTask`, `invokeAll` of three `Callable`s returns their results in order, and the workers are daemon `ForkJoinWorkerThread`s named `ForkJoinPool-N-worker-M` [Lab: ForkJoinPoolBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/ForkJoinPoolBasicsTest.java). The difference from a `ThreadPoolExecutor` is therefore not the interface but the inside: per-worker deques and stealing instead of one queue, a target *parallelism* instead of a core and maximum size, no bounded queue and no rejection policy (the implementation rejects a task "only when the pool is shut down or internal resources have been exhausted"), daemon threads that retire after 60 seconds idle (`DEFAULT_KEEPALIVE`), and at most 32,767 running threads [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). So a `ForkJoinPool` cannot apply the back-pressure of [§4](#4-rejection-policies-unbounded-queues-and-back-pressure): what it cannot run yet, it holds. [Q13.16](#q13-16) puts the two executors side by side.

**Blocking inside a pool: compensation and `ManagedBlocker`.** The pool "attempts to maintain enough active (or available) threads by dynamically adding, suspending, or resuming internal worker threads, even if some tasks are stalled waiting to join others. However, no such adjustments are guaranteed in the face of blocked I/O or other unmanaged synchronization" [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). A worker blocked in a socket read, a JDBC call, `Thread.sleep` (on a platform thread it goes straight to a native sleep) or a `CountDownLatch.await` (a plain `LockSupport.park` inside AQS) still counts as running, and the pool adds nobody [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java). In the lab, a pool of parallelism 2 whose two workers wait on a latch keeps a pool size of 2, and a third task stays queued until the latch opens [Lab: CompensationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CompensationTest.java). The way to tell the pool is `ForkJoinPool.managedBlock(blocker)` with a `ManagedBlocker`, an object with two methods, `isReleasable()` ("`true` if blocking is unnecessary") and `block()`; when called on a worker, "the pool may first be expanded to ensure sufficient parallelism available during the call to `blocker.block()`", and on any other thread it is just the loop `while (!blocker.isReleasable()) if (blocker.block()) break;` [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). Three facts about it decide how it behaves in practice:
1. **The JDK's own waits are mostly managed already.** In JDK 25, `CompletableFuture.join` and `get` wait through `managedBlock`, and so does every `Condition.await` of AQS, which covers `LinkedBlockingQueue.take`, `ArrayBlockingQueue.take` and waits on a `ReentrantLock` condition; `Phaser` and `LinkedTransferQueue` use it too [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java) [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java). In the lab, with both workers of a parallelism-2 pool inside the lab's `ManagedLatch`, inside `CompletableFuture.join` on an incomplete future, or inside `LinkedBlockingQueue.take` on an empty queue, a third task completes while both still wait, and the pool has grown past 2 threads, in 20 of 20 repetitions of each [Lab: CompensationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CompensationTest.java).
2. **Compensation keeps the pool alive, not at full speed.** The constructor's `minimumRunnable` parameter is "the minimum allowed number of core threads not blocked by a join or `ManagedBlocker`", and its default of 1 "ensures liveness" [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). `tryCompensate` first wakes an idle worker if there is one; otherwise, while more than `minimumRunnable` workers are still active, it only lowers the active count and creates no thread. Observed on JDK 25.0.5.1 (2026-12-30, 4 CPUs, 3 manual runs, not asserted): a pool of parallelism 4 with 4 tasks in managed blocks had 5 threads, and with 8 such tasks 9: one runnable spare at a time, not 4. A pool full of managed blocks is live but runs its remaining work on one thread.
3. **Compensation is bounded.** A pool's `maximumPoolSize` caps the total; "by default, when a thread is about to block on a join or `ManagedBlocker`, but cannot be replaced because the maximumPoolSize would be exceeded, a `RejectedExecutionException` is thrown", unless a `saturate` predicate returns `true`, in which case "the pool continues to operate with fewer than the target number of runnable threads, which might not ensure progress" [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). In the lab's pool of parallelism 1 and maximum 2, the first of three managed blockers gets the only spare and the other two fail with `RejectedExecutionException: Thread limit exceeded replacing blocked worker`; with `saturate` returning `true`, the second blocks without a spare and the third never starts until the latch opens [Lab: CompensationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CompensationTest.java). The JDK's `Condition.await` catches that exception and parks anyway [Src: JDK 25, java.util.concurrent.locks.AbstractQueuedSynchronizer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/locks/AbstractQueuedSynchronizer.java); `CompletableFuture`'s wait does not. In a child JVM whose common pool allows no spare (`maximumSpares=0`, parallelism 1), a common-pool task calling `join()` on a future that never completes fails with that `RejectedExecutionException`, while the next common-pool task, calling `take()` on an empty `LinkedBlockingQueue`, parks and returns the item it is handed [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java).

**The common pool.** `ForkJoinPool.commonPool()` (Java 8) is one static instance per JVM, used "by any `ForkJoinTask` that is not explicitly submitted to a specified pool" [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). Its private constructor reads four system properties, `java.util.concurrent.ForkJoinPool.common.parallelism`, `.maximumSpares` (default `DEFAULT_COMMON_MAX_SPARES = 256`, "far in excess of normal requirements, but also far short of maximum capacity and typical OS thread limits"), `.threadFactory` and `.exceptionHandler`, ignores any exception while reading them ("upon any error in establishing these settings, default parameters are used"), and without the parallelism property sets `Math.max(1, Runtime.getRuntime().availableProcessors() - 1)` [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). Child JVMs confirm each rule: `-XX:ActiveProcessorCount=4` gives parallelism 3, `=2` and `=1` both give 1; the property set to 2 gives 2 whatever the CPU count, and set to `lots` is ignored (3 again) [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java). The Javadoc now discourages the property in favour of `setParallelism` (Java 19), which resizes a live pool; on the common pool it throws `UnsupportedOperationException("Cannot override System property")` when the property fixed the size. In the lab, `setParallelism(2)` on a 4-CPU common pool returns the previous 3, and with the property set it throws that exception [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java); [05 §8](05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool) explains why the default is one less than the processors (the calling thread of a parallel stream works too). Three more properties of the common pool:
- **It cannot be shut down.** Its "run state is unaffected by attempts to `shutdown` or `shutdownNow`", and `close()` (Java 19) "has no effect on execution, and does not wait" [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). After all three calls the lab's common pool reports `isShutdown()` and `isTerminated()` false and still runs a task [Lab: CommonPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolTest.java). It ends with the JVM: "this pool and any ongoing processing are automatically terminated upon program `System.exit`", so a program that needs its asynchronous work finished must wait for it (`awaitQuiescence`, or the futures) before exiting.
- **Its threads are daemons named `ForkJoinPool.commonPool-worker-N`**, the prefix the pool uses because, unlike other pools, it has no numbered name [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java) [Lab: CommonPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolTest.java). That name in a thread dump is the first clue that a parallel stream or a default-executor `CompletableFuture` is involved ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).
- **Its parallelism can be 0, and `CompletableFuture` refuses that.** The property accepts 0 ("strongly discouraged"), in which case `getParallelism()` still reports 1 (it returns at least 1). `CompletableFuture` reaches the pool through the package-private `asyncCommonPool()`, which raises a parallelism of 0 to 2 [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). In the lab, with the property at 0, `supplyAsync` runs on a `ForkJoinPool.commonPool-worker-…` thread and the reported parallelism goes from 1 to 2; on a one-CPU JVM (parallelism 1) `supplyAsync` also runs on a common-pool worker [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java). Before Java 25 that last case was different (Version notes below).

**Who shares the common pool.** Everything that needs parallelism and was not given an executor:
- parallel streams ([05 §8](05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool));
- `CompletableFuture.supplyAsync`, `runAsync` and every `…Async` stage without an executor argument, and in Java 25 also the timers behind `orTimeout`, `completeOnTimeout` and `delayedExecutor` ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer), [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation));
- `Arrays.parallelSort` and `Arrays.parallelPrefix`, which invoke `ForkJoinTask`s from the calling thread; `parallelSort` of objects sorts sequentially when the array has at most 8,192 elements (`MIN_ARRAY_SORT_GRAN = 1 << 13`) or the common pool's parallelism is 1 [Src: JDK 25, java.util.Arrays](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Arrays.java) ([04 §9](04-java-collections-internals.md#9-utilities-sorting-and-collection-equality));
- `ConcurrentHashMap`'s bulk `forEach`, `search` and `reduce` above their `parallelismThreshold`, which partition the work over "the `ForkJoinPool.commonPool()` that is used for all parallel computations" [Src: JDK 25, java.util.concurrent.ConcurrentHashMap](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ConcurrentHashMap.java) ([12 §8](12-concurrency-locks-atomics-collections.md#8-concurrenthashmap-internals-and-what-a-plain-hashmap-does-under-concurrent-writes));
- any `ForkJoinTask` forked or invoked outside a pool, like the lab's `new RangeSum(values, 1_000).invoke()` from a test thread [Lab: RecursiveSumTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/RecursiveSumTest.java).

That sharing is the whole risk. The common pool is sized for CPU work, typically a handful of threads, and every library in the process uses it. One code path that blocks in it (an HTTP call in a parallel stream, a `supplyAsync` around a JDBC query) holds those few threads, compensation does not help because socket and JDBC waits are unmanaged, and every unrelated parallel stream and default-executor `CompletableFuture` in the JVM waits behind it. [Q05.25](05-java-lambdas-streams-optional.md#q05-25) is that incident from the parallel-stream side and [Q13.17](#q13-17) from the pool's side. Virtual threads also run on a `ForkJoinPool`, but on their own scheduler pool, created by `VirtualThread.createDefaultScheduler()`, not on the common pool [Src: JDK 25, java.lang.VirtualThread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/VirtualThread.java) ([14](14-concurrency-virtual-threads.md)).

### Code

The lab has two pieces of production code: a recursive task written the way the Javadoc recommends, and a blocker that tells the pool when a worker waits. The approach for the task:
1. Below a threshold, loop: the sequential loop is the base case and the correctness reference.
2. Above it, split the range in two halves.
3. Fork the left half (it goes on this worker's deque, where a thief can take it), compute the right half on this thread, then join the left half; the join usually finds the left half still on the deque and runs it here, or helps the thief that took it.

```java
package dev.interview.concurrency.m13.s07;

import java.util.Objects;
import java.util.concurrent.RecursiveTask;

// Divide-and-conquer sum of a long[] range (M13 §7). At or below the threshold it loops; above it, it splits the range
// in two, forks the left half (pushed on this worker's own deque, where an idle worker may steal it), computes the
// right half on this thread, then joins the left half. The order fork, compute, join keeps this thread busy while the
// other half can run elsewhere; join before compute would leave it waiting.
public final class RangeSum extends RecursiveTask<Long> {

    private final long[] values;
    private final int from;
    private final int to;
    private final int threshold;

    public RangeSum(long[] values, int threshold) {
        this(Objects.requireNonNull(values), 0, values.length, threshold);
    }

    private RangeSum(long[] values, int from, int to, int threshold) {
        if (threshold < 1) {
            throw new IllegalArgumentException("threshold must be at least 1: " + threshold);
        }
        this.values = values;
        this.from = from;
        this.to = to;
        this.threshold = threshold;
    }

    @Override
    protected Long compute() {
        if (to - from <= threshold) {
            return sequentialSum(values, from, to);
        }
        int middle = (from + to) >>> 1;
        RangeSum left = new RangeSum(values, from, middle, threshold);
        RangeSum right = new RangeSum(values, middle, to, threshold);
        left.fork();
        long rightSum = right.compute();
        return left.join() + rightSum;
    }

    public static long sequentialSum(long[] values, int from, int to) {
        long sum = 0;
        for (int i = from; i < to; i++) {
            sum += values[i];
        }
        return sum;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s07/RangeSum.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s07/RangeSum.java)</sub>

`pool.invoke(new RangeSum(values, 1_000))` returns the sum on the calling thread; from a thread outside any pool, `new RangeSum(values, 1_000).invoke()` computes the top level on that thread and its forks in the common pool [Lab: RecursiveSumTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/RecursiveSumTest.java). For a sum of `long`s a parallel stream (`LongStream.of(values).parallel().sum()`) does the same splitting for you ([05 §8](05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool)); a hand-written task is worth it when the split is not over a collection: a tree, a recursive search, a divide-and-conquer algorithm.

The blocker turns a wait the pool cannot see into one it can. The approach: `isReleasable()` answers "no need to block" when the latch is open or the deadline has passed; `block()` waits for the remaining time and returns `true`, so `managedBlock` calls it once and then stops; the static `await` returns whether the latch opened, like `CountDownLatch.await(timeout)`.

```java
package dev.interview.concurrency.m13.s07;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;

// Waits for a CountDownLatch in a way a ForkJoinPool can see (M13 §7). A worker blocked in a plain latch.await() still
// counts as running, so the pool adds no thread and the tasks queued behind it wait. Inside
// ForkJoinPool.managedBlock the pool may first activate or create a spare worker, up to its maximum pool size. On a
// thread that is not a ForkJoinPool worker it is a plain bounded await.
public final class ManagedLatch implements ForkJoinPool.ManagedBlocker {

    private final CountDownLatch latch;
    private final long deadlineNanos;

    private ManagedLatch(CountDownLatch latch, long deadlineNanos) {
        this.latch = latch;
        this.deadlineNanos = deadlineNanos;
    }

    // Returns true if the latch reached zero, false if the timeout elapsed first.
    public static boolean await(CountDownLatch latch, Duration timeout) throws InterruptedException {
        ManagedLatch blocker = new ManagedLatch(Objects.requireNonNull(latch), System.nanoTime() + timeout.toNanos());
        ForkJoinPool.managedBlock(blocker);
        return latch.getCount() == 0;
    }

    @Override
    public boolean isReleasable() {
        return latch.getCount() == 0 || remainingNanos() <= 0;
    }

    @Override
    public boolean block() throws InterruptedException {
        latch.await(remainingNanos(), TimeUnit.NANOSECONDS);
        return true; // released or timed out: either way no more blocking is needed
    }

    private long remainingNanos() {
        return deadlineNanos - System.nanoTime();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s07/ManagedLatch.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s07/ManagedLatch.java)</sub>

The compensation tests show how a claim about thread creation is asserted without timing anything. Both workers of a parallelism-2 pool block, then one more task is submitted. A `ForkJoinPool` creates a thread beyond its parallelism only by compensating, so the extra task can complete while both workers are still blocked if and only if the blocking call was managed:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CompensationTest.java
// Three blocking calls, each run on both workers of a parallelism-2 pool:
CountDownLatch release = new CountDownLatch(1);
assertQueuedTaskRunsWhileTwoWorkersBlock(() -> ManagedLatch.await(release, MAX_BLOCK), release::countDown);

CompletableFuture<String> pending = new CompletableFuture<>();
assertQueuedTaskRunsWhileTwoWorkersBlock(pending::join, () -> pending.complete("done"));

LinkedBlockingQueue<String> queue = new LinkedBlockingQueue<>();
assertQueuedTaskRunsWhileTwoWorkersBlock(queue::take, () -> queue.addAll(List.of("a", "b")));

private static void assertQueuedTaskRunsWhileTwoWorkersBlock(Callable<?> blockingCall, Runnable unblock)
        throws Exception {
    ForkJoinPool pool = new ForkJoinPool(2);
    CountDownLatch started = new CountDownLatch(2);
    try {
        List<ForkJoinTask<?>> blocked = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            blocked.add(pool.submit(() -> {
                started.countDown();
                return blockingCall.call();
            }));
        }
        assertThat(started.await(BOUND.toSeconds(), TimeUnit.SECONDS)).isTrue();

        ForkJoinTask<String> queued = pool.submit(() -> "queued");

        assertThat(queued.get(BOUND.toSeconds(), TimeUnit.SECONDS)).isEqualTo("queued");
        assertThat(blocked).noneMatch(ForkJoinTask::isDone);
        assertThat(pool.getPoolSize()).isGreaterThan(2);
    } finally {
        unblock.run();
        Pools.shutdownAndAwait(pool);
    }
}
```

The unmanaged twin (`plainBlockingIsInvisibleToThePool`) blocks both workers in a plain `CountDownLatch.await` and asserts the opposite: pool size 2 and the extra task not done until the latch opens. Neither assertion depends on how fast anything runs, and each test runs 20 times per build.

### Failure modes and operations

- **Blocking I/O in the common pool.** A parallel stream or a `supplyAsync` without an executor that calls a remote service holds common-pool workers for the whole call, the pool does not compensate for socket or JDBC waits, and every other user of the common pool in the JVM queues behind it [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java) [Lab: CompensationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CompensationTest.java). Observability: low CPU with rising latency on endpoints that never block; a thread dump with every `ForkJoinPool.commonPool-worker-…` thread in a socket read under one code path ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)); `ForkJoinPool.commonPool().toString()` showing parallelism, active workers and queued submissions. Fix: give blocking work its own bounded executor ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)), or virtual threads ([14](14-concurrency-virtual-threads.md)); the incident is [Q05.25](05-java-lambdas-streams-optional.md#q05-25).
- **A pool that grows a thread per blocked task.** The other side of compensation: code that waits on `CompletableFuture.join` or a `BlockingQueue` inside a pool's tasks gets a spare thread per blocked worker, up to the pool's maximum, 256 spares for the common pool [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java) [Lab: CompensationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CompensationTest.java). Observability: `getPoolSize()` far above `getParallelism()`, and hundreds of `commonPool-worker` threads in a dump, most of them parked in `CompletableFuture$Signaller.block`. Fix: compose instead of joining inside tasks (`thenCompose`, `allOf`; [§8](#8-completablefuture-building-and-composing-asynchronous-results)), and keep waits outside the pool.
- **`RejectedExecutionException` from `join()`.** When a pool cannot add a spare (its maximum reached, or `maximumSpares=0` for the common pool), `managedBlock` throws "Thread limit exceeded replacing blocked worker", and `CompletableFuture.join` passes it to the caller although nothing was submitted [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java). Observability: that message in a stack trace under `ForkJoinPool.compensatedBlock`. Fix: the cause is too many tasks waiting inside the pool; remove the waits rather than raising the limit.
- **A threshold that is too small or too large.** Too small and the pool spends its time creating, pushing and stealing tiny tasks; too large and there are fewer pieces than workers [Src: JDK 25, java.util.concurrent.ForkJoinTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinTask.java). The result does not change ([Lab: RecursiveSumTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/RecursiveSumTest.java)), so only a benchmark tells them apart ([10 §4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)). Start from the Javadoc's 100 to 10,000 steps per task, or from a split into a few times more tasks than workers.
- **Joining before computing.** `left.fork(); left.join(); right.compute()` turns the recursion sequential on most levels, because the join usually pops `left` straight back off the worker's own deque. Observability: a correct result, one busy worker and the others idle. Fix: `left.fork(); right.compute(); left.join()`, or `invokeAll(left, right)`.
- **Expecting `shutdown` to stop the common pool, or to wait for it.** The calls have no effect, and the JVM exit kills whatever is still running there, because the workers are daemons [Lab: CommonPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolTest.java). Fix: wait on the futures (or `awaitQuiescence`) before exit, and use your own pool for work whose lifecycle you need to control.
- **Different pool sizes on different machines.** The common pool's parallelism comes from the CPU count the JVM sees at the moment it first touches the pool, so a container with a 1- or 2-CPU limit gets parallelism 1, and a laptop gets 7 or 15 [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java). Log `ForkJoinPool.getCommonPoolParallelism()` at startup, and do not tune it through the system property for one use case: it changes the pool for every library in the JVM.

> **Version notes.** Java 7: `ForkJoinPool`, `ForkJoinTask`, `RecursiveTask`, `RecursiveAction`, `ForkJoinWorkerThread` and `ManagedBlocker` (`@since 1.7`) [Src: JDK 25, java.util.concurrent.ForkJoinTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinTask.java). · Java 8: the common pool (`commonPool()`, `getCommonPoolParallelism()`, `@since 1.8`), `CountedCompleter`, `Executors.newWorkStealingPool` (`@since 1.8`), and the JDK users of the common pool (parallel streams, `CompletableFuture`, `Arrays.parallelSort`, the `ConcurrentHashMap` bulk methods); JEP 155 lists the `ForkJoinPool` improvements among its concurrency updates [Final since Java 8, JEP 155] [Doc: JEP 155](https://openjdk.org/jeps/155) [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). · Java 9: the constructor with `maximumPoolSize`, `minimumRunnable`, `saturate` and `keepAliveTime` (`@since 9`) [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). · Java 19: `setParallelism`, `lazySubmit` and `close()`; Java 20: `externalSubmit`; Java 22: `invokeAllUninterruptibly` (each `@since` that release). · Java 25 (default): `ForkJoinPool` implements `ScheduledExecutorService` ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)), and `CompletableFuture`'s default executor is `ForkJoinPool.asyncCommonPool()`, the common pool with a parallelism of 0 raised to 2 [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java) [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java). Before that, when the common pool's parallelism was 1 or less (a JVM that sees one or two CPUs), every async task without an executor got a new thread: Java 8 started one in `execAsync` [Src: JDK 8 GA, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk8u/blob/jdk8-b120/jdk/src/share/classes/java/util/concurrent/CompletableFuture.java), and Java 21 and 24 used a private `ThreadPerTaskExecutor` [Src: JDK 21, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java) [Src: JDK 24, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-24-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). A service on a 2-CPU container that moves from Java 21 to 25 therefore goes from a thread per `supplyAsync` to one shared worker; [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation) covers what that does to latency.

### Best practices and anti-patterns

- **Use a `ForkJoinPool` for CPU-bound divide-and-conquer work and a `ThreadPoolExecutor` for independent request-style tasks**, because stealing pays off when tasks spawn subtasks, and a `ThreadPoolExecutor` gives the bounded queue and rejection policy that request work needs ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).
- **Write the recursion as fork one half, compute the other, join**, because the thread then works while the forked half waits to be stolen; joining first makes it sequential.
- **Give every recursive task a threshold and a sequential base case**, because the base case is both the speed and the correctness reference.
- **Keep blocking calls out of the common pool**: pass your own executor to every `CompletableFuture.*Async` call that does I/O and never put I/O in a parallel stream, because the common pool is shared by the whole JVM and does not compensate for I/O.
- **Wrap an unavoidable wait inside a pool task in `ForkJoinPool.managedBlock`** (as `ManagedLatch` does), because an unmanaged wait leaves the pool one thread short; and know that compensation only keeps one spare runnable.
- **Do not tune the common pool for one use case**, because `setParallelism` and the system property change it for every user in the JVM; build a dedicated `ForkJoinPool` instead, and shut it down yourself.
- **Read `getCommonPoolParallelism()` at startup and log it**, because it depends on the CPUs the container shows the JVM.
- **Anti-pattern: `new ForkJoinPool()` per request**, because each pool starts its own threads; create pools once and reuse them.
- **Anti-pattern: using a `ForkJoinPool` as a bounded executor**, because it has no queue bound and no rejection policy, so overload becomes an ever-growing set of queued tasks.

### Misconceptions and traps

- **"`ForkJoinPool` is not an `ExecutorService`; it only runs `ForkJoinTask`s."** Correction: it extends `AbstractExecutorService` and runs plain `Runnable`s and `Callable`s; what differs is the inside (per-worker deques, stealing, parallelism instead of core and maximum sizes) [Lab: ForkJoinPoolBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/ForkJoinPoolBasicsTest.java). Why it exists: the API is built around `fork`/`join`, and tutorials show nothing else.
- **"`join()` blocks the thread like `Future.get()`."** Correction: a joining worker first runs the joined task itself if it is still on its deque, or helps the worker that stole it, and only then waits [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). Why it exists: `ForkJoinTask` implements `Future`, so its `join` reads like `get`.
- **"Work stealing means tasks run in parallel in submission order."** Correction: a worker takes its own tasks newest-first by default, thieves take the oldest, and nothing orders tasks across workers [Lab: ForkJoinPoolBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/ForkJoinPoolBasicsTest.java). Why it exists: a `ThreadPoolExecutor` with a FIFO queue does start tasks in submission order, and people expect the same of every pool.
- **"`ManagedBlocker` restores the pool to full parallelism while tasks block."** Correction: by default the pool only guarantees one runnable worker (`minimumRunnable = 1`), up to its maximum; four managed blocks in a parallelism-4 pool gave one spare, not four (observed, not asserted), and past the maximum `managedBlock` throws [Lab: CompensationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CompensationTest.java). Why it exists: the Javadoc speaks of maintaining "enough active (or available) threads", which reads as "as many as before".
- **"Blocking in the common pool is fine because it adds threads when tasks block."** Correction: it compensates only for joins and managed blocks; socket reads, JDBC calls, `Thread.sleep` and a plain `CountDownLatch.await` are invisible to it [Lab: CompensationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CompensationTest.java). Why it exists: thread dumps of a busy common pool sometimes show many more workers than its parallelism, which are compensation for `CompletableFuture.join`, not for I/O.
- **"`commonPool().shutdown()` at the end of `main` waits for async work."** Correction: it does nothing, and the JVM's exit ends the pool's daemon workers with whatever they were running [Lab: CommonPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolTest.java). Why it exists: on every other `ExecutorService`, `shutdown` followed by `awaitTermination` is the right ending ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)).
- **"The common pool has as many threads as CPUs."** Correction: its parallelism is one less, and never below 1, so a one- or two-CPU container gets 1 [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java). Why it exists: `new ForkJoinPool()` and `newWorkStealingPool()` do default to the full processor count [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java).

Drilled in [Q13.16](#q13-16) and [Q13.17](#q13-17); parallel streams on this pool are [Q05.23](05-java-lambdas-streams-optional.md#q05-23) and [Q05.25](05-java-lambdas-streams-optional.md#q05-25).

## 8. `CompletableFuture`: building and composing asynchronous results
### The problem it solves

A product page endpoint needs three answers: the product from the catalog service, its price from the pricing service, and its rating from the review service. Each call takes about a second, and the first version of the code makes them one after another, so every page takes three seconds and holds a request thread the whole time. The calls do not depend on each other much: only the price needs the catalog's answer (it is looked up by SKU); the rating could be fetched while the catalog call is still running.

The tools of [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) and [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future) get you half-way. Submit the three calls to a pool and you get three `Future`s, but a `Future` can only be waited on: `get()` blocks the caller until the result is there. "When the catalog answers, ask pricing for that SKU" has to be written as "block on the catalog future, then submit the pricing call", which ties up a thread doing nothing but waiting, and "when all three are done, build the page" is a sequence of `get()` calls on the request thread. The code that says *what depends on what* is mixed with code that decides *which thread waits where*, and every extra dependency adds another blocked thread. A two-step call chain over five services turns into a small, fragile scheduler written by hand. This is the shape of [Q13.23](#q13-23) (ledger row honeywell-optum-md-01-77): the endpoint that takes 30 s because its calls run in sequence.

`CompletableFuture` (Java 8) separates the two concerns: you declare the dependencies as stages attached to futures, and the library runs each stage when its inputs are ready, without a thread parked on each wait. This section builds and composes such chains. [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation) covers what happens when they fail, which threads run the stages, timeouts and cancellation.

### Mental model

Think of a `CompletableFuture` as an empty labelled box with a list of instructions taped to it. Somebody, at some point, puts a value (or an error note) into the box: a pool thread that finished a task, a callback from a library, your own code. The moment the box is filled, the instructions taped to it are carried out: "when this box has a product, start the pricing call and put its answer in that other box", "when both of these boxes are full, combine them into a page". Each instruction produces a new box, which can carry instructions of its own. Nobody stands next to a box waiting; the instructions run when the box is filled.

Two things follow. A `CompletableFuture` is a result holder, not a task: it does not run anything by itself, and `new CompletableFuture<>()` is just an empty box that waits for someone to call `complete`. And a chain of stages is a graph of dependencies, not a sequence of steps: the product page is three boxes filled concurrently and a fourth that depends on them.

```mermaid
flowchart LR
    ID(["load(id)"]) --> P["product<br/>supplyAsync(catalog)"]
    ID --> R["rating<br/>supplyAsync(reviews)"]
    P -- "thenCompose:<br/>needs the sku" --> PR["price<br/>supplyAsync(pricing)"]
    P --> C1["thenCombine<br/>(product, price)"]
    PR --> C1
    C1 --> C2["thenCombine<br/>(priced, rating)"]
    R --> C2
    C2 --> PAGE(["the page future"])
```

What to notice: the catalog and review calls start together, the pricing call starts as soon as the catalog box is filled, and the page box is filled by the last combine; no thread waits between the boxes, and the caller gets the final box back at once, before any call has answered.

### How it actually works

**A result field and a stack of dependents.** A `CompletableFuture` holds one `volatile Object result` and a `volatile Completion stack`. A `null` result means "not done"; completion is a compare-and-set of `result` from `null` to the value, or to an `AltResult` that boxes a `null` value or holds an exception. Dependent actions are `Completion` objects pushed on a Treiber stack (a lock-free linked stack, [12 §5](12-concurrency-locks-atomics-collections.md#5-atomics-and-compare-and-set-atomicinteger-atomicreference-and-the-aba-problem)); whoever completes the future then "pops off and runs those actions" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). Because the result is set by one CAS, "when two or more threads attempt to `complete`, `completeExceptionally`, or `cancel` a CompletableFuture, only one of them succeeds" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). In the lab, a completed future returns `false` to a second `complete`, to `completeExceptionally` and to `cancel`, and keeps its first value; and when eight threads race to complete one future, exactly one call returns `true` and its value is the one kept, in 20 of 20 repetitions [Lab: ManualCompletionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ManualCompletionTest.java). Every stage method (`thenApply`, `thenCombine`, …) creates a new future and either runs the action at once, if its inputs are already complete, or pushes a `Completion` on its source's stack and re-checks for a completion that raced with the push. In the lab, two `thenApply` calls on one incomplete source make `getNumberOfDependents()` report 2 (an estimate meant for monitoring), and each returns its own future [Lab: CompositionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/CompositionTest.java). Dependencies "control the triggering of computations, but do not otherwise guarantee any particular ordering", so two stages attached to the same source may run in either order [Src: JDK 25, java.util.concurrent.CompletionStage](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletionStage.java).

**What is visible to a stage.** `CompletableFuture` is a `Future`, and the package guarantees that "actions taken by the asynchronous computation represented by a `Future` happen-before actions subsequent to the retrieval of the result via `Future.get()` in another thread" [Src: JDK 25, java.util.concurrent package-info](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/package-info.java). Underneath, the supplier's writes come before the CAS on the `volatile` result, and a dependent stage or a `join` reads that field before it uses the value, so the volatile write-read pair is the happens-before edge ([11 §8](11-concurrency-threads-and-jmm.md#8-the-java-memory-model-visibility-reordering-and-happens-before)). A value handed from one stage to the next needs no extra synchronization; state shared *between* parallel stages outside the futures still does.

**Creating futures.** Four ways, for four situations [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java):
- `supplyAsync(supplier, executor)` and `runAsync(runnable, executor)` submit a task to the executor and return a future the task completes; without the executor argument they use the default async pool, which [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation) examines (and [§7](#7-forkjoinpool-work-stealing-and-the-common-pool) showed is the shared common pool). This is the only step where `CompletableFuture` *starts* work.
- `completedFuture(value)` and `failedFuture(exception)` (Java 9) return futures that are already complete, for cached answers, validation failures and tests [Lab: ManualCompletionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ManualCompletionTest.java).
- `new CompletableFuture<>()` returns an incomplete future that your code completes later with `complete(value)` or `completeExceptionally(exception)`. That is how you bridge a callback API, a message reply or any event into a future: in the lab, a future completed from a thread named `callback-thread` ran both of its `thenApply` stages [Lab: ManualCompletionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ManualCompletionTest.java). [Exercise 12.3](12-concurrency-locks-atomics-collections.md#ex12-3) uses the same placeholder trick to make concurrent callers of a cache share one load.
- `obtrudeValue` and `obtrudeException` overwrite the result "whether or not already completed"; the Javadoc reserves them for error recovery and warns that dependents may already have used the old outcome [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). In the lab, a stage attached before `obtrudeValue("replaced")` keeps the length of `"original"` [Lab: ManualCompletionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ManualCompletionTest.java). Application code has no use for them.

**One input: `thenApply`, `thenAccept`, `thenRun`, `thenCompose`.** The `CompletionStage` method names say what the action takes and returns: *apply* takes the result and returns a new value (a `Function`), *accept* takes it and returns nothing (a `Consumer`, the new stage completes with `null`), *run* takes nothing (a `Runnable`) [Src: JDK 25, java.util.concurrent.CompletionStage](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletionStage.java). In the lab, `thenAccept` and `thenRun` stages complete with `null` after their actions ran, in chain order [Lab: CompositionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/CompositionTest.java). The one that trips people up is *compose*. When the next step is itself asynchronous, the function returns a stage, and `thenApply` would put that stage inside the result: `user.thenApply(this::lookUpScore)` has type `CompletableFuture<CompletableFuture<Integer>>`, and its `join()` returns a future, not a score. `thenCompose` takes a function returning a `CompletionStage` and "flattens": the new future completes when the inner stage completes, with the inner stage's result. The implementation applies the function, converts its answer with `toCompletableFuture()` and relays that future's outcome to the dependent [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). It is `flatMap` for futures, the way `thenApply` is `map` ([05](05-java-lambdas-streams-optional.md) for the stream and `Optional` versions). In the lab, the same function gives 30 through `thenCompose` and a nested future through `thenApply`; a function that returns `null` instead of a stage fails the composed future with a `CompletionException` caused by a `NullPointerException` [Lab: CompositionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/CompositionTest.java).

**Two inputs: *both* and *either*.** `thenCombine(other, (a, b) -> …)` runs when both futures have completed and combines their results; `thenAcceptBoth` and `runAfterBoth` are its consumer and runnable forms. The second source holds a `CoCompletion` that points at the same action, "shared so that at most one performs the action" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). In the lab, a combine stays incomplete after its first input completes and returns 250 × 4 = 1,000 after the second [Lab: CompositionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/CompositionTest.java). `applyToEither`, `acceptEither` and `runAfterEither` fire on whichever input completes first; with two inputs that complete concurrently, "no guarantees" are made about which result is used, and if only one of them fails, none about whether the dependent fails [Src: JDK 25, java.util.concurrent.CompletionStage](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletionStage.java). In the lab, completing the replica's future before the primary's makes `applyToEither` answer with the replica's value [Lab: CompositionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/CompositionTest.java).

**Many inputs: `allOf` and `anyOf`.** `allOf(cfs…)` returns a `CompletableFuture<Void>` that completes when all inputs complete; "the results, if any, of the given CompletableFutures are not reflected in the returned CompletableFuture, but may be obtained by inspecting them individually", and with no inputs it is already complete with `null` [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). The implementation, `andTree`, pairs the inputs into a balanced binary tree of `BiRelay` completions, and a `BiRelay` fires only when *both* of its sources have a result. So `allOf` does not fail fast: if one input fails, the returned future still waits for every other input, then completes exceptionally with a `CompletionException` holding that failure. In the lab, `allOf(a, b, c)` stays incomplete with `a` and `c` done and its `join()` returns `null` once `b` completes; `allOf(a, b)` with `a` failed stays incomplete until `b` completes, then fails with `a`'s exception as the cause [Lab: AllOfAnyOfTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/AllOfAnyOfTest.java). The usual way to get the results is to read them from the inputs once `allOf` has completed, when each `join()` returns immediately; the lab's `Futures.allAsList` wraps that pattern and keeps the input order. `anyOf(cfs…)` returns a `CompletableFuture<Object>` (the inputs may have different types) that completes "with the same result" as the first input to complete, *or with its failure*, wrapped in a `CompletionException`; with no inputs it never completes, and if an input is already complete when `anyOf` is called, it returns a completed future at once [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). In the lab, `anyOf` of a healthy and a broken future fails when the broken one completes first, although the healthy one succeeds a moment later [Lab: AllOfAnyOfTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/AllOfAnyOfTest.java). "The first *successful* answer" is not a JDK method; it is built by hand (complete one shared future from each input's success, and fail it only when all have failed).

**Reading a result: `join`, `get`, `getNow`, `resultNow`.** For the same failure the readers throw differently [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java):
- `get()` and `get(timeout, unit)` follow the `Future` contract: a checked `ExecutionException` whose cause is the original exception (unwrapped from the `CompletionException` the future stores), `InterruptedException` if the waiting thread is interrupted, `TimeoutException` from the timed form.
- `join()` throws the unchecked `CompletionException` with the original exception as its cause, which is why it fits inside lambdas; an interrupt does not end its wait (it keeps waiting and sets the thread's interrupt status again when it returns).
- `getNow(valueIfAbsent)` never waits: the fallback while incomplete, otherwise what `join` would return or throw.
- `resultNow()` and `exceptionNow()` (Java 19, declared on `Future`) never wait and throw `IllegalStateException` when the future is not in the matching state; `state()` returns `RUNNING`, `SUCCESS`, `FAILED` or `CANCELLED` [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java).

In the lab, a `supplyAsync` whose supplier throws `IllegalStateException("catalog down")` makes `join()` throw exactly a `CompletionException` and `get()` exactly an `ExecutionException`, both with that same exception instance as the cause; the same holds after `completeExceptionally`, where `exceptionNow()` returns the original exception; `get(50, MILLISECONDS)` on an incomplete future throws `TimeoutException` and leaves the future incomplete [Lab: JoinVsGetTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/JoinVsGetTest.java). How a failure travels through the stages before anybody reads it is [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation).

**Exposing a future without letting callers complete it.** Every `CompletionStage` method of `CompletableFuture` returns a `CompletableFuture`, so a caller who receives one can call `complete` on it and answer on your behalf. Two Java 9 methods prevent that [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java):
- `copy()` returns a new future that follows this one, "equivalent to `thenApply(x -> x)`": completing the copy does not touch the original. In the lab, a copy completed with `"forged"` keeps that value while the original and another copy see `"real"`; a copy of a failed original fails with a `CompletionException` around the original's exception [Lab: ManualCompletionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ManualCompletionTest.java).
- `minimalCompletionStage()` returns an instance of the private `MinimalStage` subclass, whose `complete`, `completeExceptionally`, `cancel`, `obtrude…`, `get`, `join`, `getNow`, `isDone` and the other non-`CompletionStage` methods all throw `UnsupportedOperationException`. Its `toCompletableFuture()` returns a *new*, ordinary future that follows the stage. In the lab, casting the stage back to `CompletableFuture` and calling `complete` or `join` throws that exception; the caller's converted copy can be completed with `1`, and a later conversion still sees the real quote, 12,050 [Lab: ManualCompletionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ManualCompletionTest.java).

The declared return type is the API decision: return `CompletionStage<T>` from a library or service method, and callers can compose but not wait or complete without converting first; return `CompletableFuture<T>` when the callers are your own code and need `join` or `allOf`. `java.net.http.HttpClient.sendAsync` returns a `CompletableFuture<HttpResponse<T>>` ([07 §8](07-java-modern-language-features.md#8-httpclient-and-the-library-changes-worth-knowing) and [Q07.19](07-java-modern-language-features.md#q07-19)), so everything here composes its responses directly.

### Code

The lab's product page service is the problem statement in code. The approach:
1. Wrap each blocking client call in `supplyAsync` on an executor the caller passes in, so the call runs on that pool and the method returns a future at once.
2. Start the calls that need nothing (catalog, reviews) immediately.
3. Chain the call that needs the catalog's answer with `thenCompose`, because its function starts another asynchronous call and so returns a stage.
4. Combine the answers with `thenCombine` as they arrive, and return the final future without waiting.
5. For many pages, start every `load` first and gather the results with `allOf`.

```java
package dev.interview.concurrency.m13.s08;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

// Builds a product page from three downstream services (M13 §8). loadSequentially waits for each call in turn, so
// its latency is the sum of the three. load starts the catalog and review calls at once, starts the price call as
// soon as the catalog answer gives the sku (thenCompose: the next step is itself an asynchronous call), and
// combines the three answers when all have arrived. Every blocking call runs on the executor the caller provides,
// never on the common pool.
public final class ProductPageService {

    private final CatalogClient catalog;
    private final PricingClient pricing;
    private final ReviewClient reviews;
    private final Executor executor;

    public ProductPageService(CatalogClient catalog, PricingClient pricing, ReviewClient reviews, Executor executor) {
        this.catalog = Objects.requireNonNull(catalog);
        this.pricing = Objects.requireNonNull(pricing);
        this.reviews = Objects.requireNonNull(reviews);
        this.executor = Objects.requireNonNull(executor);
    }

    public ProductPage loadSequentially(String id) {
        Product product = catalog.product(id);
        Price price = pricing.price(product.sku());
        Rating rating = reviews.rating(id);
        return new ProductPage(product, price, rating);
    }

    public CompletableFuture<ProductPage> load(String id) {
        CompletableFuture<Product> product = call(() -> catalog.product(id));
        CompletableFuture<Rating> rating = call(() -> reviews.rating(id));
        CompletableFuture<Price> price = product.thenCompose(p -> call(() -> pricing.price(p.sku())));
        return product.thenCombine(price, PricedProduct::new)
                .thenCombine(rating, (priced, r) -> new ProductPage(priced.product(), priced.price(), r));
    }

    public CompletableFuture<List<ProductPage>> loadAll(List<String> ids) {
        return Futures.allAsList(ids.stream().map(this::load).toList());
    }

    private <T> CompletableFuture<T> call(Supplier<T> blockingCall) {
        return CompletableFuture.supplyAsync(blockingCall, executor);
    }

    private record PricedProduct(Product product, Price price) {}
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s08/ProductPageService.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s08/ProductPageService.java)</sub>

The three clients are one-method interfaces (`CatalogClient`, `PricingClient`, `ReviewClient`) and the answers are records (`Product`, `Price`, `Rating`, `ProductPage`) in the same package. In the lab, `loadSequentially` makes the catalog, pricing and review calls in that order on the caller's thread; `load` has the catalog and review calls in flight at the same moment (each fake counts down a shared `CountDownLatch(2)` and waits for it, so neither could return if they ran one after the other), runs all three calls on `page-` pool threads, and calls pricing only after the catalog answered, in 20 of 20 repetitions; a pricing failure fails the page with a `CompletionException` holding the pricing exception; `loadAll("p3", "p1", "p2")` returns the pages in that order [Lab: ProductPageServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ProductPageServiceTest.java). The private `PricedProduct` record carries the first combine's two values to the second, instead of a `join()` inside a lambda.

`allAsList` is the gathering helper. The approach: build `allOf` from the list, then, in a stage that runs only after every input has completed, read each input with `join()`, which returns immediately at that point.

```java
package dev.interview.concurrency.m13.s08;

import java.util.List;
import java.util.concurrent.CompletableFuture;

// Turns a list of futures into a future of a list (M13 §8). allOf completes when every input has completed and
// carries no results (its value is null), so the results are read from the inputs afterwards: by then each join()
// returns at once. If any input fails, the returned future fails too, but only after all inputs have completed.
public final class Futures {

    private Futures() {}

    public static <T> CompletableFuture<List<T>> allAsList(List<CompletableFuture<T>> futures) {
        CompletableFuture<?>[] inputs = futures.toArray(CompletableFuture<?>[]::new);
        return CompletableFuture.allOf(inputs)
                .thenApply(
                        allDone -> futures.stream().map(CompletableFuture::join).toList());
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s08/Futures.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s08/Futures.java)</sub>

Concurrency is proved without a clock. Each fake call counts down a latch sized to the number of calls and waits for it to reach zero; a call can return `true` only if all the others were in flight at the same time:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/FanOutTest.java
private static Supplier<Boolean> fakeCall(CountDownLatch allInFlight, Duration patience) {
    return () -> {
        allInFlight.countDown();
        try {
            return allInFlight.await(patience.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    };
}

@RepeatedTest(20)
@DisplayName("M13 §8 · three independent calls started before joining run concurrently")
void startAllThenJoin() throws InterruptedException {
    ExecutorService pool = Executors.newFixedThreadPool(3);
    try {
        CountDownLatch allInFlight = new CountDownLatch(3);
        List<CompletableFuture<Boolean>> calls = List.of(
                CompletableFuture.supplyAsync(fakeCall(allInFlight, BOUND), pool),
                CompletableFuture.supplyAsync(fakeCall(allInFlight, BOUND), pool),
                CompletableFuture.supplyAsync(fakeCall(allInFlight, BOUND), pool));

        List<Boolean> sawTheOthers = Futures.allAsList(calls).join();

        assertThat(sawTheOthers).containsExactly(true, true, true);
    } finally {
        Pools.shutdownAndAwait(pool);
    }
}
```

The twin test, `joinEachInTurn`, starts a call, joins it, then starts the next, with a latch of 2 and 200 ms of patience: the first call always gives up and returns `false` because the second has not started, even though the pool has three threads. Starting everything before the first `join` is what makes the calls concurrent, not the pool [Lab: FanOutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/FanOutTest.java).

The callback bridge is the other way to create a future. The approach: create an incomplete future, complete it from the two callbacks, and return a minimal stage so the caller cannot complete it.

```java
package dev.interview.concurrency.m13.s08;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

// Adapts the callback API to a CompletionStage (M13 §8). The future is created incomplete, the callbacks complete it
// with the value or the error, and the caller gets a minimal stage: it can attach stages and convert it with
// toCompletableFuture(), but it cannot complete the adapter's future itself.
public final class AsyncQuotes {

    private final QuoteCallbackApi api;

    public AsyncQuotes(QuoteCallbackApi api) {
        this.api = Objects.requireNonNull(api);
    }

    public CompletionStage<Long> quote(String symbol) {
        CompletableFuture<Long> result = new CompletableFuture<>();
        api.requestQuote(symbol, new QuoteCallbackApi.Callback() {
            @Override
            public void onQuote(long cents) {
                result.complete(cents);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }
        });
        return result.minimalCompletionStage();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s08/AsyncQuotes.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s08/AsyncQuotes.java)</sub>

In the lab, the stage completes with 12,050 when the API calls `onQuote(12_050)`, and fails with a `CompletionException` whose cause has the message `market closed` when it calls `onError` [Lab: ManualCompletionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ManualCompletionTest.java). A callback that is never called leaves the future incomplete forever, which is why every bridge needs a timeout at the caller ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)).

### Failure modes and operations

- **Nested futures from `thenApply`.** A function that returns a future, passed to `thenApply`, gives `CompletableFuture<CompletableFuture<T>>`; code that joins the outer future gets the inner future back, and if the result is then dropped, the inner call's outcome (including its failure) is never observed [Lab: CompositionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/CompositionTest.java). The compiler shows the type, so the fix is to read it: a function returning a stage goes to `thenCompose`.
- **A `join()` inside a stage.** `allOf(a, b).thenApply(v -> a.join() + b.join())` is safe, because both are complete when the stage runs. A `join()` or `get()` on a future that is *not* complete, inside a stage or a task, blocks a pool thread until another task finishes: on a bounded pool that is the thread-starvation deadlock of [§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules), and on the common pool it makes the pool add compensating threads ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)). Observability: pool threads parked in `CompletableFuture$Signaller.block` in a thread dump ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). Fix: compose (`thenCompose`, `thenCombine`, `allOf`) and keep the only blocking `join` at the outer edge, or return the future to the caller so the chain continues there.
- **`allOf` waits for the slowest input, even after a failure.** One downstream fails in 10 ms and another hangs for 30 s: the combined future fails after 30 s, not 10 ms, because `allOf` does not fail fast [Lab: AllOfAnyOfTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/AllOfAnyOfTest.java). Under load the fan-out holds every request for its slowest call, and the latency of the slowest downstream becomes the latency of the page. Bound each input with a timeout ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)); if failing fast matters, complete a result future exceptionally from each input's failure, and give the whole fan-out a deadline.
- **Fan-out moves the limit to the executor.** Concurrent calls cut a page's latency to roughly its slowest path, but a page being built now holds up to three pool threads at the same moment instead of one request thread, and as faster pages let more requests through, every downstream sees more concurrent calls. The executor passed to `supplyAsync` is the bound: size it with [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure) and give it a bounded queue ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). When it is full, `supplyAsync` itself throws `RejectedExecutionException` to the caller, because it calls `executor.execute` before returning [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java); in the lab, a one-thread pool with a `SynchronousQueue` and its thread busy rejects the second `supplyAsync` that way [Lab: FanOutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/FanOutTest.java). Code that builds a chain must therefore handle a rejection at the call, not only a failed future. Observability: the pool's active count and queue size, and per-downstream concurrency next to latency. Per-call timeouts, bulkheads and hedging across services are [42](42-resilience-patterns.md).
- **A chain nobody observes.** A future whose result is never read, and that has no terminal stage handling failure, loses its failure silently: nothing logs it ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation) has the handlers).
- **A bridged future that is never completed.** A callback that never fires (a dropped message, a listener registered too late) leaves a future incomplete; every `join` on it blocks forever and every stage attached to it stays on its stack, holding references. Observability: `getNumberOfDependents()` growing on long-lived futures, and request threads parked in `join` with no time limit. Fix: complete every bridged future on every path, and put a deadline on it ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)).
- **Callers completing your future.** A `CompletableFuture` returned from a shared component can be completed by any caller, and the first completion wins for everybody, including the component's own `complete` later [Lab: ManualCompletionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ManualCompletionTest.java). Return `CompletionStage`, `copy()` or `minimalCompletionStage()` from shared code.

> [!NOTE]
> **Version notes.** Java 8: `CompletableFuture`, `CompletionStage` and `CompletionException` (`@since 1.8`) [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). · Java 9 (JEP 266, "More Concurrency Updates": "enhancements to the CompletableFuture API"): `orTimeout`, `completeOnTimeout` and `delayedExecutor` ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)), `copy`, `minimalCompletionStage`, `completedStage`, `failedFuture`, `failedStage`, `completeAsync`, `newIncompleteFuture` and `defaultExecutor` for subclasses (each `@since 9`) [Final since Java 9, JEP 266] [Doc: JEP 266](https://openjdk.org/jeps/266). · Java 12: `exceptionallyAsync`, `exceptionallyCompose` and `exceptionallyComposeAsync`, declared on `CompletionStage` (`@since 12`; [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)) [Src: JDK 25, java.util.concurrent.CompletionStage](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletionStage.java). · Java 19: `Future.state()`, `resultNow()` and `exceptionNow()`, overridden in `CompletableFuture` (`@since 19`) [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java). · Java 25 (default): the default async executor is `ForkJoinPool.asyncCommonPool()` ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool) Version notes, [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)). Code written for Java 8 often has hand-written `failedFuture` helpers (`new CompletableFuture<>()` plus `completeExceptionally`) and no way to restrict callers; both can go once the baseline is 9 or later.

### Best practices and anti-patterns

- **Start every independent call before the first `join`**, because concurrency comes from having the calls in flight together; joining each call before starting the next is sequential code on more threads ([Lab: FanOutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/FanOutTest.java)).
- **Pass an executor to `supplyAsync` and `runAsync` when the work blocks**, because the default is the JVM-wide common pool, sized for CPU work ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool), [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)); give the executor to the class through its constructor, as `ProductPageService` does, so tests can pass their own.
- **Use `thenCompose` when the next step is asynchronous and `thenApply` when it is a plain computation**, because `thenApply` with a stage-returning function nests the futures and loses the inner outcome.
- **Combine with `thenCombine` and `allOf` instead of `join` inside stages**, because a stage that blocks on an incomplete future holds a pool thread and can starve the pool ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)).
- **Read `allOf`'s results from its inputs, or through a helper like `allAsList`**, because `allOf` returns `CompletableFuture<Void>`; the helper keeps the input order and the types.
- **Return `CompletionStage` from APIs others call** (or `copy()`, or `minimalCompletionStage()`), because a returned `CompletableFuture` can be completed by any caller and the first completion wins for all.
- **Complete a bridged future on every path, including errors and timeouts**, because an incomplete future blocks every `join` on it forever and keeps its dependents in memory.
- **Keep the blocking `join` at the edge** (the controller, `main`, the test), because the point of the chain is that nothing inside it waits.
- **Anti-pattern: `CompletableFuture.supplyAsync(() -> call()).get()` right after creating it**, because it is a synchronous call that also occupies a pool thread.
- **Anti-pattern: `obtrudeValue` to "fix" a result**, because stages that already ran keep the old value ([Lab: ManualCompletionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ManualCompletionTest.java)).
- **Security:** a fan-out that runs on another pool does not carry the caller's thread-bound context (the authenticated user, the tenant, the MDC request ID) unless it is propagated explicitly, because that context lives in `ThreadLocal`s of the request thread; an authorization check inside a stage sees the pool thread's state ([§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces), [11 §11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)). Pass the identity into the call as an argument instead of reading it from the thread.

### Misconceptions and traps

- **"A `CompletableFuture` runs the task."** Correction: it is a result holder; `supplyAsync` and `runAsync` submit a task that completes it, and `new CompletableFuture<>()` runs nothing until somebody calls `complete` [Lab: ManualCompletionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ManualCompletionTest.java). Why it exists: most examples start with `supplyAsync`, so the class and the factory method blur together.
- **"`allOf` returns the results."** Correction: it returns `CompletableFuture<Void>`, whose `join()` is `null`; the results are read from the inputs [Lab: AllOfAnyOfTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/AllOfAnyOfTest.java). Why it exists: `Promise.all` in JavaScript and similar helpers in other libraries do return the results, and Java's varargs of mixed types cannot.
- **"`allOf` fails as soon as one input fails."** Correction: it waits for every input, then fails with a failed input's exception as the cause (if several failed, "may correspond to either") [Lab: AllOfAnyOfTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/AllOfAnyOfTest.java) [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). Why it exists: "the result fails if any input fails" is true, and the Javadoc does not say *when*.
- **"`anyOf` returns the first success."** Correction: it completes with the first *completion*, which may be a failure [Lab: AllOfAnyOfTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/AllOfAnyOfTest.java). Why it exists: it is used for "ask two replicas, take the fastest", where both usually succeed.
- **"`thenApply` runs asynchronously."** Correction: it runs on the thread that completes the source, or on the caller if the source is already complete; only the `…Async` variants hand the action to an executor ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation) proves both cases) [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). Why it exists: the stage is declared before the value exists, so it looks deferred to another thread.
- **"`thenApply` and `thenCompose` are interchangeable."** Correction: they are `map` and `flatMap`; given a function that returns a stage, `thenApply` nests it [Lab: CompositionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/CompositionTest.java). Why it exists: with a function returning a plain value they behave the same, and the nested type is easy to miss behind `var`.
- **"`join` and `get` are the same, one just avoids the checked exception."** Correction: they also wrap differently (`CompletionException` vs `ExecutionException`, same cause), and only `get` can be interrupted or given a timeout [Lab: JoinVsGetTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/JoinVsGetTest.java). Why it exists: on success they return the same value.
- **"Passing a pool makes the calls parallel."** Correction: only starting them before waiting does; `supplyAsync(a, pool).join()` then `supplyAsync(b, pool).join()` runs them one at a time on a pool of three [Lab: FanOutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/FanOutTest.java). Why it exists: "async" in the method name suggests that the concurrency comes from the call itself.

Drilled in [Q13.18](#q13-18), [Q13.19](#q13-19) and [Q13.23](#q13-23); [Exercise 13.2](#ex13-2) builds the bounded fan-out with deadlines, and [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation) continues with failures, threads, timeouts and cancellation.

## 9. `CompletableFuture`: exceptions, threads, timeouts and cancellation
### The problem it solves

The product page of [§8](#8-completablefuture-building-and-composing-asynchronous-results) is in production, its three calls running concurrently, and the first bad week brings three different outages. On Monday the review service returns errors: every page fails with a `500`, the log shows a `CompletionException` with the real error two levels down, and nobody wrote a fallback because the chain "looked like it handled errors". On Wednesday the pricing service stops answering without closing connections: each page waits on `join()` with no limit, request threads pile up behind it, and the service stops answering too. On Friday someone adds `orTimeout(2, SECONDS)` to the chain; pages now fail fast, but the pricing client's pool fills with calls that are still waiting on their sockets, and the next spike finds no thread to run anything (ledger row honeywell-optum-md-01-77 asks for exactly these per-call and total timeouts). A fourth surprise waits for the upgrade: the same code moved to Java 25 on a 2-CPU pod, where every `supplyAsync` without an executor now queues behind one shared worker.

Each outage is a question this section answers: where a failure goes and what each handler sees, which thread runs each stage, what a timeout stops, and what cancellation stops.

### Mental model

Go back to the labelled boxes of [§8](#8-completablefuture-building-and-composing-asynchronous-results). A box can be filled with an error note instead of a value. An instruction that expects a value ("add the tax", "combine with the rating") is not carried out when its box holds a note: it copies the note, in an envelope marked `CompletionException`, into its own box, and the note travels down the chain until it reaches an instruction written for notes (`exceptionally`, `handle`, `whenComplete`). Whoever fills a box carries out the instructions taped to it at that moment; an instruction taped to a box that is already full is carried out at once by whoever tapes it. An `…Async` instruction is not carried out by either: it is handed to a pool.

A timeout is an alarm clock next to the box: if the box is still empty when it rings, a "too late" note goes in. Cancelling writes a "cancelled" note. Neither one reaches the courier who is still out fetching the value; the courier comes back later, finds the box full, and the answer is thrown away.

```mermaid
sequenceDiagram
    participant C as caller (request thread)
    participant A as pool A (pricing-client)
    participant B as pool B (render)
    C->>A: supplyAsync(fetchPrice, poolA)
    C->>C: thenApply(addTax) registered (source pending)
    C->>C: thenApplyAsync(render, poolB) registered
    Note over C: the caller returns the future at once
    A->>A: fetchPrice returns, A completes the source
    A->>A: addTax runs on A (the completing thread)
    A->>B: render handed to pool B
    B->>B: render runs, completes the page future
    C->>C: thenApply(log) on the completed page runs on the caller
```

What to notice: the non-async `addTax` runs on whichever thread completed its source (pool A here, the caller if the source was already complete), and only the `…Async` stage moves to the pool it names; a slow `addTax` would hold a pricing-client thread.

### How it actually works

**How a failure is stored and relayed.** A failed future holds an `AltResult` whose `ex` field is the exception. When a supplier or a stage's function throws, the future stores the exception through `encodeThrowable`, which wraps it "as a wrapped CompletionException unless it is one already"; a dependent stage whose source failed does not call its function at all and completes with the source's exception, wrapped the same way, reusing the very same `CompletionException` object when the source already held one [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). `completeExceptionally(ex)` is the exception to the rule: it stores `ex` exactly as given. Three consequences, each observed in the lab [Lab: ExceptionPropagationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/ExceptionPropagationTest.java):
- a `supplyAsync` that throws, followed by two `thenApply` stages and an `exceptionally`, runs neither `thenApply` (a counter stays at 0), and `exceptionally` receives a `CompletionException` whose cause is the supplier's exception instance;
- an `exceptionally` attached directly to a future failed by `completeExceptionally` receives the raw exception, while one attached a stage later receives it wrapped; so a handler cannot assume either shape;
- a supplier that throws a `CompletionException` itself has that same object stored and thrown by `join()`, not a wrapper around it.

**Where a failure is caught.** Because every value-expecting stage relays the failure unchanged, a handler at the end of a chain sees the failure of *any* earlier stage: in the lab, an exception thrown by the first of four `thenApply` stages reaches the `exceptionally` after the fourth [Lab: ExceptionPropagationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/ExceptionPropagationTest.java). The handlers differ in what they receive and what the new stage completes with [Src: JDK 25, java.util.concurrent.CompletionStage](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletionStage.java):
- `exceptionally(fn)` is called only on failure, with the exception, and its return value becomes the result: it is the `catch` block of a chain. On success the value passes through untouched.
- `handle(fn)` is always called, with `(result, null)` or `(null, exception)`, and its return value replaces either; the new stage completes normally unless `fn` throws. In the lab, the same `handle` turns `1250` into `"price 1250"` and a failure into `"unavailable: CompletionException caused by down"`, and the second future is not completed exceptionally [Lab: ExceptionPropagationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/ExceptionPropagationTest.java).
- `whenComplete(action)` is always called and returns nothing: the new stage completes with the *same* outcome as its source. It is a `finally` for logging, metrics and cleanup. If the action itself throws, the source code of `uniWhenComplete` decides: after a success the action's exception becomes the stage's failure; after a failure the original exception is kept and the action's exception is added to it with `addSuppressed` [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). The lab asserts both, and that the original exception's `getSuppressed()` now contains the action's exception: the exception object is shared and mutated [Lab: ExceptionPropagationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/ExceptionPropagationTest.java).
- `exceptionallyCompose(fn)` (Java 12) is to `exceptionally` what `thenCompose` is to `thenApply`: the function returns a stage, so the recovery can be another asynchronous call. In the lab, a failed primary recovers with a `supplyAsync` that asks the replica [Lab: ExceptionPropagationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/ExceptionPropagationTest.java). `exceptionallyAsync` and `exceptionallyComposeAsync` run the handler on an executor.

**Reading the cause.** The readers already unwrap, each in its own way: `get()` throws an `ExecutionException` with the `CompletionException`'s cause; `join()` throws the stored `CompletionException` (or wraps a raw exception in one); `exceptionNow()` returns the cause of a stored `CompletionException` and throws `IllegalStateException` if the future was cancelled [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). In the lab, for a supplier that threw a `CompletionException` around an `IllegalArgumentException`, `join()` throws that `CompletionException` while `exceptionNow()` returns the `IllegalArgumentException` [Lab: ExceptionPropagationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/ExceptionPropagationTest.java). Handlers get no such help: code that branches on the exception type (a timeout gets a cached value, a `404` gets "not found") first strips `CompletionException` and `ExecutionException` wrappers, which is all the lab's `Failures.unwrap` does.

**Which thread runs a stage.** The Javadoc's policy is deliberately loose: "actions supplied for dependent completions of non-async methods may be performed by the thread that completes the current CompletableFuture, or by any other caller of a completion method" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). The implementation makes two cases certain. A stage method first reads `result`: if the source is already complete, the action runs right there, on the thread that called `thenApply`. Otherwise it pushes a `Completion` on the source's stack, and the thread that later completes the source pops and runs it. In the lab, a `thenApply` on a completed future runs on the test thread; one registered before a thread named `completer` completes the source runs on `completer`; and a `thenApply` after a `supplyAsync(…, pricing)` that was still running runs on `pricing-1`, the pool thread that completed it [Lab: StageThreadsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/StageThreadsTest.java). When the completion and the registration race, either thread may run the action, which is why no test pins that case and why code must not depend on it. The `…Async` variants never run the action inline: they call `execute` on the executor you pass, or on `defaultExecutor()` when you pass none. In the lab, `thenApplyAsync` without an executor runs on a `ForkJoinPool.commonPool-worker-…` thread and with a single-thread executor on its `pricing-1` thread [Lab: StageThreadsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/StageThreadsTest.java).

**The default executor.** In Java 25 `defaultExecutor()` returns `ASYNC_POOL`, which is `ForkJoinPool.asyncCommonPool()`: the common pool, after raising a configured parallelism of 0 to 2 [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java) [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). (The method's own Javadoc in the 25 sources still describes the older "one thread per async task" fallback; the code and the release note below say otherwise.) The common pool has `availableProcessors() - 1` workers, at least 1 ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)), so on a 2-CPU container `CompletableFuture`'s default executor is one thread for the whole JVM. In the lab, a child JVM with `-XX:ActiveProcessorCount=2` reports parallelism 1; a `supplyAsync` that blocks on a latch holds the only worker, and a second `supplyAsync` submitted meanwhile runs on the same `ForkJoinPool.commonPool-worker-…` thread and sees the latch already released: it started only after the first finished [Lab: SmallCommonPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/SmallCommonPoolTest.java). A latch wait is unmanaged, so the pool adds no compensating thread ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)); a socket read is no different. Up to Java 24 the same machine started a new thread for every such task [Doc: JDK 25 release notes, JDK-8319447](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8319447): an upgrade turns unbounded threads into a queue, which is safer for memory and much worse for latency if the tasks block. To change the default for a whole family of futures, subclass: override `newIncompleteFuture()` so that every dependent is of the subclass, and `defaultExecutor()` to return your pool, the recipe in the class Javadoc. In the lab, two chained `thenApplyAsync` calls without an executor on such a subclass both run on `app-async-1`, and the dependent is an instance of the subclass [Lab: StageThreadsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/StageThreadsTest.java).

**Timeouts.** `orTimeout(t, unit)` and `completeOnTimeout(value, t, unit)` (Java 9) schedule a small `Timeout` task and attach a `whenComplete` that cancels it if the future completes first. When it fires and the future is still incomplete, it calls `completeExceptionally(new TimeoutException())` or `complete(value)`; both methods return `this`, the same future, not a new stage [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). Nothing in that path knows which thread is computing the value, so the computation is not touched. In the lab, `orTimeout(100 ms)` on a `supplyAsync` whose supplier blocks makes the future fail with a `TimeoutException` within the 10 s bound (`join()` wraps it in a `CompletionException`, `get()` in an `ExecutionException`); the supplier's thread is not interrupted, finishes when released, and its late value is discarded; `completeOnTimeout("cached", …)` keeps `"cached"` after the late `"live"` arrives [Lab: TimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/TimeoutsTest.java). Because the timeout completes the future it was called on, `source.thenApply(f).orTimeout(…)` fails the dependent and leaves the source incomplete, and `get(timeout)` only ends the caller's wait: the future stays incomplete and completes later [Lab: TimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/TimeoutsTest.java). In Java 25 the `Timeout` runs on the common pool's delay scheduler, a single thread named `<pool name>-delayScheduler` that keeps the pool's timed tasks in a heap and runs internal "immediate mode" tasks itself; that mode is "designed for internal jdk usages in which the (non-blocking) action is to cancel, unblock or differently relay another async task" [Src: JDK 25, java.util.concurrent.DelayScheduler](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/DelayScheduler.java). So the non-async stages that a timeout triggers run on that thread: in the lab, an `exceptionally` after an `orTimeout(50 ms)` that fires runs on `ForkJoinPool.commonPool-delayScheduler` [Lab: StageThreadsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/StageThreadsTest.java). Slow work there delays every timeout in the JVM. `delayedExecutor(delay, unit, executor)` uses the same scheduler to hand a task to `executor` after the delay; in the lab the delayed task runs on the given `retry-1` thread [Lab: TimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/TimeoutsTest.java).

**Cancellation.** `CompletableFuture` "has no direct control over the computation that causes it to be completed", so "cancellation is treated as just another form of exceptional completion": `cancel` has "the same effect as `completeExceptionally(new CancellationException())`", and its `mayInterruptIfRunning` argument "has no effect in this implementation because interrupts are not used to control processing" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). A `FutureTask` ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)) owns the thread that runs it and can interrupt it; a `CompletableFuture` is only the box. In the lab, `cancel(true)` on a running `supplyAsync` returns `true`, the state is `CANCELLED` and `join()` throws `CancellationException`, but the supplier is not interrupted and runs to the end once released [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/CancellationTest.java). Dependents that had not completed "complete exceptionally, with a `CompletionException` caused by this `CancellationException`": in the lab such a dependent reports `isCompletedExceptionally()` but not `isCancelled()`. Cancellation also does not travel upstream: cancelling a dependent leaves its source to complete normally [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/CancellationTest.java). To stop the work, the work must be told: run it as a task whose `Future` can interrupt it and cancel that `Future` when the `CompletableFuture` fails (the lab's `InterruptibleFutures`, below), check a flag, or use the library's own cancellation. `HttpClient` is such a library: its default implementation returns futures that are "cancelable", futures derived from them through `newIncompleteFuture()` are cancelable too, and `cancel(true)` on one "attempts to cancel the HTTP exchange", with "no guarantee … as to exactly when" [Src: JDK 25, java.net.http.HttpClient](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.net.http/share/classes/java/net/http/HttpClient.java); the client and its executor are [07 §8](07-java-modern-language-features.md#8-httpclient-and-the-library-changes-worth-knowing).

### Code

The lab's `GuardedPriceService` answers Wednesday's and Friday's outages: the caller always gets an answer by its deadline, and the call itself also gives up, so a stuck pricing service does not keep the client's threads. The approach:
1. Run the blocking call with `supplyAsync` on an executor the class receives, never the common pool.
2. Pass the client its own timeout (`callTimeout`), so the blocking call returns or throws and frees its thread.
3. Put the caller's budget on the future with `orTimeout(deadline)`; the deadline fires even if the client ignores its timeout.
4. End with `handle`, unwrap the failure and map it to a fixed reason code, so every outcome is a `PriceQuote` and no failure escapes unobserved.

```java
package dev.interview.concurrency.m13.s09;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// Asks the pricing service for a price without ever failing the caller (M13 §9). Two timeouts with two jobs:
// - callTimeout is passed to the client, so the blocking call itself gives up and frees its pool thread;
// - deadline is the caller's budget (orTimeout): the future completes by then even if the call has not returned.
// handle() turns every outcome into a PriceQuote, after unwrapping the CompletionException.
public final class GuardedPriceService {

    private final PriceSource source;
    private final Executor executor;
    private final Duration callTimeout;
    private final Duration deadline;

    public GuardedPriceService(PriceSource source, Executor executor, Duration callTimeout, Duration deadline) {
        this.source = Objects.requireNonNull(source);
        this.executor = Objects.requireNonNull(executor);
        this.callTimeout = Objects.requireNonNull(callTimeout);
        this.deadline = Objects.requireNonNull(deadline);
    }

    public CompletableFuture<PriceQuote> price(String sku) {
        return CompletableFuture.supplyAsync(() -> fetch(sku), executor)
                .orTimeout(deadline.toNanos(), TimeUnit.NANOSECONDS)
                .handle((cents, failure) -> failure == null
                        ? PriceQuote.live(sku, cents)
                        : PriceQuote.unavailable(sku, reason(Failures.unwrap(failure))));
    }

    private long fetch(String sku) {
        try {
            return source.cents(sku, callTimeout);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
        }
    }

    static String reason(Throwable cause) {
        return switch (cause) {
            case TimeoutException deadlinePassed -> "deadline";
            case UncheckedIOException io when io.getCause() instanceof HttpTimeoutException -> "call-timeout";
            default -> "error";
        };
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s09/GuardedPriceService.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s09/GuardedPriceService.java)</sub>

In the lab, a source that honors its timeout yields `unavailable("call-timeout")` and the client thread becomes idle again; a source that throws `IOException("connection refused by 10.0.4.17:8443")` yields `unavailable("error")`, without the address [Lab: GuardedPriceServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/GuardedPriceServiceTest.java). The other test shows why both timeouts are needed. The source ignores its timeout, so only the deadline fires: the caller gets its answer, but the single client thread is still busy and the next request's call waits in the queue:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/GuardedPriceServiceTest.java
@RepeatedTest(5)
@DisplayName("M13 §9 · when only the deadline fires, the caller gets an answer but the call keeps its pool thread")
void deadlineAloneLeavesTheThreadBusy() throws InterruptedException {
    ThreadPoolExecutor pool = clientPool();
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch started = new CountDownLatch(1);
    try {
        PriceSource ignoresTimeout = (sku, timeout) -> {
            started.countDown();
            release.await(BOUND.toNanos(), TimeUnit.NANOSECONDS);
            return 1_250L;
        };
        GuardedPriceService service = new GuardedPriceService(ignoresTimeout, pool, SHORT, SHORT);

        assertThat(service.price("sku-1"))
                .succeedsWithin(BOUND)
                .isEqualTo(PriceQuote.unavailable("sku-1", "deadline"));
        assertThat(started.await(BOUND.toNanos(), TimeUnit.NANOSECONDS)).isTrue();
        assertThat(pool.getActiveCount()).isEqualTo(1);

        service.price("sku-2");
        assertThat(pool.getQueue()).hasSize(1);
    } finally {
        release.countDown();
        Pools.shutdownAndAwait(pool);
    }
}
```

The handler runs on whichever thread completed the future: the client thread for a live price, the delay scheduler for a deadline. It only builds a record, which is the kind of work both can afford.

When the work must actually stop on cancel or on a deadline, give the cancellation a path to the thread. The approach:
1. Create an incomplete `CompletableFuture` to hand to callers.
2. Submit the work to an `ExecutorService` as an ordinary task, which completes the `CompletableFuture` with the value or the failure; keep the task's `Future`.
3. Attach a `whenComplete` that calls `cancel(true)` on the task's `Future` when the `CompletableFuture` completes exceptionally, which covers `cancel`, `orTimeout` and `completeExceptionally`.

```java
package dev.interview.concurrency.m13.s09;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

// A CompletableFuture whose cancellation or timeout reaches the work (M13 §9). CompletableFuture.cancel(true) only
// completes the future: it has no handle on the thread running the supplier. Here the work is submitted as an
// ordinary task, whose Future can interrupt its thread, and the CompletableFuture cancels that Future as soon as it
// completes exceptionally (cancel, orTimeout, completeExceptionally). The work must still respond to interruption.
public final class InterruptibleFutures {

    private InterruptibleFutures() {}

    public static <T> CompletableFuture<T> supplyInterruptibly(Callable<? extends T> work, ExecutorService executor) {
        CompletableFuture<T> result = new CompletableFuture<>();
        Future<?> task = executor.submit(() -> run(work, result));
        result.whenComplete((value, failure) -> {
            if (failure != null) {
                task.cancel(true);
            }
        });
        return result;
    }

    private static <T> void run(Callable<? extends T> work, CompletableFuture<T> result) {
        try {
            result.complete(work.call());
        } catch (Throwable failure) { // every outcome must complete the future, or its callers wait forever
            result.completeExceptionally(failure);
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s09/InterruptibleFutures.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s09/InterruptibleFutures.java)</sub>

In the lab, `cancel(true)` on the returned future, and an `orTimeout(100 ms)` applied to it, both interrupt the blocked task; a normal value or failure completes the future as usual [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/CancellationTest.java). The interrupt only helps work that responds to it (a blocking queue, `Thread.sleep`, an interruptible channel); a classic blocking socket read does not, which is why the call's own timeout stays the first defense ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception) for the protocol). A `thenApply(…)` dependent of the returned future, cancelled or timed out, still does not reach the task: apply `orTimeout` and `cancel` to the future the helper returns.

### Failure modes and operations

- **A chain without a terminal handler.** A failure in a fire-and-forget chain (`supplyAsync(…).thenAccept(…)` whose future nobody keeps) is stored in a future nobody reads, and nothing logs it: unlike a thread's uncaught exception, there is no default handler [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). Observability: the missing side effect, never an error. Fix: end every chain that is not returned to a caller with `whenComplete` or `handle` that logs and counts the failure ([44](44-observability-logging-metrics-slos.md) for the logging side, [Q06.13](06-java-exceptions-strings-io.md#q06-13) for the same silence with `submit`).
- **Timeouts only at the caller.** `orTimeout` completes the future and leaves the call running ([Lab: TimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/TimeoutsTest.java)). Under a slow downstream, callers see fast failures while the calls behind them keep their threads; with a bounded pool the queue then grows and later requests time out without ever reaching the downstream, with an unbounded pool the thread count grows ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). Observability: client pool active count at its maximum while the caller's error rate is the timeout rate; dumps with the pool's threads in socket reads. Configuration: the client's connect and request timeouts, shorter than the caller's deadline (the Production scenario below).
- **Blocking on a future inside a stage.** A `join()` on an incomplete future inside a stage holds the thread running the stage, which is the pool thread that completed the source; on a bounded pool it can wait for work queued behind itself ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)). Compose instead ([§8](#8-completablefuture-building-and-composing-asynchronous-results)).
- **Heavy work in a non-async stage.** A non-async stage runs on the completing thread: a client's response thread, the delay scheduler after a timeout ([Lab: StageThreadsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/StageThreadsTest.java)), a pool sized for something else. A slow `exceptionally` after `orTimeout` holds the one scheduler thread that fires every common-pool timeout in the JVM, so unrelated timeouts fire late. Fix: `…Async(fn, executor)` for anything that blocks or computes for long.
- **The default executor on small machines.** On Java 25 with 2 CPUs (a common container limit) every `supplyAsync` without an executor shares one worker, and one blocking supplier delays all the others ([Lab: SmallCommonPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/SmallCommonPoolTest.java)); on Java 21 the same code started a thread per task. Observability: one `ForkJoinPool.commonPool-worker-…` thread in a blocking frame and `ForkJoinPool.commonPool().getQueuedSubmissionCount()` growing. Configuration: pass an executor; `-Djava.util.concurrent.ForkJoinPool.common.parallelism` changes the pool for every user in the JVM ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)). Deployment: an upgrade from 21 to 25 or a smaller CPU limit changes this without a code change, so load-test both.
- **Relying on `cancel(true)` to stop work.** It completes the future and leaves the computation running ([Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/CancellationTest.java)); a "cancel the slow ones" loop under load frees no thread. Fix: cancellation the work observes (`InterruptibleFutures`, a flag, the client's own cancel).
- **Fallbacks that hide outages.** A `handle` that turns every failure into a default value keeps pages up and also keeps dashboards green. Count the fallbacks by reason, as the `PriceQuote` reason codes allow, and alert on the rate.

> [!IMPORTANT]
> **Production scenario: `orTimeout` fired, but the downstream calls kept piling up.** *As the interviewer frames it:* "A checkout service calls a fraud-scoring API through `supplyAsync` on a 50-thread pool, with `orTimeout(2, SECONDS)` on each future. The fraud API degrades and answers in 40 s. Checkout returns errors after 2 s as designed, but ten minutes later it rejects every request, including ones that never call the fraud API. What happened?"
> **Reasoning.** `orTimeout` only completes the future: the supplier keeps running and holds its pool thread until the HTTP call returns [Lab: TimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/TimeoutsTest.java). With calls taking 40 s, 50 threads serve at most 50 calls per 40 s; everything beyond that queues, every queued call times out at the caller before it even starts, and, with a bounded queue, once it is full the submissions themselves fail with `RejectedExecutionException`, which `supplyAsync` throws to the caller ([§8](#8-completablefuture-building-and-composing-asynchronous-results)). If the pool is shared with other work, that work is starved too. Evidence: a thread dump with all 50 pool threads in a socket read under the fraud client ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)), the pool's active count at its maximum and its queue at capacity, and a caller timeout rate that matches the fraud API's latency curve. Fix: give the HTTP call its own request timeout below the caller's deadline, so threads come back; keep `orTimeout` as the caller's budget; give the fraud client its own bounded pool so a slow dependency cannot take threads from unrelated work; add a fallback decision for "fraud score unavailable". Prevention: every remote call has a client timeout, every pool is per dependency and bounded, and pool saturation is alerted on before the error rate; circuit breakers and bulkheads across services are [42](42-resilience-patterns.md). In the lab, the deadline alone leaves the client thread busy and the next call queued, and the call timeout frees it [Lab: GuardedPriceServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/GuardedPriceServiceTest.java).

> [!NOTE]
> **Version notes.** Java 8: `exceptionally`, `handle`, `whenComplete` and `cancel` with its "no effect" flag (`@since 1.8`); timeouts only by `get(timeout)` or a hand-written scheduler [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). · Java 9 (JEP 266): `orTimeout`, `completeOnTimeout`, `delayedExecutor`, `defaultExecutor` and `newIncompleteFuture` (`@since 9`) [Final since Java 9, JEP 266] [Doc: JEP 266](https://openjdk.org/jeps/266); until Java 24 their timers ran on one daemon thread of a private `ScheduledThreadPoolExecutor`, named `CompletableFutureDelayScheduler` [Src: JDK 24, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-24-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). · Java 12: `exceptionallyAsync`, `exceptionallyCompose`, `exceptionallyComposeAsync` (`@since 12`) [Src: JDK 25, java.util.concurrent.CompletionStage](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletionStage.java). · Java 19: `exceptionNow()` and `state()` [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java). · Java 25 (default): async methods without an executor always use the common pool, where earlier releases created "a new thread … for each async task" when its parallelism was below 2, and timeouts run on the common pool's delay scheduler (`ForkJoinPool` now implements `ScheduledExecutorService`) [Changed in Java 25: JDK-8319447] [Doc: JDK 25 release notes, JDK-8319447](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8319447) [Lab: StageThreadsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/StageThreadsTest.java). Java 8 code often has a hand-rolled `within(future, duration)` helper built on a `ScheduledExecutorService`; on 9 and later `orTimeout` replaces it.

### Best practices and anti-patterns

- **Give every remote call its own timeout, and the chain a deadline with `orTimeout`**, because the deadline frees the caller and only the call's timeout frees the thread ([Lab: GuardedPriceServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/GuardedPriceServiceTest.java)).
- **End every chain with a handler that observes failures** (`handle` or `whenComplete` at the edge), because a failure stored in a future nobody reads is never logged.
- **Put `exceptionally` or `handle` where the recovery makes sense, usually near the end**, because it catches the failure of any earlier stage; one per call when each call has its own fallback, one at the end for the whole page.
- **Unwrap before branching on the exception type**, because the same failure arrives raw or inside a `CompletionException` depending on where the handler is attached ([Lab: ExceptionPropagationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/ExceptionPropagationTest.java)).
- **Use `whenComplete` for side effects and `handle` to change the outcome**, because `whenComplete` passes the original outcome through and its own exception is only suppressed after a failure.
- **Pass an executor to every `…Async` method that may block**, because the default is the JVM-wide common pool, one thread on a 2-CPU container in Java 25 ([Lab: SmallCommonPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/SmallCommonPoolTest.java)).
- **Keep non-async stages short and non-blocking**, because they run on whichever thread completed the source, including a client's response thread and the delay scheduler.
- **Make cancellation reach the work explicitly** (a task `Future`, a flag, the client's cancel), because `CompletableFuture.cancel(true)` interrupts nothing.
- **Anti-pattern: `join()` with no deadline at the edge of a chain**, because one hung downstream then holds a request thread forever; use `orTimeout` on the chain, or `get(timeout)` at the edge.
- **Anti-pattern: `obtrudeException` or a second `complete` to "time out" a future by hand**, because `orTimeout` and `completeOnTimeout` already do it once, race-free, and cancel their timer when the future completes first.
- **Security:** map failures to fixed reason codes before they leave the service, as `PriceQuote` does, because exception messages carry internal host names, addresses, SQL and stack details; in the lab the client receives `"error"`, not `connection refused by 10.0.4.17:8443` ([Lab: GuardedPriceServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/GuardedPriceServiceTest.java)). Log the full exception server-side.

### Misconceptions and traps

- **"`thenApply` always runs on the pool."** Correction: a non-async stage runs on the thread that completes its source, or on the caller when the source is already complete; only `…Async` methods hand the action to an executor [Lab: StageThreadsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/StageThreadsTest.java). Why it exists: chains usually start with `supplyAsync`, so the first stages do happen to run on the pool.
- **"`cancel(true)` interrupts the task."** Correction: on a `CompletableFuture` the flag "has no effect", and the supplier runs to the end [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/CancellationTest.java). Why it exists: `Future.cancel(true)` does interrupt a `FutureTask` ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)), and `CompletableFuture` implements the same interface.
- **"`exceptionally` catches only the stage before it."** Correction: it catches the failure of any earlier stage, because every value stage in between relays the failure without running [Lab: ExceptionPropagationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/ExceptionPropagationTest.java). Why it exists: it is attached to one stage, so it looks like a handler for that stage only.
- **"`orTimeout` stops the work."** Correction: it completes the future with a `TimeoutException`; the supplier keeps its thread until it returns [Lab: TimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/TimeoutsTest.java). Why it exists: timeouts on blocking calls (`Socket.setSoTimeout`, a JDBC query timeout) do stop the call, and the name suggests the same.
- **"`exceptionally` always receives a `CompletionException`."** Correction: it receives the raw exception when attached to the future that `completeExceptionally` (or `orTimeout`, which calls it) completed, and a wrapped one a stage later [Lab: ExceptionPropagationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/ExceptionPropagationTest.java) [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). Why it exists: most chains start with `supplyAsync`, whose failures are always wrapped.
- **"Cancelling the future I hold cancels the whole chain."** Correction: cancellation flows to dependents as a `CompletionException`, never back to the source; and a dependent of a cancelled future fails without being `isCancelled()` [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/CancellationTest.java). Why it exists: `HttpClient`'s futures, and futures derived from them, do try to cancel the exchange, which looks like propagation [Src: JDK 25, java.net.http.HttpClient](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.net.http/share/classes/java/net/http/HttpClient.java).
- **"Without an executor, `supplyAsync` gets a fresh thread when the pool is small."** Once true: until Java 24, at common-pool parallelism below 2. Now: it always uses the common pool, one worker on 2 CPUs [Changed in Java 25: JDK-8319447] [Lab: SmallCommonPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/SmallCommonPoolTest.java). Why it exists: it was the documented behavior for ten years, and the 25 Javadoc of `defaultExecutor()` still says so.

Drilled in [Q13.20](#q13-20), [Q13.21](#q13-21), [Q13.22](#q13-22) and [Q13.23](#q13-23); [Exercise 13.2](#ex13-2) adds per-call timeouts and a total deadline to the fan-out, and [§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules) diagnoses the pool exhaustion that timeouts alone cause.

## 10. Spring `@Async` and `@Scheduled`: proxies, Boot's pools and their defaults
### The problem it solves

An invoicing service sends a PDF by email after each order, and the email call takes two seconds. A developer adds `@Async` to `sendInvoice` and expects the order endpoint to return at once. In the first test nothing changes: the endpoint still takes two seconds. Two reasons stack up. The application has no `@EnableAsync`, and the call is made from another method of the same class. After both are fixed the endpoint is fast, and the month-end batch brings the next surprise: invoices arrive forty minutes late. The thread dump shows eight `task-` threads, all inside the mail client, and a queue of thirty thousand waiting calls, because Spring Boot's executor never grows past eight threads (ledger rows architect-md-02-30 and architect-md-02-33 describe this pair of failures). The same week, the nightly cache refresh runs two hours late: a 40-minute report job holds the only thread Boot gives to `@Scheduled` methods.

Each surprise has one cause in the machinery this section takes apart: the proxy that turns a method call into a task, the rules that pick the executor, Boot's pool defaults, and the single scheduler thread.

### Mental model

Think of a bean with `@Async` methods as an office with a receptionist at the door. A call that comes through the door (from another bean, through the reference Spring injected) is not handed to the clerk who owns the method: the receptionist writes it on a ticket, drops it in a tray, and tells the caller "done" (or hands back a claim ticket, a `Future`). One of a fixed number of runners takes tickets from the tray and carries out the work. A call made inside the office, from one of the bean's own methods to another, never passes the receptionist: the clerk does it on the spot, on the caller's thread. With Boot's defaults there are eight runners and the tray has no bottom, so under load the tray fills and the runners never multiply.

`@Scheduled` is an alarm clock with one assistant. Each alarm hands a job to the same assistant, who finishes it before starting the next one; a long job makes every other alarm wait.

```mermaid
sequenceDiagram
    participant C as caller (request thread)
    participant P as proxy
    participant I as AsyncExecutionInterceptor
    participant E as executor (task-1..8)
    participant T as target bean
    C->>P: reports.render("daily")
    P->>I: invoke(method call)
    I->>E: submit(callable)
    I-->>C: CompletableFuture (returns at once)
    E->>T: render("daily") on task-N
    T-->>E: completedFuture(value)
    E-->>C: proxy's future completes with the value
    Note over T: self-invocation: this.render(...) inside T<br/>never reaches P and runs on the caller's thread
```

What to notice: the caller gets the proxy's future, not the one the method returns, and the only path to the executor goes through the proxy.

### How it actually works

**Turning it on.** Nothing is asynchronous until a configuration class carries `@EnableAsync`. It imports `ProxyAsyncConfiguration` (in the default `proxy` mode), which registers an `AsyncAnnotationBeanPostProcessor`; for every bean that has `@Async` on a method or on its class, that post-processor returns a proxy whose advice is an `AnnotationAsyncExecutionInterceptor` [Src: spring-context 7.0.10, EnableAsync](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/annotation/EnableAsync.java) [Src: spring-context 7.0.10, ProxyAsyncConfiguration](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/annotation/ProxyAsyncConfiguration.java). Spring Boot auto-configures an executor but never adds `@EnableAsync`: in the lab, the same bean without it is not a proxy and its `@Async` method runs on the calling thread; with it, the bean is a proxy and the method runs on a `task-` thread [Lab: AsyncProxyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncProxyTest.java). A proxy (an object Spring puts in front of the bean so that calls through it can be intercepted) is the subject of [16](16-spring-aop-and-proxies.md); with `@EnableAsync`'s default `proxyTargetClass = false`, Spring proxies the bean's interfaces when it has any and generates a subclass of the bean otherwise [Src: spring-aop 7.0.10, AbstractAdvisingBeanPostProcessor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/framework/AbstractAdvisingBeanPostProcessor.java) [Src: spring-aop 7.0.10, ProxyProcessorSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/framework/ProxyProcessorSupport.java). Only calls through the proxy are intercepted, which the reference documentation states for the default mode [Doc: Spring Framework 7.0.10 reference, Task Execution and Scheduling](https://docs.spring.io/spring-framework/reference/integration/scheduling.html). In the lab, with a class-based proxy, a call from one method of the bean to its own `@Async` method runs on the caller, the same method called through the proxy runs on a `task-` thread, a package-private `@Async` method called through the proxy from the same package is asynchronous, and a private one runs on the caller because a subclass cannot override it [Lab: AsyncProxyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncProxyTest.java).

**What the interceptor does per call.** `AsyncExecutionInterceptor.invoke` finds the executor for the method (cached per method after the first call), wraps the real call in a `Callable` (run the target method; if it returned a `Future`, wait on it for the value; on any exception call `handleError`), and hands the `Callable` to `doSubmit`, which picks the submission by the method's declared return type: `CompletableFuture` → `submitCompletable`, any other `Future` → `submit`, `void` → `submit` and return `null`, anything else → `IllegalArgumentException("Invalid return type for async method (only Future and void supported): …")` [Src: spring-aop 7.0.10, AsyncExecutionInterceptor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionInterceptor.java) [Src: spring-aop 7.0.10, AsyncExecutionAspectSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionAspectSupport.java). That last branch throws before anything is submitted: in the lab, an `@Async` method declared to return `String` fails at the call and its body never runs [Lab: AsyncReturnTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncReturnTypesTest.java). The method's own return value is a temporary handle: it returns `CompletableFuture.completedFuture(value)` on the executor thread, and the caller holds the future the proxy created, which completes with that value [Src: spring-context 7.0.10, Async](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/annotation/Async.java).

**Where exceptions go.** `handleError` decides by return type. For a `Future`-returning method it rethrows inside the `Callable`, so the proxy's future completes exceptionally: in the lab, `join()` throws a `CompletionException` whose cause is the method's `IllegalStateException` [Lab: AsyncReturnTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncReturnTypesTest.java). For a `void` method there is no caller left to tell, so the exception goes to the `AsyncUncaughtExceptionHandler`; the default, `SimpleAsyncUncaughtExceptionHandler`, logs it at error level ("Unexpected exception occurred invoking async method") and nothing else happens [Src: spring-aop 7.0.10, SimpleAsyncUncaughtExceptionHandler](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/SimpleAsyncUncaughtExceptionHandler.java). In the lab, an `AsyncConfigurer` bean that only supplies a handler receives the method name and the exception, on the `task-` thread [Lab: AsyncExceptionsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncExceptionsTest.java).

**Which executor runs the call.** `determineAsyncExecutor` tries, in order: the qualifier in `@Async("name")`, resolved to an `Executor` bean by qualifier or bean name; otherwise the default executor, which is the one an `AsyncConfigurer` bean returns (only one `AsyncConfigurer` may exist), else the unique `TaskExecutor` bean, else an `Executor` bean named `taskExecutor`; and when all of those fail, the interceptor creates a `SimpleAsyncTaskExecutor`, which starts a new thread per call [Src: spring-aop 7.0.10, AsyncExecutionAspectSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionAspectSupport.java) [Src: spring-context 7.0.10, AbstractAsyncConfiguration](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/annotation/AbstractAsyncConfiguration.java). Boot adds two rules on top. When no `Executor` bean exists (or `spring.task.execution.mode=force`), it creates `applicationTaskExecutor` and registers an `AsyncConfigurer` that returns it; if you declare your own `AsyncConfigurer`, Boot wraps it, so a configurer that only supplies an exception handler still gets Boot's executor [Src: spring-boot-autoconfigure 4.1.2, TaskExecutorConfigurations](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutorConfigurations.java). When you declare any `Executor` bean, Boot backs off completely and Spring's own lookup applies [Doc: Spring Boot 4.1.2 reference, Task Execution and Scheduling](https://docs.spring.io/spring-boot/reference/features/task-execution-and-scheduling.html). The lab shows the four outcomes: `@Async("mailExecutor")` runs on a `mail-` thread; with two executor beans of your own Boot defines no `applicationTaskExecutor`; a plain `@Async` in that context, where neither bean is named `taskExecutor`, runs on a `SimpleAsyncTaskExecutor-` thread (a new thread per call, with only an info-level log line to say so); with `mode=force` the plain `@Async` goes back to a `task-` thread [Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java) [Lab: AsyncExceptionsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncExceptionsTest.java).

**Boot's executor and why it stays at eight threads.** On platform threads, `applicationTaskExecutor` is a `ThreadPoolTaskExecutor` built from `spring.task.execution.*`, whose defaults are: `pool.core-size` 8, `pool.max-size` `Integer.MAX_VALUE`, `pool.queue-capacity` `Integer.MAX_VALUE`, `pool.allow-core-thread-timeout` `true`, `pool.keep-alive` 60 s, `thread-name-prefix` `task-`, `shutdown.await-termination` `false`, `mode` `auto` [Src: spring-boot-autoconfigure 4.1.2, TaskExecutionProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutionProperties.java) [Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java). A positive queue capacity becomes a `LinkedBlockingQueue` of that capacity, zero a `SynchronousQueue` [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java). The JDK pool underneath adds a thread beyond the core only when the queue refuses a task ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)), and a queue of `Integer.MAX_VALUE` never refuses, so the maximum is never reached: in the lab, 50 blocked calls leave 8 threads and 42 queued tasks. With `core-size=2`, `max-size=3` and `queue-capacity=2`, five calls fill two threads, the queue and a third thread, and the sixth call throws `TaskRejectedException` (a `RejectedExecutionException` subclass) from the proxy call itself, because the JDK pool's `AbortPolicy` rejection is translated by `ThreadPoolTaskExecutor` [Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java) [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java). With `spring.threads.virtual.enabled=true`, Boot builds a `SimpleAsyncTaskExecutor` on virtual threads instead: no pool and no queue, one new virtual thread per call (named `task-N` in the lab), limited only by `spring.task.execution.simple.concurrency-limit` if you set it [Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java) [Src: spring-boot-autoconfigure 4.1.2, TaskExecutorConfigurations](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutorConfigurations.java); virtual threads themselves are [14](14-concurrency-virtual-threads.md).

**`ThreadPoolTaskExecutor` around `ThreadPoolExecutor`.** Spring's class is a bean-friendly wrapper: it creates the JDK `ThreadPoolExecutor` when the bean is initialized, applies a `TaskDecorator` to every task ([§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)), translates rejections into `TaskRejectedException`, exposes `getPoolSize()`, `getActiveCount()` and `getQueueSize()` (and the JDK pool itself through `getThreadPoolExecutor()`), and shuts the pool down when the context closes [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java). The bean's own shutdown does not wait by default: it calls `shutdownNow()`, which interrupts running tasks and cancels queued ones; Boot's `spring.task.execution.shutdown.await-termination=true` switches it to `shutdown()` plus a wait of `shutdown.await-termination-period` [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java) [Src: spring-boot 4.1.2, ThreadPoolTaskExecutorBuilder](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot/src/main/java/org/springframework/boot/task/ThreadPoolTaskExecutorBuilder.java). In an application context, close reaches that shutdown only after the lifecycle stop phase: since Spring 6.1 the executor is a `SmartLifecycle`, so by default close first pauses it and waits for the tasks that are executing, up to the phase timeout (10 s in plain Spring, 30 s with Boot's `spring.lifecycle.timeout-per-shutdown-phase`), and only then calls `shutdownNow()` [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java) [Src: spring-context 7.0.10, ExecutorLifecycleDelegate](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorLifecycleDelegate.java) [Src: spring-context 7.0.10, DefaultLifecycleProcessor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/context/support/DefaultLifecycleProcessor.java) [Src: spring-boot-autoconfigure 4.1.2, LifecycleProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/context/LifecycleProperties.java). The await period bounds how long close waits, not how long the work runs, and a queued `@Async` call that returns `CompletableFuture` and is cancelled at shutdown leaves its caller's future incomplete: [Exercise 13.4](#ex13-4) shows both and fixes them. The JDK semantics of the two calls are [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future).

**`@Scheduled`.** `@EnableScheduling` registers a `ScheduledAnnotationBeanPostProcessor`, which turns each `@Scheduled` method of a bean into a task for a `TaskScheduler`: `fixedRate` and `fixedDelay` (milliseconds unless `timeUnit` says otherwise, with an optional `initialDelay`) map to `scheduleAtFixedRate` and `scheduleWithFixedDelay`, a `cron` expression (resolved in the time zone of the `zone` attribute) to a trigger that computes the next run after each run; scheduled methods take no arguments and return `void` (reactive return types aside) [Doc: Spring Framework 7.0.10 reference, Task Execution and Scheduling](https://docs.spring.io/spring-framework/reference/integration/scheduling.html). On a `ThreadPoolTaskScheduler`, the fixed forms go straight to the JDK `ScheduledThreadPoolExecutor`, and a cron trigger to Spring's `ReschedulingRunnable`, which schedules the next run only when the current one has ended [Src: spring-context 7.0.10, ThreadPoolTaskScheduler](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskScheduler.java). The JDK rule of [§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer) therefore holds: one trigger never runs its method twice at once. In the lab, a `fixedRate = 10` job whose first run lasts far longer than 10 ms never had two runs in flight, even with two scheduler threads [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java). Several `@Scheduled` annotations on one method are separate triggers and may overlap [Doc: Spring Framework 7.0.10 reference, Task Execution and Scheduling](https://docs.spring.io/spring-framework/reference/integration/scheduling.html). The scheduler is found like the executor: a unique `TaskScheduler` bean, else one named `taskScheduler`, else a `ScheduledExecutorService` bean, else a local `Executors.newSingleThreadScheduledExecutor()` [Src: spring-context 7.0.10, TaskSchedulerRouter](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/config/TaskSchedulerRouter.java). When scheduling is enabled and you defined no `TaskScheduler` or `ScheduledExecutorService`, Boot supplies `taskScheduler`, a `ThreadPoolTaskScheduler` with `spring.task.scheduling.pool.size` 1 and prefix `scheduling-` (a `SimpleAsyncTaskScheduler` on virtual threads when they are enabled) [Src: spring-boot-autoconfigure 4.1.2, TaskSchedulingProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskSchedulingProperties.java) [Src: spring-boot-autoconfigure 4.1.2, DefaultTaskSchedulerConfiguration](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/DefaultTaskSchedulerConfiguration.java). So with or without Boot, every `@Scheduled` method in the application shares one thread unless you configure more.

**Exceptions in scheduled methods.** Spring wraps each periodic task in a `DelegatingErrorHandlingRunnable` whose default handler for repeating tasks logs the exception at error level and suppresses it, so the next run still happens [Src: spring-context 7.0.10, TaskUtils](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/support/TaskUtils.java). In the lab, a job that throws on its first run keeps running [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java). This is the opposite of a bare `ScheduledExecutorService`, where one exception ends the periodic task silently ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer), [Q06.13](06-java-exceptions-strings-io.md#q06-13)).

### Code

**A bean with every return type.** Approach: one bean whose `@Async` methods cover the supported return types and one that is refused, so each test asks one question about the proxy.

1. `refresh` returns `void`: the caller gets nothing back, and a failure would go to the uncaught-exception handler.
2. `render` returns `CompletableFuture<String>`: the body wraps its value in `completedFuture`, and the caller receives the proxy's future.
3. `renderBroken` and `purge` throw, to show where each kind of failure goes.
4. `title` returns `String`, which the interceptor refuses; `titleCalls` proves the body never ran.

```java
package dev.interview.concurrency.m13.s10;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.scheduling.annotation.Async;

// The @Async return types Spring supports (void, Future, CompletableFuture) and one it refuses (String).
public class AsyncReports {

    private final ThreadLog log;
    private final AtomicInteger titleCalls = new AtomicInteger();

    public AsyncReports(ThreadLog log) {
        this.log = log;
    }

    @Async
    public void refresh(String reportId) {
        log.record();
    }

    @Async
    public CompletableFuture<String> render(String reportId) {
        log.record();
        return CompletableFuture.completedFuture(
                reportId + " rendered on " + Thread.currentThread().getName());
    }

    @Async
    public CompletableFuture<String> renderBroken(String reportId) {
        throw new IllegalStateException("template missing for " + reportId);
    }

    @Async
    public void purge(String reportId) {
        throw new IllegalStateException("purge failed for " + reportId);
    }

    @Async
    public String title(String reportId) {
        titleCalls.incrementAndGet();
        return "Title of " + reportId;
    }

    public int titleCalls() {
        return titleCalls.get();
    }
}
```
<sub>Source: [labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncReports.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncReports.java)</sub>

In the lab, `render` completes with a value that names a `task-` thread, `renderBroken`'s future fails with the `IllegalStateException` as its cause, and `title` throws `IllegalArgumentException` at the call with `titleCalls()` still 0 [Lab: AsyncReturnTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncReturnTypesTest.java).

**Proving that Boot's executor does not grow.** Approach: fill the executor with calls that block on a latch, then read its counts while nothing can move.

1. Start a context with Boot's `TaskExecutionAutoConfiguration` and `@EnableAsync` (the runner's `boot` field).
2. Make 50 calls to an `@Async` method that waits on a closed latch.
3. Read `getPoolSize()` and `getQueueSize()`: every count is fixed because no task can finish.
4. Open the latch in `finally`, so the context can close.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java
    @Test
    @DisplayName("M13 §10 · Boot's executor stays at 8 threads while its queue grows")
    void neverGrowsPastTheCore() {
        boot.withBean(BlockingReports.class).run(context -> {
            BlockingReports reports = context.getBean(BlockingReports.class);
            ThreadPoolTaskExecutor executor = context.getBean("applicationTaskExecutor", ThreadPoolTaskExecutor.class);
            CountDownLatch gate = new CountDownLatch(1);
            try {
                for (int i = 0; i < 50; i++) {
                    reports.export(gate);
                }

                assertThat(executor.getPoolSize()).isEqualTo(8);
                assertThat(executor.getQueueSize()).isEqualTo(42);
            } finally {
                gate.countDown();
            }
        });
    }
```

The bounded configuration a production service should start from is a few properties; the lab binds the first three and the scheduler size through `ApplicationContextRunner` [Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java) [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java), and the shutdown names come from Boot's properties classes [Src: spring-boot-autoconfigure 4.1.2, TaskExecutionProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutionProperties.java) [Src: spring-boot-autoconfigure 4.1.2, TaskSchedulingProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskSchedulingProperties.java):

```properties
# Partial: application.properties fragment; the values are an example, not a sizing rule (§5)
spring.task.execution.pool.core-size=16
spring.task.execution.pool.max-size=32
spring.task.execution.pool.queue-capacity=500
spring.task.execution.shutdown.await-termination=true
spring.task.execution.shutdown.await-termination-period=30s
spring.task.scheduling.pool.size=4
spring.task.scheduling.shutdown.await-termination=true
spring.task.scheduling.shutdown.await-termination-period=30s
```

With a bounded queue the order of §3 applies: 16 threads, then 500 queued calls, then up to 32 threads, then `TaskRejectedException` at the caller, which the caller must handle (shed, retry later, or return `503`; [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). Sizing the numbers is [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure).

**Two jobs on one scheduler thread.** Approach: two `@Scheduled` methods on one bean, where the report's first run is held by a gate, and the test checks that the refresh job is due but has not run.

1. `buildReport` (fixed delay 50 ms) records its thread and blocks on the gate during its first run.
2. `refreshCache` (initial delay 20 ms, fixed delay 20 ms) only counts its runs.
3. The test waits until the report has started, then until the refresh task is overdue (`ScheduledTask.nextExecution()` returns `null` once its delay has passed), and asserts that the refresh count is still 0 and that the report ran on `scheduling-1`.
4. After the gate opens, the refresh runs.

```java
package dev.interview.concurrency.m13.s10;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.scheduling.annotation.Scheduled;

// Two independent jobs on whatever scheduler Boot provides: a report whose first run is long, and a cache refresh.
public class NightlyJobs {

    private final JobGate gate;
    private final ThreadLog reportThreads;
    private final AtomicInteger refreshes = new AtomicInteger();

    public NightlyJobs(JobGate gate, ThreadLog reportThreads) {
        this.gate = gate;
        this.reportThreads = reportThreads;
    }

    @Scheduled(fixedDelay = 50)
    public void buildReport() throws InterruptedException {
        reportThreads.record();
        gate.holdFirstRun();
    }

    @Scheduled(initialDelay = 20, fixedDelay = 20)
    public void refreshCache() {
        refreshes.incrementAndGet();
    }

    public int refreshes() {
        return refreshes.get();
    }
}
```
<sub>Source: [labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/NightlyJobs.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/NightlyJobs.java)</sub>

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java
    @RepeatedTest(3)
    @DisplayName("M13 §10 · Boot's scheduler has one scheduling- thread, so a blocked @Scheduled job delays another")
    void blockedJobDelaysTheOther() {
        boot.withBean(ThreadLog.class).withBean(NightlyJobs.class).run(context -> {
            JobGate gate = context.getBean(JobGate.class);
            NightlyJobs jobs = context.getBean(NightlyJobs.class);
            try {
                assertThat(gate.awaitStarted(BOUND)).isTrue();
                ScheduledTask refresh =
                        taskNamed(context.getBean(ScheduledAnnotationBeanPostProcessor.class), "refreshCache");

                await().atMost(BOUND).until(() -> refresh.nextExecution() == null);

                assertThat(context.getBean(ThreadLog.class).threads()).containsExactly("scheduling-1");
                assertThat(jobs.refreshes()).isZero();
            } finally {
                gate.open();
            }
            await().atMost(BOUND).until(() -> jobs.refreshes() > 0);
        });
    }
```

With `spring.task.scheduling.pool.size=2` the same pair behaves differently: the refresh runs at least three times while the report is still blocked [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java).

### Failure modes and operations

- **`@Async` that is not asynchronous.** Missing `@EnableAsync`, a call from inside the same bean, a private method, or a bean created with `new` instead of being injected: the method runs on the caller and nothing logs it ([Lab: AsyncProxyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncProxyTest.java)). Observability: the thread name in the method's log lines (`http-nio-…-exec-…` instead of `task-…`) and request latency that did not change. Fix: call through an injected reference (move the method to another bean), and keep proxy rules in mind ([16](16-spring-aop-and-proxies.md)).
- **A refused return type.** Since Spring Framework 6.0 an `@Async` method that returns neither `void` nor a `Future` throws `IllegalArgumentException` at every call ([Lab: AsyncReturnTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncReturnTypesTest.java)); before 6.0 the call ran and the caller got `null` (Version notes below). Code migrated from Spring Boot 2 can fail at runtime, only on the call path.
- **The unbounded queue hides overload.** Boot's default pool keeps 8 threads and queues everything else ([Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java)). Under a slow downstream, latency of async work grows with the queue, memory grows with queued arguments, and a restart loses every task still queued when close stops waiting, because the default shutdown ends in `shutdownNow` after the lifecycle phase timeout [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java) ([Exercise 13.4](#ex13-4)). Observability: the executor's `getQueueSize()` and `getActiveCount()` exported as metrics, with the active count pinned at 8 while the queue grows; the meters to export are those of [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure), and Actuator's side is [21](21-spring-boot-actuator-and-operations.md). Configuration: `spring.task.execution.pool.queue-capacity` and `max-size`, plus a rejection decision at the caller. [Q13.25](#q13-25) drills this incident.
- **The silent thread-per-call fallback.** Declaring two executor beans for other purposes, none named `taskExecutor` and no `AsyncConfigurer`, makes every plain `@Async` run on a new `SimpleAsyncTaskExecutor` thread ([Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java)); under load that is one platform thread per call with no limit, the failure of [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) and Q13.11. Observability: threads named `SimpleAsyncTaskExecutor-N` with growing N; the info line "More than one TaskExecutor bean found within the context, and none is named 'taskExecutor'" at the first call [Src: spring-aop 7.0.10, AsyncExecutionAspectSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionAspectSupport.java). Fix: an `AsyncConfigurer`, a qualifier on every `@Async`, or `spring.task.execution.mode=force`.
- **One executor for unrelated work.** Every unqualified `@Async` in the application, plus Spring MVC's asynchronous request handling and other integrations, share `applicationTaskExecutor` [Doc: Spring Boot 4.1.2 reference, Task Execution and Scheduling](https://docs.spring.io/spring-boot/reference/features/task-execution-and-scheduling.html). A slow dependency on one path fills the queue for all of them ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)). Fix: a named, bounded executor per dependency or workload, selected with `@Async("name")`.
- **Async work that still blocks.** `@Async` moves a blocking call to another thread; the thread still blocks, the downstream's connection pool is still the limit ([22](22-jdbc-and-connection-pooling.md)), and a caller that calls `.join()` or `.get()` right after the call is synchronous again with an extra hand-off (ledger rows architect-md-02-32, architect-md-02-35, architect-md-02-37). Non-blocking I/O is [19](19-spring-reactive-webflux.md); cheap blocking threads are [14](14-concurrency-virtual-threads.md).
- **`@Async` inside a transaction.** The async method runs on another thread, outside the caller's transaction, and may read before the caller commits ([17 §3](17-spring-transactions.md#3-transactional-through-the-proxy), [Q17.29](17-spring-transactions.md#q17-29)). Request-scoped beans and thread-bound context do not follow either ([15](15-spring-ioc-and-bean-lifecycle.md), [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)).
- **`@Scheduled` jobs queue behind each other.** One `scheduling-1` thread runs every job, so a long job delays all the others ([Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java)). Configuration: `spring.task.scheduling.pool.size`, or a job that hands long work to its own executor. Deployment: with several replicas every pod runs every job; coordination (ShedLock and similar) is [21](21-spring-boot-actuator-and-operations.md).
- **Shutdown cuts work in half.** On redeploy, the default executor and scheduler wait only up to the lifecycle phase timeout, then interrupt what is running and drop what is queued (above); a dropped `@Async` call that returns `CompletableFuture` leaves its caller waiting forever ([Exercise 13.4](#ex13-4)). Configuration: `spring.task.execution.shutdown.await-termination=true` with a period shorter than the platform's termination grace period, a second phase for work that outlives the period (Exercise 13.4's `GracefulTaskExecutor`), and jobs that can be resumed.

> [!IMPORTANT]
> **Production scenario: the nightly jobs ran late because one report took 40 minutes.** *As the interviewer frames it:* "A Boot service has three `@Scheduled` jobs: a cache refresh every 5 minutes, a session purge every 10 minutes, and a nightly report. After a data migration, the report takes 40 minutes instead of 2. For the next 40 minutes every night, customers see stale prices and sessions pile up in the store. Nothing errors. Why, and what do you change?"
> **Reasoning.** All three jobs run on Boot's default scheduler, a `ThreadPoolTaskScheduler` with one thread [Src: spring-boot-autoconfigure 4.1.2, TaskSchedulingProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskSchedulingProperties.java). While the report holds `scheduling-1`, the refresh and purge triggers come due and wait in the scheduler's queue; they run late [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java), and a fixed-rate job then runs its missed periods back to back [Lab: FixedRateVsFixedDelayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/FixedRateVsFixedDelayTest.java). Evidence: a thread dump with `scheduling-1` inside the report's query ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) and no other `scheduling-` thread; job start-time logs in which the refresh and purge start only after the report's end time; the report's duration graph. Fix: `spring.task.scheduling.pool.size` large enough for the jobs that may overlap, or better, keep the scheduler for triggering and hand the report to its own bounded executor, so a slow job cannot delay a fast one. Prevention: per-job duration and lag metrics (actual start minus planned start) with an alert, and a timeout inside long jobs. If the service runs on several pods, each pod runs each job; that is a separate decision ([21](21-spring-boot-actuator-and-operations.md)).

> [!NOTE]
> **Version notes.** Spring Framework 5.3 and earlier (Spring Boot 2.x): an `@Async` method with any other return type ran asynchronously and the caller received `null` [Src: spring-aop 5.3.39, AsyncExecutionAspectSupport](https://github.com/spring-projects/spring-framework/blob/v5.3.39/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionAspectSupport.java); Spring Framework 6.0 (Spring Boot 3.0) made it an `IllegalArgumentException` [Changed in Spring Framework 6.0: non-`void`, non-`Future` `@Async` methods are refused] [Src: spring-aop 6.0.0, AsyncExecutionAspectSupport](https://github.com/spring-projects/spring-framework/blob/v6.0.0/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionAspectSupport.java). · Spring Framework 6.0 deprecated `ListenableFuture` (and `AsyncResult`) in favor of `CompletableFuture`, and 7.0 removed `ListenableFuture` [Removed in Spring Framework 7.0] [Src: spring-core 6.2.10, ListenableFuture](https://github.com/spring-projects/spring-framework/blob/v6.2.10/spring-core/src/main/java/org/springframework/util/concurrent/ListenableFuture.java); `AsyncResult` is still present in 7.0.10, deprecated [Src: spring-context 7.0.10, AsyncResult](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/annotation/AsyncResult.java). · Spring Framework 6.1 / Spring Boot 3.2: `SimpleAsyncTaskExecutor.setVirtualThreads` (`@since 6.1`) and `spring.threads.virtual.enabled` [Src: spring-core 7.0.10, SimpleAsyncTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/SimpleAsyncTaskExecutor.java) [Src: spring-boot 4.1.2, Threading](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot/src/main/java/org/springframework/boot/thread/Threading.java). · Spring Boot 2.1: `spring.task.execution.*` and `spring.task.scheduling.*` arrive (`@since 2.1.0`); Boot 2.0 had no task auto-configuration, so `@Async` fell back to Spring's thread-per-call `SimpleAsyncTaskExecutor` [Src: spring-boot-autoconfigure 4.1.2, TaskExecutionProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutionProperties.java) [Src: spring-aop 7.0.10, AsyncExecutionInterceptor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionInterceptor.java). · Spring Boot 3.4 and earlier registered the executor under the names `applicationTaskExecutor` and `taskExecutor` [Src: spring-boot-autoconfigure 3.4.0, TaskExecutorConfigurations](https://github.com/spring-projects/spring-boot/blob/v3.4.0/spring-boot-project/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutorConfigurations.java); 3.5 added `spring.task.execution.mode` (`@since 3.5.0`) and wires the executor into `@Async` through an `AsyncConfigurer` instead [Added in Spring Boot 3.5] [Src: spring-boot-autoconfigure 4.1.2, TaskExecutorConfigurations](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutorConfigurations.java). · Spring Boot 4.x (default): the defaults and property names above.

> [!NOTE]
> **Framework vs language.** Java gives the machinery: `Executor`, `ThreadPoolExecutor` with its growth rule and rejection policies, `ScheduledThreadPoolExecutor` with its no-overlap rule for one periodic task, `CompletableFuture`, and the happens-before edges of submission ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)–[§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)). No Java language feature or JVM mechanism makes a method call asynchronous. Spring adds everything that makes `@Async` and `@Scheduled` work: the proxy that turns a call into a submitted `Callable` (and that a self-call bypasses), the executor lookup, the return-type rules, the uncaught-exception handler, the scheduler lookup and the log-and-continue error handler for periodic tasks, and `ThreadPoolTaskExecutor` as a lifecycle-managed wrapper. Boot adds only beans and defaults: `applicationTaskExecutor` (8 core threads, unbounded queue), `taskScheduler` (1 thread), the `spring.task.*` properties, and the back-off rules. When something does not run asynchronously, look at Spring (proxy, `@EnableAsync`, the executor chosen); when it runs late, look at the JDK pool underneath (threads, queue) and at Boot's defaults.

### Best practices and anti-patterns

- **Enable it once, in one configuration class, and check it in a test**, because without `@EnableAsync` (or `@EnableScheduling`) the annotations are ignored silently ([Lab: AsyncProxyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncProxyTest.java)).
- **Call `@Async` methods from another bean, through the injected reference**, because a self-call and a private method bypass the proxy.
- **Return `CompletableFuture<T>` (or `void` with a handler), never another type**, because other types are refused at the call since Spring 6.0, and a `CompletableFuture` carries both the value and the failure back to the caller.
- **Give every `void` `@Async` method's failures a home**: an `AsyncUncaughtExceptionHandler` that logs with context and counts, because the default only logs and nothing else notices.
- **Bound Boot's executor** (`queue-capacity`, `max-size`) **and decide what a rejection means at each call site**, because the default unbounded queue turns overload into hidden latency and lost work on restart ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).
- **Name an executor per workload and select it with `@Async("name")`**, because one shared executor lets a slow dependency delay unrelated work, and the thread prefix in logs and dumps then tells you which workload is stuck.
- **When you declare executor beans of your own, also declare which one `@Async` uses** (an `AsyncConfigurer`, a `taskExecutor` name, or `mode=force`), because otherwise an ambiguous lookup falls back to a new thread per call ([Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java)).
- **Size the scheduler for the jobs that may overlap, and hand long work to an executor**, because Boot's scheduler has one thread and a long job delays every other job.
- **Turn on `shutdown.await-termination` with a period inside the deployment's grace period**, because by default close waits only up to the lifecycle phase timeout and then interrupts running tasks and drops queued ones; the period bounds the wait, not the work, so pair it with a second phase ([Exercise 13.4](#ex13-4)).
- **Anti-pattern: `@Async` followed by `.join()` in the same request**, because the request thread waits anyway and the hand-off only adds a queue in the middle.
- **Security:** never put secrets or personal data in the arguments of `@Async` methods whose failures reach the uncaught-exception handler, because the handler receives the arguments (`params`) and a custom handler that logs them writes them to the logs [Src: spring-aop 7.0.10, AsyncUncaughtExceptionHandler](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncUncaughtExceptionHandler.java); log identifiers, not payloads ([44](44-observability-logging-metrics-slos.md)). Also bound the executor that serves user-triggered work, because an unbounded queue fed by an unauthenticated endpoint is a memory-exhaustion vector.

### Misconceptions and traps

- **"`@Async` makes the code non-blocking."** Correction: it moves the call to another thread, which still blocks on the same I/O and the same connection pool ([Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java) shows eight threads blocked while 42 calls wait). Why it exists: the caller returns at once, which looks like non-blocking I/O from the outside; reactive code ([19](19-spring-reactive-webflux.md)) is the non-blocking model.
- **"Boot's executor grows to many threads under load."** Correction: with the default unbounded queue it never exceeds its 8 core threads; the queue grows instead [Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java). Why it exists: `max-size` defaults to `Integer.MAX_VALUE`, and Boot's own reference says the 8 core threads "can grow and shrink according to the load" [Doc: Spring Boot 4.1.2 reference, Task Execution and Scheduling](https://docs.spring.io/spring-boot/reference/features/task-execution-and-scheduling.html); growth needs a bounded queue ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)).
- **"`@Async` works on any method of the bean."** Correction: only calls through the proxy are intercepted; a call from the same bean and a private method run on the caller [Lab: AsyncProxyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncProxyTest.java). Why it exists: the annotation sits on the method, so it looks like a property of the method rather than of the path the call takes.
- **"An `@Async` method that returns a value gives the caller `null`."** Once true: until Spring Framework 5.3. Now: the call throws `IllegalArgumentException` and the method never runs [Changed in Spring Framework 6.0: non-`void`, non-`Future` `@Async` methods are refused] [Lab: AsyncReturnTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncReturnTypesTest.java). Why it exists: many answers and blog posts were written against Spring 4 and 5.
- **"`@Scheduled` jobs run in parallel by default."** Correction: Boot's scheduler has one thread, and without Boot Spring creates a single-thread executor, so jobs run one after another [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java) [Src: spring-context 7.0.10, TaskSchedulerRouter](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/config/TaskSchedulerRouter.java). Why it exists: each job has its own annotation and its own trigger, which reads like its own thread.
- **"A `fixedRate` job that overruns starts a second copy."** Correction: one trigger never overlaps itself; late runs start after the current one ends [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java). Why it exists: "fixed rate" sounds like a promise to start on time whatever happens; overlapping runs come from several triggers on one method or from several pods.
- **"An exception in a `@Scheduled` method stops the job, as with `scheduleAtFixedRate`."** Correction: Spring logs it and keeps the schedule [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java). Why it exists: the JDK's periodic tasks do stop silently ([Q06.13](06-java-exceptions-strings-io.md#q06-13)), and `@Scheduled` uses them underneath.

Drilled in [Q13.24](#q13-24), [Q13.25](#q13-25) and [Q13.26](#q13-26); [Exercise 13.4](#ex13-4) builds a bounded, named executor with a decorator, and [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces) follows the request context onto these threads.

## 11. Context propagation across thread pools: MDC, security context and traces
### The problem it solves

A payments service puts a request ID into the logging context of every request, and its log pattern prints it, so one `grep` finds every line of one payment. After the fraud check moves into an `@Async` method ([§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)), the fraud check's log lines have an empty request ID. The audit row it writes has no user, because the security context is empty on that thread. In the tracing UI the payment's trace ends at the controller, and the fraud check appears as a separate trace with no parent. Nothing failed, but the support team can no longer follow one payment from end to end, and the auditors ask why some actions have no user.

All three are the same fact from [11 §11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal): the logging context (SLF4J's MDC, the "mapped diagnostic context"), Spring Security's `SecurityContextHolder` and the current trace span are all stored per thread, and a pool runs the task on a different thread, which never had them. Someone has to carry the context across. This section shows where the copy must happen, which tools do it (by hand, Spring's `TaskDecorator`, Micrometer's context snapshots, Spring Security's delegating executors), and the four ways a copy goes wrong.

### Mental model

Think of a hospital patient with a wristband. A nurse who takes a blood sample to the lab does not expect the lab technician to know whose blood it is: the nurse labels the tube at the bedside, before it leaves, and the technician reads the label, does the work, and takes the label off when the tube is done, so the next tube does not carry an old name. Context propagation is that label. The label is written on the caller's thread at the moment of submission (capture), read on the worker before the task runs (restore), and removed when the task ends (clean up, which means putting back whatever the worker had before).

```mermaid
sequenceDiagram
    participant R as request thread
    participant D as decorator / wrapper
    participant Q as pool queue
    participant W as worker thread
    R->>D: execute(task)
    Note over R,D: capture: read MDC, security context, trace on the request thread
    D->>Q: wrapped task (carries the captured values)
    Q->>W: worker takes the wrapped task
    Note over W: restore: remember the worker's own values, install the captured ones
    W->>W: task.run()
    Note over W: finally: put the worker's own values back (on a pool thread: none)
```

What to notice: the capture runs on the request thread, inside `execute`, and is the only step that can see the request's context. Everything after it runs later, on a thread that may serve a hundred other requests.

### How it actually works

**Nothing in Java copies context per task.** A `ThreadLocal` value belongs to the thread that set it, and a pool task runs on another thread, so the task sees nothing ([Lab: ThreadLocalOnPoolsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/ThreadLocalOnPoolsTest.java)). `InheritableThreadLocal` copies values when a thread is *created*, not when a task is submitted; a pool thread is created by whichever submission made the pool grow and keeps that copy for every later task, as 11 showed [Lab: InheritableThreadLocalTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/InheritableThreadLocalTest.java). So propagation is always code that wraps the task.

**Where the capture runs.** The only code that runs on the submitting thread is `execute` (or `submit`) itself, before the hand-off. A wrapping `Executor` reads the context there and returns a `Runnable` that holds the values; the worker installs them in `run`. Spring's `ThreadPoolTaskExecutor` does exactly this with a `TaskDecorator`: the `ThreadPoolExecutor` it builds overrides `execute` and calls `taskDecorator.decorate(command)` before `super.execute`, so `decorate` runs on the caller and the `Runnable` it returns runs on the worker [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java). `TaskDecorator` is a single-method interface (`Runnable decorate(Runnable)`), and its Javadoc warns that the `Runnable` it receives may be a wrapper of the user's task, which for a `Future`-based call does not propagate exceptions from `run`, so a decorator is the place for context, not for error handling [Src: spring-core 7.0.10, TaskDecorator](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/TaskDecorator.java).

**Restore means "put back what was there".** The wrapper must leave the worker as it found it. On a pool thread that means empty, but a task does not always run on a pool thread: under `CallerRunsPolicy` ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)) a rejected task runs on the submitting thread itself [Doc: ThreadPoolExecutor.CallerRunsPolicy, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.CallerRunsPolicy.html). A wrapper that calls `remove()` in `finally` then wipes the caller's own context in the middle of its request; one that saves the previous value and reinstates it does not ([Lab: SnapshotExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/SnapshotExecutorTest.java)). Spring Security's `DelegatingSecurityContextRunnable` follows the same rule: it reads the worker's original context in `run`, installs the delegate context, and in `finally` reinstates the original, clearing only when the original was empty [Src: spring-security-core 7.1.2, DelegatingSecurityContextRunnable](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/concurrent/DelegatingSecurityContextRunnable.java). (The reference's sketch of that class clears in `finally`; the shipped code restores [Doc: Spring Security reference, Concurrency Support](https://docs.spring.io/spring-security/reference/features/integrations/concurrency.html).)

**The MDC.** SLF4J's `MDC` is a per-thread map of strings, held by the logging backend's adapter (Logback here, through Boot's logging starter: slf4j-api 2.0.20, logback-classic 1.5.38 in the lab's dependency tree). Propagation uses three static methods: `getCopyOfContextMap()` returns a copy of the current thread's map "or null"; `setContextMap(map)` first clears the thread's map and then copies the given one, and accepts `null` since SLF4J 2.0.0; `clear()` empties it [Src: slf4j-api 2.0.20, MDC](https://github.com/qos-ch/slf4j/blob/v_2.0.20/slf4j-api/src/main/java/org/slf4j/MDC.java). A copy, not the map itself, crosses the thread boundary.

**What Boot wires.** Boot's task-execution auto-configuration collects every `TaskDecorator` bean in order: one bean is applied as is, several are wrapped in a `CompositeTaskDecorator`, and the result is set on the auto-configured executor (and, through the scheduling configuration, on the auto-configured scheduler) [Src: spring-boot-autoconfigure 4.1.2, TaskExecutorConfigurations](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutorConfigurations.java) [Src: spring-boot-autoconfigure 4.1.2, TaskSchedulingConfigurations](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskSchedulingConfigurations.java). `CompositeTaskDecorator` applies its decorators in list order, each wrapping the result of the previous one, so the last one is outermost [Src: spring-core 7.0.10, CompositeTaskDecorator](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/support/CompositeTaskDecorator.java). In the lab, an MDC decorator bean and a tenant decorator bean both reached the `@Async` method ([Lab: TaskDecoratorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/TaskDecoratorTest.java)). An executor you build yourself gets a decorator only if you call `setTaskDecorator` (or the builder's `taskDecorator`) on it.

**Snapshots of every registered context: Micrometer.** Writing one decorator per context does not scale, so Micrometer's context-propagation library (`io.micrometer:context-propagation`, 1.2.1 in the Micrometer 1.17.2 BOM) generalizes it. A `ThreadLocalAccessor` describes one thread-bound value (its key, how to read, set and reset it); a `ContextRegistry` holds the accessors and loads them through `ServiceLoader` [Src: context-propagation 1.2.1, ContextRegistry](https://github.com/micrometer-metrics/context-propagation/blob/v1.2.1/context-propagation/src/main/java/io/micrometer/context/ContextRegistry.java); `ContextSnapshot.wrap(Runnable)` sets every captured value around the task and its `Scope` restores the previous values on close [Src: context-propagation 1.2.1, ContextSnapshot](https://github.com/micrometer-metrics/context-propagation/blob/v1.2.1/context-propagation/src/main/java/io/micrometer/context/ContextSnapshot.java) [Src: context-propagation 1.2.1, DefaultContextSnapshot](https://github.com/micrometer-metrics/context-propagation/blob/v1.2.1/context-propagation/src/main/java/io/micrometer/context/DefaultContextSnapshot.java). Spring's `ContextPropagatingTaskDecorator` is that idea as a `TaskDecorator`: `decorate` returns `factory.captureAll().wrap(runnable)`, and its Javadoc warns of "some overhead" that makes it a poor fit for "lots of very small tasks" [Src: spring-core 7.0.10, ContextPropagatingTaskDecorator](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/support/ContextPropagatingTaskDecorator.java). Accessors come from the libraries that own the context: micrometer-observation 1.17.2 registers `ObservationThreadLocalAccessor` (the current `Observation`; how tracing builds on it is [45](45-opentelemetry.md)'s topic), and spring-security-core 7.1.2 registers `SecurityContextHolderThreadLocalAccessor` [Src: micrometer-observation 1.17.2, META-INF/services](https://github.com/micrometer-metrics/micrometer/blob/v1.17.2/micrometer-observation/src/main/resources/META-INF/services/io.micrometer.context.ThreadLocalAccessor) [Src: spring-security-core 7.1.2, META-INF/services](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/resources/META-INF/services/io.micrometer.context.ThreadLocalAccessor). Boot 4.1 registers a `ContextPropagatingTaskDecorator` bean when `spring.task.execution.propagate-context=true` *and* `ContextSnapshot` is on the class path (`@ConditionalOnClass`) [Src: spring-boot-autoconfigure 4.1.2, TaskExecutorConfigurations](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutorConfigurations.java); without the library the property does nothing, silently ([Lab: TaskDecoratorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/TaskDecoratorTest.java)). The lab does not have the library, so the snapshot's own behavior is cited from its source, not run.

**The security context.** `SecurityContextHolder` delegates to a strategy chosen by the system property `spring.security.strategy` or `setStrategyName`; the default is `MODE_THREADLOCAL`, and the others are `MODE_INHERITABLETHREADLOCAL` and `MODE_GLOBAL` [Src: spring-security-core 7.1.2, SecurityContextHolder](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/core/context/SecurityContextHolder.java). The inheritable strategy is a static `InheritableThreadLocal<Supplier<SecurityContext>>` [Src: spring-security-core 7.1.2, InheritableThreadLocalSecurityContextHolderStrategy](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/core/context/InheritableThreadLocalSecurityContextHolderStrategy.java), so it has the creation-time behavior above: a pool thread keeps the context of the request that created it. The per-task tools are `DelegatingSecurityContextRunnable` (and `…Callable`), and the executors that wrap every task with them: `DelegatingSecurityContextExecutor`, `…ExecutorService`, `…ScheduledExecutorService`, and for Spring's interfaces `DelegatingSecurityContextTaskExecutor` and `DelegatingSecurityContextAsyncTaskExecutor` [Src: spring-security-core 7.1.2, DelegatingSecurityContextAsyncTaskExecutor](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/task/DelegatingSecurityContextAsyncTaskExecutor.java). Constructed without an explicit context, the wrapper reads `SecurityContextHolder.getContext()` when it is created, that is, inside `execute` on the submitting thread [Src: spring-security-core 7.1.2, DelegatingSecurityContextRunnable](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/concurrent/DelegatingSecurityContextRunnable.java). Spring Security's filter chain and its configuration are [37](37-spring-security-architecture.md)'s topic.

**`CompletableFuture` chains.** Each `…Async` stage is a separate submission. When the previous stage completes, the completing thread fires the dependent stage, and for an async stage that means calling `executor.execute(this)` on that thread [Src: JDK 25, CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java) (the `Completion.claim` method). So the capture for stage *n* runs on the thread that finished stage *n − 1*. A chain whose every async stage uses a capturing executor carries the context from hop to hop, because each worker has it installed while it completes the stage; a stage without an executor runs on the default async pool ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)) with no context, and every capturing stage after it captures that emptiness ([Lab: CompletableFutureContextTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/CompletableFutureContextTest.java)).

**Traces and scoped values.** OpenTelemetry keeps the current span in its own `Context`, and `Context.taskWrapping(executor)` returns an executor that propagates it [Src: opentelemetry-context 1.67.0, Context](https://github.com/open-telemetry/opentelemetry-java/blob/v1.67.0/context/src/main/java/io/opentelemetry/context/Context.java); where traces break across hand-offs, queues and services is [45](45-opentelemetry.md)'s topic. Scoped values [Final since Java 25, JEP 506] [Doc: JEP 506](https://openjdk.org/jeps/506) bind a value for the extent of a call and are inherited by threads forked in a `StructuredTaskScope` [Preview in Java 25, JEP 505], not by pool tasks [Doc: ScopedValue, Java SE 25](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ScopedValue.html#inheritance); they are [14](14-concurrency-virtual-threads.md)'s topic.

### Code

**A snapshot of several slots.** Approach: model what every propagation tool does, with nothing but the JDK, so the three steps are visible: read a set of thread-bound values on the caller, install them around the task, put back what the worker had.

1. `ContextSlot<T>` is one piece of thread-bound context with `get` and `set` (`null` removes); `ThreadLocalSlot` adapts a `ThreadLocal`. This is the role of Micrometer's `ThreadLocalAccessor`.
2. `CapturedContext.capture(slots)` reads every slot on the calling thread and keeps the values.
3. `wrap(task)` returns a `Runnable` that first records the running thread's own values, installs the captured ones, runs the task, and in `finally` reinstates the recorded values.
4. `SnapshotExecutor` is a Decorator over any `Executor`: `execute` captures (on the caller) and hands the wrapped task to the delegate.

```java
package dev.interview.concurrency.m13.s11;

import java.util.List;
import java.util.Objects;

// The values of several context slots, read on one thread and installed around a task on another.
public final class CapturedContext {

    private final List<Entry<?>> entries;

    private CapturedContext(List<Entry<?>> entries) {
        this.entries = entries;
    }

    // Runs on the submitting thread: every slot is read now, before the task is handed off.
    public static CapturedContext capture(List<? extends ContextSlot<?>> slots) {
        return new CapturedContext(slots.stream().<Entry<?>>map(Entry::of).toList());
    }

    // The wrapper installs the captured values, runs the task, then puts back what the running thread had before.
    public Runnable wrap(Runnable task) {
        Objects.requireNonNull(task, "task");
        return () -> {
            List<Entry<?>> previous =
                    entries.stream().<Entry<?>>map(Entry::install).toList();
            try {
                task.run();
            } finally {
                previous.forEach(Entry::reinstate);
            }
        };
    }

    private record Entry<T>(ContextSlot<T> slot, T value) {

        static <T> Entry<T> of(ContextSlot<T> slot) {
            return new Entry<>(slot, slot.get());
        }

        Entry<T> install() {
            Entry<T> previous = of(slot);
            slot.set(value);
            return previous;
        }

        void reinstate() {
            slot.set(value);
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s11/CapturedContext.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s11/CapturedContext.java)</sub>

```java
package dev.interview.concurrency.m13.s11;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;

// Decorator: every task given to the delegate carries the context of the thread that submitted it.
public final class SnapshotExecutor implements Executor {

    private final Executor delegate;
    private final List<ContextSlot<?>> slots;

    public SnapshotExecutor(Executor delegate, List<? extends ContextSlot<?>> slots) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.slots = List.copyOf(slots);
    }

    // Called on the submitting thread, so the capture sees that thread's context.
    @Override
    public void execute(Runnable task) {
        delegate.execute(CapturedContext.capture(slots).wrap(task));
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s11/SnapshotExecutor.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s11/SnapshotExecutor.java)</sub>

The tests pin the timing of the capture and the restore. In the lab, a task queued behind a busy worker saw the request ID the caller had when it submitted, not the one set afterwards; a task given to the bare pool afterwards found both slots empty; and under `CallerRunsPolicy` the caller still had its request ID after the task ran on it, while the hand-written `ClearingExecutor` (install, then `remove()` in `finally`) left the caller with none ([Lab: SnapshotExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/SnapshotExecutorTest.java)). [Exercise 11.4](11-concurrency-threads-and-jmm.md#ex11-4) builds the single-context version of this wrapper over an `ExecutorService`.

**One hop without the wrapper.** Approach: build a three-stage chain with all stages registered before the first can finish (a latch holds stage 1), so the thread that submits each later stage is known; the middle stage uses the default pool.

1. Stage 1 runs on the capturing executor and sees `req-9`.
2. Stage 2 has no executor, so it runs on the default async pool and sees nothing.
3. Stage 3 uses the capturing executor again, but its capture runs on stage 2's thread, which has nothing to capture.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/CompletableFutureContextTest.java
    @RepeatedTest(20)
    @DisplayName("M13 §11 · the capture runs on the thread that submits the next stage: after one hop on the default"
            + " pool, a later stage on the capturing executor sees no request ID")
    void oneUnwrappedHopBreaksLaterStages() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        SnapshotExecutor withContext = new SnapshotExecutor(pool, List.of(new ThreadLocalSlot<>(requestId)));
        CountDownLatch registered = new CountDownLatch(1);
        try {
            requestId.set("req-9");

            CompletableFuture<List<String>> chain = CompletableFuture.supplyAsync(
                            () -> {
                                awaitQuietly(registered);
                                return List.of(String.valueOf(requestId.get()));
                            },
                            withContext)
                    .thenApplyAsync(this::appendCurrent)
                    .thenApplyAsync(this::appendCurrent, withContext);
            registered.countDown();

            assertThat(chain.get(BOUND.toSeconds(), TimeUnit.SECONDS)).containsExactly("req-9", "null", "null");
        } finally {
            registered.countDown();
            requestId.remove();
            Pools.shutdownAndAwait(pool, BOUND);
        }
    }
```

**The Spring version: an MDC `TaskDecorator`.** Approach: the same three steps in the shape Spring's executors accept; declared as a bean, Boot puts it on the auto-configured executor.

1. `decorate` runs on the submitting thread and takes a copy of its MDC (possibly `null`).
2. The returned `Runnable` saves the worker's MDC, installs the copy, runs the task.
3. `finally` reinstates the worker's MDC, which on a pool thread clears it.

```java
package dev.interview.concurrency.m13.s11;

import java.util.Map;
import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;

public class MdcTaskDecorator implements TaskDecorator {

    // Spring calls decorate inside execute, on the submitting thread: this copy is the caller's MDC.
    @Override
    public Runnable decorate(Runnable task) {
        Map<String, String> callerMdc = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> workerMdc = MDC.getCopyOfContextMap();
            install(callerMdc);
            try {
                task.run();
            } finally {
                install(workerMdc);
            }
        };
    }

    private static void install(Map<String, String> mdc) {
        if (mdc == null) {
            MDC.clear();
            return;
        }
        MDC.setContextMap(mdc);
    }
}
```
<sub>Source: [labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/MdcTaskDecorator.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/MdcTaskDecorator.java)</sub>

The test runs Boot's executor with one thread, so the second call lands on the same thread as the first and shows that nothing was left behind:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/TaskDecoratorTest.java
    @Test
    @DisplayName("M13 §11 · a TaskDecorator bean copies the MDC into an @Async method and clears it after")
    void decoratorCopiesThenClears() {
        boot.withBean(MdcTaskDecorator.class).run(context -> {
            ContextReader reader = context.getBean(ContextReader.class);
            MDC.put("requestId", "req-1");

            Seen during = reader.read().get(BOUND_SECONDS, TimeUnit.SECONDS);
            MDC.clear();
            Seen next = reader.read().get(BOUND_SECONDS, TimeUnit.SECONDS);

            assertThat(during.requestId()).isEqualTo("req-1");
            assertThat(next.thread()).isEqualTo(during.thread());
            assertThat(next.requestId()).isNull();
        });
    }
```

Without the decorator bean, the same `@Async` method sees an empty MDC on its `task-` thread ([Lab: TaskDecoratorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/TaskDecoratorTest.java)). The tenant decorator in the lab (`TenantTaskDecorator`) is `CapturedContext.capture(List.of(RequestTenant.SLOT)).wrap(task)`: a `TaskDecorator` and the hand-written executor are the same mechanism.

**The security context and the library route.** Approach: since Boot composes every `TaskDecorator` bean, the security context needs one more bean, not a new executor. `DelegatingSecurityContextRunnable`'s one-argument constructor reads the current context, and Spring calls it inside `decorate`, on the submitting thread [Src: spring-security-core 7.1.2, DelegatingSecurityContextRunnable](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/concurrent/DelegatingSecurityContextRunnable.java). Spring Security is not on the lab's class path, so this is a configuration fragment.

```java
// Partial: a bean definition in a @Configuration class; spring-security-core 7.1.2 on the class path, not run in the lab
@Bean
TaskDecorator securityContextTaskDecorator() {
    return DelegatingSecurityContextRunnable::new;
}
```

With Micrometer's library on the class path, one property replaces the hand-written decorators for every context that registers an accessor (observation, security; the MDC only if something registers an accessor for it) [Src: spring-boot-autoconfigure 4.1.2, TaskExecutionProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutionProperties.java):

```properties
# Partial: application.properties; needs io.micrometer:context-propagation on the class path, otherwise it is ignored
spring.task.execution.propagate-context=true
```

### Failure modes and operations

- **Capturing on the worker.** A task that reads the context itself, or a wrapper that captures inside `run`, reads the worker's thread-locals: empty on a fresh pool thread ([Lab: ThreadLocalOnPoolsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/ThreadLocalOnPoolsTest.java)), another request's on a leaky one ([Q11.28](11-concurrency-threads-and-jmm.md#q11-28)). The capture belongs in `execute` or `decorate`.
- **Restoring without cleaning up.** A wrapper that installs the context and never resets it leaves it on the pool thread, and the next task that is submitted *without* a context (a scheduled job, a message listener) runs as the last request's user or tenant. That is 11's tenant leak ([Q11.28](11-concurrency-threads-and-jmm.md#q11-28)) moved into the wrapper.
- **Clearing instead of restoring.** `remove()` or `MDC.clear()` in `finally` is right on a pool thread and wrong on the caller: with `CallerRunsPolicy`, a saturated pool runs the task on the request thread, and the request loses its own request ID and user for the rest of its work ([Lab: SnapshotExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/SnapshotExecutorTest.java)). It shows up only under load, as log lines of the *request* thread without a request ID after the first rejection. Reinstate the previous value instead.
- **One executor decorated, another not.** The decorator lives on one executor bean. Work that reaches any other executor runs without context: a `CompletableFuture` stage without an executor argument (the common pool), a parallel stream ([05 §8](05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool)), an executor built with `new` or by a library, a second `ThreadPoolTaskExecutor` bean that Boot does not configure. In a chain, one such hop empties the context for every later stage, including stages that do use the decorated executor ([Lab: CompletableFutureContextTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/CompletableFutureContextTest.java)). Observability: log lines with an empty request ID, grouped by thread-name prefix (`ForkJoinPool.commonPool-worker-`, a custom pool's prefix), point at the undecorated hop; in tracing, the work appears as a new root trace instead of a child span ([45](45-opentelemetry.md)).
- **Mutable context shared across threads.** A snapshot copies references. If the context object is mutable (a list of breadcrumbs, a `SecurityContext` whose authentication is replaced later, a map), the caller and the task hold the same instance and mutate it with no synchronization ([Lab: SnapshotExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/SnapshotExecutorTest.java)). The MDC is safe because `getCopyOfContextMap` copies; your own context should be an immutable value (a record).
- **The property that does nothing.** `spring.task.execution.propagate-context=true` without `io.micrometer:context-propagation` registers no decorator and logs nothing ([Lab: TaskDecoratorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/TaskDecoratorTest.java)). Check the bean in a test, as the lab does, rather than trusting the property.
- **Cost under load.** Every submission captures (the MDC copy is a new map per task) and every queued task holds its captured values until it runs, so a long queue ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)) also holds a long list of context copies; Spring's own Javadoc warns about the overhead for many small tasks [Src: spring-core 7.0.10, ContextPropagatingTaskDecorator](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/support/ContextPropagatingTaskDecorator.java). Propagate the few values you need (request ID, user, trace), not every thread-local the application has.
- **What does not follow, by design.** A transaction is bound to the thread by Spring, so async work runs outside the caller's transaction even with a decorator ([17 §3](17-spring-transactions.md#3-transactional-through-the-proxy), [Q17.29](17-spring-transactions.md#q17-29)); request-scoped beans are bound to the request's thread too ([15](15-spring-ioc-and-bean-lifecycle.md)). Pass the data the task needs as arguments instead of propagating those.
- **Deployment.** Boot also hands `TaskDecorator` beans to the auto-configured scheduler [Src: spring-boot-autoconfigure 4.1.2, TaskSchedulingConfigurations](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskSchedulingConfigurations.java), where there is no request context, so a decorator must work when there is nothing to capture (the lab's decorators install `null`, which clears). After an upgrade from Boot 3, check that every decorator bean is still wanted: Boot 4 applies all of them, where Boot 3.5 applied one only if it was the only one (Version notes).

> [!IMPORTANT]
> **Production scenario: audit entries recorded under another user.** *As the interviewer frames it:* "Our audit trail is written by an `@Async` method. It used to record no user at all, so a developer set `SecurityContextHolder` to `MODE_INHERITABLETHREADLOCAL`, and the user appeared. Months later a customer finds actions in their audit history that they never performed. It happens to a few percent of entries, and only for some users. What happened, and how do you fix it?"
> **Reasoning.** The inheritable strategy copies the security context into a thread when the thread is *created* [Src: spring-security-core 7.1.2, InheritableThreadLocalSecurityContextHolderStrategy](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/core/context/InheritableThreadLocalSecurityContextHolderStrategy.java). Boot's executor creates its `task-` threads on demand and retires idle ones after 60 seconds, core threads included ([Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java)), so each new thread is born inside some user's request and keeps that user's context for every audit write it runs until it retires [Lab: InheritableThreadLocalTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/InheritableThreadLocalTest.java). That explains "a few percent" and "only some users": the users whose requests happened to grow the pool. Evidence: join audit rows with the request log on the request ID; the mismatched rows all come from `task-` threads, and each thread name maps to one wrong user for a period that ends at a quiet gap. Fix: go back to `MODE_THREADLOCAL` and propagate per task, with a `DelegatingSecurityContextRunnable` decorator bean, a `DelegatingSecurityContextAsyncTaskExecutor` around the audit executor, or `propagate-context` with the context-propagation library [Src: spring-security-core 7.1.2, DelegatingSecurityContextAsyncTaskExecutor](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/task/DelegatingSecurityContextAsyncTaskExecutor.java). Better still for an audit record, pass the acting user's ID as a method argument, so the record never depends on thread state. Prevention: a test that submits two audit writes for two users through the real executor and checks both, and an assertion in the audit path that the recorded user equals the one in the request context. Correct the affected audit rows from the request log. (11's [Q11.28](11-concurrency-threads-and-jmm.md#q11-28) is the hand-written `ThreadLocal` version of a cross-tenant leak; this one is Spring Security's mode switch.)

> [!NOTE]
> **Version notes.** Spring Framework 4.3: `TaskDecorator` (`@since 4.3`) [Src: spring-core 7.0.10, TaskDecorator](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/TaskDecorator.java). · Spring Framework 6.1 (Spring Boot 3.2): `CompositeTaskDecorator` and `ContextPropagatingTaskDecorator` (both `@since 6.1`) [Src: spring-core 7.0.10, CompositeTaskDecorator](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/support/CompositeTaskDecorator.java) [Src: spring-core 7.0.10, ContextPropagatingTaskDecorator](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/support/ContextPropagatingTaskDecorator.java). · Spring Boot 3.5.0: a `TaskDecorator` bean was applied only if it was the only one (`getIfUnique`), so two decorator beans meant neither was applied [Src: spring-boot-autoconfigure 3.5.0, TaskExecutorConfigurations](https://github.com/spring-projects/spring-boot/blob/v3.5.0/spring-boot-project/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutorConfigurations.java); Spring Boot 4.0.0 composes them in order [Changed in Spring Boot 4.0: several `TaskDecorator` beans are composed] [Src: spring-boot-autoconfigure 4.0.0, TaskExecutorConfigurations](https://github.com/spring-projects/spring-boot/blob/v4.0.0/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutorConfigurations.java). · Spring Boot 4.1: `spring.task.execution.propagate-context` (absent from 4.0.0's configuration, present in 4.1.0's) [Added in Spring Boot 4.1] [Src: spring-boot-autoconfigure 4.1.2, TaskExecutorConfigurations](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutorConfigurations.java). · Spring Security 6.5: `SecurityContextHolderThreadLocalAccessor` (`@since 6.5`), so context snapshots carry the security context [Added in Spring Security 6.5] [Src: spring-security-core 7.1.2, SecurityContextHolderThreadLocalAccessor](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/core/context/SecurityContextHolderThreadLocalAccessor.java). · SLF4J 2.0.0: `MDC.setContextMap(null)` allowed [Src: slf4j-api 2.0.20, MDC](https://github.com/qos-ch/slf4j/blob/v_2.0.20/slf4j-api/src/main/java/org/slf4j/MDC.java). · Java 25: scoped values final [Final since Java 25, JEP 506] [Doc: JEP 506](https://openjdk.org/jeps/506) (preview in 21, [14](14-concurrency-virtual-threads.md)).

> [!NOTE]
> **Framework vs language.** Java gives `ThreadLocal` and `InheritableThreadLocal` (copied at thread creation) and the executors' `execute` hook where a wrapper can capture; nothing in the JDK copies context per task, and `CompletableFuture` submits each async stage from whichever thread completed the previous one ([Lab: CompletableFutureContextTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/CompletableFutureContextTest.java)). Spring Framework adds `TaskDecorator`, `CompositeTaskDecorator` and `ContextPropagatingTaskDecorator`, applied by `ThreadPoolTaskExecutor` inside `execute`; Boot adds the wiring (every `TaskDecorator` bean onto its executor and scheduler, the `propagate-context` property). Micrometer's context-propagation library adds the generic snapshot of registered `ThreadLocalAccessor`s; Spring Security adds its holder strategies and the delegating runnables and executors; OpenTelemetry adds its own `Context` and `taskWrapping`. SLF4J adds the MDC, and the logging backend stores it. `@Async` itself copies nothing ([§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)).

### Best practices and anti-patterns

- **Capture in `execute` or `decorate`, restore in the task, reinstate the previous values in `finally`**, because only the submitting thread can see the context, and reinstating (not clearing) keeps the caller intact when `CallerRunsPolicy` runs the task on it.
- **Propagate through the executor, not inside each task**, because a wrapper on the executor covers every task and every async `CompletableFuture` stage that uses it, while per-task code is forgotten in the next task someone writes.
- **Give every async stage and every hand-off an executor you configured**, because the default async pool and parallel streams have no decorator, and one undecorated hop empties the context for the rest of the chain.
- **Keep propagated context small and immutable** (a record with the request ID, user ID, tenant), because the snapshot shares references, and a mutable context shared between threads is a data race.
- **Declare decorators as beans and test them through the real executor**, because Boot wires every `TaskDecorator` bean onto its executor and scheduler, and a test that submits through the bean is the only proof that a property or a bean actually took effect.
- **Prefer the library route when you use Micrometer Observation or tracing**, because `ContextPropagatingTaskDecorator` carries every registered context (observation, security, your own accessors) with one bean, and its accessors restore previous values the way a correct wrapper must.
- **Pass what the task needs as arguments when you can**, because an argument cannot be lost between threads, while propagated context depends on every executor being decorated; keep propagation for cross-cutting values (logging, tracing, security).
- **Anti-pattern: `InheritableThreadLocal` (or `MODE_INHERITABLETHREADLOCAL`) to make pools see the request context**, because the copy happens once per thread, at creation, and later tasks see a stale request's context.
- **Security:** propagate the security context per task (a `DelegatingSecurityContextRunnable` decorator, a `DelegatingSecurityContextAsyncTaskExecutor`, or context snapshots) and never with the inheritable mode on pooled threads, because the inheritable copy makes work run as the user who happened to create the thread, which is an authorization failure, not only a logging bug [Src: spring-security-core 7.1.2, SecurityContextHolder](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/core/context/SecurityContextHolder.java).
- **Security:** put identifiers in the MDC, never tokens, passwords or personal data, because the MDC is printed into every log line the request (and now its async work) writes, and logs travel to more systems and people than the request did ([44](44-observability-logging-metrics-slos.md)).

### Misconceptions and traps

- **"`InheritableThreadLocal` solves pools."** Correction: it copies at thread creation; a pool thread keeps the copy from the request that created it, and every later task sees that stale value ([Lab: InheritableThreadLocalTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/InheritableThreadLocalTest.java)). Why it exists: it works with `new Thread(...)` per request, which is how early code and many tutorials start threads, and it seems to work in a test that makes one call.
- **"`@Async` copies the security context."** Correction: the proxy only submits a task to the executor; the security context reaches the method only if the executor is wrapped or decorated [Src: spring-security-core 7.1.2, DelegatingSecurityContextAsyncTaskExecutor](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/task/DelegatingSecurityContextAsyncTaskExecutor.java) ([§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)). Why it exists: Spring Security does propagate it for Spring MVC's asynchronous request processing, which it integrates with [Doc: Spring Security reference, Concurrency Support](https://docs.spring.io/spring-security/reference/features/integrations/concurrency.html), and people generalize that to every async mechanism.
- **"The MDC follows the request."** Correction: the MDC follows the *thread*; an `@Async` method without a decorator logs with an empty MDC ([Lab: TaskDecoratorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/TaskDecoratorTest.java)). Why it exists: in thread-per-request code the thread and the request are the same thing, so the MDC looks like request state.
- **"Clearing in `finally` is always the safe cleanup."** Correction: on the caller's own thread (`CallerRunsPolicy`, a synchronous executor, a `CompletableFuture` stage that runs on the caller) it destroys the caller's context; reinstate what was there [Lab: SnapshotExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/SnapshotExecutorTest.java). Why it exists: the usual example is a filter at the request boundary ([11 §11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)), where the thread had nothing before and clearing is the same as restoring.
- **"Setting `spring.task.execution.propagate-context=true` is enough."** Correction: the bean is conditional on Micrometer's context-propagation library, so without it nothing is registered and nothing is logged [Lab: TaskDecoratorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/TaskDecoratorTest.java). Why it exists: most Boot properties work on their own, and this one's dependency is visible only in the auto-configuration source.

Drilled in [Q13.27](#q13-27); [Exercise 13.4](#ex13-4) puts an MDC and request-context decorator on a bounded `@Async` executor.

## 12. Pool exhaustion, thread-starvation deadlock and slow downstreams: diagnosis and design rules
### The problem it solves

A service stops answering. Requests time out at the load balancer, the error rate climbs, and the dashboards make no sense: CPU sits at 5%, the heap is flat, the garbage collector is quiet, and nothing is logged. Every thread of the request pool is busy, yet none of them is doing anything. Restarting the service fixes it for an hour.

Three different faults look exactly like this from the outside, and each needs a different fix:
- **Pool exhaustion.** More work arrives than the pool can serve: a traffic spike, a batch job that shares the pool. Each task behaves as it always did, every worker is busy, and new work waits in the queue or is rejected. More capacity, or less work, would help.
- **Thread-starvation deadlock.** Every worker waits for a task that sits in the queue of the same pool, so no thread will ever be free to run it. More threads only raise the load at which it happens again; the fix is in the design.
- **A slow downstream saturating a shared pool.** A dependency's latency rose, every thread that calls it waits on it, and requests that never touch that dependency wait behind them. More threads send more concurrent calls to a dependency that is already failing; the fixes are timeouts on the call and a pool per dependency.

The earlier sections each showed one piece: bounded queues and rejection ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)), separate pools and their metrics ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)), timeouts that complete a future without stopping its work ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)). This section puts them together as a diagnosis: how each of the three faults works inside the pool, which evidence separates them, and the design rules that prevent all three. Reading the thread dumps themselves is [10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention) and [Q10.18](10-jvm-performance-and-troubleshooting.md#q10-18); here the dumps are one input among several, and the focus is on why the pool ends up that way.

### Mental model

Go back to the counter of [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive): a fixed number of clerks, one waiting line.
- **Exhaustion** is the day after a holiday: twice the usual number of customers, each with an ordinary case. All clerks are busy the whole time and the line grows faster than they can serve it. The clerks are working normally; there are simply too few of them for the crowd.
- **Starvation deadlock** is a counter where each clerk, halfway through a case, writes a request for a stamp, drops it at the back of the *same* line, and waits at the desk for the stamp to come back. When every clerk is waiting, the stamp requests sit in the line, and the only people who could process them are the clerks waiting for them. Nobody holds anything another clerk needs; they all just wait for the line, which does not move.
- **A slow downstream** is a supplier whose phone line slows down. Every clerk who phones it is on hold for minutes, and soon every clerk is on hold. A customer who only wants a form signed waits in the same line as everyone else, even though the supplier has nothing to do with the form.

In all three the clerks are "busy" and the room is quiet. The question that tells them apart is the same: **what are the busy threads waiting on?**

```mermaid
flowchart TD
    S["Every thread of a pool is busy, latency explodes"] --> Q{"What are the busy threads waiting on?"}
    Q -->|"nothing unusual: normal work, at the pool's full rate"| E["Exhaustion: more work arrives than the pool serves (§4, §5)"]
    Q -->|"a Future or CompletableFuture of a task in the same pool"| T["Thread-starvation deadlock: fix the design, not the size"]
    Q -->|"a socket, a connection pool, a permit for a dependency"| D["Slow downstream: timeouts on the call, one pool per dependency, shed load"]
    Q -->|"a lock held by another thread"| L["Lock contention or a lock deadlock (12 §4)"]
    E --> M["Evidence: active = max, queue growing, rejections (pool metrics)"]
    T --> M2["Evidence: one frame in every thread, parts in the queue, no deadlock reported"]
    D --> M3["Evidence: threads in a socket read for one client, the dependency's latency histogram"]
```

### How it actually works

**Pool exhaustion: arrivals faster than the pool can serve.** A pool of *N* threads whose tasks take *S* seconds each completes at most *N* ÷ *S* tasks per second, and a request's latency is its wait in the queue plus *S*. While arrivals stay below that rate the queue stays short; above it the queue grows for as long as the excess lasts, and every new request waits for all the work queued before it. With an unbounded queue the pool accepts everything and the wait grows without a limit; with a bounded queue the overflow is rejected and the caller hears about it at once ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). In the lab, a shared pool whose two threads are inside slow calls holds the next task in its queue, not started, until a slow call returns [Lab: PoolIsolationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolIsolationTest.java). This is the only one of the three faults that more capacity fixes, and only if the capacity is not itself waiting on something smaller (§5's downstream limit).

**Thread-starvation deadlock: tasks that wait for tasks of their own pool.** A `ThreadPoolExecutor` knows nothing about what its tasks wait for. A task that submits sub-tasks to its own pool and then blocks on their futures holds a thread while the sub-tasks wait in the queue for a thread. Each such task is harmless on its own, as long as some thread is free to run the sub-tasks. When as many of these tasks run at once as the pool has threads, no thread is free, and none will ever become free, because each thread waits for work only another thread could do. In the lab, `CartTotals.totalBlocking` runs a cart task that submits one price task per item and waits for them; with the same 2-thread pool for both levels and 2 carts in flight, the pool stops: both threads are `TIMED_WAITING`, the 4 price tasks sit in the queue, the pool reports 2 active threads out of 2, 4 queued, 0 completed, and nothing changes until the test interrupts the threads [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java).

Three properties of this hang matter in an interview and in an incident:
1. **The JVM does not see a deadlock.** `ThreadMXBean.findDeadlockedThreads()` "finds cycles of platform threads that are in deadlock waiting to acquire object monitors or ownable synchronizers" [Src: JDK 25, java.lang.management.ThreadMXBean](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.management/share/classes/java/lang/management/ThreadMXBean.java). The cart threads hold no lock that another thread wants; they are parked waiting for a `FutureTask` to complete. In the lab the method does not report them, and grouping their stacks by pool, state and first frame gives one line, `carts · TIMED_WAITING · java.util.concurrent.FutureTask.awaitDone`, for both threads [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java). A thread dump's "Found one Java-level deadlock" section stays empty for the same reason ([Q10.18](10-jvm-performance-and-troubleshooting.md#q10-18) reads such dumps).
2. **A bigger pool only moves the threshold.** The hang needs as many concurrent outer tasks as the pool has threads, not a particular pool size. In the lab, fixed pools of 2, 4 and 8 threads all hang with 2, 4 and 8 carts in flight, and all complete with one cart fewer [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java). So the bug passes every test with light traffic and fires at the first burst that reaches the pool size: a doubled pool means a doubled burst, which production eventually sends.
3. **Timeouts turn the hang into errors, not into success.** With a deadline on each wait, the first cart to finish can only fail: no thread is free to run any price before a timeout frees one. The freed thread may then run the remaining prices in time for the other cart, so the lab asserts the permitted set: every cart either times out or completes, and at least one times out [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java). (Observed on 2026-12-31, JDK 25.0.5.1, one run of 20 repetitions: in 6 of them one cart completed after the other had timed out.) A service in this state answers with a burst of timeouts and then recovers for a while, which is why the fault looks intermittent.

The same shape appears in forms that do not look like "submit and wait":
- **`join` inside a `CompletableFuture` stage on the same bounded executor.** A stage that starts another async computation on its own executor and calls `join()` on it waits for a task queued behind itself. In the lab, on a one-thread executor, `orTimeout(200 ms)` completes the outer future with a `TimeoutException` while the thread is still inside `join` and the inner task is still queued; the pool reports 1 active thread and 1 queued task [Lab: JoinInStageTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/JoinInStageTest.java). Composing with `thenCompose` on the same executor completes, because no thread waits while the inner stage is queued [Lab: JoinInStageTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/JoinInStageTest.java) ([§8](#8-completablefuture-building-and-composing-asynchronous-results) teaches the composition).
- **Nested `@Async` calls.** An `@Async` method that calls another bean's `@Async` method on the same executor and then waits for its `CompletableFuture` is the cart example written with annotations. Boot's default executor has 8 core threads and an unbounded queue, so it never grows past 8 threads ([Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java), [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)), and the 8th concurrent outer call is the one that stops it.
- **`invokeAll` from inside a task of the same pool,** and a task that calls `close()` on its own pool, which waits for the pool to terminate and so for itself ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)).

`ForkJoinPool` is the exception by design: a worker that joins a task first tries to run it itself, and a worker that blocks through `join` or a `ManagedBlocker` can be compensated by a spare thread ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)). A `ThreadPoolExecutor` does neither: its worker loop takes the next task from the queue only after the current one returns [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java).

**A slow downstream: the threads wait on someone else's capacity.** By Little's Law, the number of threads busy with calls to a dependency is the call rate times the call's duration: 20 calls per second at 100 ms keep 2 threads busy, and the same 20 calls per second at 10 s keep 200 busy [Lab: SlowDownstreamTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/SlowDownstreamTest.java) (the arithmetic is §5's `PoolSizing.fromLittlesLaw`). A pool of 50 that was four times too big at 100 ms is full within seconds at 10 s, and every request that shares the pool now waits behind the calls, whether it needs that dependency or not ([Lab: PoolIsolationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolIsolationTest.java) shows the shared pool and the bulkhead that avoids it). Two details decide whether the service recovers:
1. **Only a timeout on the call itself returns the thread.** A timeout at the caller (`orTimeout`, `get(timeout)`) completes the caller's future and leaves the call running ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)). In the lab, two partner calls that never answer, each wrapped in `orTimeout(100 ms)`, fail both callers with `TimeoutException`, and afterwards the pool still has 2 of 2 threads active, the fast task submitted next waits in the queue, and neither partner call was interrupted [Lab: SlowDownstreamTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/SlowDownstreamTest.java). When the call has its own 100 ms timeout (a socket read timeout, a connection-acquire timeout), the calls fail, the threads come back, and the fast task completes while the partner is still silent [Lab: SlowDownstreamTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/SlowDownstreamTest.java).
2. **Waiting work keeps arriving.** Callers that time out usually retry, and their users press reload, so a saturated pool receives more work exactly when it can serve less; the queue grows, every queued request is older than its caller's deadline by the time it starts, and the service does work that nobody will read. This is the collapse at load that [54](54-architect-production-scenarios.md) treats across a system, and the reason to reject or shed early rather than queue: an unbounded queue accepts every one of those requests without complaint [Lab: UnboundedQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/UnboundedQueueTest.java) ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).

**The evidence that separates the three.** Each fault leaves a different trace in three places, and an incident needs all three because each alone is ambiguous:

| Evidence | Exhaustion | Starvation deadlock | Slow downstream |
|---|---|---|---|
| Pool metrics ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)) | active = max, queue growing, completions continue at the pool's rate | active = max, queue holds the pool's own sub-tasks, completions stop | active = max, completions at the dependency's rate, queue wait rising |
| Thread dumps, grouped by pool and frame ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)) | `RUNNABLE` in your own code, frames that change between dumps | every thread of one pool parked on a `FutureTask` or `CompletableFuture` in the same frame, unchanged between dumps | threads in a socket read or a connection-pool acquire under one client |
| Downstream latency ([44](44-observability-logging-metrics-slos.md)) | normal | normal (the calls never start) | the dependency's latency histogram moved first |

The lab's `PoolSnapshot` reads the pool side in one call and calls a pool *saturated* when every thread is active and work is waiting [Lab: SlowDownstreamTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/SlowDownstreamTest.java). Read the numbers as a trend: `getActiveCount` "returns the approximate number of threads that are actively executing tasks", the task counts are "only an approximation" because "the states of tasks and threads may change dynamically during computation", and access to the queue "is intended primarily for debugging and monitoring" [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). In production these come from Micrometer's executor gauges, plus the `executor.idle` timer for the queue wait (§5).

**Virtual threads change the first two faults, not the third.** A virtual thread per task removes the pool-size limit, so running out of *threads* and the starvation deadlock of a bounded pool both go away: in the lab, `totalBlocking` with a `newVirtualThreadPerTaskExecutor` for both levels completes 8 carts that all wait for their prices at once [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java). A slow dependency still holds every in-flight call, though, and without a bound on concurrent calls per dependency the waiting moves into its connection pool or into the dependency itself ([14](14-concurrency-virtual-threads.md) covers the semaphore that replaces the pool as the bound).

### Code

The cart service shows the starvation rule as code. The approach: the same two-level work (a cart, then a price per item) written twice, once blocking a pool thread on sub-tasks and once composing stages, with the pools injected so that a test can wire both levels to one pool.

1. `totalBlocking` submits the cart task to `carts`; the task loads the items, submits one price task per item to `prices`, and waits for all of them within one deadline.
2. `sumWithin` cancels every price task in `finally`, so a cart that failed or timed out does not leave queued work behind for nobody.
3. `totalComposed` builds one `CompletableFuture` per price, joins them with `allOf`, and puts the deadline on the result with `orTimeout`; no thread waits while a price is queued.

```java
package dev.interview.concurrency.m13.s12;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// Two levels of work (M13 §12): a cart task fans out one price task per item and adds the prices. `totalBlocking`
// keeps a cart thread waiting for its price tasks, so the two levels must run on different pools: when `carts` and
// `prices` are the same bounded pool and every thread holds a cart, the price tasks wait in that pool's queue behind
// the threads that wait for them (thread-starvation deadlock). `totalComposed` never blocks a pool thread on another
// task, so it completes on any pool, shared or not.
public final class CartTotals {

    private final ExecutorService carts;
    private final ExecutorService prices;
    private final CartPricing pricing;
    private final Duration deadline;

    public CartTotals(ExecutorService carts, ExecutorService prices, CartPricing pricing, Duration deadline) {
        this.carts = carts;
        this.prices = prices;
        this.pricing = pricing;
        this.deadline = deadline;
    }

    public Future<Long> totalBlocking(String cartId) {
        return carts.submit(
                () -> sumWithin(submitPrices(pricing.items(cartId)), System.nanoTime() + deadline.toNanos()));
    }

    public CompletableFuture<Long> totalComposed(String cartId) {
        return CompletableFuture.supplyAsync(() -> pricing.items(cartId), carts)
                .thenCompose(this::priceAll)
                .orTimeout(deadline.toNanos(), TimeUnit.NANOSECONDS);
    }

    private List<Future<Long>> submitPrices(List<String> items) {
        List<Future<Long>> futures = new ArrayList<>();
        for (String item : items) {
            futures.add(prices.submit(() -> pricing.price(item)));
        }
        return futures;
    }

    // Waits for every price within one shared deadline; on any failure, cancels the prices nobody will read.
    private static long sumWithin(List<Future<Long>> futures, long deadlineNanos)
            throws InterruptedException, ExecutionException, TimeoutException {
        try {
            long total = 0;
            for (Future<Long> future : futures) {
                total += future.get(deadlineNanos - System.nanoTime(), TimeUnit.NANOSECONDS);
            }
            return total;
        } finally {
            futures.forEach(future -> future.cancel(true));
        }
    }

    // A stage per price, joined by allOf: no thread waits while the prices are queued or running.
    private CompletableFuture<Long> priceAll(List<String> items) {
        List<CompletableFuture<Long>> futures = items.stream()
                .map(item -> CompletableFuture.supplyAsync(() -> pricing.price(item), prices))
                .toList();
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .thenApply(done ->
                        futures.stream().mapToLong(CompletableFuture::join).sum());
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s12/CartTotals.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s12/CartTotals.java)</sub>

Wired as `new CartTotals(pool, pool, …)`, `totalBlocking` starves as soon as the carts in flight equal the pool's threads; wired with a second pool for prices, the same burst completes [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java). `totalComposed` completes 8 carts on one shared 2-thread pool, because a cart occupies a thread only while it runs `items` or `price`, never while it waits [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java). Only `items` and `price` may block, and they block on the dependency, not on the pool.

The evidence is code too. `PoolSnapshot` reads the pool's numbers at once; `ThreadsByPool` groups `ThreadInfo`s the way an engineer groups a dump: strip the `-N` suffix that the pool's thread factory adds ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)), then key by state and the first frame that is not parking machinery.

```java
package dev.interview.concurrency.m13.s12;

import java.util.concurrent.ThreadPoolExecutor;

// The first evidence for a stuck pool (M13 §12), read in one place: every thread active and work waiting behind them.
// The counts are approximate while tasks start and finish (ThreadPoolExecutor's Javadoc), so a dashboard reads
// them as a trend; a test reads them only while the tasks are held still.
public record PoolSnapshot(int poolSize, int active, int maximum, int queued, long completed) {

    public static PoolSnapshot of(ThreadPoolExecutor pool) {
        return new PoolSnapshot(
                pool.getPoolSize(),
                pool.getActiveCount(),
                pool.getMaximumPoolSize(),
                pool.getQueue().size(),
                pool.getCompletedTaskCount());
    }

    // No thread is free and work is waiting: new tasks now wait for a running task to finish.
    public boolean saturated() {
        return active >= maximum && queued > 0;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s12/PoolSnapshot.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s12/PoolSnapshot.java)</sub>

```java
package dev.interview.concurrency.m13.s12;

import java.lang.management.ThreadInfo;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

// Groups a thread dump the way M13 §12 reads one: by pool (the thread name without its "-N" suffix), state and the
// first frame that is not parking machinery. Fifty threads with the same key are one problem, not fifty.
public final class ThreadsByPool {

    private static final String[] PARKING_PACKAGES = {"jdk.internal.misc.", "java.util.concurrent.locks."};

    private ThreadsByPool() {}

    public static Map<String, Long> group(ThreadInfo[] threads) {
        return Arrays.stream(threads)
                .collect(Collectors.groupingBy(ThreadsByPool::key, TreeMap::new, Collectors.counting()));
    }

    private static String key(ThreadInfo thread) {
        return pool(thread.getThreadName()) + " · " + thread.getThreadState() + " · " + firstOwnFrame(thread);
    }

    private static String pool(String threadName) {
        return threadName.replaceFirst("-\\d+$", "");
    }

    private static String firstOwnFrame(ThreadInfo thread) {
        return Arrays.stream(thread.getStackTrace())
                .filter(frame -> !isParking(frame.getClassName()))
                .findFirst()
                .map(frame -> frame.getClassName() + "." + frame.getMethodName())
                .orElse("(no frames)");
    }

    private static boolean isParking(String className) {
        return Arrays.stream(PARKING_PACKAGES).anyMatch(className::startsWith);
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/s12/ThreadsByPool.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/s12/ThreadsByPool.java)</sub>

The test that holds a starved pool still and reads it: two carts on a 2-thread pool with a 10 s deadline, then the evidence once every cart has submitted its prices and parked.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java
@RepeatedTest(5)
@DisplayName(
        "M13 §12 · a starved pool: every thread waits on a FutureTask, the parts sit in the queue, and no deadlock is found")
void starvationEvidence() throws InterruptedException {
    ThreadPoolExecutor shared = fixedPool("carts", 2);
    GatedCartPricing pricing = new GatedCartPricing(2);
    try {
        CartTotals totals = new CartTotals(shared, shared, pricing, LONG_DEADLINE);
        totals.totalBlocking("c1");
        totals.totalBlocking("c2");
        List<Thread> workers = awaitStuck(shared, pricing, 2);

        assertThat(PoolSnapshot.of(shared)).isEqualTo(new PoolSnapshot(2, 2, 2, 4, 0));
        assertThat(PoolSnapshot.of(shared).saturated()).isTrue();

        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        long[] ids = workers.stream().mapToLong(Thread::threadId).toArray();
        long[] deadlocked = threads.findDeadlockedThreads();
        assertThat(deadlocked == null ? new long[0] : deadlocked).doesNotContain(ids);
        Map<String, Long> groups = ThreadsByPool.group(threads.getThreadInfo(ids, Integer.MAX_VALUE));
        assertThat(groups)
                .containsExactly(
                        Map.entry("carts · TIMED_WAITING · java.util.concurrent.FutureTask.awaitDone", 2L));
    } finally {
        shared.shutdownNow(); // interrupts the two waiting carts; their get() throws InterruptedException
        assertThat(shared.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
}
```

The same hang with a `CompletableFuture`, and the fix. The test keeps a handle on the inner stage so that it can complete it in `finally`: `join` waits without responding to interruption (it calls `waitingGet(false)` and only re-sets the interrupt flag when it returns), so `shutdownNow` alone would leave the worker parked [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java).

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/JoinInStageTest.java
@RepeatedTest(20)
@DisplayName(
        "M13 §12 · join inside a CompletableFuture stage on a one-thread executor starves the stage it waits for")
void joinInsideAStageStarves() throws Exception {
    ThreadPoolExecutor checkout = ThreadStarvationTest.fixedPool("checkout", 1);
    CompletableFuture<CompletableFuture<String>> innerStage = new CompletableFuture<>();
    try {
        CompletableFuture<String> order = CompletableFuture.supplyAsync(
                        () -> {
                            CompletableFuture<String> price =
                                    CompletableFuture.supplyAsync(() -> "price", checkout);
                            innerStage.complete(price);
                            return "cart+" + price.join(); // the only thread waits for a task queued behind it
                        },
                        checkout)
                .orTimeout(200, TimeUnit.MILLISECONDS);
        CompletableFuture<String> price = innerStage.get(10, TimeUnit.SECONDS);

        assertThatThrownBy(() -> order.get(10, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(TimeoutException.class);
        // The timeout completed the caller's future; the thread is still inside join and the price still queued.
        assertThat(price).isNotDone();
        assertThat(PoolSnapshot.of(checkout)).isEqualTo(new PoolSnapshot(1, 1, 1, 1, 0));
    } finally {
        innerStage.thenAccept(price -> price.complete("released by the test")); // lets join return
        Pools.shutdownAndAwait(checkout);
    }
}
```

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/JoinInStageTest.java
@RepeatedTest(20)
@DisplayName(
        "M13 §12 · thenCompose on the same one-thread executor completes, because no thread waits for the inner stage")
void thenComposeOnTheSameExecutorCompletes() throws Exception {
    ThreadPoolExecutor checkout = ThreadStarvationTest.fixedPool("checkout", 1);
    try {
        CompletableFuture<String> order = CompletableFuture.supplyAsync(() -> "cart", checkout)
                .thenCompose(cart -> CompletableFuture.supplyAsync(() -> cart + "+price", checkout));

        assertThat(order.get(10, TimeUnit.SECONDS)).isEqualTo("cart+price");
    } finally {
        Pools.shutdownAndAwait(checkout);
    }
}
```

Finally, the difference between a timeout at the caller and a timeout on the call. The partner call below has its own read timeout, modeled by a bounded `await`; the test checks that the fast task completes while the partner has still not answered.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/SlowDownstreamTest.java
@RepeatedTest(20)
@DisplayName(
        "M13 §12 · a timeout on the call itself returns the thread: the fast task runs while the partner is still silent")
void callTimeoutReturnsTheThread() throws Exception {
    ThreadPoolExecutor api = ThreadStarvationTest.fixedPool("api", 2);
    CountDownLatch partnerAnswers = new CountDownLatch(1); // never answers during the test
    Callable<String> partnerCall = () -> {
        if (!partnerAnswers.await(100, TimeUnit.MILLISECONDS)) { // the client's own read timeout
            throw new IllegalStateException("partner did not answer within 100 ms");
        }
        return "answer";
    };
    try {
        List<Future<String>> slow = List.of(api.submit(partnerCall), api.submit(partnerCall));
        AtomicInteger catalogRuns = new AtomicInteger();
        Future<?> catalog = api.submit(catalogRuns::incrementAndGet);

        catalog.get(10, TimeUnit.SECONDS);
        assertThat(catalogRuns).hasValue(1);
        assertThat(partnerAnswers.getCount()).isEqualTo(1);
        for (Future<String> call : slow) {
            assertThatThrownBy(() -> call.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(IllegalStateException.class)
                    .hasRootCauseMessage("partner did not answer within 100 ms");
        }
    } finally {
        Pools.shutdownAndAwait(api);
    }
}
```

### Failure modes and operations

The three faults of this section, and the variants that cause most incidents, from the first evidence to the prevention:

| Cause | First evidence | Fix | Prevention |
|---|---|---|---|
| Exhaustion: more work than the pool serves | active = max, queue size and queue wait rising, completions steady [Lab: PoolIsolationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolIsolationTest.java) | add capacity where the work actually waits (threads, CPU, connections), or reduce the work | a bounded queue with a rejection policy ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)), sizing from §5, load tests at peak |
| Starvation deadlock: tasks block on sub-tasks of the same pool | completions stop; every thread of one pool parked on a `FutureTask` in one frame; no deadlock reported [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java) | a separate pool per level, or compose without blocking | the rule "never block a pool thread on work queued to the same pool", checked in review; a burst test with as many outer tasks as threads |
| `join` or `get` inside a stage on its own executor | the outer future times out while the inner stage is still queued [Lab: JoinInStageTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/JoinInStageTest.java) | `thenCompose`, `allOf` | no blocking call inside a stage; `join` only at the edge, on a thread that owns no pool |
| Slow downstream on a shared pool | every thread in a call to one client; that client's latency histogram moved first; unrelated endpoints slow [Lab: PoolIsolationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolIsolationTest.java) | a timeout on the call; a bulkhead pool or a semaphore per dependency ([42](42-resilience-patterns.md)) | a client timeout on every remote call, one pool or permit budget per dependency |
| Caller-side timeout only | callers fail on time, yet the pool stays full and queued work waits [Lab: SlowDownstreamTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/SlowDownstreamTest.java) | a timeout on the call, shorter than the caller's | treat `orTimeout` as the caller's budget and the client timeout as the thread's |
| Blocking in the common pool | `ForkJoinPool.commonPool-worker-*` threads in socket reads; parallel streams slow everywhere ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)) | an executor of your own for every blocking `*Async` call | no blocking calls in parallel streams or executor-less async stages |

Operations around these faults:
- **Health checks on another pool.** A liveness probe served by the starved pool fails, and the orchestrator restarts the instance, which hides the evidence and moves its load onto the others; a probe served by a separate pool says "alive" while the business pool is stuck ([Q10.18](10-jvm-performance-and-troubleshooting.md#q10-18) uses that signal). Expose the pool's saturation as a readiness signal or a metric instead, and take three thread dumps before any restart ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)). Kubernetes restarts a container that "fails its liveness probe more times than the configured tolerance" [Doc: Kubernetes, Pod lifecycle](https://kubernetes.io/docs/concepts/workloads/pods/pod-lifecycle/).
- **Alert on saturation, not on CPU.** The three faults keep CPU low, so a CPU alert never fires. Alert on active = max for longer than a few seconds, on queue wait, and on rejections, per pool; the meters are §5's and the alerting is [44](44-observability-logging-metrics-slos.md)'s [Lab: SlowDownstreamTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/SlowDownstreamTest.java).
- **Name every pool.** Grouping a dump by pool only works if each pool's threads carry its name; `pool-3-thread-7` says nothing ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)) [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java).
- **Deployment.** Fewer CPUs in a smaller container lower every pool sized from `availableProcessors()` ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)), and with it the burst that triggers a starvation deadlock; a pool that never hung on 16 CPUs can hang on 2 [Lab: ProcessorCountTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/ProcessorCountTest.java) [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java).

> [!NOTE]
> **Version notes.** Java 5: `ThreadPoolExecutor`, `FutureTask` and `ThreadMXBean` (`@since 1.5`) [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java) [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java) [Src: JDK 25, java.lang.management.ThreadMXBean](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.management/share/classes/java/lang/management/ThreadMXBean.java); · Java 6: `findDeadlockedThreads`, which adds ownable synchronizers to the monitors that `findMonitorDeadlockedThreads` checks (`@since 1.6`) [Src: JDK 25, java.lang.management.ThreadMXBean](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.management/share/classes/java/lang/management/ThreadMXBean.java). · Java 9: `orTimeout` (`@since 9`) [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). · Java 19: `Future.state()`, `resultNow()` and `exceptionNow()`, which the lab uses to classify outcomes (`@since 19`) [Src: JDK 25, java.util.concurrent.Future](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Future.java), and `Thread.threadId()` (`@since 19`) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). · Java 21: `Thread.ofPlatform()` builders for named thread factories (`@since 21`) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java) and virtual threads [Final since Java 21, JEP 444] [Doc: JEP 444](https://openjdk.org/jeps/444); `findDeadlockedThreads` covers platform threads only: "cycles that include virtual threads are not found by this method" [Src: JDK 25, java.lang.management.ThreadMXBean](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.management/share/classes/java/lang/management/ThreadMXBean.java).

### Best practices and anti-patterns

- **Never block a pool thread on work queued to the same pool**, because the pool cannot tell a waiting task from a working one, and once every thread waits no thread is left to run what they wait for; use a separate pool per level, or compose with `thenCompose` and `allOf`.
- **Bound everything: threads, queues and every wait**, because an unbounded queue hides exhaustion until memory or latency gives out, and an unbounded wait turns a slow dependency or a starved pool into a permanent hang instead of an error.
- **Put a timeout on every remote call, shorter than the caller's deadline**, because only the call's own timeout gives the thread back; the caller's `orTimeout` is the budget for the answer, not a way to free resources.
- **Give each dependency, or each workload with its own latency budget, its own bounded pool or permit budget**, because a shared pool lets the slowest dependency take every thread; this is the bulkhead of [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure) and [42](42-resilience-patterns.md).
- **Shed or degrade before queueing**, because work that waits longer than its caller's deadline is wasted, and a queue that grows during an outage makes the recovery slower; reject early with a clear error, or serve a fallback ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).
- **Keep blocking work out of the common pool**, because it is shared by every parallel stream and executor-less async stage in the JVM ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)).
- **Size pools with §5's formula and check them against the connection pool behind them**, because a pool larger than its database connection pool moves the queue into the connection pool, where it is harder to see ([22](22-jdbc-and-connection-pooling.md)).
- **Test with a burst as large as the pool**, because starvation needs as many concurrent outer tasks as threads, and a test with one request never reaches it.
- **Anti-pattern: raising the pool size to make a starvation deadlock go away**, because it only raises the burst that triggers it again, and it hides the design error until a bigger burst.

### Misconceptions and traps

- **"Idle CPU means the service is not loaded."** Correction: CPU measures computation, not waiting; a pool whose threads all wait on a dependency, a lock or each other is fully loaded at a few percent CPU [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java). Why it exists: for CPU-bound work the two numbers move together, and most dashboards put CPU first.
- **"A bigger pool fixes starvation."** Correction: it moves the threshold; pools of 2, 4 and 8 threads all hang once as many outer tasks run as there are threads [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java). Why it exists: after the resize the incident stops for a while, because the next burst large enough takes longer to come.
- **"No deadlock in the dump means no deadlock-like hang."** Correction: the JVM's detector finds only cycles on monitors and ownable synchronizers; threads waiting on futures of their own pool are not a cycle it can see [Src: JDK 25, java.lang.management.ThreadMXBean](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.management/share/classes/java/lang/management/ThreadMXBean.java) [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java). Why it exists: "deadlock" is taught with two locks taken in opposite order ([12 §4](12-concurrency-locks-atomics-collections.md#4-deadlock-livelock-and-starvation-conditions-lock-ordering-and-detection)), and the dump tool is named after that case.
- **"The caller timed out, so the thread is free."** Correction: the timeout completes the caller's future; the call keeps the pool thread until it returns or its own timeout fires [Lab: SlowDownstreamTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/SlowDownstreamTest.java). Why it exists: the caller sees the `TimeoutException` on its own thread at the expected moment, so the work looks finished.

Drilled in [Q13.11](#q13-11) (unbounded threads), [Q13.13](#q13-13) (one pool or several), [Q13.25](#q13-25) (`@Async` under load) and [Q13.28](#q13-28) (a slow partner API stops the whole service).

## Summary
An executor separates *what* to run from *how, where and when* it runs: the caller hands over a task and gets a `Future` back at once, a queue sits between submission and the workers, and the number of tasks in flight and the number of threads become separate numbers. `Executor` only runs tasks, `ExecutorService` adds `submit`, the bulk methods and a lifecycle, and `ScheduledExecutorService` adds delays and periods. A `Future` is a handle that is polled or blocked on, not a callback. `submit` wraps the task in a `FutureTask` that keeps any exception for `get()`, so no handler hears of it; `execute` lets the exception end the worker and reach its `UncaughtExceptionHandler`. The `Executors` factories each leave something unbounded: `newFixedThreadPool` has an unbounded queue, and `newCachedThreadPool` has no queue and no limit on threads ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)). A pool's run state only moves forward. `shutdown` stops new submissions and lets the queue drain, `shutdownNow` also removes the queued tasks and interrupts the workers, and neither waits: `awaitTermination` waits with a bound, `close()` without one. `cancel(true)` interrupts the task and marks the `Future` `CANCELLED` at once, but a task that ignores the interrupt keeps its thread to the end. `isDone()` is true after success, failure and cancellation, and `state()` tells them apart ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)). A `ThreadPoolExecutor` decides in three steps: below core it starts a thread, otherwise it offers the task to the queue, and only when the queue refuses does it add a thread up to the maximum. So with an unbounded queue the maximum is never used, and a `SynchronousQueue` adds a thread for every task no idle worker can take. Keep-alive retires threads above core, and core threads too with `allowCoreThreadTimeOut`. A task that throws through `execute` kills only its worker, and the pool replaces it ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)). When the queue is full and the pool is at its maximum, or the pool is shut down, the rejection handler runs on the submitting thread. `AbortPolicy` throws, `CallerRunsPolicy` makes the caller run the task and so slows the producer, and the two discard policies drop work silently, which leaves a `submit` caller a `Future` that never completes. A bigger queue only delays rejection and adds waiting to every task behind it. Back-pressure makes the producer wait at the consumer's pace, rate limiting caps the rate, and shedding refuses work ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).

CPU-bound work needs about one thread per available processor, and `availableProcessors()` counts what the container gives this JVM, not the machine. For I/O-bound work, Little's Law gives cores × target utilization × (1 + wait ÷ compute) threads, but the downstream limit usually wins: a partner that takes 50 concurrent calls of 200 ms completes at most 250 calls per second however many threads call it, so the useful size is the smaller of the two. One shared pool lets the slowest dependency take every thread; a pool per workload, named, bounded and measured for active threads, queue size and rejections, keeps the rest working. Virtual threads remove the thread limit, not the downstream one ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)). A `ScheduledThreadPoolExecutor` keeps its tasks in a delay queue and is fixed at its core size. A periodic task goes back in the queue only after its run ends, so one task never runs twice at once: fixed rate keeps its grid and runs the missed periods late, back to back, and fixed delay moves the whole grid. A run that throws ends the schedule silently, a cancelled task stays queued unless remove-on-cancel is set, and `Timer`, with one thread that an uncaught exception kills, is legacy ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)). A `ForkJoinPool` is an `ExecutorService` whose workers each own a deque: the owner takes its newest task, thieves take the oldest, and a worker that joins runs or helps the missing task before it waits. It compensates for joins and managed blocks, but never for socket, JDBC or sleep waits, and even then it keeps only one worker runnable by default. The common pool has parallelism `max(1, processors − 1)` and is shared by parallel streams, executor-less async stages and `Arrays.parallelSort`, so blocking work goes to a pool of its own ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)).

A `CompletableFuture` is a result holder, not a task. Stages are instructions that run when the box is filled, so a chain is a graph of dependencies: `thenApply` is `map`, `thenCompose` is `flatMap` for a step that is itself asynchronous, and `thenCombine` joins two independent futures. `allOf` returns `CompletableFuture<Void>` and waits for every input even when one fails, and `anyOf` takes the first completion, success or failure. Calls run in parallel only if they all start before anything waits ([§8](#8-completablefuture-building-and-composing-asynchronous-results)). A failure travels down the chain, wrapped in `CompletionException`, past every value stage until `exceptionally`, `handle` or `whenComplete` sees it. A non-async stage runs on the thread that completes its source, or on the caller when the source is already complete, and only `…Async` stages hand the action to an executor, the common pool's when none is given (since Java 25 always, even on one or two CPUs). `orTimeout` and `completeOnTimeout` complete the future, and `cancel(true)` has no effect on the supplier: none of them frees the thread doing the work ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)). Spring's `@Async` is a proxy feature: it needs `@EnableAsync`, which Boot never adds, works only for calls through the proxy, and accepts only `void` and future return types since Spring Framework 6.0. The executor is the qualified one, else the default, which in Boot is `applicationTaskExecutor` with 8 core threads and an unbounded queue, so under load it queues instead of growing. `@Scheduled` runs every job on one `scheduling-` thread by default, never overlaps a trigger with itself, and logs an exception and keeps the schedule, unlike the JDK's periodic tasks. When the context closes, the executor bean's own shutdown is `shutdownNow()`, but since Spring 6.1 the lifecycle stop phase first waits for the executing tasks, up to the phase timeout (10 s in plain Spring, 30 s in Boot), which bounds the wait, not the work ([§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)). Thread-bound context (the MDC, the security context, a request holder) follows the thread, not the request, and `InheritableThreadLocal` copies it only when a pool thread is created. Propagation is a wrapper that captures at submission on the caller's thread, restores on the worker and reinstates what was there afterwards: a `TaskDecorator`, which Boot applies to its executor and scheduler; Micrometer's snapshot decorator; Spring Security's delegating executors. Each executor-less hop in a `CompletableFuture` chain drops the context ([§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)). A pool stops a service in three ways that all look like busy threads and a quiet CPU: exhaustion (work arrives faster than the pool serves it), thread-starvation deadlock (tasks wait for tasks queued to their own pool, which a bigger pool only postpones and the deadlock detector never reports), and a slow downstream that holds every thread of a shared pool. What the busy threads wait on tells them apart. The design rules are to bound threads, queues and every wait, to put a timeout on every remote call, to give each dependency its own pool or permit budget, and to shed before queueing ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)).

## Question bank

<a id="q13-01"></a>
### Q13.01 · Concept · Why executors: separating task submission from execution, and `Executor` vs `ExecutorService` vs `ScheduledExecutorService`
<!-- ledger: honeywell-optum-md-01-27, core-java-240-04-08, core-java-240-04-10 -->

A reviewer rejects a pull request that starts a `new Thread(...)` for every incoming report request and asks for an injected `ExecutorService` instead. Explain what an executor gives you that a thread per task does not, and how `Executor`, `ExecutorService` and `ScheduledExecutorService` differ.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** An executor separates *what* to run (a task) from *how, where and when* it runs (which thread, how many at once, what happens when too much arrives). That gives you what raw threads lack: a bound on the threads, reuse of them, a result and an exception through a `Future`, and one place to stop everything. The three interfaces are layers. `Executor` has one method, `execute(Runnable)`. `ExecutorService` adds `submit` with a `Future`, the bulk methods `invokeAll` and `invokeAny`, and the lifecycle (`shutdown`, `shutdownNow`, `awaitTermination`, `close`). `ScheduledExecutorService` adds delayed and periodic tasks, returned as a `ScheduledFuture`.

**Full explanation.** A thread per task leaves four gaps, which [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) opens with: nothing bounds how many threads run, so a spike creates thousands of them; nothing reuses them; an exception that escapes `run` ends the thread and reaches only `System.err`, and the caller never learns the result; and nothing can stop them all at shutdown. An executor closes each gap with one feature. Its `Executor` Javadoc states the purpose: "decoupling task submission from the mechanics of how each task will be run, including details of thread use, scheduling, etc.", and it "is normally used instead of explicitly creating threads" [Doc: Java 25 API, Executor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Executor.html). The caller's code stays the same whether the pool behind it has one thread, twenty, or a new virtual thread per task; only the code that builds the pool changes.

The layers, each extending the one before:

| Interface | Adds | Returns |
|---|---|---|
| `Executor` | `execute(Runnable)`: run this, somehow | nothing: no result, no handle |
| `ExecutorService` | `submit(Runnable)`, `submit(Callable<T>)`; `invokeAll`, `invokeAny`; `shutdown`, `shutdownNow`, `awaitTermination`, `isShutdown`, `isTerminated`, `close` | a `Future<T>` per task: wait, read the result or the exception, cancel |
| `ScheduledExecutorService` | `schedule(Runnable or Callable, delay, unit)`, `scheduleAtFixedRate`, `scheduleWithFixedDelay` | a `ScheduledFuture`, which is also a `Delayed` |

The `ExecutorService` methods are listed in its Javadoc [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html), and `close()` arrived in Java 19 when the interface began to extend `AutoCloseable` ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) Version notes). `ScheduledExecutorService extends ExecutorService` with the three scheduling methods; a periodic task's `ScheduledFuture` "will never return normally" from `get()`, which throws only when the task is cancelled or one execution throws, after which "subsequent executions are suppressed" [Src: JDK 25, java.util.concurrent.ScheduledExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledExecutorService.java). That last sentence is the incident of [Q06.13](06-java-exceptions-strings-io.md#q06-13), and fixed rate against fixed delay is [Q13.14](#q13-14)'s question.

What the lab shows for the `ExecutorService` layer: a `submit`ted task's exception comes back from `get()` as the cause of an `ExecutionException` and the worker survives [Lab: SubmitVsExecuteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/SubmitVsExecuteTest.java); `invokeAll` returns finished futures in task order, whatever order the tasks finished in [Lab: BulkExecutionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/BulkExecutionTest.java); a named thread factory makes every worker of a pool recognizable in a dump [Lab: ThreadFactoriesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/ThreadFactoriesTest.java); and a plain field written before `submit` is seen by the task, and the task's write is seen after `get()`, which is the package's happens-before guarantee for the hand-off [Lab: ExecutionOrderAndVisibilityTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/ExecutionOrderAndVisibilityTest.java) [Doc: Java 25 API, java.util.concurrent, Memory Consistency Properties](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/package-summary.html#MemoryVisibility).

The old interview question "how many ways can you create a thread?" has a modern answer here. Subclassing `Thread` or passing a `Runnable` to its constructor are the two ways to *create* one, which [Q11.04](11-concurrency-threads-and-jmm.md#q11-04) compares with `Callable`; in application code you rarely create threads at all. You hand a `Runnable` or a `Callable` to an executor, compose asynchronous steps with `CompletableFuture` ([§8](#8-completablefuture-building-and-composing-asynchronous-results)), or, from Java 21, run blocking work on virtual threads through `Executors.newVirtualThreadPerTaskExecutor()`, which is an `ExecutorService` like any other [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java) ([14](14-concurrency-virtual-threads.md)).

**Follow-ups an interviewer will ask.**
- *Does an `Executor` always run the task on another thread?* No. The interface promises nothing about threads, and its own Javadoc's first example is a `DirectExecutor` whose `execute` calls `r.run()` on the caller [Doc: Java 25 API, Executor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Executor.html). That is handy in tests, where it makes asynchronous code synchronous, and a reason to read the contract of the concrete executor before assuming a task runs elsewhere.
- *Should a class take an `Executor` or an `ExecutorService` in its constructor?* The narrowest type it needs. A component that only hands off fire-and-forget work should take an `Executor`: it cannot then shut down a pool that other components share. One that needs results or `invokeAll` takes an `ExecutorService` and still leaves `shutdown` to the code that created the pool, as `QuoteFetcher` in [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) does.
- *If virtual threads are cheap, why keep executors?* The virtual-thread executor *is* an executor: one virtual thread per task, behind the same `submit` and `close`. What disappears is the pool as a limit. JEP 444 says not to pool virtual threads to limit concurrency, and to "use constructs specifically designed for that purpose, such as semaphores" [Doc: JEP 444](https://openjdk.org/jeps/444); CPU-bound work still belongs on a bounded pool ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure), [14](14-concurrency-virtual-threads.md)).

**Trap to avoid.** Saying "an `ExecutorService` is a thread pool". It is an interface: `ThreadPoolExecutor` is one implementation, `ForkJoinPool` and the thread-per-task executor are others, and nothing in the interface bounds anything. The bound comes from how the implementation is configured, which is why [Q13.03](#q13-03) asks what the factories really build.

</details>

<a id="q13-02"></a>
### Q13.02 · Output · `execute` vs `submit` with a task that throws: what is printed, where does the exception go, and what does `get()` throw?
<!-- ledger: architect-md-05-14 -->

This `main` runs in a fresh JVM; standard error is shown together with standard output. The pool has one thread, made by a factory that names it `orders-N` and installs an `UncaughtExceptionHandler` that prints. What does it print, line by line, and is there a stack trace anywhere?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m13/outputs/Q13_02.java
    public static void main(String[] args) throws Exception {
        CountDownLatch reported = new CountDownLatch(1);
        ThreadFactory factory = Thread.ofPlatform()
                .name("orders-", 1)
                .uncaughtExceptionHandler((thread, error) -> {
                    System.out.println("handler on " + thread.getName() + ": " + error);
                    reported.countDown();
                })
                .factory();

        try (ExecutorService pool = Executors.newFixedThreadPool(1, factory)) {
            Future<?> future = pool.submit(() -> {
                throw new IllegalStateException("from submit");
            });
            try {
                future.get();
            } catch (ExecutionException e) {
                System.out.println("submit: get() threw " + e.getClass().getSimpleName() + ", cause " + e.getCause());
            }
            System.out.println("submit: state " + future.state() + ", next task on " + nextThread(pool));

            pool.execute(() -> {
                throw new IllegalStateException("from execute");
            });
            reported.await(10, TimeUnit.SECONDS); // wait for the handler's line before reading the next thread
            System.out.println("execute: next task on " + nextThread(pool));
        }
    }

    private static String nextThread(ExecutorService pool) throws Exception {
        return pool.submit(() -> Thread.currentThread().getName()).get(10, TimeUnit.SECONDS);
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It prints exactly these four lines, with no stack trace, and exits with status 0:

```text
submit: get() threw ExecutionException, cause java.lang.IllegalStateException: from submit
submit: state FAILED, next task on orders-1
handler on orders-1: java.lang.IllegalStateException: from execute
execute: next task on orders-2
```

`submit` wraps the task in a `FutureTask` that catches the exception and keeps it for `get()`, so the handler never hears of it and the worker lives on. `execute` runs the task bare: the exception ends `orders-1`, reaches its handler, and the pool replaces the worker with `orders-2`.

**Full explanation.** The lab runs this `main` in a child JVM and asserts the four lines, with standard error merged into them, and the exit status [Lab: Q13OutputsTest.q13_02](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). Line by line:

1. `submit` returns a `FutureTask` ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)). Its `run()` catches every `Throwable` from the task and stores it with `setException` [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java). `get()` then throws `ExecutionException` whose cause is the task's own exception object, so the line prints the cause's `toString()`.
2. `state()` reads the stored outcome as `FAILED` ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)). To the worker the `FutureTask` returned normally, so `orders-1` is still alive and runs the next task.
3. `execute` gives the `Runnable` itself to the worker. In `runWorker` the exception is passed to `afterExecute` and rethrown, the `finally` block calls `processWorkerExit`, which starts a replacement because the worker "exited due to user task exception", and the exception then leaves the thread's `run` [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). The JVM hands it to the thread's `UncaughtExceptionHandler`, which runs on the dying thread, still named `orders-1`. Because a handler is installed, the `ThreadGroup` fallback that prints `Exception in thread ...` and the stack trace never runs [Src: JDK 25, java.lang.ThreadGroup](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/ThreadGroup.java).
4. The next task runs on `orders-2`, the replacement. The factory's counter went from 1 to 2, which is how a log shows that a pool is replacing workers.

The `reported.await` is there for the order of lines 3 and 4, not for correctness. `processWorkerExit` runs *before* the exception reaches the handler, so without the latch the replacement `orders-2` could run the next task and `main` could print line 4 while `orders-1` is still on its way to the handler; the two lines could then appear in either order. `try`-with-resources ends with `close()`, which waits for the pool to terminate ([Q13.04](#q13-04)).

The practical lesson is that each path loses the exception in its own way. With `submit`, nobody sees it unless someone reads the `Future`; that unread future is one of the ways errors are swallowed in production, which [44](44-observability-logging-metrics-slos.md) covers. With `execute` it is visible, but by default only on `System.err` and at the price of a thread.

**Follow-ups an interviewer will ask.**
- *What changes with `Executors.newFixedThreadPool(1)` and its default factory?* Line 3 becomes the `ThreadGroup`'s fallback on standard error: `Exception in thread "pool-1-thread-1" java.lang.IllegalStateException: from execute` followed by the stack trace, and the next task runs on `pool-1-thread-2`; the `submit` half does not change. The lab checks that in a child JVM [Lab: SubmitVsExecuteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/SubmitVsExecuteTest.java). A logging framework never sees that line, so log-based alerts miss it.
- *What would an `afterExecute` hook receive in each case?* For the `execute`d task, the exception as its `Throwable` argument, with the very `Runnable` passed in; for the `submit`ted task, `null`, because the `FutureTask` caught it, together with the `FutureTask`, whose `state()` is `FAILED` and whose `exceptionNow()` holds the exception [Lab: HooksTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/HooksTest.java). [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)'s `FailureReportingExecutor` reports both that way.
- *Which should fire-and-forget work use?* `execute`, with a factory whose handler logs, or `submit` with a task that catches and logs its own failures. A `submit` whose `Future` is dropped hides the failure completely [Lab: SubmitVsExecuteTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/SubmitVsExecuteTest.java), and the scheduled version of the same mistake stops a periodic job without a trace ([Q06.13](06-java-exceptions-strings-io.md#q06-13)).

**Trap to avoid.** Answering that the handler prints both exceptions, or that the pool is dead after the `execute`d task throws. The handler sees only the `execute`d exception; the pool loses one worker and replaces it.

</details>

<a id="q13-03"></a>
### Q13.03 · Difference · The `Executors` factory methods: the `ThreadPoolExecutor` behind each, and why many teams build pools by hand

An interviewer asks: "What do `newFixedThreadPool`, `newCachedThreadPool`, `newSingleThreadExecutor` and `newScheduledThreadPool` actually create, and why do so many code reviews ask for `new ThreadPoolExecutor(...)` instead?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Each factory is one constructor call. `newFixedThreadPool(n)` is `ThreadPoolExecutor(n, n, 0, ms, new LinkedBlockingQueue<>())`: fixed threads, an unbounded queue. `newCachedThreadPool()` is `ThreadPoolExecutor(0, Integer.MAX_VALUE, 60 s, new SynchronousQueue<>())`: no queue and unbounded threads. `newSingleThreadExecutor()` is the fixed pool with one thread, behind a wrapper that cannot be resized. `newScheduledThreadPool(n)` is a `ScheduledThreadPoolExecutor` with its own unbounded delay queue. Teams build pools by hand because each factory leaves either the work or the thread count unbounded, names threads `pool-N-thread-M`, and hides the rejection policy; the constructor makes every one of those a visible decision.

**Full explanation.** The factory bodies are short enough to quote, and [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)'s table lists each with its lab check [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java) [Lab: ExecutorsFactoriesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/ExecutorsFactoriesTest.java). The pairs to compare:

| Factory | Bounded threads? | Bounded work? | What goes wrong under overload |
|---|---|---|---|
| `newFixedThreadPool(n)` | yes, `n` | no: queue capacity `Integer.MAX_VALUE` | the queue grows, latency grows, then the heap fills; no error until then |
| `newSingleThreadExecutor()` | yes, 1 | no | the same, with one worker; the only factory that promises submission order |
| `newCachedThreadPool()` | no: maximum `Integer.MAX_VALUE` | no queue at all | one new thread per task that finds no idle thread; with blocking tasks, native-thread exhaustion |
| `newScheduledThreadPool(n)` | yes, `n` (a fixed size) | no: its delay queue is unbounded | due tasks start late; a periodic task that throws stops silently ([Q06.13](06-java-exceptions-strings-io.md#q06-13)) |
| `newWorkStealingPool(p)` | around parallelism `p` | no | a `ForkJoinPool` meant for CPU-bound tasks; blocking tasks starve it ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool)) |
| `newVirtualThreadPerTaskExecutor()` | no, by design | no | fine for blocking I/O; the limit must come from a semaphore or the downstream's own pool ([14](14-concurrency-virtual-threads.md)) |

Why the queue matters so much is [Q13.06](#q13-06)'s mechanism: a `ThreadPoolExecutor` adds threads beyond core only when its queue refuses a task, so an unbounded queue makes the maximum unreachable, and a `SynchronousQueue` with an unbounded maximum adds a thread for every task no idle thread can take [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). The lab shows both ends: 100 blocked tasks on core 2 with an unbounded queue give 2 threads and 98 queued tasks, and a cached pool starts a thread for each blocked task [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java).

The wrappers are the second difference. `newSingleThreadExecutor` and `newSingleThreadScheduledExecutor` return delegating wrappers, and `Executors.unconfigurableExecutorService(pool)` builds the same kind of wrapper around any pool [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). In the lab the wrapper is not a `ThreadPoolExecutor`, the single-thread scheduled executor is not a `ScheduledThreadPoolExecutor` while `newScheduledThreadPool(1)` is, and the wrapper still runs tasks and forwards `shutdown()` to the pool it hides [Lab: Q13OutputsTest.q13_03_wrappersHideThePool](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). A wrapper is how a component can hand out an executor that callers cannot cast and resize.

Building by hand fixes four things at once, which [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)'s `BoundedPools.create` does in one method: a bounded `ArrayBlockingQueue` so core, queue and maximum all take effect; a `ThreadFactory` that names the threads after the pool ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)); an explicit `RejectedExecutionHandler` instead of the implicit `AbortPolicy` ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)); and a subclass hook for failures and metrics [Lab: BoundedPoolsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/BoundedPoolsTest.java). Spring does not rescue the factories' defaults: a plain `ThreadPoolTaskExecutor` defaults to core 1, maximum `Integer.MAX_VALUE` and queue capacity `Integer.MAX_VALUE`, which is the same dead maximum [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java), and Boot's own defaults are [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)'s.

**Follow-ups an interviewer will ask.**
- *Is `newSingleThreadExecutor()` the same as `newFixedThreadPool(1)`?* They behave the same until someone resizes the pool. The fixed pool can be cast to `ThreadPoolExecutor` and given eight threads, which breaks any code that relied on one task at a time; the single-thread executor's wrapper hides the pool, so the Javadoc can guarantee it is "not reconfigurable to use additional threads" [Lab: ExecutorsFactoriesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/ExecutorsFactoriesTest.java) [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). Its wrapper also shuts the pool down through a `Cleaner` once the wrapper becomes unreachable, a backstop that depends on garbage collection and replaces nothing.
- *When is a factory fine?* When the input is bounded by construction: a CLI or batch step that submits a known, small list of tasks and closes the pool, or a test. The risk is unbounded *external* input on a request path, which is where a bounded queue and a policy are needed ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).
- *What would you put in a code review checklist for a pool?* Who stops it ([Q13.04](#q13-04)); is the queue bounded, and if so, is the maximum above core and reachable; is the rejection policy chosen and handled by the caller; are the threads named; is its work blocking or CPU-bound, which decides the size ([Q13.12](#q13-12)); and are its size, queue and rejections exported as metrics ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)).

**Trap to avoid.** Calling `newFixedThreadPool` "bounded". Its threads are fixed and its work is not: the `LinkedBlockingQueue` it builds accepts tasks until the heap runs out, so overload shows up as latency and memory, never as an error [Lab: ExecutorsFactoriesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s01/ExecutorsFactoriesTest.java).

</details>

<a id="q13-04"></a>
### Q13.04 · Difference · `shutdown` vs `shutdownNow` vs `close()` and `awaitTermination`: stopping a pool cleanly

"How do you stop an `ExecutorService`? What happens to the running tasks and to the queued ones with each method, which of them wait, and what would you call when the application stops?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `shutdown()` stops new submissions and lets running and queued tasks finish. `shutdownNow()` also interrupts the running tasks and removes the queued ones, returning them as a list. Neither waits. `awaitTermination(timeout)` is the method that waits, and returns `false` if the pool has not terminated in time. `close()` (Java 19) is `shutdown()` plus waiting with no time limit, turning into `shutdownNow()` only if the waiting thread is interrupted. For an application's shutdown, use the bounded two-phase idiom: `shutdown`, `awaitTermination` for a grace period, then `shutdownNow` and a second, shorter `awaitTermination`.

**Full explanation.** The four methods split along three questions: does new work get in, what happens to the work already accepted, and does the call wait [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html):

| Method | New tasks | Queued tasks | Running tasks | Waits? | Returns |
|---|---|---|---|---|---|
| `shutdown()` | rejected | still run | not interrupted | no | nothing |
| `shutdownNow()` | rejected | removed and handed back | interrupted | no | `List<Runnable>` of the tasks that never started |
| `awaitTermination(t, unit)` | unchanged | unchanged | unchanged | up to `t` | `true` if terminated, `false` on timeout |
| `close()` | rejected | still run (unless interrupted while waiting) | not interrupted (unless interrupted while waiting) | until terminated, no limit | nothing; re-asserts the caller's interrupt |

Each row is checked in the lab. After `shutdown()` a new `submit` throws `RejectedExecutionException` with `Shutting down` in the pool's description, the running task is not interrupted, and the queued task still runs [Lab: ShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/ShutdownTest.java). In `ThreadPoolExecutor`, `shutdown()` interrupts only idle workers, so they notice the new state, while `shutdownNow()` interrupts every started worker and drains the queue [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). The list it returns holds the very `FutureTask` objects that `submit` returned, and nothing completes them: they stay `RUNNING`, and an untimed `get()` on one waits forever [Lab: ShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/ShutdownTest.java). `awaitTermination` without a prior shutdown can never succeed, because `isTerminated` "is never `true` unless either `shutdown` or `shutdownNow` was called first" [Doc: Java 25 API, ExecutorService](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html); in the lab it simply waits out its 100 ms and returns `false`, with the pool still running [Lab: Q13OutputsTest.q13_04_awaitTerminationWithoutShutdown](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java).

`close()` is a loop around `awaitTermination(1, DAYS)` that calls `shutdownNow()` once, on the first interrupt [Src: JDK 25, java.util.concurrent.ExecutorService](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ExecutorService.java). It fits finite work owned by the calling thread (a request's fan-out, a batch step, a test): in the lab a `try`-with-resources block returns only after the running and the queued task are both done, and a task that calls `close()` on its own pool waits for itself and never returns [Lab: CloseTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/CloseTest.java).

For the application's own stop, `close()` is the wrong tool because it has no bound, and a platform that waits a bounded time kills the process anyway: a Kubernetes pod gets a grace period that "defaults to 30 seconds" before `KILL` [Doc: Kubernetes, Pod lifecycle](https://kubernetes.io/docs/concepts/workloads/pods/pod-lifecycle/). The two-phase idiom of the `ExecutorService` Javadoc bounds it, and [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)'s `PoolShutdown` adds the two steps the Javadoc leaves out, cancelling the drained futures and reporting what happened. In the lab, a pool with a task that ignores interruption makes the report say `terminated = false`, and an interrupted caller returns at once with its interrupt flag set [Lab: PoolShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/PoolShutdownTest.java).

**Follow-ups an interviewer will ask.**
- *`isShutdown()`, `isTerminated()`, `isTerminating()`: what does each mean?* `isShutdown()` is true from the moment `shutdown` or `shutdownNow` is called; `isTerminated()` only once every task has finished and every worker has gone; `ThreadPoolExecutor.isTerminating()` is the stretch in between, and the Javadoc warns that a long stretch "may indicate that submitted tasks have ignored or suppressed interruption" [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). In the lab a task that swallows the interrupt keeps `isTerminating()` true after `shutdownNow()` [Lab: ShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/ShutdownTest.java).
- *What does a Spring executor bean do when the context closes?* By default its `shutdown()` calls `shutdownNow()` on the JDK pool and cancels the tasks it returns, without waiting, unless `waitForTasksToCompleteOnShutdown` or an await-termination period is set [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java). Before that, in an application context, close pauses the executor (a `SmartLifecycle` since Spring 6.1) and waits for the tasks that are executing, up to the lifecycle phase timeout: 10 s in plain Spring, 30 s in Boot [Src: spring-context 7.0.10, ExecutorLifecycleDelegate](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorLifecycleDelegate.java) [Src: spring-context 7.0.10, DefaultLifecycleProcessor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/context/support/DefaultLifecycleProcessor.java) [Src: spring-boot-autoconfigure 4.1.2, LifecycleProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/context/LifecycleProperties.java). So a Spring application's queued `@Async` work is dropped at shutdown unless that is configured, and a dropped call that returns `CompletableFuture` never completes ([Exercise 13.4](#ex13-4)); Boot's `spring.task.execution.shutdown.*` properties are [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)'s.
- *What do you do with the list `shutdownNow()` returns?* Treat it as accepted work that was never done: cancel each element that is a `Future`, so that waiters get a `CancellationException` instead of hanging, and re-queue or record the tasks (put the message back on the broker, mark the job "not started") [Lab: PoolShutdownTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/PoolShutdownTest.java). [Ex13.3](#ex13-3) builds that.

**Trap to avoid.** Saying that `shutdown()` stops the running tasks or waits for them. It does neither: it closes the door and returns at once. Code that calls `shutdown()` at the end of `main` seems to wait only because the JVM itself waits for the pool's non-daemon workers to drain the queue ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)).

</details>

<a id="q13-05"></a>
### Q13.05 · Output · `cancel(true)` on a running task that ignores interruption: what do `isCancelled()`, `isDone()`, `state()` and `get()` report, and does the task stop?

This `main` runs in a fresh JVM. The task catches `InterruptedException` and goes back to waiting until `main` releases it. What does it print, line by line?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m13/outputs/Q13_05.java
    public static void main(String[] args) throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicInteger interrupts = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(
                1, Thread.ofPlatform().name("worker-", 1).factory())) {
            Future<String> future = pool.submit(() -> {
                started.countDown();
                while (release.getCount() > 0) {
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        interrupts.incrementAndGet(); // swallowed: the task goes back to waiting
                        interrupted.countDown();
                    }
                }
                finished.countDown();
                return "late result";
            });
            started.await(10, TimeUnit.SECONDS);

            System.out.println("cancel(true) returned " + future.cancel(true));
            interrupted.await(10, TimeUnit.SECONDS);
            System.out.println(
                    "isCancelled=" + future.isCancelled() + " isDone=" + future.isDone() + " state=" + future.state());
            System.out.println(
                    "task still running: " + (finished.getCount() > 0) + ", interrupts seen: " + interrupts.get());
            try {
                future.get();
            } catch (CancellationException e) {
                System.out.println("get() threw " + e);
            }
            System.out.println("cancel(true) again returned " + future.cancel(true));

            release.countDown();
            finished.await(10, TimeUnit.SECONDS);
            System.out.println("after the task returned: state=" + future.state());
            Future<String> next = pool.submit(() -> Thread.currentThread().getName() + ", interrupted="
                    + Thread.currentThread().isInterrupted());
            System.out.println("next task on " + next.get(10, TimeUnit.SECONDS));
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It prints these seven lines and exits with status 0:

```text
cancel(true) returned true
isCancelled=true isDone=true state=CANCELLED
task still running: true, interrupts seen: 1
get() threw java.util.concurrent.CancellationException
cancel(true) again returned false
after the task returned: state=CANCELLED
next task on worker-1, interrupted=false
```

`cancel(true)` changes the `Future`'s state at once and interrupts the runner once; the task ignores the interrupt and keeps the pool's only thread until it decides to return, and its result is thrown away. The task did not stop: cancelling answers "will anyone wait for this result?", not "has the work stopped?".

**Full explanation.** The lab runs this `main` in a child JVM and asserts the seven lines and the exit status, in 3 of 3 repetitions of the test [Lab: Q13OutputsTest.q13_05](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). Everything follows from a few lines of `FutureTask` [Src: JDK 25, java.util.concurrent.FutureTask](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/FutureTask.java):

1. `cancel(true)` succeeds only from the state `NEW`, by a compare-and-set to `INTERRUPTING`; it then interrupts the `runner` thread, sets the final state `INTERRUPTED`, and wakes every thread waiting in `get()`. The task had started but not finished, so the state was `NEW` and `cancel` returns `true`.
2. `isCancelled()` is `state >= CANCELLED` and `isDone()` is `state != NEW`, so both are true the moment `cancel` returns, and `state()` maps every cancellation value to `CANCELLED`. None of this looks at the task, which is still inside its loop.
3. The task's `catch` counted one interrupt and went back to `await`. `interrupted.await` in `main` waits for that count, so the line reads exactly 1, and the task has not finished.
4. `get()` does not wait for the task: its state is already final, and `report` throws `new CancellationException()` without a message, so `toString()` is only the class name.
5. A second `cancel` finds the state no longer `NEW`, does nothing, and returns `false`. The Javadoc says so ("has no effect if the task is already completed or cancelled") and adds that the return value "does not necessarily indicate whether the task is now cancelled; use `isCancelled`" [Doc: Java 25 API, Future](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Future.html).
6. When `main` releases it, the task returns `"late result"`. `FutureTask.set` begins with a compare-and-set from `NEW` to `COMPLETING`, which fails, so the value is discarded and the state stays `CANCELLED`.
7. The pool's only thread was held the whole time; once the task returns it runs the next task. `runWorker` clears a leftover interrupt before each task unless the pool is stopping [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java), so the next task does not inherit the cancelled task's interrupt.

So the readings come from the `Future`, and the cost comes from the thread. Under load, a caller that times out and cancels frees itself, while every cancelled task that ignores interruption keeps a worker busy; the pool fills with work whose results nobody will read ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future), [§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)).

**Follow-ups an interviewer will ask.**
- *How would you make this task stop?* Treat the interrupt as the cancellation request: leave the loop (or restore the flag with `Thread.currentThread().interrupt()` and return) instead of going back to `await`, and give blocking calls that ignore interrupts, such as a socket read, their own timeouts ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)). [Q11.10](11-concurrency-threads-and-jmm.md#q11-10) is the production version of this bug, a Cancel button that does nothing.
- *What changes with `cancel(false)`?* The readings are the same, but nothing interrupts the task, so it would see 0 interrupts and run to the end; its value is discarded the same way [Lab: FutureCancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s02/FutureCancellationTest.java). `cancel(false)` fits a task that must not be interrupted halfway (a write that has to complete), when the caller only wants to stop waiting.
- *And `cancel(true)` on a `CompletableFuture`?* It does not interrupt anything: its Javadoc says the flag "has no effect in this implementation because interrupts are not used to control processing" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). It completes the future with a `CancellationException`, and the supplier keeps running; [Q13.22](#q13-22) covers that and the timeout methods.

**Trap to avoid.** Saying that `isCancelled()` stays `false` until the task stops, or that `get()` blocks until the task finishes. The `Future` reports cancelled at once and `get()` throws at once; only the thread is still held.

</details>

<a id="q13-06"></a>
### Q13.06 · Concept · How `ThreadPoolExecutor.execute` decides: core threads, the queue, extra threads up to the maximum, then rejection
<!-- ledger: data-storage-md-01-08 -->

"Walk me through what a `ThreadPoolExecutor` does when you call `execute`. When does it start a new thread, when does it queue, and when does it create threads beyond the core size?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Three steps, in order. If fewer than core threads exist, start a new thread with this task as its first task, even if other threads are idle. Otherwise try to put the task in the queue with `offer`, which never blocks. Only if the queue refuses (it is full, or it is a `SynchronousQueue` with no idle thread waiting) start a thread beyond core, up to the maximum; if that fails too, reject the task through the `RejectedExecutionHandler`. So threads beyond core appear only after the queue is full, and with an unbounded queue they never appear.

**Full explanation.** The class Javadoc states the rule: below core, "a new thread is created to handle the request, even if other worker threads are idle"; at core or above, "the Executor always prefers queuing a request rather than adding a new thread"; and "if a request cannot be queued, a new thread is created unless this would exceed maximumPoolSize, in which case, the task will be rejected" [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). The source is those three steps almost word for word [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java):

1. `if (workerCountOf(c) < corePoolSize)` then `addWorker(command, true)`, and return if it worked. The new thread runs this task before it ever looks at the queue.
2. `if (isRunning(c) && workQueue.offer(command))`, re-check: if the pool stopped meanwhile and the task can be removed again, reject it; if no thread is left, `addWorker(null, false)` starts one with no first task.
3. Otherwise `addWorker(command, false)`, bounded by the maximum; if it returns `false`, `reject(command)`.

Four details explain most surprises. The idle-thread rule of step 1: in the lab, a pool of core 3 whose only worker has just finished its task still starts a second thread for the next task rather than reusing the idle one [Lab: Q13OutputsTest.q13_06_belowCoreStartsAThreadEvenWhenOneIsIdle](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). The re-check of step 2: with core 0 and a queue that accepts, step 1 never fires and the re-check starts exactly one thread, so core 0, maximum 10 and an unbounded queue run every task on one thread [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java). The count check and the increment in `addWorker` are one compare-and-set on `ctl`, the integer that packs run state and worker count, so two concurrent `execute` calls cannot both take the last free slot ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)). And `addWorker` also returns `false` when the `ThreadFactory` returns `null`, so a factory that refuses threads turns step 3 into a rejection, while a `Thread.start()` that fails with `OutOfMemoryError: unable to create native thread` is not caught there and reaches the caller of `execute` [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java).

Because step 2 comes before step 3, the queue decides what the maximum means: an unbounded `LinkedBlockingQueue` never refuses, so the maximum "doesn't have any effect"; a `SynchronousQueue` refuses whenever no idle thread is waiting, so the pool grows at once; only a bounded queue gives core, then queue, then growth, then rejection [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html) [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java). [Q13.07](#q13-07) asks for the exact readings of that last case, and what the rejection does to the caller is [Q13.09](#q13-09)'s question.

**Follow-ups an interviewer will ask.**
- *Why does the pool queue before it grows?* Because the design treats core as the pool's working size and the queue as the buffer for bursts; extra threads are an emergency measure for when the buffer is full, and they leave again after the keep-alive [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). The consequence for configuration is that the queue capacity, not the maximum, decides how much latency a burst adds before the pool grows.
- *How do you get "grow to N threads first, then queue"?* Set core and maximum both to N, so step 1 starts a thread for every task until there are N, and add `allowCoreThreadTimeOut(true)` with a non-zero keep-alive so the pool shrinks when idle [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). In the lab such a pool drops to 0 threads when idle and starts a new one for the next task [Lab: KeepAliveTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/KeepAliveTest.java). Bound the queue as well, or the work is unbounded again.
- *Does a newly started thread take the oldest queued task?* No: it runs the task that made it necessary, so under saturation a later task can start before earlier queued ones [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java). Code that needs submission order needs one thread or an ordering of its own.

**Trap to avoid.** "The pool grows to the maximum, then queues." It is the other way round, and a team that believes it configures core 10, maximum 100 and an unbounded queue, then wonders why 10 threads serve every peak ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive) Production scenario, [Q13.08](#q13-08)).

</details>

<a id="q13-07"></a>
### Q13.07 · Output · Core 2, max 4, an `ArrayBlockingQueue` of 2, and 7 tasks that block: how many threads, how many queued, which submission is rejected?

This `main` runs in a fresh JVM. Every task blocks on one latch that `main` opens only at the end, and `fourRunning` lets `main` wait until four tasks have started. What does it print, line by line?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m13/outputs/Q13_07.java
    public static void main(String[] args) throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch fourRunning = new CountDownLatch(4); // counted down by each task as it starts
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                2,
                4,
                60,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(2),
                Thread.ofPlatform().name("bounded-", 1).factory());
        List<Job> jobs = new ArrayList<>();
        try {
            for (int i = 1; i <= 7; i++) {
                Job job = new Job(i, fourRunning, release);
                try {
                    pool.execute(job);
                    jobs.add(job);
                    System.out.println("task " + i + ": threads=" + pool.getPoolSize() + " queued="
                            + pool.getQueue().size());
                } catch (RejectedExecutionException e) {
                    String message = e.getMessage();
                    System.out.println("task " + i + ": rejected " + message.substring(message.indexOf('[')));
                }
                if (i == 6) {
                    fourRunning.await(10, TimeUnit.SECONDS); // let the tasks that have a thread start running
                }
            }
            List<String> running = new ArrayList<>();
            for (Job job : jobs) {
                if (job.hasStarted()) {
                    running.add("task " + job.number + " on " + job.thread);
                }
            }
            System.out.println("running: " + String.join(", ", running));
        } finally {
            release.countDown();
            pool.shutdown();
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }
        System.out.println(
                "after shutdown: completed=" + pool.getCompletedTaskCount() + " largest=" + pool.getLargestPoolSize());
    }

    private static final class Job implements Runnable {

        private final int number;
        private final CountDownLatch running;
        private final CountDownLatch release;
        private volatile String thread;

        Job(int number, CountDownLatch running, CountDownLatch release) {
            this.number = number;
            this.running = running;
            this.release = release;
        }

        @Override
        public void run() {
            thread = Thread.currentThread().getName();
            running.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        boolean hasStarted() {
            return thread != null;
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It prints these nine lines and exits with status 0:

```text
task 1: threads=1 queued=0
task 2: threads=2 queued=0
task 3: threads=2 queued=1
task 4: threads=2 queued=2
task 5: threads=3 queued=2
task 6: threads=4 queued=2
task 7: rejected [Running, pool size = 4, active threads = 4, queued tasks = 2, completed tasks = 0]
running: task 1 on bounded-1, task 2 on bounded-2, task 5 on bounded-3, task 6 on bounded-4
after shutdown: completed=6 largest=4
```

Tasks 1 and 2 start the core threads; 3 and 4 fill the queue; 5 and 6 find it full and start threads 3 and 4, each running the task that caused it; task 7 finds the queue full and the pool at its maximum, and the default `AbortPolicy` throws. The two queued tasks run after the release, so six tasks complete.

**Full explanation.** The lab runs this `main` in a child JVM and asserts the nine lines and the exit status, in 3 of 3 repetitions of the test [Lab: Q13OutputsTest.q13_07](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). Every task blocks until the end, so no thread frees up and no queued task leaves the queue while `main` reads; that is what makes each count exact rather than approximate ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)). The lines follow [Q13.06](#q13-06)'s three steps:

- **Tasks 1 and 2:** fewer than 2 threads, so step 1 starts `bounded-1` and `bounded-2`, each with its task as first task. `getPoolSize()` is the size of the workers set, which `addWorker` has already grown when `execute` returns.
- **Tasks 3 and 4:** core reached, so step 2 queues them; `ArrayBlockingQueue.offer` accepts while there is space.
- **Tasks 5 and 6:** `offer` returns `false` on a full queue without waiting, so step 3 starts `bounded-3` and `bounded-4`, which run tasks 5 and 6 at once.
- **Task 7:** the queue is full and `addWorker(command, false)` fails at the maximum, so `execute` calls `reject`. `AbortPolicy` throws `RejectedExecutionException` with the message `"Task " + r + " rejected from " + e` [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java); the program prints only the part from `[`, which is the pool's `toString()`, because the task's and the pool's own `toString()` contain identity hash codes that change from run to run.
- **The snapshot.** `toString()` counts as active every worker whose lock is held. A worker holds its lock while running a task, and a freshly created one counts as locked until its thread reaches `runWorker`, so between those two moments the count could briefly differ; waiting on `fourRunning` before task 7 makes it exactly 4. "Completed tasks = 0" because nothing has finished.
- **The running line.** Tasks 5 and 6 run while 3 and 4, submitted earlier, are still queued: a thread created in step 3 takes the task that caused it, not the head of the queue [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java).
- **After shutdown.** Once the latch opens, the workers drain the queue, so tasks 3 and 4 run; `shutdown()` lets them, and `awaitTermination` waits for them ([Q13.04](#q13-04)). The completed count is 6, because task 7 was never accepted, and the largest pool size stays 4.

[§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)'s `GrowthOrderTest` asserts the same six readings as a test; this program adds the rejection snapshot and the thread that runs each task.

**Follow-ups an interviewer will ask.**
- *What if the pool used `CallerRunsPolicy`?* Task 7 would run on `main`, inside `execute`: that is what the policy does whenever the pool is running [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java). In this program `main` would then block on the very latch it is supposed to open, and continue only when task 7's own 10-second bound ran out. That is the policy's risk in miniature: the submitting thread is now a worker, and anything it was supposed to do meanwhile waits ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).
- *And with `new LinkedBlockingQueue<>()` instead?* Two threads and five queued tasks, no rejection, and the maximum of 4 is never used, because `offer` on an unbounded queue never fails [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java). [Q13.08](#q13-08) is that configuration as a bug.
- *How many threads are left a minute after the tasks finish?* Two. The workers above core wait with a timed `poll(keepAliveTime)` and leave when it expires, while core threads wait in `take()` [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Which two stay is not fixed, because workers carry no core mark; in the lab, either of two workers can be the survivor [Lab: KeepAliveTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/KeepAliveTest.java).

**Trap to avoid.** Answering "four threads, then three queued", which is the pool growing before it queues, or saying task 7 waits for space. `execute` never waits: a full pool rejects at once, and what the rejection does is the policy's choice.

</details>

<a id="q13-08"></a>
### Q13.08 · Bug hunt · A pool configured with core 1, max 50 and a `new LinkedBlockingQueue<>()` never runs more than one task at a time
<!-- ledger: data-storage-md-01-08 -->

A colleague wrote the pool behind the report service's "render" endpoint, meaning "one thread when it is quiet, up to 50 when it gets busy". Under load, reports render one at a time, the time before a render starts climbs into minutes, nothing is rejected and the CPU is idle. Find the bug, show how you would prove it, and fix it.

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m13/outputs/Q13_08.java
    // Under review: "one thread when it is quiet, up to 50 when it gets busy".
    public static ThreadPoolExecutor reportPool() {
        return new ThreadPoolExecutor(
                1,
                50,
                60,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                Thread.ofPlatform().name("report-", 1).factory());
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The queue is unbounded, so `offer` never fails, and a `ThreadPoolExecutor` starts threads beyond the core size only when `offer` fails. The pool therefore stays at its core size, one thread, forever: the maximum of 50 has no effect, and every task after the first waits in the queue. The fix is to decide which number was meant: either make the wanted parallelism the core size (core = max = N, a bounded queue, `allowCoreThreadTimeOut(true)` for quiet periods), or keep a small core and bound the queue, so that a full queue is what grows the pool.

**Full explanation.** `execute` tries three things in order ([Q13.06](#q13-06)): start a thread if the pool is below core, else queue the task, else start a thread up to the maximum. Here the first step fires once, for the first task; from then on the pool is at core, and step 2 always succeeds, because a `LinkedBlockingQueue` built without a capacity holds up to `Integer.MAX_VALUE` tasks. Step 3, the only one that uses the maximum, is never reached. The Javadoc states the consequence for this exact configuration: with an unbounded queue "no more than corePoolSize threads will ever be created. (And the value of the maximumPoolSize therefore doesn't have any effect.)" [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html).

The proof is a test that holds every task still, so the counts are exact rather than a snapshot of a moving pool ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)). In the lab, ten tasks that block on one latch, given to `reportPool()`, leave the pool at 1 thread, a largest pool size of 1, 1 active thread and 9 queued tasks, with none of the other nine started; after the release all ten complete and the largest pool size is still 1, in 3 of 3 repetitions [Lab: Q13OutputsTest.q13_08_reviewedPoolRunsOneTaskAtATime](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). Every symptom of the incident follows: reports render one after another; the time before a render starts is the backlog divided by the throughput of one thread, Little's Law applied to the queue ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)); nothing is rejected, because the queue accepts everything; and the CPU is idle, because one thread cannot use the machine.

Why it passes review: the constructor accepts any maximum without a warning, the numbers read like a minimum and a ceiling on one dial, and a quiet test never has a second task waiting. Spring makes the same configuration the default: `ThreadPoolTaskExecutor` has a queue capacity of `Integer.MAX_VALUE` unless `queueCapacity` is set, so its `maxPoolSize` does nothing either [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java) ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive) Framework vs language; Boot's own defaults are [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)'s).

The fix: two configurations, which differ in when the extra threads appear.
- **Fix 1, the usual one: the wanted size is the core size.** Core = max = N starts a thread for each of the first N tasks (step 1), a bounded queue makes the backlog finite, an explicit `AbortPolicy` makes the overflow visible ([Q13.09](#q13-09)), and `allowCoreThreadTimeOut(true)` lets the threads leave when the service is quiet, which was the intent of "one thread when it is quiet". In the lab, `fixedReportPool(10, 100)` runs the same ten blocked tasks on 10 threads at once with an empty queue [Lab: Q13OutputsTest.q13_08_fixedPoolRunsTheBurstInParallel](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java), and a pool configured this way drops to 0 threads when idle and starts a new one for the next task [Lab: KeepAliveTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/KeepAliveTest.java).
- **Fix 2: keep the small core, bound the queue.** With core 1, max 50 and an `ArrayBlockingQueue` of 4, the burst of ten first fills the queue and only then grows the pool: 6 threads (1 core plus 5 started by tasks 6 to 10, each running the task that caused it) and 4 queued tasks, while tasks 2 to 5, submitted earlier, are still waiting [Lab: Q13OutputsTest.q13_08_burstPoolGrowsOnceItsQueueIsFull](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). This is "grow under bursts", but every burst pays a queue's worth of latency before the first extra thread starts, so the capacity has to come from the latency budget ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).

Prefer fix 1 when you know the parallelism you want, which for a render pool you do ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure) sizes it): its thread count is predictable, and submission order is kept, because no thread is ever started for a later task while earlier ones wait.

**Code.**

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m13/outputs/Q13_08.java
    // Fix 1: the number of threads you want is the core size, the queue is bounded, and idle threads may leave.
    public static ThreadPoolExecutor fixedReportPool(int threads, int queueCapacity) {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                threads,
                threads,
                60,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().name("report-", 1).factory(),
                new ThreadPoolExecutor.AbortPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    // Fix 2: keep a small core, but bound the queue, so that a burst which fills it grows the pool up to the maximum.
    public static ThreadPoolExecutor burstReportPool(int core, int max, int queueCapacity) {
        return new ThreadPoolExecutor(
                core,
                max,
                60,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().name("report-", 1).factory(),
                new ThreadPoolExecutor.AbortPolicy());
    }
```

**Follow-ups an interviewer will ask.**
- *Can you relieve it in production before the fix is deployed?* Yes, if the pool is reachable (a management endpoint, a JMX operation): `setCorePoolSize(n)` "overrides any value set in the constructor", and if the new value is larger, "new threads will, if needed, be started to execute any queued tasks"; it throws `IllegalArgumentException` above the maximum [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). Raising core to 50 here drains the backlog with up to 50 threads. The queue is still unbounded, so it is a stopgap, not the fix.
- *Would core 0 and max 50 behave better?* No. With core 0, step 1 never fires, every task is queued, and the re-check after enqueueing starts exactly one thread because there is none, so the pool again runs one task at a time [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java). `newCachedThreadPool` has core 0 and grows only because its queue is a `SynchronousQueue`, which brings the opposite problem ([Q13.11](#q13-11)).
- *How do you find this configuration before it ships, and see it in production?* In review: any `ThreadPoolExecutor` (or `ThreadPoolTaskExecutor`) whose maximum is above its core size while the queue is unbounded is dead configuration by definition. In production: pool size and largest pool size flat at core while the queue size and the queue wait grow, for example Micrometer's `executor.pool.size` flat while `executor.queued` and `executor.idle` rise [Src: Micrometer 1.17.2, ExecutorServiceMetrics](https://github.com/micrometer-metrics/micrometer/blob/v1.17.2/micrometer-core/src/main/java/io/micrometer/core/instrument/binder/jvm/ExecutorServiceMetrics.java) ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)).

**Trap to avoid.** "Raise the maximum to 200." With an unbounded queue the maximum is never reached, whatever its value; the same holds for Spring's `maxPoolSize` while `queueCapacity` keeps its default. The number to change is the core size, or the queue's capacity.

</details>

<a id="q13-09"></a>
### Q13.09 · Difference · Abort, caller-runs, discard and discard-oldest: what each rejection policy does to the caller and to the work
<!-- ledger: data-storage-md-01-08 -->

A bounded pool is saturated: its queue is full and all its threads, up to the maximum, are busy. Compare what each of the four JDK rejection policies does to the thread that called `execute` or `submit`, to the rejected task, and to anyone waiting on that task's `Future`. When would you choose each?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The rejection handler runs inside `execute`, on the submitting thread. `AbortPolicy`, the default, throws `RejectedExecutionException` to the caller. `CallerRunsPolicy` runs the task on the caller's own thread before `execute` returns, which slows the producer down. `DiscardPolicy` drops the task and tells nobody. `DiscardOldestPolicy` drops the head of the queue instead and retries the new task. With `submit`, the two discard policies leave a `Future` that never completes. After `shutdown`, only `AbortPolicy` still throws; the other three drop the task silently.

**Full explanation.** `execute` calls the handler in two situations, saturation (the queue refuses and the pool is at its maximum) and shutdown, and the handler runs on the thread that called `execute` [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). `submit` wraps the task in a `FutureTask` and calls `execute` with it, so the handler receives the wrapper, which the caller already holds as its `Future` ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). Every cell of this table is asserted in the lab [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java):

| Policy | The caller of `execute` | The rejected task | A `submit` caller's `Future` | After `shutdown` | Fits |
|---|---|---|---|---|---|
| `AbortPolicy` (default) | gets `RejectedExecutionException`, whose message includes the pool's state | never runs; the queued tasks stay | `submit` throws, so no `Future` is returned | throws | callers that can fail fast and retry: map it to `503` with `Retry-After` |
| `CallerRunsPolicy` | runs the task itself; `execute` returns only after it | runs on the caller's thread, with the caller's thread-local state | already done when `submit` returns; a task that threw makes `get()` throw `ExecutionException` | dropped silently | producers whose slowing down is the goal: a batch reader, a scheduler thread |
| `DiscardPolicy` | nothing | never runs; the pool's counters do not record it | never completes: `state()` stays `RUNNING`, a timed `get` times out | dropped silently | work whose completion nobody relies on, which is rare |
| `DiscardOldestPolicy` | nothing; `execute` is retried | runs; the head of the queue is dropped in its place | the evicted task's `Future` never completes | dropped silently | streams where only the newest item matters, with the eviction counted and cancelled |

The Javadoc's own assessment matches the last column: the discard policy is "designed only for those rare cases in which task completion is never relied upon", the discard-oldest policy is "rarely acceptable", and "in nearly all cases, you should also cancel the task to cause an exception in any component waiting for its completion, and/or log the failure" [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). That is what a custom handler is for: [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)'s `SheddingPolicy` counts every dropped task and cancels a dropped `Future`, so its waiter gets a `CancellationException` instead of waiting forever, and it never runs the task on the caller [Lab: SheddingPolicyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/SheddingPolicyTest.java).

How to choose: start from what the caller can do. A request thread can fail fast but must not do slow work, so Abort (mapped to a retryable answer) or a counting shed. A batch producer can wait, so caller-runs or, better, a semaphore before `execute` ([Q13.10](#q13-10)). Nobody should choose a policy that loses work without counting it. Spring changes none of this: `ThreadPoolTaskExecutor` defaults to `AbortPolicy` too and rethrows the rejection as `TaskRejectedException`, a subclass of `RejectedExecutionException` [Src: spring-core 7.0.10, TaskRejectedException](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/TaskRejectedException.java).

**Follow-ups an interviewer will ask.**
- *Why not a handler that calls `getQueue().put(task)`, so that `execute` simply waits for space?* Because it writes into the queue behind `execute`'s back, skipping the re-check, and the handler is also called on shutdown: in the lab such a handler on a terminated pool returns normally and leaves the task in the queue of a pool with zero threads, where it never runs [Lab: BlockingHandlerTrapTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/BlockingHandlerTrapTest.java). If producers should wait, they wait before `execute`, on a semaphore ([Q13.10](#q13-10)).
- *`DiscardOldestPolicy` drops "the oldest" task: is that always the one that waited longest?* Only in a FIFO queue. It polls the head, "the next task that the executor would otherwise execute", so with a `PriorityBlockingQueue` it drops the highest-priority task; and its retry is a full `execute`, which can be rejected again when other producers refill the queue [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java).
- *What does the default policy cost a caller who was not expecting it?* `RejectedExecutionException` is unchecked and no signature announces it, so the first saturation of a newly bounded pool surfaces as generic errors (HTTP 500) wherever `execute` was called ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). Catch it at the boundary that can decide, and count it per pool.

**Trap to avoid.** "`CallerRunsPolicy` never loses work, so it is the safe choice." After `shutdown` it discards the task without running it or throwing [Lab: RejectionPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/RejectionPoliciesTest.java), and while the pool runs it moves the pool's slowness onto whatever thread submitted, which on request threads is an outage ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure) Production scenario).

</details>

<a id="q13-10"></a>
### Q13.10 · Concept · Back-pressure vs rate limiting vs load shedding: bounded queues, `CallerRunsPolicy` and semaphores in front of a pool
<!-- ledger: data-storage-md-01-09, data-storage-md-01-16 -->

An ingest job reads records from a large file much faster than its worker pool can write them to the database, and its memory grows until the job fails. The interviewer asks: "What is back-pressure, how do you implement it inside one JVM in front of a thread pool, and how is it different from rate limiting and from load shedding?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Back-pressure makes the producer slow down to the consumer's actual pace: when the consumer is full, the producer waits (on a full bounded queue's `put`, on a semaphore's `acquire`) or does the work itself (`CallerRunsPolicy`), so nothing is lost and nothing piles up. Rate limiting admits work at a fixed budget, whatever the consumer is doing. Load shedding refuses work early and cheaply once the system is saturated, so that the accepted work still finishes in time. In front of a pool, one `Semaphore` gives both of the first and the last: `acquire` is back-pressure, `tryAcquire(timeout)` is back-pressure up to a deadline and then shedding.

**Full explanation.** The ingest job fails because nothing pushes back: the pool's queue is unbounded, so the reader's `execute` always succeeds, and the backlog, each task holding its record, grows at the difference between the read rate and the write rate. In the lab, a fixed pool of two blocked threads accepts 10,000 further tasks without an exception and holds all of them in its queue [Lab: UnboundedQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/UnboundedQueueTest.java). A bigger queue only delays the failure; the fix is to make the reader wait.

The three answers to "work arrives faster than we can do it" differ in who waits and what is lost ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)):

| | Back-pressure | Rate limiting | Load shedding |
|---|---|---|---|
| Reacts to | the consumer's actual pace | a fixed budget (per second, per client) | saturation now |
| Who waits | the producer | the client, once over budget | nobody: the work is refused |
| What is lost | nothing | requests over the budget, even when the consumer is idle | the refused work, by design |
| Needs | a producer that can wait (a batch reader, a message consumer that stops fetching) | an admission point at the edge | a cheap, explicit refusal the client can retry (`503` with `Retry-After`) |
| In one JVM | `Semaphore.acquire`, a full `BlockingQueue.put`, `CallerRunsPolicy` | a limiter in front of the work ([42](42-resilience-patterns.md)) | `tryAcquire(timeout)` that gives up, `AbortPolicy`, a counting shed policy |

Inside one JVM the semaphore goes *before* `execute`. `Semaphore.acquire` blocks "until one is available, or the thread is interrupted", the timed `tryAcquire` waits at most the given time, and the permit may be released by the pool thread when the task ends, because "there is no requirement that a thread that releases a permit must have acquired that permit by calling `acquire`" [Doc: Java 25 API, Semaphore](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/Semaphore.html) ([12 §11](12-concurrency-locks-atomics-collections.md#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger) for the mechanism). [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)'s `BoundedSubmitter` is this design, and the lab checks each property: a producer that finds no permit waits instead of failing; `trySubmit` gives up after its bound and the task never runs; a permit comes back when the task throws and when the executor refuses the task; and with the number of permits equal to the queue capacity, concurrent producers never see a rejection [Lab: BoundedSubmitterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/BoundedSubmitterTest.java). The permit count is the queue capacity, not threads plus capacity, because a worker gives its permit back before it is free to take the next task, so for a moment every permitted task may sit in the queue.

`CallerRunsPolicy` is back-pressure too, of a cruder kind: the producer runs one task itself and cannot submit others meanwhile, which the Javadoc calls "a simple feedback control mechanism that will slow down the rate that new tasks are submitted" [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html). It suits the file reader here, and it is an incident on request threads ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure) Production scenario).

The same bound shapes the classic pipeline question, one reader thread and N uploader threads sending chunks of a file: a hand-off of N + k permits (or a bounded `BlockingQueue` the uploaders take from) keeps at most N + k chunks in memory and makes the reader wait when uploads slow down; failed uploads are retried after a delay on a scheduler ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)) rather than by sleeping in an uploader; and completed chunks are recorded durably, so a restart resumes. [Ex13.3](#ex13-3) builds and tests it. Across services, back-pressure needs a protocol (consumer lag on a broker, `429` and `503` with `Retry-After`), which is [40](40-distributed-systems-fundamentals.md)'s, and reactive streams make the demand explicit with `request(n)` ([19](19-spring-reactive-webflux.md)).

**Follow-ups an interviewer will ask.**
- *Where does such a semaphore usually go wrong?* A permit that a failure path never returns: after enough failures every producer waits forever, which is [Q12.29](12-concurrency-locks-atomics-collections.md#q12-29)'s incident. Release in `finally` around the task, and release at once when `execute` throws, as `BoundedSubmitter` does [Lab: BoundedSubmitterTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/BoundedSubmitterTest.java).
- *Can an HTTP request handler apply back-pressure?* Only briefly. The user cannot be made to wait for minutes, so a request path waits a short bound (`tryAcquire` with a timeout below the request's deadline) and then sheds with a retryable answer; real back-pressure lives where waiting is cheap, in a broker or a batch reader.
- *Is a rate limiter in front of the pool enough?* It protects the pool from a known budget, but it does not react when the consumer slows down: at a fixed 200 admissions per second and a database that drops to 50 writes per second, the backlog grows again. Use the limiter for fairness between clients at the edge ([42](42-resilience-patterns.md)) and a bound like the semaphore for the consumer's pace.

**Trap to avoid.** "A big queue is back-pressure." A queue absorbs the difference between the two rates; it never tells the producer to slow down, and an unbounded one never refuses anything [Lab: UnboundedQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/UnboundedQueueTest.java). Back-pressure is the moment the producer has to wait.

</details>

<a id="q13-11"></a>
### Q13.11 · Production scenario · Thousands of threads appear and CPU spikes after a feature launch: a thread per task and a cached thread pool
<!-- ledger: honeywell-optum-md-01-76 -->

*As the interviewer frames it:* "We launched live price comparison: every product-page request now calls three partner APIs. During the first evening peak the JVM's thread count went from about 300 to over 9,000 on each pod, CPU jumped to 90%, latency exploded, and two pods died with `OutOfMemoryError: unable to create native thread`. The partner calls go through `Executors.newCachedThreadPool()`, and one older code path still does `new Thread(() -> callPartner(...)).start()`. The partners' latency went from 150 ms to about 3 s that evening. Walk me through what happened, how you prove it, and what you change."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Both code paths start a thread for every call that finds no idle thread, so the number of threads is the call rate times the call's duration. When the partners slowed down twentyfold, so did the thread count, until creating and scheduling thousands of threads ate the CPU and the operating system refused to create more. Prove it with the thread count against partner latency, a thread dump grouped by pool name, and the OOM message; fix it with a bounded pool per partner sized from its quota, a bounded queue, a counted shedding policy, and a timeout on the call itself.

**Full explanation.** *What the symptoms say.* Thousands of threads, high CPU and an `unable to create native thread` error together point at thread creation without a bound, not at a CPU-bound bug: a hot loop raises CPU without adding threads, and that particular `OutOfMemoryError` means the JVM could not start one more thread, not that the heap was full ([10 §9](10-jvm-performance-and-troubleshooting.md#9-outofmemoryerror-kinds-and-what-each-one-means), [Q10.23](10-jvm-performance-and-troubleshooting.md#q10-23)). The coincidence with the partners' latency is the second clue.

*Hypotheses, ranked.*
1. **Threads that follow the downstream latency.** `newCachedThreadPool` is a `ThreadPoolExecutor` with core 0, maximum `Integer.MAX_VALUE` and a `SynchronousQueue` [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java): its `offer` succeeds only when an idle worker is waiting, so every call that arrives while the others are still waiting starts a new thread ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)). It "will reuse previously constructed threads when they are available", which is the case for short calls and not for slow ones. `new Thread(...).start()` per call is the same without even the reuse, and so is `Executors.newThreadPerTaskExecutor` with a platform-thread factory, whose Javadoc says "the number of threads created by the Executor is unbounded" [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java). By Little's Law the threads in flight equal the call rate times the call time ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)): at, say, 800 page requests per second per pod and three calls each, 2,400 calls per second at 150 ms keep 360 threads busy, and at 3 s they keep 7,200. Each thread reserves a native stack (1024 KB by default on Linux/x64) [Doc: java man page](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html), which is why native memory and the process's thread limit run out before the heap does ([10 §10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)). The CPU goes to starting threads and to the scheduler: when replies arrive, thousands of runnable threads take turns on a few cores, which adds switching and no parallelism ([11 §1](11-concurrency-threads-and-jmm.md#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law), "Oversubscription").
2. **A CPU-bound bug that shipped with the feature** (an expensive comparison per partner response, a regular expression with backtracking). It would show a few hot threads, not thousands of waiting ones.
3. **Garbage-collection pressure** from the extra objects each request now holds. It would show in the GC log as frequent or long collections, and it would not explain the thread count.

*The evidence that decides.*
- **The JVM's live thread count** (`ThreadMXBean.getThreadCount()`, or the metric your agent exports from it) tracking the partners' latency curve minute by minute, while the request rate rises only modestly.
- **Thread dumps grouped by pool, state and first frame** ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)): thousands of threads of one pool in the same socket read under the partner client, plus a crowd of unnamed `Thread-N` threads from the raw `new Thread` path. Named threads make this one line instead of thousands: in the lab, 200 blocked calls on the cached pool are 200 threads (pool size and largest pool size 200, queue empty), and grouping the dump with §12's `ThreadsByPool` gives a single entry, `partner-calls · TIMED_WAITING · java.util.concurrent.CountDownLatch.await`, counted 200 times [Lab: Q13OutputsTest.q13_11_cachedPoolGrowsWithTheBlockedCalls](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java).
- **Per-thread CPU** (`top -H` matched to the dump, [Q10.29](10-jvm-performance-and-troubleshooting.md#q10-29)): the CPU spread thinly over many threads rules out hypothesis 2, which would show a few threads near 100%.
- **The OOM line and native memory**: `unable to create native thread` in the logs, and Native Memory Tracking's `Thread` category growing with the thread count ([10 §10](10-jvm-performance-and-troubleshooting.md#10-containers-and-native-memory-oomkilled-vs-java-oom-and-native-memory-tracking)).
- **The partners' latency histogram** from the client's own metrics or traces, rising before the thread count does.

*Fix.* Bound the concurrency to each partner where it belongs, at the partner's capacity:
- One `ThreadPoolExecutor` per partner, core = max = the partner's concurrency quota, a bounded queue sized from the latency budget, named threads, and a policy that counts and cancels what it sheds ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). In the lab, `partnerCallsAfter(20, 50, shed)` given the same 200 blocked calls stays at 20 threads (largest pool size 20), queues 50 and sheds the other 130, each counted [Lab: Q13OutputsTest.q13_11_boundedPoolHoldsItsSizeAndSheds](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java).
- A timeout on the partner call itself (connect and read timeouts on the HTTP client), because only a timeout on the call returns the thread; a timeout at the caller leaves the call running ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)).
- A fallback for the page when a partner's call is shed or times out (show the comparison without that partner), so shedding degrades the page instead of failing it ([42](42-resilience-patterns.md)).
- Delete the raw `new Thread` path; it bypasses every bound.

*Prevention and monitoring.* Treat `new Thread`, `newCachedThreadPool` and platform thread-per-task executors in request paths as review findings; alert on the live thread count and on rejections per pool; load-test new features with the downstream slowed to its timeout, which is the condition that turns a cached pool into thousands of threads.

**Code.**

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m13/outputs/Q13_11.java
    // Before: "a cached pool reuses idle threads, so it is cheap".
    public static ExecutorService partnerCallsBefore() {
        return Executors.newCachedThreadPool(
                Thread.ofPlatform().name("partner-calls-", 1).factory());
    }

    // After: at most maxConcurrentCalls threads (the partner's concurrency quota), a queue sized from the latency
    // budget, and every call beyond both shed by a policy that counts it and cancels its Future (M13 §4).
    public static ThreadPoolExecutor partnerCallsAfter(int maxConcurrentCalls, int queueCapacity, SheddingPolicy shed) {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                maxConcurrentCalls,
                maxConcurrentCalls,
                30,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().name("partner-calls-", 1).factory(),
                shed);
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }
```

**Follow-ups an interviewer will ask.**
- *A cached pool reuses threads. Why did it not reuse them here?* It reuses only idle threads. With 3-second calls no thread is idle when the next call arrives, so the `SynchronousQueue` refuses the hand-off and `execute` starts a thread up to a maximum of `Integer.MAX_VALUE`; in the lab, once five blocked tasks are idle again, seven new ones reuse the five and start only two more [Lab: GrowthOrderTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s03/GrowthOrderTest.java). Reuse depends on the tasks being short, which is exactly what a slow downstream takes away.
- *Would virtual threads have prevented this?* They remove the native-thread exhaustion, because a blocked virtual thread does not hold a platform thread, but 7,200 concurrent calls would still have reached partners that were already failing. The bound moves to a semaphore per partner: JEP 444 says not to pool virtual threads to limit concurrency but to "use constructs specifically designed for that purpose, such as semaphores" [Doc: JEP 444](https://openjdk.org/jeps/444) ([14](14-concurrency-virtual-threads.md)).
- *With a quota of 20 concurrent calls at 3 s each, most calls are shed. Is that not worse?* It is the honest capacity: 20 calls in flight at 3 s complete about 7 calls per second, whatever the thread count, and every thread beyond the quota only waits, holds memory and adds load to a partner that is already slow. Shedding fast with a fallback keeps the rest of the page and the rest of the service alive; reducing the timeout and adding a circuit breaker ([42](42-resilience-patterns.md)) is the next step.

**Trap to avoid.** "Raise the container's thread limit or the pod's memory." That moves the cliff to a higher thread count and lets the pod spend even more CPU on threads that only wait; the number of threads has to follow the downstream's capacity, not its latency.

</details>

<a id="q13-12"></a>
### Q13.12 · Trade-off · Sizing a pool for CPU-bound and for I/O-bound work: the formula, Little's Law, and why the downstream limit usually wins
<!-- ledger: data-storage-md-01-03, architect-md-09-02 -->

"How many threads should a pool have? Give me a number for a pool that renders charts, which is pure computation, and for one that calls a partner API that answers in about 200 ms, on an 8-core machine. Then tell me what usually decides the number in practice, and what you lose by choosing too many or too few."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** For CPU-bound work, about one thread per available processor, so 8, or slightly fewer if the service needs CPU for other things. For I/O-bound work, threads ≈ cores × target utilization × (1 + wait ÷ compute), which follows from Little's Law; with 2 ms of compute per 200 ms call that is 8 × 1.0 × 101 = 808. In practice the downstream limit (the partner's concurrency quota, the connection pool) is far lower and decides: the useful size is the smaller of the two. Too many threads wait on the downstream and overload it; too few leave throughput on the table. Either way the number is a starting point that a load test confirms.

**Full explanation.** *The CPU-bound case.* A task that never waits uses a core for its whole life, so threads beyond the cores the JVM may use add switching and no parallelism ([11 §1](11-concurrency-threads-and-jmm.md#1-processes-and-threads-concurrency-vs-parallelism-and-amdahls-law)). The number to read is `Runtime.availableProcessors()`, which reflects container limits and `-XX:ActiveProcessorCount` rather than the host's cores ([Q10.28](10-jvm-performance-and-troubleshooting.md#q10-28)); in the lab, `PoolSizing.forCpuBound()` returns exactly that count, and child JVMs started with `-XX:ActiveProcessorCount=2` and `=16` report 2 and 16 [Lab: PoolSizingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolSizingTest.java) [Lab: ProcessorCountTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/ProcessorCountTest.java).

*The I/O-bound case, rebuilt from Little's Law.* Little's Law says the average number of items in a stable system is the arrival rate times the time each one spends inside, L = λ·W. A task needs *C* of CPU and waits *W*; *N* cores at utilization *U* complete λ = *N*·*U* ÷ *C* tasks per second; each task holds a thread for *C* + *W*; so the threads busy at that rate are *N*·*U*·(*C* + *W*) ÷ *C* = *N*·*U*·(1 + *W* ÷ *C*). With *W* = 0 it gives back the CPU-bound answer, and it shows that the ratio of waiting to computing, not the latency alone, decides how many threads share a core. The lab implements both the formula and L = λ·W and checks that they agree on worked rows [Lab: PoolSizingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolSizingTest.java):

| Cores | Utilization | Wait | Compute | Threads | Note |
|---|---|---|---|---|---|
| 8 | 1.0 | 0 ms | 10 ms | 8 | pure computation |
| 8 | 1.0 | 90 ms | 10 ms | 80 | a remote call that waits 9× as long as it computes |
| 8 | 0.5 | 90 ms | 10 ms | 40 | the same, leaving half the CPU to the rest of the service |

*The downstream limit.* The formula answers "how many threads keep the CPU busy?", but an I/O-bound pool's threads wait on something with its own capacity. Little's Law applies there too: a partner that accepts 50 concurrent calls of 200 ms completes at most 50 ÷ 0.2 s = 250 calls per second, however many threads call it, and threads beyond 50 wait for a permit or a connection instead of for a reply ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)). The lab's `capToDownstream` is `min(computed, limit)` [Lab: PoolSizingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolSizingTest.java). This is also why every pool problem is a Little's Law problem: the threads a dependency holds are its call rate times its latency, so 20 calls per second need 2 threads at 100 ms and 200 at 10 s [Lab: SlowDownstreamTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/SlowDownstreamTest.java), and a rise in latency, not in traffic, is what usually exhausts a pool ([Q13.28](#q13-28), [54](54-architect-production-scenarios.md)).

*The trade-off.*
- **A larger pool** absorbs latency spikes and keeps throughput up while the downstream has headroom. It costs native memory per thread, sends more concurrent load to a downstream exactly when it is slow, and moves the queueing into the connection pool, where acquisition timeouts fire. It wins when the dependency is elastic and the latency budget is tight.
- **A smaller pool** protects the downstream, makes saturation visible early (queue growth, rejections), and keeps the process's footprint predictable. It costs throughput and adds queue wait under bursts. It wins when the dependency is shared, fragile or quota-bound, which is most of the time.
- **Either way, measure.** *W* comes from traces, *C* from a profiler or `ThreadMXBean.getCurrentThreadCpuTime()`, which "returns the total CPU time for the current thread in nanoseconds" [Doc: Java 25 API, ThreadMXBean](https://docs.oracle.com/en/java/javase/25/docs/api/java.management/java/lang/management/ThreadMXBean.html#getCurrentThreadCpuTime()); then a load test at the expected peak, watching active threads against the maximum and the queue wait ([Q13.13](#q13-13)).

This thread-pool formula has nothing to do with sizing a database connection pool: that number comes from what the database can execute concurrently and is usually small, and it caps the thread pool in front of it, not the other way round ([22](22-jdbc-and-connection-pooling.md)).

**Follow-ups an interviewer will ask.**
- *Where does the rule of thumb "2 × cores for I/O" come from?* It is the formula with *W* ÷ *C* = 1, a task that waits as long as it computes. Real remote calls usually wait much longer than they compute, so the rule undersizes them, while the downstream limit usually caps the result anyway; derive the number instead of quoting the rule.
- *The service moved to containers with 2 CPUs and every pool shrank. Why?* Pools computed from `availableProcessors()` at start-up shrink with the container's CPU limit; I/O pools should be sized from the work and the downstream quota, not from the cores ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure) Production scenario).
- *Do virtual threads make this question obsolete?* For the thread count of blocking work, yes; for the downstream limit, no. A semaphore per dependency then carries the number this answer computes ([14](14-concurrency-virtual-threads.md)).

**Trap to avoid.** Giving one number for both pools, "one per core" for blocking calls or "200 to be safe" for computation. The first leaves the CPU idle while every thread waits on a socket; the second makes 200 runnable threads take turns on 8 cores. And never "unbounded": a pool without a limit has no answer to a slow downstream ([Q13.11](#q13-11)).

</details>

<a id="q13-13"></a>
### Q13.13 · Design · One pool or several: separating workloads, naming threads, bounding each pool and the metrics every pool needs
<!-- ledger: microservices-pdf-02-01 -->

"Our order service does four kinds of background work, all through one `Executors.newFixedThreadPool(64)`: calls to a payment provider during checkout, catalog lookups, PDF invoice rendering, and fire-and-forget confirmation e-mails. Last month the payment provider slowed down and catalog pages timed out too. Design the executors: how many pools, how each is sized and bounded, how you name them, and what you monitor."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** One pool per workload that has its own dependency or its own latency budget, here four: payments, catalog, rendering, e-mail. That is the bulkhead pattern: a slow payment provider can then fill only the payment pool. Each pool is a `ThreadPoolExecutor` built by hand: sized by its own rule (the provider's quota for I/O pools, the processor count for rendering), with a bounded queue, a rejection policy chosen for its caller, and threads named after the pool. Every pool exports active threads against the maximum, queue size, queue wait, completion rate and rejections. The cost is idle capacity, so separate by dependency, not by endpoint.

**Full explanation.** *Why one shared pool failed.* With one pool, the slowest dependency decides how fast everything goes: when payment calls slow down they hold more and more of the 64 threads, and catalog lookups, which never touch the provider, wait in the same queue. In the lab, a shared 2-thread pool whose threads are inside slow calls holds a fast task in its queue, not started, until the slow calls return; with one pool per dependency, a saturated "partner" pool (both threads busy, queue full, the next call rejected) does not stop a "catalog" pool from completing 100 tasks, in 20 of 20 repetitions [Lab: PoolIsolationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolIsolationTest.java). The bulkhead pattern across a service, with semaphore and pool variants, is [42](42-resilience-patterns.md)'s; this is its in-process form.

*The design.* Each row applies one earlier rule: the size from [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure), the queue and the policy from [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive) and [§4](#4-rejection-policies-unbounded-queues-and-back-pressure).

| Pool (thread prefix) | Kind of work | Size from | Queue | When full | Why |
|---|---|---|---|---|---|
| `payments-` | blocking calls on the checkout path | the provider's concurrency quota, capped below the formula | small, from the checkout latency budget | `AbortPolicy`, mapped to "payment pending, retry" | the caller is a user request: fail fast, never wait minutes |
| `catalog-` | blocking calls to the catalog service | the formula, capped at the catalog's limit | small | shed and count, serve the cached page | isolated from the provider's latency |
| `render-` | CPU-bound PDF rendering | `availableProcessors()`, or fewer to leave CPU for requests | larger: invoices can wait | `CallerRunsPolicy` only if the producer is a batch job; otherwise abort | more threads than cores add only switching |
| `mail-` | fire-and-forget e-mails | the mail server's limit | bounded | shed and count, or better a durable outbox | in-memory work is lost on restart anyway |

Three rules hold for every pool. **Bounded**: core, maximum and queue all finite, or the pool turns a slow dependency into a backlog or a thread explosion ([Q13.08](#q13-08), [Q13.11](#q13-11)). **Named**: a thread factory such as `Thread.ofPlatform().name("payments-", 1).factory()`, so a dump says which workload is stuck; in the lab each pool's threads carry its name, `partner-1`, `partner-2` [Lab: PoolIsolationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolIsolationTest.java), and §12 groups a dump by that prefix, state and first frame, so fifty stuck threads of one pool read as one line [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java). **Never waiting on itself**: a task must not block on a sub-task submitted to its own pool, because as many such tasks as threads deadlock the pool ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)); if invoice rendering needs catalog data, the render task gets it from the catalog pool, or composes without blocking.

*What every pool exports.* Active threads against the maximum (saturation), queue size and remaining capacity (backlog), queue wait from submission to start (the latency users feel, which Little's Law predicts as backlog ÷ throughput), completed tasks as a rate (throughput) and rejections (overload made visible). Micrometer's `ExecutorServiceMetrics` registers `executor.active`, `executor.queued`, `executor.queue.remaining`, `executor.pool.size`, `executor.pool.core`, `executor.pool.max` and `executor.completed`, tagged with the pool's name, and the `ExecutorService` it returns from `monitor(...)` records `executor.idle`, the queue wait; it registers no rejection counter, so the policy counts rejections itself [Src: Micrometer 1.17.2, ExecutorServiceMetrics](https://github.com/micrometer-metrics/micrometer/blob/v1.17.2/micrometer-core/src/main/java/io/micrometer/core/instrument/binder/jvm/ExecutorServiceMetrics.java) [Src: Micrometer 1.17.2, TimedRunnable](https://github.com/micrometer-metrics/micrometer/blob/v1.17.2/micrometer-core/src/main/java/io/micrometer/core/instrument/internal/TimedRunnable.java). Alerts go on trends: active at the maximum for minutes, queue wait above the budget, any rejection in a pool that should never reject ([44](44-observability-logging-metrics-slos.md) for naming, dashboards and SLOs).

*The cost.* Threads in one pool cannot help another, so the four pools together hold more idle threads than one pool at the same average load, and each pool's numbers must be maintained. That is the price of isolation: separate where a workload has its own dependency or latency budget, and keep together what shares both.

**Follow-ups an interviewer will ask.**
- *Why not a semaphore per dependency instead of a pool per dependency?* A semaphore bounds concurrent calls without extra threads or a hand-off, so the caller's own thread makes the call; it fits when the caller may block (and with virtual threads, where threads are cheap, it is the natural bulkhead, [14](14-concurrency-virtual-threads.md)). A pool adds a queue, its own threads and the ability to time out the caller while the call continues. [42](42-resilience-patterns.md) compares the two bulkheads.
- *How many pools is too many?* When pools appear per endpoint or per feature rather than per dependency or latency class, idle threads add up and nobody can size them. A small number of pools with clear owners, plus the shared pools the frameworks bring (the servlet container's request threads, Boot's `applicationTaskExecutor`, [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)), is the usual shape.
- *Who creates and stops them?* One owner per pool, a component with a lifecycle (a Spring bean whose destroy method shuts the pool down with a bound), and components that use a pool receive it as an `Executor` so they cannot shut down a pool they share ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future), [Q13.01](#q13-01)).

**Trap to avoid.** "One big pool is more efficient." It has better average utilization only while every dependency is healthy; the day one slows down, it holds every thread and takes the unrelated work with it, which is the incident in this question.

</details>

<a id="q13-14"></a>
### Q13.14 · Difference · `scheduleAtFixedRate` vs `scheduleWithFixedDelay` vs `Timer`: overruns, exceptions and why `Timer` is legacy

A job refreshes an exchange-rate cache every minute; another closes the books at the end of each hour; legacy code schedules both with `java.util.Timer`. Explain how `scheduleAtFixedRate` and `scheduleWithFixedDelay` differ when a run takes longer than its period, what happens when a run throws, and why `Timer` should be replaced.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Fixed rate plans each run from the previous *planned* time plus the period, so after an overrun the missed runs execute late and back to back until the schedule is back on its grid. Fixed delay plans each run from the *end* of the previous one plus the delay, so an overrun pushes every later run back and nothing bursts. Neither ever runs two copies of the same task at once. With both, a run that throws ends the schedule silently; the exception sits in the `ScheduledFuture`. `Timer` runs all its tasks on one thread, follows the wall clock, and one uncaught exception kills that thread with every task on it, after which `schedule` throws `IllegalStateException`. A one-thread `ScheduledThreadPoolExecutor` is the replacement.

**Full explanation.** In a `ScheduledThreadPoolExecutor` a periodic task is put back in the queue only after its run returns, with its next time computed by `setNextRunTime()`: `time += period` for fixed rate, the current `System.nanoTime()` plus the delay for fixed delay [Src: JDK 25, java.util.concurrent.ScheduledThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledThreadPoolExecutor.java). Everything in the first two columns follows from that, and the lab asserts it by reading each run's planned instant on the `nanoTime` clock, never durations [Lab: FixedRateVsFixedDelayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/FixedRateVsFixedDelayTest.java) [Lab: PeriodicFailureTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/PeriodicFailureTest.java) [Lab: TimerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/TimerTest.java):

| | `scheduleAtFixedRate` | `scheduleWithFixedDelay` | `Timer` |
|---|---|---|---|
| Next run planned from | the previous planned time + period | the end of the previous run + delay | fixed rate: the first planned time; fixed delay: the previous run's start |
| After an overrun | missed runs start late, one after another, until back on the grid | every later run moves back; no burst | fixed rate catches up "in rapid succession" too |
| Two runs of one task at once | never, even with idle threads in the pool | never | never: one thread for everything |
| A run that throws | later runs suppressed; `get()` throws `ExecutionException`; nothing logged | same | the timer's thread ends, every queued task is dropped, later `schedule` throws `IllegalStateException` |
| Clock | `System.nanoTime()` | `System.nanoTime()` | the wall clock (`System.currentTimeMillis()`) |
| Threads | the pool's core threads | the pool's core threads | one per `Timer`, shared by all its tasks |

The `Timer` column is from its source: one background thread runs the timer's tasks "sequentially", a slow task "hogs" it, and later tasks "bunch up"; in fixed-rate mode "two or more executions will occur in rapid succession to 'catch up'"; its thread's loop catches only `InterruptedException`, so any other exception ends the thread and cancels the timer [Src: JDK 25, java.util.Timer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Timer.java). In the lab, the timer's thread ends after one task throws, a task queued an hour ahead never runs, and the next `schedule` throws with the message "Timer already cancelled."; a one-thread `ScheduledThreadPoolExecutor` given the same failing task keeps its thread and runs the next task [Lab: TimerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/TimerTest.java). The `ScheduledThreadPoolExecutor` Javadoc presents itself as "preferable to `java.util.Timer` when multiple worker threads are needed" [Src: JDK 25, java.util.concurrent.ScheduledThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledThreadPoolExecutor.java), and even with one thread it survives a failing task and ignores wall-clock steps, which is why it replaces `Timer` everywhere ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)).

Choosing between the two modes for the jobs in the question: the cache refresh needs only the next refresh, so fixed delay, which never answers a stall with a burst of identical refreshes. The hourly close is "sensitive to absolute time", the case `Timer`'s own Javadoc gives for fixed rate [Src: JDK 25, java.util.Timer](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/Timer.java), but a fixed rate of one hour counts hours from the first run's planned time on the `nanoTime` clock, not from the top of the hour on the calendar; a job tied to the calendar wants a cron-style trigger (Spring's `@Scheduled(cron = …)`, [Q13.26](#q13-26)) or a one-shot task that computes the delay to the next hour each time. Whichever mode, wrap the body so it cannot throw: §6's `GuardedTask` reports the failure and the schedule keeps running [Lab: PeriodicFailureTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/PeriodicFailureTest.java). The silent stop is [Q06.13](06-java-exceptions-strings-io.md#q06-13)'s incident.

**Follow-ups an interviewer will ask.**
- *If a fixed-rate run takes longer than its period, does the pool start a second copy on an idle thread?* No. The task object is re-queued only after its run returns, so runs of one task are serial; in the lab a task that always takes twice its period, on a pool of 4 threads with 3 idle, never has two runs in flight [Lab: FixedRateVsFixedDelayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/FixedRateVsFixedDelayTest.java). Overlap happens across processes: two pods running the same schedule, which is [21](21-spring-boot-actuator-and-operations.md)'s and [Q13.26](#q13-26)'s problem.
- *Does Spring's `@Scheduled` stop after an exception, like the JDK?* No: its default error handler for repeating tasks logs the exception and lets the schedule go on [Src: spring-context 7.0.10, TaskUtils](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/support/TaskUtils.java). Code moved from `@Scheduled` to a bare `ScheduledExecutorService` therefore loses that safety unless the body catches.
- *How do you notice a fixed-rate job falling behind?* Read the task's own delay at the start of each run: a negative `getDelay()` means the run started after its planned time, which is how the lab measures lateness ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)); export it as a "schedule lag" metric per job.

**Trap to avoid.** "Fixed rate skips the runs it missed" or "fixed rate runs overlap". It does neither: the missed runs all execute, late and one after another, which after a long pause means a burst of identical work against whatever the job calls.

</details>

<a id="q13-15"></a>
### Q13.15 · Concept · Inside `ScheduledThreadPoolExecutor`: the delayed work queue, a fixed pool size, cancelled tasks that stay queued, and shutdown policies

"`ScheduledThreadPoolExecutor` extends `ThreadPoolExecutor`. What does it change inside? Cover how it waits for the next due task, how big the pool can get, what happens to a cancelled task, and what `shutdown()` does to delayed and periodic tasks."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It keeps every task in its own unbounded `DelayedWorkQueue`, a binary heap ordered by due time, where one "leader" thread sleeps only until the head is due. Because that queue is unbounded, the pool is fixed at its core size, and `setMaximumPoolSize` is accepted and ignored. `execute` and `submit` are schedules with a delay of zero, and a periodic task is the same task object re-queued after each run. A cancelled task stays in the queue until its delay elapses unless `setRemoveOnCancelPolicy(true)` is set or `purge()` is called. At `shutdown()`, periodic tasks are cancelled and pending one-shot tasks still run by default, so termination waits for the last one.

**Full explanation.** The class changes four things in its parent, each asserted in the lab [Lab: ScheduledPoolInsideTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ScheduledPoolInsideTest.java) [Lab: ShutdownPoliciesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ShutdownPoliciesTest.java) [Src: JDK 25, java.util.concurrent.ScheduledThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ScheduledThreadPoolExecutor.java):

1. **The queue.** `DelayedWorkQueue` is "a variant of unbounded DelayQueue" ([12 §10](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer)): a binary heap of `ScheduledFutureTask`s ordered by their `time` (a `System.nanoTime()` instant), ties broken by a sequence number, so that "tasks scheduled for exactly the same execution time are enabled in first-in-first-out (FIFO) order of submission". Each task records its heap index, which makes removing a cancelled task O(log n). Threads wait with a Leader-Follower scheme: the leader waits only until the head is due, the others wait without a timeout until signalled, and a new task that becomes the head clears the leader and signals one waiting thread, which then times its wait to the new head. In the lab, with the only thread busy, tasks scheduled at 30, 10 and 20 ms run in the order 10, 20, 30 once they are all due. The promise is only a lower bound: delayed tasks "execute no sooner than they are enabled, but without any real-time guarantees about when, after they are enabled, they will commence", which is what a busy pool turns into lateness.
2. **A fixed size.** Every constructor passes `Integer.MAX_VALUE` as the maximum and an unbounded queue, so by [Q13.06](#q13-06)'s rule the pool never grows past core; the Javadoc says "adjustments to `maximumPoolSize` have no useful effect". In the lab, `setMaximumPoolSize(4)` is accepted and read back, and with one core thread and three due tasks the pool still has one thread and two tasks waiting. A core size of 0 or `allowCoreThreadTimeOut` "may leave the pool without threads to handle tasks once they become eligible to run", so neither suits a scheduler.
3. **Everything is a scheduled task.** `execute` and `submit` go through `schedule` with a delay of zero, so `submit(callable)` returns a `RunnableScheduledFuture` that passed through the same delayed queue. A periodic task runs through `FutureTask.runAndReset()` and is put back after each normal run; a run that throws makes `runAndReset` return `false`, so the task is not re-queued and its future holds the exception ([Q13.14](#q13-14)). The protected `decorateTask` hooks let a subclass wrap each task as it is scheduled.
4. **Cancellation and shutdown policies.** "By default, such a cancelled task is not automatically removed from the work queue until its delay elapses", which "may also cause unbounded retention of cancelled tasks"; in the lab 1,000 tasks scheduled an hour ahead and cancelled leave 1,000 entries, `purge()` removes them, and with `setRemoveOnCancelPolicy(true)` the next 1,000 cancellations leave the queue empty at once. What stays queued is the task object, not what it captured: in the lab the request a cancelled timeout referred to is garbage-collected while its task is still queued [Lab: CancelledTimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/CancelledTimeoutsTest.java). At `shutdown()` two flags decide: `continueExistingPeriodicTasksAfterShutdown` (default `false`, so periodic tasks are cancelled) and `executeExistingDelayedTasksAfterShutdown` (default `true`, so one-shot tasks still run when due, and the pool terminates after the last one). In the lab, by default a periodic task is cancelled by `shutdown()` while a task due in 50 ms still returns its value; with delayed tasks turned off, a task due in an hour is cancelled and the pool terminates at once; with periodic tasks kept, a heartbeat runs on until `shutdownNow()`.

What it does not change is the worker machinery: workers, keep-alive and the hook methods are [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)'s, and the rejection policy defaults to `AbortPolicy`, which a scheduler with an unbounded queue calls only for tasks scheduled after shutdown ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). [§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)'s `Schedulers.create` builds a scheduler with the settings a timeout scheduler needs, named threads, remove-on-cancel and no delayed tasks after shutdown [Lab: CancelledTimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/CancelledTimeoutsTest.java).

**Follow-ups an interviewer will ask.**
- *Jobs on a scheduler of 2 threads start late when a report job runs long. Raise the maximum?* The maximum has no effect here. Raise the core size, or, better, keep the scheduler for triggering and hand slow work to a pool of its own, so that a long report cannot delay a heartbeat ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer), [Q13.13](#q13-13)).
- *A "pending timeouts" gauge reads `getQueue().size()` and shows millions. Is something leaking?* Probably cancelled timeouts waiting out their delay: the queue counts them until their time comes, so the gauge reads the message rate times the timeout, not the live timeouts. `setRemoveOnCancelPolicy(true)` brings it back to about one entry per live timeout; [§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)'s Production scenario is that incident with a heap dump.
- *What did Java 25 add next to it?* `ForkJoinPool` now implements `ScheduledExecutorService`, with one `DelayScheduler` thread per pool that is "designed to accommodate usages in which many or even most tasks are cancelled before executing" [Src: JDK 25, java.util.concurrent.DelayScheduler](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/DelayScheduler.java); `CompletableFuture`'s timeouts fire on the common pool's `ForkJoinPool.commonPool-delayScheduler` thread [Lab: ForkJoinSchedulingTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/ForkJoinSchedulingTest.java). For your own schedules `ScheduledThreadPoolExecutor` stays the general-purpose choice.

**Trap to avoid.** "Cancelling a scheduled task removes it from the queue." It marks the future cancelled; without remove-on-cancel or `purge()` the task object stays queued until its delay elapses, and a gauge or a heap that counts it keeps growing with every cancellation.

</details>

<a id="q13-16"></a>
### Q13.16 · Difference · `ForkJoinPool` vs `ThreadPoolExecutor`: per-worker deques, work stealing, `fork`/`join`, and which work suits each
<!-- ledger: honeywell-optum-md-01-29 -->

Both classes are `ExecutorService`s in `java.util.concurrent`. How do they differ inside, what do `fork` and `join` do that `submit` and `get` do not, and which kind of work belongs on each?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** The interface is the same: `ForkJoinPool` extends `AbstractExecutorService` and accepts plain `Runnable`s and `Callable`s. The inside differs. A `ThreadPoolExecutor` has one shared work queue, a core and a maximum size, a queue bound and a rejection policy. A `ForkJoinPool` gives each worker its own deque, lets idle workers steal from the far end of a busy worker's deque, has a target parallelism instead of core and maximum sizes, and no queue bound. `fork()` pushes a subtask on the current worker's own deque, and `join()` runs queued work while it waits instead of just blocking. So use a `ForkJoinPool` for CPU-bound divide-and-conquer work, and a `ThreadPoolExecutor` for independent request-style tasks that need a bound and back-pressure.

**Full explanation.** A common way to ask this question assumes that `ForkJoinPool` "is not an ordinary `ExecutorService`". It is one. In the lab, `submit(() -> 42)` on a `ForkJoinPool` returns a `Future` that is also a `ForkJoinTask`, and `invokeAll` of three `Callable`s returns their results in order [Lab: ForkJoinPoolBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/ForkJoinPoolBasicsTest.java). So the question is really about the design, and the design starts from the work each pool expects ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive), [§7](#7-forkjoinpool-work-stealing-and-the-common-pool)):

| | `ThreadPoolExecutor` | `ForkJoinPool` |
|---|---|---|
| Where tasks wait | one `BlockingQueue` shared by all workers | a deque per worker, plus submission queues for tasks from outside threads |
| Order | the queue's order (FIFO for the usual queues) | the owner pops its newest task first (LIFO); thieves take the oldest; `asyncMode = true` makes local order FIFO |
| Size | core and maximum pool size; grows past core only when the queue refuses ([Q13.06](#q13-06)) | a target parallelism; extra threads appear only to compensate for joins and managed blocks |
| Overload | bounded queue plus a rejection policy ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)) | no bound: it rejects "only when the pool is shut down or internal resources have been exhausted" |
| Threads | from your `ThreadFactory`, non-daemon by default | daemon `ForkJoinWorkerThread`s named `ForkJoinPool-N-worker-M`, retired after 60 s idle |
| A task waiting for another task | blocks its thread (`Future.get`), which can deadlock a bounded pool ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)) | `join()` runs the awaited task itself if it is still local, or helps the thief that took it |
| Fits | independent tasks: requests, I/O calls, jobs | tasks that split into subtasks: recursive sums, sorts, tree walks |

The sources for the right-hand column are the `ForkJoinPool` class comments and constants [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java), and the lab checks the order and the thread names: with one worker, where nobody can steal, a task that forks A, B and C sees C, B, A run in a default pool and A, B, C in an async-mode pool, 20 of 20 times [Lab: ForkJoinPoolBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/ForkJoinPoolBasicsTest.java).

Why per-worker deques win for divide-and-conquer: a recursive task produces thousands of tiny subtasks, and with one shared queue every push and every take contends on that queue. With a deque per worker, the owner pushes and pops at one end without contention, and a thief takes from the other end. The task it takes is the oldest, which in a recursive split is the largest piece left, so one steal buys a lot of work. `fork()` is that push; `join()` is where the design pays off. A joining worker first tries to pop the awaited task back off its own deque and run it, and if a thief took it, it runs tasks from the thief's deque [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). A recursion therefore does not need a thread per level. That is also why the order of calls matters: `left.fork(); right.compute(); left.join()` keeps this thread busy while `left` waits to be stolen ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool), `RangeSum`). The result does not depend on the threshold: thresholds from 1 to larger than the array all give the sequential sum [Lab: RecursiveSumTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/RecursiveSumTest.java).

Why a `ThreadPoolExecutor` wins for request work: requests do not spawn subtasks to steal, so stealing buys nothing, and what they need is what a `ForkJoinPool` lacks: a queue bound, a rejection policy that tells the caller "no", a maximum thread count you choose, and a thread factory with your names and handlers. A `ForkJoinPool` under overload just holds everything it cannot run yet.

**Follow-ups an interviewer will ask.**
- *What is `Executors.newWorkStealingPool()`?* `new ForkJoinPool(parallelism, defaultForkJoinWorkerThreadFactory, null, true)`: an async-mode (FIFO local queues) `ForkJoinPool` sized to the available processors, which "makes no guarantees about the order in which submitted tasks are executed" [Src: JDK 25, java.util.concurrent.Executors](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/Executors.java) [Lab: ForkJoinPoolBasicsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/ForkJoinPoolBasicsTest.java). It is a reasonable pool for many small independent event tasks, not a bounded request pool.
- *Does work stealing make any task faster?* No. It helps only when there are more pieces than workers and the pieces are uneven; a single big task, or tasks that block, gain nothing, and a threshold that is too small adds overhead without changing the result ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool) Failure modes). Only a benchmark tells thresholds apart ([10 §4](10-jvm-performance-and-troubleshooting.md#4-microbenchmarking-with-jmh-and-why-naive-timing-lies)).
- *What happens when a `ForkJoinPool` task blocks on I/O?* The worker still counts as running, so the pool adds no thread and the tasks behind it wait; the lab shows a parallelism-2 pool whose two workers wait on a plain latch keep a pool size of 2 with a third task queued [Lab: CompensationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CompensationTest.java). Joins and `ManagedBlocker`s are compensated; [Q13.17](#q13-17) covers how far that goes.

**Trap to avoid.** Saying that `ForkJoinPool` "is not an `ExecutorService`" or "only runs `ForkJoinTask`s", or that `join()` blocks like `Future.get()`. The first two are false by the class declaration; the third misses the helping that makes the pool work.

</details>

<a id="q13-17"></a>
### Q13.17 · Concept · The common `ForkJoinPool`: its size, who shares it, compensation when tasks block, and why to pass your own executor
<!-- ledger: data-storage-md-01-10 -->

`CompletableFuture.supplyAsync(() -> callInventory(sku))` has no executor argument. Where does it run, how many threads is that, who else uses them, and what happens when `callInventory` blocks on the network? Why do reviewers ask for an executor here?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** It runs on `ForkJoinPool.commonPool()`, one static pool per JVM whose parallelism is `max(1, availableProcessors() - 1)` unless a system property sets it. The same few threads serve every parallel stream, every `…Async` call without an executor, `Arrays.parallelSort`, `ConcurrentHashMap`'s parallel bulk operations and any `ForkJoinTask` forked outside a pool. The pool adds threads only when a task waits in a join or a `ManagedBlocker`, not for socket or JDBC waits, so a blocking call holds one of those few threads and everything else in the JVM waits behind it. Pass an executor sized and bounded for the I/O, with your own thread names.

**Full explanation.** The size comes from the pool's private constructor: without the `java.util.concurrent.ForkJoinPool.common.parallelism` property it is `Math.max(1, Runtime.getRuntime().availableProcessors() - 1)` [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). Child JVMs confirm it: `-XX:ActiveProcessorCount=4` gives 3, and 2 or 1 CPUs both give 1; the property set to 2 gives 2 on any machine, and an unparsable value is ignored [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java). Why one less than the CPUs is [05 §8](05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool) and [Q05.23](05-java-lambdas-streams-optional.md#q05-23): the thread that starts a parallel stream works too. A `supplyAsync` caller does not work, though, so on a 4-CPU pod the default executor really is 3 threads, and on a 2-CPU pod it is 1. In Java 25, `CompletableFuture` reaches the pool through `asyncCommonPool()`, which only lifts a configured parallelism of 0 to 2; at parallelism 1 it uses the one worker. Up to Java 24, a parallelism below 2 made `CompletableFuture` start a new thread per async task instead [Doc: JDK 25 release notes, JDK-8319447](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8319447) [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java).

Who shares it, and why that is the risk: [§7](#7-forkjoinpool-work-stealing-and-the-common-pool) lists the users: parallel streams, every `…Async` method without an executor (in Java 25 also the timers behind `orTimeout` and `completeOnTimeout`), `Arrays.parallelSort` and `parallelPrefix`, `ConcurrentHashMap` bulk methods above their threshold, and `ForkJoinTask`s invoked outside a pool. Any library in the process can be one of them. A blocking call in one of them takes a worker for the whole call. In a child JVM with parallelism 1, a `supplyAsync` that blocks holds the only worker, and a second `supplyAsync` runs on the same thread only after the first has finished [Lab: SmallCommonPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/SmallCommonPoolTest.java). [Q05.25](05-java-lambdas-streams-optional.md#q05-25) is the same incident seen from a parallel stream.

What compensation does and does not cover. The pool keeps enough threads runnable "even if some tasks are stalled waiting to join others", but "no such adjustments are guaranteed in the face of blocked I/O or other unmanaged synchronization" [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java). In JDK 25 the managed waits include `CompletableFuture.join` and `get` and every AQS `Condition.await` (so `LinkedBlockingQueue.take`). In the lab, a parallelism-2 pool whose two workers wait in either of those runs a third task and grows past 2 threads, while a plain `CountDownLatch.await` leaves it at 2 with the third task queued [Lab: CompensationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CompensationTest.java). Even managed waits get limited help. The common pool is built with a minimum of one runnable worker, like the constructor's default `minimumRunnable` of 1, so compensation keeps one worker runnable, not the full parallelism. The common pool allows at most 256 spares (`DEFAULT_COMMON_MAX_SPARES`). Past the limit, `CompletableFuture.join` throws `RejectedExecutionException: Thread limit exceeded replacing blocked worker`, shown in a child JVM with `maximumSpares=0` [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java).

Why pass your own executor, in order of importance:
1. **Isolation.** A slow downstream then exhausts its own pool, not the pool every parallel stream in the JVM needs ([Q13.13](#q13-13), bulkheads in [42](42-resilience-patterns.md)).
2. **Sizing.** I/O work needs threads for the waiting time, about arrival rate × latency by Little's Law, not CPUs − 1 ([Q13.12](#q13-12)); virtual threads are the other answer for blocking work ([14](14-concurrency-virtual-threads.md)).
3. **Bounds and rejection.** The common pool queues without limit; your `ThreadPoolExecutor` can refuse and count ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)).
4. **Observability.** Named threads (`inventory-client-3`) in a dump and per-pool metrics instead of anonymous `ForkJoinPool.commonPool-worker-N`s ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)).
5. **Lifecycle.** The common pool ignores `shutdown`, `shutdownNow` and `close`, and its daemon workers die with the JVM mid-task [Lab: CommonPoolTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolTest.java); your pool can be drained on shutdown ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)).
6. **Context.** An executor you own can be wrapped to carry the MDC and the security context ([§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)).

**Follow-ups an interviewer will ask.**
- *Why not raise the common pool's parallelism to 50 with the system property?* Because it changes the pool for every user in the JVM, including CPU-bound parallel streams that would then oversubscribe the cores, and it hides the problem instead of isolating it. `setParallelism` (Java 19) does the same at run time, and on the common pool it throws `UnsupportedOperationException` when the property fixed the size [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java).
- *A dump shows 180 `ForkJoinPool.commonPool-worker` threads on an 8-CPU machine. How?* Compensation: tasks inside the pool are waiting in managed blocks, usually `CompletableFuture.join` or `get` inside a `supplyAsync` or a stage, and each blocked worker got a spare, up to 256. The dump shows them parked in `CompletableFuture$Signaller.block` ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool) Failure modes). The fix is to compose instead of joining inside tasks ([Q13.19](#q13-19)), not to lower the limit.
- *How do you check the pool a running service actually got?* Log `ForkJoinPool.getCommonPoolParallelism()` at startup; `ForkJoinPool.commonPool().toString()` shows parallelism, pool size, active and running workers, steals, queued tasks and submissions [Src: JDK 25, java.util.concurrent.ForkJoinPool](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ForkJoinPool.java), and thread names in a dump show which code is using it ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention)).

**Trap to avoid.** "The common pool has one thread per core and adds threads when tasks block." It has one fewer (and 1 on two CPUs), and it adds threads only for joins and managed blocks, never for a socket read or a JDBC call.

</details>

<a id="q13-18"></a>
### Q13.18 · Difference · `Future` vs `CompletableFuture`, and `get` vs `join` vs `getNow` vs `resultNow`

A teammate says "`CompletableFuture` is just a `Future` with a nicer API". What does it add, and what can a plain `Future` from `ExecutorService.submit` do that a `CompletableFuture` cannot? Then: for a future that failed with `IllegalStateException("catalog down")`, what do `get()`, `join()`, `getNow(fallback)` and `resultNow()` each do, and what do they do while the future is still running?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `CompletableFuture` implements both `Future` and `CompletionStage`. It adds three things: you can complete it yourself (`complete`, `completeExceptionally`), you can attach dependent stages that run when it completes, without a thread waiting, and it has non-blocking readers. What it gives up is control of the computation. A `FutureTask` from `submit` owns the thread that runs it, so `cancel(true)` interrupts that thread; a `CompletableFuture` is only a result holder and its `cancel(true)` interrupts nothing. For the failed future: `get()` throws the checked `ExecutionException`, `join()` the unchecked `CompletionException`, `getNow` the same as `join`, all three with the original exception as the cause, and `resultNow()` throws `IllegalStateException`. While it runs, `get()` and `join()` block, `getNow` returns the fallback and `resultNow()` throws `IllegalStateException`.

**Full explanation.** The class declaration is `public class CompletableFuture<T> implements Future<T>, CompletionStage<T>` [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). The `Future` half is what a `FutureTask` also has. The rest is new:

| | `Future` from `submit` (a `FutureTask`) | `CompletableFuture` |
|---|---|---|
| Who completes it | only the task it wraps, when it runs | anyone: a task from `supplyAsync`, a callback, your code calling `complete` ([§8](#8-completablefuture-building-and-composing-asynchronous-results)) |
| "Then do X" | not expressible; a thread must `get()` and then act | stages: `thenApply`, `thenCompose`, `thenCombine`, `allOf`… run when the inputs complete |
| `cancel(true)` | interrupts the running task's thread ([Q13.05](#q13-05)) | completes the future with `CancellationException`; the flag "has no effect", and the supplier runs on ([Q13.22](#q13-22)) |
| Racing completions | not possible | the first `complete`, `completeExceptionally` or `cancel` wins; later ones return `false` |

In the lab, a future completed from a thread named `callback-thread` runs both of its dependent stages, and when eight threads race to complete one future exactly one call returns `true`, 20 of 20 times [Lab: ManualCompletionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ManualCompletionTest.java). The readers, all on the same failed future [Lab: JoinVsGetTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/JoinVsGetTest.java) [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java):

| Reader | While running | On success | On the failure | Interrupt while waiting |
|---|---|---|---|---|
| `get()` | blocks | the value | `ExecutionException`, cause `IllegalStateException: catalog down` | throws `InterruptedException` |
| `get(t, unit)` | blocks up to `t`, then `TimeoutException`; the future stays incomplete | the value | as `get()` | as `get()` |
| `join()` | blocks, no timeout | the value | `CompletionException`, same cause | keeps waiting, then restores the interrupt status |
| `getNow(fallback)` | returns `fallback` | the value | as `join()` | never waits |
| `resultNow()` (Java 19) | `IllegalStateException` | the value | `IllegalStateException` | never waits |
| `exceptionNow()` (Java 19) | `IllegalStateException` | `IllegalStateException` | the `IllegalStateException` itself, unwrapped | never waits |

The lab asserts that `join()` and `get()` throw exactly those wrapper classes with the same exception instance as the cause, that `getNow` gives the fallback, then the value, then throws, that `resultNow` and `exceptionNow` throw `IllegalStateException` in the wrong state, and that a timed `get` leaves the future incomplete [Lab: JoinVsGetTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/JoinVsGetTest.java). A cancelled future is the one case where `join` and `getNow` do not wrap: they throw the `CancellationException` itself, as their Javadoc says and the lab shows for `join` [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/CancellationTest.java). `state()` (Java 19) reads the same outcome as `RUNNING`, `SUCCESS`, `FAILED` or `CANCELLED` without throwing.

Which to use: `join()` inside lambdas and stages that run after `allOf` (the future is complete, so it cannot block), `get(timeout)` at a blocking edge that needs a bound, `getNow` or `state()` for "use it if it is there", and `resultNow()` only where the code has just established success, for example after `state() == SUCCESS`. A `join()` with no deadline at the edge of a chain is the anti-pattern of [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation): one hung downstream holds the thread for good.

**Follow-ups an interviewer will ask.**
- *Why does `join()` exist if `get()` already does the job?* Because `get()` throws the checked `ExecutionException` and `InterruptedException`, which a `Function` passed to `thenApply` or a stream's `map` cannot throw; `join()` throws only unchecked exceptions. The price is that `join()` cannot be given a timeout or ended by an interrupt.
- *How do you stop a caller from completing a future you return?* Return `CompletionStage`, a `copy()`, or `minimalCompletionStage()`, whose `complete` and `join` throw `UnsupportedOperationException`; in the lab, a cast-back `complete` fails that way while the real quote still arrives [Lab: ManualCompletionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ManualCompletionTest.java).
- *Can you wrap an existing `Future` in a `CompletableFuture`?* Not without a thread that waits for it: `Future` has no callback, so something must call `get()`. Either move the work into `supplyAsync`, or, when the caller also needs cancellation to interrupt, submit it as a task and complete a `CompletableFuture` from it, as [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)'s `InterruptibleFutures` does.

**Trap to avoid.** "`join` and `get` are the same except for the checked exception." They also wrap differently (`CompletionException` vs `ExecutionException`), only `get` has a timeout, and only `get` can be interrupted.

</details>

<a id="q13-19"></a>
### Q13.19 · Difference · `thenApply` vs `thenCompose` vs `thenCombine`, and `allOf` vs `anyOf`
<!-- ledger: honeywell-optum-md-01-31 -->

A product page needs the product from the catalog, then its price from the pricing service (looked up by the product's SKU), and independently its rating. Which of `thenApply`, `thenCompose` and `thenCombine` goes where, and why? Then: to load ten pages at once, what do `allOf` and `anyOf` return, when do they complete, and what happens when one input fails?

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `thenApply(fn)` transforms a value with a plain function: it is `map`. `thenCompose(fn)` takes a function that returns another stage and flattens it: it is `flatMap`, the one to use when the next step is itself an asynchronous call, like "price for this SKU". `thenCombine(other, fn)` waits for two independent futures and combines their values, like product-with-price and rating. `allOf` returns a `CompletableFuture<Void>` that completes when every input has completed, without their results and without failing fast. `anyOf` returns a `CompletableFuture<Object>` with the outcome of the first input to complete, and that outcome can be a failure.

**Full explanation.** The product page of [§8](#8-completablefuture-building-and-composing-asynchronous-results) uses all three in its `load` method: the catalog and review calls start at once, `product.thenCompose(p -> call(() -> pricing.price(p.sku())))` starts the price call when the catalog answers, and two `thenCombine`s assemble the page. In the lab, the catalog and review calls are in flight at the same moment, and pricing is called only after the catalog answered, 20 of 20 times [Lab: ProductPageServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ProductPageServiceTest.java). The difference between the first two is in the types, as the lab's shortest test shows:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/CompositionTest.java
CompletableFuture<String> user = CompletableFuture.completedFuture("ada");
Function<String, CompletableFuture<Integer>> scoreOf = CompositionTest::lookUpScore;

CompletableFuture<Integer> length = user.thenApply(String::length);
CompletableFuture<Integer> flat = user.thenCompose(scoreOf);
CompletableFuture<CompletableFuture<Integer>> nested = user.thenApply(scoreOf);

assertThat(length.join()).isEqualTo(3);
assertThat(flat.join()).isEqualTo(30);
assertThat(nested.join()).isInstanceOf(CompletableFuture.class);
assertThat(nested.join().join()).isEqualTo(30);
```

Given a function that returns a future, `thenApply` puts that future inside the result, and code that joins the outer future gets a future back. If it drops it, the inner call's failure is never observed. `thenCompose` applies the function, turns its answer into a `CompletableFuture` and relays that future's outcome, so the composed future completes when the inner call does [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java) [Lab: CompositionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/CompositionTest.java). The rule: if the function's return type is a `CompletionStage`, use `thenCompose`.

`thenCombine` is for two futures that do not depend on each other. It stays incomplete until both have completed and then calls the function with both values: in the lab, 250 × 4 = 1,000 only after the second input arrives [Lab: CompositionTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/CompositionTest.java). Writing the same thing as `a.thenCompose(x -> b.thenApply(y -> f(x, y)))` works, but it reads as a dependency that does not exist. What makes the calls concurrent is starting both before either is waited on, not the combinator: `supplyAsync(a).join()` followed by `supplyAsync(b).join()` runs them one at a time, even on a pool of three [Lab: FanOutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/FanOutTest.java).

For many futures:

| | `allOf(cfs…)` | `anyOf(cfs…)` |
|---|---|---|
| Returns | `CompletableFuture<Void>`: no results | `CompletableFuture<Object>`: the first result, untyped |
| Completes | when every input has completed | when the first input completes |
| One input fails | still waits for all the others, then fails with a `CompletionException` holding that failure | fails, if the failed input was the first to complete |
| No inputs | already complete with `null` | never completes |

Each row is a lab test [Lab: AllOfAnyOfTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/AllOfAnyOfTest.java), and the rules come from the Javadoc and from `andTree`, which pairs the inputs into a tree of relays that each fire only when both sides are done [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). To get the ten pages, start every `load`, then read the results from the inputs in a stage after `allOf`, where each `join()` returns at once; the lab's `Futures.allAsList` does that and keeps the input order [Lab: AllOfAnyOfTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/AllOfAnyOfTest.java).

**Follow-ups an interviewer will ask.**
- *How do you get "the first successful answer" from two replicas?* Not with `anyOf`: in the lab, `anyOf` of a healthy and a broken future fails when the broken one completes first [Lab: AllOfAnyOfTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/AllOfAnyOfTest.java). Complete one shared future from each input's success, and fail it only when every input has failed (count the failures). `applyToEither` does not help either: when only one of its two inputs fails, the Javadoc makes no promise about whether the dependent fails [Src: JDK 25, java.util.concurrent.CompletionStage](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletionStage.java).
- *How do you make a fan-out fail fast when one call fails?* `allOf` will not. Attach to each input a `whenComplete` that completes a result future exceptionally on failure, let `allOf` complete the same future with the results on success, and give the whole fan-out a deadline with `orTimeout` ([Q13.22](#q13-22)); [Exercise 13.2](#ex13-2) builds this.
- *Why is `allOf(a, b).thenApply(v -> a.join() + b.join())` fine while `a.thenApply(x -> x + b.join())` is not?* In the first, the stage runs only after both are complete, so the joins return at once. In the second, `b` may still be running, and the `join` blocks whatever thread completed `a`, possibly a pool thread that `b` needs ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)). Use `thenCombine`.

**Trap to avoid.** "`allOf` returns the results" and "`anyOf` returns the first success". `allOf` returns `CompletableFuture<Void>` and waits even after a failure; `anyOf` returns the first completion, success or failure.

</details>

<a id="q13-20"></a>
### Q13.20 · Output · Which thread runs each stage: `thenApply` on a completed future, on a pending one completed by another thread, and `thenApplyAsync` with and without an executor
<!-- ledger: data-storage-md-01-10 -->

This `main` runs in a fresh JVM. `THREAD` is a `Function` that ignores its argument and returns `Thread.currentThread().getName()`, so each stage's value is the name of the thread that ran it; `await` waits on a latch for at most 10 seconds. What are the six lines?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m13/outputs/Q13_20.java
    public static void main(String[] args) throws Exception {
        try (ExecutorService pricing = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("pricing-", 1).factory())) {
            CompletableFuture<String> completed = CompletableFuture.completedFuture("sku-1");
            System.out.println("1 thenApply on a completed future: "
                    + completed.thenApply(THREAD).join());

            CompletableFuture<String> pending = new CompletableFuture<>();
            CompletableFuture<String> onCompleter = pending.thenApply(THREAD);
            Thread.ofPlatform()
                    .name("completer")
                    .start(() -> pending.complete("sku-1"))
                    .join();
            System.out.println("2 thenApply, then complete() from another thread: " + onCompleter.join());

            CountDownLatch registered = new CountDownLatch(1);
            CompletableFuture<String> running = CompletableFuture.supplyAsync(
                    () -> {
                        await(registered); // the supplier cannot finish before the stage below is registered
                        return "sku-1";
                    },
                    pricing);
            CompletableFuture<String> onPool = running.thenApply(THREAD);
            registered.countDown();
            System.out.println("3 thenApply on a running supplyAsync: " + onPool.join());

            running.join();
            System.out.println("4 thenApply on the same future after join(): "
                    + running.thenApply(THREAD).join());

            System.out.println("5 thenApplyAsync without an executor: "
                    + completed.thenApplyAsync(THREAD).join());
            System.out.println("6 thenApplyAsync with the pricing executor: "
                    + completed.thenApplyAsync(THREAD, pricing).join());
        }
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Lines 1–4 and 6 are exact; line 5 ends in a worker number that varies:

```text
1 thenApply on a completed future: main
2 thenApply, then complete() from another thread: completer
3 thenApply on a running supplyAsync: pricing-1
4 thenApply on the same future after join(): main
5 thenApplyAsync without an executor: ForkJoinPool.commonPool-worker-N
6 thenApplyAsync with the pricing executor: pricing-1
```

A non-async stage runs on the thread that registers it if the source is already complete (1, 4), otherwise on the thread that later completes the source (2, 3). An `…Async` stage never runs inline. It goes to the executor you pass (6), or without one to the default, the common pool (5).

**Full explanation.** The lab runs this `main` in a child JVM three times per build and asserts lines 1–4 and 6 exactly and line 5 by its prefix [Lab: Q13OutputsTest.q13_20](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). The mechanism is in every stage method: it first reads the source's `result`. If the result is there, it runs the action immediately on the calling thread. If not, it pushes a `Completion` on the source's stack, and whoever completes the source later pops and runs it [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). Line by line:

1. `completedFuture` is complete before `thenApply` is called, so `main` runs the function inside the `thenApply` call.
2. The stage is registered on an incomplete future, and the thread named `completer` completes it, so `completer` runs the stage inside its `complete` call. `main` only reads the value afterwards.
3. The supplier waits on `registered` until after the stage is attached, so the source is certainly incomplete at registration. `pricing-1` completes it when the supplier returns, and runs the stage right there. This is the case that surprises people: a "synchronous" `thenApply` runs on the pool thread of the previous step.
4. The same future, now complete (the `join()` saw to that), so the stage runs on `main` again. Same code as line 3, different thread: the thread depends on *when* the stage is attached.
5. `thenApplyAsync` without an executor hands the function to `defaultExecutor()`, which in Java 25 is `ForkJoinPool.asyncCommonPool()`, the common pool ([Q13.17](#q13-17)). The worker number depends on which worker takes it.
6. With an executor argument the function is `execute`d on it, so it runs on `pricing-1`, even though the source was already complete.

The section tests prove the same cases one at a time, 20 times each [Lab: StageThreadsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/StageThreadsTest.java). The program leaves out the racing case on purpose. If the source completes while `thenApply` is being called, either thread may run the stage, and the Javadoc promises no more than that: non-async actions "may be performed by the thread that completes the current CompletableFuture, or by any other caller of a completion method" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). Code must not depend on which.

What it means in production: a non-async stage after an HTTP client's future runs on the client's response thread; after `orTimeout` fires it runs on the common pool's single `delayScheduler` thread [Lab: StageThreadsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/StageThreadsTest.java); after a cache hit it runs on the request thread. Cheap work there is fine. Blocking or heavy work belongs in `thenApplyAsync(fn, executor)` ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)).

**Follow-ups an interviewer will ask.**
- *What would line 5 print on a 2-CPU container on Java 21?* The common pool's parallelism there is 1, and before Java 25 `CompletableFuture` then used a new thread per async task, so the name would be a plain `Thread-N`. On Java 25 it is a common-pool worker in both cases [Doc: JDK 25 release notes, JDK-8319447](https://www.oracle.com/java/technologies/javase/25-relnote-issues.html#JDK-8319447) [Lab: CommonPoolSettingsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s07/CommonPoolSettingsTest.java). The JDK 21 name is read from its source, not run here: `USE_COMMON_POOL` is `getCommonPoolParallelism() > 1`, otherwise `ThreadPerTaskExecutor` calls `new Thread(r)` [Src: JDK 21, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java), and an unnamed thread is called `"Thread-" + ThreadNumbering.next()` [Src: JDK 21, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-21-ga/src/java.base/share/classes/java/lang/Thread.java).
- *How do you make every `…Async` call without an executor use your pool?* Subclass `CompletableFuture`, override `defaultExecutor()` to return the pool and `newIncompleteFuture()` to return the subclass, so dependents inherit it; in the lab two chained `thenApplyAsync` calls then run on `app-async-1` [Lab: StageThreadsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/StageThreadsTest.java). Passing the executor explicitly is simpler and easier to review.
- *Does `thenApplyAsync` guarantee a different thread from the previous stage?* No. It guarantees the function goes through the executor. Line 6 runs on `pricing-1`, which may be the very thread that ran the previous step; a one-thread executor always gives the same thread.

**Trap to avoid.** Answering `pricing-1` for line 4 ("the future came from the pricing pool"), or `main` for line 3 ("`thenApply` is synchronous, so the caller runs it"). Neither the origin of the future nor the word "synchronous" decides the thread. What decides it is whether the source was complete when the stage was attached.

</details>

<a id="q13-21"></a>
### Q13.21 · Output · A failure travels down a chain: what do `exceptionally`, `handle`, `whenComplete`, `join()` and `get()` see?
<!-- ledger: data-storage-md-01-10 -->

This `main` runs in a fresh JVM, with standard error shown together with standard output. `describe(t)` returns `t.toString()` when `t` has no cause, and otherwise the simple class name, `" caused by "` and the cause's `toString()`. What does it print?

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m13/outputs/Q13_21.java
    public static void main(String[] args) throws Exception {
        AtomicInteger applied = new AtomicInteger();
        AtomicReference<String> whenCompleteSaw = new AtomicReference<>();
        AtomicReference<String> exceptionallySaw = new AtomicReference<>();

        try (ExecutorService pricing = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("pricing-", 1).factory())) {
            CompletableFuture<Integer> price = CompletableFuture.supplyAsync(
                    () -> {
                        throw new IllegalStateException("pricing down");
                    },
                    pricing);
            CompletableFuture<Integer> taxed = price.thenApply(cents -> {
                applied.incrementAndGet();
                return cents * 121 / 100;
            });
            CompletableFuture<Integer> logged = taxed.whenComplete(
                    (cents, failure) -> whenCompleteSaw.set("value=" + cents + ", failure=" + describe(failure)));
            CompletableFuture<Integer> recovered = logged.exceptionally(failure -> {
                exceptionallySaw.set(describe(failure));
                return -1;
            });
            CompletableFuture<String> handled =
                    taxed.handle((cents, failure) -> "handle saw value=" + cents + ", failure=" + describe(failure));

            System.out.println(
                    "recovered.join() = " + recovered.join() + ", thenApply ran " + applied.get() + " times");
            System.out.println("whenComplete saw " + whenCompleteSaw.get() + "; its own future failed: "
                    + logged.isCompletedExceptionally());
            System.out.println("exceptionally saw " + exceptionallySaw.get());
            System.out.println(handled.join());
            try {
                taxed.join();
            } catch (RuntimeException e) {
                System.out.println("join() threw " + describe(e));
            }
            try {
                taxed.get();
            } catch (ExecutionException e) {
                System.out.println("get() threw " + describe(e));
            }
            System.out.println("exceptionNow() returned " + taxed.exceptionNow());
        }

        CompletableFuture<String> rejected = new CompletableFuture<>();
        rejected.completeExceptionally(new IllegalArgumentException("unknown sku"));
        System.out.println("on the failed future itself, exceptionally saw "
                + rejected.exceptionally(Q13_21::describe).join());
        System.out.println("one stage later, exceptionally saw "
                + rejected.thenApply(String::strip)
                        .exceptionally(Q13_21::describe)
                        .join());
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Nine lines, always the same, and no stack trace:

```text
recovered.join() = -1, thenApply ran 0 times
whenComplete saw value=null, failure=CompletionException caused by java.lang.IllegalStateException: pricing down; its own future failed: true
exceptionally saw CompletionException caused by java.lang.IllegalStateException: pricing down
handle saw value=null, failure=CompletionException caused by java.lang.IllegalStateException: pricing down
join() threw CompletionException caused by java.lang.IllegalStateException: pricing down
get() threw ExecutionException caused by java.lang.IllegalStateException: pricing down
exceptionNow() returned java.lang.IllegalStateException: pricing down
on the failed future itself, exceptionally saw java.lang.IllegalArgumentException: unknown sku
one stage later, exceptionally saw CompletionException caused by java.lang.IllegalArgumentException: unknown sku
```

The supplier's exception is stored wrapped in a `CompletionException`. The `thenApply` never runs, and every later stage and reader sees that one wrapper. `whenComplete` passes the failure on, `exceptionally` and `handle` turn it into a value, `get()` re-wraps the cause in an `ExecutionException`, and `exceptionNow()` unwraps it. The last two lines show the exception to the rule: `completeExceptionally` stores its argument raw, so only a handler on that very future sees it unwrapped.

**Full explanation.** The lab runs this `main` in a child JVM three times per build and asserts all nine lines and the exit status [Lab: Q13OutputsTest.q13_21](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). The rules behind them are in `CompletableFuture`'s source: a supplier or function that throws is stored through `encodeThrowable`, which wraps the exception "as a wrapped CompletionException unless it is one already", and a dependent whose source failed skips its function and stores the source's exception the same way, reusing the same `CompletionException` object [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). Line by line:

1. `taxed` never calls its function, so the counter stays 0. `recovered` is the `exceptionally` stage, which returned `-1`. `main` prints this line only after `recovered.join()` has returned, and by then every handler has run: `recovered` depends on `logged`, which depends on `taxed`. So the two `AtomicReference`s are filled when lines 2 and 3 read them.
2. `whenComplete` is called with `(null, failure)` and returns nothing. Its own future completes with the *same* outcome as its source, so `logged` is failed too. It is a `finally`, not a `catch`.
3. `exceptionally` on `logged` sees the same `CompletionException`. Its return value, `-1`, is the value of `recovered`.
4. `handle` is called on success and on failure alike, with one of its two arguments `null`. Its return value replaces either outcome, so `handled` completes normally with the string.
5. `join()` throws the stored `CompletionException` itself.
6. `get()` follows the `Future` contract. It unwraps the `CompletionException` and throws a new `ExecutionException` with the same cause.
7. `exceptionNow()` (Java 19) returns the cause of a stored `CompletionException`, the supplier's own `IllegalStateException`.
8. `completeExceptionally(e)` stores `e` as given, so an `exceptionally` attached to `rejected` itself receives the raw `IllegalArgumentException`.
9. A stage later, `thenApply` relayed the failure and wrapped it, so the handler receives a `CompletionException`.

The section tests assert each rule on its own, including that the cause is the *same instance* and that `exceptionally` at the end of a four-stage chain catches a failure thrown by the first stage [Lab: ExceptionPropagationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/ExceptionPropagationTest.java); the wrapper classes of `join` and `get` are also asserted in [Lab: JoinVsGetTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/JoinVsGetTest.java). No stack trace appears because every failure was either handled or caught by `main`. A failure in a chain nobody reads is not printed anywhere at all, which is [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)'s first failure mode.

The practical consequence is lines 8 and 9. A handler that tests `failure instanceof TimeoutException` works when attached directly to the future that `orTimeout` completed, and silently stops working when someone adds a `thenApply` in between. Unwrap `CompletionException` (and `ExecutionException`) before branching on the type, as the lab's `Failures.unwrap` does ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)).

**Follow-ups an interviewer will ask.**
- *What if the `whenComplete` action itself threw?* After a failure, as here, the original exception is kept and the action's exception is added to it with `addSuppressed`; after a success, the action's exception becomes the stage's failure [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java) [Lab: ExceptionPropagationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/ExceptionPropagationTest.java). Because the exception object is shared, the suppressed exception then shows up for every reader of the chain.
- *Would `recovered` still be `-1` if the supplier had succeeded?* No: `exceptionally` is skipped on success and the value passes through, so it would be the taxed price. `handle` is the one that always runs.
- *The supplier throws a checked exception wrapped in `new CompletionException(ioe)`. What do `join()` and `exceptionally` see?* The same `CompletionException` object, not a wrapper around it, because `encodeThrowable` does not wrap a `CompletionException` twice; `exceptionNow()` returns the `IOException` [Lab: ExceptionPropagationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/ExceptionPropagationTest.java).

**Trap to avoid.** Saying `exceptionally` "catches only the stage before it" or "always receives a `CompletionException`". It catches a failure from any earlier stage, and it gets the raw exception when attached to a future completed by `completeExceptionally` or by `orTimeout`, which calls it.

</details>

<a id="q13-22"></a>
### Q13.22 · Concept · Timeouts and cancellation: `orTimeout`, `completeOnTimeout`, `get(timeout)`, and why `cancel(true)` does not stop the supplier

A service calls a slow partner API with `CompletableFuture.supplyAsync(() -> partner.quote(sku), partnerPool)`. Compare three ways of not waiting forever: `orTimeout`, `completeOnTimeout` and `get(timeout)`. For each, what completes, what the caller sees and what happens to the running call. Then explain why `future.cancel(true)` does not stop `partner.quote`, and what does.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `orTimeout(t)` fails the future with a `TimeoutException` if it is not complete after `t`. `completeOnTimeout(v, t)` completes it with the fallback `v` instead. Both complete the future they are called on and return it. `get(t, unit)` changes nothing in the future: the caller stops waiting with a `TimeoutException`, and the future completes later. None of the three touches the running `partner.quote`, which keeps its `partnerPool` thread until it returns. `cancel(true)` is the same: it completes the future with a `CancellationException`, and the flag "has no effect" because a `CompletableFuture` does not know which thread computes it. To stop the call, the call must have its own timeout (the HTTP client's), or the work must be run so that cancellation reaches its thread and the work responds to the interrupt.

**Full explanation.** Three ways to bound the wait, all asserted in the lab [Lab: TimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/TimeoutsTest.java) [Lab: JoinVsGetTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/JoinVsGetTest.java):

| | What completes | What the caller sees | The running call |
|---|---|---|---|
| `orTimeout(t, unit)` (Java 9) | this future, with `TimeoutException`, unless it completed first | `join()`: `CompletionException` caused by `TimeoutException`; `get()`: `ExecutionException`; a handler attached to this future gets the raw `TimeoutException` | keeps running; its late value is discarded |
| `completeOnTimeout(v, t, unit)` (Java 9) | this future, with `v` | the fallback, as a normal value | keeps running; its late value is discarded |
| `get(t, unit)` | nothing | `TimeoutException` from the call; the future stays incomplete | keeps running, and its value still completes the future |

Both timeout methods schedule a small `Timeout` task that calls `completeExceptionally(new TimeoutException())` or `complete(value)` on the future if it is still incomplete. They attach a `whenComplete` that cancels the timer if the future completes first, and return `this` [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). In the lab, `orTimeout(100 ms)` on a blocked supplier fails within its bound while the supplier, not interrupted, finishes when released; `completeOnTimeout("cached", …)` keeps `"cached"` after the late `"live"` arrives [Lab: TimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/TimeoutsTest.java). Because they act on the future they are called on, the placement matters: `source.thenApply(f).orTimeout(…)` fails the dependent and leaves `source` incomplete [Lab: TimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/TimeoutsTest.java). And since a timeout completes the future from the timer thread, the non-async stages it triggers run there. In Java 25 that is the common pool's single `delayScheduler` thread, so a slow `exceptionally` after `orTimeout` delays every other timeout in the JVM [Lab: StageThreadsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/StageThreadsTest.java).

Why `cancel(true)` cannot stop the supplier. The class "has no direct control over the computation that causes it to be completed", so `cancel` has "the same effect as `completeExceptionally(new CancellationException())`" and `mayInterruptIfRunning` "has no effect in this implementation because interrupts are not used to control processing" [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). `supplyAsync` submits an internal task that holds a reference to the future, but the future holds no reference to the task or its thread. In the lab, `cancel(true)` on a running `supplyAsync` returns `true`, `state()` is `CANCELLED`, `join()` throws `CancellationException`, and the supplier is never interrupted and runs to the end [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/CancellationTest.java). Compare a `FutureTask` from `submit`, which owns its runner thread and does interrupt it ([Q13.05](#q13-05)). Cancellation also flows only downstream: dependents fail with a `CompletionException` caused by the `CancellationException` (and are not `isCancelled()`), and cancelling a dependent leaves its source running [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/CancellationTest.java).

What does stop the work, in order of preference:
1. **The call's own timeout.** An HTTP client request timeout or a socket and JDBC query timeout ends the blocking call and frees the thread. In the lab, a deadline alone leaves the client thread busy and the next call queued behind it, while a call timeout frees the thread [Lab: GuardedPriceServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/GuardedPriceServiceTest.java). Use `orTimeout` as the caller's overall deadline on top of that, not instead of it.
2. **The library's cancellation.** `HttpClient`'s futures are "cancelable": `cancel(true)` "attempts to cancel the HTTP exchange", with no guarantee of when [Src: JDK 25, java.net.http.HttpClient](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.net.http/share/classes/java/net/http/HttpClient.java) ([07 §8](07-java-modern-language-features.md#8-httpclient-and-the-library-changes-worth-knowing)).
3. **A path from the future to the thread.** Run the work as an ordinary task and cancel its `Future` when the `CompletableFuture` fails. The lab's `InterruptibleFutures.supplyInterruptibly` does this, and both `cancel(true)` and `orTimeout` then interrupt the task [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/CancellationTest.java). The work must still respond to interruption ([11 §4](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception)), which a classic blocking socket read does not.

**Follow-ups an interviewer will ask.**
- *`orTimeout` or `completeOnTimeout`?* `completeOnTimeout` when there is a sensible fallback the caller may treat as a normal answer (a cached price, an empty recommendation list), and count those fallbacks. `orTimeout` when the caller must know the answer is missing, followed by a `handle` that maps the timeout to a reason code ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)'s `GuardedPriceService`).
- *How did Java 8 code time out a `CompletableFuture`?* With `get(timeout)` at the edge, or a hand-written helper that scheduled `completeExceptionally` on a `ScheduledExecutorService`. `orTimeout` and `completeOnTimeout` arrived in Java 9 (JEP 266), and until Java 24 their timer was a private single daemon thread named `CompletableFutureDelayScheduler` [Src: JDK 24, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-24-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java).
- *The callers all time out at 2 s, yet the partner pool is full and new calls queue. Why?* Each timed-out call still holds its `partnerPool` thread until the partner answers, so the pool's throughput is its size divided by the partner's real latency, not by 2 s. That is [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)'s Production scenario. At service level, with a shared pool, it becomes [Q13.28](#q13-28).

**Trap to avoid.** "`orTimeout` (or `cancel(true)`) stops the slow call." Both only complete the future: the caller is freed and the thread is not. Without a timeout on the call itself, every timeout just moves the wait from the caller to the pool.

</details>

<a id="q13-23"></a>
### Q13.23 · Production scenario · A REST endpoint takes 30 s because it calls three services one after another: making the calls parallel, bounded and with deadlines
<!-- ledger: honeywell-optum-md-01-77 -->

*As the interviewer frames it:* "Our account page endpoint calls three services: the customer profile, the order history and recommendations. On a normal day the page takes about 1.5 s. Last week recommendations had a bad deploy and answered in about 20 s, and the page took over 30 s, far past the gateway's 10 s limit, so users saw errors for the whole page, not only a missing recommendations box. The code calls the three clients one after the other on the request thread. How do you prove where the time goes, and how do you make the page fast and keep it answering when one service is slow?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Calls made one after another add up: the page's latency is the sum of the three, and any single slow call delays the whole page by its full duration. A trace with three spans in a row, each starting when the previous one ends, proves it. The fix has four parts: start the independent calls at once on a dedicated, bounded executor and combine the results (`CompletableFuture`); give every optional call its own deadline and a fallback; give the page a total deadline shorter than the gateway's; and put a timeout on each client call itself, because a deadline on a future frees the caller, not the thread making the call. Parallel calls bring the page to the slowest call's latency, not lower, and only if the downstreams can take the concurrent load.

**Full explanation.** *What the symptoms say.* The normal 1.5 s is about the sum of three calls of about 0.5 s each, and 30 s is a 20 s call plus the other two plus retries or queueing. A page whose latency tracks the *sum* of its dependencies is running them in sequence; one that tracks the *maximum* runs them in parallel. The whole page failing when only recommendations was slow says a second thing: the page has no deadline of its own, and no call is optional.

*Hypotheses, ranked.*
1. **Sequential calls with no deadlines.** The code waits for each client before calling the next one, so a slow call adds its full duration and blocks the calls after it. In the lab, the sequential version never has more than one downstream call in flight [Lab: Q13OutputsTest.q13_23_sequentialCallsNeverOverlap](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java), which is the property that makes latencies add up. [§8](#8-completablefuture-building-and-composing-asynchronous-results) shows the same shape with `ProductPageService.loadSequentially` and the trap of joining each call before starting the next one, which is sequential even on a pool of three [Lab: FanOutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/FanOutTest.java).
2. **Requests queueing in front of the page.** If the request threads are all busy (the slow page holds each one for 30 s), new requests wait for a thread, and the latency includes the wait. That is [Q13.28](#q13-28)'s failure, and it shows as a growing gap between the request's arrival and its first span.
3. **Retries inside a client.** A client that retries a slow call multiplies its duration; the trace shows repeated spans to the same service.

*The evidence that decides.*
- **A distributed trace of one slow request** ([45](45-opentelemetry.md)): three child spans laid end to end, the recommendations span about 20 s long, and the profile and orders spans starting only after the previous span ended. Parallel calls would show three overlapping spans.
- **Per-dependency latency histograms** from the clients' metrics ([44](44-observability-logging-metrics-slos.md)): recommendations' p99 moved from under 1 s to about 20 s at the deploy, the other two did not move.
- **Request-thread metrics**: the servlet pool's busy threads rising with the page's latency, which separates hypothesis 2.
- **The code path itself**: three blocking calls in a row, or `supplyAsync(...).join()` per call.

*Fix.* Make the calls run in parallel, bound every one of them, and decide what the page does without each answer:
- **Start all independent calls before waiting for any.** `supplyAsync(call, executor)` for each, then `thenCombine` to build the page. In the lab, the three fake calls meet at a `CountDownLatch(3)` that each counts down and then waits on, so the page completes only if all three are in flight at once; it does, on three `dashboard-calls-` threads [Lab: Q13OutputsTest.q13_23_parallelCallsOverlap](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java).
- **A dedicated executor, bounded.** Not the common pool: blocking calls there delay every parallel stream and executor-less async stage in the JVM ([Q13.17](#q13-17)). The lab's `dashboardCalls(n)` has *n* named threads and a `SynchronousQueue`, so a burst beyond *n* concurrent calls is rejected at once; `supplyAsync` throws the `RejectedExecutionException` to the caller ([Lab: FanOutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/FanOutTest.java)), and `start` turns it into a failed future so the fallback applies. In the lab, with two threads held by the profile and orders calls, the recommendations call is rejected, never runs, and the page gets `"no recommendations"` [Lab: Q13OutputsTest.q13_23_fullExecutorSheds](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). Size it from the downstreams' capacity with [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)'s formula: each page holds up to three threads, so the pool needs about three times the page's concurrency.
- **A deadline and a fallback per optional call.** `completeOnTimeout(fallback, perCall)` plus `exceptionally(failure -> fallback)`. In the lab, a recommendations call that never answers leaves the page complete, with the fallback, at its 200 ms deadline, while that call still holds its thread [Lab: Q13OutputsTest.q13_23_hangingOptionalCallFallsBack](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java); a failing orders call gives `"orders unavailable"` [Lab: Q13OutputsTest.q13_23_failuresByImportance](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java).
- **No fallback for what the page cannot do without, and a total deadline.** The profile is required: its failure fails the page with the original exception as the cause [Lab: Q13OutputsTest.q13_23_failuresByImportance](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java), and when it hangs, `orTimeout(total)` fails the page with a `TimeoutException` at the total deadline [Lab: Q13OutputsTest.q13_23_totalDeadline](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java), which the controller turns into a clear error well before the gateway's 10 s.
- **A timeout on each client call.** `completeOnTimeout` and `orTimeout` complete the future and leave the call running ([Q13.22](#q13-22)); in the lab the hanging call is still in flight after the page has answered [Lab: Q13OutputsTest.q13_23_hangingOptionalCallFallsBack](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). Only the HTTP client's own connect and read timeouts return the thread ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)'s `GuardedPriceService`) [Lab: GuardedPriceServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/GuardedPriceServiceTest.java). Set it a little above the per-call deadline, so the future's fallback answers the page and the client timeout frees the thread soon after.

*Prevention and monitoring.* A latency budget per endpoint, split across its dependencies and written next to the code (per-call deadlines, the total, the client timeouts); a trace-based check in review or in a load test that the independent spans overlap; per-dependency latency and fallback counters, because a fallback that fires on every request is an outage that the page hides; and a load test with each dependency slowed to its timeout, one at a time. [Exercise 13.2](#ex13-2) builds the full aggregator.

**Code.**

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m13/outputs/Q13_23.java
    // The executor for the page's downstream calls: a fixed number of threads and no queue, so a burst beyond the
    // threads is rejected at once (and falls back) instead of waiting behind calls that are already slow.
    public static ThreadPoolExecutor dashboardCalls(int threads) {
        return new ThreadPoolExecutor(
                threads,
                threads,
                30,
                TimeUnit.SECONDS,
                new SynchronousQueue<>(),
                Thread.ofPlatform().name("dashboard-calls-", 1).factory(),
                new ThreadPoolExecutor.AbortPolicy());
    }

    public static final class DashboardService {

        static final String NO_ORDERS = "orders unavailable";
        static final String NO_RECOMMENDATIONS = "no recommendations";

        private final Downstreams downstreams;
        private final Executor executor;
        private final Budget budget;

        public DashboardService(Downstreams downstreams, Executor executor, Budget budget) {
            this.downstreams = Objects.requireNonNull(downstreams);
            this.executor = Objects.requireNonNull(executor);
            this.budget = Objects.requireNonNull(budget);
        }

        // After: start all three, give the optional ones a fallback, bound the whole page.
        public CompletableFuture<Dashboard> load() {
            CompletableFuture<String> profile = start(downstreams.profile());
            CompletableFuture<String> orders = optional(start(downstreams.orders()), NO_ORDERS);
            CompletableFuture<String> recommendations =
                    optional(start(downstreams.recommendations()), NO_RECOMMENDATIONS);
            return profile.thenCombine(orders, Partial::new)
                    .thenCombine(recommendations, (partial, recs) -> partial.with(recs))
                    .orTimeout(budget.total().toNanos(), TimeUnit.NANOSECONDS);
        }

        private CompletableFuture<String> start(Call call) {
            try {
                return CompletableFuture.supplyAsync(() -> fetch(call), executor);
            } catch (RejectedExecutionException shed) {
                return CompletableFuture.failedFuture(shed);
            }
        }

        private CompletableFuture<String> optional(CompletableFuture<String> answer, String fallback) {
            return answer.completeOnTimeout(fallback, budget.perCall().toNanos(), TimeUnit.NANOSECONDS)
                    .exceptionally(failure -> fallback);
        }
```

**Follow-ups an interviewer will ask.**
- *Why not run the three calls with `parallelStream()` or `supplyAsync` without an executor?* Both use the common `ForkJoinPool`, sized for CPU work at about one thread per core and shared by the whole JVM. Three blocking calls per request take its workers from every other user of the pool, and the pool's compensation does not cover a plain blocking socket read ([§7](#7-forkjoinpool-work-stealing-and-the-common-pool), [Q13.17](#q13-17)).
- *The pricing call needs the product's SKU from the catalog. Can it still run in parallel?* Not with the catalog call, but with everything else: start the independent calls at once and chain the dependent one with `thenCompose` on the first's result, so the page takes the longer of (catalog + pricing) and the independent calls [Lab: ProductPageServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/ProductPageServiceTest.java) ([§8](#8-completablefuture-building-and-composing-asynchronous-results), [Q13.19](#q13-19)).
- *Does making the calls parallel put more load on the downstreams?* The same number of calls per page, but arriving together: the peak number of concurrent calls to each service can rise, and a service with a small concurrency limit may start to queue or reject. That is why the executor is bounded and sized against the downstreams' capacity, and why hedged requests (sending a duplicate call after a delay) are a separate decision with a load cost ([42](42-resilience-patterns.md)).
- *Would virtual threads change the design?* They remove the cost of a blocked thread, so the executor can be `newVirtualThreadPerTaskExecutor()` and the request thread can even block on `join()` cheaply; the deadlines, fallbacks, client timeouts and a per-dependency bound (a semaphore) are still needed ([14](14-concurrency-virtual-threads.md)).

**Trap to avoid.** "Wrap each call in `supplyAsync` and the page is fast." Calling `join()` on each future before starting the next is still sequential, parallel calls without client timeouts still leave threads stuck for 20 s, and without a fallback per optional call one slow service still fails the whole page.

</details>

<a id="q13-24"></a>
### Q13.24 · Concept · How `@Async` works: `@EnableAsync`, the proxy, supported return types, exceptions, and which executor runs it
<!-- ledger: architect-md-02-34, architect-md-02-36, architect-md-02-37, architect-md-02-31, architect-md-02-32, security-jpa-md-04-34, architect-md-09-01 -->

A Spring Boot 4.1 service annotates `ReportService.render(String id)` with `@Async`. Explain everything that has to be true for the call to run on another thread, what the caller gets back for each return type, where an exception thrown inside the method goes, and which executor runs it.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `@Async` works only through a proxy: `@EnableAsync` registers a post-processor that wraps every bean with `@Async` methods in a proxy, and a call *through that proxy* is turned into a task submitted to an executor; Boot provides the executor but not `@EnableAsync`. A call from inside the bean, or to a private method, never reaches the proxy and runs on the caller. The method must return `void`, a `Future` or a `CompletableFuture`; since Spring Framework 6.0 any other type is refused at the call. A `void` method's exception goes to the `AsyncUncaughtExceptionHandler`, which by default only logs it; a future-returning method's exception completes the caller's future exceptionally. The executor is the one named in `@Async("name")`, else the default one (an `AsyncConfigurer`'s, else the unique `TaskExecutor`, else a bean named `taskExecutor`, which in Boot is `applicationTaskExecutor`: 8 threads and an unbounded queue).

**Full explanation.** Four steps decide what happens, all from [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults):

1. **Turning it on.** `@EnableAsync` imports `ProxyAsyncConfiguration`, whose `AsyncAnnotationBeanPostProcessor` returns a proxy with an `AnnotationAsyncExecutionInterceptor` for each bean that has `@Async` on a method or its class [Src: spring-context 7.0.10, EnableAsync](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/annotation/EnableAsync.java). Spring Boot auto-configures an executor but does not add the annotation: in the lab, without `@EnableAsync` the bean is not a proxy and the method runs on the calling thread; with it, the method runs on a `task-` thread (ledger row architect-md-02-34) [Lab: AsyncProxyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncProxyTest.java).
2. **Only calls through the proxy are asynchronous.** The proxy is an object in front of the bean ([16](16-spring-aop-and-proxies.md), which owns proxies and self-invocation, ledger rows architect-md-02-31, security-jpa-md-04-34, architect-md-09-01). In the lab, a call from one method of the bean to its own `@Async` method runs on the caller, the same method called through the proxy runs on a `task-` thread, a package-private one called through a class-based proxy is asynchronous, and a private one runs on the caller because a generated subclass cannot override it [Lab: AsyncProxyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncProxyTest.java). A bean created with `new` has no proxy at all.
3. **What the interceptor submits, by return type.** `AsyncExecutionInterceptor.invoke` wraps the real call in a `Callable` and `doSubmit` chooses by the declared return type: `CompletableFuture` → a future the proxy completes with the method's result; any other `Future` → `submit`; `void` → submit and return `null`; anything else → `IllegalArgumentException("Invalid return type for async method (only Future and void supported): …")` before anything is submitted [Src: spring-aop 7.0.10, AsyncExecutionAspectSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionAspectSupport.java). In the lab, a `CompletableFuture<String>` method delivers its value through the proxy's future, and a method declared to return `String` fails at the call and its body never runs [Lab: AsyncReturnTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncReturnTypesTest.java). The answer that such a method "returns `null`" (ledger row architect-md-02-36) was true until Spring Framework 5.3 and is wrong since 6.0 [Changed in Spring Framework 6.0: non-`void`, non-`Future` `@Async` methods are refused]; `ListenableFuture`, the old Spring-specific return type, was deprecated in 6.0 and is gone from 7.0 [Removed in Spring Framework 7.0] [Src: spring-core 6.2.10, ListenableFuture](https://github.com/spring-projects/spring-framework/blob/v6.2.10/spring-core/src/main/java/org/springframework/util/concurrent/ListenableFuture.java), so the modern answer is `CompletableFuture<T>`.
4. **Which executor.** `determineAsyncExecutor` tries the qualifier in `@Async("name")`, then the default executor: the one an `AsyncConfigurer` returns, else the unique `TaskExecutor` bean, else an `Executor` bean named `taskExecutor`, else a new `SimpleAsyncTaskExecutor` (a thread per call) [Src: spring-aop 7.0.10, AsyncExecutionAspectSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionAspectSupport.java). Boot adds `applicationTaskExecutor` and an `AsyncConfigurer` returning it, and backs off when you declare any `Executor` bean yourself [Src: spring-boot-autoconfigure 4.1.2, TaskExecutorConfigurations](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutorConfigurations.java). In the lab, a qualifier selects the `mail-` executor; two executor beans of your own, neither named `taskExecutor`, send a plain `@Async` to a `SimpleAsyncTaskExecutor-` thread; `spring.task.execution.mode=force` brings back Boot's `task-` threads [Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java). Boot's executor has 8 core threads, a maximum and a queue capacity of `Integer.MAX_VALUE`, and so never grows past 8 threads: in the lab, 50 blocked calls leave 8 threads and 42 queued tasks [Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java).

**Exceptions.** For a future-returning method the `Callable` rethrows, so the proxy's future fails: `join()` throws a `CompletionException` whose cause is the method's exception [Lab: AsyncReturnTypesTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncReturnTypesTest.java). For a `void` method there is nobody to tell, so the exception goes to the `AsyncUncaughtExceptionHandler`; the default `SimpleAsyncUncaughtExceptionHandler` logs it at error level and nothing else happens [Src: spring-aop 7.0.10, SimpleAsyncUncaughtExceptionHandler](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/SimpleAsyncUncaughtExceptionHandler.java). In the lab, an `AsyncConfigurer` that supplies only a handler receives the method and the exception on the `task-` thread, and Boot still supplies its executor [Lab: AsyncExceptionsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncExceptionsTest.java).

**What `@Async` is not.** It moves a blocking call to another thread; that thread still blocks on the same socket and the same connection pool, so it is not non-blocking I/O (ledger row architect-md-02-37; the non-blocking model is [19](19-spring-reactive-webflux.md), cheap blocking threads are [14](14-concurrency-virtual-threads.md)). A caller that calls `.join()` right after the call is synchronous again (ledger row architect-md-02-32, [Q13.25](#q13-25)). The method runs outside the caller's transaction ([Q17.29](17-spring-transactions.md#q17-29)) and without its thread-bound context ([Q13.27](#q13-27)).

**Code.**

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncReports.java
    @Async
    public CompletableFuture<String> render(String reportId) {
        log.record();
        return CompletableFuture.completedFuture(
                reportId + " rendered on " + Thread.currentThread().getName());
    }

    @Async
    public CompletableFuture<String> renderBroken(String reportId) {
        throw new IllegalStateException("template missing for " + reportId);
    }

    @Async
    public void purge(String reportId) {
        throw new IllegalStateException("purge failed for " + reportId);
    }

    @Async
    public String title(String reportId) {
        titleCalls.incrementAndGet();
        return "Title of " + reportId;
    }
```

**Follow-ups an interviewer will ask.**
- *Why does the method return `CompletableFuture.completedFuture(value)` if it runs asynchronously anyway?* The method's own return value is only a handle to pass the value out: it runs on the executor thread, and the caller holds the different future the proxy created, which completes with that value [Src: spring-context 7.0.10, Async](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/annotation/Async.java). Returning a future that is still running works too: the interceptor waits on it in the executor thread.
- *How do you make a self-call asynchronous?* Move the `@Async` method to another bean and call it through the injected reference; that is the fix the reference documentation implies by intercepting only calls through the proxy [Doc: Spring Framework 7.0.10 reference, Task Execution and Scheduling](https://docs.spring.io/spring-framework/reference/integration/scheduling.html). Self-injection or AspectJ mode also work and are [16](16-spring-aop-and-proxies.md)'s topic.
- *What do you check first when `@Async` "does nothing"?* The thread name in the method's log line: a request thread (`http-nio-…-exec-N`) means the proxy was bypassed (no `@EnableAsync`, a self-call, a private method, a bean built with `new`); `SimpleAsyncTaskExecutor-N` means the executor lookup fell through; `task-N` with long delays means the queue ([Q13.25](#q13-25)).

**Trap to avoid.** Saying the annotation alone makes a method asynchronous, or that a value-returning `@Async` method gives the caller `null`. It needs `@EnableAsync` and a call through the proxy, and on Spring 6 and 7 a `String` return type fails every call with `IllegalArgumentException`.

</details>

<a id="q13-25"></a>
### Q13.25 · Production scenario · `@Async` was added to a slow call, yet requests still block, and under load the async work runs minutes late
<!-- ledger: architect-md-02-30, architect-md-02-32, architect-md-02-33, architect-md-02-35 -->

*As the interviewer frames it:* "Placing an order sends the invoice by email, and the mail call takes about 2 s, so a developer put `@Async` on `sendInvoice`. The order endpoint still took 2 s. A second developer moved `sendInvoice` to its own bean; now the endpoint is fast, except on one path that calls `.join()` on the returned future 'to log the result'. Then came the month-end batch: 30,000 orders in an hour. Invoices arrived up to an hour late, the heap grew by several hundred megabytes, and a redeploy in the middle lost a few thousand invoices. Nothing was logged as an error. Explain each symptom and the fix."

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Three separate faults. First, `sendInvoice` was called from another method of the same bean, so the call never went through the proxy and ran on the request thread. Second, `.join()` right after the call makes the request wait for the mail anyway; `@Async` only moved the wait to another thread. Third, Boot's executor has 8 threads and an unbounded queue, so under the batch it never grew: the queue held tens of thousands of invoices (the delay and the heap), and the default shutdown interrupts the running mails and drops the queue (the lost invoices). Prove each with thread names in the logs, a thread dump and the executor's queue-size metric; fix with a call through another bean, no `join` on the request path, and a named, bounded executor whose rejections are handled, plus a durable record for invoices that must not be lost.

**Full explanation.** *What the symptoms say.* An unchanged 2 s means the method still runs on the request thread. A fast endpoint with late invoices means the work is accepted and then waits. Heap growth with the backlog, and work lost at a redeploy, point at an in-memory queue. "No error" fits all three, because none of them throws.

*Hypotheses, ranked, with the evidence for each.*
1. **The proxy was bypassed** (ledger row architect-md-02-30). `placeOrder` called `this.sendInvoice`, which is a plain Java call on the target object. In the lab the bean *is* a proxy, and the self-call still runs on the calling thread [Lab: Q13OutputsTest.q13_25_selfInvocationRunsOnTheCaller](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java); a missing `@EnableAsync` or a private method gives the same symptom [Lab: AsyncProxyTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/AsyncProxyTest.java). *Evidence:* the mail client's log lines carry the request thread's name (`http-nio-8080-exec-N`), not `task-N`; a request's trace has the mail span inside the request span, taking its 2 s.
2. **Waiting on the result right after the call** (ledger row architect-md-02-32). `mailer.sendInvoice(id).join()` parks the request thread until the mail thread finishes. In the lab, while the mail is held on an `invoice-mail-` thread the request thread's `placeOrderAndWait` has not returned, and it returns only after the mail completes [Lab: Q13OutputsTest.q13_25_joinAfterTheCallBlocksTheCaller](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). *Evidence:* a thread dump with request threads `WAITING` in `CompletableFuture.join` while `task-` threads sit in the mail client; the endpoint's latency on that path equals the mail's. To log the result, attach `whenComplete` instead of waiting.
3. **The executor's queue absorbed the batch** (ledger rows architect-md-02-33 and architect-md-02-35). Boot's `applicationTaskExecutor` has core 8 and a queue of `Integer.MAX_VALUE`, and a `ThreadPoolExecutor` adds threads beyond the core only when the queue refuses a task ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)); in the lab, 50 blocked calls leave 8 threads and 42 queued tasks [Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java). The source's claim that the executor makes callers wait when it is busy is wrong on both counts: the default queue accepts everything, and a *bounded* queue that fills rejects with `TaskRejectedException` at the call, it does not wait [Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java). And only plain Spring without Boot and without an executor bean falls back to `SimpleAsyncTaskExecutor` [Src: spring-aop 7.0.10, AsyncExecutionInterceptor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionInterceptor.java). At 8 mails per 2 s, the pool sends about 4 invoices per second, about 14,400 an hour, so 30,000 orders in an hour leave a backlog of about 15,600, and by Little's Law the last ones wait about an hour ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)); more threads would only help if the mail server could take the load, because the async work still waits on the same downstream (architect-md-02-35). Each queued task holds its arguments, which is the heap growth. *Evidence:* the executor's queue size (`ThreadPoolTaskExecutor.getQueueSize()`, exported as a gauge) rising through the batch while the active count stays pinned at 8; a thread dump with exactly eight `task-` threads, all in the mail client; a heap histogram dominated by the queued tasks' arguments ([10](10-jvm-performance-and-troubleshooting.md)).
4. **The redeploy dropped the queue.** `ThreadPoolTaskExecutor`'s default shutdown calls `shutdownNow()`, which interrupts running tasks and returns, not runs, the queued ones [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java) ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)); context close reaches it after waiting for the running tasks only up to the lifecycle phase timeout, 30 s in Boot [Src: spring-boot-autoconfigure 4.1.2, LifecycleProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/context/LifecycleProperties.java) ([Exercise 13.4](#ex13-4)). *Evidence:* orders without a sent-invoice record, all placed in the minutes before the deploy.

*Fix.*
- **Call through another bean.** `OrderService` calls an injected `Mailer` whose `sendInvoice` is `@Async`; in the lab `placeOrder` returns while the mail is still being sent on an `invoice-mail-` thread [Lab: Q13OutputsTest.q13_25_callThroughAnotherBeanReturnsAtOnce](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java).
- **No `join` on the request path**; observe the outcome with `whenComplete` and a counter.
- **A named, bounded executor for the mail, and a decision for rejections.** `@Async("invoiceMailExecutor")` on a `ThreadPoolTaskExecutor` with core = max threads sized from the mail server's concurrency, and a queue sized from the delay you accept. When it is full, the call throws `TaskRejectedException` and the order service records the invoice for a retry job instead of failing the order. In the lab, two threads and a queue of three hold five invoices, and the sixth order is placed with its invoice deferred [Lab: Q13OutputsTest.q13_25_boundedMailExecutorDefers](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java).
- **Durability for work that must not be lost.** An in-memory queue cannot survive a restart; invoices belong in a table written in the order's transaction and sent by a job (the transactional outbox, [43](43-distributed-transactions-and-data-patterns.md)), with `@Async` at most as the fast path. Until then, `spring.task.execution.shutdown.await-termination=true` with a period inside the platform's grace period lets running mails finish [Src: spring-boot 4.1.2, ThreadPoolTaskExecutorBuilder](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot/src/main/java/org/springframework/boot/task/ThreadPoolTaskExecutorBuilder.java); that property configures Boot's own executor, so a hand-built bean needs `setWaitForTasksToCompleteOnShutdown` and `setAwaitTerminationSeconds` instead [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java).

*Prevention and monitoring.* A test that asserts the thread name inside the `@Async` method through the real bean; review rules against self-calls and `join` after `@Async`; per-executor gauges for active threads, queue size and rejections with an alert on queue age ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure), [44](44-observability-logging-metrics-slos.md)); a load test of the batch.

**Code.**

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13_25MailConfig.java
public class Q13_25MailConfig {

    public static final String EXECUTOR = "invoiceMailExecutor";

    @Bean(EXECUTOR)
    ThreadPoolTaskExecutor invoiceMailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(3);
        executor.setThreadNamePrefix("invoice-mail-");
        return executor;
    }
}
```

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13_25OrderService.java
    public String placeOrder(String orderId) throws InterruptedException {
        try {
            mailer.sendInvoice(orderId);
            return "placed " + orderId;
        } catch (TaskRejectedException mailExecutorFull) {
            deferredInvoices.add(orderId);
            return "placed " + orderId + ", invoice deferred";
        }
    }

    public String placeOrderAndWait(String orderId) throws InterruptedException {
        mailer.sendInvoice(orderId).join();
        return "placed " + orderId;
    }
```

**Follow-ups an interviewer will ask.**
- *Why not just set `spring.task.execution.pool.max-size=100`?* With the default unbounded queue the maximum is never reached, because extra threads start only when the queue refuses a task; and even with a bounded queue, 100 threads only help if the mail server accepts 100 concurrent sessions ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive), [Q13.08](#q13-08)). Size from the downstream's capacity, bound the queue, and handle the rejection.
- *Would `CallerRunsPolicy` be a better rejection policy here?* It would run the mail on the request thread when the executor is full, so the order endpoint slows to 2 s exactly during the batch: back-pressure in the wrong place ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)'s Production scenario). Deferring to a durable retry keeps the endpoint fast.
- *Would virtual threads fix it?* `spring.threads.virtual.enabled=true` gives a `SimpleAsyncTaskExecutor` on virtual threads: no queue, a new virtual thread per call [Lab: BootTaskExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootTaskExecutorTest.java). The backlog then becomes 15,000 concurrent sessions opened against the mail server, which it will refuse; a concurrency limit (`spring.task.execution.simple.concurrency-limit` or a semaphore) is still the bound ([14](14-concurrency-virtual-threads.md)).

**Trap to avoid.** Treating `@Async` as "make it fast". It changes which thread waits; whether the request waits depends on the proxy and on `join`, and whether the work finishes on time depends on the executor's size, queue and the downstream behind it.

</details>

<a id="q13-26"></a>
### Q13.26 · Concept · `@Scheduled` in Spring Boot: the default one-thread scheduler, fixed rate vs fixed delay vs cron, overlapping runs, and what changes on several pods
<!-- ledger: spring-pdf-02-08, architect-md-01-20 -->

A Spring Boot 4.1 service has three methods annotated with `@Scheduled(fixedRate = 300_000)`, `@Scheduled(fixedDelay = 600_000)` and `@Scheduled(cron = "0 0 2 * * *")`. Explain how they are run, on which threads, what happens when a run takes longer than its period, what an exception does, and what changes when the service runs on three pods.

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** `@EnableScheduling` turns each annotated method into a task on one `TaskScheduler`; in Boot that is a `ThreadPoolTaskScheduler` with **one** `scheduling-` thread, so all jobs run one at a time and a long job delays the others. `fixedRate` plans each run from the start of the previous one, `fixedDelay` from its end, and `cron` (six fields, seconds first) computes the next matching time after each run ends. One trigger never overlaps itself: an overrunning fixed-rate job runs its late periods back to back, and a cron job skips the firings it missed. An exception is logged and the schedule continues. On three pods every pod runs every job, three times over, unless a lock (ShedLock or similar) or a dedicated worker ensures one.

**Full explanation.** *How a method becomes a job.* `@EnableScheduling` registers `ScheduledAnnotationBeanPostProcessor`, which maps `fixedRate` and `fixedDelay` (milliseconds unless `timeUnit` says otherwise, with an optional `initialDelay`) to `scheduleAtFixedRate` and `scheduleWithFixedDelay`, and `cron` to a trigger [Doc: Spring Framework 7.0.10 reference, Task Execution and Scheduling](https://docs.spring.io/spring-framework/reference/integration/scheduling.html). Without `@EnableScheduling` the annotations do nothing, as with `@Async` ([Q13.24](#q13-24)).

*On which threads.* Spring looks for a unique `TaskScheduler` bean, then one named `taskScheduler`, then a `ScheduledExecutorService` bean, and otherwise creates a single-thread executor [Src: spring-context 7.0.10, TaskSchedulerRouter](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/config/TaskSchedulerRouter.java). Boot supplies `taskScheduler` when you defined none: a `ThreadPoolTaskScheduler` with `spring.task.scheduling.pool.size` 1 and the prefix `scheduling-` [Src: spring-boot-autoconfigure 4.1.2, TaskSchedulingProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskSchedulingProperties.java). In the lab, a job blocked in its first run keeps the other job's count at 0 until it is released, and with `pool.size=2` the other job runs meanwhile [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java). `@Scheduled(scheduler = "name")` [Added in Spring Framework 6.1] sends one job to a specific `TaskScheduler` or `ScheduledExecutorService` bean [Src: spring-context 7.0.10, Scheduled](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/annotation/Scheduled.java). [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)'s Production scenario is the incident this causes.

*The three kinds of trigger.*

| | Next run planned from | When a run overruns | Basis |
|---|---|---|---|
| `fixedRate` | the planned start of the previous run | the late runs start as soon as the current one ends, back to back; never two at once | [Lab: FixedRateVsFixedDelayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/FixedRateVsFixedDelayTest.java) [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java) |
| `fixedDelay` | the end of the previous run | cannot overrun: the delay starts when the run ends | [Lab: FixedRateVsFixedDelayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/FixedRateVsFixedDelayTest.java) |
| `cron` | the completion of the previous run, to the next time that matches | firings missed while the run was still going are skipped | [Src: spring-context 7.0.10, CronTrigger](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/support/CronTrigger.java) |

The fixed forms go to the JDK `ScheduledThreadPoolExecutor`, whose periodic tasks never run concurrently with themselves ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer), [Q13.14](#q13-14)); in the lab a `fixedRate = 10` job whose first run lasts far longer never had two runs in flight, even with two scheduler threads [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java). A cron expression is built with `new CronTrigger(cron)` (or with the `zone` attribute's time zone), the lenient form that is "rescheduled after every task based on the completion time", whose Javadoc warns that "original trigger firings may be skipped if the previous task is still running" [Src: spring-context 7.0.10, ScheduledAnnotationBeanPostProcessor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/annotation/ScheduledAnnotationBeanPostProcessor.java) [Src: spring-context 7.0.10, CronTrigger](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/support/CronTrigger.java). Spring's cron format is not the Unix crontab one: it has six fields, "second, minute, hour, day of month, month, day of week", a five-field expression fails with "Cron expression must consist of 6 fields", and macros such as `@daily` and `@hourly` are accepted [Src: spring-context 7.0.10, CronExpression](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/support/CronExpression.java); so `"0 0 2 * * *"` is 02:00:00 every day, in the server's default time zone unless `zone` says otherwise, and `"-"` disables a cron job (useful from a property) [Src: spring-context 7.0.10, Scheduled](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/annotation/Scheduled.java). Several `@Scheduled` annotations on one method are separate triggers and may overlap [Doc: Spring Framework 7.0.10 reference, Task Execution and Scheduling](https://docs.spring.io/spring-framework/reference/integration/scheduling.html).

*Exceptions.* Spring wraps each periodic task in an error-handling runnable that logs the exception at error level and suppresses it, so the schedule continues; in the lab a job that throws on its first run keeps running [Src: spring-context 7.0.10, TaskUtils](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/support/TaskUtils.java) [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java). A bare `ScheduledExecutorService` does the opposite: one exception silently ends the periodic task ([Q06.13](06-java-exceptions-strings-io.md#q06-13)).

*Several pods.* Nothing in `@Scheduled` knows about other instances: each pod's scheduler fires every job, so three pods send three nightly reports and run three overlapping purges (ledger rows spring-pdf-02-08, architect-md-01-20). The options, which [21](21-spring-boot-actuator-and-operations.md) covers, are a lock in a shared store taken at the start of each run (ShedLock and similar), a single dedicated worker deployment for jobs, or the platform's job scheduler (a Kubernetes `CronJob`) calling the work; whatever the choice, the job itself should be idempotent, because locks expire and runs get retried.

**Follow-ups an interviewer will ask.**
- *How do you stop a slow job from delaying the others?* Raise `spring.task.scheduling.pool.size` to the number of jobs that may run at once, or better, keep the scheduler for triggering only and hand the long work to its own bounded executor, so a slow job cannot hold the trigger thread [Lab: BootSchedulerTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s10/BootSchedulerTest.java). Measure each job's lag (actual start minus planned start).
- *What if I want a job to never run twice even across a restart?* The scheduler keeps no state across restarts: a fixed-rate job starts again after its `initialDelay`, and a cron job at its next matching time. Record the last successful run in a store and make the job check it, or use a persistent scheduler (Quartz with a job store); that is a design choice of [21](21-spring-boot-actuator-and-operations.md)'s topic, not of `@Scheduled`.
- *`fixedRate` or `fixedDelay` for a cache refresh that usually takes 30 s of a 5-minute period?* `fixedDelay`, unless the refresh must happen on a fixed clock: after a slow run, `fixedRate` runs the missed periods back to back and hammers the source just when it is slow, while `fixedDelay` always leaves the full gap after each run [Lab: FixedRateVsFixedDelayTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s06/FixedRateVsFixedDelayTest.java) ([Q13.14](#q13-14)).

**Trap to avoid.** "Each `@Scheduled` method runs on its own thread, and `fixedRate` starts a new run every period even if the last one is still going." Boot gives all jobs one thread, one trigger never overlaps itself, and a cron job skips what it missed instead of catching up.

</details>

<a id="q13-27"></a>
### Q13.27 · Bug hunt · Log lines from async work lose the request ID and `@Async` code sees no user: find where the context is lost and fix it
<!-- ledger: security-jpa-md-04-12, architect-md-05-23 -->

A payments service puts the request ID into SLF4J's MDC in a servlet filter, and the current tenant and user into a `ThreadLocal`-backed holder (in a Spring Security application, `SecurityContextHolder`, which is `ThreadLocal`-based by default). The fraud check was moved into this bean, and since then its log lines have no request ID and its audit entries have no user. Boot's auto-configured executor is used, with no other task-execution configuration. Find every place the context is lost.

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13_27FraudCheck.java
    @Async
    public CompletableFuture<List<Seen>> check(String paymentId) {
        Seen inCheck = here();
        return CompletableFuture.supplyAsync(() -> List.of(inCheck, score(paymentId)));
    }

    static Seen score(String paymentId) {
        return here();
    }

    static Seen here() {
        return new Seen(Thread.currentThread().getName(), MDC.get("requestId"), RequestTenant.current());
    }
```

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** Two hand-offs, two losses. The `@Async` call moves the method to a `task-` thread, and nothing copies the MDC or the holder onto it, because Boot's executor has no `TaskDecorator` until you declare one. Inside, `supplyAsync` without an executor moves the scoring step to the common `ForkJoinPool`, which no Spring decorator ever reaches. The fix: `TaskDecorator` beans that capture the caller's MDC and context in `decorate` and restore and then reinstate them around the task (Boot applies every such bean to its executor), and no executor-less hop: run the step in the method, or pass an executor that propagates. For the security context, a `DelegatingSecurityContextRunnable` decorator, never `MODE_INHERITABLETHREADLOCAL`.

**Full explanation.** Every one of these contexts is stored per thread ([11 §11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal)): the MDC is a per-thread map held by the logging backend [Src: slf4j-api 2.0.20, MDC](https://github.com/qos-ch/slf4j/blob/v_2.0.20/slf4j-api/src/main/java/org/slf4j/MDC.java), and `SecurityContextHolder`'s default strategy is `MODE_THREADLOCAL` [Src: spring-security-core 7.1.2, SecurityContextHolder](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/core/context/SecurityContextHolder.java). So the question is where the code changes thread.

*Bug 1: the `@Async` hand-off copies nothing.* The proxy submits the call to `applicationTaskExecutor`, whose `task-` thread has an empty MDC and an empty holder. `@Async` copies no context by itself [Src: spring-security-core 7.1.2, DelegatingSecurityContextAsyncTaskExecutor](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/task/DelegatingSecurityContextAsyncTaskExecutor.java). In the lab, with the request ID and tenant set on the caller, the method sees `null` for both on its `task-` thread [Lab: Q13OutputsTest.q13_27_reviewedCodeLosesTheContext](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java).

*Bug 2: the executor-less `supplyAsync` hops to the default pool.* `supplyAsync(supplier)` runs on the default async executor, the common `ForkJoinPool` in Java 25 ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)), so the scoring step runs on a `ForkJoinPool.commonPool-worker-` thread. A `TaskDecorator` applies only inside the `ThreadPoolTaskExecutor` it is set on [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java). In the lab, after adding decorator beans for the MDC and the tenant, the `@Async` method sees `req-7` and `acme`, and the scoring step on the common pool still sees `null` for both [Lab: Q13OutputsTest.q13_27_decoratorsDoNotReachTheDefaultPool](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). It is the single undecorated hop of [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces), after which even decorated stages capture emptiness [Lab: CompletableFutureContextTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/CompletableFutureContextTest.java). (The `inCheck` value is computed before the hop, so it is not the one affected; only what runs inside the supplier is.) The same hop also puts a blocking scoring call on the JVM-wide common pool ([Q13.17](#q13-17)).

*Why "set the inheritable mode" is not the fix.* `MODE_INHERITABLETHREADLOCAL` and `InheritableThreadLocal` copy values when a thread is *created*; a pool thread keeps the context of the request that created it for every later task [Lab: InheritableThreadLocalTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m11/s11/InheritableThreadLocalTest.java). That turns "no user" into "the wrong user", [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)'s Production scenario.

The fix:
1. **Decorator beans for the executor.** A `TaskDecorator` runs `decorate` inside `execute`, on the submitting thread, which is the only place the request's context is visible; the `Runnable` it returns installs the captured values on the worker and in `finally` puts back what the worker had, not `clear()`, so a task run on the caller by `CallerRunsPolicy` keeps the caller's own context [Lab: SnapshotExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/SnapshotExecutorTest.java). Boot applies every `TaskDecorator` bean to its executor, composing several in order [Src: spring-boot-autoconfigure 4.1.2, TaskExecutorConfigurations](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutorConfigurations.java) [Lab: TaskDecoratorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/TaskDecoratorTest.java). For the security context, a decorator that returns `new DelegatingSecurityContextRunnable(task)` captures it at the same point, or `propagate-context` with Micrometer's context-propagation library carries every registered context at once; the property alone does nothing without that library [Lab: TaskDecoratorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/TaskDecoratorTest.java).
2. **No executor-less hop.** The method already runs off the request thread, so the scoring step can simply run in it. In the lab, the fixed bean with the two decorator beans sees the request ID and the tenant in both steps, on the same `task-` thread [Lab: Q13OutputsTest.q13_27_fixedCodeKeepsTheContext](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13OutputsTest.java). If a real hop is needed, pass an executor that propagates and that is *not* the one the `@Async` method occupies, or the nested wait can starve it ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)).
3. **Better still for the audit entry, an argument.** Pass the acting user's ID into `check` explicitly: an argument cannot be lost between threads. Keep propagation for cross-cutting values (the request ID, tracing).

**Code.**

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/outputs/Q13_27FraudCheckFixed.java
    @Async
    public CompletableFuture<List<Seen>> check(String paymentId) {
        Seen inCheck = Q13_27FraudCheck.here();
        return CompletableFuture.completedFuture(List.of(inCheck, Q13_27FraudCheck.score(paymentId)));
    }
```

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/MdcTaskDecorator.java
    // Spring calls decorate inside execute, on the submitting thread: this copy is the caller's MDC.
    @Override
    public Runnable decorate(Runnable task) {
        Map<String, String> callerMdc = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> workerMdc = MDC.getCopyOfContextMap();
            install(callerMdc);
            try {
                task.run();
            } finally {
                install(workerMdc);
            }
        };
    }
```

**Follow-ups an interviewer will ask.**
- *Why capture in `decorate` and not at the start of `run`?* `run` executes on the worker, whose thread-locals are empty or belong to an earlier request ([Q11.28](11-concurrency-threads-and-jmm.md#q11-28)); only `decorate` runs on the caller. Capturing in `run` is the first failure mode of [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces).
- *Are request-scoped beans propagated by the decorator too?* No. A request-scoped bean is bound to the request's thread by Spring ([15](15-spring-ioc-and-bean-lifecycle.md), ledger row security-jpa-md-04-12), and the transaction is bound the same way ([Q17.29](17-spring-transactions.md#q17-29)); pass the values the task needs as arguments instead.
- *And the trace that ends at the controller?* The current span is one more thread-bound context: OpenTelemetry's `Context.taskWrapping(executor)`, or Micrometer Observation's accessor through `ContextPropagatingTaskDecorator`, carries it across the same hand-off ([45](45-opentelemetry.md), ledger row architect-md-05-23).

**Trap to avoid.** Fixing only the `@Async` executor and declaring victory. Every hand-off is a separate submission, and one executor-less `supplyAsync`, parallel stream or library pool in the chain loses the context again for everything after it.

</details>

<a id="q13-28"></a>
### Q13.28 · Production scenario · A partner API slows from 100 ms to 10 s and the whole service stops answering, including endpoints that never call it
<!-- ledger: architect-md-02-11, microservices-pdf-02-01, data-storage-md-01-21 -->

*As the interviewer frames it:* "Our checkout service runs on Spring MVC with the default Tomcat settings. One endpoint, `/shipping-quote`, calls a partner API synchronously through a shared `ThreadPoolExecutor` of 50 threads with an unbounded queue, and waits up to 30 s for the answer. It gets about 20 requests per second. At 14:05 the partner's latency went from 100 ms to 10 s. Within a couple of minutes every endpoint, including `/health` and `/cart`, which never call the partner, was timing out, CPU was at 5%, and there were no errors in our logs until the load balancer started returning 504s. What happened, how do you prove it, and what do you change?"

<details>
<summary>Answer</summary>

**Short answer (30 seconds).** By Little's Law, 20 requests per second at 10 s keep 200 calls in flight: the 50-thread partner pool filled in seconds, its unbounded queue grew, and each `/shipping-quote` request held a Tomcat thread for up to 30 s waiting on its future. Tomcat has 200 worker threads by default, and they are shared by every endpoint, so after about ten seconds all of them were waiting on partner calls and `/cart` and `/health` queued behind them. CPU is low because everything waits. Prove it with a thread dump grouped by pool, the pools' active and queue metrics, and the partner's latency histogram; fix it with a client timeout on the call, a small bounded pool (a bulkhead) for the partner that rejects instead of queueing, a short caller deadline with a fallback, and a circuit breaker.

**Full explanation.** *What the symptoms say.* Endpoints that do not call the partner slowed at the same time as the partner, so something shared sits between them. Low CPU with everything slow says the threads wait rather than work, and no errors says nothing times out before the load balancer does. [§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules) gives the three faults with this face; the timing points at the third, a slow downstream on a shared pool.

*Hypotheses, ranked.*
1. **The partner's latency saturated shared threads.** Threads busy with partner calls = call rate × call duration: 20 per second at 100 ms is 2 threads, at 10 s it is 200 [Lab: SlowDownstreamTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/SlowDownstreamTest.java). The 50-thread pool is full after 2.5 s, and with an unbounded queue it accepts every further call [Lab: UnboundedQueueTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s04/UnboundedQueueTest.java), so callers wait in the queue as well as on the partner. Each of those callers is a Tomcat thread parked on the future for up to 30 s, and Tomcat's worker pool defaults to 200 threads (`server.tomcat.threads.max`) [Src: spring-boot-tomcat 4.1.2, TomcatServerProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/module/spring-boot-tomcat/src/main/java/org/springframework/boot/tomcat/autoconfigure/TomcatServerProperties.java): at 20 new waiting requests per second it is exhausted in about 10 s, and from then on every request, whatever its endpoint, waits for a Tomcat thread. The lab shows the mechanism at small scale: on one shared pool, fast work queues behind slow calls until they return, while with a pool per dependency the fast pool keeps completing [Lab: PoolIsolationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s05/PoolIsolationTest.java). That is the bulkhead argument (ledger row microservices-pdf-02-01, [42](42-resilience-patterns.md)).
2. **A thread-starvation deadlock** triggered by the extra load: tasks of one pool waiting on tasks queued to the same pool. It would show every thread of *one* pool parked on a `FutureTask` of its own pool, completions at zero, and the partner's latency would not explain it ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules), [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java)).
3. **Plain exhaustion from a traffic spike.** The request rate would have risen at 14:05, and the threads would be `RUNNABLE` in the service's own code with CPU rising.

*The evidence that decides* ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)'s table).
- **Thread dumps grouped by pool name, state and first frame** ([10 §7](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention), [Q10.18](10-jvm-performance-and-troubleshooting.md#q10-18)): 50 partner-pool threads `RUNNABLE` in a socket read under the partner's client, and about 200 `http-nio-…-exec-` threads `WAITING` or `TIMED_WAITING` in `FutureTask.get` under the shipping-quote controller, unchanged across three dumps taken seconds apart. §12's `ThreadsByPool` does the grouping in one line per group [Lab: ThreadStarvationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/ThreadStarvationTest.java).
- **Pool metrics**: the partner pool at active = max with its queue size and queue wait climbing from 14:05 [Lab: SlowDownstreamTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/SlowDownstreamTest.java); Tomcat's busy threads at 200 of 200 a few seconds later.
- **The partner's latency histogram** from the client's metrics or traces ([44](44-observability-logging-metrics-slos.md)), rising first at 14:05, with the request rate flat; this rules out hypothesis 3, and the partner frames in the dump rule out hypothesis 2.
- **Access logs**: `/cart` and `/health` requests whose latency is all queueing (time to first byte equal to total, no work logged), which shows they waited for a thread, not for their own dependencies.

*Fix*, in the order that restores service:
- **A timeout on the partner call itself** (connect and read timeouts on the HTTP client, about the partner's normal p99 plus margin), because only the call's own timeout gives the thread back; a caller timeout (`get(30 s)`, `orTimeout`) leaves the call running. In the lab, two calls that never answer, each behind `orTimeout(100 ms)`, fail their callers and still hold both pool threads; with a 100 ms timeout on the call, the threads return and a fast task runs while the partner is still silent [Lab: SlowDownstreamTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s12/SlowDownstreamTest.java).
- **A bulkhead for the partner**: a small pool sized for its normal load (Little's Law at the timeout, not at the outage's latency), a bounded queue, and rejection instead of waiting ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure), [Q13.11](#q13-11)'s `partnerCallsAfter`), so when the partner slows, only shipping quotes fail fast and the Tomcat threads are not held.
- **A short caller deadline with a fallback**: the controller waits at most, say, 500 ms and answers with a cached or default shipping estimate ([Q13.23](#q13-23), [Q13.22](#q13-22)).
- **A circuit breaker** that stops calling the partner while it is failing and probes for recovery, so the service stops sending work that will time out ([42](42-resilience-patterns.md)).
- **Health checks that do not share the business pool's fate in a misleading way**: restarting pods whose liveness probe queues behind partner calls hides the evidence and moves the load to the other pods ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)'s operations notes).

*Prevention and monitoring.* Alert on saturation per pool (active = max for more than a few seconds, queue wait, rejections) and on the dependency's latency, not on CPU, which stays low in all three faults; a latency budget per dependency with its timeout written in configuration; a load test with each dependency slowed to ten times its latency. Two framings connect this to the system level: collapse at load is saturation of a shared resource (ledger row architect-md-02-11, [54](54-architect-production-scenarios.md)), and the slow degradation of services "after hours" often has the same shape, with queues and threads that accumulate without a bound until something gives (ledger row data-storage-md-01-21).

**Code.**

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m13/outputs/Q13_11.java
    // After: at most maxConcurrentCalls threads (the partner's concurrency quota), a queue sized from the latency
    // budget, and every call beyond both shed by a policy that counts it and cancels its Future (M13 §4).
    public static ThreadPoolExecutor partnerCallsAfter(int maxConcurrentCalls, int queueCapacity, SheddingPolicy shed) {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                maxConcurrentCalls,
                maxConcurrentCalls,
                30,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().name("partner-calls-", 1).factory(),
                shed);
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }
```

**Follow-ups an interviewer will ask.**
- *Why not raise Tomcat's `threads.max` to 1,000?* It moves the cliff: at 20 requests per second waiting 30 s, 600 threads are held, and a slower partner or a retry storm needs more; meanwhile each extra thread adds memory and more concurrent calls to a partner that is already failing. The bound must follow the partner's capacity, not its latency ([Q13.11](#q13-11)'s trap).
- *Would virtual threads have saved `/cart`?* With `spring.threads.virtual.enabled=true`, Tomcat's worker-thread limit does not apply ("doesn't have an effect if virtual threads are enabled") [Src: spring-boot-tomcat 4.1.2, TomcatServerProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/module/spring-boot-tomcat/src/main/java/org/springframework/boot/tomcat/autoconfigure/TomcatServerProperties.java), so `/cart` would not wait for a platform thread. The partner calls would still pile up without a bound, in the partner pool's queue or, with a virtual thread per call, as thousands of concurrent connections to the partner; the timeout and the bulkhead, as a semaphore, are still needed ([14](14-concurrency-virtual-threads.md)).
- *The partner recovered at 14:20, but the service took another ten minutes to recover. Why?* The unbounded queue still held thousands of calls whose callers had long gone; the pool worked through them at the partner's recovered rate, doing work nobody would read, while new requests waited behind them. A bounded queue, a queue-age limit, or cancelling calls whose caller timed out prevents the slow recovery ([§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)).

**Trap to avoid.** Looking for the fault in the endpoints that were slow. `/cart` and `/health` were only queueing for threads that a different endpoint's dependency held; restarting, scaling out or tuning them treats the victims, and the cause is a shared pool with no timeout and no bound between the service and its slowest dependency.

</details>

## Hands-on exercises

<a id="ex13-1"></a>
### Exercise 13.1 · A bounded, observable executor factory

**Problem.** A checkout service has grown a dozen `Executors.newFixedThreadPool(n)` calls, one per feature. Every one of them has an unbounded queue, so its maximum and its rejection policy never act ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)); every thread is called `pool-N-thread-M`, so a thread dump cannot say which feature is stuck; a task handed to `execute` that throws prints a stack trace on `System.err` and nothing else; and when a pool does fill up, nobody finds out. Write the one factory every team must now use: `BoundedExecutors.create(PoolSpec, PoolListener)`, where `PoolSpec` is a record of name, core size, maximum size, queue capacity, keep-alive and overflow strategy. It returns a `ManagedPool` handle with `execute`, `submit`, `snapshot()` and `shutdownGracefully(Duration)`.

**Constraints.**
- Plain `java.util.concurrent` on Java 25, no Spring. The pool is a `ThreadPoolExecutor`, and its queue is always bounded: the spec has no way to ask for an unbounded one.
- Two overflow strategies, `REJECT` and `CALLER_RUNS`; adding a third must not change the factory.
- The handle does not expose the `ThreadPoolExecutor`: no caller can resize it, replace its queue or swap its rejection handler.
- No `Thread.sleep`, in the solution or the tests; every wait has a bound.
- STYLE-GUIDE §7.1: small methods, at most 4 dependencies per class, a named pattern instead of a long class.

**Acceptance criteria.**
- [ ] (1) Every worker thread is named `<name>-<n>` and carries an uncaught-exception handler that reports to the listener, with the pool name and the worker.
- [ ] (2) With latch-blocked tasks, 32 concurrent submitters never push the pool past its maximum threads or its queue past its capacity; every other task is rejected (`@RepeatedTest`).
- [ ] (3) `REJECT` throws a domain `PoolSaturatedException` carrying the pool name and counts; `CALLER_RUNS` runs the task on the submitting thread (thread identity); every rejection is counted, including a submission after shutdown, which both strategies refuse without running it.
- [ ] (4) A task that throws from `execute` is reported once to the listener, and the pool keeps its size: the worker is replaced.
- [ ] (5) `snapshot()` returns active, queued, completed and rejected counts that add up to the submissions after all tasks finish, and also while every task is blocked; a task that failed counts as completed.
- [ ] (6) `shutdownGracefully(Duration)` returns `true` (`finishedInTime`) when the queued work finishes in time; otherwise it calls `shutdownNow` and returns the never-started tasks, with their futures cancelled and no thread left alive (bounded check). A caller interrupted while waiting stops the pool at once and keeps its interrupt status.

<details><summary>Hint 1</summary>

Follow an exception from an `execute`d task: `runWorker` passes it to `afterExecute`, rethrows it, the worker ends, and the exception leaves the thread, where the thread's uncaught-exception handler receives it. A `submit`ted task's exception never gets that far: its `FutureTask` stores it ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)). If the handler reports and `afterExecute` reports too, every `execute` failure is reported twice. Pick one hook.

</details>

<details><summary>Hint 2</summary>

The pool calls its `RejectedExecutionHandler` in two situations: the pool is full, and the pool is shut down ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). One handler can count both and ask `pool.isShutdown()` to tell them apart. The pool counts neither submissions nor rejections itself, so the handle counts submissions and the handler counts rejections.

</details>

<details><summary>Worked solution</summary>

**Approach.** Each constraint becomes one small piece, and the factory only wires them together:

1. **The queue.** The factory always builds an `ArrayBlockingQueue` of the spec's capacity. With a bounded queue, `execute` follows [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)'s order, core threads, then the queue, then threads up to the maximum, then rejection, so every number in the spec takes effect. `ThreadPoolExecutor` and `ArrayBlockingQueue` already refuse impossible numbers (a maximum below the core size, a capacity below 1) with `IllegalArgumentException` [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html) [Doc: Java 25 API, ArrayBlockingQueue](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ArrayBlockingQueue.html), so `PoolSpec` checks only what they cannot: a non-blank name and a strategy.
2. **The threads.** A `Thread.ofPlatform().name(name + "-", 1)` factory names the workers ([§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads)) and gives each one the same uncaught-exception handler, which forwards to the listener; a builder's factory "is safe for use by multiple concurrent threads" [Doc: Java 25 API, Thread.Builder](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.Builder.html). That handler is the only reporting hook, which answers Hint 1: only `execute` failures reach it, once each. A `submit` failure belongs to whoever holds the `Future`.
3. **Overflow.** One handler, `CountingRejection`, counts every refusal first, then refuses for good when the pool is shut down, or hands the task to the strategy when the pool is full. The strategies are the constants of an enum with one abstract method: the Strategy pattern, so a third strategy is a new constant, not a new branch in the factory.
4. **The handle.** `ManagedPool` counts submissions before the pool sees them, reads the counters into a `PoolStats` record, and stops the pool with [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)'s two-phase shutdown.

The factory is the whole wiring:

```java
package dev.interview.concurrency.m13.ex1;

import java.lang.Thread.UncaughtExceptionHandler;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// The one place a service builds its pools (Ex13.1): a Factory that turns a PoolSpec into a ThreadPoolExecutor whose
// every setting takes effect, and hides it behind a ManagedPool. Each choice here is one rule of M13 §1 to §4: a
// bounded queue, so the maximum and the overflow strategy are reachable; named workers, so a thread dump says which
// pool a thread belongs to; an uncaught-exception handler, so an execute()d task that throws reaches the listener
// instead of System.err; and a counting rejection handler, so overload is visible.
public final class BoundedExecutors {

    private BoundedExecutors() {}

    public static ManagedPool create(PoolSpec spec, PoolListener listener) {
        CountingRejection rejections = new CountingRejection(spec.name(), spec.overflow());
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                spec.core(),
                spec.max(),
                spec.keepAlive().toNanos(),
                TimeUnit.NANOSECONDS,
                new ArrayBlockingQueue<>(spec.queueCapacity()),
                workers(spec.name(), listener),
                rejections);
        return new ManagedPool(spec.name(), pool, rejections);
    }

    // Workers <name>-1, <name>-2, ... Non-daemon, as M13 §2 recommends: the JVM does not exit while a worker lives,
    // so the pool's owner must shut it down, and a pool nobody stops is noticed instead of losing work silently.
    private static ThreadFactory workers(String name, PoolListener listener) {
        UncaughtExceptionHandler report = (worker, failure) -> listener.taskFailed(name, worker, failure);
        return Thread.ofPlatform()
                .name(name + "-", 1)
                .daemon(false)
                .uncaughtExceptionHandler(report)
                .factory();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex1/BoundedExecutors.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex1/BoundedExecutors.java)</sub>

The strategies, and the handler that counts before it delegates. Counting in the handler rather than in each strategy means a new strategy cannot forget to count, and a `CALLER_RUNS` task is counted before it runs, so one that throws is still counted:

```java
package dev.interview.concurrency.m13.ex1;

import java.util.concurrent.ThreadPoolExecutor;

// What a saturated pool does with one more task (Ex13.1): the Strategy pattern, one constant per choice. It is called
// only while the pool is running, with every thread busy and the queue full; a pool that is shut down refuses the
// task before any strategy is asked (CountingRejection).
public enum OverflowStrategy {

    // Fail fast: the caller learns at once that this pool is full and can shed, degrade or answer 503 (M13 §4).
    REJECT {
        @Override
        void overflow(Runnable task, ThreadPoolExecutor pool, String name, long rejection) {
            throw new PoolSaturatedException(
                    name,
                    pool.getPoolSize(),
                    pool.getMaximumPoolSize(),
                    pool.getQueue().size(),
                    rejection);
        }
    },

    // Back-pressure: the submitting thread runs the task itself, so it cannot submit more until the task is done
    // (M13 §4). Only for callers that may be slowed down: never a request thread with a latency budget.
    CALLER_RUNS {
        @Override
        void overflow(Runnable task, ThreadPoolExecutor pool, String name, long rejection) {
            task.run();
        }
    };

    abstract void overflow(Runnable task, ThreadPoolExecutor pool, String name, long rejection);
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex1/OverflowStrategy.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex1/OverflowStrategy.java)</sub>

```java
package dev.interview.concurrency.m13.ex1;

import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.LongAdder;

// The pool's RejectedExecutionHandler (Ex13.1): counts every task the pool refuses, then either refuses it for good
// (the pool is shut down) or hands it to the overflow strategy (the pool is full). Counting first means no strategy
// can forget to count, and a CALLER_RUNS task is counted before it runs, so a task that throws is counted too.
final class CountingRejection implements RejectedExecutionHandler {

    private final String poolName;
    private final OverflowStrategy strategy;
    private final LongAdder rejected = new LongAdder();

    CountingRejection(String poolName, OverflowStrategy strategy) {
        this.poolName = poolName;
        this.strategy = strategy;
    }

    @Override
    public void rejectedExecution(Runnable task, ThreadPoolExecutor pool) {
        rejected.increment();
        if (pool.isShutdown()) {
            // No strategy applies: running it on the caller would do work after the owner asked the pool to stop.
            throw new RejectedExecutionException("pool " + poolName + " is shut down");
        }
        strategy.overflow(task, pool, poolName, rejected.sum());
    }

    long rejected() {
        return rejected.sum();
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex1/CountingRejection.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex1/CountingRejection.java)</sub>

`PoolSaturatedException` extends `RejectedExecutionException`, so code written against the `Executor` contract still catches it; its message, `pool reports is saturated: 1 of 1 threads, 1 queued; rejection 1`, is enough on its own in a log line ([PoolSaturatedException](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex1/PoolSaturatedException.java)).

The handle, and the record it reads the counters into:

```java
package dev.interview.concurrency.m13.ex1;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

// The handle BoundedExecutors returns (Ex13.1): the two ways to hand in work, one reading of the counters, and one
// way to stop. It keeps the ThreadPoolExecutor to itself, so no caller can resize it, swap its queue or replace its
// rejection handler, and every submission passes through the one counter the accounting in PoolStats needs.
public final class ManagedPool implements Executor {

    private final String name;
    private final ThreadPoolExecutor pool;
    private final CountingRejection rejections;
    private final LongAdder submitted = new LongAdder();

    ManagedPool(String name, ThreadPoolExecutor pool, CountingRejection rejections) {
        this.name = name;
        this.pool = pool;
        this.rejections = rejections;
    }

    // Counted before the pool sees the task, so a rejected task is a submission too.
    @Override
    public void execute(Runnable task) {
        submitted.increment();
        pool.execute(task);
    }

    public <T> Future<T> submit(Callable<T> task) {
        submitted.increment();
        return pool.submit(task);
    }

    public PoolStats snapshot() {
        return new PoolStats(
                name,
                submitted.sum(),
                pool.getPoolSize(),
                pool.getLargestPoolSize(),
                pool.getActiveCount(),
                pool.getQueue().size(),
                pool.getCompletedTaskCount(),
                rejections.rejected());
    }

    // The two-phase shutdown of M13 §2: no new work, a grace period for the running and queued tasks; then interrupt
    // the running ones, drain the queue, cancel the drained Futures so nobody waits on them forever, and give the
    // workers the same grace period to end.
    public ShutdownOutcome shutdownGracefully(Duration grace) {
        pool.shutdown();
        try {
            if (awaitTermination(grace)) {
                return ShutdownOutcome.inTime();
            }
            List<Runnable> neverStarted = stopNow();
            return new ShutdownOutcome(false, awaitTermination(grace), neverStarted);
        } catch (InterruptedException e) {
            List<Runnable> neverStarted = stopNow(); // our caller is being stopped: stop the pool, do not wait
            Thread.currentThread().interrupt();
            return new ShutdownOutcome(false, pool.isTerminated(), neverStarted);
        }
    }

    public String name() {
        return name;
    }

    private boolean awaitTermination(Duration grace) throws InterruptedException {
        return pool.awaitTermination(grace.toNanos(), TimeUnit.NANOSECONDS);
    }

    private List<Runnable> stopNow() {
        List<Runnable> neverStarted = pool.shutdownNow();
        for (Runnable task : neverStarted) {
            if (task instanceof Future<?> future) { // a submit()ted task: complete its Future as cancelled
                future.cancel(false);
            }
        }
        return neverStarted;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex1/ManagedPool.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex1/ManagedPool.java)</sub>

```java
package dev.interview.concurrency.m13.ex1;

// One reading of a ManagedPool (Ex13.1). Every submission ends in exactly one of four places: running (active),
// waiting (queued), finished on a worker, successfully or not (completed), or refused (rejected, which includes the
// tasks a CALLER_RUNS pool handed back to their caller). The values are read one after another, not atomically,
// so the four add up to the submissions only while nothing in the pool moves: every task blocked, or the pool
// terminated (M13 §3).
public record PoolStats(
        String name,
        long submitted,
        int poolSize,
        int largestPoolSize,
        int active,
        int queued,
        long completed,
        long rejected) {

    public long accountedFor() {
        return active + queued + completed + rejected;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex1/PoolStats.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex1/PoolStats.java)</sub>

Two details of `ThreadPoolExecutor.runWorker` make the accounting and the replacement work, and both are in its source [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java):

- *A failed task counts as completed.* The worker's `completedTasks++` sits in a `finally` around the task, so it runs when the task threw as well, and `processWorkerExit` adds the dying worker's count to the pool's total. A task that `CALLER_RUNS` handed back never reaches a worker, so it is counted only as rejected. Each submission therefore ends in exactly one of active, queued, completed or rejected. Because each getter reads separately, the four add up only while nothing moves ([§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)'s `PoolSnapshot` caveat): with every task blocked, or after termination.
- *The replacement exists before the report.* When a task throws, `processWorkerExit(w, true)` removes the worker and calls `addWorker(null, false)` inside `runWorker`'s `finally`, while the exception is still on its way out of the thread's `run`. Only after `run` has ended does the thread dispatch the exception to its handler (`Thread.dispatchUncaughtException`) [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java). So when the listener hears of the failure, the pool is already back to its size. The listener runs on the dying thread, and an exception it throws "will be ignored by the Java Virtual Machine" [Doc: Java 25 API, Thread.UncaughtExceptionHandler](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Thread.UncaughtExceptionHandler.html): the report is lost, but the pool does not suffer.

The test for criterion 4 shows the replacement by name: after `jobs-1` or `jobs-2` dies, the next two blocked tasks run on the survivor and on a new `jobs-3`:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex1/BoundedExecutorsTest.java
    @RepeatedTest(20)
    @DisplayName("Ex13.1 · (4) a task that throws from execute is reported once and its worker is replaced: the pool"
            + " keeps its size and the next worker is <name>-3")
    void failingTaskIsReportedOnceAndItsWorkerReplaced() throws Exception {
        ManagedPool pool = create("jobs", 2, 2, 4, REJECT);
        CountDownLatch release = new CountDownLatch(1);
        try {
            pool.submit(() -> "warm-up").get(BOUND.toNanos(), TimeUnit.NANOSECONDS); // starts jobs-1
            pool.submit(() -> "warm-up").get(BOUND.toNanos(), TimeUnit.NANOSECONDS); // below core: starts jobs-2
            IllegalStateException boom = new IllegalStateException("boom");
            AtomicReference<Thread> failedOn = new AtomicReference<>();

            pool.execute(() -> {
                failedOn.set(Thread.currentThread());
                throw boom;
            });
            listener.awaitReports(1, BOUND);
            // processWorkerExit starts the replacement before the dying thread's handler runs
            assertThat(pool.snapshot().poolSize()).isEqualTo(2);
            Thread dead = failedOn.get();
            Awaitility.await().atMost(BOUND).until(() -> !dead.isAlive());

            BlockingTask one = new BlockingTask(release);
            BlockingTask two = new BlockingTask(release);
            pool.execute(one);
            pool.execute(two);
            one.awaitStarted();
            two.awaitStarted();
            String survivor = dead.getName().equals("jobs-1") ? "jobs-2" : "jobs-1";
            assertThat(List.of(one.threadName(), two.threadName())).containsExactlyInAnyOrder(survivor, "jobs-3");
        } finally {
            release.countDown();
            closeAndAssertTerminated(pool);
        }
        assertThat(listener.reports()).hasSize(1); // once, even after the pool has terminated
        assertThat(listener.reports().getFirst().failure()).hasMessage("boom");
    }
```

**How each criterion is met.**
- (1) `workersAreNamedAndReportToTheListener` holds two tasks on a latch and finds them on `orders-1` and `orders-2`; then an `execute`d task throws, and the single report carries `orders`, the very thread the task ran on (named `orders-1` or `orders-2`, not a daemon) and the same exception instance [Lab: BoundedExecutorsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex1/BoundedExecutorsTest.java).
- (2) `neverExceedsMaxThreadsOrQueueCapacity` (20 repetitions) releases 32 threads through one barrier, each executing one blocked task into a pool of core 2, maximum 4 and queue 4. Each time the outcome is the same: 4 threads, a largest pool size of 4 (the high-water mark, "the largest number of threads that have ever simultaneously been in the pool" [Doc: Java 25 API, ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html)), 4 queued, 24 rejected, and 24 `PoolSaturatedException`s caught by the submitters. The numbers are exact, not only bounds, because of `execute`'s order: a task is rejected only after the queue refused it and no thread could be added below the maximum, and a blocked worker never takes from the queue, so once the queue is full it stays full [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java) [Lab: BoundedExecutorsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex1/BoundedExecutorsTest.java).
- (3) `rejectThrowsPoolSaturatedException` fills a pool of 1 thread and a queue of 1, then asserts the exception's type, its exact message, its pool name, pool size, queue size and rejection number, and a second rejection through `submit` numbered 2. `callerRunsOnTheSubmitter` asserts that the overflowing `execute` ran on the test thread before returning, and that the overflowing `submit` returned a `Future` that was already done, holding the test thread's name; 2 rejections counted. `shutDownPoolRefusesUnderEveryStrategy`, run for both strategies, asserts a plain `RejectedExecutionException` (`pool closed is shut down`), a task that never ran, and 1 rejection out of 1 submission [Lab: BoundedExecutorsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex1/BoundedExecutorsTest.java).
- (4) `failingTaskIsReportedOnceAndItsWorkerReplaced` (20 repetitions, above) asserts the pool size of 2 as soon as the report arrives, the survivor and `jobs-3` running the next two tasks, and exactly one report after the pool has terminated [Lab: BoundedExecutorsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex1/BoundedExecutorsTest.java).
- (5) `countsAddUpToTheSubmissions` reads a `CALLER_RUNS` pool with 1 task running, 1 queued and 2 handed back: active 1, queued 1, completed 0, rejected 2 out of 4 submissions; after a fifth task that throws and a graceful shutdown: 0, 0, 3 (the failed one included), 2 out of 5. `countsAddUpUnderConcurrentSubmitters` (20 repetitions) has 8 threads execute 50 short tasks each into a `REJECT` pool: after termination, completed equals the tasks that ran, rejected equals the exceptions the submitters caught, and the two add up to 400, however many were rejected in that run [Lab: BoundedExecutorsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex1/BoundedExecutorsTest.java).
- (6) `gracefulShutdownLetsQueuedWorkFinish` releases 4 tasks (2 running, 2 queued) and asserts `finishedInTime`, no never-started tasks, 4 successful futures and 4 completed. `lateShutdownInterruptsAndReturnsTheNeverStarted` gives 2 running and 3 queued tasks a grace period of 100 ms: the call takes between 100 ms and 5 s, the returned tasks are the 3 queued `FutureTask`s in queue order, all cancelled, both running tasks were interrupted (their futures `FAILED` with the `InterruptedException`), the pool terminated, and no `ex1-drain-` thread is alive within 10 s. `interruptedCallerStopsThePoolAndKeepsItsInterrupt` calls the method with the test thread already interrupted: it returns at once with the queued task cancelled, the running one interrupted, and the caller's interrupt status still set [Lab: BoundedExecutorsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex1/BoundedExecutorsTest.java).

**Alternative approach:** in a Spring application, a `ThreadPoolTaskExecutor` bean per pool does most of this through setters. `setCorePoolSize`, `setMaxPoolSize` and `setQueueCapacity` configure the pool (a capacity above 0 makes a `LinkedBlockingQueue` of that capacity, 0 a `SynchronousQueue`); `setThreadNamePrefix` names the threads; `setRejectedExecutionHandler` defaults to an `AbortPolicy`, and a rejection reaches the caller as a `TaskRejectedException`, a subclass of `RejectedExecutionException`; `setTaskDecorator` wraps every task, which is where [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)'s context propagation goes; when the application context closes, the bean stops its pool: with `shutdownNow`, cancelling every drained task with `cancel(true)`, unless `setWaitForTasksToCompleteOnShutdown(true)` asks for `shutdown`, and then waits as long as `setAwaitTerminationSeconds` allows [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java) [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java) [Src: spring-core 7.0.10, TaskRejectedException](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/TaskRejectedException.java). **Trade-offs:** Spring ties the pool to the context's lifecycle, so nobody forgets to stop it, and it is the type Boot, `@Async` and the metrics binders already know ([§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)). But its defaults are the ones this exercise exists to remove: the queue capacity defaults to `Integer.MAX_VALUE`, so a bean that forgets one setter is an unbounded pool again, and `getThreadPoolExecutor()` is public, so any caller can resize it. The factory makes the safe pool the only one that can be built, and counts rejections, which neither the JDK pool nor Spring's does. In a Spring service, the two combine: the factory's rules (a required capacity, a named strategy, a counted handler) applied to a `ThreadPoolTaskExecutor` built in one configuration class.

**Interviewer follow-ups.**
- *"Put these numbers on the dashboard."* Micrometer's `ExecutorServiceMetrics` already binds a `ThreadPoolExecutor`: gauges `executor.active`, `executor.queued`, `executor.pool.size` and the rest, and a function counter `executor.completed` [Src: Micrometer 1.17.2, ExecutorServiceMetrics](https://github.com/micrometer-metrics/micrometer/blob/v1.17.2/micrometer-core/src/main/java/io/micrometer/core/instrument/binder/jvm/ExecutorServiceMetrics.java) ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)). The handle hides the executor, so the factory binds it: it takes a `MeterRegistry` as a second dependency, binds the pool under its name, and registers the rejection count as one more function counter over `CountingRejection.rejected()`. The alerts that matter are a rising rejection rate and the queue staying near its capacity; both mean the pool is sized below its load ([Q13.13](#q13-13); metrics and traces in [45](45-opentelemetry.md)).
- *"Why not report `submit()` failures as well?"* Because the `Future` already holds the failure, and whoever holds the `Future` decides what it means; a listener that also logs it produces two reports for one failure, or a report for a failure the caller handled. If the team wants a safety net for futures nobody reads, add it in one place: an `afterExecute` that reports `Future.state() == FAILED`, as [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive)'s `FailureReportingExecutor` does, and then the thread's handler must stop reporting, or every `execute` failure is reported twice.
- *"Which strategy for a pool fed by HTTP request threads, and which for a batch job?"* `REJECT` for request threads: the request has a latency budget, so the right answer to a full pool is a fast error or a degraded response, and `CALLER_RUNS` would make a request thread run somebody's slow task while its own client waits ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure), [Q13.10](#q13-10)). `CALLER_RUNS` for a producer that may be slowed down, such as a batch reader: running a task itself makes it read less, which is back-pressure. A consumer with its own deadline between polls, such as a Kafka consumer, can be slowed only within that deadline ([30](30-kafka-fundamentals.md)).
- *"Does this factory make sense for virtual threads?"* No. Virtual threads "should never be pooled" [Doc: JEP 444](https://openjdk.org/jeps/444), so there is no core size, maximum or queue to set: `newVirtualThreadPerTaskExecutor` starts one per task. What the pool's size used to limit, the number of concurrent calls to a downstream, moves to a `Semaphore` around the call, and naming moves to `Thread.ofVirtual().name(prefix, 1)` ([14](14-concurrency-virtual-threads.md)).

**Tests:** [BoundedExecutorsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex1/BoundedExecutorsTest.java) (criteria 1 to 6), with the test-side listener [RecordingListener](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex1/RecordingListener.java).

</details>

<a id="ex13-2"></a>
### Exercise 13.2 · A product-page aggregator with parallel calls, timeouts and fallbacks

**Problem.** The shop's product page needs three downstream services: pricing, inventory and reviews. Their clients are already asynchronous: each returns a `CompletableFuture` that its library completes on its own threads. [Q13.23](#q13-23) fixed a page whose blocking calls ran one after another; this team starts from asynchronous clients and still gets it wrong in three ways. Its first version chains `thenCombine` and `orTimeout` without naming an executor, so the page's own code runs on whatever thread completes each future, including the common pool's timeout thread. A failing price keeps the page waiting for the reviews anyway. And when the page gives up on a call, the call goes on. Write `ProductPageService.load(productId)`: it returns a `CompletableFuture<ProductPage>`, makes the three calls at once on an executor it is given, serves stock and reviews as optional parts with fallbacks, treats the price as critical, and keeps the whole page within a deadline.

**Constraints.**
- Plain `java.util.concurrent` on Java 25, no Spring. The clients are three interfaces (`PriceClient`, `StockClient`, `ReviewClient`), each with one method that returns a `CompletableFuture`; the service receives them grouped in one `Downstreams` record.
- The service gets an `Executor` in its constructor and never uses the common pool, not even through a stage written without an executor.
- The time budget is a `PageTimeouts` record: one timeout per call and a deadline for the page.
- A page served with a fallback says so: `ProductPage` carries the list of the parts it is missing, and an observer is told.
- No `Thread.sleep`, in the solution or the tests; every wait has a bound.
- STYLE-GUIDE §7.1: small methods, at most 4 dependencies per class, a named pattern instead of a long class.

**Acceptance criteria.**
- [ ] (1) The three calls are in flight at the same time: every fake reaches a `CountDownLatch(3)` and waits there for the other two, within a bound, with no timing assertion. This holds for clients that block inside their call method as well.
- [ ] (2) When all three calls succeed, the page combines the three answers and records no degradation.
- [ ] (3) A failed reviews call gives the page with no reviews and a recorded degradation (a failed stock call: unknown stock); a failed price call fails the whole page with the domain exception `ProductPageUnavailableException`, at once, without waiting for the optional calls. A client that throws instead of returning a failed future is treated the same way.
- [ ] (4) A call that never answers is cut by its own timeout within the bound: `completeOnTimeout` with the fallback for an optional part, `orTimeout` for the price.
- [ ] (5) The page deadline fails the page within its bound, even while every call is still within its own timeout.
- [ ] (6) No stage runs on a `ForkJoinPool.commonPool` thread: the thread of every stage is captured, in the success, failure and timeout paths; the common pool is refused as the executor.
- [ ] (7) The written answer explains why the work behind a timed-out call keeps running and what the clients must do to stop it; the service cancels the client futures it no longer needs.

<details><summary>Hint 1</summary>

Look at which thread runs each stage. A non-async stage runs on the thread that completes its source ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)): here that is a client's I/O thread, the thread that called `load` when a future is already complete, or `ForkJoinPool.commonPool-delayScheduler` when `orTimeout` or `completeOnTimeout` fires. Adding `Async` and your executor to every stage that runs your code moves all of it to one place. Rather than remembering that at every call site, put every stage behind one small class.

</details>

<details><summary>Hint 2</summary>

`allOf` and `thenCombine` complete only when every input has completed, even after one has failed ([§8](#8-completablefuture-building-and-composing-asynchronous-results)). A critical part therefore needs its own path to the page. For the calls that are abandoned, remember that a timeout completes only the future it is called on, and cancelling a dependent does not reach its source ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)). Keep the client's own future, because it is the only thing you can cancel.

</details>

<details><summary>Worked solution</summary>

**Approach.** Each part of the page is its own small pipeline, and the page joins them:

1. **One rule for every stage.** `PageStages` is a Facade over `CompletableFuture`: every function of ours goes in through it as an `…Async` stage on the page executor, and each stage reports its name and thread to the `PageObserver`. The service never calls `thenApply` or `exceptionally` directly, so no call site can forget the executor. The one stage without an executor is `thenCompose(Function.identity())`, which only relays the client's answer and runs none of our code.
2. **The calls.** `DownstreamCall.start` calls the client *inside* a `supplyAsync` on the page executor, so the three calls start together even if a client blocks in its call method, and the caller never waits. It keeps two futures: the client's own future (wrapped in `started`), and `answer`, our relay of it. Timeouts complete `answer`; only the client's future can be cancelled.
3. **Critical and optional parts.** The price gets `orTimeout`, and any failure, timeout included, becomes `ProductPageUnavailableException` (`PRICE_FAILED` or `PRICE_TIMED_OUT`). Stock and reviews get `completeOnTimeout` with the fallback, and a failure becomes the same fallback; either way the part is a `PartResult` that carries a `Degradation` (`FAILED` or `TIMED_OUT`).
4. **Assembly, fail-fast and the deadline.** `allOf` over the three parts, then one assembly stage. A failed price completes the page at once through `failFast`, instead of waiting until the optional parts settle. `orTimeout(page)` bounds the rest, and one recovery stage turns every failure into the domain exception.
5. **Stopping.** When a part settles, whether by an answer, a fallback or a failure, its call cancels the client's future (`stopWhenDone`). When the page fails, it cancels its parts, and each part then stops its call.

The service wires the pieces together:

```java
package dev.interview.concurrency.m13.ex2;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.stream.Stream;

// Builds a product page from three downstream calls made at the same time (Ex13.2). The price is critical: its
// failure or timeout (orTimeout) fails the page at once with ProductPageUnavailableException. Stock and reviews are
// optional: a failure or a timeout (completeOnTimeout) puts a fallback in their place and records a Degradation.
// A deadline bounds the whole page. Every stage runs on the injected executor, never the common pool, and a part
// that has settled, or a page that has failed, cancels the client futures it no longer needs.
public final class ProductPageService {

    private final Downstreams clients;
    private final PageTimeouts timeouts;
    private final PageStages stages;
    private final PageObserver observer;

    public ProductPageService(Downstreams clients, PageTimeouts timeouts, Executor executor, PageObserver observer) {
        if (executor == ForkJoinPool.commonPool()) {
            throw new IllegalArgumentException("a product page needs its own executor, not the common pool");
        }
        this.clients = Objects.requireNonNull(clients);
        this.timeouts = Objects.requireNonNull(timeouts);
        this.observer = Objects.requireNonNull(observer);
        this.stages = new PageStages(executor, observer);
    }

    public CompletableFuture<ProductPage> load(String productId) {
        CompletableFuture<Price> price =
                critical(productId, call(PagePart.PRICE, () -> clients.price().price(productId)));
        CompletableFuture<PartResult<Stock>> stock = optional(
                call(PagePart.STOCK, () -> clients.stock().stock(productId)), timeouts.stock(), Stock.unknown());
        CompletableFuture<PartResult<List<Review>>> reviews = optional(
                call(PagePart.REVIEWS, () -> clients.reviews().reviews(productId)), timeouts.reviews(), List.of());
        CompletableFuture<ProductPage> page = stages.afterAll(
                "page:assemble",
                () -> assemble(productId, price.join(), stock.join(), reviews.join()),
                price,
                stock,
                reviews);
        failFast(price, page);
        return withDeadline(productId, page, List.of(price, stock, reviews));
    }

    private <T> DownstreamCall<T> call(PagePart part, Supplier<CompletableFuture<T>> client) {
        return DownstreamCall.start(part, client, stages);
    }

    // Critical part: its own timeout fails it, and any failure becomes the page's domain exception.
    private CompletableFuture<Price> critical(String productId, DownstreamCall<Price> call) {
        CompletableFuture<Price> answer =
                call.answer().orTimeout(timeouts.price().toNanos(), NANOSECONDS);
        CompletableFuture<Price> part = stages.recover(answer, "price:failure", failure -> {
            throw ProductPageUnavailableException.priceFailed(productId, unwrap(failure));
        });
        call.stopWhenDone(part);
        return part;
    }

    // Optional part: its own timeout completes it with the fallback, and a failure is replaced by the fallback.
    private <T> CompletableFuture<PartResult<T>> optional(DownstreamCall<T> call, Duration timeout, T fallback) {
        PagePart part = call.part();
        CompletableFuture<PartResult<T>> live = stages.<T, PartResult<T>>map(
                        call.answer(), part.label() + ":value", PartResult::live)
                .completeOnTimeout(PartResult.timedOut(part, fallback, timeout), timeout.toNanos(), NANOSECONDS);
        CompletableFuture<PartResult<T>> settled = stages.recover(
                live, part.label() + ":fallback", failure -> PartResult.failed(part, fallback, unwrap(failure)));
        call.stopWhenDone(settled);
        return settled;
    }

    private ProductPage assemble(
            String productId, Price price, PartResult<Stock> stock, PartResult<List<Review>> reviews) {
        List<Degradation> degradations = Stream.of(stock, reviews)
                .flatMap(part -> part.degradation().stream())
                .toList();
        degradations.forEach(degradation -> observer.degraded(productId, degradation));
        return new ProductPage(productId, price, stock.value(), reviews.value(), degradations);
    }

    // allOf (like thenCombine) waits for every input, even after one has failed (M13 §8): without this, a failed
    // price would fail the page only when the optional calls had answered or timed out.
    private void failFast(CompletableFuture<Price> price, CompletableFuture<ProductPage> page) {
        stages.whenDone(price, "price:fail-fast", () -> {
            if (price.state() == Future.State.FAILED) {
                page.completeExceptionally(price.exceptionNow());
            }
        });
    }

    private CompletableFuture<ProductPage> withDeadline(
            String productId, CompletableFuture<ProductPage> page, List<CompletableFuture<?>> parts) {
        page.orTimeout(timeouts.page().toNanos(), NANOSECONDS);
        return stages.recover(page, "page:failure", failure -> {
            parts.forEach(part -> part.cancel(false)); // each part's stopWhenDone then cancels its client's future
            throw pageFailure(productId, unwrap(failure));
        });
    }

    private ProductPageUnavailableException pageFailure(String productId, Throwable cause) {
        return switch (cause) {
            case ProductPageUnavailableException known -> known;
            case TimeoutException late ->
                ProductPageUnavailableException.deadlineExceeded(productId, timeouts.page(), late);
            default -> ProductPageUnavailableException.internal(productId, cause);
        };
    }

    private static Throwable unwrap(Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex2/ProductPageService.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex2/ProductPageService.java)</sub>

The call, and the only place where a client's future is kept:

```java
package dev.interview.concurrency.m13.ex2;

import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

// One call to a downstream client (Ex13.2), and the means to stop it. The client is called on the page executor, so
// a client that blocks inside its call method holds a page thread, not the caller, and the three calls still start
// together. A timeout or a failed page completes only our own futures; the client's future, and the work behind
// it, would go on (M13 §9: cancellation does not travel upstream). stopWhenDone closes that gap: once the part
// that uses this call has settled, the client's future is cancelled, which stops the work if the client made its
// future cancelable.
final class DownstreamCall<T> {

    private final PagePart part;
    private final PageStages stages;
    private final CompletableFuture<CompletableFuture<T>> started;
    private final CompletableFuture<T> answer;

    private DownstreamCall(PagePart part, PageStages stages, CompletableFuture<CompletableFuture<T>> started) {
        this.part = part;
        this.stages = stages;
        this.started = started;
        this.answer = started.thenCompose(Function.identity()); // a relay only: no code of ours runs here
    }

    static <T> DownstreamCall<T> start(PagePart part, Supplier<CompletableFuture<T>> client, PageStages stages) {
        return new DownstreamCall<>(part, stages, stages.supply(part.label() + ":call", client));
    }

    PagePart part() {
        return part;
    }

    // Our own future for the client's answer: timeouts may complete it without touching the client's future.
    CompletableFuture<T> answer() {
        return answer;
    }

    // Cancels the client's future once settled completes, however it completes: a no-op for a call that has
    // answered, and, for a call the executor has not made yet, a cancel right after the client returns its future.
    void stopWhenDone(CompletableFuture<?> settled) {
        stages.whenDone(settled, part.label() + ":stop", () -> started.thenAccept(future -> future.cancel(true)));
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex2/DownstreamCall.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex2/DownstreamCall.java)</sub>

The Facade, shown with the two kinds of stage the failure paths use (`supply`, `map` and `afterAll` follow the same pattern):

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex2/PageStages.java
    <T> CompletableFuture<T> recover(CompletableFuture<T> source, String stage, Function<Throwable, ? extends T> fn) {
        return source.exceptionallyAsync(
                failure -> {
                    ran(stage);
                    return fn.apply(failure);
                },
                executor);
    }

    void whenDone(CompletableFuture<?> source, String stage, Runnable action) {
        source.whenCompleteAsync(
                (value, failure) -> {
                    ran(stage);
                    action.run();
                },
                executor);
    }

    private void ran(String stage) {
        observer.stageRan(stage, Thread.currentThread());
    }
```

The data types are records: `ProductPage` (with `degraded()`), `Degradation`, `PageTimeouts` (every timeout positive), `Stock` (`Stock.unknown()` is the fallback), and the package-private `PartResult`. The exception's message names the product, the reason and the broken budget: `product page p-1 unavailable: DEADLINE_EXCEEDED (no page within PT0.1S)` ([ProductPageUnavailableException](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex2/ProductPageUnavailableException.java), [ProductPage](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex2/ProductPage.java)).

Three details decide whether the design works, and each is in the JDK 25 source [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java):

- *Why the fail-fast is needed.* `BiApply.tryFire`, the completion behind `thenCombine`, returns early while either source's `result` is still `null`; it does not look at whether the other source has failed. `allOf` is built from the same two-input relays, and [§8](#8-completablefuture-building-and-composing-asynchronous-results) showed it waits for every input. Without `failFast`, a price that fails in 5 ms fails the page only when reviews has answered or timed out. The test for criterion 3 asserts both sides: the page fails while the two optional calls still hang, and, on the same inputs, a bare `allOf` and a bare `thenCombine` stay incomplete until the pending input completes.
- *Why a call that has not started yet is still stopped.* `stopWhenDone` uses `started.thenAccept(future -> future.cancel(true))`. If the executor has not made the call yet, the action waits on `started`, and cancels the client's future as soon as the client returns it. If the call has answered, `cancel` on a completed future does nothing.
- *Why cancelling our own future is not enough.* `answer` is a new future that `thenCompose` completes from the client's future. Cancelling `answer`, or any stage after it, completes only that future, because "cancellation does not travel upstream" ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation), [Lab: CancellationTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/CancellationTest.java)). That is why `DownstreamCall` keeps `started`.

**Why the work behind a timed-out call keeps running, and what the clients must do (criterion 7).** When stock times out, `completeOnTimeout` puts the fallback into *our* future and stops there. Its `Timeout` task calls `complete(value)` on the future it was called on. It has no reference to the client's future, still less to the thread or socket doing the work, so the client never learns that nobody is waiting ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation), [Lab: TimeoutsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/TimeoutsTest.java)). The service can do one more thing: cancel the client's future, which `stopWhenDone` does. Whether that stops anything depends on the client. A plain `CompletableFuture` cannot: its `cancel` "has the same effect as `completeExceptionally(new CancellationException())`", and `mayInterruptIfRunning` "has no effect in this implementation because interrupts are not used to control processing" [Doc: Java 25 API, CompletableFuture](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/CompletableFuture.html). In the lab, the stock fake's future is cancelled within the bound after the page was served, but its work is still blocked. Released, it finishes with its late value, which goes nowhere. To stop the work, a client must do one of three things:
- return a future whose `cancel` reaches the work, as `HttpClient`'s futures do ("attempts to cancel the HTTP exchange", [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)), or as [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)'s `InterruptibleFutures` does by running the work as a task whose `Future` interrupts it;
- put its own timeout on the request (the connect and read timeouts of [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)'s `GuardedPriceService`), so the work ends by itself a little after the page has stopped waiting;
- pass the remaining budget to the downstream service with the request, so the downstream can give up too.

With `InterruptibleFutures` as the client, the same timeout interrupts the work without a release. So the service's cancel is necessary, but the client decides whether it is enough.

**How each criterion is met.**
- (1) `threeCallsAreInFlightTogether` (20 repetitions) gives the three fakes one `CountDownLatch(3)`: each counts down on a `downstream-` thread, then waits up to 10 s for the other two and fails its call if they never come. The page has no degradation, which means all three met. `blockingClientsAreCalledOnTheExecutor` (20 repetitions) moves the latch into the client methods themselves, so each call blocks the thread that made it. The page still completes, and the three calls were made on three different `page-` threads. A `load` that called the clients itself would have blocked in the first call, waiting for two calls it had not made yet, until the fake gave up [Lab: ProductPageServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex2/ProductPageServiceTest.java).
- (2) `combinesAllThreeAnswers` asserts the whole record: `ProductPage("p-1", price, stock, reviews, [])`, `degraded()` false, and no report to the observer [Lab: ProductPageServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex2/ProductPageServiceTest.java).
- (3) `optionalFailuresDegradeThePage` asserts the page with no reviews and exactly one `Degradation(REVIEWS, FAILED, "java.lang.IllegalStateException: reviews: 503")`, reported once to the observer, and then the page with unknown stock. `failedPriceFailsThePage` asserts the `PRICE_FAILED` reason, the product id and the client's exception instance as the cause. `clientsThatThrowAreTreatedLikeFailedFutures` has a client throw from its call method instead of returning a future: `supplyAsync` catches the exception, so the reviews part degrades and the price fails the page as before. `failedPriceFailsThePageWithoutWaitingForOptionalCalls` fails the price while stock and reviews hang with 2-minute timeouts. The page fails within the bound, both calls are still hanging, and the `allOf` and `thenCombine` contrast above shows why `failFast` is there. In a manual run with `failFast` commented out (2027-01-01), this test failed, and so did criterion 6's test [Lab: ProductPageServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex2/ProductPageServiceTest.java).
- (4) `optionalCallsAreCutByTheirOwnTimeouts` hangs stock and reviews with 100 ms timeouts: the page arrives after at least 100 ms and within 10 s, with unknown stock, no reviews and two `TIMED_OUT` degradations (`no answer within PT0.1S`). `criticalCallIsCutByItsOwnTimeout` hangs the price with a 100 ms timeout and a 2-minute deadline. The page fails within the same bounds with `PRICE_TIMED_OUT`, caused by the `TimeoutException` of `orTimeout` [Lab: ProductPageServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex2/ProductPageServiceTest.java).
- (5) `deadlineFailsThePageWhileEachCallIsWithinItsTimeout` hangs all three calls, each with a 2-minute timeout, under a 100 ms deadline. The page fails after at least 100 ms and within 10 s with `DEADLINE_EXCEEDED`, the exact message above and a `TimeoutException` cause [Lab: ProductPageServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex2/ProductPageServiceTest.java).
- (6) `noStageRunsOnTheCommonPool` runs six pages: full, reviews failed, stock timed out, price failed, price timed out, and deadline missed. It then shuts the page executor down, so every stage that was going to run has run. Every recorded stage ran on a `page-` thread, and the recorded names cover the calls, the live values, the fallback, the price failure and the fail-fast, the assembly, the page failure and the three stops. The constructor refuses `ForkJoinPool.commonPool()`. Without `PageStages`, the timeout paths would run our code on the delay scheduler: [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation) shows a non-async stage after a fired `orTimeout` running on `ForkJoinPool.commonPool-delayScheduler` [Lab: StageThreadsTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s09/StageThreadsTest.java). In a manual run (2027-01-01), replacing `exceptionallyAsync` by `exceptionally` in `PageStages.recover` made this test fail [Lab: ProductPageServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex2/ProductPageServiceTest.java).
- (7) The three tests below also failed in a manual run (2027-01-01) with `stopWhenDone` emptied. `timedOutWorkKeepsRunningWhenTheClientIgnoresCancel` is the first case above: cancelled, still running, finished only when released, not interrupted, the served page unchanged. `cancelableClientStopsItsWorkWhenThePartTimesOut` gives stock an `InterruptibleFutures` client: the work is interrupted within the bound, without a release. `missedDeadlineStopsEveryCall` misses the deadline with three such clients: all three are interrupted and all three client futures are cancelled [Lab: ProductPageServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex2/ProductPageServiceTest.java).

The first test of criterion 7 shows the gap that only the client can close:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex2/ProductPageServiceTest.java
    @Test
    @DisplayName("Ex13.2 · (7) a timed-out call whose client ignores cancellation keeps running after the page is"
            + " served; its late answer is discarded")
    void timedOutWorkKeepsRunningWhenTheClientIgnoresCancel() throws Exception {
        Hold stock = hold();
        AtomicReference<CompletableFuture<Stock>> clientFuture = new AtomicReference<>();
        Downstreams clients = clientsWithStock(id -> {
            clientFuture.set(downstream.hang(stock, Stock.of(99)));
            return clientFuture.get();
        });
        CompletableFuture<ProductPage> future =
                service(clients, new PageTimeouts(LONG, SHORT, LONG, LONG)).load("p-1");

        ProductPage page = get(future);
        assertThat(page.stock()).isEqualTo(Stock.unknown());
        Awaitility.await()
                .atMost(BOUND)
                .until(() ->
                        clientFuture.get() != null && clientFuture.get().isCancelled()); // the service did its part
        assertThat(stock.awaitStarted(BOUND)).isTrue();
        assertThat(stock.finished()).isFalse(); // but nothing told the work: it is still running

        stock.release();
        assertThat(stock.awaitFinished(BOUND)).isTrue();
        assertThat(stock.interrupted()).isFalse();
        assertThat(future.resultNow().stock()).isEqualTo(Stock.unknown()); // the late 99 went nowhere
    }
```

**Alternative approach:** blocking clients on virtual threads. Submit three `Callable`s to `Executors.newVirtualThreadPerTaskExecutor()`, one virtual thread each, "never pooled" [Doc: JEP 444](https://openjdk.org/jeps/444). Then wait on each `Future` with `get(remaining, unit)`, where `remaining` is the time left until the page's deadline. An optional part that throws `TimeoutException` or `ExecutionException` gets its fallback, and any `Future` left over is stopped with `cancel(true)`, which interrupts its thread ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future)). **Trade-offs:** the code reads top to bottom, with no stages and no question of which thread runs what, and cancellation reaches the work, because a `FutureTask` owns its thread. In return, the waiting happens on the request thread, the clients must be blocking calls that answer an interrupt, and the fail-fast has to be written as "wait for the price first". Java 25's `StructuredTaskScope` packages exactly this fork, join and cancel pattern, but it is a preview API (JEP 505, fifth preview) [Doc: JEP 505](https://openjdk.org/jeps/505), taught in [14](14-concurrency-virtual-threads.md). The `CompletableFuture` version fits clients that are already asynchronous, and it holds a thread only for the short hops, not for the whole call. The reactive version of the same design is [19](19-spring-reactive-webflux.md)'s.

**Interviewer follow-ups.**
- *"The page executor is full. What happens?"* `supplyAsync` throws the `RejectedExecutionException` at the call ([§8](#8-completablefuture-building-and-composing-asynchronous-results), [Lab: FanOutTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s08/FanOutTest.java)), so `load` throws. Worse, if the price call was accepted and the stock call refused, the price call has started and nothing will ever cancel it. A stage later in a chain behaves better: when its executor refuses it, the refusal is caught and completes that stage's future exceptionally (`claim()` calls `execute` inside the `try` of each completion) [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java), so a page already under way fails instead of hanging. The fix is in one place: `PageStages.supply` turns a refusal into `CompletableFuture.failedFuture(e)`, as [Q13.23](#q13-23)'s `start` does. Then a refused optional call degrades, a refused price fails the page, and the controller answers 503. Size the executor with [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)'s rules, and keep its queue bounded.
- *"How do you choose the numbers?"* Start from the page's budget: the gateway's limit minus rendering and network time gives the deadline. Each call's timeout then sits below the deadline and a little above that service's normal p99, so a healthy service is not cut and a sick one is cut before the page must give up. The client's own read timeout goes just above the call's timeout, so the work ends soon after the page has stopped waiting ([Q13.23](#q13-23)). With asynchronous clients, the page executor holds a thread only for each hop, so it needs few threads. With clients that block, Little's Law applies ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)): 200 pages per second × 3 calls × 0.3 s per call is 180 threads busy on average.
- *"The price service is slow now and then. Can we retry it?"* Only inside the budget. Retry with `exceptionallyCompose` when the first try fails quickly, and only if enough of the price timeout is left. A hedged second request after the p95, with the first answer winning, does better against slow answers and doubles the load on a service that may be slow because it is overloaded. Both belong to [42](42-resilience-patterns.md) (retries, hedging, circuit breakers), with a retry budget so retries cannot multiply an outage.
- *"How does the team see the degradation?"* The `PageObserver` is the hook. Count degradations by part and kind (`reviews` / `TIMED_OUT`), and add an attribute to the request's span. A fallback that fires on every request is an outage the page hides, so alert on its rate, not on single events ([44](44-observability-logging-metrics-slos.md), [45](45-opentelemetry.md)).

**Tests:** [ProductPageServiceTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex2/ProductPageServiceTest.java) (criteria 1 to 7), with the test-side fakes [Downstream](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex2/Downstream.java) and [Hold](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex2/Hold.java), and the observer [RecordingObserver](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex2/RecordingObserver.java).

</details>

<a id="ex13-3"></a>
### Exercise 13.3 · A bounded upload pipeline with retries and durable progress

**Problem.** A backup agent uploads large files to object storage in chunks. Its first version reads the whole file into a list and submits one task per chunk to `Executors.newFixedThreadPool(8)`. A 20 GB file then means 20 GB of chunks waiting in an unbounded queue ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)), and the agent dies with `OutOfMemoryError`. A failed upload is retried with `Thread.sleep(backoff)` inside the upload task, so during an outage all 8 threads sleep and nothing else moves. When the agent restarts after a crash, it starts the file from the beginning, because nothing recorded what had already arrived. Write `UploadPipeline`: one reader thread reads chunks from a `ChunkSource`, N upload threads send them with a `ChunkUploader`, at most a fixed number of chunks are in memory at any time, failed uploads are retried after a delay without holding an upload thread, progress survives a restart, and `stop()` ends every thread within a deadline.

**Constraints.**
- Plain `java.util.concurrent` and `java.nio` on Java 25, no Spring. The source reads a chunk by index (`Optional<Chunk> read(long index)`, empty at the end of the file), and the uploader makes one blocking call per chunk that may throw `IOException`.
- The pipeline gets its source, uploader, `ProgressStore` and a `PipelineConfig` (a name for its threads, N uploaders, how many more chunks may be buffered, a `RetryPolicy`) in its constructor, and creates its own threads.
- The progress is one number, the highest index below which every chunk has been uploaded. A chunk that is read must never be skipped by a restart.
- No `Thread.sleep`, in the solution or the tests; every wait has a bound.
- STYLE-GUIDE §7.1: small methods, at most 4 dependencies per class, a named pattern instead of a long class.

**Acceptance criteria.**
- [ ] (1) On success paths every chunk is uploaded exactly once: the multiset of uploaded indexes equals the indexes of the file, with the bytes of each chunk, also when some chunks needed a retry (repeated tests).
- [ ] (2) Back-pressure: with the uploads stalled, the reader reads N + buffered chunks and then waits for a permit (its state and stack show it), and it goes on when the uploads resume. At most N + buffered chunks are in memory during a whole run, and a chunk waiting for a retry counts.
- [ ] (3) A failed upload is retried after a delay on a `ScheduledExecutorService`, up to `maxAttempts`, with the delay doubling, and then recorded as failed. No upload thread is held during the delay: with one upload thread, other chunks go up while a retry waits.
- [ ] (4) Progress is durable: the store records the highest contiguous uploaded chunk, even when uploads finish out of order, so it never passes a chunk that is still uploading or that failed for good. A new pipeline on the same store resumes after it, and uploads the unfinished chunk again.
- [ ] (5) `stop(grace, afterCancel)` stops reading, lets in-flight uploads and scheduled retries finish within the grace period, then cancels what is left (interrupts uploads, drops queued attempts and pending retries), and leaves no pipeline thread alive. A read cut short by the stop is not a failure, and an interrupted `stop()` cancels at once.
- [ ] (6) After shutdown the counts add up: every chunk read was uploaded, failed or cancelled; the attempts the storage saw equal uploaded + retried + failed; a read failure ends the run and is reported.

<details><summary>Hint 1</summary>

Bound the chunks, not the tasks. A bounded pool queue limits the attempts waiting for a thread, but a chunk also sits in memory while it waits for a retry. Give the reader a `Semaphore` ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)): it takes a permit before it reads a chunk, and the permit comes back only when that chunk is settled for good, uploaded or failed, however many attempts that took. Then the pool's queue only needs room for as many tasks as there are permits, and it never has to reject.

</details>

<details><summary>Hint 2</summary>

Uploads finish in any order, so "the highest index uploaded" is not a safe resume point: with 0, 2 and 3 done and 1 still uploading, a restart from 4 loses chunk 1. Remember the chunks done ahead of the first gap, and move the recorded progress only when the gap closes. For the retry, let a scheduler wait out the delay and hand the next attempt back to the upload pool ([§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer)). For `stop()`, follow the two phases of [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future), but wait for the chunks to settle, not only for the pools.

</details>

<details><summary>Worked solution</summary>

**Approach.** The pipeline is a Facade over five small parts, each with one job:

1. **The bound.** `ChunkLedger` owns a `Semaphore` of N + buffered permits. The reader takes one before each read; the permit comes back when the chunk is settled, uploaded or failed for good. A chunk waiting for its retry keeps its permit, so memory stays bounded during an outage too. The ledger also keeps every live chunk in a map, and whoever removes a chunk from the map settles it, so each chunk is settled at most once.
2. **The reader.** `ChunkReader` runs on its own thread from the resume point: take a permit, read, admit the chunk to the ledger, start its first attempt. It stops at the end of the file, at a read failure, or when `stop()` sets its flag and interrupts it.
3. **Attempts and retries.** `ChunkUploads` runs one attempt on the upload pool. Success settles the chunk. A failure either schedules the next attempt on the scheduler after the policy's delay, or, when the attempts have run out, settles the chunk as failed. The scheduler thread does nothing but wait and hand the attempt back, so no upload thread waits.
4. **Progress.** `ProgressTracker` remembers the chunks done ahead of the first gap, one bit each, and saves the new contiguous value only when the gap closes. `FileProgressStore` writes that value to a temporary file, forces it to the device and renames it over the old one.
5. **Stopping.** `stop()` stops the reader, waits up to the grace period for every live chunk to settle (retries included, because the scheduler is still running), then, if some are left, calls `shutdownNow` on both pools. It waits for the threads themselves to end and reports every chunk still live as cancelled.

`UploadExecutors` puts the two pools behind one Facade that returns `false` instead of throwing when `stop()` has shut them down, and `PipelineThreads` names and remembers every thread. The pipeline wires the pieces together:

```java
package dev.interview.concurrency.m13.ex3;

import java.time.Duration;

// Uploads a file in chunks (Ex13.3): one reader thread, N upload threads, and a bound of N + buffered chunks in
// memory that makes the reader wait when the uploads are slow. Failed uploads are retried on a scheduler, progress is
// made durable as the highest contiguous uploaded chunk, and a new pipeline on the same store resumes after it.
// stop() is a two-phase shutdown (M13 §2): stop reading, give the work in flight a grace period, then cancel what is
// left and wait for every thread to end. The class is a Facade; the parts are named for what they do.
public final class UploadPipeline {

    private final PipelineThreads threads;
    private final UploadExecutors executors;
    private final ChunkLedger ledger;
    private final ChunkReader reader;
    private final Thread readerThread;

    public UploadPipeline(ChunkSource source, ChunkUploader uploader, ProgressStore store, PipelineConfig config) {
        ProgressTracker progress = new ProgressTracker(store);
        this.threads = new PipelineThreads(config.name());
        this.executors = new UploadExecutors(config, threads);
        this.ledger = new ChunkLedger(config.maxInFlight(), progress);
        ChunkUploads uploads = new ChunkUploads(uploader, executors, config.retry(), ledger);
        this.reader = new ChunkReader(source, ledger, uploads, progress.resumeFrom());
        this.readerThread = threads.factory("reader").newThread(reader);
    }

    public void start() {
        readerThread.start();
    }

    // True once the whole file has been read and every chunk is settled (uploaded or failed for good).
    public boolean awaitCompletion(Duration bound) throws InterruptedException {
        return ledger.awaitQuiet(bound.toNanos());
    }

    // Phase 1 lets in-flight uploads and scheduled retries finish within `grace`; phase 2 cancels the rest and waits
    // up to `afterCancel` for the threads. Always call it, also after awaitCompletion: it is what ends the threads.
    // An interrupted caller cancels at once and gets the InterruptedException.
    public UploadReport stop(Duration grace, Duration afterCancel) throws InterruptedException {
        reader.stop();
        readerThread.interrupt();
        try {
            boolean quiet = ledger.awaitQuiet(grace.toNanos());
            if (!quiet) {
                executors.cancelAll();
            }
            executors.shutdown();
            boolean terminated = threads.joinAll(afterCancel);
            return ledger.report(!quiet, terminated);
        } catch (InterruptedException e) {
            executors.cancelAll();
            throw e;
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/UploadPipeline.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/UploadPipeline.java)</sub>

The reader, where the back-pressure happens:

```java
package dev.interview.concurrency.m13.ex3;

import java.io.IOException;
import java.util.Optional;

// The single reader (Ex13.3): from the resume point onwards, take a permit, read a chunk, hand it to the uploads.
// When maxInFlight chunks are in memory it waits for a permit, which is the back-pressure. It stops at the end of the
// file, at a read failure, or when stop() sets the flag and interrupts it. A read cut short by that interrupt is not
// reported as a failure: an interrupt closes an interruptible channel and the read throws, which is expected here.
final class ChunkReader implements Runnable {

    private final ChunkSource source;
    private final ChunkLedger ledger;
    private final ChunkUploads uploads;
    private final long firstIndex;
    private volatile boolean stopped;

    ChunkReader(ChunkSource source, ChunkLedger ledger, ChunkUploads uploads, long firstIndex) {
        this.source = source;
        this.ledger = ledger;
        this.uploads = uploads;
        this.firstIndex = firstIndex;
    }

    @Override
    public void run() {
        try {
            for (long index = firstIndex; !stopped && readOne(index); index++) {
                // readOne admitted the chunk and started its first attempt
            }
        } catch (InterruptedException e) {
            // stop() interrupted the wait for a permit: leave quietly
        } catch (IOException e) {
            if (!stopped) {
                ledger.readFailed(e);
            }
        } finally {
            ledger.readingDone();
        }
    }

    void stop() {
        stopped = true;
    }

    private boolean readOne(long index) throws InterruptedException, IOException {
        ledger.awaitPermit();
        Optional<Chunk> chunk = readOrReturnPermit(index);
        chunk.ifPresent(read -> {
            ledger.admit(read);
            uploads.firstAttempt(read);
        });
        return chunk.isPresent();
    }

    private Optional<Chunk> readOrReturnPermit(long index) throws IOException {
        boolean admitted = false;
        try {
            Optional<Chunk> chunk = source.read(index);
            admitted = chunk.isPresent();
            return chunk;
        } finally {
            if (!admitted) {
                ledger.returnPermit();
            }
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/ChunkReader.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/ChunkReader.java)</sub>

One attempt and what follows it:

```java
package dev.interview.concurrency.m13.ex3;

import java.util.Objects;

// One upload attempt, and what follows it (Ex13.3): success settles the chunk; a failure either schedules the next
// attempt after the policy's delay or, when the attempts have run out, records the chunk as failed. The delay is a
// task on the scheduler, so the upload thread is free for other chunks while a retry waits. If stop() has shut the
// pools down, an attempt or a retry that can no longer be handed over leaves the chunk live, and stop() cancels it.
final class ChunkUploads {

    private final ChunkUploader uploader;
    private final UploadExecutors executors;
    private final RetryPolicy retry;
    private final ChunkLedger ledger;

    ChunkUploads(ChunkUploader uploader, UploadExecutors executors, RetryPolicy retry, ChunkLedger ledger) {
        this.uploader = Objects.requireNonNull(uploader);
        this.executors = executors;
        this.retry = retry;
        this.ledger = ledger;
    }

    void firstAttempt(Chunk chunk) {
        submit(chunk, 1);
    }

    private void submit(Chunk chunk, int attempt) {
        executors.execute(() -> attempt(chunk, attempt));
    }

    private void attempt(Chunk chunk, int attempt) {
        try {
            uploader.upload(chunk);
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt(); // stop() cancelled the run: no retry, the chunk stays live
            return;
        } catch (Exception failure) {
            afterFailure(chunk, attempt);
            return;
        }
        ledger.uploaded(chunk);
    }

    private void afterFailure(Chunk chunk, int attempt) {
        if (!retry.allowsAnotherAfter(attempt)) {
            ledger.failed(chunk);
            return;
        }
        if (executors.schedule(() -> submit(chunk, attempt + 1), retry.delayAfter(attempt))) {
            ledger.retrying();
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/ChunkUploads.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/ChunkUploads.java)</sub>

The ledger, shown with its settlement and the end of a run (admission, the permit methods and the counts are one-liners):

```java
// Excerpt of labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/ChunkLedger.java
    // Called by stop() after the threads have ended: whatever is still live was never settled.
    UploadReport report(boolean forced, boolean terminated) {
        long cancelled = live.keySet().stream()
                .filter(index -> live.remove(index) != null)
                .count();
        return new UploadReport(
                tally.snapshot(cancelled),
                List.copyOf(failedChunks),
                progress.lastContiguous(),
                forced,
                terminated,
                Optional.ofNullable(readFailure));
    }

    private void settle(Chunk chunk, Runnable record) {
        if (live.remove(chunk.index()) == null) {
            return; // already counted as cancelled by report(): a late answer after a forced stop
        }
        try {
            record.run();
        } finally {
            permits.release();
            unsettled.decrementAndGet();
            signalIfQuiet();
        }
    }

    private void signalIfQuiet() {
        if (readingDone && unsettled.get() == 0) {
            quiet.countDown();
        }
    }
```

And the tracker that turns out-of-order completions into a safe resume point:

```java
package dev.interview.concurrency.m13.ex3;

import java.util.BitSet;

// Turns uploads that finish in any order into a safe resume point (Ex13.3). Chunks that finish ahead of a gap are
// remembered, one bit each, and the recorded progress moves only when the gap closes: with chunks 0, 2 and 3 done
// and 1 still uploading, the store says 0, so a restart uploads 1 again instead of skipping it. A chunk that fails
// for good keeps the gap open for the rest of the run.
final class ProgressTracker {

    private final ProgressStore store;
    private final BitSet doneAhead = new BitSet(); // bit i: chunk lastContiguous + 1 + i has been uploaded
    private long lastContiguous;

    ProgressTracker(ProgressStore store) {
        this.store = store;
        this.lastContiguous = store.lastContiguous();
    }

    synchronized long resumeFrom() {
        return lastContiguous + 1;
    }

    synchronized long lastContiguous() {
        return lastContiguous;
    }

    synchronized void uploaded(long index) {
        doneAhead.set(Math.toIntExact(index - (lastContiguous + 1)));
        int closed = doneAhead.nextClearBit(0); // how many chunks in a row, from the gap, are now done
        if (closed > 0) {
            lastContiguous += closed;
            BitSet rest = doneAhead.get(closed, doneAhead.length());
            doneAhead.clear();
            doneAhead.or(rest);
            store.save(lastContiguous); // under the lock: saves happen in order, one at a time
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/ProgressTracker.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/ProgressTracker.java)</sub>

The data types are records: `Chunk` (an index and a read-only `ByteBuffer`), `RetryPolicy` (`delayAfter(attempt)` doubles from `firstDelay`), `PipelineConfig` (`maxInFlight()` is uploaders + buffered), `UploadCounts` (with `addsUp()`) and `UploadReport` ([UploadReport](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/UploadReport.java), [FileProgressStore](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/FileProgressStore.java), [UploadExecutors](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/UploadExecutors.java), [PipelineThreads](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex3/PipelineThreads.java)).

Five details decide whether the design holds:

- *Why the pool never rejects.* The upload pool is a `ThreadPoolExecutor` with N threads and an `ArrayBlockingQueue` of N + buffered slots. Every task in the queue or on a thread is an attempt of a live chunk, and every live chunk holds a permit, so the pool never holds more tasks than there are permits. [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)'s `BoundedSubmitter` showed why the queue needs room for all of them, not for "permits minus threads": a worker gives its permit back before it takes the next task, so for a moment every permitted task may be waiting in the queue. A refusal can then only mean that `stop()` has shut the pool down, which is why `UploadExecutors` turns it into `false`.
- *Why "quiet" is counted, not read off the map.* The first version of the ledger signalled the end of the run when the map of live chunks was empty. The lab's two restart tests then read progress 1 where 5 was due, and 2 where 9 was due. The reason: the map removal is the first step of a settlement. One thread could remove the last chunk, find the map empty and signal, while another thread that had removed its chunk a moment earlier was still saving progress. `unsettled` now counts down only after a settlement has been recorded, and the test has been green since.
- *Why `stop()` waits for the threads, not only the pools.* A `ThreadPoolExecutor` signals termination from inside its last worker: `runWorker` ends in `processWorkerExit`, which removes the worker from the set and then calls `tryTerminate`, all on that worker's thread [Src: JDK 25, java.util.concurrent.ThreadPoolExecutor](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/ThreadPoolExecutor.java). So `awaitTermination` can return while that thread is still alive. `PipelineThreads` records every thread its factories create and joins each one with `Thread.join(Duration)`, which returns "`true` if the thread has terminated, `false` if the thread has not terminated", and throws `IllegalThreadStateException` for a thread that was never started, which is why threads still `NEW` are skipped [Src: JDK 25, java.lang.Thread](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/lang/Thread.java).
- *Why a read cut short by `stop()` is not a failure.* `stop()` interrupts the reader, because it may be waiting for a permit. If it is inside a read instead, and the source reads with a `FileChannel`, the interrupt "will cause the channel to be closed, the blocked thread to receive a `ClosedByInterruptException`" [Doc: Java 25 API, InterruptibleChannel](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/nio/channels/InterruptibleChannel.html). The reader therefore reports an `IOException` only when the run was not being stopped. The chunk whose read failed was never admitted, so nothing is lost, and progress never counted it.
- *How a save survives a crash.* `FileProgressStore.save` writes the number to `upload.progress.tmp`, calls `force(true)`, then renames the file over `upload.progress` with `ATOMIC_MOVE`. For a file on a local device, `force` guarantees that the changes "will have been written to that device" when it returns [Doc: Java 25 API, FileChannel](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/nio/channels/FileChannel.html). The rename means a reader finds the old number or the new one, never half of one. One caveat is in the `Files.move` Javadoc: with `ATOMIC_MOVE`, "if the target file exists then it is implementation specific if the existing file is replaced or this method fails by throwing an `IOException`" [Doc: Java 25 API, Files](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/nio/file/Files.html). On Linux the lab's store test shows it replaced. Saves happen under the tracker's lock, so they are written in order and one at a time.

**Why the progress is a watermark, and what it costs.** The store keeps one number, so every chunk after the first gap is uploaded again after a restart, including chunks that had already arrived. That is at-least-once delivery, and it is safe only because an upload is keyed by its index and repeating it overwrites the same piece. The uploader's contract says so. A chunk that fails for good keeps the gap open until the end of the run. The report lists it, and the next run starts there. The bits for chunks done ahead of the gap are the only state that grows with the file: one bit per chunk, about 122 KiB for a million chunks, and cleared whenever the gap closes.

**How each criterion is met.**
- (1) `everyChunkIsUploadedExactlyOnce` (20 repetitions) uploads 200 chunks with 4 uploaders. The sorted list of uploaded indexes equals 0 to 199, so a duplicate or a gap would break the equality, and each chunk's bytes are the ones the file produced. `retriedChunksAreStillUploadedOnce` (10 repetitions) fails every fifth chunk once: still exactly 100 successful uploads, 120 attempts, and the counts `(100, 100, 20, 0, 0)` [Lab: UploadPipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/UploadPipelineTest.java).
- (2) `readerWaitsWhenTheHandOffIsFull` stalls every upload with 2 uploaders and 3 buffered. The reader reads exactly 5 chunks, and [11](11-concurrency-threads-and-jmm.md)'s `ThreadStates` shows it waiting, with `Semaphore` on its stack. Opened, the gate lets all 50 chunks through, and the gauge, which the fakes move from outside the pipeline, never passed 5. `memoryStaysBoundedOverAWholeRun` (10 repetitions) checks the same bound over 300 chunks without stalls. `chunksWaitingForARetryKeepTheirPermits` fails chunks 0 and 1 with a one-minute retry delay, with 1 uploader and 1 buffered: the reader waits after 2 reads while the upload thread is idle, because both chunks wait on the scheduler with their permits [Lab: UploadPipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/UploadPipelineTest.java).
- (3) `failedUploadIsRetriedOnTheScheduler` has one upload thread and a 1 s delay. Chunk 0's second attempt starts at least 1 s after its first one failed, chunks 1 to 4 have all been uploaded before it starts, and every attempt ran on an `-upload-` thread, none on the scheduler. `retriesRunOutAndTheChunkIsRecordedAsFailed` fails chunk 3 every time: exactly 3 attempts, gaps of at least 20 ms and then 40 ms, `failedChunks` `[3]`, and the counts `(10, 9, 2, 1, 0)`. In a manual run (2027-01-02), replacing the scheduler by a sleep on the upload thread made this criterion's first test fail, together with the tests of criteria 2 and 5 that need a pending retry [Lab: UploadPipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/UploadPipelineTest.java).
- (4) `progressNeverPassesAChunkStillUploading` stalls chunk 1 while 0, 2, 3, 4 and 5 arrive: the store says 0. Released, chunk 1 closes the gap and the saves are exactly `[0, 5]`. `everySaveIsCoveredByUploadedChunks` (20 repetitions, with retries for more disorder) checks every save at the moment it happens: the storage already holds every chunk up to the saved value, and the saves only grow. `restartResumesAfterTheRecordedProgress` stops a run whose chunk 1 never answers (cancelled, progress 0), then starts a new pipeline on the same file store: it reads from index 1, uploads 1 to 5 again, and ends at 5. `aChunkThatFailedForGoodHoldsTheProgressBack` leaves the progress at 1 behind a failed chunk 2, and the next run starts there. `fileStoreKeepsTheLastSavedValue` covers the store: no file means `NOTHING`, the last save wins, and no temporary file is left. In a manual run (2027-01-02), a tracker that saved the highest index uploaded made all of these pipeline tests fail [Lab: UploadPipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/UploadPipelineTest.java).
- (5) `stopLetsInFlightWorkFinish` calls `stop()` while chunk 0 waits for a 1 s retry and chunk 1 uploads slowly. The reader ends after 2 reads, the retry runs during `stop()` and succeeds, chunk 1 finishes when released, and the report is neither forced nor short of anything: progress equals the last chunk read. `stopCancelsWhatIsLeftPastTheDeadline` leaves one retry pending for a minute, two uploads that never answer and one queued attempt. After a 100 ms grace period, both uploads are interrupted, the retry and the queued attempt never run, all 4 chunks are cancelled, and no thread named after the pipeline is alive. `aReadCutShortByStopIsNotAFailure` interrupts a read that throws `ClosedByInterruptException`: no read failure is reported. `anInterruptedStopCancelsAtOnce` interrupts a caller waiting in a one-minute grace period: it gets the `InterruptedException`, and the stalled upload has already been interrupted [Lab: UploadPipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/UploadPipelineTest.java).
- (6) `countsAddUpAfterAMixedRun` fails every tenth chunk once and chunk 55 always. The counts are `(100, 99, 12, 1, 0)`, `addsUp()` holds, the storage saw exactly 99 + 12 + 1 = 112 attempts, and the progress stops at 54. `aReadFailureEndsTheRunAndIsReported` fails the read of chunk 7: the report carries that exception, and the 7 chunks read before it are all uploaded and recorded [Lab: UploadPipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/UploadPipelineTest.java).

The first test of criterion 2 shows the back-pressure from outside:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/UploadPipelineTest.java
    void readerWaitsWhenTheHandOffIsFull() throws Exception {
        Gate stalled = gate();
        LongStream.range(0, 50).forEach(i -> storage.stallAt(i, stalled));
        FakeFile file = new FakeFile(50, gauge);
        UploadPipeline pipeline = started(file, new MemoryProgressStore(storage), config(2, 3, QUICK_RETRY));

        Awaitility.await().atMost(BOUND).until(() -> stalled.entered() == 2 && file.reader() != null);
        Thread reader = file.reader();
        ThreadStates.awaitWaiting(reader);
        assertThat(waitsIn(reader, Semaphore.class)).isTrue();
        assertThat(file.reads()).isEqualTo(range(0, 5)); // 2 uploading + 3 buffered, and no sixth read

        stalled.open();
        assertThat(pipeline.awaitCompletion(BOUND)).isTrue();
        assertThat(sorted(storage.uploaded())).isEqualTo(range(0, 50));
        assertThat(gauge.max()).isLessThanOrEqualTo(5);
    }
```

**Alternative approach:** a bounded `BlockingQueue` between the reader and N hand-written uploader threads, the producer–consumer of [12 §10](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer). The reader `put`s chunks into an `ArrayBlockingQueue` of capacity k and waits when it is full, and each uploader loops on `take`. Retries go back into the same queue after their delay, for example through a `DelayQueue` that one more thread drains, and the end of the file is a poison pill per uploader. **Trade-offs:** there is one mechanism fewer (the queue is the bound, no semaphore), and the threads are plainly visible. But a chunk that waits for a retry is in neither queue's count unless you add one, the poison pills and the stop logic are yours to write, and there is no `shutdownNow` that interrupts every uploader and returns the work left. The version above keeps the pools of [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) to [§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer), and their shutdown, and makes the bound count what actually uses memory: chunks, not tasks. Across services the hand-off becomes a broker, which is [40](40-distributed-systems-fundamentals.md)'s; the system-design version with object storage and multipart uploads is [53](53-system-design-method-and-cases.md)'s.

**Interviewer follow-ups.**
- *"A failed chunk makes every later chunk upload again after a restart. Can you avoid that?"* Store more than one number: the watermark plus the set of chunks done after it, the bits `ProgressTracker` already holds. Saved with each change, that is 122 KiB per save for a million chunks behind a gap, so save it in batches, or append each finished index to a log and compact it at the watermark. A restart then uploads only the chunks missing from the set. [53](53-system-design-method-and-cases.md) takes the same question to object storage.
- *"How do you choose N and the buffer?"* N comes from the throughput you need and the time one upload takes, by Little's Law ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)). At 40 chunks per second and 0.2 s per upload, 40 × 0.2 = 8 uploads are in flight on average, so 8 threads, if the link and the remote side can take it. The buffer only has to hide the reader's jitter, so a few chunks per uploader is enough, and memory is then (N + buffered) × chunk size: (8 + 8) × 8 MiB = 128 MiB. Measure both, because the remote side often limits you before the threads do.
- *"The storage is down for ten minutes, and a thousand agents retry at the same moment."* Doubling delays alone keep them in step, so they hit the storage together every time it recovers. Add jitter (a random part of each delay), cap the delay, and give each agent a retry budget so that retries cannot multiply an outage. [42](42-resilience-patterns.md) covers these, with circuit breakers. Here the bound already protects the agent itself: during the outage every chunk waits with its permit, the reader stops, and memory stays flat.
- *"The pod gets SIGTERM. What do you do?"* Call `stop(grace, afterCancel)` from the shutdown path, with the two durations adding up to less than the platform's termination period ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future), 30 s by default in Kubernetes, [49](49-containers-kubernetes-and-aws.md)). Whatever is cancelled is not lost: it is after the watermark, so the next pod uploads it again.

**Tests:** [UploadPipelineTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/UploadPipelineTest.java) (criteria 1 to 6), with the fakes [FakeFile](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/FakeFile.java), [FakeStorage](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/FakeStorage.java), [MemoryProgressStore](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/MemoryProgressStore.java), [Gate](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/Gate.java) and [Gauge](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex3/Gauge.java).

</details>

<a id="ex13-4"></a>
### Exercise 13.4 · `@Async` with a bounded executor, context propagation and error handling

**Problem.** A reporting service renders PDF reports on request. Rendering takes seconds, so the team made `ReportService.render` an `@Async` method and let the controller return at once. Four problems followed. Reports under load came hours late, because every `@Async` call in the application queued on Boot's eight `task-` threads behind an unbounded queue ([§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults), [Q13.25](#q13-25)). Log lines of the rendering had no request ID, and the report footer named no user, because both live in thread-locals that the pool thread never had ([§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)). And the nightly `refresh` job, a `void` `@Async` method, failed for a week with nothing but a log line nobody read. Then a deployment cut reports off in the middle: the pods were stopped while work was running. Build the Spring side again: a dedicated, bounded `reports-` executor for report work, the request context carried onto it, a home for failures of `void` methods, a clear answer for the client when the executor is full, and a shutdown that waits for work, but not forever.

**Constraints.**
- Spring Framework 7.0.10 and Spring Boot 4.1.2 from the lab's test class path, in an `ApplicationContextRunner` that includes Boot's `TaskExecutionAutoConfiguration`, so the configuration is checked the way a Boot application would load it. Classes that need Spring live in the lab's test tree (the lab has Spring only at test scope); plain Java parts live in `main`.
- The request's context is two things: the MDC entry `requestId`, and a `RequestContext` record (request ID, user ID) in a `ThreadLocal` holder, built the way [11 §11](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal) recommends. The test stands in for the request filter that sets both.
- The executor's bounds come from properties (`reports.executor.*`); an unbounded queue is refused at startup.
- The caller of `render` decides what a full executor means for the client; it knows nothing of Spring.
- No `Thread.sleep`, in the solution or the tests; every wait has a bound.
- STYLE-GUIDE §7.1: small methods, at most 4 dependencies per class, a named pattern instead of a long class.

**Acceptance criteria.**
- [ ] (1) `render` runs on a `reports-` thread, and the caller receives a `CompletableFuture` while the work is still running. The executor's core size, maximum and queue capacity come from `reports.executor.*`; a queue capacity of 0 fails the context at startup; Boot adds no `applicationTaskExecutor` next to it.
- [ ] (2) A `TaskDecorator` copies the MDC request ID and the `RequestContext` into the task and clears both afterwards: the next task on the same single thread sees neither. With four requests submitting at once onto two threads, every report carries its own request's ID and user, never another's (`@RepeatedTest`).
- [ ] (3) A `void` `@Async` method that throws reaches a custom `AsyncUncaughtExceptionHandler`, which records the method name and the request ID, on the reports thread; the caller's call returns normally.
- [ ] (4) When the thread and the queue are full, the call fails at once with `TaskRejectedException`, a rejection counter increments, and the refused work never runs. The caller maps the refusal to a "try later" result with a configured `Retry-After`, and accepts again once there is room.
- [ ] (5) A contrast test shows the same `@Async` method called from inside the bean running on the caller's thread.
- [ ] (6) Context close shuts the executor down: it waits for the running and queued calls up to a configured period, and past the period it interrupts what still runs and fails the calls still queued, so no caller waits forever. Contrast tests show what Spring's own settings do instead.

<details><summary>Hint 1</summary>

Three parts of [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults) and [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces) decide the design. `ThreadPoolTaskExecutor` calls its decorator inside `execute`, on the submitting thread, so that is the only place to capture the context. Boot puts `TaskDecorator` beans on *its* executor only: once you declare an executor of your own, Boot backs off, and the decorator is yours to set. And `@Async("name")` picks the executor by bean name, so report work does not depend on Spring's default lookup. For the failure handler, ask which thread calls it, and whether the decorator's context is still installed at that moment.

</details>

<details><summary>Hint 2</summary>

Read `ExecutorConfigurationSupport.shutdown()` in Spring 7.0.10: with `waitForTasksToCompleteOnShutdown`, it calls the pool's `shutdown()` and waits up to the await-termination period. Then check what it does when the period runs out. For the queued calls, follow what `@Async` submits for a method that returns `CompletableFuture`, and ask whether cancelling that task object reaches the future the caller holds ([§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future), [§8](#8-completablefuture-building-and-composing-asynchronous-results)).

</details>

<details><summary>Worked solution</summary>

**Approach.** One configuration class holds the Spring side; every rule lives in one small class:

1. **A named, bounded executor.** `ReportsAsyncConfiguration` declares `reportsExecutor`, built from a `ReportsExecutorSettings` record bound to `reports.executor.*` (core 4, max 8, queue 100, await 10 s and retry-after 30 s by default; the record refuses a queue capacity below 1). Both `@Async` methods of `ReportService` name it, so nothing depends on which executor Spring or Boot would choose.
2. **Context.** `RequestContextTaskDecorator` is [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)'s `CapturedContext` over two slots: `MdcSlot` (the whole MDC, copied) and `CurrentRequest.SLOT` (the `RequestContext` holder). It captures on the caller, installs on the worker, and reinstates the worker's own values in `finally`.
3. **Failures with no caller.** `ReportFailureHandler` is the `AsyncConfigurer` that supplies the `AsyncUncaughtExceptionHandler`. It records a `ReportFailure` with the method name, the request ID read from the MDC, and the thread, and never the arguments.
4. **A full executor.** `CountingRejectionHandler` is a Decorator over `AbortPolicy`: it counts, then the policy throws. Spring turns the JDK exception into `TaskRejectedException` at the call. `ReportDesk`, the caller, catches `RejectedExecutionException` (the JDK supertype) and answers `TryLater(reportId, retryAfter)`.
5. **Shutdown in two phases.** `GracefulTaskExecutor` extends `ThreadPoolTaskExecutor`. Phase one is Spring's: stop accepting work, and let running and queued work finish within the period. Phase two is added: past the period, `shutdownNow`, which interrupts the running tasks, and a cancel for every call that never started. It also overrides `submitCompletable`, the path `@Async` takes for `CompletableFuture` methods, so that cancelling a dropped call completes the caller's future.

The configuration wires it together:

```java
package dev.interview.concurrency.m13.ex4;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;

// The Spring side of Ex13.4: @Async turned on, one bounded and named executor for report work, the context
// decorator, the rejection counter, the uncaught-exception handler, and a two-phase shutdown bounded in time.
@Configuration(proxyBeanMethods = false)
@EnableAsync
@EnableConfigurationProperties(ReportsExecutorSettings.class)
public class ReportsAsyncConfiguration {

    public static final String REPORTS_EXECUTOR = "reportsExecutor";

    @Bean(REPORTS_EXECUTOR)
    GracefulTaskExecutor reportsExecutor(ReportsExecutorSettings settings, CountingRejectionHandler rejections) {
        GracefulTaskExecutor executor = new GracefulTaskExecutor();
        executor.setThreadNamePrefix("reports-");
        executor.setCorePoolSize(settings.coreSize());
        executor.setMaxPoolSize(settings.maxSize());
        executor.setQueueCapacity(settings.queueCapacity());
        executor.setRejectedExecutionHandler(rejections);
        executor.setTaskDecorator(new RequestContextTaskDecorator());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationMillis(settings.awaitTermination().toMillis());
        return executor;
    }

    @Bean
    CountingRejectionHandler reportRejections() {
        return new CountingRejectionHandler();
    }

    @Bean
    ReportFailures reportFailures() {
        return new ReportFailures();
    }

    @Bean
    AsyncConfigurer reportFailureHandler(ReportFailures failures) {
        return new ReportFailureHandler(failures);
    }

    @Bean
    ReportService reportService(ReportSource source) {
        return new ReportService(source);
    }

    // reports is the @Async proxy, so reports::render goes through it.
    @Bean
    ReportDesk reportDesk(ReportService reports, ReportsExecutorSettings settings) {
        return new ReportDesk(reports::render, settings.retryAfter());
    }
}
```
<sub>Source: [labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportsAsyncConfiguration.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportsAsyncConfiguration.java)</sub>

The service, with the self-invocation that criterion 5 contrasts:

```java
package dev.interview.concurrency.m13.ex4;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Async;

// The slow report work, run on the reports pool (Ex13.4). Both @Async methods name their executor, so they never
// depend on which executor Spring or Boot would pick by default (M13 §10).
public class ReportService {

    private final ReportSource source;

    public ReportService(ReportSource source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    @Async(ReportsAsyncConfiguration.REPORTS_EXECUTOR)
    public CompletableFuture<Report> render(String reportId) {
        String body = source.load(reportId);
        return CompletableFuture.completedFuture(stamped(reportId, body));
    }

    // void: no caller receives a failure, so it goes to the AsyncUncaughtExceptionHandler.
    @Async(ReportsAsyncConfiguration.REPORTS_EXECUTOR)
    public void refresh(String reportId) {
        source.refresh(reportId);
    }

    // Self-invocation: this call reaches render on "this", not on the proxy, so it runs on the caller's thread.
    // It is here as the contrast of criterion 5; the fix is to call render through the injected bean.
    public CompletableFuture<Report> renderDaily() {
        return render("daily");
    }

    private static Report stamped(String reportId, String body) {
        RequestContext request = CurrentRequest.get();
        return new Report(
                reportId,
                body,
                Thread.currentThread().getName(),
                MDC.get(RequestContext.MDC_KEY),
                request == null ? null : request.userId());
    }
}
```
<sub>Source: [labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportService.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportService.java)</sub>

The decorator is one line, because [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces) already wrote the mechanism:

```java
package dev.interview.concurrency.m13.ex4;

import dev.interview.concurrency.m13.s11.CapturedContext;
import dev.interview.concurrency.m13.s11.ContextSlot;
import java.util.List;
import org.springframework.core.task.TaskDecorator;

// Carries the MDC and the RequestContext from the submitting thread to the reports thread (Ex13.4). decorate runs
// inside ThreadPoolTaskExecutor's execute, on the caller, so the capture sees the request's context; the wrapper
// installs it on the worker and, in finally, puts back what the worker had (on a pool thread: nothing).
public final class RequestContextTaskDecorator implements TaskDecorator {

    private static final List<ContextSlot<?>> SLOTS = List.of(MdcSlot.INSTANCE, CurrentRequest.SLOT);

    @Override
    public Runnable decorate(Runnable task) {
        return CapturedContext.capture(SLOTS).wrap(task);
    }
}
```
<sub>Source: [labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/RequestContextTaskDecorator.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/RequestContextTaskDecorator.java)</sub>

The executor's two additions, and the task that links a dropped call to its caller:

```java
package dev.interview.concurrency.m13.ex4;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

// A ThreadPoolTaskExecutor with a two-phase shutdown that leaves no caller waiting (Ex13.4).
// - With waitForTasksToCompleteOnShutdown and an await-termination period, Spring's shutdown() calls the pool's
//   shutdown(), waits up to the period, and then only logs a warning: work that outlives the period keeps running
//   after the context has closed. The second phase (M13 §2) interrupts it and cancels what never started.
// - Spring's default submitCompletable hands the pool a task object that is not the caller's future, so cancelling
//   a dropped task leaves the caller's CompletableFuture incomplete forever. CallerCompletingTask links the two.
public class GracefulTaskExecutor extends ThreadPoolTaskExecutor {

    // The path @Async takes for methods that return CompletableFuture (AsyncExecutionAspectSupport.doSubmit).
    @Override
    public <T> CompletableFuture<T> submitCompletable(Callable<T> task) {
        CallerCompletingTask<T> completing = new CallerCompletingTask<>(task);
        execute(completing); // a full pool throws TaskRejectedException here, on the caller
        return completing.caller();
    }

    @Override
    public void shutdown() {
        super.shutdown(); // phase 1: stop accepting, let running and queued work finish within the period
        stopWhatOutlivedThePeriod();
    }

    private void stopWhatOutlivedThePeriod() {
        ThreadPoolExecutor pool = getThreadPoolExecutor(); // shutdown runs only on an initialized executor
        if (pool.isTerminated()) {
            return;
        }
        List<Runnable> neverStarted = pool.shutdownNow(); // phase 2: interrupt the running tasks
        neverStarted.forEach(this::cancelRemainingTask); // reaches the CallerCompletingTask behind each decorator
    }
}
```
<sub>Source: [labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/GracefulTaskExecutor.java](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/GracefulTaskExecutor.java)</sub>

```java
package dev.interview.concurrency.m13.ex4;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;

// A FutureTask that settles the caller's CompletableFuture however the task ends (Ex13.4). Because it is a
// Future, cancelling the task object also reaches the caller: a call dropped from the queue at shutdown completes
// the caller's future with a CancellationException instead of leaving it incomplete forever.
public final class CallerCompletingTask<T> extends FutureTask<T> {

    private final CompletableFuture<T> caller = new CompletableFuture<>();

    public CallerCompletingTask(Callable<T> work) {
        super(work);
    }

    public CompletableFuture<T> caller() {
        return caller;
    }

    // FutureTask calls done() once, after its state is final: ran, threw, or was cancelled (M13 §2).
    @Override
    protected void done() {
        switch (state()) {
            case SUCCESS -> caller.complete(resultNow());
            case FAILED -> caller.completeExceptionally(exceptionNow());
            case CANCELLED -> caller.cancel(false);
            case RUNNING -> throw new IllegalStateException("done() called before the task ended");
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex4/CallerCompletingTask.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex4/CallerCompletingTask.java)</sub>

The caller, which needs no Spring type to handle a full executor:

```java
package dev.interview.concurrency.m13.ex4;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;

// The caller of the asynchronous renderer (Ex13.4): it decides what a full executor means for the client. Spring's
// TaskRejectedException is a RejectedExecutionException, so plain Java code can catch it without knowing Spring.
public final class ReportDesk {

    private final ReportRenderer renderer;
    private final Duration retryAfter;

    public ReportDesk(ReportRenderer renderer, Duration retryAfter) {
        this.renderer = Objects.requireNonNull(renderer, "renderer");
        this.retryAfter = Objects.requireNonNull(retryAfter, "retryAfter");
    }

    public ReportOutcome request(String reportId) {
        try {
            return new ReportOutcome.Accepted(reportId, renderer.render(reportId));
        } catch (RejectedExecutionException full) {
            return new ReportOutcome.TryLater(reportId, retryAfter);
        }
    }
}
```
<sub>Source: [labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex4/ReportDesk.java](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex4/ReportDesk.java)</sub>

The handler records identifiers, read on the reports thread:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportFailureHandler.java
    @Override
    public void handleUncaughtException(Throwable failure, Method method, Object... params) {
        failures.record(new ReportFailure(
                method.getName(),
                MDC.get(RequestContext.MDC_KEY),
                Thread.currentThread().getName(),
                failure));
    }
```

The other types are small: the records `RequestContext` (with `MDC_KEY`), `Report` (stamped with the thread, request ID and user it was rendered with), `ReportFailure`, `ReportsExecutorSettings`, the sealed `ReportOutcome` (`Accepted`, `TryLater`), the holder `CurrentRequest`, the enum `MdcSlot`, the `ReportFailures` sink and `CountingRejectionHandler` ([main](../labs/concurrency/src/main/java/dev/interview/concurrency/m13/ex4/), [test tree](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/)).

Four details decide whether the design works, and each is in the Spring 7.0.10 or JDK 25 source:

- *Why the handler can read the request ID.* For every `@Async` call, `AsyncExecutionInterceptor.invoke` builds one `Callable` that runs the method and, in its own `catch`, calls `handleError`; for a `void` method `handleError` calls the handler [Src: spring-aop 7.0.10, AsyncExecutionInterceptor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionInterceptor.java) [Src: spring-aop 7.0.10, AsyncExecutionAspectSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionAspectSupport.java). That `Callable` runs inside the `Runnable` the decorator returned, so the handler runs while the captured MDC is still installed, and the `finally` clears it only afterwards. In a manual run (2027-01-02) without `setTaskDecorator`, the handler recorded a `null` request ID, and both criterion-2 tests failed with it.
- *Why the refusal reaches the caller.* For a method declared to return `CompletableFuture`, `doSubmit` calls `submitCompletable` [Src: spring-aop 7.0.10, AsyncExecutionAspectSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-aop/src/main/java/org/springframework/aop/interceptor/AsyncExecutionAspectSupport.java). Its default is `FutureUtils.callAsync(task, this)`, which calls `completeAsync`, which calls the executor's `execute` on the calling thread [Src: spring-core 7.0.10, AsyncTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/AsyncTaskExecutor.java) [Src: spring-core 7.0.10, FutureUtils](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/util/concurrent/FutureUtils.java). `ThreadPoolTaskExecutor.execute` catches the pool's `RejectedExecutionException` and throws `TaskRejectedException`, which extends it [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java) [Src: spring-core 7.0.10, TaskRejectedException](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/TaskRejectedException.java). `GracefulTaskExecutor.submitCompletable` calls the same `execute`, so the refusal still comes out of the proxy call. That is what lets plain Java catch it.
- *Why a period alone is not a bound.* On context close, an executor with `waitForTasksToCompleteOnShutdown` skips the lifecycle pause ("late shutdown"). Its destruction calls `shutdown()`, which calls the pool's `shutdown()` and `awaitTermination(period)`. If the period runs out, it logs "Timed out while waiting for executor … to terminate" and returns [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java). Nothing interrupts the work, which goes on after the context is closed, on threads that are not daemons by default [Src: spring-core 7.0.10, CustomizableThreadCreator](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/util/CustomizableThreadCreator.java). The period bounds how long close *waits*, not how long the work *runs*. Spring's defaults behave differently again. Without the flag, the executor is a `SmartLifecycle`: close pauses it, and the stop waits for the tasks that are running, up to the lifecycle processor's phase timeout. Then destruction calls `shutdownNow` and cancels what was queued [Src: spring-context 7.0.10, ExecutorLifecycleDelegate](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorLifecycleDelegate.java) [Src: spring-context 7.0.10, ExecutorConfigurationSupport](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ExecutorConfigurationSupport.java). The phase timeout is 10 s in a plain `DefaultLifecycleProcessor` [Src: spring-context 7.0.10, DefaultLifecycleProcessor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/context/support/DefaultLifecycleProcessor.java) and 30 s in Boot (`spring.lifecycle.timeout-per-shutdown-phase`) [Src: spring-boot-autoconfigure 4.1.2, LifecycleProperties](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/context/LifecycleProperties.java). In a manual run (2027-01-02) with the defaults and one blocked task, `close()` returned after 10,010 ms, and the task was interrupted only then.
- *Why a dropped call would hang.* `completeAsync` hands the pool an `AsyncSupply`, a `ForkJoinTask` that holds the caller's future in a field. Only its `run` completes that future [Src: JDK 25, java.util.concurrent.CompletableFuture](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/java.base/share/classes/java/util/concurrent/CompletableFuture.java). At shutdown, Spring's `cancelRemainingTask` cancels each never-started task that is a `Future`, and `AsyncSupply` is one. But cancelling a `ForkJoinTask` does not run it, so the caller's `CompletableFuture` is never completed. The caller waits forever, or until its own timeout. `CallerCompletingTask` is a `FutureTask` whose `done()`, "invoked when this task transitions to state `isDone` (whether normally or via cancellation)" [Doc: Java 25 API, FutureTask](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/FutureTask.html), settles the caller's future by the task's `state()`. A cancel then reaches the caller as a `CancellationException`. `ThreadPoolTaskExecutor.cancelRemainingTask` finds the task behind the decorator through its decorated-task map [Src: spring-context 7.0.10, ThreadPoolTaskExecutor](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-context/src/main/java/org/springframework/scheduling/concurrent/ThreadPoolTaskExecutor.java).

**How each criterion is met.**
- (1) `runsOnTheReportsPool` holds the source: the caller already has its future while the work runs, and the report then names a `reports-` thread. `executorIsBoundedAndNamed` binds `core-size=2`, `max-size=3` and `queue-capacity=5`, reads them back (the queue's remaining capacity is 5), and asserts that the context has no `applicationTaskExecutor`. `unboundedQueueIsRefused` starts a context with `queue-capacity=0`, which fails with the record's message [Lab: ReportsAsyncTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportsAsyncTest.java).
- (2) `contextIsCopiedThenCleared` uses one thread. The first report, requested as `req-1`/`alice`, carries both on `reports-1`, and the next report on `reports-1`, requested with no context, carries neither. `concurrentRequestsSeeOnlyTheirOwnContext` (20 repetitions) has four request threads, each with its own context, submit ten renders each onto two reports threads. All 40 reports carry their own request's ID and user [Lab: ReportsAsyncTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportsAsyncTest.java).
- (3) `voidFailureReachesTheHandler` calls `refresh` as `req-7`/`bob` against a source that throws. The call returns, and exactly one `ReportFailure` arrives: method `refresh`, request ID `req-7`, a `reports-` thread, and the source's `IllegalStateException` [Lab: ReportsAsyncTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportsAsyncTest.java).
- (4) `fullExecutorRejectsAtTheCall` uses one thread and a queue of one. With `a` running and `b` queued, `render("c")` throws `TaskRejectedException` and the counter reads 1. After the release the source has loaded `a` and `b` only. `deskMapsRejectionToTryLater` repeats this through the desk: `c` gets `TryLater("c", PT15S)` from `retry-after=15s`, and once `a` and `b` have finished, `d` is accepted and rendered [Lab: ReportsAsyncTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportsAsyncTest.java).
- (5) `selfInvocationBypassesTheProxy`: `renderDaily()` returns a future that is already complete, rendered on the test's own thread, while `render("daily")` through the same bean, a proxy, runs on `reports-` [Lab: ReportsAsyncTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportsAsyncTest.java).
- (6) `closeWaitsForTheWork` closes the context on a `closer` thread while `a` runs and `b` waits. The closer is seen inside `ThreadPoolExecutor.awaitTermination` (its stack trace) with neither call done. After the release it finishes, and both reports arrive, uninterrupted. `closeStopsWorkPastThePeriod` (excerpt below) never releases the source, under a 200 ms period: close returns after at least 200 ms and within 5 s, `a` was interrupted and its future failed, and `b`'s future is cancelled. Two contrasts show what the subclass adds. `plainExecutorLeavesWorkRunningPastThePeriod`: a plain `ThreadPoolTaskExecutor` with the same two settings returns from `destroy()` (what close calls) after the period, with the work still running and the pool not terminated. `springDefaultsStrandTheQueuedCall`: Spring's defaults with a 200 ms lifecycle phase timeout. Close waits about that long, interrupts `a`, and the pool terminates with `b`'s future still not done. No thread is left that could ever complete it. In manual runs (2027-01-02), `closeStopsWorkPastThePeriod` failed in each of two mutations: without the second phase, and without the `submitCompletable` override [Lab: ReportsAsyncTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportsAsyncTest.java).

The test that pins the whole shutdown contract:

```java
// Excerpt of labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportsAsyncTest.java
    @Test
    @DisplayName("Ex13.4 · (6) work that outlives reports.executor.await-termination is interrupted when the period"
            + " ends, and the call still queued fails with a CancellationException instead of hanging")
    void closeStopsWorkPastThePeriod() {
        GatedSource source = GatedSource.held(); // never released: the work outlives the period
        reports.withBean(ReportSource.class, () -> source)
                .withPropertyValues(CORE_1, MAX_1, "reports.executor.await-termination=" + PERIOD.toMillis() + "ms")
                .run(context -> {
                    ReportService service = context.getBean(ReportService.class);
                    GracefulTaskExecutor executor = context.getBean(GracefulTaskExecutor.class);
                    CompletableFuture<Report> running = service.render("a");
                    CompletableFuture<Report> queued = service.render("b");
                    assertThat(source.awaitStarted(1, BOUND)).isTrue();

                    Duration took = timed(context::close);

                    assertThat(took).isGreaterThanOrEqualTo(PERIOD).isLessThan(BOUND);
                    assertThat(executor.getThreadPoolExecutor().awaitTermination(BOUND.toNanos(), NANOSECONDS))
                            .isTrue();
                    assertThat(source.interrupted()).containsExactly("a");
                    assertThatThrownBy(() -> running.get(BOUND.toNanos(), NANOSECONDS))
                            .isInstanceOf(ExecutionException.class)
                            .cause()
                            .hasMessage("interrupted while loading a");
                    assertThat(queued).isCancelled();
                    assertThat(source.loaded()).isEmpty();
                });
    }
```

**Alternative approach:** Boot's own executor, configured by properties. Set `spring.task.execution.pool.core-size`, `max-size`, `queue-capacity`, `thread-name-prefix=reports-` and `shutdown.await-termination=true` with `shutdown.await-termination-period` ([§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)). Declare the decorator as a `TaskDecorator` bean, which Boot sets on its executor ([§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces)), and add a `ThreadPoolTaskExecutorCustomizer` bean for the rejection handler, which Boot's builder applies to the executor it builds [Src: spring-boot 4.1.2, ThreadPoolTaskExecutorCustomizer](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot/src/main/java/org/springframework/boot/task/ThreadPoolTaskExecutorCustomizer.java) [Src: spring-boot-autoconfigure 4.1.2, TaskExecutorConfigurations](https://github.com/spring-projects/spring-boot/blob/v4.1.2/core/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/task/TaskExecutorConfigurations.java). **Trade-offs:** there is less code, everything is in `application.properties`, and several decorator beans are composed for you. In return, it is one executor for every unqualified `@Async` in the application and for the framework's own async work, so a slow report delays unrelated tasks, and a thread dump no longer says which workload is stuck. It also keeps both shutdown gaps: the period bounds only the wait, and dropped `CompletableFuture` calls hang. A dedicated executor costs one configuration class and keeps the report workload's bounds, metrics and shutdown to itself. With `spring.threads.virtual.enabled=true`, Boot's executor becomes a `SimpleAsyncTaskExecutor` with no queue to bound ([§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)), so its limit is `spring.task.execution.simple.concurrency-limit`, and the downstream's own limit matters more ([14](14-concurrency-virtual-threads.md)).

**Interviewer follow-ups.**
- *"The user comes from Spring Security, not from your own holder. What changes?"* Nothing in the executor. On its own executor Boot applies no decorator beans, so compose them yourself: `new CompositeTaskDecorator(List.<TaskDecorator>of(new RequestContextTaskDecorator(), DelegatingSecurityContextRunnable::new))`, applied in list order [Src: spring-core 7.0.10, CompositeTaskDecorator](https://github.com/spring-projects/spring-framework/blob/v7.0.10/spring-core/src/main/java/org/springframework/core/task/support/CompositeTaskDecorator.java). `DelegatingSecurityContextRunnable`'s one-argument constructor reads the caller's context inside `decorate` [Src: spring-security-core 7.1.2, DelegatingSecurityContextRunnable](https://github.com/spring-projects/spring-security/blob/7.1.2/core/src/main/java/org/springframework/security/concurrent/DelegatingSecurityContextRunnable.java). For anything that is a record of who did what, such as the report's footer or an audit row, pass the user ID as an argument instead, so it never depends on thread state ([§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces), [37](37-spring-security-architecture.md)).
- *"Why not `CallerRunsPolicy` instead of rejecting?"* It would run the report on the request thread, and a Tomcat thread would then be busy for seconds per refused report, which is back-pressure on the whole web tier, not only on reports ([§4](#4-rejection-policies-unbounded-queues-and-back-pressure)). The context would survive it, because `CapturedContext` puts back the caller's values instead of clearing them ([Lab: SnapshotExecutorTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/s11/SnapshotExecutorTest.java)). For work a user triggers and can retry, a fast `503` with `Retry-After` is kinder to the rest of the service. Choose caller-runs for internal producers that should slow down, such as a batch job feeding the pool.
- *"The pod gets SIGTERM. Is the report lost?"* What runs gets the period and then an interrupt; what is queued gets a `CancellationException`. So choose the period below the platform's termination grace period ([49](49-containers-kubernetes-and-aws.md)), minus the web server's own graceful shutdown ([21](21-spring-boot-actuator-and-operations.md)). A report that must never be lost cannot live only in a pool's queue: write the request to a table or a broker first, and let a worker render it, as the outbox pattern does for events ([43](43-distributed-transactions-and-data-patterns.md)). The client then gets a job ID rather than a future.
- *"What do you monitor?"* The rejection counter as a rate, the queue size against its capacity, and the active count against the maximum ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)); the time a report waits in the queue (submit to start) apart from the time it renders; and the count of `ReportFailure`s by method. Rejections that rise while the active count sits at the maximum mean the downstream is slow or the pool is too small, and Little's Law says which ([§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure), [44](44-observability-logging-metrics-slos.md)).

**Tests:** [ReportsAsyncTest](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/ReportsAsyncTest.java) (criteria 1 to 6), with the test-side fake [GatedSource](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/GatedSource.java) and the request-filter stand-in [Requests](../labs/concurrency/src/test/java/dev/interview/concurrency/m13/ex4/Requests.java).

</details>

## Check your understanding
**Explain it back.**
1. To a teammate who starts a `new Thread` for every incoming order: what an executor separates and what that buys (a bound, reuse, results and exceptions through a `Future`, one place to stop everything), why a task's exception vanishes with `submit` and reaches the handler with `execute`, why `newFixedThreadPool` is not bounded, and which call stops a pool and waits for it: `shutdown`, `shutdownNow`, `awaitTermination` or `close()`.
2. To a reviewer looking at a pool built with core 1, maximum 50 and `new LinkedBlockingQueue<>()`: the three steps of `execute`, why the maximum never takes effect here, what a `SynchronousQueue` changes, who runs the rejection handler, and what each of the four policies does to the caller and to a `submit` caller's `Future`.
3. To an integration engineer sizing the pool that calls a partner API with a quota of 50 concurrent calls: the formula and the Little's Law it comes from, why the partner's limit decides the size, why this pool must not be shared with fast work, which per-pool metrics prove the size right, and what virtual threads would and would not change.
4. To a developer whose nightly job runs every 10 minutes with `scheduleAtFixedRate` and whose web service does its I/O in `supplyAsync` without an executor: how fixed rate and fixed delay behave after an overrun, why a run that throws ends the schedule, how the common pool is sized and who else shares it, and why it does not add threads for socket or JDBC waits.
5. To a colleague who turns three sequential service calls into a `CompletableFuture` chain: `thenApply` vs `thenCompose` vs `thenCombine`, what `allOf` returns and when it fails, which thread runs each stage, how a failure reaches `exceptionally`, and why neither `orTimeout` nor `cancel(true)` gives back the thread doing the call.
6. To an on-call engineer whose `@Async` report endpoint runs minutes late, whose async log lines have no request ID, and whose whole service stopped when a partner slowed down: why `@Async` needs the proxy and `@EnableAsync`, why Boot's executor stays at 8 threads, how a `TaskDecorator` carries the MDC and what it must put back, and how to tell exhaustion, a thread-starvation deadlock and a slow downstream apart and prevent each.

**Flashcards.**

<details><summary>A task given to <code>submit</code> throws. Does the pool's <code>UncaughtExceptionHandler</code> run, and does the worker survive?</summary>

No, and yes: the `FutureTask` that `submit` returns catches the exception and keeps it, so the handler never runs, the worker takes the next task, and `get()` throws `ExecutionException` with the task's exception as its cause. With `execute`, the exception ends the worker, reaches its handler, and the pool replaces the worker ([Q13.02](#q13-02)).

</details>

<details><summary><code>cancel(true)</code> is called on a running task that ignores interruption. What do <code>isCancelled()</code> and <code>get()</code> report, and does the task stop?</summary>

`isCancelled()` and `isDone()` are `true` at once, `state()` is `CANCELLED` and `get()` throws `CancellationException`, but the task keeps running on its thread until it decides to return, and its result is thrown away ([Q13.05](#q13-05)).

</details>

<details><summary>A pool has core 2, maximum 4 and an <code>ArrayBlockingQueue</code> of 2. Seven tasks that block are submitted. Which one is rejected?</summary>

The seventh. Tasks 1 and 2 start the core threads, 3 and 4 fill the queue, 5 and 6 find the queue full and start threads 3 and 4, and task 7 finds the queue full and the pool at its maximum, so the default `AbortPolicy` throws `RejectedExecutionException` ([Q13.07](#q13-07)).

</details>

<details><summary>A pool has core 1, maximum 50 and a <code>new LinkedBlockingQueue&lt;&gt;()</code>. How many threads does it run under load?</summary>

One. Threads beyond core start only when the queue refuses a task, and a queue without a capacity holds `Integer.MAX_VALUE` tasks, so the maximum never takes effect and every other task waits in the queue ([Q13.08](#q13-08)).

</details>

<details><summary>A pool with <code>DiscardPolicy</code> is saturated, and a caller uses <code>submit</code>. What happens to the caller's <code>Future</code>?</summary>

It never completes: the task was dropped without running, so `state()` stays `RUNNING` and a `get()` without a timeout waits forever ([Q13.09](#q13-09)).

</details>

<details><summary>A task scheduled with <code>scheduleAtFixedRate</code> every 10 seconds takes 35 seconds once. Do two runs overlap?</summary>

No: one periodic task never runs twice at once, even with idle threads. The planned times stay on the original grid, so the missed runs start late, one after another, until the schedule is back on it ([Q13.14](#q13-14)).

</details>

<details><summary>On a pod with 2 CPUs, how many threads run <code>supplyAsync</code> calls made without an executor, on Java 25?</summary>

One: the common pool's parallelism is `max(1, availableProcessors() - 1)`, and since Java 25 `CompletableFuture` uses that one worker instead of a new thread per task, so a blocking supplier holds it for every other async stage in the JVM ([Q13.17](#q13-17)).

</details>

<details><summary>Which thread runs <code>thenApply</code> attached to a future that is already complete?</summary>

The thread that attaches it, the caller. On a pending future it is the thread that completes the future; only the `…Async` variants hand the action to an executor ([Q13.20](#q13-20)).

</details>

<details><summary><code>orTimeout</code> fires on a <code>supplyAsync</code> whose supplier is still waiting on a partner. Does the supplier stop?</summary>

No: the future completes with a `TimeoutException`, and the supplier keeps its pool thread until it returns; its late value is discarded. Only the call's own timeout frees the thread ([Q13.22](#q13-22)).

</details>

<details><summary>A method declared to return <code>String</code> carries <code>@Async</code>. What does a caller get on Spring Framework 7?</summary>

An `IllegalArgumentException` at the call, and the method body never runs: since Spring Framework 6.0, only `void`, `Future` and `CompletableFuture` return types are accepted. Before that, the caller received `null` ([Q13.24](#q13-24)).

</details>

## Connections
- **Builds on:**
  - [11. Threads and the JMM § 2. Creating and starting threads](11-concurrency-threads-and-jmm.md#2-creating-and-starting-threads-thread-runnable-callable-daemons-and-priorities), the `Runnable`, `Callable` and daemon threads that [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) hands to an executor instead of starting, and [§ 4. Interruption](11-concurrency-threads-and-jmm.md#4-interruption-cooperative-cancellation-and-interruptedexception), the cooperative cancellation that `shutdownNow` and `cancel(true)` in [§2](#2-executorservice-lifecycle-shutdown-cancellation-and-the-states-of-a-future) rely on and that a `CompletableFuture` never delivers ([§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation)).
  - [11. Threads and the JMM § 11. `ThreadLocal`](11-concurrency-threads-and-jmm.md#11-threadlocal-per-thread-state-leaks-in-pools-and-inheritablethreadlocal), the per-thread state and the pool leaks that [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces) turns into capture, restore and reinstate around each task.
  - [12. Locks, atomics and concurrent collections § 10. Blocking queues](12-concurrency-locks-atomics-collections.md#10-blocking-queues-arrayblockingqueue-linkedblockingqueue-synchronousqueue-delayqueue-and-producerconsumer), the `LinkedBlockingQueue`, `SynchronousQueue` and delay queue that [§3](#3-threadpoolexecutor-inside-core-threads-the-work-queue-the-maximum-and-keep-alive) and [§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer) put inside the pools, and [§ 11. Synchronizers](12-concurrency-locks-atomics-collections.md#11-synchronizers-countdownlatch-cyclicbarrier-semaphore-phaser-and-exchanger), the `Semaphore` that [§4](#4-rejection-policies-unbounded-queues-and-back-pressure) puts in front of a pool for back-pressure.
  - [05. Lambdas, streams and `Optional` § 8. Parallel streams and the common `ForkJoinPool`](05-java-lambdas-streams-optional.md#8-parallel-streams-and-the-common-forkjoinpool), the streams that share [§7](#7-forkjoinpool-work-stealing-and-the-common-pool)'s common pool with every executor-less async stage.
  - [06. Exceptions, strings and I/O, Q06.13](06-java-exceptions-strings-io.md#q06-13), the periodic task that stops silently after one exception, whose mechanism [§1](#1-the-executor-framework-submitting-tasks-instead-of-starting-threads) and [§6](#6-scheduled-executors-delays-fixed-rate-vs-fixed-delay-and-timer) explain.
  - [10. JVM performance and troubleshooting § 7. Thread dumps](10-jvm-performance-and-troubleshooting.md#7-thread-dumps-states-deadlocks-and-contention) and [Q10.18](10-jvm-performance-and-troubleshooting.md#q10-18), where the starved pools and the threads waiting on a slow downstream of [§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules) are read.
  - [17. Spring transactions § 3. `@Transactional` through the proxy](17-spring-transactions.md#3-transactional-through-the-proxy), the same proxy mechanism that decides which calls [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)'s `@Async` intercepts, and [Q17.29](17-spring-transactions.md#q17-29), why the transaction does not follow the work onto the executor's thread.
- **Read next:** [14. Virtual threads](14-concurrency-virtual-threads.md), because a virtual thread per task removes the thread limit that [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure) sizes and the starvation deadlock of [§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules), but keeps the downstream limit, which then needs a semaphore instead of a pool as its bound.
- **Uses these ideas later:** [15. Spring IoC and bean lifecycle](15-spring-ioc-and-bean-lifecycle.md) (the lifecycle stop phase that [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)'s executors wait in, and request-scoped beans on pool threads); [16. Spring AOP and proxies](16-spring-aop-and-proxies.md) (the proxies and self-invocation behind [§10](#10-spring-async-and-scheduled-proxies-boots-pools-and-their-defaults)'s `@Async`); [19. Spring reactive and WebFlux](19-spring-reactive-webflux.md) (non-blocking I/O, which `@Async` is not, and reactive back-pressure in place of [§4](#4-rejection-policies-unbounded-queues-and-back-pressure)'s bounded queues); [21. Spring Boot Actuator and operations](21-spring-boot-actuator-and-operations.md) (`@Scheduled` jobs on several pods and the locks that keep them to one run); [22. JDBC and connection pooling](22-jdbc-and-connection-pooling.md) (the connection pool that caps a pool sized by [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)'s formula); [30. Kafka fundamentals](30-kafka-fundamentals.md) (listener concurrency); [40. Distributed systems fundamentals](40-distributed-systems-fundamentals.md) (back-pressure across services); [42. Resilience patterns](42-resilience-patterns.md) (the bulkheads, timeouts and circuit breakers that [§12](#12-pool-exhaustion-thread-starvation-deadlock-and-slow-downstreams-diagnosis-and-design-rules)'s rules and [Q13.28](#q13-28)'s fix become); [44. Observability](44-observability-logging-metrics-slos.md) (the MDC that [§11](#11-context-propagation-across-thread-pools-mdc-security-context-and-traces) propagates and the per-pool metrics of [§5](#5-sizing-pools-cpu-bound-vs-io-bound-work-separate-pools-and-what-to-measure)); [45. OpenTelemetry](45-opentelemetry.md) (trace context across thread pools and `CompletableFuture` chains); [54. Architect production scenarios](54-architect-production-scenarios.md) (Little's Law and saturation across a whole system).
- **Comparisons:** [React guide, 1.14 Promises](../../react-full-stack-interview-guide/01-javascript.md#114-promises), the JavaScript counterpart of [§8](#8-completablefuture-building-and-composing-asynchronous-results) and [§9](#9-completablefuture-exceptions-threads-timeouts-and-cancellation): `then` flattens a returned promise as `thenCompose` does, but its callbacks always run later as microtasks on the one thread, where a non-async `thenApply` can run at once on the caller or on whichever thread completed the source; `Promise.all` rejects as soon as one input rejects, where `allOf` waits for every input; and a promise cannot be cancelled, much as `cancel(true)` never stops a `CompletableFuture`'s supplier.
